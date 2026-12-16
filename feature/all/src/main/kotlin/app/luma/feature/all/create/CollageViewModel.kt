package app.luma.feature.all.create

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.MediaRepository
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
sealed interface CollageUi {
    data object Loading : CollageUi

    data class Failed(val message: String) : CollageUi

    class Ready(
        val session: CollageSession,
        val sources: List<CollageSource>,
        /** Null while a preview is still decoding; the slot shows an honest placeholder. */
        val previews: CollagePreviews,
        /** The route included videos; they were left out and the screen says so once. */
        val skippedVideos: Int,
    ) : CollageUi {
        /** Convenience for tests and one-shot builders that already have a plain map. */
        constructor(
            session: CollageSession,
            sources: List<CollageSource>,
            previews: Map<Long, Bitmap>,
            skippedVideos: Int,
        ) : this(session, sources, CollagePreviews(previews), skippedVideos)
    }
}

/**
 * Preview bitmaps in an observable map that is created once and mutated in place.
 *
 * A preview arriving must not rebuild the screen. With a plain `Map` inside [CollageUi.Ready], each
 * arrival published a new `Ready`, so every reader of `ui` recomposed: atrace measured 302-406 ms of
 * main-thread recomposition across 60+ slices for an eight-photo open, against 208 ms for two
 * photos — one full-content recomposition per arrival. Mutating this map invalidates only the
 * compositions that read the changed key, and [CollageCell] reads its own key.
 */
@Stable
class CollagePreviews(initial: Map<Long, Bitmap> = emptyMap()) {
    private val state = mutableStateMapOf<Long, Bitmap>().apply { putAll(initial) }

    val values: Collection<Bitmap>
        get() = state.values

    val size: Int
        get() = state.size

    operator fun get(id: Long): Bitmap? = state[id]

    fun put(id: Long, bitmap: Bitmap) {
        state[id] = bitmap
    }

    fun remove(id: Long): Bitmap? = state.remove(id)
}

@Immutable
data class CollageSource(
    val id: MediaId,
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val orientationDegrees: Int,
)

@Immutable
sealed interface CollageSaveUi {
    data object Idle : CollageSaveUi

    data class Running(val fraction: Float) : CollageSaveUi

    data class Done(val saved: SavedCollage) : CollageSaveUi

    data class Failed(val reason: String) : CollageSaveUi
}

/**
 * Loads a bounded preview set for the collage and owns the save. The session is created once per
 * route; re-entering the same route id is a no-op, so rotation does not re-decode nine originals.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class CollageViewModel(
    private val context: Context,
    private val media: MediaRepository,
    private val exporter: CollageExport,
    private val sync: app.luma.core.data.LibrarySync,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : ViewModel() {
    var ui: CollageUi by mutableStateOf(CollageUi.Loading)
        private set

    var save: CollageSaveUi by mutableStateOf(CollageSaveUi.Idle)
        private set

    var message: String? by mutableStateOf(null)
        private set

    /**
     * The catalog id of the last saved collage, filled in just after the save. A save asks the
     * catalog to sync immediately (the new row is already in MediaStore), so "View" can open the
     * real item in-app instead of falling back to another app. Null until it is known; the host
     * falls back to the published URI.
     */
    var savedMediaId: app.luma.core.model.MediaId? by mutableStateOf(null)
        private set

    private var openedIds: List<Long>? = null
    private var routeIds: List<Long> = emptyList()
    private var openJob: Job? = null
    private var saveJob: Job? = null
    private var generation = 0

    fun open(ids: List<Long>, draft: CollageDraft? = null) {
        // A restored draft can contain photos added after the route was created; they must be
        // loaded too, or the restored order would silently lose them.
        val key =
            (draft?.order?.takeIf { it.isNotEmpty() } ?: ids)
                .distinct()
                .take(CollageLayout.MAX_PHOTOS)
        // A live session for the same route owns the work (rotation, a returning picker). Do not
        // rebuild it just because the draft now lists an added or replaced photo; that would throw
        // away framing and history.
        val live = (ui as? CollageUi.Ready)?.session
        if (live != null && routeIds == ids) return
        routeIds = ids
        // A failed open has no session to protect, so the same ids must be allowed to retry: the
        // owner may have fixed a permission or plugged in storage since. Only a live session makes
        // an identical key a no-op.
        if (openedIds == key && ui is CollageUi.Ready) return
        openedIds = key
        generation++
        openJob?.cancel()
        saveJob?.cancel()
        recyclePreviews()
        ui = CollageUi.Loading
        save = CollageSaveUi.Idle
        openJob =
            viewModelScope.launch {
                val items =
                    try {
                        media.items(key.map(::MediaId))
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        ui = CollageUi.Failed("These photos can't be read right now.")
                        return@launch
                    }
                val photos = items.filter { it.kind == MediaKind.Image }
                val skipped = items.size - photos.size
                if (photos.size < CollageLayout.MIN_PHOTOS) {
                    val videos = skipped
                    val photoWord = if (photos.size == 1) "photo" else "photos"
                    val videoWord = if (videos == 1) "video" else "videos"
                    ui =
                        CollageUi.Failed(
                            when {
                                videos > 0 ->
                                    "This selection has ${photos.size} $photoWord and $videos " +
                                        "$videoWord. A collage needs at least two photos."
                                else -> "Choose at least two photos for a collage."
                            }
                        )
                    return@launch
                }
                // A collage is bounded at nine. The picker and the selection sheet already enforce
                // it, but a restored draft or a hand-built route can still arrive with more; without
                // this the header would say "10 photos", the canvas would draw nine, and the save
                // would fail with a layout error the owner cannot act on.
                val accepted = photos.take(CollageLayout.MAX_PHOTOS)
                val overflow = photos.size - accepted.size
                val sources =
                    accepted.map {
                        CollageSource(
                            id = it.id,
                            uri = it.uri,
                            displayName = it.displayName,
                            mimeType = it.mimeType,
                            orientationDegrees = it.orientationDegrees,
                        )
                    }
                val session =
                    CollageSession(
                        frames = sources.map { CollageFrame(it.id) },
                        initial = CollageOptions(),
                    )
                // Restore as an *edit*: the owner should still be asked before discarding restored
                // work. Only an explicit Save resets the baseline.
                if (draft != null) session.restoreDraft(draft)
                val gen = generation
                ui = CollageUi.Ready(session, sources, CollagePreviews(), skipped)
                if (overflow > 0) {
                    message =
                        "A collage holds ${CollageLayout.MAX_PHOTOS} photos. " +
                            "$overflow more were left out."
                }
                var unreadable = 0
                // Decode previews one at a time, publishing each as it lands. A slow original never
                // blocks the canvas: the slot paints its placeholder until its own bitmap arrives.
                //
                // (Tried and rejected, 4 Dec: decoding in a window of three and publishing per
                // window. It cut the publish count from eight to three but made every publish
                // heavier — p50 65 ms against 48 ms, back to back — because the decoders competed
                // with the render thread. A stable `SnapshotStateMap` holder was also tried and
                // measured worse on this surface; see docs/features/create.md.)
                for (source in sources) {
                    val bitmap =
                        withContext(io) {
                            runCatching {
                                    CollageImageDecoder.decode(
                                        context = context,
                                        uri = source.uri,
                                        targetEdge = previewEdge(sources.size),
                                        orientation = source.orientationDegrees,
                                    )
                                }
                                .getOrNull()
                                ?.takeIf { it.width > 0 && it.height > 0 }
                        }
                    if (gen != generation) {
                        bitmap?.recycle()
                        break
                    }
                    val ready = ui as? CollageUi.Ready
                    if (ready == null) {
                        bitmap?.recycle()
                        break
                    }
                    if (bitmap == null) {
                        unreadable++
                        continue
                    }
                    ready.previews.put(source.id.value, bitmap)
                }
                // An unreadable source must never look like an empty collage: say it once, with the
                // count, and leave the slots that did load on screen.
                if (unreadable > 0 && gen == generation) {
                    message =
                        if (unreadable == sources.size)
                            "These photos can't be read right now. They may have been moved or their access was revoked."
                        else "$unreadable of ${sources.size} photos couldn't be read."
                }
            }
    }

    /**
     * Runs the catalog picker in the ViewModel's scope, not a composable scope. Navigation keeps
     * the collage under the picker entry, but a composition-tied coroutine can still be cancelled
     * by a transition; the picker task must outlive that frame.
     */
    fun requestAddPhotos(picker: suspend (Boolean) -> List<MediaId>?) {
        if (ui !is CollageUi.Ready) return
        viewModelScope.launch {
            val chosen = picker(true) ?: return@launch
            addPhotos(chosen.map { it.value })
        }
    }

    /** Captures the focused slot before the picker opens, so a focused change cannot redirect it. */
    fun requestReplacePhoto(picker: suspend (Boolean) -> List<MediaId>?) {
        val ready = ui as? CollageUi.Ready ?: return
        val index = ready.session.focusedSlot
        if (index < 0) return
        viewModelScope.launch {
            val chosen = picker(false)?.firstOrNull() ?: return@launch
            replacePhotoAt(index, chosen.value)
        }
    }

    /**
     * The recovery verb on the failure panel: pick a set that can become a collage and reopen with
     * it. Runs in the ViewModel's scope for the same reason as [requestAddPhotos] — the navigation
     * transition that pushes the picker must not cancel the task waiting for its answer.
     */
    fun requestChoosePhotos(picker: suspend (Boolean) -> List<MediaId>?) {
        viewModelScope.launch {
            val chosen = picker(true) ?: return@launch
            if (chosen.isEmpty()) return@launch
            open(chosen.map { it.value })
        }
    }

    /** Add photos from the catalog picker, bounded to the open slots. */
    fun addPhotos(ids: List<Long>) {
        val ready = ui as? CollageUi.Ready ?: return
        if (ready.session.count >= CollageLayout.MAX_PHOTOS) {
            message = "A collage holds up to ${CollageLayout.MAX_PHOTOS} photos."
            return
        }
        val gen = generation
        viewModelScope.launch {
            val items =
                withContext(io) {
                    runCatching { media.items(ids.map(::MediaId)) }.getOrDefault(emptyList())
                }
            if (gen != generation) return@launch
            val current = ui as? CollageUi.Ready
            if (current == null || current.session !== ready.session) return@launch
            val images = items.filter { it.kind == MediaKind.Image }.map { it.id }
            val skippedVideos = items.size - images.size
            val accepted = current.session.addPhotos(images)
            if (accepted.isEmpty()) {
                message =
                    if (skippedVideos > 0) "Videos can't go in a collage."
                    else "Those photos are already in this collage."
                return@launch
            }
            if (skippedVideos > 0) message = "Videos were left out of the collage."
            loadSources(current, accepted)
        }
    }

    /** Replace [index]'s photo. The old photo leaves the collage; the file is untouched. */
    fun replacePhotoAt(index: Int, id: Long) {
        val ready = ui as? CollageUi.Ready ?: return
        val gen = generation
        viewModelScope.launch {
            // Validate the type before touching the session: a video must never leave an empty
            // slot behind. The catalog lookup is off Main and the picker may already be closed.
            val item =
                withContext(io) {
                    runCatching { media.item(MediaId(id)) }.getOrNull()
                }
            if (gen != generation) return@launch
            val current = ui as? CollageUi.Ready
            if (current == null || current.session !== ready.session) return@launch
            if (item == null || item.kind != MediaKind.Image) {
                message = "Videos can't go in a collage."
                return@launch
            }
            if (index !in current.session.order.indices) return@launch
            val old = current.session.replacePhoto(index, item.id)
            if (old == null) {
                message = "That photo is already in this collage."
                return@launch
            }
            // Remove the outgoing preview now; the incoming one is decoded by loadSources. This
            // keeps memory bounded even if the user replaces several photos in a row. The map is
            // shared with the screen, so it is mutated in place rather than copied.
            val oldBitmap = current.previews.remove(old.value)
            if (oldBitmap != null && !oldBitmap.isRecycled) oldBitmap.recycle()
            val pruned =
                CollageUi.Ready(
                    session = current.session,
                    sources = current.sources.filterNot { it.id == old },
                    previews = current.previews,
                    skippedVideos = current.skippedVideos,
                )
            ui = pruned
            loadSources(pruned, listOf(item.id))
        }
    }

    private fun loadSources(ready: CollageUi.Ready, ids: List<MediaId>) {
        val gen = generation
        viewModelScope.launch {
            val items =
                try {
                    media.items(ids)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    emptyList()
                }
            if (gen != generation) return@launch
            val fresh =
                items.filter { it.kind == MediaKind.Image }.map {
                    CollageSource(
                        id = it.id,
                        uri = it.uri,
                        displayName = it.displayName,
                        mimeType = it.mimeType,
                        orientationDegrees = it.orientationDegrees,
                    )
                }
            val current = ui as? CollageUi.Ready
            if (current == null || current.session !== ready.session) return@launch
            ui =
                CollageUi.Ready(
                    session = current.session,
                    sources = (current.sources + fresh).distinctBy { it.id },
                    previews = current.previews,
                    skippedVideos = current.skippedVideos,
                )
            for (source in fresh) {
                if (gen != generation) break
                val bitmap =
                    withContext(io) {
                        runCatching {
                                CollageImageDecoder.decode(
                                    context = context,
                                    uri = source.uri,
                                    targetEdge = previewEdge(current.session.count),
                                    orientation = source.orientationDegrees,
                                )
                            }
                            .getOrNull()
                            ?.takeIf { it.width > 0 && it.height > 0 }
                    }
                if (gen != generation) {
                    bitmap?.recycle()
                    break
                }
                val latest = ui as? CollageUi.Ready ?: break
                if (latest.session !== ready.session) {
                    bitmap?.recycle()
                    break
                }
                if (bitmap == null) continue
                latest.previews.put(source.id.value, bitmap)
            }
        }
    }

    fun save() {
        val ready = ui as? CollageUi.Ready ?: return
        if (save is CollageSaveUi.Running) return
        save = CollageSaveUi.Running(0f)
        saveJob =
            viewModelScope.launch {
                val ids = ready.session.order.map(::MediaId)
                when (val result = exporter.save(ids, ready.session) { f -> save = CollageSaveUi.Running(f) }) {
                    is app.luma.core.common.Outcome.Success -> {
                        ready.session.markSaved()
                        // The screen owns the saved message so it can attach the "View" action to
                        // the real catalog item; a second message here would double-post.
                        save = CollageSaveUi.Done(result.value)
                        savedMediaId = null
                        // The file is published; ask the catalog to ingest it now so "View" opens
                        // in-app. The state update is separate from [save] so the snackbar is not
                        // re-posted when the id arrives.
                        sync.requestSync()
                        val uri = result.value.uri.toString()
                        for (attempt in 0 until 10) {
                            val id = runCatching { media.findByUri(uri) }.getOrNull()
                            if ((save as? CollageSaveUi.Done)?.saved != result.value) break
                            if (id != null) {
                                savedMediaId = id
                                break
                            }
                            kotlinx.coroutines.delay(200)
                        }
                    }
                    is app.luma.core.common.Outcome.Failure ->
                        save = CollageSaveUi.Failed(describe(result.error))
                }
            }
    }

    fun messageShown() {
        message = null
    }

    fun clearResult() {
        if (save !is CollageSaveUi.Running) {
            save = CollageSaveUi.Idle
            savedMediaId = null
        }
    }

    private fun recyclePreviews() {
        val ready = ui as? CollageUi.Ready ?: return
        for (bitmap in ready.previews.values) if (!bitmap.isRecycled) bitmap.recycle()
    }

    override fun onCleared() {
        recyclePreviews()
    }

    private fun describe(error: app.luma.core.common.LumaError): String =
        when (error) {
            app.luma.core.common.LumaError.AccessRevoked ->
                "Gallery no longer has access to these photos."
            app.luma.core.common.LumaError.SourceUnavailable ->
                "A photo's storage isn't available."
            app.luma.core.common.LumaError.NotFound -> "One of these photos is gone."
            app.luma.core.common.LumaError.NoSpace -> "There isn't enough space on the device."
            is app.luma.core.common.LumaError.Io ->
                error.message ?: "Something went wrong while saving."
        }

}

private const val PREVIEW_EDGE = 720

/**
 * A 9-slot cell is roughly a third of the canvas, so 560 px is already oversampled for it; a
 * two-photo collage keeps 720 for its full-height cells. Smaller decodes shorten the stagger of the
 * open (nine decodes land one by one) and cut the resident preview set by ~40 % without a visible
 * difference at collage scale.
 */
internal fun previewEdge(count: Int): Int = if (count >= 5) 560 else PREVIEW_EDGE

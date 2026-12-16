package app.luma.feature.editor.video

import android.content.Context
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.model.MediaId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Unsaved video trim, persisted on every commit so a process death does not lose the in/out points
 * or the mute choice. [fingerprint] is the source bytes fingerprint; a draft authored against a
 * different file is discarded rather than applied to the wrong clip.
 */
@Serializable
data class VideoEditDraft(
    val v: Int = 1,
    val fingerprint: String,
    val startMs: Long,
    val endMs: Long,
    val muted: Boolean,
    /** Container orientation hint the editor applied; absent in older drafts means 0. */
    val rotationDelta: Int = 0,
    val treatment: VideoTreatment = VideoTreatment(),
) {
    companion object {
        const val VERSION = 1
    }
}

object VideoDraftCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(draft: VideoEditDraft): String =
        json.encodeToString(VideoEditDraft.serializer(), draft)

    /** Null for corrupt or newer drafts; the editor then starts clean. */
    fun decode(text: String): VideoEditDraft? = runCatching {
        val draft = json.decodeFromString(VideoEditDraft.serializer(), text)
        if (draft.v > VideoEditDraft.VERSION) null else draft
    }
        .getOrNull()
}

/**
 * Editor-private persistence for video trims. All functions are main-safe: encoding, decoding and
 * file I/O happen off the main thread.
 */
interface VideoEditorDraftStore {
    suspend fun load(id: MediaId): VideoEditDraft?

    suspend fun save(id: MediaId, draft: VideoEditDraft)

    suspend fun clear(id: MediaId)
}

/** Atomic file store in app-private storage (`files/editor/video/`). */
@Inject
@ContributesBinding(AppScope::class)
class FileVideoEditorDraftStore(
    private val context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : VideoEditorDraftStore {
    private val root: File
        get() = File(context.filesDir, "editor/video")

    private fun file(id: MediaId) = File(root, "${id.value}.json")

    override suspend fun load(id: MediaId): VideoEditDraft? =
        withContext(io) {
            val f = file(id)
            if (!f.exists()) null
            else runCatching { VideoDraftCodec.decode(f.readText()) }.getOrNull()
        }

    override suspend fun save(id: MediaId, draft: VideoEditDraft) {
        withContext(io) {
            val f = file(id)
            app.luma.feature.editor.EditorDraftFiles.write(f, VideoDraftCodec.encode(draft))
        }
    }

    override suspend fun clear(id: MediaId) {
        withContext(io) { app.luma.feature.editor.EditorDraftFiles.remove(file(id)) }
    }
}

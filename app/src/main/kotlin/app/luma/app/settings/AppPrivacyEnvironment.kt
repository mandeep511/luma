package app.luma.app.settings

import android.content.Context
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.SearchRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.WriteAttempt
import app.luma.core.data.generation.RenderCache
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.work.ModelDownloadWorker
import app.luma.core.telemetry.DiagnosticsHost
import app.luma.feature.settings.privacy.PrivacyEnvironment
import app.luma.feature.settings.privacy.StorageCategory
import app.luma.feature.settings.privacy.StorageSizes
import app.luma.feature.settings.ui.CheckStatus
import app.luma.feature.settings.wardrobe.ConnectionReport
import app.luma.feature.settings.wardrobe.StepResult
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Real Storage & cache measurement and the actions that have a real owner today.
 *
 * Measured: the thumbnail cache, downloaded model packs, generated previews (split by the render
 * metadata's `saved` flag), the catalog database, telemetry segments and the trash count. A
 * category whose bytes cannot be proven is listed in [StorageSizes.unavailable] rather than shown
 * as zero.
 *
 * Actions: thumbnails/models/unsaved previews are deleted, trash is emptied through
 * [TrashRepository], recent searches are cleared through [SearchRepository] and diagnostics are
 * deleted through [DiagnosticsHost]. Index rebuild, diagnostics export and the collector probe have
 * no implementation yet; their rows are disabled with "Not available yet" and never claim success.
 */
internal class AppPrivacyEnvironment(
    context: Context,
    private val trash: TrashRepository,
    private val media: MediaRepository,
    private val search: SearchRepository,
    private val diagnostics: DiagnosticsHost,
    scope: CoroutineScope,
) : PrivacyEnvironment {
    private val appContext = context.applicationContext
    private val measuring = AtomicBoolean(false)

    override val storage = MutableStateFlow<StorageSizes?>(null)
    override val diagnosticsBytes = MutableStateFlow<Long?>(null)

    override val recentSearchCount =
        search.observeRecent().map { it.size }.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            diagnosticsBytes.value =
                withContext(Dispatchers.IO) {
                    runCatching { diagnostics.usage().values.sum() }.getOrNull()
                }
        }
    }

    override suspend fun measure() {
        if (!measuring.compareAndSet(false, true)) return
        try {
            refresh()
        } finally {
            measuring.set(false)
        }
    }

    override suspend fun clear(category: StorageCategory): Long =
        withContext(Dispatchers.IO) {
            val before = storage.value?.takeIf { category !in it.unavailable }?.get(category) ?: 0L
            val freed =
                when (category) {
                    StorageCategory.Thumbnails -> clearDirectory(thumbsDir())
                    StorageCategory.Models -> {
                        val manager = ModelPackManager(modelsDir())
                        ModelCatalog.packs.forEach(manager::delete)
                        before
                    }
                    StorageCategory.UnsavedPreviews -> clearUnsavedPreviews()
                    else -> 0L
                }
            refresh()
            freed
        }

    override suspend fun rebuildIndex() = Unit

    override suspend fun emptyTrash(): Boolean {
        val emptied = trash.empty() is WriteAttempt.Completed<*>
        if (emptied) refresh()
        return emptied
    }

    override suspend fun deleteDiagnostics() {
        withContext(Dispatchers.IO) { diagnostics.deleteAll() }
        diagnosticsBytes.value = 0L
        refresh()
    }

    override suspend fun clearRecentSearches() {
        search.clearRecent()
    }

    override fun exportDiagnostics() = Unit

    override suspend fun testCollector(): ConnectionReport =
        ConnectionReport(
            persistentListOf(
                StepResult(
                    CheckStatus.Fail,
                    "Collector testing isn't available yet.",
                    "Nothing is sent until this is wired.",
                )
            )
        )

    override suspend fun resetInstallId() = Unit

    override suspend fun removeCollector() = Unit

    private suspend fun refresh() {
        val sizes = measureNow()
        storage.value = sizes
        diagnosticsBytes.value =
            if (StorageCategory.Diagnostics in sizes.unavailable) null
            else sizes[StorageCategory.Diagnostics]
    }

    private suspend fun measureNow(): StorageSizes =
        withContext(Dispatchers.IO) {
            val previews = previewBytes()
            val diagnosticBytes = runCatching { diagnostics.usage().values.sum() }.getOrNull()
            val trashItems = runCatching { trash.observeCount().first() }.getOrNull()
            StorageSizes(
                bytes =
                    mapOf(
                        StorageCategory.Thumbnails to directoryBytes(thumbsDir()),
                        StorageCategory.Models to directoryBytes(modelsDir()),
                        StorageCategory.UnsavedPreviews to previews.unsaved,
                        StorageCategory.SavedPreviews to previews.saved,
                        StorageCategory.Index to
                            (databaseBytes() + directoryBytes(vectorIndexDir())),
                        StorageCategory.Diagnostics to (diagnosticBytes ?: 0L),
                    ),
                trashItems = trashItems,
                trashBytes = trashBytesNow(),
                unavailable =
                    buildSet {
                        if (diagnosticBytes == null) add(StorageCategory.Diagnostics)
                        if (!previews.complete) {
                            add(StorageCategory.UnsavedPreviews)
                            add(StorageCategory.SavedPreviews)
                        }
                    },
            )
        }

    private suspend fun trashBytesNow(): Long? {
        val items = runCatching { trash.observeTrash().first() }.getOrNull() ?: return null
        if (items.isEmpty()) return 0L
        val sizes = items.map { media.item(it.mediaId)?.sizeBytes ?: 0L }
        return if (sizes.all { it > 0L }) sizes.sum() else null
    }

    private data class Previews(val saved: Long, val unsaved: Long, val complete: Boolean)

    /**
     * Reads the render metadata rather than guessing from file names; unreadable meta is unknown.
     */
    private fun previewBytes(): Previews {
        val dir = previewsDir()
        val metas =
            dir.listFiles { file -> file.name.endsWith(".json") } ?: return Previews(0L, 0L, true)
        var saved = 0L
        var unsaved = 0L
        var complete = true
        for (metaFile in metas) {
            val meta = runCatching { JSONObject(metaFile.readText()) }.getOrNull()
            if (meta == null) {
                complete = false
                continue
            }
            val imageName = meta.optString("file", "")
            val size = if (imageName.isEmpty()) 0L else File(dir, imageName).length()
            if (meta.optBoolean("saved", false)) saved += size else unsaved += size
        }
        return Previews(saved, unsaved, complete)
    }

    private fun clearUnsavedPreviews(): Long {
        val dir = previewsDir()
        var freed = 0L
        dir.listFiles { file -> file.name.endsWith(".json") }
            ?.forEach { metaFile ->
                val meta =
                    runCatching { JSONObject(metaFile.readText()) }.getOrNull() ?: return@forEach
                if (meta.optBoolean("saved", false)) return@forEach
                val imageName = meta.optString("file", "")
                val image = if (imageName.isEmpty()) null else File(dir, imageName)
                freed += image?.length() ?: 0L
                image?.delete()
                metaFile.delete()
            }
        return freed
    }

    private fun clearDirectory(dir: File): Long {
        val before = directoryBytes(dir)
        dir.listFiles()?.forEach { it.deleteRecursively() }
        return before
    }

    private fun directoryBytes(dir: File): Long =
        if (!dir.isDirectory) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun databaseBytes(): Long {
        val base = appContext.getDatabasePath("luma-catalog.db")
        return listOf(base, File(base.path + "-wal"), File(base.path + "-shm")).sumOf {
            if (it.isFile) it.length() else 0L
        }
    }

    /**
     * The committed vector indexes the ML process keeps beside the catalog (semantic + face).
     * "Photo catalog and index" measures both stores; the database alone under-reported the index.
     */
    private fun vectorIndexDir(): File = File(appContext.noBackupFilesDir, "vec")

    private fun thumbsDir(): File = File(appContext.cacheDir, "thumbs")

    private fun modelsDir(): File = File(appContext.filesDir, ModelDownloadWorker.MODELS_DIR)

    private fun previewsDir(): File = File(appContext.filesDir, RenderCache.DIR)
}

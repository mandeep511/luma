package app.luma.feature.editor.export

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.ExportEvent
import app.luma.core.model.ExportOptions
import app.luma.core.model.ExportedCopy
import app.luma.core.model.MediaId
import app.luma.core.model.Progress
import app.luma.feature.editor.recipe.EditRecipe
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * Export of the editor's *internal* recipe (markup included). The editor uses it directly, so an
 * unsaved edit exports exactly as previewed; [LumaExportService] adapts it to the shared contract.
 */
interface EditorExport {
    /** Cold; cancelling the collector cancels the export and deletes the pending row. */
    fun export(id: MediaId, recipe: EditRecipe, options: ExportOptions): Flow<ExportEvent>

    /** Bytes one export may use for its output bitmap and working set. Main-safe. */
    suspend fun memoryBudgetBytes(): Long
}

/**
 * The full-resolution export. Stages (coarse progress, at most ~4 Hz): open and plan, render
 * ([ExportRenderer], tiled), encode into an `IS_PENDING` MediaStore row, write metadata
 * ([MetadataPolicy]), re-open and validate, publish. Any failure or cancellation deletes the
 * pending row; the original is never opened for writing.
 */
@Inject
@ContributesBinding(AppScope::class)
class EditorExporter(
    private val context: Context,
    private val media: MediaRepository,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    @Dispatcher(LumaDispatcher.Default) private val cpu: CoroutineDispatcher,
) : EditorExport {
    override suspend fun memoryBudgetBytes(): Long =
        withContext(io) {
            val am = context.getSystemService(ActivityManager::class.java)
            val info = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(info)
            val avail = if (info.availMem > 0) info.availMem else 512L * 1024 * 1024
            (avail / 4).coerceIn(MIN_BUDGET, MAX_BUDGET)
        }

    override fun export(
        id: MediaId,
        recipe: EditRecipe,
        options: ExportOptions,
    ): Flow<ExportEvent> = channelFlow { exportInto(id, recipe, options) }.buffer(1).flowOn(io)

    private suspend fun ProducerScope<ExportEvent>.exportInto(
        id: MediaId,
        recipe: EditRecipe,
        options: ExportOptions,
    ) {
        var lastSent = 0L
        suspend fun progress(percent: Int, force: Boolean = false) {
            val now = SystemClock.uptimeMillis()
            if (!force && now - lastSent < PROGRESS_INTERVAL_MS) return
            lastSent = now
            send(ExportEvent.Running(Progress(percent.toLong(), 100)))
        }
        progress(0, force = true)
        val item = media.item(id)
        if (item == null) {
            send(ExportEvent.Failed(LumaError.NotFound))
            return
        }
        val sourceUri = Uri.parse(item.uri)
        val writer = MediaStoreWriter(context)
        var pending: Uri? = null
        var published = false
        try {
            val budget = memoryBudgetBytes()
            val format = ExportMath.resolveFormat(options.format, item.mimeType)
            val rendered =
                TileSource.open(
                        context.contentResolver,
                        sourceUri,
                        maxFullDecodePixels = budget / 8,
                    )
                    .use { src ->
                        val wantHdr = options.keepHdr && format.carriesHdr
                        val size =
                            ExportMath.outputSize(
                                recipe.geometry,
                                src.orientedWidth,
                                src.orientedHeight,
                                options.maxLongEdgePx,
                                budget,
                                wantHdr,
                            )
                        progress(5, force = true)
                        withContext(cpu) {
                            ExportRenderer.render(src, recipe, size, wantHdr) { f ->
                                // Called on the render thread; trySend never blocks it.
                                val now = SystemClock.uptimeMillis()
                                if (now - lastSent >= PROGRESS_INTERVAL_MS) {
                                    lastSent = now
                                    trySend(
                                        ExportEvent.Running(Progress((5 + f * 75).toLong(), 100))
                                    )
                                }
                            }
                        }
                    }
            val bmp = rendered.bitmap
            try {
                progress(80, force = true)
                val uri =
                    writer.insertPending(
                        ExportMath.displayName(item.displayName, format),
                        format.mimeType,
                        options.relativePath ?: item.relativePath,
                        item.dateTakenMillis,
                    )
                pending = uri
                writer.write(uri, bmp, format, options.quality)
                progress(90, force = true)
                val policy = MetadataPolicy(options.keepExif, options.removeLocation)
                writer.writeExif(uri, sourceUri, policy, bmp.width, bmp.height)
                progress(95, force = true)
                if (!writer.validate(uri, bmp.width, bmp.height, format, rendered.hdr)) {
                    // The metadata rewrite can drop an Ultra HDR gain map on some files: write the
                    // pixels again without EXIF rather than ship a silently flattened copy.
                    writer.write(uri, bmp, format, options.quality)
                    if (!writer.validate(uri, bmp.width, bmp.height, format, rendered.hdr)) {
                        throw IOException("The exported copy didn't check out")
                    }
                }
                val sizeBytes = writer.publish(uri)
                published = true
                send(
                    ExportEvent.Done(
                        ExportedCopy(
                            sourceMediaId = id,
                            uri = uri.toString(),
                            displayName = ExportMath.displayName(item.displayName, format),
                            widthPx = bmp.width,
                            heightPx = bmp.height,
                            sizeBytes = sizeBytes,
                        )
                    )
                )
            } finally {
                bmp.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            send(ExportEvent.Failed(LumaError.Io("Not enough memory to export at this size")))
        } catch (e: FileNotFoundException) {
            send(ExportEvent.Failed(LumaError.SourceUnavailable))
        } catch (e: SecurityException) {
            send(ExportEvent.Failed(LumaError.AccessRevoked))
        } catch (e: IOException) {
            val noSpace = e.message?.let { "ENOSPC" in it || "No space" in it } == true
            send(ExportEvent.Failed(if (noSpace) LumaError.NoSpace else LumaError.Io(e.message)))
        } catch (e: IllegalStateException) {
            send(ExportEvent.Failed(LumaError.Io(e.message)))
        } finally {
            val uri = pending
            if (uri != null && !published) withContext(NonCancellable) { writer.delete(uri) }
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 250L
        const val MIN_BUDGET = 64L * 1024 * 1024
        const val MAX_BUDGET = 1024L * 1024 * 1024
    }
}

package app.luma.feature.editor.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.MediaRepository
import app.luma.core.model.MediaId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

data class SavedFrame(
    val uri: Uri,
    val displayName: String,
    val widthPx: Int,
    val heightPx: Int,
)

interface VideoFrameExport {
    /** Saves the frame at [positionMs] as a real image in the library. Main-safe. */
    suspend fun save(id: MediaId, positionMs: Long, rotationDelta: Int = 0): Outcome<SavedFrame>
}

/**
 * One frame, one pending MediaStore row. The frame is decoded at the clip's own resolution capped
 * to a sane long edge; the row is validated before publish and deleted on any failure. This is the
 * "I only want a photo from this clip" task, without leaving the trim session.
 */
@Inject
@ContributesBinding(AppScope::class)
class AndroidVideoFrameExport(
    private val context: Context,
    private val media: MediaRepository,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : VideoFrameExport {
    override suspend fun save(id: MediaId, positionMs: Long, rotationDelta: Int): Outcome<SavedFrame> =
        withContext(io) {
            val item = media.item(id) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            val retriever = MediaMetadataRetriever()
            val sink = app.luma.core.data.export.MediaStoreImageSink(context)
            var pending: Uri? = null
            var published = false
            try {
                retriever.setDataSource(context, Uri.parse(item.uri))
                val atUs = positionMs.coerceAtLeast(0L) * 1_000L
                val srcW =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull()
                        ?: 0
                val srcH =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull()
                        ?: 0
                val frame =
                    frameAt(retriever, atUs, srcW, srcH)
                        ?: return@withContext Outcome.Failure(
                            LumaError.Io("This frame couldn't be read.")
                        )
                val rotation =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                        ?.toIntOrNull()
                        ?: 0
                val scaled = orientAndCap(frame, rotation + rotationDelta)
                try {
                    val name = defaultName(item.displayName)
                    val uri =
                        sink.insertPending(
                            displayName = name,
                            widthPx = scaled.width,
                            heightPx = scaled.height,
                            dateTakenMillis = System.currentTimeMillis(),
                        )
                    pending = uri
                    sink.writeJpeg(uri, scaled)
                    if (!sink.validate(uri, scaled.width, scaled.height)) {
                        throw IOException("The frame didn't read back at its full size.")
                    }
                    sink.publish(uri)
                    published = true
                    Outcome.Success(
                        SavedFrame(
                            uri = uri,
                            displayName = name,
                            widthPx = scaled.width,
                            heightPx = scaled.height,
                        )
                    )
                } finally {
                    if (scaled !== frame && !scaled.isRecycled) scaled.recycle()
                    if (!frame.isRecycled) frame.recycle()
                }
            } catch (e: OutOfMemoryError) {
                Outcome.Failure(LumaError.Io("Not enough memory to save this frame."))
            } catch (e: SecurityException) {
                Outcome.Failure(LumaError.AccessRevoked)
            } catch (e: IOException) {
                Outcome.Failure(LumaError.Io(e.message))
            } catch (e: RuntimeException) {
                Outcome.Failure(LumaError.Io(e.message ?: "This clip's frame can't be read."))
            } finally {
                runCatching { retriever.release() }
                val uri = pending
                if (uri != null && !published) {
                    withContext(NonCancellable) { sink.delete(uri) }
                }
            }
        }

    /**
     * The exact frame under the playhead, not the nearest keyframe. OPTION_CLOSEST decodes from the
     * preceding sync sample; when a codec cannot serve it, fall back to the sync frame instead of
     * failing the save. This matters because the button names the playhead time: a frame a whole
     * GOP away would make that label false.
     */
    private fun frameAt(
        retriever: MediaMetadataRetriever,
        atUs: Long,
        srcW: Int,
        srcH: Int,
    ): Bitmap? {
        val longEdge = maxOf(srcW, srcH)
        fun read(option: Int): Bitmap? =
            if (longEdge > MAX_EDGE) {
                val scale = MAX_EDGE.toFloat() / longEdge
                retriever.getScaledFrameAtTime(
                    atUs,
                    option,
                    (srcW * scale).toInt().coerceAtLeast(1),
                    (srcH * scale).toInt().coerceAtLeast(1),
                )
            } else {
                retriever.getFrameAtTime(atUs, option)
            }
        return read(MediaMetadataRetriever.OPTION_CLOSEST)
            ?: read(MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    }

    /**
     * Apply the clip's rotation before the size cap. MediaMetadataRetriever returns stored
     * orientation, so a portrait clip recorded as 1920x1080 + 90° would otherwise save landscape.
     * Intermediate bitmaps are recycled; the caller owns only the returned one.
     */
    private fun orientAndCap(frame: Bitmap, rotation: Int): Bitmap {
        var current = frame
        if (rotation % 360 != 0) {
            val matrix = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
            current =
                Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, matrix, true)
            if (frame !== current && !frame.isRecycled) frame.recycle()
        }
        val long = maxOf(current.width, current.height)
        if (long <= MAX_EDGE) return current
        val scale = MAX_EDGE.toFloat() / long
        val scaled =
            Bitmap.createScaledBitmap(
                current,
                (current.width * scale).toInt().coerceAtLeast(1),
                (current.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        if (current !== frame && current !== scaled && !current.isRecycled) current.recycle()
        return scaled
    }

    private fun defaultName(source: String): String {
        val base = source.substringBeforeLast('.').ifBlank { "Video" }.take(80)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "$base-frame-$stamp.jpg"
    }

    private companion object {
        const val MAX_EDGE = 4096
    }
}

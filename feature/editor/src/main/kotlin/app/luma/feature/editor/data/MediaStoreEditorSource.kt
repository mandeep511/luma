package app.luma.feature.editor.data

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.Outcome
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.EditRepository
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.feature.editor.export.Orientation
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The editor's source over the catalog: identity and paths from [MediaRepository], the oriented
 * size measured from the file (header + EXIF, so it always matches what export decodes), the
 * fingerprint from [EditRepository], and a screen-sized preview from [ImageDecoder] (EXIF applied,
 * software bitmap so the CPU fallback and redaction patches can read it).
 */
@Inject
@ContributesBinding(AppScope::class)
class MediaStoreEditorSource(
    private val context: Context,
    private val media: MediaRepository,
    private val edits: EditRepository,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : EditorSource {
    override suspend fun info(id: MediaId): EditorSourceInfo? {
        val item = media.item(id) ?: return null
        if (item.kind != MediaKind.Image) return null
        val fingerprint =
            when (val f = edits.sourceFingerprint(id)) {
                is Outcome.Success -> f.value
                is Outcome.Failure ->
                    "rev:${item.revision}|${item.widthPx}x${item.heightPx}|${item.dateModifiedMillis}"
            }
        val size = withContext(io) { orientedSize(Uri.parse(item.uri)) }
        val (w, h) =
            size
                ?: if (item.orientationDegrees % 180 != 0) item.heightPx to item.widthPx
                else item.widthPx to item.heightPx
        if (w <= 0 || h <= 0) return null
        return EditorSourceInfo(
            id = id,
            uri = item.uri,
            displayName = item.displayName,
            width = w,
            height = h,
            mimeType = item.mimeType,
            fingerprint = fingerprint,
            relativePath = item.relativePath,
            dateTakenMillis = item.dateTakenMillis,
        )
    }

    override suspend fun preview(id: MediaId, maxEdge: Int): EditorPreview? {
        val item = media.item(id) ?: return null
        return withContext(io) {
            try {
                val source = ImageDecoder.createSource(context.contentResolver, Uri.parse(item.uri))
                val bitmap =
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        val w = info.size.width
                        val h = info.size.height
                        val long = max(w, h)
                        if (long > maxEdge) {
                            // Uniform scale: the same whichever way the decoder orients the size.
                            val f = maxEdge.toFloat() / long
                            decoder.setTargetSize(
                                (w * f).roundToInt().coerceAtLeast(1),
                                (h * f).roundToInt().coerceAtLeast(1),
                            )
                        }
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.isMutableRequired = false
                    }
                val hdr =
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                        bitmap.hasGainmap()
                EditorPreview(bitmap, hdr)
            } catch (e: IOException) {
                null
            } catch (e: SecurityException) {
                null
            }
        }
    }

    /** Raw header size turned by the EXIF orientation; null when the header can't be read. */
    private fun orientedSize(uri: Uri): Pair<Int, Int>? =
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, opts)
                if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
                val exif = Orientation.read(context.contentResolver, uri)
                if (Orientation.swapsAxes(exif)) opts.outHeight to opts.outWidth
                else opts.outWidth to opts.outHeight
            }
        } catch (e: IOException) {
            null
        } catch (e: SecurityException) {
            null
        }
}

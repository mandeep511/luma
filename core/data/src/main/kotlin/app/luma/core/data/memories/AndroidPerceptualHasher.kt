package app.luma.core.data.memories

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.api.PerceptualHash
import app.luma.core.data.api.PerceptualHasher
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Decodes a 9x8 thumbnail and computes a 64-bit difference hash plus a gradient-energy sharpness
 * estimate. Only used for tight bursts whose stored image vectors are missing; never in a scan.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidPerceptualHasher(
    private val context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : PerceptualHasher {
    override suspend fun hash(uri: String, video: Boolean): PerceptualHash? =
        withContext(io) {
            val bitmap = decode(uri, video) ?: return@withContext null
            try {
                val small = Bitmap.createScaledBitmap(bitmap, WIDTH, HEIGHT, true)
                try {
                    compute(small)
                } finally {
                    if (small !== bitmap) small.recycle()
                }
            } finally {
                bitmap.recycle()
            }
        }

    private fun decode(uri: String, video: Boolean): Bitmap? =
        try {
            if (video) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, Uri.parse(uri))
                    retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } finally {
                    retriever.release()
                }
            } else {
                decodeImage(uri)
            }
        } catch (_: Exception) {
            null
        }

    private fun decodeImage(uri: String): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(Uri.parse(uri))?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (
            bounds.outWidth / (sample * 2) >= WIDTH && bounds.outHeight / (sample * 2) >= HEIGHT
        ) {
            sample *= 2
        }
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        return resolver.openInputStream(Uri.parse(uri))?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }

    private fun compute(bitmap: Bitmap): PerceptualHash {
        val gray = IntArray(WIDTH * HEIGHT)
        val pixels = IntArray(WIDTH * HEIGHT)
        bitmap.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            gray[i] = (r * 299 + g * 587 + b * 114) / 1000
        }
        var hash = 0L
        var sharpness = 0f
        var comparisons = 0
        for (y in 0 until HEIGHT) {
            for (x in 0 until WIDTH - 1) {
                val i = y * WIDTH + x
                val bit = y * (WIDTH - 1) + x
                if (gray[i] > gray[i + 1]) hash = hash or (1L shl bit)
                sharpness += abs(gray[i] - gray[i + 1]).toFloat()
                comparisons++
            }
        }
        for (y in 0 until HEIGHT - 1) {
            for (x in 0 until WIDTH) {
                val i = y * WIDTH + x
                sharpness += abs(gray[i] - gray[i + WIDTH]).toFloat()
                comparisons++
            }
        }
        return PerceptualHash(hash, if (comparisons == 0) 0f else sharpness / comparisons)
    }

    private companion object {
        const val WIDTH = 9
        const val HEIGHT = 8
    }
}

package app.luma.feature.editor.video

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.Effect
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.StaticOverlaySettings

@androidx.annotation.OptIn(UnstableApi::class)
internal fun captionEffect(
    captions: List<VideoCaption>,
    width: Int,
    height: Int,
    startMs: Long,
    speed: Float,
): Effect = OverlayEffect(listOf(CaptionOverlay(captions, width, height, startMs, speed)))

/** One texture for the track. Only rasterize when the cue changes, including after seeking. */
@androidx.annotation.OptIn(UnstableApi::class)
private class CaptionOverlay(
    private val captions: List<VideoCaption>,
    private var width: Int,
    private var height: Int,
    private val startMs: Long,
    private val speed: Float,
) : BitmapOverlay() {
    private var current: VideoCaption? = null
    private var bitmap: Bitmap? = null
    private var opacity = -1f
    private var settings = StaticOverlaySettings.Builder().build()
    private var scale = 1f

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        width = videoSize.width
        height = videoSize.height
        bitmap = null
    }

    private fun update(timeUs: Long) {
        val ms = captionSourceMs(timeUs, startMs, speed)
        val cue = captions.captionAt(ms)
        if (cue !== current || bitmap == null) {
            current = cue
            opacity = -1f
            bitmap =
                if (cue == null) Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                else render(cue.text)
        }
        val alpha = cue?.opacity(ms) ?: 0f
        if (opacity == alpha) return
        opacity = alpha
        settings =
            StaticOverlaySettings.Builder()
                .setBackgroundFrameAnchor(0f, cue?.position?.anchor ?: 0f)
                .setScale(scale, scale)
                .setAlphaScale(alpha)
                .build()
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        update(presentationTimeUs)
        return checkNotNull(bitmap)
    }

    override fun getOverlaySettings(presentationTimeUs: Long): StaticOverlaySettings {
        update(presentationTimeUs)
        return settings
    }

    private fun render(text: String): Bitmap {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val lineWidth = (w * .86f).toInt().coerceIn(1, 1600)
        val paint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = minOf(h * .052f, w * .054f, 80f).coerceAtLeast(1f)
            }
        val layout =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, lineWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .build()
        val pad = paint.textSize * .20f
        val naturalHeight = layout.height + 2 * pad
        val rasterScale = minOf(1f, 1024f / naturalHeight)
        val bw = ((lineWidth + 2 * pad) * rasterScale).toInt().coerceAtLeast(1)
        val bh = (naturalHeight * rasterScale).toInt().coerceAtLeast(1)
        scale = minOf(w * .91f / bw, h * .29f / bh)
        val result = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.scale(rasterScale, rasterScale)
        canvas.translate(pad, pad)
        val backdrop = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xc0000000.toInt() }
        for (i in 0 until layout.lineCount) {
            canvas.drawRoundRect(
                layout.getLineLeft(i) - pad,
                layout.getLineTop(i).toFloat(),
                layout.getLineRight(i) + pad,
                layout.getLineBottom(i).toFloat(),
                pad,
                pad,
                backdrop,
            )
        }
        layout.draw(canvas)
        return result
    }

    override fun release() {
        bitmap = null
        super.release()
    }
}

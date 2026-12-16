package app.luma.feature.editor.look

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import app.luma.feature.editor.adjust.lumaCounts
import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.Adjustments
import kotlin.math.max
import kotlin.math.min

/**
 * One named look. [measured] is true only for Auto, whose values came from this photo's pixels; the
 * fixed looks say so by being fixed. No look claims AI or a model.
 */
@Immutable
data class EditLook(
    val name: String,
    val description: String,
    val values: Adjustments,
    val measured: Boolean = false,
)

/** Infer the strength from the committed recipe, so undo and draft restore need no extra state. */
internal fun EditLook.strengthFor(current: Adjustments): Float? {
    if (values.isNeutral || current.isNeutral) return null
    val anchor = AdjustParam.entries.maxBy { kotlin.math.abs(values[it]) }
    val amount = current[anchor] / values[anchor]
    if (amount !in 0f..1f) return null
    return amount.takeIf {
        AdjustParam.entries.all { p -> kotlin.math.abs(current[p] - values[p] * amount) < .00001f }
    }
}

/** Brightness statistics from a small preview; the only input to the measured Auto look. */
@Immutable
data class PhotoStats(
    val meanLuma: Float,
    val p10Luma: Float,
    val p90Luma: Float,
    val meanSaturation: Float,
) {
    val contrastSpread: Float
        get() = (p90Luma - p10Luma).coerceIn(0f, 1f)
}

object LookAnalysis {
    /** 64 px is enough for a histogram and cheap enough to run while the preview settles. */
    const val SAMPLE_EDGE = 64

    fun analyze(bitmap: Bitmap): PhotoStats {
        val w = SAMPLE_EDGE.coerceAtMost(bitmap.width).coerceAtLeast(1)
        val h = SAMPLE_EDGE.coerceAtMost(bitmap.height).coerceAtLeast(1)
        // One small copy and one bulk read: 4k pixels, not 4k getPixel JNI crossings. The caller's
        // preview is never modified and the copy is released immediately.
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        return try {
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)
            analyzePixels(pixels)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    /** Pure and testable; each pixel is ARGB. Luma uses the perceptual Rec. 709 weights. */
    fun analyzePixels(pixels: IntArray): PhotoStats {
        if (pixels.isEmpty()) return PhotoStats(0.5f, 0.5f, 0.5f, 0f)
        val counts = lumaCounts(pixels)
        val count = counts.sum()
        if (count == 0) return PhotoStats(.5f, .5f, .5f, 0f)
        var sum = 0f
        var satSum = 0f
        for (i in pixels.indices) {
            val p = pixels[i]
            if (p ushr 24 == 0) continue
            val r = ((p ushr 16) and 0xFF) / 255f
            val g = ((p ushr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
            sum += y
            val hi = max(r, max(g, b))
            val lo = min(r, min(g, b))
            satSum += if (hi <= 0f) 0f else (hi - lo) / hi
        }
        fun at(fraction: Float): Float {
            var rank = (fraction * (count - 1)).toInt()
            for (i in counts.indices) {
                rank -= counts[i]
                if (rank < 0) return i / 255f
            }
            return 1f
        }
        return PhotoStats(
            meanLuma = sum / count,
            p10Luma = at(0.10f),
            p90Luma = at(0.90f),
            meanSaturation = satSum / count,
        )
    }
}

object EditLooks {
    private fun look(
        name: String,
        description: String,
        vararg values: Pair<AdjustParam, Float>,
    ): EditLook {
        var adjustments = Adjustments.Neutral
        for ((param, value) in values) adjustments = adjustments.with(param, value)
        return EditLook(name, description, adjustments)
    }

    val Original = EditLook("Original", "No adjustment", Adjustments.Neutral)

    val Warm =
        look(
            "Warm",
            "A little sunlight in the shadows",
            AdjustParam.Warmth to 0.18f,
            AdjustParam.Exposure to 0.03f,
            AdjustParam.Saturation to 0.06f,
        )

    val Clear =
        look(
            "Clear",
            "Open shadows, clean colour",
            AdjustParam.Contrast to 0.12f,
            AdjustParam.Vibrance to 0.14f,
            AdjustParam.Sharpness to 0.12f,
        )

    val Film =
        look(
            "Film",
            "Soft contrast, warm highlights",
            AdjustParam.Contrast to -0.08f,
            AdjustParam.Shadows to 0.14f,
            AdjustParam.Warmth to 0.10f,
            AdjustParam.Saturation to -0.12f,
            AdjustParam.Vignette to 0.14f,
        )

    val Fade =
        look(
            "Fade",
            "Muted and airy",
            AdjustParam.Contrast to -0.16f,
            AdjustParam.Highlights to -0.10f,
            AdjustParam.Saturation to -0.22f,
        )

    val Mono =
        look(
            "Mono",
            "Colour removed, detail kept",
            AdjustParam.Saturation to -1f,
            AdjustParam.Contrast to 0.16f,
            AdjustParam.Sharpness to 0.08f,
        )

    val Noir =
        look(
            "Noir",
            "Deep blacks, strong frame",
            AdjustParam.Saturation to -1f,
            AdjustParam.Contrast to 0.30f,
            AdjustParam.Shadows to -0.16f,
            AdjustParam.Vignette to 0.28f,
        )

    val Vivid =
        look(
            "Vivid",
            "More colour, without a tint",
            AdjustParam.Saturation to 0.18f,
            AdjustParam.Vibrance to 0.20f,
            AdjustParam.Contrast to 0.10f,
        )

    val fixed: List<EditLook> = listOf(Original, Warm, Clear, Film, Fade, Mono, Noir, Vivid)

    /**
     * A measured starting point, not a model result. Every value is bounded and explainable:
     * underexposed photos get exposure and shadow lift, flat photos get contrast, dull photos get
     * vibrance. A balanced photo returns a near-neutral look and says so.
     */
    fun auto(stats: PhotoStats): EditLook {
        val exposure = ((0.47f - stats.meanLuma) * 1.4f).coerceIn(-0.20f, 0.28f)
        val contrast = ((0.50f - stats.contrastSpread) * 0.8f).coerceIn(0f, 0.22f)
        val shadows = ((0.38f - stats.meanLuma) * 0.8f).coerceIn(0f, 0.28f)
        val highlights = ((0.62f - stats.meanLuma) * 0.7f).coerceIn(-0.22f, 0f)
        val vibrance = ((0.30f - stats.meanSaturation) * 0.9f).coerceIn(0f, 0.18f)
        val balanced =
            exposure in -0.02f..0.02f &&
                contrast < 0.02f &&
                shadows < 0.02f &&
                highlights > -0.02f &&
                vibrance < 0.02f
        val description =
            when {
                balanced -> "Already balanced"
                shadows > .08f -> "Lifts shadows and brightens the midtones"
                highlights < -.02f -> "Softens highlights and reduces exposure"
                contrast > .08f -> "Adds contrast to flat light"
                vibrance > .08f -> "Brings out muted colour"
                else -> "Balances exposure"
            }
        return EditLook(
            name = "Auto",
            description = description,
            values =
                Adjustments.Neutral.with(AdjustParam.Exposure, exposure)
                    .with(AdjustParam.Contrast, contrast)
                    .with(AdjustParam.Shadows, shadows)
                    .with(AdjustParam.Highlights, highlights)
                    .with(AdjustParam.Vibrance, vibrance),
            measured = true,
        )
    }
}

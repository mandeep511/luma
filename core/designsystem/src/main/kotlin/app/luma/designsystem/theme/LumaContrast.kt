package app.luma.designsystem.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * WCAG 2.x contrast math. Pure functions, usable from JVM unit tests and from runtime guards such
 * as [LumaColors.withAccent]. Translucent foregrounds are composited over the background first,
 * which is how they render.
 */
object LumaContrast {

    /** Minimum for body text (WCAG 1.4.3 AA). */
    const val TEXT = 4.5f
    /**
     * Minimum for large text (18sp regular / 14sp bold and up) and for UI boundaries (WCAG 1.4.11).
     */
    const val LARGE_TEXT_OR_UI = 3.0f

    fun relativeLuminance(color: Color): Float {
        fun channel(c: Float): Double {
            val v = c.toDouble()
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return (0.2126 * channel(color.red) +
                0.7152 * channel(color.green) +
                0.0722 * channel(color.blue))
            .toFloat()
    }

    fun ratio(foreground: Color, background: Color): Float {
        val fg = if (foreground.alpha < 1f) foreground.compositeOver(background) else foreground
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(background)
        return (max(l1, l2) + 0.05f) / (min(l1, l2) + 0.05f)
    }
}

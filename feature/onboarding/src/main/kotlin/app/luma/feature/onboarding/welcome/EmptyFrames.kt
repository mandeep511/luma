package app.luma.feature.onboarding.welcome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.ui.OnboardingTokens

/** Colours for an empty frame, resolved once per theme from semantic tokens. */
@Immutable
internal class EmptyFrameColors(
    val frame: Color,
    val mat: Color,
    val bevel: Color,
    val edge: Color,
    val shadow: Color,
    val ink: Color,
    val light: Color,
    val sweep: Color,
    val dark: Boolean,
)

@Composable
internal fun rememberEmptyFrameColors(): EmptyFrameColors {
    val c = LumaTheme.colors
    val frame = OnboardingTokens.wallFrame
    val mat = OnboardingTokens.wallMat
    val sweep = OnboardingTokens.exposure
    return remember(c, frame, mat, sweep) {
        EmptyFrameColors(
            frame = frame,
            mat = mat,
            bevel = c.divider,
            edge = c.edgeHighlight,
            shadow = c.shadow,
            ink = c.content,
            light = c.accent,
            sweep = sweep,
            dark = c.isDark,
        )
    }
}

/**
 * Draws one empty frame: `wallFrame` surface (r3), a 7dp border, the inner `wallMat` with a
 * hairline bevel, a light warm shadow (light theme) or a 1dp edge highlight (dark theme).
 *
 * [ink] is created once by the caller inside `drawWithCache`, so a frame costs no allocation.
 */
internal fun DrawScope.drawEmptyFrame(
    outer: Rect,
    colors: EmptyFrameColors,
    alpha: Float,
    ink: FrameInk,
    unit: Float = 1f,
) {
    if (alpha <= 0f) return
    val r = 3.dp.toPx() * unit
    val border = 7.dp.toPx() * unit
    val corner = CornerRadius(r, r)
    if (!colors.dark) {
        // 0 1 0 ink 4%: a crisp contact line under the frame.
        drawRoundRect(
            color = colors.ink,
            topLeft = Offset(outer.left, outer.top + 1.dp.toPx()),
            size = outer.size,
            cornerRadius = corner,
            alpha = 0.04f * alpha,
        )
        // The soft umber drop, drawn with the frame fill in one native call.
        ink.paint.color = colors.frame.copy(alpha = alpha).toArgb()
        ink.paint.setShadowLayer(
            12.dp.toPx() * unit,
            0f,
            9.dp.toPx() * unit,
            colors.shadow.copy(alpha = 0.22f * alpha).toArgb(),
        )
        drawIntoCanvas {
            it.nativeCanvas.drawRoundRect(
                outer.left,
                outer.top,
                outer.right,
                outer.bottom,
                r,
                r,
                ink.paint,
            )
        }
    } else {
        drawRoundRect(
            color = colors.frame,
            topLeft = outer.topLeft,
            size = outer.size,
            cornerRadius = corner,
            alpha = alpha,
        )
    }
    val inset = border
    val matTopLeft = Offset(outer.left + inset, outer.top + inset)
    val matSize = Size(outer.width - inset * 2f, outer.height - inset * 2f)
    val matCorner = CornerRadius(1.dp.toPx(), 1.dp.toPx())
    drawRoundRect(colors.mat, matTopLeft, matSize, matCorner, alpha = alpha)
    val hair = 1.dp.toPx()
    drawRoundRect(
        colors.bevel,
        matTopLeft,
        matSize,
        matCorner,
        style = ink.hairline,
        alpha = 0.9f * alpha,
    )
    if (colors.dark) {
        val h = hair / 2f
        drawRoundRect(
            colors.edge,
            Offset(outer.left + h, outer.top + h),
            Size(outer.width - hair, outer.height - hair),
            corner,
            style = ink.hairline,
            alpha = alpha,
        )
    }
}

/** Draw-time objects for [drawEmptyFrame]. Create once inside `drawWithCache`. */
internal class FrameInk(hairlinePx: Float) {
    val paint =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
    val hairline = Stroke(width = hairlinePx)
}

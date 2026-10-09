package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/*
 * AI in Luma has no colour of its own (no "AI purple", no gradients, no glow). It's marked by
 * the bronze sparkle glyph plus explicit words: "Generated preview", "Review before applying",
 * "Optional". Generated pixels are always labelled where they're shown (spec).
 */

/** The sparkle glyph in accent. Decorative unless [contentDescription] is given. */
@Composable
fun LumaAiSparkle(
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    contentDescription: String? = null,
) {
    LumaIcon(
        LumaIcons.Sparkle,
        contentDescription,
        modifier,
        tint = LumaTheme.colors.accent,
        size = size,
    )
}

/**
 * In-app chip marking a generated derivative (mock 20). It's UI chrome drawn over the preview in
 * Luma only: there is never a visible "Generated" mark burned into the image pixels or added to
 * exports, so the indicator lives in this chip and in Details. Caption sans, not serif
 * (conflict #1), on a near-opaque sand pill so it stays readable over any pixels.
 */
@Composable
fun LumaGeneratedLabel(
    modifier: Modifier = Modifier,
    text: String = "Generated preview",
) {
    val colors = LumaTheme.colors
    Row(
        modifier
            .background(colors.accentContainer.copy(alpha = 0.92f), LumaTheme.shapes.pill)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = text },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIcon(LumaIcons.Sparkle, null, tint = colors.accent, size = 14.dp)
        Spacer(Modifier.width(6.dp))
        LumaText(
            text,
            style = LumaTheme.typography.caption,
            color = colors.onAccentContainer,
            maxLines = 1,
        )
    }
}

/**
 * Optional AI entry (mock 16 "Preview with AI", board 06 "Suggest frame / Review before applying"):
 * sparkle, title, optional supporting text, chevron, in an outlined card. [dashed] gives the
 * board's dashed outline for "suggestion, not yet applied".
 */
@Composable
fun LumaAiSuggestion(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    dashed: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.control
    val line = colors.outline
    val radius = LumaTheme.shapes.controlRadius
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .drawWithCache {
                val w = 1.dp.toPx()
                val r = CornerRadius(radius.toPx())
                val stroke =
                    Stroke(
                        width = w,
                        pathEffect =
                            if (dashed)
                                PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                            else null,
                    )
                onDrawBehind {
                    drawRoundRect(
                        line,
                        Offset(w / 2f, w / 2f),
                        Size(size.width - w, size.height - w),
                        r,
                        style = stroke,
                    )
                }
            }
            .lumaClickable(shape = shape, enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaAiSparkle(size = 24.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            LumaText(
                title,
                style = LumaTheme.typography.title,
                color = if (enabled) colors.content else colors.contentDisabled,
            )
            if (supporting != null)
                LumaText(
                    supporting,
                    style = LumaTheme.typography.body,
                    color = colors.contentSecondary,
                )
        }
        LumaIcon(LumaIcons.ChevronRight, null, tint = colors.contentSecondary, size = 22.dp)
    }
}

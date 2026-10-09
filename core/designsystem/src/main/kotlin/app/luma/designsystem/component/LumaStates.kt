package app.luma.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaSkeleton
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/**
 * What a non-content state means. The spec requires these to look and read differently: "no
 * results" isn't "still indexing", and "SD card out" isn't "deleted".
 */
enum class LumaStateKind {
    Empty,
    Partial,
    Unavailable,
    Error,
}

/**
 * Empty / partial / unavailable / error state (board 07 G): icon in a 64dp well, serif headline,
 * one plain sentence, and at most one action that says exactly what it does. Error states offer
 * retry at the smallest scope (spec), never a dead end.
 */
@Composable
fun LumaStatePanel(
    kind: LumaStateKind,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    icon: ImageVector = defaultIcon(kind),
    action: (@Composable () -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    val (well, glyph) =
        when (kind) {
            LumaStateKind.Error -> colors.errorContainer to colors.error
            LumaStateKind.Partial -> colors.accentContainer to colors.accent
            LumaStateKind.Empty,
            LumaStateKind.Unavailable -> colors.accentContainer to colors.content
        }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LumaIconWell(icon, size = 64.dp, container = well, tint = glyph)
        LumaText(
            title,
            style = LumaTheme.typography.headline,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        if (body != null) {
            LumaText(
                body,
                style = LumaTheme.typography.body,
                color = colors.contentSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = LumaTheme.layout.maxTextWidth),
            )
        }
        if (action != null) {
            Spacer(Modifier.height(4.dp))
            action()
        }
    }
}

private fun defaultIcon(kind: LumaStateKind): ImageVector =
    when (kind) {
        LumaStateKind.Empty -> LumaIcons.Search
        LumaStateKind.Partial -> LumaIcons.Sparkle
        LumaStateKind.Unavailable -> LumaIcons.CloudOff
        LumaStateKind.Error -> LumaIcons.Alert
    }

/**
 * Inline notice for partial results (search during indexing): ring with real progress, a plain
 * explanation, optional action. Shown above results that are still useful.
 */
@Composable
fun LumaPartialNotice(
    text: String,
    progress: Float,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) = LumaPartialNotice(text, { progress }, modifier, action)

/** Streaming form: [progress] is read in the ring's draw only, so ticks never recompose the row. */
@Composable
fun LumaPartialNotice(
    text: String,
    progress: () -> Float,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaProgressRing(progress = progress, size = 18.dp, color = LumaTheme.colors.success)
        Spacer(Modifier.width(10.dp))
        LumaText(
            text,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.weight(1f),
        )
        if (action != null) action()
    }
}

/** Placeholder tile using the shared shimmer clock. */
@Composable
fun LumaSkeletonTile(modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(1f).lumaSkeleton(LumaTheme.shapes.gridTile))
}

/** Placeholder text bar. */
@Composable
fun LumaSkeletonLine(modifier: Modifier = Modifier, width: Dp = 96.dp, height: Dp = 10.dp) {
    Box(modifier.width(width).height(height).lumaSkeleton(LumaTheme.shapes.pill))
}

/**
 * Loading grid (board 07 F) for small fixed areas (cards, previews). For the main timeline use
 * [LumaMediaTile] with a null painter in the real lazy grid, so no layout swap happens on load.
 */
@Composable
fun LumaSkeletonGrid(
    modifier: Modifier = Modifier,
    columns: Int = LumaTheme.layout.photoGrid.columns,
    rows: Int = 2,
    withLabels: Boolean = false,
) {
    val grid = LumaTheme.layout.photoGrid
    Column(
        modifier.padding(horizontal = grid.outerInset),
        verticalArrangement = Arrangement.spacedBy(grid.gutter),
    ) {
        repeat(rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(grid.gutter)) {
                repeat(columns) {
                    Column(Modifier.weight(1f)) {
                        LumaSkeletonTile(Modifier.fillMaxWidth())
                        if (withLabels) {
                            Spacer(Modifier.height(8.dp))
                            LumaSkeletonLine(Modifier.fillMaxWidth(0.8f))
                            Spacer(Modifier.height(6.dp))
                            LumaSkeletonLine(Modifier.fillMaxWidth(0.5f))
                        }
                    }
                }
            }
        }
    }
}

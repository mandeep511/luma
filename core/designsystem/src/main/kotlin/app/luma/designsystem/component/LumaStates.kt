package app.luma.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaSkeleton
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.ceil
import kotlin.math.min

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

/** Corner and grid geometry of [LumaStateMaterial.Frames]: the surface's own grid. */
enum class FrameShape {
    /** Photo grid geometry (All, Folder, Search): photo-grid gutter and inset, tile radius. */
    GridTile,
    /** Cover geometry (People, Wardrobe): cover-grid gutter and inset, card radius. */
    Cover,
}

/**
 * What sits above a [LumaStatePanel]'s copy (docs/design/empty-edge-states.md section 3.1). Frames
 * are decorative: hidden from accessibility, drawn by one node, and dropped at font scale 2.0 (the
 * panel becomes [None], "Ink").
 */
@Immutable
sealed interface LumaStateMaterial {
    /** Today's 64dp icon well: compact inline panels and side panes. */
    data object IconWell : LumaStateMaterial

    /** Ink: copy only. */
    data object None : LumaStateMaterial

    /**
     * Empty square frames in the surface's own grid geometry, faded out toward the copy.
     * [emphasiseFirst] outlines the first frame in the selection stroke ("the first photo goes
     * here").
     */
    data class Frames(
        val cells: Int,
        val columns: Int,
        val shape: FrameShape = FrameShape.GridTile,
        val emphasiseFirst: Boolean = false,
    ) : LumaStateMaterial

    /** One frame, 220dp wide, at [aspect] (width / height; 0.75f is the 3:4 reference photo). */
    data class SingleFrame(val aspect: Float) : LumaStateMaterial
}

/** Where a [LumaStatePanel]'s copy sits. */
enum class LumaStatePlacement {
    /** Centered column (today): cards, side panes at Medium width and wider, list panes. */
    Centered,
    /**
     * Full-screen states: the panel fills its bounds, the material takes the top, and the copy block
     * sits start-aligned at the bottom with 24dp margins and a 40dp bottom gap. When the dock is
     * present, add the dock's height and offset as bottom padding on the modifier.
     */
    LowerStart,
}

/**
 * Empty / partial / unavailable / error state (board 07 G): material above, serif headline, one
 * plain sentence, a primary action and an optional quiet secondary one. Error states offer retry at
 * the smallest scope (spec), never a dead end.
 *
 * The defaults ([LumaStateMaterial.IconWell], [LumaStatePlacement.Centered], no secondary) draw
 * exactly today's panel. TalkBack order: headline (heading), body, primary, secondary; frames are
 * skipped. The panel is static: frame strokes are cached per size in one draw node and the fade
 * mask is one `DstIn` gradient on a single offscreen layer.
 *
 * @param action primary action, usually a [LumaButton].
 * @param secondaryAction quiet action beside the primary, usually `LumaButton(style = Text)`. The
 *   row wraps at large font scales; the secondary then sits on its own line with the same
 *   alignment.
 * @param material what sits above the copy; see [LumaStateMaterial].
 * @param placement [LumaStatePlacement.LowerStart] for full-screen states.
 */
@Composable
fun LumaStatePanel(
    kind: LumaStateKind,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    icon: ImageVector = defaultIcon(kind),
    action: (@Composable () -> Unit)? = null,
    secondaryAction: (@Composable () -> Unit)? = null,
    material: LumaStateMaterial = LumaStateMaterial.IconWell,
    placement: LumaStatePlacement = LumaStatePlacement.Centered,
) {
    // At font scale 2.0 the copy needs the room: frames go and the panel is Ink (section 4).
    val resolved =
        if (LocalDensity.current.fontScale >= 2f && material.isFrames()) LumaStateMaterial.None
        else material
    when (placement) {
        LumaStatePlacement.Centered ->
            CenteredPanel(kind, title, modifier, body, icon, action, secondaryAction, resolved)
        LumaStatePlacement.LowerStart ->
            LowerStartPanel(kind, title, modifier, body, icon, action, secondaryAction, resolved)
    }
}

private fun LumaStateMaterial.isFrames() =
    this is LumaStateMaterial.Frames || this is LumaStateMaterial.SingleFrame

@Composable
private fun CenteredPanel(
    kind: LumaStateKind,
    title: String,
    modifier: Modifier,
    body: String?,
    icon: ImageVector,
    action: (@Composable () -> Unit)?,
    secondaryAction: (@Composable () -> Unit)?,
    material: LumaStateMaterial,
) {
    val colors = LumaTheme.colors
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (material) {
            LumaStateMaterial.IconWell -> StateIconWell(kind, icon)
            LumaStateMaterial.None -> Unit
            is LumaStateMaterial.Frames ->
                StateFrames(
                    material,
                    Modifier.widthIn(max = CompactFramesWidth)
                        .fillMaxWidth()
                        .aspectRatio(framesAspect(material)),
                )
            is LumaStateMaterial.SingleFrame ->
                StateFrames(
                    material,
                    Modifier.width(SingleFrameWidth)
                        .aspectRatio(material.aspect.coerceAtLeast(MinAspect)),
                )
        }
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
        if (action != null || secondaryAction != null) {
            Spacer(Modifier.height(4.dp))
            if (secondaryAction == null) action?.invoke()
            else StateActions(action, secondaryAction, Alignment.CenterHorizontally)
        }
    }
}

@Composable
private fun LowerStartPanel(
    kind: LumaStateKind,
    title: String,
    modifier: Modifier,
    body: String?,
    icon: ImageVector,
    action: (@Composable () -> Unit)?,
    secondaryAction: (@Composable () -> Unit)?,
    material: LumaStateMaterial,
) {
    Column(modifier.fillMaxSize()) {
        // The material takes the height the copy leaves. At large font scales the copy grows
        // upward and the material (with its mask) shrinks, so the actions never leave the fold.
        when (material) {
            is LumaStateMaterial.Frames ->
                StateFrames(material, Modifier.fillMaxWidth().weight(1f).clipToBounds())
            is LumaStateMaterial.SingleFrame ->
                Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                    StateFrames(
                        material,
                        Modifier.padding(horizontal = LowerStartMargin, vertical = 24.dp)
                            .width(SingleFrameWidth)
                            .aspectRatio(material.aspect.coerceAtLeast(MinAspect)),
                    )
                }
            LumaStateMaterial.IconWell,
            LumaStateMaterial.None -> Spacer(Modifier.weight(1f))
        }
        Column(
            Modifier.padding(
                    start = LowerStartMargin,
                    end = LowerStartMargin,
                    bottom = LowerStartBottom,
                )
                .widthIn(max = LumaTheme.layout.maxTextWidth)
        ) {
            if (material == LumaStateMaterial.IconWell) {
                StateIconWell(kind, icon)
                Spacer(Modifier.height(16.dp))
            }
            LumaText(
                title,
                style = LumaTheme.typography.headline,
                modifier = Modifier.semantics { heading() },
            )
            if (body != null) {
                Spacer(Modifier.height(8.dp))
                LumaText(
                    body,
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
            if (action != null || secondaryAction != null) {
                Spacer(Modifier.height(20.dp))
                StateActions(action, secondaryAction, Alignment.Start)
            }
        }
    }
}

@Composable
private fun StateActions(
    action: (@Composable () -> Unit)?,
    secondaryAction: (@Composable () -> Unit)?,
    alignment: Alignment.Horizontal,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp, alignment),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        action?.invoke()
        secondaryAction?.invoke()
    }
}

@Composable
private fun StateIconWell(kind: LumaStateKind, icon: ImageVector) {
    val colors = LumaTheme.colors
    val (well, glyph) =
        when (kind) {
            LumaStateKind.Error -> colors.errorContainer to colors.error
            LumaStateKind.Partial -> colors.accentContainer to colors.accent
            LumaStateKind.Empty,
            LumaStateKind.Unavailable -> colors.accentContainer to colors.content
        }
    LumaIconWell(icon, size = 64.dp, container = well, tint = glyph)
}

private val CompactFramesWidth = 240.dp
private val SingleFrameWidth = 220.dp
private val LowerStartMargin = 24.dp
private val LowerStartBottom = 40.dp
private const val MinAspect = 0.1f

/** Square cells; gutters are small next to a cell, so the block is close to columns : rows. */
private fun framesAspect(f: LumaStateMaterial.Frames): Float {
    val cols = f.columns.coerceAtLeast(1)
    val rows = ceil(f.cells.coerceAtLeast(1) / cols.toFloat())
    return cols / rows
}

/** Vertical fade: 100% at the top, 65% at 40%, gone by 78% (section 4). */
private val FrameMask =
    arrayOf(
        0f to Color.Black,
        0.4f to Color.Black.copy(alpha = 0.65f),
        0.78f to Color.Transparent,
        1f to Color.Transparent,
    )

/**
 * Decorative frames for [LumaStateMaterial.Frames] and [LumaStateMaterial.SingleFrame]: one
 * Spacer, stroke geometry and mask brush cached per size, masked by one `DstIn` gradient on a
 * single offscreen layer. Hidden from accessibility.
 */
@Composable
private fun StateFrames(material: LumaStateMaterial, modifier: Modifier) {
    val colors = LumaTheme.colors
    val layout = LumaTheme.layout
    val shapes = LumaTheme.shapes
    val frames = material as? LumaStateMaterial.Frames
    val spec = if (frames?.shape == FrameShape.Cover) layout.coverGrid else layout.photoGrid
    val radius =
        if (frames == null || frames.shape == FrameShape.Cover) shapes.cardRadius
        else shapes.gridTileRadius
    val stroke = colors.divider
    val emphasis = colors.selectionStroke
    Spacer(
        modifier
            .clearAndSetSemantics {}
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val sw = 1.dp.toPx()
                val half = sw / 2f
                val r = CornerRadius(radius.toPx())
                val line = Stroke(sw)
                val fade = Brush.verticalGradient(*FrameMask, startY = 0f, endY = size.height)
                if (frames == null) {
                    val frameSize = Size(size.width - sw, size.height - sw)
                    onDrawBehind {
                        drawRoundRect(stroke, Offset(half, half), frameSize, r, line)
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    }
                } else {
                    val cols = frames.columns.coerceAtLeast(1)
                    val inset = spec.outerInset.toPx()
                    val gutter = spec.gutter.toPx()
                    val cell = (size.width - inset * 2f - gutter * (cols - 1)) / cols
                    val cellSize = Size(cell - sw, cell - sw)
                    // Only frames that start inside the bounds are drawn.
                    val rows =
                        if (cell <= 0f) 0 else ceil((size.height - inset) / (cell + gutter)).toInt()
                    val drawn = min(frames.cells.coerceAtLeast(0), rows.coerceAtLeast(0) * cols)
                    onDrawBehind {
                        for (i in 0 until drawn) {
                            val x = inset + (i % cols) * (cell + gutter)
                            val y = inset + (i / cols) * (cell + gutter)
                            drawRoundRect(
                                if (i == 0 && frames.emphasiseFirst) emphasis else stroke,
                                Offset(x + half, y + half),
                                cellSize,
                                r,
                                line,
                            )
                        }
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    }
                }
            }
    )
}

private fun defaultIcon(kind: LumaStateKind): ImageVector =
    when (kind) {
        LumaStateKind.Empty -> LumaIcons.Search
        LumaStateKind.Partial -> LumaIcons.Sparkle
        LumaStateKind.Unavailable -> LumaIcons.CloudOff
        LumaStateKind.Error -> LumaIcons.Alert
    }

/**
 * Inline notice for partial results (search during indexing). A [LumaStatusLine] preset: `success`
 * ring with real progress, a plain explanation, optional action. Shown above results that are
 * still useful.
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
    val annotated = remember(text) { AnnotatedString(text) }
    val lead = remember(progress) { LumaStatusLead.Progress(progress, LumaProgressTone.Learning) }
    LumaStatusLine(annotated, lead, modifier, action = action)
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

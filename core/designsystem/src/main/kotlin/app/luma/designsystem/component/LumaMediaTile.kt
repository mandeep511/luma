package app.luma.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LocalLumaTextMeasurer
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.theme.LocalLumaComponents
import app.luma.designsystem.theme.LocalLumaMotion
import app.luma.designsystem.theme.LocalLumaShapes
import app.luma.designsystem.theme.LocalLumaTypography
import app.luma.designsystem.theme.LumaMediaTileColors
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.max
import kotlinx.coroutines.launch

/** Selection state of a tile. [None] = not in selection mode (no badge drawn). */
enum class LumaTileSelection {
    None,
    Unselected,
    Selected,
}

/**
 * Packed, allocation-free badge set: flags in the low 8 bits, video duration (seconds) above. An
 * inline value class over Long, so it's stable, compares by value, and never boxes in the tile hot
 * path.
 */
@Immutable
@JvmInline
value class LumaMediaBadges(val bits: Long) {
    val isVideo: Boolean
        get() = bits and VIDEO != 0L

    val isFavorite: Boolean
        get() = bits and FAVORITE != 0L

    val isBurst: Boolean
        get() = bits and BURST != 0L

    val isUnavailable: Boolean
        get() = bits and UNAVAILABLE != 0L

    val durationSeconds: Int
        get() = (bits ushr 8).toInt()

    companion object {
        private const val VIDEO = 1L
        private const val FAVORITE = 2L
        private const val BURST = 4L
        private const val UNAVAILABLE = 8L
        val None = LumaMediaBadges(0L)

        fun of(
            video: Boolean = false,
            durationSeconds: Int = 0,
            favorite: Boolean = false,
            burst: Boolean = false,
            unavailable: Boolean = false,
        ): LumaMediaBadges {
            var b = 0L
            if (video) b = b or VIDEO
            if (favorite) b = b or FAVORITE
            if (burst) b = b or BURST
            if (unavailable) b = b or UNAVAILABLE
            return LumaMediaBadges(b or (durationSeconds.coerceAtLeast(0).toLong() shl 8))
        }
    }
}

/**
 * The photo grid cell. **Contract for the grid team:**
 *
 * - **One layout node.** The tile is a single `Spacer` carrying two modifier nodes (click and
 *   draw). The image, AA rounded clip, selection inset, outline, check badge, video duration,
 *   favourite and burst glyphs are all drawn directly, with no child layouts.
 * - **Inputs are stable values.** [painter] (compare by reference: remember it per media id),
 *   [selection] (enum), [badges] (packed Long). Pass the same instances and the tile skips.
 *   Lambdas: pass remembered or method-reference callbacks so they compare equal.
 * - **Selection never recomposes the grid.** Toggling one tile recomposes only that tile; its inset
 *   and check pop animate inside the node and invalidate draw only.
 * - **Reuse-safe.** On lazy-item reuse the node snaps (no animation from the previous item's
 *   state).
 * - **Image loading.** Use a cell-sized request (decode at cell px, e.g. Coil `size(cellPx)` with
 *   `rememberAsyncImagePainter`), keyed by media id. While loading, the tile draws the placeholder
 *   fill.
 * - **Scrolling.** Lazy grids place items in their own layers, so scrolling doesn't re-run this
 *   draw. If you write a custom grid, place tiles with `placeRelativeWithLayer`.
 * - Durations are drawn via the theme's shared TextMeasurer (cached by string), so an unchanged
 *   tile does no text work.
 *
 * @param square keep a 1:1 cell (spec). Set false only for fit/full-aspect modes, where the caller
 *   sizes the tile.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LumaMediaTile(
    painter: Painter?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selection: LumaTileSelection = LumaTileSelection.None,
    badges: LumaMediaBadges = LumaMediaBadges.None,
    contentDescription: String? = null,
    onLongClick: (() -> Unit)? = null,
    square: Boolean = true,
) {
    val shape = LumaTheme.shapes.gridTile
    Spacer(
        modifier
            .then(if (square) Modifier.aspectRatio(1f) else Modifier)
            .semantics {
                if (contentDescription != null) this.contentDescription = contentDescription
                role = if (selection == LumaTileSelection.None) Role.Image else Role.Checkbox
                if (selection != LumaTileSelection.None)
                    selected = selection == LumaTileSelection.Selected
            }
            .combinedClickable(
                interactionSource = null,
                indication = LumaIndication(shape),
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .then(MediaTileElement(painter, selection, badges))
    )
}

private data class MediaTileElement(
    val painter: Painter?,
    val selection: LumaTileSelection,
    val badges: LumaMediaBadges,
) : ModifierNodeElement<MediaTileNode>() {
    override fun create() = MediaTileNode(painter, selection, badges)

    override fun update(node: MediaTileNode) = node.update(painter, selection, badges)

    override fun InspectorInfo.inspectableProperties() {
        name = "lumaMediaTile"
        properties["selection"] = selection
        properties["badges"] = badges.bits
    }
}

private class MediaTileNode(
    private var painter: Painter?,
    private var selection: LumaTileSelection,
    private var badges: LumaMediaBadges,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {

    override val shouldAutoInvalidate: Boolean
        get() = false

    /** 0 = not selected, 1 = selected (inset + outline + filled check). */
    private var selected = Animatable(if (selection == LumaTileSelection.Selected) 1f else 0f)
    /** 0 = no badge, 1 = selection mode badge visible. */
    private var modeBadge = Animatable(if (selection == LumaTileSelection.None) 0f else 1f)
    private var justReset = false
    private var strokeDensity = 0f
    private var outlineStroke = Stroke(1f)
    private var ringHalo = Stroke(1f)
    private var ringStroke = Stroke(1f)
    private var imageLayer: GraphicsLayer? = null
    private var durationLayout: TextLayoutResult? = null
    private var durationFor = -1
    private var scrimBrush: Brush? = null
    private var scrimSize = Size.Unspecified

    override fun onAttach() {
        imageLayer = requireGraphicsContext().createGraphicsLayer()
    }

    override fun onDetach() {
        imageLayer?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        imageLayer = null
    }

    /** Lazy-item reuse: drop transient state so the next item never animates from ours. */
    override fun onReset() {
        justReset = true
    }

    fun update(painter: Painter?, selection: LumaTileSelection, badges: LumaMediaBadges) {
        val selectionChanged = selection != this.selection
        val needsRedraw = painter !== this.painter || badges != this.badges
        this.painter = painter
        this.badges = badges
        if (justReset) {
            // A different media item now owns this node: jump straight to its state.
            justReset = false
            this.selection = selection
            selected = Animatable(if (selection == LumaTileSelection.Selected) 1f else 0f)
            modeBadge = Animatable(if (selection == LumaTileSelection.None) 0f else 1f)
            invalidateDraw()
            return
        }
        if (selectionChanged) {
            this.selection = selection
            val motion = currentValueOf(LocalLumaMotion)
            val targetSelected = if (selection == LumaTileSelection.Selected) 1f else 0f
            val targetBadge = if (selection == LumaTileSelection.None) 0f else 1f
            coroutineScope.launch { selected.animateTo(targetSelected, motion.selection) }
            coroutineScope.launch { modeBadge.animateTo(targetBadge, motion.fade) }
        }
        if (needsRedraw || selectionChanged) invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        val colors = currentValueOf(LocalLumaComponents).mediaTile
        val radius = currentValueOf(LocalLumaShapes).gridTileRadius.toPx()
        val sel = selected.value
        val mode = modeBadge.value
        val insetMax = 4.dp.toPx()
        val inset = insetMax * sel.coerceIn(0f, 1.15f)
        if (density != strokeDensity) {
            strokeDensity = density
            outlineStroke = Stroke(2.dp.toPx())
            ringHalo = Stroke(3.dp.toPx())
            ringStroke = Stroke(1.5.dp.toPx())
        }

        // Image (or placeholder), in its own AA-clipped layer so the inset photo keeps round
        // corners.
        val w = size.width - inset * 2f
        val h = size.height - inset * 2f
        val layer = imageLayer
        if (layer != null && w > 0f && h > 0f) {
            layer.clip = true
            layer.setRoundRectOutline(Offset.Zero, Size(w, h), max(0f, radius - inset * 0.5f))
            layer.record(
                this,
                layoutDirection,
                IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
            ) {
                drawRect(colors.placeholder)
                painter?.let { drawCrop(it) }
                if (badges.isUnavailable) drawRect(colors.unavailableVeil)
            }
            translate(inset, inset) { drawLayer(layer) }
        }

        drawContent() // press/hover wash from the indication is drawn by its own node above

        if (badges.isVideo || badges.isBurst || badges.isFavorite) drawMediaBadges(colors)

        if (sel > 0.001f) {
            val sw = 2.dp.toPx()
            drawRoundRect(
                colors.selectionStroke,
                topLeft = Offset(sw / 2f, sw / 2f),
                size = Size(size.width - sw, size.height - sw),
                cornerRadius = CornerRadius(radius),
                style = outlineStroke,
                alpha = sel.coerceIn(0f, 1f),
            )
        }
        if (mode > 0.001f) drawSelectionBadge(colors, sel, mode)
    }

    private fun DrawScope.drawCrop(p: Painter) {
        val src = p.intrinsicSize
        if (src.isUnspecified || src.width <= 0f || src.height <= 0f) {
            with(p) { draw(size) }
            return
        }
        val s = max(size.width / src.width, size.height / src.height)
        val dw = src.width * s
        val dh = src.height * s
        translate((size.width - dw) / 2f, (size.height - dh) / 2f) {
            with(p) { draw(Size(dw, dh)) }
        }
    }

    private fun DrawScope.drawSelectionBadge(colors: LumaMediaTileColors, sel: Float, mode: Float) {
        val d = 24.dp.toPx()
        val m = 8.dp.toPx()
        val c = Offset(m + d / 2f, m + d / 2f)
        val r = d / 2f
        if (sel < 1f) {
            // Empty ring: ivory stroke over a soft dark ring so it reads on bright skies.
            drawCircle(colors.badgeScrim, r, c, alpha = mode * (1f - sel) * 0.6f, style = ringHalo)
            drawCircle(
                colors.badgeRingUnselected,
                r - 0.5f,
                c,
                alpha = mode * (1f - sel),
                style = ringStroke,
            )
        }
        if (sel > 0f) {
            val pop = 0.6f + 0.4f * sel
            scale(pop, pivot = c) {
                drawCircle(colors.badgeFill, r, c, alpha = mode * sel.coerceIn(0f, 1f))
                translate(c.x - r, c.y - r) {
                    scale(d / 24f, pivot = Offset.Zero) {
                        drawPath(
                            Glyphs.check,
                            colors.badgeCheck,
                            alpha = mode * sel.coerceIn(0f, 1f),
                            style = Glyphs.checkStroke,
                        )
                    }
                }
            }
        }
    }

    private fun DrawScope.drawMediaBadges(colors: LumaMediaTileColors) {
        if (scrimSize != size) {
            scrimSize = size
            scrimBrush =
                Brush.radialGradient(
                    0f to colors.badgeScrim,
                    1f to Color.Transparent,
                    center = Offset(size.width, 0f),
                    radius = size.minDimension * 0.55f,
                )
        }
        val m = 6.dp.toPx()
        val glyph = 16.dp.toPx()
        if (badges.isVideo || badges.isBurst) {
            drawRect(scrimBrush!!)
            if (badges.isVideo) {
                val layout = durationText()
                var x = size.width - m
                if (layout != null) {
                    x -= layout.size.width
                    drawText(
                        layout,
                        colors.onMedia,
                        Offset(x, m + (glyph - layout.size.height) / 2f),
                    )
                    x -= 3.dp.toPx()
                }
                translate(x - glyph, m) {
                    scale(glyph / 24f, pivot = Offset.Zero) {
                        drawPath(Glyphs.play, colors.onMedia)
                    }
                }
            } else {
                translate(size.width - m - glyph, m) {
                    scale(glyph / 24f, pivot = Offset.Zero) {
                        drawPath(Glyphs.burst, colors.onMedia, style = Glyphs.lineStroke)
                    }
                }
            }
        }
        if (badges.isFavorite) {
            translate(m, size.height - m - glyph) {
                scale(glyph / 24f, pivot = Offset.Zero) {
                    drawPath(Glyphs.heart, colors.badgeScrim, style = Glyphs.haloStroke)
                    drawPath(Glyphs.heart, colors.onMedia)
                }
            }
        }
    }

    private fun DrawScope.durationText(): TextLayoutResult? {
        val seconds = badges.durationSeconds
        if (seconds <= 0) return null
        if (seconds != durationFor || durationLayout == null) {
            val measurer = currentValueOf(LocalLumaTextMeasurer) ?: return null
            val style = currentValueOf(LocalLumaTypography).badge
            durationLayout =
                measurer.measure(
                    formatDuration(seconds),
                    style,
                    maxLines = 1,
                    density = this,
                    layoutDirection = layoutDirection,
                )
            durationFor = seconds
        }
        return durationLayout
    }

    private fun formatDuration(total: Int): String {
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        val ss = if (s < 10) "0$s" else "$s"
        return if (h > 0) "$h:${if (m < 10) "0$m" else "$m"}:$ss" else "$m:$ss"
    }
}

/** Shared, immutable glyph paths for draw-phase badges (24-unit grid, built once). */
private object Glyphs {
    val check: Path = PathParser().parsePathString("M7 12.4l3.3 3.3L17.2 8.8").toPath()
    val play: Path = PathParser().parsePathString("M7 4.5L19.5 12L7 19.5Z").toPath()
    val heart: Path =
        PathParser()
            .parsePathString(
                "M12 20.2C12 20.2 3.4 15.2 3.4 9.3A4.5 4.5 0 0 1 12 7.2A4.5 4.5 0 0 1 20.6 9.3C20.6 15.2 12 20.2 12 20.2Z"
            )
            .toPath()
    val burst: Path =
        PathParser()
            .parsePathString(
                "M9 8.5H18A1.5 1.5 0 0 1 19.5 10V19A1.5 1.5 0 0 1 18 20.5H9A1.5 1.5 0 0 1 7.5 19V10A1.5 1.5 0 0 1 9 8.5ZM4.5 16V5.5A1.5 1.5 0 0 1 6 4H16.5"
            )
            .toPath()
    val checkStroke = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val lineStroke = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val haloStroke = Stroke(width = 2.5f, join = StrokeJoin.Round)
}

/**
 * Standalone selection check (person and item cards, mock 12): ivory badge with ink check when
 * selected, ivory ring otherwise. Shares geometry with the tile badge.
 */
@Composable
fun LumaSelectionCheck(
    selected: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    val colors = LumaTheme.components.mediaTile
    Spacer(
        modifier.size(size).drawBehind {
            val r = this.size.minDimension / 2f
            if (selected) {
                drawCircle(colors.badgeFill, r)
                drawCircle(colors.selectionStroke, r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                scale(this.size.width / 24f, pivot = Offset.Zero) {
                    drawPath(Glyphs.check, colors.badgeCheck, style = Glyphs.checkStroke)
                }
            } else {
                drawCircle(colors.badgeScrim, r, alpha = 0.6f, style = Stroke(3.dp.toPx()))
                drawCircle(colors.badgeRingUnselected, r - 0.5f, style = Stroke(1.5.dp.toPx()))
            }
        }
    )
}

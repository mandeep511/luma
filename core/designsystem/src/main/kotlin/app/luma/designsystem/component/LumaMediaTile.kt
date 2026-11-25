package app.luma.designsystem.component

import androidx.compose.animation.core.animate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.BrushPainter
import androidx.compose.ui.graphics.painter.ColorPainter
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
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LocalLumaTextMeasurer
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.theme.LocalLumaColors
import app.luma.designsystem.theme.LocalLumaComponents
import app.luma.designsystem.theme.LocalLumaMotion
import app.luma.designsystem.theme.LocalLumaShapes
import app.luma.designsystem.theme.LocalLumaTypography
import app.luma.designsystem.theme.LumaColors
import app.luma.designsystem.theme.LumaMediaTileColors
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.max
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

    /** A display-only photo included from the same moment as a person's recognised photos. */
    val isNearby: Boolean
        get() = bits and NEARBY != 0L

    val durationSeconds: Int
        get() = (bits ushr 8).toInt()

    companion object {
        private const val VIDEO = 1L
        private const val FAVORITE = 2L
        private const val BURST = 4L
        private const val UNAVAILABLE = 8L
        private const val NEARBY = 16L
        val None = LumaMediaBadges(0L)

        fun of(
            video: Boolean = false,
            durationSeconds: Int = 0,
            favorite: Boolean = false,
            burst: Boolean = false,
            unavailable: Boolean = false,
            nearby: Boolean = false,
        ): LumaMediaBadges {
            var b = 0L
            if (video) b = b or VIDEO
            if (favorite) b = b or FAVORITE
            if (burst) b = b or BURST
            if (unavailable) b = b or UNAVAILABLE
            if (nearby) b = b or NEARBY
            return LumaMediaBadges(b or (durationSeconds.coerceAtLeast(0).toLong() shl 8))
        }
    }
}

/** Where an unavailable item lives; picks the badge glyph and the default description. */
enum class LumaTileSource {
    SdCard,
    Usb,
    Cloud,
}

/** What a [LumaTileState] shows (docs/design/empty-edge-states.md section 3.3). */
enum class LumaTileStateKind {
    /** As today. */
    Normal,
    /** Cached thumbnail under a `canvas` veil plus a source badge, bottom-start. */
    SourceUnavailable,
    /** `surface` fill, divider stroke, file glyph and the file name. Never a broken-image icon. */
    Unreadable,
    /** 72% alpha: search "Closest" matches, still openable. */
    Faint,
    /** No image, a 1dp divider stroke only; decorative and hidden from accessibility. */
    Frame,
}

/**
 * Per-item tile state, packed into an Int (kind in bits 0-3, source in bits 4-7, emphasis in bit
 * 8): stable, compared by value, and free to pass in the grid hot path.
 */
@Immutable
@JvmInline
value class LumaTileState internal constructor(internal val bits: Int) {
    val kind: LumaTileStateKind
        get() = LumaTileStateKind.entries[bits and 0xF]

    /** Meaningful for [LumaTileStateKind.SourceUnavailable] only. */
    val source: LumaTileSource
        get() = LumaTileSource.entries[(bits ushr 4) and 0xF]

    /** A [LumaTileStateKind.Frame] outlined in `selectionStroke` ("the first photo goes here"). */
    val isEmphasised: Boolean
        get() = bits and EMPHASIS != 0

    /** Whether the painter's image is drawn at all. */
    internal val showsImage: Boolean
        get() =
            when (kind) {
                LumaTileStateKind.Unreadable,
                LumaTileStateKind.Frame -> false
                else -> true
            }

    override fun toString(): String = "LumaTileState($kind, $source, emphasised=$isEmphasised)"

    companion object {
        private const val EMPHASIS = 1 shl 8
        val Normal = LumaTileState(LumaTileStateKind.Normal.ordinal)
        /** Pass the file name as `fileName` on [LumaMediaTile]. */
        val Unreadable = LumaTileState(LumaTileStateKind.Unreadable.ordinal)
        val Faint = LumaTileState(LumaTileStateKind.Faint.ordinal)
        val Frame = LumaTileState(LumaTileStateKind.Frame.ordinal)
        val FrameEmphasised = LumaTileState(LumaTileStateKind.Frame.ordinal or EMPHASIS)

        fun sourceUnavailable(source: LumaTileSource = LumaTileSource.SdCard): LumaTileState =
            LumaTileState(LumaTileStateKind.SourceUnavailable.ordinal or (source.ordinal shl 4))
    }
}

/** Default for [LumaMediaTile]'s `alpha`: a shared instance, so default callers compare equal. */
val LumaTileOpaque: () -> Float = { 1f }

/** Default for [LumaMediaTile]'s `hidden`: a shared instance, so default callers compare equal. */
val LumaTileShown: () -> Boolean = { false }

/** English fallback when the caller passes no `stateDescription` (pass a localised one). */
private fun defaultStateDescription(state: LumaTileState): String? =
    when (state.kind) {
        LumaTileStateKind.SourceUnavailable ->
            when (state.source) {
                LumaTileSource.SdCard -> "On SD card, unavailable"
                LumaTileSource.Usb -> "On USB storage, unavailable"
                LumaTileSource.Cloud -> "In the cloud, unavailable"
            }
        LumaTileStateKind.Unreadable -> "Can't be opened"
        else -> null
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
 * - **States** ([state]) are drawn by the same node: no extra layout, layer or allocation. A state
 *   change on a visible tile animates only the source veil and badge alpha (180ms, 120ms reduced),
 *   in draw; lazy reuse snaps. State is never colour alone: the badge, glyph and the content
 *   description carry it.
 *
 * @param square keep a 1:1 cell (spec). Set false only for fit/full-aspect modes, where the caller
 *   sizes the tile.
 * @param state per-item state; see [LumaTileStateKind].
 * @param fileName drawn (ellipsised) by [LumaTileState.Unreadable]; compared by reference.
 * @param stateDescription appended to [contentDescription] for TalkBack ("On SD card, unavailable",
 *   "Can't be opened"). Null uses an English default; pass a localised string.
 * @param alpha whole-tile alpha read in draw only (viewer shared-element hand-off, onboarding ghost
 *   tiles): a changing value invalidates draw, never composition. Pass a remembered lambda; the
 *   default [LumaTileOpaque] is shared.
 * @param hidden the shared-element hole (motion.md 8a): while true the tile draws nothing (no
 *   image, badges or wash) but keeps its layout, semantics and click, so the grid never reflows and
 *   the tile is tappable from the frame the photo lands. The value is read in draw; because this
 *   node disables automatic draw invalidation for performance, the grid also keys the tile's hidden
 *   lambda on the hole value in composition, so clearing the hole always redraws the tile. Default
 *   [LumaTileShown].
 * @param selectionRevealDelayMillis delay before this tile's empty selection ring fades in when
 *   selection mode starts, so focus spreads outward from the finger
 *   ([app.luma.designsystem.theme.LumaLens.rippleDelayMillis] of the tile's distance from the
 *   long-pressed tile). Ignored on lazy reuse (off-screen tiles get rings at once).
 * @param sweepSelection the shared progress of a day sweep (the date header taking or dropping the
 *   whole day), read in draw: 0..1 drives this tile's ring, inset and check instead of its own
 *   settlement spring, or [Float.NaN] when the tile keeps its spring. One shared clock over many
 *   tiles is what makes a whole day arrive as one 160 ms sweep; nothing here animates layout.
 *
 * Lens motion (motion.md 8f): press feedback is a warm wash with fixed photo bounds, so a viewer
 * flight starts at the image's actual drawn rect. Selection never changes those bounds: the photo
 * stays full-bleed (the grid does not move when selection mode opens) and the outline ring closes
 * from 118% on [app.luma.designsystem.theme.LumaSprings.lock] with the check from 0.8 to 1; a
 * favourite heart locks on (0.6 to 1). Under reduced motion they all appear at once.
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
    state: LumaTileState = LumaTileState.Normal,
    fileName: String? = null,
    stateDescription: String? = null,
    alpha: () -> Float = LumaTileOpaque,
    hidden: () -> Boolean = LumaTileShown,
    selectionRevealDelayMillis: Int = 0,
    sweepSelection: (() -> Float)? = null,
) {
    val shape = LumaTheme.shapes.gridTile
    val indication = remember(shape) { LumaIndication(shape) }
    Spacer(
        modifier
            .then(if (square) Modifier.aspectRatio(1f) else Modifier)
            .semantics {
                if (state.kind == LumaTileStateKind.Frame) {
                    // Decorative placeholder: skipped by TalkBack.
                    hideFromAccessibility()
                    return@semantics
                }
                val extra = stateDescription ?: defaultStateDescription(state)
                val base =
                    contentDescription
                        ?: if (state.kind == LumaTileStateKind.Unreadable) fileName else null
                val description =
                    when {
                        extra == null -> base
                        base == null -> extra
                        else -> "$base, $extra"
                    }
                if (description != null) this.contentDescription = description
                role = if (selection == LumaTileSelection.None) Role.Image else Role.Checkbox
                if (selection != LumaTileSelection.None)
                    selected = selection == LumaTileSelection.Selected
            }
            .combinedClickable(
                interactionSource = null,
                indication = indication,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .then(
                MediaTileElement(
                    painter,
                    selection,
                    badges,
                    state,
                    fileName,
                    alpha,
                    hidden,
                    selectionRevealDelayMillis,
                    sweepSelection,
                )
            )
    )
}

private data class MediaTileElement(
    val painter: Painter?,
    val selection: LumaTileSelection,
    val badges: LumaMediaBadges,
    val state: LumaTileState,
    val fileName: String?,
    val alpha: () -> Float,
    val hidden: () -> Boolean,
    val revealDelayMillis: Int,
    val sweepSelection: (() -> Float)?,
) : ModifierNodeElement<MediaTileNode>() {
    override fun create() =
        MediaTileNode(
            painter,
            selection,
            badges,
            state,
            fileName,
            alpha,
            hidden,
            revealDelayMillis,
            sweepSelection,
        )

    override fun update(node: MediaTileNode) =
        node.update(
            painter,
            selection,
            badges,
            state,
            fileName,
            alpha,
            hidden,
            revealDelayMillis,
            sweepSelection,
        )

    override fun InspectorInfo.inspectableProperties() {
        name = "lumaMediaTile"
        properties["selection"] = selection
        properties["badges"] = badges.bits
        properties["state"] = state.bits
    }
}

private fun veilTarget(s: LumaTileState) =
    if (s.kind == LumaTileStateKind.SourceUnavailable) 1f else 0f

/** Search "Closest" matches. */
private const val FAINT_ALPHA = 0.72f
/** Source veil: `canvas` at 60% (66% in dark). */
private const val VEIL_LIGHT = 0.6f
private const val VEIL_DARK = 0.66f

private fun selectedTarget(s: LumaTileSelection) = if (s == LumaTileSelection.Selected) 1f else 0f

private fun badgeTarget(s: LumaTileSelection) = if (s == LumaTileSelection.None) 0f else 1f

/**
 * Painters whose pixels can't change without a new instance, so a recorded image layer stays valid.
 * Anything else (an async loader's painter) is re-recorded every draw, as before.
 */
private fun Painter?.isStatic(): Boolean =
    this == null || this is BitmapPainter || this is BrushPainter || this is ColorPainter

private class MediaTileNode(
    private var painter: Painter?,
    private var selection: LumaTileSelection,
    private var badges: LumaMediaBadges,
    private var state: LumaTileState,
    private var fileName: String?,
    private var alpha: () -> Float,
    private var hidden: () -> Boolean,
    private var revealDelayMillis: Int,
    private var sweepSelection: (() -> Float)?,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {

    override val shouldAutoInvalidate: Boolean
        get() = false

    /** 0 = not selected, 1 = selected (inset + outline + filled check). */
    // Plain float states (read in draw, so changes invalidate draw only) driven by cancellable
    // jobs: lazy-item reuse snaps them in place without allocating new Animatables.
    private var selected by mutableFloatStateOf(selectedTarget(selection))
    /** 0 = no badge, 1 = selection mode badge visible. */
    private var modeBadge by mutableFloatStateOf(badgeTarget(selection))
    private var selectedVelocity = 0f
    private var selectedJob: Job? = null
    private var badgeJob: Job? = null
    /** 0 = no source veil, 1 = SourceUnavailable veil and badge fully shown. */
    private var veil by mutableFloatStateOf(veilTarget(state))
    private var veilJob: Job? = null
    /** 0 = no heart, 1 = favourite heart fully locked on. */
    private var favourite by mutableFloatStateOf(if (badges.isFavorite) 1f else 0f)
    private var favouriteJob: Job? = null
    private var justReset = false
    // Image layer record key: re-record only when what the layer shows changes, not on every
    // press, hover or focus frame (those invalidate the whole node's draw).
    private var recordedW = -1f
    private var recordedH = -1f
    private var recordedRadius = -1f
    private var recordedPainter: Painter? = null
    private var recordedBadges = -1L
    private var recordedColors: LumaMediaTileColors? = null
    private var recordedTheme: LumaColors? = null
    private var recordedState = -1
    private var recordedName: String? = null
    private var strokeDensity = 0f
    private var hairline = Stroke(1f)
    private var outlineStroke = Stroke(1f)
    private var nameLayout: TextLayoutResult? = null
    private var nameFor: String? = null
    private var nameWidth = -1
    private var ringHalo = Stroke(1f)
    private var ringStroke = Stroke(1f)
    private var imageLayer: GraphicsLayer? = null
    private var durationLayout: TextLayoutResult? = null
    private var durationFor = -1
    private var scrimBrush: Brush? = null
    private var scrimSize = Size.Unspecified
    private var scrimColor = Color.Unspecified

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
        snapToTargets()
    }

    private fun snapToTargets() {
        selectedJob?.cancel()
        badgeJob?.cancel()
        veilJob?.cancel()
        favouriteJob?.cancel()
        selected = selectedTarget(selection)
        modeBadge = badgeTarget(selection)
        veil = veilTarget(state)
        favourite = if (badges.isFavorite) 1f else 0f
        selectedVelocity = 0f
        recordedPainter = null // force a fresh image record for the new item
    }

    fun update(
        painter: Painter?,
        selection: LumaTileSelection,
        badges: LumaMediaBadges,
        state: LumaTileState,
        fileName: String?,
        alpha: () -> Float,
        hidden: () -> Boolean,
        revealDelayMillis: Int,
        sweepSelection: (() -> Float)?,
    ) {
        val selectionChanged = selection != this.selection
        val stateChanged = state != this.state
        val favouriteChanged = badges.isFavorite != this.badges.isFavorite
        val needsRedraw =
            painter !== this.painter ||
                badges != this.badges ||
                stateChanged ||
                fileName !== this.fileName ||
                alpha !== this.alpha ||
                hidden !== this.hidden ||
                sweepSelection !== this.sweepSelection
        this.painter = painter
        this.badges = badges
        this.state = state
        this.fileName = fileName
        this.alpha = alpha
        this.hidden = hidden
        this.revealDelayMillis = revealDelayMillis
        this.sweepSelection = sweepSelection
        if (justReset) {
            // A different media item now owns this node: jump straight to its state.
            justReset = false
            this.selection = selection
            snapToTargets()
            invalidateDraw()
            return
        }
        if (favouriteChanged) {
            // The heart locks on (0.6 to 1 and opacity) or releases, on lock.
            val target = if (badges.isFavorite) 1f else 0f
            val spec = currentValueOf(LocalLumaMotion).selection
            favouriteJob?.cancel()
            favouriteJob = coroutineScope.launch {
                animate(favourite, target, 0f, spec) { v, _ -> favourite = v }
            }
        }
        if (stateChanged) {
            // Only the veil (and the badge riding on it) animates; everything else snaps.
            val target = veilTarget(state)
            if (veil != target) {
                val fade = currentValueOf(LocalLumaMotion).fade
                veilJob?.cancel()
                veilJob = coroutineScope.launch {
                    animate(veil, target, 0f, fade) { v, _ -> veil = v }
                }
            }
        }
        if (selectionChanged) {
            this.selection = selection
            val motion = currentValueOf(LocalLumaMotion)
            val targetSelected = selectedTarget(selection)
            val targetBadge = badgeTarget(selection)
            selectedJob?.cancel()
            selectedJob = coroutineScope.launch {
                animate(selected, targetSelected, selectedVelocity, motion.selection) { v, vel ->
                    selected = v
                    selectedVelocity = vel
                }
                selectedVelocity = 0f
            }
            badgeJob?.cancel()
            // Entering selection: empty rings come into focus, spreading out from the finger.
            // Leaving: they release together on lock.
            val entering = targetBadge > modeBadge
            val delayMillis = if (entering) revealDelayMillis.toLong() else 0L
            val spec = if (entering) motion.arrive else motion.loseFocus
            badgeJob = coroutineScope.launch {
                if (delayMillis > 0L) delay(delayMillis)
                animate(modeBadge, targetBadge, 0f, spec) { v, _ -> modeBadge = v }
            }
        }
        if (needsRedraw || selectionChanged) invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        // Whole-tile alpha hook (onboarding ghost tiles) is draw-read. The shared-element hole is
        // also draw-read, but the grid re-keys this lambda when the hole changes (this node
        // disables
        // automatic invalidation).
        val tileAlpha = if (hidden()) 0f else alpha().coerceIn(0f, 1f)
        if (tileAlpha <= 0.001f) {
            justReset = false
            return
        }
        if (tileAlpha < 0.999f) {
            drawIntoCanvas {
                it.nativeCanvas.saveLayerAlpha(
                    0f,
                    0f,
                    size.width,
                    size.height,
                    (tileAlpha * 255f + 0.5f).toInt(),
                )
            }
            drawTile()
            drawIntoCanvas { it.nativeCanvas.restore() }
        } else {
            drawTile()
        }
    }

    private fun ContentDrawScope.drawTile() {
        val colors = currentValueOf(LocalLumaComponents).mediaTile
        val theme = currentValueOf(LocalLumaColors)
        val radius = currentValueOf(LocalLumaShapes).gridTileRadius.toPx()
        // Reuse is complete once a frame draws; a later selection change animates normally.
        justReset = false
        // A running day sweep owns this tile's ring: one shared clock instead of a spring, so a
        // whole day arrives as one motion. NaN means "not mine", and the tile keeps its own
        // settlement. Both reads are snapshot state, so the sweep invalidates draw only.
        val swept = sweepSelection?.invoke() ?: Float.NaN
        val sel = if (swept.isNaN()) selected else swept
        val mode = modeBadge
        val veilAlpha = veil
        val kind = state.kind
        val showsImage = state.showsImage
        // Selection never changes the photo's bounds. A 4dp inset used to shrink every selected
        // photo, which read as the whole grid moving when selection mode opened and made a finger
        // that was still land on a different cell. The ring, scrim and check carry the state now.
        val inset = 0f
        if (density != strokeDensity) {
            strokeDensity = density
            hairline = Stroke(1.dp.toPx())
            outlineStroke = Stroke(2.dp.toPx())
            ringHalo = Stroke(3.dp.toPx())
            ringStroke = Stroke(1.5.dp.toPx())
        }

        // Image (or placeholder, or the state's own face), in its own AA-clipped layer so the
        // inset photo keeps round corners.
        val w = size.width - inset * 2f
        val h = size.height - inset * 2f
        val layer = imageLayer
        if (layer != null && w > 0f && h > 0f) {
            // Badge scrim is sized to the whole tile (cached, so the selection inset animation
            // doesn't rebuild it) and drawn inside the clipped image layer so it follows the
            // rounded corner. Drawn over the tile it showed a square top-end corner.
            val scrim =
                if (showsImage && (badges.isVideo || badges.isBurst)) scrimBrush(colors) else null
            val tileSize = size
            val layerRadius = max(0f, radius - inset * 0.5f)
            val name = if (kind == LumaTileStateKind.Unreadable) nameText(w) else null
            val stale =
                w != recordedW ||
                    h != recordedH ||
                    layerRadius != recordedRadius ||
                    painter !== recordedPainter ||
                    badges.bits != recordedBadges ||
                    colors !== recordedColors ||
                    theme !== recordedTheme ||
                    state.bits != recordedState ||
                    fileName !== recordedName ||
                    (showsImage && !painter.isStatic())
            if (stale) {
                recordedW = w
                recordedH = h
                recordedRadius = layerRadius
                recordedPainter = painter
                recordedBadges = badges.bits
                recordedColors = colors
                recordedTheme = theme
                recordedState = state.bits
                recordedName = fileName
                layer.clip = true
                layer.setRoundRectOutline(Offset.Zero, Size(w, h), layerRadius)
                layer.record(
                    this,
                    layoutDirection,
                    IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
                ) {
                    when (kind) {
                        LumaTileStateKind.Frame ->
                            drawInnerStroke(
                                if (state.isEmphasised) theme.selectionStroke else theme.divider,
                                layerRadius,
                            )
                        LumaTileStateKind.Unreadable -> {
                            drawRect(theme.surface)
                            drawInnerStroke(theme.divider, layerRadius)
                            drawUnreadable(theme, name)
                        }
                        else -> {
                            drawRect(colors.placeholder)
                            painter?.let { drawCrop(it) }
                            if (badges.isUnavailable) drawRect(colors.unavailableVeil)
                            if (scrim != null) {
                                translate(-inset, -inset) { drawRect(scrim, size = tileSize) }
                            }
                        }
                    }
                }
            }
            // Faint is a layer property, not part of the record.
            layer.alpha = if (kind == LumaTileStateKind.Faint) FAINT_ALPHA else 1f
            translate(inset, inset) {
                drawLayer(layer)
                if (veilAlpha > 0.001f && showsImage) {
                    // Source veil: dims and desaturates toward canvas. Drawn here, not recorded,
                    // because its alpha is the one animated value.
                    drawRoundRect(
                        theme.canvas,
                        size = Size(w, h),
                        cornerRadius = CornerRadius(layerRadius),
                        alpha = veilAlpha * if (theme.isDark) VEIL_DARK else VEIL_LIGHT,
                    )
                }
            }
        }

        drawContent() // press/hover wash from the indication is drawn by its own node above

        if (showsImage) {
            if (veilAlpha > 0.001f) drawSourceBadge(theme, veilAlpha)
            if (badges.isVideo || badges.isBurst || favourite > 0.001f) {
                drawMediaBadges(colors, kind == LumaTileStateKind.SourceUnavailable)
            }
        }

        if (sel > 0.001f) {
            val sw = 2.dp.toPx()
            // Lock focus: the ring closes in from 118% as the selection lands (1 when reduced).
            val ringFrom = currentValueOf(LocalLumaMotion).scales.lockRingFrom
            val ringScale = ringFrom + (1f - ringFrom) * sel.coerceIn(0f, 1f)
            scale(ringScale, pivot = center) {
                drawRoundRect(
                    colors.selectionStroke,
                    topLeft = Offset(sw / 2f, sw / 2f),
                    size = Size(size.width - sw, size.height - sw),
                    cornerRadius = CornerRadius(radius),
                    style = outlineStroke,
                    alpha = sel.coerceIn(0f, 1f),
                )
            }
        }
        if (mode > 0.001f) drawSelectionBadge(colors, sel, mode)
    }

    /** 1dp stroke just inside the layer's own bounds. */
    private fun DrawScope.drawInnerStroke(color: Color, layerRadius: Float) {
        val half = hairline.width / 2f
        drawRoundRect(
            color,
            topLeft = Offset(half, half),
            size = Size(size.width - hairline.width, size.height - hairline.width),
            cornerRadius = CornerRadius(max(0f, layerRadius - half)),
            style = hairline,
        )
    }

    /** Centred 24dp file glyph, with the file name in caption below it when there's room. */
    private fun DrawScope.drawUnreadable(theme: LumaColors, name: TextLayoutResult?) {
        val glyph = 24.dp.toPx()
        val gap = 6.dp.toPx()
        val textH = name?.size?.height?.toFloat() ?: 0f
        val total = glyph + if (name != null) gap + textH else 0f
        val top = (size.height - total) / 2f
        translate((size.width - glyph) / 2f, top) {
            scale(glyph / 24f, pivot = Offset.Zero) {
                drawPath(Glyphs.file, theme.contentSecondary, style = Glyphs.lineStroke)
            }
        }
        if (name != null) {
            drawText(
                name,
                theme.contentSecondary,
                Offset((size.width - name.size.width) / 2f, top + glyph + gap),
            )
        }
    }

    /** Unreadable caption, cached by name reference and available width. */
    private fun DrawScope.nameText(layerWidth: Float): TextLayoutResult? {
        val name = fileName ?: return null
        val maxW = (layerWidth - 16.dp.toPx()).toInt()
        if (maxW < 24.dp.toPx()) return null
        if (name !== nameFor || maxW != nameWidth || nameLayout == null) {
            val measurer = currentValueOf(LocalLumaTextMeasurer) ?: return null
            val style = currentValueOf(LocalLumaTypography).caption
            nameLayout =
                measurer.measure(
                    name,
                    style,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = maxW),
                    density = this,
                    layoutDirection = layoutDirection,
                )
            nameFor = name
            nameWidth = maxW
        }
        return nameLayout
    }

    /** 22dp `surface` disc with the 14dp source glyph, bottom-start, 6dp inset. */
    private fun DrawScope.drawSourceBadge(theme: LumaColors, a: Float) {
        val d = 22.dp.toPx()
        val m = 6.dp.toPx()
        val glyph = 14.dp.toPx()
        val c = Offset(m + d / 2f, size.height - m - d / 2f)
        drawCircle(theme.surface, d / 2f, c, alpha = a)
        val path =
            when (state.source) {
                LumaTileSource.SdCard -> Glyphs.sdCard
                LumaTileSource.Usb -> Glyphs.usb
                LumaTileSource.Cloud -> Glyphs.cloud
            }
        translate(c.x - glyph / 2f, c.y - glyph / 2f) {
            scale(glyph / 24f, pivot = Offset.Zero) {
                drawPath(path, theme.content, alpha = a, style = Glyphs.lineStroke)
            }
        }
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
            // The check appears from 0.8 to 1 as focus locks (motion.md 8f).
            val pop = 0.8f + 0.2f * sel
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

    /** Top-end radial scrim over the whole tile; rebuilt only when size or scrim colour change. */
    private fun DrawScope.scrimBrush(colors: LumaMediaTileColors): Brush {
        val cached = scrimBrush
        if (cached != null && scrimSize == size && scrimColor == colors.badgeScrim) return cached
        scrimSize = size
        scrimColor = colors.badgeScrim
        return Brush.radialGradient(
                0f to colors.badgeScrim,
                1f to Color.Transparent,
                center = Offset(size.width, 0f),
                radius = size.minDimension * 0.55f,
            )
            .also { scrimBrush = it }
    }

    private fun DrawScope.drawMediaBadges(colors: LumaMediaTileColors, sourceBadge: Boolean) {
        val m = 6.dp.toPx()
        val glyph = 16.dp.toPx()
        if (badges.isVideo || badges.isBurst) {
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
        if (badges.isNearby) {
            // Top-start is the only free corner. A quiet clock, not a label: the photo page's
            // caption and TalkBack description carry the meaning.
            val center = Offset(m + glyph / 2f, m + glyph / 2f)
            drawCircle(
                colors.badgeScrim,
                radius = glyph * 0.58f,
                center = center,
                alpha = 0.45f,
            )
            val stroke = 1.4.dp.toPx()
            drawCircle(
                colors.onMedia,
                radius = glyph * 0.29f,
                center = center,
                style = Stroke(stroke),
            )
            drawLine(
                colors.onMedia,
                center,
                Offset(center.x, center.y - glyph * 0.16f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                colors.onMedia,
                center,
                Offset(center.x + glyph * 0.14f, center.y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
        val fav = favourite
        if (fav > 0.001f) {
            // Beside the source badge (22dp + 4dp gap) when one is shown, never under it. Locks on
            // from 0.6 to 1 about its own centre.
            val x = if (sourceBadge) m + 26.dp.toPx() else m
            val a = fav.coerceIn(0f, 1f)
            val pop = 0.6f + 0.4f * fav
            translate(x, size.height - m - glyph) {
                scale(pop, pivot = Offset(glyph / 2f, glyph / 2f)) {
                    scale(glyph / 24f, pivot = Offset.Zero) {
                        drawPath(
                            Glyphs.heart,
                            colors.badgeScrim,
                            alpha = a,
                            style = Glyphs.haloStroke,
                        )
                        drawPath(Glyphs.heart, colors.onMedia, alpha = a)
                    }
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
    val file: Path =
        PathParser().parsePathString("M6.5 3.5H13.5L18.5 8.5V20.5H6.5ZM13.5 3.5V8.5H18.5").toPath()
    val sdCard: Path =
        PathParser()
            .parsePathString(
                "M8.5 3.5H17A2 2 0 0 1 19 5.5V18.5A2 2 0 0 1 17 20.5H7A2 2 0 0 1 5 18.5V7ZM9.8 7V9.5M12.5 7V9.5M15.2 7V9.5"
            )
            .toPath()
    val usb: Path =
        PathParser()
            .parsePathString(
                "M12 3.5V16.5M9.5 6L12 3.5L14.5 6M12 13L7.5 10.5V8.5M12 11.5L16.5 9V7.5M12 16.5A2 2 0 1 1 12 20.5A2 2 0 1 1 12 16.5Z"
            )
            .toPath()
    val cloud: Path =
        PathParser()
            .parsePathString(
                "M7 18.5H17A4 4 0 0 0 17.6 10.5A5.5 5.5 0 0 0 7 9.5A4.5 4.5 0 0 0 7 18.5Z"
            )
            .toPath()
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
        modifier.size(size).drawWithCache {
            val r = this.size.minDimension / 2f
            val outline = Stroke(1.dp.toPx())
            val halo = Stroke(3.dp.toPx())
            val ring = Stroke(1.5.dp.toPx())
            val inset = 0.5.dp.toPx()
            onDrawBehind {
                if (selected) {
                    drawCircle(colors.badgeFill, r)
                    drawCircle(colors.selectionStroke, r - inset, style = outline)
                    scale(this.size.width / 24f, pivot = Offset.Zero) {
                        drawPath(Glyphs.check, colors.badgeCheck, style = Glyphs.checkStroke)
                    }
                } else {
                    drawCircle(colors.badgeScrim, r, alpha = 0.6f, style = halo)
                    drawCircle(colors.badgeRingUnselected, r - 0.5f, style = ring)
                }
            }
        }
    )
}

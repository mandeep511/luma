package app.luma.feature.viewer.image

import android.graphics.Bitmap
import android.os.Build
import androidx.collection.mutableLongObjectMapOf
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.MutableRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.luma.core.model.MediaItem
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.zoom.ViewerZoomReadout
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * One photo, progressively: the grid's thumbnail, then a screen nail, then the full preview, then
 * region tiles while zoomed.
 *
 * The thumbnail is the **whole frame** (the grid centre-crops it into its square cell), so it is
 * drawn at the same contain-fitted rect as the frames that follow: the first frame already shows
 * this photo at its final geometry, only softer, and the develop is a focus pull rather than a jump
 * from a crop.
 *
 * Two layers, at most: [back] is the sharpest frame so far and is always drawn opaque; [front] is
 * the layer it replaced and fades out over it (`ViewerDevelop`). The newer image is never
 * translucent, so the canvas never shows through and the mid-develop is never milky.
 *
 * The caller sizes this to the image's fit rect and applies zoom and dismiss transforms with a
 * graphicsLayer around it; this fills its bounds in content coordinates, so tiles magnify with the
 * same display list. Pixels land through a draw-only node: no recomposition when a bitmap arrives,
 * no allocation in draw.
 *
 * [active] marks the settled current page: it decodes first, gets the screen-nail rung before the
 * preview, and is the only page that decodes tiles (when [zoom] is not null). [onPreview] fires
 * once, when the first framed image lands; progressive refinement never blocks viewer motion.
 */
@Composable
fun ViewerPhoto(
    item: MediaItem,
    loader: ViewerImageLoader,
    zoom: ViewerZoomReadout?,
    active: Boolean,
    modifier: Modifier = Modifier,
    /**
     * Long side of the display (px) the ladder is sized for. 0 = unknown (a print inside the
     * details pane), where the fit long side stands in. Never assume the fit long side *is* the
     * display's: for a landscape photo it is the screen's short side.
     */
    displayLongPx: Int = 0,
    onPreview: (() -> Unit)? = null,
    /** Called after drawing real pixels; the consumer owns its one-time source hand-off. */
    onDrawn: (() -> Unit)? = null,
    /**
     * The active page's colour facts (gain map / wide gamut) once the first framed image has
     * landed. Fires again when a page becomes active with pixels already decoded, so the host
     * never misses the settled photo.
     */
    onColorFacts: ((ViewerColorFacts) -> Unit)? = null,
    /**
     * Zero = no reveal. A non-zero token asks the page that owns the HDR entry to ramp the gain
     * map from its minimum to its full value. The host changes it only when the window enters
     * HDR, so swiping between two HDR photos does not pulse.
     */
    revealEpoch: Long = 0L,
) {
    val reduced = LumaTheme.motion.reduced
    Spacer(
        modifier.then(
            ViewerPhotoElement(
                item,
                loader,
                zoom,
                active,
                displayLongPx,
                reduced,
                onPreview,
                onDrawn,
                onColorFacts,
                revealEpoch,
            )
        )
    )
}

private data class ViewerPhotoElement(
    val item: MediaItem,
    val loader: ViewerImageLoader,
    val zoom: ViewerZoomReadout?,
    val active: Boolean,
    val displayLongPx: Int,
    val reducedMotion: Boolean,
    val onPreview: (() -> Unit)?,
    val onDrawn: (() -> Unit)?,
    val onColorFacts: ((ViewerColorFacts) -> Unit)?,
    val revealEpoch: Long,
) : ModifierNodeElement<ViewerPhotoNode>() {
    override fun create() =
        ViewerPhotoNode(
            item,
            loader,
            zoom,
            active,
            displayLongPx,
            reducedMotion,
            onPreview,
            onDrawn,
            onColorFacts,
            revealEpoch,
        )

    override fun update(node: ViewerPhotoNode) =
        node.update(
            item,
            loader,
            zoom,
            active,
            displayLongPx,
            reducedMotion,
            onPreview,
            onDrawn,
            onColorFacts,
            revealEpoch,
        )

    override fun InspectorInfo.inspectableProperties() {
        name = "viewerPhoto"
        properties["mediaId"] = item.id.value
        properties["active"] = active
    }
}

/**
 * Only one active page exists at a time; neighbours wait until its preview decode is done so the
 * page the user looks at never shares the decoder with prefetch. Main-thread only.
 */
private object PreviewLane {
    private val activeInFlight = MutableStateFlow(0)

    suspend fun awaitIdle() {
        activeInFlight.first { it == 0 }
    }

    fun begin() = activeInFlight.update { it + 1 }

    fun end() = activeInFlight.update { it - 1 }
}

/** Upper bound for the single HDR detail decode (long side, px). */
private const val DETAIL_CAP_PX = 3840

/** Below this zoom the display-sized preview is the whole image; HDR detail starts here. */
private const val DETAIL_MIN_SCALE = 1.5f

/** The sharpest HDR preview must be at least this dense relative to the screen. */
private const val DETAIL_HEADROOM = 1.05f

private class ViewerPhotoNode(
    var item: MediaItem,
    var loader: ViewerImageLoader,
    var zoom: ViewerZoomReadout?,
    var active: Boolean,
    var displayLongPx: Int,
    var reducedMotion: Boolean,
    var onPreview: (() -> Unit)?,
    var onDrawn: (() -> Unit)?,
    var onColorFacts: ((ViewerColorFacts) -> Unit)?,
    var revealEpoch: Long,
) : Modifier.Node(), DrawModifierNode, LayoutAwareModifierNode {
    override val shouldAutoInvalidate: Boolean
        get() = false

    /** One frame at its place in the stack: the grid thumbnail is contain-fitted, decodes fill. */
    private class Layer(val image: ImageBitmap, val contain: Boolean)

    /** The grid's whole-frame thumbnail; drawn only until the first framed image lands. */
    private var thumb: Layer? = null
    private var thumbShortSide = 0

    /** Sharpest frame so far; always drawn opaque. */
    private var back: Layer? = null

    /** The layer [back] replaced, fading out over it. At most one, never longer than the fade. */
    private var front: Layer? = null
    private val frontAlpha = Animatable(1f)
    private var fadeJob: Job? = null

    private var previewJob: Job? = null

    /**
     * The live gain map of the sharpest frame, if the frame has one. Mutated in place: the
     * hardware canvas reads the `Gainmap` object on every draw, so no bitmap (and no texture)
     * is replaced during the reveal.
     */
    private var gain: HdrGainmapHandle? = null

    /**
     * HDR detail is a single bitmap, not a tile set. A region-tile HDR layer is where the
     * rectangular block patterns came from: every tile carried its own crop of the gain map, and
     * any frame or channel mismatch showed at a tile boundary. One higher-resolution decode of
     * the whole photo has no boundaries at all.
     */
    private var detailJob: Job? = null
    private var detailSide = 0

    /** Set while the active bitmap has pixels, so becoming active again can report them. */
    private var lastFacts: ViewerColorFacts? = null
    private var lastFactsFor: Long = 0

    /** The reveal job and its last fraction. Fraction is plain: read/written on the main thread. */
    private var revealJob: Job? = null
    private var revealFraction = 0f
    private var revealToken = 0L

    /** Final (preview) long side of the running or finished plan; 0 = nothing requested. */
    private var plannedSide = 0

    /** A waiting neighbour must join the active lane when it becomes the settled page. */
    private var plannedActive = false

    // Snapshot state read by the tile planner (snapshotFlow), written rarely.
    private val fitW = mutableIntStateOf(0)
    private val fitH = mutableIntStateOf(0)
    private val previewLong = mutableIntStateOf(0)

    private val tiles = TileLayer { if (isAttached) invalidateDraw() }

    /** Reused output of [ThumbPlacement.frameIn] (draw must not allocate). */
    private val thumbBounds = FloatArray(4)

    override fun onAttach() {
        bindItem()
        syncTiles()
    }

    override fun onDetach() {
        // The node scope is cancelled with the node; drop references so pixels can be freed.
        tiles.stop()
        stopDetail()
        previewJob = null
        plannedSide = 0
        clearPixels()
    }

    fun update(
        item: MediaItem,
        loader: ViewerImageLoader,
        zoom: ViewerZoomReadout?,
        active: Boolean,
        displayLongPx: Int,
        reducedMotion: Boolean,
        onPreview: (() -> Unit)?,
        onDrawn: (() -> Unit)?,
        onColorFacts: ((ViewerColorFacts) -> Unit)?,
        revealEpoch: Long,
    ) {
        val itemChanged =
            item.id != this.item.id ||
                item.revision != this.item.revision ||
                item.uri != this.item.uri
        val loaderChanged = loader !== this.loader
        val tilesChanged = zoom !== this.zoom || active != this.active
        val becameActive = active && !this.active
        this.item = item
        this.loader = loader
        this.zoom = zoom
        this.active = active
        this.displayLongPx = displayLongPx
        this.reducedMotion = reducedMotion
        this.onPreview = onPreview
        this.onDrawn = onDrawn
        this.onColorFacts = onColorFacts
        this.revealEpoch = revealEpoch
        if (!isAttached) return
        if (itemChanged || loaderChanged) {
            tiles.stop()
            previewJob?.cancel()
            previewJob = null
            plannedSide = 0
            clearPixels()
            bindItem()
            syncTiles()
            invalidateDraw()
            return
        }
        // Reduced motion turned on mid-fade: finish the swap now, never keep animating.
        if (reducedMotion && front != null) cutFront()
        if (reducedMotion && revealFraction < 1f) {
            revealJob?.cancel()
            revealJob = null
            revealFraction = 1f
            gain?.full()
            invalidateDraw()
        }
        if (tilesChanged) syncTiles()
        if (becameActive) {
            // A neighbour often decodes before it is promoted; report its facts now instead of
            // waiting for another frame that may never come. Its gain map deliberately stays at
            // the armed minimum: the host's reveal token arrives on the next frame. Fulling it
            // here made the incoming page flash bright and then dim into the ramp.
            val facts = lastFacts
            if (facts != null && lastFactsFor == item.id.value) onColorFacts?.invoke(facts)
        }
        // A neighbour's token is always 0. It must not cancel or full a ramp that is still
        // running while the page slides out — that jump was the swipe flash. A reveal runs to
        // completion; only detach, an item change or reduced motion ends it, and those full the
        // map explicitly.
        if (revealEpoch != 0L && revealEpoch != revealToken) startReveal()
        requestPreview() // becoming active, or a new display size, upgrades the ladder
    }

    override fun onRemeasured(size: IntSize) {
        if (size.width == fitW.intValue && size.height == fitH.intValue) return
        fitW.intValue = size.width
        fitH.intValue = size.height
        requestPreview()
    }

    /** Drops every pixel reference. Bitmaps are not recycled: a display list may still use them. */
    private fun clearPixels() {
        stopReveal(restore = true)
        stopDetail()
        gain = null
        lastFacts = null
        lastFactsFor = 0
        fadeJob?.cancel()
        fadeJob = null
        front = null
        back = null
        thumb = null
        thumbShortSide = 0
        previewLong.intValue = 0
    }

    /**
     * Starts (or restarts) the 1.5 s gain-map reveal for the page that owns the HDR entry.
     * Nothing here recomposes: the loop writes the gain-map metadata and invalidates this
     * draw node, the same contract as the develop fade.
     */
    private fun startReveal() {
        val current = gain ?: return
        // A page the user has already seen is at its full rendition. A new token (a swipe back)
        // must not arm it to the minimum and dim it just to ramp again: that is the return-trip
        // version of the flash.
        if (revealFraction >= 1f) {
            revealToken = revealEpoch
            current.full()
            return
        }
        revealToken = revealEpoch
        revealJob?.cancel()
        revealJob = null
        if (reducedMotion) {
            revealFraction = 1f
            current.full()
            invalidateDraw()
            return
        }
        // Resume from where a quick return left the map instead of dropping to the minimum and
        // ramping all over again. A fresh page starts at 0 (the file's `ratioMin`).
        val from = revealFraction.coerceIn(0f, 1f)
        val remainingMs = (HdrReveal.DURATION_MS * (1f - from)).coerceAtLeast(1f)
        revealFraction = from
        current.setFraction(from)
        invalidateDraw()
        revealJob = coroutineScope.launch {
            val start = withFrameNanos { it }
            while (isAttached) {
                val now = withFrameNanos { it }
                val elapsedMs = (now - start) / 1_000_000f
                val t = (elapsedMs / remainingMs).coerceIn(0f, 1f)
                val fraction = from + (1f - from) * HdrReveal.eased(t)
                revealFraction = fraction
                val map = gain ?: break
                map.setFraction(fraction)
                invalidateDraw()
                if (t >= 1f) break
            }
        }
    }

    /** Cancels a running reveal. [restore] puts the photo back at its file's full rendition. */
    private fun stopReveal(restore: Boolean) {
        revealJob?.cancel()
        revealJob = null
        revealFraction = 0f
        revealToken = 0L
        if (restore) gain?.full()
    }

    /** Ends a fade immediately with the new frame kept: the old layer leaves in this frame. */
    private fun cutFront() {
        fadeJob?.cancel()
        fadeJob = null
        front = null
        invalidateDraw()
    }

    private fun bindItem() {
        val bitmap = loader.peekThumbnail(item)
        thumb = bitmap?.let { Layer(it.asImageBitmap(), contain = true) }
        thumbShortSide = if (bitmap == null) 0 else min(bitmap.width, bitmap.height)
        requestPreview()
    }

    private fun syncTiles() {
        val z = zoom
        if (active && z != null) {
            if (gain != null) {
                // HDR: one higher-resolution decode of the whole photo. No tile grid, no
                // per-tile gain-map frame to disagree with the preview.
                tiles.stop()
                startDetail(z)
            } else {
                stopDetail()
                tiles.start(
                    coroutineScope,
                    z,
                    item,
                    loader,
                    fitW,
                    fitH,
                    previewLong,
                    reducedMotion,
                )
            }
        } else {
            tiles.stop()
            stopDetail()
        }
    }

    /**
     * Watches the settled zoom on an HDR page and re-decodes the whole photo at the screen's
     * resolution (capped at [DETAIL_CAP_PX]). The current preview stays underneath while the
     * sharper one decodes; [show] fades it in. Only a settled zoom asks for a decode, and only
     * when the result would be meaningfully denser than what is already on screen.
     */
    private fun startDetail(z: ViewerZoomReadout) {
        detailJob?.cancel()
        detailJob = coroutineScope.launch {
            snapshotFlow { Triple(z.isSettled, z.scale, previewLong.intValue) }
                .collect { (settled, scale, currentPreview) ->
                    if (!settled || scale < DETAIL_MIN_SCALE) return@collect
                    val fitLong = max(fitW.intValue, fitH.intValue)
                    if (fitLong <= 0) return@collect
                    val sourceLong = max(item.widthPx, item.heightPx)
                    val displayed = fitLong * scale
                    val want =
                        min(
                            if (sourceLong > 0) sourceLong else DETAIL_CAP_PX,
                            min(
                                DETAIL_CAP_PX,
                                (displayed * DETAIL_HEADROOM)
                                    .roundToInt()
                                    .coerceAtLeast(fitLong),
                            ),
                        )
                    if (want <= max(currentPreview, detailSide) * DETAIL_HEADROOM) {
                        return@collect
                    }
                    val bitmap = loader.preview(item, want) ?: return@collect
                    show(bitmap, fromDetail = true)
                    detailSide = want
                }
        }
    }

    private fun stopDetail() {
        detailJob?.cancel()
        detailJob = null
    }

    private fun requestPreview() {
        val fitLong = max(fitW.intValue, fitH.intValue)
        if (fitLong <= 0) return
        val sourceLong = max(item.widthPx, item.heightPx)
        val ladder =
            TileMath.previewLadder(
                fitLongPx = fitLong,
                displayLongPx = displayLongPx,
                sourceLongPx = sourceLong,
                thumbShortPx = thumbShortSide,
                active = active,
            )
        val want = ladder.previewSidePx
        if (want <= 0) return
        // Equal-sized portrait previews still need promotion: the neighbour may be waiting
        // behind the previous page. Completed previews need no priority change.
        val priorityChanged = active != plannedActive && previewJob?.isActive == true
        if (want * 10 <= plannedSide * 11 && !priorityChanged) return
        previewJob?.cancel()
        plannedSide = want
        plannedActive = active
        val nailSide = ladder.nailSidePx
        val forActive = active
        val item = item
        val loader = loader
        previewJob = coroutineScope.launch {
            if (forActive) {
                PreviewLane.begin()
                try {
                    decodeLadder(nailSide, want, item, loader)
                } finally {
                    PreviewLane.end()
                }
            } else {
                yield() // let the active page, attached in the same frame, enter the lane
                PreviewLane.awaitIdle()
                decodeLadder(nailSide, want, item, loader)
            }
        }
    }

    /**
     * The ladder in delivery order. A lower rung is only worth decoding while nothing framed has
     * landed: the screen nail exists to get a sharp frame fast from a cold thumbnail, not to refine
     * one. Once any viewer-decoded frame is up, go straight to the final target.
     */
    private suspend fun decodeLadder(
        nailSide: Int,
        previewSide: Int,
        item: MediaItem,
        loader: ViewerImageLoader,
    ) {
        for (rung in 0..1) {
            val side = if (rung == 0) nailSide else previewSide
            if (side <= 0) continue
            if (side < previewSide && previewLong.intValue > 0) continue
            if (side * 10 <= previewLong.intValue * 11) continue // already have this much
            val bitmap = loader.preview(item, side) ?: continue
            show(bitmap)
        }
    }

    /**
     * A frame landed. It becomes the opaque [back]; the layer it replaced becomes [front] for one
     * fade, or is dropped at once when [ViewerDevelop] says cut. A frame arriving mid-fade finishes
     * that fade first, so the stack never grows past these two.
     */
    private suspend fun show(bitmap: Bitmap, fromDetail: Boolean = false) {
        val first = back == null
        val previous = back ?: thumb
        val fromThumb = back == null && thumb != null
        // A fade still running is superseded by this frame: finish it now, deterministically.
        val running = fadeJob
        fadeJob = null
        running?.cancelAndJoin()
        front = null

        back = Layer(bitmap.asImageBitmap(), contain = false)
        thumb = null
        previewLong.intValue = max(bitmap.width, bitmap.height)

        // Arm the gain map at its minimum the frame it arrives. While the window is still SDR
        // this is invisible; when the host enters HDR the map ramps from here instead of
        // flashing the full boost for one frame.
        val nextGain: HdrGainmapHandle? =
            if (Build.VERSION.SDK_INT >= 34) HdrGainmap.of(bitmap) else null
        val revealRunning = revealJob?.isActive == true
        if (nextGain == null) {
            // A sharper frame without a gain map means the HDR rendition ended here (a decode
            // path that lost it, or a map that cannot boost). Flatten honestly rather than keep
            // a map that no longer matches the pixels on screen.
            stopReveal(restore = false)
            gain = null
        } else {
            val previousFraction = revealFraction
            gain = nextGain
            nextGain.arm()
            if (revealRunning) {
                // A sharper rung landed mid-reveal: keep the same progress on the new map.
                nextGain.setFraction(previousFraction)
            } else if (revealToken != 0L && previousFraction >= 1f) {
                nextGain.full()
            }
        }
        val facts =
            ViewerColorFacts(
                mediaId = item.id.value,
                hasGainMap = nextGain != null,
                wideGamut = bitmap.colorSpace?.isWideGamut == true,
            )
        lastFacts = facts
        lastFactsFor = item.id.value
        if (active) onColorFacts?.invoke(facts)
        if (nextGain != null && revealEpoch != revealToken) startReveal()

        val swap =
            ViewerDevelop.swap(
                previous =
                    when {
                        previous == null -> DevelopPrevious.NONE
                        fromThumb -> DevelopPrevious.THUMBNAIL
                        else -> DevelopPrevious.IMAGE
                    },
                previousWidthPx = previous?.image?.width ?: 0,
                previousHeightPx = previous?.image?.height ?: 0,
                incomingWidthPx = bitmap.width,
                incomingHeightPx = bitmap.height,
                reducedMotion = reducedMotion,
                qualityUpgrade = fromDetail,
            )
        if (swap == DevelopSwap.FADE && previous != null) startFade(previous)
        invalidateDraw()
        // Notify the caller once when the first framed image replaces the thumbnail.
        if (first) onPreview?.invoke()
    }

    /** Fades [previous] out over [back] over [ViewerDevelop.FADE_MS], then releases it. */
    private suspend fun startFade(previous: Layer) {
        front = previous
        frontAlpha.snapTo(1f)
        fadeJob = coroutineScope.launch {
            frontAlpha.animateTo(
                0f,
                tween(ViewerDevelop.FADE_MS, easing = LumaEasing.AccelerateDecelerate),
            )
            if (front === previous) {
                front = null
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        // Back first, opaque; the layer it replaced leaves on top. The canvas never shows through.
        val b = back
        val base = b ?: thumb
        if (base == null) return
        drawLayer(base, 1f)
        front?.let { drawLayer(it, frontAlpha.value) }
        tiles.draw(this)
        // The grid can give up its source only after this node really draws replacement pixels.
        onDrawn?.invoke()
    }

    private fun DrawScope.drawLayer(layer: Layer, alpha: Float) {
        if (alpha <= 0f) return
        val img = layer.image
        if (layer.contain) {
            // Whole frame, contain-fitted: the same box the decodes fill, so the develop is a focus
            // pull. A stored frame whose aspect disagrees is letterboxed, not stretched.
            ThumbPlacement.frameIn(
                size.width,
                size.height,
                img.width.toFloat(),
                img.height.toFloat(),
                thumbBounds,
            )
            val w = (thumbBounds[2] - thumbBounds[0]).roundToInt().coerceAtLeast(1)
            val h = (thumbBounds[3] - thumbBounds[1]).roundToInt().coerceAtLeast(1)
            drawImage(
                img,
                dstOffset = IntOffset(thumbBounds[0].roundToInt(), thumbBounds[1].roundToInt()),
                dstSize = IntSize(w, h),
                filterQuality = FilterQuality.Low,
                alpha = alpha,
            )
        } else {
            drawStretched(img, 0f, 0f, size.width, size.height, alpha)
        }
    }
}

/** Draws [img] stretched into the float rect, so tile seams stay exact under any zoom. */
private fun DrawScope.drawStretched(
    img: ImageBitmap,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    alpha: Float,
) {
    val sx = (right - left) / img.width
    val sy = (bottom - top) / img.height
    translate(left, top) { scale(sx, sy, pivot = Offset.Zero) { drawImage(img, alpha = alpha) } }
}

private class Tile(
    val key: Long,
    val image: ImageBitmap,
    val bytes: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val sample: Int = TileMath.sampleOf(key)
}

/**
 * Region tiles for the active page. Plans only when the zoom is settled (the snapshotFlow reads
 * nothing but isSettled while a gesture runs, so it does no work per frame), decodes centre-out,
 * cancels tiles that left the view, and keeps a byte-bounded LRU. Tiles of the previous sample stay
 * drawn under the new ones until the new set is complete, so detail never blinks out; a failed tile
 * simply leaves the preview showing.
 *
 * Evicted bitmaps are not recycled: the last recorded display list may still reference them for a
 * frame, and their native pixels are freed by the GC's native-allocation accounting anyway.
 */
private class TileLayer(private val invalidate: () -> Unit) {
    private var scope: CoroutineScope? = null
    private var collectJob: Job? = null
    private var regions: RegionSource? = null
    private var reducedMotion = false

    /**
     * The detail layer fades in over the preview instead of popping tile by tile. It softens the
     * sharpness change and hides any one-pixel seam at the first tile boundaries.
     */
    private var revealAlpha = 0f
    private var revealJob: Job? = null

    /** Oriented source size once regions are open; -1 = not region-decodable. Snapshot state. */
    private val srcW = mutableIntStateOf(0)
    private val srcH = mutableIntStateOf(0)

    private val drawList = ArrayList<Tile>()
    private val cache =
        TileLru<Tile>(TileMath.TILE_BUDGET_BYTES, { it.bytes }) { _, tile -> onEvicted(tile) }
    private val inFlight = mutableLongObjectMapOf<Job>()

    private val region = MutableRect(0f, 0f, 1f, 1f)
    private val range = IntArray(4)
    private val bounds = FloatArray(4)
    private var planSample = 1
    private var currentSample = 0
    private var wanted = LongArray(0)

    fun start(
        scope: CoroutineScope,
        zoom: ViewerZoomReadout,
        item: MediaItem,
        loader: ViewerImageLoader,
        fitW: MutableIntState,
        fitH: MutableIntState,
        previewLong: MutableIntState,
        reducedMotion: Boolean,
    ) {
        stop()
        this.scope = scope
        this.reducedMotion = reducedMotion
        val itemLong = max(item.widthPx, item.heightPx)
        collectJob = scope.launch {
            snapshotFlow {
                plan(zoom, itemLong, fitW.intValue, fitH.intValue, previewLong.intValue)
            }
                .collect { signature ->
                    when (signature) {
                        UNSETTLED -> Unit
                        RELEASE -> releaseTiles()
                        OPEN -> open(loader, item)
                        else -> schedule()
                    }
                }
        }
    }

    fun stop() {
        collectJob?.cancel()
        collectJob = null
        releaseTiles()
        regions?.close()
        regions = null
        srcW.intValue = 0
        srcH.intValue = 0
        scope = null
        revealJob?.cancel()
        revealJob = null
        revealAlpha = 0f
    }

    /** Runs inside snapshotFlow: reads state, writes only plain fields, returns a signature. */
    private fun plan(
        zoom: ViewerZoomReadout,
        itemLong: Int,
        fitW: Int,
        fitH: Int,
        previewLong: Int,
    ): Long {
        if (!zoom.isSettled) return UNSETTLED
        val sw = srcW.intValue
        val sh = srcH.intValue
        if (sw < 0) return RELEASE
        val fitLong = max(fitW, fitH)
        if (fitLong <= 0) return RELEASE
        val scale = zoom.scale
        val displayed = fitLong * scale
        val known = sw > 0
        val srcLong =
            when {
                known -> max(sw, sh)
                itemLong > 0 -> itemLong
                else -> Int.MAX_VALUE / 2 // unknown: open the decoder to find out
            }
        if (!TileMath.needsTiles(scale, previewLong, srcLong, displayed)) return RELEASE
        if (!known) return OPEN
        zoom.visibleRegion(region)
        val sample = TileMath.sampleSizeFor(srcLong, displayed)
        planSample = sample
        TileMath.visibleRange(
            sw,
            sh,
            sample,
            region.left,
            region.top,
            region.right,
            region.bottom,
            range,
        )
        if (range[2] < range[0] || range[3] < range[1]) return RELEASE
        // Signature: sample and tile range. Changes only when the needed set changes.
        return (Integer.numberOfTrailingZeros(sample).toLong() shl 56) or
            (range[0].toLong() and 0x3FFF shl 42) or
            (range[1].toLong() and 0x3FFF shl 28) or
            (range[2].toLong() and 0x3FFF shl 14) or
            (range[3].toLong() and 0x3FFF)
    }

    private suspend fun open(loader: ViewerImageLoader, item: MediaItem) {
        if (regions != null || srcW.intValue != 0) return
        val source = loader.openRegions(item)
        if (source == null || source.widthPx <= 0 || source.heightPx <= 0) {
            source?.close()
            srcW.intValue = -1
            return
        }
        regions = source
        srcH.intValue = source.heightPx
        srcW.intValue = source.widthPx // re-runs the plan with real dimensions
    }

    private fun schedule() {
        val src = regions ?: return
        val scope = scope ?: return
        val sw = src.widthPx
        val sh = src.heightPx
        val sample = planSample
        val keys =
            TileMath.visibleTiles(
                sw,
                sh,
                sample,
                region.left,
                region.top,
                region.right,
                region.bottom,
                range,
            )
        currentSample = sample
        wanted = keys
        inFlight.removeIf { key, job ->
            val drop = keys.indexOf(key) < 0
            if (drop) job.cancel()
            drop
        }
        // Touch farthest first so the centre ends up most recently used.
        for (i in keys.indices.reversed()) {
            val key = keys[i]
            if (key in cache) cache.touch(key)
        }
        for (key in keys) {
            if (key in cache || inFlight.containsKey(key)) continue
            TileMath.tileBounds(sw, sh, key, bounds)
            val l = bounds[0]
            val t = bounds[1]
            val r = bounds[2]
            val b = bounds[3]
            inFlight[key] = scope.launch {
                val self = currentCoroutineContext()[Job]
                val bitmap =
                    try {
                        src.decode(l, t, r, b, sample)
                    } finally {
                        if (inFlight[key] === self) inFlight.remove(key)
                    }
                if (bitmap != null)
                    landed(
                        Tile(
                            key,
                            bitmap.asImageBitmap(),
                            bitmap.allocationByteCount,
                            l,
                            t,
                            r,
                            b,
                        )
                    )
            }
        }
        pruneIfComplete()
    }

    private fun landed(tile: Tile) {
        cache.put(tile.key, tile)
        if (tile.key !in cache) return // evicted immediately (cannot happen: insert is protected)
        val first = drawList.isEmpty()
        var i = 0
        while (i < drawList.size && drawList[i].sample >= tile.sample) i++
        drawList.add(i, tile) // coarse first, finer on top
        if (first) startReveal()
        invalidate()
        pruneIfComplete()
    }

    /** Fades the whole detail layer in over the preview when its first tile lands. */
    private fun startReveal() {
        val scope = scope ?: return
        if (revealAlpha >= 1f) return
        if (reducedMotion) {
            revealAlpha = 1f
            return
        }
        revealJob?.cancel()
        revealJob = scope.launch {
            val start = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val elapsed = (now - start) / 1_000_000f
                revealAlpha = (elapsed / TILE_REVEAL_MS).coerceIn(0f, 1f)
                invalidate()
                if (revealAlpha >= 1f) break
            }
        }
    }

    /** Once every wanted tile of the current sample is in, tiles of other samples can go. */
    private fun pruneIfComplete() {
        val keys = wanted
        if (keys.isEmpty()) return
        for (k in keys) if (k !in cache) return
        val sample = currentSample
        cache.removeIf { TileMath.sampleOf(it) != sample }
    }

    private fun onEvicted(tile: Tile) {
        drawList.remove(tile)
        invalidate()
    }

    private fun releaseTiles() {
        inFlight.forEachValue { it.cancel() }
        inFlight.clear()
        wanted = LongArray(0)
        currentSample = 0
        if (cache.size > 0) cache.clear()
        drawList.clear()
        revealJob?.cancel()
        revealJob = null
        revealAlpha = 0f
    }

    fun draw(scope: DrawScope) {
        val list = drawList
        if (list.isEmpty() || revealAlpha <= 0f) return
        val w = scope.size.width
        val h = scope.size.height
        val alpha = revealAlpha
        for (i in 0 until list.size) {
            val t = list[i]
            scope.drawStretched(t.image, t.left * w, t.top * h, t.right * w, t.bottom * h, alpha)
        }
    }

    private companion object {
        const val UNSETTLED = -1L
        const val RELEASE = -2L
        const val OPEN = -3L

        /** Long enough to hide the detail pop, short enough to feel immediate. */
        const val TILE_REVEAL_MS = 160f
    }
}

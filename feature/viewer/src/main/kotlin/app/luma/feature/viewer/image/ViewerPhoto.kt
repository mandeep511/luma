package app.luma.feature.viewer.image

import android.graphics.Bitmap
import androidx.collection.mutableLongObjectMapOf
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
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
) {
    val reduced = LumaTheme.motion.reduced
    Spacer(
        modifier.then(
            ViewerPhotoElement(item, loader, zoom, active, displayLongPx, reduced, onPreview)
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
) : ModifierNodeElement<ViewerPhotoNode>() {
    override fun create() =
        ViewerPhotoNode(item, loader, zoom, active, displayLongPx, reducedMotion, onPreview)

    override fun update(node: ViewerPhotoNode) =
        node.update(item, loader, zoom, active, displayLongPx, reducedMotion, onPreview)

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

private class ViewerPhotoNode(
    var item: MediaItem,
    var loader: ViewerImageLoader,
    var zoom: ViewerZoomReadout?,
    var active: Boolean,
    var displayLongPx: Int,
    var reducedMotion: Boolean,
    var onPreview: (() -> Unit)?,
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
    ) {
        val itemChanged =
            item.id != this.item.id ||
                item.revision != this.item.revision ||
                item.uri != this.item.uri
        val loaderChanged = loader !== this.loader
        val tilesChanged = zoom !== this.zoom || active != this.active
        this.item = item
        this.loader = loader
        this.zoom = zoom
        this.active = active
        this.displayLongPx = displayLongPx
        this.reducedMotion = reducedMotion
        this.onPreview = onPreview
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
        if (tilesChanged) syncTiles()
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
        fadeJob?.cancel()
        fadeJob = null
        front = null
        back = null
        thumb = null
        thumbShortSide = 0
        previewLong.intValue = 0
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
            tiles.start(coroutineScope, z, item, loader, fitW, fitH, previewLong)
        } else {
            tiles.stop()
        }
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
    private suspend fun show(bitmap: Bitmap) {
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
        if (b != null) drawLayer(b, 1f) else thumb?.let { drawLayer(it, 1f) }
        front?.let { drawLayer(it, frontAlpha.value) }
        tiles.draw(this)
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
    ) {
        stop()
        this.scope = scope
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
                        Tile(key, bitmap.asImageBitmap(), bitmap.allocationByteCount, l, t, r, b)
                    )
            }
        }
        pruneIfComplete()
    }

    private fun landed(tile: Tile) {
        cache.put(tile.key, tile)
        if (tile.key !in cache) return // evicted immediately (cannot happen: insert is protected)
        var i = 0
        while (i < drawList.size && drawList[i].sample >= tile.sample) i++
        drawList.add(i, tile) // coarse first, finer on top
        invalidate()
        pruneIfComplete()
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
    }

    fun draw(scope: DrawScope) {
        val list = drawList
        if (list.isEmpty()) return
        val w = scope.size.width
        val h = scope.size.height
        for (i in 0 until list.size) {
            val t = list[i]
            scope.drawStretched(t.image, t.left * w, t.top * h, t.right * w, t.bottom * h, 1f)
        }
    }

    private companion object {
        const val UNSETTLED = -1L
        const val RELEASE = -2L
        const val OPEN = -3L
    }
}

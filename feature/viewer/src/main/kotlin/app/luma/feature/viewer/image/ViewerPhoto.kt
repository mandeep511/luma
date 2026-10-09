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
import app.luma.feature.viewer.zoom.ViewerZoomReadout
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * One photo, progressively: the grid's square thumbnail (soft, extended to the full frame), then a
 * screen-resolution preview that develops over it (opacity only), then region tiles while zoomed.
 *
 * The caller sizes this to the image's fit rect and applies zoom and dismiss transforms with a
 * graphicsLayer around it; this fills its bounds in content coordinates, so tiles magnify with the
 * same display list. Pixels land through a draw-only node: no recomposition when a bitmap arrives,
 * no allocation in draw.
 *
 * [active] marks the settled current page: it decodes first, gets a larger preview for the first
 * zoom steps, and is the only page that decodes tiles (when [zoom] is not null).
 */
@Composable
fun ViewerPhoto(
    item: MediaItem,
    loader: ViewerImageLoader,
    zoom: ViewerZoomReadout?,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    Spacer(modifier.then(ViewerPhotoElement(item, loader, zoom, active)))
}

/** Develop timings (motion.md 1.3 / 8a): thumbnail focuses into the preview, opacity only. */
internal object ViewerPhotoMotion {
    const val DEVELOP_FROM_THUMB_MS = 160
    const val FADE_IN_MS = 120
}

private data class ViewerPhotoElement(
    val item: MediaItem,
    val loader: ViewerImageLoader,
    val zoom: ViewerZoomReadout?,
    val active: Boolean,
) : ModifierNodeElement<ViewerPhotoNode>() {
    override fun create() = ViewerPhotoNode(item, loader, zoom, active)

    override fun update(node: ViewerPhotoNode) = node.update(item, loader, zoom, active)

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
) : Modifier.Node(), DrawModifierNode, LayoutAwareModifierNode {
    override val shouldAutoInvalidate: Boolean
        get() = false

    private var thumb: ImageBitmap? = null
    private var preview: ImageBitmap? = null
    private var previewJob: Job? = null

    /** Long side requested from the loader (in flight or landed); 0 = nothing yet. */
    private var requestedSide = 0

    /** 0 = thumbnail only, 1 = preview fully developed. Snapshot state read only in draw. */
    private val reveal = Animatable(0f)

    // Snapshot state read by the tile planner (snapshotFlow), written rarely.
    private val fitW = mutableIntStateOf(0)
    private val fitH = mutableIntStateOf(0)
    private val previewLong = mutableIntStateOf(0)

    private val tiles = TileLayer { if (isAttached) invalidateDraw() }

    override fun onAttach() {
        bindItem()
        syncTiles()
    }

    override fun onDetach() {
        // The node scope is cancelled with the node; drop references so pixels can be freed.
        tiles.stop()
        previewJob = null
        requestedSide = 0
        preview = null
        thumb = null
        previewLong.intValue = 0
    }

    fun update(
        item: MediaItem,
        loader: ViewerImageLoader,
        zoom: ViewerZoomReadout?,
        active: Boolean,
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
        if (!isAttached) return
        if (itemChanged || loaderChanged) {
            tiles.stop()
            previewJob?.cancel()
            previewJob = null
            requestedSide = 0
            preview = null
            previewLong.intValue = 0
            bindItem()
            syncTiles()
            invalidateDraw()
        } else {
            if (tilesChanged) syncTiles()
            requestPreview() // becoming active upgrades the preview
        }
    }

    override fun onRemeasured(size: IntSize) {
        if (size.width == fitW.intValue && size.height == fitH.intValue) return
        fitW.intValue = size.width
        fitH.intValue = size.height
        requestPreview()
    }

    private fun bindItem() {
        thumb = loader.peekThumbnail(item)?.asImageBitmap()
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
        val target = TileMath.previewTargetSide(fitLong, sourceLong, active)
        // Already have (or are getting) this much, within 10%: no new decode.
        if (target * 10 <= requestedSide * 11) return
        previewJob?.cancel()
        requestedSide = target
        val forActive = active
        val item = item
        val loader = loader
        previewJob = coroutineScope.launch {
            val bitmap: Bitmap?
            if (forActive) {
                PreviewLane.begin()
                try {
                    bitmap = loader.preview(item, target)
                } finally {
                    PreviewLane.end()
                }
            } else {
                yield() // let the active page, attached in the same frame, enter the lane
                PreviewLane.awaitIdle()
                bitmap = loader.preview(item, target)
            }
            if (bitmap != null) show(bitmap) else if (preview != null) settleReveal()
        }
    }

    private suspend fun show(bitmap: Bitmap) {
        val hadPreview = preview != null
        preview = bitmap.asImageBitmap()
        previewLong.intValue = max(bitmap.width, bitmap.height)
        // A sharper copy of what is already showing swaps in place (no second develop).
        if (!hadPreview) reveal.snapTo(0f)
        invalidateDraw()
        settleReveal()
    }

    /** Finishes the develop (also one interrupted by an upgrade decode), then drops the thumb. */
    private suspend fun settleReveal() {
        if (reveal.value < 1f) {
            val ms =
                if (thumb != null) ViewerPhotoMotion.DEVELOP_FROM_THUMB_MS
                else ViewerPhotoMotion.FADE_IN_MS
            reveal.animateTo(1f, tween(ms, easing = LumaEasing.Decelerate))
        }
        thumb = null // fully covered from now on
        invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        val p = preview
        val a = if (p == null) 0f else reveal.value
        if (a < 1f) thumb?.let { drawSoftThumb(it) }
        if (p != null && a > 0f) drawStretched(p, 0f, 0f, size.width, size.height, a)
        tiles.draw(this)
    }

    /**
     * The thumbnail is the photo's centre square: draw it there, so it lines up with the preview
     * that replaces it. The bands outside get the thumb's outermost strip stretched outward
     * (continuous at the seam, soft by construction) instead of empty canvas.
     */
    private fun DrawScope.drawSoftThumb(img: ImageBitmap) {
        val w = size.width
        val h = size.height
        val side = min(w, h)
        val x0 = (w - side) / 2f
        val y0 = (h - side) / 2f
        val ts = min(img.width, img.height)
        val sx = (img.width - ts) / 2
        val sy = (img.height - ts) / 2
        val strip = max(1, ts / 16)
        val wi = ceil(w).toInt()
        val hi = ceil(h).toInt()
        if (y0 >= 0.5f) {
            val band = ceil(y0).toInt()
            drawImage(
                img,
                srcOffset = IntOffset(sx, sy),
                srcSize = IntSize(ts, strip),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(wi, band),
                filterQuality = FilterQuality.Low,
            )
            val bottom = (y0 + side).toInt()
            drawImage(
                img,
                srcOffset = IntOffset(sx, sy + ts - strip),
                srcSize = IntSize(ts, strip),
                dstOffset = IntOffset(0, bottom),
                dstSize = IntSize(wi, hi - bottom),
                filterQuality = FilterQuality.Low,
            )
        } else if (x0 >= 0.5f) {
            val band = ceil(x0).toInt()
            drawImage(
                img,
                srcOffset = IntOffset(sx, sy),
                srcSize = IntSize(strip, ts),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(band, hi),
                filterQuality = FilterQuality.Low,
            )
            val right = (x0 + side).toInt()
            drawImage(
                img,
                srcOffset = IntOffset(sx + ts - strip, sy),
                srcSize = IntSize(strip, ts),
                dstOffset = IntOffset(right, 0),
                dstSize = IntSize(wi - right, hi),
                filterQuality = FilterQuality.Low,
            )
        }
        val sideI = side.roundToInt()
        drawImage(
            img,
            srcOffset = IntOffset(sx, sy),
            srcSize = IntSize(ts, ts),
            dstOffset = IntOffset(x0.roundToInt(), y0.roundToInt()),
            dstSize = IntSize(sideI, sideI),
            filterQuality = FilterQuality.Low,
        )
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

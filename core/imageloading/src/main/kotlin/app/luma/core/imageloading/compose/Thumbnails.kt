package app.luma.core.imageloading.compose

import android.graphics.Bitmap
import android.animation.ValueAnimator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.paint
import androidx.compose.ui.layout.ContentScale
import app.luma.core.model.MediaItem
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import app.luma.core.common.traceSection
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.imageloading.ThumbnailSizes
import app.luma.core.model.MediaId
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * A painter whose pixels arrive later. The bitmap is snapshot state read only in [onDraw] (and
 * [intrinsicSize], read by the tile's draw), so a thumbnail landing invalidates that one cell's
 * draw and nothing recomposes. Remember one per cell.
 *
 * [show] is identity-aware. A re-bind of the same photo that misses the memory cache (a new size
 * bucket, an eviction, a returning page) keeps the pixels already on screen instead of blanking the
 * cell; the sharp bucket replaces them when it lands. A different photo always clears them, so a
 * reused grid cell can never flash the previous item.
 */
class ThumbnailPainter : Painter() {
    private var image: ImageBitmap? by mutableStateOf(null)
    // Only the painter draw observes this value; developing pixels never compose their cell.
    internal var developAlpha: Float by mutableFloatStateOf(1f)
    private var identity: ThumbnailKey? = null

    /**
     * True once pixels are available. Read it only in small, non-scrolling surfaces (a folder card's
     * skeleton): the read subscribes the caller to the first landing, which is a one-off compose,
     * not a per-frame cost. Grid cells never read it.
     */
    val hasImage: Boolean
        get() = image != null

    /** Set when the source reported a typed failure; read by composition (rare) for badges. */
    var failure: ThumbnailResult.Failed.Reason? by mutableStateOf(null)
        internal set

    internal fun show(bitmap: Bitmap?, alpha: Float = 1f, identity: ThumbnailKey? = null) {
        developAlpha = alpha
        val samePhoto = identity != null && identity.samePhoto(this.identity)
        this.identity = identity
        val current = image
        if (bitmap == null) {
            failure = null
            // Same photo, no pixels for this size yet: keep what is on screen and let it sharpen.
            if (current != null && !samePhoto) image = null
            return
        }
        if (current != null && current.asAndroidBitmap() === bitmap) return
        image = bitmap.asImageBitmap()
        failure = null
    }

    override val intrinsicSize: Size
        get() = image?.let { Size(it.width.toFloat(), it.height.toFloat()) } ?: Size.Unspecified

    override fun DrawScope.onDraw() {
        val img = image ?: return
        drawImage(
            img,
            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            alpha = developAlpha,
        )
    }
}

/** The same photo at any size: pixels may be reused, a different item may not. */
internal fun ThumbnailKey.samePhoto(other: ThumbnailKey?): Boolean =
    other != null &&
        other.mediaId == mediaId &&
        other.revision == revision &&
        other.rotationDegrees == rotationDegrees &&
        other.secure == secure

/**
 * Binds a cell to the pipeline without composition work: the node peeks the memory cache
 * synchronously when attached or re-bound (so cached cells draw in the first frame), otherwise
 * launches a [LoadPriority.Visible] load in its own coroutine scope. Detaching the node (the cell
 * scrolled away, or lazy-layout reuse) cancels that scope, which cancels the decode.
 *
 * Inputs are primitives so the element compares cheaply and nothing is allocated per recomposition.
 * [mediaId] = 0 means "no item yet" (unloaded placeholder slot).
 */
fun Modifier.thumbnail(
    pipeline: ThumbnailPipeline,
    painter: ThumbnailPainter,
    mediaId: Long,
    revision: Long,
    rotationDegrees: Int,
    uri: String,
    sizePx: Int,
    secure: Boolean = false,
): Modifier =
    this then
        ThumbnailElement(pipeline, painter, mediaId, revision, rotationDegrees, uri, sizePx, secure)

private data class ThumbnailElement(
    val pipeline: ThumbnailPipeline,
    val painter: ThumbnailPainter,
    val mediaId: Long,
    val revision: Long,
    val rotation: Int,
    val uri: String,
    val sizePx: Int,
    val secure: Boolean,
) : ModifierNodeElement<ThumbnailNode>() {
    override fun create() =
        ThumbnailNode(pipeline, painter, mediaId, revision, rotation, uri, sizePx, secure)

    override fun update(node: ThumbnailNode) =
        node.update(pipeline, painter, mediaId, revision, rotation, uri, sizePx, secure)

    override fun InspectorInfo.inspectableProperties() {
        name = "thumbnail"
        properties["mediaId"] = mediaId
        properties["sizePx"] = sizePx
    }
}

private class ThumbnailNode(
    var pipeline: ThumbnailPipeline,
    var painter: ThumbnailPainter,
    var mediaId: Long,
    var revision: Long,
    var rotation: Int,
    var uri: String,
    var sizePx: Int,
    var secure: Boolean,
) : Modifier.Node(), CompositionLocalConsumerModifierNode {
    private var binding: ThumbnailBinding? = null
    private var key: ThumbnailKey? = null

    override val shouldAutoInvalidate: Boolean
        get() = false

    override fun onAttach() {
        binding = ThumbnailBinding(coroutineScope) {
            currentValueOf(LocalThumbnailReducedMotion) || !ValueAnimator.areAnimatorsEnabled()
        }
        bind()
    }

    override fun onDetach() {
        binding?.cancel()
        binding = null
    }

    fun update(
        pipeline: ThumbnailPipeline,
        painter: ThumbnailPainter,
        mediaId: Long,
        revision: Long,
        rotation: Int,
        uri: String,
        sizePx: Int,
        secure: Boolean,
    ) {
        val changed =
            pipeline !== this.pipeline ||
                painter !== this.painter ||
                mediaId != this.mediaId ||
                revision != this.revision ||
                rotation != this.rotation ||
                sizePx != this.sizePx ||
                uri != this.uri ||
                secure != this.secure
        this.pipeline = pipeline
        this.painter = painter
        this.mediaId = mediaId
        this.revision = revision
        this.rotation = rotation
        this.uri = uri
        this.sizePx = sizePx
        this.secure = secure
        if (changed && isAttached) {
            bind()
        }
    }

    private fun bind() {
        if (mediaId == 0L || sizePx <= 0) {
            binding?.cancel()
            painter.show(null)
            return
        }
        traceSection("Grid.bindThumbnail") {
            val key =
                this.key?.takeIf {
                    it.mediaId.value == mediaId &&
                        it.revision == revision &&
                        it.rotationDegrees == rotation &&
                        it.secure == secure
                } ?: ThumbnailKey(MediaId(mediaId), revision, rotation, secure = secure).also {
                    this.key = it
                }
            binding?.bind(pipeline, painter, key, uri, sizePx)
        }
    }
}

/** App-level reduced motion, provided without coupling the image pipeline to a design system. */
val LocalThumbnailReducedMotion = staticCompositionLocalOf { false }

/**
 * One node's cancellable pixel publication. Memory hits and upgrades are immediate. Only a fresh
 * first image develops, on the frame clock, with no bitmap copy or per-index delay. The generation
 * prevents a decoder that ignores cancellation from painting into a reused cell.
 */
internal class ThumbnailBinding(
    private val scope: CoroutineScope,
    private val nextFrame: suspend () -> Long = { withFrameNanos { it } },
    private val reducedMotion: () -> Boolean,
) {
    private var waitingSince = 0L

    private fun finishWait(outcome: String) {
        if (waitingSince == 0L) return
        if (System.nanoTime() - waitingSince >= 100_000_000L) traceSection("Thumb.over100ms") {}
        waitingSince = 0L
        traceSection(outcome) {}
    }

    private var generation = 0L
    private var job: Job? = null

    fun cancel() {
        finishWait("Thumb.leftBlank")
        generation++
        job?.cancel()
        job = null
    }

    fun bind(
        pipeline: ThumbnailPipeline,
        painter: ThumbnailPainter,
        key: ThumbnailKey,
        uri: String,
        sizePx: Int,
    ) {
        cancel()
        val token = generation
        val cached = pipeline.peek(key, sizePx, sizePx)
        painter.show(cached, identity = key)
        if (app.luma.core.common.LumaTrace.tracer.isEnabled && !key.secure) {
            if (painter.hasImage) traceSection("Thumb.immediate") {}
            else {
                traceSection("Thumb.waiting") {}
                waitingSince = System.nanoTime()
            }
        }
        if (cached != null && ThumbnailSizes.isSharpEnough(cached, sizePx)) return
        val request = ThumbnailRequest(key, uri, sizePx, sizePx, LoadPriority.Visible)
        job = scope.launch {
            val result = pipeline.load(request)
            ensureActive()
            if (token != generation) return@launch
            when (result) {
                is ThumbnailResult.Ready -> {
                    finishWait("Thumb.arrived")
                    val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                    if (cached != null || result.fromMemory || reducedMotion() || scale <= 0f) {
                        painter.show(result.bitmap, identity = key)
                    } else {
                        painter.show(result.bitmap, alpha = THUMBNAIL_INITIAL_ALPHA, identity = key)
                        val started = nextFrame()
                        do {
                            val now = nextFrame()
                            ensureActive()
                            if (token != generation) return@launch
                            if (reducedMotion()) {
                                painter.developAlpha = 1f
                                return@launch
                            }
                            painter.developAlpha = thumbnailDevelopAlpha(now - started, scale)
                        } while (painter.developAlpha < 1f)
                    }
                }
                is ThumbnailResult.Failed -> {
                    finishWait("Thumb.failed")
                    if (cached == null) painter.failure = result.reason
                }
            }
        }
    }
}

/** One remembered modifier per visible original. Binding cancels when the sheet detaches. */
fun ThumbnailPipeline.originalPreview(item: MediaItem, sizePx: Int): Modifier {
    val painter = ThumbnailPainter()
    return Modifier.thumbnail(this, painter, item.id.value, item.revision, 0, item.uri, sizePx)
        .paint(painter, sizeToIntrinsics = false, contentScale = ContentScale.Crop)
}

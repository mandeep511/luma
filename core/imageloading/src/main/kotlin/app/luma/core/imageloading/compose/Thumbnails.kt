package app.luma.core.imageloading.compose

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.node.ModifierNodeElement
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
import kotlinx.coroutines.launch

/**
 * A painter whose pixels arrive later. The bitmap is snapshot state read only in [onDraw] (and
 * [intrinsicSize], read by the tile's draw), so a thumbnail landing invalidates that one cell's
 * draw and nothing recomposes. Remember one per cell.
 */
class ThumbnailPainter : Painter() {
    private var image: ImageBitmap? by mutableStateOf(null)

    /** Set when the source reported a typed failure; read by composition (rare) for badges. */
    var failure: ThumbnailResult.Failed.Reason? by mutableStateOf(null)
        internal set

    internal fun show(bitmap: Bitmap?) {
        val current = image
        if (bitmap == null) {
            if (current != null) image = null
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
        )
    }
}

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
) : Modifier.Node() {
    private var job: Job? = null
    private var key: ThumbnailKey? = null

    override val shouldAutoInvalidate: Boolean
        get() = false

    override fun onAttach() = bind()

    override fun onDetach() {
        job = null // the node scope is cancelled with the node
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
            job?.cancel()
            job = null
            bind()
        }
    }

    private fun bind() {
        if (mediaId == 0L || sizePx <= 0) {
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
            val cached = pipeline.peek(key, sizePx, sizePx)
            painter.show(cached)
            if (cached != null && ThumbnailSizes.isSharpEnough(cached, sizePx)) return
            val request = ThumbnailRequest(key, uri, sizePx, sizePx, LoadPriority.Visible)
            job = coroutineScope.launch {
                when (val result = pipeline.load(request)) {
                    is ThumbnailResult.Ready -> painter.show(result.bitmap)
                    is ThumbnailResult.Failed -> if (cached == null) painter.failure = result.reason
                }
            }
        }
    }
}

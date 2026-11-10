package app.luma.feature.people.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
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
import app.luma.core.imageloading.ThumbnailSizes
import app.luma.feature.people.data.FaceCropKey
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.data.FaceRef
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A face crop whose pixels arrive later. The bitmap is snapshot state read only in [onDraw], so a
 * crop landing invalidates that one cover's draw and nothing recomposes or re-measures (the
 * intrinsic size is always unspecified: the cover's square decides the size).
 */
@Stable
class FaceCropPainter : Painter() {
    private var image: ImageBitmap? by mutableStateOf(null)

    internal fun show(bitmap: Bitmap?) {
        val current = image
        if (bitmap == null) {
            if (current != null) image = null
            return
        }
        if (current != null && current.asAndroidBitmap() === bitmap) return
        image = bitmap.asImageBitmap()
    }

    override val intrinsicSize: Size
        get() = Size.Unspecified

    override fun DrawScope.onDraw() {
        val img = image ?: return
        drawImage(img, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
    }
}

/**
 * Binds a cover to the face loader without composition work (same shape as the grid's
 * `Modifier.thumbnail`): peeks the memory cache synchronously on attach, otherwise loads in the
 * node's own scope, which detaching cancels. [ref] null draws the placeholder.
 */
internal fun Modifier.faceCrop(
    loader: FaceImageLoader,
    painter: FaceCropPainter,
    ref: FaceRef?,
    sizePx: Int,
): Modifier = this then FaceCropElement(loader, painter, ref, sizePx)

private data class FaceCropElement(
    val loader: FaceImageLoader,
    val painter: FaceCropPainter,
    val ref: FaceRef?,
    val sizePx: Int,
) : ModifierNodeElement<FaceCropNode>() {
    override fun create() = FaceCropNode(loader, painter, ref, sizePx)

    override fun update(node: FaceCropNode) = node.update(loader, painter, ref, sizePx)

    override fun InspectorInfo.inspectableProperties() {
        name = "faceCrop"
        properties["faceId"] = ref?.faceId
        properties["sizePx"] = sizePx
    }
}

private class FaceCropNode(
    var loader: FaceImageLoader,
    var painter: FaceCropPainter,
    var ref: FaceRef?,
    var sizePx: Int,
) : Modifier.Node() {
    private var job: Job? = null
    private var key: FaceCropKey? = null

    override val shouldAutoInvalidate: Boolean
        get() = false

    override fun onAttach() = bind()

    override fun onDetach() {
        job = null // the node scope is cancelled with the node
    }

    fun update(loader: FaceImageLoader, painter: FaceCropPainter, ref: FaceRef?, sizePx: Int) {
        val changed =
            loader !== this.loader ||
                painter !== this.painter ||
                ref != this.ref ||
                sizePx != this.sizePx
        this.loader = loader
        this.painter = painter
        this.ref = ref
        this.sizePx = sizePx
        if (changed && isAttached) {
            job?.cancel()
            job = null
            bind()
        }
    }

    private fun bind() {
        val ref = ref
        if (ref == null || sizePx <= 0) {
            painter.show(null)
            return
        }
        traceSection("People.bindCover") {
            val bucket = ThumbnailSizes.bucketFor(sizePx)
            val k =
                this.key?.takeIf {
                    it.faceId == ref.faceId && it.revision == ref.revision && it.sizePx == bucket
                } ?: FaceCropKey(ref.faceId, ref.revision, bucket).also { this.key = it }
            val cached = loader.peekFace(k)
            painter.show(cached)
            if (cached != null) return
            val target = painter
            job = coroutineScope.launch { loader.face(ref, k)?.let(target::show) }
        }
    }
}

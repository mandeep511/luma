package app.luma.feature.people.data

import androidx.compose.runtime.Immutable
import app.luma.core.model.NormBox
import kotlin.math.max
import kotlin.math.min

/**
 * Everything needed to draw one face: which photo, its cache identity, and where the face is.
 *
 * @param orientationDegrees clockwise rotation that turns the stored pixels into the displayed
 *   image (MediaStore `ORIENTATION`), or [ORIENTATION_UNKNOWN] when the caller doesn't know it; the
 *   loader then decodes through ImageDecoder, which applies EXIF orientation itself.
 * @param box the face in normalized coordinates of the displayed (oriented) image.
 */
@Immutable
data class FaceRef(
    val faceId: Long,
    val mediaId: Long,
    val uri: String,
    val revision: Long,
    val orientationDegrees: Int,
    val box: NormBox,
) {
    companion object {
        const val ORIENTATION_UNKNOWN: Int = -1
    }
}

/**
 * Cache identity of a decoded face crop. Built once per bound face (the cell node keeps it), so
 * memory-cache peeks allocate nothing.
 */
data class FaceCropKey(val faceId: Long, val revision: Long, val sizePx: Int)

/**
 * Pure framing math for face covers and evidence crops. No Android types, so it is unit tested on
 * the JVM.
 */
object FaceFraming {
    /** Cover crop side as a multiple of the face's longer side: head and a little shoulder. */
    const val COVER_SCALE: Float = 2.2f

    /** Evidence crop in review: tighter, so the face itself is what the user judges. */
    const val EVIDENCE_SCALE: Float = 1.6f

    /** The crop centre sits this share of the crop side below the face centre (headroom). */
    const val HEADROOM: Float = 0.06f

    /**
     * A square crop around [face] in a displayed image of [imageW] x [imageH] pixels, as a
     * normalized box of that image. The square never leaves the image: it shifts inward first and
     * shrinks only when the image itself is smaller. A degenerate box yields the centred square.
     */
    fun squareCrop(face: NormBox, imageW: Int, imageH: Int, scale: Float = COVER_SCALE): NormBox {
        if (imageW <= 0 || imageH <= 0) return NormBox.Full
        val w = imageW.toFloat()
        val h = imageH.toFloat()
        val l = face.left.coerceIn(0f, 1f)
        val t = face.top.coerceIn(0f, 1f)
        val r = face.right.coerceIn(0f, 1f)
        val b = face.bottom.coerceIn(0f, 1f)
        val limit = min(w, h)
        if (r <= l || b <= t) {
            val left = (w - limit) / 2f
            val top = (h - limit) / 2f
            return NormBox(left / w, top / h, (left + limit) / w, (top + limit) / h)
        }
        val faceSide = max((r - l) * w, (b - t) * h)
        val side = (faceSide * scale).coerceIn(1f, limit)
        val cx = (l + r) / 2f * w
        val cy = (t + b) / 2f * h + side * HEADROOM
        val left = (cx - side / 2f).coerceIn(0f, w - side)
        val top = (cy - side / 2f).coerceIn(0f, h - side)
        return NormBox(left / w, top / h, (left + side) / w, (top + side) / h)
    }

    /** 0, 90, 180 or 270 for any multiple of 90 (negative included). */
    fun normalizeDegrees(degrees: Int): Int = ((degrees % 360) + 360) % 360 / 90 * 90

    /**
     * Maps a box in displayed (oriented) coordinates back to the stored pixels, given the clockwise
     * rotation [degrees] that turns stored into displayed. Same convention as the viewer's tiles.
     */
    fun orientedToRaw(box: NormBox, degrees: Int): NormBox =
        when (normalizeDegrees(degrees)) {
            90 -> NormBox(box.top, 1f - box.right, box.bottom, 1f - box.left)
            180 -> NormBox(1f - box.right, 1f - box.bottom, 1f - box.left, 1f - box.top)
            270 -> NormBox(1f - box.bottom, box.left, 1f - box.top, box.right)
            else -> box
        }

    /** True when [degrees] swaps width and height. */
    fun swapsAxes(degrees: Int): Boolean = normalizeDegrees(degrees).let { it == 90 || it == 270 }

    /** Largest power-of-two sample size that keeps a [regionPx] side at least [targetPx]. */
    fun sampleSize(regionPx: Int, targetPx: Int): Int {
        if (targetPx <= 0) return 1
        var sample = 1
        while (regionPx / (sample * 2) >= targetPx) sample *= 2
        return sample
    }
}

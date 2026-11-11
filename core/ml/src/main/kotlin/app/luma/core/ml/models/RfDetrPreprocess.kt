package app.luma.core.ml.models

import android.graphics.Bitmap
import app.luma.core.ml.pipeline.Tensors

/**
 * RF-DETR Nano input preparation: **square stretch** (never letterbox padding), RGB, NCHW, ImageNet
 * mean/std — `(v/255 - mean) / std`. This is deliberately *not* `Tensors.letterboxRgb01`: RF-DETR's
 * box head is trained on a full-frame resize, so boxes map back by dividing by [SIZE] instead of
 * undoing a scale-and-pad.
 *
 * The detector owns the convention: [RfDetrNanoDetector.detect] and
 * [RfDetrNanoDetector.detectNormalized] take an **already preprocessed** buffer. Decoding pixels
 * belongs to the Decode lane, so the pipeline calls [fillFromBitmap] there and only the invoke sees
 * the slot.
 */
object RfDetrPreprocess {
    const val SIZE: Int = 384
    const val CHANNELS: Int = 3

    val MEAN: FloatArray
        get() = Tensors.IMAGENET_MEAN

    val STD: FloatArray
        get() = Tensors.IMAGENET_STD

    fun elements(size: Int = SIZE): Int = CHANNELS * size * size

    /** Square-stretch [src] to `size x size`, then NCHW ImageNet-normalized RGB into [out]. */
    fun fillFromBitmap(src: Bitmap, out: FloatArray, size: Int = SIZE) {
        require(out.size == elements(size)) {
            "RF-DETR input needs ${elements(size)} floats, got ${out.size}"
        }
        Tensors.nchw(src, size, out, Tensors.IMAGENET_MEAN, Tensors.IMAGENET_STD)
    }

    /**
     * Already square-stretched ARGB pixels (row-major, `size * size`) -> NCHW normalized RGB. Split
     * out from the bitmap path so the normalization is testable without Android graphics.
     */
    fun fillFromPixels(pixels: IntArray, out: FloatArray, size: Int = SIZE) {
        require(pixels.size >= size * size) {
            "need ${size * size} pixels, got ${pixels.size}"
        }
        require(out.size == elements(size)) {
            "RF-DETR input needs ${elements(size)} floats, got ${out.size}"
        }
        Tensors.fillNchw(
            pixels,
            size * size,
            out,
            Tensors.IMAGENET_MEAN,
            Tensors.IMAGENET_STD,
            bgr = false,
            raw255 = false,
        )
    }
}

package app.luma.core.ml.pipeline

import android.graphics.Bitmap
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Debug-only capture of one face-pipeline pass: decoded pixels, the detector tensor, raw and mapped
 * landmarks, the aligned crop and the ArcFace tensor. Nothing here runs unless a debugging operator
 * sets [pending] through `app.luma.debug.DUMP_FACE_STAGES`; release builds never register that
 * receiver. Files stay in the app's private storage and are expected to be pulled and deleted.
 *
 * Format (documented in `docs/development/face-golden-protocol.md`):
 * - `decoded.ppm` P6 RGB8 at the detector decode size (long side 1280, never upscaled)
 * - `detector.f32` float32 little-endian NCHW BGR 0..255, `size ^ 2` per plane
 * - `detector.txt` size/geometry/layout descriptor
 * - `landmarks.txt` raw detector pixels plus normalized mapped coordinates for the largest face
 * - `crop-<i>.ppm` 112x112 RGB8 aligned crop
 * - `arcface-<i>.f32` float32 LE NCHW RGB `(x-127.5)/127.5`
 * - `arcface-<i>.txt` shape/layout descriptor
 */
object FaceStageDump {
    class Request(val assetId: Long, val dir: File)

    @Volatile var pending: Request? = null

    fun matches(assetId: Long): Request? = pending?.takeIf { it.assetId == assetId }

    fun writePpm(file: File, bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val header = "P6\n$w $h\n255\n".toByteArray(Charsets.US_ASCII)
        RandomAccessFile(file, "rw").use { out ->
            out.setLength(0)
            out.write(header)
            val row = ByteArray(w * 3)
            for (y in 0 until h) {
                var o = 0
                for (x in 0 until w) {
                    val p = pixels[y * w + x]
                    row[o++] = ((p shr 16) and 0xff).toByte()
                    row[o++] = ((p shr 8) and 0xff).toByte()
                    row[o++] = (p and 0xff).toByte()
                }
                out.write(row)
            }
        }
    }

    /** Writes an NCHW RGB crop in the model's `-1..1` scale as an RGB8 PPM for visual inspection. */
    fun writeCropPpm(file: File, nchw: FloatArray, size: Int) {
        val plane = size * size
        val header = "P6\n$size $size\n255\n".toByteArray(Charsets.US_ASCII)
        RandomAccessFile(file, "rw").use { out ->
            out.setLength(0)
            out.write(header)
            val row = ByteArray(size * 3)
            for (y in 0 until size) {
                var o = 0
                for (x in 0 until size) {
                    val i = y * size + x
                    fun b(v: Float) = ((v * 127.5f + 127.5f).toInt().coerceIn(0, 255)).toByte()
                    row[o++] = b(nchw[i])
                    row[o++] = b(nchw[plane + i])
                    row[o++] = b(nchw[2 * plane + i])
                }
                out.write(row)
            }
        }
    }

    fun writeFloats(file: File, values: FloatArray) {
        val buf = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) buf.putFloat(v)
        file.writeBytes(buf.array())
    }

    fun writeText(file: File, text: String) {
        file.writeText(text)
    }
}

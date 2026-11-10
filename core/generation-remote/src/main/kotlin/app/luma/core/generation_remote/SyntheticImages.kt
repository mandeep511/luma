package app.luma.core.generation_remote

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Built-in synthetic test images for the multi-reference probe (section 4.3 step 5): never user
 * photos. Pure JVM PNG encoder (RGB, filter 0), so the probe needs no Android graphics.
 */
internal object SyntheticImages {
    const val RED: Int = 0xFFE0201C.toInt()
    const val BLUE: Int = 0xFF1C3FE0.toInt()
    private const val WHITE: Int = 0xFFFFFFFF.toInt()

    const val PROBE_PROMPT: String =
        "Combine both reference images into one picture: put the red square from the first image " +
            "on the left and the blue circle from the second image on the right, on a plain white " +
            "background. Keep both shapes and their colours."

    /** A red square on white. */
    fun redSquare(size: Int = 256): ByteArray =
        png(size, size) { x, y ->
            val m = size / 4
            if (x in m until size - m && y in m until size - m) RED else WHITE
        }

    /** A blue circle on white. */
    fun blueCircle(size: Int = 256): ByteArray =
        png(size, size) { x, y ->
            val c = size / 2
            val r = size / 4
            val dx = x - c
            val dy = y - c
            if (dx * dx + dy * dy <= r * r) BLUE else WHITE
        }

    fun png(width: Int, height: Int, pixel: (Int, Int) -> Int): ByteArray {
        val raw = ByteArray((width * 3 + 1) * height)
        var p = 0
        for (y in 0 until height) {
            raw[p++] = 0 // filter: none
            for (x in 0 until width) {
                val c = pixel(x, y)
                raw[p++] = (c shr 16).toByte()
                raw[p++] = (c shr 8).toByte()
                raw[p++] = c.toByte()
            }
        }
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(raw)
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            compressed.write(buf, 0, n)
        }
        deflater.end()

        val out = ByteArrayOutputStream()
        out.write(
            byteArrayOf(
                0x89.toByte(),
                'P'.code.toByte(),
                'N'.code.toByte(),
                'G'.code.toByte(),
                0x0D,
                0x0A,
                0x1A,
                0x0A,
            )
        )
        val ihdr = ByteArrayOutputStream()
        ihdr.writeInt(width)
        ihdr.writeInt(height)
        ihdr.write(8) // bit depth
        ihdr.write(2) // colour type: RGB
        ihdr.write(0) // compression
        ihdr.write(0) // filter
        ihdr.write(0) // interlace
        chunk(out, "IHDR", ihdr.toByteArray())
        chunk(out, "IDAT", compressed.toByteArray())
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        out.writeInt(data.size)
        val typeBytes = type.encodeToByteArray()
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        out.writeInt(crc.value.toInt())
    }

    private fun ByteArrayOutputStream.writeInt(v: Int) {
        write(v ushr 24 and 0xFF)
        write(v ushr 16 and 0xFF)
        write(v ushr 8 and 0xFF)
        write(v and 0xFF)
    }
}

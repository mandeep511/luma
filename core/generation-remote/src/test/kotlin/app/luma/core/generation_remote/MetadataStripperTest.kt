package app.luma.core.generation_remote

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataStripperTest {
    @Test
    fun pngTextExifTimeAndIccChunksAreRemoved() {
        val clean = SyntheticImages.redSquare(16)
        val dirty =
            insertAfterIhdr(
                clean,
                chunk("tEXt", "Author\u0000Someone".toByteArray()),
                chunk("eXIf", byteArrayOf(0x4D, 0x4D, 0, 42)),
                chunk("tIME", ByteArray(7)),
                chunk("iCCP", "profile\u0000\u0000x".toByteArray()),
            )
        val stripped = MetadataStripper.strip(dirty)
        assertNotNull(stripped)
        val text = String(stripped!!, Charsets.ISO_8859_1)
        assertFalse("tEXt" in text)
        assertFalse("eXIf" in text)
        assertFalse("tIME" in text)
        assertFalse("iCCP" in text)
        assertArrayEquals(clean, stripped)
    }

    @Test
    fun jpegAppSegmentsAndCommentsAreRemoved() {
        val jpeg = ByteArrayOutputStream()
        jpeg.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        segment(jpeg, 0xE0, "JFIF\u0000".toByteArray()) // kept
        segment(jpeg, 0xE1, "Exif\u0000\u0000GPS-DATA".toByteArray()) // EXIF: dropped
        segment(
            jpeg,
            0xE1,
            "http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta/>".toByteArray(),
        ) // XMP: dropped
        segment(jpeg, 0xED, "Photoshop 3.0\u0000IPTC".toByteArray()) // IPTC: dropped
        segment(jpeg, 0xFE, "a comment".toByteArray()) // COM: dropped
        segment(jpeg, 0xDB, ByteArray(65)) // DQT: kept
        segment(jpeg, 0xC0, byteArrayOf(8, 0, 16, 0, 16, 1, 1, 0x11, 0)) // SOF0 16x16: kept
        segment(jpeg, 0xDA, byteArrayOf(1, 1, 0, 0, 0x3F, 0)) // SOS
        jpeg.write(byteArrayOf(0x12, 0x34, 0xFF.toByte(), 0xD9.toByte()))

        val stripped = MetadataStripper.strip(jpeg.toByteArray())
        assertNotNull(stripped)
        val text = String(stripped!!, Charsets.ISO_8859_1)
        assertFalse("Exif" in text)
        assertFalse("GPS" in text)
        assertFalse("xmpmeta" in text)
        assertFalse("IPTC" in text)
        assertFalse("a comment" in text)
        assertTrue("JFIF" in text)
    }

    @Test
    fun unknownFormatsAreRejected() {
        assertNull(MetadataStripper.strip("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray()))
        assertNull(MetadataStripper.strip(ByteArray(10)))
    }

    @Test
    fun syntheticProbeImagesAreValidPngs() {
        val info = app.luma.core.data.generation.ImageHeaders.read(SyntheticImages.blueCircle())
        assertNotNull(info)
        assertTrue(info!!.widthPx == 256 && info.heightPx == 256)
    }

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeInt(out, data.size)
        out.write(type.toByteArray())
        out.write(data)
        val crc = CRC32()
        crc.update(type.toByteArray())
        crc.update(data)
        writeInt(out, crc.value.toInt())
        return out.toByteArray()
    }

    private fun insertAfterIhdr(png: ByteArray, vararg chunks: ByteArray): ByteArray {
        val ihdrEnd = 8 + 12 + 13
        val out = ByteArrayOutputStream()
        out.write(png, 0, ihdrEnd)
        chunks.forEach { out.write(it) }
        out.write(png, ihdrEnd, png.size - ihdrEnd)
        return out.toByteArray()
    }

    private fun segment(out: ByteArrayOutputStream, marker: Int, data: ByteArray) {
        out.write(0xFF)
        out.write(marker)
        val len = data.size + 2
        out.write(len ushr 8)
        out.write(len and 0xFF)
        out.write(data)
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Int) {
        out.write(v ushr 24 and 0xFF)
        out.write(v ushr 16 and 0xFF)
        out.write(v ushr 8 and 0xFF)
        out.write(v and 0xFF)
    }
}

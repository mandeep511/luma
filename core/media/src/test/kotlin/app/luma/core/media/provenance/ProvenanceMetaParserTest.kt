package app.luma.core.media.provenance

import app.luma.core.media.MediaPaths
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Container walking for the cheap provenance pass, on hand-built minimal files. */
class ProvenanceMetaParserTest {
    private val parser = ProvenanceMetaParser()

    private fun jpeg(vararg segments: Pair<Int, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0xFF)
        out.write(0xD8)
        for ((marker, body) in segments) {
            out.write(0xFF)
            out.write(marker)
            val len = body.size + 2
            out.write(len ushr 8)
            out.write(len and 0xFF)
            out.write(body)
        }
        out.write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0, 2)) // SOS: parsing stops here
        out.write(ByteArray(64) { 0x55 })
        return out.toByteArray()
    }

    private fun xmpApp1(packet: String): Pair<Int, ByteArray> =
        0xE1 to ("http://ns.adobe.com/xap/1.0/\u0000" + packet).toByteArray(Charsets.UTF_8)

    @Test
    fun jpegXmpDigitalSourceTypeAttribute() {
        val packet =
            """<x:xmpmeta><rdf:Description Iptc4xmpExt:DigitalSourceType=""" +
                """"http://cv.iptc.org/newscodes/digitalsourcetype/trainedAlgorithmicMedia" """ +
                """xmp:CreatorTool="Adobe Firefly"/></x:xmpmeta>"""
        val meta = parser.parse(ByteArrayInputStream(jpeg(xmpApp1(packet))))
        assertEquals(ContainerFormat.Jpeg, meta.format)
        assertEquals("trainedAlgorithmicMedia", meta.digitalSourceType)
        assertEquals("Adobe Firefly", meta.creatorTool)
        assertFalse(meta.c2paManifestPresent)
        assertFalse(meta.truncated)
    }

    @Test
    fun jpegApp11JumbfMarksC2pa() {
        val jumbf =
            ByteArray(40).also {
                "JP".toByteArray().copyInto(it, 0)
                "jumbc2pa".toByteArray().copyInto(it, 10)
            }
        val meta = parser.parse(ByteArrayInputStream(jpeg(0xEB to jumbf)))
        assertTrue(meta.c2paManifestPresent)
    }

    @Test
    fun jpegExifSoftwareFromIfd0() {
        // Little-endian TIFF with one ASCII entry: Software (0x0131) = "Midjourney".
        val value = "Midjourney\u0000".toByteArray(Charsets.ISO_8859_1)
        val tiff = ByteArrayOutputStream()
        tiff.write(byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 42, 0, 8, 0, 0, 0))
        tiff.write(byteArrayOf(1, 0)) // one entry
        tiff.write(byteArrayOf(0x31, 0x01, 2, 0)) // tag, type ASCII
        tiff.write(byteArrayOf(value.size.toByte(), 0, 0, 0)) // count
        tiff.write(byteArrayOf(26, 0, 0, 0)) // offset of value (8 + 2 + 12 + 4)
        tiff.write(byteArrayOf(0, 0, 0, 0)) // next IFD
        tiff.write(value)
        val body = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff.toByteArray()
        val meta = parser.parse(ByteArrayInputStream(jpeg(0xE1 to body)))
        assertEquals("Midjourney", meta.exifSoftware)
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val len = data.size
        out.write(
            byteArrayOf(
                (len ushr 24).toByte(),
                (len ushr 16).toByte(),
                (len ushr 8).toByte(),
                len.toByte(),
            )
        )
        val t = type.toByteArray(Charsets.ISO_8859_1)
        out.write(t)
        out.write(data)
        val crc =
            CRC32()
                .apply {
                    update(t)
                    update(data)
                }
                .value
        out.write(
            byteArrayOf(
                (crc ushr 24).toByte(),
                (crc ushr 16).toByte(),
                (crc ushr 8).toByte(),
                crc.toByte(),
            )
        )
        return out.toByteArray()
    }

    @Test
    fun pngParametersChunkBeforeIdat() {
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val text =
            "parameters\u0000a cat, Steps: 20, Sampler: Euler a, Seed: 42"
                .toByteArray(Charsets.ISO_8859_1)
        val bytes =
            sig +
                pngChunk("IHDR", ByteArray(13)) +
                pngChunk("tEXt", text) +
                pngChunk("IDAT", ByteArray(8)) +
                pngChunk("tEXt", "Software\u0000late".toByteArray())
        val meta = parser.parse(ByteArrayInputStream(bytes))
        assertEquals(ContainerFormat.Png, meta.format)
        assertTrue(meta.pngTextKeys.contains("parameters"))
        assertTrue(meta.pngParameters!!.contains("Sampler:"))
        // Chunks after IDAT are never read.
        assertNull(meta.pngSoftware)
    }

    @Test
    fun truncatedJpegIsReportedNotThrown() {
        val full = jpeg(xmpApp1("<x:xmpmeta/>"))
        val cut = full.copyOf(10)
        val meta = parser.parse(ByteArrayInputStream(cut))
        assertTrue(meta.truncated)
    }

    @Test
    fun unknownFormatIsEmpty() {
        val meta = parser.parse(ByteArrayInputStream("hello world, not an image".toByteArray()))
        assertEquals(ContainerFormat.Unknown, meta.format)
        assertNull(meta.digitalSourceType)
    }

    @Test
    fun mediaPathsNormalizeAndConflicts() {
        assertEquals("DCIM/Camera", MediaPaths.normalize("DCIM/Camera/"))
        assertNull(MediaPaths.normalize("/"))
        assertEquals("Camera", MediaPaths.displayName("DCIM/Camera"))
        assertEquals("DCIM", MediaPaths.parent("DCIM/Camera"))
        assertEquals(
            "external_primary",
            MediaPaths.volumeOf("content://media/external_primary/images/media/4"),
        )
        assertEquals("IMG_1 (2).jpg", MediaPaths.resolveConflict("IMG_1.jpg", setOf("img_1.jpg")))
        assertEquals(
            "IMG_1 (3).jpg",
            MediaPaths.resolveConflict("IMG_1.jpg", setOf("img_1.jpg", "img_1 (2).jpg")),
        )
    }
}

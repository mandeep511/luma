package app.luma.core.media.provenance

import app.luma.core.media.metadata.XmpFields
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.util.zip.Inflater

/**
 * What the cheap `prov.meta` pass found in a file's container structure
 * (docs/research/ai-image-provenance.md §6.2). Only claims as written; validation (C2PA) is a
 * separate, later step gated on [c2paManifestPresent].
 */
data class ProvenanceMeta(
    val format: ContainerFormat,
    /** A JUMBF/C2PA marker exists (JPEG APP11 `c2pa`, PNG `caBX`, BMFF C2PA uuid, WebP `C2PA`). */
    val c2paManifestPresent: Boolean,
    /** IPTC `Iptc4xmpExt:DigitalSourceType` URI suffix (`trainedAlgorithmicMedia`). */
    val digitalSourceType: String?,
    /** XMP `xmp:CreatorTool`. */
    val creatorTool: String?,
    /** EXIF `Software` (IFD0). */
    val exifSoftware: String?,
    /** EXIF `ImageDescription` (IFD0), trimmed to 256 chars. */
    val exifDescription: String?,
    /** PNG text keys present (`parameters`, `prompt`, `workflow`, `Software`...). */
    val pngTextKeys: List<String>,
    /** A short excerpt of a generator `parameters` chunk (A1111), trimmed to 256 chars. */
    val pngParameters: String?,
    /** PNG `Software` text value. */
    val pngSoftware: String?,
    /** True when the walk stopped early because the file ended (truncated). */
    val truncated: Boolean,
)

enum class ContainerFormat {
    Jpeg,
    Png,
    Bmff,
    WebP,
    Unknown,
}

/**
 * Walks container structure only: JPEG marker segments up to SOS, PNG chunks before IDAT, top-level
 * ISO-BMFF boxes, RIFF/WebP chunks. Pixel data is never read. Reads are bounded by
 * [maxSegmentBytes] per metadata segment and [maxTotalBytes] overall, so a hostile file cannot make
 * the pass allocate or read without limit. Pure JVM; the caller supplies the stream.
 */
class ProvenanceMetaParser(
    private val maxSegmentBytes: Int = 1 shl 20,
    private val maxTotalBytes: Long = 8L shl 20,
) {
    fun parse(input: InputStream): ProvenanceMeta {
        val s = BoundedStream(input, maxTotalBytes)
        val head = ByteArray(12)
        val n = s.readUpTo(head, 0, 12)
        if (n < 4) return empty(ContainerFormat.Unknown, truncated = n < 0)
        return try {
            when {
                head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() -> parseJpeg(s, head, n)
                n >= 8 && head.startsWith(PNG_SIG) -> parsePng(s, head, n)
                n >= 12 && head.ascii(0, 4) == "RIFF" && head.ascii(8, 4) == "WEBP" -> parseWebP(s)
                n >= 8 && head.ascii(4, 4) == "ftyp" -> parseBmff(s, head, n)
                else -> empty(ContainerFormat.Unknown, truncated = false)
            }
        } catch (_: EOFException) {
            empty(ContainerFormat.Unknown, truncated = true)
        }
    }

    // ---- JPEG ----

    private fun parseJpeg(s: BoundedStream, head: ByteArray, n: Int): ProvenanceMeta {
        val acc = Acc(ContainerFormat.Jpeg)
        // `head` holds SOI plus the first bytes of the first marker; replay them.
        val replay = PushbackBytes(head, 2, n - 2, s)
        try {
            while (true) {
                var b = replay.read()
                if (b < 0) {
                    acc.truncated = true
                    break
                }
                if (b != 0xFF) continue // tolerate garbage between segments
                do {
                    b = replay.read()
                } while (b == 0xFF)
                if (b < 0) {
                    acc.truncated = true
                    break
                }
                val marker = b
                if (marker == 0xD9 || marker == 0xDA) break // EOI or SOS: metadata is over
                if (marker in 0xD0..0xD7 || marker == 0x01) continue // no length
                val len = (replay.readU8() shl 8) or replay.readU8()
                if (len < 2) break
                val body = len - 2
                when (marker) {
                    0xE1 -> {
                        val bytes = replay.readBounded(body, maxSegmentBytes)
                        if (bytes != null) jpegApp1(bytes, acc) else replay.skipFully(body.toLong())
                    }
                    0xEB -> {
                        // APP11 JUMBF: look for the c2pa label in the first bytes only.
                        val peek = minOf(body, 64)
                        val bytes = replay.readExact(peek)
                        if (bytes.indexOfAscii("c2pa") >= 0 || bytes.indexOfAscii("jumb") >= 0) {
                            acc.c2pa = true
                        }
                        replay.skipFully((body - peek).toLong())
                    }
                    else -> replay.skipFully(body.toLong())
                }
            }
        } catch (_: EOFException) {
            acc.truncated = true
        }
        return acc.build()
    }

    private fun jpegApp1(bytes: ByteArray, acc: Acc) {
        when {
            bytes.startsWithAscii("Exif\u0000\u0000") -> tiff(bytes, 6, acc)
            bytes.startsWithAscii(XMP_NS) ->
                xmp(String(bytes, XMP_NS.length, bytes.size - XMP_NS.length, Charsets.UTF_8), acc)
            bytes.startsWithAscii(XMP_EXT_NS) -> {
                // Extended XMP: 32-byte GUID + 4 + 4 offsets, then a chunk of the packet.
                val start = XMP_EXT_NS.length + 40
                if (bytes.size > start)
                    xmp(String(bytes, start, bytes.size - start, Charsets.UTF_8), acc)
            }
        }
    }

    /** IFD0 Software (0x0131) and ImageDescription (0x010E) from a TIFF block. */
    private fun tiff(b: ByteArray, base: Int, acc: Acc) {
        if (b.size < base + 8) return
        val little =
            when {
                b[base] == 'I'.code.toByte() && b[base + 1] == 'I'.code.toByte() -> true
                b[base] == 'M'.code.toByte() && b[base + 1] == 'M'.code.toByte() -> false
                else -> return
            }
        fun u16(o: Int): Int =
            if (o + 2 > b.size) -1
            else if (little) (b[o].u8()) or (b[o + 1].u8() shl 8)
            else (b[o].u8() shl 8) or b[o + 1].u8()
        fun u32(o: Int): Long =
            if (o + 4 > b.size) -1
            else if (little)
                (b[o].u8().toLong()) or
                    (b[o + 1].u8().toLong() shl 8) or
                    (b[o + 2].u8().toLong() shl 16) or
                    (b[o + 3].u8().toLong() shl 24)
            else
                (b[o].u8().toLong() shl 24) or
                    (b[o + 1].u8().toLong() shl 16) or
                    (b[o + 2].u8().toLong() shl 8) or
                    b[o + 3].u8().toLong()
        val ifd = u32(base + 4)
        if (ifd < 0 || base + ifd + 2 > b.size) return
        val entries = u16(base + ifd.toInt())
        if (entries <= 0 || entries > 512) return
        for (i in 0 until entries) {
            val e = base + ifd.toInt() + 2 + i * 12
            if (e + 12 > b.size) return
            val tag = u16(e)
            val type = u16(e + 2)
            val count = u32(e + 4)
            if (type != 2 || count <= 0 || count > 4096) continue // ASCII only
            val valueOffset = if (count <= 4) e + 8 else base + u32(e + 8).toInt()
            if (valueOffset < 0 || valueOffset + count > b.size) continue
            val text =
                String(b, valueOffset, count.toInt(), Charsets.ISO_8859_1).trimEnd('\u0000').trim()
            if (text.isEmpty()) continue
            when (tag) {
                0x0131 -> acc.software = text.take(128)
                0x010E -> acc.description = text.take(256)
            }
        }
    }

    private fun xmp(packet: String, acc: Acc) {
        XmpFields.value(packet, "Iptc4xmpExt:DigitalSourceType")?.let {
            acc.sourceType = it.substringAfterLast('/')
        }
        if (acc.sourceType == null) {
            // Some writers use the plain property name without the IPTC prefix.
            XmpFields.value(packet, "DigitalSourceType")?.let {
                acc.sourceType = it.substringAfterLast('/')
            }
        }
        XmpFields.value(packet, "xmp:CreatorTool")?.let { acc.creatorTool = it.take(128) }
    }

    // ---- PNG ----

    private fun parsePng(s: BoundedStream, head: ByteArray, n: Int): ProvenanceMeta {
        val acc = Acc(ContainerFormat.Png)
        val r = PushbackBytes(head, 8, n - 8, s)
        try {
            while (true) {
                val len = r.readU32Be()
                val type = String(r.readExact(4), Charsets.ISO_8859_1)
                if (type == "IDAT" || type == "IEND") break
                when (type) {
                    "tEXt",
                    "iTXt",
                    "zTXt" -> {
                        val bytes = r.readBounded(len.toInt(), maxSegmentBytes)
                        if (bytes != null) pngText(type, bytes, acc) else r.skipFully(len)
                    }
                    "caBX" -> {
                        acc.c2pa = true
                        r.skipFully(len)
                    }
                    else -> r.skipFully(len)
                }
                r.skipFully(4) // CRC
            }
        } catch (_: EOFException) {
            acc.truncated = true
        }
        return acc.build()
    }

    private fun pngText(type: String, b: ByteArray, acc: Acc) {
        val nul = b.indexOf(0)
        if (nul <= 0) return
        val key = String(b, 0, nul, Charsets.ISO_8859_1)
        val value: String? =
            when (type) {
                "tEXt" -> String(b, nul + 1, b.size - nul - 1, Charsets.ISO_8859_1)
                "zTXt" -> if (nul + 2 <= b.size) inflate(b, nul + 2) else null
                else -> {
                    // iTXt: key\0 compFlag compMethod lang\0 translated\0 text
                    if (nul + 3 > b.size) return
                    val compressed = b[nul + 1].toInt() == 1
                    var p = nul + 3
                    val langEnd = b.indexOf(0, p)
                    if (langEnd < 0) return
                    p = langEnd + 1
                    val transEnd = b.indexOf(0, p)
                    if (transEnd < 0) return
                    p = transEnd + 1
                    if (compressed) inflate(b, p) else String(b, p, b.size - p, Charsets.UTF_8)
                }
            }
        if (acc.pngKeys.size < 16) acc.pngKeys += key
        when (key) {
            "parameters" -> acc.pngParameters = value?.take(256)
            "Software" -> acc.pngSoftware = value?.trim()?.take(128)
            "XML:com.adobe.xmp" -> value?.let { xmp(it, acc) }
        }
    }

    private fun inflate(b: ByteArray, offset: Int): String? {
        val inflater = Inflater()
        return try {
            inflater.setInput(b, offset, b.size - offset)
            val out = ByteArrayOutputStream(minOf(b.size * 4, maxSegmentBytes))
            val buf = ByteArray(8192)
            while (!inflater.finished() && out.size() < maxSegmentBytes) {
                val k = inflater.inflate(buf)
                if (k == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buf, 0, k)
            }
            out.toString(Charsets.UTF_8.name())
        } catch (_: java.util.zip.DataFormatException) {
            null
        } finally {
            inflater.end()
        }
    }

    // ---- WebP (RIFF) ----

    private fun parseWebP(s: BoundedStream): ProvenanceMeta {
        val acc = Acc(ContainerFormat.WebP)
        try {
            while (true) {
                val fourcc = String(s.readExact(4), Charsets.ISO_8859_1)
                val len = s.readU32Le()
                val padded = len + (len and 1)
                when (fourcc) {
                    "XMP " -> {
                        val bytes = s.readBounded(len.toInt(), maxSegmentBytes)
                        if (bytes != null) xmp(String(bytes, Charsets.UTF_8), acc)
                        else s.skipFully(len)
                        s.skipFully(padded - len)
                    }
                    "EXIF" -> {
                        val bytes = s.readBounded(len.toInt(), maxSegmentBytes)
                        if (bytes != null) {
                            val base = if (bytes.startsWithAscii("Exif\u0000\u0000")) 6 else 0
                            tiff(bytes, base, acc)
                        } else {
                            s.skipFully(len)
                        }
                        s.skipFully(padded - len)
                    }
                    "C2PA" -> {
                        acc.c2pa = true
                        s.skipFully(padded)
                    }
                    else -> s.skipFully(padded)
                }
            }
        } catch (_: EOFException) {
            // RIFF ends at EOF; not a truncation signal on its own.
        }
        return acc.build()
    }

    // ---- ISO-BMFF (HEIF, AVIF, MP4) ----

    private fun parseBmff(s: BoundedStream, head: ByteArray, n: Int): ProvenanceMeta {
        val acc = Acc(ContainerFormat.Bmff)
        val r = PushbackBytes(head, 0, n, s)
        try {
            var boxes = 0
            while (boxes++ < 64) {
                var size = r.readU32Be()
                val type = String(r.readExact(4), Charsets.ISO_8859_1)
                var header = 8L
                if (size == 1L) {
                    size = r.readU64Be()
                    header = 16L
                } else if (size == 0L) {
                    break // to end of file: mdat at the end, nothing after it
                }
                val body = size - header
                if (body < 0) break
                when (type) {
                    "uuid" -> {
                        val uuid = r.readExact(16)
                        if (uuid.contentEquals(C2PA_UUID)) acc.c2pa = true
                        r.skipFully(body - 16)
                    }
                    "meta" -> {
                        // XMP in HEIF is an item (`mime`, application/rdf+xml) stored in mdat or
                        // idat; the cheap pass reads a bounded meta box and looks for an inline
                        // packet, which covers idat-stored XMP. mdat-stored XMP is left to C2PA/
                        // a full reader later (documented gap).
                        val bytes = r.readBounded(body.toInt(), maxSegmentBytes)
                        if (bytes != null) {
                            val text = String(bytes, Charsets.ISO_8859_1)
                            val start = text.indexOf("<x:xmpmeta")
                            if (start >= 0) {
                                val end = text.indexOf("</x:xmpmeta>", start)
                                val packet =
                                    if (end > start) text.substring(start, end)
                                    else text.substring(start)
                                xmp(
                                    String(packet.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8),
                                    acc,
                                )
                            }
                            if (text.contains("c2pa")) acc.c2pa = true
                        } else {
                            r.skipFully(body)
                        }
                    }
                    "mdat" -> break // pixels; nothing useful follows for the cheap pass
                    else -> r.skipFully(body)
                }
            }
        } catch (_: EOFException) {
            acc.truncated = true
        }
        return acc.build()
    }

    // ---- plumbing ----

    private class Acc(val format: ContainerFormat) {
        var c2pa = false
        var sourceType: String? = null
        var creatorTool: String? = null
        var software: String? = null
        var description: String? = null
        val pngKeys = ArrayList<String>(4)
        var pngParameters: String? = null
        var pngSoftware: String? = null
        var truncated = false

        fun build() =
            ProvenanceMeta(
                format = format,
                c2paManifestPresent = c2pa,
                digitalSourceType = sourceType,
                creatorTool = creatorTool,
                exifSoftware = software,
                exifDescription = description,
                pngTextKeys = pngKeys.toList(),
                pngParameters = pngParameters,
                pngSoftware = pngSoftware,
                truncated = truncated,
            )
    }

    private fun empty(format: ContainerFormat, truncated: Boolean) =
        ProvenanceMeta(format, false, null, null, null, null, emptyList(), null, null, truncated)

    /** Caps total bytes consumed so a lying length field cannot make the pass read forever. */
    private class BoundedStream(private val input: InputStream, private var budget: Long) {
        fun read(): Int {
            if (budget <= 0) throw EOFException()
            val b = input.read()
            if (b >= 0) budget--
            return b
        }

        fun readUpTo(dst: ByteArray, off: Int, len: Int): Int {
            var total = 0
            while (total < len) {
                val k = input.read(dst, off + total, len - total)
                if (k < 0) return if (total == 0) -1 else total
                total += k
            }
            budget -= total
            return total
        }

        fun readExact(len: Int): ByteArray {
            if (len > budget) throw EOFException()
            val out = ByteArray(len)
            if (readUpTo(out, 0, len) != len) throw EOFException()
            return out
        }

        fun readBounded(len: Int, cap: Int): ByteArray? =
            if (len < 0 || len > cap) null else readExact(len)

        fun skipFully(n: Long) {
            if (n <= 0) return
            if (n > budget) throw EOFException()
            var left = n
            while (left > 0) {
                val k = input.skip(left)
                if (k <= 0) {
                    if (input.read() < 0) throw EOFException()
                    left--
                } else {
                    left -= k
                }
            }
            budget -= n
        }

        fun readU32Le(): Long {
            val b = readExact(4)
            return (b[0].u8().toLong()) or
                (b[1].u8().toLong() shl 8) or
                (b[2].u8().toLong() shl 16) or
                (b[3].u8().toLong() shl 24)
        }
    }

    /** Replays already-read header bytes before continuing from the stream. */
    private class PushbackBytes(
        private val buf: ByteArray,
        private var pos: Int,
        count: Int,
        private val s: BoundedStream,
    ) {
        private val end = pos + maxOf(0, count)

        fun read(): Int = if (pos < end) buf[pos++].u8() else s.read()

        fun readU8(): Int {
            val b = read()
            if (b < 0) throw EOFException()
            return b
        }

        fun readExact(len: Int): ByteArray {
            val out = ByteArray(len)
            var i = 0
            while (i < len && pos < end) out[i++] = buf[pos++]
            if (i < len) {
                val rest = s.readExact(len - i)
                System.arraycopy(rest, 0, out, i, rest.size)
            }
            return out
        }

        fun readBounded(len: Int, cap: Int): ByteArray? =
            if (len < 0 || len > cap) null else readExact(len)

        fun skipFully(n: Long) {
            var left = n
            while (left > 0 && pos < end) {
                pos++
                left--
            }
            s.skipFully(left)
        }

        fun readU32Be(): Long {
            val b = readExact(4)
            return (b[0].u8().toLong() shl 24) or
                (b[1].u8().toLong() shl 16) or
                (b[2].u8().toLong() shl 8) or
                b[3].u8().toLong()
        }

        fun readU64Be(): Long {
            val hi = readU32Be()
            val lo = readU32Be()
            return (hi shl 32) or lo
        }
    }

    companion object {
        private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        private const val XMP_NS = "http://ns.adobe.com/xap/1.0/\u0000"
        private const val XMP_EXT_NS = "http://ns.adobe.com/xmp/extension/\u0000"

        /** C2PA manifest-store uuid box for BMFF: d8fec3d6-1b0e-483c-9297-5828877ec481. */
        private val C2PA_UUID =
            byteArrayOf(
                0xD8.toByte(),
                0xFE.toByte(),
                0xC3.toByte(),
                0xD6.toByte(),
                0x1B,
                0x0E,
                0x48,
                0x3C,
                0x92.toByte(),
                0x97.toByte(),
                0x58,
                0x28,
                0x87.toByte(),
                0x7E,
                0xC4.toByte(),
                0x81.toByte(),
            )

        private fun Byte.u8(): Int = toInt() and 0xFF

        private fun ByteArray.startsWith(prefix: ByteArray): Boolean {
            if (size < prefix.size) return false
            for (i in prefix.indices) if (this[i] != prefix[i]) return false
            return true
        }

        private fun ByteArray.startsWithAscii(prefix: String): Boolean {
            if (size < prefix.length) return false
            for (i in prefix.indices) if (this[i] != prefix[i].code.toByte()) return false
            return true
        }

        private fun ByteArray.ascii(offset: Int, len: Int): String =
            if (offset + len > size) "" else String(this, offset, len, Charsets.ISO_8859_1)

        private fun ByteArray.indexOfAscii(needle: String): Int {
            outer@ for (i in 0..size - needle.length) {
                for (j in needle.indices) if (this[i + j] != needle[j].code.toByte()) continue@outer
                return i
            }
            return -1
        }

        private fun ByteArray.indexOf(value: Byte, from: Int = 0): Int {
            for (i in from until size) if (this[i] == value) return i
            return -1
        }

        private fun ByteArray.indexOf(value: Int, from: Int = 0): Int =
            indexOf(value.toByte(), from)
    }
}

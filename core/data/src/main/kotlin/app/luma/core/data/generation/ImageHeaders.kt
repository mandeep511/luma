package app.luma.core.data.generation

/**
 * Header-only image sniffing (no decode): format by magic bytes and pixel size from the PNG IHDR,
 * JPEG SOFn or WebP VP8/VP8L/VP8X header. Used to validate returned bytes before they are stored
 * (downloaded images are untrusted input, section 3.5).
 */
object ImageHeaders {
    data class Info(val mimeType: String, val widthPx: Int, val heightPx: Int)

    fun sniffMime(bytes: ByteArray): String? =
        when {
            bytes.size >= 8 &&
                bytes[0] == 0x89.toByte() &&
                bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'N'.code.toByte() &&
                bytes[3] == 'G'.code.toByte() -> "image/png"
            bytes.size >= 3 &&
                bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xD8.toByte() &&
                bytes[2] == 0xFF.toByte() -> "image/jpeg"
            bytes.size >= 12 &&
                ascii(bytes, 0, "RIFF") &&
                ascii(bytes, 8, "WEBP") -> "image/webp"
            else -> null
        }

    fun read(bytes: ByteArray): Info? =
        when (sniffMime(bytes)) {
            "image/png" -> png(bytes)
            "image/jpeg" -> jpeg(bytes)
            "image/webp" -> webp(bytes)
            else -> null
        }

    private fun png(b: ByteArray): Info? {
        // Signature (8) + length (4) + "IHDR" (4) + width (4) + height (4).
        if (b.size < 24 || !ascii(b, 12, "IHDR")) return null
        return Info("image/png", be32(b, 16), be32(b, 20)).takeIf { it.widthPx > 0 && it.heightPx > 0 }
    }

    private fun jpeg(b: ByteArray): Info? {
        var i = 2
        while (i + 9 < b.size) {
            if (b[i] != 0xFF.toByte()) {
                i++
                continue
            }
            val marker = b[i + 1].toInt() and 0xFF
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
                i += 2
                continue
            }
            if (marker == 0xFF) {
                i++
                continue
            }
            val len = be16(b, i + 2)
            val isSof = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (isSof) {
                val h = be16(b, i + 5)
                val w = be16(b, i + 7)
                return Info("image/jpeg", w, h).takeIf { w > 0 && h > 0 }
            }
            if (len < 2) return null
            i += 2 + len
        }
        return null
    }

    private fun webp(b: ByteArray): Info? {
        if (b.size < 30) return null
        return when {
            ascii(b, 12, "VP8 ") -> {
                val w = le16(b, 26) and 0x3FFF
                val h = le16(b, 28) and 0x3FFF
                Info("image/webp", w, h)
            }
            ascii(b, 12, "VP8L") -> {
                val bits =
                    (b[21].toInt() and 0xFF) or
                        ((b[22].toInt() and 0xFF) shl 8) or
                        ((b[23].toInt() and 0xFF) shl 16) or
                        ((b[24].toInt() and 0xFF) shl 24)
                Info("image/webp", (bits and 0x3FFF) + 1, ((bits ushr 14) and 0x3FFF) + 1)
            }
            ascii(b, 12, "VP8X") -> {
                val w = 1 + le24(b, 24)
                val h = 1 + le24(b, 27)
                Info("image/webp", w, h)
            }
            else -> null
        }?.takeIf { it.widthPx > 0 && it.heightPx > 0 }
    }

    private fun ascii(b: ByteArray, at: Int, s: String): Boolean {
        if (at + s.length > b.size) return false
        for (k in s.indices) if (b[at + k] != s[k].code.toByte()) return false
        return true
    }

    private fun be32(b: ByteArray, i: Int): Int =
        ((b[i].toInt() and 0xFF) shl 24) or
            ((b[i + 1].toInt() and 0xFF) shl 16) or
            ((b[i + 2].toInt() and 0xFF) shl 8) or
            (b[i + 3].toInt() and 0xFF)

    private fun be16(b: ByteArray, i: Int): Int =
        ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)

    private fun le16(b: ByteArray, i: Int): Int =
        (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)

    private fun le24(b: ByteArray, i: Int): Int =
        (b[i].toInt() and 0xFF) or
            ((b[i + 1].toInt() and 0xFF) shl 8) or
            ((b[i + 2].toInt() and 0xFF) shl 16)
}

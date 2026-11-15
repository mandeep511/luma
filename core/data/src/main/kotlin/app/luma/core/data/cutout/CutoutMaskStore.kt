package app.luma.core.data.cutout

import app.luma.core.model.MediaId
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One cached automatic mask: the alpha the model produced plus the trace and the gate's verdict.
 * Cached whether or not the gate glows — the gate withholds the light, never the cutout, so the
 * first long-press inside the contour is instant.
 */
class CachedMask(
    val id: MediaId,
    val revision: Long,
    val model: String,
    val width: Int,
    val height: Int,
    val alpha: ByteArray,
    val contour: FloatArray,
    val stats: GateStats,
    val verdict: Verdict,
)

/**
 * The hint's disk cache: PNG alpha plus a small JSON sidecar, in `cacheDir/cutout-masks`, LRU at
 * 64 entries / 24 MB. Deliberately **not** the thumbnail cache, so grid eviction and viewer reuse
 * cannot fight; a grid purge never costs the viewer a re-run, and a mask never displaces a
 * thumbnail.
 *
 * Keyed by `(mediaId, revision, modelVersion)`: editing the file or changing the model invalidates
 * the mask without a schema change. I/O is blocking; callers run it on `Dispatchers.IO`.
 */
class CutoutMaskStore(
    private val root: File,
    private val model: String,
    private val maxEntries: Int = MAX_ENTRIES,
    private val maxBytes: Long = MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun stem(id: MediaId, revision: Long): String =
        "${id.value}-$revision-${model.replace(UNSAFE, "_")}"

    private fun maskFile(id: MediaId, revision: Long) = File(root, stem(id, revision) + ".png")

    private fun metaFile(id: MediaId, revision: Long) = File(root, stem(id, revision) + ".json")

    /** Builds the cache directory and trims it to the cap on every viewer open. */
    fun open() {
        root.mkdirs()
        prune()
    }

    fun read(id: MediaId, revision: Long): CachedMask? {
        val mask = maskFile(id, revision)
        val meta = metaFile(id, revision)
        if (!mask.isFile || !meta.isFile) return null
        return try {
            val m = json.decodeFromString<MaskMeta>(meta.readText())
            if (m.media != id.value || m.revision != revision || m.model != model) {
                discard(mask, meta)
                return null
            }
            val alpha = PngAlpha.read(mask.readBytes()) ?: run {
                discard(mask, meta)
                return null
            }
            if (alpha.size != m.width * m.height) {
                discard(mask, meta)
                return null
            }
            // Mark it recent for the LRU pass.
            val now = clock()
            mask.setLastModified(now)
            meta.setLastModified(now)
            CachedMask(
                id = id,
                revision = revision,
                model = model,
                width = m.width,
                height = m.height,
                alpha = alpha,
                contour = m.contour.toFloatArray(),
                stats =
                    GateStats(
                        ambiguousFraction = m.ambiguous,
                        areaFraction = m.area,
                        borderContact = m.border,
                        largestComponentShare = m.component,
                        largeComponents = m.large,
                        bboxSpanX = m.spanX,
                        bboxSpanY = m.spanY,
                        frameAspect = m.aspect,
                    ),
                verdict = decodeVerdict(m.verdict),
            )
        } catch (_: Exception) {
            // A truncated or hand-edited entry is a miss, never a crash or a partial mask.
            discard(mask, meta)
            null
        }
    }

    fun write(mask: CachedMask) {
        root.mkdirs()
        val a = maskFile(mask.id, mask.revision)
        val m = metaFile(mask.id, mask.revision)
        try {
            val png = PngAlpha.write(mask.alpha, mask.width, mask.height)
            val meta =
                MaskMeta(
                    v = FORMAT_VERSION,
                    media = mask.id.value,
                    revision = mask.revision,
                    model = model,
                    width = mask.width,
                    height = mask.height,
                    ambiguous = mask.stats.ambiguousFraction,
                    area = mask.stats.areaFraction,
                    border = mask.stats.borderContact,
                    component = mask.stats.largestComponentShare,
                    large = mask.stats.largeComponents,
                    spanX = mask.stats.bboxSpanX,
                    spanY = mask.stats.bboxSpanY,
                    aspect = mask.stats.frameAspect,
                    verdict = encodeVerdict(mask.verdict),
                    contour = mask.contour.toList(),
                )
            writeAtomically(a, png)
            writeAtomically(m, json.encodeToString(meta).toByteArray())
        } catch (_: Exception) {
            // A cache that cannot be written is a slower next open, never a broken one.
            discard(a, m)
        }
        prune()
    }

    fun prune() {
        val entries = root.listFiles()?.filter { it.isFile && it.name.endsWith(".json") } ?: return
        var bytes =
            entries.sumOf { e ->
                e.length() + File(root, e.name.removeSuffix(".json") + ".png").length()
            }
        val byAge = entries.sortedByDescending { it.lastModified() }
        for (entry in byAge) {
            if (byAge.indexOf(entry) < maxEntries && bytes <= maxBytes) continue
            val png = File(root, entry.name.removeSuffix(".json") + ".png")
            bytes -= entry.length() + png.length()
            entry.delete()
            png.delete()
        }
    }

    fun clear() {
        root.listFiles()?.forEach { it.delete() }
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    private fun discard(vararg files: File) {
        for (f in files) runCatching { f.delete() }
    }

    @Serializable
    private data class MaskMeta(
        val v: Int,
        val media: Long,
        val revision: Long,
        val model: String,
        val width: Int,
        val height: Int,
        val ambiguous: Float,
        val area: Float,
        val border: Float,
        val component: Float,
        val large: Int,
        val spanX: Float,
        val spanY: Float,
        val aspect: Float,
        val verdict: String,
        val contour: List<Float>,
    )

    companion object {
        const val MAX_ENTRIES: Int = 64
        const val MAX_BYTES: Long = 24L * 1024 * 1024
        const val DIRECTORY: String = "cutout-masks"
        const val VERDICT_GLOW: String = "glow"
        private const val FORMAT_VERSION = 1
        private val UNSAFE = Regex("[^A-Za-z0-9._@-]")

        fun encodeVerdict(v: Verdict): String =
            when (v) {
                Verdict.Glow -> VERDICT_GLOW
                is Verdict.Silent -> "silent:${v.reason.name}"
            }

        fun decodeVerdict(raw: String): Verdict =
            if (raw == VERDICT_GLOW) Verdict.Glow
            else
                Verdict.Silent(
                    SilentReason.entries.firstOrNull { raw.endsWith(it.name) }
                        ?: SilentReason.BelowGlowBand
                )
    }
}

/**
 * A deliberately small 8-bit greyscale PNG codec for the alpha plane. Android's `Bitmap.compress`
 * would allocate a full ARGB bitmap (~4 MB) for a 1 MB mask and pull `android.graphics` into a
 * class that tests need to run on the JVM; PNG's grayscale subset is a signature, two chunks and
 * zlib. Only filter type 0 is written and accepted, because we are the only writer and a foreign
 * file is a cache miss, not a problem to solve.
 */
internal object PngAlpha {
    private val SIGNATURE =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun write(alpha: ByteArray, width: Int, height: Int): ByteArray {
        require(width > 0 && height > 0 && alpha.size >= width * height)
        val raw = ByteArray(height * (width + 1))
        var o = 0
        for (y in 0 until height) {
            raw[o++] = 0 // filter: none
            alpha.copyInto(raw, o, y * width, y * width + width)
            o += width
        }
        val deflater = Deflater(Deflater.BEST_SPEED)
        val compressed = ByteArrayOutputStream(raw.size / 4 + 64)
        DeflaterOutputStream(compressed, deflater).use { it.write(raw) }
        deflater.end()

        val out = ByteArrayOutputStream(compressed.size() + 64)
        out.write(SIGNATURE)
        val ihdr = ByteArray(13)
        putInt(ihdr, 0, width)
        putInt(ihdr, 4, height)
        ihdr[8] = 8 // bit depth
        ihdr[9] = 0 // greyscale
        ihdr[10] = 0
        ihdr[11] = 0
        ihdr[12] = 0
        chunk(out, "IHDR", ihdr)
        chunk(out, "IDAT", compressed.toByteArray())
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    /** Returns `width * height` bytes, or null for anything this writer did not produce. */
    fun read(bytes: ByteArray): ByteArray? {
        if (bytes.size < SIGNATURE.size + 12) return null
        for (i in SIGNATURE.indices) if (bytes[i] != SIGNATURE[i]) return null
        var p = SIGNATURE.size
        var width = 0
        var height = 0
        val idat = ByteArrayOutputStream()
        while (p + 8 <= bytes.size) {
            val len = getInt(bytes, p)
            val type = String(bytes, p + 4, 4, Charsets.US_ASCII)
            val dataStart = p + 8
            if (len < 0 || dataStart + len + 4 > bytes.size) return null
            when (type) {
                "IHDR" -> {
                    width = getInt(bytes, dataStart)
                    height = getInt(bytes, dataStart + 4)
                    if (bytes[dataStart + 8].toInt() != 8) return null
                    if (bytes[dataStart + 9].toInt() != 0) return null
                    if (bytes[dataStart + 12].toInt() != 0) return null
                }
                "IDAT" -> idat.write(bytes, dataStart, len)
                "IEND" -> break
            }
            p = dataStart + len + 4
        }
        if (width <= 0 || height <= 0) return null
        val raw = ByteArray(height * (width + 1))
        val inflater = Inflater()
        try {
            inflater.setInput(idat.toByteArray())
            var read = 0
            while (read < raw.size) {
                val n = inflater.inflate(raw, read, raw.size - read)
                if (n <= 0) break
                read += n
            }
            if (read < raw.size) return null
        } finally {
            inflater.end()
        }
        val out = ByteArray(width * height)
        var o = 0
        for (y in 0 until height) {
            val filter = raw[o++].toInt()
            if (filter != 0) return null
            raw.copyInto(out, y * width, o, o + width)
            o += width
        }
        return out
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val len = ByteArray(4)
        putInt(len, 0, data.size)
        out.write(len)
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        val c = ByteArray(4)
        putInt(c, 0, crc.value.toInt())
        out.write(c)
    }

    private fun putInt(b: ByteArray, at: Int, v: Int) {
        b[at] = (v ushr 24).toByte()
        b[at + 1] = (v ushr 16).toByte()
        b[at + 2] = (v ushr 8).toByte()
        b[at + 3] = v.toByte()
    }

    private fun getInt(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xff) shl 24) or
            ((b[at + 1].toInt() and 0xff) shl 16) or
            ((b[at + 2].toInt() and 0xff) shl 8) or
            (b[at + 3].toInt() and 0xff)
}

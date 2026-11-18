package app.luma.core.ml.pipeline

import android.content.ContentResolver
import android.net.Uri
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.models.SegEmbedding
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.Fingerprinter
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.NodeKeys
import app.luma.core.ml.scheduler.QuantumKind
import app.luma.core.ml.scheduler.QuantumScope
import app.luma.core.ml.scheduler.QuantumSpec
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Small per-(fingerprint, node) result blobs (boxes, landmarks): one file each, written atomically
 * before the ledger commit. Vectors do not live here (see VectorIndex).
 */
class BlobStore(private val root: File) {
    private fun file(node: String, fp: ContentFp) = File(File(root, node), fp.hex)

    fun write(node: String, fp: ContentFp, block: (DataOutputStream) -> Unit) {
        val f = file(node, fp)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use(block)
        tmp.renameTo(f)
    }

    fun <T> read(node: String, fp: ContentFp, block: (DataInputStream) -> T): T? {
        val f = file(node, fp)
        if (!f.isFile) return null
        return DataInputStream(f.inputStream().buffered()).use(block)
    }

    fun delete(fp: ContentFp) {
        root.listFiles()?.forEach { File(it, fp.hex).delete() }
    }

    /**
     * Removes every blob of one node (a purge that deleted the results those blobs hold). The
     * node's writers recreate the directory on their next write, so this is final for the current
     * evidence only, never for future work.
     */
    fun deleteNode(node: String) {
        File(root, node).deleteRecursively()
    }
}

/** Faces found by detect.face, normalized to the displayed image. */
class StoredFace(val box: FloatArray, val landmarks: FloatArray, val score: Float)

object FaceBlobs {
    fun write(out: DataOutputStream, faces: List<StoredFace>) {
        out.writeInt(faces.size)
        for (f in faces) {
            for (v in f.box) out.writeFloat(v)
            for (v in f.landmarks) out.writeFloat(v)
            out.writeFloat(f.score)
        }
    }

    fun read(inp: DataInputStream): List<StoredFace> =
        List(inp.readInt()) {
            val box = FloatArray(4) { inp.readFloat() }
            val lm = FloatArray(10) { inp.readFloat() }
            StoredFace(box, lm, inp.readFloat())
        }
}

/**
 * Content fingerprint over `size || catalog id || revision || first 64 KB || 3 x 16 KB at 25/50/75%
 * || last 64 KB` (~176 KB of I/O). The spec names xxh3_128; until an xxh3 implementation lands this
 * uses SHA-256 truncated to 128 bits over the same sampled bytes (I/O-bound either way). Changing
 * the hash changes every fingerprint, so do it before the first release.
 */
class SampledFingerprinter(private val resolver: ContentResolver) : Fingerprinter {
    override suspend fun fingerprint(scope: QuantumScope, asset: AssetRef): ContentFp? =
        scope.quantum(
            QuantumSpec.single(
                QuantumKind.Io,
                Lane.Decode,
                3_000_000L,
                "fingerprint",
                costKey = "fingerprint",
            )
        ) {
            resolver.openFileDescriptor(Uri.parse(asset.uri), "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                    val size = ch.size()
                    val md = MessageDigest.getInstance("SHA-256")
                    // Keep a late result or an identical sampled prefix from certifying a new
                    // catalog revision. Old completed entries remain valid until their asset
                    // changes.
                    md.update(
                        ByteBuffer.allocate(24)
                            .putLong(size)
                            .putLong(asset.id.value)
                            .putLong(asset.revision)
                            .array()
                    )
                    val buf = ByteBuffer.allocate(HEAD)
                    fun sample(pos: Long, len: Int) {
                        if (pos < 0 || pos >= size) return
                        buf.clear()
                        buf.limit(minOf(len.toLong(), size - pos).toInt())
                        var p = pos
                        while (buf.hasRemaining()) {
                            val n = ch.read(buf, p)
                            if (n <= 0) break
                            p += n
                        }
                        buf.flip()
                        md.update(buf)
                    }
                    sample(0, HEAD)
                    for (q in 1..3) sample(size * q / 4, MID)
                    sample(maxOf(0, size - HEAD), HEAD)
                    ContentFp(NodeKeys.hex(md.digest(), 16))
                }
            }
        }

    private companion object {
        const val HEAD = 64 * 1024
        const val MID = 16 * 1024
    }
}

/**
 * Asset refs in the `:ml` process: requests carry refs for every id they mention; the ledger is the
 * fallback for bulk-known assets.
 */
class RefCache(private val fallback: suspend (AssetId) -> AssetRef?) {
    private val map =
        object : LinkedHashMap<Long, AssetRef>(256, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Long, AssetRef>?
            ): Boolean = size > 1024
        }

    @Synchronized
    fun put(refs: List<AssetRef>) {
        for (r in refs) map[r.id.value] = r
    }

    suspend fun get(id: AssetId): AssetRef? = synchronized(this) { map[id.value] } ?: fallback(id)
}

/**
 * Segmentation encoder output for the current image only (section 11): keyed by (asset, revision),
 * dropped on a new image, editor exit or UI_HIDDEN. Never written to disk.
 */
class SegSessions {
    private var id = 0L
    private var current: Entry? = null

    class Entry(
        val id: Long,
        val asset: Long,
        val revision: Long,
        val embedding: SegEmbedding,
        val width: Int,
        val height: Int,
        val lowEnd: Boolean,
    )

    @Synchronized
    fun find(asset: Long, revision: Long): Entry? = current?.takeIf {
        it.asset == asset && it.revision == revision
    }

    @Synchronized fun get(sessionId: Long): Entry? = current?.takeIf { it.id == sessionId }

    @Synchronized
    fun put(
        asset: Long,
        revision: Long,
        embedding: SegEmbedding,
        width: Int,
        height: Int,
        lowEnd: Boolean,
    ): Entry = Entry(++id, asset, revision, embedding, width, height, lowEnd).also { current = it }

    @Synchronized
    fun clear() {
        current = null
    }
}

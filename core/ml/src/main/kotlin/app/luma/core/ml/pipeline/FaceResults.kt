package app.luma.core.ml.pipeline

import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.model.FaceBox
import app.luma.core.model.FaceRecord
import app.luma.core.model.NormBox
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Durable face observations for one asset, written through [BlobStore] under [NODE] and keyed by
 * the same content fingerprint the ledger uses. `detect.face` only stores boxes/landmarks
 * ([FaceBlobs]); identity vectors live in the 512-D `VectorIndex`. This payload is the bridge to
 * the paged catalog contract: it joins boxes, per-face quality/flags and the identity vector into
 * the transport [FaceRecord] the People slice pages out, without a second model pass.
 *
 * Integration (not yet wired in this change):
 * - `EmbedFacesExecutor.run` (BulkExecutors.kt, after the `crops.forEachIndexed` loop and before
 *   `BulkOutcome.Done`) has `item.fp`, `item.asset`, the `faces` read from `detect.face`, the
 *   per-face vectors `v` and the injected [BlobStore]. It should build one [FaceRecord] per item
 *   (`item.asset.id.value`, `item.asset.revision`, the detector version, `FaceResults.bytesOf(v)`
 *   for each embedding, `null` cluster keys until clustering lands) and call
 *   [write] once, before returning `Done`. A failed write returns `false`; treating that as
 *   `BulkOutcome.Fail(..., "face_result_write")` keeps the ledger from certifying a missing
 *   payload.
 *   `sizePx` comes from the normalized box width times the decoded bitmap width; the detector's
 *   score becomes `quality`; frontal/sharp/occluded are neutral until a real assessor exists.
 * - `MlHost.facePage` (beside `imageVectorPage`, which is the template) should page committed
 *   `face.embed` ledger rows with that node's key from `AnalysisDag`, call [read] with the row's
 *   content fingerprint, and drop the row (never throw) when the payload is absent or
 *   `record.revision != row.revision`. The cursor stays the ledger `(sequence, assetId)`;
 *   the fingerprint is the join key because one fingerprint may back several asset ids, so the
 *   decoded record should be copied with `assetId = row.assetId` per emitted [FaceRecord].
 *
 * Encoding (all integers big-endian, floats IEEE-754; format [VERSION]):
 * `MAGIC int, FORMAT int, version UTF, assetId long, revision long, faceCount int`, then per face
 * `box 4 floats (l,t,r,b), landmarkCount short, landmarks floats, quality float, sizePx int,
 * flags byte (bit0 frontal, bit1 sharp, bit2 occluded), embeddingDims int (-1 = none), embedding
 * floats (LE byte order in [bytesOf]), hasCluster boolean, cluster long when present`.
 *
 * Readers never trust the payload: [MAX_BYTES] caps the stream, [MAX_FACES] and
 * [MAX_EMBEDDING_DIMS] bound every loop before allocation, landmark counts must be 0 or 10, and
 * unknown magic/format, truncation, trailing bytes and out-of-range fields all return `null`.
 * A version bump is a new format constant; old blobs then read as absent and are recomputed.
 */
public object FaceResults {
    /** BlobStore node name; one blob per content fingerprint. */
    public const val NODE: String = "face.result"

    /** Payload format identity, distinct from the producer version stored inside the payload. */
    public const val VERSION: String = "face.result@1"

    /** Detector cap, shared with the face index row keys in [AndroidTaskExecutor]. */
    public const val MAX_FACES: Int = AndroidTaskExecutor.MAX_FACES

    /** ArcFace identity vectors are 512-D; anything wider is a corrupt or foreign record. */
    public const val MAX_EMBEDDING_DIMS: Int = 512

    /** Producer version strings are short model identities (`faces.yunet-buffalo_s@2023`). */
    public const val MAX_VERSION_CHARS: Int = 128

    /** Upper bound for one blob (32 faces x 512 floats is ~68 KB); larger files are rejected. */
    public const val MAX_BYTES: Int = 128 * 1024

    private const val MAGIC = 0x46414345 // "FACE"
    private const val FORMAT = 1
    private const val FLAG_FRONTAL = 1
    private const val FLAG_SHARP = 1 shl 1
    private const val FLAG_OCCLUDED = 1 shl 2
    private const val NO_EMBEDDING = -1
    private const val LANDMARKS_FULL = 10

    /**
     * Writes [record] atomically under [fp]. Returns `false` (never throws) when the record is out
     * of bounds or the store fails, so the caller can fail the item instead of committing an empty
     * result to the ledger.
     */
    public fun write(blobs: BlobStore, fp: ContentFp, record: FaceRecord): Boolean {
        if (!valid(record)) return false
        return try {
            blobs.write(NODE, fp) { encode(it, record) }
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Reads the payload for [fp], or `null` when it is absent, truncated, oversized, written by
     * another format or internally inconsistent. Never throws for malformed bytes.
     */
    public fun read(blobs: BlobStore, fp: ContentFp): FaceRecord? =
        try {
            blobs.read(NODE, fp) { decode(it) }
        } catch (e: Exception) {
            null
        }

    /** Little-endian float32 bytes, the [FaceBox.embedding] representation this format stores. */
    public fun bytesOf(vector: FloatArray): ByteArray =
        ByteBuffer.allocate(vector.size * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .apply { for (v in vector) putFloat(v) }
            .array()

    /** Inverse of [bytesOf]. [bytes] must hold whole float32 values. */
    public fun floatsOf(bytes: ByteArray): FloatArray {
        require(bytes.size % 4 == 0) { "embedding bytes must be float aligned" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 4) { buf.getFloat() }
    }

    internal fun encode(out: DataOutputStream, record: FaceRecord) {
        out.writeInt(MAGIC)
        out.writeInt(FORMAT)
        out.writeUTF(record.version)
        out.writeLong(record.assetId)
        out.writeLong(record.revision)
        out.writeInt(record.faces.size)
        for (i in record.faces.indices) {
            val face = record.faces[i]
            out.writeFloat(face.box.left)
            out.writeFloat(face.box.top)
            out.writeFloat(face.box.right)
            out.writeFloat(face.box.bottom)
            out.writeShort(face.landmarks.size)
            for (v in face.landmarks) out.writeFloat(v)
            out.writeFloat(face.quality)
            out.writeInt(face.sizePx)
            out.writeByte(flagsOf(face))
            val embedding = face.embedding
            if (embedding == null) {
                out.writeInt(NO_EMBEDDING)
            } else {
                val values = floatsOf(embedding)
                out.writeInt(values.size)
                for (v in values) out.writeFloat(v)
            }
            val cluster = record.clusterKeys[i]
            out.writeBoolean(cluster != null)
            if (cluster != null) out.writeLong(cluster)
        }
    }

    internal fun decode(input: DataInputStream): FaceRecord? {
        // Bound every byte the parser can consume, including a corrupt length prefix.
        val limited = LimitInputStream(input, MAX_BYTES)
        val inp = DataInputStream(limited)
        if (inp.readInt() != MAGIC) return null
        if (inp.readInt() != FORMAT) return null
        val version = inp.readUTF()
        if (version.isEmpty() || version.length > MAX_VERSION_CHARS) return null
        val assetId = inp.readLong()
        val revision = inp.readLong()
        if (assetId < 0 || revision < 0) return null
        val count = inp.readInt()
        if (count < 0 || count > MAX_FACES) return null
        val faces = ArrayList<FaceBox>(count)
        val clusters = ArrayList<Long?>(count)
        repeat(count) {
            val box =
                NormBox(inp.readFloat(), inp.readFloat(), inp.readFloat(), inp.readFloat())
            val landmarkCount = inp.readUnsignedShort()
            if (landmarkCount != 0 && landmarkCount != LANDMARKS_FULL) return null
            val landmarks = ArrayList<Float>(landmarkCount)
            repeat(landmarkCount) { landmarks.add(inp.readFloat()) }
            val quality = inp.readFloat()
            val sizePx = inp.readInt()
            val flags = inp.readUnsignedByte()
            val dims = inp.readInt()
            val embedding =
                if (dims == NO_EMBEDDING) {
                    null
                } else {
                    if (dims <= 0 || dims > MAX_EMBEDDING_DIMS) return null
                    val values = FloatArray(dims) { inp.readFloat() }
                    // A bad crop can yield a non-finite identity. Keep the detection and zero the
                    // poisoned components; the clusterer treats a zero vector as unembeddable.
                    val safe =
                        if (values.all { it.isFinite() }) values
                        else
                            FloatArray(values.size) {
                                if (values[it].isFinite()) values[it] else 0f
                            }
                    bytesOf(safe)
                }
            clusters.add(if (inp.readBoolean()) inp.readLong() else null)
            if (!finite(box) || !landmarks.all { it.isFinite() }) return null
            if (!quality.isFinite() || sizePx < 0) return null
            faces.add(
                FaceBox(
                    box = box,
                    landmarks = landmarks,
                    quality = quality,
                    sizePx = sizePx,
                    frontal = flags and FLAG_FRONTAL != 0,
                    sharp = flags and FLAG_SHARP != 0,
                    occluded = flags and FLAG_OCCLUDED != 0,
                    embedding = embedding,
                )
            )
        }
        // Trailing bytes mean a newer/oversized writer: do not silently accept a prefix.
        if (inp.read() != -1) return null
        return FaceRecord(assetId, revision, faces, clusters, version)
    }

    private fun valid(record: FaceRecord): Boolean {
        if (record.assetId < 0 || record.revision < 0) return false
        if (record.version.isEmpty() || record.version.length > MAX_VERSION_CHARS) return false
        if (record.faces.size > MAX_FACES) return false
        if (record.clusterKeys.size != record.faces.size) return false
        for (face in record.faces) {
            if (face.landmarks.size != 0 && face.landmarks.size != LANDMARKS_FULL) return false
            if (!finite(face.box) || !face.quality.isFinite()) return false
            if (face.sizePx < 0 || face.landmarks.any { !it.isFinite() }) return false
            val embedding = face.embedding
            if (embedding != null) {
                if (embedding.size % 4 != 0) return false
                val dims = embedding.size / 4
                if (dims <= 0 || dims > MAX_EMBEDDING_DIMS) return false
            }
        }
        return true
    }

    private fun flagsOf(face: FaceBox): Int {
        var flags = 0
        if (face.frontal) flags = flags or FLAG_FRONTAL
        if (face.sharp) flags = flags or FLAG_SHARP
        if (face.occluded) flags = flags or FLAG_OCCLUDED
        return flags
    }

    private fun finite(box: NormBox): Boolean =
        box.left.isFinite() && box.top.isFinite() && box.right.isFinite() && box.bottom.isFinite()

    /**
     * Refuses to read past [limit] so a corrupt length/count cannot allocate or stream unbounded
     * bytes. The exception is swallowed by [read] and surfaces as `null`.
     */
    private class LimitInputStream(private val inner: InputStream, private val limit: Int) :
        InputStream() {
        private var count = 0

        override fun read(): Int {
            val b = inner.read()
            if (b >= 0) advance(1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = inner.read(b, off, len)
            if (n > 0) advance(n)
            return n
        }

        override fun available(): Int = inner.available()

        override fun close() = inner.close()

        private fun advance(n: Int) {
            count += n
            if (count > limit) throw IOException("face.result exceeds $limit bytes")
        }
    }
}

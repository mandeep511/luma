package app.luma.core.ml.api

import app.luma.core.model.IndexSpace
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.NormRect
import app.luma.core.model.WaitReason
import java.nio.ByteBuffer

/** Section 8 names assets `AssetId`; it is the catalog's [MediaId]. */
public typealias AssetId = MediaId

/**
 * An L2-normalized embedding. Immutable: the backing array is never exposed or mutated after
 * construction ([of] copies, [adopt] takes ownership of a fresh array).
 */
public class Vector private constructor(private val data: FloatArray) {
    public val dims: Int
        get() = data.size

    public operator fun get(index: Int): Float = data[index]

    /** Copies into [dst] (no allocation); [dst] must hold at least [dims] values. */
    public fun copyInto(dst: FloatArray, offset: Int = 0) {
        data.copyInto(dst, offset)
    }

    public fun toFloatArray(): FloatArray = data.copyOf()

    public fun dot(other: Vector): Float {
        val n = minOf(dims, other.dims)
        var s = 0f
        for (i in 0 until n) s += data[i] * other.data[i]
        return s
    }

    override fun equals(other: Any?): Boolean = other is Vector && data.contentEquals(other.data)

    override fun hashCode(): Int = data.contentHashCode()

    override fun toString(): String = "Vector(dims=$dims)"

    public companion object {
        public fun of(values: FloatArray): Vector = Vector(values.copyOf())

        /** Takes ownership of [values]; the caller must not keep or mutate it. */
        public fun adopt(values: FloatArray): Vector = Vector(values)

        /** Matryoshka truncation to [dims] followed by re-normalization. */
        public fun truncateNormalized(values: FloatArray, dims: Int): Vector {
            val n = minOf(dims, values.size)
            val out = FloatArray(n)
            var ss = 0.0
            for (i in 0 until n) {
                out[i] = values[i]
                ss += values[i].toDouble() * values[i]
            }
            if (ss > 0.0) {
                val inv = (1.0 / kotlin.math.sqrt(ss)).toFloat()
                for (i in 0 until n) out[i] *= inv
            }
            return Vector(out)
        }
    }
}

/** What to search for. */
public sealed interface Query {
    /** Committed text only, never IME composing spans. */
    public data class Text(val text: String) : Query

    /** Example image (whole photo or region). Indexed photos need no inference. */
    public data class Image(val asset: AssetId, val region: NormRect? = null) : Query

    /** A vector already in hand (cached query, saved chip). */
    public data class Embedding(val vector: Vector) : Query
}

/** Sorted, de-duplicated set of asset ids (binary-search membership; immutable). */
public class AssetSet private constructor(private val ids: LongArray) {
    public val size: Int
        get() = ids.size

    public operator fun contains(id: Long): Boolean = java.util.Arrays.binarySearch(ids, id) >= 0

    public fun idAt(index: Int): Long = ids[index]

    public fun toLongArray(): LongArray = ids.copyOf()

    override fun equals(other: Any?): Boolean = other is AssetSet && ids.contentEquals(other.ids)

    override fun hashCode(): Int = ids.contentHashCode()

    public companion object {
        public val Empty: AssetSet = AssetSet(LongArray(0))

        public fun of(ids: LongArray): AssetSet {
            if (ids.isEmpty()) return Empty
            val sorted = ids.copyOf()
            sorted.sort()
            var w = 1
            for (r in 1 until sorted.size) if (sorted[r] != sorted[w - 1]) sorted[w++] = sorted[r]
            return AssetSet(if (w == sorted.size) sorted else sorted.copyOf(w))
        }

        public fun of(ids: Collection<AssetId>): AssetSet =
            of(
                LongArray(ids.size).also { arr ->
                    ids.forEachIndexed { i, id -> arr[i] = id.value }
                }
            )
    }
}

/**
 * Exact filter for a scan (section 6.2: exact filtering is a privacy requirement). [allow] null
 * means "every indexed, visible asset". [deny] is ANDed out before scoring. Locked, excluded and
 * revoked assets are additionally tombstoned in the index through [MlControl], so they never score
 * even if a caller forgets [deny].
 */
public data class Scope(val allow: AssetSet? = null, val deny: AssetSet = AssetSet.Empty) {
    public fun admits(id: Long): Boolean = (allow == null || id in allow) && id !in deny

    public companion object {
        public val All: Scope = Scope()
    }
}

/** Ordered hits, best first. Immutable wrapper over primitive arrays (no per-hit objects). */
public class RankedHits(private val ids: LongArray, private val scores: FloatArray) {
    init {
        require(ids.size == scores.size)
    }

    public val size: Int
        get() = ids.size

    public fun assetAt(index: Int): AssetId = AssetId(ids[index])

    public fun idAt(index: Int): Long = ids[index]

    public fun scoreAt(index: Int): Float = scores[index]

    public fun idsCopy(): LongArray = ids.copyOf()

    public fun scoresCopy(): FloatArray = scores.copyOf()

    override fun equals(other: Any?): Boolean =
        other is RankedHits && ids.contentEquals(other.ids) && scores.contentEquals(other.scores)

    override fun hashCode(): Int = 31 * ids.contentHashCode() + scores.contentHashCode()

    public companion object {
        public val Empty: RankedHits = RankedHits(LongArray(0), FloatArray(0))
    }
}

public enum class DetectKind {
    /** detector.object (YOLO26n, COCO-80). */
    Objects,
    /** detector.face (YuNet: box + 5 landmarks). */
    Faces,
    /** detector.garment (fashion detector slot; not shipped yet). */
    Garments,
}

/**
 * One detection in normalized displayed-image coordinates. [landmarks] holds x,y pairs (faces: 5
 * points, eyes/nose/mouth corners), normalized like [box]; empty for objects.
 */
public data class Detection(
    val box: NormBox,
    val label: String,
    val classId: Int,
    val score: Float,
    val landmarks: List<Float> = emptyList(),
)

/** Handle to a segmentation encoder output held in RAM in the `:ml` process for one image. */
public data class SegSession(
    val id: Long,
    val asset: AssetId,
    val revision: Long,
    val width: Int,
    val height: Int,
)

public sealed interface Prompt {
    /** Normalized point; [positive] false is a "not this" refine point. */
    public data class Point(val x: Float, val y: Float, val positive: Boolean = true) : Prompt

    public data class Box(val box: NormBox) : Prompt
}

/**
 * An 8-bit alpha mask ([width] x [height], row-major, 0 = background, 255 = subject). [alpha] is a
 * read-only buffer the runtime will never write again. [lowRes] marks an anytime partial (the
 * 256-px decoder logits upsampled) that a final mask replaces.
 */
public class Mask(
    public val width: Int,
    public val height: Int,
    alpha: ByteBuffer,
    public val score: Float,
    public val lowRes: Boolean,
) {
    public val alpha: ByteBuffer = alpha.asReadOnlyBuffer()

    init {
        require(alpha.remaining() >= width * height) { "alpha too small" }
    }

    override fun toString(): String = "Mask(${width}x$height, score=$score, lowRes=$lowRes)"
}

public enum class Script {
    Latin,
    Devanagari,
    Bengali,
    Tamil,
    Telugu,
    Gujarati,
    Kannada,
    Malayalam,
    Gurmukhi,
    Odia,
}

public data class TextBlock(val text: String, val box: NormBox, val confidence: Float)

/** OCR output; [complete] false while tiles are still arriving. */
public data class TextLayout(val blocks: List<TextBlock>, val complete: Boolean)

/** Generation request handed to the generator slot (cutouts only; never originals). */
public data class GenRequest(
    val prompt: String,
    /** Files the `:ml` process may read: garment cutouts and the chosen reference photo only. */
    val inputPaths: List<String>,
    val width: Int,
    val height: Int,
    val seed: Long?,
)

public enum class GenTarget {
    Local,
    Cloud,
}

public data class GenResult(val outputPath: String, val width: Int, val height: Int)

/** Why an Ok result is not the full-quality answer. */
public enum class Degradation {
    /** Fewer Matryoshka dims or a smaller input than requested. */
    Reduced,
    /** Ran on CPU because the calibrated accelerator was unavailable. */
    CpuFallback,
    /** Thermal emergency: lowest-power variant. */
    Thermal,
    /** Index coverage is partial; results may grow. */
    PartialCoverage,
}

public enum class UnavailableReason {
    /** Model pack not downloaded (or failed verification). */
    ModelAbsent,
    /** Model pack is downloading. */
    ModelDownloading,
    /** The `:ml` process died or is reconnecting; re-issue if still relevant. */
    Restarting,
    /** Asset out of scope (excluded, locked, revoked). */
    OutOfScope,
    /** The device cannot run this (no backend passed calibration). */
    DeviceUnsupported,
    /** Thermal or power policy refuses this class right now. */
    Throttled,
    /** Needs an indexed vector that does not exist yet. */
    NotIndexed,
    /** Feature disabled (consent off, setting off). */
    Disabled,
    /** Task kind not implemented by any slot on this build. */
    NotSupported,
    /** A newer job with the same supersession key replaced this one. */
    Superseded,
    /**
     * Semantic ranking is withheld because the vector space is not the active one: a migration is
     * draining, the stream is paused after accelerator loss, or this query would be produced in a
     * different space than the index. Lexical/file-name/OCR search is unaffected.
     */
    Rebuilding,
}

public data class MlError(val code: Code, val message: String? = null) {
    public enum class Code {
        Backend,
        Decode,
        Io,
        Quarantined,
        Internal,
    }
}

/**
 * Everything the `:ml` process needs to read one asset itself (same uid, so MediaStore reads work
 * there). Resolved in the UI process from the catalog; never contains pixels.
 */
public data class AssetRef(
    val id: AssetId,
    val uri: String,
    val revision: Long,
    val sizeBytes: Long,
    val modifiedMillis: Long,
    val orientationDegrees: Int,
    val mimeType: String?,
    /** Grid disk-cache file (>= 512 px) both processes can read, when present. */
    val thumbnailPath: String?,
    val isScreenshot: Boolean,
    val width: Int,
    val height: Int,
    /**
     * The catalog says this looks like a document/scan by file name or path. OCR is admitted even
     * when the visual texty probe is below its threshold; the probe is only a hint, not a veto.
     */
    val likelyText: Boolean = false,
)

public enum class BulkOrigin {
    /** First full index after onboarding. */
    FirstIndex,
    /** New captures / sync deltas. */
    Incremental,
    /** Visible region settled on unindexed items (runs at C1 when the app is visible). */
    Viewport,
    /** Model upgrade re-index (C4 shadow build). */
    Upgrade,
}

/** Priority order inside a plan: recent -> favourites -> viewed -> rest (lower rank first). */
public data class BulkItem(val asset: AssetRef, val rank: Int)

public data class BulkPlan(
    val items: List<BulkItem>,
    val spaces: Set<IndexSpace>,
    val origin: BulkOrigin,
)

/** Verified on-disk presence of the model a space needs. Only [OnDisk] may start work. */
public enum class ModelPresence {
    /** No runtime status yet (disconnected): neither present nor missing is proven. */
    Unknown,
    /** Weights are not downloaded/verified, so this space cannot run. */
    Missing,
    /** Every pinned artifact is present and its `.ok` marker matches. */
    OnDisk,
}

/**
 * Durable readiness of one analysis space. Counts distinguish outcomes that must never be
 * conflated: [done] is real inference output, [failed] is a real failure, and [skipped] is work a
 * gate resolved without a result (no text, no faces, unreadable, or a model that was absent).
 *
 * Scheduling uses [complete] (done + failed + skipped); user-facing "understood/indexed" uses
 * [understood] ([done] only). A skip is never evidence that a photo was understood.
 */
public data class Coverage(
    val space: IndexSpace,
    val done: Int,
    val total: Int,
    val failed: Int,
    val skipped: Int = 0,
    val pending: Int = 0,
    /** Skipped rows whose reason is `model_absent`: the model has since arrived (or never did). */
    val skippedForMissingModel: Int = 0,
    val model: ModelPresence = ModelPresence.Unknown,
    /** False when no executor for this space exists on this build (e.g. OCR not shipped). */
    val supported: Boolean = true,
) {
    /** Work that needs no further scheduling: real results, failures and intentional skips. */
    public val resolved: Int
        get() = done + failed + skipped

    /** Scheduling completeness; intentionally includes resolved skips. */
    public val complete: Boolean
        get() = total > 0 && resolved >= total

    /** Real inference results only. Never counts skips or failures. */
    public val understood: Int
        get() = done

    public companion object {
        public fun empty(space: IndexSpace): Coverage = Coverage(space, 0, 0, 0)
    }
}

public enum class GovernorMode {
    Gesture,
    Animating,
    Still,
    Background,
    ScreenOff,
}

public enum class ResidencyLevel {
    Absent,
    OnDisk,
    Mapped,
    Prepared,
    AccelResident,
    Hot,
}

public data class ModelResidency(val slot: String, val level: ResidencyLevel, val bytes: Long)

public enum class BulkPhase {
    Idle,
    Running,
    Waiting,
    Paused,
    Complete,
}

/** Snapshot for the dev overlay, Settings and IndexingStatusSource. Coarse (<= 4 Hz). */
public data class RuntimeState(
    val connected: Boolean,
    val mode: GovernorMode,
    val quantumCapMillis: Int,
    val thermalHeadroom: Float,
    val batteryPercent: Int,
    val charging: Boolean,
    val budgetUsedBytes: Long,
    val budgetBytes: Long,
    /** Pending quanta per class C0..C4. */
    val queueDepths: List<Int>,
    val residency: List<ModelResidency>,
    val bulkPhase: BulkPhase,
    val waitingFor: WaitReason?,
    val bulkRemaining: Int,
    val bulkDutyCycle: Float,
    val firstIndexDone: Boolean,
    val finishingNow: Boolean,
    /** The user's "Only while charging" choice; the first full pass is charging-only regardless. */
    val onlyWhileCharging: Boolean = false,
    /** The user's battery floor for work on battery (20..90). */
    val batteryThresholdPercent: Int = 50,
    /** Photo-understanding consent. False is a reason nothing runs, not a temporary wait. */
    val understandingEnabled: Boolean = true,
) {
    public companion object {
        public val Disconnected: RuntimeState =
            RuntimeState(
                connected = false,
                mode = GovernorMode.Still,
                quantumCapMillis = 30,
                thermalHeadroom = 0f,
                batteryPercent = 100,
                charging = false,
                budgetUsedBytes = 0,
                budgetBytes = 0,
                queueDepths = listOf(0, 0, 0, 0, 0),
                residency = emptyList(),
                bulkPhase = BulkPhase.Idle,
                waitingFor = null,
                bulkRemaining = 0,
                bulkDutyCycle = 0f,
                firstIndexDone = false,
                finishingNow = false,
            )
    }
}

package app.luma.core.data.cutout

import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The debug audit that makes the 200-photo calibration possible. Without it there is no instrument:
 * the gate's precision/recall cannot be computed from a number nobody wrote down.
 *
 * Per photo it records the mask's four statistics, the band it landed in, whether the glow was
 * withheld, and the timing — plus, once a human reviews it, "a glow here would be honest". Not a
 * shipping screen; a file the study reads. The photo id is stored as a short SHA-256, never the
 * path or the pixels.
 */
class CutoutHintAudit(
    private val dir: File,
    /** Debug build or the Labs switch. Read per record, so a flip applies without a restart. */
    private val enabled: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun record(entry: AuditEntry) {
        if (!enabled()) return
        runCatching {
            dir.mkdirs()
            File(dir, AUDIT_FILE).appendText(json.encodeToString(entry.copy(at = clock())) + "\n")
        }
    }

    /** Human review of one photo: would a glow here have been honest? */
    fun label(mediaId: Long, honest: Boolean) {
        if (!enabled()) return
        runCatching {
            dir.mkdirs()
            File(dir, LABEL_FILE).appendText("${hash(mediaId)}\t${if (honest) 1 else 0}\n")
        }
    }

    /** Confusion matrix over every labelled photo, or null when nothing is labelled yet. */
    fun summary(): AuditSummary? {
        val audit = File(dir, AUDIT_FILE)
        val labels = File(dir, LABEL_FILE)
        if (!audit.isFile || !labels.isFile) return null
        val verdictByPhoto =
            audit
                .readLines()
                .mapNotNull { line ->
                    runCatching { json.decodeFromString<AuditEntry>(line) }.getOrNull()
                }
                .associate { it.photo to it.verdict }
        if (verdictByPhoto.isEmpty()) return null
        var labelled = 0
        var tp = 0
        var fp = 0
        var fn = 0
        var tn = 0
        for (line in labels.readLines()) {
            val parts = line.split('\t')
            if (parts.size != 2) continue
            val honest = parts[1] == "1"
            val verdict = verdictByPhoto[parts[0]] ?: continue
            val glowed = verdict == CutoutHintStore.VERDICT_GLOW
            labelled++
            when {
                glowed && honest -> tp++
                glowed && !honest -> fp++
                !glowed && honest -> fn++
                else -> tn++
            }
        }
        if (labelled == 0) return null
        val precision = if (tp + fp == 0) 0f else tp.toFloat() / (tp + fp)
        val recall = if (tp + fn == 0) 0f else tp.toFloat() / (tp + fn)
        return AuditSummary(labelled, tp, fp, fn, tn, precision, recall)
    }

    fun clear() {
        File(dir, AUDIT_FILE).delete()
        File(dir, LABEL_FILE).delete()
    }

    companion object {
        const val DIRECTORY = "cutout-hint-audit"
        const val AUDIT_FILE = "audit.jsonl"
        const val LABEL_FILE = "labels.tsv"
        private const val SCHEMA = 1

        fun hash(mediaId: Long): String {
            val d = MessageDigest.getInstance("SHA-256").digest(mediaId.toString().toByteArray())
            return d.take(6).joinToString("") { "%02x".format(it) }
        }

        fun entry(
            mediaId: Long,
            revision: Long,
            model: String,
            stats: GateStats,
            verdict: Verdict,
            computedMask: Boolean,
            glowWithheld: Boolean,
            gateMillis: Int,
            maskMillis: Int,
            source: String,
        ) =
            AuditEntry(
                schema = SCHEMA,
                at = 0,
                photo = hash(mediaId),
                revision = revision,
                model = model,
                verdict = CutoutHintStore.encodeVerdict(verdict),
                ambiguous = stats.ambiguousFraction,
                area = stats.areaFraction,
                border = stats.borderContact,
                component = stats.largestComponentShare,
                large = stats.largeComponents,
                spanX = stats.bboxSpanX,
                spanY = stats.bboxSpanY,
                aspect = stats.frameAspect,
                computedMask = computedMask,
                glowWithheld = glowWithheld,
                gateMs = gateMillis,
                maskMs = maskMillis,
                source = source,
            )
    }
}

/** One audit line. Kept flat so the calibration script can read it without our model classes. */
@Serializable
data class AuditEntry(
    val schema: Int,
    val at: Long,
    val photo: String,
    val revision: Long,
    val model: String,
    /** `glow` or `silent:<SilentReason>`. */
    val verdict: String,
    val ambiguous: Float,
    val area: Float,
    val border: Float,
    val component: Float,
    val large: Int,
    val spanX: Float,
    val spanY: Float,
    val aspect: Float,
    /** True when the mask came from inference or a cache; false when a veto stopped it. */
    val computedMask: Boolean,
    /** True when the gate saw a real mask and refused the light. */
    val glowWithheld: Boolean,
    val gateMs: Int,
    val maskMs: Int,
    /** `memory`, `disk` or `inference`. */
    val source: String,
)

/** What the shipping condition is measured against: precision ≥ 0.90 at recall ≥ 0.50. */
data class AuditSummary(
    val labelled: Int,
    val truePositive: Int,
    val falsePositive: Int,
    val falseNegative: Int,
    val trueNegative: Int,
    val precision: Float,
    val recall: Float,
) {
    val meetsShippingCondition: Boolean
        get() =
            labelled >= CutoutGate.MIN_CALIBRATION_PHOTOS &&
                precision >= CutoutGate.MIN_GLOW_PRECISION &&
                recall >= CutoutGate.MIN_GLOW_RECALL
}

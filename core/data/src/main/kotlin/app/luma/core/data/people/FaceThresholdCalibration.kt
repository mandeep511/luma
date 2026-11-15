package app.luma.core.data.people

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * One labelled face for threshold calibration. Only the derived int8 identity vector, the media id
 * and the user's label cross this boundary: no pixels, no boxes, no file paths.
 *
 * [confirmed] is true only when the user explicitly decided the face's person ("Yes, it's …" or a
 * must-link constraint). A clusterer suggestion is not a label: calibrating against suggestions
 * would grade the old threshold with its own homework.
 */
class CalibrationFace(
    val faceId: Long,
    val mediaId: Long,
    val personId: Long?,
    val confirmed: Boolean,
    val embedding: ByteArray,
)

/** Order statistics of one cosine-similarity distribution. */
data class SimilarityDistribution(
    val pairs: Int,
    val min: Float?,
    val p05: Float?,
    val p50: Float?,
    val p95: Float?,
    val p99: Float?,
    val max: Float?,
) {
    val isEmpty: Boolean
        get() = pairs == 0

    fun format(): String =
        "n=$pairs min=${fmt(min)} p05=${fmt(p05)} p50=${fmt(p50)} p95=${fmt(p95)} " +
            "p99=${fmt(p99)} max=${fmt(max)}"

    private companion object {
        fun fmt(value: Float?): String =
            if (value == null) "n/a" else String.format(java.util.Locale.US, "%.4f", value)
    }
}

/**
 * A measured report for one embedding space. Percentiles are only meaningful for the sample that
 * produced them; [eer] and TAR@FMR are `null` when the pair count cannot support them, rather than
 * a fabricated number. [recommendedThreshold] is a heuristic derived from the observed impostor
 * ceiling and genuine floor; the shipped constant is chosen from this report and documented.
 */
data class FaceThresholdReport(
    val producer: String,
    val namedPeople: Int,
    val confirmedPeople: Int,
    val confirmedFaces: Int,
    val same: SimilarityDistribution,
    val different: SimilarityDistribution,
    val samePhotoDifferentPerson: SimilarityDistribution,
    val eer: Float?,
    val tarAtFmr1e3: Float?,
    val tarAtFmr1e4: Float?,
    val recommendedThreshold: Float?,
    val note: String,
) {
    /** Multi-line key=value report, stable enough for `adb logcat` and for a report file. */
    fun format(): String = buildString {
        appendLine("face-calibration producer=$producer")
        appendLine(
            "labels namedPeople=$namedPeople confirmedPeople=$confirmedPeople " +
                "confirmedFaces=$confirmedFaces"
        )
        appendLine("same ${same.format()}")
        appendLine("different ${different.format()}")
        appendLine("samePhotoDifferent ${samePhotoDifferentPerson.format()}")
        appendLine(
            "metrics eer=${fmt(eer)} tar@fmr1e-3=${fmt(tarAtFmr1e3)} " +
                "tar@fmr1e-4=${fmt(tarAtFmr1e4)}"
        )
        appendLine("recommended=${fmt(recommendedThreshold)}")
        append("note=$note")
    }

    private companion object {
        fun fmt(value: Float?): String =
            if (value == null) "n/a" else String.format(java.util.Locale.US, "%.4f", value)
    }
}

/**
 * Pure same/different similarity aggregation for face-threshold calibration.
 *
 * Why labels are user-confirmed faces only: a face the user explicitly assigned is evidence about
 * identity; a face the previous clusterer merely proposed is evidence about the previous clusterer.
 * Mixing them would make any threshold look self-consistent.
 *
 * Negatives come from two independent sources:
 * - confirmed faces of different people (strict, user-labelled),
 * - two faces detected in the same photo, which are different people unless the photo contains a
 *   mirror/reflection or a poster of the same person (rare, documented, and excluded when both
 *   faces are confirmed for the same person).
 *
 * The aggregator is deterministic, allocation-bounded and does not touch storage or pixels.
 */
object FaceThresholdCalibration {
    /** Below these counts an EER is noise; the report says so instead of printing one. */
    const val MIN_SAME_FOR_EER = 40

    const val MIN_DIFFERENT_FOR_EER = 100

    /** An FMR of 1e-3 needs at least ~1k negatives to be more than an order statistic. */
    const val MIN_DIFFERENT_FOR_TAR_1E3 = 1_000

    /** An FMR of 1e-4 needs at least ~10k negatives. */
    const val MIN_DIFFERENT_FOR_TAR_1E4 = 10_000

    const val MIN_SAME_FOR_RECOMMENDATION = 30

    const val MIN_DIFFERENT_FOR_RECOMMENDATION = 100

    private const val MAX_PAIRS = 200_000

    fun analyse(
        producer: String,
        faces: List<CalibrationFace>,
        namedPeople: Int,
    ): FaceThresholdReport {
        val labelled = faces.filter {
            it.confirmed && it.personId != null && it.embedding.isNotEmpty()
        }
        val byPerson = labelled.groupBy { it.personId!! }

        val sameScores = ArrayList<Float>()
        for (group in byPerson.values) {
            pairs@ for (i in group.indices) {
                for (j in i + 1 until group.size) {
                    cosine(group[i], group[j])?.let { sameScores += it }
                    if (sameScores.size >= MAX_PAIRS) break@pairs
                }
                if (sameScores.size >= MAX_PAIRS) break
            }
            if (sameScores.size >= MAX_PAIRS) break
        }

        val differentScores = ArrayList<Float>()
        val people = byPerson.keys.toList()
        people@ for (i in people.indices) {
            for (j in i + 1 until people.size) {
                val a = byPerson.getValue(people[i])
                val b = byPerson.getValue(people[j])
                for (x in a) {
                    for (y in b) {
                        cosine(x, y)?.let { differentScores += it }
                        if (differentScores.size >= MAX_PAIRS) break@people
                    }
                }
            }
        }

        // Same-photo negatives: different identities by construction, much cheaper to obtain than
        // hand labels, and harder than random pairs because lighting/event match.
        val samePhoto = ArrayList<Float>()
        val byMedia = faces.filter { it.embedding.isNotEmpty() }.groupBy { it.mediaId }
        photo@ for (group in byMedia.values) {
            if (group.size < 2) continue
            for (i in group.indices) {
                for (j in i + 1 until group.size) {
                    val a = group[i]
                    val b = group[j]
                    if (
                        a.confirmed && b.confirmed && a.personId != null && a.personId == b.personId
                    )
                        continue
                    cosine(a, b)?.let { samePhoto += it }
                    if (samePhoto.size >= MAX_PAIRS) break@photo
                }
            }
        }

        val same = distribution(sameScores)
        val different = distribution(differentScores)
        val photoDist = distribution(samePhoto)

        val combinedNegative = differentScores + samePhoto
        val negatives = distribution(combinedNegative)
        val enoughForEer =
            same.pairs >= MIN_SAME_FOR_EER && negatives.pairs >= MIN_DIFFERENT_FOR_EER
        val eer = if (enoughForEer) equalErrorRate(sameScores, combinedNegative) else null
        val tar1e3 =
            if (enoughForEer && negatives.pairs >= MIN_DIFFERENT_FOR_TAR_1E3)
                tarAtFmr(sameScores, combinedNegative, 1e-3f)
            else null
        val tar1e4 =
            if (enoughForEer && negatives.pairs >= MIN_DIFFERENT_FOR_TAR_1E4)
                tarAtFmr(sameScores, combinedNegative, 1e-4f)
            else null

        val (recommended, note) = recommendation(same, negatives)
        return FaceThresholdReport(
            producer = producer,
            namedPeople = namedPeople,
            confirmedPeople = byPerson.size,
            confirmedFaces = labelled.size,
            same = same,
            different = different,
            samePhotoDifferentPerson = photoDist,
            eer = eer,
            tarAtFmr1e3 = tar1e3,
            tarAtFmr1e4 = tar1e4,
            recommendedThreshold = recommended,
            note = note,
        )
    }

    private fun recommendation(
        same: SimilarityDistribution,
        negatives: SimilarityDistribution,
    ): Pair<Float?, String> {
        if (same.pairs < MIN_SAME_FOR_RECOMMENDATION) {
            return null to
                "only ${same.pairs} user-confirmed same-identity pairs; keep a documented " +
                    "conservative threshold and re-run when more faces are confirmed"
        }
        if (negatives.pairs < MIN_DIFFERENT_FOR_RECOMMENDATION) {
            return null to
                "only ${negatives.pairs} different-identity pairs; the impostor tail is not " +
                    "observable, so the threshold stays a documented conservative choice"
        }
        // Prefer the observed impostor ceiling over a percentile: at 30k faces one false edge is
        // enough to merge two people, and splits are cheaper to repair than merges.
        val impostor = negatives.max ?: return null to "no negative scores"
        val genuine = same.p05 ?: same.min ?: return null to "no positive scores"
        val margin = 0.05f
        val low = impostor + margin
        val high = genuine - margin
        if (low > high) {
            return null to
                "the observed impostor ceiling ($impostor) overlaps the genuine p05 ($genuine); " +
                    "no single threshold separates this sample"
        }
        val chosen = ((low + high) / 2f).coerceIn(0.40f, 0.70f)
        return chosen to
            "impostor max=$impostor, genuine p05=$genuine, margin=$margin; precision-first " +
                "because a false merge is not repairable by lowering a threshold"
    }

    private fun cosine(a: CalibrationFace, b: CalibrationFace): Float? {
        val x = unit(a.embedding) ?: return null
        val y = unit(b.embedding) ?: return null
        if (x.size != y.size) return null
        var dot = 0.0
        for (i in x.indices) dot += x[i] * y[i]
        return dot.toFloat()
    }

    private fun unit(bytes: ByteArray): FloatArray? {
        var sumSquares = 0.0
        val values = FloatArray(bytes.size)
        for (i in bytes.indices) {
            val v = bytes[i].toFloat()
            values[i] = v
            sumSquares += v.toDouble() * v.toDouble()
        }
        if (sumSquares <= 1e-6) return null
        val inverse = (1.0 / sqrt(sumSquares)).toFloat()
        for (i in values.indices) values[i] *= inverse
        return values
    }

    private fun distribution(scores: List<Float>): SimilarityDistribution {
        if (scores.isEmpty()) {
            return SimilarityDistribution(0, null, null, null, null, null, null)
        }
        val sorted = scores.toFloatArray().apply { sort() }
        return SimilarityDistribution(
            pairs = sorted.size,
            min = sorted.first(),
            p05 = percentile(sorted, 0.05f),
            p50 = percentile(sorted, 0.50f),
            p95 = percentile(sorted, 0.95f),
            p99 = percentile(sorted, 0.99f),
            max = sorted.last(),
        )
    }

    private fun percentile(sorted: FloatArray, p: Float): Float {
        val index = ceil(p * sorted.size).toInt().coerceIn(1, sorted.size) - 1
        return sorted[index]
    }

    /** Closest operating point to FMR == FNMR, scanning the observed scores. */
    private fun equalErrorRate(same: List<Float>, different: List<Float>): Float? {
        if (same.isEmpty() || different.isEmpty()) return null
        val candidates = (same + different).toSortedSet()
        var best: Float? = null
        var bestGap = Float.MAX_VALUE
        for (t in candidates) {
            val fmr = different.count { it >= t }.toFloat() / different.size
            val fnmr = same.count { it < t }.toFloat() / same.size
            val gap = abs(fmr - fnmr)
            if (gap < bestGap) {
                bestGap = gap
                best = (fmr + fnmr) / 2f
            }
        }
        return best
    }

    /**
     * True accept rate at the lowest threshold whose observed FMR is at or below [fmr]. FMR falls as
     * the threshold rises, so the first qualifying value is the one that keeps the most genuine
     * pairs without exceeding the target.
     */
    private fun tarAtFmr(same: List<Float>, different: List<Float>, fmr: Float): Float? {
        if (same.isEmpty() || different.isEmpty()) return null
        val candidates = (same + different).toSortedSet()
        for (t in candidates) {
            val observed = different.count { it >= t }.toFloat() / different.size
            if (observed <= fmr) return same.count { it >= t }.toFloat() / same.size
        }
        return 0f
    }
}

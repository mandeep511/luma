package app.luma.feature.editor.data

import androidx.compose.runtime.Immutable
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.api.MediaDetailsRepository
import app.luma.core.data.api.PeopleRepository
import app.luma.core.model.CommittedText
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.feature.editor.recipe.Affine
import app.luma.feature.editor.recipe.CropBox
import app.luma.feature.editor.recipe.CropMath
import app.luma.feature.editor.recipe.Geometry
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RedactStyle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class SubjectKind {
    Face,
    Person,
    Object,
}

/** A detected subject: a box in the displayed (EXIF-oriented) image, 0..1. */
@Immutable data class FrameSubject(val box: NormBox, val kind: SubjectKind, val confidence: Float)

/**
 * What the detectors know about a photo, for Suggest frame. [horizonTiltDegrees] is the measured
 * horizon tilt (positive = the horizon falls to the right), or null when no confident estimate.
 */
@Immutable
data class FrameAnalysis(
    val subjects: List<FrameSubject>,
    val horizonTiltDegrees: Float? = null,
) {
    companion object {
        val Empty = FrameAnalysis(emptyList())
    }
}

/**
 * Detected boxes for Suggest frame. Implementations read results the indexer already has (they
 * never run a model on the gesture path) and return [FrameAnalysis.Empty] when nothing is known or
 * consent is off. Main-safe.
 */
interface FrameSubjectSource {
    suspend fun analyze(id: MediaId): FrameAnalysis

    /** Query only on an explicit text action. Never pull transcription into a crop or look. */
    suspend fun indexedText(id: MediaId): CommittedText? = null
}

/**
 * Faces from the People index (consent-gated by [PeopleRepository]; excluded sources never return
 * faces). Person and object boxes and the horizon estimate join when the ML lane exposes them.
 */
@Inject
@ContributesBinding(AppScope::class)
class PeopleFrameSubjectSource(
    private val people: PeopleRepository,
    private val details: MediaDetailsRepository,
) : FrameSubjectSource {
    override suspend fun indexedText(id: MediaId): CommittedText? = details.observeText(id).first()

    override suspend fun analyze(id: MediaId): FrameAnalysis {
        val faces =
            withTimeoutOrNull(1_500) { people.observeFacesIn(id).first() }
                ?: return FrameAnalysis.Empty
        return FrameAnalysis(
            faces.map { f -> FrameSubject(f.box, SubjectKind.Face, f.quality?.score ?: 0.8f) }
        )
    }
}

/** Fixed analysis for previews and tests. */
class FakeFrameSubjectSource(private val analysis: FrameAnalysis = SyntheticAnalysis) :
    FrameSubjectSource {
    override suspend fun analyze(id: MediaId): FrameAnalysis = analysis

    companion object {
        /** The synthetic photo: one figure on the left third, horizon tilted 2.5°. */
        val SyntheticAnalysis =
            FrameAnalysis(
                subjects =
                    listOf(
                        FrameSubject(NormBox(0.29f, 0.41f, 0.37f, 0.6f), SubjectKind.Face, 0.92f),
                        FrameSubject(NormBox(0.24f, 0.41f, 0.42f, 1f), SubjectKind.Person, 0.88f),
                    ),
                horizonTiltDegrees = -2.5f,
            )
    }
}

enum class SuggestionKind(val title: String) {
    KeepEveryone("Keep everyone"),
    Subject("Subject"),
    Composition("Composition"),
}

/**
 * One reviewable framing candidate. [reason] says why in plain words. Applying it is one undo step;
 * a suggestion never changes the crop on its own (spec: "AI never alters the crop just because a
 * ratio changed").
 */
@Immutable
data class FrameSuggestion(val kind: SuggestionKind, val reason: String, val geometry: Geometry) {
    val title: String
        get() = kind.title
}

/** Normalized oriented centres, but rectangle lengths are relative to the long edge. */
internal fun FrameAnalysis.faceCovers(width: Int, height: Int): List<MarkupNode.Redact> {
    if (width <= 0 || height <= 0) return emptyList()
    val edge = max(width, height).toFloat()
    return subjects
        .asSequence()
        .filter { it.kind == SubjectKind.Face }
        .mapNotNull { subject ->
            val b = subject.box
            if (
                b.left !in 0f..1f ||
                    b.top !in 0f..1f ||
                    b.right !in 0f..1f ||
                    b.bottom !in 0f..1f ||
                    b.width <= 0f ||
                    b.height <= 0f
            )
                return@mapNotNull null
            // Give the detector some margin, particularly above the eyes and along the jaw.
            MarkupNode.Redact(
                RedactStyle.Solid,
                (b.left + b.right) / 2f,
                (b.top + b.bottom) / 2f,
                max(.004f, b.width * 1.28f * width / edge),
                max(.004f, b.height * 1.36f * height / edge),
            )
        }
        .distinct()
        .toList()
}

/** Suggest frame: detected boxes in, at most three useful candidates out. */
@Inject
class FrameSuggester(
    private val source: FrameSubjectSource,
    @Dispatcher(LumaDispatcher.Default) private val cpu: CoroutineDispatcher,
) {
    internal suspend fun textCovers(id: MediaId, width: Int, height: Int): CoverPlan =
        withTimeoutOrNull(1_500) {
            val text = source.indexedText(id)
            withContext(cpu) { text.coverPlan(width, height) }
        } ?: CoverPlan.Unavailable("Checking text took too long. Try again or draw covers.")

    internal suspend fun meteringSubjects(id: MediaId): FrameAnalysis =
        try {
            // Never hold up the whole Look rail for an optional refinement.
            withTimeoutOrNull(200) { source.analyze(id) } ?: FrameAnalysis.Empty
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            FrameAnalysis.Empty
        }

    internal suspend fun faceCovers(id: MediaId, width: Int, height: Int): List<MarkupNode.Redact> {
        val analysis = source.analyze(id)
        return withContext(cpu) { analysis.faceCovers(width, height) }
    }

    /**
     * Candidates for the oriented [srcW] × [srcH] photo framed as [current]. [lockedRatio] (w / h,
     * base space) is honoured when the user has a lock; otherwise the current frame's shape is
     * kept.
     */
    suspend fun suggest(
        id: MediaId,
        srcW: Int,
        srcH: Int,
        current: Geometry,
        lockedRatio: Float?,
    ): List<FrameSuggestion> {
        val analysis = source.analyze(id)
        return withContext(cpu) {
            FrameSuggestionMath.suggest(analysis, srcW, srcH, current, lockedRatio)
        }
    }
}

/**
 * The pure framing rules (unit tested). All boxes are mapped into base space (after quarter turns
 * and flip) and then into the crop's own frame (rotated by the straighten angle), where a crop is
 * axis aligned. Results are constrained to the photo with [CropMath.constrain].
 */
object FrameSuggestionMath {
    /** Below this confidence a subject is ignored. */
    const val MinConfidence = 0.5f

    /** A candidate this close to the current frame (intersection over union) isn't offered. */
    const val SameFrameIoU = 0.9f

    fun suggest(
        analysis: FrameAnalysis,
        srcW: Int,
        srcH: Int,
        current: Geometry,
        lockedRatio: Float?,
    ): List<FrameSuggestion> {
        val subjects = analysis.subjects.filter { it.confidence >= MinConfidence }
        val bw = CropMath.baseWidth(srcW, srcH, current.quarterTurns).toFloat()
        val bh = CropMath.baseHeight(srcW, srcH, current.quarterTurns).toFloat()
        val now = CropMath.fromNorm(current.crop, bw, bh)
        val ratio = lockedRatio ?: now.ratio
        val toBase =
            CropMath.orientedToBase(current.quarterTurns, current.flipH, srcW, srcH, Affine())
        val people = subjects.filter { it.kind != SubjectKind.Object }
        val out = ArrayList<FrameSuggestion>(3)

        fun offer(kind: SuggestionKind, reason: String, deg: Float, box: CropBox) {
            CropMath.constrain(box, deg, bw, bh)
            if (min(box.w, box.h) < CropMath.MinCropPx) return
            val g = current.copy(straighten = deg, crop = CropMath.toNorm(box, bw, bh))
            if (deg == current.straighten && iou(box, now) >= SameFrameIoU) return
            if (
                out.any {
                    it.geometry.straighten == deg &&
                        iou(CropMath.fromNorm(it.geometry.crop, bw, bh), box) >= SameFrameIoU
                }
            )
                return
            out += FrameSuggestion(kind, reason, g)
        }

        val deg = current.straighten
        // Keep everyone: all faces/people with headroom, at the frame's shape.
        val faces = people.filter { it.kind == SubjectKind.Face }
        val groupSize = if (faces.isNotEmpty()) faces.size else people.size
        if (groupSize >= 2) {
            val ext = localExtents(people, toBase, srcW, srcH, deg, padFaces = true)
            offer(
                SuggestionKind.KeepEveryone,
                "Keeps all $groupSize people in frame",
                deg,
                cover(ext, ratio, deg, margin = 0.06f),
            )
        }
        // Subject: the most prominent subject, framed with room around it, eyes near the upper
        // third.
        val main = subjects.maxByOrNull { prominence(it) }
        if (main != null) {
            val ext =
                localExtents(
                    listOf(main),
                    toBase,
                    srcW,
                    srcH,
                    deg,
                    padFaces = main.kind == SubjectKind.Face,
                )
            val box = cover(ext, ratio, deg, margin = 0.18f)
            // Upper-third placement for faces: shift the frame down so the box centre sits at 1/3.
            if (main.kind == SubjectKind.Face) shiftLocal(box, deg, 0f, box.h / 6f)
            offer(SuggestionKind.Subject, "Frames the ${describe(main)}", deg, box)
        }
        // Composition: the main subject on the nearest thirds point, a little tighter, level
        // horizon.
        if (main != null || analysis.horizonTiltDegrees != null) {
            val tilt = analysis.horizonTiltDegrees
            val level =
                if (tilt != null && abs(tilt) in 0.3f..CropMath.MaxStraighten) {
                    // The photo turns under the frame by +straighten; a horizon falling to the
                    // right by
                    // `tilt` is levelled by turning it back.
                    (-tilt).coerceIn(-CropMath.MaxStraighten, CropMath.MaxStraighten)
                } else deg
            if (main == null && level == deg) return out
            val box = CropMath.maxCrop(ratio, level, bw, bh)
            box.w *= 0.86f
            box.h *= 0.86f
            if (main != null) {
                val ext = localExtents(listOf(main), toBase, srcW, srcH, level, padFaces = false)
                val sx = (ext[0] + ext[2]) / 2f
                val sy = (ext[1] + ext[3]) / 2f
                // Frame centre so the subject lands on the nearest thirds intersection.
                val c = toLocal(box.cx, box.cy, level)
                val tx = if (sx < c[0]) 1f / 3f else 2f / 3f
                val ty = if (sy < c[1]) 1f / 3f else 2f / 3f
                val lcx = sx - (tx - 0.5f) * box.w
                val lcy = sy - (ty - 0.5f) * box.h
                val b = fromLocal(lcx, lcy, level)
                box.cx = b[0]
                box.cy = b[1]
            }
            val reason =
                when {
                    main != null && level != deg -> "Subject on a third, horizon level"
                    main != null -> "Places the subject on a third"
                    else -> "Levels the horizon"
                }
            offer(SuggestionKind.Composition, reason, level, box)
        }
        return out
    }

    private fun prominence(s: FrameSubject): Float {
        val area = s.box.width * s.box.height
        val kindWeight =
            when (s.kind) {
                SubjectKind.Face -> 1.6f
                SubjectKind.Person -> 1.2f
                SubjectKind.Object -> 1f
            }
        return area * s.confidence * kindWeight
    }

    private fun describe(s: FrameSubject): String =
        when (s.kind) {
            SubjectKind.Face -> "face"
            SubjectKind.Person -> "person"
            SubjectKind.Object -> "subject"
        }

    /**
     * Extents (l, t, r, b) of [subjects] in the crop's local frame (base rotated by [deg]). Faces
     * grow to head and shoulders when [padFaces].
     */
    private fun localExtents(
        subjects: List<FrameSubject>,
        toBase: Affine,
        srcW: Int,
        srcH: Int,
        deg: Float,
        padFaces: Boolean,
    ): FloatArray {
        val e = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (s in subjects) {
            var l = s.box.left
            var t = s.box.top
            var r = s.box.right
            var b = s.box.bottom
            if (padFaces && s.kind == SubjectKind.Face) {
                val w = s.box.width
                val h = s.box.height
                l -= w * 0.6f
                r += w * 0.6f
                t -= h * 0.5f
                b += h * 1.4f
            }
            for (i in 0..3) {
                val nx = (if (i % 2 == 0) l else r).coerceIn(0f, 1f) * srcW
                val ny = (if (i < 2) t else b).coerceIn(0f, 1f) * srcH
                val p = toLocal(toBase.mapX(nx, ny), toBase.mapY(nx, ny), deg)
                e[0] = min(e[0], p[0])
                e[1] = min(e[1], p[1])
                e[2] = max(e[2], p[0])
                e[3] = max(e[3], p[1])
            }
        }
        return e
    }

    /** Smallest crop of [ratio] covering local extents [e] plus [margin] of their size. */
    private fun cover(e: FloatArray, ratio: Float, deg: Float, margin: Float): CropBox {
        val w0 = (e[2] - e[0]) * (1f + 2f * margin)
        val h0 = (e[3] - e[1]) * (1f + 2f * margin)
        val w = max(w0, h0 * ratio)
        val h = w / ratio
        val c = fromLocal((e[0] + e[2]) / 2f, (e[1] + e[3]) / 2f, deg)
        return CropBox(c[0], c[1], w, h)
    }

    private fun shiftLocal(box: CropBox, deg: Float, dx: Float, dy: Float) {
        val c = toLocal(box.cx, box.cy, deg)
        val b = fromLocal(c[0] + dx, c[1] + dy, deg)
        box.cx = b[0]
        box.cy = b[1]
    }

    /** Base -> crop-local frame: R(deg). */
    private fun toLocal(x: Float, y: Float, deg: Float): FloatArray {
        val r = Math.toRadians(deg.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        return floatArrayOf(c * x - s * y, s * x + c * y)
    }

    /** Crop-local frame -> base: R(-deg). */
    private fun fromLocal(x: Float, y: Float, deg: Float): FloatArray {
        val r = Math.toRadians(deg.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        return floatArrayOf(c * x + s * y, -s * x + c * y)
    }

    /** Intersection over union of two crops, compared as axis-aligned boxes (same angle). */
    fun iou(a: CropBox, b: CropBox): Float {
        val l = max(a.cx - a.w / 2f, b.cx - b.w / 2f)
        val r = min(a.cx + a.w / 2f, b.cx + b.w / 2f)
        val t = max(a.cy - a.h / 2f, b.cy - b.h / 2f)
        val bt = min(a.cy + a.h / 2f, b.cy + b.h / 2f)
        val inter = max(0f, r - l) * max(0f, bt - t)
        val union = a.w * a.h + b.w * b.h - inter
        return if (union <= 0f) 0f else inter / union
    }
}

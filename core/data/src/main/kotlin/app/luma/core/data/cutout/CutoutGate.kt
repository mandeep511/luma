package app.luma.core.data.cutout

import kotlin.math.max
import kotlin.math.min

/**
 * The only honest confidence signal an automatic matte gives us: geometry over its alpha.
 *
 * ormbg, BiRefNet, U²-Net, MODNet and DIS all emit a sigmoid alpha and **no quality head**. These
 * four statistics are a real reject filter ("it grabbed the background", "it grabbed the frame",
 * "it is scattered") and never a promise. The glow ships only after the band below is calibrated
 * on ≥ 200 labelled photos (precision ≥ 0.90 at recall ≥ 0.50); until then it stays behind a flag
 * and the explicit long-press is the affordance.
 *
 * Pure: no Android types, no I/O, no allocation outside [statsOf].
 */
object CutoutGate {
    // ---------------------------------------------------------------- reject floor (frozen)
    // The survey's gate. Do not tune these without a new decision doc.

    /** Share of the *subject's* pixels the matte is undecided about (0.2 < α < 0.8). */
    const val REJECT_AMBIGUOUS: Float = 0.06f
    const val REJECT_AREA_MIN: Float = 0.03f
    const val REJECT_AREA_MAX: Float = 0.90f

    /** Share of the mask boundary that lies on a frame edge. */
    const val REJECT_BORDER: Float = 0.35f

    /** Largest 8-connected component / mask pixels. */
    const val REJECT_COMPONENT: Float = 0.70f
    const val REJECT_BBOX_SPAN: Float = 0.98f
    const val FRAME_ASPECT_MIN: Float = 0.25f
    const val FRAME_ASPECT_MAX: Float = 4.0f

    // ---------------------------------------------------------------- glow band (PROPOSED)
    // Tighter by design: a missed glow is invisible, a false glow is a lie. Calibrate this band
    // only; the reject floor stays as the survey wrote it.

    const val GLOW_AMBIGUOUS: Float = 0.03f
    const val GLOW_AREA_MIN: Float = 0.08f
    const val GLOW_AREA_MAX: Float = 0.50f
    const val GLOW_BORDER: Float = 0.12f
    const val GLOW_COMPONENT: Float = 0.90f
    const val GLOW_LARGE_COMPONENTS: Int = 3
    const val GLOW_BBOX_SPAN: Float = 0.92f

    /** Shipping condition for the glow (spec §0). Not a preference; an acceptance gate. */
    const val MIN_GLOW_PRECISION: Float = 0.90f
    const val MIN_GLOW_RECALL: Float = 0.50f
    const val MIN_CALIBRATION_PHOTOS: Int = 200

    /** Masks are summarized on a bounded downsample; the trace uses the same budget. */
    const val STATS_SIDE: Int = 256

    /**
     * Cheap facts known *before* inference. Screenshots and documents are vetoed here so the hint
     * costs zero inference on the photos where it is least likely and most confusing.
     */
    fun veto(facts: HintFacts): SilentReason? =
        when {
            facts.video -> SilentReason.Video
            facts.document -> SilentReason.Document
            facts.screenshot -> SilentReason.Screenshot
            facts.widthPx <= 1 || facts.heightPx <= 1 -> SilentReason.NoMask
            else -> {
                val aspect = facts.widthPx.toFloat() / facts.heightPx
                if (aspect < FRAME_ASPECT_MIN || aspect > FRAME_ASPECT_MAX)
                    SilentReason.FrameAspect
                else null
            }
        }

    /** Reject floor, then glow band. The reason names the first rule that decided. */
    fun evaluate(stats: GateStats): Verdict {
        reject(stats)?.let {
            return Verdict.Silent(it)
        }
        return if (inGlowBand(stats)) Verdict.Glow else Verdict.Silent(SilentReason.BelowGlowBand)
    }

    /**
     * The reject floor alone: "is this junk?". Area is checked first because "the whole frame" and
     * "nothing" are the strongest, least ambiguous rejections; a zero mask must read as
     * [SilentReason.AreaOutOfBand], never as a mushy edge.
     */
    fun reject(stats: GateStats): SilentReason? =
        when {
            stats.areaFraction < REJECT_AREA_MIN || stats.areaFraction > REJECT_AREA_MAX ->
                SilentReason.AreaOutOfBand
            stats.ambiguousFraction > REJECT_AMBIGUOUS -> SilentReason.AmbiguousEdge
            stats.borderContact > REJECT_BORDER -> SilentReason.BorderContact
            stats.largestComponentShare < REJECT_COMPONENT -> SilentReason.Fragmented
            stats.bboxSpan > REJECT_BBOX_SPAN -> SilentReason.BboxSpan
            stats.frameAspect < FRAME_ASPECT_MIN || stats.frameAspect > FRAME_ASPECT_MAX ->
                SilentReason.FrameAspect
            else -> null
        }

    /** The tighter band an unsolicited hint must satisfy. All rules must hold. */
    fun inGlowBand(stats: GateStats): Boolean =
        stats.ambiguousFraction <= GLOW_AMBIGUOUS &&
            stats.areaFraction in GLOW_AREA_MIN..GLOW_AREA_MAX &&
            stats.borderContact <= GLOW_BORDER &&
            stats.largestComponentShare >= GLOW_COMPONENT &&
            stats.largeComponents <= GLOW_LARGE_COMPONENTS &&
            stats.bboxSpan <= GLOW_BBOX_SPAN

    /**
     * The tighter half of the glow band, required after three ignored glows. Derived as the
     * midpoint between the glow band and the reject floor for the two bounded signals, and stricter
     * for the open-ended ones: an ignored hint has to be unmistakable to earn a fourth.
     */
    fun inTightGlowBand(stats: GateStats): Boolean =
        inGlowBand(stats) &&
            stats.ambiguousFraction <= TIGHT_AMBIGUOUS &&
            stats.areaFraction <= TIGHT_AREA_MAX &&
            stats.borderContact <= TIGHT_BORDER &&
            stats.largestComponentShare >= TIGHT_COMPONENT &&
            stats.bboxSpan <= TIGHT_BBOX_SPAN

    const val TIGHT_AMBIGUOUS: Float = 0.015f
    const val TIGHT_AREA_MAX: Float = 0.29f
    const val TIGHT_BORDER: Float = 0.06f
    const val TIGHT_COMPONENT: Float = 0.95f
    const val TIGHT_BBOX_SPAN: Float = 0.80f

    /**
     * One pass over a ≤256² box-averaged downsample of the 8-bit alpha. The denominator of the
     * ambiguous fraction is **mask-relative** (count(α ≥ 0.2) inside the mask's support), not the
     * frame; a 10 % subject and a 50 % subject are judged by the same edge quality.
     */
    fun statsOf(alpha: ByteArray, width: Int, height: Int): GateStats {
        if (width <= 1 || height <= 1 || alpha.size < width * height) {
            return GateStats.empty(frameAspect = 1f)
        }
        val longSide = max(width, height)
        val scale = if (longSide <= STATS_SIDE) 1 else (longSide + STATS_SIDE - 1) / STATS_SIDE
        val sw = max(2, width / scale)
        val sh = max(2, height / scale)
        val small = downsample(alpha, width, height, sw, sh)

        val n = sw * sh
        var maskPixels = 0
        var ambiguousPixels = 0
        var support = 0
        var minX = sw
        var minY = sh
        var maxX = -1
        var maxY = -1
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                val a = small[y * sw + x]
                if (a >= 0.2f) support++
                if (a > 0.2f && a < 0.8f) ambiguousPixels++
                if (a >= 0.5f) {
                    maskPixels++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        val bboxSpanX = if (maxX < minX) 0f else (maxX + 1 - minX).toFloat() / sw
        val bboxSpanY = if (maxY < minY) 0f else (maxY + 1 - minY).toFloat() / sh

        val sizes = components(small, sw, sh)
        val largest = sizes.maxOrNull() ?: 0
        val largeThreshold = maskPixels * 0.02f
        var largeComponents = 0
        if (largeThreshold > 0f) for (s in sizes) if (s >= largeThreshold) largeComponents++

        var boundary = 0
        var edgeBoundary = 0
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                if (small[y * sw + x] < 0.5f) continue
                val open =
                    x == 0 ||
                        y == 0 ||
                        x == sw - 1 ||
                        y == sh - 1 ||
                        small[y * sw + x - 1] < 0.5f ||
                        small[y * sw + x + 1] < 0.5f ||
                        small[(y - 1) * sw + x] < 0.5f ||
                        small[(y + 1) * sw + x] < 0.5f
                if (!open) continue
                boundary++
                if (x == 0 || y == 0 || x == sw - 1 || y == sh - 1) edgeBoundary++
            }
        }

        return GateStats(
            ambiguousFraction = if (support == 0) 1f else ambiguousPixels.toFloat() / support,
            areaFraction = maskPixels.toFloat() / n,
            borderContact = if (boundary == 0) 1f else edgeBoundary.toFloat() / boundary,
            largestComponentShare =
                if (maskPixels == 0) 0f else largest.toFloat() / maskPixels,
            largeComponents = largeComponents,
            bboxSpanX = bboxSpanX,
            bboxSpanY = bboxSpanY,
            frameAspect = width.toFloat() / height,
        )
    }

    /** Box average into `sw x sh`, normalized 0..1. Bounded work: the source is never rescanned. */
    private fun downsample(
        alpha: ByteArray,
        width: Int,
        height: Int,
        sw: Int,
        sh: Int,
    ): FloatArray {
        val out = FloatArray(sw * sh)
        for (y in 0 until sh) {
            val y0 = y * height / sh
            val y1 = max(y0 + 1, (y + 1) * height / sh)
            for (x in 0 until sw) {
                val x0 = x * width / sw
                val x1 = max(x0 + 1, (x + 1) * width / sw)
                var sum = 0
                for (yy in y0 until min(y1, height)) {
                    val row = yy * width
                    for (xx in x0 until min(x1, width)) {
                        sum += alpha[row + xx].toInt() and 0xff
                    }
                }
                val count = (min(y1, height) - y0) * (min(x1, width) - x0)
                out[y * sw + x] = if (count <= 0) 0f else sum.toFloat() / (count * 255f)
            }
        }
        return out
    }

    /** Sizes of 8-connected components at α ≥ 0.5, largest first is not required. */
    private fun components(mask: FloatArray, w: Int, h: Int): List<Int> {
        val visited = BooleanArray(w * h)
        val sizes = ArrayList<Int>(4)
        val stack = IntArray(w * h)
        for (i in 0 until w * h) {
            if (visited[i] || mask[i] < 0.5f) continue
            var top = 0
            stack[top++] = i
            visited[i] = true
            var size = 0
            while (top > 0) {
                val p = stack[--top]
                size++
                val x = p % w
                val y = p / w
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until h) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx !in 0 until w) continue
                        val q = ny * w + nx
                        if (visited[q] || mask[q] < 0.5f) continue
                        visited[q] = true
                        stack[top++] = q
                    }
                }
            }
            sizes += size
        }
        return sizes
    }
}

/**
 * The four statistics plus what the bands do not measure but the spec also needs: two bbox spans,
 * the large-component count and the frame aspect. Values are 0..1 except [largeComponents] and
 * [frameAspect].
 */
data class GateStats(
    val ambiguousFraction: Float,
    val areaFraction: Float,
    val borderContact: Float,
    val largestComponentShare: Float,
    val largeComponents: Int,
    val bboxSpanX: Float,
    val bboxSpanY: Float,
    val frameAspect: Float,
) {
    val bboxSpan: Float
        get() = max(bboxSpanX, bboxSpanY)

    companion object {
        fun empty(frameAspect: Float = 1f) =
            GateStats(
                ambiguousFraction = 1f,
                areaFraction = 0f,
                borderContact = 1f,
                largestComponentShare = 0f,
                largeComponents = 0,
                bboxSpanX = 0f,
                bboxSpanY = 0f,
                frameAspect = frameAspect,
            )
    }
}

/** What can be known without inference; the cheap veto runs on these. */
data class HintFacts(
    val video: Boolean,
    val document: Boolean,
    val screenshot: Boolean,
    val widthPx: Int,
    val heightPx: Int,
)

sealed interface Verdict {
    /** The mask is an obvious, clean subject; the hint may glow. */
    data object Glow : Verdict

    /** No glow, no promise. The mask is still a real mask and may be cached. */
    data class Silent(val reason: SilentReason) : Verdict
}

/** Every outcome the audit records. Never shown as a percentage or an "unsure" badge. */
enum class SilentReason {
    Video,
    Document,
    Screenshot,
    NoMask,
    FrameAspect,

    /** The matte is guessing at the boundary. */
    AmbiguousEdge,

    /** Screenshot, document, wall, sky or "nothing". */
    AreaOutOfBand,

    /** It lifted the background, not a subject. */
    BorderContact,

    /** Scattered prediction, crowd or texture. */
    Fragmented,

    /** The mask nearly fills one axis. */
    BboxSpan,

    /** It passed the reject floor but is not clean enough to promise. */
    BelowGlowBand,
}

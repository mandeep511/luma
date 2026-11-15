package app.luma.core.data.cutout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The glow only fires when the alpha is an obvious, clean subject. Every rejection is asserted by
 * its exact reason so the audit log can be trusted; no test here reads `Mask.score` or a
 * calibrated flag, because neither exists on an automatic matte.
 */
class CutoutGateTest {
    private val side = 128

    /** A rectangular subject at α=255 on α=0, in pixels. */
    private fun rect(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        frame: Int = side,
    ): ByteArray {
        val a = ByteArray(frame * frame)
        for (y in top until bottom) for (x in left until right) a[y * frame + x] = 255.toByte()
        return a
    }

    private fun stats(alpha: ByteArray, frame: Int = side) =
        CutoutGate.statsOf(alpha, frame, frame)

    private fun glowStats(
        ambiguous: Float = 0f,
        area: Float = 0.2f,
        border: Float = 0.0f,
        component: Float = 1f,
        large: Int = 1,
        span: Float = 0.5f,
        aspect: Float = 1f,
    ) =
        GateStats(
            ambiguousFraction = ambiguous,
            areaFraction = area,
            borderContact = border,
            largestComponentShare = component,
            largeComponents = large,
            bboxSpanX = span,
            bboxSpanY = span,
            frameAspect = aspect,
        )

    // ---------------------------------------------------------------- real alphas

    @Test
    fun aSolidCentredSubjectGlows() {
        val alpha = rect(40, 40, 88, 88)
        val s = stats(alpha)
        assertEquals(0f, s.ambiguousFraction, 0.001f)
        assertEquals(0f, s.borderContact, 0.001f)
        assertEquals(1f, s.largestComponentShare, 0.001f)
        assertEquals(Verdict.Glow, CutoutGate.evaluate(s))
    }

    @Test
    fun aFullFrameMaskIsRejectedBeforeAnythingIsDrawn() {
        val alpha = ByteArray(side * side) { 255.toByte() }
        assertEquals(Verdict.Silent(SilentReason.AreaOutOfBand), CutoutGate.evaluate(stats(alpha)))
    }

    @Test
    fun aSkyBandTouchingThreeEdgesReadsAsBackground() {
        // Top 40 % of the frame, full width: a plausible "sky", touching left, right and top.
        val alpha = rect(0, 0, side, side * 2 / 5)
        assertEquals(Verdict.Silent(SilentReason.BorderContact), CutoutGate.evaluate(stats(alpha)))
    }

    @Test
    fun twoPercentOfSpeckleIsNotASubject() {
        val alpha = rect(0, 0, 18, 18) // ~1.98 % of the frame
        assertTrue(stats(alpha).areaFraction < CutoutGate.REJECT_AREA_MIN)
        assertEquals(Verdict.Silent(SilentReason.AreaOutOfBand), CutoutGate.evaluate(stats(alpha)))
    }

    @Test
    fun twoEqualIslandsAreFragmented() {
        val left = rect(8, 40, 56, 88)
        val right = rect(72, 40, 120, 88)
        val alpha = ByteArray(side * side) { i -> if (left[i] != 0.toByte()) 255.toByte() else right[i] }
        val s = stats(alpha)
        assertTrue(s.largestComponentShare < 0.70f)
        assertEquals(Verdict.Silent(SilentReason.Fragmented), CutoutGate.evaluate(s))
    }

    @Test
    fun aSixtyPercentMaskPassesRejectButNeverGlows() {
        // 98 x 98 at (15,15): 0.586 of the frame, cleanly inside the reject band.
        val alpha = rect(15, 15, 113, 113)
        val s = stats(alpha)
        assertNull(CutoutGate.reject(s))
        assertEquals(Verdict.Silent(SilentReason.BelowGlowBand), CutoutGate.evaluate(s))
    }

    @Test
    fun aMushyBoundaryIsRejected() {
        // A 64 x 64 subject whose rim is a wide ramp: the matte is guessing.
        val a = ByteArray(side * side)
        for (y in 0 until side) {
            for (x in 0 until side) {
                a[y * side + x] =
                    when {
                        x in 32..95 && y in 32..95 -> 255.toByte()
                        x in 25..102 && y in 25..102 -> 120.toByte()
                        else -> 0
                    }
            }
        }
        val s = stats(a)
        assertTrue(s.ambiguousFraction > CutoutGate.REJECT_AMBIGUOUS)
        assertEquals(Verdict.Silent(SilentReason.AmbiguousEdge), CutoutGate.evaluate(s))
    }

    @Test
    fun degenerateAlphaIsSilentAndNeverGlows() {
        assertEquals(
            Verdict.Silent(SilentReason.AreaOutOfBand),
            CutoutGate.evaluate(stats(ByteArray(side * side))),
        )
        // Short buffer: no statistics, no promise.
        val tiny = CutoutGate.statsOf(ByteArray(4), side, side)
        assertEquals(0f, tiny.areaFraction, 0f)
        assertEquals(Verdict.Silent(SilentReason.AreaOutOfBand), CutoutGate.evaluate(tiny))
    }

    // ---------------------------------------------------------------- band edges

    @Test
    fun theGlowBandIsInclusiveAtItsEdges() {
        assertEquals(Verdict.Glow, CutoutGate.evaluate(glowStats(ambiguous = 0.03f)))
        assertEquals(
            Verdict.Silent(SilentReason.BelowGlowBand),
            CutoutGate.evaluate(glowStats(ambiguous = 0.031f)),
        )
        assertEquals(Verdict.Glow, CutoutGate.evaluate(glowStats(border = 0.12f)))
        assertEquals(
            Verdict.Silent(SilentReason.BelowGlowBand),
            CutoutGate.evaluate(glowStats(border = 0.121f)),
        )
        assertEquals(Verdict.Glow, CutoutGate.evaluate(glowStats(component = 0.90f)))
        assertEquals(
            Verdict.Silent(SilentReason.Fragmented),
            CutoutGate.evaluate(glowStats(component = 0.699f)),
        )
        assertEquals(Verdict.Glow, CutoutGate.evaluate(glowStats(area = 0.08f)))
        assertEquals(Verdict.Glow, CutoutGate.evaluate(glowStats(area = 0.50f)))
        assertEquals(
            Verdict.Silent(SilentReason.BelowGlowBand),
            CutoutGate.evaluate(glowStats(area = 0.51f)),
        )
        assertEquals(Verdict.Glow, CutoutGate.evaluate(glowStats(large = 3)))
        assertEquals(
            Verdict.Silent(SilentReason.BelowGlowBand),
            CutoutGate.evaluate(glowStats(large = 4)),
        )
        assertEquals(Verdict.Glow, CutoutGate.evaluate(glowStats(span = 0.92f)))
        assertEquals(
            Verdict.Silent(SilentReason.BelowGlowBand),
            CutoutGate.evaluate(glowStats(span = 0.921f)),
        )
    }

    @Test
    fun theRejectFloorIsFrozenAtTheSurveyValues() {
        assertEquals(
            Verdict.Silent(SilentReason.AmbiguousEdge),
            CutoutGate.evaluate(glowStats(ambiguous = 0.061f)),
        )
        assertEquals(
            Verdict.Silent(SilentReason.AreaOutOfBand),
            CutoutGate.evaluate(glowStats(area = 0.029f)),
        )
        assertEquals(
            Verdict.Silent(SilentReason.AreaOutOfBand),
            CutoutGate.evaluate(glowStats(area = 0.91f)),
        )
        assertEquals(
            Verdict.Silent(SilentReason.BorderContact),
            CutoutGate.evaluate(glowStats(border = 0.36f)),
        )
        assertEquals(
            Verdict.Silent(SilentReason.BboxSpan),
            CutoutGate.evaluate(glowStats(span = 0.981f)),
        )
    }

    // ---------------------------------------------------------------- pre-inference vetoes

    @Test
    fun documentsScreenshotsVideosAndPanoramasAreVetoedBeforeInference() {
        val base = HintFacts(video = false, document = false, screenshot = false, 4000, 3000)
        assertNull(CutoutGate.veto(base))
        assertEquals(SilentReason.Video, CutoutGate.veto(base.copy(video = true)))
        assertEquals(
            SilentReason.Document,
            CutoutGate.veto(base.copy(document = true, screenshot = true)),
        )
        assertEquals(SilentReason.Screenshot, CutoutGate.veto(base.copy(screenshot = true)))
        // 12000 x 1500 is a panorama, outside 0.25..4.0.
        assertEquals(SilentReason.FrameAspect, CutoutGate.veto(base.copy(widthPx = 12_000, heightPx = 1_500)))
    }
}

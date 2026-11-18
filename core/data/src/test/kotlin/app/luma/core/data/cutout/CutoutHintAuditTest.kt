package app.luma.core.data.cutout

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The audit is the calibration instrument. It must record the four statistics and the band, let a
 * human label "a glow here would be honest", and compute the confusion matrix the shipping
 * condition is stated in — or it cannot be used to decide anything.
 */
class CutoutHintAuditTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun entry(id: Long, verdict: Verdict, computed: Boolean = true) =
        CutoutHintAudit.entry(
            mediaId = id,
            revision = 3,
            model = "ormbg@test",
            stats =
                GateStats(
                    ambiguousFraction = 0.01f,
                    areaFraction = 0.22f,
                    borderContact = 0.04f,
                    largestComponentShare = 0.96f,
                    largeComponents = 1,
                    bboxSpanX = 0.5f,
                    bboxSpanY = 0.6f,
                    frameAspect = 0.75f,
                ),
            verdict = verdict,
            computedMask = computed,
            glowWithheld = verdict is Verdict.Silent,
            gateMillis = 2,
            maskMillis = 360,
            source = "inference",
        )

    @Test
    fun disabledAuditWritesNothing() {
        val audit = CutoutHintAudit(tmp.root, enabled = { false })
        audit.record(entry(1, Verdict.Glow))
        audit.label(1, honest = true)
        assertTrue(tmp.root.listFiles().isNullOrEmpty())
    }

    @Test
    fun theSummaryIsTheShippingConfusions() {
        val audit = CutoutHintAudit(tmp.root, enabled = { true })
        // 2 true positives, 1 false positive, 1 false negative, 1 true negative.
        audit.record(entry(1, Verdict.Glow))
        audit.record(entry(2, Verdict.Glow))
        audit.record(entry(3, Verdict.Glow))
        audit.record(entry(4, Verdict.Silent(SilentReason.BelowGlowBand)))
        audit.record(entry(5, Verdict.Silent(SilentReason.AreaOutOfBand), computed = false))
        audit.label(1, honest = true)
        audit.label(2, honest = true)
        audit.label(3, honest = false)
        audit.label(4, honest = true)
        audit.label(5, honest = false)

        val s = audit.summary()!!
        assertEquals(5, s.labelled)
        assertEquals(2, s.truePositive)
        assertEquals(1, s.falsePositive)
        assertEquals(1, s.falseNegative)
        assertEquals(1, s.trueNegative)
        assertEquals(2f / 3f, s.precision, 0.0001f)
        assertEquals(2f / 3f, s.recall, 0.0001f)
        assertFalse("5 photos cannot meet a 200-photo condition", s.meetsShippingCondition)
    }

    @Test
    fun aHundredPercentPrecisionAtFullRecallStillNeedsTwoHundredPhotos() {
        val audit = CutoutHintAudit(tmp.root, enabled = { true })
        // Synthetic: 200 correct glow verdicts, all accepted.
        for (id in 1L..200L) {
            audit.record(entry(id, Verdict.Glow))
            audit.label(id, honest = true)
        }
        val s = audit.summary()!!
        assertEquals(200, s.labelled)
        assertEquals(1f, s.precision, 0f)
        assertEquals(1f, s.recall, 0f)
        assertTrue(s.meetsShippingCondition)
    }

    @Test
    fun anUnlabelledAuditHasNoVerdict() {
        val audit = CutoutHintAudit(tmp.root, enabled = { true })
        audit.record(entry(1, Verdict.Glow))
        assertNull(audit.summary())
    }

    @Test
    fun thePhotoIsStoredAsAHashNotAPath() {
        val audit = CutoutHintAudit(tmp.root, enabled = { true })
        audit.record(entry(42, Verdict.Glow))
        val text = File(tmp.root, CutoutHintAudit.AUDIT_FILE).readText()
        val auditRow = Json.parseToJsonElement(text).jsonObject
        assertEquals(CutoutHintAudit.hash(42), auditRow.getValue("photo").jsonPrimitive.content)
        assertFalse("mediaId" in auditRow)
        assertFalse("path" in auditRow)
    }
}

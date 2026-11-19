package app.luma.core.ml.scheduler

import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.model.WaitReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalRecoveryTest {
    private var now = 10 * SEC
    private val governor =
        Governor(MonoClock { now }).apply {
            setPolicy(IndexPolicy(understandingEnabled = true))
            onSystem(SystemSignal.Power(true, 80, powerSave = false, deviceIdle = false))
            openWindow(BulkContext.Worker)
        }

    @Test
    fun missingForecastCannotKeepACooledPhoneBlockedForever() {
        governor.onSystem(SystemSignal.Thermal(0.95f, severe = true))
        assertEquals(WaitReason.Thermal, governor.bulkWaitReason())
        governor.onSystem(SystemSignal.Thermal(Float.NaN, severe = false))
        assertNull("live non-severe status can resume paced work", governor.bulkWaitReason())
        assertEquals(
            "retain the forecast for pacing through a transient NaN",
            0.95f,
            governor.thermalHeadroom,
            0f,
        )
        now += 16 * SEC
        governor.onSystem(SystemSignal.Thermal(Float.NaN, severe = false))
        assertNull(
            "expired forecast must yield to live non-severe status",
            governor.bulkWaitReason(),
        )
        assertTrue("unknown headroom is reported as unknown", governor.thermalHeadroom.isNaN())
        assertFalse(
            "missing forecast must not contaminate the duty-cycle arithmetic",
            governor.dutyCycle().isNaN(),
        )
    }

    @Test
    fun severeStatusStillBlocksLoadsWhenTheForecastExpires() {
        governor.onSystem(SystemSignal.Thermal(0.95f, severe = true))
        now += 16 * SEC
        governor.onSystem(SystemSignal.Thermal(Float.NaN, severe = true))
        assertEquals(WaitReason.Thermal, governor.bulkWaitReason())
        assertFalse(governor.admitsLoad(Lane.CpuBig, JobClass.C1, hinted = true))
    }

    @Test
    fun freshPredictiveWarningIsHonestEvenWithoutSevereStatus() {
        governor.onSystem(SystemSignal.Thermal(0.9f, severe = false))
        assertNull(
            "moderate forecast paces instead of starving the queue",
            governor.bulkWaitReason(),
        )
        assertEquals(0.9f, governor.thermalHeadroom, 0f)
        now += 5 * SEC
        governor.onSystem(SystemSignal.Thermal(0.4f, severe = false))
        assertNull(governor.bulkWaitReason())
        governor.onSystem(SystemSignal.Thermal(1.05f, severe = false))
        assertEquals(
            "a forecast at the severe boundary still stops bulk",
            WaitReason.Thermal,
            governor.bulkWaitReason(),
        )
    }

    @Test
    fun infinityDoesNotBecomeAPermanentForecast() {
        governor.onSystem(SystemSignal.Thermal(Float.POSITIVE_INFINITY, severe = false))
        assertNull(governor.bulkWaitReason())
        assertTrue(governor.thermalHeadroom.isNaN())
    }
}

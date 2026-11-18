package app.luma.core.data.cutout

import app.luma.core.data.ml.CutoutAvailability
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The gate's honesty contract. The observed regression was a status-0 phone whose 10-second
 * forecast sat at 0.81–0.89: the forecast is deliberately absent from this policy, so it cannot
 * refuse. Only a measured SEVERE status or a battery under the floor may.
 */
class CutoutAvailabilityPolicyTest {
    private fun decide(
        thermalStatus: Int? = 0,
        batteryPercent: Int? = 80,
        floorPercent: Int? = 50,
    ): CutoutAvailability =
        CutoutAvailabilityPolicy.decide(
            thermalStatus = thermalStatus,
            batteryPercent = batteryPercent,
            floorPercent = floorPercent,
            severeThermalStatus = SEVERE,
        )

    @Test
    fun statusZeroIsAttemptedEvenAtTheObservedForecast() {
        // Status 0 with forecast10s 0.87 was the field reading; the forecast is not an input.
        assertEquals(CutoutAvailability.Ready, decide(thermalStatus = 0))
    }

    @Test
    fun lightAndModerateStatusAreNotWarm() {
        assertEquals(CutoutAvailability.Ready, decide(thermalStatus = 1))
        assertEquals(CutoutAvailability.Ready, decide(thermalStatus = 2))
    }

    @Test
    fun severeAndHotterAreTooWarm() {
        assertEquals(CutoutAvailability.TooWarm, decide(thermalStatus = 3))
        assertEquals(CutoutAvailability.TooWarm, decide(thermalStatus = 4))
        assertEquals(CutoutAvailability.TooWarm, decide(thermalStatus = 5))
        assertEquals(CutoutAvailability.TooWarm, decide(thermalStatus = 6))
    }

    @Test
    fun anUnknownThermalReadingProceeds() {
        assertEquals(CutoutAvailability.Ready, decide(thermalStatus = null))
    }

    @Test
    fun aBatteryBelowTheFloorIsBatteryLow() {
        assertEquals(
            CutoutAvailability.BatteryLow(percent = 18, floorPercent = 50),
            decide(thermalStatus = 0, batteryPercent = 18, floorPercent = 50),
        )
    }

    @Test
    fun aBatteryExactlyAtTheFloorProceeds() {
        assertEquals(CutoutAvailability.Ready, decide(batteryPercent = 50, floorPercent = 50))
    }

    @Test
    fun anUnknownBatteryOrFloorProceeds() {
        assertEquals(CutoutAvailability.Ready, decide(batteryPercent = null, floorPercent = 50))
        assertEquals(CutoutAvailability.Ready, decide(batteryPercent = 18, floorPercent = null))
    }

    @Test
    fun measuredHeatWinsOverALowBatterySoTheNamedCauseIsTrue() {
        assertEquals(
            CutoutAvailability.TooWarm,
            decide(thermalStatus = 3, batteryPercent = 10, floorPercent = 50),
        )
    }

    private companion object {
        /** `PowerManager.THERMAL_STATUS_SEVERE`; passed in so this test stays Android-free. */
        const val SEVERE = 3
    }
}

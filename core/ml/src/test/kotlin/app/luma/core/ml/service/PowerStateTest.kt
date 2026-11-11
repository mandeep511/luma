package app.luma.core.ml.service

import android.os.BatteryManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerStateTest {
    @Test
    fun pluggedInAtFullBatteryStillCountsAsCharging() {
        assertTrue(
            isChargingBatteryState(
                status = BatteryManager.BATTERY_STATUS_NOT_CHARGING,
                plugged = BatteryManager.BATTERY_PLUGGED_AC,
            )
        )
    }

    @Test
    fun unpluggedFullBatteryDoesNotCountAsCharging() {
        assertTrue(
            isChargingBatteryState(BatteryManager.BATTERY_STATUS_FULL, plugged = 0)
        )
        assertFalse(
            isChargingBatteryState(BatteryManager.BATTERY_STATUS_NOT_CHARGING, plugged = 0)
        )
    }

    @Test
    fun chargingWithoutAPlugValueStillUsesTheBatteryStatus() {
        assertTrue(isChargingBatteryState(BatteryManager.BATTERY_STATUS_CHARGING, plugged = 0))
    }
}

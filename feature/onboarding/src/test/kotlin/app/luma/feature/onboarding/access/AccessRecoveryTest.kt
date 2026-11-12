package app.luma.feature.onboarding.access

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What each access panel action does. The blocked path must go to Android settings, not launch a
 * dialog that Android will silently refuse; the picker path always asks the system again.
 */
class AccessRecoveryTest {

    private class Recorder(blocked: Boolean) {
        var launched = 0
        var settings = 0
        val recovery =
            AccessRecovery(
                launchRequest = { launched++ },
                openSettings = { settings++ },
                isBlocked = { blocked },
                clock = { 0L },
            )
    }

    @Test
    fun availableAccessLaunchesTheSystemDialog() {
        val r = Recorder(blocked = false)
        r.recovery.chooseAccess()
        assertEquals(1, r.launched)
        assertEquals(0, r.settings)
    }

    @Test
    fun blockedAccessGoesStraightToAppSettings() {
        val r = Recorder(blocked = true)
        r.recovery.chooseAccess()
        assertEquals(0, r.launched)
        assertEquals(1, r.settings)
    }

    @Test
    fun allowAllPhotosUsesTheSameBlockedFallback() {
        val r = Recorder(blocked = true)
        r.recovery.allowAllPhotos()
        assertEquals(0, r.launched)
        assertEquals(1, r.settings)
    }

    @Test
    fun pickPhotosAlwaysAsksTheSystemPicker() {
        val r = Recorder(blocked = true)
        r.recovery.pickPhotos()
        assertEquals(1, r.launched)
        assertEquals(0, r.settings)
    }

    @Test
    fun openAppSettingsIsAlwaysAvailable() {
        val r = Recorder(blocked = false)
        r.recovery.openAppSettings()
        assertEquals(0, r.launched)
        assertEquals(1, r.settings)
    }
}

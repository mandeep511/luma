package app.luma.feature.onboarding

import android.content.Context
import app.luma.feature.onboarding.flow.AccessOutcome
import app.luma.feature.onboarding.limited.LimitedCardMemory
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AndroidOnboardingStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = TestScope(dispatcher)

    private fun store() = AndroidOnboardingStore(context, scope, dispatcher)

    @After
    fun clean() {
        context
            .getSharedPreferences("luma_onboarding", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        File(context.noBackupFilesDir, "luma_onboarding_marker").delete()
    }

    @Test
    fun loadsDefaults_andRoundTrips() {
        val a = store()
        assertNotNull(a.prefs.value)
        assertFalse(a.prefs.value!!.completed)
        a.update {
            it.copy(
                completed = true,
                installMarkerPresent = true,
                lastVersionCode = 7,
                everGranted = true,
                denialCount = 2,
                lastOutcome = AccessOutcome.Blocked,
                limitedCard = LimitedCardMemory(dismissedAtEpochDay = 20_000, dismissCount = 2),
                aiInviteShown = true,
                searchConsent = true,
                faceConsent = false,
                readyDelivered = true,
            )
        }
        val b = store().prefs.value!!
        assertTrue(b.completed && b.installMarkerPresent && b.everGranted && b.aiInviteShown)
        assertEquals(7L, b.lastVersionCode)
        assertEquals(2, b.denialCount)
        assertEquals(AccessOutcome.Blocked, b.lastOutcome)
        assertEquals(LimitedCardMemory(20_000, 2), b.limitedCard)
        assertEquals(true, b.searchConsent)
        assertEquals(false, b.faceConsent)
        assertTrue(b.readyDelivered)
        assertFalse(b.doneDelivered)
    }

    @Test
    fun nullConsents_stayNull() {
        store().update { it.copy(completed = true) }
        val b = store().prefs.value!!
        assertNull(b.searchConsent)
        assertNull(b.faceConsent)
    }

    @Test
    fun restoredBackup_hasPrefsButNoMarker() {
        store().update {
            it.copy(completed = true, installMarkerPresent = true, searchConsent = true)
        }
        // Auto Backup restores the preferences file, not noBackupFilesDir.
        File(context.noBackupFilesDir, "luma_onboarding_marker").delete()
        val restored = store().prefs.value!!
        assertTrue(restored.completed)
        assertFalse(restored.installMarkerPresent)
        assertEquals(true, restored.searchConsent)
    }
}

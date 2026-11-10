package app.luma.feature.onboarding.flow

import app.luma.core.model.MediaAccessLevel
import app.luma.feature.onboarding.InMemoryOnboardingStore
import app.luma.feature.onboarding.OnboardingController
import app.luma.feature.onboarding.OnboardingPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingControllerTest {

    @Test
    fun deniedTwice_becomesBlocked_andPersists() {
        val store = InMemoryOnboardingStore()
        val c = OnboardingController(store, currentVersionCode = 5)
        var launches = 0
        c.launchPermissionRequest = { launches++ }
        c.start(MediaAccessLevel.None)
        assertEquals(OnboardingStep.Welcome, c.step)

        c.send(OnboardingEvent.ShowMyPhotos)
        c.send(OnboardingEvent.ChooseAccess)
        assertEquals(1, launches)
        c.onPermissionResult(
            classifyPermissionResult(
                MediaAccessLevel.None,
                c.priorDenials(),
                shouldShowRationale = true,
            )
        )
        assertEquals(OnboardingStep.Done(AccessOutcome.Denied), c.step)

        // All's denied panel asks again; second denial with no rationale is blocked.
        val second =
            classifyPermissionResult(
                MediaAccessLevel.None,
                c.priorDenials(),
                shouldShowRationale = false,
            )
        assertEquals(AccessOutcome.Blocked, second)
        c.onPermissionResult(second)
        val prefs = store.prefs.value!!
        assertEquals(2, prefs.denialCount)
        assertEquals(AccessOutcome.Blocked, prefs.lastOutcome)
        assertTrue(prefs.completed)
        assertEquals(
            AccessPanelKind.Blocked,
            accessPanelFor(MediaAccessLevel.None, prefs.lastOutcome, prefs.everGranted, 0),
        )
    }

    @Test
    fun grant_marksEverGranted_soALaterLossReadsAsRevoked() {
        val store = InMemoryOnboardingStore()
        val c = OnboardingController(store, currentVersionCode = 5)
        c.start(MediaAccessLevel.None)
        c.send(OnboardingEvent.ShowMyPhotos)
        c.send(OnboardingEvent.ChooseAccess)
        c.onPermissionResult(AccessOutcome.Full)
        assertEquals(OnboardingStep.Handoff(AccessOutcome.Full), c.step)
        c.send(OnboardingEvent.HandoffFinished)

        val next = OnboardingController(store, currentVersionCode = 5)
        next.start(MediaAccessLevel.None)
        assertEquals(StartupVariant.Revoked, next.variant)
        assertEquals(OnboardingStep.Done(null), next.step)
    }

    @Test
    fun restoredPrefsWithoutMarker_welcomeBack_startFresh() {
        val store = InMemoryOnboardingStore(OnboardingPrefs(completed = true, faceConsent = true))
        val c = OnboardingController(store, currentVersionCode = 5)
        c.start(MediaAccessLevel.None)
        assertEquals(OnboardingStep.WelcomeBack, c.step)
        c.send(OnboardingEvent.StartFresh)
        assertEquals(OnboardingStep.Welcome, c.step)
        assertEquals(null, store.prefs.value!!.faceConsent)
    }

    @Test
    fun upgrade_skipsOnboarding() {
        val store =
            InMemoryOnboardingStore(
                OnboardingPrefs(completed = true, installMarkerPresent = true, lastVersionCode = 4)
            )
        val c = OnboardingController(store, currentVersionCode = 5)
        c.start(MediaAccessLevel.Full)
        assertEquals(StartupVariant.Upgrade, c.variant)
        assertEquals(OnboardingStep.Done(null), c.step)
    }
}

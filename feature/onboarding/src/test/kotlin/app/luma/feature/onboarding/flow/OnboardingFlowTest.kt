package app.luma.feature.onboarding.flow

import app.luma.core.model.MediaAccessLevel
import app.luma.feature.onboarding.flow.OnboardingEffect.ClearRestoredConsents
import app.luma.feature.onboarding.flow.OnboardingEffect.LaunchPermissionRequest
import app.luma.feature.onboarding.flow.OnboardingEffect.MarkCompleted
import app.luma.feature.onboarding.flow.OnboardingEvent.ChooseAccess
import app.luma.feature.onboarding.flow.OnboardingEvent.HandoffFinished
import app.luma.feature.onboarding.flow.OnboardingEvent.NotNow
import app.luma.feature.onboarding.flow.OnboardingEvent.ShowMyPhotos
import app.luma.feature.onboarding.flow.OnboardingEvent.StartFresh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnboardingFlowTest {

    private fun run(start: OnboardingStep, vararg events: OnboardingEvent): Transition =
        events.fold(Transition(start)) { t, e ->
            val next = OnboardingMachine.reduce(t.step, e)
            Transition(next.step, t.effects + next.effects)
        }

    @Test
    fun happyPath_fullAccess_handsOffThenCompletes() {
        val asked = run(OnboardingStep.Welcome, ShowMyPhotos, ChooseAccess)
        assertEquals(OnboardingStep.AwaitingSystem, asked.step)
        assertEquals(listOf(LaunchPermissionRequest), asked.effects)

        val granted = OnboardingMachine.onPermissionResult(asked.step, AccessOutcome.Full)
        assertEquals(OnboardingStep.Handoff(AccessOutcome.Full), granted.step)
        assertEquals(emptyList<OnboardingEffect>(), granted.effects)

        val done = OnboardingMachine.reduce(granted.step, HandoffFinished)
        assertEquals(OnboardingStep.Done(AccessOutcome.Full), done.step)
        assertEquals(listOf(MarkCompleted), done.effects)
    }

    @Test
    fun selectPhotos_handsOffAsPartial() {
        val t =
            OnboardingMachine.onPermissionResult(
                OnboardingStep.AwaitingSystem,
                AccessOutcome.Partial,
            )
        assertEquals(OnboardingStep.Handoff(AccessOutcome.Partial), t.step)
    }

    @Test
    fun denialAndBlock_endOnboardingWithoutHandoff() {
        for (outcome in listOf(AccessOutcome.Denied, AccessOutcome.Blocked)) {
            val t = OnboardingMachine.onPermissionResult(OnboardingStep.AwaitingSystem, outcome)
            assertEquals(OnboardingStep.Done(outcome), t.step)
            assertEquals(listOf(MarkCompleted), t.effects)
        }
    }

    @Test
    fun notNowOnExplainer_goesToNonePanel() {
        val t = run(OnboardingStep.Welcome, ShowMyPhotos, NotNow)
        assertEquals(OnboardingStep.Done(AccessOutcome.NotNow), t.step)
        assertEquals(listOf(MarkCompleted), t.effects)
    }

    @Test
    fun welcomeBack_startFreshClearsConsentsAndRestartsFirstRun() {
        val t = run(OnboardingStep.WelcomeBack, StartFresh)
        assertEquals(OnboardingStep.Welcome, t.step)
        assertEquals(listOf(ClearRestoredConsents), t.effects)
        assertEquals(OnboardingStep.Access, run(OnboardingStep.WelcomeBack, ShowMyPhotos).step)
    }

    @Test
    fun irrelevantEvents_areIgnored() {
        assertEquals(OnboardingStep.Welcome, run(OnboardingStep.Welcome, ChooseAccess, NotNow).step)
        // A second tap while the dialog is up can't launch a second request.
        val waiting = run(OnboardingStep.AwaitingSystem, ChooseAccess, ShowMyPhotos)
        assertEquals(OnboardingStep.AwaitingSystem, waiting.step)
        assertEquals(emptyList<OnboardingEffect>(), waiting.effects)
        // A late permission result outside AwaitingSystem changes nothing.
        assertEquals(
            OnboardingStep.Welcome,
            OnboardingMachine.onPermissionResult(OnboardingStep.Welcome, AccessOutcome.Full).step,
        )
    }

    @Test
    fun startupVariants() {
        fun v(
            completed: Boolean = true,
            marker: Boolean = true,
            last: Long = 10,
            current: Long = 10,
            ever: Boolean = true,
            access: MediaAccessLevel = MediaAccessLevel.Full,
        ) = startupVariant(completed, marker, last, current, ever, access)

        assertEquals(StartupVariant.FirstRun, v(completed = false, marker = false))
        assertEquals(StartupVariant.ReinstallRestored, v(marker = false))
        assertEquals(StartupVariant.Returning, v())
        assertEquals(StartupVariant.Upgrade, v(last = 9))
        assertEquals(StartupVariant.Revoked, v(access = MediaAccessLevel.None))
        // Never granted, still none: not revoked, just returning to the none/denied panel.
        assertEquals(StartupVariant.Returning, v(ever = false, access = MediaAccessLevel.None))

        assertEquals(OnboardingStep.Welcome, OnboardingMachine.initial(StartupVariant.FirstRun))
        assertEquals(
            OnboardingStep.WelcomeBack,
            OnboardingMachine.initial(StartupVariant.ReinstallRestored),
        )
        for (s in
            listOf(StartupVariant.Returning, StartupVariant.Upgrade, StartupVariant.Revoked)) {
            assertEquals(OnboardingStep.Done(null), OnboardingMachine.initial(s))
        }
    }

    @Test
    fun permissionClassification() {
        assertEquals(
            AccessOutcome.Full,
            classifyPermissionResult(MediaAccessLevel.Full, priorDenials = 3, false),
        )
        assertEquals(
            AccessOutcome.Partial,
            classifyPermissionResult(MediaAccessLevel.Partial, 0, false),
        )
        // First denial is never "blocked", whatever the rationale flag says.
        assertEquals(
            AccessOutcome.Denied,
            classifyPermissionResult(MediaAccessLevel.None, 0, false),
        )
        assertEquals(AccessOutcome.Denied, classifyPermissionResult(MediaAccessLevel.None, 1, true))
        assertEquals(
            AccessOutcome.Blocked,
            classifyPermissionResult(MediaAccessLevel.None, 1, false),
        )
    }

    @Test
    fun accessPanels() {
        assertEquals(
            AccessPanelKind.None,
            accessPanelFor(MediaAccessLevel.None, null, false, 0),
        )
        assertEquals(
            AccessPanelKind.None,
            accessPanelFor(MediaAccessLevel.None, AccessOutcome.NotNow, false, 0),
        )
        assertEquals(
            AccessPanelKind.Denied,
            accessPanelFor(MediaAccessLevel.None, AccessOutcome.Denied, false, 0),
        )
        assertEquals(
            AccessPanelKind.Blocked,
            accessPanelFor(MediaAccessLevel.None, AccessOutcome.Blocked, false, 0),
        )
        assertEquals(
            AccessPanelKind.Revoked,
            accessPanelFor(MediaAccessLevel.None, AccessOutcome.Blocked, true, 0),
        )
        assertEquals(
            AccessPanelKind.PartialNone,
            accessPanelFor(MediaAccessLevel.Partial, null, true, 0),
        )
        assertNull(accessPanelFor(MediaAccessLevel.Partial, null, true, 48))
        assertNull(accessPanelFor(MediaAccessLevel.Full, AccessOutcome.Denied, true, 0))
    }
}

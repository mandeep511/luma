package app.luma.feature.onboarding

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.model.MediaAccessLevel
import app.luma.feature.onboarding.flow.AccessOutcome
import app.luma.feature.onboarding.flow.OnboardingEffect
import app.luma.feature.onboarding.flow.OnboardingEvent
import app.luma.feature.onboarding.flow.OnboardingMachine
import app.luma.feature.onboarding.flow.OnboardingStep
import app.luma.feature.onboarding.flow.StartupVariant
import app.luma.feature.onboarding.flow.startupVariant
import app.luma.feature.onboarding.limited.LimitedAccessPolicy
import app.luma.feature.onboarding.limited.LimitedCardMemory
import kotlinx.coroutines.flow.first

/**
 * Drives the first-run flow: owns the current [step] (one snapshot state, written only on
 * transitions, so the welcome recomposes once per step and never on a timer) and applies the
 * machine's effects to the [store]. [launchPermissionRequest] is set by the composable host that
 * owns the ActivityResult launcher.
 */
@Stable
class OnboardingController(
    private val store: OnboardingStore,
    private val currentVersionCode: Long,
) {
    var step: OnboardingStep by mutableStateOf(OnboardingStep.Loading)
        private set

    var variant: StartupVariant? by mutableStateOf(null)
        private set

    /** Set by the host; called for [OnboardingEffect.LaunchPermissionRequest]. */
    var launchPermissionRequest: () -> Unit = {}

    /**
     * Set by the host; called synchronously in the permission callback when access was granted
     * (Full or Partial), before the step changes. feature/all starts its first-page MediaStore
     * query here, on an IO dispatcher (first-run.md §6.2 item 1). Must not block.
     */
    var onAccessGranted: (AccessOutcome) -> Unit = {}

    /** Suspends until the preferences have loaded (off the main thread). */
    suspend fun awaitPrefs() {
        store.prefs.first { it != null }
    }

    /**
     * Call once prefs are loaded and the current grant is known (both read off the main thread).
     */
    fun start(access: MediaAccessLevel) {
        if (step != OnboardingStep.Loading) return
        val prefs = store.prefs.value ?: return
        val v =
            startupVariant(
                completed = prefs.completed,
                installMarkerPresent = prefs.installMarkerPresent,
                lastVersionCode = prefs.lastVersionCode,
                currentVersionCode = currentVersionCode,
                everGranted = prefs.everGranted,
                access = access,
            )
        variant = v
        if (access != MediaAccessLevel.None) store.update { it.copy(everGranted = true) }
        store.update { it.copy(lastVersionCode = currentVersionCode) }
        step = OnboardingMachine.initial(v)
    }

    fun send(event: OnboardingEvent) {
        val t = OnboardingMachine.reduce(step, event)
        step = t.step
        t.effects.forEach(::apply)
    }

    /** The system dialog returned with [outcome] (classified by the request helper). */
    fun onPermissionResult(outcome: AccessOutcome) {
        store.update {
            it.copy(
                lastOutcome = outcome,
                denialCount =
                    if (outcome == AccessOutcome.Denied || outcome == AccessOutcome.Blocked)
                        it.denialCount + 1
                    else it.denialCount,
                everGranted =
                    it.everGranted ||
                        outcome == AccessOutcome.Full ||
                        outcome == AccessOutcome.Partial,
            )
        }
        if (outcome == AccessOutcome.Full || outcome == AccessOutcome.Partial) {
            onAccessGranted(outcome)
        }
        val t = OnboardingMachine.onPermissionResult(step, outcome)
        step = t.step
        t.effects.forEach(::apply)
    }

    /** Prior denials, for [app.luma.feature.onboarding.flow.classifyPermissionResult]. */
    fun priorDenials(): Int = store.prefs.value?.denialCount ?: 0

    /**
     * Call from `onResume` with the re-read grant (the person may have changed it in Android
     * settings). Records that access existed, and clears a stale Denied/Blocked outcome.
     */
    fun onAccessObserved(access: MediaAccessLevel) {
        if (access == MediaAccessLevel.None) return
        store.update {
            it.copy(
                everGranted = true,
                lastOutcome =
                    if (
                        it.lastOutcome == AccessOutcome.Denied ||
                            it.lastOutcome == AccessOutcome.Blocked
                    )
                        if (access == MediaAccessLevel.Full) AccessOutcome.Full
                        else AccessOutcome.Partial
                    else it.lastOutcome,
            )
        }
    }

    /** Android won't show the dialog again; the panels go to app settings instead. */
    fun isBlocked(): Boolean = store.prefs.value?.lastOutcome == AccessOutcome.Blocked

    /** What the limited-access card remembers (read once, when the card enters composition). */
    fun limitedCardMemory(): LimitedCardMemory =
        store.prefs.value?.limitedCard ?: LimitedCardMemory()

    /** The limited-access card's Not now (or Keep current selection). */
    fun dismissLimitedCard(todayEpochDay: Long) {
        store.update {
            it.copy(limitedCard = LimitedAccessPolicy.dismissed(it.limitedCard, todayEpochDay))
        }
    }

    private fun apply(effect: OnboardingEffect) {
        when (effect) {
            OnboardingEffect.LaunchPermissionRequest -> launchPermissionRequest()
            OnboardingEffect.MarkCompleted ->
                store.update { it.copy(completed = true, installMarkerPresent = true) }
            OnboardingEffect.ClearRestoredConsents ->
                store.update {
                    it.copy(searchConsent = null, faceConsent = null, completed = false)
                }
        }
    }
}

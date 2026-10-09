package app.luma.feature.onboarding.flow

import androidx.compose.runtime.Immutable
import app.luma.core.model.MediaAccessLevel

/** How this launch relates to earlier ones (first-run.md §12). */
enum class StartupVariant {
    /** Fresh install: Welcome, then access. */
    FirstRun,
    /** Onboarding done before: straight to All, nothing asked. */
    Returning,
    /** Onboarding done, app updated: straight to All, no what's-new. */
    Upgrade,
    /** Auto Backup restored the preferences but not the install marker: "Welcome back". */
    ReinstallRestored,
    /** Onboarding done, access was granted before and is gone now: All shows the revoked panel. */
    Revoked,
}

/**
 * Decides the variant from what survived. Preferences ride Auto Backup; the install marker lives in
 * `noBackupFilesDir`, so "prefs say done, marker missing" means a restored reinstall.
 */
fun startupVariant(
    completed: Boolean,
    installMarkerPresent: Boolean,
    lastVersionCode: Long,
    currentVersionCode: Long,
    everGranted: Boolean,
    access: MediaAccessLevel,
): StartupVariant =
    when {
        !completed -> StartupVariant.FirstRun
        !installMarkerPresent -> StartupVariant.ReinstallRestored
        everGranted && access == MediaAccessLevel.None -> StartupVariant.Revoked
        lastVersionCode in 1 until currentVersionCode -> StartupVariant.Upgrade
        else -> StartupVariant.Returning
    }

/** What the permission request finally meant (first-run.md §5.3). */
enum class AccessOutcome {
    Full,
    /** Android 14+ "Select photos" (only `READ_MEDIA_VISUAL_USER_SELECTED`). */
    Partial,
    /** First "Don't allow": the denied panel; Choose access asks again. */
    Denied,
    /** Android won't ask again: the blocked panel; Open Settings. */
    Blocked,
    /** Our own "Not now" on the explainer: the none panel. */
    NotNow,
}

/**
 * Classifies a permission result. A denial is permanent when the result is denied and the rationale
 * flag is false after at least one prior denial (Android auto-blocks after the second denial;
 * verify on device).
 */
fun classifyPermissionResult(
    level: MediaAccessLevel,
    priorDenials: Int,
    shouldShowRationale: Boolean,
): AccessOutcome =
    when (level) {
        MediaAccessLevel.Full -> AccessOutcome.Full
        MediaAccessLevel.Partial -> AccessOutcome.Partial
        MediaAccessLevel.None ->
            if (priorDenials >= 1 && !shouldShowRationale) AccessOutcome.Blocked
            else AccessOutcome.Denied
    }

/** Visible onboarding step. Everything after [Done] belongs to All (panels, grid, card). */
@Immutable
sealed interface OnboardingStep {
    /** Preferences still loading off the main thread; draw the canvas only. */
    data object Loading : OnboardingStep

    data object Welcome : OnboardingStep

    data object WelcomeBack : OnboardingStep

    /** The access explainer; the wall compacts above it. */
    data object Access : OnboardingStep

    /** The system dialog (or picker) is up. The explainer stays drawn underneath. */
    data object AwaitingSystem : OnboardingStep

    /** Access arrived: the wall stays on top while the grid develops and the hang may run. */
    data class Handoff(val outcome: AccessOutcome) : OnboardingStep

    /** Onboarding is finished; All owns the screen. */
    data class Done(val outcome: AccessOutcome?) : OnboardingStep
}

enum class OnboardingEvent {
    ShowMyPhotos,
    StartFresh,
    ChooseAccess,
    NotNow,
    HandoffFinished,
}

/** Side effects the host performs after a transition. */
enum class OnboardingEffect {
    LaunchPermissionRequest,
    MarkCompleted,
    ClearRestoredConsents,
}

@Immutable
data class Transition(val step: OnboardingStep, val effects: List<OnboardingEffect> = emptyList())

/** Pure reducer for the first-run flow (first-run.md §2). */
object OnboardingMachine {

    fun initial(variant: StartupVariant): OnboardingStep =
        when (variant) {
            StartupVariant.FirstRun -> OnboardingStep.Welcome
            StartupVariant.ReinstallRestored -> OnboardingStep.WelcomeBack
            StartupVariant.Returning,
            StartupVariant.Upgrade,
            StartupVariant.Revoked -> OnboardingStep.Done(null)
        }

    fun reduce(step: OnboardingStep, event: OnboardingEvent): Transition =
        when (step) {
            OnboardingStep.Welcome ->
                when (event) {
                    OnboardingEvent.ShowMyPhotos -> Transition(OnboardingStep.Access)
                    else -> Transition(step)
                }
            OnboardingStep.WelcomeBack ->
                when (event) {
                    OnboardingEvent.ShowMyPhotos -> Transition(OnboardingStep.Access)
                    OnboardingEvent.StartFresh ->
                        Transition(
                            OnboardingStep.Welcome,
                            listOf(OnboardingEffect.ClearRestoredConsents),
                        )
                    else -> Transition(step)
                }
            OnboardingStep.Access ->
                when (event) {
                    OnboardingEvent.ChooseAccess ->
                        Transition(
                            OnboardingStep.AwaitingSystem,
                            listOf(OnboardingEffect.LaunchPermissionRequest),
                        )
                    OnboardingEvent.NotNow ->
                        Transition(
                            OnboardingStep.Done(AccessOutcome.NotNow),
                            listOf(OnboardingEffect.MarkCompleted),
                        )
                    else -> Transition(step)
                }
            is OnboardingStep.Handoff ->
                when (event) {
                    OnboardingEvent.HandoffFinished ->
                        Transition(
                            OnboardingStep.Done(step.outcome),
                            listOf(OnboardingEffect.MarkCompleted),
                        )
                    else -> Transition(step)
                }
            OnboardingStep.Loading,
            OnboardingStep.AwaitingSystem,
            is OnboardingStep.Done -> Transition(step)
        }

    /** The system dialog returned. Granted access hands off to the grid; a denial ends here. */
    fun onPermissionResult(step: OnboardingStep, outcome: AccessOutcome): Transition {
        if (step != OnboardingStep.AwaitingSystem) return Transition(step)
        return when (outcome) {
            AccessOutcome.Full,
            AccessOutcome.Partial -> Transition(OnboardingStep.Handoff(outcome))
            AccessOutcome.Denied,
            AccessOutcome.Blocked,
            AccessOutcome.NotNow ->
                Transition(OnboardingStep.Done(outcome), listOf(OnboardingEffect.MarkCompleted))
        }
    }
}

/** In-app access panels on All (first-run.md §5.4, empty-edge-states.md). */
enum class AccessPanelKind {
    None,
    Denied,
    Blocked,
    Revoked,
    PartialNone,
}

/**
 * Which panel All shows, if any. Precedence follows empty-edge-states.md §6 (revoked first).
 * Returns null when the grid, or All's own library_empty / first_sync states, should show.
 */
fun accessPanelFor(
    access: MediaAccessLevel,
    lastOutcome: AccessOutcome?,
    everGranted: Boolean,
    partialSelectionCount: Int,
): AccessPanelKind? =
    when (access) {
        MediaAccessLevel.None ->
            when {
                everGranted -> AccessPanelKind.Revoked
                lastOutcome == AccessOutcome.Blocked -> AccessPanelKind.Blocked
                lastOutcome == AccessOutcome.Denied -> AccessPanelKind.Denied
                else -> AccessPanelKind.None
            }
        MediaAccessLevel.Partial ->
            if (partialSelectionCount == 0) AccessPanelKind.PartialNone else null
        MediaAccessLevel.Full -> null
    }

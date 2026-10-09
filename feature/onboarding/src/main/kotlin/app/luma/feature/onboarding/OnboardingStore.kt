package app.luma.feature.onboarding

import androidx.compose.runtime.Immutable
import app.luma.feature.onboarding.flow.AccessOutcome
import app.luma.feature.onboarding.limited.LimitedCardMemory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Everything onboarding persists. Preferences ride Auto Backup (so a reinstall can say "Welcome
 * back"); the install marker must live in `noBackupFilesDir`. No identifiers anywhere.
 */
@Immutable
data class OnboardingPrefs(
    val completed: Boolean = false,
    val installMarkerPresent: Boolean = false,
    val lastVersionCode: Long = 0,
    val everGranted: Boolean = false,
    val denialCount: Int = 0,
    val lastOutcome: AccessOutcome? = null,
    val limitedCard: LimitedCardMemory = LimitedCardMemory(),
    val aiInviteShown: Boolean = false,
    val searchConsent: Boolean? = null,
    val faceConsent: Boolean? = null,
    /** The "Search is ready" pill was delivered once (first-run.md §9.3). */
    val readyDelivered: Boolean = false,
    /** The "Your photos are ready to search" pill was delivered once (§9.5). */
    val doneDelivered: Boolean = false,
)

/**
 * Storage seam. The real implementation (preferences on IO, marker file in noBackupFilesDir) is
 * wired in :app or :core:preferences later; reads and writes never happen on the main thread.
 */
interface OnboardingStore {
    /** Null until loaded off the main thread. */
    val prefs: StateFlow<OnboardingPrefs?>

    fun update(transform: (OnboardingPrefs) -> OnboardingPrefs)
}

/** In-memory store for previews, tests and the debug build until the real one is wired. */
class InMemoryOnboardingStore(initial: OnboardingPrefs? = OnboardingPrefs()) : OnboardingStore {
    private val state = MutableStateFlow(initial)
    override val prefs: StateFlow<OnboardingPrefs?> = state

    override fun update(transform: (OnboardingPrefs) -> OnboardingPrefs) {
        state.update { transform(it ?: OnboardingPrefs()) }
    }
}

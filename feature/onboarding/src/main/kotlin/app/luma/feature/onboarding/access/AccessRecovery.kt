package app.luma.feature.onboarding.access

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import app.luma.core.model.MediaAccessLevel
import app.luma.feature.onboarding.OnboardingController
import app.luma.feature.onboarding.flow.AccessOutcome
import app.luma.feature.onboarding.limited.CardOutcome
import app.luma.feature.onboarding.limited.LimitedAccessPolicy
import java.time.LocalDate

/** The access level a permission outcome left the app with. */
fun AccessOutcome.level(): MediaAccessLevel =
    when (this) {
        AccessOutcome.Full -> MediaAccessLevel.Full
        AccessOutcome.Partial -> MediaAccessLevel.Partial
        AccessOutcome.Denied,
        AccessOutcome.Blocked,
        AccessOutcome.NotNow -> MediaAccessLevel.None
    }

/**
 * Re-asking for access after first run, from All: the access panels (first-run.md 5.4), the
 * limited-access card's Allow all photos (7) and the partial-none panel. One system launcher for
 * all of them. Create with [rememberAccessRecovery].
 *
 * Everything here is an event handler; nothing is read in composition.
 */
@Stable
class AccessRecovery
internal constructor(
    private val launchRequest: () -> Unit,
    private val openSettings: () -> Unit,
    private val isBlocked: () -> Boolean,
    private val clock: () -> Long,
) {
    internal var startedAtMs = 0L
    internal var fromCard = false

    /**
     * None, Denied and Revoked panels (and "Allow all photos" on the partial-none panel). Falls
     * back to app settings when Android won't ask again.
     */
    fun chooseAccess() {
        if (isBlocked()) {
            openSettings()
            return
        }
        start(fromCard = false)
    }

    /** The limited-access card's Allow all photos. A result with no dialog opens settings. */
    fun allowAllPhotos() {
        if (isBlocked()) {
            openSettings()
            return
        }
        start(fromCard = true)
    }

    /** The partial-none panel's Pick photos: Android shows the same photo picker again. */
    fun pickPhotos() = start(fromCard = false)

    /** The Blocked panel's Open Settings, and the card's fallback. */
    fun openAppSettings() = openSettings()

    private fun start(fromCard: Boolean) {
        this.fromCard = fromCard
        startedAtMs = clock()
        launchRequest()
    }
}

/**
 * Remembers an [AccessRecovery].
 *
 * @param onResult called on the main thread after every re-request: [CardOutcome] is meaningful for
 *   the card (Keep counts as a dismissal and is recorded here); [level] is what to feed the
 *   catalog's access state. Refresh the grant and kick the incremental sync from here; on Full the
 *   library fills in place under the same scroll position.
 */
@Composable
fun rememberAccessRecovery(
    controller: OnboardingController,
    onResult: (outcome: CardOutcome, level: MediaAccessLevel) -> Unit,
): AccessRecovery {
    val context = LocalContext.current
    val currentOnResult = rememberUpdatedState(onResult)
    val recovery = remember {
        AccessRecoveryHolder()
    }
    val request =
        rememberMediaAccessRequest(
            priorDenials = controller::priorDenials,
            onResult = { outcome ->
                controller.onPermissionResult(outcome)
                val level = outcome.level()
                val state = recovery.value
                val elapsed = SystemClock.elapsedRealtime() - (state?.startedAtMs ?: 0L)
                val card = LimitedAccessPolicy.allowAllOutcome(level, elapsed)
                if (state?.fromCard == true) {
                    when (card) {
                        CardOutcome.NoDialog -> openAppSettings(context)
                        CardOutcome.Keep ->
                            controller.dismissLimitedCard(LocalDate.now().toEpochDay())
                        CardOutcome.Full,
                        CardOutcome.Revoked -> Unit
                    }
                }
                currentOnResult.value(card, level)
            },
        )
    return remember(request, controller) {
        AccessRecovery(
                launchRequest = request::launch,
                openSettings = { openAppSettings(context) },
                isBlocked = controller::isBlocked,
                clock = SystemClock::elapsedRealtime,
            )
            .also { recovery.value = it }
    }
}

/** Lets the result callback (created first) see the [AccessRecovery] built after it. */
private class AccessRecoveryHolder {
    var value: AccessRecovery? = null
}

/**
 * The access panel for [kind] on All, wired to [recovery]. feature/all places it where its empty
 * state goes (above the grid, below the header) when `accessPanelFor` returns a kind.
 */
@Composable
fun AccessPanelHost(
    kind: app.luma.feature.onboarding.flow.AccessPanelKind,
    recovery: AccessRecovery,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
) {
    AccessRecoveryPanel(
        kind = kind,
        onChooseAccess = recovery::chooseAccess,
        onOpenSettings = recovery::openAppSettings,
        onPickPhotos = recovery::pickPhotos,
        modifier = modifier,
    )
}

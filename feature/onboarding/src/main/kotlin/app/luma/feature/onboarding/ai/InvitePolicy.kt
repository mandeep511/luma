package app.luma.feature.onboarding.ai

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.delay

/** What to do with the AI invitation right now (first-run.md §8.1). */
enum class InviteDecision {
    /** Show the callout now. */
    Show,

    /** Not yet: too early, or the person is busy. Check again on the next idle window. */
    Wait,

    /** The 60 s window has passed: don't show it again this session. */
    GiveUp,

    /** Already shown (or answered) on this install, or AI is already on. Never show. */
    Never,
}

/** Live signals the policy reads. Times are on one monotonic clock (ms). */
@Immutable
data class InviteSignals(
    /** When the first grid's viewport finished loading, or null if it hasn't yet. */
    val viewportCompletedAtMs: Long?,
    /** Last touch down or up anywhere on screen, or null if none yet. */
    val lastTouchAtMs: Long?,
    val scrolling: Boolean,
    val sheetOpen: Boolean,
    val visiblePhotos: Int,
)

object InvitePolicy {
    /** Delay after the viewport completes. */
    const val DELAY_MS = 2_400L

    /** Required quiet time since the last touch. */
    const val IDLE_MS = 1_200L

    /** How long after the first eligible moment we keep waiting for an idle window. */
    const val WINDOW_MS = 60_000L

    /** Poll interval for [awaitInviteDecision] while waiting for an idle window. */
    const val POLL_MS = 200L
}

/**
 * The invitation timing policy (first-run.md §8.1). Pure.
 *
 * Shown once per install, [InvitePolicy.DELAY_MS] after the viewport completes, and only if there
 * has been no touch in the last [InvitePolicy.IDLE_MS], no scroll is in progress, no sheet is open
 * and at least one photo is visible. Otherwise it waits for the next idle window, up to
 * [InvitePolicy.WINDOW_MS] after the delay, then gives up for the session.
 *
 * @param shownOnThisInstall the callout was already shown (or AI is already on). Persist this.
 * @param gaveUpThisSession a previous call returned [InviteDecision.GiveUp] this session.
 */
fun inviteDecision(
    nowMs: Long,
    signals: InviteSignals,
    shownOnThisInstall: Boolean,
    gaveUpThisSession: Boolean = false,
): InviteDecision {
    if (shownOnThisInstall) return InviteDecision.Never
    if (gaveUpThisSession) return InviteDecision.GiveUp
    val completed = signals.viewportCompletedAtMs ?: return InviteDecision.Wait
    val since = nowMs - completed
    if (since < InvitePolicy.DELAY_MS) return InviteDecision.Wait
    if (since > InvitePolicy.DELAY_MS + InvitePolicy.WINDOW_MS) return InviteDecision.GiveUp
    val touch = signals.lastTouchAtMs
    val idle =
        (touch == null || nowMs - touch >= InvitePolicy.IDLE_MS) &&
            !signals.scrolling &&
            !signals.sheetOpen &&
            signals.visiblePhotos >= 1
    return if (idle) InviteDecision.Show else InviteDecision.Wait
}

/**
 * Suspends until the policy says [InviteDecision.Show], [InviteDecision.GiveUp] or
 * [InviteDecision.Never]. Run it in one `LaunchedEffect` that writes one boolean (first-run.md
 * §16.2). [signals] is read only here, never in composition.
 */
suspend fun awaitInviteDecision(
    now: () -> Long,
    signals: () -> InviteSignals,
    shownOnThisInstall: Boolean,
): InviteDecision {
    while (true) {
        val d = inviteDecision(now(), signals(), shownOnThisInstall)
        if (d != InviteDecision.Wait) return d
        val completed = signals().viewportCompletedAtMs
        val untilDelay = if (completed == null) 0L else completed + InvitePolicy.DELAY_MS - now()
        delay(maxOf(InvitePolicy.POLL_MS, untilDelay))
    }
}

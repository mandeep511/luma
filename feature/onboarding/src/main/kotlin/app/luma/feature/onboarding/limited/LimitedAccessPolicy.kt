package app.luma.feature.onboarding.limited

import androidx.compose.runtime.Immutable
import app.luma.core.model.MediaAccessLevel

/** The two end-of-selection placards (first-run.md §7). */
enum class LimitedCardVariant {
    /** "That's the whole guest list" with Allow all photos / Not now. */
    Invite,
    /** "That's everything you've shared" with Show more photos. */
    Plain,
}

/**
 * What the card remembers between launches. Persisted in preferences; neither field carries an
 * identifier (first-run.md §7).
 */
@Immutable
data class LimitedCardMemory(
    val dismissedAtEpochDay: Long = NEVER_DISMISSED,
    val dismissCount: Int = 0,
) {
    companion object {
        const val NEVER_DISMISSED = Long.MIN_VALUE
    }
}

/** Reappearance rules for the limited-access card. Pure; the composable decides on arrival. */
object LimitedAccessPolicy {
    /** After Not now (or Keep current selection) the card stays away this long. */
    const val SNOOZE_DAYS = 30L

    /** After this many dismissals the plain placard stays for good. */
    const val MAX_DISMISSALS = 3

    /**
     * Which placard to compose when the end of the grid is reached, or null when no placard may
     * show at all: no limited state (Android 13 and earlier, or full access), 0 items chosen (the
     * `access_limited_none` panel owns that), `first_sync`, or a higher-precedence state.
     */
    fun variant(
        memory: LimitedCardMemory,
        todayEpochDay: Long,
        access: MediaAccessLevel,
        selectedCount: Int,
        sdkInt: Int,
        blockedByOtherState: Boolean = false,
    ): LimitedCardVariant? {
        if (access != MediaAccessLevel.Partial) return null
        if (sdkInt < 34 || selectedCount <= 0 || blockedByOtherState) return null
        return when {
            memory.dismissCount >= MAX_DISMISSALS -> LimitedCardVariant.Plain
            memory.dismissedAtEpochDay == LimitedCardMemory.NEVER_DISMISSED ->
                LimitedCardVariant.Invite
            todayEpochDay - memory.dismissedAtEpochDay >= SNOOZE_DAYS -> LimitedCardVariant.Invite
            else -> LimitedCardVariant.Plain
        }
    }

    /** Records one dismissal (Not now, or Keep current selection in the system dialog). */
    fun dismissed(memory: LimitedCardMemory, todayEpochDay: Long): LimitedCardMemory =
        LimitedCardMemory(
            dismissedAtEpochDay = todayEpochDay,
            dismissCount = (memory.dismissCount + 1).coerceAtMost(MAX_DISMISSALS),
        )

    /**
     * What a tap on Allow all photos came back as. A result that returns faster than a dialog can
     * be seen, with nothing changed, means the system suppressed the dialog: open app settings.
     */
    fun allowAllOutcome(after: MediaAccessLevel, elapsedMillis: Long): CardOutcome =
        when (after) {
            MediaAccessLevel.Full -> CardOutcome.Full
            MediaAccessLevel.None -> CardOutcome.Revoked
            MediaAccessLevel.Partial ->
                if (elapsedMillis < NO_DIALOG_THRESHOLD_MS) CardOutcome.NoDialog
                else CardOutcome.Keep
        }

    /** Below this the system can't have shown a dialog [verify on device]. */
    const val NO_DIALOG_THRESHOLD_MS = 250L
}

/** Telemetry-shaped outcome of Allow all photos (`permission.card_outcome`). */
enum class CardOutcome {
    /** All photos granted: the card leaves, the library fills in place. */
    Full,
    /** The selection was kept (or changed): counts as a dismissal. */
    Keep,
    /** No dialog appeared: open Android settings on Photos and videos. */
    NoDialog,
    /** Access was removed entirely; the revoked panel takes over. */
    Revoked,
}

/** Unit for the copy: "photos", "videos", or "items" when the selection mixes both. */
enum class SelectionUnit {
    Photos,
    Videos,
    Items,
}

fun selectionUnit(hasPhotos: Boolean, hasVideos: Boolean): SelectionUnit =
    when {
        hasPhotos && hasVideos -> SelectionUnit.Items
        hasVideos -> SelectionUnit.Videos
        else -> SelectionUnit.Photos
    }

package app.luma.feature.onboarding.limited

import app.luma.core.model.MediaAccessLevel
import app.luma.feature.onboarding.limited.LimitedCardVariant.Invite
import app.luma.feature.onboarding.limited.LimitedCardVariant.Plain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LimitedAccessPolicyTest {

    private fun variant(
        memory: LimitedCardMemory,
        today: Long,
        access: MediaAccessLevel = MediaAccessLevel.Partial,
        selected: Int = 48,
        sdk: Int = 34,
        blocked: Boolean = false,
    ) = LimitedAccessPolicy.variant(memory, today, access, selected, sdk, blocked)

    @Test
    fun firstArrival_invites() {
        assertEquals(Invite, variant(LimitedCardMemory(), today = 20_000))
    }

    @Test
    fun notNow_snoozesThirtyDays_thenReturnsOnce() {
        val day0 = 20_000L
        val once = LimitedAccessPolicy.dismissed(LimitedCardMemory(), day0)
        assertEquals(1, once.dismissCount)
        assertEquals(Plain, variant(once, day0))
        assertEquals(Plain, variant(once, day0 + 29))
        assertEquals(Invite, variant(once, day0 + 30))
        assertEquals(Invite, variant(once, day0 + 400))

        // Dismissing the returned card starts a new 30-day snooze.
        val twice = LimitedAccessPolicy.dismissed(once, day0 + 31)
        assertEquals(2, twice.dismissCount)
        assertEquals(Plain, variant(twice, day0 + 60))
        assertEquals(Invite, variant(twice, day0 + 61))
    }

    @Test
    fun thirdDismissal_retiresTheCardForGood() {
        var m = LimitedCardMemory()
        var day = 20_000L
        repeat(3) {
            assertEquals(Invite, variant(m, day))
            m = LimitedAccessPolicy.dismissed(m, day)
            day += 30
        }
        assertEquals(3, m.dismissCount)
        assertEquals(Plain, variant(m, day + 10_000))
        // The counter never exceeds the cap.
        assertEquals(3, LimitedAccessPolicy.dismissed(m, day).dismissCount)
    }

    @Test
    fun neverShown_outsideAnEligibleLimitedState() {
        val fresh = LimitedCardMemory()
        assertNull(variant(fresh, 1, access = MediaAccessLevel.Full))
        assertNull(variant(fresh, 1, access = MediaAccessLevel.None))
        assertNull(variant(fresh, 1, selected = 0)) // access_limited_none panel owns it
        assertNull(variant(fresh, 1, sdk = 33)) // no limited state before Android 14
        assertNull(variant(fresh, 1, blocked = true)) // first_sync or a higher-precedence state
    }

    @Test
    fun allowAllOutcomes() {
        assertEquals(
            CardOutcome.Full,
            LimitedAccessPolicy.allowAllOutcome(MediaAccessLevel.Full, 900),
        )
        assertEquals(
            CardOutcome.Keep,
            LimitedAccessPolicy.allowAllOutcome(MediaAccessLevel.Partial, 900),
        )
        assertEquals(
            CardOutcome.NoDialog,
            LimitedAccessPolicy.allowAllOutcome(MediaAccessLevel.Partial, 40),
        )
        assertEquals(
            CardOutcome.Revoked,
            LimitedAccessPolicy.allowAllOutcome(MediaAccessLevel.None, 900),
        )
    }

    @Test
    fun units() {
        assertEquals(SelectionUnit.Photos, selectionUnit(hasPhotos = true, hasVideos = false))
        assertEquals(SelectionUnit.Videos, selectionUnit(hasPhotos = false, hasVideos = true))
        assertEquals(SelectionUnit.Items, selectionUnit(hasPhotos = true, hasVideos = true))
    }
}

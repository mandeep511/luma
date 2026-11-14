package app.luma.core.data.memories

import app.luma.core.common.Outcome
import app.luma.core.database.model.KvEntity
import app.luma.core.model.MemoriesState
import app.luma.core.model.MemoryHideMode
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryNotification
import app.luma.core.model.MemorySuppression
import app.luma.core.model.MemorySurface
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import app.luma.core.model.PersonId
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** End-to-end rules of the memories engine on the real Room schema and triggers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemoriesEngineTest {
    private val fixture = MemoriesFixture()

    @After fun tearDown() = fixture.close()

    private fun date(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day)

    // ---- on this day ------------------------------------------------------------------------

    @Test
    fun onThisDayCombinesPreviousYearsIntoOneStory() = runBlocking {
        fixture.photo(date(2024, 11, 14), width = 3000, height = 2000)
        fixture.photo(date(2021, 11, 14), width = 4000, height = 3000)
        fixture.photo(date(2019, 11, 14), width = 2000, height = 1500)

        val feed = fixture.materialize()
        val card = feed.cards.single { it.type == MemoryType.OnThisDay }
        assertEquals("On this day", card.title)
        assertEquals(MemoryWindowKind.SingleDay, card.windowKind)
        assertEquals(3, card.itemCount)
        assertFalse(card.approximateDate)
        assertNull(card.anchorYear)
        assertTrue(card.subtitle!!.contains("2024"))
        assertTrue(card.subtitle!!.contains("2021"))
        assertTrue(card.subtitle!!.contains("2019"))

        val story = fixture.repo.story(card.id)
        assertNotNull(story)
        assertEquals(3, story!!.items.size)
        // Newest year first; within a year, the larger frame first.
        assertEquals(2024, MemoryWindows.dateOf(story.items[0].day).year)
        assertEquals(2021, MemoryWindows.dateOf(story.items[1].day).year)
        assertEquals(2019, MemoryWindows.dateOf(story.items[2].day).year)
    }

    @Test
    fun feb29MatchesOnlyLeapYearsExactly() = runBlocking {
        fixture.now = date(2028, 2, 29).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        fixture.photo(date(2020, 2, 29))
        fixture.photo(date(2024, 2, 29))
        // A Feb 28 next to it must not be folded into the exact anniversary.
        fixture.photo(date(2021, 2, 28))

        val card = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        assertFalse(card.approximateDate)
        assertEquals("On this day", card.title)
        assertEquals(2, card.itemCount)
    }

    @Test
    fun feb29WithoutLeapYearContentFallsBackToALabelledNearbyDay() = runBlocking {
        fixture.now = date(2028, 2, 29).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        fixture.photo(date(2021, 2, 28))
        fixture.photo(date(2023, 3, 1))

        val card = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        assertTrue(card.approximateDate)
        assertEquals(MemoryWindowKind.NearbyDay, card.windowKind)
        assertEquals("Near this day", card.title)
        assertTrue(card.subtitle!!.contains("Around 29 February"))
        assertEquals(2, card.itemCount)
    }

    @Test
    fun sparseLibraryShowsALabelledNearbyWindow() = runBlocking {
        // Only two prior-year days, both one day from 14 November; never claimed as the date.
        fixture.photo(date(2023, 11, 15))
        fixture.photo(date(2022, 11, 13))
        // Far away: must not join the nearby window.
        fixture.photo(date(2021, 6, 1))

        val card = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        assertTrue(card.approximateDate)
        assertEquals("Near this day", card.title)
        assertTrue(card.subtitle!!.contains("2023"))
        assertTrue(card.subtitle!!.contains("2022"))
        assertFalse(card.subtitle!!.contains("2021"))
        assertEquals(2, card.itemCount)
    }

    @Test
    fun anniversaryIsAbsentWhenNothingIsNear() = runBlocking {
        fixture.photo(date(2021, 6, 1))
        val feed = fixture.materialize()
        assertNull(feed.cards.firstOrNull { it.type == MemoryType.OnThisDay })
    }

    // ---- recaps -----------------------------------------------------------------------------

    @Test
    fun recapsAreDistinctFromTheAnniversary() = runBlocking {
        fixture.photo(date(2026, 11, 13))
        fixture.photo(date(2026, 11, 11))
        fixture.photo(date(2026, 11, 8))
        fixture.photo(date(2024, 11, 14))

        val feed = fixture.materialize()
        val week = feed.cards.single { it.type == MemoryType.RecentWeek }
        val month = feed.cards.single { it.type == MemoryType.RecentMonth }
        val anniversary = feed.cards.single { it.type == MemoryType.OnThisDay }
        assertEquals(MemoryWindowKind.Week, week.windowKind)
        assertEquals(MemoryWindowKind.Month, month.windowKind)
        assertEquals(MemoryWindowKind.SingleDay, anniversary.windowKind)
        assertEquals("This week", week.title)
        assertTrue(month.title.contains("so far"))
        assertFalse(anniversary.title == week.title)
        assertEquals(3, week.itemCount)
    }

    @Test
    fun recapNeedsACoherentMinimum() = runBlocking {
        fixture.photo(date(2026, 11, 13))
        val feed = fixture.materialize()
        assertNull(feed.cards.firstOrNull { it.type == MemoryType.RecentWeek })
    }

    // ---- suppression ------------------------------------------------------------------------

    @Test
    fun hiddenDateRangesComposeAndNeverTouchOriginals() = runBlocking {
        val media = fixture.photo(date(2024, 11, 14))
        val day = date(2024, 11, 14).toEpochDay().toInt()
        assertEquals(1, fixture.materialize().cards.count { it.type == MemoryType.OnThisDay })

        val first = (fixture.repo.hideDateRange(day, day) as Outcome.Success).value
        val second = (fixture.repo.hideDateRange(day, day) as Outcome.Success).value
        assertEquals(2, fixture.db.memoriesDao().hiddenRefCount(media))
        assertNull(fixture.materialize().cards.firstOrNull { it.type == MemoryType.OnThisDay })
        // The photo is still present and visible outside memories.
        assertEquals(1, fixture.db.mediaDao().byId(media)!!.accessible)

        assertTrue(fixture.repo.unhideDateRange(first) is Outcome.Success)
        assertEquals(1, fixture.db.memoriesDao().hiddenRefCount(media))
        assertNull(fixture.materialize().cards.firstOrNull { it.type == MemoryType.OnThisDay })

        assertTrue(fixture.repo.unhideDateRange(second) is Outcome.Success)
        assertEquals(0, fixture.db.memoriesDao().hiddenRefCount(media))
        assertEquals(1, fixture.materialize().cards.count { it.type == MemoryType.OnThisDay })
    }

    @Test
    fun disablingATypeHidesItWithoutChangingVisibility() = runBlocking {
        val media = fixture.photo(date(2024, 11, 14))
        assertEquals(1, fixture.materialize().cards.count { it.type == MemoryType.OnThisDay })

        assertTrue(fixture.repo.setTypeEnabled(MemoryType.OnThisDay, false) is Outcome.Success)
        val feed = fixture.materialize()
        assertNull(feed.cards.firstOrNull { it.type == MemoryType.OnThisDay })
        assertEquals(1, fixture.db.mediaDao().byId(media)!!.accessible)

        assertTrue(fixture.repo.setTypeEnabled(MemoryType.OnThisDay, true) is Outcome.Success)
        assertEquals(1, fixture.materialize().cards.count { it.type == MemoryType.OnThisDay })
    }

    @Test
    fun allTypesDisabledIsAnExplicitStateNotEmpty() = runBlocking {
        fixture.photo(date(2024, 11, 14))
        for (type in MemoryType.entries) {
            fixture.repo.setTypeEnabled(type, false)
        }
        assertEquals(MemoriesState.Disabled, fixture.materialize().state)
    }

    @Test
    fun countsAndSubtitlesAreRecomputedAfterPolicy() = runBlocking {
        fixture.photo(date(2024, 11, 14), width = 3000, height = 2000)
        fixture.photo(date(2023, 11, 14), width = 3000, height = 2000)
        fixture.photo(date(2022, 11, 14), width = 3000, height = 2000)
        val card = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        assertEquals(3, card.itemCount)

        val hiddenDay = date(2023, 11, 14).toEpochDay().toInt()
        assertTrue(fixture.repo.hideDateRange(hiddenDay, hiddenDay) is Outcome.Success)
        val updated = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        assertEquals(2, updated.itemCount)
        assertTrue(updated.subtitle!!.contains("2 items"))
        assertFalse(updated.subtitle!!.contains("2023"))
    }

    // ---- covers -----------------------------------------------------------------------------

    @Test
    fun coverOverrideFallsBackWhenItsPhotoLeavesScope() = runBlocking {
        val small = fixture.photo(date(2024, 11, 14), width = 1000, height = 1000)
        val medium = fixture.photo(date(2024, 11, 14), width = 2000, height = 2000)
        val large = fixture.photo(date(2024, 11, 14), width = 3000, height = 3000)
        val card = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        assertEquals(large, card.coverMediaId!!.value)

        assertTrue(
            fixture.repo.setCover(card.id, app.luma.core.model.MediaId(medium)) is Outcome.Success
        )
        assertEquals(medium, fixture.repo.story(card.id)!!.card.coverMediaId!!.value)

        // Scope is reduced, not deleted. The override is no longer a member: fall back.
        fixture.db.mediaDao().markInaccessible(listOf(medium))
        val after = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        assertEquals(2, after.itemCount)
        assertNotNull(after.coverMediaId)
        assertTrue(after.coverMediaId!!.value == large || after.coverMediaId!!.value == small)
        assertEquals(1, fixture.db.mediaDao().byId(small)!!.accessible)
    }

    @Test
    fun clearingATitleRestoresTheGeneratedOneWithoutDroppingTheStory() = runBlocking {
        fixture.photo(date(2024, 11, 14))
        val card = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        assertTrue(fixture.repo.setTitle(card.id, "A day out") is Outcome.Success)
        assertEquals("A day out", fixture.repo.story(card.id)!!.card.title)

        // Seen once: a later clearance must not trigger selection cooldown and hide the card.
        assertTrue(fixture.repo.recordImpression(card.id) is Outcome.Success)
        assertTrue(fixture.repo.setTitle(card.id, null) is Outcome.Success)
        val restored = fixture.repo.story(card.id)!!
        assertEquals("On this day", restored.card.title)
        assertEquals(MemoryTitleSource.Date, restored.card.titleSource)
        assertNotNull(fixture.repo.observeFeed().first().cards.firstOrNull { it.id == card.id })
    }

    @Test
    fun removingAnItemIsDerivedStateAndReversible() = runBlocking {
        val media = fixture.photo(date(2024, 11, 14))
        val card = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        val token =
            (fixture.repo.removeItem(card.id, app.luma.core.model.MediaId(media))
                    as Outcome.Success)
                .value
        assertNull(fixture.repo.story(card.id))
        val original = fixture.db.mediaDao().byId(media)!!
        assertEquals(1, original.accessible)
        assertEquals(0, original.hidden)
        assertEquals(
            ItemRoles.EXCLUDED,
            fixture.db.memoriesDao().itemEntities(card.id.value).single().role,
        )

        assertTrue(fixture.repo.undo(token) is Outcome.Success)
        assertEquals(1, fixture.repo.story(card.id)!!.items.size)
    }

    // ---- read state -------------------------------------------------------------------------

    @Test
    fun rankResumeSurvivesInsertAndDelete() = runBlocking {
        val older = fixture.photo(date(2022, 11, 14))
        val middle = fixture.photo(date(2023, 11, 14))
        val newer = fixture.photo(date(2024, 11, 14))
        val firstCard = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        val firstStory = fixture.repo.story(firstCard.id)!!
        assertEquals(listOf(0L, 1_000L, 2_000L), firstStory.items.map { it.rank })
        assertEquals(listOf(newer, middle, older), firstStory.items.map { it.mediaId.value })

        val firstSeen = fixture.repo.markSeen(firstCard.id, app.luma.core.model.MediaId(newer))
        assertTrue("first markSeen: $firstSeen", firstSeen is Outcome.Success)
        val secondSeen = fixture.repo.markSeen(firstCard.id, app.luma.core.model.MediaId(middle))
        assertTrue("second markSeen: $secondSeen", secondSeen is Outcome.Success)
        val seen = fixture.repo.story(firstCard.id)!!
        assertEquals(2, seen.card.seenCount)
        assertEquals(2_000L, seen.card.resumeRank)
        assertEquals(older, seen.card.resumeMediaId!!.value)

        // Insert a newly discovered older year: existing ranks must not move.
        val discovered = fixture.photo(date(2021, 11, 14))
        fixture.touchCatalog()
        fixture.materialize()
        val withInsert = fixture.repo.story(firstCard.id)!!
        assertEquals(3_000L, withInsert.items.single { it.mediaId.value == discovered }.rank)
        assertEquals(listOf(0L, 1_000L, 2_000L, 3_000L), withInsert.items.map { it.rank })
        assertEquals(2_000L, withInsert.card.resumeRank)
        assertEquals(older, withInsert.card.resumeMediaId!!.value)

        // Delete an item above the resume point: survivors keep their ranks.
        fixture.db.mediaDao().markInaccessible(listOf(newer))
        fixture.touchCatalog()
        fixture.materialize()
        val withDelete = fixture.repo.story(firstCard.id)!!
        assertEquals(listOf(1_000L, 2_000L, 3_000L), withDelete.items.map { it.rank })
        assertEquals(2_000L, withDelete.card.resumeRank)
        assertEquals(older, withDelete.card.resumeMediaId!!.value)
        assertEquals(1, withDelete.card.seenCount)
    }

    @Test
    fun dismissingAndRestoringAStory() = runBlocking {
        fixture.photo(date(2024, 11, 14))
        val card = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }
        val dismissed = fixture.repo.dismiss(card.id)
        assertTrue("dismiss: $dismissed", dismissed is Outcome.Success)
        assertNull(fixture.repo.observeFeed().first().cards.firstOrNull { it.id == card.id })
        val restored = fixture.repo.restore(card.id)
        assertTrue("restore: $restored", restored is Outcome.Success)
        assertNotNull(fixture.repo.observeFeed().first().cards.firstOrNull { it.id == card.id })
    }

    // ---- people -----------------------------------------------------------------------------

    @Test
    fun personStoryNeedsConsentAndDisappearsWhenBlocked() = runBlocking {
        val first = fixture.photo(date(2020, 5, 1))
        val second = fixture.photo(date(2021, 5, 1))
        val third = fixture.photo(date(2022, 5, 1))
        val person = fixture.person("Ada", listOf(first, second, third))

        // No consent: no person story.
        assertNull(
            fixture.materialize().cards.firstOrNull { it.type == MemoryType.PersonOverYears }
        )

        fixture.grantPeopleConsent()
        fixture.touchCatalog()
        val card = fixture.materialize().cards.single { it.type == MemoryType.PersonOverYears }
        assertEquals("Ada", card.title)
        assertEquals(listOf(PersonId(person)), card.subjects)
        assertTrue(card.subtitle!!.contains("2020–2022"))
        assertEquals(3, card.itemCount)

        assertTrue(
            fixture.repo.setPersonBlocked(PersonId(person), MemoryHideMode.Block) is Outcome.Success
        )
        assertNull(
            fixture.materialize().cards.firstOrNull { it.type == MemoryType.PersonOverYears }
        )

        assertTrue(fixture.repo.setPersonBlocked(PersonId(person), null) is Outcome.Success)
        assertEquals(
            1,
            fixture.materialize().cards.count { it.type == MemoryType.PersonOverYears },
        )
    }

    @Test
    fun showLessKeepsTheStoryButLowersItsRanking() = runBlocking {
        val first = fixture.photo(date(2020, 5, 1))
        val second = fixture.photo(date(2021, 5, 1))
        val third = fixture.photo(date(2022, 5, 1))
        val person = fixture.person("Ada", listOf(first, second, third))

        fixture.grantPeopleConsent()
        fixture.touchCatalog()
        val before = fixture.materialize().cards.single { it.type == MemoryType.PersonOverYears }
        assertTrue(
            fixture.repo.setPersonBlocked(PersonId(person), MemoryHideMode.ShowLess)
                is Outcome.Success
        )
        fixture.touchCatalog()
        val after =
            fixture.materialize().cards.singleOrNull { it.type == MemoryType.PersonOverYears }
        assertNotNull(after)
        assertEquals(before.itemCount, after!!.itemCount)
        assertTrue(after.ranking < before.ranking)
    }

    // ---- notification / deep link -----------------------------------------------------------

    @Test
    fun notificationResolvesAndCanBecomeSuppressed() = runBlocking {
        val media = fixture.photo(date(2024, 11, 14))
        val day = date(2024, 11, 14).toEpochDay().toInt()
        val card = fixture.materialize().cards.single { it.type == MemoryType.OnThisDay }

        val ready = fixture.repo.resolveNotification(card.id)
        assertTrue(ready is MemoryNotification.Ready)
        ready as MemoryNotification.Ready
        assertEquals("A memory from 2024", ready.neutralTitle)
        assertEquals(1, ready.items.size)

        assertTrue(fixture.repo.hideDateRange(day, day) is Outcome.Success)
        val hidden = fixture.repo.resolveNotification(card.id)
        assertTrue(hidden is MemoryNotification.Suppressed)
        assertEquals(MemorySuppression.DateHidden, (hidden as MemoryNotification.Suppressed).reason)

        assertTrue(
            fixture.repo.resolveNotification(MemoryId("missing")) is MemoryNotification.NotFound
        )
        assertNotNull(fixture.db.mediaDao().byId(media))
    }

    // ---- exposure and stale cache -----------------------------------------------------------

    @Test
    fun renderedCardsSurviveTheImpressionsTheyRecord() = runBlocking {
        fixture.photo(date(2024, 11, 14))
        fixture.photo(date(2026, 11, 12))
        fixture.photo(date(2026, 11, 13))
        fixture.photo(date(2026, 11, 14))
        val first = fixture.materialize()
        assertTrue("expected several stories, got ${first.cards}", first.cards.size >= 3)
        for (card in first.cards) {
            assertTrue(fixture.repo.recordImpression(card.id) is Outcome.Success)
        }

        // The old code cleared the checkpoint here, then the cooldowns emptied the feed. Force the
        // same re-selection and assert the current surface survives its own impressions.
        fixture.db.searchDao().putKv(KvEntity("memories.checkpoint", "0:0"))
        val second = fixture.materialize()
        assertEquals(MemoriesState.Ready, second.state)
        assertEquals(first.cards.map { it.id }, second.cards.map { it.id })
    }

    @Test
    fun previousDayImpressionCoolsARecapAndOnThisDayStillShows() = runBlocking {
        fixture.photo(date(2024, 11, 14))
        fixture.photo(date(2026, 11, 12))
        fixture.photo(date(2026, 11, 13))
        fixture.photo(date(2026, 11, 14))
        val first = fixture.materialize()
        val week = first.cards.single { it.type == MemoryType.RecentWeek }
        for (card in first.cards) fixture.repo.recordImpression(card.id)

        fixture.now = date(2026, 11, 15).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        fixture.db.searchDao().putKv(KvEntity("memories.checkpoint", "0:0"))
        val second = fixture.materialize()
        assertEquals(MemoriesState.Ready, second.state)
        assertNull(second.cards.firstOrNull { it.id == week.id })
        // OnThisDay is date-driven; yesterday's impression must not bury today's anniversary.
        assertNotNull(second.cards.firstOrNull { it.type == MemoryType.OnThisDay })
    }

    @Test
    fun staleEmptySelectionCacheIsRebuiltInsteadOfReproduced() = runBlocking {
        fixture.photo(date(2024, 11, 14))
        fixture.materialize()
        val dao = fixture.db.memoriesDao()
        val home = MemorySurface.Home.storageId()
        val cached = dao.selection(home)!!
        dao.putSelection(cached.copy(storyIds = "", state = MemoriesState.Empty.storageId()))

        val rebuilt = fixture.materialize()
        assertEquals(MemoriesState.Ready, rebuilt.state)
        assertTrue(rebuilt.cards.isNotEmpty())
        assertTrue(dao.selection(home)!!.storyIds.isNotEmpty())
    }

    // ---- checkpoint and determinism ---------------------------------------------------------

    @Test
    fun unchangedCatalogReusesThePersistedSelection() = runBlocking {
        fixture.photo(date(2024, 11, 14))
        val first = fixture.materialize()
        val generated = first.generatedAtMillis
        fixture.now += 5_000
        val second = fixture.materialize()
        assertEquals(generated, second.generatedAtMillis)
        assertEquals(first.cards.map { it.id }, second.cards.map { it.id })

        fixture.photo(date(2023, 11, 14))
        val third = fixture.materialize()
        assertTrue(third.generatedAtMillis > generated)
        assertEquals(1, third.cards.count { it.type == MemoryType.OnThisDay })
    }

    @Test
    fun sameSnapshotProducesTheSameOrder() = runBlocking {
        fixture.photo(date(2024, 11, 14))
        fixture.photo(date(2023, 11, 14))
        fixture.photo(date(2026, 11, 13))
        fixture.photo(date(2026, 11, 11))
        fixture.photo(date(2026, 11, 8))
        val first = fixture.materialize().cards.map { it.id.value }

        fixture.db.searchDao().putKv(KvEntity("memories.checkpoint", "0"))
        val second = fixture.materialize().cards.map { it.id.value }
        assertEquals(first, second)
    }

    @Test
    fun dumpExplainsEveryDecisionWithoutPersonalText() = runBlocking {
        fixture.photo(date(2024, 11, 14))
        fixture.photo(date(2023, 11, 14))
        fixture.materialize()
        val dump = fixture.repo.dump()
        assertEquals(MemoriesState.Ready, dump.state)
        assertTrue(dump.feed.isNotEmpty())
        assertTrue(dump.stories.any { it.reasons.contains("in-feed") })
        assertTrue(dump.policy.hiddenRanges.isEmpty())
        assertTrue(dump.buckets.isNotEmpty())
        val text = dump.render()
        assertTrue(text.contains("on_this_day:"))
        assertFalse(text.contains("photo-"))
    }

    // ---- flashback bucket index -------------------------------------------------------------

    @Test
    fun bucketsTrackEligibilityByKindAndStayConsistentOnDelete() = runBlocking {
        val day = date(2024, 11, 14).toEpochDay().toInt()
        val photo = fixture.photo(date(2024, 11, 14))
        val dao = fixture.db.memoriesDao()
        assertEquals(1, dao.bucketCounts(1, listOf(day)).single().count)
        assertEquals(0, dao.bucketCounts(3, listOf(day)).size)

        fixture.db
            .libraryDao()
            .insertFavorites(
                listOf(app.luma.core.database.model.FavoriteEntity(photo, fixture.now))
            )
        assertEquals(1, dao.bucketCounts(3, listOf(day)).single().count)

        // A hidden/out-of-scope photo leaves every bucket, including the favorite one.
        fixture.db.mediaDao().markInaccessible(listOf(photo))
        assertEquals(0, dao.bucketCounts(1, listOf(day)).size)
        assertEquals(0, dao.bucketCounts(3, listOf(day)).size)

        // Deleting the row must not leave a dangling favorite bucket.
        fixture.db.mediaDao().deleteByIds(listOf(photo))
        assertEquals(0, dao.bucketCounts(1, listOf(day)).size)
        assertEquals(0, dao.bucketCounts(2, listOf(day)).size)
        assertEquals(0, dao.bucketCounts(3, listOf(day)).size)
    }
}

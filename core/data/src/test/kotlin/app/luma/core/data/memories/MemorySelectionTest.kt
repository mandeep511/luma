package app.luma.core.data.memories

import app.luma.core.model.MemoriesPolicy
import app.luma.core.model.MemoryCoverMode
import app.luma.core.model.MemoryDetail
import app.luma.core.model.MemoryGeo
import app.luma.core.model.MemoryHideMode
import app.luma.core.model.MemoryPersonBlock
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import app.luma.core.model.PersonId
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure selection rules: one per day, caps, cooldowns, balance and determinism. */
class MemorySelectionTest {
    private val today = LocalDate.of(2026, 11, 14)
    private val todayDay = today.toEpochDay().toInt()
    private val now = today.atTime(12, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()

    @Test
    fun oneMemoryPerDayKeepsTheHighestAndLogsTheLoser() {
        val low = candidate("a", MemoryType.OnThisDay, todayDay, ranking = 1_000)
        val high = candidate("b", MemoryType.OnThisDay, todayDay, ranking = 1_200)
        val result =
            MemorySelection.select(
                listOf(low, high),
                MemoriesPolicy.Empty,
                Exposure(),
                now,
                todayDay,
            )
        assertEquals(listOf("b"), result.selected.map { it.candidate.id })
        assertEquals(MemoryReason.OnePerDay, result.rejected.single().reason)
        assertEquals("a", result.rejected.single().candidate.id)
    }

    @Test
    fun selectionIsDeterministicAndIndependentOfInputOrder() {
        val all =
            listOf(
                candidate(
                    "c",
                    MemoryType.RecentWeek,
                    todayDay - 2,
                    ranking = 500,
                    media = listOf(10, 11, 12),
                ),
                candidate("a", MemoryType.OnThisDay, todayDay, ranking = 1_000),
                candidate(
                    "b",
                    MemoryType.RecentMonth,
                    todayDay - 13,
                    ranking = 400,
                    media = listOf(20, 21, 22),
                ),
            )
        val first = MemorySelection.select(all, MemoriesPolicy.Empty, Exposure(), now, todayDay)
        val second =
            MemorySelection.select(all.reversed(), MemoriesPolicy.Empty, Exposure(), now, todayDay)
        assertEquals(
            first.selected.map { it.candidate.id },
            second.selected.map { it.candidate.id },
        )
        assertEquals(listOf("a", "c", "b"), first.selected.map { it.candidate.id })
    }

    @Test
    fun disabledTypeIsRejectedBeforeAnythingElse() {
        val policy = MemoriesPolicy(disabledTypes = setOf(MemoryType.OnThisDay))
        val result =
            MemorySelection.select(
                listOf(candidate("a", MemoryType.OnThisDay, todayDay, 1_000)),
                policy,
                Exposure(),
                now,
                todayDay,
            )
        assertTrue(result.selected.isEmpty())
        assertEquals(MemoryReason.TypeDisabled, result.rejected.single().reason)
    }

    @Test
    fun sameDayImpressionsNeverEmptyTheCurrentSurface() {
        // The page records one impression per rendered card. Those cards are still on screen, so a
        // cooldown must not reject them on the same local day.
        val exposure =
            Exposure(
                lastImpressionDayByType =
                    mapOf(
                        MemoryType.OnThisDay to todayDay,
                        MemoryType.RecentWeek to todayDay,
                    )
            )
        val result =
            MemorySelection.select(
                listOf(
                    candidate("d", MemoryType.OnThisDay, todayDay, 1_000),
                    candidate(
                        "w",
                        MemoryType.RecentWeek,
                        todayDay - 3,
                        500,
                        media = listOf(1, 2, 3),
                    ),
                ),
                MemoriesPolicy.Empty,
                exposure,
                now,
                todayDay,
            )
        assertEquals(listOf("d", "w"), result.selected.map { it.candidate.id })
        assertTrue(result.rejected.isEmpty())
    }

    @Test
    fun previousDayImpressionCoolsARecapButNotOnThisDay() {
        val exposure =
            Exposure(
                lastImpressionDayByType =
                    mapOf(
                        MemoryType.OnThisDay to todayDay - 1,
                        MemoryType.RecentWeek to todayDay - 1,
                    )
            )
        val anniversary = candidate("d", MemoryType.OnThisDay, todayDay, 1_000)
        val week = candidate("w", MemoryType.RecentWeek, todayDay - 3, 500, media = listOf(1, 2, 3))
        val result =
            MemorySelection.select(
                listOf(anniversary, week),
                MemoriesPolicy.Empty,
                exposure,
                now,
                todayDay,
            )
        // OnThisDay is driven by the calendar date, so an impression never buries it.
        assertEquals(listOf("d"), result.selected.map { it.candidate.id })
        assertEquals(MemoryReason.Cooldown, result.rejected.single().reason)
        assertEquals("w", result.rejected.single().candidate.id)
    }

    @Test
    fun exposureOnlyEmptySelectionFallsBackWithOnThisDayFirst() {
        val anniversary = candidate("d", MemoryType.OnThisDay, todayDay, 1_000, media = listOf(1))
        val week =
            candidate("w", MemoryType.RecentWeek, todayDay - 3, 2_000, media = listOf(2, 3, 4))
        val exposure =
            Exposure(
                lastImpressionDayByType = mapOf(MemoryType.RecentWeek to todayDay - 1),
                mediaCardCounts = mapOf(1L to 2),
            )
        val result =
            MemorySelection.select(
                listOf(anniversary, week),
                MemoriesPolicy.Empty,
                exposure,
                now,
                todayDay,
            )
        // Both were exposure-rejected (cooldown and media cap); the fallback keeps the feed.
        assertEquals(listOf("d", "w"), result.selected.map { it.candidate.id })
        assertTrue(result.rejected.none { it.reason == MemoryReason.Cooldown })
    }

    @Test
    fun dismissalIsStrongerThanAnImpression() {
        val exposure =
            Exposure(
                lastImpressionDayByType = mapOf(MemoryType.OnThisDay to todayDay - 1),
                dismissedByStory = mapOf("a" to now - TimeUnit.DAYS.toMillis(1)),
            )
        val result =
            MemorySelection.select(
                listOf(candidate("a", MemoryType.OnThisDay, todayDay, 1_000)),
                MemoriesPolicy.Empty,
                exposure,
                now,
                todayDay,
            )
        // A dismissal is never rescued by the exposure fallback.
        assertTrue(result.selected.isEmpty())
        assertEquals(MemoryReason.Dismissed, result.rejected.single().reason)
    }

    @Test
    fun blockedPersonSuppressesOnlyPersonStoriesAndShowLessOnlyLowersRank() {
        val blocked =
            MemoriesPolicy(
                personBlocks = listOf(MemoryPersonBlock(PersonId(7), MemoryHideMode.Block))
            )
        val person =
            candidate(
                "p",
                MemoryType.PersonOverYears,
                todayDay,
                900,
                media = listOf(1, 2, 3),
                subjects = listOf(7),
            )
        assertTrue(
            MemorySelection.select(listOf(person), blocked, Exposure(), now, todayDay)
                .selected
                .isEmpty()
        )

        val showLess =
            MemoriesPolicy(
                personBlocks = listOf(MemoryPersonBlock(PersonId(7), MemoryHideMode.ShowLess))
            )
        val result = MemorySelection.select(listOf(person), showLess, Exposure(), now, todayDay)
        assertEquals(600, result.selected.single().ranking)
    }

    @Test
    fun perPersonCapCountsRecentStoriesNotImpressions() {
        val exposure = Exposure(personStoryCounts = mapOf(7L to 2))
        val result =
            MemorySelection.select(
                listOf(
                    candidate("d", MemoryType.OnThisDay, todayDay, 1_000),
                    candidate(
                        "p",
                        MemoryType.PersonOverYears,
                        todayDay,
                        900,
                        media = listOf(1, 2, 3),
                        subjects = listOf(7),
                    ),
                ),
                MemoriesPolicy.Empty,
                exposure,
                now,
                todayDay,
            )
        assertEquals(listOf("d"), result.selected.map { it.candidate.id })
        assertEquals(MemoryReason.PersonCap, result.rejected.single().reason)
    }

    @Test
    fun mediaAppearingTwiceInAWeekCannotFuelAThreeItemRecap() {
        val exposure = Exposure(mediaCardCounts = mapOf(1L to 2))
        val recap =
            candidate("w", MemoryType.RecentWeek, todayDay - 3, 500, media = listOf(1L, 2L, 3L))
        val withDate =
            MemorySelection.select(
                listOf(
                    candidate("d", MemoryType.OnThisDay, todayDay, 1_000, media = listOf(9L)),
                    recap,
                ),
                MemoriesPolicy.Empty,
                exposure,
                now,
                todayDay,
            )
        assertEquals(listOf("d"), withDate.selected.map { it.candidate.id })
        assertEquals(MemoryReason.MediaCap, withDate.rejected.single().reason)

        // An anniversary only needs one real frame, so the same two surviving frames are enough.
        val anniversary =
            candidate("d", MemoryType.OnThisDay, todayDay, 1_000, media = listOf(1L, 2L, 3L))
        val kept =
            MemorySelection.select(
                listOf(anniversary),
                MemoriesPolicy.Empty,
                exposure,
                now,
                todayDay,
            )
        assertEquals(2, kept.selected.single().candidate.items.size)
    }

    @Test
    fun olderCardEntersTheFirstThreeAndRecentRunsStayShort() {
        val recent =
            (0 until 4).map {
                candidate(
                    "r$it",
                    MemoryType.RecentWeek,
                    todayDay - it,
                    500 - it,
                    media = listOf(it * 10L, it * 10L + 1, it * 10L + 2),
                )
            }
        val old =
            candidate(
                "old",
                MemoryType.OnThisDay,
                todayDay,
                100,
                media = listOf(99L),
                itemDay = LocalDate.of(2019, 11, 14).toEpochDay().toInt(),
            )
        val result =
            MemorySelection.select(recent + old, MemoriesPolicy.Empty, Exposure(), now, todayDay)
        val ids = result.selected.map { it.candidate.id }
        assertTrue(ids.indexOf("old") in 0..2)
        // No three recent cards in a row.
        assertFalse(ids.windowed(3).any { window -> window.all { it != "old" } })
    }

    @Test
    fun personCooldownIsPerPersonNotPerType() {
        val exposure =
            Exposure(
                lastImpressionDayByType = mapOf(MemoryType.PersonOverYears to todayDay - 1),
                lastImpressionDayByStory = mapOf("person:1" to todayDay - 1),
            )
        val seen =
            candidate(
                "person:1",
                MemoryType.PersonOverYears,
                todayDay,
                900,
                media = listOf(1, 2, 3),
                subjects = listOf(1),
            )
        val other =
            candidate(
                "person:2",
                MemoryType.PersonOverYears,
                todayDay,
                900,
                media = listOf(4, 5, 6),
                subjects = listOf(2),
            )
        val result =
            MemorySelection.select(
                listOf(seen, other),
                MemoriesPolicy.Empty,
                exposure,
                now,
                todayDay,
            )
        assertEquals(listOf("person:2"), result.selected.map { it.candidate.id })
        assertEquals(MemoryReason.Cooldown, result.rejected.single().reason)
    }

    @Test
    fun sameRecapWindowIsCappedPerEvent() {
        val first =
            candidate("w1", MemoryType.RecentWeek, todayDay - 3, 500, media = listOf(1, 2, 3))
        val second =
            candidate("w2", MemoryType.RecentWeek, todayDay - 3, 600, media = listOf(4, 5, 6))
        val result =
            MemorySelection.select(
                listOf(first, second),
                MemoriesPolicy.Empty,
                Exposure(),
                now,
                todayDay,
            )
        assertEquals(listOf("w2"), result.selected.map { it.candidate.id })
        assertEquals(MemoryReason.EventCap, result.rejected.single().reason)
    }

    @Test
    fun placeAndThemeCapsArePerStableKey() {
        val place =
            candidate(
                    "trip:x",
                    MemoryType.Trip,
                    todayDay,
                    800,
                    media = listOf(1, 2, 3),
                )
                .copy(detail = MemoryDetail(geo = MemoryGeo("trip:1:geo:10.0/10.0", 10.0, 10.0)))
        val placeResult =
            MemorySelection.select(
                listOf(candidate("d", MemoryType.OnThisDay, todayDay, 1_000), place),
                MemoriesPolicy.Empty,
                Exposure(placeStoryCounts = mapOf("trip:1:geo:10.0/10.0" to 1)),
                now,
                todayDay,
            )
        assertEquals(MemoryReason.PlaceCap, placeResult.rejected.single().reason)

        val theme =
            candidate(
                    "theme:water",
                    MemoryType.Themed,
                    todayDay,
                    600,
                    media = listOf(4, 5, 6, 7),
                )
                .copy(
                    detail =
                        MemoryDetail(
                            theme =
                                app.luma.core.model.MemoryThemeInfo("water", "By the water", 0.8f)
                        )
                )
        val themeResult =
            MemorySelection.select(
                listOf(candidate("d", MemoryType.OnThisDay, todayDay, 1_000), theme),
                MemoriesPolicy.Empty,
                Exposure(themeStoryCounts = mapOf("water" to 1)),
                now,
                todayDay,
            )
        assertEquals(MemoryReason.ThemeCap, themeResult.rejected.single().reason)
    }

    @Test
    fun annualRecapCoolsDownPerYearAndRanksAboveTheFeed() {
        val annual = candidate("annual:2025", MemoryType.AnnualRecap, todayDay, 1_200)
        val selected =
            MemorySelection.select(
                listOf(annual),
                MemoriesPolicy.Empty,
                Exposure(),
                now,
                todayDay,
            )
        assertEquals(1, selected.selected.size)
        assertEquals(1_200, selected.selected.single().ranking)

        // Pair it with an always-available date card so the feed is not empty and the fallback does
        // not legitimately rescue the cooled annual story.
        val anniversary = candidate("d", MemoryType.OnThisDay, todayDay, 1_000)
        val cooled =
            MemorySelection.select(
                listOf(annual, anniversary),
                MemoriesPolicy.Empty,
                Exposure(lastImpressionDayByType = mapOf(MemoryType.AnnualRecap to todayDay - 1)),
                now,
                todayDay,
            )
        assertEquals(listOf("d"), cooled.selected.map { it.candidate.id })
        assertEquals(MemoryReason.Cooldown, cooled.rejected.single().reason)
    }

    @Test
    fun feedIsCappedDeterministically() {
        val many =
            (0 until 20).map {
                candidate(
                    "p$it",
                    MemoryType.RecentWeek,
                    todayDay - it,
                    100 + it,
                    media = listOf(it * 10L, it * 10L + 1, it * 10L + 2),
                )
            }
        val result = MemorySelection.select(many, MemoriesPolicy.Empty, Exposure(), now, todayDay)
        assertEquals(12, result.selected.size)
        assertEquals(
            (19 downTo 8).map { "p$it" },
            result.selected.map { it.candidate.id },
        )
    }

    private fun candidate(
        id: String,
        type: MemoryType,
        day: Int,
        ranking: Int,
        media: List<Long> = listOf(id.hashCode().toLong() and 0xFFFF),
        subjects: List<Long> = emptyList(),
        itemDay: Int = day,
    ): Candidate =
        Candidate(
            id = id,
            type = type,
            windowKind =
                when (type) {
                    MemoryType.RecentWeek -> MemoryWindowKind.Week
                    MemoryType.RecentMonth -> MemoryWindowKind.Month
                    MemoryType.PersonOverYears -> MemoryWindowKind.Years
                    else -> MemoryWindowKind.SingleDay
                },
            windowStartDay = day,
            windowEndDay = day,
            anchorYear = null,
            title = "t",
            titleSource = MemoryTitleSource.Date,
            subtitle = null,
            ranking = ranking,
            approximateDate = false,
            items =
                media.mapIndexed { index, mediaId ->
                    CandidateItem(
                        mediaId = mediaId,
                        uri = "content://test/$mediaId",
                        kind = 0,
                        durationMillis = 0,
                        revision = 1,
                        orientationDegrees = 0,
                        sortTakenMillis =
                            LocalDate.ofEpochDay(itemDay.toLong())
                                .atTime(12, 0)
                                .toInstant(java.time.ZoneOffset.UTC)
                                .toEpochMilli() + index,
                        dayTaken = itemDay,
                        widthPx = 1000,
                        heightPx = 1000,
                        favorite = false,
                    )
                },
            subjects = subjects,
            coverMode = MemoryCoverMode.Whole,
        )
}

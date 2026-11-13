package app.luma.core.data.memories

import app.luma.core.common.Outcome
import app.luma.core.data.api.PerceptualHash
import app.luma.core.model.MemoryHideMode
import app.luma.core.model.MemorySuppression
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.PersonId
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Trips, places, similar shots, annual recap and themes on the real catalog. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemoriesProvidersTest {
    private val fixture = MemoriesFixture()

    @After fun tearDown() = fixture.close()

    private fun date(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day)

    // ---- trips and places -------------------------------------------------------------------

    @Test
    fun tripUsesCoordinatesAndNeverInventsAName() = runBlocking {
        // A usual area (10 days) and a clearly separate multi-day trip.
        for (day in 1..10) {
            val id = fixture.photo(date(2025, 1, day))
            fixture.addMetadata(id, 0.001, 0.001, placeName = "Testville")
        }
        val tripStart = date(2025, 6, 1)
        for ((index, day) in listOf(1, 1, 2, 3).withIndex()) {
            val id = fixture.photo(date(2025, 6, day), timeSeconds = 9 * 3600 + index)
            fixture.addMetadata(id, 10.0, 10.0)
        }

        val feed = fixture.materialize()
        val trip = feed.cards.firstOrNull { it.type == MemoryType.Trip }
        assertNotNull(
            "state=${feed.state} feed=" +
                feed.cards.map { "${it.type.name}:${it.title}:${it.itemCount}" } +
                " dump=" +
                fixture.repo.dump().render(),
            trip,
        )
        requireNotNull(trip)
        assertEquals("Trip", trip.title)
        assertEquals(MemoryTitleSource.Fallback, trip.titleSource)
        assertEquals(4, trip.itemCount)
        assertNotNull(trip.geo)
        assertEquals(10.0, trip.geo!!.latitude, 0.2)
        assertEquals(10.0, trip.geo!!.longitude, 0.2)
        assertNull(trip.geo!!.placeName)
        assertTrue(trip.subtitle!!.contains("4 items"))
        assertEquals(4, trip.totalItemCount)

        val place = feed.cards.single { it.type == MemoryType.Place }
        assertEquals("Testville", place.title)
        assertEquals(MemoryTitleSource.Place, place.titleSource)
        assertEquals(6, place.itemCount)
        assertEquals(10, place.totalItemCount)
        assertNotNull(place.geo)
        assertTrue(place.geo!!.key.startsWith("name:testville"))
    }

    @Test
    fun blockingOrHidingAPlaceDropsTheCardWithoutTouchingPhotos() = runBlocking {
        for (day in 1..10) {
            val id = fixture.photo(date(2025, 1, day))
            fixture.addMetadata(id, 0.001, 0.001, placeName = "Testville")
        }
        for ((index, day) in listOf(1, 1, 2, 3).withIndex()) {
            val id = fixture.photo(date(2025, 6, day), timeSeconds = 9 * 3600 + index)
            fixture.addMetadata(id, 10.0, 10.0)
        }
        val trip = fixture.materialize().cards.single { it.type == MemoryType.Trip }
        val tripKey = trip.geo!!.key

        assertTrue(fixture.repo.setPlaceBlocked(tripKey, true) is Outcome.Success)
        assertNull(fixture.materialize().cards.firstOrNull { it.type == MemoryType.Trip })
        val blockedNotification = fixture.repo.resolveNotification(trip.id)
        assertTrue(blockedNotification is app.luma.core.model.MemoryNotification.Suppressed)
        assertEquals(
            MemorySuppression.PlaceBlocked,
            (blockedNotification as app.luma.core.model.MemoryNotification.Suppressed).reason,
        )
        assertTrue(fixture.repo.setPlaceBlocked(tripKey, false) is Outcome.Success)
        assertEquals(1, fixture.materialize().cards.count { it.type == MemoryType.Trip })

        val start = date(2025, 6, 1).toEpochDay().toInt()
        val end = date(2025, 6, 3).toEpochDay().toInt()
        assertTrue(fixture.repo.hideDateRange(start, end) is Outcome.Success)
        assertNull(fixture.materialize().cards.firstOrNull { it.type == MemoryType.Trip })
        // The originals remain visible in the catalog.
        assertEquals(14, fixture.db.mediaDao().visibleCount())
    }

    // ---- similar shots ----------------------------------------------------------------------

    @Test
    fun similarShotsRequireTightTimeAndVisualAgreement() = runBlocking {
        val day = date(2026, 4, 4)
        val a = fixture.photo(day, timeSeconds = 10 * 3600)
        val b = fixture.photo(day, timeSeconds = 10 * 3600 + 2)
        val c = fixture.photo(day, timeSeconds = 10 * 3600 + 4)
        // Far outside the burst: same hash is not enough.
        val far = fixture.photo(day, timeSeconds = 10 * 3600 + 60)
        val uriA = fixture.db.mediaDao().byId(a)!!.uri
        val uriB = fixture.db.mediaDao().byId(b)!!.uri
        val uriC = fixture.db.mediaDao().byId(c)!!.uri
        val uriFar = fixture.db.mediaDao().byId(far)!!.uri
        fixture.hashes =
            mapOf(
                uriA to PerceptualHash(0x0F0F0F0F0F0F0F0FL, 1f),
                uriB to PerceptualHash(0x0F0F0F0F0F0F0F0FL, 2f),
                uriC to PerceptualHash(0x0F0F0F0F0F0F0F0FL, 3f),
                uriFar to PerceptualHash(0x0F0F0F0F0F0F0F0FL, 9f),
            )

        val card = fixture.materialize().cards.single { it.type == MemoryType.SimilarShots }
        assertEquals(3, card.itemCount)
        assertEquals(c, card.coverMediaId!!.value)
        assertEquals("Similar shots", card.title)
        val story = fixture.repo.story(card.id)!!
        assertTrue(story.items.none { it.mediaId.value == far })
    }

    @Test
    fun storedVectorsCanProveSimilarityWithoutDecoding() = runBlocking {
        val day = date(2026, 4, 4)
        val a = fixture.photo(day, timeSeconds = 10 * 3600)
        val b = fixture.photo(day, timeSeconds = 10 * 3600 + 1)
        fixture.addVector(a, seed = 0x1111L)
        fixture.addVector(b, seed = 0x1111L)
        fixture.hashes = emptyMap()

        val card = fixture.materialize().cards.single { it.type == MemoryType.SimilarShots }
        assertEquals(2, card.itemCount)
    }

    @Test
    fun unstackIsNonDestructiveAndReversible() = runBlocking {
        val day = date(2026, 4, 4)
        val a = fixture.photo(day, timeSeconds = 10 * 3600)
        val b = fixture.photo(day, timeSeconds = 10 * 3600 + 2)
        val uriA = fixture.db.mediaDao().byId(a)!!.uri
        val uriB = fixture.db.mediaDao().byId(b)!!.uri
        fixture.hashes =
            mapOf(
                uriA to PerceptualHash(1L, 1f),
                uriB to PerceptualHash(1L, 2f),
            )
        val card = fixture.materialize().cards.single { it.type == MemoryType.SimilarShots }

        val token = (fixture.repo.unstack(card.id) as Outcome.Success).value
        assertNull(fixture.repo.observeFeed().first().cards.firstOrNull { it.id == card.id })
        fixture.db
            .searchDao()
            .putKv(app.luma.core.database.model.KvEntity("memories.checkpoint", "0:0"))
        assertNull(fixture.materialize().cards.firstOrNull { it.id == card.id })
        assertEquals(1, fixture.db.mediaDao().byId(a)!!.accessible)
        assertEquals(1, fixture.db.mediaDao().byId(b)!!.accessible)

        assertTrue(fixture.repo.undo(token) is Outcome.Success)
        assertNotNull(fixture.repo.observeFeed().first().cards.firstOrNull { it.id == card.id })
    }

    @Test
    fun tripResumeUsesStableRanks() = runBlocking {
        for (day in 1..10) {
            val id = fixture.photo(date(2025, 1, day))
            fixture.addMetadata(id, 0.001, 0.001)
        }
        for ((index, day) in listOf(1, 1, 2, 3).withIndex()) {
            val id = fixture.photo(date(2025, 6, day), timeSeconds = 9 * 3600 + index)
            fixture.addMetadata(id, 10.0, 10.0)
        }
        val card = fixture.materialize().cards.single { it.type == MemoryType.Trip }
        val story = fixture.repo.story(card.id)!!
        assertEquals(listOf(0L, 1_000L, 2_000L, 3_000L), story.items.map { it.rank })
        assertTrue(fixture.repo.markSeen(card.id, story.items.first().mediaId) is Outcome.Success)
        val resumed = fixture.repo.story(card.id)!!
        assertEquals(1, resumed.card.seenCount)
        assertEquals(1_000L, resumed.card.resumeRank)
    }

    // ---- annual recap -----------------------------------------------------------------------

    @Test
    fun annualRecapReportsOnlyCheckableCounts() = runBlocking {
        fixture.now =
            date(2026, 1, 15).atTime(12, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        val first = fixture.photo(date(2025, 3, 1))
        val second = fixture.photo(date(2025, 3, 2))
        val third = fixture.photo(date(2025, 4, 1))
        fixture.addMetadata(first, 15.0, 73.0, placeName = "Goa")
        fixture.addMetadata(second, 15.0, 73.0, placeName = "Goa")
        fixture.addMetadata(third, 48.8, 2.3, placeName = "Paris")
        val person = fixture.person("Ada", listOf(first, second))
        fixture.grantPeopleConsent()
        fixture.setSourceAccess(1) // partial grant: coverage must say so

        val card = fixture.materialize().cards.single { it.type == MemoryType.AnnualRecap }
        assertEquals("2025, in review", card.title)
        val stats = card.stats!!
        assertEquals(
            "peopleRows=" +
                fixture.db
                    .memoriesDao()
                    .yearPeople(
                        date(2025, 1, 1).toEpochDay().toInt(),
                        date(2025, 12, 31).toEpochDay().toInt(),
                        500,
                    ),
            1,
            stats.personCount,
        )
        assertEquals(3, stats.photoCount)
        assertEquals(0, stats.videoCount)
        assertEquals(3, stats.dayCount)
        assertEquals(2, stats.placeCount)
        assertEquals(1, stats.personCount)
        assertTrue(stats.partial)
        assertTrue(stats.coverage.contains("Based on 3 items dated 2025"))
        assertTrue(stats.coverage.contains("not available"))
        assertTrue(card.subtitle!!.contains("3 items · 3 days"))
        assertTrue(card.subtitle!!.contains("2 places"))
        assertTrue(card.subtitle!!.contains("1 person"))
        assertEquals(person, card.subjects.firstOrNull()?.value)

        assertTrue(
            fixture.repo.setPersonBlocked(PersonId(person), MemoryHideMode.Block) is Outcome.Success
        )
        val afterBlock = fixture.materialize().cards.single { it.type == MemoryType.AnnualRecap }
        assertEquals(0, afterBlock.stats!!.personCount)
    }

    @Test
    fun annualRecapIsSeasonalAndHonestWhenThin() = runBlocking {
        fixture.now =
            date(2026, 2, 1).atTime(12, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        fixture.photo(date(2025, 3, 1))
        assertNull(fixture.materialize().cards.firstOrNull { it.type == MemoryType.AnnualRecap })

        fixture.now =
            date(2025, 12, 20).atTime(12, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        fixture.photo(date(2025, 12, 2))
        fixture.photo(date(2025, 12, 3))
        fixture.photo(date(2025, 12, 4))
        val card = fixture.materialize().cards.single { it.type == MemoryType.AnnualRecap }
        assertEquals("2025 so far", card.title)
        assertEquals(4, card.stats!!.photoCount)
    }

    @Test
    fun annualRecapExcludesHiddenDatesAndSourcesWithNoPlacesStayUnknown() = runBlocking {
        fixture.now =
            date(2026, 1, 15).atTime(12, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        fixture.photo(date(2025, 3, 1))
        fixture.photo(date(2025, 3, 2))
        fixture.photo(date(2025, 4, 1))
        val hidden = date(2025, 3, 2).toEpochDay().toInt()
        assertTrue(fixture.repo.hideDateRange(hidden, hidden) is Outcome.Success)
        val card = fixture.materialize().cards.single { it.type == MemoryType.AnnualRecap }
        assertEquals(2, card.stats!!.photoCount)
        assertNull(card.stats!!.placeCount)
    }

    // ---- themes -----------------------------------------------------------------------------

    @Test
    fun themeUsesCredibleObjectLabelsAndExcludesDocuments() = runBlocking {
        val ids =
            listOf(
                fixture.photo(date(2021, 5, 1)),
                fixture.photo(date(2022, 5, 1)),
                fixture.photo(date(2023, 5, 1)),
                fixture.photo(date(2024, 5, 1)),
                fixture.photo(date(2025, 5, 1)),
            )
        for (id in ids) fixture.addObject(id, "boat", 0.8f)
        fixture.addDocument(ids.first())
        val card = fixture.materialize().cards.single { it.type == MemoryType.Themed }
        assertEquals("By the water", card.title)
        assertEquals(MemoryTitleSource.Theme, card.titleSource)
        val theme = card.theme!!
        assertEquals("water", theme.id)
        assertEquals(4, card.itemCount)
        assertTrue(theme.confidence >= 0.55f)
    }

    @Test
    fun lowConfidenceThemeKeepsANeutralTitle() = runBlocking {
        val ids =
            listOf(
                fixture.photo(date(2021, 5, 1)),
                fixture.photo(date(2022, 5, 1)),
                fixture.photo(date(2023, 5, 1)),
                fixture.photo(date(2024, 5, 1)),
            )
        for (id in ids) fixture.addObject(id, "boat", 0.46f)
        val card = fixture.materialize().cards.single { it.type == MemoryType.Themed }
        assertEquals(MemoryTitleSource.Fallback, card.titleSource)
        assertTrue(card.title.startsWith("Photos from "))
        assertEquals("water", card.theme!!.id)
    }

    @Test
    fun themeNeedsMultiplePhotosAndOneThemePerEvent() = runBlocking {
        val ids =
            listOf(
                fixture.photo(date(2021, 5, 1)),
                fixture.photo(date(2022, 5, 1)),
                fixture.photo(date(2023, 5, 1)),
            )
        for (id in ids) fixture.addObject(id, "boat", 0.9f)
        assertNull(fixture.materialize().cards.firstOrNull { it.type == MemoryType.Themed })
    }

    @Test
    fun newlyCommittedObjectLabelsInvalidateTheCheckpoint() = runBlocking {
        val ids =
            listOf(
                fixture.photo(date(2022, 5, 1)),
                fixture.photo(date(2023, 5, 1)),
                fixture.photo(date(2024, 5, 1)),
                fixture.photo(date(2025, 5, 1)),
            )
        assertNull(fixture.materialize().cards.firstOrNull { it.type == MemoryType.Themed })
        for (id in ids) fixture.addObject(id, "boat", 0.8f)
        val card = fixture.materialize().cards.single { it.type == MemoryType.Themed }
        assertEquals("By the water", card.title)
    }

    @Test
    fun disablingNewTypesRemovesThemWithoutChangingPhotos() = runBlocking {
        val day = date(2026, 4, 4)
        val a = fixture.photo(day, timeSeconds = 10 * 3600)
        val b = fixture.photo(day, timeSeconds = 10 * 3600 + 2)
        val uriA = fixture.db.mediaDao().byId(a)!!.uri
        val uriB = fixture.db.mediaDao().byId(b)!!.uri
        fixture.hashes = mapOf(uriA to PerceptualHash(1L, 1f), uriB to PerceptualHash(1L, 2f))
        assertEquals(1, fixture.materialize().cards.count { it.type == MemoryType.SimilarShots })
        assertTrue(fixture.repo.setTypeEnabled(MemoryType.SimilarShots, false) is Outcome.Success)
        assertNull(fixture.materialize().cards.firstOrNull { it.type == MemoryType.SimilarShots })
        assertEquals(1, fixture.db.mediaDao().byId(a)!!.accessible)
    }
}

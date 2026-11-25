package app.luma.feature.people.model

import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.PersonPhoto
import app.luma.core.model.TimelineItem
import app.luma.feature.people.fake.InMemoryPeopleRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The paging merge: nearby items interleave by time and disappear when the preference is off. */
class PersonPhotosNearbyTest {
    @Test
    fun nearbyItemMergesByTimeAndTheToggleRemovesIt() = runBlocking {
        val repo = InMemoryPeopleRepository()
        repo.setConsent(FaceGroupingConsent.Granted)
        val person = repo.observePeople().first().first().id
        val base = repo.mediaPage(person, after = null, limit = 20)
        assertTrue(base.isNotEmpty())
        val anchor = base[base.size / 2]
        val nearby =
            PersonPhoto(
                TimelineItem(
                    id = MediaId(99_999),
                    uri = "synthetic://nearby",
                    kind = MediaKind.Image,
                    durationMillis = 0,
                    revision = 1,
                    orientationDegrees = 0,
                    sortKey = anchor.sortKey,
                    day = anchor.day,
                ),
                nearby = true,
            )
        repo.nearbyByPerson.value = mapOf(person.value to listOf(nearby))
        repo.setNearbyEnabled(true)

        val photos = PersonPhotos(person, repo, this)
        photos.loadMore()
        awaitIdle(photos)

        assertEquals(1, photos.nearbyCount)
        val nearIndex = photos.items.indexOfFirst { it.item.id == nearby.item.id }
        val faceIndex = photos.items.indexOfFirst { it.item.id == anchor.id }
        assertTrue("nearby item is present", nearIndex >= 0)
        assertTrue("nearby item sorts before the equal-time face item", nearIndex < faceIndex)
        assertTrue("it keeps its display provenance", photos.isNearby(nearby.item.id.value))

        photos.setNearbyEnabled(false)
        awaitIdle(photos)

        assertEquals(0, photos.nearbyCount)
        assertFalse(photos.items.any { it.item.id == nearby.item.id })
        assertFalse(photos.isNearby(nearby.item.id.value))
    }

    private suspend fun awaitIdle(photos: PersonPhotos) {
        withTimeout(5_000) {
            while (photos.loading || !photos.started) delay(5)
        }
    }
}

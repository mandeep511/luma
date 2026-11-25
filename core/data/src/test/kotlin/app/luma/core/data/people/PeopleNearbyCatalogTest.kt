package app.luma.core.data.people

import app.luma.core.common.Outcome
import app.luma.core.data.TestCatalog
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.KvEntity
import app.luma.core.database.model.MediaVectorEntity
import app.luma.core.database.model.PersonEntity
import app.luma.core.database.model.VectorSpaceEntity
import app.luma.core.model.FaceAssignment
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.core.preferences.InMemorySettingsSource
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SourceSettingsStore
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real-catalog checks for the nearby-photo pass, its identity fence and its dismissals. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleNearbyCatalogTest {
    @Test
    fun aCloseVisuallyMatchingPhotoIsIncluded() = runBlocking {
        withCatalog { catalog, people ->
            val images =
                catalog.db.mediaDao().visibleRows((1L..8L).toList()).filter { it.kind == 0 }
            assertTrue("fixture needs three images", images.size >= 3)
            val first = images[0]
            val second = images[1]
            val candidate = images[2]
            val person = insertPerson(catalog, "Nearby test")
            insertFace(catalog, person, first.id, first.revision, first.sortKey)
            insertFace(catalog, person, second.id, second.revision, second.sortKey)
            seedVectors(
                catalog,
                mapOf(
                    first.id to axis(0),
                    second.id to axis(1),
                    candidate.id to axis(0),
                ),
            )

            val nearby = people.nearbyPhotos(PersonId(person))

            assertEquals(listOf(candidate.id), nearby.map { it.item.id.value })
            assertTrue("display provenance is marked", nearby.single().nearby)
        }
    }

    @Test
    fun aPersonsOwnPhotoIsNeverADuplicateNearbyItem() = runBlocking {
        withCatalog { catalog, people ->
            val images =
                catalog.db.mediaDao().visibleRows((1L..8L).toList()).filter { it.kind == 0 }
            val first = images[0]
            val second = images[1]
            val person = insertPerson(catalog, "Anchor only")
            insertFace(catalog, person, first.id, first.revision, first.sortKey)
            insertFace(catalog, person, second.id, second.revision, second.sortKey)
            seedVectors(
                catalog,
                mapOf(first.id to axis(0), second.id to axis(0), images[2].id to axis(0)),
            )

            val nearby = people.nearbyPhotos(PersonId(person))

            assertFalse(nearby.any { it.item.id.value == first.id })
            assertFalse(nearby.any { it.item.id.value == second.id })
        }
    }

    @Test
    fun aDismissedNearbyPhotoStaysOutAndUndoRestoresIt() = runBlocking {
        withCatalog { catalog, people ->
            val images =
                catalog.db.mediaDao().visibleRows((1L..8L).toList()).filter { it.kind == 0 }
            val first = images[0]
            val second = images[1]
            val candidate = images[2]
            val person = insertPerson(catalog, "Dismiss test")
            insertFace(catalog, person, first.id, first.revision, first.sortKey)
            insertFace(catalog, person, second.id, second.revision, second.sortKey)
            seedVectors(
                catalog,
                mapOf(first.id to axis(0), second.id to axis(0), candidate.id to axis(0)),
            )
            assertEquals(1, people.nearbyPhotos(PersonId(person)).size)

            val token =
                (people.excludeNearby(PersonId(person), listOf(MediaId(candidate.id)))
                        as Outcome.Success)
                    .value
            assertTrue(people.nearbyPhotos(PersonId(person)).isEmpty())

            assertTrue(people.undo(token) is Outcome.Success)
            assertEquals(1, people.nearbyPhotos(PersonId(person)).size)
        }
    }

    @Test
    fun thePreferenceIsOffByDefaultAndPersists() = runBlocking {
        withCatalog { _, people ->
            assertFalse(people.observeNearbyEnabled().first())

            assertTrue(people.setNearbyEnabled(true) is Outcome.Success)
            assertTrue(people.observeNearbyEnabled().first { it })
        }
    }

    private suspend fun withCatalog(block: suspend (TestCatalog, CatalogPeopleRepository) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        TestCatalog().use { catalog ->
            try {
                val settings = SourceSettingsStore(InMemorySettingsSource(), scope)
                settings.awaitLoaded()
                settings.set(SettingKeys.AiFaces, true)
                val people =
                    CatalogPeopleRepository(
                        catalog.db,
                        UnavailableMlGateway(),
                        UndoRegistry(),
                        Clock { TestCatalog.NOW },
                        Dispatchers.IO,
                        settings,
                    )
                catalog.seed(8)
                block(catalog, people)
            } finally {
                scope.coroutineContext[Job]?.cancelAndJoin()
            }
        }
    }

    private suspend fun insertPerson(catalog: TestCatalog, name: String): Long =
        catalog.db
            .peopleDao()
            .insertPerson(
                PersonEntity(
                    name = name,
                    coverFaceId = null,
                    coverPinned = false,
                    photoCount = 0,
                    isMe = false,
                    hidden = false,
                    pendingReview = 0,
                    createdAtMillis = TestCatalog.NOW,
                    updatedAtMillis = TestCatalog.NOW,
                )
            )

    private suspend fun insertFace(
        catalog: TestCatalog,
        person: Long,
        mediaId: Long,
        revision: Long,
        sortKey: Long,
    ) {
        catalog.db
            .peopleDao()
            .insertFace(
                FaceEntity(
                    mediaId = mediaId,
                    boxLeft = .1f,
                    boxTop = .1f,
                    boxRight = .4f,
                    boxBottom = .4f,
                    quality = .95f,
                    sizePx = 120,
                    frontal = true,
                    sharp = true,
                    occluded = false,
                    personId = person,
                    clusterId = null,
                    assignment = FaceAssignment.Suggested.ordinal,
                    ambiguous = false,
                    sortKey = sortKey,
                    embedding = null,
                    createdAtMillis = TestCatalog.NOW,
                    embeddingProducer = "test.nearby",
                    embeddingRevision = revision,
                )
            )
    }

    /**
     * One active image space and current identity keys, exactly the fence the repository reads.
     * Each vector is a single int8 axis; scales are 1, so the decoded cosine is 0/1.
     */
    private suspend fun seedVectors(catalog: TestCatalog, vectors: Map<Long, ByteArray>) {
        val model = "fixture-nearby"
        val dao = catalog.db.searchDao()
        val scales = ByteBuffer.allocate(PeopleNearby.DIMS * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(PeopleNearby.DIMS) { scales.putFloat(1f) }
        dao.upsertSpace(
            VectorSpaceEntity(
                space = "image",
                model = model,
                dims = PeopleNearby.DIMS,
                scales = scales.array(),
                active = true,
            )
        )
        var seq = 0L
        for ((mediaId, quant) in vectors) {
            val revision = catalog.db.mediaDao().byId(mediaId)?.revision ?: 1L
            dao.putKv(KvEntity("ml.image.identity:$mediaId", "$model:$revision"))
            dao.upsertVectors(
                listOf(
                    MediaVectorEntity(
                        mediaId = mediaId,
                        space = "image",
                        model = model,
                        seq = ++seq,
                        bits = ByteArray(32),
                        quant = quant,
                        updatedAtMillis = TestCatalog.NOW,
                    )
                )
            )
        }
    }

    private fun axis(index: Int): ByteArray =
        ByteArray(PeopleNearby.DIMS) { if (it == index) 127 else 0 }
}

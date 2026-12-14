package app.luma.core.data

import app.luma.core.common.Outcome
import app.luma.core.data.library.CatalogFoldersRepository
import app.luma.core.data.library.MoveEngine
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.FolderEntity
import app.luma.core.database.model.FolderPrefsEntity
import app.luma.core.database.model.PersonEntity
import app.luma.core.media.mediastore.MediaStoreWriter
import app.luma.core.model.FolderId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The AI folder scope is a preference, not a delete. These tests pin the three facts a user relies
 * on: every folder starts included, turning one off changes People and indexing immediately, and
 * turning it back on restores the same evidence without touching a face row or a vector.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IndexScopeTest {
    @Test
    fun videosDoNotInflatePhotoCoverage() = runBlocking {
        TestCatalog().use { c ->
            c.seed(2)
            val video = requireNotNull(c.db.mediaDao().byId(2)).copy(kind = 1)
            c.db.mediaDao().update(listOf(video))
            assertEquals(1, c.db.mediaDao().indexableCount())
            assertEquals(1, c.db.mediaDao().observeIndexableCount().first())
        }
    }

    @Test
    fun everyFolderStartsInScope() = runBlocking {
        TestCatalog().use { c ->
            c.seed(2)
            assertEquals(2, c.db.mediaDao().indexableCount())
            assertEquals(listOf(1L, 2L), c.db.mediaDao().indexableIdsPage(0, 100))
        }
    }

    @Test
    fun turningAFolderOffDropsCountsButKeepsFacesAndVectors() = runBlocking {
        TestCatalog().use { c ->
            val fixture = seedPersonAcrossTwoFolders(c)

            c.db.folderDao().upsertPrefs(fixture.folder2Prefs(indexed = true))
            c.db.peopleDao().refreshPersons(listOf(fixture.personId), TestCatalog.NOW)
            assertEquals(2, person(c, fixture.personId).photoCount)

            c.db.folderDao().upsertPrefs(fixture.folder2Prefs(indexed = false))
            c.db.peopleDao().refreshPersons(listOf(fixture.personId), TestCatalog.NOW)

            assertEquals(1, person(c, fixture.personId).photoCount)
            assertEquals(1, c.db.mediaDao().indexableCount())
            assertEquals(listOf(1L), c.db.mediaDao().indexableIdsPage(0, 100))
            // Nothing derived was deleted: the face and its int8 identity are still there.
            val outOfScopeFaces = c.db.peopleDao().facesIn(2)
            assertEquals(1, outOfScopeFaces.size)
            assertNotNull(outOfScopeFaces.single().embedding)

            c.db.folderDao().upsertPrefs(fixture.folder2Prefs(indexed = true))
            c.db.peopleDao().refreshPersons(listOf(fixture.personId), TestCatalog.NOW)
            assertEquals(2, person(c, fixture.personId).photoCount)
            assertEquals(2, c.db.mediaDao().indexableCount())
        }
    }

    @Test
    fun movingAPhotoBetweenFoldersRefreshesItsPersonWithoutAnExtraWrite() = runBlocking {
        TestCatalog().use { c ->
            val fixture = seedPersonAcrossTwoFolders(c)
            c.db.folderDao().upsertPrefs(fixture.folder2Prefs(indexed = false))
            c.db.peopleDao().refreshPersons(listOf(fixture.personId), TestCatalog.NOW)
            assertEquals(1, person(c, fixture.personId).photoCount)

            // A rename/move lands in a folder that is in scope; the folder trigger is the only
            // writer that has to notice.
            c.db.mediaDao().assignFolder(2, fixture.folder1Id, 0)
            assertEquals(2, person(c, fixture.personId).photoCount)

            c.db.mediaDao().assignFolder(2, fixture.folder2Id, 0)
            assertEquals(1, person(c, fixture.personId).photoCount)
        }
    }

    @Test
    fun theRepositoryScopeSwitchRefreshesCountsAndNeedsNoReembedding() = runBlocking {
        TestCatalog().use { c ->
            val fixture = seedPersonAcrossTwoFolders(c)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val writer = MediaStoreWriter(RuntimeEnvironment.getApplication(), Dispatchers.IO)
                val clock = Clock { TestCatalog.NOW }
                val index = FlatVectorIndex(c.db, clock, scope, Dispatchers.IO, Dispatchers.Default)
                val folders =
                    CatalogFoldersRepository(
                        c.db,
                        writer,
                        MoveEngine(c.db, writer, UndoRegistry(), clock, scope, Dispatchers.IO),
                        UnavailableMlGateway(),
                        index,
                        Dispatchers.IO,
                        Dispatchers.Default,
                    )

                assertTrue(
                    folders.setIndexed(FolderId(fixture.folder2Id), false) is Outcome.Success
                )
                assertEquals(1, person(c, fixture.personId).photoCount)
                assertEquals(1, c.db.mediaDao().indexableCount())
                assertEquals(1, c.db.peopleDao().facesIn(2).size)

                assertTrue(folders.setIndexed(FolderId(fixture.folder2Id), true) is Outcome.Success)
                assertEquals(2, person(c, fixture.personId).photoCount)
                assertEquals(2, c.db.mediaDao().indexableCount())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun aNewPhotoInADeselectedFolderIsCataloguedButNotPlanned() = runBlocking {
        TestCatalog().use { c ->
            val fixture = seedPersonAcrossTwoFolders(c)
            c.db.folderDao().upsertPrefs(fixture.folder2Prefs(indexed = false))
            val original = requireNotNull(c.db.mediaDao().byId(2))
            val newId =
                c.db.mediaDao()
                    .insert(
                        listOf(
                            original.copy(
                                id = 0,
                                sourceItemKey = "new-photo",
                                uri = "content://media/new-photo",
                                displayName = "new-photo.jpg",
                            )
                        )
                    )
                    .single()

            // The library row exists (All/Folders show it), but the AI plan skips it.
            assertNotNull(c.db.mediaDao().byId(newId))
            assertTrue(c.db.mediaDao().indexableIdsPage(0, 100).none { it == newId })

            c.db.folderDao().upsertPrefs(fixture.folder2Prefs(indexed = true))
            assertTrue(c.db.mediaDao().indexableIdsPage(0, 100).any { it == newId })
        }
    }

    @Test
    fun deletingTheOnlyInScopePhotoDropsThePersonAndKeepsOutOfScopeEvidence() = runBlocking {
        TestCatalog().use { c ->
            val fixture = seedPersonAcrossTwoFolders(c)
            c.db.folderDao().upsertPrefs(fixture.folder2Prefs(indexed = false))
            c.db.peopleDao().refreshPersons(listOf(fixture.personId), TestCatalog.NOW)
            assertEquals(1, person(c, fixture.personId).photoCount)

            c.db.mediaDao().deleteByIds(listOf(1))

            assertEquals(0, person(c, fixture.personId).photoCount)
            assertEquals(1, c.db.peopleDao().facesIn(2).size)
            assertEquals(0, c.db.peopleDao().observePeople(includeHidden = false).first().size)
        }
    }

    @Test
    fun youLeadTheListEvenWithNoInScopePhoto() = runBlocking {
        TestCatalog().use { c ->
            val fixture = seedPersonAcrossTwoFolders(c)
            c.db.peopleDao().refreshPersons(listOf(fixture.personId), TestCatalog.NOW)
            val me =
                c.db.peopleDao()
                    .insertPerson(
                        PersonEntity(
                            name = "Zara",
                            coverFaceId = null,
                            coverPinned = false,
                            photoCount = 0,
                            isMe = true,
                            hidden = false,
                            pendingReview = 0,
                            createdAtMillis = TestCatalog.NOW,
                            updatedAtMillis = TestCatalog.NOW,
                        )
                    )
            val rows = c.db.peopleDao().observePeople(includeHidden = false).first()
            assertEquals(listOf(me, fixture.personId), rows.map { it.id })
            assertEquals(0, rows.first().photoCount)
        }
    }

    private suspend fun person(c: TestCatalog, id: Long) =
        requireNotNull(c.db.peopleDao().person(id))

    private suspend fun seedPersonAcrossTwoFolders(c: TestCatalog): Fixture {
        c.seed(2)
        val first = requireNotNull(c.db.mediaDao().byId(1))
        val second = requireNotNull(c.db.mediaDao().byId(2))
        val folder2Id =
            c.db.folderDao()
                .insertIgnore(
                    listOf(
                        FolderEntity(
                            sourceId = first.sourceId,
                            relativePath = "Other",
                            displayName = "Other",
                            itemCount = 0,
                            coverMediaId = null,
                            latestSortTimeMillis = second.sortTakenMillis,
                        )
                    )
                )
                .single()
        c.db.mediaDao().assignFolder(2, folder2Id, 0)

        val personId =
            c.db.peopleDao()
                .insertPerson(
                    PersonEntity(
                        name = "Asha",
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
        for ((media, revision, sortKey) in listOf(
            Triple(1L, first.revision, first.sortTakenMillis),
            Triple(2L, second.revision, second.sortTakenMillis),
        )) {
            c.db.peopleDao()
                .insertFace(
                    FaceEntity(
                        mediaId = media,
                        boxLeft = 0.1f,
                        boxTop = 0.1f,
                        boxRight = 0.4f,
                        boxBottom = 0.5f,
                        quality = 0.9f,
                        sizePx = 120,
                        frontal = true,
                        sharp = true,
                        occluded = false,
                        personId = personId,
                        clusterId = null,
                        assignment = 1,
                        ambiguous = false,
                        sortKey = sortKey,
                        embedding = ByteArray(512) { (it % 7).toByte() },
                        createdAtMillis = TestCatalog.NOW,
                        embeddingProducer = "test-producer",
                        embeddingRevision = revision,
                    )
                )
        }
        return Fixture(
            personId = personId,
            folder1Id = requireNotNull(first.folderId),
            folder2Id = folder2Id,
        )
    }

    private data class Fixture(val personId: Long, val folder1Id: Long, val folder2Id: Long) {
        fun folder2Prefs(indexed: Boolean) =
            FolderPrefsEntity(
                folderId = folder2Id,
                pinned = false,
                pinOrder = 0,
                excluded = false,
                customLabel = null,
                indexed = indexed,
            )
    }
}

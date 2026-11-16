package app.luma.core.data

import androidx.room3.RoomRawQuery
import app.luma.core.common.Outcome
import app.luma.core.data.api.WriteAttempt
import app.luma.core.data.util.SystemClock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.vault.CatalogVaultRepository
import app.luma.core.data.vault.VaultSourceGateway
import app.luma.core.data.vault.VaultTimelineRepository
import app.luma.core.database.model.MediaEntity
import app.luma.core.database.model.VaultEntryEntity
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineDay
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultTest {
    private val catalog = TestCatalog()
    private val context = RuntimeEnvironment.getApplication()
    private val undo = UndoRegistry()
    private val gateway = FakeGateway()
    private val repo =
        CatalogVaultRepository(context, catalog.db, gateway, undo, SystemClock(), Dispatchers.IO)

    @Before
    fun clean() {
        File(context.noBackupFilesDir, "locked").deleteRecursively()
        File(context.cacheDir, "locked-share").deleteRecursively()
    }

    @After fun close() = catalog.close()

    @Test
    fun moveInIsOnePlaceAndSurvivesAMoveOut() = runBlocking {
        val id = seedOne("holiday.jpg")
        val attempt = repo.moveIn(listOf(MediaId(id)))
        assertTrue(attempt is WriteAttempt.Completed)
        val moved = (attempt as WriteAttempt.Completed).value
        assertEquals(1, moved.moved)

        val row = catalog.db.mediaDao().byId(id)!!
        assertTrue(row.hidden and MediaEntity.HIDDEN_LOCKED != 0)
        val entry = catalog.db.vaultDao().entry(id)!!
        assertEquals(VaultEntryEntity.READY, entry.state)
        assertEquals(0, entry.pendingDelete)
        assertTrue(File(context.noBackupFilesDir, "locked/${entry.fileName}").isFile)
        assertEquals(1, gateway.deleted.size)

        // The library cannot see it; the Locked timeline can.
        assertTrue(catalog.db.mediaDao().visibleIdsPage(0, 100).none { it == id })
        val vaultTimeline = VaultTimelineRepository(catalog.db, Dispatchers.Default)
        val layout = vaultTimeline.layout(MediaSort.Taken)
        assertEquals(1, layout.mediaCount)
        assertEquals(id, vaultTimeline.block(layout, 0, 10, null).items.single().id.value)

        assertEquals(1, repo.moveOut(listOf(MediaId(id))).let { (it as Outcome.Success).value })
        assertNull(catalog.db.vaultDao().entry(id))
        val restored = catalog.db.mediaDao().byId(id)!!
        assertEquals(0, restored.hidden and MediaEntity.HIDDEN_LOCKED)
        assertEquals("content://media/restored/$id", restored.uri)
        assertTrue(restored.revision > row.revision)
        assertEquals(1, catalog.db.mediaDao().visibleIdsPage(0, 100).count { it == id })
    }

    @Test
    fun failedSourceDeleteRollsTheMoveBack() = runBlocking {
        val id = seedOne("kept.jpg")
        gateway.failDelete = true
        val attempt = repo.moveIn(listOf(MediaId(id)))
        assertTrue(attempt is WriteAttempt.Failed)
        val row = catalog.db.mediaDao().byId(id)!!
        assertEquals(0, row.hidden and MediaEntity.HIDDEN_LOCKED)
        assertNull(catalog.db.vaultDao().entry(id))
        assertTrue(File(context.noBackupFilesDir, "locked").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun recoveryDiscardsAnInterruptedMoveAndKeepsTheSource() = runBlocking {
        val id = seedOne("interrupted.jpg")
        val fileName = "$id-1.jpg"
        catalog.db
            .vaultDao()
            .insert(
                VaultEntryEntity(
                    mediaId = id,
                    fileName = fileName,
                    state = VaultEntryEntity.MOVING,
                    pendingDelete = 1,
                    sourceUri = "content://test/$id",
                    relativePath = null,
                    displayName = "interrupted.jpg",
                    mimeType = "image/jpeg",
                    kind = 0,
                    sizeBytes = 4,
                    widthPx = 1,
                    heightPx = 1,
                    orientationDegrees = 0,
                    dateTakenMillis = null,
                    dateAddedMillis = 0,
                    dateModifiedMillis = 0,
                    sortTakenMillis = 0,
                    dayTaken = TimelineDay.UNDATED,
                    revision = 1,
                    sourceId = 1,
                    folderId = null,
                    lockedAtMillis = 1,
                )
            )
        File(context.noBackupFilesDir, "locked").mkdirs()
        File(context.noBackupFilesDir, "locked/$fileName").writeText("x")
        repo.recover()
        assertNull(catalog.db.vaultDao().entry(id))
        assertEquals(0, catalog.db.mediaDao().byId(id)!!.hidden and MediaEntity.HIDDEN_LOCKED)
        assertTrue(gateway.deleted.isEmpty())
    }

    @Test
    fun recoveryFinishesAPendingDeleteOrRestoresThePhoto() = runBlocking {
        val id = seedOne("pending.jpg")
        repo.moveIn(listOf(MediaId(id)))
        gateway.failDelete = true
        // Simulate the crash after READY but before the source delete was confirmed.
        val entry = catalog.db.vaultDao().entry(id)!!.copy(pendingDelete = 1)
        catalog.db.vaultDao().update(entry)
        repo.recover()
        assertNull(catalog.db.vaultDao().entry(id))
        assertEquals(0, catalog.db.mediaDao().byId(id)!!.hidden and MediaEntity.HIDDEN_LOCKED)
    }

    @Test
    fun lockBitIsPreservedByASourceRevisionUpdate() = runBlocking {
        val id = seedOne("revision.jpg")
        repo.moveIn(listOf(MediaId(id)))
        val entity = catalog.db.mediaDao().byId(id)!!
        val item =
            app.luma.core.model.MediaItem(
                id = MediaId(id),
                sourceId = app.luma.core.model.SourceId(entity.sourceId),
                sourceItemKey = entity.sourceItemKey,
                uri = "content://test/new",
                displayName = "revision.jpg",
                relativePath = null,
                mimeType = "image/jpeg",
                kind = app.luma.core.model.MediaKind.Image,
                sizeBytes = 4,
                widthPx = 1,
                heightPx = 1,
                orientationDegrees = 0,
                dateTakenMillis = null,
                dateAddedMillis = 0,
                dateModifiedMillis = 0,
                sortTimeMillis = 0,
                dateSource = app.luma.core.model.DateSource.Unknown,
                folderId = null,
                durationMillis = null,
                revision = entity.revision + 1,
            )
        catalog.syncer.applyBatch(entity.sourceId, listOf(item), catalog.zone, exifEligible = false)
        assertTrue(catalog.db.mediaDao().byId(id)!!.hidden and MediaEntity.HIDDEN_LOCKED != 0)
    }

    @Test
    fun aLockedPhotoIsUnreadableThroughTheLibraryApiWhileTheDoorIsClosed() = runBlocking {
        val id = seedOne("route-restore.jpg")
        repo.moveIn(listOf(MediaId(id)))
        val closed =
            CatalogMediaRepository(
                catalog.db.mediaDao(),
                object : app.luma.core.data.api.VaultSession {
                    override val isUnlocked = false

                    override fun unlock() = Unit

                    override fun lock() = Unit
                },
            )
        assertNull(closed.item(MediaId(id)))
        val neighbours =
            CatalogViewerNeighborsRepository(
                catalog.db,
                object : app.luma.core.data.api.VaultSession {
                    override val isUnlocked = false

                    override fun unlock() = Unit

                    override fun lock() = Unit
                },
                Dispatchers.IO,
            )
        assertTrue(
            neighbours
                .neighbours(
                    app.luma.core.model.ViewerOrigin.Locked(),
                    MediaId(id),
                    before = false,
                    count = 8,
                )
                .isEmpty()
        )
    }

    @Test
    fun searchAndFtsSqlNeverReturnALockedPhoto() = runBlocking {
        val id = seedOne("receipt-aadhaar.jpg")
        repo.moveIn(listOf(MediaId(id)))
        val hits =
            catalog.db
                .searchDao()
                .ids(
                    RoomRawQuery(
                        "SELECT m.id FROM media_fts f JOIN media m ON m.id = f.rowid " +
                            "WHERE media_fts MATCH ? AND m.accessible = 1 AND m.hidden = 0"
                    ) {
                        it.bindText(1, "aadhaar")
                    }
                )
        assertFalse(hits.contains(id))
        catalog.db
            .searchDao()
            .ids(
                RoomRawQuery(
                    "SELECT m.id FROM media_fts f JOIN media m ON m.id = f.rowid " +
                        "WHERE media_fts MATCH ? AND m.accessible = 1 AND m.hidden & 4 = 4"
                ) {
                    it.bindText(1, "aadhaar")
                }
            )
        // Locked search is the vault's own filename path, not global FTS.
        val vault = VaultTimelineRepository(catalog.db, Dispatchers.Default)
        vault.setQuery("aadhaar")
        assertEquals(1, vault.layout(MediaSort.Taken).mediaCount)
    }

    @Test
    fun deletingFromLockedRemovesPrivateBytesAndTheRow() = runBlocking {
        val id = seedOne("delete.jpg")
        repo.moveIn(listOf(MediaId(id)))
        val name = catalog.db.vaultDao().entry(id)!!.fileName
        assertEquals(1, (repo.delete(listOf(MediaId(id))) as Outcome.Success).value)
        assertNull(catalog.db.mediaDao().byId(id))
        assertNull(catalog.db.vaultDao().entry(id))
        assertFalse(File(context.noBackupFilesDir, "locked/$name").exists())
    }

    @Test
    fun restoreAllPutsEveryCommittedPhotoBackAndLeavesNoRow() = runBlocking {
        val first = seedOne("restore-a.jpg")
        val second = seedOne("restore-b.jpg")
        repo.moveIn(listOf(MediaId(first), MediaId(second)))
        assertEquals(2, catalog.db.vaultDao().all().size)

        val report = repo.restoreAll()

        assertEquals(2, report.restored)
        assertEquals(0, report.discarded)
        assertEquals(0, report.failed)
        assertEquals(2, report.details.size)
        assertTrue(catalog.db.vaultDao().all().isEmpty())
        for (id in listOf(first, second)) {
            val row = catalog.db.mediaDao().byId(id)!!
            assertEquals(0, row.hidden and MediaEntity.HIDDEN_LOCKED)
            assertEquals("content://media/restored/$id", row.uri)
        }
        assertTrue(File(context.noBackupFilesDir, "locked").listFiles().orEmpty().isEmpty())
        assertEquals(
            2,
            catalog.db.mediaDao().visibleIdsPage(0, 100).count { it == first || it == second },
        )
    }

    @Test
    fun restoreAllDiscardsAHalfMovedRowWithoutTouchingItsSource() = runBlocking {
        val id = seedOne("moving.jpg")
        catalog.db
            .vaultDao()
            .insert(
                VaultEntryEntity(
                    mediaId = id,
                    fileName = "half-moved.jpg",
                    state = VaultEntryEntity.MOVING,
                    pendingDelete = 1,
                    sourceUri = "content://test/1",
                    relativePath = null,
                    displayName = "moving.jpg",
                    mimeType = "image/jpeg",
                    kind = 0,
                    sizeBytes = 4,
                    widthPx = 1,
                    heightPx = 1,
                    orientationDegrees = 0,
                    dateTakenMillis = 0,
                    dateAddedMillis = 0,
                    dateModifiedMillis = 0,
                    sortTakenMillis = 0,
                    dayTaken = TimelineDay.UNDATED,
                    revision = 1,
                    sourceId = 1,
                    folderId = null,
                    lockedAtMillis = 0,
                )
            )

        val report = repo.restoreAll()

        assertEquals(0, report.restored)
        assertEquals(1, report.discarded)
        assertNull(catalog.db.vaultDao().entry(id))
        // The source was never deleted: the photo is still a library photo.
        val row = catalog.db.mediaDao().byId(id)!!
        assertEquals(0, row.hidden and MediaEntity.HIDDEN_LOCKED)
        assertTrue(gateway.deleted.isEmpty())
    }

    private suspend fun seedOne(name: String): Long {
        catalog.db
            .mediaDao()
            .insert(
                listOf(
                    MediaEntity(
                        sourceId = 1,
                        sourceItemKey = name,
                        uri = "content://test/1",
                        displayName = name,
                        relativePath = null,
                        mimeType = "image/jpeg",
                        kind = 0,
                        sizeBytes = 4,
                        widthPx = 1,
                        heightPx = 1,
                        orientationDegrees = 0,
                        dateTakenMillis = 0,
                        dateAddedMillis = 0,
                        dateModifiedMillis = 0,
                        sortTakenMillis = 0,
                        dateSource = 0,
                        dayTaken = TimelineDay.UNDATED,
                        dayAdded = TimelineDay.UNDATED,
                        dayModified = TimelineDay.UNDATED,
                        folderId = null,
                        durationMillis = null,
                        revision = 1,
                    )
                )
            )
        return catalog.db.mediaDao().maxId()
    }

    private class FakeGateway : VaultSourceGateway {
        val deleted = ArrayList<String>()
        var failDelete = false

        override suspend fun copyToPrivate(sourceUri: String, target: File): Outcome<Long> {
            target.writeText("jpeg")
            return Outcome.Success(4)
        }

        override suspend fun deleteSource(uri: String, ticket: Long): WriteAttempt<Unit> =
            if (failDelete) WriteAttempt.Failed(app.luma.core.common.LumaError.Io("no"))
            else {
                deleted += uri
                WriteAttempt.Completed(Unit)
            }

        override suspend fun restoreToLibrary(
            entry: VaultEntryEntity,
            file: File,
        ): Outcome<String> = Outcome.Success("content://media/restored/${entry.mediaId}")
    }
}

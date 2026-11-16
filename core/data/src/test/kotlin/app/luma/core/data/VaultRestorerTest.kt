package app.luma.core.data

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.vault.RestoreDateResult
import app.luma.core.data.vault.RestoreMode
import app.luma.core.data.vault.RestoreRow
import app.luma.core.data.vault.VaultRestoreStore
import app.luma.core.data.vault.VaultRestorer
import app.luma.core.database.model.VaultEntryEntity
import app.luma.core.media.mediastore.StoreDates
import app.luma.core.model.TimelineDay
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The restore's two measured failures: a provider that drops `DATE_TAKEN` on insert (the day was
 * lost) and a still-existing source row (a second row appeared). The fake models a real provider:
 * insert re-dates, an explicit update may stick, and a name conflict is not resolved by magic.
 */
class VaultRestorerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val snapshotTaken = 1_791_518_400_000L // 2026-10-09 12:00:00 UTC
    private val entry = entry(dateTaken = snapshotTaken, sortTaken = snapshotTaken)

    private class FakeRow(var bytes: Int, var taken: Long?, var added: Long?, var modified: Long?)

    private class FakeStore : VaultRestoreStore {
        var source: RestoreRow? = null
        var overwriteAllowed = true
        var deleteAllowed = true
        var insertDropsDate = true
        var updateHonorsDate = true
        val rows = LinkedHashMap<String, FakeRow>()
        var reads = 0
        var updates = 0
        private var nextId = 10L

        override suspend fun findExact(uri: String): RestoreRow? =
            source?.takeIf { it.uri == uri }

        override suspend fun findSameFile(
            displayName: String,
            folderPath: String,
            sizeBytes: Long,
            video: Boolean,
        ): RestoreRow? =
            source?.takeIf {
                it.displayName == displayName &&
                    it.relativePath == folderPath &&
                    it.sizeBytes == sizeBytes
            }

        override suspend fun insert(
            entry: VaultEntryEntity,
            file: File,
            effectiveTakenMillis: Long?,
        ): String? {
            val uri = "content://media/external_primary/images/media/${nextId++}"
            rows[uri] =
                FakeRow(
                    bytes = file.readBytes().size,
                    taken = if (insertDropsDate) null else effectiveTakenMillis,
                    added = 1_800_000_000L,
                    modified = 1_800_000_000L,
                )
            return uri
        }

        override suspend fun overwrite(
            row: RestoreRow,
            entry: VaultEntryEntity,
            file: File,
            effectiveTakenMillis: Long?,
        ): Boolean {
            if (!overwriteAllowed) return false
            val existing = rows[row.uri] ?: return false
            existing.bytes = file.readBytes().size
            existing.taken = effectiveTakenMillis
            return true
        }

        override suspend fun readDates(uri: String): StoreDates? {
            reads++
            val row = rows[uri] ?: return null
            return StoreDates(row.taken, row.added, row.modified)
        }

        override suspend fun updateDates(
            uri: String,
            takenMillis: Long?,
            addedMillis: Long?,
            modifiedMillis: Long?,
        ): Boolean {
            updates++
            val row = rows[uri] ?: return false
            if (updateHonorsDate) row.taken = takenMillis
            return true
        }

        override suspend fun deleteRow(uri: String): Boolean {
            if (!deleteAllowed) return false
            return rows.remove(uri) != null
        }
    }

    @Test
    fun insertIsReReadAndAnExplicitUpdateKeepsTheSnapshotDay() = runBlocking {
        val store = FakeStore()
        val restore =
            (VaultRestorer(store).restore(entry, file("photo.jpg")) as Outcome.Success).value

        assertEquals(RestoreMode.InsertedCopy, restore.mode)
        assertEquals(RestoreDateResult.ProviderAcceptedUpdate, restore.dateResult)
        assertEquals(snapshotTaken, store.rows.getValue(restore.uri).taken)
        assertTrue("the row must be re-read after insert", store.reads >= 2)
        assertEquals("one explicit date update", 1, store.updates)
    }

    @Test
    fun aProviderThatRefusesBothSaysSoInsteadOfPretending() = runBlocking {
        val store = FakeStore().apply { updateHonorsDate = false }
        val restore =
            (VaultRestorer(store).restore(entry, file("photo.jpg")) as Outcome.Success).value

        assertEquals(RestoreDateResult.SnapshotOnly, restore.dateResult)
        assertEquals(null, store.rows.getValue(restore.uri).taken)
        assertEquals(1, store.rows.size)
    }

    @Test
    fun anExistingSourceIsReusedAndNeverDuplicated() = runBlocking {
        val store = FakeStore()
        store.source = RestoreRow("content://media/1", "photo.jpg", "Pictures/", 4)
        store.rows[store.source!!.uri] = FakeRow(bytes = 4, taken = null, added = 1L, modified = 1L)

        val restore =
            (VaultRestorer(store).restore(entry, file("photo.jpg")) as Outcome.Success).value

        assertEquals(RestoreMode.ReusedSource, restore.mode)
        assertEquals("content://media/1", restore.uri)
        assertEquals(1, store.rows.size)
        assertEquals(snapshotTaken, store.rows.getValue(restore.uri).taken)
        assertTrue(restore.note.contains("reused"))
    }

    @Test
    fun anUnwritableSourceIsDeletedBeforeOneCopyIsInserted() = runBlocking {
        val store = FakeStore()
        store.source = RestoreRow("content://media/1", "photo.jpg", "Pictures/", 4)
        store.rows[store.source!!.uri] = FakeRow(bytes = 4, taken = null, added = 1L, modified = 1L)
        store.overwriteAllowed = false
        store.deleteAllowed = true

        val restore =
            (VaultRestorer(store).restore(entry, file("photo.jpg")) as Outcome.Success).value

        assertEquals(RestoreMode.InsertedCopy, restore.mode)
        assertEquals(1, store.rows.size)
        assertFalse(store.rows.containsKey("content://media/1"))
        assertTrue(restore.note.contains("deleted"))
    }

    @Test
    fun anUnwritableUndeletableSourceLeavesThePhotoInLocked() = runBlocking {
        val store = FakeStore()
        store.source = RestoreRow("content://media/1", "photo.jpg", "Pictures/", 4)
        store.rows[store.source!!.uri] = FakeRow(bytes = 4, taken = null, added = 1L, modified = 1L)
        store.overwriteAllowed = false
        store.deleteAllowed = false

        val result = VaultRestorer(store).restore(entry, file("photo.jpg"))

        assertEquals(Outcome.Failure(LumaError.AccessRevoked), result)
        assertEquals(1, store.rows.size)
        assertTrue(store.rows.containsKey("content://media/1"))
    }

    private fun file(name: String): File =
        tmp.newFile(name).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

    private fun entry(dateTaken: Long?, sortTaken: Long) =
        VaultEntryEntity(
            mediaId = 7,
            fileName = "7-1.jpg",
            state = VaultEntryEntity.READY,
            pendingDelete = 0,
            sourceUri = "content://media/1",
            relativePath = "Pictures",
            displayName = "photo.jpg",
            mimeType = "image/jpeg",
            kind = 0,
            sizeBytes = 4,
            widthPx = 1,
            heightPx = 1,
            orientationDegrees = 0,
            dateTakenMillis = dateTaken,
            dateAddedMillis = 1_700_000_000_000L,
            dateModifiedMillis = 1_700_000_000_000L,
            sortTakenMillis = sortTaken,
            dayTaken = TimelineDay.UNDATED,
            revision = 1,
            sourceId = 1,
            folderId = null,
            lockedAtMillis = 1,
        )
}

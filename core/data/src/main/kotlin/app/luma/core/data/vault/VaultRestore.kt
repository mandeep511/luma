package app.luma.core.data.vault

import android.util.Log
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.database.model.VaultEntryEntity
import app.luma.core.media.mediastore.StoreDates
import java.io.File

/** How a restored photo reached the library. */
enum class RestoreMode {
    /** The original source row still existed; its bytes and metadata were updated in place. */
    ReusedSource,

    /** No usable source row existed; exactly one new row was inserted. */
    InsertedCopy,
}

/** Where the photo's capture date ended up after the insert/update. */
enum class RestoreDateResult {
    /** The provider kept the date written on insert. */
    ProviderKeptInsert,

    /** The insert dropped it and an explicit update stuck. */
    ProviderAcceptedUpdate,

    /** MediaProvider refused both. The catalog snapshot is the only remaining authority. */
    SnapshotOnly,
}

internal val RestoreMode.logName: String
    get() =
        when (this) {
            RestoreMode.ReusedSource -> "reused source"
            RestoreMode.InsertedCopy -> "inserted copy"
        }

internal val RestoreDateResult.logName: String
    get() =
        when (this) {
            RestoreDateResult.ProviderKeptInsert -> "date kept on insert"
            RestoreDateResult.ProviderAcceptedUpdate -> "date accepted on update"
            RestoreDateResult.SnapshotOnly -> "provider re-dated; snapshot pinned"
        }

/** What one restore did. [note] is the honest one-line explanation the report logs. */
data class LibraryRestore(
    val uri: String,
    val sourceKey: String,
    val mode: RestoreMode,
    val dateResult: RestoreDateResult,
    val note: String,
)

/** The existing source row a restore may reuse. */
data class RestoreRow(
    val uri: String,
    val displayName: String,
    val relativePath: String?,
    val sizeBytes: Long,
)

/**
 * The MediaStore operations a restore needs. Split from [VaultRestorer] so the duplicate rule and
 * the date verification can be driven by an in-memory provider in tests.
 */
interface VaultRestoreStore {
    suspend fun findExact(uri: String): RestoreRow?

    suspend fun findSameFile(
        displayName: String,
        folderPath: String,
        sizeBytes: Long,
        video: Boolean,
    ): RestoreRow?

    /** Creates one row, streams [file] into it, publishes it. Null on any failure. */
    suspend fun insert(entry: VaultEntryEntity, file: File, effectiveTakenMillis: Long?): String?

    /** Writes [file] over [row] and restores the snapshot metadata. False when not writable. */
    suspend fun overwrite(
        row: RestoreRow,
        entry: VaultEntryEntity,
        file: File,
        effectiveTakenMillis: Long?,
    ): Boolean

    suspend fun readDates(uri: String): StoreDates?

    suspend fun updateDates(
        uri: String,
        takenMillis: Long?,
        addedMillis: Long?,
        modifiedMillis: Long?,
    ): Boolean

    suspend fun deleteRow(uri: String): Boolean
}

/**
 * Restores one photo with **one** library row and the snapshot's day.
 *
 * Duplicate rule: if the source row the vault snapshot remembers still exists, reuse it (write the
 * private bytes over it, restore name/folder/date, clear pending/trash). If it exists but cannot be
 * written, delete it and insert one copy. If it is gone, insert one copy. A duplicate is never a
 * silent outcome: [LibraryRestore.note] says which case happened, and the report counts reuses.
 *
 * Date rule: MediaProvider may ignore the dates on insert and re-date the row. The restorer writes
 * `DATE_TAKEN`/`DATE_ADDED`, re-reads the row, and retries with an update when the insert did not
 * stick. Whatever the provider does, the repository pins the vault snapshot's date in the catalog,
 * which is the authority the timeline reads.
 */
class VaultRestorer(private val store: VaultRestoreStore) {
    suspend fun restore(entry: VaultEntryEntity, file: File): Outcome<LibraryRestore> {
        val folder = entry.relativePath?.takeIf { it.isNotBlank() } ?: FALLBACK_FOLDER
        val video = entry.kind == 1
        val effectiveTaken =
            entry.dateTakenMillis?.takeIf { it > 0 } ?: entry.sortTakenMillis.takeIf { it > 0 }
        val source =
            store.findExact(entry.sourceUri)
                ?: store.findSameFile(entry.displayName, folder, entry.sizeBytes, video)
        if (source != null) {
            if (store.overwrite(source, entry, file, effectiveTaken)) {
                val dates = verifyDates(source.uri, effectiveTaken, entry)
                return Outcome.Success(
                    LibraryRestore(
                        uri = source.uri,
                        sourceKey = source.uri.substringAfterLast('/'),
                        mode = RestoreMode.ReusedSource,
                        dateResult = dates,
                        note = "reused source ${source.uri}",
                    )
                )
            }
            if (store.deleteRow(source.uri)) {
                val inserted = insert(entry, file, video, effectiveTaken)
                    ?: return Outcome.Failure(LumaError.NoSpace)
                val dates = verifyDates(inserted, effectiveTaken, entry)
                return Outcome.Success(
                    LibraryRestore(
                        uri = inserted,
                        sourceKey = inserted.substringAfterLast('/'),
                        mode = RestoreMode.InsertedCopy,
                        dateResult = dates,
                        note = "source ${source.uri} was not writable; deleted it and inserted one copy",
                    )
                )
            }
            // Reusing is impossible and deleting is refused. Inserting anyway would clone the
            // photo, so the honest outcome is to leave it in Locked and say so.
            Log.i(
                TAG,
                "restore ${entry.mediaId}: source ${source.uri} exists but cannot be replaced; " +
                    "left in Locked",
            )
            return Outcome.Failure(LumaError.AccessRevoked)
        }
        val inserted =
            insert(entry, file, video, effectiveTaken) ?: return Outcome.Failure(LumaError.NoSpace)
        val dates = verifyDates(inserted, effectiveTaken, entry)
        return Outcome.Success(
            LibraryRestore(
                uri = inserted,
                sourceKey = inserted.substringAfterLast('/'),
                mode = RestoreMode.InsertedCopy,
                dateResult = dates,
                note = "source was gone; inserted one copy",
            )
        )
    }

    private suspend fun insert(
        entry: VaultEntryEntity,
        file: File,
        video: Boolean,
        effectiveTaken: Long?,
    ): String? = store.insert(entry, file, effectiveTaken)

    /**
     * The measured failure: the provider reported `datetaken = NULL` after the insert because it
     * owns/derives that column for pending rows. Re-read, then try an explicit update, and report
     * which one actually stuck instead of assuming.
     */
    private suspend fun verifyDates(
        uri: String,
        effectiveTaken: Long?,
        entry: VaultEntryEntity,
    ): RestoreDateResult {
        val afterInsert = store.readDates(uri)
        Log.i(
            TAG,
            "row $uri after write: taken=${afterInsert?.takenMillis} " +
                "added=${afterInsert?.addedSeconds} (snapshot taken=$effectiveTaken " +
                "added=${entry.dateAddedMillis / 1_000})",
        )
        if (effectiveTaken != null && afterInsert?.takenMillis == effectiveTaken) {
            return RestoreDateResult.ProviderKeptInsert
        }
        if (effectiveTaken == null) return RestoreDateResult.SnapshotOnly
        store.updateDates(uri, effectiveTaken, entry.dateAddedMillis, entry.dateModifiedMillis)
        val afterUpdate = store.readDates(uri)
        Log.i(
            TAG,
            "row $uri after date update: taken=${afterUpdate?.takenMillis} " +
                "added=${afterUpdate?.addedSeconds}",
        )
        return if (afterUpdate?.takenMillis == effectiveTaken) {
            RestoreDateResult.ProviderAcceptedUpdate
        } else {
            RestoreDateResult.SnapshotOnly
        }
    }

    companion object {
        private const val TAG = "LumaVault"
        private const val FALLBACK_FOLDER = "Pictures/Luma"
    }
}

package app.luma.core.data.vault

import android.content.Context
import android.util.Log
import androidx.room3.withWriteTransaction
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.VaultMoveResult
import app.luma.core.data.api.VaultRepository
import app.luma.core.data.api.VaultRestoreReport
import app.luma.core.data.api.WriteAttempt
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.VaultDao
import app.luma.core.database.model.MediaEntity
import app.luma.core.database.model.VaultEntryEntity
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.DateSource
import app.luma.core.model.UndoToken
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The one atomic Locked-folder implementation.
 *
 * Crash safety is the four-step protocol in `docs/features/locked-folder.md` §5.6: MOVING row →
 * private file → (hidden bit + READY) in one transaction → source delete. Recovery resolves every
 * window toward "the photo is in exactly one place": a MOVING row is discarded (the source was
 * never touched), a READY row with a pending delete retries the delete or rolls back.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogVaultRepository(
    private val context: Context,
    private val db: LumaDatabase,
    private val gateway: VaultSourceGateway,
    private val undo: UndoRegistry,
    private val clock: Clock,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : VaultRepository {
    private val dao = db.mediaDao()
    private val vault: VaultDao = db.vaultDao()
    private val mutex = Mutex()
    private val tickets = AtomicLong(1_000)
    private val pendingConsent = HashMap<Long, Long>()

    private val dir: File
        get() = File(context.noBackupFilesDir, "locked").apply { mkdirs() }

    override fun observeCount(): Flow<Int> = vault.observeLockedCount()

    override suspend fun moveIn(ids: List<MediaId>): WriteAttempt<VaultMoveResult> =
        withContext(io) {
            mutex.withLock {
                val attempted = linkedSetOf<Long>()
                var skippedVideos = 0
                var lastError: LumaError? = null
                for (id in ids) {
                    val media = dao.byId(id.value) ?: continue
                    if (media.hidden and MediaEntity.HIDDEN_LOCKED != 0) continue
                    if (media.kind == MediaKind.Video.ordinal) {
                        skippedVideos++
                        continue
                    }
                    when (val step = commitOne(media)) {
                        is MoveStep.Moved -> attempted += media.id
                        is MoveStep.Consent -> {
                            attempted += media.id
                            pendingConsent[step.ticket] = media.id
                            return@withLock WriteAttempt.NeedsConsent(
                                step.sender,
                                step.ticket,
                            )
                        }
                        is MoveStep.Failed -> lastError = step.error
                    }
                }
                val token =
                    if (attempted.isEmpty()) null
                    else
                        undo.register(OWNER) {
                            for (id in attempted) restoreInternal(id)
                        }
                if (attempted.isEmpty() && lastError != null && skippedVideos == 0) {
                    WriteAttempt.Failed(lastError)
                } else {
                    WriteAttempt.Completed(VaultMoveResult(attempted.size, skippedVideos, token))
                }
            }
        }

    private sealed interface MoveStep {
        data object Moved : MoveStep

        data class Consent(val sender: android.content.IntentSender, val ticket: Long) : MoveStep

        data class Failed(val error: LumaError) : MoveStep
    }

    /** Steps 1–4 for one photo. Returns only after the photo is in exactly one place. */
    private suspend fun commitOne(media: MediaEntity): MoveStep {
        // A stale entry for this id is not a valid state: resolve it before starting again.
        vault.entry(media.id)?.let { stale ->
            File(dir, stale.fileName).delete()
            vault.delete(media.id)
        }
        val row =
            VaultEntryEntity(
                mediaId = media.id,
                fileName = fileName(media),
                state = VaultEntryEntity.MOVING,
                pendingDelete = 1,
                sourceUri = media.uri,
                relativePath = media.relativePath,
                displayName = media.displayName,
                mimeType = media.mimeType,
                kind = media.kind,
                sizeBytes = media.sizeBytes,
                widthPx = media.widthPx,
                heightPx = media.heightPx,
                orientationDegrees = media.orientationDegrees,
                dateTakenMillis = media.dateTakenMillis,
                dateAddedMillis = media.dateAddedMillis,
                dateModifiedMillis = media.dateModifiedMillis,
                sortTakenMillis = media.sortTakenMillis,
                dayTaken = media.dayTaken,
                revision = media.revision,
                sourceId = media.sourceId,
                folderId = media.folderId,
                lockedAtMillis = clock.now(),
            )
        db.withWriteTransaction { vault.insert(row) }
        val final = File(dir, row.fileName)
        val temp = File(dir, ".${row.fileName}.part")
        val copied = gateway.copyToPrivate(media.uri, temp)
        if (copied is Outcome.Failure) {
            temp.delete()
            vault.delete(media.id)
            return MoveStep.Failed(copied.error)
        }
        if (!temp.renameTo(final)) {
            temp.delete()
            vault.delete(media.id)
            return MoveStep.Failed(LumaError.Io("could not store the photo"))
        }
        // Commit point: the row leaves the library and enters Locked in one transaction.
        db.withWriteTransaction {
            dao.setHiddenBit(listOf(media.id), MediaEntity.HIDDEN_LOCKED)
            vault.update(row.copy(state = VaultEntryEntity.READY))
        }
        return when (val deletion = gateway.deleteSource(media.uri, tickets.getAndIncrement())) {
            is WriteAttempt.Completed -> {
                vault.update(row.copy(state = VaultEntryEntity.READY, pendingDelete = 0))
                MoveStep.Moved
            }
            is WriteAttempt.NeedsConsent -> MoveStep.Consent(deletion.intentSender, deletion.ticket)
            is WriteAttempt.Failed -> {
                rollback(media.id, final)
                MoveStep.Failed(deletion.error)
            }
        }
    }

    override suspend fun onMoveConsent(
        ticket: Long,
        granted: Boolean,
    ): WriteAttempt<VaultMoveResult> =
        withContext(io) {
            mutex.withLock {
                val mediaId =
                    pendingConsent.remove(ticket)
                        ?: return@withLock WriteAttempt.Failed(LumaError.NotFound)
                val entry = vault.entry(mediaId)
                if (entry == null) return@withLock WriteAttempt.Failed(LumaError.NotFound)
                if (!granted) {
                    rollback(mediaId, File(dir, entry.fileName))
                    return@withLock WriteAttempt.Completed(VaultMoveResult(0, 0, null))
                }
                when (val deletion = gateway.deleteSource(entry.sourceUri, ticket)) {
                    is WriteAttempt.Completed -> {
                        vault.update(entry.copy(pendingDelete = 0))
                        val token = undo.register(OWNER) { restoreInternal(mediaId) }
                        WriteAttempt.Completed(VaultMoveResult(1, 0, token))
                    }
                    is WriteAttempt.NeedsConsent -> {
                        pendingConsent[deletion.ticket] = mediaId
                        WriteAttempt.NeedsConsent(deletion.intentSender, deletion.ticket)
                    }
                    is WriteAttempt.Failed -> {
                        rollback(mediaId, File(dir, entry.fileName))
                        WriteAttempt.Failed(deletion.error)
                    }
                }
            }
        }

    override suspend fun moveOut(ids: List<MediaId>): Outcome<Int> =
        withContext(io) {
            mutex.withLock {
                var moved = 0
                for (id in ids) {
                    when (restoreInternal(id.value)) {
                        is Outcome.Success -> moved++
                        is Outcome.Failure -> Unit
                    }
                }
                Outcome.Success(moved)
            }
        }

    override suspend fun delete(ids: List<MediaId>): Outcome<Int> =
        withContext(io) {
            mutex.withLock {
                var deleted = 0
                for (id in ids) {
                    val entry = vault.entry(id.value) ?: continue
                    try {
                        db.withWriteTransaction {
                            vault.delete(id.value)
                            dao.deleteByIds(listOf(id.value))
                        }
                        File(dir, entry.fileName).delete()
                        deleted++
                    } catch (e: IOException) {
                        return@withLock Outcome.Failure(LumaError.Io(e.message))
                    }
                }
                Outcome.Success(deleted)
            }
        }

    override suspend fun undo(token: UndoToken): Outcome<Unit> =
        withContext(io) { undo.undo(OWNER, token) }

    override suspend fun prepareShare(ids: List<MediaId>): Outcome<List<String>> =
        withContext(io) {
            val out = ArrayList<String>(ids.size)
            for (id in ids) {
                val entry = vault.entry(id.value) ?: continue
                val source = File(dir, entry.fileName)
                if (!source.isFile) continue
                val target = File(shareDir(), "${entry.mediaId}-${clock.now()}.${extension(entry)}")
                try {
                    source.copyTo(target, overwrite = true)
                    out += target.absolutePath
                } catch (e: IOException) {
                    target.delete()
                    return@withContext Outcome.Failure(LumaError.Io(e.message))
                }
            }
            Outcome.Success(out)
        }

    override suspend fun purgeShareCache() =
        withContext(io) {
            shareDir().listFiles()?.forEach { it.delete() }
            Unit
        }

    /**
     * The permanent, non-UI recovery path. A locked folder whose door is broken must never be a
     * one-way trip: this puts every committed entry back into the library and discards the
     * half-moved ones, then says exactly what happened in logcat.
     */
    override suspend fun restoreAll(): VaultRestoreReport =
        withContext(io) {
            mutex.withLock {
                var restored = 0
                var reused = 0
                var discarded = 0
                var failed = 0
                val details = ArrayList<String>()
                for (entry in vault.all()) {
                    if (entry.state == VaultEntryEntity.MOVING) {
                        // The source was never touched, so discarding the row and file is lossless.
                        rollback(entry.mediaId, File(dir, entry.fileName))
                        discarded++
                        details += "discarded MOVING ${entry.mediaId} ${entry.displayName}"
                        continue
                    }
                    when (val outcome = restoreInternal(entry.mediaId)) {
                        is Outcome.Success -> {
                            val restore = outcome.value
                            restored++
                            if (restore.mode == RestoreMode.ReusedSource) reused++
                            details +=
                                "restored ${entry.mediaId} ${entry.displayName} -> " +
                                    "${entry.relativePath ?: "Pictures/Luma"} " +
                                    "(${restore.mode.logName}, ${restore.dateResult.logName}; " +
                                    "${restore.note})"
                        }
                        is Outcome.Failure -> {
                            failed++
                            details +=
                                "left in Locked ${entry.mediaId} ${entry.displayName}: " +
                                    outcome.error
                        }
                    }
                }
                details.forEach { Log.i(TAG, it) }
                Log.i(
                    TAG,
                    "VAULT_RESTORE done: restored=$restored reused=$reused " +
                        "discarded=$discarded failed=$failed",
                )
                VaultRestoreReport(restored, discarded, failed, details, reused)
            }
        }

    /**
     * Restores one photo without the confirmation UI. The library row keeps the catalog id (and
     * therefore the user's sense of the same photo); its dates are re-applied from the vault
     * snapshot and pinned, so a later MediaStore scan cannot move it to the restore day.
     */
    private suspend fun restoreInternal(mediaId: Long): Outcome<LibraryRestore> {
        val entry = vault.entry(mediaId) ?: return Outcome.Failure(LumaError.NotFound)
        val file = File(dir, entry.fileName)
        if (!file.isFile) return Outcome.Failure(LumaError.NotFound)
        val restore =
            when (val restored = gateway.restoreToLibrary(entry, file)) {
                is Outcome.Success -> restored.value
                is Outcome.Failure -> return Outcome.Failure(restored.error)
            }
        val media = dao.byId(mediaId)
        db.withWriteTransaction {
            if (media != null) {
                // A re-scanned source can already have its own catalog row. Merge it into the
                // vaulted identity before the source key changes, so exactly one row remains.
                val merged = dao.deleteOtherWithKey(entry.sourceId, restore.sourceKey, mediaId)
                if (merged > 0) {
                    Log.i(
                        TAG,
                        "restore ${entry.mediaId}: merged $merged duplicate catalog row(s) " +
                            "for source ${restore.sourceKey}",
                    )
                }
                dao.update(
                    listOf(
                        media.copy(
                            uri = restore.uri,
                            sourceItemKey = restore.sourceKey,
                            revision = media.revision + 1,
                            hidden = media.hidden and MediaEntity.HIDDEN_LOCKED.inv(),
                            accessible = 1,
                            // The vault snapshot is the authority, not MediaProvider.
                            dateTakenMillis = entry.dateTakenMillis,
                            dateAddedMillis = entry.dateAddedMillis,
                            dateModifiedMillis = entry.dateModifiedMillis,
                            sortTakenMillis = entry.sortTakenMillis,
                            dateSource = DateSource.VaultRestore.ordinal,
                            dayTaken = entry.dayTaken,
                            exifPending = 0,
                        )
                    )
                )
            }
            vault.delete(mediaId)
        }
        file.delete()
        return Outcome.Success(restore)
    }

    /** Returns the photo to the library: the only state after a failed commit/delete. */
    private suspend fun rollback(mediaId: Long, file: File) {
        db.withWriteTransaction {
            dao.clearHiddenBit(listOf(mediaId), MediaEntity.HIDDEN_LOCKED)
            vault.delete(mediaId)
        }
        file.delete()
        File(dir, ".${file.name}.part").delete()
    }

    override suspend fun recover() =
        withContext(io) {
            mutex.withLock {
                // MOVING was never committed: the source was untouched, so discarding is lossless.
                for (entry in vault.withState(VaultEntryEntity.MOVING)) {
                    rollback(entry.mediaId, File(dir, entry.fileName))
                }
                // READY but the source delete never confirmed. Retry; on any non-success restore
                // the photo to the library rather than claiming it is hidden.
                for (entry in
                    vault.all().filter {
                        it.state == VaultEntryEntity.READY && it.pendingDelete == 1
                    }) {
                    val deletion = gateway.deleteSource(entry.sourceUri, tickets.getAndIncrement())
                    if (deletion is WriteAttempt.Completed) {
                        vault.update(entry.copy(pendingDelete = 0))
                    } else {
                        rollback(entry.mediaId, File(dir, entry.fileName))
                    }
                }
                // Orphan private files (a kill between rename and the commit row) are not reachable
                // from any row and are safe to remove once at start.
                val known = vault.all().mapTo(HashSet()) { it.fileName }
                dir.listFiles()?.forEach { file ->
                    if (file.name.startsWith(".") || file.name !in known) file.delete()
                }
                Unit
            }
        }

    private fun shareDir(): File = File(context.cacheDir, "locked-share").apply { mkdirs() }

    private fun extension(entry: VaultEntryEntity): String =
        entry.fileName.substringAfterLast('.', "").ifBlank { "bin" }

    private fun fileName(media: MediaEntity): String {
        val ext =
            media.displayName.substringAfterLast('.', "").ifBlank {
                when (media.mimeType.substringAfter('/', "")) {
                    "jpeg" -> "jpg"
                    "quicktime" -> "mov"
                    else -> media.mimeType.substringAfter('/', "bin").ifBlank { "bin" }
                }
            }
        return "${media.id}-${media.revision}.$ext"
    }

    private companion object {
        const val OWNER = "vault"
        const val TAG = "LumaVault"
    }
}

package app.luma.core.data.library

import androidx.room3.withWriteTransaction
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.WriteAttempt
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.bindChunks
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.TrashRow
import app.luma.core.database.model.MediaEntity
import app.luma.core.database.model.SourceEntity
import app.luma.core.database.model.TrashEntity
import app.luma.core.media.mediastore.MediaStoreWriter
import app.luma.core.media.mediastore.StoreWrite
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.SourceId
import app.luma.core.model.SourceKind
import app.luma.core.model.TrashItem
import app.luma.core.model.UndoToken
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Trash over MediaStore's system trash (Android 11+, `createTrashRequest`) with a Gallery-managed
 * trash for everything else (Android 10, synthetic and future non-MediaStore sources).
 *
 * Retention: Gallery-managed items expire after the user's `library.trash_days` (read at trash
 * time); MediaStore items follow Android's own 30-day trash, which Gallery cannot change. The
 * setting therefore describes a policy the deletion path actually applies.
 *
 * Optimistic: [trash] hides the rows (`media.hidden` Trash bit) and writes the mirror row in one
 * transaction *before* asking for consent, so the items leave All, Folders and Search at once. A
 * denied consent puts them back exactly. Consent tickets live in memory: a process death while the
 * system dialog is open leaves an unconfirmed mirror row, which sync resolves (the item is still
 * reported by MediaStore, so it is restored after a grace period).
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogTrashRepository(
    private val db: LumaDatabase,
    private val writer: MediaStoreWriter,
    private val undo: UndoRegistry,
    private val clock: Clock,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    private val settings: SettingsStore,
) : TrashRepository {
    private val mediaDao = db.mediaDao()
    private val libraryDao = db.libraryDao()
    private val sourceDao = db.sourceDao()

    private sealed interface Pending {
        val ids: List<Long>

        class Trash(override val ids: List<Long>, val all: List<Long>, val token: UndoToken) :
            Pending

        class Restore(override val ids: List<Long>) : Pending

        class Delete(override val ids: List<Long>) : Pending

        /** Android 10: per-item RecoverableSecurityException; [remaining] are retried on grant. */
        class DeleteLegacy(override val ids: List<Long>) : Pending
    }

    private val tickets = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, Pending>()

    override fun observeTrash(): Flow<List<TrashItem>> =
        libraryDao
            .observeTrash()
            .map { rows -> rows.map { it.toModel() } }
            .distinctUntilChanged()
            .flowOn(io)

    override fun observeCount(): Flow<Int> = libraryDao.observeTrashCount().distinctUntilChanged()

    override suspend fun trash(ids: List<MediaId>): WriteAttempt<UndoToken> =
        withContext(io) {
            val rows =
                load(ids).filter {
                    it.accessible == 1 && (it.hidden and MediaEntity.HIDDEN_TRASHED) == 0
                }
            if (rows.isEmpty()) return@withContext WriteAttempt.Completed(undo.register(OWNER) {})
            val sources = sourcesById()
            val now = clock.now()
            val system = rows.filter { isSystem(sources[it.sourceId]) }
            val systemIds = system.mapTo(HashSet(system.size * 2)) { it.id }
            val all = rows.map { it.id }
            // Gallery-managed trash obeys the user's "Keep deleted items for" setting; MediaStore's
            // own trash is run by Android for 30 days and Gallery cannot change it.
            settings.awaitLoaded()
            val galleryRetentionMs =
                settings.observe(SettingKeys.LibraryTrashDays).value.coerceIn(1, 365) * DAY_MS
            val mirror = rows.map { r ->
                val system = r.id in systemIds
                TrashEntity(
                    mediaId = r.id,
                    sourceId = r.sourceId,
                    originalRelativePath = r.relativePath,
                    trashedAtMillis = now,
                    expiresAtMillis = now + if (system) SYSTEM_RETENTION_MS else galleryRetentionMs,
                    system = system,
                    confirmed = !system,
                )
            }
            db.withWriteTransaction {
                for (chunk in all.bindChunks()) mediaDao.setHiddenBit(
                    chunk,
                    MediaEntity.HIDDEN_TRASHED,
                )
                // 900 rows per statement keeps every build under SQLite's bind-variable budget.
                for (chunk in mirror.bindChunks()) libraryDao.upsertTrash(chunk)
            }
            val token = undo.register(OWNER) { untrash(all) }
            if (system.isEmpty()) return@withContext WriteAttempt.Completed(token)
            try {
                val sender = writer.trashRequest(system.map { it.uri }, trashed = true)
                WriteAttempt.NeedsConsent(
                    sender,
                    ticket(Pending.Trash(system.map { it.id }, all, token)),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                // The provider refused to build the request (unknown URIs): roll back.
                undo.discard(token)
                revertTrash(all)
                WriteAttempt.Failed(LumaError.Io(e.message))
            }
        }

    override suspend fun restore(ids: List<MediaId>): WriteAttempt<Unit> =
        withContext(io) {
            val rows = trashRows(ids)
            if (rows.isEmpty()) return@withContext WriteAttempt.Completed(Unit)
            val (system, managed) = rows.partition { it.system }
            if (managed.isNotEmpty()) clearTrash(managed.map { it.mediaId })
            if (system.isEmpty()) return@withContext WriteAttempt.Completed(Unit)
            val uris = uris(system.map { it.mediaId })
            try {
                WriteAttempt.NeedsConsent(
                    writer.trashRequest(uris, trashed = false),
                    ticket(Pending.Restore(system.map { it.mediaId })),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                WriteAttempt.Failed(LumaError.Io(e.message))
            }
        }

    override suspend fun deleteForever(ids: List<MediaId>): WriteAttempt<Unit> =
        withContext(io) { deleteRows(trashRows(ids)) }

    override suspend fun empty(): WriteAttempt<Unit> =
        withContext(io) {
            val all = libraryDao.allTrashIds()
            val rows = all.bindChunks().flatMap { libraryDao.trashRows(it) }
            deleteRows(rows)
        }

    private suspend fun deleteRows(rows: List<TrashEntity>): WriteAttempt<Unit> {
        if (rows.isEmpty()) return WriteAttempt.Completed(Unit)
        val sources = sourcesById()
        val (system, managed) = rows.partition { it.system }
        // Gallery-managed rows of non-MediaStore sources (synthetic) have no file to delete.
        val (storeManaged, catalogOnly) =
            managed.partition { sources[it.sourceId]?.kind == SourceKind.MediaStore.ordinal }
        if (catalogOnly.isNotEmpty()) deleteCatalog(catalogOnly.map { it.mediaId })
        if (storeManaged.isNotEmpty()) {
            val needs = legacyDelete(storeManaged.map { it.mediaId })
            if (needs != null) return needs
        }
        if (system.isEmpty()) return WriteAttempt.Completed(Unit)
        return try {
            WriteAttempt.NeedsConsent(
                writer.deleteRequest(uris(system.map { it.mediaId })),
                ticket(Pending.Delete(system.map { it.mediaId })),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            WriteAttempt.Failed(LumaError.Io(e.message))
        }
    }

    /**
     * Android 10 (no system trash): deletes files one by one. The first item that needs consent
     * returns its sender; the rest are retried after the grant.
     */
    private suspend fun legacyDelete(ids: List<Long>): WriteAttempt<Unit>? {
        val rows = load(ids.map(::MediaId)).associateBy { it.id }
        val gone = ArrayList<Long>()
        for ((index, id) in ids.withIndex()) {
            val row = rows[id]
            if (row == null) {
                gone += id
                continue
            }
            when (val r = writer.delete(row.uri)) {
                StoreWrite.Done,
                StoreWrite.NotFound -> gone += id
                is StoreWrite.NeedsConsent -> {
                    deleteCatalog(gone)
                    return WriteAttempt.NeedsConsent(
                        r.intentSender,
                        ticket(Pending.DeleteLegacy(ids.subList(index, ids.size).toList())),
                    )
                }
                is StoreWrite.Failed -> Unit
            }
        }
        deleteCatalog(gone)
        return null
    }

    override suspend fun onConsentResult(ticket: Long, granted: Boolean): WriteAttempt<UndoToken?> =
        withContext(io) {
            val op =
                pending.remove(ticket) ?: return@withContext WriteAttempt.Failed(LumaError.NotFound)
            when (op) {
                is Pending.Trash ->
                    if (granted) {
                        for (chunk in op.ids.bindChunks()) libraryDao.confirmTrash(chunk)
                        WriteAttempt.Completed(op.token)
                    } else {
                        undo.discard(op.token)
                        revertTrash(op.all)
                        WriteAttempt.Completed(null)
                    }
                is Pending.Restore -> {
                    if (granted) clearTrash(op.ids)
                    WriteAttempt.Completed(null)
                }
                is Pending.Delete -> {
                    if (granted) deleteCatalog(op.ids)
                    WriteAttempt.Completed(null)
                }
                is Pending.DeleteLegacy ->
                    if (!granted) {
                        WriteAttempt.Completed(null)
                    } else {
                        when (val next = legacyDelete(op.ids)) {
                            null -> WriteAttempt.Completed(null)
                            is WriteAttempt.NeedsConsent -> next
                            is WriteAttempt.Failed -> next
                            is WriteAttempt.Completed -> WriteAttempt.Completed(null)
                        }
                    }
            }
        }

    override suspend fun undo(token: UndoToken): Outcome<Unit> =
        withContext(io) { undo.undo(OWNER, token) }

    /**
     * Undo of [trash]. Gallery-managed rows come back at once; system-trash rows are untrashed with
     * a direct write, which MediaStore allows for items Gallery owns or after a granted request. A
     * foreign item without "Media management" access stays in Trash (`AccessRevoked`), because
     * `undo` cannot show a consent dialog (see IMPLEMENTATION_NOTES.md).
     */
    private suspend fun untrash(ids: List<Long>) {
        val rows = ids.bindChunks().flatMap { libraryDao.trashRows(it) }
        val back = ArrayList<Long>()
        var blocked = false
        val media =
            load(rows.filter { it.system }.map { MediaId(it.mediaId) }).associateBy { it.id }
        for (row in rows) {
            if (!row.system || !row.confirmed) {
                back += row.mediaId
                continue
            }
            val uri = media[row.mediaId]?.uri ?: continue
            when (writer.setTrashed(uri, trashed = false)) {
                StoreWrite.Done -> back += row.mediaId
                StoreWrite.NotFound -> Unit
                is StoreWrite.NeedsConsent,
                is StoreWrite.Failed -> blocked = true
            }
        }
        clearTrash(back)
        if (blocked) throw SecurityException("restore needs consent")
    }

    private suspend fun revertTrash(ids: List<Long>) = clearTrash(ids)

    private suspend fun clearTrash(ids: List<Long>) {
        if (ids.isEmpty()) return
        db.withWriteTransaction {
            for (chunk in ids.bindChunks()) {
                mediaDao.clearHiddenBit(chunk, MediaEntity.HIDDEN_TRASHED)
                libraryDao.deleteTrash(chunk)
            }
        }
    }

    private suspend fun deleteCatalog(ids: List<Long>) {
        if (ids.isEmpty()) return
        // The cascade trigger removes the mirror row and every side row.
        db.withWriteTransaction { for (chunk in ids.bindChunks()) mediaDao.deleteByIds(chunk) }
    }

    /**
     * Expiry: the platform purges system-trash items itself (30 days on Android 11+); Gallery drops
     * their catalog rows. Gallery-managed rows expire at `trashedAt + library.trash_days` and
     * delete their file when possible (owned items); others stay hidden until the user empties
     * Trash.
     */
    suspend fun purgeExpired(): Int =
        withContext(io) {
            var purged = 0
            val sources = sourcesById()
            while (true) {
                val expired = libraryDao.expiredTrash(clock.now(), PURGE_PAGE)
                if (expired.isEmpty()) break
                val drop = ArrayList<Long>()
                val keep = ArrayList<Long>()
                for (row in expired) {
                    when {
                        row.system -> drop += row.mediaId
                        sources[row.sourceId]?.kind != SourceKind.MediaStore.ordinal ->
                            drop += row.mediaId
                        else -> {
                            val uri = load(listOf(MediaId(row.mediaId))).firstOrNull()?.uri
                            when (if (uri == null) StoreWrite.NotFound else writer.delete(uri)) {
                                StoreWrite.Done,
                                StoreWrite.NotFound -> drop += row.mediaId
                                else -> keep += row.mediaId
                            }
                        }
                    }
                }
                deleteCatalog(drop)
                purged += drop.size
                // Rows that could not be purged move their expiry forward so the page advances.
                if (keep.isNotEmpty()) {
                    val now = clock.now()
                    val rows = keep.bindChunks().flatMap { libraryDao.trashRows(it) }
                    libraryDao.upsertTrash(rows.map { it.copy(expiresAtMillis = now + RETRY_MS) })
                }
                if (expired.size < PURGE_PAGE) break
            }
            purged
        }

    private fun ticket(op: Pending): Long {
        val t = tickets.getAndIncrement()
        pending[t] = op
        return t
    }

    private suspend fun load(ids: List<MediaId>): List<MediaEntity> =
        ids.map { it.value }.bindChunks().flatMap { mediaDao.byIds(it) }

    private suspend fun trashRows(ids: List<MediaId>): List<TrashEntity> =
        ids.map { it.value }.bindChunks().flatMap { libraryDao.trashRows(it) }

    private suspend fun uris(ids: List<Long>): List<String> =
        ids.bindChunks().flatMap { chunk -> mediaDao.byIds(chunk).map { it.uri } }

    private suspend fun sourcesById(): Map<Long, SourceEntity> =
        sourceDao.all().associateBy { it.id }

    private fun isSystem(source: SourceEntity?): Boolean =
        source != null && source.kind == SourceKind.MediaStore.ordinal && writer.supportsSystemTrash

    private fun TrashRow.toModel() =
        TrashItem(
            mediaId = MediaId(mediaId),
            sourceId = SourceId(sourceId),
            uri = uri,
            displayName = displayName,
            kind = if (kind == 1) MediaKind.Video else MediaKind.Image,
            revision = revision,
            orientationDegrees = orientationDegrees,
            durationMillis = durationMillis ?: 0L,
            originalRelativePath = originalRelativePath,
            trashedAtMillis = trashedAtMillis,
            expiresAtMillis = expiresAtMillis,
        )

    private companion object {
        const val OWNER = "trash"
        const val DAY_MS = 24L * 60 * 60 * 1000

        /** Android's own trash keeps MediaStore items for 30 days; Gallery cannot change it. */
        const val SYSTEM_RETENTION_MS = 30L * DAY_MS
        const val RETRY_MS = DAY_MS
        const val PURGE_PAGE = 200
    }
}

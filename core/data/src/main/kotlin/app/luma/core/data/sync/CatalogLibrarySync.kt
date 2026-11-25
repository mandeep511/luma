package app.luma.core.data.sync

import android.content.Context
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.Outcome
import app.luma.core.data.CatalogVersion
import app.luma.core.data.LibraryStatus
import app.luma.core.data.LibrarySync
import app.luma.core.data.library.CatalogTrashRepository
import app.luma.core.data.library.MoveEngine
import app.luma.core.data.ml.MlResultsBridge
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.KvEntity
import app.luma.core.database.model.SourceEntity
import app.luma.core.media.MediaChangeObserver
import app.luma.core.media.MediaPermissions
import app.luma.core.media.SyncToken
import app.luma.core.media.date.ExifDateReader
import app.luma.core.media.mediastore.MediaStoreVolumeAdapter
import app.luma.core.media.mediastore.MediaStoreVolumes
import app.luma.core.media.mediastore.MediaStoreWriter
import app.luma.core.media.synthetic.SyntheticMediaSource
import app.luma.core.model.Capabilities
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.Source
import app.luma.core.model.SourceAccess
import app.luma.core.model.SourceId
import app.luma.core.model.SourceKind
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Orchestrates MediaStore volumes (and the optional synthetic fixture) into the catalog.
 *
 * - One worker, one pass at a time; requests arriving during a pass coalesce into one follow-up.
 * - ContentObserver bursts are debounced (camera bursts, bulk imports and mass deletes collapse).
 * - Per volume: unchanged version and generation is a cheap no-op plus a deletion count check; a
 *   new generation is an incremental read; a new version, a changed grant or a first run is a full
 *   scan with reconciliation.
 * - Scope is never truth: a revoked grant or a detached card hides rows, it never deletes them.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogLibrarySync(
    private val context: Context,
    private val db: LumaDatabase,
    private val volumes: MediaStoreVolumes,
    private val permissions: MediaPermissions,
    private val observer: MediaChangeObserver,
    exifReader: ExifDateReader,
    private val writer: MediaStoreWriter,
    private val moves: MoveEngine,
    private val trash: CatalogTrashRepository,
    private val mlResults: MlResultsBridge,
    private val mlGateway: app.luma.core.data.ml.MlGateway,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    @ApplicationScope private val scope: CoroutineScope,
) : LibrarySync {
    private val sourceDao = db.sourceDao()
    private val mutex = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val started = AtomicBoolean(false)
    private val analysisChanges = Channel<List<Long>>(Channel.UNLIMITED)

    private val _version = MutableStateFlow(CatalogVersion.Initial)
    override val version: StateFlow<CatalogVersion> = _version.asStateFlow()

    private val _status = MutableStateFlow(LibraryStatus.Unknown.copy(access = permissions.level()))
    override val status: StateFlow<LibraryStatus> = _status.asStateFlow()

    override val requestedPermissions: Array<String>
        get() = MediaPermissions.requested

    private val syncer =
        SourceSyncer(
            db,
            exifReader,
            System::currentTimeMillis,
            onAnalysisChanged = { ids ->
                analysisChanges.trySend(ids)
            },
        ) { mutation ->
            _version.update { v ->
                val next = v.counter + 1
                CatalogVersion(next, if (mutation) next else v.lastMutation)
            }
        }

    @OptIn(FlowPreview::class)
    override fun start() {
        if (!started.compareAndSet(false, true)) return
        mlResults.start()
        scope.launch(io) {
            // MediaStore's ContentObserver (debounced) is the new-photo path: sync writes the
            // catalog row, then analysisChanges names the new/changed ids. enqueueChangedMedia
            // re-checks AI folder scope, so a new photo in a folder turned off stays in the library
            // but is not queued; the same delivery drives People's automatic maintenance.
            for (ids in analysisChanges) {
                try {
                    mlGateway.enqueueChangedMedia(ids.map { app.luma.core.model.MediaId(it) })
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.w("LumaIndex", "Could not queue changed media", error)
                }
            }
        }
        // Durable moves interrupted by process death finish first (never losing a source).
        scope.launch(io) { moves.recover() }
        scope.launch(io) { for (request in requests) runPass() }
        scope.launch { observer.changes.debounce(OBSERVER_DEBOUNCE).collect { requestSync() } }
        requestSync()
    }

    override fun requestSync() {
        requests.trySend(Unit)
    }

    override fun refreshAccess() {
        val level = permissions.level()
        if (level != _status.value.access) {
            _status.update { it.copy(access = level) }
            requestSync()
        }
    }

    override suspend fun seedSynthetic(count: Int) =
        withContext(io) {
            mutex.withLock {
                _status.update { it.copy(syncing = true) }
                try {
                    val existing = sourceDao.find(SourceKind.Synthetic.ordinal, SYNTHETIC)
                    if (existing != null) {
                        syncer.deleteSource(existing.id)
                        sourceDao.delete(existing.id)
                    }
                    val zone = ZoneId.systemDefault()
                    val id =
                        sourceDao.insert(
                            SourceEntity(
                                kind = SourceKind.Synthetic.ordinal,
                                locator = SYNTHETIC,
                                displayName = "Sample library",
                                access = SourceAccess.Full.ordinal,
                                removable = false,
                                syncVersion = null,
                                syncGeneration = -1,
                                zoneId = zone.id,
                                lastSyncMillis = System.currentTimeMillis(),
                            )
                        )
                    val adapter =
                        SyntheticMediaSource(
                            count = count,
                            sourceId = SourceId(id),
                            anchorMillis = System.currentTimeMillis(),
                        )
                    syncer.fullScan(
                        adapter,
                        id,
                        zone,
                        deleteMissing = true,
                        exifEligible = false,
                        batchSize = SYNTHETIC_BATCH,
                    )
                } finally {
                    _status.update { it.copy(syncing = false) }
                }
                Unit
            }
        }

    override suspend fun clearSynthetic() =
        withContext(io) {
            mutex.withLock {
                val existing = sourceDao.find(SourceKind.Synthetic.ordinal, SYNTHETIC)
                if (existing != null) {
                    syncer.deleteSource(existing.id)
                    sourceDao.delete(existing.id)
                }
            }
        }

    private suspend fun runPass() = mutex.withLock {
        val level = permissions.level()
        _status.update { it.copy(access = level, syncing = true) }
        var unavailable = 0
        var complete = true
        try {
            val zone = ZoneId.systemDefault()
            val known = sourceDao.all().filter { it.kind == SourceKind.MediaStore.ordinal }
            if (level == MediaAccessLevel.None) {
                for (row in known) {
                    syncer.hideSource(row.id)
                    sourceDao.update(row.copy(access = SourceAccess.Revoked.ordinal))
                }
            } else {
                val attached = volumes.attached()
                val attachedNames = attached.mapTo(HashSet()) { it.name }
                for (row in known) {
                    if (row.locator !in attachedNames) {
                        syncer.hideSource(row.id)
                        sourceDao.update(row.copy(access = SourceAccess.Disconnected.ordinal))
                        if (row.removable) unavailable++
                    }
                }
                for (volume in attached) {
                    val row =
                        known.firstOrNull { it.locator == volume.name }
                            ?: insertVolume(volume.name, volume.description, volume.removable)
                    complete = syncVolume(row, level, zone) && complete
                }
                backfillFoldersOnce()
                syncer.backfillExif(zone)
                trash.purgeExpired()
            }
        } finally {
            _status.update {
                it.copy(
                    syncing = false,
                    discoveryComplete = it.discoveryComplete || complete,
                    unavailableSources = unavailable,
                )
            }
        }
    }

    /** Rows from catalog v1 have no folder yet; one paged pass after the upgrade assigns them. */
    private suspend fun backfillFoldersOnce() {
        val kv = db.searchDao()
        if (kv.kv(FOLDERS_BACKFILLED) != null) return
        syncer.backfillFolders()
        kv.putKv(KvEntity(FOLDERS_BACKFILLED, "1"))
    }

    /** Returns false when the volume could not be read completely this pass. */
    private suspend fun syncVolume(
        row: SourceEntity,
        level: MediaAccessLevel,
        zone: ZoneId,
    ): Boolean {
        val access = if (level == MediaAccessLevel.Full) SourceAccess.Full else SourceAccess.Partial
        val adapter = MediaStoreVolumeAdapter(context, row.toSource(access), io)
        val token = adapter.syncToken() ?: return false
        if (row.zoneId != null && row.zoneId != zone.id) syncer.restampDays(row.id, zone)
        val fullAccess = level == MediaAccessLevel.Full
        val needsFull =
            row.lastSyncMillis == 0L ||
                row.syncVersion != token.version ||
                row.access != access.ordinal
        val systemTrash = writer.supportsSystemTrash
        val outcome =
            if (needsFull) {
                syncer.fullScan(
                    adapter,
                    row.id,
                    zone,
                    fullAccess,
                    exifEligible = true,
                    systemTrash = systemTrash,
                )
            } else {
                val since = SyncToken(row.locator, row.syncVersion.orEmpty(), row.syncGeneration)
                syncer.incremental(
                    adapter,
                    since,
                    row.id,
                    zone,
                    fullAccess,
                    exifEligible = true,
                    systemTrash = systemTrash,
                )
                    ?: syncer.fullScan(
                        adapter,
                        row.id,
                        zone,
                        fullAccess,
                        exifEligible = true,
                        systemTrash = systemTrash,
                    )
            }
        return when (outcome) {
            is Outcome.Success -> {
                sourceDao.update(
                    row.copy(
                        access = access.ordinal,
                        syncVersion = token.version,
                        syncGeneration = token.generation,
                        zoneId = zone.id,
                        lastSyncMillis = System.currentTimeMillis(),
                    )
                )
                true
            }
            is Outcome.Failure -> {
                if (SourceSyncer.isScopeLoss(outcome.error)) {
                    syncer.hideSource(row.id)
                    sourceDao.update(row.copy(access = SourceAccess.Disconnected.ordinal))
                }
                false
            }
        }
    }

    private suspend fun insertVolume(name: String, description: String, removable: Boolean) =
        SourceEntity(
                kind = SourceKind.MediaStore.ordinal,
                locator = name,
                displayName = description,
                access = SourceAccess.Full.ordinal,
                removable = removable,
                syncVersion = null,
                syncGeneration = -1,
                zoneId = null,
                lastSyncMillis = 0,
            )
            .let { it.copy(id = sourceDao.insert(it)) }

    private fun SourceEntity.toSource(access: SourceAccess) =
        Source(
            id = SourceId(id),
            kind = SourceKind.MediaStore,
            displayName = displayName,
            locator = locator,
            access = access,
            capabilities = Capabilities.Read + Capabilities.Thumbnail,
        )

    private companion object {
        const val SYNTHETIC = SyntheticMediaSource.LOCATOR
        const val SYNTHETIC_BATCH = 2_000
        const val FOLDERS_BACKFILLED = "catalog.folders.backfilled.v2"
        val OBSERVER_DEBOUNCE = 400.milliseconds
    }
}

package app.luma.core.data.ml

import androidx.room3.withWriteTransaction
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.search.DocumentClassifier
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.util.Clock
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.MediaObjectEntity
import app.luma.core.database.model.MediaTextEntity
import app.luma.core.ml.work.IndexResultAccess
import app.luma.core.model.AnalysisVersions
import app.luma.core.model.ObjectRecord
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Commits results the ML runtime produces in bulk into the catalog: image vectors into the semantic
 * index, OCR text into `media_text` + `media_fts`, object labels into `media_objects`, faces into
 * People (consent-gated there). One transaction per delivered batch; started once by library sync.
 * Runs on IO in the application scope; nothing reaches the main thread.
 *
 * Every commit re-checks visibility, the source revision and consent *inside* the transaction, so a
 * result that raced a delete, hide or file change is dropped rather than resurrected. Replays after
 * a cursor restart are idempotent: an identical row is not rewritten, and an empty OCR read clears
 * older text instead of storing a placeholder.
 */
@Inject
@SingleIn(AppScope::class)
class MlResultsBridge(
    private val db: LumaDatabase,
    private val ml: MlGateway,
    private val index: FlatVectorIndex,
    private val people: CatalogPeopleRepository,
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    private val settings: app.luma.core.preferences.SettingsStore,
) {
    private val documents = DocumentClassifier(db, ml, index)
    // Vector publication is independent of query-model warmup and document scoring.
    private val documentWake = Channel<Unit>(Channel.CONFLATED)
    private val pendingDocuments = LinkedHashSet<Long>()
    private var documentBackfill = true

    private fun requestDocuments(ids: List<Long>) {
        if (ids.isEmpty()) return
        synchronized(pendingDocuments) {
            if (!documentBackfill) {
                pendingDocuments.addAll(ids)
                if (pendingDocuments.size > 4_096) {
                    pendingDocuments.clear()
                    documentBackfill = true
                }
            }
        }
        documentWake.trySend(Unit)
    }

    private suspend fun classifyPendingDocuments() {
        val (backfill, ids) =
            synchronized(pendingDocuments) {
                (documentBackfill to pendingDocuments.toList()).also {
                    documentBackfill = false
                    pendingDocuments.clear()
                }
            }
        var finished = false
        try {
            if (backfill) documents.backfill(clock.now())
            else for (page in ids.chunked(128)) documents.label(page, clock.now())
            finished = true
        } finally {
            if (!finished) {
                synchronized(pendingDocuments) { documentBackfill = true }
                documentWake.trySend(Unit)
            }
        }
    }

    internal suspend fun writeImages(batch: List<VectorUpdate>) {
        settings.awaitLoaded()
        if (!understandingEnabled()) return
        for (page in batch.chunked(app.luma.core.ml.api.ImageVectorPage.MAX_RECORDS)) {
            val changedIds: List<Long> =
                try {
                    db.withWriteTransaction<List<Long>> {
                        if (!understandingEnabled()) throw ConsentRevoked()
                        val rows =
                            db.mediaDao().visibleRows(page.map { it.mediaId.value }).associateBy {
                                it.id
                            }
                        val accepted =
                            page
                                .filter { update ->
                                    val row = rows[update.mediaId.value]
                                    row != null &&
                                        row.kind == 0 &&
                                        update.revision == row.revision &&
                                        app.luma.core.ml.api.ImageVectorPage.isSupportedStoreId(
                                            update.model
                                        ) &&
                                        update.vector.size == FlatVectorIndex.DIMS &&
                                        update.vector.all { it.isFinite() } &&
                                        update.vector.any { it != 0f }
                                }
                                .distinctBy { it.mediaId.value }
                        // One page belongs to one space. A mixed page is a producer bug: refuse it
                        // rather than tag half a batch with the wrong corpus identity.
                        val storeId = accepted.map { it.model }.distinct().singleOrNull()
                        if (storeId == null) return@withWriteTransaction emptyList<Long>()
                        val publishedNow = isPublished(storeId)
                        val dao = db.searchDao()
                        val changed = HashSet<Long>()
                        for (update in accepted) {
                            // The identity marker moves only at publication
                            // (FlatVectorIndex.publish):
                            // re-pointing it while draining would hide the old corpus from
                            // rollback.
                            if (!publishedNow) break
                            val identity = "${update.model}:${update.revision}"
                            val key = identityKey(update.mediaId.value)
                            if (dao.kv(key) != identity) {
                                changed += update.mediaId.value
                                dao.putKv(app.luma.core.database.model.KvEntity(key, identity))
                            }
                        }
                        val written =
                            index.put(
                                storeId,
                                accepted.map { it.mediaId.value to it.vector },
                                changed,
                                activate = publishedNow,
                            )
                        if (!understandingEnabled()) throw ConsentRevoked()
                        if (publishedNow) written else emptyList()
                    }
                } catch (_: ConsentRevoked) {
                    return
                }
            requestDocuments(changedIds)
        }
    }

    private fun understandingEnabled() =
        settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value

    /**
     * Is [storeId] the published corpus? No record at all is the legacy path (the runtime is the
     * only writer and always names the model it wrote); a migration target is written inactive and
     * becomes searchable only at the publication boundary.
     */
    private fun isPublished(storeId: String): Boolean {
        val space = ml.semanticSpace()
        val published = space.storeId ?: return true
        return space.state == SemanticSpaceState.Active && published == storeId
    }

    private fun readTextEnabled() =
        settings.observe(app.luma.core.preferences.SettingKeys.AiReadText).value

    private class ConsentRevoked : RuntimeException()

    internal suspend fun pruneImageIdentities() {
        val dao = db.searchDao()
        var after = ""
        while (true) {
            val keys = dao.imageIdentityKeysPage(after, 32)
            if (keys.isEmpty()) return
            db.withWriteTransaction {
                val ids = keys.mapNotNull { it.removePrefix("ml.image.identity:").toLongOrNull() }
                val alive = db.mediaDao().byIds(ids).map { it.id }.toSet()
                val dead = keys.filter {
                    it.removePrefix("ml.image.identity:").toLongOrNull() !in alive
                }
                if (dead.isNotEmpty()) dao.deleteIdentityKeys(dead)
            }
            after = keys.last()
            kotlinx.coroutines.yield()
        }
    }

    internal companion object {
        fun identityKey(id: Long) = "ml.image.identity:$id"

        /** Bounded transaction/paging unit for object rows. */
        const val OBJECT_CHUNK = 64

        /** Stale-row reconciliation page; small enough to stay under a frame's worth of IO. */
        const val PRUNE_CHUNK = 128
    }

    private val started = AtomicBoolean(false)
    private val peopleMaintenance = Channel<Unit>(Channel.CONFLATED)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch(io) {
            settings.awaitLoaded()
            for (request in peopleMaintenance) {
                kotlinx.coroutines.delay(750)
                try {
                    people.rebuildAutomaticGroups()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    android.util.Log.w(
                        "LumaPeople",
                        "automatic regroup failed; next evidence change retries",
                        failure,
                    )
                }
            }
        }
        scope.launch(io) {
            db.peopleDao().observeRegroupFaceCount().distinctUntilChanged().collect {
                peopleMaintenance.trySend(Unit)
            }
        }
        scope.launch(io) { people.consent.collect { peopleMaintenance.trySend(Unit) } }

        scope.launch(io) {
            settings.awaitLoaded()
            combine(
                    IndexResultAccess.visibility,
                    settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled),
                ) { visible, enabled ->
                    visible && enabled
                }
                .distinctUntilChanged()
                .collectLatest { allowed ->
                    if (allowed) {
                        documentWake.trySend(Unit)
                        for (request in documentWake) {
                            if (!understandingEnabled()) break
                            try {
                                classifyPendingDocuments()
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                android.util.Log.w(
                                    "LumaIndex",
                                    "Document classification will retry",
                                    failure,
                                )
                                kotlinx.coroutines.delay(10_000)
                            }
                        }
                    }
                }
        }
        scope.launch(io) {
            db.invalidationTracker.createFlow("media").collect {
                pruneImageIdentities()
                pruneText()
                pruneObjects()
            }
        }
        scope.launch(io) {
            ml.imageVectorUpdates().collect { batch ->
                while (true) {
                    try {
                        writeImages(batch)
                        break
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        kotlinx.coroutines.delay(1_000)
                    }
                }
            }
        }
        // The publication boundary: a completed migration flips the active store id, and only then
        // do the target's rows become searchable. Rows were written tagged all along.
        scope.launch(io) {
            ml.semanticSpaceUpdates().collect { space ->
                val storeId = space.storeId
                if (space.state == SemanticSpaceState.Active && storeId != null) {
                    runCatching {
                        index.publish(storeId)
                        synchronized(pendingDocuments) { documentBackfill = true }
                        documentWake.trySend(Unit)
                    }
                        .onFailure {
                            android.util.Log.w("LumaSpace", "publish $storeId failed", it)
                        }
                }
            }
        }
        scope.launch(io) {
            ml.ocrUpdates().collect { batch ->
                while (true) {
                    try {
                        writeOcr(batch)
                        break
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        kotlinx.coroutines.delay(1_000)
                    }
                }
            }
        }
        scope.launch(io) {
            ml.objectUpdates().collect { batch ->
                while (true) {
                    try {
                        writeObjects(batch)
                        break
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        kotlinx.coroutines.delay(1_000)
                    }
                }
            }
        }
        scope.launch(io) {
            // The face collection point of the purge reconcile, before the first page can replay
            // committed rows: with the catalog's face tables empty and the ledger still claiming
            // results, the runtime's evidence is stale-by-purge and gets forgotten here.
            runCatching { people.reconcilePurgedFaceEvidence() }
            ml.faceUpdates().collect { batch ->
                // Face ingestion is derived data. A rejected batch must never kill the process:
                // retry with backoff, then drop it (the runtime re-delivers on the next cursor
                // pass) and keep the gallery usable.
                var attempt = 0
                while (true) {
                    try {
                        people.ingest(batch)
                        peopleMaintenance.trySend(Unit)
                        break
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (t: Throwable) {
                        attempt++
                        android.util.Log.w(
                            "LumaPeople",
                            "face ingest failed (attempt $attempt, ${batch.size} photos)",
                            t,
                        )
                        if (attempt >= 3) break
                        kotlinx.coroutines.delay(1_000L * attempt)
                    }
                }
            }
        }
    }

    /**
     * OCR text for the current revision. Requires both the master understanding consent and the
     * "Read text in photos" setting. A blank read means "analysed, no text": older text for that
     * photo is removed (and its FTS copy cleared), never replaced by an empty row.
     */
    internal suspend fun writeOcr(batch: List<OcrUpdate>) {
        if (batch.isEmpty()) return
        settings.awaitLoaded()
        if (!understandingEnabled() || !readTextEnabled()) return
        val now = clock.now()
        db.withWriteTransaction {
            val dao = db.searchDao()
            val rows =
                db.mediaDao().visibleRows(batch.map { it.mediaId.value }.distinct()).associateBy {
                    it.id
                }
            for (u in batch) {
                val row = rows[u.mediaId.value] ?: continue
                if (row.kind != 0) continue
                if (u.revision != null && u.revision != row.revision) continue
                if (u.version.isBlank() || u.version.length > AnalysisVersions.MaxVersionChars)
                    continue
                val existing = dao.text(row.id)
                val encodedLines = app.luma.core.model.OcrLineCodec.encode(u.lines)
                if (u.text.isBlank()) {
                    if (existing != null) {
                        dao.deleteText(row.id)
                        dao.setFtsOcr(row.id, "")
                    }
                    continue
                }
                if (
                    existing != null &&
                        existing.version == u.version &&
                        existing.ocrText == u.text &&
                        existing.revision == row.revision &&
                        existing.lines == encodedLines
                )
                    continue
                dao.upsertText(
                    MediaTextEntity(row.id, u.text, u.version, now, row.revision, encodedLines)
                )
                dao.setFtsOcr(row.id, u.text)
            }
        }
    }

    /**
     * Object labels for the current revision, one complete replacement per photo. Rows for the
     * photo are deleted first so a label the detector no longer finds disappears in the same
     * transaction; a record whose revision is stale is ignored entirely.
     */
    internal suspend fun writeObjects(batch: List<ObjectRecord>) {
        if (batch.isEmpty()) return
        settings.awaitLoaded()
        if (!understandingEnabled()) return
        val now = clock.now()
        for (portion in batch.chunked(OBJECT_CHUNK)) {
            try {
                db.withWriteTransaction<Unit> {
                    if (!understandingEnabled()) throw ConsentRevoked()
                    val dao = db.objectDao()
                    val rows =
                        db.mediaDao()
                            .visibleRows(portion.map { it.assetId }.distinct())
                            .associateBy { it.id }
                    for (record in portion) {
                        val row = rows[record.assetId] ?: continue
                        if (row.kind != 0 || record.revision != row.revision) continue
                        if (
                            record.version.isBlank() ||
                                record.version.length > AnalysisVersions.MaxVersionChars
                        )
                            continue
                        val labels = record.labels.filter(::validLabel).distinctBy { it.label }
                        dao.deleteForMedia(row.id)
                        if (labels.isEmpty()) continue
                        dao.upsert(
                            labels.map { label ->
                                MediaObjectEntity(
                                    mediaId = row.id,
                                    revision = row.revision,
                                    label = label.label,
                                    classId = label.classId,
                                    count = label.count,
                                    bestScore = label.bestScore,
                                    version = record.version,
                                    updatedAtMillis = now,
                                )
                            }
                        )
                    }
                    if (!understandingEnabled()) throw ConsentRevoked()
                }
            } catch (_: ConsentRevoked) {
                return
            }
        }
    }

    private fun validLabel(label: app.luma.core.model.ObjectLabel): Boolean =
        label.label.isNotBlank() &&
            label.classId in 0 until AnalysisVersions.ObjectClassCount &&
            label.count > 0 &&
            label.bestScore.isFinite() &&
            label.bestScore in 0f..1f

    /** Removes text (and its FTS copy) whose file revision no longer matches. */
    internal suspend fun pruneText() {
        val dao = db.searchDao()
        while (true) {
            val ids = dao.staleTextIds(PRUNE_CHUNK)
            if (ids.isEmpty()) return
            db.withWriteTransaction {
                for (id in ids) {
                    dao.deleteText(id)
                    dao.setFtsOcr(id, "")
                }
            }
            kotlinx.coroutines.yield()
        }
    }

    /** Removes object rows for deleted or re-revisioned photos. */
    internal suspend fun pruneObjects() {
        val dao = db.objectDao()
        while (true) {
            val deleted = db.withWriteTransaction { dao.pruneStale(PRUNE_CHUNK) }
            if (deleted < PRUNE_CHUNK) return
            kotlinx.coroutines.yield()
        }
    }
}

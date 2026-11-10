package app.luma.core.data.ml

import androidx.room3.withWriteTransaction
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.people.CatalogPeopleRepository
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.util.Clock
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.MediaTextEntity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Commits results the ML runtime produces in bulk into the catalog: image vectors into the semantic
 * index, OCR text into `media_text` + `media_fts`, faces into People (consent-gated there). One
 * transaction per delivered batch; started once by library sync. Runs on IO in the application
 * scope; nothing reaches the main thread.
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
    internal suspend fun writeImages(batch: List<VectorUpdate>) {
        settings.awaitLoaded()
        if (!understandingEnabled()) return
        for (page in batch.chunked(app.luma.core.ml.api.ImageVectorPage.MAX_RECORDS)) {
            try {
                db.withWriteTransaction<Unit> {
                    if (!understandingEnabled()) throw ConsentRevoked()
                    val rows = db.mediaDao().visibleRows(page.map { it.mediaId.value }).associateBy { it.id }
                    val accepted = page.filter { update ->
                        val row = rows[update.mediaId.value]
                        row != null && row.kind == 0 && update.revision == row.revision &&
                            update.model == app.luma.core.ml.api.ImageVectorPage.MODEL &&
                            update.vector.size == FlatVectorIndex.DIMS && update.vector.all { it.isFinite() } &&
                            update.vector.any { it != 0f }
                    }.distinctBy { it.mediaId.value }
                    val dao = db.searchDao()
                    val changed = HashSet<Long>()
                    for (update in accepted) {
                        val identity = "${update.model}:${update.revision}"
                        val key = identityKey(update.mediaId.value)
                        if (dao.kv(key) != identity) {
                            changed += update.mediaId.value
                            dao.putKv(app.luma.core.database.model.KvEntity(key, identity))
                        }
                    }
                    if (accepted.isNotEmpty()) index.put(app.luma.core.ml.api.ImageVectorPage.MODEL,
                        accepted.map { it.mediaId.value to it.vector }, changed)
                    if (!understandingEnabled()) throw ConsentRevoked()
                    Unit
                }
            } catch (_: ConsentRevoked) { return }
        }
    }

    private fun understandingEnabled() = settings.observe(app.luma.core.preferences.SettingKeys.AiUnderstandEnabled).value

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
                val dead = keys.filter { it.removePrefix("ml.image.identity:").toLongOrNull() !in alive }
                if (dead.isNotEmpty()) dao.deleteIdentityKeys(dead)
            }
            after = keys.last()
            kotlinx.coroutines.yield()
        }
    }

    internal companion object {
        fun identityKey(id: Long) = "ml.image.identity:$id"
    }

    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch(io) {
            db.invalidationTracker.createFlow("media").collect { pruneImageIdentities() }
        }
        scope.launch(io) {
            ml.imageVectorUpdates().collect { batch ->
                while (true) {
                    try { writeImages(batch); break }
                    catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { kotlinx.coroutines.delay(1_000) }
                }
            }
        }
        scope.launch(io) { ml.ocrUpdates().collect { batch -> writeOcr(batch) } }
        scope.launch(io) { ml.faceUpdates().collect { batch -> people.ingest(batch) } }
    }

    private suspend fun writeOcr(batch: List<OcrUpdate>) {
        if (batch.isEmpty()) return
        val dao = db.searchDao()
        val now = clock.now()
        db.withWriteTransaction {
            for (u in batch) {
                dao.upsertText(MediaTextEntity(u.mediaId.value, u.text, u.version, now))
                dao.setFtsOcr(u.mediaId.value, u.text)
            }
        }
    }
}


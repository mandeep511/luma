package app.luma.core.data.analysis

import app.luma.core.data.ml.FaceAnalysis
import app.luma.core.data.ml.FaceDetection
import app.luma.core.data.ml.OcrUpdate
import app.luma.core.ml.work.IndexResultAccess
import app.luma.core.model.AnalysisCursor
import app.luma.core.model.AnalysisVersions
import app.luma.core.model.FacePage
import app.luma.core.model.FaceRecord
import app.luma.core.model.MediaId
import app.luma.core.model.ObjectLabel
import app.luma.core.model.ObjectPage
import app.luma.core.model.ObjectRecord
import app.luma.core.model.OcrPage
import app.luma.core.model.OcrRecord
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.yield

/**
 * Bounded replay of the runtime's committed analysis pages. The cursor is durable and monotonic: a
 * page that does not advance it ends the cycle (never a hot loop), a null page means "nothing new
 * right now" and the poller waits [POLL_MS] before asking again. A reconnect or process restart may
 * restart the cursor; committing is idempotent in [MlResultsBridge], so replay is safe.
 *
 * Kept pure over `suspend (AnalysisCursor) -> Page?` so it is testable without the ML runtime, a
 * model or an Android device.
 */
internal object AnalysisPaging {
    /** Quiet polling cadence; analysis results are bulk, never a gesture path. */
    const val POLL_MS: Long = 1_000L

    /**
     * Idle backoff ceiling. Android killed the app for "excessive binder traffic during cached"
     * when three streams each polled the ML service once a second for the whole background session.
     */
    const val MAX_IDLE_MS: Long = 15_000L

    /** Pages handled per cycle before yielding, so a backlog cannot monopolise the collector. */
    const val MAX_PAGES_PER_CYCLE: Int = 8

    fun ocr(source: suspend (AnalysisCursor) -> OcrPage?): Flow<List<OcrUpdate>> = flow {
        var cursor = AnalysisCursor.Start
        var idleMs = POLL_MS
        while (currentCoroutineContext().isActive) {
            IndexResultAccess.awaitReadable()
            var pages = 0
            var progressed = false
            while (
                pages < MAX_PAGES_PER_CYCLE &&
                    currentCoroutineContext().isActive &&
                    IndexResultAccess.canReadIndexResults
            ) {
                val page = ask { source(cursor) } ?: break
                val records = page.records.mapNotNull(::ocrUpdate)
                if (records.isNotEmpty()) {
                    emit(records)
                    progressed = true
                }
                if (!page.cursor.isAfter(cursor)) break
                cursor = page.cursor
                pages++
                if (!IndexResultAccess.visible) break
                yield()
            }
            idleMs = if (progressed) POLL_MS else (idleMs * 2).coerceAtMost(MAX_IDLE_MS)
            delay(if (IndexResultAccess.visible) idleMs else maxOf(2_000L, idleMs))
        }
    }
        .flowOn(Dispatchers.IO)
        .buffer(0)

    fun objects(source: suspend (AnalysisCursor) -> ObjectPage?): Flow<List<ObjectRecord>> = flow {
        var cursor = AnalysisCursor.Start
        var idleMs = POLL_MS
        while (currentCoroutineContext().isActive) {
            IndexResultAccess.awaitReadable()
            var pages = 0
            var progressed = false
            while (
                pages < MAX_PAGES_PER_CYCLE &&
                    currentCoroutineContext().isActive &&
                    IndexResultAccess.canReadIndexResults
            ) {
                val page = ask { source(cursor) } ?: break
                val records = page.records.mapNotNull(::objectRecord)
                if (records.isNotEmpty()) {
                    emit(records)
                    progressed = true
                }
                if (!page.cursor.isAfter(cursor)) break
                cursor = page.cursor
                pages++
                if (!IndexResultAccess.visible) break
                yield()
            }
            idleMs = if (progressed) POLL_MS else (idleMs * 2).coerceAtMost(MAX_IDLE_MS)
            delay(if (IndexResultAccess.visible) idleMs else maxOf(2_000L, idleMs))
        }
    }
        .flowOn(Dispatchers.IO)
        .buffer(0)

    fun faces(source: suspend (AnalysisCursor) -> FacePage?): Flow<List<FaceAnalysis>> = flow {
        var cursor = AnalysisCursor.Start
        var idleMs = POLL_MS
        while (currentCoroutineContext().isActive) {
            IndexResultAccess.awaitReadable()
            var pages = 0
            var progressed = false
            while (
                pages < MAX_PAGES_PER_CYCLE &&
                    currentCoroutineContext().isActive &&
                    IndexResultAccess.canReadIndexResults
            ) {
                val page = ask { source(cursor) } ?: break
                val records =
                    page.records.mapNotNull { record ->
                        try {
                            faceAnalysis(record)
                        } catch (t: Throwable) {
                            android.util.Log.e("LumaIndex", "faceAnalysis failed", t)
                            null
                        }
                    }
                // A page that maps to nothing is a transient/format problem, not permission to
                // skip those assets forever. Retry on the next poll instead of advancing.
                if (records.isEmpty() && page.records.isNotEmpty()) break
                if (records.isNotEmpty()) {
                    emit(records)
                    progressed = true
                }
                if (!page.cursor.isAfter(cursor)) break
                cursor = page.cursor
                pages++
                if (!IndexResultAccess.visible) break
                yield()
            }
            idleMs = if (progressed) POLL_MS else (idleMs * 2).coerceAtMost(MAX_IDLE_MS)
            delay(if (IndexResultAccess.visible) idleMs else maxOf(2_000L, idleMs))
        }
    }
        .flowOn(Dispatchers.IO)
        .buffer(0)

    /**
     * A transport hiccup is "nothing this cycle", not a dead bridge; cancellation still propagates.
     */
    private suspend fun <T> ask(call: suspend () -> T?): T? =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    internal fun ocrUpdate(record: OcrRecord): OcrUpdate? {
        if (record.assetId <= 0 || record.revision < 0) return null
        if (!validVersion(record.version)) return null
        return OcrUpdate(
            mediaId = MediaId(record.assetId),
            text = record.text,
            version = record.version,
            revision = record.revision,
            lines = record.lines,
        )
    }

    internal fun objectRecord(record: ObjectRecord): ObjectRecord? {
        if (record.assetId <= 0 || record.revision < 0) return null
        if (!validVersion(record.version)) return null
        val labels =
            record.labels
                .asSequence()
                .filter(::validLabel)
                // COCO names are lowercase; normalizing here keeps the label index usable.
                .map {
                    ObjectLabel(
                        label = it.label.trim().lowercase(java.util.Locale.ROOT),
                        classId = it.classId,
                        count = it.count,
                        bestScore = it.bestScore,
                    )
                }
                .associateBy { it.label }
                .values
                // Runtime order is not part of the contract; a deterministic order keeps the
                // catalog write and its tests stable.
                .sortedWith(compareByDescending<ObjectLabel> { it.bestScore }.thenBy { it.label })
        if (labels.isEmpty() && record.labels.isNotEmpty()) return null
        return ObjectRecord(record.assetId, record.revision, labels, record.version)
    }

    /**
     * Face records arrive with float32 identities; the catalog stores int8 512-D vectors, which is
     * what [CatalogPeopleRepository][app.luma.core.data.people.CatalogPeopleRepository] and the
     * clusterer consume. Cluster keys stay null here; the catalog computes them with existing
     * seeds.
     */
    internal fun faceAnalysis(record: FaceRecord): FaceAnalysis? {
        if (record.assetId <= 0 || record.revision < 0) return null
        if (!validVersion(record.version)) return null
        val faces =
            record.faces.map { face ->
                FaceDetection(
                    box = face.box,
                    quality = face.quality,
                    sizePx = face.sizePx,
                    frontal = face.frontal,
                    sharp = face.sharp,
                    occluded = face.occluded,
                    embedding = int8Embedding(face.embedding),
                )
            }
        return FaceAnalysis(
            mediaId = MediaId(record.assetId),
            faces = faces,
            clusterKeys = record.clusterKeys,
            ambiguous = List(faces.size) { false },
            revision = record.revision,
            producer = record.version,
        )
    }

    private fun int8Embedding(bytes: ByteArray?): ByteArray? {
        if (bytes == null || bytes.isEmpty() || bytes.size % 4 != 0) return null
        // `:ml` stores float32 identities little-endian (FaceResults.bytesOf). Reading them with
        // the ByteBuffer default (big-endian) decodes every value as garbage and makes all
        // identities near-orthogonal, so the byte order is part of the transport contract.
        val buffer = ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        return ByteArray(bytes.size / 4) {
            val f = buffer.float
            val q = if (f.isFinite()) (f * 127f).roundToInt() else 0
            q.coerceIn(-127, 127).toByte()
        }
    }

    private fun validVersion(version: String): Boolean =
        version.isNotBlank() && version.length <= AnalysisVersions.MaxVersionChars

    private fun validLabel(label: ObjectLabel): Boolean =
        label.label.isNotBlank() &&
            label.label.length <= MAX_LABEL_CHARS &&
            label.classId in 0 until AnalysisVersions.ObjectClassCount &&
            label.count > 0 &&
            label.bestScore.isFinite() &&
            label.bestScore in 0f..1f

    /** Cursor order: WAL sequence, then asset id (same rule as the image-vector page). */
    private fun AnalysisCursor.isAfter(other: AnalysisCursor): Boolean =
        sequence > other.sequence || (sequence == other.sequence && assetId > other.assetId)

    private const val MAX_LABEL_CHARS = 64
}

package app.luma.core.data.ml

import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.ObjectRecord
import app.luma.core.model.OcrLine
import app.luma.core.model.SearchUnavailable
import app.luma.core.model.WaitReason
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The data layer's only view of the ML runtime (`:core:ml`, docs/architecture/ml-runtime.md §8).
 * Repositories talk to this small adapter, never to `Ml` directly, so the runtime's exact names can
 * change in one file ([CoreMlGateway]). All calls are main-safe; none blocks a gesture.
 *
 * Results that the runtime produces in bulk (image vectors, OCR text, faces) arrive through the
 * `*Updates` flows and are committed to the catalog by [MlResultsBridge].
 */
interface MlGateway {
    /**
     * Query text to a 256-D, L2-normalized embedding (EmbeddingGemma 2, Matryoshka-truncated).
     * [supersede] cancels an older in-flight job with the same key (search-as-you-type).
     */
    suspend fun embedText(text: String, supersede: String?): Embedding

    /**
     * Example-image or region query vector; falls back to the stored vector when [region] is null.
     */
    suspend fun embedRegion(mediaId: MediaId, region: NormBox?, supersede: String?): Embedding

    /** "Search is likely" (press-down on the search circle). Cheap, idempotent. */
    fun hintSearchLikely()

    /**
     * Whole-image understanding for one photo: asks the runtime for the Visual space at the
     * supported interactive (viewport/C1) priority. Consent, a verified model pack and a
     * connected runtime are checked before anything is queued; faces are not required.
     *
     * [UnderstandImageResult.Accepted] only means exactly one durable item was queued. It never
     * means downloaded, loaded, inferred or indexed; use [observeImageIndexed] for that.
     */
    suspend fun understandImage(mediaId: MediaId): UnderstandImageResult =
        UnderstandImageResult.RuntimeUnavailable

    /**
     * Catalog truth for one photo: true once the current source revision has a committed image
     * vector identity. Reads the catalog's durable marker, so it is real persistence evidence.
     */
    fun observeImageIndexed(mediaId: MediaId): Flow<Boolean> = emptyFlow()

    /** Faces in one photo at Visible priority. Independent of whole-image understanding. */
    suspend fun detectFaces(mediaId: MediaId): List<FaceDetection>?

    /** Garment observations in one photo, Bulk priority unless [visible]. */
    suspend fun detectGarments(mediaId: MediaId, visible: Boolean): List<GarmentDetection>?

    /** Embedding for a garment region (wardrobe retrieval); null when unavailable. */
    suspend fun embedGarment(mediaId: MediaId, box: NormBox): FloatArray?

    /** Coverage per analysis space from the runtime's durable ledger; null when unknown. */
    fun coverage(space: IndexSpace): Flow<SpaceProgress>

    /** Coarse runtime state for indexing status. */
    val runtime: Flow<RuntimeSnapshot>

    /**
     * UI presence for the scheduler. The runtime's power/lane policy distinguishes Still from
     * Background/ScreenOff; without these signals every 45 ms C3 quantum is vetoed by the 30 ms
     * Still cap. Safe to call from the main thread; implementers forward to `MlControl.signal`.
     */
    fun setAppVisible(visible: Boolean) {}

    /** Screen interactive state; Background and ScreenOff have different bulk caps. */
    fun setScreenOn(on: Boolean) {}

    /** Re-arm durable indexing when the app is hidden; a completed foreground window is not done. */
    fun resumeBackgroundIndexing() {}

    /** Durable library indexing for every enabled space. Idempotent. */
    suspend fun enqueueLibraryIndex()

    /** "Finish now": the only foreground-service path. */
    suspend fun finishNow(): Boolean

    suspend fun pause(): Boolean

    suspend fun resume(): Boolean

    /** Image vectors committed by bulk indexing, in commit order. */
    fun imageVectorUpdates(): Flow<List<VectorUpdate>> = emptyFlow()

    /**
     * OCR text committed by bulk indexing, in producer cursor order. Replays are possible (a process
     * restart restarts the cursor); [MlResultsBridge] makes committing idempotent. A committed empty
     * read is delivered as an empty [OcrUpdate.text] so stale text can be cleared; skipped work is
     * never delivered at all.
     */
    fun ocrUpdates(): Flow<List<OcrUpdate>> = emptyFlow()

    /**
     * Object labels committed by bulk indexing, in producer cursor order. Each record is a complete
     * replacement for its media item's label set at [ObjectRecord.revision].
     */
    fun objectUpdates(): Flow<List<ObjectRecord>> = emptyFlow()

    /**
     * Face observations (with identity vectors and cluster proposals) committed by bulk indexing.
     */
    fun faceUpdates(): Flow<List<FaceAnalysis>> = emptyFlow()
}

/**
 * Why a user-started whole-image understanding request did not start, or that it was queued.
 * These are setup/eligibility facts, not inference results.
 */
sealed interface UnderstandImageResult {
    /** Exactly one viewport item for the Visual space was handed to the durable ledger. */
    data object Accepted : UnderstandImageResult

    /** The authoritative understanding consent is off. */
    data object ConsentOff : UnderstandImageResult

    /** The search pack is not downloaded and verified on disk (a `.part` never counts). */
    data object ModelMissing : UnderstandImageResult

    /** Not an accessible, visible photo this build can read. */
    data object OutOfScope : UnderstandImageResult

    /** The ML runtime is not connected in this process/build. */
    data object RuntimeUnavailable : UnderstandImageResult

    /** The runtime refused the plan or enqueueing threw. Nothing was promised. */
    data object Failed : UnderstandImageResult
}

sealed interface Embedding {
    class Ok(val vector: FloatArray, val model: String) : Embedding

    data class Unavailable(val reason: SearchUnavailable) : Embedding
}

data class SpaceProgress(
    val done: Int,
    val total: Int,
    /**
     * True when the space's model is verifiably absent, false when it is on disk, null when the
     * runtime has not proven either way (never treated as missing).
     */
    val modelMissing: Boolean? = null,
)

data class RuntimeSnapshot(
    val phase: IndexingPhase,
    val waitingFor: WaitReason?,
    val etaMinutes: Int?,
) {
    companion object {
        val Idle = RuntimeSnapshot(IndexingPhase.Idle, null, null)
    }
}

class FaceDetection(
    val box: NormBox,
    /** 0..1, detector usefulness for identity. */
    val quality: Float,
    val sizePx: Int,
    val frontal: Boolean,
    val sharp: Boolean,
    val occluded: Boolean,
    /** Identity vector (int8 512-D per ml-runtime §15), when computed. */
    val embedding: ByteArray?,
)

class GarmentDetection(
    val box: NormBox,
    /** `GarmentCategory` name, null when the detector abstained. */
    val category: String?,
    val score: Float,
    /** Face/person instance attribution, when the runtime could tell. */
    val wearerFaceBox: NormBox?,
    val vector: FloatArray?,
)

class VectorUpdate(val mediaId: MediaId, val model: String, val vector: FloatArray, val revision: Long? = null)

/**
 * One committed OCR read. [revision] is the source revision the runtime analysed (null only for
 * legacy callers); an empty [text] is a real "no text found" result, not a skip. [lines] keeps the
 * per-line boxes for the viewer's on-photo text overlay; search only needs [text].
 */
class OcrUpdate(
    val mediaId: MediaId,
    val text: String,
    val version: String,
    val revision: Long? = null,
    val lines: List<OcrLine> = emptyList(),
)

class FaceAnalysis(
    val mediaId: MediaId,
    val faces: List<FaceDetection>,
    /** Cluster proposal per face (same order), runtime-local cluster keys; null = unclustered. */
    val clusterKeys: List<Long?>,
    /** Per-face "unsure" flags for the review queue (same order). */
    val ambiguous: List<Boolean>,
)

/** A gateway for tests and for builds where the ML runtime is not wired yet. */
class UnavailableMlGateway : MlGateway {
    override suspend fun embedText(text: String, supersede: String?): Embedding =
        Embedding.Unavailable(SearchUnavailable.ModelMissing)

    override suspend fun embedRegion(
        mediaId: MediaId,
        region: NormBox?,
        supersede: String?,
    ): Embedding = Embedding.Unavailable(SearchUnavailable.ModelMissing)

    override fun hintSearchLikely() = Unit

    override suspend fun understandImage(mediaId: MediaId): UnderstandImageResult =
        UnderstandImageResult.RuntimeUnavailable

    override fun observeImageIndexed(mediaId: MediaId): Flow<Boolean> = emptyFlow()

    override suspend fun detectFaces(mediaId: MediaId): List<FaceDetection>? = null

    override suspend fun detectGarments(
        mediaId: MediaId,
        visible: Boolean,
    ): List<GarmentDetection>? = null

    override suspend fun embedGarment(mediaId: MediaId, box: NormBox): FloatArray? = null

    override fun coverage(space: IndexSpace): Flow<SpaceProgress> = emptyFlow()

    override val runtime: Flow<RuntimeSnapshot> =
        kotlinx.coroutines.flow.flowOf(RuntimeSnapshot.Idle)

    override suspend fun enqueueLibraryIndex() = Unit

    override suspend fun finishNow(): Boolean = false

    override suspend fun pause(): Boolean = false

    override suspend fun resume(): Boolean = false
}


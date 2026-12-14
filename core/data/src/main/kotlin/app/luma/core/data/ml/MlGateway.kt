package app.luma.core.data.ml

import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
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
    /** Live consent gate for semantic ranking, including cached text and stored image vectors. */
    fun semanticSearchEnabled(): Boolean = true

    /**
     * Query text to a 256-D, L2-normalized embedding (EmbeddingGemma 2, Matryoshka-truncated).
     * [supersede] cancels an older in-flight job with the same key (search-as-you-type).
     */
    suspend fun embedText(text: String, supersede: String?): Embedding

    /**
     * Example-image or region query vector; falls back to the stored vector when [region] is null.
     */
    suspend fun embedRegion(mediaId: MediaId, region: NormBox?, supersede: String?): Embedding

    /** "Search is likely" (search circle press-down or Search gaining focus). Cheap, idempotent. */
    fun hintSearchLikely()

    /**
     * Whether a text encode can run now without paying a model load. The search deadline bounds
     * encode + ANN only: a first load is infrastructure and must never be cancelled by it.
     * Implementations that cannot tell return [TextEncoderState.Ready]; the encode then reports its
     * own honest reason.
     */
    fun textEncoderState(): TextEncoderState = TextEncoderState.Ready

    /**
     * Start (or keep alive) the semantic text encoder warm for a likely query. Idempotent,
     * non-blocking and detached: the load outlives the call, so the query that arrives next finds a
     * hot encoder instead of restarting the climb. A hinted warm never forces a load over the
     * memory budget.
     */
    fun warmTextEncoder() {}

    /**
     * Whole-image understanding for one photo: asks the runtime for the Visual space at the
     * supported interactive (viewport/C1) priority. Consent, a verified model pack and a connected
     * runtime are checked before anything is queued; faces are not required.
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

    /**
     * Interactive subject cutout for one visible still.
     *
     * [point] is a tap in normalized *displayed* coordinates: the runtime prepares the SAM-style
     * encoder once and runs one positive point prompt. Null asks for an automatic subject matte
     * instead (no prompt). The call is cancellable at every step: the caller's coroutine cancels
     * the runtime job, and [supersedeKey] cancels an older cutout for the same photo.
     *
     * The mask never leaves the UI process: [SubjectCutoutResult.Ok] carries alpha at the model's
     * output resolution plus the normalized bbox and coverage the overlay needs. [score] is the
     * producer's own number; [calibrated] is false on this build unless the slot reports a
     * calibrated confidence, so no UI path may treat an uncalibrated score as proof.
     */
    suspend fun segmentSubject(
        mediaId: MediaId,
        point: NormPoint?,
        supersedeKey: String? = null,
    ): SubjectCutoutResult = SubjectCutoutResult.Failure(SubjectCutoutFailure.RuntimeUnavailable)

    /** Automatic subject matte for one still (the hint's silent prefetch); no prompt is sent. */
    suspend fun segmentAll(mediaId: MediaId): SubjectCutoutResult =
        segmentSubject(mediaId, point = null, supersedeKey = null)

    /**
     * Whether a cutout may start right now, checked *before* any work is queued. It reads the
     * measured facts the owner meets as "too warm / not enough battery": the platform's thermal
     * **status** and the user's AI battery floor. The 10-second thermal forecast is deliberately
     * not a gate: the scheduler serves C0 queries at the same forecast, so the cutout must not be
     * refused there either. Cheap, app-side, so a refusal is a calm sentence before the gesture
     * starts instead of a scheduler error after it. Never starts inference, never loads a model,
     * and never blocks on an unknown reading (unknown is [Ready]).
     */
    suspend fun cutoutAvailability(): CutoutAvailability = CutoutAvailability.Ready

    /**
     * A C1 residency hold for the automatic matte (`subject.matte`, ormbg) while a viewer page is
     * open. Returns null when the runtime cannot promise it — disconnected, the pack absent, or the
     * embedder is resident above Mapped (the matte is never co-resident with it). Closing the lease
     * ends the intent; the runtime's own TTL and trim are the release authority, so a viewer that
     * closes mid-load cannot pin 176 MB for the session.
     */
    fun holdMatteWarm(): AutoCloseable? = null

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
    suspend fun readPhotoText(
        mediaId: MediaId,
        revision: Long,
    ): app.luma.core.model.CommittedText? = null

    fun setAppVisible(visible: Boolean) {}

    /** Screen interactive state; Background and ScreenOff have different bulk caps. */
    fun setScreenOn(on: Boolean) {}

    /**
     * The UI's own frame evidence: a produced frame ([app.luma.core.ml.api.UiSignal.FrameActivity])
     * and, when one misses its deadline, that frame's window
     * ([app.luma.core.ml.api.UiSignal.FrameOverrun]). The scheduler's AIMD needs both: without
     * activity every scroll looks like Still and bulk keeps its full budget, and without overruns
     * it can never blame the quanta the user actually felt. Cheap and thread-safe; no-op in fakes.
     */
    fun signal(signal: app.luma.core.ml.api.UiSignal) {}

    /**
     * Re-arm durable indexing when the app is hidden; a completed foreground window is not done.
     */
    fun resumeBackgroundIndexing() {}

    /**
     * Queue re-analysis for media whose revision changed (edit, restore, content id change).
     * Complements [enqueueLibraryIndex]: this is the incremental lifecycle path, not the full plan.
     */
    suspend fun enqueueChangedMedia(ids: List<MediaId>) = Unit

    /** Durable library indexing for every enabled space. Idempotent. */
    suspend fun enqueueLibraryIndex()

    /** "Finish now": the only foreground-service path. */
    suspend fun finishNow(): Boolean

    suspend fun pause(): Boolean

    suspend fun resume(): Boolean

    /** Image vectors committed by bulk indexing, in commit order. */
    fun imageVectorUpdates(): Flow<List<VectorUpdate>> = emptyFlow()

    /**
     * The persisted semantic-space record. Ranking is allowed only when [SemanticSpace.state] is
     * [SemanticSpaceState.Active]; anything else is an honest "rebuilding" for the UI, never "no
     * results". Read from the same durable journal the `:ml` process writes, so both processes
     * agree.
     */
    fun semanticSpace(): SemanticSpace = SemanticSpace.Unknown

    /**
     * Emits when the published space changes (a migration completes). Used to activate its rows.
     */
    fun semanticSpaceUpdates(): Flow<SemanticSpace> = emptyFlow()

    /**
     * OCR text committed by bulk indexing, in producer cursor order. Replays are possible (a
     * process restart restarts the cursor); [MlResultsBridge] makes committing idempotent. A
     * committed empty read is delivered as an empty [OcrUpdate.text] so stale text can be cleared;
     * skipped work is never delivered at all.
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

    /**
     * The runtime half of a face-data purge. The caller states the catalog's fact (its face tables
     * are empty); the runtime forgets its durable face results when its ledger still claims them,
     * so a re-consent re-detects instead of adopting stale `Done` rows or replaying purged
     * identities back into the catalog. Idempotent.
     *
     * @return true when stale face evidence was forgotten.
     */
    suspend fun reconcileFaceEvidence(catalogFaceEvidenceEmpty: Boolean): Boolean = false
}

/**
 * Why a user-started whole-image understanding request did not start, or that it was queued. These
 * are setup/eligibility facts, not inference results.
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

/**
 * Residency of the semantic text encoder as the query path needs to know it. [Preparing] is honest
 * and transient: a load is running and the query should wait for it (bounded) or say so calmly. It
 * is never an error and never "busy", which is reserved for genuine contention.
 */
enum class TextEncoderState {
    /** An encode now pays no model load. */
    Ready,

    /** The encoder is loading (or the runtime is still coming up). */
    Preparing,

    /**
     * No consent or no verified pack: retrying the warm cannot help; report the encode's reason.
     */
    Missing,
}

data class SpaceProgress(
    val done: Int,
    val total: Int,
    /**
     * True when the space's model is verifiably absent, false when it is on disk, null when the
     * runtime has not proven either way (never treated as missing).
     */
    val modelMissing: Boolean? = null,
    val pending: Int? = null,
    val scheduled: Boolean = total > 0 && done >= total,
)

data class RuntimeSnapshot(
    val phase: IndexingPhase,
    val waitingFor: WaitReason?,
    val etaMinutes: Int?,
    /** Charger state, or null when the runtime has not proven it. */
    val charging: Boolean? = null,
    /** The user's "Only while charging" choice; the first index is charging-only regardless. */
    val onlyWhileCharging: Boolean = false,
    /** The first full index has finished once, ever. */
    val firstIndexDone: Boolean = false,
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

/** Where a subject mask came from; the UI never lifts a subject it did not ask for. */
enum class SubjectCutoutSource {
    /** The user long-pressed a point. */
    Point,

    /** The runtime offered a subject on its own (suggestion path). */
    Automatic,
}

/** Why a subject cutout did not produce a mask. Every case has honest copy in the viewer. */
enum class SubjectCutoutFailure {
    /** No verified segmenter/matte pack on disk. */
    ModelMissing,

    /** `:ml` is not connected (restarting, disabled or not built). */
    RuntimeUnavailable,

    /** The mask was empty, the whole frame, or did not include the tapped point. */
    NoSubject,

    /** Not a visible still this build can read (video, hidden, revoked, remote-only). */
    OutOfScope,

    /** A video: the cutout pipeline is for stills only. */
    Video,

    /**
     * Pixel count above the bounded cutout budget; no silent downscale is claimed as full quality.
     */
    TooLarge,

    /** Thermal or power policy refused the work right now. */
    Throttled,

    /** The caller's coroutine was cancelled or a newer prompt superseded this one. */
    Cancelled,

    /**
     * The prepared encoder session vanished (process restart or trim) between prepare and prompt.
     */
    SessionLost,

    /** No implementation for this task on this build. */
    Unsupported,

    /** The runtime reported an internal failure. */
    Failed,
}

/**
 * The pre-flight answer for a user-started cutout. [Ready] means "begin"; every other case is a
 * calm, temporary "not now" and must never be rendered as an error: the subject is still there and
 * the photo is untouched. A refusal is not a failure.
 */
sealed interface CutoutAvailability {
    data object Ready : CutoutAvailability

    /** The platform reports [android.os.PowerManager.THERMAL_STATUS_SEVERE] or hotter. */
    data object TooWarm : CutoutAvailability

    /** The battery is below the user's floor (`AI & search › Battery floor`). */
    data class BatteryLow(val percent: Int, val floorPercent: Int) : CutoutAvailability

    /**
     * The runtime refused for a reason the pre-flight could not see (contention or a deadline).
     * Still a calm "not now", never an error: nothing was produced and the subject is untouched.
     */
    data object Busy : CutoutAvailability

    /**
     * No cutout model is on this phone (the editing pack never arrived). This is not "busy": the
     * gesture cannot work until a one-time download happens, so the surface says that and points at
     * the Models page instead of shrugging with a generic line. Reported only from measured
     * residency while the runtime is connected; unknown readings stay [Ready].
     */
    data object ModelMissing : CutoutAvailability
}

/**
 * One subject mask at the model's output resolution. [alpha] is row-major 8-bit (0 background, 255
 * subject). [bbox] and [coverage] are derived here, off the main thread, so the overlay never scans
 * a megabyte per frame. [calibrated] is the only thing the suggestion path may trust.
 */
sealed interface SubjectCutoutResult {
    class Ok(
        val mediaId: MediaId,
        val revision: Long,
        val width: Int,
        val height: Int,
        val alpha: ByteArray,
        val bbox: NormBox?,
        /** Closed normalized polyline `[x0,y0,...]`, already traced off the UI thread. */
        val contour: FloatArray,
        val coverage: Float,
        val score: Float,
        val calibrated: Boolean,
        val source: SubjectCutoutSource,
    ) : SubjectCutoutResult

    data class Failure(val reason: SubjectCutoutFailure) : SubjectCutoutResult
}

class VectorUpdate(
    val mediaId: MediaId,
    val model: String,
    val vector: FloatArray,
    val revision: Long? = null,
)

/** Which space the semantic corpus is in, as the persisted record reports it. */
enum class SemanticSpaceState {
    /** Published and complete: ranking this space is allowed. */
    Active,

    /** Draining, paused after accelerator loss, or unreadable: rank nothing, say "rebuilding". */
    Rebuilding,
}

/**
 * The durable publication record, flattened for the catalog side. [storeId] is the
 * `media_vectors.model` of the space a *write* belongs to (the target while a migration drains);
 * [token] changes whenever the record changes, and keys the query-vector caches so no cached vector
 * from an old space can be ranked against a new one.
 */
data class SemanticSpace(
    val state: SemanticSpaceState,
    val storeId: String?,
    val token: String,
    /**
     * False only when the durable record exists but could not be read. That is the one case where
     * no query may be answered: there is no known space. A *rebuild* or a *paused* accelerator
     * keeps answering from the active space, which is complete and untouched.
     */
    val readable: Boolean = true,
) {
    companion object {
        /** No journal (fresh install or a build without the space model): legacy behaviour. */
        val Unknown = SemanticSpace(SemanticSpaceState.Active, null, "")
    }
}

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
    val revision: Long? = null,
    /** Exact recognition producer identity, transported with the durable runtime result. */
    val producer: String? = null,
)

/** A gateway for tests and for builds where the ML runtime is not wired yet. */
open class UnavailableMlGateway : MlGateway {
    override suspend fun embedText(text: String, supersede: String?): Embedding =
        Embedding.Unavailable(SearchUnavailable.ModelMissing)

    override suspend fun embedRegion(
        mediaId: MediaId,
        region: NormBox?,
        supersede: String?,
    ): Embedding = Embedding.Unavailable(SearchUnavailable.ModelMissing)

    override fun hintSearchLikely() = Unit

    override fun textEncoderState(): TextEncoderState = TextEncoderState.Missing

    override suspend fun understandImage(mediaId: MediaId): UnderstandImageResult =
        UnderstandImageResult.RuntimeUnavailable

    override fun observeImageIndexed(mediaId: MediaId): Flow<Boolean> = emptyFlow()

    override suspend fun detectFaces(mediaId: MediaId): List<FaceDetection>? = null

    override suspend fun detectGarments(
        mediaId: MediaId,
        visible: Boolean,
    ): List<GarmentDetection>? = null

    open override suspend fun segmentSubject(
        mediaId: MediaId,
        point: NormPoint?,
        supersedeKey: String?,
    ): SubjectCutoutResult = SubjectCutoutResult.Failure(SubjectCutoutFailure.RuntimeUnavailable)

    open override suspend fun segmentAll(mediaId: MediaId): SubjectCutoutResult =
        SubjectCutoutResult.Failure(SubjectCutoutFailure.RuntimeUnavailable)

    override suspend fun embedGarment(mediaId: MediaId, box: NormBox): FloatArray? = null

    override fun coverage(space: IndexSpace): Flow<SpaceProgress> = emptyFlow()

    override val runtime: Flow<RuntimeSnapshot> =
        kotlinx.coroutines.flow.flowOf(RuntimeSnapshot.Idle)

    override suspend fun enqueueLibraryIndex() = Unit

    override suspend fun finishNow(): Boolean = false

    override suspend fun pause(): Boolean = false

    override suspend fun resume(): Boolean = false
}

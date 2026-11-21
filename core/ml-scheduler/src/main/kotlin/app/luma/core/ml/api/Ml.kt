package app.luma.core.ml.api

import app.luma.core.model.AnalysisCursor
import app.luma.core.model.FacePage
import app.luma.core.model.IndexSpace
import app.luma.core.model.NormRect
import app.luma.core.model.ObjectPage
import app.luma.core.model.OcrPage
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The one entry point features use (ml-runtime.md section 8). UI-process singleton bound in
 * :core:ml; a client of the Conductor in the `:ml` process (section 12). The in-process
 * implementation (`MlRuntime`) is the same code behind a different transport.
 *
 * Contract for callers:
 * 1. Never call a backend directly. All inference goes through [Ml].
 * 2. Pass IDs and regions, never bitmaps. The runtime owns decode and buffers.
 * 3. Choose the lowest [Priority] that is still correct; always set `supersede` for anything driven
 *    by user input.
 * 4. Handle [MlResult.Unavailable] and `degraded` in UI states.
 *
 * Every member is main-safe: the implementation never blocks the caller's thread.
 */
public interface Ml {
    /** One result. Cancelling the caller's coroutine cancels/abandons the job. */
    public suspend fun <R> run(
        task: MlTask<R>,
        priority: Priority = Priority.Interactive,
        /** EDF within class; drives the degrade policy. */
        deadline: Duration? = null,
        /** A newer job with the same key cancels the older one. */
        supersede: SupersessionKey? = null,
    ): MlResult<R>

    /** Progressive results (ANN stage B then C, segmentation low-res then final, ...). */
    public fun <R> stream(
        task: MlTask<R>,
        priority: Priority = Priority.Interactive,
        supersede: SupersessionKey? = null,
    ): Flow<Partial<R>>

    /** Declares intent ("I'm about to need X"). Raises P(use); never forces over budget. */
    public fun hint(hint: Hint, ttl: Duration = 3.seconds): HintLease

    /** Durable, resumable library work. Idempotent: re-enqueue is a no-op for done items. */
    public suspend fun enqueueBulk(plan: BulkPlan)

    /** Bounded replay of ledger-committed image vectors. Null means temporarily unavailable. */
    public suspend fun imageVectorPage(after: ImageVectorCursor): ImageVectorPage? = null

    /**
     * Bounded replay of durable OCR results, ordered by `(sequence, assetId)` and capped at
     * [app.luma.core.ml.wire.Wire.MAX_OCR_RECORDS] records. Only rows that still join a committed
     * ledger row are exposed; a cursor returned unchanged means "nothing new yet". Null means
     * temporarily unavailable (runtime restarting, or understanding consent is off).
     */
    public suspend fun ocrPage(after: AnalysisCursor): OcrPage? = null

    /** Object results, same cursor contract as [ocrPage]. Not produced on this build. */
    public suspend fun objectPage(after: AnalysisCursor): ObjectPage? = null

    /** Face results, same cursor contract as [ocrPage]. Not produced on this build. */
    public suspend fun facePage(after: AnalysisCursor): FacePage? = null

    /** Coarse coverage ("Search ready for 8,240 of 12,300"); at most ~4 Hz. */
    public fun coverage(space: IndexSpace): StateFlow<Coverage>

    /** Runtime snapshot for the dev overlay and Settings; at most ~4 Hz. */
    public val state: StateFlow<RuntimeState>
}

public enum class Priority {
    /** C0: a user is waiting; result on screen in the next few hundred ms. */
    Interactive,
    /** C1: things on screen or one gesture away. */
    Visible,
    /** C2: predicted, may be wasted; energy-capped. */
    Speculative,
    /** C3: library work the user asked for. */
    Bulk,
    /** C4: maintenance, only in charging + idle windows. */
    Opportunistic,
}

/** Tasks features may submit. Requests are small value types; pixels never cross the boundary. */
public sealed interface MlTask<R> {
    /** Query/caption text embedding (Matryoshka-truncated and re-normalized to [dims]). */
    public data class EmbedText(val text: String, val dims: Int = 256) : MlTask<Vector>

    /**
     * Example-image or region query vector, produced with the query role in the active corpus
     * space. A whole-image asset with a stored vector never needs this; it exists so "find similar"
     * works for a photo the index has not learned yet (and so region queries are real). The catalog
     * ranks the returned vector itself, keeping visibility and scope in the one place that owns
     * them.
     */
    public data class EmbedImage(
        val asset: AssetId,
        val region: NormRect? = null,
        val dims: Int = 256,
    ) : MlTask<Vector>

    public data class Search(val query: Query, val scope: Scope, val k: Int = 200) :
        MlTask<RankedHits>

    /** "Find similar": a stored vector lookup when indexed (zero inference). */
    public data class Similar(
        val asset: AssetId,
        val region: NormRect? = null,
        val scope: Scope,
    ) : MlTask<RankedHits>

    public data class Detect(val asset: AssetId, val kind: DetectKind) : MlTask<List<Detection>>

    /** Runs or reuses the segmentation encoder for [asset]; the session lives for one image. */
    public data class SegmentPrepare(val asset: AssetId) : MlTask<SegSession>

    public data class SegmentPoint(val session: SegSession, val prompts: List<Prompt>) :
        MlTask<Mask>

    public data class Ocr(val asset: AssetId, val scripts: Set<Script>) : MlTask<TextLayout>

    /** Local or cloud generation. */
    public data class Generate(val request: GenRequest, val target: GenTarget) : MlTask<GenResult>

    /**
     * Addition to section 8 (members are only ever added): one-tap subject lift with a soft alpha
     * matte (subject.matte slot, ormbg/ISNet). [region] restricts the lift to a box.
     */
    public data class SubjectMatte(val asset: AssetId, val region: NormRect? = null) : MlTask<Mask>
}

public sealed interface MlResult<out R> {
    public data class Ok<R>(val value: R, val degraded: Degradation? = null) : MlResult<R>

    /** Model absent, scope, device, restarting. Never an error state for the UI. */
    public data class Unavailable(val reason: UnavailableReason) : MlResult<Nothing>

    public data class Failed(val error: MlError) : MlResult<Nothing>
}

/** One emission of [Ml.stream]: a complete replacement value, never a delta. */
public sealed interface Partial<out R> {
    /**
     * [stage] increases monotonically (search: 1 = int8 stage B, 2 = rerank stage C). The last
     * emission of a successful stream has [isFinal] = true.
     */
    public data class Value<out R>(
        val value: R,
        val stage: Int,
        val isFinal: Boolean,
        val degraded: Degradation? = null,
    ) : Partial<R>

    public data class Unavailable(val reason: UnavailableReason) : Partial<Nothing>

    public data class Failed(val error: MlError) : Partial<Nothing>
}

public sealed interface Hint {
    /** Finger down on the Search circle (not up): text encoder to Hot, index pages touched. */
    public data object SearchLikely : Hint

    /** Viewer dwell > 400 ms: speculative detector boxes and ANN neighbours (C2). */
    public data class ViewerDwell(val asset: AssetId) : Hint

    /** Viewer long-press or Edit pressed down: segmentation encoder to Prepared/Hot. */
    public data class EditorLikely(val asset: AssetId) : Hint

    /** Explore -> People: face-stream weight x4. */
    public data object PeopleOpen : Hint

    /**
     * A viewer photo may offer the automatic cutout: climb `subject.matte` (ormbg) for the open
     * page. C1, hinted, and never over budget; a refused load simply means no glow. The lease is
     * closed on viewer exit, so the graph is not held for the rest of the session.
     */
    public data object MatteLikely : Hint

    /** Wardrobe builder open. */
    public data object WardrobeBuilder : Hint
}

/** Returned by [Ml.hint]. Close it when the intent ends; renew to extend. */
public interface HintLease : AutoCloseable {
    public fun renew(ttl: Duration = 3.seconds)

    override fun close()
}

/**
 * Supersession keys. Submitting a job with the same key cancels queued older jobs immediately and
 * abandons a running one (its in-flight invoke finishes; the result is dropped).
 */
@JvmInline
public value class SupersessionKey(public val value: String) {
    public companion object {
        public val SearchQuery: SupersessionKey = SupersessionKey("search.query")
        public val FindSimilar: SupersessionKey = SupersessionKey("viewer.similar")

        public fun editorSegment(asset: AssetId): SupersessionKey =
            SupersessionKey("editor.segment:${asset.value}")

        public fun viewerDetect(asset: AssetId): SupersessionKey =
            SupersessionKey("viewer.detect:${asset.value}")
    }
}

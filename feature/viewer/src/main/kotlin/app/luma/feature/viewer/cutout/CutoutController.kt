package app.luma.feature.viewer.cutout

import app.luma.core.data.cutout.CutoutGeometry
import app.luma.core.data.ml.CutoutAvailability
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.SubjectCutoutFailure
import app.luma.core.data.ml.SubjectCutoutResult
import app.luma.core.data.ml.SubjectCutoutSource
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A landed cutout, ready to draw and act on. Alpha is bounded (model output, about 1 MB). */
class Cutout(
    val mediaId: MediaId,
    val revision: Long,
    val alpha: ByteArray,
    val maskWidth: Int,
    val maskHeight: Int,
    val bbox: NormBox?,
    val coverage: Float,
    val score: Float,
    val calibrated: Boolean,
    val source: SubjectCutoutSource,
    /** Closed normalized polyline; safe to build one Path from. */
    val contour: FloatArray,
)

enum class CutoutPhase {
    Idle,

    /**
     * The phone cannot start a cutout right now (warm, low battery or the runtime is busy). This is
     * **not** a failure: the subject is still there, nothing was queued, and the line retires
     * itself. The viewer must never render it as an error or block the photo for it.
     */
    Waiting,

    /** One interactive job is running. Chrome stays as it was; no dim, no lift. */
    Working,

    /** A point cutout is ready: the overlay and its actions are available. */
    Ready,

    /** Honest failure; the message stays until dismissed or the page changes. */
    Failed,
}

/** Coarse viewer state for the cutout. Transitions only: never per frame, never per mask pixel. */
data class CutoutUi(
    val phase: CutoutPhase = CutoutPhase.Idle,
    val cutout: Cutout? = null,
    val failure: SubjectCutoutFailure? = null,
    val point: NormPoint? = null,
    /** The pre-flight refusal for [CutoutPhase.Waiting]; null for every other phase. */
    val availability: CutoutAvailability? = null,
    /** Monotonic request id: a stale result can never replace a newer gesture. */
    val generation: Long = 0,
)

/**
 * The cutout state machine and cache. One instance per viewer; the photo is the only key, and a
 * result is dropped unless its media id and revision still match the request.
 *
 * Cancellation is the default: a page change, a new point, details opening or the viewer closing
 * cancels the in-flight ML job. The controller never decodes pixels and never touches the main
 * thread beyond posting a state transition.
 */
class CutoutController(
    private val ml: MlGateway,
    private val scope: CoroutineScope,
) {
    private val mutable = MutableStateFlow(CutoutUi())
    val state: StateFlow<CutoutUi> = mutable.asStateFlow()

    private val sequence = AtomicLong(0)
    private var job: Job? = null
    private var refusalJob: Job? = null

    /** Bounded cache: one mask per photo, valid only for the revision it came from. */
    private val cache =
        object : LinkedHashMap<Long, Cutout>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Cutout>?) =
                size > 2
        }

    /** Fires once when a mask lands. The viewer attaches the haptic tick. */
    var onDetected: (() -> Unit)? = null

    /**
     * Seeds the automatic mask the hint computed, so a long-press inside its contour reaches
     * [CutoutPhase.Ready] with zero inference. The gate withholds the light, never the cutout.
     */
    fun seed(cutout: Cutout) {
        cache[cutout.mediaId.value] = cutout
    }

    /**
     * True when a long-press at [point] on this [mediaId] and [revision] would reach
     * [CutoutPhase.Ready] from the seeded mask with no inference. The hint uses this as its
     * absolute promise test: no outline is drawn unless the press it teaches can actually produce
     * actions.
     */
    fun pressWouldProduce(mediaId: MediaId, revision: Long, point: NormPoint): Boolean {
        val cut = cache[mediaId.value]?.takeIf { it.revision == revision } ?: return false
        return CutoutGeometry.contains(cut.alpha, cut.maskWidth, cut.maskHeight, point)
    }

    /**
     * Long-press at a normalized photo point. The tap point is the positive prompt.
     *
     * The power/thermal gate is checked **before** [CutoutPhase.Working] is published, so a phone
     * that cannot run the model never shows a reveal, a spinner or an error; it gets one calm
     * [CutoutPhase.Waiting] line and nothing is queued.
     */
    fun request(item: MediaItem, point: NormPoint) {
        if (item.kind != MediaKind.Image) {
            mutable.value =
                CutoutUi(phase = CutoutPhase.Failed, failure = SubjectCutoutFailure.Video)
            return
        }
        job?.cancel()
        refusalJob?.cancel()
        refusalJob = null
        val gen = sequence.incrementAndGet()
        val cached = cache[item.id.value]?.takeIf { it.revision == item.revision }
        if (
            cached != null &&
                CutoutGeometry.contains(cached.alpha, cached.maskWidth, cached.maskHeight, point)
        ) {
            mutable.value =
                CutoutUi(
                    phase = CutoutPhase.Ready,
                    cutout = cached,
                    point = point,
                    generation = gen,
                )
            onDetected?.invoke()
            return
        }
        // The pre-flight is cheap and off-main. Until it answers, nothing is published: no reveal,
        // no copy. A release during the check bumps the generation and the answer is dropped.
        mutable.value = CutoutUi(phase = CutoutPhase.Idle, point = point, generation = gen)
        job = scope.launch {
            val availability =
                try {
                    ml.cutoutAvailability()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    CutoutAvailability.Ready
                }
            if (mutable.value.generation != gen) return@launch
            if (availability == CutoutAvailability.ModelMissing) {
                // The pack never arrived: a condition with a way out, not "busy". Published as an
                // honest failure that stays, because the gesture cannot work until the download
                // happens — a 4.5 s calm line would hide the one fact that matters.
                mutable.value =
                    CutoutUi(
                        phase = CutoutPhase.Failed,
                        failure = SubjectCutoutFailure.ModelMissing,
                        point = point,
                        generation = gen,
                    )
                return@launch
            }
            if (availability != CutoutAvailability.Ready) {
                refuse(availability, point, gen)
                return@launch
            }
            mutable.value = CutoutUi(phase = CutoutPhase.Working, point = point, generation = gen)
            val result = ioCutout {
                ml.segmentSubject(
                    item.id,
                    point,
                    supersedeKey = "viewer.cutout:${item.id.value}",
                )
            }
            if (mutable.value.generation != gen) return@launch
            when (result) {
                is SubjectCutoutResult.Ok -> {
                    if (result.revision != item.revision && result.revision != 0L) {
                        mutable.value =
                            CutoutUi(
                                phase = CutoutPhase.Failed,
                                failure = SubjectCutoutFailure.SessionLost,
                                generation = gen,
                            )
                        return@launch
                    }
                    val cut = toCutout(result)
                    cache[item.id.value] = cut
                    mutable.value =
                        CutoutUi(
                            phase = CutoutPhase.Ready,
                            cutout = cut,
                            point = point,
                            generation = gen,
                        )
                    onDetected?.invoke()
                }
                is SubjectCutoutResult.Failure ->
                    if (result.reason == SubjectCutoutFailure.Throttled) {
                        // The gate was checked first; a refusal that still leaks through is
                        // contention, not a failure. Say it calmly and once.
                        refuse(CutoutAvailability.Busy, point, gen)
                    } else {
                        mutable.value =
                            CutoutUi(
                                phase = CutoutPhase.Failed,
                                failure = result.reason,
                                point = point,
                                generation = gen,
                            )
                    }
            }
        }
    }

    /**
     * The finger lifted before the reveal committed. Drop the pending job and the state, but keep a
     * ready cutout: once the mask has landed the gesture is already complete.
     */
    fun cancelWorking() {
        val phase = mutable.value.phase
        if (phase != CutoutPhase.Working && phase != CutoutPhase.Idle) return
        job?.cancel()
        job = null
        mutable.value = CutoutUi(generation = sequence.incrementAndGet())
    }

    /** One calm line, no error, no queue. It retires itself so it can never become a nag. */
    private fun refuse(availability: CutoutAvailability, point: NormPoint, gen: Long) {
        mutable.value =
            CutoutUi(
                phase = CutoutPhase.Waiting,
                availability = availability,
                point = point,
                generation = gen,
            )
        refusalJob?.cancel()
        refusalJob = scope.launch {
            delay(REFUSAL_MS)
            if (mutable.value.generation == gen && mutable.value.phase == CutoutPhase.Waiting)
                mutable.value = CutoutUi()
        }
    }

    /** Tap/scrim/back/scroll: cancel the job, drop the overlay. A cached mask stays cached. */
    fun dismiss() {
        job?.cancel()
        job = null
        refusalJob?.cancel()
        refusalJob = null
        mutable.value = CutoutUi()
    }

    /** The page left or the viewer closed. */
    fun clear() {
        dismiss()
        cache.clear()
    }

    private suspend fun ioCutout(block: suspend () -> SubjectCutoutResult): SubjectCutoutResult =
        try {
            // The runtime has its own deadline; this is the UI's final bound so a wedged binder
            // call cannot leave the reveal waiting forever. A timeout is contention, not failure.
            withTimeoutOrNull(UI_TIMEOUT_MS) { block() }
                ?: SubjectCutoutResult.Failure(SubjectCutoutFailure.Throttled)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            SubjectCutoutResult.Failure(SubjectCutoutFailure.Failed)
        }

    private fun toCutout(result: SubjectCutoutResult.Ok) =
        Cutout(
            mediaId = result.mediaId,
            revision = result.revision,
            alpha = result.alpha,
            maskWidth = result.width,
            maskHeight = result.height,
            bbox = result.bbox,
            coverage = result.coverage,
            score = result.score,
            calibrated = result.calibrated,
            source = result.source,
            contour = result.contour,
        )

    private companion object {
        const val UI_TIMEOUT_MS = 12_000L

        /** A calm refusal is one line, once. Long enough to read, short enough to never nag. */
        const val REFUSAL_MS = 4_500L
    }
}

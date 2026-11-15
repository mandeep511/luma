package app.luma.feature.viewer.cutout

import app.luma.core.data.cutout.CutoutGeometry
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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

    /** Long-press at a normalized photo point. The tap point is the positive prompt. */
    fun request(item: MediaItem, point: NormPoint) {
        if (item.kind != MediaKind.Image) {
            mutable.value =
                CutoutUi(phase = CutoutPhase.Failed, failure = SubjectCutoutFailure.Video)
            return
        }
        job?.cancel()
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
        mutable.value = CutoutUi(phase = CutoutPhase.Working, point = point, generation = gen)
        job = scope.launch {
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

    /** Tap/scrim/back/scroll: cancel the job, drop the overlay. A cached mask stays cached. */
    fun dismiss() {
        job?.cancel()
        job = null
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
            // call cannot leave the bar saying "Finding the subject…" forever.
            withTimeoutOrNull(UI_TIMEOUT_MS) { block() }
                ?: SubjectCutoutResult.Failure(SubjectCutoutFailure.Throttled)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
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
    }
}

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
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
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

    /** The runtime offered a subject. The user must ask before anything lifts. */
    Suggestion,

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
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    private val mutable = MutableStateFlow(CutoutUi())
    val state: StateFlow<CutoutUi> = mutable.asStateFlow()

    private val sequence = AtomicLong(0)
    private var job: Job? = null
    private var suggestionJob: Job? = null
    private var suggestionExpiry: Job? = null

    /** Bounded cache: one mask per photo, valid only for the revision it came from. */
    private val cache =
        object : LinkedHashMap<Long, Cutout>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Cutout>?) =
                size > 2
        }

    /** Photos already tested for an automatic subject in this viewer session. */
    private val attempted = HashSet<Long>(4)

    private var lastAttemptAt = 0L
    private var lastMediaId: Long = -1L

    /** Fires once when a mask lands. The viewer attaches the haptic tick. */
    var onDetected: (() -> Unit)? = null

    /** Settings › AI & search › Things you touch in the viewer. Suggestion only. */
    val suggestionsEnabled: StateFlow<Boolean> =
        settings.observe(SettingKeys.AiObjectActions).stateIn(scope, SharingStarted.Eagerly, true)

    @Volatile
    var suggestionsAllowed: Boolean = true
        /**
         * The viewer says why a suggestion is not welcome right now (reduced motion, details open,
         * a zoom or a settle in progress). Never lifts anything on its own.
         */
        set

    /** Sheet open / video / selecting: suppress any pending suggestion, keep a ready cutout. */
    fun suppressSuggestions() {
        suggestionJob?.cancel()
        suggestionJob = null
        if (mutable.value.phase == CutoutPhase.Suggestion) mutable.value = CutoutUi()
    }

    /** A new page settled. One shot per photo, at most one attempt every two seconds. */
    fun onSettled(item: MediaItem) {
        if (lastMediaId != item.id.value) {
            // A mask is only valid for the photo and revision it came from.
            cache.clear()
            lastMediaId = item.id.value
        }
        suppressSuggestions()
        if (item.kind != MediaKind.Image || !suggestionsAllowed || !suggestionsEnabled.value) return
        if (item.id.value in attempted) return
        val now = System.currentTimeMillis()
        if (now - lastAttemptAt < MIN_ATTEMPT_GAP_MS) return
        val id = item.id
        val revision = item.revision
        suggestionJob = scope.launch {
            delay(SUGGEST_DELAY_MS)
            if (!suggestionsAllowed || !suggestionsEnabled.value) return@launch
            if (mutable.value.phase != CutoutPhase.Idle) return@launch
            lastAttemptAt = System.currentTimeMillis()
            attempted += id.value
            val result = ioCutout { ml.segmentAll(id) }
            if (result !is SubjectCutoutResult.Ok) return@launch
            if (result.revision != revision) return@launch
            // Only a calibrated high-confidence result may suggest. The shipped slots do not
            // report one, so a hardcoded 1f matte score never becomes an unsolicited lift.
            if (!result.calibrated || result.score < SUGGESTION_MIN_SCORE) return@launch
            val cut = toCutout(result)
            cache[id.value] = cut
            mutable.value =
                CutoutUi(
                    phase = CutoutPhase.Suggestion,
                    cutout = cut,
                    generation = sequence.incrementAndGet(),
                )
            onDetected?.invoke()
            suggestionExpiry?.cancel()
            suggestionExpiry = scope.launch {
                delay(SUGGESTION_EXPIRY_MS)
                if (mutable.value.cutout === cut) mutable.value = CutoutUi()
            }
        }
    }

    /** Long-press at a normalized photo point. The tap point is the positive prompt. */
    fun request(item: MediaItem, point: NormPoint) {
        if (item.kind != MediaKind.Image) {
            mutable.value =
                CutoutUi(phase = CutoutPhase.Failed, failure = SubjectCutoutFailure.Video)
            return
        }
        suggestionJob?.cancel()
        suggestionJob = null
        suggestionExpiry?.cancel()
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
        lastMediaId = item.id.value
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

    /** Tap the suggestion pill: promote the offered mask without another inference. */
    fun liftSuggestion() {
        val cut = mutable.value.cutout ?: return
        if (mutable.value.phase != CutoutPhase.Suggestion) return
        suggestionExpiry?.cancel()
        mutable.value =
            CutoutUi(
                phase = CutoutPhase.Ready,
                cutout = cut,
                point = null,
                generation = sequence.incrementAndGet(),
            )
        onDetected?.invoke()
    }

    /** Tap/scrim/back/scroll: cancel the job, drop the overlay. A cached mask stays cached. */
    fun dismiss() {
        job?.cancel()
        job = null
        suggestionJob?.cancel()
        suggestionJob = null
        suggestionExpiry?.cancel()
        suggestionExpiry = null
        mutable.value = CutoutUi()
    }

    /** The page left or the viewer closed. */
    fun clear() {
        dismiss()
        attempted.clear()
        cache.clear()
        lastMediaId = -1L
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
        /** Let the page settle and chrome recede before asking the runtime for a subject. */
        const val SUGGEST_DELAY_MS = 1_200L
        const val SUGGESTION_EXPIRY_MS = 6_000L
        const val MIN_ATTEMPT_GAP_MS = 2_000L
        const val SUGGESTION_MIN_SCORE = 0.90f
        const val UI_TIMEOUT_MS = 12_000L
    }
}

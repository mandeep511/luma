package app.luma.feature.viewer.cutout

import app.luma.core.data.cutout.CachedMask
import app.luma.core.data.cutout.CutoutGate
import app.luma.core.data.cutout.CutoutHintRepository
import app.luma.core.data.cutout.GateStats
import app.luma.core.data.cutout.Verdict
import app.luma.core.data.ml.CutoutAvailability
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.SubjectCutoutResult
import app.luma.core.data.ml.SubjectCutoutSource
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.NormPoint
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Only a gate-approved matte may answer a press. Ambiguous photos use point inference.
 *
 * Timing: check cache at 150 ms, cold inference at 700 ms; cue at 1,200 ms; hard cutoff 2,000 ms.
 * During the ~360 ms compute: nothing. No ring, no hairline, no progress copy — a progress
 * indicator here is the spinner-as-answer anti-pattern. If the mask is not ready by 2.0 s the cue
 * is dropped and the mask is still cached for the gesture.
 */
class CutoutHintController(
    private val ml: MlGateway,
    private val store: CutoutHintRepository,
    private val settings: SettingsStore,
    private val cutout: CutoutController,
    private val scope: CoroutineScope,
    private val glow: Boolean = false,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Monotonic milliseconds; virtual time in tests, `System.nanoTime` in production. */
    private val mono: () -> Long = { System.nanoTime() / 1_000_000L },
    /** Store/catalog work only. Tests inject the scheduler's dispatcher so time stays virtual. */
    private val io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutable = MutableStateFlow(CutoutHintUi())
    val ui: StateFlow<CutoutHintUi> = mutable.asStateFlow()

    /** The study flag; [enabledNow] also requires the existing "Things you touch" opt-out. */
    val enabled: StateFlow<Boolean> = settings.observe(SettingKeys.LabsCutoutGlow)

    private val objectActions = settings.observe(SettingKeys.AiObjectActions)

    /**
     * The viewer says why a hint is not welcome right now (paging, zoom, details, selection, a
     * gesture). Never a hint while the user is reading the photo. Written on the main thread.
     */
    @Volatile var hintsAllowed: Boolean = true

    private var job: Job? = null
    private var viewerActive = false
    private var retired = false
    private var cacheOpened = false
    private var attempts = 0
    private var nextAttempt = 0L

    private var lastSettledId: Long = Long.MIN_VALUE
    private var lastSettledRevision: Long = Long.MIN_VALUE
    private var settledAtMono: Long = 0L
    private var currentMask: CachedMask? = null
    private var passSeq: Long = 0L
    private var heldForLongPress = false

    /**
     * Session policy, in memory on purpose: a "session" is one viewer, not the process lifetime.
     */
    private var sessionGlows: Int = 0
    private var ignoredGlows: Int = 0
    private var lastGlowWall: Long = 0L

    /** Two-entry memory layer in front of the disk LRU; the mask is ~1 MB. */
    private val memory = ArrayDeque<CachedMask>(2)

    private fun enabledNow(): Boolean = enabled.value && objectActions.value

    /** Entering a viewer never loads the matte or touches disk. */
    fun onViewerEnter() {
        viewerActive = true
    }

    fun onViewerExit() {
        viewerActive = false
        cancel()
        lastSettledId = Long.MIN_VALUE
        lastSettledRevision = Long.MIN_VALUE
        memory.clear()
    }

    fun onTrimMemory() {
        cancel()
        memory.clear()
        store.onTrimMemory()
    }

    /**
     * A new page settled. One attempt per `(id, revision)`; the row and cache remember earlier
     * ones.
     */
    fun onSettled(item: MediaItem) {
        if (item.id.value == lastSettledId && item.revision == lastSettledRevision) return
        cancel()
        // Drop the previous page's contour: a page change exits immediately, no tail.
        mutable.value = CutoutHintUi()
        settledAtMono = mono()
        if (item.kind != MediaKind.Image) return
        if (!viewerActive || retired || !enabledNow() || !hintsAllowed) return
        if (sessionCapReached()) return
        val id = item.id
        val revision = item.revision
        lastSettledId = id.value
        lastSettledRevision = revision
        job = scope.launch {
            // Skip transient pages before touching the database.
            delay(DEBOUNCE_MS)

            // The hint is speculative work: a warm phone or a low battery must never pay for
            // it. The explicit gesture still checks the same gate and says so calmly.
            val availability =
                try {
                    ml.cutoutAvailability()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@launch
                }
            if (availability != CutoutAvailability.Ready) return@launch

            if (withContext(io) { store.isRetired() }) {
                retired = true
                return@launch
            }
            // The veto is cheap and needs the catalog; it runs before any inference.
            val facts = withContext(io) { store.facts(item) }
            CutoutGate.veto(facts)?.let { reason ->
                val stats = GateStats.empty(aspect(item))
                withContext(io) {
                    store.record(id, revision, stats, Verdict.Silent(reason))
                }
                store.recordAudit(
                    id = id,
                    revision = revision,
                    stats = stats,
                    verdict = Verdict.Silent(reason),
                    computedMask = false,
                    gateMillis = 0,
                    maskMillis = 0,
                    source = "veto",
                )
                return@launch
            }
            val row = withContext(io) { store.hint(id, revision) }
            if (row?.verdict?.startsWith(SILENT_PREFIX) == true) return@launch
            if (!cacheOpened) {
                withContext(io) { store.open() }
                cacheOpened = true
            }

            var source = "memory"
            var maskMillis = 0
            var decided: Verdict? = null

            var resolved = memory.firstOrNull { it.id == id && it.revision == revision }
            if (resolved == null) {
                resolved = withContext(io) { store.cachedMask(id, revision) }
                if (resolved != null) {
                    source = "disk"
                    remember(resolved)
                }
            }
            if (row?.glowedAt != null) {
                resolved
                    ?.takeIf { CutoutGate.evaluate(it.stats) is Verdict.Glow }
                    ?.let {
                        currentMask = it
                        cutout.seed(it.toCutout())
                    }
                // Once per photo, ever: a glowed photo never glows again; a silent verdict is
                // terminal for this revision/model and is not retried.
                return@launch
            }

            if (resolved == null) {
                // Budget actual attempts, including failures, cancellations and rejected masks.
                if (attempts >= MAX_ATTEMPTS || mono() < nextAttempt) return@launch
                delay((COLD_DWELL_MS - (mono() - settledAtMono)).coerceAtLeast(0L))
                if (
                    !enabledNow() || !hintsAllowed || retired || mono() - settledAtMono >= CUTOFF_MS
                )
                    return@launch
                val lease = ml.holdMatteWarm() ?: return@launch
                source = "inference"
                val started = mono()
                attempts++
                nextAttempt = started + SESSION_MIN_GAP_MS
                val result =
                    try {
                        ml.segmentAll(id)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    } finally {
                        lease.close()
                    }
                maskMillis = (mono() - started).toInt()
                if (result !is SubjectCutoutResult.Ok) return@launch
                if (result.revision != revision) return@launch
                val gateStart = mono()
                val stats =
                    withContext(io) {
                        CutoutGate.statsOf(result.alpha, result.width, result.height)
                    }
                val verdict = CutoutGate.evaluate(stats)
                val gateMillis = (mono() - gateStart).toInt()
                val built =
                    CachedMask(
                        id = id,
                        revision = revision,
                        model = store.modelVersion,
                        width = result.width,
                        height = result.height,
                        alpha = result.alpha,
                        contour = result.contour,
                        stats = stats,
                        verdict = verdict,
                    )
                withContext(io) {
                    if (verdict is Verdict.Glow) store.cacheMask(built)
                    store.record(id, revision, stats, verdict)
                }
                if (verdict is Verdict.Glow) remember(built)
                decided = verdict
                store.recordAudit(
                    id = id,
                    revision = revision,
                    stats = stats,
                    verdict = decided,
                    computedMask = true,
                    gateMillis = gateMillis,
                    maskMillis = maskMillis,
                    source = source,
                )
                resolved = built
            }

            val mask = resolved
            if (decided == null) {
                // A cached mask is still gated here: the band can change after calibration, and
                // the stored verdict is evidence, not a standing permission.
                val gateStart = mono()
                val fresh = CutoutGate.evaluate(mask.stats)
                store.recordAudit(
                    id = id,
                    revision = revision,
                    stats = mask.stats,
                    verdict = fresh,
                    computedMask = true,
                    gateMillis = (mono() - gateStart).toInt(),
                    maskMillis = 0,
                    source = source,
                )
                decided = fresh
            }
            if (decided !is Verdict.Glow) return@launch
            currentMask = mask
            val prepared = mask.toCutout()
            cutout.seed(prepared)

            if (ignoredGlows >= IGNORED_BEFORE_TIGHT && !CutoutGate.inTightGlowBand(mask.stats))
                return@launch

            if (!glow) return@launch
            val box = prepared.bbox ?: return@launch
            val centre = NormPoint((box.left + box.right) / 2f, (box.top + box.bottom) / 2f)
            if (!cutout.pressWouldProduce(id, revision, centre)) return@launch

            val elapsed = mono() - settledAtMono
            // Hard cutoff: a mask that arrives later is cached but does not glow on this open.
            if (elapsed >= CUTOFF_MS) return@launch
            val cueIn = max(0L, CUE_MS - elapsed)
            if (cueIn > 0) delay(cueIn)
            if (!hintsAllowed || !enabledNow() || sessionCapReached()) return@launch

            val now = clock()
            sessionGlows++
            lastGlowWall = now
            // Written when the glow starts: a viewer closed mid-animation counts as shown.
            withContext(io) { store.markGlowed(id, revision, now) }
            passSeq++
            mutable.value =
                CutoutHintUi(
                    phase = CutoutHintPhase.Glowing,
                    contour = mask.contour,
                    crossFade = false,
                    pass = passSeq,
                )
        }
    }

    /**
     * A pointer went down while the glow is up. Outside the contour the gesture wins immediately
     * (90 ms exit, bloom first). Inside, the glow holds: the next 500 ms decide whether this is the
     * long-press the hint taught, and [pressInside] answers it.
     */
    fun onPointerDown(point: NormPoint?) {
        // With the glow off there is no cue to resolve: a touch must not cancel the silent
        // prefetch, which is the one thing the hint still does in a shipping build.
        if (!glow) return
        if (mutable.value.phase != CutoutHintPhase.Glowing) {
            // A touch while the mask is still computing cancels the job and the cue.
            onTouch()
            return
        }
        val mask = currentMask
        if (
            point != null &&
                mask != null &&
                app.luma.core.data.cutout.CutoutGeometry.contains(
                    mask.alpha,
                    mask.width,
                    mask.height,
                    point,
                )
        ) {
            heldForLongPress = true
            return
        }
        onTouch()
    }

    /** The finger left without a long-press: the tap/scroll wins, exit in 90 ms. */
    fun onPointerUp() {
        if (!glow) return
        if (heldForLongPress && mutable.value.phase == CutoutHintPhase.Glowing) onTouch()
        heldForLongPress = false
    }

    /**
     * A pointer went down while the glow is up: the gesture wins. The composable fades it in 90 ms.
     * Outside the contour the point path runs normally; inside it, [pressInside] holds instead.
     */
    fun onTouch() {
        job?.cancel()
        job = null
        heldForLongPress = false
        if (mutable.value.phase == CutoutHintPhase.Glowing) {
            mutable.value = mutable.value.copy(phase = CutoutHintPhase.Idle)
        }
    }

    /**
     * Returns true when [point] lands inside the glow's own mask, meaning the long-press is the
     * gesture the hint taught. The glow then cross-fades to the static `Ready` contour in 120 ms.
     */
    fun pressInside(point: NormPoint): Boolean {
        if (!glow) return false
        val mask = currentMask ?: return false
        if (mutable.value.phase != CutoutHintPhase.Glowing) return false
        val inside =
            app.luma.core.data.cutout.CutoutGeometry.contains(
                mask.alpha,
                mask.width,
                mask.height,
                point,
            )
        if (!inside) {
            onTouch()
            return false
        }
        heldForLongPress = false
        mutable.value = mutable.value.copy(crossFade = true)
        return true
    }

    /** The one pass finished without a press: it was ignored, which tightens the session policy. */
    fun onPassComplete() {
        if (mutable.value.phase != CutoutHintPhase.Glowing) return
        if (mutable.value.crossFade) {
            mutable.value = CutoutHintUi()
            return
        }
        ignoredGlows++
        mutable.value = CutoutHintUi(phase = CutoutHintPhase.Shown, pass = mutable.value.pass)
    }

    /** The user lifted a cutout: the lesson landed. Retire the hint for the whole library. */
    fun onLifted() {
        // The glow may still be cross-fading into the static Ready edge; the composable ends that
        // one-shot and calls onPassComplete. Retiring is only the durable decision.
        if (retired) return
        retired = true
        job?.cancel()
        memory.clear()
        scope.launch(io) { store.retire() }
    }

    /** Page scroll, details/pane, selection, zoom, app pause, viewer close: exit immediately. */
    fun cancel() {
        job?.cancel()
        job = null
        currentMask = null
        if (mutable.value.phase != CutoutHintPhase.Idle) mutable.value = CutoutHintUi()
    }

    private fun sessionCapReached(): Boolean {
        // After three ignored glows the session may earn exactly one more, and only a tight-band
        // mask may take it. A literal cap of 1 with three already shown would forbid every later
        // glow, which would make the tighter-band rule meaningless.
        val cap = if (ignoredGlows >= IGNORED_BEFORE_TIGHT) sessionGlows + 1 else SESSION_MAX_GLOWS
        if (sessionGlows >= cap) return true
        return lastGlowWall != 0L && clock() - lastGlowWall < SESSION_MIN_GAP_MS
    }

    private fun remember(mask: CachedMask) {
        memory.removeAll { it.id == mask.id && it.revision == mask.revision }
        memory.addFirst(mask)
        while (memory.size > 2) memory.removeLast()
    }

    private fun aspect(item: MediaItem): Float =
        if (item.heightPx <= 0) 1f else item.widthPx.toFloat() / item.heightPx

    private fun CachedMask.toCutout(): Cutout =
        Cutout(
            mediaId = id,
            revision = revision,
            alpha = alpha,
            maskWidth = width,
            maskHeight = height,
            bbox = app.luma.core.data.cutout.CutoutGeometry.boundingBox(alpha, width, height),
            coverage = stats.areaFraction,
            // No automatic matte reports a quality or IoU score. These stay at their honest
            // neutral values; no code path reads them to decide anything.
            score = 0f,
            calibrated = false,
            source = SubjectCutoutSource.Automatic,
            contour = contour,
        )

    private companion object {
        const val MAX_ATTEMPTS = 3
        const val COLD_DWELL_MS = 700L
        const val DEBOUNCE_MS = 150L
        const val CUE_MS = 1_200L
        const val CUTOFF_MS = 2_000L
        const val SESSION_MAX_GLOWS = 3
        const val SESSION_MIN_GAP_MS = 20_000L
        const val IGNORED_BEFORE_TIGHT = 3
        const val SILENT_PREFIX = "silent:"
    }
}

/** Coarse hint state. Per-frame motion lives in the composable, not here. */
enum class CutoutHintPhase {
    Idle,

    /** Mask request in flight: **nothing** is drawn. Not a progress state. */
    Computing,

    /** The one pass is running. */
    Glowing,

    /** The pass was ignored and the photo is retired for this open. */
    Shown,
}

/**
 * The hint's renderable state. [contour] is the mask's own closed polyline in normalized image
 * coordinates; [pass] restarts the one-shot animation when a new pass begins.
 */
data class CutoutHintUi(
    val phase: CutoutHintPhase = CutoutHintPhase.Idle,
    val contour: FloatArray = EMPTY,
    /** The press landed inside the contour: cross-fade to the static Ready edge. */
    val crossFade: Boolean = false,
    val pass: Long = 0L,
) {
    private companion object {
        val EMPTY = FloatArray(0)
    }
}

package app.luma.feature.onboarding.ai

import android.content.res.Resources
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaAiSearchButton
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.R
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/** What the ring shows (first-run.md §9.1). Reasons are kept for the content description. */
enum class AiRingPhase {
    Off,
    WaitingWifi,
    WaitingOffline,
    WaitingSpace,
    Downloading,
    Understanding,
    PausedUser,
    PausedThermal,
    PausedSaver,
    /**
     * Waiting for a charger: always before the first pass, and after it while "Only while charging"
     * is on.
     */
    PausedCharger,
    /** A top-up is waiting for the battery threshold (only after the first index). */
    PausedBattery,
    Done,
    Upgrade;

    val isWaiting: Boolean
        get() = this == WaitingWifi || this == WaitingOffline || this == WaitingSpace

    val isPaused: Boolean
        get() =
            this == PausedUser ||
                this == PausedThermal ||
                this == PausedSaver ||
                this == PausedCharger ||
                this == PausedBattery
}

/**
 * The ring's input, already sampled and quantized: [fraction] moves in 0.5% steps, so equal states
 * compare equal and `distinctUntilChanged` drops no-op frames.
 *
 * @param searchReady [readyAt] photos are understood (or the first index is done); the sparkle
 *   turns accent and the circle breathes once when this first flips true.
 */
@Immutable
data class AiRingState(
    val phase: AiRingPhase,
    val fraction: Float = 0f,
    val searchReady: Boolean = false,
) {
    companion object {
        val Off = AiRingState(AiRingPhase.Off)
    }
}

/** Fraction step: 0.5% (first-run.md §16.1). */
private const val FRACTION_STEPS = 200

/**
 * Highest fraction before the first full index is done: the ring never closes early (D22). It's
 * exactly one 0.5% step below 1, so quantizing can't round it up.
 */
const val AI_RING_OPEN_CAP = 0.995f

/** Quantizes to 0.5% (rounds down, so 99.9% never shows as done). */
fun quantizeFraction(f: Float): Float =
    if (f.isNaN() || f <= 0f) 0f
    else if (f >= 1f) 1f else floor(f * FRACTION_STEPS) / FRACTION_STEPS

/**
 * Accessible photos that must be understood before Search is announced as ready (first-run.md
 * §9.3): all of a small library, otherwise a quarter, at most 2,000.
 */
fun readyAt(total: Int): Int = if (total < 500) total else min(2000, ceil(0.25 * total).toInt())

/**
 * Maps runtime progress to the ring (first-run.md §9.1). Pure.
 *
 * The ring completes ([AiRingPhase.Done], fraction 1) only when the first full index finishes.
 * Until then the fraction is capped at [AI_RING_OPEN_CAP], and being off the charger shows as
 * [AiRingPhase.PausedCharger] ("Waiting for a charger") whatever the runtime says.
 */
fun ringStateOf(p: IndexProgress): AiRingState {
    val first = p.firstIndexComplete
    val understoodFraction =
        if (p.accessible <= 0) 0f else p.understood.toFloat() / p.accessible.toFloat()
    val ready =
        first || (p.accessible > 0 && p.understood >= readyAt(p.accessible) && p.understood > 0)

    fun open(f: Float): Float {
        val q = quantizeFraction(f)
        return if (first) q else min(q, AI_RING_OPEN_CAP)
    }

    fun indexing(paused: AiRingPhase?): AiRingState {
        val phase =
            when {
                // D22: the first pass runs only on the charger. Off it, that's the reason shown.
                !first && !p.charging -> AiRingPhase.PausedCharger
                paused != null -> paused
                else -> AiRingPhase.Understanding
            }
        // A top-up that has caught up reads as done; the first pass only via firstIndexComplete.
        if (first && phase == AiRingPhase.Understanding && p.understood >= p.accessible)
            return AiRingState(AiRingPhase.Done, 1f, true)
        return AiRingState(phase, open(understoodFraction), ready)
    }

    return when (val ph = p.phase) {
        IndexPhase.Off -> AiRingState.Off
        is IndexPhase.Waiting ->
            AiRingState(
                when (ph.reason) {
                    WaitReason.Wifi -> AiRingPhase.WaitingWifi
                    WaitReason.Offline -> AiRingPhase.WaitingOffline
                    WaitReason.Space -> AiRingPhase.WaitingSpace
                },
                0f,
                ready,
            )
        IndexPhase.Downloading -> {
            val f = if (p.packMb <= 0) 0f else p.downloadedMb.toFloat() / p.packMb
            // The download completing is not the ring completing: cap it like the first pass.
            AiRingState(AiRingPhase.Downloading, min(quantizeFraction(f), AI_RING_OPEN_CAP), ready)
        }
        IndexPhase.Understanding -> indexing(null)
        is IndexPhase.Paused ->
            indexing(
                when (ph.reason) {
                    PauseReason.User -> AiRingPhase.PausedUser
                    PauseReason.Thermal -> AiRingPhase.PausedThermal
                    PauseReason.Saver -> AiRingPhase.PausedSaver
                    PauseReason.Charger -> AiRingPhase.PausedCharger
                    // The battery threshold applies only after the first pass (D22).
                    PauseReason.Battery ->
                        if (first) AiRingPhase.PausedBattery else AiRingPhase.PausedCharger
                }
            )
        IndexPhase.Done ->
            if (first) AiRingState(AiRingPhase.Done, 1f, true)
            // A runtime "done" before the first index is recorded complete is still indexing.
            else indexing(null)
        IndexPhase.Upgrade -> AiRingState(AiRingPhase.Upgrade, 0f, true)
    }
}

/** UI sampling for live progress: at most 4 Hz (first-run.md §16.1). */
val AI_RING_SAMPLE = 250.milliseconds

/**
 * Samples at [AI_RING_SAMPLE], maps with [ringStateOf] and drops repeats. Collect it off the
 * composition (for example `collectAsState`) and hand the ring a `() -> AiRingState` that reads the
 * resulting state.
 */
@OptIn(FlowPreview::class)
fun Flow<IndexProgress>.ringStates(): Flow<AiRingState> =
    sample(AI_RING_SAMPLE).map(::ringStateOf).distinctUntilChanged()

// Legacy preview envelope; live ring geometry follows the actual Search target.
private val RingRadius = 29.dp
private val RingStroke = 2.dp
private val DashOn = 2.dp
private val DashOff = 4.dp

// Motion (first-run.md §15, motion.md §h).
private const val SWEEP_MS = 240
private const val DONE_HOLD_MS = 1_400L
private const val DONE_FADE_MS = 600
private const val BREATHE_HALF_MS = 350
private const val BREATHE_SCALE = 1.07f
private const val PAUSED_ALPHA = 0.45f

/**
 * The AI awakening ring for the 52dp Search circle (first-run.md §9.1). Draw-only: [state] is read
 * in draw and in `graphicsLayer`, plus one `snapshotFlow` in a `LaunchedEffect` that drives the
 * transitions (sweep easing between 4 Hz updates, the done hold and fade, the one-time breathe). It
 * is never read in composition, so a progress change invalidates the ring's draw and nothing else.
 *
 * Apply it to the Search target itself. The ring fits inside its measured bounds, including the
 * one-time readiness breath, so both the unified dock and the standalone rail stay contained.
 *
 * Reduced motion: the sweep and the done fade step, and there's no breathe.
 */
fun Modifier.aiAwakeningRing(state: () -> AiRingState): Modifier = composed {
    val colors = LumaTheme.colors
    val reduced = LumaTheme.motion.reduced
    val track = colors.divider
    val outline = colors.outline
    val accent = colors.accent
    val sweep = remember { Animatable(0f) }
    val ringAlpha = remember { Animatable(1f) }
    val breathe = remember { Animatable(1f) }

    LaunchedEffect(reduced) {
        var initial = true
        var wasReady = false
        var donePhase = false
        var doneJob: Job? = null
        snapshotFlow { state() }
            .collect { s ->
                // Sweep: eased between 4 Hz updates (a new target interrupts the last), stepped in
                // reduced motion.
                if (reduced || initial) sweep.snapTo(s.fraction)
                else
                    launch {
                        sweep.animateTo(s.fraction, tween(SWEEP_MS, easing = LumaEasing.Standard))
                    }

                val isDone = s.phase == AiRingPhase.Done
                if (isDone && !donePhase) {
                    donePhase = true
                    if (initial) {
                        // Already done when we arrived: there's no ring to close.
                        ringAlpha.snapTo(0f)
                    } else {
                        ringAlpha.snapTo(1f)
                        doneJob = launch {
                            delay(DONE_HOLD_MS)
                            if (reduced) ringAlpha.snapTo(0f)
                            else
                                ringAlpha.animateTo(
                                    0f,
                                    tween(DONE_FADE_MS, easing = LumaEasing.Standard),
                                )
                        }
                    }
                } else if (!isDone && donePhase) {
                    donePhase = false
                    doneJob?.cancel()
                    ringAlpha.snapTo(1f)
                }

                // Breathe once when Search first becomes ready while we watch (not on arrival).
                if (s.searchReady && !wasReady && !initial && !reduced) {
                    launch {
                        breathe.animateTo(
                            BREATHE_SCALE,
                            tween(BREATHE_HALF_MS, easing = LumaEasing.Standard),
                        )
                        breathe.animateTo(1f, tween(BREATHE_HALF_MS, easing = LumaEasing.Standard))
                    }
                }
                wasReady = s.searchReady
                initial = false
            }
    }

    this.drawWithCache {
            val w = RingStroke.toPx()
            val r = ((min(size.width, size.height) / BREATHE_SCALE - w) / 2f - 1.dp.toPx())
                .coerceAtLeast(0f)
            val solid = Stroke(width = w, cap = StrokeCap.Round)
            val dashed =
                Stroke(
                    width = w,
                    cap = StrokeCap.Butt,
                    pathEffect =
                        PathEffect.dashPathEffect(floatArrayOf(DashOn.toPx(), DashOff.toPx())),
                )
            val topLeft = Offset(size.width / 2f - r, size.height / 2f - r)
            val arcSize = Size(r * 2f, r * 2f)
            onDrawBehind {
                val s = state()
                val phase = s.phase
                if (phase == AiRingPhase.Off || phase == AiRingPhase.Upgrade) return@onDrawBehind
                if (phase.isWaiting) {
                    drawCircle(outline, radius = r, style = dashed)
                    return@onDrawBehind
                }
                val a = if (phase == AiRingPhase.Done) ringAlpha.value else 1f
                if (a <= 0f) return@onDrawBehind
                drawCircle(track, radius = r, style = solid, alpha = a)
                val degrees =
                    if (phase == AiRingPhase.Done) 360f else sweep.value.coerceIn(0f, 1f) * 360f
                if (degrees <= 0f) return@onDrawBehind
                val arcColor = if (phase == AiRingPhase.Downloading) outline else accent
                val arcAlpha = if (phase.isPaused) PAUSED_ALPHA * a else a
                drawArc(
                    arcColor,
                    startAngle = -90f,
                    sweepAngle = degrees,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    alpha = arcAlpha,
                    style = solid,
                )
            }
        }
        .graphicsLayer {
            val b = breathe.value
            scaleX = b
            scaleY = b
        }
}

/**
 * "Search. Understanding · 31%" / "Search. Waiting for Wi-Fi" / "Search" (first-run.md §9.1). For
 * focus announcements only, never a live region. Percent rounds down, so the capped first pass
 * reads 99% at most.
 */
fun aiRingContentDescription(
    state: AiRingState,
    resources: Resources,
    batteryThresholdPercent: Int = 50,
): String {
    val pct = floor(state.fraction * 100f).toInt()
    return when (state.phase) {
        AiRingPhase.Off,
        AiRingPhase.Done,
        AiRingPhase.Upgrade -> resources.getString(R.string.onb_ai_ring_search)
        AiRingPhase.WaitingWifi -> resources.getString(R.string.onb_ai_ring_waiting_wifi)
        AiRingPhase.WaitingOffline -> resources.getString(R.string.onb_ai_ring_waiting_offline)
        AiRingPhase.WaitingSpace -> resources.getString(R.string.onb_ai_ring_waiting_space)
        AiRingPhase.Downloading -> resources.getString(R.string.onb_ai_ring_downloading, pct)
        AiRingPhase.Understanding -> resources.getString(R.string.onb_ai_ring_understanding, pct)
        AiRingPhase.PausedUser -> resources.getString(R.string.onb_ai_ring_paused_user, pct)
        AiRingPhase.PausedThermal -> resources.getString(R.string.onb_ai_ring_paused_thermal, pct)
        AiRingPhase.PausedSaver -> resources.getString(R.string.onb_ai_ring_paused_saver, pct)
        AiRingPhase.PausedCharger -> resources.getString(R.string.onb_ai_ring_paused_charger, pct)
        AiRingPhase.PausedBattery ->
            resources.getString(R.string.onb_ai_ring_paused_battery, pct, batteryThresholdPercent)
    }
}

/**
 * Semantics for the ringed Search circle: one button node whose description follows [state]. The
 * state is read in the semantics block, so a change invalidates semantics only (no recomposition).
 * It replaces the circle's own semantics, so the dock owner should apply it to the circle's outer
 * modifier together with [aiAwakeningRing].
 */
fun Modifier.aiRingSemantics(state: () -> AiRingState, onClick: () -> Unit): Modifier = composed {
    val resources = LocalContext.current.resources
    clearAndSetSemantics {
        role = Role.Button
        contentDescription = aiRingContentDescription(state(), resources)
        onClick {
            onClick()
            true
        }
    }
}

/**
 * Demo of the ring on [LumaAiSearchButton], laid out in the ring's 60dp box. The dock owner applies
 * `Modifier.aiRingSemantics(state, onSearch).aiAwakeningRing(state)` to the dock's circle instead.
 */
@Composable
fun AiSearchButtonWithRing(
    state: () -> AiRingState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.size(RingRadius * 2 + RingStroke), contentAlignment = Alignment.Center) {
        LumaAiSearchButton(
            onClick = onClick,
            modifier = Modifier.aiRingSemantics(state, onClick).aiAwakeningRing(state),
        )
    }
}

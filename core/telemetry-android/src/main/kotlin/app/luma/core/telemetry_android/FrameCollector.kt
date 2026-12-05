package app.luma.core.telemetry_android

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.FrameMetrics
import android.view.Window
import app.luma.core.telemetry.Level
import app.luma.core.telemetry.Telemetry
import app.luma.core.telemetry.UiContext
import app.luma.core.telemetry.catalog.FramePhase
import app.luma.core.telemetry.catalog.FrameTelemetry
import app.luma.core.telemetry.catalog.UiMode
import app.luma.core.telemetry.catalog.UiScreen
import app.luma.core.telemetry.live.LiveRings
import java.util.WeakHashMap

/**
 * The single FrameMetrics listener (decision U6: no JankStats in release). It runs on the
 * `luma-signals` handler thread, so every `frame.*` metric is declared `Writer.Affine`: one writer,
 * plain `lazySet`, no stripe lookup. One callback feeds telemetry, the live frame ring and, through
 * [FrameListener]s, the ML governor (`ml-runtime.md` section 4.1), so there is exactly one listener
 * per window.
 *
 * Per-callback cost target: <= 5 microseconds, zero allocation (everything is a primitive read, an
 * array index or an enum from a cached `entries` list).
 *
 * Overrun = `TOTAL_DURATION - DEADLINE`, the definition Macrobenchmark's `frameOverrunMs` uses (API
 * 31+). Below 31 the deadline falls back to the display period.
 */
class FrameCollector(
    private val startup: StartupMarks? = null,
    /** Additional per-frame consumers, e.g. the ML governor's AIMD feedback. */
    private val listeners: List<FrameListener> = emptyList(),
) {
    /** Called on `luma-signals` for every frame; must be allocation-free. */
    fun interface FrameListener {
        fun onFrame(totalUs: Long, overrunUs: Long, uiContext: Int, dropped: Int)
    }

    private val thread =
        HandlerThread("luma-signals", Process.THREAD_PRIORITY_DEFAULT).also { it.start() }

    /** The handler other signal consumers (thermal listener) can share. */
    val handler = Handler(thread.looper)

    @Volatile
    var refreshHz: Float = 0f
        private set

    private val screens = UiScreen.entries
    private val modes = UiMode.entries
    private var frameCount = 0
    private var lastJankNs = 0L
    private var deadlineNs = 16_666_667L

    private val listener = Window.OnFrameMetricsAvailableListener { window, fm, dropped ->
        onFrame(window, fm, dropped)
    }

    private fun onFrame(window: Window, fm: FrameMetrics, dropped: Int) {
        val ctx = UiContext.packed
        val totalNs = fm.getMetric(FrameMetrics.TOTAL_DURATION)
        val overrunNs =
            if (Build.VERSION.SDK_INT >= 31) totalNs - fm.getMetric(FrameMetrics.DEADLINE)
            else totalNs - deadlineNs
        val totalUs = totalNs / 1_000L
        val overrunUs = if (overrunNs > 0L) overrunNs / 1_000L else 0L

        val level = Telemetry.level
        if (level != Level.OFF) {
            val screen = screens[(ctx ushr 8).coerceIn(0, screens.size - 1)]
            val mode = modes[(ctx and 0xFF).coerceIn(0, modes.size - 1)]

            FrameTelemetry.total.inc(screen, mode)
            FrameTelemetry.totalUs.record(screen, mode, totalUs)
            FrameTelemetry.overrunUs.record(screen, mode, overrunUs)
            if (overrunNs > 0L) FrameTelemetry.missed.inc(screen, mode)
            if (totalNs > FROZEN_NS) FrameTelemetry.frozen.inc(screen, mode)
            if (dropped > 0) FrameTelemetry.metricsDropped.add(screen, mode, dropped.toLong())
            LiveRings.frames.record(totalUs, overrunUs, ctx)

            if (overrunNs > 0L && level >= Level.FULL) onJanky(fm, totalNs, overrunNs, ctx)
        }

        if (startup != null && fm.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) {
            startup.onFirstDrawFrame()
        }
        // Listeners are scheduler feedback, not recording: they must run even in a build or a
        // session where telemetry is off, or the ML governor can never see the frame it caused.
        for (i in listeners.indices) listeners[i].onFrame(totalUs, overrunUs, ctx, dropped)

        if ((++frameCount and 0x7F) == 0) sampleRefresh(window)
    }

    /** Phase split of a janky frame, and a rate-limited (1 per second) `frame.jank` event. */
    private fun onJanky(fm: FrameMetrics, totalNs: Long, overrunNs: Long, ctx: Int) {
        FrameTelemetry.phaseUs.record(
            FramePhase.Input,
            fm.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) / 1_000L,
        )
        FrameTelemetry.phaseUs.record(
            FramePhase.Anim,
            fm.getMetric(FrameMetrics.ANIMATION_DURATION) / 1_000L,
        )
        FrameTelemetry.phaseUs.record(
            FramePhase.Layout,
            fm.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1_000L,
        )
        FrameTelemetry.phaseUs.record(
            FramePhase.Draw,
            fm.getMetric(FrameMetrics.DRAW_DURATION) / 1_000L,
        )
        FrameTelemetry.phaseUs.record(
            FramePhase.Sync,
            fm.getMetric(FrameMetrics.SYNC_DURATION) / 1_000L,
        )
        FrameTelemetry.phaseUs.record(
            FramePhase.Swap,
            (fm.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) +
                fm.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)) / 1_000L,
        )
        if (overrunNs > 2 * deadlineNs) {
            val now = System.nanoTime()
            if (now - lastJankNs >= 1_000_000_000L) {
                lastJankNs = now
                FrameTelemetry.jank.emit(overrunNs / 1_000L, ctx.toLong())
            }
        }
    }

    private fun sampleRefresh(window: Window) {
        val hz =
            try {
                window.decorView.display?.refreshRate ?: 0f
            } catch (_: Throwable) {
                0f
            }
        if (hz > 1f) {
            refreshHz = hz
            deadlineNs = (1_000_000_000.0 / hz).toLong()
            FrameTelemetry.refreshHz.set(hz.toLong())
        }
    }

    fun attach(window: Window) {
        try {
            window.addOnFrameMetricsAvailableListener(listener, handler)
        } catch (_: IllegalStateException) {
            // Hardware acceleration off for this window: nothing to measure.
        }
    }

    fun detach(window: Window) {
        try {
            window.removeOnFrameMetricsAvailableListener(listener)
        } catch (_: IllegalArgumentException) {}
    }

    /**
     * Attaches to every activity window automatically, so `MainActivity` needs no hook. Returns the
     * callbacks so the caller can unregister them in tests.
     */
    fun attachTo(app: Application): Application.ActivityLifecycleCallbacks {
        val attached = WeakHashMap<Window, Boolean>()
        val cb =
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    val w = activity.window ?: return
                    if (attached.put(w, true) == null) attach(w)
                }

                override fun onActivityDestroyed(activity: Activity) {
                    val w = activity.window ?: return
                    if (attached.remove(w) != null) detach(w)
                }

                override fun onActivityCreated(a: Activity, s: Bundle?) = Unit

                override fun onActivityResumed(a: Activity) = Unit

                override fun onActivityPaused(a: Activity) = Unit

                override fun onActivityStopped(a: Activity) = Unit

                override fun onActivitySaveInstanceState(a: Activity, s: Bundle) = Unit
            }
        app.registerActivityLifecycleCallbacks(cb)
        return cb
    }

    private companion object {
        const val FROZEN_NS = 700_000_000L
    }
}

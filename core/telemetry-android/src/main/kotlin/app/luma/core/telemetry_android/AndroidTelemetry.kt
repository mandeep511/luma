package app.luma.core.telemetry_android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.FrameMetrics
import android.view.Window
import androidx.tracing.Trace
import app.luma.core.telemetry.Flusher
import app.luma.core.telemetry.Level
import app.luma.core.telemetry.MetricGroup
import app.luma.core.telemetry.MetricUnit
import app.luma.core.telemetry.Telemetry
import app.luma.core.telemetry.Tracer
import app.luma.core.telemetry.UiContext
import app.luma.core.telemetry.dim

/** Perfetto hook (section 6.3): the `traced {}` label becomes an atrace section. */
object AndroidTracer : Tracer {
    override fun begin(label: String) = Trace.beginSection(label)

    override fun end() = Trace.endSection()
}

enum class ExitKind {
    Lmk, Anr, Crash, NativeCrash, Freezer, Resource, UserRequested, Other
}

/** Frame and exit metrics owned by this module (section 1: Frames, Exits). */
object AndroidMetrics : MetricGroup("frame_android") {
    val frames = counter("total")
    val missed = counter("missed")
    val frozen = counter("frozen")
    val metricsDropped = counter("metrics_dropped")
    val overrunUs = histogram("overrun_us", MetricUnit.Micros, 100L..1_000_000L)
    val totalUs = histogram("total_us", MetricUnit.Micros, 500L..1_000_000L)
    val exits = counter("exit_reason", dim<ExitKind>())
    val pssAtDeathKib = histogram("pss_at_death_kib", MetricUnit.Kib, 1_024L..8_388_608L, subBits = 2)
}

/**
 * Owns the `luma-telemetry` thread: flush every 60 s, persist every 5 min and on stop (section 4).
 * No alarms or WorkManager: it only runs while the process is alive for other reasons.
 * App wiring is documented in the hand-off note, not here.
 */
class TelemetryScheduler(private val flusher: Flusher) {
    private val thread = HandlerThread("luma-telemetry", Process.THREAD_PRIORITY_LOWEST).also { it.start() }
    private val handler = Handler(thread.looper)
    private var ticks = 0
    private val tick =
        object : Runnable {
            override fun run() {
                flusher.tick()
                if (++ticks % 5 == 0) flusher.persist(false)
                handler.postDelayed(this, 60_000L)
            }
        }

    /** Call ~5 s after the first frame; startup work stays off the main thread. */
    fun start() {
        handler.post { flusher.recover() }
        handler.postDelayed(tick, 60_000L)
    }

    /** `ProcessLifecycleOwner` ON_STOP or `onTrimMemory(UI_HIDDEN)`: persist, fsync on stop. */
    fun onBackground(sync: Boolean) {
        handler.post {
            flusher.tick()
            flusher.persist(sync)
        }
    }

    fun setLevel(level: Int) {
        Telemetry.level = level
    }
}

/** FrameMetrics listener on a dedicated handler thread; overrun matches Macrobenchmark's definition. */
class FrameMetricsCollector(private val handlerThreadName: String = "luma-signals") {
    private val thread = HandlerThread(handlerThreadName).also { it.start() }
    private val handler = Handler(thread.looper)
    private val listener =
        Window.OnFrameMetricsAvailableListener { _, fm, dropped ->
            if (Telemetry.level == Level.OFF) return@OnFrameMetricsAvailableListener
            val total = fm.getMetric(FrameMetrics.TOTAL_DURATION)
            val overrun =
                if (Build.VERSION.SDK_INT >= 31) total - fm.getMetric(FrameMetrics.DEADLINE) else 0L
            AndroidMetrics.frames.inc()
            AndroidMetrics.totalUs.record(total / 1_000L)
            AndroidMetrics.overrunUs.record(maxOf(0L, overrun) / 1_000L)
            if (overrun > 0) AndroidMetrics.missed.inc()
            if (total > 700_000_000L) AndroidMetrics.frozen.inc()
            if (dropped > 0) AndroidMetrics.metricsDropped.add(dropped.toLong())
            // UiContext selects the [screen x mode] series once the per-screen group is wired.
            UiContext.packed
        }

    fun attach(window: Window) = window.addOnFrameMetricsAvailableListener(listener, handler)

    fun detach(window: Window) = window.removeOnFrameMetricsAvailableListener(listener)
}

/** Reads `ApplicationExitInfo` once per start with a high-water timestamp (section 7). */
class ExitInfoReader(private val context: Context) {
    fun ingest(): List<ApplicationExitInfo> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        val prefs = context.getSharedPreferences("luma_telemetry", Context.MODE_PRIVATE)
        val last = prefs.getLong("exit_high_water", 0L)
        val am = context.getSystemService(ActivityManager::class.java)
        val infos = am.getHistoricalProcessExitReasons(null, 0, 16).filter { it.timestamp > last }
        for (i in infos) {
            AndroidMetrics.exits.inc(kindOf(i.reason))
            AndroidMetrics.pssAtDeathKib.record(i.pss)
        }
        infos.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("exit_high_water", it).apply() }
        return infos
    }

    private fun kindOf(reason: Int): ExitKind =
        when (reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> ExitKind.Lmk
            ApplicationExitInfo.REASON_ANR -> ExitKind.Anr
            ApplicationExitInfo.REASON_CRASH -> ExitKind.Crash
            ApplicationExitInfo.REASON_CRASH_NATIVE -> ExitKind.NativeCrash
            ApplicationExitInfo.REASON_FREEZER -> ExitKind.Freezer
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> ExitKind.Resource
            ApplicationExitInfo.REASON_USER_REQUESTED -> ExitKind.UserRequested
            else -> ExitKind.Other
        }
}

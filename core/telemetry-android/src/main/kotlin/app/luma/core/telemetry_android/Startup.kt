package app.luma.core.telemetry_android

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import app.luma.core.telemetry.catalog.StartType
import app.luma.core.telemetry.catalog.StartupTelemetry
import java.util.concurrent.Executor

/**
 * Start-type bookkeeping and the `startup.*` timings (telemetry.md sections 1 and 7).
 *
 * Time zero is `Process.getStartElapsedRealtime()` for a cold start and the activity's `onCreate`
 * for a warm one. First frame is the first `FIRST_DRAW_FRAME` seen by the frame listener; fully
 * drawn is whatever the first viewport reports through [fullyDrawn] (call it where
 * `reportFullyDrawn()` is called, once the first visible tiles are drawn).
 *
 * Everything here is a handful of field reads and one histogram record per start: cold paths.
 */
class StartupMarks {
    @Volatile private var type: StartType? = null
    @Volatile private var launchMs = 0L
    @Volatile private var firstFramePending = false
    @Volatile private var fullyDrawnPending = false
    private var coldDone = false
    private val stopped = HashSet<Int>()

    /**
     * Records `startup.app_create_us` for the cold start; call at the end of
     * `Application.onCreate`.
     */
    fun onApplicationCreated() {
        val sinceStartMs = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        StartupTelemetry.appCreateUs.record(StartType.Cold, sinceStartMs * 1_000L)
    }

    /** Frame listener thread. */
    fun onFirstDrawFrame() {
        if (!firstFramePending) return
        firstFramePending = false
        val t = type ?: return
        StartupTelemetry.firstFrameUs.record(t, (SystemClock.elapsedRealtime() - launchMs) * 1_000L)
    }

    /** Call once the first useful viewport is on screen (with `Activity.reportFullyDrawn()`). */
    fun fullyDrawn() {
        if (!fullyDrawnPending) return
        fullyDrawnPending = false
        val t = type ?: return
        StartupTelemetry.fullyDrawnUs.record(t, (SystemClock.elapsedRealtime() - launchMs) * 1_000L)
    }

    /** Time spent building the DI graph (cold only), from the app's own measurement. */
    fun graphDone(micros: Long) = StartupTelemetry.graphUs.record(StartType.Cold, micros)

    fun dbOpened(micros: Long) = StartupTelemetry.dbOpenUs.record(type ?: StartType.Cold, micros)

    fun attachTo(app: Application): Application.ActivityLifecycleCallbacks {
        val cb =
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(a: Activity, s: Bundle?) {
                    val t: StartType
                    if (!coldDone) {
                        coldDone = true
                        t = StartType.Cold
                        launchMs = Process.getStartElapsedRealtime()
                    } else {
                        t = StartType.Warm
                        launchMs = SystemClock.elapsedRealtime()
                    }
                    type = t
                    firstFramePending = true
                    fullyDrawnPending = true
                    StartupTelemetry.count.inc(t)
                }

                override fun onActivityStarted(a: Activity) {
                    // Started again without being created: a hot start (no timings, count only).
                    if (stopped.remove(System.identityHashCode(a))) {
                        StartupTelemetry.count.inc(StartType.Hot)
                    }
                }

                override fun onActivityStopped(a: Activity) {
                    stopped.add(System.identityHashCode(a))
                }

                override fun onActivityDestroyed(a: Activity) {
                    stopped.remove(System.identityHashCode(a))
                }

                override fun onActivityResumed(a: Activity) = Unit

                override fun onActivityPaused(a: Activity) = Unit

                override fun onActivitySaveInstanceState(a: Activity, s: Bundle) = Unit
            }
        app.registerActivityLifecycleCallbacks(cb)
        return cb
    }
}

/**
 * `ApplicationStartInfo` (API 35): one event per start carrying the OS's start reason and type. The
 * completion listener fires once per process start; it is cheap and runs on [executor].
 */
@android.annotation.SuppressLint("NewApi") // guarded by SDK_INT >= 35 in register()
class StartInfoReader(private val context: Context, private val executor: Executor) {
    fun register() {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            val am = context.getSystemService(ActivityManager::class.java) ?: return
            am.addApplicationStartInfoCompletionListener(executor) { info ->
                val type = info.startType.toLong() // START_TYPE_COLD/WARM/HOT, verify mapping
                StartupTelemetry.start.emit(info.reason.toLong(), type)
            }
        } catch (_: Throwable) {
            // Optional signal: never let it break startup.
        }
    }
}

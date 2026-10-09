package app.luma.app

import android.app.Application
import android.os.Build
import android.os.StrictMode
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.metrics.performance.JankStats

/**
 * Debug-only instrumentation, gated on the compile-time constant [BuildConfig.DEBUG] so R8 removes
 * it (and JankStats) from release/benchmark builds. Kept in `main` rather than a `debug` source set
 * because the Baseline Profile plugin synthesizes extra build types (benchmarkRelease,
 * nonMinifiedRelease) that would otherwise need their own copies. LeakCanary installs itself.
 */
internal object DebugHooks {
    fun onApplicationCreate(app: Application) {
        if (!BuildConfig.DEBUG) return
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectAll() // disk/network/slow calls on the main thread
                .penaltyLog()
                .penaltyFlashScreen()
                .build()
        )
        val vmPolicy =
            StrictMode.VmPolicy.Builder()
                .detectLeakedClosableObjects()
                .detectLeakedSqlLiteObjects()
                .detectActivityLeaks()
                .detectContentUriWithoutPermission()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) vmPolicy.detectUnsafeIntentLaunch()
        StrictMode.setVmPolicy(vmPolicy.penaltyLog().build())
    }

    /**
     * Logs every janky frame with the UI states active at the time (screens add states through
     * PerformanceMetricsState). Filter logcat by `LumaJank`. Debug numbers are directional only;
     * judge performance on the benchmark build with Macrobenchmark/Perfetto.
     */
    fun onActivityCreate(activity: ComponentActivity) {
        if (!BuildConfig.DEBUG) return
        JankStats.createAndTrack(activity.window) { frame ->
            if (frame.isJank) Log.v("LumaJank", frame.toString())
        }
    }
}

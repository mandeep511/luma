package app.luma.app.perf

import app.luma.core.ml.api.UiSignal
import app.luma.core.telemetry_android.FrameCollector

/**
 * The UI's own frame evidence, fed to the ML scheduler so background work yields to what the user
 * is doing.
 *
 * The governor has always understood three things - the app is animating
 * ([UiSignal.FrameActivity]), a frame missed its deadline ([UiSignal.FrameOverrun]), and how to
 * blame the ML quanta that overlapped it - but nothing in the app ever sent either signal, so
 * every scroll looked like `Still` and bulk kept its full budget exactly when the UI needed the
 * cores. This is the one listener that closes that loop; it reuses the app's single
 * [FrameCollector] callback instead of
 * adding a second `OnFrameMetricsAvailableListener` per window.
 *
 * Runs on the `luma-signals` handler thread, once per produced frame. No blocking, no binder work
 * on this thread ([app.luma.core.ml.client.MlClient.signal] only enqueues), and no allocation on a
 * frame that neither reports activity nor overruns.
 */
internal class MlFrameFeedback(
    private val signal: (UiSignal) -> Unit,
    private val clock: () -> Long = System::nanoTime,
    private val activityIntervalNanos: Long = ACTIVITY_INTERVAL_NANOS,
    private val overrunIntervalNanos: Long = OVERRUN_INTERVAL_NANOS,
) : FrameCollector.FrameListener {

    private var lastActivityAt = Long.MIN_VALUE / 2
    private var lastOverrunAt = Long.MIN_VALUE / 2

    override fun onFrame(totalUs: Long, overrunUs: Long, uiContext: Int, dropped: Int) {
        val now = clock()
        // A produced frame is the scheduler's proof the UI is alive; ~10 Hz is all it needs, and
        // the client coalesces to the same interval anyway.
        if (now - lastActivityAt >= activityIntervalNanos) {
            lastActivityAt = now
            signal(UiSignal.FrameActivity(now))
        }
        if (overrunUs <= 0L) return
        // A janky run reports a handful of windows a second, which is enough to fill the governor's
        // suspicion ring and ban a lane without flooding binder during the worst possible frames.
        if (now - lastOverrunAt < overrunIntervalNanos) return
        lastOverrunAt = now
        // FrameMetrics reports total duration; the callback lands at the frame's end, so the window
        // the governor attributes quanta to is [now - duration, now].
        signal(UiSignal.FrameOverrun(now - totalUs * 1_000L, now))
    }

    private companion object {
        /** Ten reports a second: the scheduler only needs to know the UI is moving. */
        const val ACTIVITY_INTERVAL_NANOS = 100_000_000L

        /** At most five overrun windows a second: three within the suspect window ban a lane. */
        const val OVERRUN_INTERVAL_NANOS = 200_000_000L
    }
}

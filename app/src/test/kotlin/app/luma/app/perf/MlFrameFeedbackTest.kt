package app.luma.app.perf

import app.luma.core.ml.api.UiSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bridge between the app's one frame callback and the ML governor: activity at a rate the
 * scheduler can use, and an overrun window the governor can attribute to the quanta that overlapped
 * it — without flooding binder during the frames that are already late.
 */
class MlFrameFeedbackTest {

    private var now = 5_000_000_000L
    private val signals = mutableListOf<UiSignal>()
    private val feedback = MlFrameFeedback(signal = { signals += it }, clock = { now })

    @Test
    fun aProducedFrameReportsActivity() {
        feedback.onFrame(totalUs = 8_000, overrunUs = 0, uiContext = 0, dropped = 0)

        assertEquals(listOf<UiSignal>(UiSignal.FrameActivity(now)), signals)
    }

    @Test
    fun activityIsCoalescedToTenReportsASecond() {
        feedback.onFrame(totalUs = 8_000, overrunUs = 0, uiContext = 0, dropped = 0)
        repeat(5) {
            now += 16_000_000L
            feedback.onFrame(totalUs = 8_000, overrunUs = 0, uiContext = 0, dropped = 0)
        }
        now += 4_000_000L // 84 ms after the last report
        feedback.onFrame(totalUs = 8_000, overrunUs = 0, uiContext = 0, dropped = 0)
        assertEquals(1, signals.size)

        now += 16_000_000L // 100 ms after the last report
        feedback.onFrame(totalUs = 8_000, overrunUs = 0, uiContext = 0, dropped = 0)
        assertEquals(2, signals.count { it is UiSignal.FrameActivity })
    }

    @Test
    fun anOverrunReportsTheFrameWindow() {
        feedback.onFrame(totalUs = 42_000, overrunUs = 25_000, uiContext = 0, dropped = 0)

        val overrun = signals.filterIsInstance<UiSignal.FrameOverrun>().single()
        assertEquals(now - 42_000_000L, overrun.startNanos)
        assertEquals(now, overrun.endNanos)
    }

    @Test
    fun aCleanFrameNeverReportsAnOverrun() {
        repeat(20) {
            now += 16_000_000L
            feedback.onFrame(totalUs = 8_000, overrunUs = 0, uiContext = 0, dropped = 0)
        }

        assertTrue(signals.none { it is UiSignal.FrameOverrun })
    }

    @Test
    fun overrunWindowsAreRateLimitedButKeepTheSchedulerFed() {
        // A burst of janky frames: five overruns inside 150 ms describe one bad moment, not five.
        repeat(10) {
            now += 16_000_000L
            feedback.onFrame(totalUs = 30_000, overrunUs = 14_000, uiContext = 0, dropped = 0)
        }
        assertEquals(1, signals.count { it is UiSignal.FrameOverrun })

        // Sustained jank keeps reporting, so three windows still land inside the suspect window.
        now += 200_000_000L
        feedback.onFrame(totalUs = 30_000, overrunUs = 14_000, uiContext = 0, dropped = 0)
        now += 200_000_000L
        feedback.onFrame(totalUs = 30_000, overrunUs = 14_000, uiContext = 0, dropped = 0)
        assertEquals(3, signals.count { it is UiSignal.FrameOverrun })
    }
}

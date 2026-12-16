package app.luma.feature.editor.video

import app.luma.core.data.ml.RuntimeSnapshot
import app.luma.core.model.IndexingPhase
import app.luma.core.model.WaitReason
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoMomentAnalysisTest {
    @Test
    fun indexingAndPowerPressureReduceTheBudgetWithoutLosingLateCoverage() {
        val idle = RuntimeSnapshot.Idle
        val duration = 600_000L
        val full = momentPlan(duration, idle)
        assertTrue(full.size <= 24)
        for (state in
            listOf(
                idle.copy(phase = IndexingPhase.Running),
                idle.copy(phase = IndexingPhase.FinishingNow),
                idle.copy(phase = IndexingPhase.Waiting, waitingFor = WaitReason.Thermal),
                null,
            )) {
            val plan = momentPlan(duration, state)
            assertTrue(plan.size < full.size)
            assertTrue(plan.first().timeMs < duration / 5)
            assertTrue(plan.last().timeMs in duration * 4 / 5 until duration)
        }
    }

    @Test
    fun longClipFindsLateMovementAndIgnoresExposurePulses() = runTest {
        val duration = 600_000L
        val plan = momentPlan(duration, RuntimeSnapshot.Idle)
        var calls = 0
        val result =
            analyzeFrames(plan, duration) { time, pixels ->
                val middle = calls++ % 3 == 1
                pixels[0] = if (middle) 0xcccccc else 0x333333
                pixels[1] =
                    if (time > 500_000L) {
                        if (middle) 0x333333 else 0xcccccc
                    } else pixels[0]
                2
            }
        val found = (result as VideoMomentResult.Found).suggestion
        assertTrue(found.startMs > 500_000L)
        assertTrue(found.endMs <= duration)
        assertEquals(calls, found.sampledFrames)
        assertEquals(0.6f, found.motionScore, 0.001f)
    }

    @Test
    fun isolatedCutCannotOutvoteAQuietClip() {
        val samples =
            List(20) { VideoMomentMath.MotionSample(it * 1_000L, if (it == 9) 0.9f else 0.01f) }
        assertNull(VideoMomentMath.suggestion(samples, 20_000L))
    }

    @Test
    fun missingBurstCentersDoNotBecomeFakeMotionAcrossGaps() = runTest {
        val plan = momentPlan(600_000L, RuntimeSnapshot.Idle)
        var calls = 0
        val result =
            analyzeFrames(plan, 600_000L) { _, pixels ->
                pixels[0] = 0x888888
                if (calls++ % 3 == 1) 0 else 1
            }
        assertTrue(result is VideoMomentResult.Failed)
    }

    @Test
    fun cancellationDuringDecodeStopsBeforeTheNextSeek() = runTest {
        var calls = 0
        val job = launch {
            analyzeFrames(momentPlan(60_000L, null), 60_000L) { _, _ ->
                calls++
                cancel()
                0
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, calls)
    }
}

package app.luma.app.settings

import android.app.Application
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.WorkInfo
import app.luma.core.ml.work.ModelDownloadWorker
import app.luma.feature.settings.ai.SearchWorkPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** WorkManager records must map to honest queued/running/retrying/failed/cancelled states. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class SearchWorkMappingTest {
    private val noData = Data.EMPTY

    private fun progress(done: Long, total: Long) =
        Data.Builder()
            .putLong(ModelDownloadWorker.KEY_DONE, done)
            .putLong(ModelDownloadWorker.KEY_TOTAL, total)
            .build()

    @Test
    fun enqueuedIsQueuedUnlessAnAttemptWasCounted() {
        val first = searchWorkState(WorkInfo.State.ENQUEUED, 0, noData, noData, unmetered = true)
        assertEquals(SearchWorkPhase.Enqueued, first.phase)
        assertTrue(first.unmetered)

        val retry = searchWorkState(WorkInfo.State.ENQUEUED, 2, noData, noData, unmetered = false)
        assertEquals(SearchWorkPhase.Retrying, retry.phase)
        assertEquals(2, retry.attempt)
        assertFalse(retry.unmetered)
    }

    @Test
    fun runningCarriesRealProgressBytes() {
        val running =
            searchWorkState(
                WorkInfo.State.RUNNING,
                0,
                progress(100_000_000, 387_710_976),
                noData,
                unmetered = false,
            )
        assertEquals(SearchWorkPhase.Running, running.phase)
        assertEquals(100_000_000L, running.doneBytes)
        assertEquals(387_710_976L, running.totalBytes)
    }

    @Test
    fun blockedKeepsTheActualConstraint() {
        val wifi = searchWorkState(WorkInfo.State.BLOCKED, 0, noData, noData, unmetered = true)
        assertEquals(SearchWorkPhase.Blocked, wifi.phase)
        assertTrue(wifi.unmetered)
        val other = searchWorkState(WorkInfo.State.BLOCKED, 0, noData, noData, unmetered = false)
        assertFalse(other.unmetered)
    }

    @Test
    fun failureReportsStorageNumbersOnlyWhenTheWorkerDid() {
        val storage =
            Data.Builder()
                .putLong(ModelDownloadWorker.KEY_NEEDED, 400_000_000)
                .putLong(ModelDownloadWorker.KEY_AVAILABLE, 120_000_000)
                .build()
        val failed = searchWorkState(WorkInfo.State.FAILED, 1, noData, storage, unmetered = false)
        assertEquals(SearchWorkPhase.Failed, failed.phase)
        // Same words as the live waiting row, headroom included: the number is what the download
        // actually insists on, not the bare pack size.
        assertEquals(
            "Needs ~${(400_000_000L + app.luma.core.ml.models.ModelPackManager.SPACE_HEADROOM_BYTES) / 1_000_000} MB free · 120 MB available.",
            failed.failure,
        )

        val plain = searchWorkState(WorkInfo.State.FAILED, 1, noData, noData, unmetered = false)
        assertNull(plain.failure)
    }

    @Test
    fun cancelledAndSucceededAreDistinct() {
        val cancelled =
            searchWorkState(WorkInfo.State.CANCELLED, 0, noData, noData, unmetered = false)
        assertEquals(SearchWorkPhase.Cancelled, cancelled.phase)
        val succeeded =
            searchWorkState(WorkInfo.State.SUCCEEDED, 0, noData, noData, unmetered = false)
        assertEquals(SearchWorkPhase.Succeeded, succeeded.phase)
    }

    @Test
    fun unmeteredComesFromTheRequestsNetworkConstraint() {
        assertFalse(
            searchWorkState(WorkInfo.State.RUNNING, 0, noData, noData, unmetered = false).unmetered
        )
        assertEquals(
            NetworkType.UNMETERED,
            ModelDownloadWorker.request("search", allowMetered = false)
                .workSpec
                .constraints
                .requiredNetworkType,
        )
    }

    @Test
    fun everyPackHasItsOwnUniqueWorkAndUpdateFlag() {
        assertEquals("luma-model-search", ModelDownloadWorker.uniqueWork("search"))
        assertEquals("luma-model-people", ModelDownloadWorker.uniqueWork("people"))
        assertFalse(
            ModelDownloadWorker.request("people").workSpec.input.getBoolean("shadow", false)
        )
        assertTrue(
            ModelDownloadWorker.request("people", shadow = true)
                .workSpec
                .input
                .getBoolean("shadow", false)
        )
        assertTrue(
            ModelDownloadWorker.TAG_SHADOW in
                ModelDownloadWorker.request("people", shadow = true).tags
        )
        assertFalse(ModelDownloadWorker.TAG_SHADOW in ModelDownloadWorker.request("people").tags)
    }

    @Test
    fun spaceIsThePreflightsJobNotAWorkManagerConstraint() {
        // The OS "storage low" flag parked the 16 Nov editing-pack download forever in a queue
        // that could not name its condition. The gate is the pre-flight's own numbers now.
        val constraints = ModelDownloadWorker.request("editing").workSpec.constraints
        assertFalse(constraints.requiresStorageNotLow())
    }

    @Test
    fun aPersistentConditionBacksOffExponentiallyInsteadOfHammering() {
        val spec = ModelDownloadWorker.request("editing").workSpec
        assertEquals(androidx.work.BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(30_000L, spec.backoffDelayDuration)
    }

    @Test
    fun resultForKeepsSpaceAndNetworkAliveAndFailsOnlyWhatCannotRun() {
        // Space and transient network failures are conditions: the unique work stays armed and
        // re-measures. A repeatedly unverifiable file stops, and an unpublished pack was never
        // downloadable. One honest mapping, tested where it lives.
        assertEquals(
            androidx.work.ListenableWorker.Result.retry(),
            ModelDownloadWorker.resultFor(
                app.luma.core.ml.models.DownloadResult.NoSpace(176_240_148, 0),
                attempt = 3,
            ),
        )
        assertEquals(
            androidx.work.ListenableWorker.Result.retry(),
            ModelDownloadWorker.resultFor(
                app.luma.core.ml.models.DownloadResult.Network(0, "timeout"),
                attempt = 0,
            ),
        )
        assertEquals(
            androidx.work.ListenableWorker.Result.retry(),
            ModelDownloadWorker.resultFor(
                app.luma.core.ml.models.DownloadResult.Corrupt("ormbg.tflite"),
                attempt = ModelDownloadWorker.MAX_CORRUPT_ATTEMPTS - 1,
            ),
        )
        assertEquals(
            androidx.work.ListenableWorker.Result.failure(),
            ModelDownloadWorker.resultFor(
                app.luma.core.ml.models.DownloadResult.Corrupt("ormbg.tflite"),
                attempt = ModelDownloadWorker.MAX_CORRUPT_ATTEMPTS,
            ),
        )
        assertEquals(
            androidx.work.ListenableWorker.Result.failure(),
            ModelDownloadWorker.resultFor(app.luma.core.ml.models.DownloadResult.Unpinned, 0),
        )
        assertEquals(
            androidx.work.ListenableWorker.Result.success(),
            ModelDownloadWorker.resultFor(app.luma.core.ml.models.DownloadResult.Done, 0),
        )
    }
}

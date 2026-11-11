package app.luma.app.settings

import app.luma.core.ml.models.ModelPack
import app.luma.core.ml.models.PackFile
import app.luma.feature.settings.ai.ModelAction
import app.luma.feature.settings.ai.ModelActionResult
import app.luma.feature.settings.ai.PackDisk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Action semantics without WorkManager or network: cancel never reports completion, retry clears
 * only resumable bytes, update never deletes the live model, and removal is only "Removed" after
 * the files are actually gone.
 */
class PackActionRunnerTest {
    private val artifact =
        PackFile(
            name = "tiny.bin",
            url = "https://example.invalid/tiny.bin",
            sha256 = "abc",
            bytes = 5,
        )
    private val pack = ModelPack("test", "test pack", listOf(artifact), "MIT")

    private class FakeFiles(var disk: PackDisk) : ModelPackFiles {
        var deleted = 0
        var partialsDeleted = 0
        var deleteResult = true
        var verifyResult = true
        override fun probe(pack: ModelPack) = disk
        override fun deletePartials(pack: ModelPack) {
            partialsDeleted++
        }
        override fun delete(pack: ModelPack): Boolean {
            deleted++
            return deleteResult
        }
        override fun verify(pack: ModelPack) = verifyResult
    }

    private class FakeQueue : PackDownloadQueue {
        data class Ensure(
            val packId: String,
            val allowMetered: Boolean,
            val replace: Boolean,
            val shadow: Boolean,
        )

        val events = mutableListOf<String>()
        val ensures = mutableListOf<Ensure>()
        var cancelled = 0

        override suspend fun ensure(
            packId: String,
            allowMetered: Boolean,
            replace: Boolean,
            shadow: Boolean,
        ) {
            events += "ensure"
            ensures += Ensure(packId, allowMetered, replace, shadow)
        }

        override suspend fun cancel(packId: String) {
            events += "cancel"
            cancelled++
        }
    }

    private fun runner(
        files: FakeFiles,
        queue: FakeQueue,
        refresh: () -> Unit = {},
    ) = PackActionRunner(listOf(pack), files, queue) { refresh() }

    @Test
    fun removeCancelsDeletesRefreshesThenReportsRemoved() = runTest {
        val files = FakeFiles(PackDisk(totalBytes = 5))
        val queue = FakeQueue()
        var refreshed = 0
        val result = runner(files, queue) { refreshed++ }.run(pack.id, ModelAction.Remove, false)
        assertEquals(ModelActionResult.Removed, result)
        assertEquals(listOf("cancel"), queue.events.take(1))
        assertEquals(1, files.deleted)
        assertEquals(1, refreshed)
    }

    @Test
    fun removeFailureNeverClaimsRemoved() = runTest {
        val files = FakeFiles(PackDisk(totalBytes = 5)).also { it.deleteResult = false }
        val queue = FakeQueue()
        var refreshed = 0
        val result = runner(files, queue) { refreshed++ }.run(pack.id, ModelAction.Remove, false)
        assertTrue(result is ModelActionResult.Failed)
        assertFalse(result == ModelActionResult.Removed)
        assertEquals(0, refreshed)
    }

    @Test
    fun runtimeRefreshFailureDoesNotHideThatTheFilesAreGone() = runTest {
        val files = FakeFiles(PackDisk(totalBytes = 5))
        val queue = FakeQueue()
        val result =
            PackActionRunner(listOf(pack), files, queue) {
                    throw IllegalStateException("runtime link is down")
                }
                .run(pack.id, ModelAction.Remove, false)
        assertEquals(ModelActionResult.Removed, result)
    }

    @Test
    fun cancelOnlyCancelsAndNeverDeletesOrClaimsADownload() = runTest {
        val files = FakeFiles(PackDisk(totalBytes = 5, downloadedBytes = 2))
        val queue = FakeQueue()
        val result = runner(files, queue).run(pack.id, ModelAction.Cancel, false)
        assertEquals(ModelActionResult.Cancelled, result)
        assertEquals(1, queue.cancelled)
        assertTrue(queue.ensures.isEmpty())
        assertEquals(0, files.deleted)
        assertEquals(0, files.partialsDeleted)
    }

    @Test
    fun retryDeletesOnlyResumableBytesAndEnqueuesANormalDownload() = runTest {
        val files = FakeFiles(PackDisk(totalBytes = 5, downloadedBytes = 2))
        val queue = FakeQueue()
        val result = runner(files, queue).run(pack.id, ModelAction.Retry, true)
        assertEquals(ModelActionResult.Started, result)
        assertEquals(1, files.partialsDeleted)
        assertEquals(0, files.deleted)
        assertEquals(
            FakeQueue.Ensure(pack.id, true, replace = true, shadow = false),
            queue.ensures.single(),
        )
    }

    @Test
    fun retryOfAChangedPinResumesTheShadowWithoutTouchingTheLiveModel() = runTest {
        val files = FakeFiles(PackDisk(totalBytes = 5, updatePending = true))
        val queue = FakeQueue()
        val result = runner(files, queue).run(pack.id, ModelAction.Retry, false)
        assertEquals(ModelActionResult.Started, result)
        assertEquals(0, files.partialsDeleted)
        assertEquals(0, files.deleted)
        assertEquals(
            FakeQueue.Ensure(pack.id, false, replace = true, shadow = true),
            queue.ensures.single(),
        )
    }

    @Test
    fun updateUsesAShadowAndKeepsTheLiveFiles() = runTest {
        val files = FakeFiles(PackDisk(totalBytes = 5, updatePending = true))
        val queue = FakeQueue()
        val result = runner(files, queue).run(pack.id, ModelAction.Update, false)
        assertEquals(ModelActionResult.Started, result)
        assertEquals(0, files.deleted)
        assertEquals(
            FakeQueue.Ensure(pack.id, false, replace = true, shadow = true),
            queue.ensures.single(),
        )
    }

    @Test
    fun reinstallDeletesBeforeEnqueueing() = runTest {
        val files = FakeFiles(PackDisk(totalBytes = 5))
        val queue = FakeQueue()
        val result = runner(files, queue).run(pack.id, ModelAction.Reinstall, false)
        assertEquals(ModelActionResult.Started, result)
        assertEquals(1, files.deleted)
        assertEquals("cancel", queue.events.first())
        assertEquals(
            FakeQueue.Ensure(pack.id, false, replace = true, shadow = false),
            queue.ensures.single(),
        )
    }

    @Test
    fun verifiedDownloadDoesNotEnqueueAgain() = runTest {
        val files = FakeFiles(PackDisk(verified = true, downloadedBytes = 5, totalBytes = 5))
        val queue = FakeQueue()
        val result = runner(files, queue).run(pack.id, ModelAction.Download, false)
        assertEquals(ModelActionResult.AlreadyComplete, result)
        assertTrue(queue.ensures.isEmpty())
    }

    @Test
    fun verifyReturnsCorruptionHonestly() = runTest {
        val files = FakeFiles(PackDisk(totalBytes = 5)).also { it.verifyResult = false }
        var refreshed = 0
        val result = runner(files, FakeQueue()) { refreshed++ }
            .run(pack.id, ModelAction.Verify, false)
        assertEquals(ModelActionResult.Verified(false), result)
        assertEquals(1, refreshed)
    }

    @Test
    fun unpinnedPackHasNoAction() = runTest {
        val unpinned =
            ModelPack(
                "unpinned",
                "unpinned pack",
                listOf(artifact.copy(url = null, sha256 = PackFile.UNPINNED)),
                "MIT",
            )
        val queue = FakeQueue()
        val result =
            PackActionRunner(listOf(unpinned), FakeFiles(PackDisk()), queue)
                .run("unpinned", ModelAction.Download, false)
        assertEquals(ModelActionResult.Unavailable, result)
        assertTrue(queue.ensures.isEmpty())
    }
}

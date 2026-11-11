package app.luma.app.settings

import app.luma.core.ml.models.ModelPack
import app.luma.core.ml.models.PackFile
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Disk truth for one pack: only a matching `.ok` marker verifies, a changed marker is an update,
 * a `.part` is bytes but not verification, and verification repairs a missing marker only after the
 * full SHA-256 matches. No network.
 */
class DiskModelPackFilesTest {
    @get:Rule val temp = TemporaryFolder()

    private val bytes = "hello".toByteArray()
    private val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
        "%02x".format(it)
    }
    private val artifact =
        PackFile("tiny.bin", "https://example.invalid/tiny.bin", sha, bytes.size.toLong())
    private val pack = ModelPack("test", "test pack", listOf(artifact), "MIT")

    private fun root() = temp.newFolder("models")

    private fun liveFile(root: File) = File(File(root, pack.id), artifact.name)

    private fun marker(root: File) = File(File(root, pack.id), artifact.name + ".ok")

    private fun part(root: File) = File(File(root, pack.id), artifact.name + ".part")

    @Test
    fun missingMarkerIsNotVerifiedAndVerifyRepairsIt() {
        val root = root()
        val files = DiskModelPackFiles(root)
        liveFile(root).parentFile?.mkdirs()
        liveFile(root).writeBytes(bytes)

        val before = files.probe(pack)
        assertFalse(before.verified)
        assertEquals(0L, before.downloadedBytes)
        assertEquals(listOf(artifact.name), before.unverifiedFiles)

        assertTrue(files.verify(pack))
        assertTrue(marker(root).isFile)
        val after = files.probe(pack)
        assertTrue(after.verified)
        assertEquals(bytes.size.toLong(), after.downloadedBytes)
        assertEquals(listOf(artifact.name), after.verifiedFiles)
    }

    @Test
    fun changedMarkerIsAnUpdateNotAFreshDownload() {
        val root = root()
        val files = DiskModelPackFiles(root)
        liveFile(root).parentFile?.mkdirs()
        liveFile(root).writeBytes(bytes)
        marker(root).writeText("previous-revision-hash")

        val evidence = files.probe(pack)
        assertFalse(evidence.verified)
        assertTrue(evidence.updatePending)
        assertTrue(evidence.unverifiedFiles.isEmpty())
        // The old file is still on this phone; it is not counted as the new pinned revision.
        assertEquals(0L, evidence.downloadedBytes)
    }

    @Test
    fun completePartIsBytesButNeverVerified() {
        val root = root()
        val files = DiskModelPackFiles(root)
        part(root).parentFile?.mkdirs()
        part(root).writeBytes(bytes.copyOfRange(0, 2))

        val evidence = files.probe(pack)
        assertFalse(evidence.verified)
        assertEquals(2L, evidence.downloadedBytes)
        assertTrue(evidence.unverifiedFiles.isEmpty())
    }

    @Test
    fun renamedArtifactLeavesAnOlderPackThatCanBeUpdated() {
        val root = root()
        val files = DiskModelPackFiles(root)
        val old = File(File(root, pack.id), "old-model.bin")
        old.parentFile?.mkdirs()
        old.writeText("old")
        File(File(root, pack.id), "old-model.bin.ok").writeText("old-hash")

        val evidence = files.probe(pack)
        assertFalse(evidence.verified)
        assertTrue(evidence.updatePending)
        assertTrue(evidence.unverifiedFiles.isEmpty())
    }

    @Test
    fun deletingPartialsKeepsTheVerifiedFile() {
        val root = root()
        val files = DiskModelPackFiles(root)
        liveFile(root).parentFile?.mkdirs()
        liveFile(root).writeBytes(bytes)
        marker(root).writeText(sha)
        part(root).writeBytes(byteArrayOf(1, 2))

        files.deletePartials(pack)
        assertTrue(liveFile(root).isFile)
        assertTrue(marker(root).isFile)
        assertFalse(part(root).exists())
        assertTrue(files.probe(pack).verified)
    }

    @Test
    fun deleteReportsTrueOnlyAfterLiveAndShadowAreGone() {
        val root = root()
        val shadow = temp.newFolder("models-next")
        File(shadow, pack.id).mkdirs()
        File(File(shadow, pack.id), artifact.name).writeBytes(bytes)
        val files = DiskModelPackFiles(root, shadow)
        liveFile(root).parentFile?.mkdirs()
        liveFile(root).writeBytes(bytes)
        marker(root).writeText(sha)

        assertTrue(files.delete(pack))
        assertFalse(File(root, pack.id).exists())
        assertFalse(File(shadow, pack.id).exists())
    }

    @Test
    fun corruptVerifyDeletesTheMarker() {
        val root = root()
        val files = DiskModelPackFiles(root)
        liveFile(root).parentFile?.mkdirs()
        liveFile(root).writeBytes("not hello".toByteArray())
        marker(root).writeText(sha)

        assertFalse(files.verify(pack))
        assertFalse(marker(root).exists())
        assertFalse(files.probe(pack).verified)
    }
}

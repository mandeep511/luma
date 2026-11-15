package app.luma.app.settings

import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPack
import app.luma.core.ml.models.ModelPackManager
import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Verified disk evidence is the `.ok` marker only. A complete `.part` stays unverified until the
 * rename and marker write; the pinned catalog identity is not duplicated in Settings.
 */
class ModelDiskTruthTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun pinnedIdentityComesFromTheCatalog() {
        assertTrue(ModelCatalog.Semantic.pinned)
        assertEquals(387_710_976L, ModelCatalog.Semantic.bytes)
        assertEquals(
            "92dcbea108899e5d6e30d919b0744f90d9967e80c67a4ab5503ac16d54f62eb0",
            ModelCatalog.Semantic.sha256,
        )
        assertTrue(
            ModelCatalog.SearchPack.files.any { it.name == ModelCatalog.Semantic.name }
        )
        // Any object detector is catalog-owned: it may be pinned later, so Settings must derive
        // its note from `PackFile.pinned` rather than assert a permanent "unavailable" here.
    }

    @Test
    fun fullPartialFileIsNeverVerified() {
        val root = temp.newFolder("models")
        val packs = ModelPackManager(root)
        // A small shipped artifact (233 KB YuNet), never the 388 MB embedding model: `setLength`
        // allocates the clusters, and this test only needs an exact pinned byte count.
        val artifact = ModelCatalog.FaceDetector
        val detectorOnly = ModelPack("people", "people pack", listOf(artifact), "MIT")
        val file = packs.fileFor(artifact)
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(artifact.bytes) }

        // Sizes alone are not evidence: without the marker the file is not verified.
        assertFalse(packs.isVerified(artifact))
        assertFalse(packs.snapshot(detectorOnly).ready)

        val marker = File(file.parentFile, file.name + ".ok")
        marker.writeText(artifact.sha256)
        assertTrue(packs.isVerified(artifact))
        assertTrue(packs.snapshot(detectorOnly).ready)

        // A verified file turned into a complete `.part` is not a download in progress, verified,
        // or ready — even though its byte count matches the artifact exactly.
        marker.delete()
        val part = File(file.parentFile, file.name + ".part")
        assertTrue(file.renameTo(part))
        assertEquals(artifact.bytes, part.length())
        val snapshot = packs.snapshot(detectorOnly)
        assertFalse(snapshot.ready)
        assertFalse(packs.isVerified(artifact))
        assertEquals(artifact.bytes, snapshot.downloadedBytes)
    }
}

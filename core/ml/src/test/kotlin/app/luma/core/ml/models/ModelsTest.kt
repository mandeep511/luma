package app.luma.core.ml.models

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryTest {
    @Test
    fun similarityRecoversAKnownTransform() {
        // dst = 2 * rot(90deg) * src + (10, 5)
        val src = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f, 0.5f, 0.2f)
        val dst = FloatArray(src.size)
        for (i in 0 until src.size / 2) {
            val x = src[2 * i]
            val y = src[2 * i + 1]
            dst[2 * i] = -2f * y + 10f
            dst[2 * i + 1] = 2f * x + 5f
        }
        val t = Geometry.similarity(src, dst)
        assertEquals(0f, t[0], 1e-4f)
        assertEquals(2f, t[1], 1e-4f)
        assertEquals(10f, t[2], 1e-4f)
        assertEquals(5f, t[3], 1e-4f)
    }

    @Test
    fun yunetDecodesOnePriorAndSuppressesDuplicates() {
        val size = 64
        fun grid(s: Int, per: Int) = FloatArray((size / s) * (size / s) * per)
        val out = HashMap<String, FloatArray>()
        for (s in intArrayOf(8, 16, 32)) {
            out["cls_$s"] = grid(s, 1)
            out["obj_$s"] = grid(s, 1)
            out["bbox_$s"] = grid(s, 4)
            out["kps_$s"] = grid(s, 10)
        }
        // Prior (row 1, col 2) at stride 16: centre (2.5*16, 1.5*16) = (40, 24), size exp(0)*16.
        val i = 1 * (size / 16) + 2
        out.getValue("cls_16")[i] = 0.9f
        out.getValue("obj_16")[i] = 0.9f
        out.getValue("bbox_16")[i * 4] = 0.5f
        out.getValue("bbox_16")[i * 4 + 1] = 0.5f
        // A near-duplicate at stride 8 overlapping the same face.
        val j = 3 * (size / 8) + 5
        out.getValue("cls_8")[j] = 0.8f
        out.getValue("obj_8")[j] = 0.8f
        out.getValue("bbox_8")[j * 4 + 2] = kotlin.math.ln(2f)
        out.getValue("bbox_8")[j * 4 + 3] = kotlin.math.ln(2f)
        val faces = Geometry.decodeYuNet(out, size)
        assertEquals(1, faces.size)
        assertEquals(32f, faces[0].x, 1e-3f)
        assertEquals(16f, faces[0].y, 1e-3f)
        assertEquals(16f, faces[0].w, 1e-3f)
    }
}

class ModelPackManagerTest {
    @Test
    fun searchDownloadSizeExcludesUnavailableOptionalDetector() {
        assertEquals(ModelCatalog.Semantic.bytes, ModelCatalog.SearchPack.totalBytes)
    }

    @Test
    fun searchReadinessDoesNotRequireUnpublishedOptionalDetector() {
        val manager = ModelPackManager(Files.createTempDirectory("models").toFile())
        val artifact = ModelCatalog.Semantic
        val file = manager.fileFor(artifact)
        file.parentFile!!.mkdirs()
        java.io.RandomAccessFile(file, "rw").use { it.setLength(artifact.bytes) }
        File(file.parentFile, artifact.name + ".ok").writeText(artifact.sha256)
        assertTrue(manager.isVerified(ModelCatalog.SearchPack))
        // Search readiness must not depend on any other pack being published.
        assertEquals(listOf(artifact), ModelCatalog.SearchPack.files)
        val snapshot = manager.snapshot(ModelCatalog.SearchPack)
        assertTrue(snapshot.ready)
        assertEquals(artifact.bytes, snapshot.downloadedBytes)
        assertEquals(artifact.bytes, snapshot.totalBytes)
        assertEquals(emptyList<String>(), snapshot.unavailableFiles)
    }

    @Test
    fun completePartialDownloadDoesNotPretendToBeVerified() {
        val manager = ModelPackManager(Files.createTempDirectory("models").toFile())
        val artifact = ModelCatalog.Semantic
        val file = manager.fileFor(artifact)
        file.parentFile!!.mkdirs()
        java.io.RandomAccessFile(File(file.parentFile, artifact.name + ".part"), "rw").use {
            it.setLength(artifact.bytes + 100)
        }
        val snapshot = manager.snapshot(ModelCatalog.SearchPack)
        assertFalse(snapshot.ready)
        assertEquals(artifact.bytes, snapshot.downloadedBytes)
        assertEquals(artifact.bytes, snapshot.totalBytes)
    }

    @Test
    fun unpinnedOnlyPackIsUnavailableRatherThanReady() {
        val manager = ModelPackManager(Files.createTempDirectory("models").toFile())
        val unpublished =
            PackFile("unpublished.tflite", url = null, sha256 = PackFile.UNPINNED, bytes = 1_000_000)
        val snapshot =
            manager.snapshot(ModelCatalog.SearchPack.copy(files = listOf(unpublished)))
        assertFalse(snapshot.ready)
        assertEquals(0L, snapshot.downloadedBytes)
        assertEquals(0L, snapshot.totalBytes)
    }

    @Test
    fun failedReverificationInvalidatesMarkerSoTheFileCanBeRepaired() {
        val root = Files.createTempDirectory("models").toFile()
        val manager = ModelPackManager(root)
        val artifact = ModelCatalog.FaceDetector
        val file = manager.fileFor(artifact)
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteArray(artifact.bytes.toInt()))
        val marker = File(file.parentFile, artifact.name + ".ok")
        marker.writeText(artifact.sha256)
        assertTrue(manager.isVerified(artifact))

        assertFalse(manager.rehash(artifact))

        assertFalse("corrupt bytes must not remain trusted", manager.isVerified(artifact))
        assertFalse("repair must not reuse the marker", marker.exists())
        assertEquals(
            artifact.bytes,
            manager.remainingBytes(ModelCatalog.PeoplePack) - ModelCatalog.FaceEmbedder.bytes,
        )
    }

    @Test
    fun verificationNeedsFileSizeAndPinnedMarker() {
        val root = Files.createTempDirectory("models").toFile()
        val m = ModelPackManager(root)
        val f = ModelCatalog.FaceDetector
        assertFalse(m.isVerified(f))
        val file = m.fileFor(f)
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteArray(f.bytes.toInt()))
        assertFalse("no marker yet", m.isVerified(f))
        File(file.parentFile, f.name + ".ok").writeText(f.sha256)
        assertTrue(m.isVerified(f))
        assertFalse("contents don't match the pinned hash", m.rehash(f))
    }

    @Test
    fun unpinnedArtifactsNeverVerify() {
        val m = ModelPackManager(Files.createTempDirectory("models").toFile())
        val unpublished =
            PackFile("unpublished.tflite", url = null, sha256 = PackFile.UNPINNED, bytes = 1_000_000)
        assertFalse(unpublished.pinned)
        assertFalse(m.isVerified(unpublished))
    }

    @Test
    fun everyPinnedFileHasAFullSha256() {
        for (p in ModelCatalog.packs) for (f in p.files) if (f.pinned)
            assertEquals(f.name, 64, f.sha256.length)
    }

    @Test
    fun magicTouchUsesTheImmutableVersionedPath() {
        val pin = ModelCatalog.MagicTouch
        assertTrue(pin.pinned)
        assertEquals(
            "https://storage.googleapis.com/mediapipe-models/interactive_segmenter_v2/" +
                "magic_touch/int8/1/interactive_segmentation.task",
            pin.url,
        )
        assertFalse("the mutable /latest/ path must never be shipped", pin.url!!.contains("/latest/"))
        assertEquals(30_525_312L, pin.bytes)
        assertEquals(
            "38431bc66b883404e8397f74c3579404315b9b52b04a46c6346fe906a7309b03",
            pin.sha256,
        )
        assertTrue(ModelCatalog.MagicTouch in ModelCatalog.EditingPack.files)
        assertEquals(
            ModelCatalog.EditingPack.files.filter { it.pinned }.sumOf { it.bytes },
            ModelCatalog.EditingPack.totalBytes,
        )
    }
}

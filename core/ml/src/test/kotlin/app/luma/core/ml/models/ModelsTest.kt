package app.luma.core.ml.models

import app.luma.core.ml.PackedArtifact
import app.luma.core.ml.TestFs
import java.io.File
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
    fun yunetLandmarksKeepTheArcfaceTemplateOrder() {
        // One prior at stride 32, prior (row 1, col 2). YuNet emits the eye on the viewer's left
        // first; the ArcFace template's first point is also the viewer-left eye. Reordering the
        // pairs (a former bug) mirrors the correspondence and destroys the crop.
        val size = 64
        val out =
            hashMapOf(
                "cls_32" to FloatArray(4) { if (it == 0) 1f else 0f },
                "obj_32" to FloatArray(4) { if (it == 0) 1f else 0f },
                "bbox_32" to FloatArray(16).apply { for (i in 0 until 4) this[i * 4 + 2] = 0f },
                // (row, col) offsets in prior units: viewer-left eye x=0.1, viewer-right x=0.4,
                // nose x=0.25, viewer-left mouth x=0.15, viewer-right mouth x=0.35.
                "kps_32" to
                    floatArrayOf(
                        0.1f,
                        0.2f,
                        0.4f,
                        0.2f,
                        0.25f,
                        0.3f,
                        0.15f,
                        0.45f,
                        0.35f,
                        0.45f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                        0f,
                    ),
            )
        val face = Geometry.decodeYuNet(out, size).single()
        assertTrue("first eye is the viewer-left eye", face.landmarks[0] < face.landmarks[2])
        assertTrue(
            "first mouth corner is the viewer-left corner",
            face.landmarks[6] < face.landmarks[8],
        )
        assertEquals("landmark count follows the model", 10, face.landmarks.size)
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
    /**
     * Every test here uses a few-kilobyte fixture, never a `ModelCatalog` artifact: `setLength` on a
     * pinned 388 MB file allocates the clusters, and this suite runs many times a day.
     */
    private fun manager(pack: ModelPack) =
        ModelPackManager(TestFs.dir("models"), listOf(pack)) { error("no download in this test") }

    private fun packOf(artifact: PackedArtifact) =
        ModelPack("test", "test pack", listOf(artifact.file), "MIT")

    @Test
    fun searchDownloadSizeExcludesUnavailableOptionalDetector() {
        assertEquals(ModelCatalog.Semantic.bytes, ModelCatalog.SearchPack.totalBytes)
        // Readiness must not depend on any other pack or an unpublished optional detector.
        assertEquals(listOf(ModelCatalog.Semantic), ModelCatalog.SearchPack.files)
    }

    @Test
    fun searchReadinessDoesNotRequireUnpublishedOptionalDetector() {
        val portable = TestFs.artifact("embeddinggemma-fixture.litertlm")
        val pack = packOf(portable)
        val manager = manager(pack)
        TestFs.verify(manager, portable)
        assertTrue(manager.isVerified(pack))
        val snapshot = manager.snapshot(pack)
        assertTrue(snapshot.ready)
        assertEquals(portable.file.bytes, snapshot.downloadedBytes)
        assertEquals(portable.file.bytes, snapshot.totalBytes)
        assertEquals(emptyList<String>(), snapshot.unavailableFiles)
    }

    @Test
    fun completePartialDownloadDoesNotPretendToBeVerified() {
        val portable = TestFs.artifact()
        val pack = packOf(portable)
        val manager = manager(pack)
        val file = manager.fileFor(portable.file)
        file.parentFile!!.mkdirs()
        File(file.parentFile, portable.file.name + ".part")
            .writeBytes(ByteArray(portable.file.bytes.toInt() + 100))
        val snapshot = manager.snapshot(pack)
        assertFalse(snapshot.ready)
        assertEquals(portable.file.bytes, snapshot.downloadedBytes)
        assertEquals(portable.file.bytes, snapshot.totalBytes)
    }

    @Test
    fun unpinnedOnlyPackIsUnavailableRatherThanReady() {
        val unpublished =
            PackFile(
                "unpublished.tflite",
                url = null,
                sha256 = PackFile.UNPINNED,
                bytes = 1_000_000,
            )
        val pack = ModelPack("search", "search pack", listOf(unpublished), "MIT")
        val snapshot = manager(pack).snapshot(pack)
        assertFalse(snapshot.ready)
        assertEquals(0L, snapshot.downloadedBytes)
        assertEquals(0L, snapshot.totalBytes)
    }

    @Test
    fun failedReverificationInvalidatesMarkerSoTheFileCanBeRepaired() {
        val artifact = TestFs.artifact("face-fixture.onnx")
        val pack = packOf(artifact)
        val manager = manager(pack)
        val file = manager.fileFor(artifact.file)
        file.parentFile!!.mkdirs()
        // Correct length, wrong content: the marker alone must not be trusted forever.
        file.writeBytes(ByteArray(artifact.bytes.size))
        val marker = File(file.parentFile, artifact.file.name + ".ok")
        marker.writeText(artifact.file.sha256)
        assertTrue(manager.isVerified(artifact.file))

        assertFalse(manager.rehash(artifact.file))

        assertFalse("corrupt bytes must not remain trusted", manager.isVerified(artifact.file))
        assertFalse("repair must not reuse the marker", marker.exists())
        assertEquals(artifact.file.bytes, manager.remainingBytes(pack))
    }

    @Test
    fun verificationNeedsFileSizeAndPinnedMarker() {
        val artifact = TestFs.artifact()
        val pack = packOf(artifact)
        val m = manager(pack)
        val f = artifact.file
        assertFalse(m.isVerified(f))
        val file = m.fileFor(f)
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteArray(artifact.bytes.size))
        assertFalse("no marker yet", m.isVerified(f))
        File(file.parentFile, f.name + ".ok").writeText(f.sha256)
        assertTrue(m.isVerified(f))
        assertFalse("contents don't match the pinned hash", m.rehash(f))
    }

    @Test
    fun unpinnedArtifactsNeverVerify() {
        val unpublished =
            PackFile(
                "unpublished.tflite",
                url = null,
                sha256 = PackFile.UNPINNED,
                bytes = 1_000_000,
            )
        val pack = ModelPack("test", "test pack", listOf(unpublished), "MIT")
        val m = manager(pack)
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
        assertFalse(
            "the mutable /latest/ path must never be shipped",
            pin.url!!.contains("/latest/"),
        )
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

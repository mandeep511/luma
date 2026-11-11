package app.luma.core.ml.pipeline

import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.model.AnalysisVersions
import app.luma.core.model.FaceBox
import app.luma.core.model.FaceRecord
import app.luma.core.model.NormBox
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure mapping test for [FaceResults]: no model, no Android runtime, only a temp [BlobStore].
 * Covers the payload contract the People page will depend on, including hostile input.
 */
class FaceResultsTest {
    private val fp = ContentFp("0123456789abcdef0123456789abcdef")
    private val root = Files.createTempDirectory("face-results").toFile()
    private val blobs = BlobStore(root)
    private val version = AnalysisVersions.FacesYuNetBuffaloS

    @Test
    fun emptyRecordRoundTrips() {
        assertRoundTrip(FaceRecord(11L, 2L, emptyList(), emptyList(), version))
    }

    @Test
    fun oneFaceWithEmbeddingAndClusterKeyRoundTrips() {
        val face =
            face(
                landmarks = landmarks(10),
                quality = 0.83f,
                sizePx = 192,
                frontal = true,
                sharp = true,
                occluded = false,
                embedding = FaceResults.bytesOf(vector(512)),
            )
        assertRoundTrip(FaceRecord(42L, 7L, listOf(face), listOf(99L), version))
    }

    @Test
    fun nullEmbeddingAndNullClusterKeysRoundTrip() {
        val faces = listOf(face(), face(box = NormBox(0.2f, 0.3f, 0.6f, 0.9f)))
        assertRoundTrip(FaceRecord(1L, 1L, faces, listOf(null, null), version))
    }

    @Test
    fun emptyLandmarksAreAllowed() {
        val faces = listOf(face(landmarks = emptyList()), face(landmarks = landmarks(10)))
        assertRoundTrip(FaceRecord(1L, 1L, faces, listOf(null, 5L), version))
    }

    @Test
    fun manyFacesRoundTripAtTheCap() {
        val faces =
            List(FaceResults.MAX_FACES) { i ->
                face(
                    box = NormBox(0f, 0f, 0.1f + i * 0.01f, 0.2f),
                    landmarks = if (i % 2 == 0) landmarks(10) else emptyList(),
                    quality = i / 100f,
                    sizePx = 48 + i,
                    frontal = i % 3 == 0,
                    sharp = i % 3 == 1,
                    occluded = i % 3 == 2,
                    embedding = if (i % 2 == 0) FaceResults.bytesOf(vector(512)) else null,
                )
            }
        val clusters = List(FaceResults.MAX_FACES) { if (it % 2 == 0) null else it.toLong() }
        assertRoundTrip(FaceRecord(9L, 4L, faces, clusters, version))
    }

    @Test
    fun largeBoxesArePreservedExactly() {
        val face =
            face(
                box = NormBox(-1.0e6f, 2.5e6f, 3.0e6f, -7.5e5f),
                landmarks = landmarks(10, scale = 1.0e6f),
            )
        assertRoundTrip(FaceRecord(3L, 1L, listOf(face), listOf(-1L), version))
    }

    @Test
    fun oversizedFaceCountIsRejected() {
        val faces = List(FaceResults.MAX_FACES) { face() }
        val bytes = writeRecord(FaceRecord(9L, 4L, faces, List(faces.size) { null }, "test@1"))
        // Header: magic + format + UTF length prefix/bytes + assetId + revision.
        val offset = 4 + 4 + 2 + "test@1".toByteArray(Charsets.UTF_8).size + 8 + 8
        val patched = bytes.copyOf()
        ByteBuffer.wrap(patched).putInt(offset, FaceResults.MAX_FACES + 1)
        replaceBlob(patched)
        assertNull(FaceResults.read(blobs, fp))
    }

    @Test
    fun absurdFaceCountCannotAllocate() {
        val faces = List(1) { face() }
        val bytes = writeRecord(FaceRecord(9L, 4L, faces, listOf(null), "test@1"))
        val offset = 4 + 4 + 2 + "test@1".toByteArray(Charsets.UTF_8).size + 8 + 8
        val patched = bytes.copyOf()
        ByteBuffer.wrap(patched).putInt(offset, Int.MAX_VALUE)
        replaceBlob(patched)
        assertNull(FaceResults.read(blobs, fp))
    }

    @Test
    fun truncatedPayloadReadsAsNull() {
        val face = face(embedding = FaceResults.bytesOf(vector(512)))
        val bytes = writeRecord(FaceRecord(1L, 1L, listOf(face), listOf(null), version))
        replaceBlob(bytes.copyOf(bytes.size / 2))
        assertNull(FaceResults.read(blobs, fp))
    }

    @Test
    fun trailingBytesAreRejectedAsOversized() {
        val bytes = writeRecord(FaceRecord(1L, 1L, listOf(face()), listOf(null), version))
        replaceBlob(bytes + byteArrayOf(0))
        assertNull(FaceResults.read(blobs, fp))
    }

    @Test
    fun unknownMagicReadsAsNull() {
        val bytes = writeRecord(FaceRecord(1L, 1L, listOf(face()), listOf(null), version))
        val patched = bytes.copyOf()
        patched[0] = 0.toByte()
        replaceBlob(patched)
        assertNull(FaceResults.read(blobs, fp))
    }

    @Test
    fun invalidRecordsAreNotWritten() {
        val mismatched =
            FaceRecord(1L, 1L, listOf(face()), emptyList(), version) // cluster list must align
        assertFalse(FaceResults.write(blobs, fp, mismatched))
        assertNull(FaceResults.read(blobs, fp))

        val overCap =
            FaceRecord(
                1L,
                1L,
                List(FaceResults.MAX_FACES + 1) { face() },
                List(FaceResults.MAX_FACES + 1) { null },
                version,
            )
        assertFalse(FaceResults.write(blobs, fp, overCap))

        val tooWide =
            FaceRecord(
                1L,
                1L,
                listOf(face(embedding = ByteArray((FaceResults.MAX_EMBEDDING_DIMS + 1) * 4))),
                listOf(null),
                version,
            )
        assertFalse(FaceResults.write(blobs, fp, tooWide))

        val badLandmarks =
            FaceRecord(1L, 1L, listOf(face(landmarks = landmarks(4))), listOf(null), version)
        assertFalse(FaceResults.write(blobs, fp, badLandmarks))
    }

    private fun assertRoundTrip(expected: FaceRecord) {
        assertTrue(FaceResults.write(blobs, fp, expected))
        val actual = FaceResults.read(blobs, fp)
        assertNotNull(actual)
        if (actual == null) return
        assertEquals(expected.assetId, actual.assetId)
        assertEquals(expected.revision, actual.revision)
        assertEquals(expected.version, actual.version)
        assertEquals(expected.clusterKeys, actual.clusterKeys)
        assertEquals(expected.faces.size, actual.faces.size)
        expected.faces.forEachIndexed { i, e ->
            val a = actual.faces[i]
            assertEquals(e.box, a.box)
            assertEquals(e.landmarks, a.landmarks)
            assertEquals(e.quality.toDouble(), a.quality.toDouble(), 0.0)
            assertEquals(e.sizePx, a.sizePx)
            assertEquals(e.frontal, a.frontal)
            assertEquals(e.sharp, a.sharp)
            assertEquals(e.occluded, a.occluded)
            val expectedBytes = e.embedding
            val actualBytes = a.embedding
            if (expectedBytes == null) {
                assertNull(actualBytes)
            } else {
                assertNotNull(actualBytes)
                assertArrayEquals(expectedBytes, actualBytes!!)
            }
        }
    }

    private fun face(
        box: NormBox = NormBox(0.1f, 0.2f, 0.4f, 0.5f),
        landmarks: List<Float> = emptyList(),
        quality: Float = 0.5f,
        sizePx: Int = 64,
        frontal: Boolean = false,
        sharp: Boolean = false,
        occluded: Boolean = false,
        embedding: ByteArray? = null,
    ): FaceBox =
        FaceBox(
            box = box,
            landmarks = landmarks,
            quality = quality,
            sizePx = sizePx,
            frontal = frontal,
            sharp = sharp,
            occluded = occluded,
            embedding = embedding,
        )

    private fun landmarks(count: Int, scale: Float = 1f): List<Float> =
        List(count) { (it % 10) / 10f * scale }

    private fun vector(dims: Int): FloatArray = FloatArray(dims) { (it % 17) * 0.01f }

    private fun blobFile(): File = File(File(root, FaceResults.NODE), fp.hex)

    private fun writeRecord(record: FaceRecord): ByteArray {
        assertTrue(FaceResults.write(blobs, fp, record))
        return blobFile().readBytes()
    }

    private fun replaceBlob(bytes: ByteArray) {
        blobFile().parentFile?.mkdirs()
        blobFile().writeBytes(bytes)
    }
}

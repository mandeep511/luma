package app.luma.core.ml.models

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelPackDownloadRecoveryTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun completeValidPartialPublishesWithoutOpeningANetworkConnection() = runBlocking {
        val fixture = fixture()
        fixture.part.writeBytes(PAYLOAD)
        val progress = mutableListOf<Pair<Long, Long>>()

        assertEquals(
            DownloadResult.Done,
            fixture.manager.download(fixture.pack) { done, total ->
                progress += done to total
            },
        )

        assertArrayEquals(PAYLOAD, fixture.target.readBytes())
        assertFalse(fixture.part.exists())
        assertTrue(fixture.manager.isVerified(fixture.pack))
        assertEquals(listOf(3L to 3L), progress)
    }

    @Test
    fun corruptCompletePartialIsDeletedBeforeAFreshRetry() = runBlocking {
        var connections = 0
        val response = Response(200, PAYLOAD)
        val fixture = fixture {
            connections++
            response
        }
        fixture.part.writeText("bad")

        assertEquals(DownloadResult.Corrupt("fixture.bin"), fixture.manager.download(fixture.pack))
        assertEquals(0, connections)
        assertFalse(fixture.part.exists())
        assertFalse(fixture.manager.isVerified(fixture.pack))
        assertFalse(fixture.marker.exists())

        assertEquals(DownloadResult.Done, fixture.manager.download(fixture.pack))
        assertEquals(1, connections)
        assertEquals(null, response.getRequestProperty("Range"))
        assertArrayEquals(PAYLOAD, fixture.target.readBytes())
        assertTrue(fixture.manager.isVerified(fixture.pack))
    }

    @Test
    fun oversizedPartialWithAValidPrefixIsDiscardedRatherThanTruncatedAndTrusted() = runBlocking {
        var connections = 0
        val response = Response(200, PAYLOAD)
        val fixture = fixture {
            connections++
            response
        }
        fixture.part.writeText("abc-extra")

        assertEquals(DownloadResult.Corrupt("fixture.bin"), fixture.manager.download(fixture.pack))
        assertEquals(0, connections)
        assertFalse(fixture.part.exists())
        assertFalse(fixture.target.exists())
        assertFalse(fixture.marker.exists())

        assertEquals(DownloadResult.Done, fixture.manager.download(fixture.pack))
        assertEquals(null, response.getRequestProperty("Range"))
        assertTrue(fixture.manager.isVerified(fixture.pack))
    }

    @Test
    fun shorterPartialResumesAndVerifiesTheWholeArtifact() = runBlocking {
        val response = Response(206, "bc".toByteArray())
        val fixture = fixture { response }
        fixture.part.writeText("a")

        assertEquals(DownloadResult.Done, fixture.manager.download(fixture.pack))

        assertEquals("bytes=1-", response.getRequestProperty("Range"))
        assertArrayEquals(PAYLOAD, fixture.target.readBytes())
        assertTrue(fixture.manager.isVerified(fixture.pack))
        assertTrue(response.disconnected)
    }

    @Test
    fun ignoredRangeRestartsWithoutAppendingTheExistingPrefix() = runBlocking {
        val response = Response(200, PAYLOAD)
        val fixture = fixture { response }
        fixture.part.writeText("a")

        assertEquals(DownloadResult.Done, fixture.manager.download(fixture.pack))

        assertArrayEquals(PAYLOAD, fixture.target.readBytes())
        assertTrue(fixture.manager.isVerified(fixture.pack))
    }

    @Test
    fun rejectedPartialRangeIsDiscardedSoTheNextAttemptHasNoRange() = runBlocking {
        val rejected = Response(416, byteArrayOf())
        val fresh = Response(200, PAYLOAD)
        var connections = 0
        val fixture = fixture { if (connections++ == 0) rejected else fresh }
        fixture.part.writeText("a")

        assertEquals(DownloadResult.Corrupt("fixture.bin"), fixture.manager.download(fixture.pack))
        assertFalse(fixture.part.exists())
        assertFalse(fixture.marker.exists())
        assertTrue(rejected.disconnected)

        assertEquals(DownloadResult.Done, fixture.manager.download(fixture.pack))
        assertEquals(2, connections)
        assertEquals(null, fresh.getRequestProperty("Range"))
        assertTrue(fixture.manager.isVerified(fixture.pack))
    }

    @Test
    fun cancelledRecoveryKeepsTheCompletePartialUnpublished() = runBlocking {
        val fixture = fixture()
        fixture.part.writeBytes(PAYLOAD)

        val operation = launch {
            currentCoroutineContext().cancel()
            fixture.manager.download(fixture.pack)
        }
        operation.join()

        assertTrue(operation.isCancelled)
        assertArrayEquals(PAYLOAD, fixture.part.readBytes())
        assertFalse(fixture.target.exists())
        assertFalse(fixture.marker.exists())
    }

    @Test
    fun cancelledNetworkReadKeepsPartialBytesAndReleasesTheConnection() = runBlocking {
        val response = Response(200, PAYLOAD, cancelAfterFirstByte = true)
        val fixture = fixture { response }

        try {
            fixture.manager.download(fixture.pack)
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            // Expected: cancellation is not reported as a download failure.
        }

        assertEquals("a", fixture.part.readText())
        assertFalse(fixture.marker.exists())
        assertTrue(response.disconnected)
    }

    @Test
    fun failedPublishRetainsVerifiedPartialForALocalRetry() = runBlocking {
        val fixture = fixture()
        fixture.part.writeBytes(PAYLOAD)
        fixture.target.mkdir()
        File(fixture.target, "block-rename").writeText("keep")

        assertTrue(fixture.manager.download(fixture.pack) is DownloadResult.Network)
        assertArrayEquals(PAYLOAD, fixture.part.readBytes())
        assertFalse(fixture.marker.exists())

        assertTrue(File(fixture.target, "block-rename").delete())
        assertTrue(fixture.target.delete())
        assertEquals(DownloadResult.Done, fixture.manager.download(fixture.pack))
        assertTrue(fixture.manager.isVerified(fixture.pack))
    }

    @Test
    fun corruptResumedBytesNeverReceiveAVerificationMarker() = runBlocking {
        val response = Response(206, "bc".toByteArray())
        val fixture = fixture { response }
        fixture.part.writeText("x")

        assertEquals(DownloadResult.Corrupt("fixture.bin"), fixture.manager.download(fixture.pack))

        assertFalse(fixture.part.exists())
        assertFalse(fixture.target.exists())
        assertFalse(fixture.marker.exists())
    }

    private fun fixture(
        openConnection: (URL) -> HttpURLConnection = { error("Local recovery must not use HTTP") }
    ): Fixture {
        val artifact = PackFile("fixture.bin", "https://models.invalid/fixture.bin", SHA256, 3L)
        val pack = ModelPack("fixture", "fixture", listOf(artifact), "test fixture")
        val manager = ModelPackManager(temporary.newFolder(), listOf(pack), openConnection)
        val target = manager.fileFor(artifact)
        target.parentFile!!.mkdirs()
        return Fixture(manager, pack, target)
    }

    private data class Fixture(
        val manager: ModelPackManager,
        val pack: ModelPack,
        val target: File,
    ) {
        val part = File(target.parentFile, target.name + ".part")
        val marker = File(target.parentFile, target.name + ".ok")
    }

    private class Response(
        private val code: Int,
        private val body: ByteArray,
        private val cancelAfterFirstByte: Boolean = false,
    ) : HttpURLConnection(URL("https://models.invalid/fixture.bin")) {
        var disconnected = false
            private set

        override fun getResponseCode(): Int = code

        override fun getInputStream(): InputStream =
            if (cancelAfterFirstByte)
                object : InputStream() {
                    private var first = true

                    override fun read(): Int = error("Bulk reads expected")

                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        if (!first) throw CancellationException("cancelled download")
                        first = false
                        buffer[offset] = body[0]
                        return 1
                    }
                }
            else ByteArrayInputStream(body)

        override fun disconnect() {
            disconnected = true
        }

        override fun usingProxy(): Boolean = false

        override fun connect() = Unit
    }

    private companion object {
        val PAYLOAD = "abc".toByteArray()
        const val SHA256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    }
}

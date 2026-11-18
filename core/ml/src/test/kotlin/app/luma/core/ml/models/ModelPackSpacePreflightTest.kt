package app.luma.core.ml.models

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The pre-flight (16 Nov ormbg incident): a download that cannot fit never begins, so it leaves no
 * half directory and no `.part` to mislead a resume. The space probe is injected, so the gate is
 * tested as arithmetic, not as whatever this host's disk happens to have free.
 */
class ModelPackSpacePreflightTest {
    @get:Rule val temporary = TemporaryFolder()

    private val artifact = PackFile("fixture.bin", "https://models.invalid/fixture.bin", SHA256, 3L)

    private fun fixture(
        freeBytes: Long,
        openConnection: (URL) -> HttpURLConnection = { error("Must not reach the network") },
    ): Triple<ModelPackManager, ModelPack, File> {
        val pack = ModelPack("fixture", "fixture", listOf(artifact), "test fixture")
        val root = temporary.newFolder()
        val manager = ModelPackManager(root, listOf(pack), openConnection) { _ -> freeBytes }
        return Triple(manager, pack, manager.fileFor(artifact))
    }

    @Test
    fun downloadRefusesUnderSizePlusHeadroomAndTouchesNothing() = runBlocking {
        val needed = artifact.bytes
        val (manager, pack, target) =
            fixture(freeBytes = needed + ModelPackManager.SPACE_HEADROOM_BYTES - 1)

        val r = manager.download(pack)

        assertEquals(
            DownloadResult.NoSpace(needed, needed + ModelPackManager.SPACE_HEADROOM_BYTES - 1),
            r,
        )
        // Doomed before it began: not even the pack directory exists.
        assertFalse(target.parentFile!!.exists())
        assertFalse(File(target.parentFile, artifact.name + ".part").exists())
        assertFalse(manager.isVerified(pack))
    }

    @Test
    fun downloadStartsTheMomentTheHeadroomIsMet() = runBlocking {
        val (manager, pack, target) =
            fixture(
                freeBytes = artifact.bytes + ModelPackManager.SPACE_HEADROOM_BYTES,
                openConnection = { Response() },
            )

        assertEquals(DownloadResult.Done, manager.download(pack))
        assertTrue(manager.isVerified(pack))
        assertEquals(PAYLOAD.decodeToString(), target.readBytes().decodeToString())
    }

    @Test
    fun spaceNeededIsRemainingBytesPlusTheStatedHeadroom() = runBlocking {
        val (manager, pack, target) = fixture(freeBytes = Long.MAX_VALUE)
        // A resumable partial: one of three bytes already on disk.
        target.parentFile!!.mkdirs()
        File(target.parentFile, artifact.name + ".part").writeText("a")

        assertEquals(
            artifact.bytes - 1 + ModelPackManager.SPACE_HEADROOM_BYTES,
            manager.spaceNeeded(pack),
        )
    }

    /** 200 with the full body; only reached when the pre-flight passes. */
    private class Response : HttpURLConnection(URL("https://models.invalid/fixture.bin")) {
        override fun getResponseCode(): Int = 200

        override fun getInputStream() = PAYLOAD.inputStream()

        override fun disconnect() = Unit

        override fun usingProxy(): Boolean = false

        override fun connect() = Unit
    }

    private companion object {
        val PAYLOAD = "abc".toByteArray()
        const val SHA256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    }
}

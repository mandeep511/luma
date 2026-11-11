package app.luma.core.ml.work

import app.luma.core.ml.models.ModelPack
import app.luma.core.ml.models.ModelPackManager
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
 * Update promotion is the only place a working model is replaced. It must require a fully verified
 * shadow pack first, then move the new bytes and markers into the live directory without network.
 */
class ModelPackPromotionTest {
    @get:Rule val temp = TemporaryFolder()

    private val bytes = "new-model".toByteArray()
    private val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
        "%02x".format(it)
    }
    private val artifact =
        PackFile("model.bin", "https://example.invalid/model.bin", sha, bytes.size.toLong())
    private val pack = ModelPack("test", "test pack", listOf(artifact), "MIT")

    private fun manager(root: File) =
        ModelPackManager(root, listOf(pack)) { _: java.net.URL ->
            error("no network in this test")
        }

    private fun file(root: File) = File(File(root, pack.id), artifact.name)

    private fun marker(root: File) = File(File(root, pack.id), artifact.name + ".ok")

    @Test
    fun verifiedShadowReplacesLiveOnlyAfterAllFilesVerify() {
        val liveRoot = temp.newFolder("models")
        val shadowRoot = temp.newFolder("models-next")
        val live = manager(liveRoot)
        val shadow = manager(shadowRoot)
        file(liveRoot).parentFile?.mkdirs()
        file(liveRoot).writeText("old-model")
        marker(liveRoot).writeText("old-hash")
        File(File(liveRoot, pack.id), "stale.part").writeText("old partial")

        // Unverified shadow: the old working model must survive untouched.
        assertFalse(promoteVerifiedPack(shadow, live, pack))
        assertEquals("old-model", file(liveRoot).readText())

        file(shadowRoot).parentFile?.mkdirs()
        file(shadowRoot).writeBytes(bytes)
        marker(shadowRoot).writeText(sha)

        assertTrue(promoteVerifiedPack(shadow, live, pack))
        assertEquals("new-model", file(liveRoot).readText())
        assertEquals(sha, marker(liveRoot).readText())
        assertFalse(File(File(liveRoot, pack.id), "stale.part").exists())
        assertTrue(live.isVerified(pack))
    }
}

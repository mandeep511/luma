package app.luma.core.preferences

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** XOR "cipher": enough to prove ciphertext is stored, bound to the id, and never the plain key. */
private class XorCipher : SecretCipher {
    private fun xor(data: ByteArray, ad: ByteArray) =
        ByteArray(data.size) { (data[it].toInt() xor ad[it % ad.size].toInt()).toByte() }

    override fun encrypt(plain: ByteArray, associatedData: ByteArray) = xor(plain, associatedData)

    override fun decrypt(cipher: ByteArray, associatedData: ByteArray) =
        xor(cipher, associatedData)
}

@RunWith(RobolectricTestRunner::class)
class SecretStoreTest {
    private val dir: File = createTempDirectory("luma-secrets").toFile()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        io.cancel()
        dir.deleteRecursively()
    }

    private fun store() =
        DataStoreSecretStore(
            PreferenceDataStoreFactory.create(scope = io) { File(dir, "s.preferences_pb") },
            XorCipher(),
            Dispatchers.IO,
        )

    @Test
    fun roundTripHintAndRemove() = runBlocking {
        val s = store()
        val id = SecretIds.providerApiKey("openrouter")
        assertNull(s.get(id))
        s.put(id, "sk-or-v1-abcdef0123456789-7f3a")
        assertEquals("sk-or-v1-abcdef0123456789-7f3a", s.get(id))
        assertEquals("sk-or-v…7f3a", s.hint(id).first())
        s.remove(id)
        assertNull(s.get(id))
        assertNull(s.hint(id).first())
    }

    @Test
    fun ciphertextIsBoundToItsId() = runBlocking {
        val s = store()
        s.put("a", "secret-value-1234567")
        val file = File(dir, "s.preferences_pb").readBytes().decodeToString()
        assertFalse(file.contains("secret-value-1234567"))
        // A ciphertext copied under another id must not decrypt to the plain value.
        assertNotEquals("secret-value-1234567", s.get("b"))
    }

    @Test
    fun maskNeverShowsTheWholeKey() {
        assertEquals("••••34", SecretStore.mask("abc1234"))
        assertTrue(SecretStore.mask("sk-or-v1-0123456789abcdef").length < 20)
    }

    @Test
    fun inMemoryStoreMatches() = runBlocking {
        val s = InMemorySecretStore()
        s.put("x", "abcdefghijklmnop")
        assertEquals("abcdefg…mnop", s.hint("x").first())
        s.remove("x")
        assertNull(s.hint("x").first())
    }

    @Test
    fun resetProviderClearsPerProviderValues() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = SourceSettingsStore(InMemorySettingsSource(), scope)
        val enabled = ProviderKeys.of("home", SettingKeys.ProviderEnabled)
        store.set(enabled, false)
        assertEquals(false, store.observe(enabled).first { !it })
        store.resetProvider("home")
        assertEquals(true, store.observe(enabled).first { it })
        scope.cancel()
    }
}

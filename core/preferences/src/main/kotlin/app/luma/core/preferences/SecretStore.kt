package app.luma.core.preferences

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * Encrypted secrets (provider API keys, collector headers), one entry per id such as
 * `provider.openrouter.api_key`. Values never appear in logs or the settings file; the UI only ever
 * sees [hint] (`sk-or-v…7f3a`).
 */
interface SecretStore {
    /** Masked hint for display, or null when no secret is stored. */
    fun hint(id: String): Flow<String?>

    suspend fun put(id: String, secret: String)

    /** Decrypts on a background dispatcher. Call only right before a network request. */
    suspend fun get(id: String): String?

    suspend fun remove(id: String)

    companion object {
        fun mask(secret: String): String =
            if (secret.length <= 12) "••••" + secret.takeLast(2)
            else secret.take(7) + "…" + secret.takeLast(4)
    }
}

/** Encrypt/decrypt with associated data (the secret id), so ciphertexts can't be swapped. */
interface SecretCipher {
    fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray

    fun decrypt(cipher: ByteArray, associatedData: ByteArray): ByteArray
}

/** Tink AES-256-GCM keyset, itself encrypted by an Android Keystore master key. */
class TinkSecretCipher(context: Context) : SecretCipher {
    private val aead: Aead by lazy {
        AeadConfig.register()
        AndroidKeysetManager.Builder()
            .withSharedPref(context, KEYSET_NAME, PREF_FILE)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray =
        aead.encrypt(plain, associatedData)

    override fun decrypt(cipher: ByteArray, associatedData: ByteArray): ByteArray =
        aead.decrypt(cipher, associatedData)

    private companion object {
        const val KEYSET_NAME = "luma_secrets_keyset"
        const val PREF_FILE = "luma_secrets_keyset_prefs"
        const val MASTER_KEY_URI = "android-keystore://luma_secrets_master"
    }
}

/**
 * [SecretStore] persisting `base64(ciphertext)` and a plaintext hint in their own DataStore file
 * (`luma_secrets`, to be excluded from backups by the app's backup rules).
 */
class DataStoreSecretStore(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher,
    private val io: CoroutineDispatcher,
) : SecretStore {
    override fun hint(id: String): Flow<String?> =
        store.data.map { it[stringPreferencesKey(HINT + id)] }

    override suspend fun put(id: String, secret: String) {
        val sealed =
            withContext(io) {
                Base64.encodeToString(
                    cipher.encrypt(secret.encodeToByteArray(), id.encodeToByteArray()),
                    Base64.NO_WRAP,
                )
            }
        store.edit {
            it[stringPreferencesKey(DATA + id)] = sealed
            it[stringPreferencesKey(HINT + id)] = SecretStore.mask(secret)
        }
    }

    override suspend fun get(id: String): String? {
        val sealed = store.data.first()[stringPreferencesKey(DATA + id)] ?: return null
        return withContext(io) {
            runCatching {
                cipher
                    .decrypt(Base64.decode(sealed, Base64.NO_WRAP), id.encodeToByteArray())
                    .decodeToString()
            }
                .getOrNull()
        }
    }

    override suspend fun remove(id: String) {
        store.edit {
            it.remove(stringPreferencesKey(DATA + id))
            it.remove(stringPreferencesKey(HINT + id))
        }
    }

    companion object {
        const val FILE = "luma_secrets"
        private const val DATA = "s:"
        private const val HINT = "h:"

        fun create(
            context: Context,
            cipher: SecretCipher,
            io: CoroutineDispatcher,
        ): DataStoreSecretStore =
            DataStoreSecretStore(
                PreferenceDataStoreFactory.create(
                    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                    scope = CoroutineScope(SupervisorJob() + io),
                    produceFile = { context.preferencesDataStoreFile(FILE) },
                ),
                cipher,
                io,
            )
    }
}

/** App binding: Tink + Android Keystore. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class KeystoreSecretStore(
    context: Context,
    @Dispatcher(LumaDispatcher.IO) io: CoroutineDispatcher,
) : SecretStore by DataStoreSecretStore.create(context, TinkSecretCipher(context), io)

/** In-memory secrets for previews and tests (no encryption). */
class InMemorySecretStore : SecretStore {
    private val state = MutableStateFlow<Map<String, String>>(emptyMap())
    private val hints = ConcurrentHashMap<String, Flow<String?>>()

    override fun hint(id: String): Flow<String?> =
        hints.getOrPut(id) { state.map { it[id]?.let(SecretStore::mask) } }

    override suspend fun put(id: String, secret: String) = state.update { it + (id to secret) }

    override suspend fun get(id: String): String? = state.value[id]

    override suspend fun remove(id: String) = state.update { it - id }
}

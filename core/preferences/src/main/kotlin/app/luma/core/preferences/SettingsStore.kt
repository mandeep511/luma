package app.luma.core.preferences

import java.util.concurrent.ConcurrentHashMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * Typed settings storage. Each key is observed as its own narrow, distinct [StateFlow], so a write
 * to one key wakes only that key's collectors (docs/design/settings.md section 12).
 */
interface SettingsStore {
    fun <T> observe(key: SettingKey<T>): StateFlow<T>

    /**
     * Reads the latest source snapshot; unlike observe, this does not depend on UI cache delivery.
     */
    suspend fun <T> read(key: SettingKey<T>): T

    fun isChanged(key: SettingKey<*>): StateFlow<Boolean>

    /** Ids of counted settings that differ from their default ([SettingsRegistry.countedKeys]). */
    val changed: StateFlow<ImmutableSet<String>>

    suspend fun <T> set(key: SettingKey<T>, value: T)

    suspend fun reset(key: SettingKey<*>)

    /** Resets the given keys in one write (default: every counted setting). */
    suspend fun resetAll(keys: Collection<SettingKey<*>> = SettingsRegistry.countedKeys)

    /** Suspends until the first read from disk has completed. */
    suspend fun awaitLoaded()
}

/** Raw token storage behind [SettingsStore]: absent means default. */
interface SettingsSource {
    val data: Flow<Map<String, String>>

    /** Atomically applies [block]; a null value removes the key. */
    suspend fun edit(block: (MutableMap<String, String?>) -> Unit)
}

/** In-memory source for previews, tests and fakes. */
class InMemorySettingsSource(initial: Map<String, String> = emptyMap()) : SettingsSource {
    private val state = MutableStateFlow(initial)
    override val data: Flow<Map<String, String>> = state

    override suspend fun edit(block: (MutableMap<String, String?>) -> Unit) {
        state.update { current ->
            val m = HashMap<String, String?>(current)
            block(m)
            buildMap { m.forEach { (k, v) -> if (v != null) put(k, v) } }
        }
    }
}

/**
 * [SettingsStore] over any [SettingsSource]. One shared snapshot flow; per-key flows are cached and
 * derived with `map { token }.distinctUntilChanged()`, so a write costs one map lookup per observed
 * key and only the changed keys emit.
 */
open class SourceSettingsStore(
    private val source: SettingsSource,
    private val scope: CoroutineScope,
) : SettingsStore {
    private val snapshot: StateFlow<Map<String, String>?> =
        source.data.stateIn(scope, SharingStarted.Eagerly, null)

    private val values = ConcurrentHashMap<String, StateFlow<*>>()
    private val changes = ConcurrentHashMap<String, StateFlow<Boolean>>()

    private fun token(id: String): String? = snapshot.value?.get(id)

    @Suppress("UNCHECKED_CAST")
    override fun <T> observe(key: SettingKey<T>): StateFlow<T> =
        values.getOrPut(key.id) {
            snapshot
                .map { key.decode(it?.get(key.id)) }
                .distinctUntilChanged()
                .stateIn(scope, SharingStarted.Eagerly, key.decode(token(key.id)))
        } as StateFlow<T>

    override suspend fun <T> read(key: SettingKey<T>): T = key.decode(source.data.first()[key.id])

    override fun isChanged(key: SettingKey<*>): StateFlow<Boolean> =
        changes.getOrPut(key.id) {
            snapshot
                .map { isChangedToken(key, it?.get(key.id)) }
                .distinctUntilChanged()
                .stateIn(scope, SharingStarted.Eagerly, isChangedToken(key, token(key.id)))
        }

    override val changed: StateFlow<ImmutableSet<String>> =
        snapshot
            .map { snap -> changedIds(snap) }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, persistentSetOf())

    private fun changedIds(snap: Map<String, String>?): ImmutableSet<String> {
        if (snap.isNullOrEmpty()) return persistentSetOf()
        return SettingsRegistry.countedKeys
            .filter { isChangedToken(it, snap[it.id]) }
            .map { it.id }
            .toImmutableSet()
    }

    override suspend fun <T> set(key: SettingKey<T>, value: T) {
        require(key.isValid(value)) { "$value is not allowed for ${key.id}" }
        val token = key.encode(value)
        // The default is stored as "absent": the file stays small and "changed" stays exact.
        source.edit { it[key.id] = if (token == key.defaultToken) null else token }
    }

    override suspend fun reset(key: SettingKey<*>) {
        source.edit { it[key.id] = null }
    }

    override suspend fun resetAll(keys: Collection<SettingKey<*>>) {
        source.edit { m -> keys.forEach { m[it.id] = null } }
    }

    override suspend fun awaitLoaded() {
        snapshot.first { it != null }
    }

    private companion object {
        fun isChangedToken(key: SettingKey<*>, token: String?): Boolean =
            token != null && token != key.defaultToken
    }
}

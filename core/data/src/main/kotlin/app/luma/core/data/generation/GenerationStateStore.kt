package app.luma.core.data.generation

import android.content.Context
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
import app.luma.core.model.GenModel
import app.luma.core.model.GenerationRequest
import app.luma.core.model.ModelId
import app.luma.core.model.ProviderConfig
import app.luma.core.model.ProviderId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Models discovered for one provider, cached 24 h (section 2.2). */
data class CachedModels(val fetchedAtMillis: Long, val models: List<GenModel>)

enum class QueueState {
    /** Waiting for the network (Wi-Fi by default). */
    Waiting,
    Sending,
    /** Provider, upload set or estimated cost changed (> 25 %): asks again instead of sending. */
    NeedsConfirmation,
    /** A monthly cap was reached: paused, not failed. */
    PausedAtCap,
    Failed,
}

/** One preview waiting in the offline queue (section 4.2 "queue-and-notify"). */
data class QueuedGeneration(
    val id: String,
    val request: GenerationRequest,
    val provider: ProviderId,
    val model: ModelId,
    /** Disclosure the user confirmed when queueing; a different hash asks again. */
    val confirmedDisclosureHash: String,
    val confirmedEstimateMaxMicros: Long?,
    val createdAtMillis: Long,
    val state: QueueState,
    val attempts: Int,
)

/**
 * Generation state that is not a user setting: providers, confirmed disclosures, model cache,
 * multi-reference probe results, spend counters, offline queue. One immutable snapshot.
 *
 * TODO(generation): move providers/queue/activity into the Room tables of section 5
 *   (`gen_provider`, `gen_job`, `gen_activity`) with a schema bump and migration in :core:database.
 */
data class GenerationState(
    val providers: List<ProviderConfig> = emptyList(),
    /** Confirmed disclosure hashes per provider (one-time per provider and input class, DG4). */
    val disclosures: Map<ProviderId, Set<String>> = emptyMap(),
    val models: Map<ProviderId, CachedModels> = emptyMap(),
    /** `providerId|modelId` -> probe result. */
    val probes: Map<String, MultiReferenceSupport> = emptyMap(),
    /** `yyyy-MM` -> provider -> micro-USD. */
    val spend: Map<String, Map<ProviderId, Long>> = emptyMap(),
    val queue: List<QueuedGeneration> = emptyList(),
) {
    fun provider(id: ProviderId): ProviderConfig? = providers.firstOrNull { it.id == id }

    companion object {
        fun probeKey(provider: ProviderId, model: ModelId): String =
            provider.value + "|" + model.value
    }
}

interface GenerationStateStore {
    /** Distinct snapshots; work runs upstream on IO. */
    val state: Flow<GenerationState>

    suspend fun snapshot(): GenerationState

    /** Atomic read-modify-write. */
    suspend fun update(transform: (GenerationState) -> GenerationState)
}

/** Tests and previews. */
class InMemoryGenerationStateStore(initial: GenerationState = GenerationState()) :
    GenerationStateStore {
    private val flow = MutableStateFlow(initial)
    override val state: Flow<GenerationState> = flow

    override suspend fun snapshot(): GenerationState = flow.value

    override suspend fun update(transform: (GenerationState) -> GenerationState) =
        flow.update(transform)
}

/**
 * DataStore file `luma_generation` (app-private; to be excluded from backups with the secrets
 * file). The document is small (providers, hashes, counters), so it is one JSON value.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class DataStoreGenerationStateStore(
    context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : GenerationStateStore {
    private val store: DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = CoroutineScope(SupervisorJob() + io),
            produceFile = { context.preferencesDataStoreFile(FILE) },
        )
    private val writeLock = Mutex()

    override val state: Flow<GenerationState> =
        store.data
            .map { it[KEY] }
            .distinctUntilChanged()
            .map { GenerationStateCodec.decode(it) }
            .flowOn(io)

    override suspend fun snapshot(): GenerationState =
        withContext(io) { GenerationStateCodec.decode(store.data.first()[KEY]) }

    override suspend fun update(transform: (GenerationState) -> GenerationState) {
        withContext(io) {
            writeLock.withLock {
                store.edit { prefs ->
                    val next = transform(GenerationStateCodec.decode(prefs[KEY]))
                    prefs[KEY] = GenerationStateCodec.encode(next)
                }
            }
        }
    }

    companion object {
        const val FILE = "luma_generation"
        private val KEY = stringPreferencesKey("state")
    }
}

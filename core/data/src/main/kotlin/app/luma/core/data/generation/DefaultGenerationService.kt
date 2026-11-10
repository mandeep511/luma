package app.luma.core.data.generation

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.GenerationService
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenError
import app.luma.core.model.GenEvent
import app.luma.core.model.GenModel
import app.luma.core.model.GenPlan
import app.luma.core.model.GenerationRequest
import app.luma.core.model.MediaId
import app.luma.core.model.NetworkClass
import app.luma.core.model.ProviderConfig
import app.luma.core.model.ProviderHealth
import app.luma.core.model.ProviderHealthState
import app.luma.core.model.ProviderId
import app.luma.core.model.RenderKey
import app.luma.core.model.SecretRef
import app.luma.core.preferences.SecretStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * [GenerationService] over the provider chain (docs/architecture/generation-providers.md). Policy
 * lives here in :core:data; every byte on the wire goes through [RemoteGenerationGateway]
 * (implemented in :core:generation-remote, the only network module).
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class DefaultGenerationService(
    private val store: GenerationStateStore,
    private val secrets: SecretStore,
    private val gateway: RemoteGenerationGateway,
    private val endpoints: ProviderEndpoints,
    private val planner: GenerationPlanner,
    private val runner: GenerationRunner,
    private val health: ProviderHealthTracker,
    private val cache: RenderCache,
    private val libraryWriter: RenderLibraryWriter,
) : GenerationService {

    override fun observeProviders(): Flow<List<ProviderConfig>> =
        store.state.map { it.providers }.distinctUntilChanged()

    override suspend fun saveProvider(config: ProviderConfig): Outcome<Unit> {
        val url =
            UrlParts.parse(config.baseUrl)
                ?: return Outcome.Failure(LumaError.Io("Enter an address starting with https://"))
        val network = HostClassifier.networkClassOf(url.scheme, url.host)
        // DG2: HTTP only to this device or the user's own network; public hosts are HTTPS only.
        if (url.scheme == "http" && network == NetworkClass.PublicHttps) {
            return Outcome.Failure(
                LumaError.Io("Unencrypted addresses work only on this device or your own network")
            )
        }
        val normalized =
            config.copy(baseUrl = config.baseUrl.trim().trimEnd('/'), network = network)
        store.update { s ->
            val existing = s.provider(config.id)
            val merged = normalized.copy(keyRef = normalized.keyRef ?: existing?.keyRef)
            val list =
                if (existing == null) s.providers + merged
                else s.providers.map { if (it.id == config.id) merged else it }
            // Destination changed: cached models and confirmed disclosures no longer apply.
            val destinationChanged =
                existing != null &&
                    (existing.baseUrl != merged.baseUrl || existing.format != merged.format)
            s.copy(
                providers = list.sortedBy { it.order },
                models = if (destinationChanged) s.models - config.id else s.models,
                disclosures = if (destinationChanged) s.disclosures - config.id else s.disclosures,
            )
        }
        return Outcome.Success(Unit)
    }

    override suspend fun removeProvider(id: ProviderId): Outcome<Unit> {
        val config = store.snapshot().provider(id) ?: return Outcome.Failure(LumaError.NotFound)
        secrets.remove(config.keyRef?.value ?: ProviderEndpoints.secretIdFor(id))
        store.update { s ->
            s.copy(
                providers = s.providers.filterNot { it.id == id },
                disclosures = s.disclosures - id,
                models = s.models - id,
                probes = s.probes.filterKeys { !it.startsWith(id.value + "|") },
                queue = s.queue.filterNot { it.provider == id },
            )
        }
        health.remove(id)
        return Outcome.Success(Unit)
    }

    override suspend fun setApiKey(id: ProviderId, key: CharArray): Outcome<Unit> {
        try {
            if (store.snapshot().provider(id) == null) return Outcome.Failure(LumaError.NotFound)
            val ref = SecretRef(ProviderEndpoints.secretIdFor(id))
            // SecretStore takes a String; this is the only copy and it is dropped right away.
            // TODO(preferences): a CharArray/ByteArray put() would let us avoid the String.
            secrets.put(ref.value, String(key).trim())
            store.update { s ->
                s.copy(
                    providers = s.providers.map { if (it.id == id) it.copy(keyRef = ref) else it }
                )
            }
            return Outcome.Success(Unit)
        } finally {
            key.fill('\u0000')
        }
    }

    override suspend fun models(id: ProviderId, refresh: Boolean): Outcome<List<GenModel>> {
        val state = store.snapshot()
        val config = state.provider(id) ?: return Outcome.Failure(LumaError.NotFound)
        val cached = state.models[id]
        val now = System.currentTimeMillis()
        if (!refresh && cached != null && now - cached.fetchedAtMillis < MODELS_TTL_MILLIS) {
            return Outcome.Success(cached.models)
        }
        return when (val r = gateway.listModels(endpoints.endpoint(config))) {
            is RemoteResult.Ok -> {
                store.update { s -> s.copy(models = s.models + (id to CachedModels(now, r.value))) }
                Outcome.Success(r.value)
            }
            is RemoteResult.Err -> {
                health.failure(id, r.error)
                if (cached != null) Outcome.Success(cached.models)
                else Outcome.Failure(errorFor(r.error))
            }
        }
    }

    override suspend fun testConnection(id: ProviderId): ProviderHealth {
        val config =
            store.snapshot().provider(id)
                ?: return ProviderHealth(
                    ProviderHealthState.Unverified,
                    null,
                    "Provider not found",
                    System.currentTimeMillis(),
                )
        val report = gateway.testConnection(endpoints.endpoint(config))
        report.models?.let { models ->
            store.update { s ->
                s.copy(models = s.models + (id to CachedModels(System.currentTimeMillis(), models)))
            }
        }
        health.set(id, report.health)
        return report.health
    }

    override fun observeHealth(): Flow<Map<ProviderId, ProviderHealth>> = health.health

    override suspend fun plan(request: GenerationRequest): GenPlan = planner.plan(request)

    override suspend fun confirmDisclosure(candidate: GenCandidate): Outcome<Unit> {
        if (store.snapshot().provider(candidate.provider) == null) {
            return Outcome.Failure(LumaError.NotFound)
        }
        store.update { s ->
            val set = s.disclosures[candidate.provider].orEmpty() + candidate.disclosure.hash
            s.copy(disclosures = s.disclosures + (candidate.provider to set))
        }
        return Outcome.Success(Unit)
    }

    override fun generate(plan: GenPlan, candidate: GenCandidate): Flow<GenEvent> =
        runner.run(plan, candidate, NetPriority.Interactive, unattended = false)

    override suspend fun saveToLibrary(render: RenderKey): Outcome<MediaId> =
        libraryWriter.save(render)

    override suspend fun deleteRender(render: RenderKey): Outcome<Unit> =
        if (cache.delete(render)) Outcome.Success(Unit) else Outcome.Failure(LumaError.NotFound)

    private fun errorFor(error: GenError): LumaError =
        when (error) {
            GenError.Offline -> LumaError.SourceUnavailable
            else -> LumaError.Io(error.toString())
        }

    companion object {
        const val MODELS_TTL_MILLIS: Long = 24L * 60 * 60 * 1000
    }
}

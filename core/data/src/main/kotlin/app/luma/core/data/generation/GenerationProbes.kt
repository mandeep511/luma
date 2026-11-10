package app.luma.core.data.generation

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.model.ModelId
import app.luma.core.model.ProviderId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/**
 * Settings-only tools beside [app.luma.core.data.api.GenerationService] (section 4.3 step 5). The
 * paid probe uses two synthetic built-in images, never user photos; the settings screen shows "Run
 * a $0.0x test" and calls this only after the user confirms.
 */
interface GenerationProbes {
    suspend fun runMultiReferenceProbe(
        provider: ProviderId,
        model: ModelId,
    ): Outcome<MultiReferenceSupport>
}

@Inject
@ContributesBinding(AppScope::class)
class DefaultGenerationProbes(
    private val store: GenerationStateStore,
    private val gateway: RemoteGenerationGateway,
    private val endpoints: ProviderEndpoints,
) : GenerationProbes {
    override suspend fun runMultiReferenceProbe(
        provider: ProviderId,
        model: ModelId,
    ): Outcome<MultiReferenceSupport> {
        val config =
            store.snapshot().provider(provider) ?: return Outcome.Failure(LumaError.NotFound)
        return when (val r = gateway.probeMultiReference(endpoints.endpoint(config), model)) {
            is RemoteResult.Ok -> {
                store.update { s ->
                    s.copy(
                        probes = s.probes + (GenerationState.probeKey(provider, model) to r.value)
                    )
                }
                Outcome.Success(r.value)
            }
            is RemoteResult.Err -> Outcome.Failure(LumaError.Io(r.error.toString()))
        }
    }
}

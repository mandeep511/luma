package app.luma.core.data.generation

import app.luma.core.model.GenError
import app.luma.core.model.NetworkClass
import app.luma.core.model.ProviderConfig
import app.luma.core.model.ProviderHealth
import app.luma.core.model.ProviderHealthState
import app.luma.core.model.ProviderId
import app.luma.core.preferences.SecretStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** `scheme://host:port/path` split without `java.net` (network types stay in -remote). */
data class UrlParts(val scheme: String, val host: String, val port: Int?) {
    companion object {
        fun parse(url: String): UrlParts? {
            val trimmed = url.trim()
            val scheme = trimmed.substringBefore("://", "").lowercase()
            if (scheme != "http" && scheme != "https") return null
            val authority =
                trimmed
                    .substringAfter("://")
                    .substringBefore('/')
                    .substringBefore('?')
                    .substringBefore('#')
            val hostPort = authority.substringAfterLast('@')
            if (hostPort.isEmpty()) return null
            return if (hostPort.startsWith("[")) {
                val end = hostPort.indexOf(']')
                if (end < 0) return null
                val host = hostPort.substring(1, end)
                val port = hostPort.substring(end + 1).removePrefix(":").toIntOrNull()
                UrlParts(scheme, host, port)
            } else {
                val host = hostPort.substringBefore(':')
                val port = hostPort.substringAfter(':', "").toIntOrNull()
                if (host.isEmpty()) null else UrlParts(scheme, host.lowercase(), port)
            }
        }
    }
}

/** Builds [RemoteEndpoint]s: decrypts the key only right before a request (section 3.1). */
@Inject
class ProviderEndpoints(
    private val secrets: SecretStore,
    private val policy: GenerationPolicySource,
) {
    suspend fun endpoint(config: ProviderConfig): RemoteEndpoint {
        val key =
            config.keyRef?.let { secrets.get(it.value) }?.takeIf { it.isNotEmpty() }?.let(::Secret)
        val confirmed =
            config.network == NetworkClass.Localhost ||
                policy.provider(config.id).cleartextConfirmed
        return RemoteEndpoint(
            providerId = config.id,
            format = config.format,
            baseUrl = config.baseUrl.trimEnd('/'),
            network = config.network,
            apiKey = key,
            cleartextConfirmed = confirmed,
        )
    }

    companion object {
        fun hostOf(config: ProviderConfig): String = UrlParts.parse(config.baseUrl)?.host ?: ""

        /** Keyless localhost/LAN servers are free; everything else may cost money. */
        fun isFree(config: ProviderConfig): Boolean =
            config.keyRef == null &&
                HostClassifier.classify(hostOf(config)) != HostClassifier.HostClass.Public

        /** Secret id for a provider's API key (`provider.<id>.api_key`, see SecretStore). */
        fun secretIdFor(id: ProviderId): String = "provider.${id.value}.api_key"
    }
}

/**
 * Passive health from recent real calls (section 2.4): EWMA latency, last state. Not persisted;
 * re-probed on Test connection and when connectivity returns.
 */
@SingleIn(AppScope::class)
@Inject
class ProviderHealthTracker {
    private val map = MutableStateFlow<Map<ProviderId, ProviderHealth>>(emptyMap())
    val health: StateFlow<Map<ProviderId, ProviderHealth>> = map

    fun set(id: ProviderId, health: ProviderHealth) = map.update { it + (id to health) }

    fun success(id: ProviderId, latencyMillis: Long, nowMillis: Long = System.currentTimeMillis()) {
        map.update { m ->
            val prev = m[id]?.latencyMillis
            val ewma = if (prev == null) latencyMillis else (prev * 7 + latencyMillis * 3) / 10
            m + (id to ProviderHealth(ProviderHealthState.Ok, ewma, null, nowMillis))
        }
    }

    fun failure(id: ProviderId, error: GenError, nowMillis: Long = System.currentTimeMillis()) {
        val state =
            when (error) {
                GenError.AuthFailed,
                is GenError.NeedsVerification -> ProviderHealthState.AuthFailed
                is GenError.NoCredit -> ProviderHealthState.NoCredit
                GenError.Offline -> ProviderHealthState.Offline
                is GenError.Server,
                is GenError.Timeout,
                is GenError.RateLimited,
                is GenError.BadResponse -> ProviderHealthState.Degraded
                // Not a provider health signal.
                GenError.Cancelled,
                GenError.SpendCapReached,
                is GenError.ContentRefused,
                is GenError.Unsupported -> return
            }
        map.update { m ->
            m + (id to ProviderHealth(state, m[id]?.latencyMillis, null, nowMillis))
        }
    }

    fun remove(id: ProviderId) = map.update { it - id }
}

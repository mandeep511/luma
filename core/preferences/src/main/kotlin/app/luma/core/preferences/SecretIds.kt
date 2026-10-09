package app.luma.core.preferences

/**
 * Ids under which secrets are stored in [SecretStore]. One place, so the Settings UI, the
 * generation service and the telemetry exporter never disagree on a spelling.
 */
object SecretIds {
    /** `provider.<providerId>.api_key`; same shape as the per-provider setting key. */
    fun providerApiKey(providerId: String): String = "provider.$providerId.api_key"

    /** Own-collector headers (for example a bearer token), `collector.headers`. */
    const val CollectorHeaders: String = "collector.headers"
}

/** Resets every stored per-provider value of [providerId] (used when a provider is removed). */
suspend fun SettingsStore.resetProvider(providerId: String) {
    resetAll(ProviderKeys.templates.map { ProviderKeys.of(providerId, it) })
}

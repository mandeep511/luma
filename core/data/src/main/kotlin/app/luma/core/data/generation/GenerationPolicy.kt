package app.luma.core.data.generation

import app.luma.core.model.ProviderId
import app.luma.core.preferences.ProviderKeys
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** Network the offline queue may send on (DG6). */
enum class QueueNetwork {
    /** Default: WorkManager `NetworkType.UNMETERED`. */
    WifiOnly,
    /** `NetworkType.CONNECTED`. */
    Any,
}

/** One read of the generation settings (Settings > Wardrobe > Image generation). */
data class GenerationPolicy(
    val enabled: Boolean,
    val preferRemote: Boolean,
    /** "Switch automatically when a provider fails" (DG3). Off: always ask. */
    val switchAutomatically: Boolean,
    /** "Ask before a preview costs more than" (DG8, default $0.25). Null: never ask. */
    val askAboveMicrosUsd: Long?,
    /** Monthly limit across providers. Null: none set (the first-use offer pre-selects $5). */
    val monthlyCapMicrosUsd: Long?,
    val queueNetwork: QueueNetwork,
    /** Long edge of uploaded images (`gen.upload_size`, 1024 or 1536). */
    val uploadMaxEdge: Int,
)

/** Per-provider switches the settings screen writes under `provider.<id>.*`. */
data class ProviderSwitches(
    /** "Unencrypted server on my network": the one-time DG2 confirmation. */
    val cleartextConfirmed: Boolean,
    val editsDeclared: Boolean,
    val severalDeclared: Boolean,
)

/** Reads [GenerationPolicy] from [SettingsStore]; each value is a narrow cached StateFlow read. */
@SingleIn(AppScope::class)
@Inject
class GenerationPolicySource(private val settings: SettingsStore) {
    suspend fun current(): GenerationPolicy {
        settings.awaitLoaded()
        return GenerationPolicy(
            enabled = settings.observe(SettingKeys.GenEnabled).value,
            preferRemote = settings.observe(SettingKeys.GenPreferRemote).value,
            switchAutomatically = settings.observe(SettingKeys.GenSwitchAuto).value,
            askAboveMicrosUsd =
                settings.observe(SettingKeys.GenAskAbove).value?.let(::centsToMicros),
            monthlyCapMicrosUsd =
                settings.observe(SettingKeys.GenMonthlyCap).value?.let(::centsToMicros),
            queueNetwork =
                if (settings.observe(SettingKeys.GenQueueNetwork).value == "any") QueueNetwork.Any
                else QueueNetwork.WifiOnly,
            uploadMaxEdge = settings.observe(SettingKeys.GenUploadSize).value,
        )
    }

    suspend fun provider(id: ProviderId): ProviderSwitches {
        settings.awaitLoaded()
        return ProviderSwitches(
            cleartextConfirmed =
                settings.observe(ProviderKeys.of(id.value, SettingKeys.ProviderCleartextOk)).value,
            editsDeclared =
                settings.observe(ProviderKeys.of(id.value, SettingKeys.ProviderEdits)).value,
            severalDeclared =
                settings.observe(ProviderKeys.of(id.value, SettingKeys.ProviderSeveral)).value,
        )
    }

    /** Records the one-time "server on my network, not encrypted" confirmation (DG2). */
    suspend fun confirmCleartext(id: ProviderId) {
        settings.set(ProviderKeys.of(id.value, SettingKeys.ProviderCleartextOk), true)
    }

    companion object {
        /** Settings store money in cents (`gen.ask_above` = 25 means $0.25). */
        fun centsToMicros(cents: Int): Long = cents.toLong() * 10_000L
    }
}

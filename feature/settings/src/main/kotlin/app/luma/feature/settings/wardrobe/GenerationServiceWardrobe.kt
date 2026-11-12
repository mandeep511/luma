package app.luma.feature.settings.wardrobe

import app.luma.core.common.Outcome
import app.luma.core.data.api.GenerationService
import app.luma.core.data.api.ReferencePhotoStore
import app.luma.core.model.ApiFormat
import app.luma.core.model.ModelId
import app.luma.core.model.Money
import app.luma.core.model.NetworkClass
import app.luma.core.model.ProviderConfig
import app.luma.core.model.ProviderHealth
import app.luma.core.model.ProviderHealthState
import app.luma.core.model.ProviderId
import app.luma.core.model.ProviderLimits
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.UndoToken
import app.luma.feature.settings.ui.CheckStatus
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Turns a passive or probed [ProviderHealth] into the four visible steps (section 2.6). Pure. */
object ConnectionReports {
    fun from(health: ProviderHealth, host: String, format: ApiFormat): ConnectionReport {
        val reach = StepResult(CheckStatus.Pass, "Reached $host")
        val pending = StepResult(CheckStatus.Pending, "")
        val keyOk = StepResult(CheckStatus.Pass, "Key accepted")
        val account =
            when (format) {
                ApiFormat.OpenRouter -> health.detail?.takeIf { it.contains('$') }
                else -> null
            } ?: if (format == ApiFormat.OpenAiCompatible) "Account found" else "Nothing to check"
        val steps =
            when (health.state) {
                ProviderHealthState.Offline ->
                    listOf(
                        StepResult(
                            CheckStatus.Fail,
                            "Can't reach $host",
                            "Check the address, or try again on another network.",
                        ),
                        pending,
                        pending,
                        pending,
                    )
                ProviderHealthState.AuthFailed ->
                    listOf(
                        reach,
                        StepResult(
                            CheckStatus.Fail,
                            "Key rejected",
                            "Paste the key again, or make a new one with the provider.",
                        ),
                        pending,
                        pending,
                    )
                ProviderHealthState.NoCredit ->
                    listOf(
                        reach,
                        keyOk,
                        StepResult(
                            CheckStatus.Warn,
                            health.detail ?: "Not enough credit",
                            "Previews need more credit with this provider.",
                            actionLabel = "Add credit",
                            actionUrl = null,
                        ),
                        StepResult(CheckStatus.Pending, ""),
                    )
                ProviderHealthState.Ok ->
                    listOf(
                        reach,
                        keyOk,
                        StepResult(CheckStatus.Pass, account),
                        StepResult(
                            CheckStatus.Pass,
                            "Ready for outfit previews",
                            health.detail ?: "Makes images",
                        ),
                    )
                ProviderHealthState.Degraded,
                ProviderHealthState.Unverified ->
                    listOf(
                        reach,
                        keyOk,
                        StepResult(CheckStatus.Pass, account),
                        StepResult(
                            CheckStatus.Warn,
                            "Makes images",
                            health.detail ?: "Can't tell yet whether it accepts several images.",
                        ),
                    )
            }
        return ConnectionReport(steps.toImmutableList())
    }
}

/**
 * [WardrobeEnvironment] over the real contracts. Not Metro-injected (see WIRING.md): `:app` builds
 * it with the injected services and passes it to `SettingsEnvironment`.
 *
 * Source of truth for provider configuration is [GenerationService] (name, address, model, enabled,
 * cap, order). The extra per-provider switches (`provider.<id>.cleartext_ok`, `trust_ca`, `edits`,
 * `several`) are plain settings the service implementation reads from `SettingsStore`.
 */
class GenerationServiceWardrobe(
    private val generation: GenerationService,
    private val referenceStore: ReferencePhotoStore,
    scope: CoroutineScope,
    override val onDeviceEligible: Boolean,
    override val canPickReference: Boolean,
    private val onPickReference: (ReferenceSlot) -> Unit,
    private val onOpenUrl: (String) -> Unit,
    /**
     * Month activity (rows and "on you" count) comes from the generation log; null until it exists.
     */
    activity: StateFlow<ImmutableList<ActivityRow>>? = null,
    previewsOnYou: StateFlow<Int>? = null,
) : WardrobeEnvironment {
    private val tokens = ConcurrentHashMap<Long, UndoToken>()
    private val configs = ConcurrentHashMap<String, ProviderConfig>()
    private val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)

    override val providers: StateFlow<ImmutableList<ProviderRow>> =
        combine(generation.observeProviders(), generation.observeHealth()) { list, health ->
                configs.clear()
                list
                    .sortedBy { it.order }
                    .map { cfg ->
                        configs[cfg.id.value] = cfg
                        cfg.toRow(health[cfg.id])
                    }
                    .toImmutableList()
            }
            .stateIn(scope, SharingStarted.Eagerly, persistentListOf())

    override val activity: StateFlow<ImmutableList<ActivityRow>> =
        activity ?: kotlinx.coroutines.flow.MutableStateFlow(persistentListOf())
    override val previewsOnYou: StateFlow<Int> =
        previewsOnYou ?: kotlinx.coroutines.flow.MutableStateFlow(0)

    override val references: StateFlow<ImmutableList<ReferenceSlotRow>> =
        referenceStore
            .observeReferences()
            .map { photos ->
                ReferenceSlot.entries
                    .map { slot -> photos.firstOrNull { it.slot == slot }.toRow(slot) }
                    .toImmutableList()
            }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                ReferenceSlot.entries
                    .map { ReferenceSlotRow(it, false, null, null) }
                    .toImmutableList(),
            )

    private fun ReferencePhoto?.toRow(slot: ReferenceSlot): ReferenceSlotRow =
        if (this == null) ReferenceSlotRow(slot, false, null, null)
        else
            ReferenceSlotRow(
                slot = slot,
                present = true,
                dateLabel = dateFormat.format(Date(createdAtMillis)),
                qualityLabel =
                    when {
                        blocked -> "Can't use"
                        slot == ReferenceSlot.FullBody -> "Head to toe"
                        slot == ReferenceSlot.Face -> "Face close-up"
                        else -> "Second angle"
                    },
                stale = stale,
                // TODO(contracts): ReferencePhotoStore has no thumbnail API; add one (decoded,
                // downscaled, in-memory only) so the slots can show the photo.
                thumbnail = null,
            )

    private fun ProviderConfig.toRow(health: ProviderHealth?): ProviderRow {
        val host = NetworkPolicy.hostOf(baseUrl)
        val model = defaultModel?.value
        val (status, text) =
            when {
                !enabled -> ProviderStatus.Off to "Off"
                health == null || health.state == ProviderHealthState.Unverified ->
                    ProviderStatus.Ready to
                        listOfNotNull(model, "Not tested yet").joinToString(" · ")
                health.state == ProviderHealthState.Ok ->
                    ProviderStatus.Ready to
                        listOfNotNull(model, "Ready", health.detail).joinToString(" · ")
                health.state == ProviderHealthState.Offline ->
                    ProviderStatus.Offline to "$host · Offline now"
                health.state == ProviderHealthState.AuthFailed ->
                    ProviderStatus.Problem to "Key rejected · tap to fix"
                health.state == ProviderHealthState.NoCredit ->
                    ProviderStatus.Problem to "No credit left · tap to fix"
                else -> ProviderStatus.Problem to (health.detail ?: "Not working well")
            }
        return ProviderRow(
            id = id.value,
            name = displayName,
            format = format,
            address = baseUrl,
            encrypted = network != NetworkClass.LanHttp,
            lan = network == NetworkClass.LanHttp,
            model = model,
            enabled = enabled,
            capCents = limits.monthlyCap?.let { (it.micros / 10_000L).toInt() },
            status = status,
            statusText = text,
            checkedLabel = health?.let { "Last checked " + timeLabel(it.checkedAtMillis) },
            keyProblem =
                if (health?.state == ProviderHealthState.AuthFailed)
                    "$displayName rejected this key at ${timeLabel(health.checkedAtMillis)}. Replace it, then test again."
                else null,
        )
    }

    private fun timeLabel(millis: Long): String =
        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))

    override suspend fun saveProvider(draft: ProviderDraft): String {
        val existing = draft.id?.let { configs[it] }
        val id = draft.id ?: newId(draft.name)
        val network =
            when (NetworkPolicy.classify(draft.address)) {
                AddressClass.Lan -> NetworkClass.LanHttp
                AddressClass.Localhost -> NetworkClass.Localhost
                else -> NetworkClass.PublicHttps
            }
        val cfg =
            ProviderConfig(
                id = ProviderId(id),
                format = draft.format,
                displayName = draft.name,
                baseUrl = draft.address,
                defaultModel = draft.model?.let(::ModelId),
                enabled = draft.enabled,
                network = network,
                limits =
                    ProviderLimits(
                        monthlyCap = draft.capCents?.let { Money(it * 10_000L) },
                        perJobCap = existing?.limits?.perJobCap,
                        maxConcurrency = existing?.limits?.maxConcurrency ?: 1,
                    ),
                keyRef = existing?.keyRef,
                order = existing?.order ?: configs.size,
            )
        generation.saveProvider(cfg)
        return id
    }

    private fun newId(name: String): String {
        val slug = name.lowercase().filter { it.isLetterOrDigit() }.take(16).ifEmpty { "provider" }
        return slug + "-" + java.lang.Long.toString(System.nanoTime(), 36).takeLast(5)
    }

    override suspend fun setApiKey(id: String, key: String) {
        val chars = key.toCharArray()
        try {
            generation.setApiKey(ProviderId(id), chars)
        } finally {
            chars.fill('\u0000')
        }
    }

    override suspend fun removeProvider(id: String) {
        generation.removeProvider(ProviderId(id))
    }

    override suspend fun reorder(ids: List<String>) {
        ids.forEachIndexed { i, id ->
            configs[id]?.let { generation.saveProvider(it.copy(order = i)) }
        }
    }

    override suspend fun test(id: String): ConnectionReport {
        val cfg = configs[id]
        val health = generation.testConnection(ProviderId(id))
        return ConnectionReports.from(
            health,
            NetworkPolicy.hostOf(cfg?.baseUrl ?: id),
            cfg?.format ?: ApiFormat.OpenAiCompatible,
        )
    }

    override suspend fun models(id: String): List<ModelOption> =
        when (val r = generation.models(ProviderId(id))) {
            is Outcome.Failure -> emptyList()
            is Outcome.Success ->
                r.value.map { m ->
                    ModelOption(
                        id = m.id.value,
                        name = m.displayName,
                        price =
                            m.pricePerImage?.let {
                                "$" + "%.2f".format(java.util.Locale.US, it.micros / 1e6)
                            },
                        timeLabel = null,
                        editsImages = m.capabilities.imageEdit,
                        severalImages = m.capabilities.maxReferenceImages > 1,
                        textOnly = !m.capabilities.imageEdit,
                        recommended = m.capabilities.maxReferenceImages >= 3,
                    )
                }
        }

    override fun pickReference(slot: ReferenceSlot) = onPickReference(slot)

    override suspend fun removeReference(slot: ReferenceSlot, alsoDeletePreviews: Boolean): Long? {
        val photo =
            referenceStore.observeReferences().first().firstOrNull { it.slot == slot }
                ?: return null
        return when (val r = referenceStore.remove(photo.id, alsoDeletePreviews)) {
            is Outcome.Success -> r.value.value.also { tokens[it] = r.value }
            is Outcome.Failure -> null
        }
    }

    override suspend fun undoRemoveReference(token: Long) {
        tokens.remove(token)?.let { referenceStore.undoRemove(it) }
    }

    override fun openUrl(url: String) = onOpenUrl(url)
}

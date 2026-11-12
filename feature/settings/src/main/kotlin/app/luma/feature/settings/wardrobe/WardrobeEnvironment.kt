package app.luma.feature.settings.wardrobe

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.painter.Painter
import app.luma.core.model.ApiFormat
import app.luma.core.model.ReferenceSlot
import app.luma.feature.settings.ui.CheckStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Shape-coded status of a provider (docs section 2.4): filled, ring, diamond, slashed ring. */
enum class ProviderStatus {
    Ready,
    Offline,
    Problem,
    Unavailable,
    Off,
}

/**
 * One configured provider as the list and detail page show it. [statusText] is the finished line
 * ("gemini-3.1-flash-image · Ready · $2.31 left"), built by the adapter from the passive health.
 */
@Immutable
data class ProviderRow(
    val id: String,
    val name: String,
    val format: ApiFormat,
    val address: String,
    /** https, or localhost (never leaves the phone). False for LAN http. */
    val encrypted: Boolean,
    /** A server on the person's own network (plain http, confirmed once). */
    val lan: Boolean,
    val model: String?,
    val enabled: Boolean,
    val capCents: Int?,
    val status: ProviderStatus,
    val statusText: String,
    /** "Last checked today 09:12", or null when never tested. */
    val checkedLabel: String?,
    /** Inline error on the API key row ("OpenRouter rejected this key at 14:02. Replace it, …"). */
    val keyProblem: String?,
)

/** What to create or update; [id] null means a new provider. */
@Immutable
data class ProviderDraft(
    val id: String?,
    val name: String,
    val format: ApiFormat,
    val address: String,
    val model: String? = null,
    val enabled: Boolean = true,
    val capCents: Int? = null,
)

fun ProviderRow.toDraft(): ProviderDraft =
    ProviderDraft(id, name, format, address, model, enabled, capCents)

/** Result of one step of "Test connection" (section 2.6). */
@Immutable
data class StepResult(
    val status: CheckStatus,
    val text: String,
    val detail: String? = null,
    val actionLabel: String? = null,
    val actionUrl: String? = null,
)

/** The four steps (Reach, Key, Account, Capability); steps after a stop stay Pending. */
@Immutable
data class ConnectionReport(val steps: ImmutableList<StepResult>) {
    /** Warnings pass; only a failed step fails the test. */
    val passed: Boolean
        get() =
            steps.none { it.status == CheckStatus.Fail } &&
                steps.any { it.status != CheckStatus.Pending }
}

@Immutable
data class ModelOption(
    val id: String,
    val name: String,
    val price: String?,
    val timeLabel: String?,
    val editsImages: Boolean,
    val severalImages: Boolean,
    val textOnly: Boolean,
    val recommended: Boolean,
)

@Immutable
data class ReferenceSlotRow(
    val slot: ReferenceSlot,
    val present: Boolean,
    /** "12 Mar 2026". */
    val dateLabel: String?,
    /** "Head to toe", "Face close-up" (quality badge on the photo). */
    val qualityLabel: String?,
    val stale: Boolean = false,
    /** Decoded thumbnail, or null (the slot then shows a figure placeholder). */
    val thumbnail: Painter? = null,
)

@Immutable
data class ActivityRow(
    val id: String,
    val whenLabel: String,
    val providerName: String,
    /** "Outfit preview · 3 cutouts · your reference". */
    val what: String,
    val costLabel: String,
)

/**
 * What the Wardrobe settings pages ask of image generation and the reference photo. The real
 * adapter is [GenerationServiceWardrobe]; the UI never sees a key or a pixel.
 */
interface WardrobeEnvironment {
    /** Configured providers in chain order. */
    val providers: StateFlow<ImmutableList<ProviderRow>>

    /** On-device generation is available in this build (implemented and calibrated). */
    val onDeviceEligible: Boolean

    /** True when the app can open its reference picker from Settings. */
    val canPickReference: Boolean

    /** Previews made this month, newest first. */
    val activity: StateFlow<ImmutableList<ActivityRow>>

    /** Always three rows: full body, face close-up, second angle. */
    val references: StateFlow<ImmutableList<ReferenceSlotRow>>

    /** Previews made with the reference ("Also delete 2 previews made on you"). */
    val previewsOnYou: StateFlow<Int>

    /** Saves a new or edited provider; returns its id. Never enables a draft by itself. */
    suspend fun saveProvider(draft: ProviderDraft): String

    /** Stores the key (the adapter hands it to the secure store and clears its own copy). */
    suspend fun setApiKey(id: String, key: String)

    suspend fun removeProvider(id: String)

    /** New order of provider ids (the order providers are tried). */
    suspend fun reorder(ids: List<String>)

    /** Free probe; never uploads an image. */
    suspend fun test(id: String): ConnectionReport

    suspend fun models(id: String): List<ModelOption>

    /** Opens the picker for [slot] (spec screen 22), returning here afterwards. */
    fun pickReference(slot: ReferenceSlot)

    /** Removes with a short Undo window; returns the undo token, or null on failure. */
    suspend fun removeReference(slot: ReferenceSlot, alsoDeletePreviews: Boolean): Long?

    suspend fun undoRemoveReference(token: Long)

    /** Opens a documentation or top-up link in the browser. */
    fun openUrl(url: String)
}

/** In-memory port for previews and tests. */
class FakeWardrobeEnvironment(
    providers: List<ProviderRow> = listOf(SampleOpenRouter),
    override val onDeviceEligible: Boolean = false,
    references: List<ReferenceSlotRow> = SampleReferences,
    previewsOnYou: Int = 2,
    var nextReport: ConnectionReport = PassingReport,
    override val canPickReference: Boolean = true,
) : WardrobeEnvironment {
    private val rows = MutableStateFlow(providers.toImmutableList())
    override val providers: StateFlow<ImmutableList<ProviderRow>> = rows
    override val activity =
        MutableStateFlow(
            persistentListOf(
                ActivityRow(
                    "1",
                    "Today 09:12",
                    "OpenRouter",
                    "Outfit preview · 3 cutouts",
                    "$0.06",
                ),
                ActivityRow(
                    "2",
                    "Yesterday",
                    "OpenRouter",
                    "Outfit preview · 4 cutouts · your reference",
                    "$0.09",
                ),
            )
        )
    override val references = MutableStateFlow(references.toImmutableList())
    override val previewsOnYou = MutableStateFlow(previewsOnYou)

    val keys = mutableMapOf<String, String>()
    val opened = mutableListOf<String>()
    var pickedSlot: ReferenceSlot? = null
    private var counter = 0

    override suspend fun saveProvider(draft: ProviderDraft): String {
        val id = draft.id ?: "p${++counter}"
        val row =
            ProviderRow(
                id = id,
                name = draft.name,
                format = draft.format,
                address = draft.address,
                encrypted = draft.address.startsWith("https://"),
                lan = false,
                model = draft.model,
                enabled = draft.enabled,
                capCents = draft.capCents,
                status = if (draft.enabled) ProviderStatus.Ready else ProviderStatus.Off,
                statusText = if (draft.enabled) "Ready" else "Off",
                checkedLabel = null,
                keyProblem = null,
            )
        rows.update { list ->
            val i = list.indexOfFirst { it.id == id }
            (if (i >= 0) list.toMutableList().also { it[i] = row } else list + row)
                .toImmutableList()
        }
        return id
    }

    override suspend fun setApiKey(id: String, key: String) {
        keys[id] = key
    }

    override suspend fun removeProvider(id: String) {
        rows.update { l -> l.filter { it.id != id }.toImmutableList() }
        keys.remove(id)
    }

    override suspend fun reorder(ids: List<String>) {
        rows.update { l ->
            ids.mapNotNull { id -> l.firstOrNull { it.id == id } }.toImmutableList()
        }
    }

    override suspend fun test(id: String): ConnectionReport = nextReport

    override suspend fun models(id: String): List<ModelOption> =
        listOf(
            ModelOption(
                "m1",
                "gemini-3.1-flash-image",
                "$0.04",
                "about 20 s",
                true,
                true,
                false,
                true,
            ),
            ModelOption("m2", "flux-schnell", "$0.01", "about 8 s", false, false, true, false),
        )

    override fun pickReference(slot: ReferenceSlot) {
        pickedSlot = slot
    }

    override suspend fun removeReference(slot: ReferenceSlot, alsoDeletePreviews: Boolean): Long? {
        references.update { l ->
            l.map {
                    if (it.slot == slot)
                        it.copy(present = false, dateLabel = null, qualityLabel = null)
                    else it
                }
                .toImmutableList()
        }
        return slot.ordinal.toLong()
    }

    override suspend fun undoRemoveReference(token: Long) {
        val slot = ReferenceSlot.entries[token.toInt()]
        references.update { l ->
            l.map {
                    if (it.slot == slot)
                        it.copy(
                            present = true,
                            dateLabel = "12 Mar 2026",
                            qualityLabel = "Restored",
                        )
                    else it
                }
                .toImmutableList()
        }
    }

    override fun openUrl(url: String) {
        opened += url
    }

    companion object {
        val SampleOpenRouter =
            ProviderRow(
                id = "openrouter",
                name = "OpenRouter",
                format = ApiFormat.OpenRouter,
                address = "https://openrouter.ai/api/v1",
                encrypted = true,
                lan = false,
                model = "gemini-3.1-flash-image",
                enabled = true,
                capCents = null,
                status = ProviderStatus.Ready,
                statusText = "gemini-3.1-flash-image · Ready · $2.31 left",
                checkedLabel = "Last checked today 09:12",
                keyProblem = null,
            )

        val SampleReferences =
            listOf(
                ReferenceSlotRow(ReferenceSlot.FullBody, true, "12 Mar 2026", "Head to toe"),
                ReferenceSlotRow(ReferenceSlot.Face, true, "12 Mar 2026", "Face close-up"),
                ReferenceSlotRow(ReferenceSlot.SecondAngle, false, null, null),
            )

        val PassingReport =
            ConnectionReport(
                persistentListOf(
                    StepResult(CheckStatus.Pass, "Reached openrouter.ai"),
                    StepResult(CheckStatus.Pass, "Key accepted"),
                    StepResult(CheckStatus.Pass, "$2.31 remaining"),
                    StepResult(
                        CheckStatus.Pass,
                        "Ready for outfit previews",
                        "Makes images · Edits images · Several images",
                    ),
                )
            )
    }
}

package app.luma.feature.settings

import androidx.compose.runtime.Immutable
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.WaitReason
import app.luma.core.preferences.SecretStore
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.feature.settings.about.AboutEnvironment
import app.luma.feature.settings.about.FakeAboutEnvironment
import app.luma.feature.settings.ai.AiEnvironment
import app.luma.feature.settings.ai.FakeAiEnvironment
import app.luma.feature.settings.library.FakeLibraryEnvironment
import app.luma.feature.settings.library.LibraryEnvironment
import app.luma.feature.settings.privacy.FakePrivacyEnvironment
import app.luma.feature.settings.privacy.PrivacyEnvironment
import app.luma.feature.settings.wardrobe.FakeWardrobeEnvironment
import app.luma.feature.settings.wardrobe.WardrobeEnvironment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything Settings reads or does besides the stored values: app state and commands owned by
 * other modules (indexing, library, generation, storage). Each domain is a small port with narrow
 * flows; the AI/readiness, facts, storage, About and wardrobe ports are bound to the real app in
 * production, while the library commands still default to fakes (see `WIRING.md`).
 */
class SettingsEnvironment(
    val store: SettingsStore,
    val secrets: SecretStore,
    val facts: SettingsFacts = FakeSettingsFacts(),
    val library: LibraryEnvironment = FakeLibraryEnvironment(),
    val ai: AiEnvironment = FakeAiEnvironment(),
    val wardrobe: WardrobeEnvironment = FakeWardrobeEnvironment(),
    val privacy: PrivacyEnvironment = FakePrivacyEnvironment(),
    val about: AboutEnvironment = FakeAboutEnvironment(),
    /**
     * Consent writes that must also reach the download/indexing owner. Defaults to a direct store
     * write so previews and logic tests stay self-contained; `:app` binds the coordinator.
     */
    val searchConsent: SearchConsentPort = StoreSearchConsent(store),
)

/**
 * Builds the environment for one Settings session. The feature owns the contract so it never
 * depends on `:app`; the app module contributes the production implementation with Metro.
 */
interface SettingsEnvironmentFactory {
    fun create(scope: CoroutineScope): SettingsEnvironment
}

/**
 * Photo-understanding and model-download consent. The real implementation persists the choice and
 * awaits the durable WorkManager acknowledgement; it may throw when the queue cannot be committed.
 */
interface SearchConsentPort {
    suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean)
}

/** Default port for fakes/previews: persists the two preference keys without a coordinator. */
class StoreSearchConsent(private val store: SettingsStore) : SearchConsentPort {
    override suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean) {
        store.set(SettingKeys.AiModelDownloads, if (allowMobileData) "any" else "wifi")
        store.set(SettingKeys.AiUnderstandEnabled, enabled)
    }
}

/** Indexing progress, in whole photos (coarse steps; the root samples it at 4 Hz). */
@Immutable
data class IndexingFacts(
    /** Photos with a Visual (search) embedding on this phone. */
    val done: Int,
    /** Photos that need a Visual embedding. */
    val total: Int,
    /** Photos understood today; null when the source does not report a daily count. */
    val today: Int?,
    val firstPassDone: Boolean,
    val waitingForCharger: Boolean,
    /** Current charge, or null when the runtime link is disconnected (never a stand-in 100). */
    val batteryPercent: Int?,
    /** Charger state, or null when unknown. */
    val charging: Boolean?,
    /** Rough remaining minutes from the indexer, or null when there is no honest estimate. */
    val minutesLeft: Int?,
    /** True once the search pack is verified on disk. Verified is still cold until loaded. */
    val searchModelOnDisk: Boolean = true,
    /** Coarse runtime phase, so copy can distinguish paused, waiting and running. */
    val phase: IndexingPhase = IndexingPhase.Idle,
    /** The runtime's real wait reason while [phase] is Waiting; null otherwise. */
    val waitReason: WaitReason? = null,
) {
    val left: Int
        get() = (total - done).coerceAtLeast(0)

    /** True only when there is real Visual coverage to call complete. */
    val hasCoverage: Boolean
        get() = done > 0 && total > 0
}

/**
 * Maps the shared [IndexingStatus] plus device facts to [IndexingFacts]. Pure; the app adapter
 * calls it from a `combine` on Default.
 *
 * Visual coverage comes from [IndexingStatus.spaces], never the aggregate
 * [IndexingStatus.searchable] (that is the visual searchable count; Faces, Text and Objects have
 * their own). "Waiting for a charger" needs an actual charger wait, or a known-unplugged phone
 * before its first full index (D22); an unknown charger state is never reported as waiting.
 */
fun IndexingStatus.toFacts(
    batteryPercent: Int?,
    charging: Boolean?,
    firstPassDone: Boolean,
    today: Int? = null,
    searchModelOnDisk: Boolean = true,
    /**
     * The canonical Visual count when the caller has it (the same `SearchCoverage` the Search page
     * shows). Runtime ledger progress is a different fact from committed searchable vectors, so
     * passing it here keeps Settings and Search on one number. Null falls back to [spaces].
     */
    visualDone: Int? = null,
    visualTotal: Int? = null,
): IndexingFacts {
    val visual = spaces.firstOrNull { it.space == IndexSpace.Visual }
    return IndexingFacts(
        done = visualDone ?: visual?.done ?: 0,
        total = visualTotal ?: visual?.total ?: 0,
        today = today,
        firstPassDone = firstPassDone || phase == IndexingPhase.Complete,
        waitingForCharger =
            phase == IndexingPhase.Waiting &&
                (waitingFor == WaitReason.Charger || (!firstPassDone && charging == false)),
        batteryPercent = batteryPercent,
        charging = charging,
        minutesLeft = etaMinutes,
        searchModelOnDisk = searchModelOnDisk,
        phase = phase,
        waitReason = waitingFor,
    )
}

/**
 * What the Library and Editing pages can honestly say today. Every field is nullable: null means
 * the app has no real source for it yet, and the copy must say so instead of inventing a number.
 */
@Immutable
data class LibraryFacts(
    /** Photos visible in Gallery (accessible and not hidden). */
    val photosVisible: Int? = null,
    /** The device's media grant; null when the catalog has not reported yet. */
    val access: MediaAccessLevel? = null,
    val trashItems: Int? = null,
    /** Trash size when every item's size is known; null when any size is unavailable. */
    val trashBytes: Long? = null,
    val peopleCount: Int? = null,
    val internalFreeBytes: Long? = null,
    val internalTotalBytes: Long? = null,
    /** An attached removable volume (SD card, USB). Null when the check did not run. */
    val sdCardAvailable: Boolean? = null,
    /** Attached MediaStore volumes plus connected SAF folders. */
    val sourceCount: Int? = null,
)

/** App-state facts used by the root and by dynamic subtitles. */
interface SettingsFacts {
    val indexing: StateFlow<IndexingFacts>
    val library: StateFlow<LibraryFacts>

    /** Cents spent on previews this month, or null when no local ledger is wired yet. */
    val spentCents: StateFlow<Int?>

    /** Name of the first enabled provider in order, or null if none. */
    val firstProvider: StateFlow<String?>
    val diagnosticsBytes: StateFlow<Long?>
    val collectorHost: StateFlow<String?>
    val versionName: String

    /** "1 Nov": when this month's spending resets. */
    val spendResetLabel: String
        get() = "1 Nov"

    /** "2 Sep": when diagnostics recording started, or empty. */
    val diagnosticsSinceLabel: String
        get() = ""

    /**
     * Re-measures device facts a screen shows (free space on the library's volume, attached
     * volumes). Main-safe; called on resume, because a number measured once is stale, not truth.
     */
    suspend fun refreshDeviceFacts() {}
}

/** Demo facts for previews and tests only. Production never delegates to this class. */
class FakeSettingsFacts(
    indexing: IndexingFacts =
        IndexingFacts(
            done = 48_210,
            total = 48_522,
            today = 312,
            firstPassDone = true,
            waitingForCharger = false,
            batteryPercent = 78,
            charging = false,
            minutesLeft = 6,
            searchModelOnDisk = true,
        )
) : SettingsFacts {
    override val indexing = MutableStateFlow(indexing)
    override val library =
        MutableStateFlow(
            LibraryFacts(
                sourceCount = 3,
                sdCardAvailable = false,
                photosVisible = 1_204,
                access = MediaAccessLevel.Partial,
                trashItems = 38,
                trashBytes = 1_200_000_000L,
                peopleCount = 0,
                internalFreeBytes = 142_000_000_000L,
                internalTotalBytes = 256_000_000_000L,
            )
        )
    override val spentCents = MutableStateFlow<Int?>(84)
    override val firstProvider = MutableStateFlow<String?>("OpenRouter")
    override val diagnosticsBytes = MutableStateFlow<Long?>(2_100_000L)
    override val collectorHost = MutableStateFlow<String?>(null)
    override val versionName: String = "0.1.0"
}

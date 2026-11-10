package app.luma.feature.settings

import androidx.compose.runtime.Immutable
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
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
 * flows; the AI/readiness ports are bound to the real app in production, the remaining domains
 * still default to fakes until their adapters land (see `WIRING.md`).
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
) {
    val left: Int
        get() = (total - done).coerceAtLeast(0)

    /** True only when there is real Visual coverage to call complete. */
    val hasCoverage: Boolean
        get() = done > 0 && total > 0
}

/**
 * Maps the shared [IndexingStatus] plus device facts to [IndexingFacts]. Pure; the app adapter calls
 * it from a `combine` on Default.
 *
 * Visual coverage comes from [IndexingStatus.spaces], never the aggregate [IndexingStatus.understood]
 * (that also counts Faces, Text and Provenance). "Waiting for a charger" needs an actual charger
 * wait, or a known-unplugged phone before its first full pass (D22); an unknown charger state is
 * never reported as waiting.
 */
fun IndexingStatus.toFacts(
    batteryPercent: Int?,
    charging: Boolean?,
    firstPassDone: Boolean,
    today: Int? = null,
    searchModelOnDisk: Boolean = true,
): IndexingFacts {
    val visual = spaces.firstOrNull { it.space == IndexSpace.Visual }
    return IndexingFacts(
        done = visual?.done ?: 0,
        total = visual?.total ?: 0,
        today = today,
        firstPassDone = firstPassDone || phase == IndexingPhase.Complete,
        waitingForCharger =
            phase == IndexingPhase.Waiting &&
                (waitingFor == WaitReason.Charger || (!firstPassDone && charging == false)),
        batteryPercent = batteryPercent,
        charging = charging,
        minutesLeft = etaMinutes,
        searchModelOnDisk = searchModelOnDisk,
    )
}

@Immutable
data class LibraryFacts(
    val sourceCount: Int,
    val sdCardAvailable: Boolean,
    val photosVisible: Int,
    val limitedAccess: Boolean,
    val trashItems: Int,
    val trashBytes: Long,
    val peopleCount: Int,
    val internalFreeBytes: Long = 0,
    val internalTotalBytes: Long = 0,
    val internalPhotos: Int = 0,
    val sdPhotos: Int = 0,
)

/** App-state facts used by the root and by dynamic subtitles. */
interface SettingsFacts {
    val indexing: StateFlow<IndexingFacts>
    val library: StateFlow<LibraryFacts>

    /** Cents spent on previews this month, counted on this phone. */
    val spentCents: StateFlow<Int>

    /** Name of the first online provider in order, or null if none. */
    val firstProvider: StateFlow<String?>
    val diagnosticsBytes: StateFlow<Long>
    val collectorHost: StateFlow<String?>
    val versionName: String

    /** "1 Nov": when this month's spending resets. */
    val spendResetLabel: String
        get() = "1 Nov"

    /** "2 Sep": when diagnostics recording started, or empty. */
    val diagnosticsSinceLabel: String
        get() = ""
}

/** Demo/pending facts: used by previews and as the non-AI delegate in production for now. */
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
                limitedAccess = true,
                trashItems = 38,
                trashBytes = 1_200_000_000L,
                peopleCount = 0,
                internalFreeBytes = 142_000_000_000L,
                internalTotalBytes = 256_000_000_000L,
                internalPhotos = 47_102,
                sdPhotos = 1_420,
            )
        )
    override val spentCents = MutableStateFlow(84)
    override val firstProvider = MutableStateFlow<String?>("OpenRouter")
    override val diagnosticsBytes = MutableStateFlow(2_100_000L)
    override val collectorHost = MutableStateFlow<String?>(null)
    override val versionName: String = "0.1.0"
}

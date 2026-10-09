package app.luma.feature.settings

import androidx.compose.runtime.Immutable
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.WaitReason
import app.luma.core.preferences.SecretStore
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything Settings reads or does besides the stored values: app state and commands owned by
 * other modules (indexing, library, generation, storage). Each domain is a small port with narrow
 * flows; the defaults are fakes until `:app` wires the real adapters (see `WIRING.md`).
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
)

/** Indexing progress, in whole photos (coarse steps; the root samples it at 4 Hz). */
@Immutable
data class IndexingFacts(
    val done: Int,
    val total: Int,
    /** Photos understood so far today (status sentence "312 more today"). */
    val today: Int,
    val firstPassDone: Boolean,
    val waitingForCharger: Boolean,
    val batteryPercent: Int,
    val charging: Boolean,
    val minutesLeft: Int,
) {
    val left: Int
        get() = (total - done).coerceAtLeast(0)
}

/**
 * Maps the shared [IndexingStatus] plus device facts to [IndexingFacts]. Pure; the real
 * [SettingsFacts] calls it from a `combine` on Default.
 *
 * "Waiting for a charger" is true for a charger wait, and for any wait before the first full pass
 * has finished while unplugged (D22: the first full index waits for a charger).
 */
fun IndexingStatus.toFacts(
    batteryPercent: Int,
    charging: Boolean,
    firstPassDone: Boolean,
    today: Int,
): IndexingFacts =
    IndexingFacts(
        done = understood,
        total = total,
        today = today,
        firstPassDone = firstPassDone || phase == IndexingPhase.Complete,
        waitingForCharger =
            phase == IndexingPhase.Waiting &&
                (waitingFor == WaitReason.Charger || (!firstPassDone && !charging)),
        batteryPercent = batteryPercent,
        charging = charging,
        minutesLeft = etaMinutes ?: 0,
    )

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

/** Demo facts matching the prototype's mock state. */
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
                peopleCount = 14,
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

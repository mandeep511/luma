package app.luma.feature.settings

import androidx.compose.runtime.Immutable
import app.luma.core.preferences.SecretStore
import app.luma.core.preferences.SettingsStore
import app.luma.feature.settings.ai.AiEnvironment
import app.luma.feature.settings.privacy.PrivacyEnvironment
import app.luma.feature.settings.wardrobe.WardrobeEnvironment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything Settings reads besides the stored values: app state owned by other modules (indexing,
 * library, spend). Each domain is a set of narrow flows behind an interface; the defaults are fakes
 * until `:app` wires the real implementations (see the wiring note in the module's report).
 */
class SettingsEnvironment(
    val store: SettingsStore,
    val secrets: SecretStore,
    val facts: SettingsFacts = FakeSettingsFacts(),
    val ai: AiEnvironment = AiEnvironment(),
    val wardrobe: WardrobeEnvironment = WardrobeEnvironment(),
    val privacy: PrivacyEnvironment = PrivacyEnvironment(),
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

@Immutable
data class LibraryFacts(
    val sourceCount: Int,
    val sdCardAvailable: Boolean,
    val photosVisible: Int,
    val limitedAccess: Boolean,
    val trashItems: Int,
    val trashBytes: Long,
    val peopleCount: Int,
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
            )
        )
    override val spentCents = MutableStateFlow(84)
    override val firstProvider = MutableStateFlow<String?>("OpenRouter")
    override val diagnosticsBytes = MutableStateFlow(2_100_000L)
    override val collectorHost = MutableStateFlow<String?>(null)
    override val versionName: String = "0.1.0"
}

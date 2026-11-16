package app.luma.feature.settings.privacy

import androidx.compose.runtime.Immutable
import app.luma.feature.settings.ui.CheckStatus
import app.luma.feature.settings.wardrobe.ConnectionReport
import app.luma.feature.settings.wardrobe.StepResult
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What Gallery keeps on the phone, in the order the bar and list show it (docs section 2.9). */
enum class StorageCategory {
    Thumbnails,
    Models,
    UnsavedPreviews,
    SavedPreviews,
    Index,
    Diagnostics,
}

/**
 * Measured sizes in bytes. Trash is user data, listed separately from the cache categories.
 * [unavailable] names categories this build cannot measure yet; the UI must say so rather than
 * showing a plausible zero. [trashItems]/[trashBytes] are null while their source is unknown.
 */
@Immutable
data class StorageSizes(
    val bytes: Map<StorageCategory, Long>,
    val trashItems: Int? = null,
    val trashBytes: Long? = null,
    val unavailable: Set<StorageCategory> = emptySet(),
) {
    operator fun get(c: StorageCategory): Long = bytes[c] ?: 0L

    val total: Long
        get() = bytes.filterKeys { it !in unavailable }.values.sum()
}

/**
 * What Privacy & data and Storage & cache ask of the app. Every call is main-safe; measuring and
 * clearing run on IO inside the implementation.
 */
interface PrivacyEnvironment {
    /** Null while measuring (skeletons), then the sizes. Updates after every clear. */
    val storage: StateFlow<StorageSizes?>

    /** Diagnostics bytes recorded on this phone, or null when the store cannot report it. */
    val diagnosticsBytes: StateFlow<Long?>

    /**
     * Recent searches kept on the phone, or null until the catalog reports (never a stand-in 0).
     */
    val recentSearchCount: StateFlow<Int?>

    /** Starts measuring (first open of Storage & cache); idempotent while one is running. */
    suspend fun measure()

    /** Clears a cache category; returns the bytes freed. Never touches photos. */
    suspend fun clear(category: StorageCategory): Long

    suspend fun rebuildIndex()

    /** Permanently empties the trash; false if Android refused or the user declined consent. */
    suspend fun emptyTrash(): Boolean

    suspend fun deleteDiagnostics()

    suspend fun clearRecentSearches()

    /** Opens the share/save sheet for the `.lumatel` file. */
    fun exportDiagnostics()

    /** Reach, send an empty batch, ready. Nothing is exported before a pass (telemetry 9). */
    suspend fun testCollector(): ConnectionReport

    suspend fun resetInstallId()

    /** Stops sending and forgets the collector. */
    suspend fun removeCollector()
}

class FakePrivacyEnvironment(
    sizes: StorageSizes =
        StorageSizes(
            mapOf(
                StorageCategory.Thumbnails to 1_300_000_000L,
                StorageCategory.Models to 431_000_000L,
                StorageCategory.UnsavedPreviews to 96_000_000L,
                StorageCategory.SavedPreviews to 22_000_000L,
                StorageCategory.Index to 21_000_000L,
                StorageCategory.Diagnostics to 2_100_000L,
            ),
            trashItems = 38,
            trashBytes = 1_200_000_000L,
        ),
    measuring: Boolean = false,
    var nextReport: ConnectionReport =
        ConnectionReport(
            persistentListOf(
                StepResult(CheckStatus.Pass, "Reached otel.home.arpa"),
                StepResult(CheckStatus.Pass, "Sent an empty batch"),
                StepResult(
                    CheckStatus.Pass,
                    "Ready",
                    "The first batch sends on Wi-Fi within 6 hours.",
                ),
            )
        ),
) : PrivacyEnvironment {
    private val full = sizes
    override val storage = MutableStateFlow<StorageSizes?>(if (measuring) null else sizes)
    override val diagnosticsBytes = MutableStateFlow<Long?>(sizes[StorageCategory.Diagnostics])
    override val recentSearchCount = MutableStateFlow<Int?>(12)
    val log = mutableListOf<String>()

    override suspend fun measure() {
        if (storage.value == null) {
            delay(50)
            storage.value = full
        }
    }

    override suspend fun clear(category: StorageCategory): Long {
        val s = storage.value ?: return 0L
        val freed = s[category]
        storage.value = s.copy(bytes = s.bytes + (category to 0L))
        log += "clear:$category"
        return freed
    }

    override suspend fun rebuildIndex() {
        log += "rebuild"
    }

    override suspend fun emptyTrash(): Boolean {
        storage.value = storage.value?.copy(trashItems = 0, trashBytes = 0)
        log += "emptyTrash"
        return true
    }

    override suspend fun deleteDiagnostics() {
        diagnosticsBytes.value = 0L
        storage.value =
            storage.value?.let { s ->
                s.copy(bytes = s.bytes + (StorageCategory.Diagnostics to 0L))
            }
        log += "deleteDiagnostics"
    }

    override suspend fun clearRecentSearches() {
        recentSearchCount.value = 0
        log += "clearSearches"
    }

    override fun exportDiagnostics() {
        log += "export"
    }

    override suspend fun testCollector(): ConnectionReport = nextReport

    override suspend fun resetInstallId() {
        log += "resetId"
    }

    override suspend fun removeCollector() {
        log += "removeCollector"
    }
}

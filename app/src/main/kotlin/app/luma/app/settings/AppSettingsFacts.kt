package app.luma.app.settings

import android.content.Context
import app.luma.core.data.LibrarySync
import app.luma.core.data.MediaRepository
import app.luma.core.data.TimelineRepository
import app.luma.core.data.api.DeviceStorage
import app.luma.core.data.api.DeviceStorageSource
import app.luma.core.data.api.GenerationService
import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.data.api.PeopleRepository
import app.luma.core.data.api.SearchRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.media.MediaPermissions
import app.luma.core.media.mediastore.MediaStoreVolumes
import app.luma.core.media.mediastore.MediaVolume
import app.luma.core.ml.api.Ml
import app.luma.core.ml.api.RuntimeState
import app.luma.core.model.IndexingStatus
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.MediaSort
import app.luma.core.model.SearchCoverage
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.feature.settings.IndexingFacts
import app.luma.feature.settings.LibraryFacts
import app.luma.feature.settings.SettingsFacts
import app.luma.feature.settings.toFacts
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The narrow set of app facts Settings reads. Keeping this an interface lets the facts mapping be
 * unit-tested without standing up Room, MediaStore, WorkManager or the ML process.
 */
internal interface SettingsFactsSource {
    val indexingStatus: StateFlow<IndexingStatus>
    val coverage: Flow<SearchCoverage>
    val modelVerified: StateFlow<Boolean>
    val runtime: StateFlow<RuntimeState>
    val access: Flow<MediaAccessLevel?>
    val visiblePhotos: Flow<Int?>
    val trashItems: Flow<Int?>
    val trashBytes: Flow<Long?>
    val peopleCount: Flow<Int?>
    val attachedVolumes: Flow<List<MediaVolume>?>
    val deviceStorage: Flow<DeviceStorage?>
    val connectedFolders: Flow<Int>
    val firstProvider: Flow<String?>
    val diagnosticsBytes: StateFlow<Long?>

    /**
     * Re-measures the device facts a screen shows: free space on the library's volume and the
     * attached volumes. Called on resume; a stale number is worse than none.
     */
    suspend fun refreshDeviceFacts() = Unit
}

/**
 * Production sources. Visual coverage comes from the same `SearchRepository.observeCoverage()` the
 * Search page reads, so Settings and Search show one canonical number; runtime ledger progress is
 * only used for the phase, wait reason and ETA. Library counts are the real catalog/trash/people
 * repositories, storage is the shared device measurement every surface reads, and the model flag is
 * verified `.ok` evidence. Nothing here invents a value: an unavailable source emits null and the
 * copy says so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RepositoriesSettingsFactsSource(
    indexing: IndexingStatusSource,
    search: SearchRepository,
    modelVerified: StateFlow<Boolean>,
    ml: Ml,
    librarySync: LibrarySync,
    timeline: TimelineRepository,
    trash: TrashRepository,
    media: MediaRepository,
    people: PeopleRepository,
    generation: GenerationService,
    settings: SettingsStore,
    private val volumes: MediaStoreVolumes,
    permissions: MediaPermissions,
    private val storage: DeviceStorageSource,
    scope: CoroutineScope,
    override val diagnosticsBytes: StateFlow<Long?>,
) : SettingsFactsSource {
    override val indexingStatus: StateFlow<IndexingStatus> = indexing.status
    override val coverage: Flow<SearchCoverage> = search.observeCoverage()
    override val modelVerified: StateFlow<Boolean> = modelVerified
    override val runtime: StateFlow<RuntimeState> = ml.state

    /** Re-read on each library status change: grants can change outside the app. */
    override val access: Flow<MediaAccessLevel?> =
        librarySync.status.map { permissions.level() }.distinctUntilChanged()

    override val visiblePhotos: Flow<Int?> =
        librarySync.version
            .mapLatest { timeline.layout(MediaSort.Taken).mediaCount }
            .map<Int, Int?> { it }
            .catch { emit(null) }
            .conflate()
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override val trashItems: Flow<Int?> = trash.observeCount()

    /**
     * Trash bytes are the sum of the catalog's known item sizes. A zero or missing size means the
     * catalog cannot prove the total, so the whole value is null instead of under-reporting.
     */
    override val trashBytes: Flow<Long?> =
        trash
            .observeTrash()
            .map { items ->
                if (items.isEmpty()) 0L
                else {
                    val sizes = items.map { media.item(it.mediaId)?.sizeBytes ?: 0L }
                    if (sizes.all { it > 0L }) sizes.sum() else null
                }
            }
            .catch { emit(null) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    override val peopleCount: Flow<Int?> =
        people.observePeople().map { it.size }.map<Int, Int?> { it }.catch { emit(null) }

    /** Attached volumes are re-measured with [refreshDeviceFacts], never read once and kept. */
    override val attachedVolumes = MutableStateFlow<List<MediaVolume>?>(null)

    /** The one storage fact every surface reads; Settings never measures a second copy. */
    override val deviceStorage: Flow<DeviceStorage?> = storage.storage

    override val connectedFolders: Flow<Int> =
        settings.observe(SettingKeys.LibraryConnectedFolders).map { it.size }

    override val firstProvider: Flow<String?> =
        generation
            .observeProviders()
            .map { providers ->
                providers.sortedBy { it.order }.firstOrNull { it.enabled }?.displayName
            }
            .catch { emit(null) }
            .distinctUntilChanged()

    init {
        scope.launch { refreshDeviceFacts() }
    }

    override suspend fun refreshDeviceFacts() {
        withContext(Dispatchers.IO) {
            attachedVolumes.value = runCatching { volumes.attached() }.getOrNull()
        }
        storage.refresh()
    }
}

/**
 * Real Settings facts. Readiness and library evidence are production repositories; fields with no
 * local source (preview spend, collector test evidence) stay null so the UI can say "not available
 * yet" instead of showing demo data. [versionName] is the installed package's real version.
 */
internal class AppSettingsFacts(
    private val source: SettingsFactsSource,
    override val versionName: String,
    scope: CoroutineScope,
) : SettingsFacts {
    override val indexing: StateFlow<IndexingFacts> =
        combine(source.indexingStatus, source.coverage, source.modelVerified, source.runtime) {
                status,
                coverage,
                verified,
                runtime ->
                status.toFacts(
                    batteryPercent = if (runtime.connected) runtime.batteryPercent else null,
                    charging = if (runtime.connected) runtime.charging else null,
                    firstPassDone = runtime.connected && runtime.firstIndexDone,
                    today = null,
                    searchModelOnDisk = verified,
                    visualDone = coverage.visualIndexed,
                    visualTotal = coverage.total,
                )
            }
            .stateIn(scope, SharingStarted.Eagerly, initialIndexing())

    private data class Catalog(
        val access: MediaAccessLevel?,
        val photos: Int?,
        val trashItems: Int?,
        val trashBytes: Long?,
        val people: Int?,
    )

    private data class Device(
        val volumes: List<MediaVolume>?,
        val storage: DeviceStorage?,
        val folders: Int,
    )

    private val catalog: Flow<Catalog> =
        combine(
            source.access,
            source.visiblePhotos,
            source.trashItems,
            source.trashBytes,
            source.peopleCount,
        ) { access, photos, trashItems, trashBytes, people ->
            Catalog(access, photos, trashItems, trashBytes, people)
        }

    private val device: Flow<Device> =
        combine(source.attachedVolumes, source.deviceStorage, source.connectedFolders) {
            volumes,
            storage,
            folders ->
            Device(volumes, storage, folders)
        }

    override val library: StateFlow<LibraryFacts> =
        combine(catalog, device) { c, d ->
                LibraryFacts(
                    // With no grant the catalog may still hold old rows; do not present them as
                    // current photos.
                    photosVisible = if (c.access == MediaAccessLevel.None) null else c.photos,
                    access = c.access,
                    trashItems = c.trashItems,
                    trashBytes = c.trashBytes,
                    peopleCount = c.people,
                    internalFreeBytes = d.storage?.freeBytes,
                    internalTotalBytes = d.storage?.totalBytes,
                    sdCardAvailable = d.volumes?.any { it.removable },
                    sourceCount = d.volumes?.let { it.size + d.folders },
                )
            }
            .stateIn(scope, SharingStarted.Eagerly, LibraryFacts())

    /** No local spend ledger is wired into Settings yet; never invent a monthly amount. */
    override val spentCents: StateFlow<Int?> = MutableStateFlow<Int?>(null)

    override val firstProvider: StateFlow<String?> =
        source.firstProvider.stateIn(scope, SharingStarted.Eagerly, null)

    override val diagnosticsBytes: StateFlow<Long?> = source.diagnosticsBytes

    /** Free space and attached volumes change while Settings is open; re-measure on resume. */
    override suspend fun refreshDeviceFacts() = source.refreshDeviceFacts()

    /** Collector delivery is not wired, so there is no real "last tested" host yet. */
    override val collectorHost: StateFlow<String?> = MutableStateFlow<String?>(null)

    override val spendResetLabel: String =
        YearMonth.now()
            .plusMonths(1)
            .atDay(1)
            .format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))

    private fun initialIndexing(): IndexingFacts {
        val runtime = source.runtime.value
        return source.indexingStatus.value.toFacts(
            batteryPercent = if (runtime.connected) runtime.batteryPercent else null,
            charging = if (runtime.connected) runtime.charging else null,
            firstPassDone = runtime.connected && runtime.firstIndexDone,
            today = null,
            searchModelOnDisk = source.modelVerified.value,
            // The coverage stream has not emitted yet: say "nothing reported" rather than fall
            // back to the ledger's per-run count, which would disagree with Search for one frame.
            visualDone = 0,
            visualTotal = 0,
        )
    }
}

/** The installed package's version, with a build-time fallback for previews and tests. */
internal fun installedVersionName(context: Context): String =
    runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }
        .getOrNull()
        ?.takeIf { it.isNotBlank() } ?: app.luma.app.BuildConfig.VERSION_NAME

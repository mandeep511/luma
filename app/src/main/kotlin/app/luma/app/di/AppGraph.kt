package app.luma.app.di

import android.content.Context
import app.luma.app.navigation.CatalogPhotoPickerBroker
import app.luma.core.data.LibrarySync
import app.luma.core.data.generation.GenerationWorkerFactory
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.telemetry.MetricGroup
import app.luma.feature.wardrobe.ui.RepositoryWardrobeImages
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelGraph

/**
 * Root graph. Modules contribute bindings with `@ContributesTo` / `@ContributesBinding` /
 * `@ContributesIntoMap(AppScope::class)`; Metro merges them at compile time, so a missing binding
 * fails the build instead of crashing at runtime.
 */
@DependencyGraph(AppScope::class)
interface AppGraph : ViewModelGraph {
    val settingsStore: app.luma.core.preferences.SettingsStore
    val indexingControl: app.luma.core.data.api.IndexingControl
    val indexingStatus: app.luma.core.data.api.IndexingStatusSource
    val mlResultsBridge: app.luma.core.data.ml.MlResultsBridge
    val peopleRepository: app.luma.core.data.api.PeopleRepository

    /** Debug-only threshold calibration (user-confirmed labels, no image export). */
    val faceCalibration: app.luma.core.data.people.FaceCalibrationSource

    val thisIsMeSync: app.luma.app.settings.ThisIsMeSync
    val photoPicker: CatalogPhotoPickerBroker
    val mlGateway: app.luma.core.data.ml.MlGateway

    /**
     * Search internals, exposed on the root graph so the debug-only `SEARCH_PROBE` receiver can
     * dump the real query vector and the full ranked list without duplicating the scoring path.
     * Release builds never call these accessors; the bindings themselves are the production ones.
     */
    val searchEngine: app.luma.core.data.search.SearchEngine
    val searchIndex: app.luma.core.data.search.FlatVectorIndex

    /**
     * The one repository the Search surface collects. Exposed for the debug-only image-search probe
     * so it can replay the exact delivered phases (coarse, final, unavailable) headlessly.
     */
    val searchRepository: app.luma.core.data.api.SearchRepository

    val wardrobeImages: RepositoryWardrobeImages

    val generationWorkerFactory: GenerationWorkerFactory

    @Multibinds(allowEmpty = true) val metricGroups: Set<MetricGroup>

    val librarySync: LibrarySync

    /** Timeline reader for the automation `library` command (list ids to open in the viewer). */
    val timelineRepository: app.luma.core.data.TimelineRepository

    val memoriesRepository: app.luma.core.data.api.MemoriesRepository

    val thumbnailPipeline: ThumbnailPipeline

    /**
     * Locked recovery runs once at process start, before any surface can show a half-moved photo.
     */
    val vaultRepository: app.luma.core.data.api.VaultRepository

    /** The in-memory door state, read by the host to close a Locked viewer after backgrounding. */
    val vaultSession: app.luma.core.data.api.VaultSession

    /** The first-use setup's durable state: explained once, then the chosen unlock method. */
    val vaultSetupStore: app.luma.core.vault.VaultSetupStore

    /**
     * The viewer's pixel lane, so the app host can warm the tapped photo's preview before the
     * viewer entry exists (the open flight) without a feature-to-feature dependency.
     */
    val viewerImages: app.luma.feature.viewer.image.ViewerImageLoader

    @DependencyGraph.Factory
    fun interface Factory {
        /** [context] is the Application context. */
        fun create(@Provides context: Context): AppGraph
    }
}

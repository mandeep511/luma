package app.luma.app.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.luma.app.ai.SearchSetupCoordinator
import app.luma.core.data.LibrarySync
import app.luma.core.data.MediaRepository
import app.luma.core.data.TimelineRepository
import app.luma.core.data.api.DeviceStorageSource
import app.luma.core.data.api.GenerationService
import app.luma.core.data.api.IndexingControl
import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.data.api.PeopleRepository
import app.luma.core.data.api.ReferencePhotoStore
import app.luma.core.data.api.SearchRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.media.MediaPermissions
import app.luma.core.media.mediastore.MediaStoreVolumes
import app.luma.core.ml.client.MlClient
import app.luma.core.ml.client.MlConnection
import app.luma.core.ml.client.MlProcessMode
import app.luma.core.ml.service.MlHost
import app.luma.core.preferences.SecretStore
import app.luma.core.preferences.SettingsStore
import app.luma.core.telemetry.DiagnosticsHost
import app.luma.feature.settings.SettingsEnvironment
import app.luma.feature.settings.SettingsEnvironmentFactory
import app.luma.feature.settings.wardrobe.ActivityRow
import app.luma.feature.settings.wardrobe.GenerationServiceWardrobe
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Production Settings environment: real readiness facts, library counts, storage measurement, model
 * evidence, People, About, providers/references and AI actions. The reference picker is a Wardrobe
 * route, so Settings can show and remove stored references but not start an Add yet.
 *
 * `SettingsViewModel` receives this through [SettingsEnvironmentFactory]; the feature never depends
 * on `:app`. The monitor reads disk, WorkManager and the ML runtime; it hashes only for an explicit
 * Check action and never warms or auto-downloads a model.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AppSettingsEnvironmentFactory(
    context: Context,
    private val settings: SettingsStore,
    private val secrets: SecretStore,
    private val indexing: IndexingStatusSource,
    private val control: IndexingControl,
    private val people: PeopleRepository,
    private val references: ReferencePhotoStore,
    private val ml: MlConnection,
    private val coordinator: SearchSetupCoordinator,
    private val search: SearchRepository,
    private val timeline: TimelineRepository,
    private val trash: TrashRepository,
    private val media: MediaRepository,
    private val librarySync: LibrarySync,
    private val volumes: MediaStoreVolumes,
    private val permissions: MediaPermissions,
    private val storage: DeviceStorageSource,
    private val generation: GenerationService,
    private val diagnostics: DiagnosticsHost,
) : SettingsEnvironmentFactory {
    private val appContext = context.applicationContext

    override fun create(scope: CoroutineScope): SettingsEnvironment {
        val models =
            ModelPackMonitor(
                appContext,
                ml,
                scope,
                refreshRuntime = {
                    val client = ml as? MlClient
                    if (client != null) client.refreshModels()
                    else if (MlProcessMode.inProcess(appContext)) {
                        // Single-process debug fallback: refresh the host directly. The normal
                        // AIDL client path above is the production behaviour.
                        MlHost.get(appContext).refreshModels()
                    }
                },
            )
        val privacy = AppPrivacyEnvironment(appContext, trash, media, search, diagnostics, scope)
        val wardrobe =
            GenerationServiceWardrobe(
                generation = generation,
                referenceStore = references,
                scope = scope,
                // Local generation is not shipped; a memory-size guess would claim a capability
                // the runtime cannot provide yet.
                onDeviceEligible = false,
                // The reference picker is a Wardrobe route, not a Settings page; Settings shows
                // stored references and removal truthfully but does not fake an Add action.
                canPickReference = false,
                onPickReference = {},
                onOpenUrl = { url -> openUrl(appContext, url) },
                activity = MutableStateFlow(persistentListOf<ActivityRow>()),
                previewsOnYou = MutableStateFlow(0),
            )
        val facts =
            AppSettingsFacts(
                source =
                    RepositoriesSettingsFactsSource(
                        indexing = indexing,
                        search = search,
                        modelVerified = models.verified,
                        ml = ml,
                        librarySync = librarySync,
                        timeline = timeline,
                        trash = trash,
                        media = media,
                        people = people,
                        generation = generation,
                        settings = settings,
                        volumes = volumes,
                        permissions = permissions,
                        storage = storage,
                        scope = scope,
                        diagnosticsBytes = privacy.diagnosticsBytes,
                    ),
                versionName = installedVersionName(appContext),
                scope = scope,
            )
        return SettingsEnvironment(
            store = settings,
            secrets = secrets,
            facts = facts,
            ai = AppAiEnvironment(settings, people, control, models, ml, coordinator, scope),
            wardrobe = wardrobe,
            privacy = privacy,
            about = AppAboutEnvironment(appContext),
            searchConsent = CoordinatorSearchConsent(coordinator),
        )
    }
}

/** Opens documentation or a top-up page outside the app; a missing browser is not an error. */
private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

package app.luma.app.settings

import android.content.Context
import app.luma.app.ai.SearchSetupCoordinator
import app.luma.core.data.api.IndexingControl
import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.data.api.PeopleRepository
import app.luma.core.ml.api.Ml
import app.luma.core.preferences.SecretStore
import app.luma.core.preferences.SettingsStore
import app.luma.feature.settings.SettingsEnvironment
import app.luma.feature.settings.SettingsEnvironmentFactory
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope

/**
 * Production Settings environment: real readiness facts, model evidence, People and AI actions.
 * The remaining domains (library, wardrobe, privacy, about) still come from their feature defaults
 * until those adapters are owned separately.
 *
 * `SettingsViewModel` receives this through [SettingsEnvironmentFactory]; the feature never depends
 * on `:app`. The monitor reads disk, WorkManager and the ML runtime; it never downloads, hashes,
 * loads or warms a model.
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
    private val ml: Ml,
    private val coordinator: SearchSetupCoordinator,
) : SettingsEnvironmentFactory {
    private val appContext = context.applicationContext

    override fun create(scope: CoroutineScope): SettingsEnvironment {
        val models = SearchPackMonitor(appContext, ml, scope)
        return SettingsEnvironment(
            store = settings,
            secrets = secrets,
            facts = AppSettingsFacts(indexing, models.verified, ml, scope),
            ai = AppAiEnvironment(settings, people, control, models, ml, coordinator, scope),
            searchConsent = CoordinatorSearchConsent(coordinator),
        )
    }
}

package app.luma.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.luma.app.automation.AutomationIntents
import app.luma.app.automation.AutomationRuntime
import app.luma.app.navigation.LumaNavDisplay
import app.luma.core.ml.service.IndexingForegroundService
import app.luma.core.ml.work.IndexScheduler
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.memories.MemoriesDeepLinks
import app.luma.feature.memories.MemoriesLink
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import kotlinx.coroutines.launch

/** Single activity. Edge-to-edge; predictive back is enabled in the manifest. */
class MainActivity : FragmentActivity() {
    private val notificationDestination = mutableStateOf<String?>(null)
    private val memoriesLink = mutableStateOf<MemoriesLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        DebugHooks.onActivityCreate(this)

        notificationDestination.value = intent.getStringExtra(IndexScheduler.EXTRA_DESTINATION)
        memoriesLink.value = MemoriesDeepLinks.parse(intent.dataString)
        val graph = (application as LumaApplication).graph
        AutomationRuntime.attach(this, graph)
        val automationRoute =
            AutomationIntents.route(intent).takeIf { AutomationIntents.isTrusted(this) }
        val automationMode = AutomationIntents.mode(intent)
        if (savedInstanceState == null && FixtureHooks.enabled) {
            // Benchmarks and manual testing: `adb shell am start ... --ei luma.seedSynthetic
            // 30000`.
            val count = intent.getIntExtra(FixtureHooks.EXTRA_SEED, 0)
            lifecycleScope.launch {
                // Fixtures are session-scoped. A launch that does not ask for a seed removes any
                // row a previous debug/benchmark run left behind: those rows point at a scheme only
                // the thumbnail painter understands, so keeping them turns a normal browse session
                // into phantom photos that every real decoder must reject.
                if (count > 0) graph.librarySync.seedSynthetic(count)
                else graph.librarySync.clearSynthetic()
            }
        }
        setContent {
            // Appearance → Theme was a dead setting: the app always followed the system.
            val themeMode by
                graph.settingsStore
                    .observe(SettingKeys.AppearanceTheme)
                    .collectAsStateWithLifecycle(initialValue = "system")
            val dark =
                when (themeMode) {
                    "dark" -> true
                    "light" -> false
                    else -> isSystemInDarkTheme()
                }
            CompositionLocalProvider(
                LocalMetroViewModelFactory provides graph.metroViewModelFactory
            ) {
                LumaTheme(darkTheme = dark) {
                    Box(
                        Modifier.fillMaxSize()
                            .background(LumaTheme.colors.canvas)
                            // Expose Compose test tags as Android resource ids for the whole
                            // window,
                            // including sheets and dialogs that compose outside NavDisplay. This is
                            // what makes `dock.folders`, `viewer.back` etc. visible to UiAutomator.
                            .semantics { testTagsAsResourceId = true }
                    ) {
                        LumaNavDisplay(
                            fixtures = if (FixtureHooks.enabled) graph.librarySync else null,
                            destination = notificationDestination.value,
                            onDestinationConsumed = { notificationDestination.value = null },
                            memoriesLink = memoriesLink.value,
                            onMemoriesLinkConsumed = { memoriesLink.value = null },
                        )
                    }
                }
            }
        }
        if (automationRoute != null) AutomationRuntime.submit(automationRoute, automationMode)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        notificationDestination.value = intent.getStringExtra(IndexScheduler.EXTRA_DESTINATION)
        memoriesLink.value = MemoriesDeepLinks.parse(intent.dataString)
        val route = AutomationIntents.route(intent).takeIf { AutomationIntents.isTrusted(this) }
        if (route != null) AutomationRuntime.submit(route, AutomationIntents.mode(intent))
    }

    override fun onDestroy() {
        AutomationRuntime.detach(this)
        super.onDestroy()
    }

    /**
     * Promote indexing to a foreground service while the app is still foreground. `onStop` is too
     * late on Android 12+ (the app already counts as background and the start is refused), which is
     * why the `:ml` process kept getting frozen mid-invoke. The service does no work itself; it
     * keeps the UID out of the cached-process freezer for the WorkManager window.
     */
    override fun onPause() {
        super.onPause()
        val app = application as LumaApplication
        val understanding = app.graph.settingsStore.observe(SettingKeys.AiUnderstandEnabled).value
        if (understanding && app.graph.settingsStore.observe(SettingKeys.AiKeepGoingAway).value) {
            // An interaction gate clears as this app leaves. Reserve the foreground host now,
            // while Android permits it, rather than leaving the resumed drain in a cached UID.
            // Actual power/model/consent waits and an explicit user pause retain their policy.
            val progress = app.graph.indexingStatus.status.value.progress
            if (IndexingForegroundService.shouldStart(progress)) {
                IndexingForegroundService.start(app)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val app = application as LumaApplication
        IndexingForegroundService.stop(app)
        // Returning from Camera or Files must reconcile even if permission level is unchanged.
        // Observer delivery can be missed while this process is cached; requests coalesce.
        app.graph.librarySync.refreshAccess()
        app.graph.librarySync.requestSync()
    }
}

/**
 * Synthetic-library tooling: debug builds, the benchmark build, and the non-minified release
 * variant - which exists only for baseline-profile generation
 * (`:app:generateReleaseBaselineProfile`) and is never a shipped artifact. A minified release build
 * never has this hook.
 */
internal object FixtureHooks {
    const val EXTRA_SEED = "luma.seedSynthetic"

    val enabled: Boolean
        get() =
            BuildConfig.DEBUG ||
                BuildConfig.BUILD_TYPE.startsWith("benchmark") ||
                BuildConfig.BUILD_TYPE.startsWith("nonMinifiedRelease")
}

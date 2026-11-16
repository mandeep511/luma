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
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.luma.app.navigation.LumaNavDisplay
import app.luma.core.ml.service.IndexingForegroundService
import app.luma.core.ml.work.IndexScheduler
import app.luma.core.model.IndexPhase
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
        if (savedInstanceState == null && FixtureHooks.enabled) {
            // Benchmarks and manual testing: `adb shell am start ... --ei luma.seedSynthetic
            // 30000`.
            val count = intent.getIntExtra(FixtureHooks.EXTRA_SEED, 0)
            if (count > 0) lifecycleScope.launch { graph.librarySync.seedSynthetic(count) }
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
                    Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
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
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        notificationDestination.value = intent.getStringExtra(IndexScheduler.EXTRA_DESTINATION)
        memoriesLink.value = MemoriesDeepLinks.parse(intent.dataString)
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
        if (understanding) {
            // Only hold a foreground service while work is actually moving; a wait (charger,
            // thermal, battery, the user's own pause) has nothing to keep alive, and the worker
            // promotes its own notification when it next admits a quantum. An unreported status
            // (`total == 0`) is not "idle": keep the old safe behaviour and start the keeper.
            val progress = app.graph.indexingStatus.status.value.progress
            if (progress.total == 0 || progress.phase == IndexPhase.Running) {
                IndexingForegroundService.start(app)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val app = application as LumaApplication
        IndexingForegroundService.stop(app)
    }
}

/** Synthetic-library tooling: debug builds and the benchmark build only, never release. */
internal object FixtureHooks {
    const val EXTRA_SEED = "luma.seedSynthetic"

    val enabled: Boolean
        get() = BuildConfig.DEBUG || BuildConfig.BUILD_TYPE.startsWith("benchmark")
}

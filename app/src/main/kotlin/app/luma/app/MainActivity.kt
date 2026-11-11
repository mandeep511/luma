package app.luma.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import app.luma.app.navigation.LumaNavDisplay
import app.luma.core.ml.work.IndexScheduler
import app.luma.designsystem.theme.LumaTheme
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import kotlinx.coroutines.launch

/** Single activity. Edge-to-edge; predictive back is enabled in the manifest. */
class MainActivity : ComponentActivity() {
    private val notificationDestination = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        DebugHooks.onActivityCreate(this)

        notificationDestination.value = intent.getStringExtra(IndexScheduler.EXTRA_DESTINATION)
        val graph = (application as LumaApplication).graph
        if (savedInstanceState == null && FixtureHooks.enabled) {
            // Benchmarks and manual testing: `adb shell am start ... --ei luma.seedSynthetic
            // 30000`.
            val count = intent.getIntExtra(FixtureHooks.EXTRA_SEED, 0)
            if (count > 0) lifecycleScope.launch { graph.librarySync.seedSynthetic(count) }
        }
        setContent {
            CompositionLocalProvider(
                LocalMetroViewModelFactory provides graph.metroViewModelFactory
            ) {
                LumaTheme {
                    Box(Modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
                        LumaNavDisplay(
                            fixtures = if (FixtureHooks.enabled) graph.librarySync else null,
                            destination = notificationDestination.value,
                            onDestinationConsumed = { notificationDestination.value = null },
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
    }
}

/** Synthetic-library tooling: debug builds and the benchmark build only, never release. */
internal object FixtureHooks {
    const val EXTRA_SEED = "luma.seedSynthetic"

    val enabled: Boolean
        get() = BuildConfig.DEBUG || BuildConfig.BUILD_TYPE.startsWith("benchmark")
}

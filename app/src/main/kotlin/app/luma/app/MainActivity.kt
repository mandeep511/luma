package app.luma.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import app.luma.app.navigation.LumaNavDisplay
import app.luma.designsystem.theme.LumaTheme
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory

/** Single activity. Edge-to-edge; predictive back is enabled in the manifest. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        DebugHooks.onActivityCreate(this)

        val viewModelFactory = (application as LumaApplication).graph.metroViewModelFactory
        setContent {
            CompositionLocalProvider(LocalMetroViewModelFactory provides viewModelFactory) {
                LumaTheme { LumaNavDisplay() }
            }
        }
    }
}

package app.luma.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Root, search results and a deep link, light and dark. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class RootScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun root() {
        val shots = SettingsSnapshotter(rule)
        for ((dark, suffix) in Themes) {
            val c = testController(testEnvironment(mapOf("appearance.grid_columns" to "4")))
            shots.screen("settings_root_$suffix", dark) { SettingsContent(c) {} }
        }
    }

    @Test
    fun search() {
        val shots = SettingsSnapshotter(rule)
        for ((dark, suffix) in Themes) {
            val c = testController()
            c.search.query = "battery"
            shots.screen("settings_search_battery_$suffix", dark, settleMillis = 2_000) {
                SettingsContent(c) {}
            }
        }
    }

    @Test
    fun deepLink() {
        val shots = SettingsSnapshotter(rule)
        val route = SettingsRoute(highlightKey = "gen.queue_network", from = "Outfit")
        for ((dark, suffix) in Themes) {
            val c = testController(initial = route.initialDestination(), from = route.from)
            shots.screen("settings_deeplink_queue_$suffix", dark, settleMillis = 600) {
                SettingsContent(c) {}
            }
        }
    }
}

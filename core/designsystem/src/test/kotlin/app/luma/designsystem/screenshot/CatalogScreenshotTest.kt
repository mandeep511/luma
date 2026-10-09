package app.luma.designsystem.screenshot

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.luma.designsystem.catalog.AiSamples
import app.luma.designsystem.catalog.AppBarSamples
import app.luma.designsystem.catalog.ButtonSamples
import app.luma.designsystem.catalog.CardSamples
import app.luma.designsystem.catalog.CatalogSection
import app.luma.designsystem.catalog.ChipSamples
import app.luma.designsystem.catalog.ColorRoles
import app.luma.designsystem.catalog.DateSamples
import app.luma.designsystem.catalog.DesignSystemCatalog
import app.luma.designsystem.catalog.DockSamples
import app.luma.designsystem.catalog.FieldSamples
import app.luma.designsystem.catalog.MediaTileSamples
import app.luma.designsystem.catalog.OverlaySamples
import app.luma.designsystem.catalog.ProgressSamples
import app.luma.designsystem.catalog.RowSamples
import app.luma.designsystem.catalog.SelectionControlSamples
import app.luma.designsystem.catalog.SliderSamples
import app.luma.designsystem.catalog.StateSamples
import app.luma.designsystem.catalog.TypeScale
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every DesignSystemCatalog section, light and dark, at Pixel 9 width and density. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = TALL)
class CatalogScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val sections: List<Pair<String, @Composable ColumnScope.() -> Unit>> =
        listOf(
            "01_colour_roles" to { ColorRoles() },
            "02_type" to { TypeScale() },
            "03_root_navigation" to { DockSamples() },
            "04_app_bars" to { AppBarSamples() },
            "05_buttons" to { ButtonSamples() },
            "06_chips" to { ChipSamples() },
            "07_selection_controls" to { SelectionControlSamples() },
            "08_sliders" to { SliderSamples() },
            "09_fields" to { FieldSamples() },
            "10_rows" to { RowSamples() },
            "11_cards" to { CardSamples() },
            "12_media_tiles" to { MediaTileSamples() },
            "13_dates" to { DateSamples() },
            "14_progress" to { ProgressSamples() },
            "15_ai" to { AiSamples() },
            "16_states" to { StateSamples() },
            "17_overlays" to { OverlaySamples() },
        )

    private val titles =
        listOf(
            "Colour roles and contrast",
            "Type",
            "Root navigation",
            "App bars",
            "Buttons and states",
            "Chips and local switches",
            "Selection controls",
            "Sliders",
            "Fields",
            "Rows and status",
            "Cards",
            "Media tiles",
            "Dates and scrubber",
            "Progress",
            "AI",
            "Empty, partial, error, loading",
            "Overlays and feedback",
        )

    @Test
    fun catalogSections() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            sections.forEachIndexed { i, (name, body) ->
                snap.shot("catalog/${name}_$theme", dark = dark) {
                    CatalogSection(titles[i], body)
                }
            }
        }
    }
}

/** The catalog screen as a user first sees it, light and dark (dark via its own toggle). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class CatalogScreenScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun catalogScreen() {
        rule.mainClock.autoAdvance = false
        rule.setContent { DesignSystemCatalog() }
        rule.mainClock.advanceTimeBy(1_500)
        rule.onRoot().captureRoboImage("$SNAPSHOT_DIR/catalog/00_screen_light.png")
        rule.onNodeWithText("Dark").performClick()
        rule.mainClock.advanceTimeBy(1_500)
        rule.onRoot().captureRoboImage("$SNAPSHOT_DIR/catalog/00_screen_dark.png")
    }
}

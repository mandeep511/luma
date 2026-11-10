package app.luma.feature.viewer.details

import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.core.model.MediaItem
import app.luma.feature.viewer.testing.Fixtures
import app.luma.feature.viewer.testing.PHONE
import app.luma.feature.viewer.testing.Snapshotter
import app.luma.feature.viewer.testing.Themes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Details direction A at p = 1 (and one mid-gesture frame). Record with `./gradlew
 * :feature:viewer:recordRoborazziDebug --tests "*Details*"`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ViewerDetailsScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val snap = Snapshotter(rule)

    @Composable
    private fun Layer(
        item: MediaItem,
        details: MediaDetails?,
        p: Float = 1f,
        expanded: Set<String> = emptySet(),
        scrollToKey: String? = null,
    ) {
        val travel = ViewerDetailsProgress.TRAVEL_DP * LocalDensity.current.density
        val progress = remember { ViewerDetailsProgress(travel, reducedMotion = false) }
        val state = rememberDetailsSheetState(expanded)
        val bitmap = remember { Fixtures.beach.asImageBitmap() }
        LaunchedEffect(Unit) {
            progress.snapTo(p)
            if (scrollToKey != null) {
                val i = sectionsFor(details, DetailsCopy()).indexOfFirst { it.key == scrollToKey }
                state.listState.scrollToItem(i)
            }
        }
        ViewerDetailsLayer(
            item = item,
            details = details,
            progress = progress,
            photo = { m -> Image(bitmap, null, m, contentScale = ContentScale.Crop) },
            onRequestClose = {},
            state = state,
        )
    }

    @Test
    fun hero() {
        for ((dark, name) in Themes) {
            snap.shot("details_hero_$name", dark = dark) {
                Layer(DetailsSamples.heroItem, DetailsSamples.hero)
            }
        }
    }

    @Test
    fun heroRowsWithAiExpanded() {
        snap.shot("details_hero_rows_ai_light") {
            Layer(
                DetailsSamples.heroItem,
                DetailsSamples.hero,
                expanded = setOf(Keys.AI),
                scrollToKey = Keys.PEOPLE,
            )
        }
    }

    @Test
    fun heroMidGesture() {
        snap.shot("details_hero_half_light") {
            Layer(DetailsSamples.heroItem, DetailsSamples.hero, p = 0.5f)
        }
    }

    @Test
    fun whatsapp() {
        snap.shot("details_whatsapp_light") {
            Layer(
                DetailsSamples.whatsappItem.copy(widthPx = 3072, heightPx = 4096),
                DetailsSamples.whatsapp,
            )
        }
    }

    @Test
    fun generated() {
        snap.shot("details_generated_dark", dark = true) {
            Layer(
                DetailsSamples.generatedItem.copy(widthPx = 3072, heightPx = 4096),
                DetailsSamples.generated,
            )
        }
    }
}

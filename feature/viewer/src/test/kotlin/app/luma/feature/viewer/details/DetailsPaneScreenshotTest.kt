package app.luma.feature.viewer.details

import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.feature.viewer.fake.FakeDetailsActions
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
 * The Info side pane on its own (360dp, adaptive-layouts.md "Viewer"), and the people correction
 * sheet for a named and an unnamed face (viewer-details.md section 5.6). Light and dark.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class DetailsPaneScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val snap = Snapshotter(rule)

    @Composable
    private fun photo(): @Composable (Modifier) -> Unit {
        val bitmap = remember { Fixtures.beach.asImageBitmap() }
        return { m -> Image(bitmap, null, m, contentScale = ContentScale.Crop) }
    }

    @Test
    fun pane() {
        for ((dark, suffix) in Themes) {
            snap.shot("details_pane_hero_$suffix", dark = dark) {
                Box(Modifier.width(360.dp).fillMaxHeight()) {
                    ViewerDetailsPane(
                        item = DetailsSamples.heroItem,
                        details = DetailsSamples.hero,
                        photo = photo(),
                        onRequestClose = {},
                        actions = FakeDetailsActions(),
                    )
                }
            }
        }
        snap.shot("details_pane_sd_card_light") {
            Box(Modifier.width(360.dp).fillMaxHeight()) {
                ViewerDetailsPane(
                    item = DetailsSamples.heroItem,
                    details = DetailsSamples.sdCard,
                    photo = photo(),
                    onRequestClose = {},
                )
            }
        }
    }

    @Test
    fun correctionSheets() {
        val people = (DetailsSamples.hero.people as PeopleFacts.Found).people
        for ((dark, suffix) in Themes) {
            snap.shot("details_correct_named_$suffix", dark = dark) {
                PeopleCorrectionSheet(
                    person = people[0],
                    item = DetailsSamples.heroItem,
                    actions = FakeDetailsActions(),
                    onNavigate = {},
                    onDismiss = {},
                    photo = photo(),
                )
            }
        }
        snap.shot("details_correct_unnamed_light") {
            PeopleCorrectionSheet(
                person = people[1],
                item = DetailsSamples.heroItem,
                actions = FakeDetailsActions(),
                onNavigate = {},
                onDismiss = {},
                photo = photo(),
            )
        }
    }
}

package app.luma.feature.viewer

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performTouchInput
import app.luma.core.model.MediaId
import app.luma.feature.viewer.details.FakeViewerDetailsSource
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.pager.ViewerWindow
import app.luma.feature.viewer.testing.FakeViewerImageLoader
import app.luma.feature.viewer.testing.PHONE
import app.luma.feature.viewer.testing.Snapshotter
import app.luma.feature.viewer.testing.Themes
import kotlinx.collections.immutable.toImmutableList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The whole viewer over fakes (fixture photo from mock 09): chrome shown, chrome hidden, a
 * landscape page, a video page and details open, in light and dark. Compare with
 * design/mocks/09-viewer.png and docs/design/viewer-details.md.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ViewerScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val snap = Snapshotter(rule)
    private val window =
        ViewerWindow(SampleMedia.library.toImmutableList(), moreBefore = false, moreAfter = false)

    @Composable
    private fun Viewer(
        id: Long = 1,
        details: Boolean = false,
        favourite: Boolean = false,
    ) {
        ViewerContent(
            window = window,
            initialId = MediaId(id),
            favourite = favourite,
            images = FakeViewerImageLoader(),
            detailsSource = FakeViewerDetailsSource(),
            onPageSettled = {},
            onToggleFavourite = {},
            onNavigate = {},
            onBack = {},
            startWithDetails = details,
            animateOpen = false,
        )
    }

    @Test
    fun viewer() {
        for ((dark, suffix) in Themes) {
            snap.shot("viewer_photo_$suffix", dark = dark) { Viewer() }
            snap.shot("viewer_details_$suffix", dark = dark, settleMillis = 2_000) {
                Viewer(details = true)
            }
        }
        snap.shot("viewer_landscape_favourite_light") { Viewer(id = 2, favourite = true) }
        snap.shot("viewer_video_dark", dark = true) { Viewer(id = 3) }
    }

    @Test
    fun tapHidesChrome() {
        snap.show(dark = false) { Viewer() }
        rule.onAllNodesWithContentDescription("Photo", substring = true)[0].performTouchInput {
            click()
        }
        // Past the double-tap timeout, then let the chrome fade land.
        rule.mainClock.advanceTimeBy(1_000)
        snap.capture("viewer_chrome_hidden_light")
    }
}

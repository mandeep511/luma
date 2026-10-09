package app.luma.feature.viewer

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.core.model.MediaId
import app.luma.feature.viewer.details.FakeViewerDetailsSource
import app.luma.feature.viewer.fake.FakeDetailsActions
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.pager.ViewerWindow
import app.luma.feature.viewer.testing.FakeViewerImageLoader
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
 * The viewer in larger windows (docs/design/adaptive-layouts.md "Viewer"): phone landscape with the
 * end-edge action column, and Expanded with the floating pill and the 360dp Info pane pushing the
 * photo. Light and dark.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewerAdaptiveScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val snap = Snapshotter(rule)
    private val window =
        ViewerWindow(SampleMedia.library.toImmutableList(), moreBefore = false, moreAfter = false)

    @Composable
    private fun Viewer(layout: ViewerLayout, details: Boolean = false, id: Long = 2) {
        ViewerContent(
            window = window,
            initialId = MediaId(id),
            favourite = false,
            images = FakeViewerImageLoader(),
            detailsSource = FakeViewerDetailsSource(),
            onPageSettled = {},
            onToggleFavourite = {},
            onNavigate = {},
            onBack = {},
            startWithDetails = details,
            animateOpen = false,
            detailsActions = FakeDetailsActions(),
            layoutOverride = layout,
        )
    }

    @Test
    @Config(sdk = [35], qualifiers = LANDSCAPE)
    fun phoneLandscape() {
        for ((dark, suffix) in Themes) {
            snap.shot("viewer_landscape_$suffix", dark = dark) { Viewer(ViewerLayout.Landscape) }
        }
        snap.shot("viewer_landscape_info_light", settleMillis = 2_000) {
            Viewer(ViewerLayout.Landscape, details = true)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = TABLET)
    fun expanded() {
        for ((dark, suffix) in Themes) {
            snap.shot("viewer_expanded_$suffix", dark = dark) { Viewer(ViewerLayout.Expanded) }
            snap.shot("viewer_expanded_info_$suffix", dark = dark, settleMillis = 2_000) {
                Viewer(ViewerLayout.Expanded, details = true, id = 1)
            }
        }
    }

    private companion object {
        /** Pixel 9 held sideways. */
        const val LANDSCAPE = "w915dp-h412dp-land-420dpi"
        /** Tablet landscape, 1280 x 800. */
        const val TABLET = "w1280dp-h800dp-land-xhdpi"
    }
}

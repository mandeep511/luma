package app.luma.feature.viewer.video

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.testing.FakeViewerImageLoader
import app.luma.feature.viewer.testing.PHONE
import app.luma.feature.viewer.testing.SNAPSHOT_DIR
import app.luma.feature.viewer.testing.Snapshotter
import app.luma.feature.viewer.testing.Themes
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Video page renders without a decoder ([FakePlaybackState]): a paused clip at 0:24 of 1:12 with
 * its controls bar, and an inactive neighbour page (poster plus play badge).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ViewerVideoScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val snap = Snapshotter(rule)
    private val clip = SampleMedia.video(3, durationMillis = 72_000L)
    private val loader = FakeViewerImageLoader()

    @Test
    fun pausedClipWithControls() {
        for ((dark, theme) in Themes) {
            val state = FakePlaybackState(bound = clip.id, position = 24_000L, duration = 72_000L)
            snap.show(dark) { Scene(state, active = true) }
            rule
                .onNodeWithTag(CONTROLS)
                .captureRoboImage("$SNAPSHOT_DIR/video_controls_paused_$theme.png")
            snap.capture("video_page_paused_$theme")
        }
        // Semantics: the rail is an adjustable progress control at a third.
        rule
            .onNodeWithContentDescription("Video position")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo,
                    ProgressBarRangeInfo(1f / 3f, 0f..1f),
                )
            )
        rule.onNodeWithContentDescription("Play").assertExists()
        rule.onNodeWithContentDescription("Mute").assertExists()
    }

    @Test
    fun mutedPlayingControls() {
        val state =
            FakePlaybackState(
                bound = clip.id,
                position = 605_000L,
                duration = 3_725_000L,
                playing = true,
                muted = true,
            )
        snap.show(dark = false) { Scene(state, active = true) }
        rule
            .onNodeWithTag(CONTROLS)
            .captureRoboImage("$SNAPSHOT_DIR/video_controls_muted_long_light.png")
        rule.onNodeWithContentDescription("Pause").assertExists()
        rule.onNodeWithContentDescription("Unmute").assertExists()
    }

    @Test
    fun inactivePosterPage() {
        for ((dark, theme) in Themes) {
            snap.shot("video_page_inactive_$theme", dark) {
                Scene(FakePlaybackState(), active = false)
            }
        }
    }

    @Test
    fun thePosterFadesOutWhenTheFirstFrameRenders() {
        val state = FakePlaybackState(bound = clip.id, playing = true)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            LumaTheme(reducedMotion = false) {
                Box(Modifier.fillMaxSize().background(Color.Magenta)) {
                    ViewerVideoSurface(
                        item = clip,
                        player = state,
                        loader = loader,
                        active = true,
                        modifier =
                            Modifier.align(Alignment.Center)
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        // Off-centre: the paused state's play badge sits in the middle.
        val before =
            rule.onRoot().captureToImage().toPixelMap().let { it[it.width / 4, it.height / 2] }
        // The first decoded frame lands: the poster must develop away instead of cutting.
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { state.firstFrameItemId = clip.id }
        rule.waitForIdle()
        val after =
            rule.onRoot().captureToImage().toPixelMap().let { it[it.width / 4, it.height / 2] }
        assertNotEquals("the poster must not survive the first frame", before, after)
        rule.mainClock.autoAdvance = true
    }

    @androidx.compose.runtime.Composable
    private fun Scene(state: ViewerPlaybackState, active: Boolean) {
        Box(Modifier.fillMaxSize()) {
            ViewerVideoSurface(
                item = clip,
                player = state,
                loader = loader,
                active = active,
                modifier = Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(16f / 9f),
            )
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(LumaTheme.colors.canvas)
            ) {
                ViewerVideoControls(
                    player = state,
                    item = clip,
                    modifier = Modifier.padding(horizontal = 4.dp).testTag(CONTROLS),
                )
                // Stand-in for the viewer's bottom action bar.
                Box(Modifier.fillMaxWidth().height(80.dp))
            }
        }
    }

    private companion object {
        const val CONTROLS = "video-controls"
    }
}

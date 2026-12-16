package app.luma.feature.editor.video.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.core.model.MediaId
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.VideoEdit
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.VideoSourceInfo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class VideoSoundPanelTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-port-420dpi")
    fun audioChoicesAreReachableAboveAScrollingReel() {
        val session = VideoEditSession(VideoEdit.initial(3000L))
        val opened = androidx.compose.runtime.mutableStateOf(false)
        var choice: ReelAudioAction? = null
        rule.setContent {
            LumaTheme(fonts = LumaFonts.System) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())
                    ) {
                        ReelPanel(session, {}, {}, { opened.value = true }, null, {})
                    }
                    ReelAudioSheet(opened.value, "Song", { opened.value = false }) { choice = it }
                }
            }
        }
        rule.onNodeWithText("Add audio").performClick()
        rule.onNodeWithText("Replace audio").assertIsDisplayed()
        rule.onNodeWithText("Add music").assertIsDisplayed()
        rule.onNodeWithText("Record voiceover").assertIsDisplayed()
        rule.onNodeWithText("Import voiceover").performClick()
        rule.runOnIdle { org.junit.Assert.assertEquals(ReelAudioAction.Voice, choice) }
    }

    private fun info(hasAudio: Boolean) =
        VideoSourceInfo(
            id = MediaId(1),
            uri = "content://test/1",
            displayName = "clip.mp4",
            mimeType = "video/mp4",
            durationMs = 3_000L,
            widthPx = 720,
            heightPx = 1280,
            rotationDegrees = 0,
            frameStepMs = 33L,
            hasAudio = hasAudio,
            relativePath = "Movies/",
            dateTakenMillis = null,
            fingerprint = "fp:1",
        )

    private fun render(hasAudio: Boolean) {
        val source = info(hasAudio)
        rule.setContent {
            LumaTheme(fonts = LumaFonts.System) {
                VideoSoundPanel(
                    info = source,
                    session = VideoEditSession(VideoEdit.initial(source.durationMs)),
                )
            }
        }
    }

    @Test
    fun aSilentClipDoesNotClaimThereIsSoundToKeep() {
        render(hasAudio = false)
        rule.onNodeWithText("This clip has no audio track").assertIsDisplayed()
        rule.onNodeWithText("There is no audio to keep.").assertIsDisplayed()
    }

    @Test
    fun aClipWithSoundStatesThatTheOriginalKeepsIt() {
        render(hasAudio = true)
        rule.onNodeWithText("The copy keeps the original sound").assertIsDisplayed()
        rule.onNodeWithText("Your original keeps its sound.").assertIsDisplayed()
    }
}

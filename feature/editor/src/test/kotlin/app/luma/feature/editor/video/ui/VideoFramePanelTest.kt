package app.luma.feature.editor.video.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.SavedFrame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class VideoFramePanelTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val frame =
        SavedFrame(
            uri = Uri.parse("content://test/frame"),
            displayName = "clip-frame.jpg",
            widthPx = 1920,
            heightPx = 1080,
        )

    private fun render(
        saved: SavedFrame? = null,
        error: String? = null,
        onSave: () -> Unit = {},
        onView: (SavedFrame) -> Unit = {},
        onDone: () -> Unit = {},
    ) {
        rule.setContent {
            LumaTheme(fonts = LumaFonts.System) {
                VideoFramePanel(
                    positionMs = { 1_500L },
                    saving = false,
                    saved = saved,
                    error = error,
                    onSave = onSave,
                    onViewPhoto = onView,
                    onDismissReceipt = onDone,
                )
            }
        }
    }

    @Test
    fun successIsAReceiptWithTheRealNameAndAnOpenAction() {
        var opened: SavedFrame? = null
        var done = false
        render(saved = frame, onView = { opened = it }, onDone = { done = true })
        rule.onNodeWithText("Photo created").assertIsDisplayed()
        rule.onNodeWithText("clip-frame.jpg").assertIsDisplayed()
        rule.onNodeWithText("View photo").assertIsDisplayed().performClick()
        assertTrue(opened === frame)
        rule.onNodeWithText("Done").assertIsDisplayed().performClick()
        assertTrue(done)
    }

    @Test
    fun aFailureStaysInTheToolAndRenamesTheAction() {
        render(error = "Couldn't save this frame. Try again.")
        rule.onNodeWithText("Couldn't save this frame. Try again.").assertIsDisplayed()
        rule.onNodeWithText("Try saving again").assertIsDisplayed()
    }

    @Test
    fun theDefaultStateNamesTheExactFrameTime() {
        render()
        rule.onNodeWithText("Save frame as photo").assertIsDisplayed()
        rule.onNodeWithText("At 0:01.500 · Saved to Pictures/Gallery").assertIsDisplayed()
    }
}

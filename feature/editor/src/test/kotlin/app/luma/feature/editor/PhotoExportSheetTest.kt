package app.luma.feature.editor

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.recipe.IntSize2
import app.luma.feature.editor.ui.ExportSheet
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class PhotoExportSheetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun render(state: ExportUi, open: () -> Unit = {}, cancel: () -> Unit = {}) {
        rule.setContent {
            LumaTheme(fonts = LumaFonts.System) {
                ExportSheet(
                    visible = true,
                    requested = IntSize2(1920, 1080),
                    sourceMime = "image/jpeg",
                    hasHdr = false,
                    cap = { size, _, _ -> size },
                    destination = "Pictures/Gallery",
                    state = state,
                    onExport = {},
                    onCancelExport = cancel,
                    onOpenCopy = open,
                    onDismiss = {},
                )
            }
        }
    }

    @Test
    fun savingHidesOptionsAndKeepsCancellationReachable() {
        var cancelled = false
        render(ExportUi.Running("Writing copy", 0.5f), cancel = { cancelled = true })
        rule.onNodeWithText("Writing copy…").assertIsDisplayed()
        rule.onNodeWithText("Keep photo details").assertDoesNotExist()
        rule.onNodeWithText("Cancel export").assertIsDisplayed().performClick()
        assertTrue(cancelled)
    }

    @Test
    fun savedCopyOffersOpeningAndReturningToTheEdit() {
        var opened = false
        render(ExportUi.Done("trip-edited.jpg", "content://test/copy"), open = { opened = true })
        rule.onNodeWithText("Copy saved").assertIsDisplayed()
        rule.onNodeWithText("Open copy").assertIsDisplayed().performClick()
        assertTrue(opened)
        rule.onNodeWithText("Keep editing").assertIsDisplayed()
        rule.onNodeWithText("Keep photo details").assertDoesNotExist()
    }
}

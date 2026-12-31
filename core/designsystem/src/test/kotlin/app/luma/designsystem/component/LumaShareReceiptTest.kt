package app.luma.designsystem.component

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class LumaShareReceiptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val initial = LumaShareFacts(2, 4096, 1, 1)

    @Test
    fun removalRevisesOnlyTheReceiptAndAllowsRestore() {
        val payload = mutableStateOf(initial)
        var removed = -1
        rule.setContent {
            LumaTheme {
                LumaShareReceiptSheet(
                    visible = true,
                    facts = payload.value,
                    locked = false,
                    onConfirm = { error("Review must not launch sharing") },
                    onDismiss = {},
                    previewCount = payload.value.count,
                    onRemovePreview = { removed = it; payload.value = LumaShareFacts(1, 2048, 0, 1) },
                    onRestoreSelection = if (payload.value == initial) null else ({ payload.value = initial }),
                )
            }
        }
        rule.onNodeWithContentDescription("Item 2 of 2").performClick()
        rule.onNodeWithText("Leave item 2 out of this share").performClick()
        rule.waitForIdle()
        assertEquals(1, removed)
        rule.onNodeWithText("1 with a location").assertDoesNotExist()
        rule.onNodeWithText("Location not checked for 1 item").assertExists()
        rule.onNodeWithText("Restore selection").performClick()
        rule.onNodeWithText("1 with a location").assertExists()
    }

    @Test
    fun lockedNeverBindsPreviewsOrRestoresAnUnprotectedPayload() {
        rule.setContent {
            LumaTheme {
                LumaShareReceiptSheet(
                    visible = true, facts = initial, locked = true,
                    onConfirm = {}, onDismiss = {}, previewCount = 2,
                    preview = { _, _ -> error("Locked preview must not load") },
                    onRestoreSelection = {},
                )
            }
        }
        rule.onNodeWithContentDescription("Item 1 of 2").assertDoesNotExist()
        rule.onNodeWithText("Restore selection").assertDoesNotExist()
        rule.onNodeWithText("Choose app").assertExists()
    }

    @Test
    fun failedRefreshBlocksChooser() {
        rule.setContent {
            LumaTheme {
                LumaShareReceiptSheet(
                    visible = true, facts = initial, locked = false,
                    onConfirm = {}, onDismiss = {}, previewCount = 2,
                    onRemovePreview = { error("Simulated inaccessible source") },
                )
            }
        }
        rule.onNodeWithContentDescription("Item 1 of 2").performClick()
        rule.onNodeWithText("Leave item 1 out of this share").performClick()
        rule.onNodeWithText("Choose app").assertIsNotEnabled()
    }
}

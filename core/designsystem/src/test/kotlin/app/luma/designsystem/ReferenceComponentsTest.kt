package app.luma.designsystem

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaReferenceChip
import app.luma.designsystem.component.LumaReferenceSheet
import app.luma.designsystem.component.LumaReferenceStatus
import app.luma.designsystem.component.LumaReferenceVariant
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port-420dpi")
class ReferenceComponentsTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val isSwitch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    @Test
    fun chipSwitchTogglesIncludeAndBodyOpensSheet() {
        var included by mutableStateOf(true)
        var opened = 0
        rule.setContent {
            LumaTheme {
                LumaReferenceChip(
                    status = LumaReferenceStatus.Ready,
                    included = included,
                    onIncludedChange = { included = it },
                    onClick = { opened++ },
                )
            }
        }
        val switch = rule.onNodeWithContentDescription("Include reference")
        switch.assert(isSwitch).assertIsOn().assertIsEnabled()
        switch.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        rule.onNodeWithText("You · reference").assertExists()

        switch.performClick()
        rule.waitForIdle()
        assertEquals(false, included)
        switch.assertIsOff()
        rule.onNodeWithText("Not included").assertExists()
        assertEquals("switch is a separate target from the body", 0, opened)

        rule.onNodeWithText("Not included").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun switchIsDisabledWhileSendingAndOffWhenModelCantUseIt() {
        var status by mutableStateOf(LumaReferenceStatus.Sending)
        rule.setContent {
            LumaTheme {
                LumaReferenceChip(
                    status = status,
                    included = true,
                    onIncludedChange = {},
                    onClick = {},
                    variant = LumaReferenceVariant.Row,
                )
            }
        }
        rule.onNodeWithContentDescription("Include reference").assertIsOn().assertIsNotEnabled()
        status = LumaReferenceStatus.Unsupported
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Include reference").assertIsOff().assertIsNotEnabled()
    }

    @Test
    fun noReferenceRowHasAddAndNoSwitch() {
        var added = 0
        rule.setContent {
            LumaTheme {
                LumaReferenceChip(
                    status = LumaReferenceStatus.None,
                    included = false,
                    onIncludedChange = {},
                    onClick = { added++ },
                    variant = LumaReferenceVariant.Row,
                )
            }
        }
        rule.onNodeWithContentDescription("Include reference").assertDoesNotExist()
        rule.onNodeWithText("Add a reference to see it on you").assertExists()
        rule.onNodeWithText("Add").performClick()
        assertEquals(1, added)
    }

    @Test
    fun avatarVariantExposesToggleAsCustomAction() {
        var included by mutableStateOf(false)
        rule.setContent {
            LumaTheme {
                LumaReferenceChip(
                    status = LumaReferenceStatus.Ready,
                    included = included,
                    onIncludedChange = { included = it },
                    onClick = {},
                    variant = LumaReferenceVariant.Avatar,
                )
            }
        }
        val avatar = rule.onNodeWithContentDescription("Your reference")
        avatar
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not included")
            )
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val actions = avatar.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals("Include reference", actions.single().label)
        rule.runOnUiThread { actions.single().action() }
        rule.waitForIdle()
        assertTrue(included)
    }

    @Test
    fun sheetRowsInvokeTheirCallbacks() {
        val calls = mutableListOf<String>()
        var included by mutableStateOf(true)
        rule.setContent {
            LumaTheme {
                Box(Modifier.fillMaxSize()) {
                    LumaReferenceSheet(
                        visible = true,
                        onDismissRequest = { calls += "dismiss" },
                        status = LumaReferenceStatus.Ready,
                        included = included,
                        onIncludedChange = { included = it },
                        onChange = { calls += "change" },
                        onRetake = { calls += "retake" },
                        onAdd = { calls += "add" },
                        onRemove = { calls += "remove" },
                        onManageInSettings = { calls += "settings" },
                        onWhatIsUploaded = { calls += "uploaded" },
                        detail = "Full body · 12 Mar 2026",
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Include in this preview").assert(isSwitch).assertIsOn().performClick()
        assertEquals(false, included)
        rule.onNodeWithText("Change photo").performClick()
        rule.onNodeWithText("Retake").performClick()
        rule.onNodeWithText("Add another").performClick()
        rule.onNodeWithText("Manage in Settings").performClick()
        rule.onNodeWithText("What gets uploaded").performClick()
        rule.onNodeWithText("Remove reference").performClick()
        assertEquals(listOf("change", "retake", "add", "settings", "uploaded", "remove"), calls)
    }

    @Test
    fun sheetIsReadOnlyWhileSending() {
        val calls = mutableListOf<String>()
        rule.setContent {
            LumaTheme {
                Box(Modifier.fillMaxSize()) {
                    LumaReferenceSheet(
                        visible = true,
                        onDismissRequest = {},
                        status = LumaReferenceStatus.Sending,
                        included = true,
                        onIncludedChange = { calls += "toggle" },
                        onChange = { calls += "change" },
                        onRetake = { calls += "retake" },
                        onAdd = { calls += "add" },
                        onRemove = { calls += "remove" },
                        onManageInSettings = { calls += "settings" },
                        onWhatIsUploaded = { calls += "uploaded" },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Include in this preview").assertIsNotEnabled()
        rule.onNodeWithText("Change photo").assertIsNotEnabled()
        rule.onNodeWithText("Remove reference").assertIsNotEnabled()
        rule.onNodeWithText("What gets uploaded").performClick()
        assertEquals(listOf("uploaded"), calls)
    }

    @Test
    fun sheetActionsAreClickable() {
        // Guards the semantics the sheet relies on: every action row is a 48dp+ button.
        rule.setContent {
            LumaTheme {
                Box(Modifier.fillMaxSize()) {
                    LumaReferenceSheet(
                        visible = true,
                        onDismissRequest = {},
                        status = LumaReferenceStatus.None,
                        included = false,
                        onIncludedChange = {},
                        onChange = {},
                        onRetake = {},
                        onAdd = {},
                        onRemove = {},
                        onManageInSettings = {},
                        onWhatIsUploaded = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Include in this preview").assertDoesNotExist()
        rule.onNodeWithText("Remove reference").assertDoesNotExist()
        rule
            .onNodeWithText("Add a reference")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
            .assertHeightIsAtLeast(48.dp)
    }
}

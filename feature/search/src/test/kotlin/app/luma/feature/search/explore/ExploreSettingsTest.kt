package app.luma.feature.search.explore

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.FakePipeline
import app.luma.feature.search.PHONE
import app.luma.feature.search.data.FakeExploreRepository
import app.luma.feature.search.data.FakeSearchPeopleDirectory
import app.luma.feature.search.data.PreviewLookup
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ExploreSettingsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun settingsIsRootUtilityAndDoesNotInterruptSpaceEditing() {
        var opened = 0
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                ExploreController(
                        FakeExploreRepository(),
                        FakeSearchPeopleDirectory(),
                        PreviewLookup { null },
                        scope,
                    )
                    .apply { start() }
            }
            LumaTheme {
                ExploreContent(
                    controller,
                    FakePipeline(),
                    onOpenSpace = {},
                    onOpenSettings = { opened++ },
                )
            }
        }
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.runOnIdle { assertEquals(1, opened) }
        rule.onNodeWithText("Edit").performClick()
        rule.onNodeWithContentDescription("Settings").assertDoesNotExist()
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithContentDescription("Settings").assertExists()
    }
}

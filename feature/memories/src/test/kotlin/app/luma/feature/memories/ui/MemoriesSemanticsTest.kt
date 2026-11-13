package app.luma.feature.memories.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.memories.FakePipeline
import app.luma.feature.memories.MemoryFixtures
import app.luma.feature.memories.state.MemoryCopy
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemoriesSemanticsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun card_isOneNodeWithTheReasonAndNoDuplicateText() {
        val copy = MemoryCopy.card(MemoryFixtures.card())
        rule.setContent {
            LumaTheme {
                MemoryCardView(
                    copy = copy,
                    thumbnails = FakePipeline(),
                    onOpen = {},
                    onMore = {},
                )
            }
        }
        rule.onNodeWithContentDescription(copy.description).assertExists()
        rule.onNodeWithText("14 November 2021").assertDoesNotExist()
    }
}

package app.luma.feature.memories.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.luma.core.model.MemoryId
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.memories.FakeMemoriesRepository
import app.luma.feature.memories.FakePipeline
import app.luma.feature.memories.PHONE
import app.luma.feature.memories.state.MemoryStoryController
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Regression: the sourced cover layer must leave after the open flight, not sit over the pager. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class MemoryCoverComposeTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun sourceCoverIsRemovedWhenTheFlightSettles() {
        val repo = FakeMemoriesRepository()
        rule.setContent {
            LumaTheme {
                val scope = rememberCoroutineScope()
                val controller =
                    remember(repo) {
                        MemoryStoryController(repo, scope).apply {
                            start(MemoryId("on_this_day:2026-11-14"))
                        }
                    }
                MemoriesStoryContent(
                    controller = controller,
                    thumbnails = FakePipeline(),
                    origin = floatArrayOf(0f, 0f, 120f, 160f),
                    onBack = {},
                    onOpenAll = {},
                )
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.onNodeWithTag("memory-cover-overlay").assertDoesNotExist()
    }

    @Test
    fun noSourceBoundsNeverCreatesACoverLayer() {
        val repo = FakeMemoriesRepository()
        rule.setContent {
            LumaTheme {
                val scope = rememberCoroutineScope()
                val controller =
                    remember(repo) {
                        MemoryStoryController(repo, scope).apply {
                            start(MemoryId("on_this_day:2026-11-14"))
                        }
                    }
                MemoriesStoryContent(
                    controller = controller,
                    thumbnails = FakePipeline(),
                    origin = null,
                    onBack = {},
                    onOpenAll = {},
                )
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.onNodeWithTag("memory-cover-overlay").assertDoesNotExist()
    }
}

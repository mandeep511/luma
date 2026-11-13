package app.luma.feature.all

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pins `LazyGridState.scrollToItem`'s offset sign: the viewer's return passes a *negative* value so
 * the settled row sits below the viewport top. If a future Compose version clamps it to 0, the
 * return silently becomes flush-with-the-top again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-mdpi")
class GridReturnOffsetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun negativeScrollOffsetPutsTheItemBelowTheViewportTop() {
        val probe = layout(30, 100)
        rule.runOnIdle {
            runBlocking {
                // Row 5's top starts at 500px. Asking for -100 places it 100px below the top, so
                // row 4 becomes first visible at offset 0.
                probe.state.scrollToItem(5, -100)
            }
        }
        rule.waitForIdle()
        assertEquals(4, probe.state.firstVisibleItemIndex)
        assertEquals(0, probe.state.firstVisibleItemScrollOffset)
    }

    @Test
    fun theRequestVariantUsesTheSameOffsetSign() {
        val probe = layout(30, 100)
        rule.runOnIdle {
            // This is the path All uses (`requestScrollToItem`), not the suspend `scrollToItem`.
            probe.state.requestScrollToItem(5, -100)
        }
        rule.waitForIdle()
        rule.waitForIdle()
        assertEquals(4, probe.state.firstVisibleItemIndex)
        assertEquals(0, probe.state.firstVisibleItemScrollOffset)
    }

    private fun layout(count: Int, heightDp: Int): Holder {
        val probe = Holder()
        rule.setContent {
            LumaTheme(reducedMotion = true) {
                probe.state = rememberLazyGridState()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(1),
                    state = probe.state,
                    modifier = Modifier.fillMaxSize().testTag(GRID),
                ) {
                    items(count = count) {
                        androidx.compose.foundation.layout.Spacer(Modifier.size(heightDp.dp))
                    }
                }
            }
        }
        rule.waitForIdle()
        return probe
    }

    private class Holder {
        lateinit var state: LazyGridState
    }

    private companion object {
        const val GRID = "return-offset-grid"
    }
}

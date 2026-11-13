package app.luma.feature.all

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The shared-element flight takes its tile rect from `LazyGridItemInfo.offset` plus the grid's
 * position in the root. This pins that convention: item offsets are measured from the grid's own
 * start (content padding included) and adding the grid's root offset reproduces the tile's real
 * bounds. A mismatch here is exactly the "opening photo shifts before it grows" class of bug.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-mdpi")
class GridBoundsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun tileRectIsRootPlusContentPaddingPlusItemOffset() {
        val grid = GridProbeState()
        rule.setContent {
            LumaTheme(reducedMotion = true) {
                grid.density = LocalDensity.current.density
                grid.state = rememberLazyGridState()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    state = grid.state,
                    contentPadding = PaddingValues(start = 8.dp, top = 4.dp),
                    modifier =
                        Modifier.offset(x = 3.dp, y = 10.dp)
                            .size(width = 360.dp, height = 800.dp)
                            .testTag(ROOT)
                            .onGloballyPositioned {
                                val p = it.positionInRoot()
                                grid.left = p.x
                                grid.top = p.y
                            },
                ) {
                    items(count = 30) { i -> Box(Modifier.size(100.dp).testTag("cell$i")) }
                }
            }
        }
        rule.waitForIdle()
        val info = grid.state.layoutInfo.visibleItemsInfo.first()
        val actual = rule.onNodeWithTag("cell${info.index}").getUnclippedBoundsInRoot()
        // LazyGridItemInfo.offset starts at the content, so the padding is added explicitly. The
        // viewer's flight used to omit it and start 8dp left of the tile.
        val padStart = 8f * grid.density
        val padTop = 4f * grid.density
        assertEquals(grid.left + padStart + info.offset.x, actual.left.value * grid.density, 1f)
        assertEquals(grid.top + padTop + info.offset.y, actual.top.value * grid.density, 1f)
    }

    private class GridProbeState {
        lateinit var state: LazyGridState
        var left = 0f
        var top = 0f
        var density = 1f
    }

    private companion object {
        const val ROOT = "grid"
    }
}

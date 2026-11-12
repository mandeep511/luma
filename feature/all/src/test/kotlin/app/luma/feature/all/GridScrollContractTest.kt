package app.luma.feature.all

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The grid contract the shared-element flight depends on: after the viewer's follow asks for a
 * tile's index, that tile is a real, fully visible rect — `AllFirstGrid.boundsOf` may only return
 * rects that pass this, and the close flight must never aim at a clipped or off-screen tile.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class GridScrollContractTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun requestingAnIndexPlacesItsTileFullyInsideTheViewport() {
        lateinit var state: LazyGridState
        rule.setContent {
            state = rememberLazyGridState()
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = state,
                contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
            ) {
                items(List(120) { it }) { Box(Modifier.size(100.dp)) }
            }
        }
        rule.waitForIdle()

        // The follow path: one request, no animation, resolved before the next frame.
        rule.runOnIdle { state.requestScrollToItem(61, 0) }
        rule.waitForIdle()

        val viewport = state.layoutInfo.viewportSize
        val tile = requireNotNull(state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 61 })
        assertTrue(
            "the followed tile starts inside the viewport: ${tile.offset}",
            tile.offset.y >= 0,
        )
        assertTrue(
            "the followed tile ends inside the viewport: ${tile.offset} + ${tile.size}",
            tile.offset.y + tile.size.height <= viewport.height,
        )
        assertTrue(tile.offset.x >= 0 && tile.offset.x + tile.size.width <= viewport.width)
    }
}

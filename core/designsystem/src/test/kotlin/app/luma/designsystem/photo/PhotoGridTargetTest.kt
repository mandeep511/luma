package app.luma.designsystem.photo

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The generic grid bridge: a tile's root rect must be the tile the user sees, an off-screen id
 * must be honestly null, and the hole must be the same state the cells read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port-420dpi")
class PhotoGridTargetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aVisibleTileReportsItsRootRectAndAnAbsentOneReportsNull() {
        lateinit var target: LazyPhotoGridTarget
        rule.setContent {
            LumaTheme {
                val grid = rememberLazyGridState()
                val hidden = remember { mutableStateOf<Long?>(null) }
                val padding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 0.dp)
                val made =
                    rememberLazyPhotoGridTarget(
                        grid = grid,
                        contentPadding = padding,
                        indexOf = { id -> (0L until 6L).firstOrNull { it == id }?.toInt() },
                        hidden = hidden,
                    )
                target = made
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    state = grid,
                    modifier =
                        Modifier.fillMaxSize().onGloballyPositioned {
                            made.rootOffset = it.positionInRoot()
                        },
                    contentPadding = padding,
                ) {
                    items(6, key = { it.toLong() }) { index ->
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).testTag("tile-$index"))
                    }
                }
            }
        }
        rule.waitForIdle()
        val tile = rule.onNodeWithTag("tile-1").fetchSemanticsNode().boundsInRoot
        val rect = requireNotNull(target.boundsOf(1L))
        assertEquals(tile.left, rect.left, 1.5f)
        assertEquals(tile.top, rect.top, 1.5f)
        assertEquals(tile.right, rect.right, 1.5f)
        assertEquals(tile.bottom, rect.bottom, 1.5f)
        assertNull("an id that is not laid out is not a flight target", target.boundsOf(999L))
    }

    @Test
    fun theHoleIsTheStateTheCellsRead() {
        lateinit var target: LazyPhotoGridTarget
        val hidden = mutableStateOf<Long?>(null)
        rule.setContent {
            LumaTheme {
                val grid = rememberLazyGridState()
                target =
                    rememberLazyPhotoGridTarget(
                        grid = grid,
                        contentPadding = PaddingValues(0.dp),
                        indexOf = { 0 },
                        hidden = hidden,
                    )
            }
        }
        rule.waitForIdle()
        rule.runOnIdle { target.setHidden(42L) }
        assertEquals(42L, hidden.value)
        rule.runOnIdle { target.setHidden(null) }
        assertNull(hidden.value)
    }
}

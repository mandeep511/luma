package app.luma.feature.search.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.core.model.SearchCoverage
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.FakePipeline
import app.luma.feature.search.PHONE
import app.luma.feature.search.ScriptedRepository
import app.luma.feature.search.data.FakeSearchPeopleDirectory
import app.luma.feature.search.hit
import app.luma.feature.search.state.SearchController
import kotlin.coroutines.EmptyCoroutineContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Performance rules: a coverage tick (the live value on this screen) must update its leaf text
 * only. It must not recompose the screen, the grid or any result cell.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = PHONE)
class SearchRecompositionTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @After
    fun clear() {
        SearchProbe.onCellComposed = null
        SearchProbe.onGridComposed = null
        SearchProbe.onScreenComposed = null
    }

    @Test
    fun coverageTick_recomposesNoGridOrCell() {
        val repo =
            ScriptedRepository(
                mapOf("beach" to (1L..12L).map { hit(it) }),
                SearchCoverage(8240, 2140, 8240, 0),
            )
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                val scope = rememberCoroutineScope()
                val controller = remember {
                    SearchController(
                            repo,
                            FakeSearchPeopleDirectory(),
                            scope,
                            EmptyCoroutineContext,
                        )
                        .apply {
                            start()
                            onTextChange("beach")
                        }
                }
                SearchContent(
                    controller = controller,
                    thumbnails = remember { FakePipeline() },
                    onOpenMedia = { _, _ -> },
                    onClose = null,
                    onImageQuery = null,
                    origin = null,
                    autoFocus = false,
                )
            }
        }
        rule.waitForIdle()

        var cells = 0
        var grids = 0
        var screens = 0
        SearchProbe.onCellComposed = { cells++ }
        SearchProbe.onGridComposed = { grids++ }
        SearchProbe.onScreenComposed = { screens++ }

        for (done in 2141..2150) {
            rule.runOnUiThread {
                repo.coverageFlow.value = SearchCoverage(8240, done, 8240, 0)
                Snapshot.sendApplyNotifications()
            }
            rule.waitForIdle()
        }
        assertEquals("screen recomposed", 0, screens)
        assertEquals("grid recomposed", 0, grids)
        assertEquals("cells recomposed", 0, cells)
    }

    @Test
    fun keystroke_doesNotRecomposeCells_untilResultsChange() {
        val hits = (1L..9L).map { hit(it) }
        val repo = ScriptedRepository(mapOf("beach" to hits, "beach " to hits))
        lateinit var controller: SearchController
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                val scope = rememberCoroutineScope()
                controller = remember {
                    SearchController(
                            repo,
                            FakeSearchPeopleDirectory(),
                            scope,
                            EmptyCoroutineContext,
                        )
                        .apply {
                            start()
                            onTextChange("beach")
                        }
                }
                SearchContent(
                    controller = controller,
                    thumbnails = remember { FakePipeline() },
                    onOpenMedia = { _, _ -> },
                    onClose = null,
                    onImageQuery = null,
                    origin = null,
                    autoFocus = false,
                )
            }
        }
        rule.waitForIdle()
        var cells = 0
        var screens = 0
        SearchProbe.onCellComposed = { cells++ }
        SearchProbe.onScreenComposed = { screens++ }
        // A trailing space trims to the same query: the field updates, nothing else does.
        rule.runOnUiThread { controller.onTextChange("beach ") }
        rule.waitForIdle()
        assertEquals(0, screens)
        assertEquals(0, cells)
        assertTrue(controller.hits.isNotEmpty())
    }
}

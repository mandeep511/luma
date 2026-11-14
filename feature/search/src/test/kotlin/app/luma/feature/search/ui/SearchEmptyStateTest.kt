package app.luma.feature.search.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchHit
import app.luma.designsystem.component.LumaStateMaterial
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.FakePipeline
import app.luma.feature.search.PHONE
import app.luma.feature.search.ScriptedRepository
import app.luma.feature.search.data.FakeSearchPeopleDirectory
import app.luma.feature.search.state.SearchController
import kotlin.coroutines.EmptyCoroutineContext
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A search with no hits must be the state panel and nothing else. On the emulator walk (12
 * November 2026) nine blank frames dominated the screen and the real message sat under the
 * keyboard, which read as "still loading".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = PHONE)
class SearchEmptyStateTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun stateMaterialIsCopyOnly_neverPlaceholderCells() {
        // The call sites share this value; a regression to Frames would bring the ghost grid back.
        assertSame(LumaStateMaterial.None, SEARCH_STATE_MATERIAL)
    }

    @Test
    fun notReadyRendersThePanelWithoutTheResultsGrid() {
        val repo =
            ScriptedRepository(
                answers = mapOf<String?, List<SearchHit>>("beach" to emptyList()),
                coverage =
                    SearchCoverage(
                        total = 100,
                        visualIndexed = 0,
                        textIndexed = 100,
                        facesIndexed = 0,
                    ),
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

        rule.onNodeWithTag(RESULTS_GRID_TAG).assertDoesNotExist()
        rule.onNodeWithTag(SEARCH_STATE_TAG).assertExists()
        rule.onNodeWithText("No matches in the", substring = true).assertExists()
    }
}

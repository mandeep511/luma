package app.luma.feature.search.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchPhase
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchResult
import app.luma.core.model.SearchUnavailable
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.FakePipeline
import app.luma.feature.search.PHONE
import app.luma.feature.search.ScriptedRepository
import app.luma.feature.search.data.FakeSearchPeopleDirectory
import app.luma.feature.search.hit
import app.luma.feature.search.state.SearchController
import app.luma.feature.search.state.SearchEntry
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = PHONE)
class SearchVisualStatusTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun noHitsNeverUsesTheInlineNote() {
        assertNull(visualNotice(false, true, true, true, false, SearchUnavailable.Preparing, true))
        assertNull(visualNotice(false, true, true, false, true, SearchUnavailable.RuntimeBusy, true))
        // The previous query's hits stay on screen while the next one runs; they are not this
        // query's exact matches until its first phase arrives.
        assertNull(visualNotice(true, true, false, true, false, null, true))
        // Favorites and person chips have no visual phase to explain.
        assertNull(visualNotice(true, false, true, true, false, null, true))
    }

    @Test
    fun deliveredHitsMakeTheVisualStateActionable() {
        assertEquals(
            VisualNotice(false, false, SearchUnavailable.RuntimeBusy, VisualAction.Retry),
            visualNotice(true, true, true, false, true, SearchUnavailable.RuntimeBusy, false),
        )
        assertEquals(
            VisualNotice(false, false, SearchUnavailable.ModelMissing, VisualAction.Settings),
            visualNotice(true, true, true, false, true, SearchUnavailable.ModelMissing, true),
        )
        assertEquals(
            VisualNotice(false, false, SearchUnavailable.ModelMissing, VisualAction.Details),
            visualNotice(true, true, true, false, true, SearchUnavailable.ModelMissing, false),
        )
        assertTrue(visualNotice(true, true, true, true, true, null, true)!!.working)
        assertNull(visualNotice(true, true, true, false, true, null, true))
    }

    @Test
    fun coldModelWithHitsIsLoadingNotAnError() {
        // The gateway can time out before a cold model is ready. That is still a load, not a
        // failure: the note keeps the sparkle and offers Details while readiness re-runs the query.
        assertEquals(
            VisualNotice(true, true, SearchUnavailable.RuntimeBusy, VisualAction.Details),
            visualNotice(true, true, true, false, false, SearchUnavailable.RuntimeBusy, false),
        )
        assertEquals(
            VisualNotice(true, true, SearchUnavailable.TimedOut, VisualAction.Details),
            visualNotice(true, true, true, false, false, SearchUnavailable.TimedOut, false),
        )
        // Once the model is ready, the same timeout is a real retry.
        assertEquals(
            VisualNotice(false, false, SearchUnavailable.TimedOut, VisualAction.Retry),
            visualNotice(true, true, true, false, true, SearchUnavailable.TimedOut, false),
        )
    }

    @Test
    fun busyWithExactHitsSaysSoAndRetries() {
        var action: VisualAction? = null
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                VisualSearchStatus(
                    VisualNotice(false, false, SearchUnavailable.RuntimeBusy, VisualAction.Retry),
                    onAction = { action = it },
                )
            }
        }
        rule.onNodeWithText("Visual search is busy", substring = true).assertExists()
        rule.onNodeWithText("Try again").performClick()
        rule.runOnIdle { assertEquals(VisualAction.Retry, action) }
    }

    @Test
    fun coldModelSaysLoadingAndOpensDetails() {
        var action: VisualAction? = null
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                VisualSearchStatus(
                    VisualNotice(true, true, SearchUnavailable.RuntimeBusy, VisualAction.Details),
                    onAction = { action = it },
                )
            }
        }
        rule.onNodeWithText("Loading the visual model", substring = true).assertExists()
        rule.onNodeWithText("Details").performClick()
        rule.runOnIdle { assertEquals(VisualAction.Details, action) }
    }

    @Test
    fun exactResultsShowTheWorkingNoteInsteadOfTheCoverageLine() {
        val coverage = SearchCoverage(100, 100, 100, 100)
        var searches = 0
        val repo =
            object : app.luma.core.data.api.SearchRepository by ScriptedRepository(emptyMap()) {
                override fun search(query: SearchQuery): Flow<SearchResult> = flow {
                    searches++
                    emit(
                        SearchResult(
                            query,
                            SearchPhase.Coarse,
                            listOf(hit(1)),
                            coverage,
                            partial = false,
                            unavailableReason = SearchUnavailable.Preparing,
                        )
                    )
                    awaitCancellation()
                }
            }
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                val scope = rememberCoroutineScope()
                val controller = remember {
                    SearchController(repo, FakeSearchPeopleDirectory(), scope, EmptyCoroutineContext)
                        .apply { start(SearchEntry.Text("shirt")) }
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
        rule.onNodeWithText("Loading the visual model", substring = true).assertExists()
        rule.onNodeWithText("exact matches shown", substring = true).assertExists()
        rule.runOnIdle { assertEquals(1, searches) }
    }

    @Test
    fun runningColdQueryWithNoHitsNamesTheModelLoadAndOffersDetails() {
        val coverage = SearchCoverage(100, 0, 100, 100)
        val repo =
            object : app.luma.core.data.api.SearchRepository by
                ScriptedRepository(emptyMap(), coverage) {
                override fun search(query: SearchQuery): Flow<SearchResult> = flow {
                    emit(
                        SearchResult(
                            query,
                            SearchPhase.Coarse,
                            emptyList(),
                            coverage,
                            partial = true,
                            unavailableReason = SearchUnavailable.Preparing,
                        )
                    )
                    awaitCancellation()
                }
            }
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                val scope = rememberCoroutineScope()
                val controller = remember {
                    SearchController(repo, FakeSearchPeopleDirectory(), scope, EmptyCoroutineContext)
                        .apply { start(SearchEntry.Text("shirt")) }
                }
                SearchContent(
                    controller = controller,
                    thumbnails = remember { FakePipeline() },
                    onOpenMedia = { _, _ -> },
                    onClose = null,
                    onImageQuery = null,
                    origin = null,
                    autoFocus = false,
                    onOpenSettings = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Loading the visual model on this phone", substring = true)
            .assertExists()
        rule.onNodeWithText("Details").assertExists()
    }

    @Test
    fun coldModelWithNoHitsShowsLoadingAndDetailsInsteadOfRetry() {
        val coverage = SearchCoverage(100, 0, 100, 100)
        val repo =
            object : app.luma.core.data.api.SearchRepository by
                ScriptedRepository(emptyMap(), coverage) {
                override fun search(query: SearchQuery): Flow<SearchResult> = flow {
                    emit(
                        SearchResult(
                            query,
                            SearchPhase.Final,
                            emptyList(),
                            coverage,
                            partial = true,
                            unavailableReason = SearchUnavailable.RuntimeBusy,
                        )
                    )
                }
            }
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                val scope = rememberCoroutineScope()
                val controller = remember {
                    SearchController(repo, FakeSearchPeopleDirectory(), scope, EmptyCoroutineContext)
                        .apply { start(SearchEntry.Text("shirt")) }
                }
                SearchContent(
                    controller = controller,
                    thumbnails = remember { FakePipeline() },
                    onOpenMedia = { _, _ -> },
                    onClose = null,
                    onImageQuery = null,
                    origin = null,
                    autoFocus = false,
                    onOpenSettings = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Preparing visual search").assertExists()
        rule.onNodeWithText("Visual search is loading on this phone", substring = true)
            .assertExists()
        rule.onNodeWithText("Details").assertExists()
        rule.onNodeWithText("Try again").assertDoesNotExist()
    }

    @Test
    fun missingModelWithExactHitsOffersSettings() {
        var opened = false
        val coverage =
            SearchCoverage(
                total = 100,
                visualIndexed = 0,
                textIndexed = 100,
                facesIndexed = 100,
            )
        val repo =
            object : app.luma.core.data.api.SearchRepository by ScriptedRepository(emptyMap()) {
                override fun search(query: SearchQuery): Flow<SearchResult> = flow {
                    emit(
                        SearchResult(
                            query,
                            SearchPhase.Final,
                            listOf<SearchHit>(hit(1)),
                            coverage,
                            partial = true,
                            unavailableReason = SearchUnavailable.ModelMissing,
                        )
                    )
                }
            }
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                val scope = rememberCoroutineScope()
                val controller = remember {
                    SearchController(repo, FakeSearchPeopleDirectory(), scope, EmptyCoroutineContext)
                        .apply { start(SearchEntry.Text("shirt")) }
                }
                SearchContent(
                    controller = controller,
                    thumbnails = remember { FakePipeline() },
                    onOpenMedia = { _, _ -> },
                    onClose = null,
                    onImageQuery = null,
                    origin = null,
                    autoFocus = false,
                    onOpenSettings = { opened = true },
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Visual search needs a download").assertExists()
        rule.onNodeWithText("Open Settings").performClick()
        rule.runOnIdle { assertTrue(opened) }
    }
}

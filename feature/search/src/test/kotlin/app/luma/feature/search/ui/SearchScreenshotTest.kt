package app.luma.feature.search.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.core.model.MediaId
import app.luma.core.model.PersonId
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchUnavailable
import app.luma.core.model.TimeRange
import app.luma.feature.search.FakePipeline
import app.luma.feature.search.PHONE
import app.luma.feature.search.ScriptedRepository
import app.luma.feature.search.Snapshotter
import app.luma.feature.search.Themes
import app.luma.feature.search.data.FakeExploreRepository
import app.luma.feature.search.data.FakeSearchPeopleDirectory
import app.luma.feature.search.data.FakeSearchRepository
import app.luma.feature.search.data.FakeTiming
import app.luma.feature.search.data.PreviewLookup
import app.luma.feature.search.data.PreviewRef
import app.luma.feature.search.data.SampleLibrary
import app.luma.feature.search.explore.ExploreContent
import app.luma.feature.search.explore.ExploreController
import app.luma.feature.search.hit
import app.luma.feature.search.state.SearchController
import java.util.TimeZone
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.first
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Search and Explore screens (light and dark), against the fakes with instant timing so every
 * stream settles inside the paused clock. Goldens: `src/test/snapshots/search/`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class SearchScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val pipeline = FakePipeline()

    @Before
    fun utc() {
        // Sample dates are UTC midnights; chip labels format in the default zone.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @Composable
    private fun Search(
        repo: app.luma.core.data.api.SearchRepository =
            FakeSearchRepository(timing = FakeTiming.Instant),
        after: suspend SearchController.() -> Unit = {},
        setup: SearchController.() -> Unit = {},
    ) {
        val scope = rememberCoroutineScope()
        val controller = remember {
            SearchController(repo, FakeSearchPeopleDirectory(), scope, EmptyCoroutineContext)
                .apply {
                    start()
                    setup()
                }
        }
        LaunchedEffect(controller) { controller.after() }
        SearchContent(
            controller = controller,
            thumbnails = pipeline,
            onOpenMedia = { _, _ -> },
            onClose = {},
            onImageQuery = {},
            origin = null,
            autoFocus = false,
        )
    }

    @Test
    fun idle() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) snap.screen("search/idle_$theme", dark) { Search() }
    }

    @Test
    fun results_scoped() {
        // Mock 06: "Asha in a white shirt at the beach", Asha and Aug 2026 chips.
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.screen("search/results_$theme", dark) {
                Search {
                    runRecent(
                        SearchQuery(
                            text = "white shirt beach",
                            scope =
                                SearchScope(
                                    people = setOf(PersonId(SampleLibrary.ASHA)),
                                    time =
                                        TimeRange(
                                            SampleLibrary.AUG_2026,
                                            SampleLibrary.AUG_2026_END,
                                        ),
                                ),
                        )
                    )
                }
            }
        }
    }

    @Test
    fun notReady() {
        val snap = Snapshotter(rule)
        val repo = ScriptedRepository(emptyMap(), SearchCoverage(8240, 4200, 8240, 6000))
        for ((dark, theme) in Themes) {
            snap.screen("search/not_ready_$theme", dark) {
                Search(repo) { onTextChange("red umbrella") }
            }
        }
    }

    @Test
    fun noResults_withReformulations() {
        val snap = Snapshotter(rule)
        val repo =
            ScriptedRepository(
                mapOf("umbrella" to (1L..8L).map { hit(it) }, "red parasol" to listOf(hit(9)))
            )
        for ((dark, theme) in Themes) {
            snap.screen("search/no_results_$theme", dark) {
                Search(repo) { onTextChange("red umbrella") }
            }
        }
    }

    @Test
    fun describeUnavailable() {
        val snap = Snapshotter(rule)
        val repo =
            FakeSearchRepository(
                timing = FakeTiming.Instant,
                unavailable = SearchUnavailable.ModelMissing,
            )
        for ((dark, theme) in Themes) {
            snap.screen("search/model_missing_$theme", dark) {
                Search(repo) { onTextChange("receipt") }
            }
        }
    }

    @Test
    fun evidenceSheet() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.screen("search/evidence_$theme", dark) {
                Search(
                    after = {
                        showEvidence(snapshotFlow { hits }.first { it.isNotEmpty() }.first())
                    }
                ) {
                    onTextChange("asha beach")
                }
            }
        }
    }

    @Test
    fun filtersSheet() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.screen("search/filters_$theme", dark) {
                Search {
                    onTextChange("beach")
                    setAiFilter(app.luma.core.model.AiFilter.AnyAi)
                    filtersOpen = true
                }
            }
        }
    }

    @Test
    fun findSimilar() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.screen("search/similar_$theme", dark) { Search { findSimilar(MediaId(10_000L)) } }
        }
    }

    @Test
    fun explore() {
        val snap = Snapshotter(rule)
        val lookup = PreviewLookup { id -> PreviewRef(id, SampleLibrary.uri(id.value), 1L, 0) }
        for ((dark, theme) in Themes) {
            snap.screen("search/explore_$theme", dark) {
                val scope = rememberCoroutineScope()
                val c = remember {
                    ExploreController(
                            FakeExploreRepository(),
                            FakeSearchPeopleDirectory(),
                            lookup,
                            scope,
                        )
                        .apply { start() }
                }
                ExploreContent(c, pipeline, onOpenSpace = {})
            }
            snap.screen("search/explore_edit_$theme", dark) {
                val scope = rememberCoroutineScope()
                val c = remember {
                    ExploreController(
                            FakeExploreRepository(),
                            FakeSearchPeopleDirectory(),
                            lookup,
                            scope,
                        )
                        .apply {
                            start()
                            toggleEditing()
                        }
                }
                ExploreContent(c, pipeline, onOpenSpace = {})
            }
        }
    }
}

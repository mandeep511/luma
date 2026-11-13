package app.luma.feature.memories.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.core.model.MemoriesState
import app.luma.core.model.MemoryType
import app.luma.feature.memories.FakeMemoriesRepository
import app.luma.feature.memories.FakePipeline
import app.luma.feature.memories.MemoryFixtures
import app.luma.feature.memories.PHONE
import app.luma.feature.memories.Snapshotter
import app.luma.feature.memories.Themes
import app.luma.feature.memories.state.MemoriesController
import app.luma.feature.memories.state.MemoryStoryController
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Page and story, light and dark. Goldens: `src/test/snapshots/memories/`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class MemoriesScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val pipeline = FakePipeline()

    @Composable
    private fun Page(feed: MemoriesState = MemoriesState.Ready) {
        val scope = rememberCoroutineScope()
        val cards =
            when (feed) {
                MemoriesState.Ready ->
                    listOf(
                        MemoryFixtures.card(),
                        MemoryFixtures.card(
                            id = "person:7",
                            type = MemoryType.PersonOverYears,
                            title = "Asha",
                            anchorYear = null,
                            years = listOf(2025, 2016),
                            count = 34,
                        ),
                        MemoryFixtures.card(
                            id = "recent_week:2026-11-14",
                            type = MemoryType.RecentWeek,
                            title = "This week",
                            anchorYear = null,
                            years = listOf(2026),
                            count = 18,
                        ),
                    )
                MemoriesState.Empty,
                MemoriesState.Disabled,
                MemoriesState.NotReady -> emptyList()
            }
        val repo =
            remember(feed) {
                FakeMemoriesRepository(
                    feed = MemoryFixtures.feed(cards = cards, state = feed),
                    story = MemoryFixtures.story(),
                )
            }
        val controller =
            remember(repo) {
                MemoriesController(repo, MutableStateFlow(true), {}, scope).apply { start() }
            }
        LaunchedEffect(controller) { controller.refresh() }
        MemoriesContent(
            controller = controller,
            thumbnails = pipeline,
            onBack = {},
            onOpenStory = { _, _ -> },
            onOpenPerson = {},
            onOpenAll = {},
        )
    }

    @Composable
    private fun Story() {
        val scope = rememberCoroutineScope()
        val repo = remember { FakeMemoriesRepository() }
        val controller =
            remember(repo) {
                MemoryStoryController(repo, scope).apply {
                    start(app.luma.core.model.MemoryId("on_this_day:2026-11-14"))
                }
            }
        MemoriesStoryContent(
            controller = controller,
            thumbnails = pipeline,
            origin = null,
            onBack = {},
            onOpenAll = {},
        )
    }

    @Composable
    private fun Person() {
        val scope = rememberCoroutineScope()
        val repo = remember {
            FakeMemoriesRepository(
                story =
                    MemoryFixtures.story(
                        card =
                            MemoryFixtures.card(
                                id = "person:7",
                                type = MemoryType.PersonOverYears,
                                title = "Asha",
                                anchorYear = null,
                                years = listOf(2025, 2019, 2016),
                                count = 34,
                            ),
                        items =
                            listOf(
                                MemoryFixtures.item(0, MemoryFixtures.day(2025, 3, 2)),
                                MemoryFixtures.item(1, MemoryFixtures.day(2019, 8, 14)),
                                MemoryFixtures.item(2, MemoryFixtures.day(2016, 12, 24)),
                            ),
                    )
            )
        }
        val controller =
            remember(repo) {
                MemoryStoryController(repo, scope).apply {
                    start(app.luma.core.model.MemoryId("person:7"))
                }
            }
        MemoriesPersonContent(
            controller = controller,
            thumbnails = pipeline,
            onBack = {},
            onOpenItem = { _, _ -> },
            onOpenPeople = {},
        )
    }

    @Composable
    private fun Notice() {
        val scope = rememberCoroutineScope()
        val repo = remember { FakeMemoriesRepository() }
        val controller =
            remember(repo) {
                MemoriesController(repo, MutableStateFlow(true), {}, scope).apply { start() }
            }
        MemoriesContent(
            controller = controller,
            thumbnails = pipeline,
            onBack = {},
            onOpenStory = { _, _ -> },
            onOpenPerson = {},
            onOpenAll = {},
            notice = true,
        )
    }

    @Composable
    private fun Settings() {
        val scope = rememberCoroutineScope()
        val repo = remember { FakeMemoriesRepository() }
        val controller =
            remember(repo) {
                MemoriesController(repo, MutableStateFlow(true), {}, scope).apply { start() }
            }
        MemorySettingsSheet(
            visible = true,
            controller = controller,
            onDismiss = {},
            onHow = {},
            onOpenReminders = {},
            onOpenPeople = {},
        )
    }

    @Test
    fun page() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) snap.screen("memories/page_$theme", dark) { Page() }
    }

    @Test
    fun story() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) snap.screen("memories/story_$theme", dark) { Story() }
    }

    @Test
    fun person() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) snap.screen("memories/person_$theme", dark) { Person() }
    }

    @Test
    fun settings() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) snap.screen("memories/settings_$theme", dark) { Settings() }
    }

    @Test
    fun neutralNotice() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) snap.screen("memories/neutral_$theme", dark) { Notice() }
    }

    @Test
    fun empty() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.screen("memories/empty_$theme", dark) { Page(MemoriesState.Empty) }
        }
    }

    @Test
    fun disabled() {
        val snap = Snapshotter(rule)
        snap.screen("memories/disabled_dark", true) { Page(MemoriesState.Disabled) }
    }
}

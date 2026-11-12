package app.luma.feature.search.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import app.luma.core.model.PersonId
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchSuggestion
import app.luma.core.model.SuggestionKind
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.PHONE
import app.luma.feature.search.ScriptedRepository
import app.luma.feature.search.data.FakeSearchPeopleDirectory
import app.luma.feature.search.state.SearchController
import kotlin.coroutines.EmptyCoroutineContext
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression for the suggestion row's keys: identity comes from the suggestion, never from its
 * display label. Two people named Sam (or two recents with the same text) must render, not throw a
 * duplicate-key `IllegalArgumentException` at measure time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = PHONE)
class SuggestionRowTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun sameLabelSuggestionsRenderWithTheirOwnKeys() {
        val suggestions =
            listOf(
                SearchSuggestion(
                    SuggestionKind.Person,
                    "Sam",
                    SearchQuery(scope = SearchScope(people = setOf(PersonId(1)))),
                    id = "person:1",
                ),
                SearchSuggestion(
                    SuggestionKind.Person,
                    "Sam",
                    SearchQuery(scope = SearchScope(people = setOf(PersonId(2)))),
                    id = "person:2",
                ),
            )
        val repo =
            ScriptedRepository(
                answers = mapOf("sa" to emptyList()),
                suggestionsFor = { prefix ->
                    if (prefix.startsWith("sa", ignoreCase = true)) suggestions else emptyList()
                },
            )
        lateinit var captured: SearchController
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
                        .apply { start() }
                }
                captured = controller
                ScopeRow(controller)
            }
        }
        rule.waitForIdle()
        rule.runOnUiThread { captured.onTextChange("sa") }
        rule.waitUntil(5_000) { captured.suggestions.size == 2 }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        rule.onAllNodesWithText("Sam").assertCountEquals(2)
    }
}

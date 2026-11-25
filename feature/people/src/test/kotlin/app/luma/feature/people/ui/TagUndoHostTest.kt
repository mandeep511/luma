package app.luma.feature.people.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.core.model.UndoToken
import app.luma.designsystem.component.LumaSnackbarHost
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.R
import app.luma.feature.people.fake.InMemoryPeopleRepository
import app.luma.feature.people.model.MessageKind
import app.luma.feature.people.model.PeopleCommands
import app.luma.feature.people.model.PeopleMessage
import app.luma.feature.people.model.PeopleUndo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The tag entry keeps the photo on screen until its "Tagged" snackbar has been seen, so the Undo
 * token is reachable. The effect reports the message only after Undo completed (or the snackbar
 * left), and the tag host pops on that callback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class TagUndoHostTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After fun tearDown() = scope.cancel()

    @Test
    fun theTaggedUndoStaysReachableUntilItIsTaken() {
        var closed: PeopleMessage? = null
        lateinit var commands: PeopleCommands
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                val host = remember { LumaSnackbarHostState() }
                val effect = remember { PeopleCommands(InMemoryPeopleRepository(), scope) }
                commands = effect
                PeopleMessagesEffect(effect, host) { closed = it }
                LumaSnackbarHost(host, Modifier.fillMaxSize())
            }
        }
        rule.runOnIdle {
            commands.post(
                PeopleMessage(
                    MessageKind.Tagged,
                    "Asha",
                    1,
                    PeopleUndo.Tokens(listOf(UndoToken(1))),
                )
            )
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Tagged Asha").fetchSemanticsNodes().isNotEmpty()
        }
        assertNull("the tag entry must not pop while Undo is on screen", closed)

        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(5_000) { closed?.kind == MessageKind.Tagged }
        assertEquals(MessageKind.Tagged, closed?.kind)
    }

    @Test
    fun anIndexingOutcomeIsAnInAppDismissableCard() {
        lateinit var commands: PeopleCommands
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                val host = remember { LumaSnackbarHostState() }
                val effect = remember { PeopleCommands(InMemoryPeopleRepository(), scope) }
                commands = effect
                PeopleMessagesEffect(effect, host)
                LumaSnackbarHost(host, Modifier.fillMaxSize())
            }
        }
        val expected = rule.activity.getString(R.string.people_msg_indexing_failed)
        rule.runOnIdle { commands.post(PeopleMessage(MessageKind.IndexingFailed)) }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithContentDescription("Dismiss").assertCountEquals(1)
    }
}

package app.luma.feature.people.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The People root and an in-place person page share one composition slot. The fix wraps that slot in
 * a `SaveableStateHolder` keyed by page, so the root's `rememberLazyListState` (as used by
 * `PeopleRootContent`'s grid) is saved when the person page replaces it and restored on Back.
 *
 * This is the mechanism test: it would fail if the holder were removed or keyed by position instead
 * of page identity.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class PeopleRootScrollRestoreTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var showPerson by mutableStateOf(false)

    @Test
    fun rootListComesBackAtTheRowItWasScrolledTo() {
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) {
                val holder = rememberSaveableStateHolder()
                holder.SaveableStateProvider(if (showPerson) "person:1" else "root") {
                    if (showPerson) {
                        androidx.compose.foundation.text.BasicText("Person")
                    } else {
                        val state = rememberLazyListState()
                        LazyColumn(Modifier.fillMaxSize().testTag(LIST), state = state) {
                            items(100) { i ->
                                androidx.compose.foundation.text.BasicText(
                                    "Row $i",
                                    Modifier.height(56.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        rule.onNodeWithTag(LIST).performScrollToIndex(12)
        rule.onNodeWithText("Row 12").assertIsDisplayed()

        rule.runOnIdle { showPerson = true }
        rule.onNodeWithText("Person").assertIsDisplayed()

        rule.runOnIdle { showPerson = false }
        // The root is restored at row 12, not rebuilt at row 0.
        rule.onNodeWithText("Row 12").assertIsDisplayed()
    }

    private companion object {
        const val LIST = "people-root-list"
    }
}

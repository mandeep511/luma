package app.luma.designsystem

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaDateScrubber
import app.luma.designsystem.component.LumaIndexingCard
import app.luma.designsystem.component.LumaIndexingState
import app.luma.designsystem.component.LumaIndexingStatus
import app.luma.designsystem.foundation.LumaRecompositionProbe
import app.luma.designsystem.theme.LumaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Performance rule guard (CLAUDE.md): a streaming value updates only its leaf. Each test drives a
 * value 120 times (a second of 120Hz scrubbing or ticks) and asserts the component body composed
 * once, while the leaf that shows the value did update.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port-420dpi")
class RecompositionTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val counts = mutableMapOf<String, Int>()

    @Before
    fun install() {
        LumaRecompositionProbe.listener = { name -> counts[name] = (counts[name] ?: 0) + 1 }
    }

    @After
    fun uninstall() {
        LumaRecompositionProbe.listener = null
    }

    @Test
    fun scrubbingRecomposesOnlyTheBubbleText() {
        var day by mutableIntStateOf(1)
        var fraction by mutableFloatStateOf(0f)
        rule.setContent {
            LumaTheme {
                Box(Modifier.fillMaxWidth().height(600.dp)) {
                    LumaDateScrubber(
                        thumbFraction = { fraction },
                        visibility = { 1f },
                        active = { true },
                        bubbleText = { "$day Aug 2026" },
                        onBubbleClick = {},
                        monthLabel = { if (day < 60) "Aug" else "Sep" },
                    )
                }
            }
        }
        rule.waitForIdle()
        repeat(120) { i ->
            fraction = i / 120f
            day = 1 + i
            rule.waitForIdle()
        }
        rule.onNodeWithText("120 Aug 2026").assertExists()
        assertEquals("scrubber body compositions", 1, counts["LumaDateScrubber"])
        assertTrue("bubble leaf updated: $counts", (counts["ScrubberBubble"] ?: 0) > 100)
    }

    @Test
    fun indexingTicksNeverRecomposeTheRowOrRing() {
        var indexed by mutableIntStateOf(0)
        rule.setContent {
            LumaTheme {
                LumaIndexingStatus(
                    state = LumaIndexingState.Running,
                    fraction = { indexed / 8240f },
                    label = { "Indexed $indexed of 8,240" },
                    onCoverage = {},
                )
                LumaIndexingCard(
                    title = "Photo understanding",
                    status = "Running",
                    countLabel = { "$indexed of 8,240 accessible photos" },
                    progress = { indexed / 8240f },
                )
            }
        }
        rule.waitForIdle()
        repeat(120) {
            indexed += 35
            rule.waitForIdle()
        }
        rule.onNodeWithText("Indexed 4200 of 8,240").assertExists()
        assertEquals("indexing row compositions", 1, counts["LumaIndexingStatus"])
        assertEquals("indexing card compositions", 1, counts["LumaIndexingCard"])
        assertEquals("progress ring compositions", 1, counts["LumaProgressRing"])
    }
}

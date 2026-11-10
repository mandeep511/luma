package app.luma.designsystem

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaBatteryThreshold
import app.luma.designsystem.component.LumaCheckSequence
import app.luma.designsystem.component.LumaCheckSequenceState
import app.luma.designsystem.component.LumaCheckStatus
import app.luma.designsystem.component.LumaDockOrientation
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaReadinessHeader
import app.luma.designsystem.component.LumaRingSeries
import app.luma.designsystem.component.LumaRootDock
import app.luma.designsystem.component.LumaSettingRow
import app.luma.designsystem.component.LumaSettingSwitchRow
import app.luma.designsystem.component.LumaSparkline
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
 * Behaviour and recomposition guards for the rail, settings components and charts: streaming values
 * update only their leaf or draw (CLAUDE.md performance rules).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w915dp-h412dp-land-420dpi")
class NewComponentsTest {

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
    fun railSelectsDestinationsAsTabs() {
        var selected by mutableIntStateOf(0)
        rule.setContent {
            LumaTheme {
                LumaRootDock(
                    selectedIndex = selected,
                    onSelect = { selected = it },
                    onSearch = {},
                    orientation = LumaDockOrientation.Vertical,
                )
            }
        }
        rule
            .onNodeWithText("Folders")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .performClick()
        rule.waitForIdle()
        assertEquals(1, selected)
        rule.onNodeWithContentDescription("Search").assertExists()
    }

    @Test
    fun liveSubtitleRecomposesOnlyItsLeaf() {
        var n by mutableIntStateOf(0)
        var changed by mutableStateOf(false)
        rule.setContent {
            LumaTheme {
                LumaSettingRow(
                    label = "Photos per row",
                    liveSubtitle = { "$n per row" },
                    changed = { changed },
                    onClick = {},
                )
            }
        }
        rule.waitForIdle()
        repeat(60) {
            n++
            changed = it % 2 == 0
            rule.waitForIdle()
        }
        rule.onNodeWithText("60 per row").assertExists()
        assertEquals("row body compositions", 1, counts["LumaSettingRow"])
        assertTrue("subtitle leaf updated: $counts", (counts["LumaSettingSubtitle"] ?: 0) > 50)
    }

    @Test
    fun switchRowTogglesAsOneSwitchNode() {
        var on by mutableStateOf(true)
        rule.setContent {
            LumaTheme {
                LumaSettingSwitchRow(label = "Haptics", checked = on, onCheckedChange = { on = it })
            }
        }
        val row = rule.onNodeWithText("Haptics", useUnmergedTree = false)
        row.assertIsOn().performClick()
        rule.waitForIdle()
        assertEquals(false, on)
        row.assertIsOff()
    }

    @Test
    fun batteryThresholdHasSliderSemanticsAndCommitsDetents() {
        var value by mutableIntStateOf(50)
        var finished = -1
        rule.setContent {
            LumaTheme {
                LumaBatteryThreshold(
                    value = value,
                    onValueChange = { value = it },
                    onValueChangeFinished = { finished = it },
                    charge = { 78 },
                )
            }
        }
        val node = rule.onNodeWithContentDescription("On battery, keep going above")
        node.assert(
            SemanticsMatcher("range 20..90, 6 steps") {
                val info = it.config[SemanticsProperties.ProgressBarRangeInfo]
                info.range == 20f..90f && info.steps == 6 && info.current == 50f
            }
        )
        node.performSemanticsAction(SemanticsActions.SetProgress) { it(73f) }
        rule.waitForIdle()
        assertEquals(70, value)
        assertEquals(70, finished)
    }

    @Test
    fun checkSequenceUpdatesOneStepInPlace() {
        val state =
            LumaCheckSequenceState(listOf("Reaching host", "Checking the key", "Checking balance"))
        rule.setContent { LumaTheme { LumaCheckSequence(state) } }
        rule.waitForIdle()
        val before = counts["LumaCheckStep"] ?: 0
        rule.runOnUiThread {
            state.steps[1].status = LumaCheckStatus.Pass
            state.steps[1].text = "Key accepted"
        }
        rule.waitForIdle()
        rule.onNodeWithText("Key accepted").assertExists()
        assertEquals("only the changed step recomposed", before + 1, counts["LumaCheckStep"])
    }

    @Test
    fun readinessTicksNeverRecomposeTheHeader() {
        var done by mutableIntStateOf(0)
        rule.setContent {
            LumaTheme {
                LumaReadinessHeader(
                    title = "Search is ready",
                    progress = { done / 1000f },
                    countLine = { "$done of 1,000 photos understood" },
                    stateLine = { "${1000 - done} left" },
                )
            }
        }
        rule.waitForIdle()
        repeat(100) {
            done += 5
            rule.waitForIdle()
        }
        rule.onNodeWithText("500 of 1,000 photos understood").assertExists()
        assertEquals(1, counts["LumaReadinessHeader"])
    }

    @Test
    fun sparklineCommitsRedrawWithoutRecomposition() {
        val series = LumaRingSeries(60)
        rule.setContent {
            LumaTheme {
                Column {
                    LumaSparkline(series, Modifier.fillMaxWidth().height(36.dp))
                }
            }
        }
        rule.waitForIdle()
        repeat(120) { i ->
            rule.runOnUiThread {
                series.push((i % 7).toFloat())
                series.commit()
            }
            rule.waitForIdle()
        }
        assertEquals(60, series.size)
        assertEquals(1, counts["LumaSparkline"])
    }

    @Test
    fun hiddenTileKeepsItsSemanticsAndClick() {
        var clicks = 0
        rule.setContent {
            LumaTheme {
                val hidden = remember { { true } }
                LumaMediaTile(
                    painter = null,
                    onClick = { clicks++ },
                    contentDescription = "Photo",
                    hidden = hidden,
                    modifier = Modifier.height(120.dp),
                )
            }
        }
        rule.onNodeWithContentDescription("Photo").performClick()
        assertEquals(1, clicks)
    }
}

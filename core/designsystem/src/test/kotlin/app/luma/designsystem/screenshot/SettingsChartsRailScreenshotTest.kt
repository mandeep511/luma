package app.luma.designsystem.screenshot

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaAiHairline
import app.luma.designsystem.component.LumaAiThinkingSparkle
import app.luma.designsystem.component.LumaBarSeries
import app.luma.designsystem.component.LumaBatteryThreshold
import app.luma.designsystem.component.LumaCheckSequence
import app.luma.designsystem.component.LumaCheckSequenceState
import app.luma.designsystem.component.LumaCheckStatus
import app.luma.designsystem.component.LumaDockOrientation
import app.luma.designsystem.component.LumaGridDensityPicker
import app.luma.designsystem.component.LumaHistogram
import app.luma.designsystem.component.LumaLaneSeries
import app.luma.designsystem.component.LumaLaneTimeline
import app.luma.designsystem.component.LumaMoreSection
import app.luma.designsystem.component.LumaPromiseHeader
import app.luma.designsystem.component.LumaPromiseLine
import app.luma.designsystem.component.LumaReadinessHeader
import app.luma.designsystem.component.LumaReferenceSlot
import app.luma.designsystem.component.LumaReferenceSlots
import app.luma.designsystem.component.LumaRemovableRow
import app.luma.designsystem.component.LumaReorderRow
import app.luma.designsystem.component.LumaReturnPill
import app.luma.designsystem.component.LumaRingSeries
import app.luma.designsystem.component.LumaRootDock
import app.luma.designsystem.component.LumaRouteSummary
import app.luma.designsystem.component.LumaSegmentedNote
import app.luma.designsystem.component.LumaSentenceValue
import app.luma.designsystem.component.LumaSettingLinkRow
import app.luma.designsystem.component.LumaSettingRow
import app.luma.designsystem.component.LumaSettingSwitchRow
import app.luma.designsystem.component.LumaSettingsFootnote
import app.luma.designsystem.component.LumaSettingsSearchEmpty
import app.luma.designsystem.component.LumaSettingsSearchResult
import app.luma.designsystem.component.LumaSettingsSection
import app.luma.designsystem.component.LumaSparkline
import app.luma.designsystem.component.LumaSpendSentence
import app.luma.designsystem.component.LumaStatusDot
import app.luma.designsystem.component.LumaThemeChoice
import app.luma.designsystem.component.LumaThemePicker
import app.luma.designsystem.component.lumaMatchHighlight
import app.luma.designsystem.component.rememberLumaReorderState
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Goldens for the navigation rail, the settings components, AI motion and chart primitives. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = TALL)
class SettingsChartsRailScreenshotTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun sheets() {
        val snap = Snapshotter(rule)
        for ((dark, theme) in Themes) {
            snap.shot("adaptive/rail_$theme", dark) { RailStates() }
            snap.shot("settings/rows_$theme", dark) { SettingRows() }
            snap.shot("settings/controls_$theme", dark) { SettingControls() }
            snap.shot("settings/async_$theme", dark) { SettingAsync() }
            snap.shot("motion/ai_$theme", dark) { AiMotion() }
            snap.shot("charts/primitives_$theme", dark) { Charts() }
        }
    }
}

@Composable
private fun RailStates() {
    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        LumaRootDock(0, {}, {}, orientation = LumaDockOrientation.Vertical)
        LumaRootDock(2, {}, {}, orientation = LumaDockOrientation.Vertical)
    }
}

@Composable
private fun SettingRows() {
    Column(Modifier.fillMaxWidth()) {
        LumaSettingsSection("Appearance")
        LumaSettingRow(
            "Theme",
            subtitle = "Match Android",
            leadingIcon = LumaIcons.Image,
            changed = { true },
            onClick = {},
        )
        LumaSettingSwitchRow("Haptics", checked = true, onCheckedChange = {})
        LumaSettingSwitchRow(
            "Only while charging",
            checked = false,
            onCheckedChange = {},
            subtitle = "Waits for a charger",
            enabled = false,
        )
        LumaSettingLinkRow("Sources", onClick = {}, subtitle = "3 sources")
        LumaSettingLinkRow("Photo access", onClick = {}, externalLabel = "Manage access")
        LumaSettingRow("Delete diagnostics data", danger = true, subtitle = "2.1 MB", onClick = {})
        LumaMoreSection(
            "Fine-tuning",
            expanded = false,
            onToggle = {},
            countLabel = "3 settings",
            changed = { true },
        )
        LumaRemovableRow("DCIM/Camera", onRemove = {}, supporting = "Internal storage")
        LumaRouteSummary(
            LumaIcons.Phone,
            "This phone first",
            "Free and private. About 3 minutes each.",
        )
        LumaSettingsFootnote("Text size follows your Android display settings.")
        val colors = LumaTheme.colors
        val label =
            remember(colors) {
                lumaMatchHighlight("On battery, keep going above", intArrayOf(3, 10), colors)
            }
        LumaSettingsSearchResult(
            "AI & search › Photo understanding",
            label,
            onClick = {},
            value = "Above 50%",
        )
        LumaSettingsSearchResult(
            "Appearance",
            remember(colors) { lumaMatchHighlight("Haptics", intArrayOf(0, 3), colors) },
            onClick = {},
            switchChecked = true,
            onSwitchChange = {},
        )
        LumaReturnPill("Back to Search", onClick = {})
    }
}

@Composable
private fun SettingControls() {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LumaThemePicker(LumaThemeChoice.MatchSystem, onSelect = {})
        LumaGridDensityPicker(listOf(2, 3, 4, 5), 1, {}, listOf("2", "3", "4", "5"))
        LumaBatteryThreshold(
            value = 50,
            onValueChange = {},
            onValueChangeFinished = {},
            charge = { 78 },
        )
        LumaBatteryThreshold(
            value = 30,
            onValueChange = {},
            onValueChangeFinished = {},
            enabled = false,
        )
        LumaSegmentedNote(
            listOf("OpenAI-compatible", "OpenRouter", "Gemini"),
            1,
            {},
            note = "Uses the OpenRouter Images API.",
            linkLabel = "OpenRouter image docs",
            onLink = {},
        )
        LumaSpendSentence(
            caption = { "$0.84 spent this month · resets 1 Nov" },
            spent = { 0.17f },
        ) {
            LumaSentenceValue("Ask me before a preview costs more than", "$0.25", {}, suffix = ".")
            LumaSentenceValue("Stop for the month at", "$5.00", {}, suffix = ".")
        }
    }
}

@Composable
private fun SettingAsync() {
    val state = remember {
        LumaCheckSequenceState(
                listOf(
                    "Reaching openrouter.ai",
                    "Checking the key",
                    "Checking your balance",
                    "Checking what it can do",
                )
            )
            .apply {
                steps[0].status = LumaCheckStatus.Pass
                steps[0].text = "Reached openrouter.ai"
                steps[1].status = LumaCheckStatus.Fail
                steps[1].text = "Key rejected"
                steps[1].detail = "Paste the key again, or make a new one with the provider."
                steps[2].status = LumaCheckStatus.Warn
                steps[2].text = "$0.40 remaining"
            }
    }
    val reorder = rememberLumaReorderState { _, _ -> }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LumaReadinessHeader(
            "Search is ready",
            { 0.62f },
            { "48,210 of 48,522 photos understood" },
            { "312 left" },
        )
        LumaCheckSequence(state)
        LumaReorderRow(
            1,
            "OpenRouter",
            "gemini-3.1-flash-image · Ready",
            LumaStatusDot.Ready,
            reorder,
            "or",
            0,
            0,
            2,
        )
        LumaReorderRow(
            2,
            "Home server",
            "192.168.1.20:8188 · Offline now",
            LumaStatusDot.Off,
            reorder,
            "lan",
            1,
            0,
            2,
            tag = "not encrypted",
        )
        LumaReorderRow(
            3,
            "Gemini",
            "Key rejected · tap to fix",
            LumaStatusDot.Problem,
            reorder,
            "g",
            2,
            0,
            2,
        )
        LumaReorderRow(
            4,
            "This phone",
            "Can't make previews",
            LumaStatusDot.Unavailable,
            reorder,
            "phone",
            3,
            0,
            2,
            movable = false,
        )
        LumaReferenceSlots {
            LumaReferenceSlot(null, "Full body", "Optional", Modifier.weight(1f), onAdd = {})
            LumaReferenceSlot(null, "Face close-up", "Optional", Modifier.weight(1f), onAdd = {})
            LumaReferenceSlot(null, "Second angle", "Optional", Modifier.weight(1f), onAdd = {})
        }
        LumaPromiseHeader(
            "Your photos stay on this phone.",
            "Gallery goes online only for three things you start yourself:",
            listOf(
                LumaPromiseLine(
                    LumaIcons.Sparkle,
                    "Previews you ask for",
                    "Sent to the provider you choose",
                ),
                LumaPromiseLine(
                    LumaIcons.Download,
                    "Models you download",
                    "They never send anything back",
                ),
            ),
        )
        LumaSettingsSearchEmpty(
            "No setting matches “wifi”",
            "Try a simpler word, like one of these.",
            listOf("battery", "dark", "storage"),
            {},
        )
    }
}

@Composable
private fun AiMotion() {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LumaAiThinkingSparkle(thinking = false, size = 40.dp)
            LumaAiThinkingSparkle(thinking = true, size = 40.dp)
        }
        LumaAiHairline(progress = { 0.4f }, modifier = Modifier.width(300.dp))
    }
}

@Composable
private fun Charts() {
    val ring = remember {
        LumaRingSeries(60).apply {
            repeat(60) { push(((it * 37) % 11).toFloat()) }
            commit()
        }
    }
    val bars = remember {
        LumaBarSeries(40).apply {
            for (i in 0 until 40) set(i, (if (i < 20) i * 3f else (40 - i) * 1.5f))
            deadline = 24f
            p50 = 10f
            p95 = 22f
            p99 = 30f
            commit()
        }
    }
    val lanes = remember {
        LumaLaneSeries(64).apply {
            for (i in 0 until 24) add(i % 6, i % 5, i * 400L, 300f)
            addPreemption(2, 6_000L)
            commit(10_000L)
        }
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LumaSparkline(ring, Modifier.size(150.dp, 36.dp), target = 5f)
        LumaHistogram(bars, Modifier.fillMaxWidth().height(120.dp))
        LumaLaneTimeline(
            lanes,
            listOf("gpu", "npu", "cpu-big", "cpu-little", "decode", "net"),
            windowMillis = 10_000L,
        )
    }
}

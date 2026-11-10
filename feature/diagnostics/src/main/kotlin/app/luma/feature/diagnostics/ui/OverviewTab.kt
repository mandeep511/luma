package app.luma.feature.diagnostics.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.MeterData
import app.luma.feature.diagnostics.state.DiagnosticsState

/** One section of a tab: a stable key and content type, so the list recycles and skips cleanly. */
internal fun LazyListScope.section(
    key: String,
    title: String,
    meta: String = "",
    content: @Composable () -> Unit,
) {
    item(key = key, contentType = "section") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            SectionHeader(title, meta = meta)
            content()
        }
    }
}

/** Overview tab (diagnostics.md section 4.1). Every slot below reads only its own state field. */
internal fun LazyListScope.overviewTab(state: DiagnosticsState, onChangeLevel: () -> Unit) {
    section("ov.hero", "Missed frames") { HeroSlot(state, onChangeLevel) }
    section("ov.screens", "Frame overrun by screen", "ms past the deadline") { ScreensSlot(state) }
    section("ov.startup", "Startup", "p95, target line marked") { StartupSlot(state) }
    section("ov.memory", "Memory") { MemorySlot(state) }
    section("ov.thermal", "Thermal and battery") { ThermalSlot(state) }
    section("ov.indexing", "Indexing") { IndexingSlot(state) }
    section("ov.exits", "Exits, 7 days") { ExitTilesSlot(state) }
    item(key = "ov.footer", contentType = "footer") { FooterSlot(state, onChangeLevel) }
}

@Composable
private fun HeroSlot(state: DiagnosticsState, onChangeLevel: () -> Unit) {
    val d = state.hero
    if (d.gate != Gate.Open) {
        GateNotice(d.gate, onChangeLevel = onChangeLevel)
        return
    }
    Column {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HeroNumber(d.valueText)
            Sparkline(
                d.spark,
                Modifier.weight(1f),
                description = "Missed frame trend",
                height = 36.dp,
            )
        }
        LumaText(
            d.caption,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        if (d.partial) CaptionLeaf("Few frames so far, treat as approximate")
        StatusMark(d.status, Modifier.padding(top = 4.dp))
        MeterBar(
            MeterData("Missed frames", d.valueText, d.meterRatio, tick = 0.5f, status = d.status),
            Modifier.padding(top = 8.dp, bottom = 12.dp),
        )
        TileGrid(d.tiles)
    }
}

@Composable
private fun ScreensSlot(state: DiagnosticsState) {
    DataTable(state.screens)
}

@Composable
private fun StartupSlot(state: DiagnosticsState) {
    val d = state.startup
    if (d.gate != Gate.Open) {
        GateNotice(d.gate)
        return
    }
    Column {
        d.bars.forEach { RangeBarRow(it) }
        Spacer(Modifier.height(8.dp))
        TileGrid(d.tiles)
    }
}

@Composable
private fun MemorySlot(state: DiagnosticsState) {
    val d = state.memory
    if (d.gate != Gate.Open) {
        GateNotice(d.gate)
        return
    }
    Column {
        if (d.stack.isNotEmpty()) {
            StackBar(d.stack)
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                d.stack.forEach { CaptionLeaf("${it.label} ${it.valueText}") }
            }
        }
        d.pss?.let { MeterRow(it, Modifier.padding(top = 8.dp)) }
        d.ml?.let { MeterRow(it) }
        if (d.lmk.isNotEmpty()) CaptionLeaf(d.lmk)
    }
}

@Composable
private fun ThermalSlot(state: DiagnosticsState) {
    val d = state.thermal
    if (d.gate != Gate.Open) {
        GateNotice(d.gate)
        return
    }
    Column {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HeroNumber(d.valueText)
            Column(Modifier.weight(1f)) {
                CaptionLeaf(d.zoneText)
                Sparkline(d.series, description = "Thermal headroom, last minute", height = 40.dp)
            }
        }
        Spacer(Modifier.height(12.dp))
        TileGrid(d.tiles)
    }
}

@Composable
private fun IndexingSlot(state: DiagnosticsState) {
    val d = state.indexing
    if (d.gate != Gate.Open) {
        GateNotice(d.gate)
        return
    }
    Column {
        d.meters.forEach { MeterRow(it) }
        LumaText(
            d.statusLine,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
    }
}

@Composable
private fun ExitTilesSlot(state: DiagnosticsState) {
    val tiles = state.exitTiles
    if (tiles.isEmpty()) GateNotice(Gate.NoData) else TileGrid(tiles)
}

@Composable
private fun FooterSlot(state: DiagnosticsState, onChangeLevel: () -> Unit) {
    val f = state.footer
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            CaptionLeaf(f.levelText)
            CaptionLeaf(f.bytesText)
        }
        LumaButton(
            DiagCopy.CHANGE,
            onChangeLevel,
            style = LumaButtonStyle.Secondary,
            size = LumaButtonSize.Compact,
        )
    }
}

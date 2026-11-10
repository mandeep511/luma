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
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.state.DiagnosticsState

/** Media tab (diagnostics.md section 4.3). */
internal fun LazyListScope.mediaTab(state: DiagnosticsState) {
    section("md.tiers", "Where thumbnails come from") { TiersSlot(state) }
    section("md.decode", "Decode time by format", "p95 bar, p50 tick") { DecodeSlot(state) }
    section("md.queue", "Queue by priority") { QueueSlot(state) }
    section("md.caches", "Caches") { CachesSlot(state) }
    section("md.db", "Slowest statements", "p95") { DatabaseSlot(state) }
    section("md.sync", "Library sync") { SyncSlot(state) }
}

@Composable
private fun TiersSlot(state: DiagnosticsState) {
    val d = state.tiers
    if (d.gate != Gate.Open) {
        GateNotice(d.gate)
        return
    }
    Column {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HeroNumber(d.heroText)
            Sparkline(
                d.spark,
                Modifier.weight(1f),
                description = "Served without decoding, trend",
                height = 36.dp,
            )
        }
        LumaText(
            d.heroCaption,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        Spacer(Modifier.height(12.dp))
        StackBar(d.segs)
        d.segs.chunked(2).forEach { row ->
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { CaptionLeaf("${it.label} ${it.valueText}", Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun DecodeSlot(state: DiagnosticsState) {
    val d = state.decode
    if (d.gate != Gate.Open) {
        GateNotice(d.gate)
        return
    }
    Column { d.bars.forEach { RangeBarRow(it) } }
}

@Composable
private fun QueueSlot(state: DiagnosticsState) {
    val d = state.queue
    if (d.gate != Gate.Open) GateNotice(d.gate) else DataTable(d.table)
}

@Composable
private fun CachesSlot(state: DiagnosticsState) {
    val d = state.caches
    if (d.gate != Gate.Open) {
        GateNotice(d.gate)
        return
    }
    Column { d.meters.forEach { MeterRow(it) } }
}

@Composable
private fun DatabaseSlot(state: DiagnosticsState) {
    val bars = state.dbBars
    val tiles = state.dbTiles
    if (bars.gate != Gate.Open) {
        GateNotice(bars.gate)
        return
    }
    Column {
        bars.bars.forEach { RangeBarRow(it) }
        Spacer(Modifier.height(12.dp))
        TileGrid(tiles.tiles)
    }
}

@Composable
private fun SyncSlot(state: DiagnosticsState) {
    val tiles = state.syncTiles
    val walk = state.syncWalk
    if (tiles.gate != Gate.Open) {
        GateNotice(tiles.gate)
        return
    }
    Column {
        TileGrid(tiles.tiles)
        Spacer(Modifier.height(12.dp))
        DataTable(walk.table)
    }
}

package app.luma.feature.diagnostics.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.diagnostics.data.Fmt
import app.luma.feature.diagnostics.data.FramesBuilder
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.RangeId
import app.luma.feature.diagnostics.model.TableData
import app.luma.feature.diagnostics.state.DiagnosticsController
import app.luma.feature.diagnostics.state.DiagnosticsState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

private const val SLOT_DIST = "fr.dist"

/** Frames tab (diagnostics.md section 4.2). */
internal fun LazyListScope.framesTab(
    state: DiagnosticsState,
    controller: DiagnosticsController,
    onChangeLevel: () -> Unit,
) {
    item(key = "fr.filters", contentType = "filters") { FilterRows(state, controller) }
    section("fr.strip", "Frame strip", "last 600 frames") { StripSlot(state, controller) }
    section("fr.dist", "Frame time", "bars are frames, right of the line missed") {
        DistributionSlot(state, controller, onChangeLevel)
    }
    section("fr.multiples", "p95 by interaction", "same scale, 2 to 14 ms") { MultiplesSlot(state) }
    section("fr.phases", "Janky frame phases") { PhasesSlot(state, onChangeLevel) }
}

@Composable
private fun FilterRows(state: DiagnosticsState, controller: DiagnosticsController) {
    val screen = state.frameScreen
    val mode = state.frameMode
    Column(Modifier.padding(top = 4.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaFilterChip("All screens", screen == null, { controller.setFrameFilter(null, mode) })
            for (s in FramesBuilder.Screens) {
                LumaFilterChip(
                    s,
                    screen == s,
                    { controller.setFrameFilter(if (screen == s) null else s, mode) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaFilterChip("Any motion", mode == null, { controller.setFrameFilter(screen, null) })
            for (m in FramesBuilder.Modes) {
                LumaFilterChip(
                    m,
                    mode == m,
                    { controller.setFrameFilter(screen, if (mode == m) null else m) },
                )
            }
        }
    }
}

@Composable
private fun StripSlot(state: DiagnosticsState, controller: DiagnosticsController) {
    if (state.range != RangeId.Live) {
        Column {
            LumaText(
                "The strip shows the last 600 frames, so it only makes sense live.",
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
            LumaButton(
                "Go to Live",
                { controller.selectRange(RangeId.Live) },
                Modifier.padding(top = 8.dp),
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
            )
        }
        return
    }
    FrameBars(state.ribbon, state.deadlineUs, height = 72.dp)
}

@Composable
private fun DistributionSlot(
    state: DiagnosticsState,
    controller: DiagnosticsController,
    onChangeLevel: () -> Unit,
) {
    val v = state.distribution
    if (v.gate != Gate.Open) {
        GateNotice(v.gate, onChangeLevel = onChangeLevel)
        return
    }
    var selected by remember { mutableIntStateOf(-1) }
    Column {
        if (state.histogramAsTable) {
            val rows = remember(v) { nonEmptyBuckets(v.counts.values, v.bucketLabels, v.total) }
            DataTable(rows)
        } else {
            HistogramBars(
                v,
                log = state.histogramLog,
                selected = selected,
                onSelect = { selected = it },
                onPress = { controller.hold(SLOT_DIST) },
                onRelease = { controller.release(SLOT_DIST) },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                CaptionLeaf(v.loLabel)
                CaptionLeaf("p50 and p99 grey, p95 accent")
                CaptionLeaf(v.hiLabel)
            }
        }
        if (selected in v.bucketLabels.indices) {
            val c = v.counts.values.getOrNull(selected)?.toLong() ?: 0L
            CaptionLeaf(
                "${v.bucketLabels[selected]}: $c frames, ${Fmt.pct(c.toDouble() / v.total.coerceAtLeast(1), 1)}"
            )
        }
        LumaText(
            v.summary,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (v.sampleCaveat.isNotEmpty()) CaptionLeaf(v.sampleCaveat)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LumaFilterChip("Use linear", !state.histogramLog, { state.histogramLog = !it })
            LumaFilterChip("View as table", state.histogramAsTable, { state.histogramAsTable = it })
        }
    }
}

private fun nonEmptyBuckets(counts: FloatArray, labels: List<String>, total: Long): TableData {
    val rows = ArrayList<ImmutableList<String>>()
    for (i in counts.indices) {
        if (counts[i] <= 0f) continue
        rows.add(
            persistentListOf(
                labels.getOrElse(i) { "" },
                counts[i].toLong().toString(),
                Fmt.pct(counts[i] / total.coerceAtLeast(1).toDouble(), 1),
            )
        )
    }
    return TableData(persistentListOf("Frame time", "Frames", "Share"), rows.toImmutableList())
}

@Composable
private fun MultiplesSlot(state: DiagnosticsState) {
    val m = state.multiples
    if (m.isEmpty()) {
        GateNotice(Gate.NoData)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        m.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                pair.forEach { d ->
                    Column(Modifier.weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            LumaText(
                                d.label,
                                style = LumaTheme.typography.caption,
                                color = LumaTheme.colors.contentSecondary,
                            )
                            LumaText(d.valueText, style = LumaTheme.typography.bodyNumeric)
                        }
                        Sparkline(
                            d.series,
                            description = "${d.label} p95 ${d.valueText}",
                            height = 44.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhasesSlot(state: DiagnosticsState, onChangeLevel: () -> Unit) {
    val p = state.phases
    if (p.gate != Gate.Open) {
        GateNotice(p.gate, onChangeLevel = onChangeLevel)
        return
    }
    Column {
        StackBar(p.segs, height = 22.dp)
        p.segs.chunked(3).forEach { row ->
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { CaptionLeaf("${it.label} ${it.valueText}", Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(12.dp))
        DataTable(p.jank)
    }
}

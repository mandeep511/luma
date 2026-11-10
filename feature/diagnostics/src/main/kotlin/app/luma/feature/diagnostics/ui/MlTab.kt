package app.luma.feature.diagnostics.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.state.DiagnosticsController
import app.luma.feature.diagnostics.state.DiagnosticsState

private val LaneWindows = listOf(10_000 to "10 s", 2_000 to "2 s", 400 to "400 ms")

/** ML tab (diagnostics.md section 4.4). */
internal fun LazyListScope.mlTab(state: DiagnosticsState, controller: DiagnosticsController) {
    section("ml.governor", "Governor") { GovernorSlot(state) }
    section("ml.lanes", "Lane timeline", "ML, frames and time on one axis") {
        LanesSlot(state, controller)
    }
    section("ml.queue", "Queue depth") { QueueDepthSlot(state) }
    section("ml.residency", "Model residency") { ResidencySlot(state) }
    section("ml.spec", "Speculation and preemption") { SpecSlot(state) }
    section("ml.speed", "Model speed by lane") { SpeedSlot(state) }
    section("ml.jobs", "Recent jobs") { JobsSlot(state) }
}

@Composable
private fun GovernorSlot(state: DiagnosticsState) {
    val tiles = state.governorTiles
    val meters = state.governorMeters
    if (tiles.gate != Gate.Open) {
        GateNotice(tiles.gate)
        return
    }
    Column {
        TileGrid(tiles.tiles)
        meters.meters.forEach { MeterRow(it, Modifier.padding(top = 8.dp)) }
    }
}

@Composable
private fun LanesSlot(state: DiagnosticsState, controller: DiagnosticsController) {
    val frozen = state.laneFrozen
    val window = state.laneWindowMs
    Column {
        LaneTimeline(
            lanes = state.lanes,
            ribbon = state.ribbon,
            windowMs = window,
            deadlineUs = state.deadlineUs,
            frozen = frozen,
            onToggleFreeze = { controller.freezeLanes(!frozen) },
        )
        Row(
            Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LaneWindows.forEach { (ms, label) ->
                LumaFilterChip(label, window == ms, { controller.setLaneWindow(ms) })
            }
            LumaButton(
                if (frozen) "Frozen" else "Freeze",
                { controller.freezeLanes(!frozen) },
                style = if (frozen) LumaButtonStyle.Primary else LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
            )
        }
        LaneCaption(state)
        LaneLegend()
    }
}

@Composable
private fun LaneCaption(state: DiagnosticsState) {
    val t = state.laneCaption
    if (t.isNotEmpty()) CaptionLeaf(t)
}

@Composable
private fun LaneLegend() {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (c in 0..4) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ClassBadge(c)
                Spacer(Modifier.width(4.dp))
                CaptionLeaf(app.luma.feature.diagnostics.data.ClassNames[c])
            }
        }
    }
}

/** C0 to C4 letter badge in the class ramp; C2 (speculative) is hatched (section 10). */
@Composable
fun ClassBadge(cls: Int, modifier: Modifier = Modifier) {
    val colors = rememberDiagColors()
    val c = cls.coerceIn(0, 4)
    Spacer(
        modifier
            .size(20.dp)
            .semantics { contentDescription = "Class C$c" }
            .drawBehind {
                drawRoundRect(colors.classFill[c], Offset.Zero, size, CornerRadius(4.dp.toPx()))
                if (c == 2)
                    hatch(
                        Offset.Zero,
                        size,
                        colors.classInk[c].copy(alpha = 0.45f),
                        4.dp.toPx(),
                        1.dp.toPx(),
                    )
            }
    )
}

@Composable
private fun QueueDepthSlot(state: DiagnosticsState) {
    val d = state.queueDepth
    if (d.gate != Gate.Open) {
        GateNotice(d.gate)
        return
    }
    val colors = rememberDiagColors()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        d.rows.forEach { r ->
            Row(
                Modifier.fillMaxWidth().height(28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ClassBadge(r.cls)
                Spacer(Modifier.width(8.dp))
                LumaText(
                    r.name,
                    style = LumaTheme.typography.body,
                    modifier = Modifier.width(112.dp),
                    maxLines = 1,
                )
                Spacer(
                    Modifier.weight(1f).height(10.dp).drawBehind {
                        drawRoundRect(colors.track, Offset.Zero, size, CornerRadius(5.dp.toPx()))
                        val w = size.width * r.fraction
                        if (w > 0f)
                            drawRoundRect(
                                colors.classFill[r.cls.coerceIn(0, 4)],
                                Offset.Zero,
                                Size(w.coerceAtLeast(size.height), size.height),
                                CornerRadius(5.dp.toPx()),
                            )
                    }
                )
                LumaText(
                    r.count,
                    style = LumaTheme.typography.bodyNumeric,
                    modifier = Modifier.width(64.dp),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                )
            }
            if (r.note.isNotEmpty()) CaptionLeaf(r.note, Modifier.padding(start = 28.dp))
        }
    }
}

@Composable
private fun ResidencySlot(state: DiagnosticsState) {
    val d = state.residency
    if (d.gate != Gate.Open) {
        GateNotice(d.gate)
        return
    }
    val colors = rememberDiagColors()
    Column {
        d.rows.forEach { r ->
            Row(
                Modifier.fillMaxWidth().height(40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaText(
                    r.name,
                    style = LumaTheme.typography.body,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                // Five notches: on disk, mapped, prepared, on accelerator, hot. Absent has none.
                Spacer(
                    Modifier.width(60.dp)
                        .height(8.dp)
                        .semantics { contentDescription = "${r.state}, ${r.notches} of 5" }
                        .drawBehind {
                            val gap = 2.dp.toPx()
                            val w = (size.width - gap * 4) / 5
                            for (i in 0 until 5) {
                                drawRoundRect(
                                    if (i < r.notches) colors.accent else colors.track,
                                    Offset(i * (w + gap), 0f),
                                    Size(w, size.height),
                                    CornerRadius(2.dp.toPx()),
                                )
                            }
                        }
                )
                LumaText(
                    r.state,
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.width(96.dp).padding(start = 8.dp),
                    maxLines = 1,
                )
                LumaText(
                    r.mib,
                    style =
                        LumaTheme.typography.bodyNumeric.copy(
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                        ),
                    modifier = Modifier.width(64.dp),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SpecSlot(state: DiagnosticsState) {
    val meters = state.specMeters
    val tiles = state.specTiles
    if (meters.gate != Gate.Open) {
        GateNotice(meters.gate)
        return
    }
    Column {
        meters.meters.forEach { MeterRow(it) }
        Spacer(Modifier.height(8.dp))
        TileGrid(tiles.tiles)
    }
}

@Composable
private fun SpeedSlot(state: DiagnosticsState) {
    val t = state.speed
    if (t.gate != Gate.Open) GateNotice(t.gate) else DataTable(t.table)
}

@Composable
private fun JobsSlot(state: DiagnosticsState) {
    DataTable(state.jobs.table)
}

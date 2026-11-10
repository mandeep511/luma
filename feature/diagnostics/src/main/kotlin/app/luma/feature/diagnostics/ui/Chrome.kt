package app.luma.feature.diagnostics.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.diagnostics.model.DiagTab
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.MeterData
import app.luma.feature.diagnostics.model.RangeBarData
import app.luma.feature.diagnostics.model.RangeId
import app.luma.feature.diagnostics.model.Status
import app.luma.feature.diagnostics.model.TableData
import app.luma.feature.diagnostics.model.TileData
import app.luma.feature.diagnostics.state.DiagnosticsState
import kotlinx.collections.immutable.ImmutableList

/** User-facing strings in one place (sentence case, plain verbs; no emoji). */
object DiagCopy {
    const val TITLE = "Diagnostics"
    const val STILL = "Still, no frames"
    const val WAITING = "Waiting for frames"
    const val NO_DATA = "No data yet"
    const val OFF = "Recording is off. Stored history stays readable."
    const val NEEDS_FULL = "Needs the Full recording level."
    const val CHANGE = "Change"
}

/** 56 dp tabular hero number: it ticks at 1 Hz, so proportional figures would make it shift. */
@Composable
fun HeroNumber(text: String, modifier: Modifier = Modifier) {
    LumaText(
        text,
        modifier = modifier,
        style =
            LumaTheme.typography.display.copy(
                fontSize = 56.sp,
                lineHeight = 56.sp,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
        maxLines = 1,
    )
}

/** Section title (serif) over a 12 sp secondary meta, then the content. */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, meta: String = "") {
    Row(
        modifier.fillMaxWidth().padding(top = 24.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        LumaText(
            title,
            style = LumaTheme.typography.title,
            modifier = Modifier.semantics { heading() },
        )
        if (meta.isNotEmpty()) {
            LumaText(
                meta,
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
            )
        }
    }
}

@Composable fun SectionDivider() = LumaDivider(Modifier.padding(top = 24.dp))

/** Status shape plus word: a check, a half circle, a triangle. Colour is never the only signal. */
@Composable
fun StatusMark(status: Status, modifier: Modifier = Modifier) {
    if (status == Status.None) return
    val colors = rememberDiagColors()
    val tint = if (status == Status.Over) colors.error else colors.content
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Spacer(
            Modifier.size(12.dp).drawBehind {
                val s = size.minDimension
                when (status) {
                    Status.Ok -> {
                        val p = Path()
                        p.moveTo(s * 0.15f, s * 0.55f)
                        p.lineTo(s * 0.42f, s * 0.8f)
                        p.lineTo(s * 0.88f, s * 0.2f)
                        drawPath(p, tint, style = Stroke(1.6.dp.toPx()))
                    }
                    Status.Near -> {
                        val tl = Offset(s * 0.1f, s * 0.1f)
                        val sz = Size(s * 0.8f, s * 0.8f)
                        drawArc(tint, 90f, 180f, true, tl, sz)
                        drawArc(tint, 0f, 360f, false, tl, sz, style = Stroke(1.2.dp.toPx()))
                    }
                    Status.Over -> {
                        val p = Path()
                        p.moveTo(s / 2, s * 0.08f)
                        p.lineTo(s * 0.95f, s * 0.92f)
                        p.lineTo(s * 0.05f, s * 0.92f)
                        p.close()
                        drawPath(p, tint)
                    }
                    Status.None -> Unit
                }
            }
        )
        Spacer(Modifier.width(4.dp))
        LumaText(
            status.word,
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
            maxLines = 1,
        )
    }
}

/** The 8 dp live dot, pulsing once a second; still under reduced motion. */
@Composable
fun LiveDot(live: Boolean, modifier: Modifier = Modifier) {
    val colors = rememberDiagColors()
    val reduced = LumaTheme.motion.reduced
    val alpha =
        if (live && !reduced) {
            rememberInfiniteTransition(label = "live-dot")
                .animateFloat(
                    1f,
                    0.35f,
                    infiniteRepeatable(
                        keyframes {
                            durationMillis = 1000
                            1f at 0
                            0.35f at 500
                        },
                        RepeatMode.Restart,
                    ),
                    label = "alpha",
                )
                .value
        } else 1f
    Spacer(
        modifier
            .size(8.dp)
            .graphicsLayer { this.alpha = alpha }
            .drawBehind {
                drawCircle(if (live) colors.accent else colors.neutral[2])
            }
    )
}

@Composable
fun CaptionLeaf(text: String, modifier: Modifier = Modifier) {
    LumaText(
        text,
        modifier = modifier,
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
        maxLines = 1,
    )
}

/** Ribbon: 44 dp, caption row 18 dp plus the 26 dp bar canvas, hairlines above and below. */
@Composable
fun DiagnosticsRibbon(state: DiagnosticsState, deadlineUs: Float) {
    val colors = rememberDiagColors()
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        LumaDivider()
        Row(
            Modifier.fillMaxWidth().height(18.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RibbonCaption(state)
        }
        FrameBars(state.ribbon, deadlineUs, Modifier, height = 26.dp)
        LumaDivider()
    }
}

@Composable
private fun RibbonCaption(state: DiagnosticsState) {
    // Reads only `ribbonCaption`: a mode or refresh change recomposes this leaf, nothing else.
    val t = state.ribbonCaption
    CaptionLeaf(if (t.isEmpty()) DiagCopy.WAITING else t)
}

/** Six tabs. At font scale above 1.15 the control becomes a scrolling row of chips (88 dp min). */
@Composable
fun DiagnosticsTabs(selected: DiagTab, onSelect: (DiagTab) -> Unit, modifier: Modifier = Modifier) {
    val tabs = remember { DiagTab.entries.toList() }
    if (LocalDensity.current.fontScale > 1.15f) {
        Row(
            modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (t in tabs) LumaFilterChip(
                t.label,
                selected == t,
                { onSelect(t) },
                Modifier.widthIn(min = 88.dp),
            )
        }
    } else {
        val labels = remember { tabs.map { it.label } }
        LumaSegmentedControl(
            labels,
            selected.ordinal,
            { onSelect(tabs[it]) },
            modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/** Range chips; they apply to every tab at once (Storage ignores them and hides the row). */
@Composable
fun RangeChips(selected: RangeId, onSelect: (RangeId) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (r in RangeId.entries) LumaFilterChip(r.label, selected == r, { onSelect(r) })
    }
}

/** Why a slot has nothing to show, and what to do about it. */
@Composable
fun GateNotice(gate: Gate, modifier: Modifier = Modifier, onChangeLevel: (() -> Unit)? = null) {
    val text =
        when (gate) {
            Gate.LevelOff -> DiagCopy.OFF
            Gate.NeedsFull -> DiagCopy.NEEDS_FULL
            else -> DiagCopy.NO_DATA
        }
    Row(
        modifier.fillMaxWidth().heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(
            text,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.weight(1f),
        )
        if (onChangeLevel != null && (gate == Gate.LevelOff || gate == Gate.NeedsFull)) {
            LumaButton(
                DiagCopy.CHANGE,
                onChangeLevel,
                style = LumaButtonStyle.Text,
                size = LumaButtonSize.Compact,
            )
        }
    }
}

/** Label and value on one line (tabular), the meter under it. */
@Composable
fun MeterRow(m: MeterData, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaText(m.label, style = LumaTheme.typography.body)
            LumaText(
                m.valueText,
                style = LumaTheme.typography.bodyNumeric,
                textAlign = TextAlign.End,
            )
        }
        MeterBar(m)
        if (m.status != Status.None) StatusMark(m.status, Modifier.padding(top = 2.dp))
        if (m.note.isNotEmpty()) CaptionLeaf(m.note)
    }
}

@Composable
fun RangeBarRow(b: RangeBarData, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            LumaText(b.label, style = LumaTheme.typography.body)
            LumaText(
                b.valueText,
                style = LumaTheme.typography.bodyNumeric,
                textAlign = TextAlign.End,
            )
        }
        RangeBar(b)
        if (b.status != Status.None) StatusMark(b.status)
    }
}

/** Stat tiles, two per row (one at large font scales). Values are tabular figures. */
@Composable
fun TileGrid(tiles: ImmutableList<TileData>, modifier: Modifier = Modifier) {
    val perRow = if (LocalDensity.current.fontScale > 1.3f) 1 else 2
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(perRow).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { t -> StatTile(t, Modifier.weight(1f)) }
                if (row.size < perRow) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun StatTile(t: TileData, modifier: Modifier = Modifier) {
    Column(modifier.heightIn(min = 48.dp)) {
        LumaText(
            t.label,
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
            maxLines = 2,
        )
        LumaText(
            t.value,
            style =
                LumaTheme.typography.titleNumeric.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                ),
            maxLines = 1,
        )
        StatusMark(t.status)
    }
}

/**
 * Plain table: first column wide, the rest right-aligned tabular; rows 36 dp, 48 dp if tappable.
 */
@Composable
fun DataTable(table: TableData, modifier: Modifier = Modifier, onRow: ((Int) -> Unit)? = null) {
    val colors = rememberDiagColors()
    if (table.rows.isEmpty()) {
        LumaText(
            table.emptyText,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        return
    }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            table.headers.forEachIndexed { i, h ->
                TableCell(h, i, header = true, description = null)
            }
        }
        table.rows.forEachIndexed { r, row ->
            val status = table.rowStatus.getOrNull(r) ?: Status.None
            val rowMod =
                Modifier.fillMaxWidth()
                    .heightIn(min = if (onRow != null) 48.dp else 36.dp)
                    .then(
                        if (status == Status.Over)
                            Modifier.drawBehind { drawRect(colors.errTint.copy(alpha = 0.5f)) }
                        else Modifier
                    )
                    .then(
                        if (onRow != null) Modifier.lumaClickable(onClick = { onRow(r) })
                        else Modifier
                    )
            Row(rowMod, verticalAlignment = Alignment.CenterVertically) {
                row.forEachIndexed { i, cell ->
                    val glyph = if (i == 0) statusGlyph(status) else ""
                    val desc =
                        if (i == 0 && status != Status.None) "$cell, ${status.word}" else null
                    TableCell(glyph + cell, i, header = false, description = desc)
                }
            }
        }
    }
}

/** Shape cue in front of a row name; the word is carried by the accessibility description. */
private fun statusGlyph(s: Status): String =
    when (s) {
        Status.Over -> "▲ "
        Status.Near -> "◐ "
        else -> ""
    }

@Composable
private fun RowScope.TableCell(text: String, index: Int, header: Boolean, description: String?) {
    val type = LumaTheme.typography
    LumaText(
        text,
        modifier =
            Modifier.weight(if (index == 0) 1.7f else 1f)
                .padding(end = 6.dp)
                .then(
                    if (description != null) Modifier.semantics { contentDescription = description }
                    else Modifier
                ),
        style = if (header) type.caption else if (index == 0) type.body else type.bodyNumeric,
        color = if (header) LumaTheme.colors.contentSecondary else LumaTheme.colors.content,
        textAlign = if (index == 0) TextAlign.Start else TextAlign.End,
        maxLines = 2,
    )
}

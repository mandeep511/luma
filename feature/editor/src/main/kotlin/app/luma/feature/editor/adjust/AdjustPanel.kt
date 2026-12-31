package app.luma.feature.editor.adjust

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaAdjustmentSlider
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.recipe.AdjustGroup
import app.luma.feature.editor.recipe.AdjustParam
import kotlin.math.abs
import kotlin.math.roundToInt

private val Groups = AdjustGroup.entries
private val GroupLabels = Groups.map { it.label }
private val ParamsByGroup: Map<AdjustGroup, List<AdjustParam>> =
    AdjustParam.entries.groupBy { it.group }

private val MixerBands = ParamsByGroup.getValue(AdjustGroup.Mixer).chunked(3)
// The six adjustment anchors of the HSL interpolation, in hue order.
private val MixerColours = listOf(
    Color(0xFFE95153), Color(0xFFFFD352), Color(0xFF58BF72),
    Color(0xFF45C8D6), Color(0xFF5287EE), Color(0xFFDE62BE),
)
private val MixerControls = listOf("Hue", "Saturation", "Lightness")

/**
 * Adjust mode controls under the canvas: group switch, a chip per parameter of the group (a dot
 * marks edited ones), one neutral-point slider, Reset current / Reset all and Compare.
 *
 * Dragging writes [EditorSession.setAdjust] only; the slider reads its value in draw, so nothing
 * here recomposes per frame. Each edit is one undo step: the slider brackets every drag, double-tap
 * reset and accessibility `setProgress` with its started/finished callbacks, which open and close a
 * session manipulation.
 */
@Composable
fun AdjustPanel(session: EditorSession, modifier: Modifier = Modifier) {
    val spacing = LumaTheme.spacing
    var groupIndex by rememberSaveable { mutableIntStateOf(0) }
    val group = Groups[groupIndex]
    val params = ParamsByGroup.getValue(group)
    // Returning from another group restores the last parameter and the rail's scroll offset.
    val selected = Groups.map { g ->
        rememberSaveable { mutableIntStateOf(ParamsByGroup.getValue(g).first().ordinal) }
    }
    val scrolls = Groups.map { rememberScrollState() }
    var paramOrdinal by selected[groupIndex]
    val param = AdjustParam.entries[paramOrdinal].takeIf { it.group == group } ?: params.first()
    val open = remember(session) { BooleanArray(1) }
    // Leaving composition mid-drag (mode switch) still commits the edit.
    DisposableEffect(session) {
        onDispose {
            if (open[0]) {
                open[0] = false
                session.endManipulation()
            }
        }
    }

    Column(
        modifier.fillMaxWidth().padding(horizontal = spacing.l, vertical = spacing.xs),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        LumaSegmentedControl(
            labels = GroupLabels,
            selectedIndex = groupIndex,
            onSelect = { i ->
                if (i != groupIndex) {
                    groupIndex = i
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (group == AdjustGroup.Mixer) {
            val index = params.indexOf(param)
            val channel = index % 3
            val band = index / 3
            val ink = LumaTheme.colors.content
            val surface = LumaTheme.colors.surface
            Row(
                Modifier.fillMaxWidth().horizontalScroll(scrolls[groupIndex]).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                MixerBands.forEachIndexed { i, controls ->
                    val edited by remember(session, controls) {
                        derivedStateOf { controls.any { session.adjust(it) != 0f } }
                    }
                    val label = controls.first().label.substringBefore(' ')
                    val active = i == band
                    Canvas(
                        Modifier.size(48.dp)
                            .selectable(active, role = Role.RadioButton) {
                                paramOrdinal = controls[channel].ordinal
                            }
                            .semantics {
                                contentDescription = label
                                if (edited) stateDescription = "Edited"
                            }
                    ) {
                        drawCircle(MixerColours[i], 14.dp.toPx())
                        drawCircle(ink.copy(alpha = 0.22f), 14.dp.toPx(), style = Stroke(1.dp.toPx()))
                        if (active) drawCircle(ink, 18.dp.toPx(), style = Stroke(2.dp.toPx()))
                        if (edited) {
                            drawCircle(surface, 4.dp.toPx())
                            drawCircle(ink, 2.5.dp.toPx())
                        }
                    }
                }
            }
            LumaSegmentedControl(
                labels = MixerControls,
                selectedIndex = channel,
                onSelect = { paramOrdinal = MixerBands[band][it].ordinal },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            key(group) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(scrolls[groupIndex]),
                    horizontalArrangement = Arrangement.spacedBy(spacing.s),
                ) {
                    for (p in params) {
                        ParamChip(
                            session = session,
                            param = p,
                            selected = p == param,
                            onSelect = { paramOrdinal = p.ordinal },
                        )
                    }
                }
            }
            if (param in AdjustParam.CurveLow..AdjustParam.CurveHigh) {
                CurveGraph(session, param) { paramOrdinal = it.ordinal }
            }
        }
        key(param) { ParamSlider(session, param, open) }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            StepButton(session, param, -1)
            StepButton(session, param, 1)
            ResetButtons(session, param)
        }
    }
}

private val CurveAnchors = listOf(AdjustParam.CurveLow, AdjustParam.CurveMid, AdjustParam.CurveHigh)

@Composable
private fun CurveGraph(session: EditorSession, param: AdjustParam, select: (AdjustParam) -> Unit) {
    val accent = LumaTheme.colors.accent
    val grid = LumaTheme.colors.divider
    val surface = LumaTheme.colors.surface
    val gainPx = with(LocalDensity.current) { 72.dp.toPx() }
    val latestSelect by androidx.compose.runtime.rememberUpdatedState(select)
    Canvas(
        Modifier.fillMaxWidth().height(88.dp).clipToBounds()
            .pointerInput(session, gainPx) {
                awaitEachGesture {
                    val start = awaitFirstDown()
                    val slot = (4f * start.position.x / size.width.coerceAtLeast(1)).roundToInt()
                    if (slot !in 1..3) return@awaitEachGesture
                    val anchor = CurveAnchors[slot - 1]
                    val initial = session.adjust(anchor)
                    val y = size.height * (1f - slot / 4f - AdjustMath.CURVE_GAIN * initial)
                    // Drags away from the actual point still scroll the inspector.
                    if (abs(start.position.y - y) > 24.dp.toPx()) return@awaitEachGesture
                    start.consume()
                    latestSelect(anchor)
                    session.comparing = false
                    var dragging = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.singleOrNull() ?: break
                            if (change.id != start.id || !change.pressed || change.isConsumed) break
                            val dy = start.position.y - change.position.y
                            if (!dragging && abs(dy) > viewConfiguration.touchSlop) {
                                session.beginManipulation()
                                dragging = true
                            }
                            change.consume()
                            if (dragging) {
                                val travel = (abs(dy) - viewConfiguration.touchSlop).coerceAtLeast(0f) * kotlin.math.sign(dy)
                                session.setAdjust(anchor, initial + travel / gainPx)
                            }
                        }
                    } finally {
                        if (dragging) session.endManipulation()
                    }
                }
            }
    ) {
        for (tick in 1..3) {
            val x = size.width * tick / 4f
            val y = size.height * tick / 4f
            drawLine(grid, Offset(x, 0f), Offset(x, size.height), 1f)
            drawLine(grid, Offset(0f, y), Offset(size.width, y), 1f)
        }
        val low = session.adjust(AdjustParam.CurveLow)
        val mid = session.adjust(AdjustParam.CurveMid)
        val high = session.adjust(AdjustParam.CurveHigh)
        var last = Offset(0f, size.height)
        drawLine(accent.copy(alpha = 0.35f), last, Offset(size.width, 0f), density)
        for (i in 1..128) {
            val x = i / 128f
            val y = x + AdjustMath.curveDelta(x, low, mid, high)
            val point = Offset(size.width * x, size.height * (1f - y))
            drawLine(accent, last, point, 2f * density)
            last = point
        }
        CurveAnchors.forEachIndexed { index, anchor ->
            val x = (index + 1) / 4f
            val y = x + AdjustMath.CURVE_GAIN * session.adjust(anchor)
            val point = Offset(x * size.width, (1f - y) * size.height)
            if (anchor == param) drawCircle(accent.copy(alpha = 0.2f), 12.dp.toPx(), point)
            drawCircle(accent, 6.dp.toPx(), point)
            if (anchor != param) drawCircle(surface, 4.dp.toPx(), point)
        }
    }
}

@Composable
private fun ParamChip(
    session: EditorSession,
    param: AdjustParam,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val edited by remember(session, param) { derivedStateOf { session.adjust(param) != 0f } }
    val colors = LumaTheme.colors
    LumaFilterChip(
        label = param.label,
        selected = selected,
        onSelectedChange = { onSelect() },
        modifier =
            Modifier.semantics {
                    if (edited) stateDescription = if (selected) "Selected, edited" else "Edited"
                }
                .drawWithContent {
                    drawContent()
                    // Non-colour cue: a dot at the top end marks a non-neutral value. Read in draw
                    // only, so editing never recomposes the chip.
                    if (edited) {
                        val r = 3.5f * density
                        drawCircle(
                            colors.accent,
                            radius = r,
                            center = Offset(size.width - r * 3f, r * 3f),
                        )
                    }
                },
    )
}

@Composable
private fun ParamSlider(session: EditorSession, param: AdjustParam, open: BooleanArray) {
    LumaAdjustmentSlider(
        value = { session.adjust(param) * 100f },
        onValueChange = { v -> session.setAdjust(param, v / 100f) },
        label = param.label,
        onValueChangeStarted = {
            session.comparing = false
            if (!open[0]) {
                open[0] = true
                session.beginManipulation()
            }
        },
        onValueChangeFinished = {
            if (open[0]) {
                open[0] = false
                session.endManipulation()
            }
        },
    )
}

@Composable
private fun StepButton(session: EditorSession, param: AdjustParam, delta: Int) {
    val increase = delta > 0
    val enabled by
        remember(session, param, delta) {
            derivedStateOf { session.adjust(param) * delta < 1f }
        }
    LumaButton(
        text = if (increase) "+1" else "−1",
        onClick = {
            session.comparing = false
            session.beginManipulation()
            val points = (session.adjust(param) * 100f).roundToInt()
            session.setAdjust(param, (points + delta) / 100f)
            session.endManipulation()
        },
        enabled = enabled,
        style = LumaButtonStyle.Secondary,
        size = LumaButtonSize.Compact,
        modifier =
            Modifier.semantics {
                contentDescription =
                    (if (increase) "Increase " else "Decrease ") + param.label + " by one"
            },
    )
}

@Composable
private fun ResetButtons(session: EditorSession, param: AdjustParam) {
    val canResetCurrent by
        remember(session, param) { derivedStateOf { session.adjust(param) != 0f } }
    val canResetAll by
        remember(session) {
            derivedStateOf {
                val all = AdjustParam.entries
                var any = false
                for (i in all.indices) if (session.adjust(all[i]) != 0f) any = true
                any
            }
        }
    LumaButton(
        text = "Reset",
        onClick = {
            session.comparing = false
            session.resetAdjust(param)
        },
        style = LumaButtonStyle.Text,
        size = LumaButtonSize.Compact,
        enabled = canResetCurrent,
        modifier = Modifier.semantics { contentDescription = "Reset ${param.label}" },
    )
    LumaButton(
        text = "Reset all",
        onClick = {
            session.comparing = false
            session.resetAllAdjust()
        },
        style = LumaButtonStyle.Text,
        size = LumaButtonSize.Compact,
        enabled = canResetAll,
    )
}

/**
 * Press-and-hold on the canvas shows the original while held (spec). Apply to the canvas; it never
 * consumes, and gives up as soon as the touch moves past slop, a second finger lands or another
 * handler consumes (pan, pinch, crop handles).
 */
fun Modifier.compareOnHold(session: EditorSession): Modifier =
    pointerInput(session) {
        val holdMs = viewConfiguration.longPressTimeoutMillis
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var travelled = Offset.Zero
            val released =
                withTimeoutOrNull(holdMs) {
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes
                        if (c.size > 1) return@withTimeoutOrNull true
                        val ch = c[0]
                        if (!ch.pressed || ch.isConsumed) return@withTimeoutOrNull true
                        travelled += ch.positionChange()
                        if (abs(travelled.x) > slop || abs(travelled.y) > slop)
                            return@withTimeoutOrNull true
                    }
                }
            if (released != null) return@awaitEachGesture
            val wasComparing = session.comparing
            session.comparing = true
            try {
                while (true) {
                    val e = awaitPointerEvent()
                    var anyPressed = false
                    for (i in e.changes.indices) if (e.changes[i].pressed) anyPressed = true
                    if (!anyPressed) break
                }
            } finally {
                session.comparing = wasComparing
            }
        }
    }

package app.luma.feature.settings.ai

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.SettingsCopy
import kotlinx.coroutines.launch

/** Inputs of the battery control that change rarely (battery percent moves in whole steps). */
@Immutable
class BatteryState(
    val committed: Int,
    val chargingOnly: Boolean,
    val firstPassDone: Boolean,
    /** Null when the runtime link is disconnected; the control then omits the "Now" marker. */
    val batteryPercent: Int?,
    val charging: Boolean?,
    val photosLeft: Int,
    /** Null when the indexer has no honest remaining-time estimate. */
    val minutesLeft: Int?,
    /** False until Visual coverage exists; 0/0 never means "every photo is understood". */
    val hasCoverage: Boolean = photosLeft > 0,
    /** False when photo understanding itself is off; the estimate then has nothing to promise. */
    val enabled: Boolean = true,
)

private val NubWidth = 6.dp
private val BodyHeight = 64.dp
private val KnobSize = 28.dp

/**
 * `LumaBatteryThreshold` (docs/design/settings.md section 2.3): the sentence, a 64dp battery you
 * drag, tick captions, a legend and the estimate. 0 to 20% is the governor's fixed floor and is not
 * selectable; the control snaps to 10% detents between 20 and 90.
 *
 * Performance: the drag position is a local `MutableFloatState` read only in pointer callbacks; the
 * composition reads the derived detent, so the sentence, estimate and knob label recompose only
 * when a detent is crossed. The knob and fill read an animated fraction in draw only. The value is
 * committed on drag end, not per move. Haptic: one Detent tick per crossing.
 */
@Composable
fun BatteryThreshold(
    label: String,
    state: BatteryState,
    onCommit: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled = !state.chargingOnly
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    val reduced = LumaTheme.motion.reduced
    val scope = rememberCoroutineScope()
    val fontScale = LocalDensity.current.fontScale

    val raw =
        remember(state.committed) { mutableFloatStateOf(BatteryMath.fractionOf(state.committed)) }
    val detent by remember { derivedStateOf { BatteryMath.detentOf(raw.floatValue) } }
    val pulse = remember { Animatable(1f) }
    val knob = animateFloatAsState(detent / 100f, tween(if (reduced) 0 else 120), label = "knob")
    // Written once per layout, read in pointer callbacks: a plain holder, not snapshot state.
    val bodyWidth = remember { FloatArray(1) }

    fun move(x: Float) {
        val w = bodyWidth[0]
        if (w <= 0f) return
        val before = BatteryMath.detentOf(raw.floatValue)
        val f = (x / w).coerceIn(0f, 1f)
        raw.floatValue = f
        if (BatteryMath.detentOf(f) != before) {
            haptics.perform(view, LumaHapticEvent.Detent)
            if (!reduced) {
                scope.launch {
                    pulse.animateTo(1.2f, tween(70))
                    pulse.animateTo(1f, tween(70))
                }
            }
        }
    }

    fun commit() = onCommit(BatteryMath.detentOf(raw.floatValue))

    fun step(delta: Int) {
        val v = BatteryMath.snap(detent + delta.toFloat())
        raw.floatValue = BatteryMath.fractionOf(v)
        commit()
    }

    val sentence =
        remember(detent, state.chargingOnly, state.firstPassDone, colors) {
            val s = SettingsCopy.batterySentence(detent, state.chargingOnly, state.firstPassDone)
            val (a, b) = BatteryMath.splitSentence(s)
            buildAnnotatedString {
                withStyle(SpanStyle(color = colors.content)) { append(a) }
                withStyle(SpanStyle(color = colors.contentSecondary)) { append(b) }
            }
        }
    val estimate =
        remember(
            detent,
            state.batteryPercent,
            state.charging,
            state.photosLeft,
            state.minutesLeft,
            state.hasCoverage,
        ) {
            BatteryMath.estimate(
                detent,
                state.batteryPercent,
                state.charging,
                state.photosLeft,
                state.minutesLeft,
                state.hasCoverage,
            )
        }

    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val measurer = rememberTextMeasurer()
    val knobStyle =
        remember(type) { type.caption.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold) }
    val knobLabel =
        remember(detent, knobStyle, colors) {
            measurer.measure(AnnotatedString("$detent"), knobStyle.copy(color = colors.accent))
        }
    val nowLabel =
        remember(state.batteryPercent, colors) {
            state.batteryPercent?.let { pct ->
                measurer.measure(
                    AnnotatedString("Now $pct%"),
                    type.caption.copy(color = colors.content),
                )
            }
        }
    val nubPx = with(LocalDensity.current) { NubWidth.toPx() }
    val showKnobValue = fontScale < 2f

    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).graphicsLayer {
            alpha = if (enabled) 1f else 0.45f
        }
    ) {
        LumaText(label, style = type.controlRegular)
        Spacer(Modifier.height(4.dp))
        LumaText(sentence, style = type.title)
        Spacer(Modifier.height(12.dp))

        val hatchDense = colors.contentSecondary.copy(alpha = 0.55f)
        val hatchLight = colors.contentSecondary.copy(alpha = 0.28f)
        val sand = colors.accentContainer
        val outline = colors.outline
        val ring = colors.accent
        val knobFill = colors.surfaceRaised
        val focusRing = colors.focusRing

        Box(
            Modifier.fillMaxWidth()
                .height(BodyHeight)
                .onSizeChanged { bodyWidth[0] = it.width - nubPx }
                .semantics {
                    progressBarRangeInfo =
                        ProgressBarRangeInfo(
                            state.committed.toFloat(),
                            BatteryMath.MIN.toFloat()..BatteryMath.MAX.toFloat(),
                            BatteryMath.STEPS,
                        )
                    stateDescription = "Keeps going above $detent percent"
                    if (enabled) {
                        setProgress { target ->
                            raw.floatValue = BatteryMath.fractionOf(BatteryMath.snap(target))
                            commit()
                            true
                        }
                    }
                }
                .then(
                    if (enabled) {
                        Modifier.focusable(interactionSource = interaction)
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (e.key) {
                                    Key.DirectionLeft,
                                    Key.DirectionDown -> step(-BatteryMath.STEP)
                                    Key.DirectionRight,
                                    Key.DirectionUp -> step(BatteryMath.STEP)
                                    Key.MoveHome -> step(BatteryMath.MIN - detent)
                                    Key.MoveEnd -> step(BatteryMath.MAX - detent)
                                    else -> return@onPreviewKeyEvent false
                                }
                                true
                            }
                            .pointerInput(Unit) {
                                detectTapGestures { p ->
                                    move(p.x)
                                    commit()
                                }
                            }
                            .pointerInput(Unit) {
                                detectHorizontalDragGestures(
                                    onDragStart = { p -> move(p.x) },
                                    onDragEnd = { commit() },
                                    onDragCancel = { commit() },
                                ) { change, _ ->
                                    move(change.position.x)
                                    change.consume()
                                }
                            }
                    } else Modifier
                )
                .drawBehind {
                    val nub = NubWidth.toPx()
                    val w = size.width - nub
                    val h = size.height
                    val r = 16.dp.toPx()
                    val body =
                        Path().apply { addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(r))) }
                    val t = knob.value
                    clipPath(body) {
                        drawRect(sand, Offset(t * w, 0f), Size(w - t * w, h))
                        hatch(Rect(0.2f * w, 0f, t * w, h), hatchLight, 9.dp.toPx())
                        hatch(Rect(0f, 0f, 0.2f * w, h), hatchDense, 5.dp.toPx())
                        // Current charge marker; omitted when the runtime link is disconnected.
                        state.batteryPercent?.let { percent ->
                            val bx = BatteryMath.fractionOf(percent) * w
                            drawLine(colors.content, Offset(bx, 0f), Offset(bx, h), 2.dp.toPx())
                            val label = nowLabel
                            if (label != null) {
                                val lx =
                                    if (bx > w * 0.6f) bx - label.size.width - 6.dp.toPx()
                                    else bx + 6.dp.toPx()
                                drawText(
                                    label,
                                    topLeft = Offset(lx, h - label.size.height - 6.dp.toPx()),
                                )
                            }
                        }
                    }
                    drawPath(body, outline, style = Stroke(1.5.dp.toPx()))
                    drawRoundRect(
                        outline,
                        Offset(w + 1.dp.toPx(), h / 2 - 10.dp.toPx()),
                        Size(nub - 1.dp.toPx(), 20.dp.toPx()),
                        CornerRadius(2.dp.toPx()),
                    )
                    if (focused) {
                        drawPath(body, focusRing, style = Stroke(3.dp.toPx()))
                    }
                    // Knob.
                    val kr = KnobSize.toPx() / 2
                    val kc = Offset(t * w, h / 2)
                    scale(pulse.value, pivot = kc) {
                        drawCircle(knobFill, kr, kc)
                        drawCircle(ring, kr, kc, style = Stroke(2.dp.toPx()))
                        if (showKnobValue) {
                            drawText(
                                knobLabel,
                                topLeft =
                                    Offset(
                                        kc.x - knobLabel.size.width / 2f,
                                        kc.y - knobLabel.size.height / 2f,
                                    ),
                            )
                        }
                    }
                }
        )
        Spacer(Modifier.height(6.dp))
        TickCaptions(detent, knob, measurer, twoRows = fontScale > 1.5f)
        Spacer(Modifier.height(6.dp))
        Legend()
        if (enabled && state.enabled && estimate != null) {
            LumaText(
                estimate,
                Modifier.padding(top = 8.dp),
                style = type.body,
                color = colors.contentSecondary,
            )
        }
    }
}

/** Diagonal hatch inside [r]: the pattern, not colour, tells "waits" from "keeps going". */
private fun DrawScope.hatch(r: Rect, color: Color, spacing: Float) {
    if (r.width <= 0f) return
    clipPath(Path().apply { addRect(r) }) {
        var x = r.left - r.height
        val stroke = 1.dp.toPx()
        while (x < r.right) {
            drawLine(color, Offset(x, r.bottom), Offset(x + r.height, r.top), stroke)
            x += spacing
        }
    }
}

/** 0%, 20%, the threshold (bronze) and 100%; the knob caption follows the animated fraction. */
@Composable
private fun TickCaptions(
    detent: Int,
    knob: androidx.compose.runtime.State<Float>,
    measurer: TextMeasurer,
    twoRows: Boolean,
) {
    val colors = LumaTheme.colors
    val style = LumaTheme.typography.caption
    val edge = remember(style, colors) { style.copy(color = colors.contentSecondary) }
    val strong =
        remember(style, colors) {
            style.copy(color = colors.accent, fontWeight = FontWeight.SemiBold)
        }
    val l0 = remember(edge) { measurer.measure(AnnotatedString("0%"), edge) }
    val l20 = remember(edge) { measurer.measure(AnnotatedString("20%"), edge) }
    val l100 = remember(edge) { measurer.measure(AnnotatedString("100%"), edge) }
    val lt = remember(detent, strong) { measurer.measure(AnnotatedString("$detent%"), strong) }
    val rowH = with(LocalDensity.current) { l0.size.height.toDp() }
    Box(
        Modifier.fillMaxWidth().height(if (twoRows) rowH * 2 else rowH).drawBehind {
            val w = size.width - NubWidth.toPx()
            drawText(l0, topLeft = Offset(0f, 0f))
            if (detent >= 40) drawText(l20, topLeft = Offset(0.2f * w - l20.size.width / 2f, 0f))
            if (detent <= 80 || twoRows) {
                drawText(l100, topLeft = Offset(w - l100.size.width, 0f))
            }
            val x = (knob.value * w - lt.size.width / 2f).coerceIn(0f, w - lt.size.width)
            drawText(lt, topLeft = Offset(x, if (twoRows) l0.size.height.toFloat() else 0f))
        }
    )
}

@Composable
private fun Legend() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LegendItem("Waits for a charger", hatched = true)
        LegendItem("Keeps going", hatched = false)
    }
}

@Composable
private fun LegendItem(text: String, hatched: Boolean) {
    val colors = LumaTheme.colors
    val hatch = colors.contentSecondary.copy(alpha = 0.45f)
    val sand = colors.accentContainer
    val outline = colors.outline
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(14.dp).drawBehind {
                val rr = CornerRadius(3.dp.toPx())
                if (hatched) {
                    clipPath(
                        Path().apply {
                            addRoundRect(RoundRect(0f, 0f, size.width, size.height, rr))
                        }
                    ) {
                        hatch(Rect(0f, 0f, size.width, size.height), hatch, 4.dp.toPx())
                    }
                } else drawRoundRect(sand, cornerRadius = rr)
                drawRoundRect(outline, cornerRadius = rr, style = Stroke(1.dp.toPx()))
            }
        )
        Spacer(Modifier.width(6.dp))
        LumaText(text, style = LumaTheme.typography.caption, color = colors.contentSecondary)
    }
}

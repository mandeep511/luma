package app.luma.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaIndication
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lensAnimateTo
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.foundation.lumaProbe
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaColorSchemes
import app.luma.designsystem.theme.LumaColors
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

// Settings controls (docs/design/settings.md 2 and 4).

// Theme picker (settings.md 2.1)

/** The three theme choices, in order. */
enum class LumaThemeChoice {
    MatchSystem,
    Light,
    Dark,
}

/**
 * Appearance › Theme: three 3:4 preview tiles (Match Android as a diagonal light and dark split,
 * Light, Dark) with labels, radio semantics. Selected: 2dp bronze inner ring and a 20dp bronze
 * check badge bottom-end, never colour alone. The previews are drawn from the real schemes'
 * semantic roles in one cached draw each. Above font scale 1.6 the tiles become a 2 + 1 grid.
 */
@Composable
fun LumaThemePicker(
    selected: LumaThemeChoice,
    onSelect: (LumaThemeChoice) -> Unit,
    modifier: Modifier = Modifier,
    labels: List<String> = listOf("Match Android", "Light", "Dark"),
) {
    val perRow = if (LocalDensity.current.fontScale > 1.6f) 2 else 3
    FlowRow(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        maxItemsInEachRow = perRow,
    ) {
        LumaThemeChoice.entries.forEachIndexed { i, choice ->
            ThemeTile(
                choice = choice,
                label = labels.getOrElse(i) { choice.name },
                selected = choice == selected,
                onClick = { onSelect(choice) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ThemeTile(
    choice: LumaThemeChoice,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.control
    val radius = LumaTheme.shapes.controlRadius
    val light = LumaColorSchemes.PearlLight
    val dark = LumaColorSchemes.PearlDark
    val ring = colors.accent
    val badge = colors.accent
    val tick = colors.onAccent
    val border = colors.divider
    Column(
        modifier.selectable(
            selected = selected,
            role = Role.RadioButton,
            interactionSource = null,
            indication = LumaIndication(shape),
            onClick = onClick,
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(
            Modifier.fillMaxWidth().aspectRatio(3f / 4f).drawWithCache {
                val r = CornerRadius(radius.toPx())
                val outline =
                    Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, r)) }
                val split =
                    Path().apply {
                        moveTo(size.width, 0f)
                        lineTo(size.width, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                val ringStroke = Stroke(2.dp.toPx())
                val hair = Stroke(1.dp.toPx())
                val badgeR = 10.dp.toPx()
                val badgeC =
                    Offset(size.width - badgeR - 6.dp.toPx(), size.height - badgeR - 6.dp.toPx())
                val check =
                    Path().apply {
                        moveTo(badgeC.x - badgeR * 0.42f, badgeC.y + badgeR * 0.02f)
                        lineTo(badgeC.x - badgeR * 0.1f, badgeC.y + badgeR * 0.34f)
                        lineTo(badgeC.x + badgeR * 0.46f, badgeC.y - badgeR * 0.3f)
                    }
                val tickStroke =
                    Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                onDrawBehind {
                    clipPath(outline) {
                        when (choice) {
                            LumaThemeChoice.Light -> drawThemePreview(light)
                            LumaThemeChoice.Dark -> drawThemePreview(dark)
                            LumaThemeChoice.MatchSystem -> {
                                drawThemePreview(light)
                                clipPath(split) { drawThemePreview(dark) }
                            }
                        }
                    }
                    drawPath(outline, border, style = hair)
                    if (selected) {
                        val inset = ringStroke.width / 2f
                        drawRoundRect(
                            ring,
                            topLeft = Offset(inset, inset),
                            size = Size(size.width - inset * 2f, size.height - inset * 2f),
                            cornerRadius = CornerRadius(r.x - inset),
                            style = ringStroke,
                        )
                        drawCircle(badge, badgeR, badgeC)
                        drawPath(check, tick, style = tickStroke)
                    }
                }
            }
        )
        Spacer(Modifier.height(8.dp))
        LumaText(
            label,
            style =
                if (selected) LumaTheme.typography.controlSmall
                else LumaTheme.typography.controlSmallRegular,
            color = colors.content,
            maxLines = 2,
        )
    }
}

/** A miniature screen in [scheme]: canvas, a title bar, a 3-column grid and a dock pill. */
private fun DrawScope.drawThemePreview(scheme: LumaColors) {
    drawRect(scheme.canvas)
    val m = size.width * 0.1f
    drawRoundRect(
        scheme.content,
        topLeft = Offset(m, size.height * 0.1f),
        size = Size(size.width * 0.42f, size.height * 0.05f),
        cornerRadius = CornerRadius(size.height * 0.025f),
    )
    val gutter = size.width * 0.03f
    val cell = (size.width - m * 2f - gutter * 2f) / 3f
    val top = size.height * 0.22f
    for (row in 0 until 3) {
        for (col in 0 until 3) {
            drawRoundRect(
                scheme.surfacePlaceholder,
                topLeft = Offset(m + col * (cell + gutter), top + row * (cell + gutter)),
                size = Size(cell, cell),
                cornerRadius = CornerRadius(cell * 0.06f),
            )
        }
    }
    val dockW = size.width * 0.5f
    val dockH = size.height * 0.07f
    drawRoundRect(
        scheme.surfaceRaised,
        topLeft = Offset((size.width - dockW) / 2f, size.height - dockH - size.height * 0.06f),
        size = Size(dockW, dockH),
        cornerRadius = CornerRadius(dockH / 2f),
    )
}

// Grid density picker (settings.md 2.1)

/**
 * Appearance › Photos per row: a live 132dp preview of the real grid shape (gutter and inset of the
 * photo grid, square cells) above a segmented control. The preview reads the column count in draw,
 * so changing it redraws one Spacer; tiles are never recreated.
 *
 * @param options column counts, e.g. 2, 3, 4, 5.
 * @param labels segment labels, one per option.
 */
@Composable
fun LumaGridDensityPicker(
    options: List<Int>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    labels: List<String>,
    modifier: Modifier = Modifier,
    previewHeight: Dp = 132.dp,
) {
    val grid = LumaTheme.layout.photoGrid
    val cellColor = LumaTheme.colors.surfacePlaceholder
    val radius = LumaTheme.shapes.gridTileRadius
    val columns by rememberUpdatedState(options.getOrElse(selectedIndex) { grid.columns })
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Spacer(
            Modifier.fillMaxWidth()
                .height(previewHeight)
                .clearAndSetSemantics {}
                .drawWithCache {
                    val inset = grid.outerInset.toPx()
                    val gutter = grid.gutter.toPx()
                    val r = CornerRadius(radius.toPx())
                    onDrawBehind {
                        val n = columns.coerceAtLeast(1)
                        val cell = (size.width - inset * 2f - gutter * (n - 1)) / n
                        if (cell <= 0f) return@onDrawBehind
                        clipRect {
                            var y = inset
                            while (y < size.height) {
                                for (c in 0 until n) {
                                    drawRoundRect(
                                        cellColor,
                                        topLeft = Offset(inset + c * (cell + gutter), y),
                                        size = Size(cell, cell),
                                        cornerRadius = r,
                                    )
                                }
                                y += cell + gutter
                            }
                        }
                    }
                }
        )
        Spacer(Modifier.height(12.dp))
        LumaSegmentedControl(labels = labels, selectedIndex = selectedIndex, onSelect = onSelect)
    }
}

// Battery threshold (settings.md 2.3)

/** Pure math for [LumaBatteryThreshold]: 20 to 90%, 10% detents, 0 to 20% a fixed floor. */
object LumaBatteryThresholdMath {
    const val MIN = 20
    const val MAX = 90
    const val STEP = 10
    /** The governor always waits below this; drawn as a fixed floor, never selectable. */
    const val FLOOR = 20
    /** Semantics steps between MIN and MAX. */
    const val STEPS = (MAX - MIN) / STEP - 1

    /** Nearest detent for a body fraction (0..1 of the battery), clamped to [MIN]..[MAX]. */
    fun snap(fraction: Float): Int {
        val pct = fraction * 100f
        val stepped = (pct / STEP).roundToInt() * STEP
        return stepped.coerceIn(MIN, MAX)
    }

    /** One keyboard or accessibility step from [value] by [delta] detents. */
    fun step(value: Int, delta: Int): Int = (value + delta * STEP).coerceIn(MIN, MAX)

    /** Clamped drag fraction: the knob never enters the floor or passes [MAX]. */
    fun clampFraction(fraction: Float): Float = fraction.coerceIn(MIN / 100f, MAX / 100f)
}

/**
 * Photo understanding › On battery, keep going above (settings.md 2.3). The control is a battery:
 * the region that may be spent is filled sand (threshold to 100%), the region kept is hatched (20%
 * to threshold, light hatch), the fixed floor (0 to 20%) is a denser hatch, and the current
 * [charge] is a marker on the body. Hatch versus fill, not colour, carries the meaning; the legend
 * says so in words.
 *
 * - Range 20 to 90% with 10% detents. Drag anywhere on the body or the 28dp knob; the knob shows
 *   the value in bronze. Each detent crossing fires the Detent haptic and pulses the knob (1, 1.2,
 *   1 over 140ms); the knob sits at 1.12 while dragging.
 * - [onValueChange] runs only when the value crosses a detent (so the sentence and estimate update
 *   then, never per move); [onValueChangeFinished] runs on drag end: persist there.
 * - Disabled (Only while charging is on): 45% opacity, not focusable, no input.
 * - Accessibility: slider semantics (range 20..90, 6 steps, "Keeps going above 50 percent"), arrow
 *   keys step 10, Home and End go to 20 and 90.
 *
 * Performance: the drag position is a float state local to the control, read in draw (fill and
 * hatch boundary) and in the knob's graphics layer (translation). Bounds are measured in layout,
 * not per pointer event. Only the knob label recomposes, on a detent change.
 */
@Composable
fun LumaBatteryThreshold(
    value: Int,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: (Int) -> Unit,
    modifier: Modifier = Modifier,
    charge: () -> Int? = { null },
    enabled: Boolean = true,
    label: String = "On battery, keep going above",
    describe: (Int) -> String = { "Keeps going above $it percent" },
    waitsLabel: String = "Waits for a charger",
    keepsLabel: String = "Keeps going",
) {
    lumaProbe("LumaBatteryThreshold")
    val colors = LumaTheme.colors
    val motion = LumaTheme.motion
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    val scope = rememberCoroutineScope()
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val currentCharge by rememberUpdatedState(charge)

    var fraction by remember { mutableFloatStateOf(value / 100f) }
    // Plain holder: read only in callbacks and effects, never in composition or draw.
    var dragging by remember { mutableStateOf(false) }
    var bodyWidth by remember { mutableFloatStateOf(0f) }
    val detent by remember { derivedStateOf { LumaBatteryThresholdMath.snap(fraction) } }
    val knobScale = remember { Animatable(1f) }
    val pulse = remember { Animatable(1f) }

    // External changes (reset, undo) move the control when the finger isn't on it.
    LaunchedEffect(value) {
        if (!dragging && LumaBatteryThresholdMath.snap(fraction) != value) {
            animate(fraction, value / 100f, 0f, motion.spatial(LumaSprings.detent)) { v, _ ->
                fraction = v
            }
        }
    }
    // Detent crossings: haptic, pulse, and the value callback. Never per move.
    LaunchedEffect(Unit) {
        snapshotFlow { detent }
            .drop(1)
            .collect { d ->
                if (!dragging) return@collect
                haptics.perform(view, LumaHapticEvent.Detent)
                currentOnChange(d)
                if (!motion.reduced) {
                    launch {
                        pulse.snapTo(1f)
                        pulse.animateTo(1.2f, tween(70))
                        pulse.animateTo(1f, tween(70))
                    }
                }
            }
    }

    fun commit(target: Int) {
        fraction = target / 100f
        currentOnChange(target)
        currentOnFinished(target)
    }

    fun endDrag() {
        dragging = false
        val landed = detent
        scope.launch {
            launch { knobScale.lensAnimateTo(1f, LumaSprings.lock, motion) }
            // Settle onto the detent the finger left it nearest to.
            animate(fraction, landed / 100f, 0f, motion.spatial(LumaSprings.detent)) { v, _ ->
                fraction = v
            }
        }
        currentOnFinished(landed)
    }

    // Body geometry (px): a 4dp inner padding and the 6dp nub plus a 2dp gap at the end.
    val density = LocalDensity.current
    val innerPx = with(density) { 4.dp.toPx() }
    val endPx = with(density) { 8.dp.toPx() }
    fun fractionAt(x: Float): Float {
        val innerW = bodyWidth - endPx - innerPx * 2f
        return if (innerW <= 0f) fraction else (x - innerPx) / innerW
    }

    val sand = colors.accentContainer
    val hatchColor = colors.contentSecondary
    val outlineColor = colors.outline
    val accent = colors.accent
    val marker = colors.content

    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).graphicsLayer {
            alpha = if (enabled) 1f else 0.45f
        }
    ) {
        Box(
            Modifier.fillMaxWidth()
                .height(64.dp)
                .semantics {
                    contentDescription = label
                    stateDescription = describe(value)
                    progressBarRangeInfo =
                        ProgressBarRangeInfo(
                            value.toFloat(),
                            LumaBatteryThresholdMath.MIN.toFloat()..LumaBatteryThresholdMath.MAX
                                    .toFloat(),
                            steps = LumaBatteryThresholdMath.STEPS,
                        )
                    if (enabled) {
                        setProgress { target ->
                            commit(LumaBatteryThresholdMath.snap(target / 100f))
                            true
                        }
                    } else {
                        disabled()
                    }
                }
                .then(
                    if (enabled)
                        Modifier.focusable().onKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                            val next =
                                when (e.key) {
                                    Key.DirectionRight,
                                    Key.DirectionUp,
                                    Key.VolumeUp -> LumaBatteryThresholdMath.step(value, 1)
                                    Key.DirectionLeft,
                                    Key.DirectionDown,
                                    Key.VolumeDown -> LumaBatteryThresholdMath.step(value, -1)
                                    Key.MoveHome -> LumaBatteryThresholdMath.MIN
                                    Key.MoveEnd -> LumaBatteryThresholdMath.MAX
                                    else -> return@onKeyEvent false
                                }
                            if (next != value) commit(next)
                            true
                        }
                    else Modifier
                )
                .then(
                    if (enabled)
                        Modifier.pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    if (bodyWidth > 0f) {
                                        commit(LumaBatteryThresholdMath.snap(fractionAt(offset.x)))
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        dragging = true
                                        scope.launch {
                                            knobScale.lensAnimateTo(1.12f, LumaSprings.lock, motion)
                                        }
                                        if (bodyWidth > 0f) {
                                            fraction =
                                                LumaBatteryThresholdMath.clampFraction(
                                                    fractionAt(offset.x)
                                                )
                                        }
                                    },
                                    onDragEnd = { endDrag() },
                                    onDragCancel = { endDrag() },
                                    onHorizontalDrag = { change, dx ->
                                        change.consume()
                                        val innerW = bodyWidth - endPx - innerPx * 2f
                                        if (innerW > 0f) {
                                            fraction =
                                                LumaBatteryThresholdMath.clampFraction(
                                                    fraction + dx / innerW
                                                )
                                        }
                                    },
                                )
                            }
                    else Modifier
                )
        ) {
            // Body: outline, nub, hatched and filled regions, the charge marker. Geometry is cached
            // per size; the threshold and charge are read in draw only.
            Spacer(
                Modifier.fillMaxSize()
                    .onSizeChanged { bodyWidth = it.width.toFloat() }
                    .drawWithCache {
                        val nubW = 6.dp.toPx()
                        val nubH = 20.dp.toPx()
                        val gap = 2.dp.toPx()
                        val bodyW = size.width - nubW - gap
                        val line = 1.5.dp.toPx()
                        val radius = CornerRadius(16.dp.toPx())
                        val inner = 4.dp.toPx()
                        val innerRadius = CornerRadius(12.dp.toPx())
                        val innerLeft = inner
                        val innerTop = inner
                        val innerW = bodyW - inner * 2f
                        val innerH = size.height - inner * 2f
                        val innerPath =
                            Path().apply {
                                addRoundRect(
                                    RoundRect(
                                        innerLeft,
                                        innerTop,
                                        innerLeft + innerW,
                                        innerTop + innerH,
                                        innerRadius,
                                    )
                                )
                            }
                        val lightHatch = hatchPath(innerLeft, innerTop, innerW, innerH, 7.dp.toPx())
                        val denseHatch =
                            hatchPath(innerLeft, innerTop, innerW, innerH, 3.5.dp.toPx())
                        val hatchStroke = Stroke(1.dp.toPx())
                        val outlineStroke = Stroke(line)
                        val thresholdW = 2.dp.toPx()
                        onDrawBehind {
                            drawRoundRect(
                                outlineColor,
                                topLeft = Offset(line / 2f, line / 2f),
                                size = Size(bodyW - line, size.height - line),
                                cornerRadius = radius,
                                style = outlineStroke,
                            )
                            drawRoundRect(
                                outlineColor,
                                topLeft = Offset(bodyW + gap, (size.height - nubH) / 2f),
                                size = Size(nubW, nubH),
                                cornerRadius = CornerRadius(2.dp.toPx()),
                            )
                            val floorX =
                                innerLeft + innerW * (LumaBatteryThresholdMath.FLOOR / 100f)
                            val thresholdX = innerLeft + innerW * fraction
                            clipPath(innerPath) {
                                clipRect(right = floorX) {
                                    drawPath(
                                        denseHatch,
                                        hatchColor,
                                        alpha = 0.75f,
                                        style = hatchStroke,
                                    )
                                }
                                clipRect(left = floorX, right = thresholdX) {
                                    drawPath(
                                        lightHatch,
                                        hatchColor,
                                        alpha = 0.6f,
                                        style = hatchStroke,
                                    )
                                }
                                drawRect(
                                    sand,
                                    topLeft = Offset(thresholdX, innerTop),
                                    size = Size(innerLeft + innerW - thresholdX, innerH),
                                )
                            }
                            drawLine(
                                accent,
                                Offset(thresholdX, innerTop),
                                Offset(thresholdX, innerTop + innerH),
                                thresholdW,
                            )
                            val now = currentCharge()
                            if (now != null) {
                                val x = innerLeft + innerW * (now.coerceIn(0, 100) / 100f)
                                drawLine(
                                    marker,
                                    Offset(x, innerTop + innerH * 0.2f),
                                    Offset(x, innerTop + innerH * 0.8f),
                                    thresholdW,
                                    StrokeCap.Round,
                                )
                            }
                        }
                    }
            )
            BatteryKnob(
                detent = { detent },
                x = {
                    val innerW = bodyWidth - endPx - innerPx * 2f
                    if (innerW <= 0f) 0f else innerPx + innerW * fraction
                },
                scale = { knobScale.value * pulse.value },
                modifier = Modifier.align(Alignment.CenterStart),
            )
        }
        Spacer(Modifier.height(6.dp))
        BatteryTicks()
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            HatchSwatch(hatchColor)
            Spacer(Modifier.width(6.dp))
            LumaText(
                waitsLabel,
                style = LumaTheme.typography.caption,
                color = colors.contentSecondary,
            )
            Spacer(Modifier.width(16.dp))
            Spacer(Modifier.size(12.dp).background(sand, LumaTheme.shapes.check))
            Spacer(Modifier.width(6.dp))
            LumaText(
                keepsLabel,
                style = LumaTheme.typography.caption,
                color = colors.contentSecondary,
            )
        }
    }
}

/** 45 degree hatch lines covering a rect, built once per size. */
private fun hatchPath(left: Float, top: Float, width: Float, height: Float, spacing: Float): Path {
    val path = Path()
    var x = left - height
    while (x < left + width) {
        path.moveTo(x, top + height)
        path.lineTo(x + height, top)
        x += spacing
    }
    return path
}

/** The 28dp knob; only its value text recomposes, and only on a detent change. */
@Composable
private fun BatteryKnob(
    detent: () -> Int,
    x: () -> Float,
    scale: () -> Float,
    modifier: Modifier,
) {
    val colors = LumaTheme.colors
    val size = 28.dp
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                translationX = x() - size.toPx() / 2f
                val s = scale()
                scaleX = s
                scaleY = s
            }
            .background(colors.surface, LumaTheme.shapes.circle)
            .drawBehind {
                drawCircle(
                    colors.accent,
                    this.size.minDimension / 2f - 0.75.dp.toPx(),
                    style = Stroke(1.5.dp.toPx()),
                )
            }
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        KnobValue(detent)
    }
}

@Composable
private fun KnobValue(detent: () -> Int) {
    lumaProbe("LumaBatteryKnobValue")
    LumaText(
        "${detent()}",
        style = LumaTheme.typography.knobValue,
        color = LumaTheme.colors.accent,
        maxLines = 1,
    )
}

/** Tick captions at 0, 20, 40, 60, 80 and 100% under the body, centred on their x. */
@Composable
private fun BatteryTicks() {
    val style = LumaTheme.typography.caption
    val color = LumaTheme.colors.contentSecondary
    Layout(
        content = {
            for (pct in 0..100 step 20) LumaText(
                "$pct%",
                style = style,
                color = color,
                maxLines = 1,
            )
        },
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
    ) { measurables, constraints ->
        val loose = Constraints(maxWidth = constraints.maxWidth)
        val placeables = measurables.map { it.measure(loose) }
        val width = constraints.maxWidth
        val inner = 4.dp.roundToPx()
        val innerW = width - 8.dp.roundToPx() - inner * 2
        val height = placeables.maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            placeables.forEachIndexed { i, p ->
                val cx = inner + innerW * i / (placeables.size - 1)
                val x = (cx - p.width / 2).coerceIn(0, max(0, width - p.width))
                p.placeRelative(x, 0)
            }
        }
    }
}

@Composable
private fun HatchSwatch(color: Color) {
    Spacer(
        Modifier.size(12.dp).drawWithCache {
            val path = hatchPath(0f, 0f, size.width, size.height, 3.dp.toPx())
            val stroke = Stroke(1.dp.toPx())
            val border = Stroke(1.dp.toPx())
            onDrawBehind {
                clipRect { drawPath(path, color, alpha = 0.75f, style = stroke) }
                drawRect(color, style = border, alpha = 0.6f)
            }
        }
    )
}

// Segmented API-format tabs (settings.md 2.5)

/**
 * A segmented control with a sand note block under it that changes with the selection (the add
 * provider sheet's API format: OpenAI-compatible · OpenRouter · Gemini, with the schema note and a
 * link). Content colour on sand (secondary text fails on sand). The note text updates in place.
 */
@Composable
fun LumaSegmentedNote(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    note: String,
    modifier: Modifier = Modifier,
    linkLabel: String? = null,
    onLink: (() -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        LumaSegmentedControl(labels = labels, selectedIndex = selectedIndex, onSelect = onSelect)
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.fillMaxWidth()
                .background(colors.accentContainer, NoteShape)
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            LumaText(note, style = LumaTheme.typography.body, color = colors.onAccentContainer)
            if (linkLabel != null && onLink != null) {
                LumaLinkButton(linkLabel, onClick = onLink)
            }
        }
    }
}

private val NoteShape = RoundedCornerShape(14.dp)

// Spending (settings.md 2.4)

/**
 * A sentence with one tappable value ("Ask me before a preview costs more than **$0.25**."): the
 * value is a dotted-underlined bronze button with a 48dp target that opens the money sheet. Wraps
 * at large font scales.
 */
@Composable
fun LumaSentenceValue(
    prefix: String,
    value: String,
    onValueClick: () -> Unit,
    modifier: Modifier = Modifier,
    suffix: String = "",
    valueClickLabel: String? = null,
) {
    val colors = LumaTheme.colors
    val style = LumaTheme.typography.title
    val accent = colors.accent
    FlowRow(modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center) {
        if (prefix.isNotEmpty()) {
            LumaText(prefix, style = style, modifier = Modifier.align(Alignment.CenterVertically))
        }
        Box(
            Modifier.heightIn(min = LumaTheme.layout.minTouchTarget)
                .lumaClickable(
                    shape = LumaTheme.shapes.control,
                    onClickLabel = valueClickLabel,
                    onClick = onValueClick,
                )
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            LumaText(
                value,
                style = LumaTheme.typography.titleNumeric,
                color = accent,
                modifier =
                    Modifier.drawWithCache {
                        val w = 1.5.dp.toPx()
                        val dot = 2.dp.toPx()
                        // Round caps on near-zero dashes draw dots.
                        val dots = PathEffect.dashPathEffect(floatArrayOf(0.1f, dot + w))
                        val y = size.height - w
                        onDrawBehind {
                            drawLine(
                                accent,
                                Offset(0f, y),
                                Offset(size.width, y),
                                w,
                                StrokeCap.Round,
                                dots,
                            )
                        }
                    },
            )
        }
        if (suffix.isNotEmpty()) {
            LumaText(suffix, style = style, modifier = Modifier.align(Alignment.CenterVertically))
        }
    }
}

/**
 * The spending block (settings.md 2.4): sentence lines ([LumaSentenceValue]) in [content], then a
 * 6dp meter (`scaleX` = [spent], spent / limit, read in the graphics layer) and the caption ("$0.84
 * spent this month · resets 1 Nov · counted on this phone"). Pass `spent = null` when there is no
 * limit (no meter).
 */
@Composable
fun LumaSpendSentence(
    caption: () -> String,
    modifier: Modifier = Modifier,
    spent: (() -> Float)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LumaTheme.colors
    val track = colors.accentContainer
    val fill = colors.accent
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        content()
        if (spent != null) {
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(6.dp).background(track, LumaTheme.shapes.pill)) {
                Spacer(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            scaleX = spent().coerceIn(0f, 1f)
                            transformOrigin = MeterOrigin
                        }
                        .background(fill, LumaTheme.shapes.pill)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        LumaLiveText(caption, LumaTheme.typography.bodyNumeric, colors.contentSecondary)
    }
}

private val MeterOrigin = TransformOrigin(0f, 0.5f)

/**
 * The money sheet (settings.md 2.4): a large tabular value with − and + steppers, preset chips,
 * then the secondary and primary actions. Built on [LumaBottomSheet]; every value is hoisted (the
 * caller formats money and steps it: $0.05 for the threshold, $1 for the limit).
 */
@Composable
fun LumaMoneySheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    title: String,
    value: String,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    presets: List<String>,
    selectedPreset: Int,
    onPreset: (Int) -> Unit,
    primaryLabel: String,
    onPrimary: () -> Unit,
    modifier: Modifier = Modifier,
    caption: String? = null,
    secondaryLabel: String = "Cancel",
    onSecondary: () -> Unit = onDismissRequest,
    incrementLabel: String = "Increase",
    decrementLabel: String = "Decrease",
    canIncrement: Boolean = true,
    canDecrement: Boolean = true,
) {
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        title = title,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            LumaIconButton(
                LumaIcons.Minus,
                contentDescription = decrementLabel,
                onClick = onDecrement,
                style = LumaIconButtonStyle.Plain,
                enabled = canDecrement,
            )
            LumaText(
                value,
                style = LumaTheme.typography.headlineNumeric,
                modifier = Modifier.semantics { stateDescription = value },
            )
            LumaIconButton(
                LumaIcons.Plus,
                contentDescription = incrementLabel,
                onClick = onIncrement,
                style = LumaIconButtonStyle.Plain,
                enabled = canIncrement,
            )
        }
        if (caption != null) {
            LumaText(
                caption,
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            presets.forEachIndexed { i, label ->
                LumaFilterChip(
                    label = label,
                    selected = i == selectedPreset,
                    onSelectedChange = { onPreset(i) },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LumaButton(
                secondaryLabel,
                onClick = onSecondary,
                style = LumaButtonStyle.Secondary,
                modifier = Modifier.weight(1f),
            )
            LumaButton(primaryLabel, onClick = onPrimary, modifier = Modifier.weight(1f))
        }
    }
}

// Reference photo slots (settings.md 2.7)

/**
 * One reference slot (3:4, 12dp radius): the photo with an optional quality [badge] ("Head to
 * toe"), the slot name, a caption (date or "Optional") and Replace / Remove text buttons; an empty
 * slot is a dashed frame with a plus that calls [onAdd]. Lay several out with [LumaReferenceSlots]
 * and `Modifier.weight(1f)`.
 */
@Composable
fun LumaReferenceSlot(
    photo: Painter?,
    label: String,
    caption: String,
    modifier: Modifier = Modifier,
    badge: String? = null,
    onAdd: (() -> Unit)? = null,
    onReplace: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    addContentDescription: String = "Add $label",
    replaceLabel: String = "Replace",
    removeLabel: String = "Remove",
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.control
    val radius = LumaTheme.shapes.controlRadius
    val outline = colors.outline
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
            if (photo != null) {
                LumaImage(photo, Modifier.fillMaxSize(), shape = shape)
                if (badge != null) {
                    LumaLabelChip(badge, Modifier.align(Alignment.BottomStart).padding(6.dp))
                }
            } else {
                Box(
                    Modifier.fillMaxSize()
                        .drawWithCache {
                            val w = 1.dp.toPx()
                            val stroke =
                                Stroke(
                                    w,
                                    pathEffect =
                                        PathEffect.dashPathEffect(
                                            floatArrayOf(6.dp.toPx(), 4.dp.toPx())
                                        ),
                                )
                            val r = CornerRadius(radius.toPx())
                            onDrawBehind {
                                drawRoundRect(
                                    outline,
                                    topLeft = Offset(w / 2f, w / 2f),
                                    size = Size(size.width - w, size.height - w),
                                    cornerRadius = r,
                                    style = stroke,
                                )
                            }
                        }
                        .then(
                            if (onAdd != null)
                                Modifier.lumaClickable(
                                        shape = shape,
                                        onClickLabel = addContentDescription,
                                        onClick = onAdd,
                                    )
                                    .semantics { contentDescription = addContentDescription }
                            else Modifier
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    LumaIcon(
                        LumaIcons.Plus,
                        contentDescription = null,
                        tint = colors.contentSecondary,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        LumaText(label, style = LumaTheme.typography.controlSmall, maxLines = 2)
        LumaText(
            caption,
            style = LumaTheme.typography.caption,
            color = colors.contentSecondary,
            maxLines = 1,
        )
        if (photo != null && (onReplace != null || onRemove != null)) {
            FlowRow {
                if (onReplace != null) {
                    LumaButton(
                        replaceLabel,
                        onClick = onReplace,
                        style = LumaButtonStyle.Text,
                        size = LumaButtonSize.Compact,
                    )
                }
                if (onRemove != null) {
                    LumaButton(
                        removeLabel,
                        onClick = onRemove,
                        style = LumaButtonStyle.Text,
                        size = LumaButtonSize.Compact,
                    )
                }
            }
        }
    }
}

/** Row of [LumaReferenceSlot]s with 12dp gaps (three slots on a phone). */
@Composable
fun LumaReferenceSlots(
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

// Check sequence (settings.md 2.6)

/** One step's status. Every status changes the text too; colour is never alone. */
enum class LumaCheckStatus {
    Pending,
    Running,
    Pass,
    Warn,
    Fail,
}

/** One step of a check sequence. Each field is its own state, so a step updates in place. */
@Stable
class LumaCheckStep(initialText: String) {
    var status by mutableStateOf(LumaCheckStatus.Pending)
    var text by mutableStateOf(initialText)
    var detail by androidx.compose.runtime.mutableStateOf<String?>(null)
    /** Optional action under the detail ("Add credit ↗"). */
    var actionLabel by androidx.compose.runtime.mutableStateOf<String?>(null)
    var onAction: (() -> Unit)? = null
}

/**
 * A fixed set of steps, created once (settings.md 12 "Async rows"): each step row reads only its
 * own step, so step 3 finishing never recomposes steps 1, 2 and 4.
 */
@Stable
class LumaCheckSequenceState(labels: List<String>) {
    private val initial = labels.toList()
    val steps: List<LumaCheckStep> = initial.map(::LumaCheckStep)

    /** Back to pending with the initial texts (before "Test again"). */
    fun reset() {
        steps.forEachIndexed { i, s ->
            s.status = LumaCheckStatus.Pending
            s.text = initial[i]
            s.detail = null
            s.actionLabel = null
            s.onAction = null
        }
    }

    /** True when every step passed or warned. */
    val passed: Boolean
        get() = steps.all { it.status == LumaCheckStatus.Pass || it.status == LumaCheckStatus.Warn }
}

@Composable
fun rememberLumaCheckSequenceState(labels: List<String>): LumaCheckSequenceState =
    remember(labels) { LumaCheckSequenceState(labels) }

/**
 * Test-connection steps (settings.md 2.6): a 22dp status circle, the step text (body 14/20) and an
 * optional caption and action. Pending is a hollow divider ring; running a ring with a rotating
 * bronze arc (graphics-layer rotation; reduced motion: a static half-opacity ring); pass a check on
 * success; fail "!" on error; warn "!" on bronze. A polite live region announces finished steps.
 */
@Composable
fun LumaCheckSequence(state: LumaCheckSequenceState, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics {
            liveRegion = LiveRegionMode.Polite
        },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        state.steps.forEach { CheckStepRow(it) }
    }
}

@Composable
private fun CheckStepRow(step: LumaCheckStep) {
    lumaProbe("LumaCheckStep")
    val colors = LumaTheme.colors
    val status = step.status
    Row(verticalAlignment = Alignment.Top) {
        CheckGlyph(status)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            LumaText(
                step.text,
                style = LumaTheme.typography.body,
                color =
                    if (status == LumaCheckStatus.Pending) colors.contentSecondary
                    else colors.content,
            )
            step.detail?.let {
                LumaText(it, style = LumaTheme.typography.caption, color = colors.contentSecondary)
            }
            step.actionLabel?.let { label ->
                LumaLinkButton(label, onClick = { step.onAction?.invoke() })
            }
        }
    }
}

@Composable
private fun CheckGlyph(status: LumaCheckStatus) {
    val colors = LumaTheme.colors
    val reduced = LumaTheme.motion.reduced
    val spin: State<Float>? =
        if (status == LumaCheckStatus.Running && !reduced) {
            rememberInfiniteTransition(label = "check")
                .animateFloat(
                    0f,
                    360f,
                    infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
                    label = "spin",
                )
        } else null
    val divider = colors.divider
    val accent = colors.accent
    val success = colors.success
    val error = colors.error
    val mark = colors.surface
    Box(Modifier.padding(top = 1.dp).size(22.dp)) {
        Spacer(
            Modifier.fillMaxSize().drawWithCache {
                val sw = 2.dp.toPx()
                val r = size.minDimension / 2f
                val ring = Stroke(sw)
                val markStroke = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val check =
                    Path().apply {
                        moveTo(size.width * 0.28f, size.height * 0.52f)
                        lineTo(size.width * 0.44f, size.height * 0.68f)
                        lineTo(size.width * 0.74f, size.height * 0.36f)
                    }
                onDrawBehind {
                    when (status) {
                        LumaCheckStatus.Pending -> drawCircle(divider, r - sw / 2f, style = ring)
                        LumaCheckStatus.Running ->
                            drawCircle(
                                divider,
                                r - sw / 2f,
                                style = ring,
                                alpha = if (reduced) 0.5f else 1f,
                            )
                        LumaCheckStatus.Pass -> {
                            drawCircle(success, r)
                            drawPath(check, mark, style = markStroke)
                        }
                        LumaCheckStatus.Warn,
                        LumaCheckStatus.Fail -> {
                            drawCircle(if (status == LumaCheckStatus.Fail) error else accent, r)
                            val x = size.width / 2f
                            drawLine(
                                mark,
                                Offset(x, size.height * 0.26f),
                                Offset(x, size.height * 0.58f),
                                sw,
                                StrokeCap.Round,
                            )
                            drawCircle(mark, sw * 0.7f, Offset(x, size.height * 0.74f))
                        }
                    }
                }
            }
        )
        if (spin != null) {
            // The arc is recorded once and turned in the graphics layer: no re-record per frame.
            Spacer(
                Modifier.fillMaxSize()
                    .graphicsLayer { rotationZ = spin.value }
                    .drawWithCache {
                        val sw = 2.dp.toPx()
                        val stroke = Stroke(sw, cap = StrokeCap.Round)
                        val arcSize = Size(size.width - sw, size.height - sw)
                        onDrawBehind {
                            drawArc(
                                accent,
                                0f,
                                100f,
                                false,
                                Offset(sw / 2f, sw / 2f),
                                arcSize,
                                style = stroke,
                            )
                        }
                    }
            )
        }
    }
}

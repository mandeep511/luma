package app.luma.feature.all

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.TimelineDay
import app.luma.core.model.TimelineLayout
import app.luma.designsystem.component.LumaDateScrubber
import app.luma.designsystem.component.LumaDetentWarp
import app.luma.designsystem.component.LumaRailAnnotation
import app.luma.designsystem.component.LumaRailTicks
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * The latest layout landmarks for a running scrub. Plain fields, not snapshot state: a discovery
 * relayout must update the mapping without cancelling the pointer input under the finger.
 */
private class RailGestureLandmarks {
    var layout: TimelineLayout = TimelineLayout.Empty
    var last: Int = 1
    var months: FloatArray = FloatArray(0)
    var years: FloatArray = FloatArray(0)
}

/** Scrub state shared by the rail's draw lambdas and its gesture. */
@Stable
internal class RailState {
    var scrubbing by mutableStateOf(false)
    /** Thumb position while scrubbing (0..1), read only in draw. */
    var scrubFraction by mutableFloatStateOf(0f)
    /** Grid index the scrub currently targets. */
    var targetIndex by mutableIntStateOf(0)
    /**
     * Bubble granularity. Written only when the smoothed speed crosses a threshold, so a fast
     * scrub does not recompose the bubble per frame.
     */
    var labelLevel by mutableIntStateOf(RailLabelLevel.Day.ordinal)
    val visibility = Animatable(0f)
}

/**
 * The date rail over the grid's end edge.
 *
 * **Scale.** Position on the rail maps monotonically to the grid index, so a month with 2,000
 * photos gets proportionally more travel than one with 20, and empty years never become blank
 * travel. Month ticks show where the calendar falls on that scale; year starts are major ticks and
 * crowded month ticks are omitted rather than smeared together.
 *
 * **At rest it is a mark, not a lane.** A 2dp pill sits at the current place in the library before
 * anyone touches it. It is ink, not a control: the finger target appears with the full instrument,
 * because an invisible strip over the photos would eat a tile's tap. A scroll brings the full
 * instrument in; 1.5s after the grid stops it fades back to the mark.
 *
 * **Scrub.** The thumb is drawn at the finger. The content follows a de-clicked detent
 * ([LumaDetentWarp]): the content lingers at a year or month boundary while the finger keeps
 * moving, then catches up. Only boundaries that are at least 16dp apart under the finger are
 * detentable, so a large library feels years and a small one feels months. Detents switch off above
 * 240dp/s; a fast scrub is never slowed. Release settles onto a boundary only within half a detent
 * window and only when the content is within 1.5 rows.
 *
 * **Label.** The bubble says the day below 150dp/s, the month below 700, and the year above (the
 * coarse fact leads; the precise one is earned by slowing down). Haptics fire on a real boundary
 * crossing: a year always, a month only below 400dp/s, never one per row.
 *
 * **Tap** on the visible rail (no movement) opens the date picker; the floating day pill and the
 * accessibility actions are the always-available paths. The rail's actions live on its own 48dp
 * node.
 *
 * **Abandon.** A cancelled gesture (system back swipe, palm) restores the previous viewport.
 *
 * Recomposition: thumb position, label level and visibility are state read by draw lambdas; the
 * bubble text is a derived state that changes only when the day, month, year or level changes.
 */
@Composable
internal fun DateRail(
    layout: TimelineLayout,
    grid: LazyGridState,
    labels: DateLabels,
    pipeline: ThumbnailPipeline,
    columns: Int,
    onDeepJump: (fromIndex: Int, fromOffset: Int) -> Unit,
    onOpenDatePicker: () -> Unit,
    modifier: Modifier = Modifier,
    /** Held days as read-only rail intervals (the grid's selection, passed in as values). */
    heldSpans: List<ClosedFloatingPointRange<Float>> = emptyList(),
    /**
     * False while the grid is selecting: the rail is then an indicator of what was taken, not an
     * instrument, so it takes no touch and opens nothing.
     */
    scrubbable: Boolean = true,
) {
    if (layout.itemCount < MIN_ITEMS_FOR_RAIL) return
    val rail = remember { RailState() }
    val held = heldSpans.isNotEmpty()
    val motion = LumaTheme.motion
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    val density = LocalDensity.current
    val scrub = motion.scrub
    val currentDeepJump by rememberUpdatedState(onDeepJump)
    val currentPicker by rememberUpdatedState(onOpenDatePicker)
    val last = (layout.itemCount + AllViewModel.FIRST_TIMELINE_INDEX - 1).coerceAtLeast(1)

    // Month landmarks on the photo-count scale, and which of them start a year.
    val monthFractions =
        remember(layout) {
            FloatArray(layout.monthCount) {
                (AllViewModel.FIRST_TIMELINE_INDEX + layout.headerIndex(layout.monthStart(it)))
                    .toFloat() / last
            }
        }
    val yearStarts =
        remember(layout) {
            val flags = BooleanArray(layout.monthCount)
            var previous = Int.MIN_VALUE
            for (m in 0 until layout.monthCount) {
                val day = layout.day(layout.monthStart(m))
                // yearOf expects a monthKey, not an epoch day. Passing the day made every ~12
                // days look like a new year and produced duplicate year labels on device.
                val year =
                    if (day == TimelineDay.UNDATED) day
                    else TimelineDay.yearOf(TimelineDay.monthKey(day))
                flags[m] = year != previous
                previous = year
            }
            flags
        }
    val yearFractions =
        remember(layout, monthFractions, yearStarts) {
            val out = ArrayList<Float>(8)
            for (m in monthFractions.indices) if (yearStarts[m]) out += monthFractions[m]
            out.toFloatArray()
        }
    val ticks =
        remember(monthFractions, yearStarts) {
            LumaRailTicks(monthFractions, majorEvery = Int.MAX_VALUE, major = yearStarts)
        }
    // Year landmarks, like Google Photos' collision-culled section labels. The rail drops month
    // ticks when they would become a comb; the years remain legible without a tick every month.
    val annotations =
        remember(layout, labels, monthFractions, yearStarts) {
            val years = yearStarts.count { it }
            val stride = if (years <= 12) 1 else (years + 11) / 12
            val out = ArrayList<LumaRailAnnotation>((years / stride) + 1)
            var seen = 0
            for (m in yearStarts.indices) {
                if (!yearStarts[m]) continue
                if (seen % stride == 0) {
                    val key = TimelineDay.monthKey(layout.day(layout.monthStart(m)))
                    out += LumaRailAnnotation(monthFractions[m], labels.year(key))
                }
                seen++
            }
            out
        }

    // A scrub reads the newest landmarks every frame instead of restarting when discovery
    // publishes a new layout. The gesture is owned until the finger lifts.
    val gestureLandmarks = remember { RailGestureLandmarks() }
    gestureLandmarks.layout = layout
    gestureLandmarks.last = last
    gestureLandmarks.months = monthFractions
    gestureLandmarks.years = yearFractions

    LaunchedEffect(rail, motion, held) {
        if (held) {
            // A held day is a mark in time: the rail comes up and stays while the day is held,
            // instead of waiting for a scroll to prove it exists.
            rail.visibility.animateTo(1f, motion.datePillIn)
            return@LaunchedEffect
        }
        snapshotFlow { grid.isScrollInProgress || rail.scrubbing }
            .collectLatest { active ->
                if (active) rail.visibility.animateTo(1f, motion.datePillIn)
                else {
                    delay(LumaDurations.DATE_RAIL_IDLE_HIDE.toLong())
                    rail.visibility.animateTo(0f, motion.datePillOut)
                }
            }
    }

    val monthLabel by
        remember(layout, labels) {
            derivedStateOf { labels.monthYear(monthKeyAt(layout, currentIndex(rail, grid))) }
        }
    val bubbleText by
        remember(layout, labels) {
            derivedStateOf {
                if (!rail.scrubbing) ""
                else
                    when (rail.labelLevel) {
                        RailLabelLevel.Year.ordinal ->
                            labels.year(monthKeyAt(layout, rail.targetIndex))
                        RailLabelLevel.Month.ordinal ->
                            labels.monthYear(monthKeyAt(layout, rail.targetIndex))
                        else -> labels.day(dayAt(layout, rail.targetIndex))
                    }
            }
        }
    val monthYear by
        remember(layout, labels) {
            derivedStateOf { labels.monthYear(monthKeyAt(layout, currentIndex(rail, grid))) }
        }
    // The finger target exists only while the rail is really up. A resting rail is ink, not a
    // control: an invisible strip over the photos would eat the tap that belonged to a tile.
    // derivedStateOf flips once at the half-way point of the fade, so the fade itself never
    // recomposes this screen.
    val interactive by remember { derivedStateOf { rail.visibility.value > 0.5f } }

    Box(modifier.fillMaxSize()) {
        LumaDateScrubber(
            thumbFraction = {
                if (rail.scrubbing) rail.scrubFraction
                else if (!grid.canScrollForward) 1f else grid.firstVisibleItemIndex.toFloat() / last
            },
            visibility = { rail.visibility.value },
            active = { rail.scrubbing },
            bubbleText = bubbleText,
            onBubbleClick = onOpenDatePicker,
            monthLabel = monthLabel,
            ticks = ticks,
            heldSpans = heldSpans,
            annotations = annotations,
            restMark = {
                // At the very top the title and first header already say where you are; a mark
                // there reads as a stray divider beside the "On this day" chevron. It appears
                // once the library has actually moved, and then stays as the quiet affordance.
                if (held || grid.firstVisibleItemIndex <= 1) 0f
                else 1f - rail.visibility.value
            },
            // The drawing layer is full-screen by design; it carries no semantics, so TalkBack
            // focus never becomes a grid-sized control.
            modifier = Modifier.fillMaxSize(),
        )
        // One rail node owns the accessible control and the finger target. It is 48dp wide, never
        // the width of the grid, so it cannot occlude a photo's own semantics.
        Box(
            Modifier.align(Alignment.TopEnd)
                .width(scrub.railHitWidth)
                .fillMaxHeight()
                .semantics {
                    contentDescription = monthYear
                    customActions =
                        listOf(
                            CustomAccessibilityAction("Choose a date") {
                                currentPicker()
                                true
                            },
                            CustomAccessibilityAction("Previous month") {
                                stepMonth(layout, grid, +1)
                                true
                            },
                            CustomAccessibilityAction("Next month") {
                                stepMonth(layout, grid, -1)
                                true
                            },
                        )
                }
                .then(
                    if (scrubbable && interactive)
                        Modifier.pointerInput(motion, scrub) {
                            // The gesture owns these locals for its lifetime; each pointer event
                            // refreshes them from the latest layout. A discovery relayout can no
                            // longer cancel the scrub (the previous key restarted pointerInput).
                            var layout: TimelineLayout = gestureLandmarks.layout
                            var last: Int = gestureLandmarks.last
                            var monthFractions: FloatArray = gestureLandmarks.months
                            var yearFractions: FloatArray = gestureLandmarks.years
                            val thumbHalf = scrub.thumbHeight.toPx() / 2f
                            val track = (size.height - thumbHalf * 2f).coerceAtLeast(1f)
                            val minSpacingPx = scrub.minDetentSpacing.toPx()
                            val fadeStartPx = scrub.assistFadeStart.toPx()
                            val fadeEndPx = scrub.assistFadeEnd.toPx()
                            val monthTickMaxSpeedPx = scrub.monthTickMaxSpeed.toPx()
                            val dayLabelPx = scrub.labelDayMaxSpeed.toPx()
                            val monthLabelPx = scrub.labelMonthMaxSpeed.toPx()
                            val smoothing = scrub.speedSmoothingMillis.toFloat()
                            val tracker = VelocityTracker()
                            coroutineScope {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val startIndex = grid.firstVisibleItemIndex
                                    val startOffset = grid.firstVisibleItemScrollOffset
                                    val startFraction =
                                        if (!grid.canScrollForward) 1f
                                        else startIndex.toFloat() / last
                                    down.consume()
                                    tracker.resetTracking()
                                    var moved = false
                                    var finger = startFraction * track
                                    var smoothed = 0f
                                    var haveSpeed = false
                                    var lastUptime = down.uptimeMillis
                                    var lastMonth = Int.MIN_VALUE
                                    var lastYear = Int.MIN_VALUE
                                    var fingerFraction = startFraction
                                    rail.scrubFraction = startFraction
                                    rail.targetIndex = startIndex
                                    rail.labelLevel = RailLabelLevel.Day.ordinal
                                    rail.scrubbing = true
                                    pipeline.setInteracting(true)
                                    haptics.perform(view, LumaHapticEvent.ScrubEnter)
                                    var completed = false
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            layout = gestureLandmarks.layout
                                            last = gestureLandmarks.last
                                            monthFractions = gestureLandmarks.months
                                            yearFractions = gestureLandmarks.years
                                            val c =
                                                event.changes.fastFirstOrNull { it.id == down.id }
                                            if (c == null || !c.pressed) {
                                                completed = true
                                                break
                                            }
                                            tracker.addPosition(c.uptimeMillis, c.position)
                                            if (
                                                !moved &&
                                                    abs(c.position.y - down.position.y) >
                                                        viewConfiguration.touchSlop
                                            ) {
                                                moved = true
                                            }
                                            event.changes.fastForEach(PointerInputChange::consume)
                                            if (!moved) continue

                                            finger = (c.position.y - thumbHalf).coerceIn(0f, track)
                                            fingerFraction = finger / track

                                            // Speed is what decides both the label and whether a
                                            // detent is allowed to exist at all.
                                            val raw = abs(tracker.calculateVelocity().y)
                                            val dt = (c.uptimeMillis - lastUptime).toFloat()
                                            lastUptime = c.uptimeMillis
                                            smoothed =
                                                if (!haveSpeed) raw
                                                else
                                                    lowPassSpeed(
                                                        smoothed,
                                                        raw,
                                                        dt,
                                                        smoothing,
                                                    )
                                            haveSpeed = true
                                            val levelOrdinal =
                                                railLabelLevel(smoothed, dayLabelPx, monthLabelPx)
                                                    .ordinal
                                            if (rail.labelLevel != levelOrdinal)
                                                rail.labelLevel = levelOrdinal

                                            val level =
                                                railDetentLevel(
                                                    fingerFraction,
                                                    monthFractions,
                                                    yearFractions,
                                                    track,
                                                    minSpacingPx,
                                                )
                                            val boundary =
                                                detentBoundary(
                                                    fingerFraction,
                                                    level,
                                                    monthFractions,
                                                    yearFractions,
                                                )
                                            val strength =
                                                if (motion.reduced) 0f
                                                else
                                                    LumaDetentWarp.strength(
                                                        smoothed,
                                                        fadeStartPx,
                                                        fadeEndPx,
                                                    )
                                            val halfWidth =
                                                detentHalfWidth(
                                                    level,
                                                    fingerFraction,
                                                    monthFractions,
                                                    yearFractions,
                                                    track,
                                                    scrub,
                                                    density.density,
                                                )
                                            val depth =
                                                when (level) {
                                                    RailDetentLevel.Year -> scrub.detentDepthYear
                                                    RailDetentLevel.Month -> scrub.detentDepthMonth
                                                    RailDetentLevel.None -> 0f
                                                }
                                            val assisted =
                                                LumaDetentWarp.warp(
                                                    finger,
                                                    boundary * track,
                                                    halfWidth,
                                                    depth,
                                                    strength,
                                                )
                                            // The thumb is drawn at the finger; only the content is
                                            // warped. Direct manipulation is never bent.
                                            rail.scrubFraction = fingerFraction
                                            val index = railIndexFor(assisted / track, last)
                                            if (index != rail.targetIndex) {
                                                rail.targetIndex = index
                                                grid.requestScrollToItem(index)
                                            }

                                            val month = monthKeyAt(layout, index)
                                            if (lastMonth != Int.MIN_VALUE && month != lastMonth) {
                                                val year =
                                                    if (month == TimelineDay.UNDATED) month
                                                    else TimelineDay.yearOf(month)
                                                when {
                                                    year != lastYear ->
                                                        haptics.perform(
                                                            view,
                                                            LumaHapticEvent.YearCross,
                                                        )
                                                    smoothed <= monthTickMaxSpeedPx ->
                                                        haptics.perform(
                                                            view,
                                                            LumaHapticEvent.MonthCross,
                                                        )
                                                }
                                                lastYear = year
                                            } else if (lastMonth == Int.MIN_VALUE) {
                                                lastYear =
                                                    if (month == TimelineDay.UNDATED) month
                                                    else TimelineDay.yearOf(month)
                                            }
                                            lastMonth = month
                                        }
                                    } catch (e: CancellationException) {
                                        // Abandoned (pointer cancelled): put the viewport back.
                                        grid.requestScrollToItem(startIndex, startOffset)
                                        rail.scrubbing = false
                                        pipeline.setInteracting(false)
                                        throw e
                                    }
                                    if (completed && !moved) {
                                        rail.scrubbing = false
                                        pipeline.setInteracting(false)
                                        currentPicker()
                                        return@awaitEachGesture
                                    }
                                    // Release: settle only inside half a detent window and only
                                    // when the content is close. Otherwise the library stays where
                                    // the finger left it.
                                    val releaseLevel =
                                        railDetentLevel(
                                            fingerFraction,
                                            monthFractions,
                                            yearFractions,
                                            track,
                                            minSpacingPx,
                                        )
                                    val releaseBoundary =
                                        detentBoundary(
                                            fingerFraction,
                                            releaseLevel,
                                            monthFractions,
                                            yearFractions,
                                        )
                                    val releaseStrength =
                                        if (motion.reduced) 0f
                                        else
                                            LumaDetentWarp.strength(
                                                smoothed,
                                                fadeStartPx,
                                                fadeEndPx,
                                            )
                                    val releaseHalfWidth =
                                        detentHalfWidth(
                                            releaseLevel,
                                            fingerFraction,
                                            monthFractions,
                                            yearFractions,
                                            track,
                                            scrub,
                                            density.density,
                                        )
                                    val boundaryIndex = railIndexFor(releaseBoundary, last)
                                    if (
                                        shouldSettleOnDetent(
                                            fingerFraction,
                                            releaseBoundary,
                                            track,
                                            releaseHalfWidth,
                                            releaseStrength,
                                            rowsBetween(
                                                rail.targetIndex,
                                                boundaryIndex,
                                                columns,
                                            ),
                                            scrub.settleMaxRows,
                                        )
                                    ) {
                                        rail.targetIndex = boundaryIndex
                                        launch { grid.animateScrollToItem(boundaryIndex) }
                                    }
                                    if (abs(rail.targetIndex - startIndex) > DEEP_JUMP_ITEMS) {
                                        currentDeepJump(startIndex, startOffset)
                                    }
                                    rail.scrubbing = false
                                    pipeline.setInteracting(false)
                                }
                            }
                        }
                    else Modifier
                )
        )
    }
}

/** The grid index the rail describes right now. */
private fun currentIndex(rail: RailState, grid: LazyGridState): Int =
    if (rail.scrubbing) rail.targetIndex else grid.firstVisibleItemIndex

private fun timelineIndex(layout: TimelineLayout, gridIndex: Int): Int =
    (gridIndex - AllViewModel.FIRST_TIMELINE_INDEX).coerceIn(
        0,
        (layout.itemCount - 1).coerceAtLeast(0),
    )

internal fun dayAt(layout: TimelineLayout, gridIndex: Int): Int {
    if (layout.itemCount == 0) return TimelineDay.UNDATED
    return layout.day(layout.dayIndexAtItem(timelineIndex(layout, gridIndex)))
}

private fun monthKeyAt(layout: TimelineLayout, gridIndex: Int): Int =
    TimelineDay.monthKey(dayAt(layout, gridIndex))

/**
 * Half-width of the active detent in px, capped at a share of the local spacing so two boundaries
 * can never claim the same finger travel.
 */
private fun detentHalfWidth(
    level: RailDetentLevel,
    fingerFraction: Float,
    monthFractions: FloatArray,
    yearFractions: FloatArray,
    trackPx: Float,
    scrub: app.luma.designsystem.theme.LumaScrubTokens,
    density: Float,
): Float {
    val fractions =
        when (level) {
            RailDetentLevel.Month -> monthFractions
            RailDetentLevel.Year -> yearFractions
            RailDetentLevel.None -> return 0f
        }
    val index = nearestBoundaryIndex(fractions, fingerFraction)
    if (index < 0) return 0f
    val tokenHalf =
        when (level) {
            RailDetentLevel.Year -> scrub.detentHalfWidthYear.value * density
            RailDetentLevel.Month -> scrub.detentHalfWidthMonth.value * density
            RailDetentLevel.None -> 0f
        }
    return min(tokenHalf, localSpacing(fractions, index) * trackPx * scrub.detentMaxSpacingShare)
}

/** Accessibility step: [direction] +1 = older month, -1 = newer month. */
private fun stepMonth(layout: TimelineLayout, grid: LazyGridState, direction: Int) {
    if (layout.itemCount == 0) return
    val current = layout.dayIndexAtItem(timelineIndex(layout, grid.firstVisibleItemIndex))
    var m = 0
    while (m + 1 < layout.monthCount && layout.monthStart(m + 1) <= current) m++
    val target = (m + direction).coerceIn(0, layout.monthCount - 1)
    grid.requestScrollToItem(
        AllViewModel.FIRST_TIMELINE_INDEX + layout.headerIndex(layout.monthStart(target))
    )
}

internal const val MIN_ITEMS_FOR_RAIL = 60
private const val DEEP_JUMP_ITEMS = 120

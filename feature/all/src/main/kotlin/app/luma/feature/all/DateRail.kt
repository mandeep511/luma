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
import app.luma.designsystem.component.LumaDateAttraction
import app.luma.designsystem.component.LumaDateScrubber
import app.luma.designsystem.component.LumaRailTicks
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Scrub state shared by the rail's draw lambdas and its gesture. */
@Stable
internal class RailState {
    var scrubbing by mutableStateOf(false)
    /** Thumb position while scrubbing (0..1), read only in draw. */
    var scrubFraction by mutableFloatStateOf(0f)
    /** Grid index the scrub currently targets. */
    var targetIndex by mutableIntStateOf(0)
    val visibility = Animatable(0f)
}

/**
 * The transient date rail (spec "The time lens", mock 02) over the grid's end edge.
 *
 * - **Scale:** photo-count. Position on the rail maps monotonically to the grid index, so a month
 *   with 2,000 photos gets proportionally more travel than one with 20, and empty years never
 *   become blank travel. Month ticks show where the calendar falls on that scale.
 * - **Appearance:** fades in while the grid scrolls, out 1.5 s after it stops. Its hit region
 *   exists only while visible, so the edge of the grid scrolls normally otherwise.
 * - **Scrub:** grabbing the rail maps the finger to a position, one grid jump per frame
 *   (`requestScrollToItem` coalesces). Soft attraction ([LumaDateAttraction]) pulls weakly toward a
 *   month boundary only while the finger moves slowly and only within the capture window; a slow
 *   release settles critically damped. Normal flings never snap.
 * - **Abandon:** a cancelled gesture (system back swipe, palm) restores the previous viewport.
 * - **Tap** on the rail (or the accessibility action) opens the date picker.
 *
 * Recomposition: thumb position and visibility are read in draw lambdas. The month label and the
 * bubble's date are derived states that change only when the month or day changes, and they
 * recompose only the scrubber.
 */
@Composable
internal fun DateRail(
    layout: TimelineLayout,
    grid: LazyGridState,
    labels: DateLabels,
    pipeline: ThumbnailPipeline,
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
    val attraction = remember(scrub, density) { LumaDateAttraction.from(scrub, density.density) }
    val currentDeepJump by rememberUpdatedState(onDeepJump)
    val currentPicker by rememberUpdatedState(onOpenDatePicker)
    val last = (layout.itemCount + AllViewModel.FIRST_TIMELINE_INDEX - 1).coerceAtLeast(1)

    // Month landmarks on the photo-count scale.
    val monthFractions =
        remember(layout) {
            FloatArray(layout.monthCount) {
                (AllViewModel.FIRST_TIMELINE_INDEX + layout.headerIndex(layout.monthStart(it)))
                    .toFloat() / last
            }
        }
    val ticks =
        remember(monthFractions) { LumaRailTicks(monthFractions, majorEvery = Int.MAX_VALUE) }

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
            derivedStateOf { labels.month(monthKeyAt(layout, currentIndex(rail, grid))) }
        }
    val bubbleText by
        remember(layout, labels) {
            derivedStateOf {
                if (!rail.scrubbing) "" else labels.day(dayAt(layout, rail.targetIndex))
            }
        }
    val interactive by remember {
        derivedStateOf { rail.scrubbing || rail.visibility.value > 0.5f }
    }
    val monthYear by
        remember(layout, labels) {
            derivedStateOf { labels.monthYear(monthKeyAt(layout, currentIndex(rail, grid))) }
        }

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
            // The drawing layer is full-screen by design; it carries no semantics, so TalkBack
            // focus never becomes a grid-sized control.
            modifier = Modifier.fillMaxSize(),
        )
        // The rail's accessibility target is the rail, not the screen: a full-size node with these
        // actions sat over every photo and swallowed the grid's own nodes. The strip is the same
        // 48dp the finger gets.
        Box(
            Modifier.align(Alignment.TopEnd).width(scrub.railHitWidth).fillMaxHeight().semantics {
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
        )
        if (interactive && scrubbable) {
            Box(
                Modifier.align(Alignment.TopEnd)
                    .width(scrub.railHitWidth)
                    .fillMaxHeight()
                    // The 48dp strip is the accessible control; its semantics no longer cover the
                    // photo grid. Actions match the scrub, picker and month steps.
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
                    .pointerInput(layout, attraction, motion) {
                        val thumbHalf = scrub.thumbHeight.toPx() / 2f
                        val tracker = VelocityTracker()
                        coroutineScope {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                val startIndex = grid.firstVisibleItemIndex
                                val startOffset = grid.firstVisibleItemScrollOffset
                                val track = (size.height - thumbHalf * 2f).coerceAtLeast(1f)
                                tracker.resetTracking()
                                attraction.reset()
                                var moved = false
                                var finger = 0f
                                var lastMonth = Int.MIN_VALUE
                                var lastYear = Int.MIN_VALUE
                                rail.scrubFraction = startIndex.toFloat() / last
                                rail.targetIndex = startIndex
                                rail.scrubbing = true
                                pipeline.setInteracting(true)
                                haptics.perform(view, LumaHapticEvent.ScrubEnter)
                                var completed = false
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val c = event.changes.fastFirstOrNull { it.id == down.id }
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
                                        val velocity = tracker.calculateVelocity().y
                                        val boundary =
                                            nearestBoundary(monthFractions, finger / track) * track
                                        val assisted = attraction.adjust(finger, velocity, boundary)
                                        val fraction = (assisted / track).coerceIn(0f, 1f)
                                        rail.scrubFraction = fraction
                                        val index = (fraction * last).roundToInt()
                                        if (index != rail.targetIndex) {
                                            rail.targetIndex = index
                                            grid.requestScrollToItem(index)
                                        }
                                        val month = monthKeyAt(layout, index)
                                        if (lastMonth != Int.MIN_VALUE && month != lastMonth) {
                                            val year =
                                                if (month == TimelineDay.UNDATED) month
                                                else TimelineDay.yearOf(month)
                                            haptics.perform(
                                                view,
                                                if (year != lastYear) LumaHapticEvent.YearCross
                                                else LumaHapticEvent.MonthCross,
                                            )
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
                                val velocity = tracker.calculateVelocity().y
                                val boundaryFraction =
                                    nearestBoundary(monthFractions, finger / track)
                                val settle =
                                    !motion.reduced &&
                                        attraction.shouldSettle(
                                            finger,
                                            velocity,
                                            boundaryFraction * track,
                                        )
                                if (settle) {
                                    // Within the capture window only: a few rows, critically
                                    // damped.
                                    val target = (boundaryFraction * last).roundToInt()
                                    rail.targetIndex = target
                                    launch { grid.animateScrollToItem(target) }
                                }
                                if (abs(rail.targetIndex - startIndex) > DEEP_JUMP_ITEMS) {
                                    currentDeepJump(startIndex, startOffset)
                                }
                                rail.scrubbing = false
                                pipeline.setInteracting(false)
                            }
                        }
                    }
            )
        }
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

/** Nearest month-boundary fraction to [fraction] (binary search over ascending fractions). */
internal fun nearestBoundary(fractions: FloatArray, fraction: Float): Float {
    if (fractions.isEmpty()) return fraction
    var lo = 0
    var hi = fractions.size - 1
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (fractions[mid] < fraction) lo = mid + 1 else hi = mid
    }
    val after = fractions[lo]
    val before = if (lo > 0) fractions[lo - 1] else after
    return if (abs(before - fraction) <= abs(after - fraction)) before else after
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

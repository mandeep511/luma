package app.luma.feature.all

import androidx.compose.runtime.saveable.SaverScope
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The date header as a batch unit ("the day closes"): one hold per day, ids as the only membership,
 * one shared sweep clock, and a rail interval derived from the layout. No Android or Compose UI is
 * involved.
 */
class DayPivotTest {
    private fun layout(): TimelineLayout =
        TimelineLayout(
            sort = MediaSort.Taken,
            days = intArrayOf(DAY_NEW, DAY_MID, DAY_OLD),
            counts = intArrayOf(3, 2, 4),
            snapshotSeq = 77L,
        )

    private fun hold(
        day: Int = DAY_NEW,
        start: Int = 0,
        ids: LongArray = longArrayOf(11, 12, 13),
        seq: Long = 77L,
    ) = DayHold(day, start, ids, seq)

    // ---- the scope ---------------------------------------------------------------------------

    @Test
    fun takingADaySelectsExactlyItsPhotosAndNoNeighbours() {
        val selection = SelectionState()
        selection.start(99) // the long-pressed photo that entered selection mode
        selection.hold(hold())

        assertEquals(4, selection.count)
        assertTrue(selection.isSelected(11))
        assertTrue(selection.isSelected(13))
        assertTrue("the long-pressed photo is untouched", selection.isSelected(99))
        assertFalse("the next day's first photo is not implied", selection.isSelected(21))
        assertEquals(DayState.Full, selection.dayState(hold()))
    }

    @Test
    fun aSecondTapDropsExactlyThatDay() {
        val selection = SelectionState()
        selection.start(99)
        val day = hold()
        selection.hold(day)
        selection.hold(hold(day = DAY_MID, start = 3, ids = longArrayOf(21, 22)))

        selection.releaseHold(day)

        assertEquals(3, selection.count)
        assertFalse(selection.isSelected(11))
        assertTrue("the other day stays", selection.isSelected(21))
        assertTrue("the single selection stays", selection.isSelected(99))
        assertNull(selection.holdFor(DAY_NEW))
        assertNotNull(selection.holdFor(DAY_MID))
    }

    @Test
    fun singleSelectionsAndDayHoldsCompose() {
        val selection = SelectionState()
        selection.start(11) // one photo of the day the header will take
        val day = hold()
        selection.hold(day)
        assertEquals(DayState.Full, selection.dayState(day))

        // Dropping one photo out of the held day is a partial day, not a lost hold.
        selection.set(12, false)
        assertEquals(DayState.Partial, selection.dayState(day))
        assertEquals(2, selection.daySelected(day))
        assertEquals(2, selection.count)

        // A photo outside the day is added: the scope sentence may no longer claim one day.
        selection.set(99, true)
        assertEquals(0, selection.heldDayCount())

        selection.releaseHold(day)
        assertEquals(1, selection.count)
        assertTrue(selection.isSelected(99))
    }

    @Test
    fun theScopeSentenceCountsDaysOnlyWhenTheWholeSelectionIsInThem() {
        val selection = SelectionState()
        selection.hold(hold())
        assertEquals(1, selection.heldDayCount())

        selection.hold(hold(day = DAY_MID, start = 3, ids = longArrayOf(21, 22)))
        assertEquals(2, selection.heldDayCount())

        selection.set(98, true)
        assertEquals(
            "a photo outside every held day makes the scope a guess",
            0,
            selection.heldDayCount(),
        )
    }

    @Test
    fun aDayCanBeTakenWithNoPhotoAlreadySelected() {
        val selection = SelectionState()
        selection.hold(hold())
        assertTrue(selection.active)
        assertEquals(3, selection.count)
    }

    @Test
    fun selectAllAndClearLeaveNoScopeBehind() {
        val selection = SelectionState()
        selection.total = 100
        selection.hold(hold())
        selection.selectAll()
        assertTrue(selection.holds.isEmpty())

        selection.hold(hold())
        selection.clear()
        assertTrue(selection.holds.isEmpty())
        assertEquals(0, selection.count)
    }

    @Test
    fun holdingIsRefusedUnderInvertedSelectAll() {
        val selection = SelectionState()
        selection.total = 100
        selection.selectAll()
        selection.hold(hold())
        assertTrue("a day inside select-all cannot be addressed exactly", selection.holds.isEmpty())
        assertTrue(selection.isSelected(11))
        assertEquals(100, selection.count)
    }

    @Test
    fun aHeldDaySurvivesAProcessDeathRoundTrip() {
        val selection = SelectionState()
        selection.hold(hold())
        selection.set(12, false)

        val saved = with(SaverScope { true }) { SelectionState.Saver.run { save(selection) } }
        val restored = requireNotNull(SelectionState.Saver.restore(requireNotNull(saved)))

        assertTrue(restored.active)
        assertTrue(restored.isSelected(11))
        assertFalse(restored.isSelected(12))
        val hold = requireNotNull(restored.holdFor(DAY_NEW))
        assertEquals(3, hold.ids.size)
        assertEquals(
            "the day is still the scope, minus one photo",
            DayState.Partial,
            restored.dayState(hold),
        )
        assertEquals(1, restored.heldDayCount())
    }

    @Test
    fun aRotationKeepsAPhotoSelectedOutsideTheHeldDay() {
        val selection = SelectionState()
        selection.start(99)
        selection.hold(hold())

        val saved = with(SaverScope { true }) { SelectionState.Saver.run { save(selection) } }
        val restored = requireNotNull(SelectionState.Saver.restore(requireNotNull(saved)))

        assertEquals(4, restored.count)
        assertTrue(restored.isSelected(99))
        assertEquals("two sources, so no scope sentence", 0, restored.heldDayCount())
        assertEquals(DayState.Full, restored.dayState(requireNotNull(restored.holdFor(DAY_NEW))))
    }

    // ---- the sweep ---------------------------------------------------------------------------

    @Test
    fun theWaveTravelsDownWhenTakingAndUpWhenDropping() {
        val rows = 4
        // Taking: row 0 is done first, the last row finishes exactly at progress 1.
        assertEquals(1f, dayWave(1f, row = 0, rows = rows, rise = true), 0f)
        assertEquals(0f, dayWave(0f, row = 0, rows = rows, rise = true), 0f)
        assertEquals(1f, dayWave(1f, row = rows - 1, rows = rows, rise = true), 0f)
        assertTrue(
            "a lower row lags the one above it",
            dayWave(0.12f, row = 1, rows, rise = true) < dayWave(0.12f, row = 0, rows, rise = true),
        )

        // Dropping: the same clock, mirrored, so the day returns toward its date.
        assertEquals(1f, dayWave(0f, row = rows - 1, rows, rise = false), 0f)
        assertEquals(0f, dayWave(1f, row = rows - 1, rows, rise = false), 0f)
        assertTrue(
            "the bottom row lets go first",
            dayWave(0.12f, row = rows - 1, rows, rise = false) <
                dayWave(0.12f, row = 0, rows, rise = false),
        )
    }

    @Test
    fun theWaveIsExactAtBothEndsForEveryRow() {
        for (rows in 1..12) {
            for (row in 0 until rows) {
                assertEquals(1f, dayWave(1f, row, rows, rise = true), 0f)
                assertEquals(0f, dayWave(1f, row, rows, rise = false), 0f)
            }
        }
    }

    @Test
    fun onlyCellsWhoseAnswerChangedTakePartInTheSweep() {
        val sweep = DaySweep()
        assertEquals(Float.NaN, sweep.valueFor(0), 0f)

        sweep.begin(
            startOrdinal = 10,
            count = 3,
            columns = 3,
            changedOrdinals = intArrayOf(11),
            rise = true,
        )
        assertTrue(sweep.running)
        assertEquals("outside the day's span", Float.NaN, sweep.valueFor(9), 0f)
        assertEquals("the long-pressed photo keeps its ring", Float.NaN, sweep.valueFor(10), 0f)
        assertFalse(sweep.valueFor(11).isNaN())
        assertEquals(Float.NaN, sweep.valueFor(12), 0f)
        assertEquals(Float.NaN, sweep.valueFor(13), 0f)

        sweep.finish()
        assertFalse(sweep.running)
        assertEquals("the tile is back on its own spring", Float.NaN, sweep.valueFor(11), 0f)
    }

    @Test
    fun theSharedClockLandsEveryCellOnItsTarget() {
        val sweep = DaySweep()
        val changed = IntArray(6) { it }
        sweep.begin(0, 6, columns = 3, changed, rise = true)
        sweep.progress = 1f
        for (ordinal in 0 until 6) assertEquals(1f, sweep.valueFor(ordinal), 0f)

        sweep.begin(0, 6, columns = 3, changed, rise = false)
        sweep.progress = 1f
        for (ordinal in 0 until 6) assertEquals(0f, sweep.valueFor(ordinal), 0f)
    }

    @Test
    fun changedOrdinalsNamesOnlyTheCellsThatFlip() {
        val ids = longArrayOf(11, 12, 13)
        val already = setOf(12L)
        assertEquals(
            "taking: only the two that were not selected",
            listOf(10, 12),
            changedOrdinals(10, ids, { it in already }, want = true).toList(),
        )
        assertEquals(
            "dropping: only the one that was",
            listOf(11),
            changedOrdinals(10, ids, { it in already }, want = false).toList(),
        )
    }

    // ---- the rail interval --------------------------------------------------------------------

    @Test
    fun aHeldDayMarksItsOwnIntervalOnTheRail() {
        val selection = SelectionState()
        selection.hold(hold()) // day 0, three photos at ordinals 0..2
        val spans = heldDaySpans(layout(), selection)
        assertEquals(1, spans.size)
        // Grid index space includes the title item and one header per day; the rail maps
        // index/last.
        val last = layout().itemCount + AllViewModel.FIRST_TIMELINE_INDEX - 1
        assertEquals(1f / last, spans[0].start, 1e-6f)
        assertEquals(3f / last, spans[0].endInclusive, 1e-6f)

        selection.hold(hold(day = DAY_OLD, start = 5, ids = longArrayOf(31, 32, 33, 34)))
        assertEquals(2, heldDaySpans(layout(), selection).size)
    }

    @Test
    fun aHoldForADayThatLeftTheLayoutHasNoInterval() {
        val selection = SelectionState()
        selection.hold(hold(day = 1_000, start = 0, ids = longArrayOf(11)))
        assertTrue(heldDaySpans(layout(), selection).isEmpty())
    }

    @Test
    fun aSweepWindowIsRefusedOnceTheLayoutMovedOn() {
        val hold = hold()
        assertEquals(0, hold.sweepStart(layout()))
        val newer =
            TimelineLayout(
                sort = MediaSort.Taken,
                days = intArrayOf(DAY_NEW),
                counts = intArrayOf(1),
                snapshotSeq = 78L,
            )
        assertNull("the ids are still exact, but the address is gone", hold.sweepStart(newer))
    }

    private companion object {
        const val DAY_NEW = 20_000
        const val DAY_MID = 19_999
        const val DAY_OLD = 19_998
    }
}

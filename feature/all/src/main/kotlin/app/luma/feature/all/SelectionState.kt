package app.luma.feature.all

import androidx.collection.MutableLongSet
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue

/**
 * Selection by stable media id (spec: indexing or sorting can never put a check on a different
 * photo). "Select all" is stored inverted (all minus exclusions), so it covers the whole filtered
 * result, unloaded pages included, at zero cost.
 *
 * Recomposition: the id sets are plain collections behind one [version] counter. A cell reads its
 * own `derivedStateOf { isSelected(id) }`, so a toggle recomposes only the cells whose answer
 * changed, and the count text reads [count] in its own leaf.
 */
@Stable
class SelectionState {
    var active: Boolean by mutableStateOf(false)
        private set

    var allSelected: Boolean by mutableStateOf(false)
        private set

    /**
     * The mode was entered from the viewer's expand affordance. It then outlives an empty
     * selection: the user can deselect the last photo inside the viewer and come back to a grid
     * that is still in selection mode, until they close it with the cross or Back.
     */
    var sticky: Boolean by mutableStateOf(false)
        private set

    /**
     * Days the user took as one object by tapping their header ("the day closes"). Membership is
     * still [ids]: a hold only remembers which ids it put in, so the selection has one owner.
     */
    var holds: List<DayHold> by mutableStateOf(emptyList())
        private set

    private val ids = MutableLongSet()

    /**
     * Selection order, not just membership. A collage and a share receipt read in the order the
     * owner picked; a hash set would scramble it. Only explicit (non-inverted) selections carry
     * order; select-all is a scope, and resolving it happens against the timeline.
     */
    private val order = ArrayList<Long>()

    private var version by mutableIntStateOf(0)

    /**
     * Bumped by every membership/order change. A creation started from one selection can then
     * check, on completion, whether the owner is still looking at that same selection before
     * clearing it. Without this an album write finishing late would wipe a newer selection.
     */
    var changeToken: Long by mutableLongStateOf(0L)
        private set

    /** Media count in the current result, for inverted counts. Updated by the screen. */
    var total: Int by mutableIntStateOf(0)

    val count: Int by derivedStateOf {
        version
        if (allSelected) (total - ids.size).coerceAtLeast(0) else ids.size
    }

    fun isSelected(id: Long): Boolean {
        version
        return if (allSelected) id !in ids else id in ids
    }

    fun start(id: Long) {
        active = true
        sticky = false
        set(id, true)
    }

    /**
     * Opens selection mode before its first item is known. The cold day-header long press needs
     * Back and the close control to be live while that day's ids resolve, without pretending a
     * photo is already selected.
     */
    fun begin() {
        if (active) return
        active = true
        sticky = false
        version++
    }

    fun toggle(id: Long) = set(id, !isSelectedNow(id))

    /**
     * A toggle from the viewer's Select control. Selecting always (re)activates the mode, and the
     * mode stays [sticky] for the rest of the viewer session, so deselecting the last photo there
     * still returns to a grid in selection mode.
     */
    fun toggleInViewer(id: Long): Boolean {
        val next = !isSelectedNow(id)
        if (next) {
            active = true
            sticky = true
        }
        set(id, next)
        return next
    }

    /**
     * Keeps the mode alive while it is [sticky] (entered from the viewer), otherwise exits when the
     * last photo is deselected (motion.md 8f: "when the last item is deselected, selection mode
     * exits"). Called after a grid tap or a viewer toggle.
     */
    fun exitIfEmpty() {
        if (count == 0 && !sticky) clear()
    }

    /** Entered from the viewer's expand affordance: keep the mode even with nothing selected. */
    fun makeSticky() {
        if (active) sticky = true
    }

    fun set(id: Long, selected: Boolean) {
        val inSet = selected != allSelected
        val changed = if (inSet) ids.add(id) else ids.remove(id)
        if (changed) {
            if (inSet) order.add(id)
            else order.remove(id)
            version++
            changeToken++
        }
    }

    fun selectAll() {
        active = true
        allSelected = true
        ids.clear()
        order.clear()
        holds = emptyList()
        version++
        changeToken++
    }

    fun clear() {
        active = false
        allSelected = false
        sticky = false
        ids.clear()
        order.clear()
        holds = emptyList()
        version++
        changeToken++
    }

    /** Replaces the selection with exactly [only] (the failed subset kept for a retry). */
    fun selectOnly(only: LongArray) {
        allSelected = false
        ids.clear()
        order.clear()
        for (id in only) {
            ids.add(id)
            order.add(id)
        }
        active = only.isNotEmpty()
        if (!active) sticky = false
        holds = emptyList()
        version++
        changeToken++
    }

    // ---- The day as a batch unit (the header pivot) ------------------------------------------

    /** The hold whose header is this [day], if the day is currently held. */
    fun holdFor(day: Int): DayHold? {
        if (holds.isEmpty()) return null
        for (hold in holds) if (hold.day == day) return hold
        return null
    }

    /**
     * Takes [hold] as one object: every id it carries joins the selection in a single change, so a
     * whole day arrives with one count, one version bump and one write of the scope.
     *
     * Refused while select-all is inverted: the whole result is already selected, and a day inside
     * it cannot be expressed exactly without materialising ids the user never asked to load. The
     * header is a plain label in that state rather than a control that would lie.
     */
    fun hold(hold: DayHold) {
        if (allSelected || hold.ids.isEmpty()) return
        active = true
        if (holds.none { it.day == hold.day }) {
            // Drop holds the user has emptied by hand before adding this one.
            holds = holds.filter { !isEmpty(it) } + hold
        }
        var changed = false
        for (id in hold.ids) {
            if (ids.add(id)) {
                order.add(id)
                changed = true
            }
        }
        if (changed) {
            version++
            changeToken++
        }
    }

    /**
     * Drops exactly [hold]'s photos. Anything selected outside that day stays selected, and a photo
     * of the day that was individually deselected was already out of [ids].
     */
    fun releaseHold(hold: DayHold) {
        if (holds.none { it.day == hold.day }) return
        holds = holds.filterNot { it.day == hold.day }
        var changed = false
        for (id in hold.ids) {
            if (ids.remove(id)) {
                order.remove(id)
                changed = true
            }
        }
        if (changed) {
            version++
            changeToken++
        }
    }

    /** How many of [hold]'s photos are selected right now. */
    fun daySelected(hold: DayHold): Int {
        version
        var n = 0
        for (id in hold.ids) if (isSelectedNow(id)) n++
        return n
    }

    /** [DayState.Full] only when the whole day is in the selection. */
    fun dayState(hold: DayHold): DayState =
        when (val n = daySelected(hold)) {
            0 -> DayState.None
            hold.ids.size -> DayState.Full
            else -> DayState.Partial
        }

    /**
     * How many distinct held days the *whole* selection comes from, or 0 when any selected photo is
     * outside every hold (or nothing is selected / the selection is inverted). The count sentence
     * may only claim "one day" when this is 1.
     */
    fun heldDayCount(): Int {
        version
        if (allSelected || holds.isEmpty() || ids.isEmpty()) return 0
        var days = 0
        for (hold in holds) {
            for (id in hold.ids) {
                if (id in ids) {
                    days++
                    break
                }
            }
        }
        if (days == 0) return 0
        var covered = 0
        ids.forEach { id -> if (holds.any { it.has(id) }) covered++ }
        return if (covered == ids.size) days else 0
    }

    private fun isEmpty(hold: DayHold): Boolean {
        for (id in hold.ids) if (id in ids) return false
        return true
    }

    /**
     * The single selected id when exactly one media item is selected, else null. Inverted
     * select-all is not resolvable without walking the snapshot, so it reports null; the selection
     * bar's Open action is for the ordinary single-photo selection, and a one-item select-all still
     * has the tile affordance.
     */
    fun onlySelected(): Long? {
        version
        if (allSelected || ids.size != 1) return null
        var found = 0L
        ids.forEach { found = it }
        return found
    }

    /**
     * Explicit selections in the order they were picked (when not inverted); used for share
     * targets and the collage source order. The filter also covers a stale order entry left by an
     * older restore, so this can never hand out an id the set does not contain.
     */
    fun explicitIds(): LongArray {
        val out = LongArray(ids.size)
        var i = 0
        for (id in order) if (ids.contains(id)) out[i++] = id
        // An older saved state may have ids but no order; keep those, after the ordered ones.
        if (i != ids.size) {
            ids.forEach { id -> if (order.none { it == id }) out[i++] = id }
        }
        return if (i == out.size) out else out.copyOf(i)
    }

    /** An immutable copy for an action that outlives the next toggle (share, trash). */
    fun snapshot(): SelectionSnapshot = SelectionSnapshot(allSelected, explicitIds(), count)

    private fun isSelectedNow(id: Long) = if (allSelected) id !in ids else id in ids

    companion object {
        val Saver: Saver<SelectionState, Any> =
            Saver(
                save = { s ->
                    arrayListOf<Any>(
                        s.active,
                        s.allSelected,
                        s.sticky,
                        s.explicitIds(),
                        s.encodeHolds(),
                        s.order.toLongArray(),
                    )
                },
                restore = { saved ->
                    @Suppress("UNCHECKED_CAST") val list = saved as List<Any>
                    SelectionState().apply {
                        // Tolerate a shorter list from an older saved state rather than crashing on
                        // restore; a missing flag means "not set".
                        active = list.getOrNull(0) as? Boolean ?: false
                        allSelected = list.getOrNull(1) as? Boolean ?: false
                        sticky = list.getOrNull(2) as? Boolean ?: false
                        (list.getOrNull(3) as? LongArray)?.forEach { ids.add(it) }
                        (list.getOrNull(5) as? LongArray)?.forEach { if (it in ids) order.add(it) }
                        holds = decodeHolds(list.getOrNull(4) as? LongArray)
                    }
                },
            )

        /**
         * Holds are flat longs: `[day, start, snapshotSeq, n, id0 … idN-1]` per day. The day is
         * saved with its ids so a rotation restores the same header count and the same rail
         * interval, not just the photos.
         */
        private fun SelectionState.encodeHolds(): LongArray {
            if (holds.isEmpty()) return LongArray(0)
            var size = 0
            for (hold in holds) size += HOLD_HEADER + hold.ids.size
            val out = LongArray(size)
            var i = 0
            for (hold in holds) {
                out[i++] = hold.day.toLong()
                out[i++] = hold.startOrdinal.toLong()
                out[i++] = hold.snapshotSeq
                out[i++] = hold.ids.size.toLong()
                for (id in hold.ids) out[i++] = id
            }
            return out
        }

        private fun decodeHolds(saved: LongArray?): List<DayHold> {
            if (saved == null || saved.isEmpty()) return emptyList()
            val out = ArrayList<DayHold>()
            var i = 0
            while (i + HOLD_HEADER <= saved.size) {
                val day = saved[i].toInt()
                val start = saved[i + 1].toInt()
                val seq = saved[i + 2]
                val n = saved[i + 3].toInt()
                i += HOLD_HEADER
                if (n < 0 || i + n > saved.size) break
                out += DayHold(day, start, saved.copyOfRange(i, i + n), seq)
                i += n
            }
            return out
        }

        private const val HOLD_HEADER = 4
    }
}

/**
 * What was selected at one instant. When [allSelected], [ids] are the exclusions; otherwise they
 * are the selection. Resolve to concrete ids against the timeline snapshot it came from before
 * acting (see `AllViewModel.trashSelection`), so a later catalog change cannot widen the action.
 */
class SelectionSnapshot(
    val allSelected: Boolean,
    val ids: LongArray,
    val count: Int,
)

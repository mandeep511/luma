package app.luma.feature.all

import androidx.collection.MutableLongSet
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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

    private val ids = MutableLongSet()
    private var version by mutableIntStateOf(0)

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
        if (changed) version++
    }

    fun selectAll() {
        active = true
        allSelected = true
        ids.clear()
        version++
    }

    fun clear() {
        active = false
        allSelected = false
        sticky = false
        ids.clear()
        version++
    }

    /** Replaces the selection with exactly [only] (the failed subset kept for a retry). */
    fun selectOnly(only: LongArray) {
        allSelected = false
        ids.clear()
        for (id in only) ids.add(id)
        active = only.isNotEmpty()
        if (!active) sticky = false
        version++
    }

    /**
     * The single selected id when exactly one media item is selected, else null. Inverted
     * select-all is not resolvable without walking the snapshot, so it reports null; the selection
     * bar's Open action is for the ordinary single-photo selection, and a one-item select-all
     * still has the tile affordance.
     */
    fun onlySelected(): Long? {
        version
        if (allSelected || ids.size != 1) return null
        var found = 0L
        ids.forEach { found = it }
        return found
    }

    /** Explicit selections (when not inverted); used to resolve share targets. */
    fun explicitIds(): LongArray {
        val out = LongArray(ids.size)
        var i = 0
        ids.forEach { out[i++] = it }
        return out
    }

    /** An immutable copy for an action that outlives the next toggle (share, trash). */
    fun snapshot(): SelectionSnapshot = SelectionSnapshot(allSelected, explicitIds(), count)

    private fun isSelectedNow(id: Long) = if (allSelected) id !in ids else id in ids

    companion object {
        val Saver: Saver<SelectionState, Any> =
            Saver(
                save = { s ->
                    arrayListOf<Any>(s.active, s.allSelected, s.sticky, s.explicitIds())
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
                    }
                },
            )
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

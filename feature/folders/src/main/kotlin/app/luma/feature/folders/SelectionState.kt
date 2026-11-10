package app.luma.feature.folders

import androidx.collection.MutableLongSet
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue

/**
 * Selection by stable media id, so paging, sorting or a late catalog update can never move a check
 * to a different photo. "Select all" is stored inverted (everything minus the exclusions), so it
 * covers the whole folder, unloaded pages included, at zero cost (spec: selection counts include
 * unloaded items).
 *
 * Recomposition: the id set is a plain collection behind one [version] counter. A cell reads its
 * own `derivedStateOf { isSelected(id) }`, so a toggle recomposes only the cells whose answer
 * changed, and the count text reads [count] in its own leaf.
 */
@Stable
internal class SelectionState {
    var active: Boolean by mutableStateOf(false)
        private set

    var allSelected: Boolean by mutableStateOf(false)
        private set

    private val ids = MutableLongSet()
    private var version by mutableIntStateOf(0)

    /** Media count in the current folder, for inverted counts. Updated by the screen. */
    var total: Int by mutableIntStateOf(0)

    val count: Int by derivedStateOf {
        version
        if (allSelected) (total - ids.size).coerceAtLeast(0) else ids.size
    }

    fun isSelected(id: Long): Boolean {
        version
        return if (allSelected) id !in ids else id in ids
    }

    /** Enters selection mode with nothing selected (the non-gesture way in, for accessibility). */
    fun enter() {
        active = true
    }

    fun start(id: Long) {
        active = true
        set(id, true)
    }

    fun toggle(id: Long) = set(id, !isSelectedNow(id))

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
        ids.clear()
        version++
    }

    /** Replaces the selection with exactly [only] (the failed subset kept for a retry). */
    fun selectOnly(only: LongArray) {
        allSelected = false
        ids.clear()
        for (id in only) ids.add(id)
        active = only.isNotEmpty()
        version++
    }

    /** An immutable copy for an action that outlives the next toggle (trash, move, share). */
    fun snapshot(): SelectionSnapshot {
        val out = LongArray(ids.size)
        var i = 0
        ids.forEach { out[i++] = it }
        return SelectionSnapshot(allSelected, out, count)
    }

    private fun isSelectedNow(id: Long) = if (allSelected) id !in ids else id in ids

    companion object {
        val Saver: Saver<SelectionState, Any> =
            Saver(
                save = { s ->
                    val snap = s.snapshot()
                    arrayListOf<Any>(s.active, snap.allSelected, snap.ids)
                },
                restore = { saved ->
                    @Suppress("UNCHECKED_CAST") val list = saved as List<Any>
                    SelectionState().apply {
                        active = list[0] as Boolean
                        allSelected = list[1] as Boolean
                        (list[2] as LongArray).forEach { ids.add(it) }
                    }
                },
            )
    }
}

/**
 * What was selected at one instant. When [allSelected], [ids] are the exclusions; otherwise they
 * are the selection. Resolve to concrete ids with the folder's own paging (see
 * `FolderDetailViewModel.resolve`).
 */
internal class SelectionSnapshot(
    val allSelected: Boolean,
    val ids: LongArray,
    val count: Int,
)

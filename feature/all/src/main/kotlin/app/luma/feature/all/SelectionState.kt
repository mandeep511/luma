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

    /** Explicit selections (when not inverted); used to resolve share targets. */
    fun explicitIds(): LongArray {
        val out = LongArray(ids.size)
        var i = 0
        ids.forEach { out[i++] = it }
        return out
    }

    private fun isSelectedNow(id: Long) = if (allSelected) id !in ids else id in ids

    companion object {
        val Saver: Saver<SelectionState, Any> =
            Saver(
                save = { s ->
                    arrayListOf<Any>(s.active, s.allSelected, s.explicitIds())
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

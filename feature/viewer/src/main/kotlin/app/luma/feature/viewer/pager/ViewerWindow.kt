package app.luma.feature.viewer.pager

import androidx.compose.runtime.Immutable
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * The bounded slice of the collection the pager shows: items in collection order plus whether more
 * exist on either side. Pure and immutable; every edit returns a new window. Pager keys are media
 * ids, so prepending or trimming never remounts the page the user is looking at (zoom survives data
 * refreshes, research S1).
 */
@Immutable
data class ViewerWindow(
    val items: ImmutableList<MediaItem> = persistentListOf(),
    val moreBefore: Boolean = true,
    val moreAfter: Boolean = true,
) {
    val size: Int
        get() = items.size

    fun indexOf(id: MediaId): Int = items.indexOfFirst { it.id == id }

    /** Load more on a side when the current page is within [LOAD_AHEAD] pages of it. */
    fun needsBefore(current: Int): Boolean = moreBefore && current < LOAD_AHEAD

    fun needsAfter(current: Int): Boolean = moreAfter && current >= size - LOAD_AHEAD

    /** Adds newer items in front. Duplicates (already in the window) are skipped. */
    fun prepend(newer: List<MediaItem>, requested: Int): ViewerWindow {
        val fresh = newer.filter { n -> items.none { it.id == n.id } }
        return copy(items = (fresh + items).toImmutableList(), moreBefore = newer.size >= requested)
    }

    fun append(older: List<MediaItem>, requested: Int): ViewerWindow {
        val fresh = older.filter { n -> items.none { it.id == n.id } }
        return copy(items = (items + fresh).toImmutableList(), moreAfter = older.size >= requested)
    }

    /**
     * Keeps at most [MAX_ITEMS] around [current] (bounded memory for long sessions). Returns the
     * same window when nothing needs trimming.
     */
    fun trimAround(current: Int): ViewerWindow {
        if (size <= MAX_ITEMS) return this
        val half = MAX_ITEMS / 2
        val start = (current - half).coerceIn(0, size - MAX_ITEMS)
        val end = start + MAX_ITEMS
        return ViewerWindow(
            items = items.subList(start, end).toImmutableList(),
            moreBefore = moreBefore || start > 0,
            moreAfter = moreAfter || end < size,
        )
    }

    /** Replaces an item (metadata refresh) keeping its position; no-op when absent. */
    fun update(item: MediaItem): ViewerWindow {
        val i = indexOf(item.id)
        if (i < 0 || items[i] == item) return this
        return copy(items = items.toMutableList().also { it[i] = item }.toImmutableList())
    }

    /**
     * Removes [id] (deleted elsewhere, access revoked). Returns the new window and the id to show
     * next: the older neighbour, else the newer one, else null when the window is now empty.
     */
    fun remove(id: MediaId): Pair<ViewerWindow, MediaId?> {
        val i = indexOf(id)
        if (i < 0) return this to null
        val next = items.getOrNull(i + 1) ?: items.getOrNull(i - 1)
        val left = items.toMutableList().also { it.removeAt(i) }.toImmutableList()
        return copy(items = left) to next?.id
    }

    companion object {
        const val LOAD_AHEAD = 4
        const val PAGE_SIZE = 24
        const val MAX_ITEMS = 240

        fun single(item: MediaItem): ViewerWindow = ViewerWindow(persistentListOf(item))
    }
}

package app.luma.core.model
/** Ordering context, serialized by the viewer route; never replace a task's scope with All. */
sealed interface ViewerOrigin {
    data class All(val sort: MediaSort = MediaSort.Taken) : ViewerOrigin

    data class Folder(val id: Long, val sort: MediaSort = MediaSort.Taken) : ViewerOrigin

    /** A manual collection pages in the grid's active sort (its members are not timeline rows). */
    data class Collection(val id: Long, val sort: MediaSort = MediaSort.Taken) : ViewerOrigin

    data class Person(val id: Long) : ViewerOrigin

    /**
     * The Documents space: every currently visible photo with a current document label. Its order
     * is the timeline's, so paging is durable; it is not a relevance-ranked query result.
     */
    data object Documents : ViewerOrigin

    /**
     * A ranked search result set. The full query (text, image/region, filters, date scope) is the
     * identity; neighbours are the next/previous hits in that *same* ranked order, never a date
     * fallback. A changed query is a different origin, not a re-sort of this one.
     */
    data class Search(val query: SearchQuery) : ViewerOrigin

    /**
     * The Locked folder, in timeline order. Same viewer and pager as All; the neighbours query is
     * restricted to `hidden & 4`, so a swipe can never cross into the library.
     */
    data class Locked(val sort: MediaSort = MediaSort.Taken) : ViewerOrigin

    /** A task without a durable ordered-result context can display its chosen photo only. */
    data object Single : ViewerOrigin
}

package app.luma.core.model
/** Ordering context, serialized by the viewer route; never replace a task's scope with All. */
sealed interface ViewerOrigin {
    data class All(val sort: MediaSort = MediaSort.Taken) : ViewerOrigin
    data class Folder(val id: Long, val sort: MediaSort = MediaSort.Taken) : ViewerOrigin
    data class Collection(val id: Long) : ViewerOrigin
    data class Person(val id: Long) : ViewerOrigin
    /**
     * The Documents space: every currently visible photo with a current document label. Its order
     * is the timeline's, so paging is durable; it is not a relevance-ranked query result.
     */
    data object Documents : ViewerOrigin
    /** A task without a durable ordered-result context can display its chosen photo only. */
    data object Single : ViewerOrigin
}

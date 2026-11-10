package app.luma.core.model
/** Ordering context, serialized by the viewer route; never replace a task's scope with All. */
sealed interface ViewerOrigin {
    data class All(val sort: MediaSort = MediaSort.Taken) : ViewerOrigin
    data class Folder(val id: Long, val sort: MediaSort = MediaSort.Taken) : ViewerOrigin
    data class Collection(val id: Long) : ViewerOrigin
    data class Person(val id: Long) : ViewerOrigin
    /** A task without a durable ordered-result context can display its chosen photo only. */
    data object Single : ViewerOrigin
}

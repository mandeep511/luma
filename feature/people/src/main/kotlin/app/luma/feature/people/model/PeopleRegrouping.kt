package app.luma.feature.people.model

import androidx.compose.runtime.Immutable

/** Where the current regrouping state belongs. */
enum class PeopleGroupingMode {
    /** No rebuild is running; the screen keeps its normal status. */
    None,

    /** A list already exists: a quiet lead above the stale grid, never a blank page. */
    AboveGrid,

    /** No list has arrived yet: the full state panel is the only honest surface. */
    FullPage,
}

/**
 * The People page's regrouping presentation, derived only from the repository's real `regrouping`
 * signal and the real learned-face count it carries.
 */
@Immutable
data class PeopleGroupingState(
    val mode: PeopleGroupingMode,
    /** Real learned faces, or null when the catalog has not reported a positive count. */
    val faces: Int?,
)

/**
 * [listLoaded] is the list flow's own loaded flag. A rebuild over an existing list must not blank
 * the page, so it becomes an inline lead; a rebuild before the first list is a full page state.
 */
fun peopleGroupingState(listLoaded: Boolean, stage: PeopleStage): PeopleGroupingState {
    val regrouping =
        stage as? PeopleStage.Regrouping
            ?: return PeopleGroupingState(PeopleGroupingMode.None, faces = null)
    return PeopleGroupingState(
        mode = if (listLoaded) PeopleGroupingMode.AboveGrid else PeopleGroupingMode.FullPage,
        faces = regrouping.faces.takeIf { it > 0 },
    )
}

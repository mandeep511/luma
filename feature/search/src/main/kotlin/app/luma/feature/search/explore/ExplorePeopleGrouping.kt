package app.luma.feature.search.explore

import androidx.compose.runtime.Immutable
import app.luma.core.model.FaceLearning

/**
 * What Explore's People card may say about a rebuild. Only the repository's real regrouping signal
 * and the real learned-face count drive it; previews stay on screen, marked as the last groups.
 */
@Immutable
data class ExplorePeopleGrouping(
    val regrouping: Boolean = false,
    /** Real learned faces, or null when the catalog has not reported a positive count. */
    val faces: Int? = null,
)

fun explorePeopleGrouping(faces: FaceLearning): ExplorePeopleGrouping {
    if (!faces.regrouping) return ExplorePeopleGrouping()
    return ExplorePeopleGrouping(
        regrouping = true,
        faces = faces.learned.takeIf { it > 0 },
    )
}

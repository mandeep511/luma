package app.luma.feature.people.model

import androidx.compose.runtime.Immutable
import app.luma.core.model.FolderSummary
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * The folders that can feed on-device AI, as the People scope sheet shows them. Only available,
 * non-excluded folders with photos are listed: an excluded folder is already absent from the
 * library, and an empty folder has nothing to learn from.
 *
 * [loaded] is false until the catalog answers, so the sheet never flashes "no folders" while the
 * first query is in flight. Counts are real `folders.item_count` values maintained by triggers, not
 * estimates from the visible page.
 */
@Immutable
data class IndexScopeState(
    val folders: ImmutableList<FolderSummary>,
    val loaded: Boolean,
) {
    val total: Int
        get() = folders.size

    val enabled: Int
        get() = folders.count { it.indexed }

    val enabledPhotos: Int
        get() = folders.sumOf { if (it.indexed) it.folder.itemCount else 0 }

    val totalPhotos: Int
        get() = folders.sumOf { it.folder.itemCount }

    val allEnabled: Boolean
        get() = folders.isNotEmpty() && enabled == folders.size

    val noneEnabled: Boolean
        get() = loaded && folders.isNotEmpty() && enabled == 0

    companion object {
        val Loading = IndexScopeState(persistentListOf(), loaded = false)
    }
}

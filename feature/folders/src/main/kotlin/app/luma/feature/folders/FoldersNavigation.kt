package app.luma.feature.folders

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// Navigation 3 keys for this feature. Ids are raw longs so every key stays trivially serializable.
// `:app` owns the back stack and wires each key to its screen in `LumaNavDisplay` (see WIRING.md):
//
//   FoldersRoute          -> FoldersScreen        (root tab)
//   FolderDetailRoute     -> FolderDetailScreen
//   CollectionRoute       -> CollectionScreen
//   RecentlyDeletedRoute  -> RecentlyDeletedScreen
//   SourcesRoute          -> SourcesScreen

/** Folders root: the physical folder grid. */
@Serializable public data object FoldersRoute : NavKey

/** One folder's media. */
@Serializable public data class FolderDetailRoute(val folderId: Long) : NavKey

/** One collection's members. */
@Serializable public data class CollectionRoute(val collectionId: Long) : NavKey

/** Trash with expiry and restore. */
@Serializable public data object RecentlyDeletedRoute : NavKey

/** Sources and recovery (mock 18). */
@Serializable public data object SourcesRoute : NavKey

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

/** The two local scopes of the Folders root. [tabIndex] matches the segmented-control position. */
@Serializable
public enum class FoldersScope(public val tabIndex: Int) {
    /** Physical device folders. The default meaning of the Folders tab. */
    Folders(0),

    /** Virtual collections: photos grouped together without moving files. */
    Collections(1);

    public companion object {
        /** Maps a segmented-control position to its scope; anything else means Folders. */
        public fun ofTab(index: Int): FoldersScope =
            if (index == Collections.tabIndex) Collections else Folders
    }
}

/**
 * Folders root. [initialScope] is a one-shot local-scope intent: the entry opens on that scope,
 * then the user's own tab choice owns the screen (Back, rotation and process recreation restore
 * it). The default is the physical folder grid, so the dock's Folders tab keeps meaning Folders.
 *
 * Explore opens the Collections scope as its own entry ([FoldersScope.Collections]) so Back returns
 * to Explore instead of rewriting the physical Folders entry underneath it.
 */
@Serializable
public data class FoldersRoute(
    public val initialScope: FoldersScope = FoldersScope.Folders,
) : NavKey

/** One folder's media. */
@Serializable public data class FolderDetailRoute(val folderId: Long) : NavKey

/** One collection's members. */
@Serializable public data class CollectionRoute(val collectionId: Long) : NavKey

/** Trash with expiry and restore. */
@Serializable public data object RecentlyDeletedRoute : NavKey

/** Sources and recovery (mock 18). */
@Serializable public data object SourcesRoute : NavKey

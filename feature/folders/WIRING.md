# Folders wiring (for `:app` and `:core:data`)

## 1. Navigation (`app/navigation/LumaNavDisplay.kt`)

```kotlin
entry<FoldersRoute> {
    Box(Modifier.fillMaxSize()) {
        FoldersScreen(
            onOpenFolder = { backStack.add(FolderDetailRoute(it.value)) },
            onOpenCollection = { backStack.add(CollectionRoute(it.value)) },
            onOpenRecentlyDeleted = { backStack.add(RecentlyDeletedRoute) },
            onOpenSources = { backStack.add(SourcesRoute) },
            onOpenMedia = openMedia,            // Expanded list-detail pane
            dock = { RootDock(1, selectRoot, openSearch) },
            // splitAt = hingeX - railWidth on a vertical hinge (null = 320dp)
        )
    }
}
entry<FolderDetailRoute> { key ->
    FolderDetailScreen(FolderId(key.folderId), onBack = { backStack.removeLastOrNull() },
        onOpenMedia = openMedia, onOpenSources = { backStack.add(SourcesRoute) })
}
entry<CollectionRoute> { key ->
    CollectionScreen(CollectionId(key.collectionId), onBack = { backStack.removeLastOrNull() }, onOpenMedia = openMedia)
}
entry<RecentlyDeletedRoute> { RecentlyDeletedScreen(onBack = { backStack.removeLastOrNull() }, onOpenSources = { backStack.add(SourcesRoute) }) }
entry<SourcesRoute> { SourcesScreen(onBack = { backStack.removeLastOrNull() }, onOpenRecentlyDeleted = { backStack.add(RecentlyDeletedRoute) }) }
```

- At Expanded width `FoldersScreen` does not draw `dock`; `:app` shows the rail instead.
- Add `FolderDetailRoute`, `CollectionRoute`, `RecentlyDeletedRoute`, `SourcesRoute` to the serializer module if the back stack lists routes explicitly.
- Optional: `onAddPhotosHere` on `FolderDetailScreen` should open All in picking mode ("Move photos here").

## 2. Bindings the feature needs (must exist in the Metro graph)

`FoldersRepository`, `CollectionsRepository`, `TrashRepository`, `MediaRepository`, `LibrarySync`, `IndexingStatusSource`, `IndexingControl`, `ThumbnailPipeline`.
This module contributes `NoFileActivitySource` (`@ContributesBinding`); delete it when core binds a real `FileActivitySource`.

## 3. Contract gaps in `:core:data` (feature works around them)

| Gap | Workaround here | Wanted |
|---|---|---|
| No `FoldersRepository.undoMove(token)` | Undo = reverse `planMove` + `executeMove` to the origin folder (folder detail only) | `undoMove(UndoToken)` |
| No read API for the move ledger | `FileActivitySource` port, empty default | `observeRecentOperations()` + `resume(id)` |
| Move consent not in the API | Failed/declined items come back in `MoveEvent.Done.failed` | Surface `WriteAttempt`-style consent for moves |
| Restore collisions (folder gone, name taken) | Repository decides | Result type for keep-both / recreate / choose |
| Cover has only `coverMediaId` | `CoverRefs` resolves uri via `MediaRepository.item` lazily | `uri` + `revision` on `Folder` |

## 4. Version bump / schema

None. No database or preferences changes in this module.

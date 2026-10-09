# Wiring :feature:viewer

## Route and screen

```kotlin
@Serializable data class ViewerRoute(val mediaId: Long, val details: Boolean = false) : NavKey

@Composable fun ViewerScreen(
    mediaId: MediaId,
    onNavigate: (ViewerDestination) -> Unit,      // every hand-off out of the viewer
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,                 // pass it: enables predictive back + fly-home close
    returnTarget: ViewerReturnTarget? = null,     // grid tile bounds by media id (shared element)
    openDetails: Boolean = false,                 // gallery://viewer/{id}/details
    onCurrentChanged: (MediaId) -> Unit = {},     // settled photo, for grid continuity
    viewModel: ViewerViewModel = metroViewModel(),
)
```

`onEdit` is gone: Edit (bottom bar and Details > Edits) arrives as `ViewerDestination.Editor`.

## `app/navigation/LumaNavDisplay.kt`

```kotlin
entry<ViewerRoute> { key ->
    ViewerScreen(
        mediaId = MediaId(key.mediaId),
        openDetails = key.details,
        onBack = { backStack.removeLastOrNull() },
        onNavigate = { d ->
            when (d) {
                is ViewerDestination.Editor -> backStack.add(EditorRoute(d.mediaId.value))
                is ViewerDestination.Person -> backStack.add(PeopleRoute) // person route when it exists
                is ViewerDestination.Folder,
                ViewerDestination.Sources,
                is ViewerDestination.ReviewCopies,
                is ViewerDestination.Compare,
                is ViewerDestination.AddToCollection,
                is ViewerDestination.SourceItems -> Unit // not served yet
            }
        },
    )
}
```

Shared element: the viewer animates itself (lens open/close, drag to dismiss, canvas fade that
reveals the grid). For the grid to show through, :app must render the viewer as an **overlay** on
All (a Navigation 3 scene strategy that keeps the previous entry composed underneath), and All must
provide a `ViewerReturnTarget` (`boundsOf(id)` in root px, `ensureVisible(id)`, `setHidden(id)`).
Without both, pass `returnTarget = null`: the viewer fades in/out in place. Use NavDisplay's
transitions = none for this entry so the two animations don't stack.

## DI bindings the graph needs (AppScope)

Contributed by this module (`@ContributesBinding`): `ViewerMediaSource` ->
`CatalogViewerMediaSource`, `ViewerImageLoader` -> `PlatformViewerImageLoader`,
`ViewerDetailsSource` -> `RepositoryViewerDetailsSource`; `ViewerViewModel` via
`@ContributesIntoMap`. The old in-memory favourites binding was removed.

Consumed (must be bound elsewhere; at the time of writing the `core.data.api` interfaces had no
implementations yet):

| Type | From |
|---|---|
| `FavoritesRepository`, `MediaDetailsRepository`, `EditRepository`, `PeopleRepository`, `ProvenanceRepository`, `CollectionsRepository`, `FoldersRepository`, `IndexingStatusSource` | `:core:data` (`app.luma.core.data.api`) |
| `TimelineRepository`, `MediaRepository`, `LibrarySync` | `:core:data` (existing) |
| `SettingsStore` | `:core:preferences` (`DataStoreSettingsStore`) |
| `ThumbnailPipeline` | `:core:imageloading` |
| `Context`, `@Dispatcher(IO)`, `@Dispatcher(Default)` `CoroutineDispatcher` | app graph |

## Build files

- `feature/viewer/build.gradle.kts`: added `implementation(projects.core.preferences)` (done).
- `:app` already depends on `:feature:viewer`; `:core:preferences` must stay a direct `:app`
  dependency (it contributes `SettingsStore`).
- No new version-catalog entries.

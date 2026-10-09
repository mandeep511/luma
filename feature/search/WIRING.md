# Wiring `:feature:search` into `:app`

Integration checklist. The developer doc is [docs/features/search.md](../../docs/features/search.md).

## Routes (`app/navigation/LumaNavDisplay.kt`)
| Route | Screen call |
|---|---|
| `SearchRoute` (unchanged object) | `SearchScreen(onOpenMedia = openMedia, onBack = { backStack.removeLastOrNull() }, onImageQuery = …, origin = circleBounds)` |
| `SearchQueryRoute(text)` | `SearchScreen(onOpenMedia, entry = SearchEntry.Text(key.text), onBack = …)` |
| `FindSimilarRoute(mediaId, l, t, r, b)` | `SearchScreen(onOpenMedia, entry = key.entry, onBack = …)` |
| `ExploreRoute` | `ExploreScreen(onOpenSpace = …, dock = { RootDock(2, selectRoot, openSearch) })` |

- `selectRoot(2)`: same as Folders: pop to All, push `ExploreRoute` if it isn't on top.
- `onOpenSpace(space)`: People → `PeopleRoute`; Wardrobe → `WardrobeRoute`; Collections → Folders' Collections; LiveCollection → its collection (`space.collectionId`); Documents / Things / Places / Cleanup → `SearchQueryRoute(space.title)` until they get their own screens.
- Passing `onBack` makes Search own Back: it unwinds reformulation / find-similar history first, then plays the close morph, then calls `onBack`. Without it, NavDisplay pops at once (no close morph).

## Container transform (motion.md §e)
- Measure the dock circle: `LumaRootDock(searchModifier = Modifier.onGloballyPositioned { bounds = it.boundsInWindow() })`, keep the last bounds in a remembered holder, and pass `SearchOrigin(l, t, r, b)` to `SearchScreen`.
- Give the `SearchRoute` entry a transition that keeps the previous entry visible (no slide; outgoing opacity → 0, scale → 0.985 over ~0.6 of the glide, dock fades and lowers 12dp). Search draws its own canvas fade, pill morph and glass travel.
- Call `SearchRepository.prewarm()` on press-down of the circle (optional; `start()` also prewarms).

## Viewer: find similar / point-to-find
- The viewer (no dependency on this module) exposes a callback, e.g. `onFindSimilar(mediaId, region: NormBox?)`; `:app` pushes `FindSimilarRoute(mediaId.value, region?.left, …)`.
- `onImageQuery` in Search: `:app` opens a photo picker (or the All grid in pick mode) and pushes `FindSimilarRoute`.

## DI (Metro, `AppScope`)
- `SearchViewModel`, `ExploreViewModel`: contributed into the ViewModel map (`metroViewModel()`).
- Stand-in bindings in `data/SearchBindings.kt`, each to delete in the same change that adds the real one (duplicate binding otherwise):
  - `FakeSearchRepositoryBinding` → delete when `:core:data` binds `SearchRepository`.
  - `FakeExploreRepositoryBinding` → delete when `:core:data` binds `ExploreRepository`.
  - `FakeSearchPeopleDirectoryBinding` → replace with a binding of `PeopleRepositoryDirectory(people)` once `PeopleRepository` is bound.
  - `SearchPreviewLookup` → bind `CatalogPreviewLookup` directly once the fakes go.
- Uses already-bound `ThumbnailPipeline`, `MediaRepository`, `@Dispatcher(Default) CoroutineDispatcher`.

## Build
- `feature/search/build.gradle.kts`: Roborazzi plugin, `androidResources = true`, `activity-compose` (BackHandler), `compose-animation`; test deps Robolectric, Roborazzi, ui-test-junit4.
- `:app` already depends on `:feature:search`.

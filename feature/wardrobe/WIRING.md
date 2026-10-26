# :feature:wardrobe wiring

Steps for the integration agent. Nothing outside `feature/wardrobe/` was edited. The developer doc is
[docs/features/wardrobe.md](../../docs/features/wardrobe.md).

## 1. Routes (`app/navigation/LumaNavDisplay.kt`)
Build one navigator per back stack and register every route. All of them are child tasks, so no root dock.
```kotlin
val wardrobeNav = remember(backStack) {
    WardrobeNavigator(
        navigate = { backStack.add(it) },
        back = { backStack.removeLastOrNull() },
        openMedia = openMedia,
        openSettings = { key -> backStack.add(SettingsRoute(highlightKey = key, from = "Wardrobe")) },
        openUrl = { url -> /* ACTION_VIEW in the external browser */ },
    )
}
entry<WardrobeRoute> { WardrobeScreen(onOpenMedia = openMedia, onNavigate = wardrobeNav.navigate, onBack = wardrobeNav.back, onOpenSettings = wardrobeNav.openSettings, onOpenUrl = wardrobeNav.openUrl) }
entry<WardrobeSetupRoute> { WardrobeSetupScreen(wardrobeNav) }
entry<WardrobeReviewRoute> { WardrobeReviewScreen(wardrobeNav) }
entry<WardrobeItemRoute> { WardrobeItemScreen(it, wardrobeNav) }
entry<OutfitBuilderRoute> { OutfitBuilderScreen(it, wardrobeNav) }
entry<OutfitRoute> { OutfitScreen(it, wardrobeNav) }
entry<ReferencePickerRoute> { ReferencePickerScreen(it, wardrobeNav) }
entry<TripCapsuleRoute> { TripCapsuleScreen(it, wardrobeNav) }
```
- The existing `entry<WardrobeRoute> { WardrobeScreen(onOpenMedia = openMedia) }` still compiles, because the new params have defaults.
- Settings keys used: `wardrobe.reference`, `gen.queue_network`, `gen.providers`, `gen.ask_above`, `gen.monthly_cap`. Settings resolves them through `SettingsRegistry`.
- Notification taps ("Your Beach evening preview is ready") should push `OutfitRoute(id, showPreview = true)`.

## 2. DI (Metro, `AppScope`)
- `WardrobeViewModel` uses `@ContributesIntoMap`, so `:feature:wardrobe` must stay a direct `:app` dependency (it already is).
- `InMemoryWardrobeEnvironment` is bound as `WardrobeEnvironment` (`@SingleIn`). It has no constructor dependencies, so the graph always resolves.
- **To go real:** add `CoreWardrobeEnvironment` in this module with
  `@Inject @ContributesBinding(AppScope::class, replaces = [InMemoryWardrobeEnvironment::class])` (or delete the fake's annotation). It takes:

| Member | Real source |
|---|---|
| `wardrobe` | `WardrobeRepository` (`:core:data`, not implemented yet) |
| `references` | `ReferencePhotoStore` (`:core:data`, not implemented yet) |
| `generation` | `GenerationService`, bound by `DefaultGenerationService` |
| `people` | `PeopleRepository` (`:core:data`) |
| `prefs` | `SettingsWardrobePrefs(store: SettingsStore, @ApplicationScope scope)` (already written here). Needs `:core:preferences` as a direct `:app` dep. |
| `queue` | adapter over `app.luma.core.data.generation.GenerationQueue`: `enqueue(plan, c)` and `cancel(id)` map 1:1. Map `observeQueue()` to `QueuedPreview` (title = outfit name, `waitingForWifi` from `waitsFor()`). |
| `renders` | needs `GenerationService.observeRender(key): Flow<GenerationResult?>` (contract addition), or a query on `generated_render` |
| `media` | caption = date + place from `MediaDetailsRepository` / timeline (`"24 Aug 2026 · Goa"`) |
| `pickers` | `pickPhotos`: app-level picker over the catalog (All in pick mode) that returns `MediaId`s. `newCaptureUri`: FileProvider URI under `cacheDir/reference-capture/` (app-private, never MediaStore). |

## 3. Images
Provide `LocalWardrobeImages` at the app root (or per wardrobe entry) with a real `WardrobeImages`:
- library thumbnails through `ThumbnailPipeline` (the `Modifier.thumbnail` / `ThumbnailPainter` pattern);
- cutouts and renders from their app-private keys;
- reference thumbnails decrypted in memory only.

The default is `PlaceholderWardrobeImages`, which draws only placeholder fills. Tests use `SwatchWardrobeImages`.

## 4. Build and manifest
- `feature/wardrobe/build.gradle.kts` adds `:core:preferences`, `activity-compose` and the Roborazzi/Robolectric test deps.
- No manifest entries. The camera uses `ActivityResultContracts.TakePicture` with a FileProvider URI. Declare the provider in `:app` (authority `${applicationId}.reference`, path `cache/reference-capture/`).

## 5. Contract additions needed (owners: `:core:model`, `:core:data`, `:core:preferences`)
1. `InternalKeys.ReferenceSetupSkipped` (Boolean, false) is implemented in the typed settings store. `SettingsWardrobePrefs` observes and writes it so optional reference setup Skip and clearing survive preferences recreation.
2. `GenerationService.observeRender(key)` (render lookup for labels, details and "made with an earlier reference").
3. Optional: item studio previews on `WardrobeItem` (today a studio result lasts for the session only); a persisted trip-capsule collection.

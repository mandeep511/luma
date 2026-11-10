# :feature:settings

## 1. What it does
The Studio-style Settings: root status sentence, six rooms plus About, search with inline toggles, deep links with a "Back to" pill, and every child page (battery threshold, image generation providers, reference photo, privacy, storage). Spec: [docs/design/settings.md](../design/settings.md); data layer: [:core:preferences](preferences.md).

## 2. Entry points
Files in `feature/settings/src/main/kotlin/app/luma/feature/settings/` (`SettingsNavigation.kt`, `SettingsController.kt`, `SettingsEnvironment.kt`).
| Item | |
|---|---|
| `SettingsRoute(highlightKey, from, applyChange)` | Serializable `NavKey`; in-app only. |
| `SettingsScreen(route, onBack)` | Metro VM entry. `SettingsContent(controller, onLeave)` is the stateless one used by tests. |
| `SettingsEnvironment(store, secrets, facts, library, ai, wardrobe, privacy, about)` | Ports to the rest of the app; fakes by default. |
| `GenerationServiceWardrobe`, `IndexingStatus.toFacts` | Ready adapters over core contracts. |


## 3. How it works
```
SettingsRoute -> SettingsViewModel -> SettingsController (stack, sheet, dialog, snackbar)
 page = SettingsRegistry.page(id) -> buildPageItems -> LazyColumn(key = row id, contentType)
 row  = CustomRows.Row(d): custom map by id, else StandardSettingRow by SettingType
 row collects ONLY its key: controller.state(key) / changedState / subtitleState
```
- `SettingsController` holds navigation and overlays, never values.
- Domain packages (`appearance library ai wardrobe privacy about`) each export `xxxRows: Map<id, CustomRow>` and `xxxPageBodies: Map<pageId, PageBody>`; `CustomRows` merges them.
- Registry `anchor` rows (for example `gen.ask_above` inside `gen.spend`) deep-link to the block.
- Search: `SettingsSearchIndex` built once on Default; `SettingsSearchState` does `snapshotFlow -> conflate -> mapLatest`.
- Pages that collapse to their first section: `gen` (previews off), `reference` (no photo) via `wardrobePageCollapsed`.

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| Ports (interfaces + fakes), adapters not Metro-bound | A missing binding elsewhere cannot break the graph; UI testable | Injecting `GenerationService` etc. into the VM |
| Provider config owned by `GenerationService`; 4 extra flags in settings | `ProviderConfig` is the contract; flags have no field there | Duplicating all provider fields as per-provider keys |
| Reorder by custom drag on plain `Column` | List is short, rows animate in `graphicsLayer` | Nested `LazyColumn` |
| `SecretTextField` local copy | `LumaTextField` lacks `visualTransformation` | Editing designsystem here |
| Test connection fills fixed steps from one probe | Contract has one `testConnection`; rows are created once | Faking per-step delays |
| Battery value committed on drag end | No store write per move | Writing per detent |

## 5. Performance contracts
- A page composable takes descriptors and the controller only, never values. Toggling Haptics recomposes one row.
- Change dot, highlight, battery knob/fill, storage bar, spend meter, reorder offsets: read in draw / `graphicsLayer` only.
- Battery: drag state is a local `MutableFloatState`; only a detent crossing recomposes sentence/estimate/knob label.
- Live values are sampled: root status 4 Hz, battery estimate 1 Hz, `distinctUntilChanged`.
- Search ranks on Default; results have stable keys. Storage measuring, test connection, clears run on IO inside the ports.
- Never use `innerHTML`-style rebuilds: `CheckSequenceState` creates its rows once and mutates fields.

## 6. How to extend
- **New standard setting:** add it in the registry and regenerate (see [preferences.md](preferences.md)); it renders by type, appears in search and deep links.
- **Custom control:** add `"my.id" to { d, c, arg -> ... }` to the domain `xxxRows` map; collect only your key with `c.state(key)`; use `SettingRow` for layout, `CommandRow` for commands.
- **Live subtitle:** add the id to `SettingsCopy.liveIds` and a flow in `dynamicSubtitle`.
- **New port call:** add to the domain `Environment` interface, the `Fake…`, and the adapter in WIRING.md.
- **New deep link source:** `SettingsRoute("<registry id>", from = "<caller>")`.
- **Sheets/dialogs:** `c.showSheet`, `c.choiceSheet`, `c.textSheet`, `c.confirm(details = …)`; reversible changes use `c.message(text, "Undo")`.

## 7. Wiring
Full guide: [feature/settings/WIRING.md](../../feature/settings/WIRING.md) (route registration, environment adapters, contracts the real services must honour, backup rules).
- Root All/Folders/Explore headers expose the shared 48dp, labeled Settings action; app-owned callbacks push `SettingsRoute(from = caller)` without removing the caller. All hides it during selection/picking and Explore during space editing. View options closes before opening the Appearance row through More in Settings.
- Route registered in `app/navigation/LumaNavDisplay.kt`; `SettingsViewModel` (Metro `@ContributesIntoMap`) builds `SettingsEnvironment`.
- `:app` depends on `:core:preferences` directly.

## 8. Gotchas & TODOs
- Reversible removals use a snackbar Undo; permanent ones use a dialog and never offer Undo.
- `SettingRow`, `CheckSequence`, `ReturnPill`, `BatteryThreshold` are feature-local; TODO move to `:core:designsystem` (and `visualTransformation` for `LumaTextField`).
- TODO: `ReferencePhotoStore` has no thumbnail API (slots show a placeholder); own-server capability test ("Run a $0.01 test") not wired; announce provider reorder to TalkBack.
- Registry subtitles with numbers are mock; see `SettingsCopy.liveIds`.
- `SettingsViewModel` caches one controller; pass the env there (WIRING.md).
- Unverified: nothing here has been compiled or run yet.

## 9. Tests
Run: `./gradlew :feature:settings:testDebugUnitTest`; shots `:feature:settings:recordRoborazziDebug`. Files in `feature/settings/src/test`.
- `LogicTest.kt`: battery math, address classes, connection reports, Labs tap counter, money steps, route/status copy, search ranking, deep-link destinations.
- `PagesScreenshotTest.kt`: Roborazzi shots of every page in light and dark (`recordRoborazziDebug`), plus behaviour tests (switch writes one key, Labs unlock, apply-change deep link).
- `RootScreenshotTest.kt`: root, search, deep link.

## Integration update (10 October 2026)

Choice, person and reset sheets observe their selected values while open. Setting keys and change markers collect with lifecycle awareness in the row/sheet that uses them. Provider and storage projections use structurally equal derived state so unrelated entries do not recompose the current row. Indexing facts retain sampled 4 Hz/1 Hz updates and immediate initial values through subscriber-controlled StateFlows; the root sentence remains its own leaf subscription. These changes address the StateFlow-value composition lint findings; validation is pending the next compile, settings tests and lint pass.

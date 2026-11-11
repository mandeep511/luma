# :feature:settings

## 1. What it does
The Studio-style Settings: root status sentence, six rooms plus About, search with inline toggles, deep links with a "Back to" pill, and every child page (battery threshold, image generation providers, reference photo, privacy, storage). Spec: [docs/design/settings.md](../design/settings.md); data layer: [:core:preferences](preferences.md).

## 2. Entry points
Files in `feature/settings/src/main/kotlin/app/luma/feature/settings/` (`SettingsNavigation.kt`, `SettingsController.kt`, `SettingsEnvironment.kt`).
| Item | |
|---|---|
| `SettingsRoute(highlightKey, from, applyChange)` | Serializable `NavKey`; in-app only. |
| `SettingsScreen(route, onBack)` | Metro VM entry. `SettingsContent(controller, onLeave)` is the stateless one used by tests. |
| `SettingsEnvironment(store, secrets, facts, library, ai, wardrobe, privacy, about, searchConsent)` | Ports to the rest of the app. AI/readiness is real in production; other domains default to fakes. |
| `SettingsEnvironmentFactory.create(scope)` | Feature-owned factory; `:app` contributes `AppSettingsEnvironmentFactory` with Metro. |
| `SearchConsentPort` | Routes consent writes through the app's `SearchSetupCoordinator`. |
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
| Ports (interfaces + fakes) with an app-owned factory for AI/readiness | Feature stays independent of `:app`; Metro fails the app build if the real binding is missing; screenshots keep constructing `SettingsEnvironment` directly | Constructing `SettingsEnvironment(store, secrets)` inside the ViewModel |
| `IndexingStatus.spaces[Visual]` for readiness counts | Aggregate `understood` mixes Faces/Text/Provenance, so it cannot prove search coverage | Aggregate `understood/total` |
| Model evidence = `.ok` disk + unique work + `Ml.state` residency | Verified disk, queued work, loaded session and inference completion are different facts; a complete `.part` is not verified | Trusting file length or treating `ENQUEUED` as downloading |
| Consent writes go through `SearchSetupCoordinator` | The switch must persist, enqueue/cancel real work and await the durable acknowledgement; a store write alone lies | Direct `SettingsStore.set` for `ai.understand_enabled` / `ai.model_downloads` |
| `FinishNowResult`, `DeleteFaceDataResult`, `ModelActionResult` | Every visible action explains its real outcome; dispatch is not completion and failures are surfaced | Bare `Boolean` / silent success |
| Every catalog pack becomes a row | The inventory is `ModelCatalog.packs`; an unpinned file only adds a note, and the whole pack is `Unavailable` only when it has no pinned artifact | A hard-coded search/objects pair or a literal "not published" row |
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
- AI readiness text leaves read the sampled facts; the model list samples worker/disk/runtime at 4 Hz, and each row is one catalog pack. `IndexingStatusSource` already caps at ~4 Hz.
- Unknown battery/charge renders no "Now" marker and no invented percentage; unknown ETA has no duration.
- Search ranks on Default; results have stable keys. Storage measuring, test connection, clears run on IO inside the ports. Disk snapshots and WorkManager queries run off Main.
- Never use `innerHTML`-style rebuilds: `CheckSequenceState` creates its rows once and mutates fields.

## 6. How to extend
- **New standard setting:** add it in the registry and regenerate (see [preferences.md](preferences.md)); it renders by type, appears in search and deep links.
- **Custom control:** add `"my.id" to { d, c, arg -> ... }` to the domain `xxxRows` map; collect only your key with `c.state(key)`; use `SettingRow` for layout, `CommandRow` for commands.
- **Live subtitle:** add the id to `SettingsCopy.liveIds` and a flow in `dynamicSubtitle`.
- **New port call:** add to the domain `Environment` interface, the `Fake…`, and the adapter in WIRING.md.
- **New deep link source:** `SettingsRoute("<registry id>", from = "<caller>")`.
- **Sheets/dialogs:** `c.showSheet`, `c.choiceSheet`, `c.textSheet`, `c.confirm(details = …)`; reversible changes use `c.message(text, "Undo")`.
- **New consent-like write:** add the key to `SettingsController.write` so it reaches its owner; do not bypass with `store.set` in UI code.

## 7. Wiring
Full guide: [feature/settings/WIRING.md](../../feature/settings/WIRING.md) (route registration, environment factory, exact truth-state mapping, remaining fakes, backup rules).
- Root All/Folders/Explore headers expose the shared 48dp, labeled Settings action; app-owned callbacks push `SettingsRoute(from = caller)` without removing the caller. All hides it during selection/picking and Explore during space editing. View options closes before opening the Appearance row through More in Settings.
- Route registered in `app/navigation/LumaNavDisplay.kt`; `SettingsViewModel` (Metro `@ContributesIntoMap`) receives `SettingsEnvironmentFactory` and creates the environment in `viewModelScope`.
- Production binding: `app.luma.app.settings.AppSettingsEnvironmentFactory` (`@Inject @SingleIn @ContributesBinding(AppScope::class)`) plus `AppSettingsBindings` exposing `LumaApplication.searchSetup`.
- `:app` depends on `:core:preferences` directly.

## 8. Gotchas & TODOs
- Reversible removals use a snackbar Undo; permanent ones use a dialog and never offer Undo.
- `SettingRow`, `CheckSequence`, `ReturnPill`, `BatteryThreshold` are feature-local; TODO move to `:core:designsystem` (and `visualTransformation` for `LumaTextField`).
- TODO: `ReferencePhotoStore` has no thumbnail API (slots show a placeholder); own-server capability test ("Run a $0.01 test") not wired; announce provider reorder to TalkBack.
- Library/wardrobe/privacy/about and the non-AI `SettingsFacts` fields remain fake/pending; they are not AI readiness evidence.
- Hidden people has no safe route from Settings yet: the real adapter explains that it lives in People.
- "Finish now" success means the foreground service was dispatched, not that inference finished. Real download/load/results still need a device check.
- Model rows require `:feature:settings` screenshots to be re-recorded (the model page now lists every catalog pack with real actions).
- `SettingsViewModel` caches one controller per route; the environment is created once per ViewModel.
- Nothing here has been run on a physical device; only source/compile review is claimed.

## 9. Tests
Run: `./gradlew :feature:settings:testDebugUnitTest`; shots `:feature:settings:recordRoborazziDebug`. Files in `feature/settings/src/test` and `app/src/test/kotlin/app/luma/app/settings`.
- `LogicTest.kt`: battery math, address classes, connection reports, Labs tap counter, money steps, route/status copy, search ranking, deep-link destinations, Visual-coverage mapping.
- `SettingsAiTruthTest.kt`: enabled+missing pack and Visual 0/0 cannot claim ready/complete; partial vs complete coverage; disconnected battery is unknown; per-pack state matrix (not downloaded/queued/downloading/verifying/retrying/failed/cancelled/succeeded/update/unavailable), verified+cold vs resident, action availability, cancel/remove copy; factory→ViewModel; consent writes route through the port.
- `PackActionRunnerTest.kt` (app): cancel-only cancellation, retry clears partials but not verified files, update uses a shadow without deleting the live pack, reinstall deletes first, remove reports `Removed` only after deletion, unpinned packs have no action.
- `DiskModelPackFilesTest.kt` (app): `.ok` marker truth, old revision is an update, complete `.part` is bytes not verification, verify repairs a matching marker, corrupt verify deletes it, delete removes live+shadow.
- `ModelPackSpecsTest.kt` (app): every catalog pack (including future text/objects) becomes a row; the unpublished-object note is derived from pins.
- `ModelPackPromotionTest.kt` (core/ml): an update replaces the live model only after the shadow pack fully verifies.
- `SearchWorkMappingTest.kt` (app): WorkManager state/attempt/progress/output mapping, including storage bytes and per-pack unique work names.
- `AppSettingsFactsTest.kt` (app): disconnected runtime leaves battery/charge unknown, connected values pass through, model verification reaches facts.
- `ModelDiskTruthTest.kt` (app): pinned EmbeddingGemma identity, `.ok` marker semantics, complete `.part` never verified.
- `AppSettingsBindingTest.kt` (app): app factory implements the feature port.
- `PagesScreenshotTest.kt`: Roborazzi shots of every page in light and dark (`recordRoborazziDebug`), plus behaviour tests (switch writes one key, Labs unlock, apply-change deep link). Re-record after the AI truth changes.
- `RootScreenshotTest.kt`: root, search, deep link.
- `SettingsEntryContinuityTest.kt`: room Back returns to Settings before leaving the caller.

## Integration update (10 November 2026)

Settings AI/readiness is production-wired: `AppSettingsEnvironmentFactory` supplies real Visual coverage, real People, verified model evidence, the coordinator-backed consent path and truthful finish/delete results. Model rows now come from every `ModelCatalog.packs` entry with real download/retry/reinstall/cancel/remove/verify/update actions, and the readiness card links to them. Other Settings domains remain explicitly fake. The counts came from `IndexingStatus.spaces[Visual]`, not the aggregate; battery is unknown when the runtime is disconnected; a pack is `Unavailable` only when the catalog has no pinned file for it. Source review only; the affected modules compile and focused tests are run by the orchestrator, and no device download/inference result is claimed.

## Integration update (10 October 2026)

Choice, person and reset sheets observe their selected values while open. Setting keys and change markers collect with lifecycle awareness in the row/sheet that uses them. Provider and storage projections use structurally equal derived state so unrelated entries do not recompose the current row. Indexing facts retain sampled 4 Hz/1 Hz updates and immediate initial values through subscriber-controlled StateFlows; the root sentence remains its own leaf subscription. These changes address the StateFlow-value composition lint findings; validation is pending the next compile, settings tests and lint pass.

## 11 November 2026 — device truth

Settings opens with real Visual coverage, verified disk evidence and honest absent packs. The AI
readiness copy moved from a fake "3,533 understood" to "Not indexed yet" before the index ran, then
to real progress; Finish now starts the foreground service (after fixing the API-37 FGS type and
starting the window before the library scan) and the first real embeddings were produced. The
"Changed settings" page no longer clips under the bar (central measured scaffold). Remaining:
background progress notification, in-app progress bar, device qualification of real model
downloads, and the other Settings domains (library/wardrobe/privacy/about) still use fakes.

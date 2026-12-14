# :feature:settings

## Indexing counts (13 December 2026)

Visual readiness uses accessible, visible photos and the current model and revision's
searchable vectors. Videos stay in the gallery and out of this denominator. A completed
pass can leave photos without vectors. Show a charger wait only when the scheduler
reports it. A disconnected cable alone says nothing about whether indexing can run.

## 1. What it does
The Studio-style Settings: root status sentence, six rooms plus About, search with inline toggles, deep links with a "Back to" pill, and every child page (battery threshold, image generation providers, reference photo, privacy, storage). Spec: [docs/design/settings.md](../design/settings.md); data layer: [:core:preferences](preferences.md).

## 2. Entry points
Files in `feature/settings/src/main/kotlin/app/luma/feature/settings/` (`SettingsNavigation.kt`, `SettingsController.kt`, `SettingsEnvironment.kt`).
| Item | |
|---|---|
| `SettingsRoute(highlightKey, from, applyChange)` | Serializable `NavKey`; in-app only. |
| `SettingsScreen(route, onBack)` | Metro VM entry. `SettingsContent(controller, onLeave)` is the stateless one used by tests. |
| `SettingsEnvironment(store, secrets, facts, library, ai, wardrobe, privacy, about, searchConsent)` | Ports to the rest of the app. AI/readiness, library counts, storage, About, model packs and wardrobe providers/references are real in production; the library commands and the reference picker still have no navigation adapter. |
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
| `SearchRepository.observeCoverage()` for readiness counts | Settings and Search must show one canonical Visual number: committed `media_vectors` rows, not runtime ledger `done` (they diverge during a pass). Aggregate `understood` also mixes Faces/Text/Provenance | Runtime `IndexingStatus.spaces[Visual]` alone; aggregate `understood/total` |
| Nullable fact fields with honest "Not available yet" copy | A plausible demo number is indistinguishable from truth; a missing source must look missing | Zero or a retained demo value for an unwired domain |
| `LibraryFacts` from catalog + device, not the demo object | Photo count, access, trash, people, the shared device-storage measurement, attached volumes and connected folders all have real owners | Keeping `FakeSettingsFacts` as the production delegate |
| One owner for "how much room is left" | `DeviceStorageSource` (`:core:data`, `StatFs` on `filesDir` off Main) is read by Library → Sources and by Folders → Sources, so two screens cannot report two numbers for one volume. Re-measured on resume, never captured once | A second `StatFs` per screen, or a registry/mock subtitle |
| Storage sizes from real directories and `DiagnosticsHost` | Thumbnail/model/preview/index/diagnostics bytes are measurable; a category that cannot be proven is listed in `StorageSizes.unavailable` | Reporting `0 B` for an unwired category |
| Storage bar = measured bytes over measured internal capacity | The bar and the "Gallery uses …" sentence must show one ratio. A bar scaled to its own total always fills to 100 % and reads as a full phone; `LibraryFacts.internalTotalBytes` (the shared device measurement) is the only honest denominator, and no bar is drawn while it is unknown | Filling the bar to the category sum, or guessing a device size |
| A size action is disabled at 0 B, with the reason in the row and on the button | Removing/clearing nothing must not open a destructive dialog for nothing; the disabled button stays composed and reachable, and its `stateDescription` speaks the one-line reason | An enabled Remove/Clear at 0 B that confirms a no-op |
| `storage.rebuild_index` shows its measured size and "Rebuilding isn't available yet" | The size (catalog database plus the committed `vec/` index) is real and measurable; only the action has no owner. Pairing "Not available yet" with a size is self-contradictory | Hiding a real size, or showing a size next to "Not available yet" |
| Diagnostics export and collector test/reset say "Not available yet" | Those owners are not wired; the old rows either did nothing or claimed success | A no-op action that reports success |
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
- AI readiness text leaves read the sampled facts; the model list uses one lazily created, subscriber-controlled StateFlow per Settings session. It seeds the latest model snapshot and samples subsequent worker, disk and runtime changes at 4 Hz. Each row is one catalog pack. `IndexingStatusSource` already caps at ~4 Hz.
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
- `RepositoriesSettingsFactsSource` feeds `AppSettingsFacts`: `SearchRepository.observeCoverage()` (canonical Visual), `IndexingStatusSource` (phase/wait/ETA), `Ml.state` (battery/charger), verified model evidence, `LibrarySync` + `MediaPermissions` (access), `TimelineRepository` (visible photos), `TrashRepository`, `PeopleRepository`, `DeviceStorageSource` + `MediaStoreVolumes` + connected folders (sources/storage), and `GenerationService` (first provider). Free space and attached volumes are re-measured from `SettingsScreen`'s resume effect (`SettingsFacts.refreshDeviceFacts()`), never captured once.
- `AppPrivacyEnvironment` measures thumbnails (`cacheDir/thumbs`), models (`filesDir/models`), generated previews (`filesDir/generated`, split by the render metadata's `saved` flag), the catalog DB plus the committed `noBackupFilesDir/vec` index, telemetry usage and trash. `DiagnosticsHost` deletes diagnostics; `TrashRepository.empty()` empties trash; `SearchRepository.clearRecent()` clears searches.
- `AppAboutEnvironment` reads the installed version and builds licences from `catalogSpecs()`.
- `GenerationServiceWardrobe` uses the real `GenerationService` and `ReferencePhotoStore`: providers, health, references and removal are real; activity is an honest empty list until a generation log exists, spend stays null, and the reference picker is unavailable from Settings (`canPickReference = false`), so no Add button lies.
- `:app` depends on `:core:preferences` directly.

## 8. Gotchas & TODOs
- Reversible removals use a snackbar Undo; permanent ones use a dialog and never offer Undo.
- `SettingRow`, `CheckSequence`, `ReturnPill`, `BatteryThreshold` are feature-local; TODO move to `:core:designsystem` (and `visualTransformation` for `LumaTextField`).
- TODO: `ReferencePhotoStore` has no thumbnail API (slots show a placeholder); own-server capability test ("Run a $0.01 test") not wired; announce provider reorder to TalkBack.
- Real now: library counts/storage/access/trash/people, storage measurement, About version/licences, first provider, providers/health/references, and all AI/model evidence. Still unavailable (shown as "Not available yet", never demo data): preview spend ledger, collector test evidence/host, diagnostics export, index rebuild, the collector install-ID reset, and adding/replacing a reference from Settings. The library commands (open Trash, add folder, recovery) still use their feature defaults until navigation is handed to the environment.
- `Trash` size is the sum of catalog item sizes; if any item's size is unknown the total is null and the UI omits it rather than under-reporting.
- Hidden people has no safe route from Settings yet: the real adapter explains that it lives in People.
- "Finish now" success means the foreground service was dispatched, not that inference finished. Real download/load/results still need a device check.
- Model rows require `:feature:settings` screenshots to be re-recorded (the model page now lists every catalog pack with real actions).
- `SettingsViewModel` caches one controller per route; the environment is created once per ViewModel.
- Nothing here has been run on a physical device; only source/compile review is claimed.

## 9. Tests
Run: `./gradlew :feature:settings:testDebugUnitTest`; shots `:feature:settings:recordRoborazziDebug`. Files in `feature/settings/src/test` and `app/src/test/kotlin/app/luma/app/settings`.
- `LogicTest.kt`: battery math, address classes, connection reports, Labs tap counter, money steps, route/status copy, search ranking, deep-link destinations, Visual-coverage mapping.
- `StorageMathTest.kt`: the Storage bar hides without a measured capacity; its segments sum to `used / capacity` (never 1 by construction) and skip unmeasurable categories; the headline and the capacity caption name the same numerator/denominator as the bar, with "at least" when a category is unmeasurable; overflow clamps to the track; a 0 B action is disabled with a reason, a measured one is enabled, and measuring/busy actions are disabled without repeating the trailing copy.
- `SettingsAiTruthTest.kt`: enabled+missing pack and Visual 0/0 cannot claim ready/complete; partial vs complete coverage; disconnected battery is unknown; per-pack state matrix (not downloaded/queued/downloading/verifying/retrying/failed/cancelled/succeeded/update/unavailable), verified+cold vs resident, action availability, cancel/remove copy; factory→ViewModel; consent writes route through the port.
- `PackActionRunnerTest.kt` (app): cancel-only cancellation, retry clears partials but not verified files, update uses a shadow without deleting the live pack, reinstall deletes first, remove reports `Removed` only after deletion, unpinned packs have no action.
- `DiskModelPackFilesTest.kt` (app): `.ok` marker truth, old revision is an update, complete `.part` is bytes not verification, verify repairs a matching marker, corrupt verify deletes it, delete removes live+shadow.
- `ModelPackSpecsTest.kt` (app): every catalog pack (including future text/objects) becomes a row; the unpublished-object note is derived from pins; the editing pack is published now that MagicTouch is pinned.
- `ModelPackPromotionTest.kt` (core/ml): an update replaces the live model only after the shadow pack fully verifies.
- `SearchWorkMappingTest.kt` (app): WorkManager state/attempt/progress/output mapping, including storage bytes and per-pack unique work names.
- `AppSettingsFactsTest.kt` (app): disconnected runtime leaves battery/charge unknown, connected values pass through, model verification reaches facts; `SearchCoverage` overrides runtime ledger progress so Settings matches Search; library photo/access/trash/people/device-storage/volume/source counts come from their flows; device facts are re-measured on demand; unavailable sources stay null (no demo spend, collector host or diagnostics bytes).
- `ModelsTest.kt` (core/ml): the MagicTouch pin is the immutable `int8/1/` URL with the documented bytes/hash and never `/latest/`.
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
in-app progress bar, device qualification of real model downloads, and the other Settings domains
(library/wardrobe/privacy/about) still use fakes.

## 13 November 2026 — status copy follows the real wait

The root status sentence and the AI & search readiness header now share
`SettingsCopy.progressClause`, which reads the runtime phase, wait reason, charger state and the
user's `ai.charging_only` / `ai.battery_floor` values. "Working when you're not using Gallery" can
no longer appear while the runtime is waiting for a charger, battery floor, thermal headroom,
Battery Saver or free space; a user pause reads as paused. The battery control's sentence also
distinguishes "Only while charging" before the first pass (where turning it off cannot enable
battery work yet) from the same setting afterwards. The notification uses the same truth table
(see [ml.md](ml.md)); the remaining work is device qualification of the notification's appearance
and its behaviour while the app is hidden.

## 11 November 2026 — truthful facts and storage

`AppSettingsFacts` no longer delegates to `FakeSettingsFacts`. It reads the canonical
`SearchRepository.observeCoverage()` Visual count (the same number Search shows), the real library
counts (`TimelineRepository`, `MediaPermissions`, `TrashRepository`, `PeopleRepository`), the
shared device-storage measurement, attached volumes plus connected folders, the first enabled
provider, verified model evidence, diagnostics bytes from the telemetry host and the installed
version. Preview spend and collector delivery evidence have no source yet and stay null, so the copy
says "not available yet" instead of showing demo values. Wardrobe now uses
`GenerationServiceWardrobe` over the real provider and reference stores; its activity list is
honestly empty and its Add/replace actions are hidden until the Wardrobe picker route is handed to
Settings.

`AppPrivacyEnvironment` measures the real thumbnail, model, generated-preview, catalog-database
(plus the committed `vec/` index), telemetry and trash sizes. It clears thumbnails/models/unsaved
previews, empties trash, clears recent searches and deletes diagnostics. Categories whose bytes
cannot be proven are listed in `StorageSizes.unavailable` and shown as "Not available yet", not
`0 B`. Index rebuild, diagnostics export and the collector test/reset are disabled in their rows
because no owner exists yet; the old rows either did nothing or reported success.

`AppAboutEnvironment` reads the installed version and builds the licence list from the catalog.
Notification permission is now requested only after Finish now actually starts, so a charger or
consent refusal never shows a notification dialog; denying it still runs the work and the snackbar
offers the Android notification settings.

MagicTouch is pinned to the immutable `int8/1/` URL, so the editing pack is fully published. The
dead 5.5 MB YOLO placeholder and its unused `Yolo26Detector` slot were removed; the shipped objects
pack is RF-DETR. Source/tests only; no device run is claimed.

## 12 November 2026 — Storage & cache truth pass

Emulator walk `validation/emulator-2026-11-12` (screenshots 48/49) found four presentation defects
on Storage & cache. All are fixed in `privacy/StoragePage.kt` with the arithmetic and action state
extracted to `privacy/StorageMath.kt`:

- **One lead sentence.** The "Your photos aren't counted here…" line is the registry page `lead`,
  rendered once by the page header. `StorageHeader` no longer prints it a second time below the
  headline.
- **No contradiction on the index row.** "Photo catalog and index" shows its measured size (the
  catalog database plus the committed `vec/` index, `StorageCategory.Index`) with the subtitle
  "Rebuilding isn't available yet"; the unavailable action is named, and a size is never paired with
  "Not available yet". A category whose bytes cannot be proven still shows "Not available yet" and
  no size.
- **One ratio for the bar and the sentence.** The header reads "Gallery uses {bytes}" with the
  caption "of {capacity} on this phone", and the stacked bar divides the same measured bytes by the
  phone's measured internal capacity (`LibraryFacts.internalTotalBytes`, the shared device
  measurement). When a category cannot be measured the headline says "at least". When the capacity
  is unknown neither the caption nor the bar is drawn, so the bar can no longer fill to 100 % while
  the numbers say 18.7 MB. The Privacy & data summary row uses the same helpers and the same
  sentence.
- **No destructive action at 0 B.** Thumbnails/Models/Unsaved previews actions are disabled when
  their measured size is 0 B. The row subtitle carries the reason ("Nothing cached to clear",
  "Nothing downloaded to remove", "Nothing unsaved to clear"), the button stays composed (dimmed,
  still reachable) and its `stateDescription` speaks the same line. Measured rows stay enabled;
  measuring and busy rows stay disabled without a reason (the skeleton or "Clearing…" says it).
  Trash keeps hiding Empty at 0 items, as before.

Open re-checks: the bar is now honest but nearly empty at Gallery's real share of a 256 GB phone
(≈0.007 %); confirm on device that the empty track reads as "almost nothing" rather than broken.
Re-record the `storage` and `privacy` Roborazzi shots, and verify both themes, font scale 2.0 and
TalkBack on the disabled buttons. The confirm dialog's "Remove mo…" button label was clipped in
screenshot 49 and is not addressed here.

## 13 November 2026 — "This is me" is one id; Back direction (audit #9/#11)

**One identity, by person id.** The People directory's `persons.is_me` flag is the only source of
truth. `AiEnvironment` now exposes `me: StateFlow<PersonOption?>` (from `PeopleRepository.observeMe`)
and `setMe(id)`; the Settings sheet compares `me.id == person.id` and writes through
`PeopleRepository.setMe`, so the People "You" badge and the Settings row can no longer disagree.
Two people with the same name select independently by id, and a rename changes the displayed name
without changing the selection. Unnamed groups are listed honestly as "Unnamed" (People can mark
one as you).

`app/settings/ThisIsMeSync` migrates the old name string in `SettingKeys.AiThisIsMe` once, at
application start: a value that is already an id is kept; a legacy name is resolved only when it
matches exactly one person; an ambiguous or unknown name is never guessed. After migration the key
mirrors the repository as the person id (never a label), for the Settings copy and the changed
marker. `SettingsCopy` resolves the display name from the directory.

**Back from any depth animates back.** `SettingsController.forward` records the navigation event:
`open` sets forward, `back` and breadcrumb `replaceWithPath` set back. `SettingsNavigation`'s
transition reads that flag instead of `stack.size > 1`, which was always true after a pop at depth
3+.

Tests: `app/src/test/.../ThisIsMeSyncTest` (legacy name migrates to the id, an ambiguous name is
never guessed, a rename leaves the id intact) and `feature/settings/.../SettingsDirectionTest`
(back at depth three is backward; opening after Back is forward again).

## 13 November 2026 — Library command rows are wired (audit #2)

`SettingsLibraryActions` is the host contract for the four Library commands; `SettingsController`
defaults it to the `LibraryEnvironment` fakes and `SettingsScreen(library = …)` installs the real
actions from `:app`. The rows call that controller action, never a fake port directly.

`:app` binds all four: "Manage access" opens Android's app settings (the honest path when access is
partial or blocked), "Open Trash" pushes `RecentlyDeletedRoute`, "Sources and recovery" pushes
`SourcesRoute`, and "Connect a folder" launches `OpenDocumentTree`, persists the read grant and
records the tree URI in `SettingKeys.LibraryConnectedFolders`. When `LibraryFacts.access` is Full,
"Photo access" is disabled with the subtitle "Full photo access"; no enabled row is left without a
command.

Tests: `feature/settings/.../LibraryCommandRowsTest` clicks each of the four rows on the two pages
and asserts the matching host action; the full-access case asserts the row is disabled and the
Manage-access link is gone. Device/emulator check still needed for the SAF result and the app
settings round trip.

## 14 November 2026 - message host was anchored to the top

`SettingsOverlays` wrapped the snackbar host in a `fillMaxWidth`-only Box, so it laid out at the
parent's top-start: the About Version taps ("4 more taps to open Labs") and every other Settings
message appeared over the status bar. The host is now a full-size Box with the snackbar at
`BottomCenter`, `navigationBarsPadding()` and the existing 72dp clearance. Toasts/snackbars never
cross the system bars anywhere in the app; the editor and onboarding hosts were audited in the same
pass.

## 16 November 2026 — no value that is not derived from live state

A ground-truth sweep found two surfaces disagreeing about one device and a class of mock strings
that could reach the screen:

- **Internal storage had two owners and a mock.** Library → Sources rendered the registry's static
  subtitle ("142 GB available of 256 GB · 47,102 photos") because `SettingType.Info` rows ignored
  `SettingsCopy.dynamicSubtitle`; Folders → Sources measured the volume itself on resume. Both now
  read one `DeviceStorageSource` (`:core:data`, `StatFs` on `filesDir` off Main), and the copy is
  the same on both screens: "… available on this device · … total". The row says "Storage size isn't
  available yet" until the volume is measured; it never shows a placeholder.
- **Info, Switch, Action and System rows honour their live subtitle.** A live id whose row type
  skipped `subtitleState` could show its registry mock; the mock subtitles for every live id were
  removed from `SettingsRegistryData`, so a flow that has not emitted shows nothing instead of a
  demo number.
- **Device facts refresh.** `SettingsFacts.refreshDeviceFacts()` re-measures free space and attached
  volumes from the screen's resume effect; a value captured once per Settings session is no longer
  possible. `attachedVolumes` is a `StateFlow` for the same reason.
- **Storage & cache index row.** "Photo catalog and index" measures the catalog DB plus the committed
  `noBackupFilesDir/vec` index, instead of the DB alone under a label that promised the index.
- **On-device generation.** The unavailable "This phone" row said "needs 12 GB of memory";
  `WardrobeEnvironment.onDeviceEligible` means "available in this build", so the row now says
  "Not available on this build".

Tests: `SmallRulesTest.internalStorageNamesTheFactAndHasNoPlaceholder` (the words and the honest
absence), `AppSettingsFactsTest.deviceFactsAreRemeasuredOnDemand`,
`FoldersModelsTest.understandingCountsCommittedCoverageAndHidesWhatItCannotCount` and the two
`SourcesScreenTest` cases that pin committed coverage over the runtime ledger and the shared storage
label.

The contract change for a disconnected runtime is queued in
[open-work.md](../development/open-work.md#needs-a-contract-change), not applied here.

## 16 November 2026 — controls that now do what they say

Three settings claimed behaviour the code did not have; all are wired:

- **Photos per row is one fact.** The canonical set is the grid's `DENSITIES` 3/4/5/7
  (`feature/all/GridDensity.kt`). Settings → Appearance now offers exactly that set (it used to
  offer 2/3/4/5), the grid seeds `columns` from `appearance.grid_columns` and persists a pinch or
  View-sheet choice back to it, and `AllViewModel` adopts a change made in Settings. The grid waits
  for the store (`densityLoaded`) so it never lays out at 3 and reflows to the saved value; a stored
  `2` from an older build is normalized to 3 once. `GridDensityTest` asserts the registry options and
  `DENSITIES` are identical, and `AllScreenTest` covers the round trip in both directions and that
  opening the View sheet does not change the tile width.
- **Trash retention is the deletion path's policy.** `CatalogTrashRepository` reads
  `library.trash_days` at trash time: Gallery-managed items expire at `trashedAt + days`; MediaStore
  items keep Android's own 30-day trash, which Gallery cannot change. The setting's help text says
  it applies to new deletions, and the copy that claimed a fixed 30 days (Recently deleted header
  and empty state, Sources capability row, All's trash dialog) no longer states a number it cannot
  promise. `CatalogV2Test` trashes with 7 days and asserts the expiry.
- **No zero before the measurement.** `AiEnvironment.models` is nullable and
  `ModelPackMonitor.rows` stays null until the disk probe answers, so the Models page shows
  "Checking which models are on this phone" instead of `0 B`/`Not downloaded`. `recentSearchCount`
  is `Int?`, so "Clear recent searches" says "Checking recent searches" rather than flashing
  "0 searches". `FlashStateTest` and `PagesScreenshotTest.modelsSayCheckingUntilTheDiskProbeAnswers`
  cover the null paths; a measured zero still reads as zero.

Also: `feature:all`'s test module did not compile on this branch (`DpRect.width` is not an API);
the two references now use `right - left`. `dateRailAccessibilityTargetDoesNotCoverThePhotoGrid` is
`@Ignore`d because its matcher resolves to the whole grid, not the rail — it needs the rail's own
semantics node before it can test what its name says.


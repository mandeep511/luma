# Settings wiring (for `:app` and the integration agent)

AI/readiness, facts (library counts, storage, first provider), storage measurement and About are
production-wired. `SettingsViewModel` receives a feature-owned `SettingsEnvironmentFactory`; `:app`
contributes `AppSettingsEnvironmentFactory` with Metro. Wardrobe and the library commands still use
their feature defaults until their navigation adapters land.

## 1. Navigation

- Route: `SettingsRoute(highlightKey: String? = null, from: String? = null, applyChange: String? = null)` (`@Serializable NavKey`). Screen: `SettingsScreen(route, onBack)`.
- Register in `app/navigation/LumaNavDisplay.kt`: `entry<SettingsRoute> { SettingsScreen(it, onBack = backStack::removeLastOrNull) }`.
- Deep link: `SettingsRoute("gen.queue_network", from = "Outfit")` lands on that row, highlighted, with a "Back to Outfit" pill. Per-provider: `"provider.<id>.api_key"`.
- Notification "Only while charging": `SettingsRoute("ai.charging_only", from = "Notifications", applyChange = "ai.charging_only=true")`. Use an explicit in-app `PendingIntent`; never export a URL scheme.

## 2. Environment construction

Feature contract (`feature/settings/.../SettingsEnvironment.kt`):

```kotlin
interface SettingsEnvironmentFactory { fun create(scope: CoroutineScope): SettingsEnvironment }
```

Production binding (new, app-owned):

- `app/src/main/kotlin/app/luma/app/settings/AppSettingsEnvironmentFactory.kt`
  `@Inject @SingleIn(AppScope::class) @ContributesBinding(AppScope::class)`.
- `app/src/main/kotlin/app/luma/app/settings/AppSettingsBindings.kt`
  `@BindingContainer @ContributesTo(AppScope::class)` provides `LumaApplication.searchSetup`
  (`SearchSetupCoordinator`) to the graph; lazy, no startup work.
- `AppSettingsFacts`, `AppAiEnvironment` and `ModelPackMonitor` are plain app classes created per
  Settings ViewModel scope. `ModelPackMonitor` replaces the old search-only monitor and reads every
  `ModelCatalog.packs` entry.

Dependencies used: `SettingsStore`, `SecretStore`, `IndexingStatusSource`, `IndexingControl`,
`PeopleRepository`, `SearchRepository`, `TimelineRepository`, `TrashRepository`, `MediaRepository`,
`LibrarySync`, `MediaPermissions`, `MediaStoreVolumes`, `GenerationService`, `ReferencePhotoStore`,
`DiagnosticsHost`, `app.luma.core.ml.client.MlConnection`, `SearchSetupCoordinator`, and
`ModelPackManager(File(context.filesDir, "models"))`. No new `MlClient` binding, no model warming or
eager hashing.

`SettingsEnvironment` keeps constructor defaults (`facts/ai/...` fakes and `StoreSearchConsent`), so
screenshots and logic tests keep constructing it directly.

## 3. Truth-state mapping (what each leaf may claim)

### Readiness facts (`AppSettingsFacts`)

`IndexingStatus.spaces[Visual]` supplies `done/total`; aggregate `understood` is never used (it also
counts Faces, Text and Provenance). Battery/charging/first-pass come from `Ml.state` only when
`connected`; a disconnected runtime reports `batteryPercent = null`, `charging = null`, and never the
snapshot's stand-in 100%. `today` stays `null` (no invented daily count). ETA passes through
`IndexingStatus.etaMinutes` (null stays null). `searchModelOnDisk` is the verified `.ok` evidence.

| State | Header | Root sentence | AI room summary |
|---|---|---|---|
| Consent off | "Photo understanding is off" | "Photo understanding is off." | "Photo understanding is off" |
| Enabled, model missing | "Search model isn't on this phone" | "Search needs its model." | "Waiting for the search model" |
| Enabled, Visual 0/0 | "Not indexed yet" | "Nothing is indexed yet." | "Not indexed yet" |
| Partial Visual | "Search is ready" + "N of M" | "Search is ready." + counts/to go | "Search ready · N of M photos indexed" |
| Visual complete | "Search is ready" + "Every photo is understood" | "Every photo is understood." | "Every photo understood · N indexed" |

Consent alone is never readiness; downloaded+cold is not completion.

### Models (`ModelPackMonitor` + `modelPackRow`)

Rows are the full `ModelCatalog.packs` inventory (search/objects, people, text when added, editing,
and any future pack), not a hand-written pair. `:app` maps each pack to `ModelPackSpec` (friendly
name/role, catalog license, pinned bytes, published flag, note derived from unpinned files). An
unpublished object entry therefore stops saying "not published" as soon as the catalog pins it.

Disk evidence is `DiskModelPackFiles.probe` on IO and trusts only the `.ok` marker. A complete
`.part` is bytes, never verification. A different `.ok` hash for an existing file is
`UpdateAvailable` (the old model still works), not a fresh download. Each pack has one unique work
name, `luma-model-<pack>`:

| Work evidence | Row state |
|---|---|
| Verified `.ok` + pack resident | `Loaded` ("In memory") |
| Verified `.ok`, not resident | `Downloaded` ("On this phone", loads when needed) |
| `ENQUEUED`, attempt 0 | `Queued` ("Waiting to start"; never infers Wi-Fi from ENQUEUED alone) |
| `ENQUEUED`, attempt > 0 | `Retrying` |
| `BLOCKED` | `Queued`; "Waiting for Wi-Fi" only when the work itself is unmetered-constrained |
| `RUNNING` | `Downloading` with `KEY_DONE/KEY_TOTAL` bytes |
| `FAILED` | `Failed`, with `KEY_NEEDED/KEY_AVAILABLE` storage text when present |
| `CANCELLED` | `NotDownloaded` (or `UpdateAvailable`), never "downloaded" |
| `SUCCEEDED` but not verified | `Failed` ("did not verify") |
| No work, no `.ok`, old revision marker | `UpdateAvailable` |
| No work, complete/unmarked live file | `Failed`; Check files can repair a good hash |
| No work, no `.ok` | `NotDownloaded` |
| No pinned catalog file | `Unavailable` only |

`Ml.state` residency is deduplicated so battery ticks do not rebuild rows. Disconnected is not a
failure.

### Actions (`AppAiEnvironment` / `PackActionRunner`)

- **Download / Retry / Reinstall**: unique work is committed before the action returns. Retry keeps
  verified files and deletes only `.part` bytes; Reinstall deletes live + shadow packs first.
- **Cancel**: cancels the unique work and reports `Cancelled`; it never reports a finished download.
- **Update**: downloads into `models-next` with `KEY_SHADOW`; `promoteVerifiedPack` replaces the live
  pack only after every pinned file verifies, so a working model is never lost to a failed update.
- **Remove**: cancels, calls `ModelPackManager.delete`, deletes the shadow copy, refreshes the ML
  runtime, and returns `Removed` only when the directories are gone.
- **Check files**: re-hashes on IO, repairs a missing/stale marker only after a full SHA-256 match,
  and reports corruption honestly.
- **Consent**: only the search pack's download actions require `AiUnderstandEnabled` (its setup
  coordinator owns that queue). Other packs download only after an explicit tap; nothing warms or
  downloads in the background from this page.
- **Finish now**: checks authoritative `AiUnderstandEnabled`, then `Ml.state.connected && charging`,
  then verified search pack; maps `IndexingControl.finishNow()` to
  `Started / NeedsCharger / ConsentOff / Failed(reason)`. Dispatch is not completion.
- **Delete face data**: `PeopleRepository.setConsent(FaceGroupingConsent.Declined, purge = true)`.
  "Face data deleted" is shown only on `Outcome.Success`; failure shows the error.
- **Hidden people**: no safe route from Settings yet, so the real adapter returns an explanation
  instead of a fake counter.
- **People** (`This is me`): `PeopleRepository.observePeople()` named people; empty is honest.

### Consent writes (`SettingsController.set` / deep link)

`ai.understand_enabled` and `ai.model_downloads` are intercepted and routed through
`SearchConsentPort` → `SearchSetupCoordinator.setSearchConsent(enabled, allowMobileData)`, which
persists both keys and awaits the WorkManager enqueue/cancel. A port failure shows a snackbar; it
never blocks the main thread. Undo and deep-link apply use the same write path. External writes
(reset, reset-all, onboarding) are reconciled by `SearchSetupCoordinator.start()`'s store observer.

## 4. Contracts the remaining real implementations must honour

- **Provider config** lives in `GenerationService` (name, address, model, enabled, cap, order). The four extra switches `provider.<id>.cleartext_ok|trust_ca|edits|several` are plain settings the service reads from `SettingsStore` (`ProviderKeys.of(id, SettingKeys.ProviderEdits)`). Settings writes them before the first test.
- **Keys:** UI calls `GenerationService.setApiKey(id, chars)`; masked hints come from `SecretStore.hint(SecretIds.providerApiKey(id))`. Collector headers use `SecretIds.CollectorHeaders` (the telemetry exporter reads them).
- **Stored list entries** (`library.connected_folders`, `library.excluded_list`) are `"<label>\u001E<id>"` (`entryOf`/`entryLabel` in `ui/ListRows.kt`). The catalog observes both keys; Settings only removes entries (Undo restores the old list).
- **Consent defaults:** `ai.understand_enabled` and `ai.faces` default to `false`; onboarding consent writes `true`.
- `gen.monthly_cap`, `gen.ask_above` are cents (`Int?`, null = no limit).
- Debug diagnostics (`labs.debug_level`) must revert to Full after 30 minutes or restart; the telemetry module owns that timer.

## 5. What remains fake

`LibraryEnvironment` commands still resolve to their demo defaults; the Trash/folder-picker/recovery
routes have no navigation handle yet. Wardrobe now uses `GenerationServiceWardrobe` over the real
`GenerationService` and `ReferencePhotoStore`; activity is empty until a generation log exists,
spend stays null, and `canPickReference = false` hides the Add/Replace actions that need the
Wardrobe route.

The facts are real: `RepositoriesSettingsFactsSource` feeds canonical Search coverage, library
counts, access, trash, people, `StatFs`, volumes/connected folders, first provider, diagnostics bytes
and the installed version. Preview spend, collector host/test evidence, diagnostics export and index
rebuild have no owner yet, so they are null and their rows are disabled with "Not available yet".
`AppPrivacyEnvironment` measures real storage directories and telemetry usage; categories it cannot
prove appear in `StorageSizes.unavailable`.

## 6. Build

`:feature:settings` already depends on `:core:preferences` (api). `:app` must depend on `:core:preferences` directly (it contributes `DataStoreSettingsStore` and `KeystoreSecretStore`). Exclude `luma_secrets` and `luma_secrets_keyset_prefs` from backup rules.

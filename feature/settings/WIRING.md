# Settings wiring (for `:app` and the integration agent)

AI/readiness is production-wired. `SettingsViewModel` receives a feature-owned
`SettingsEnvironmentFactory`; `:app` contributes `AppSettingsEnvironmentFactory` with Metro. The
other domains (library, wardrobe, privacy, about) still use their feature defaults until their own
adapters land.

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
- `AppSettingsFacts`, `AppAiEnvironment` and `SearchPackMonitor` are plain app classes created per
  Settings ViewModel scope.

Dependencies used: `SettingsStore`, `SecretStore`, `IndexingStatusSource`, `IndexingControl`,
`PeopleRepository`, `app.luma.core.ml.api.Ml`, `SearchSetupCoordinator`, and
`ModelPackManager(File(context.filesDir, "models"))`. No new `MlClient`, no model warming, hashing
or loading.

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

### Models (`SearchPackMonitor` + `searchModelRows`)

Rows come from the unchanged `ModelCatalog.SearchPack`:

- EmbeddingGemma `Semantic`: pinned, 387,710,976 bytes.
- YOLO26 `ObjectDetector`: unpinned/unhosted → always `Unavailable`, never downloadable/ready.

Disk verification is `ModelPackManager.snapshot` on IO and trusts only the `.ok` marker. A complete
`.part` is never verified. The unique work `WorkManagerSearchDownload.UNIQUE_WORK`
("luma-model-search") maps as:

| Work evidence | Row state |
|---|---|
| Verified `.ok` + semantic resident | `Loaded` ("In memory") |
| Verified `.ok`, not resident | `Downloaded` ("On this phone", loads when needed) |
| `ENQUEUED`, attempt 0 | `Queued` ("Waiting to start"; never infers Wi-Fi from ENQUEUED alone) |
| `ENQUEUED`, attempt > 0 | `Retrying` |
| `BLOCKED` | `Queued`; "Waiting for Wi-Fi" only when the work itself is unmetered-constrained |
| `RUNNING` | `Downloading` with `KEY_DONE/KEY_TOTAL` bytes |
| `FAILED` | `Failed`, with `KEY_NEEDED/KEY_AVAILABLE` storage text when present |
| `CANCELLED` | `NotDownloaded`, detail "Download cancelled" |
| `SUCCEEDED` but not verified | `Failed` ("did not verify") |
| No work, no `.ok` | `NotDownloaded` |

`Ml.state` only distinguishes cold from resident and supplies runtime battery/charge; disconnected
is not a failure.

### Actions (`AppAiEnvironment`)

- **Finish now**: checks authoritative `AiUnderstandEnabled`, then `Ml.state.connected && charging`,
  then verified search pack; maps `IndexingControl.finishNow()` to
  `Started / NeedsCharger / ConsentOff / Failed(reason)`. Dispatch is not completion; the snackbar
  says it keeps going while plugged in.
- **Delete face data**: `PeopleRepository.setConsent(FaceGroupingConsent.Declined, purge = true)`.
  "Face data deleted" is shown only on `Outcome.Success`; failure shows the error and leaves photos
  untouched.
- **Download missing models**: requires understanding consent, then `searchSetup.reconcile()` and
  awaits the durable acknowledgement; consent-off is explained instead of silently enqueueing.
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

`WardrobeEnvironment`, `LibraryEnvironment`, `PrivacyEnvironment`, `AboutEnvironment`, and the
non-AI fields of `SettingsFacts` (library counts, spend ledger, provider name, diagnostics bytes)
still resolve to their demo defaults. They are labelled as pending, not AI truth. The AI page's
People/finish/model leaves do not read those demo values.

## 6. Build

`:feature:settings` already depends on `:core:preferences` (api). `:app` must depend on `:core:preferences` directly (it contributes `DataStoreSettingsStore` and `KeystoreSecretStore`). Exclude `luma_secrets` and `luma_secrets_keyset_prefs` from backup rules.

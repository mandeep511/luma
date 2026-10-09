# Settings wiring (for `:app` and the integration agent)

Everything compiles and runs on fakes today. To use the real app state, replace the one line in
`SettingsViewModel` (`SettingsNavigation.kt`) that builds `SettingsEnvironment(store, secrets)`.
Adapters are plain classes, not Metro-bound, so a missing binding in another module can never break
the app graph.

## 1. Navigation

- Route: `SettingsRoute(highlightKey: String? = null, from: String? = null, applyChange: String? = null)` (`@Serializable NavKey`). Screen: `SettingsScreen(route, onBack)`.
- Register in `app/navigation/LumaNavDisplay.kt`: `entry<SettingsRoute> { SettingsScreen(it, onBack = backStack::removeLastOrNull) }`.
- Deep link: `SettingsRoute("gen.queue_network", from = "Outfit")` lands on that row, highlighted, with a "Back to Outfit" pill. Per-provider: `"provider.<id>.api_key"`.
- Notification "Only while charging": `SettingsRoute("ai.charging_only", from = "Notifications", applyChange = "ai.charging_only=true")`. Use an explicit in-app `PendingIntent`; never export a URL scheme.

## 2. Environment adapters

`SettingsEnvironment(store, secrets, facts, library, ai, wardrobe, privacy, about)`. `store` and `secrets` are already bound (`:core:preferences`).

| Port | Real source | Notes |
|---|---|---|
| `SettingsFacts` | `IndexingStatusSource.status` via `IndexingStatus.toFacts(battery, charging, firstPassDone, today)`, `TrashRepository.observeCount`, `FoldersRepository`, spend ledger, `GenerationService` | Each member a `StateFlow`, coarse. The root samples at 4 Hz itself. |
| `WardrobeEnvironment` | `GenerationServiceWardrobe(generation, referenceStore, scope, onDeviceEligible, onPickReference, onOpenUrl, activity, previewsOnYou)` (written) | Needs `GenerationService` and `ReferencePhotoStore` bindings in `:core:data`. |
| `AiEnvironment` | `IndexingControl.finishNow`, `PeopleRepository` (`observePeople`, face data delete), `:core:ml` model registry | `finishNow` must return false when no charger. |
| `LibraryEnvironment` | `:app` intents: Android permission screen, SAF picker, Trash route, recovery help | Fire-and-forget. |
| `PrivacyEnvironment` | storage walker (IO), `TrashRepository.empty`, `:core:telemetry` (export, delete, collector test, install id), search history | `measure()` and `clear()` run on IO inside the implementation. |
| `AboutEnvironment` | `BuildConfig`, licenses asset, telemetry diagnostics route | |

Example (in `SettingsViewModel`, inject the services you have):

```kotlin
val env = SettingsEnvironment(
    store, secrets,
    facts = RealSettingsFacts(indexing, trash, folders, scope),
    wardrobe = GenerationServiceWardrobe(generation, references, viewModelScope,
        onDeviceEligible = deviceTier.canGenerateLocally, onPickReference = onPick, onOpenUrl = onUrl),
    ai = RealAiEnvironment(control, people, models),
    library = AppLibraryEnvironment(activityLauncher, navigator),
    privacy = RealPrivacyEnvironment(...), about = RealAboutEnvironment(),
)
```

## 3. Contracts the real implementations must honour

- **Provider config** lives in `GenerationService` (name, address, model, enabled, cap, order). The four extra switches `provider.<id>.cleartext_ok|trust_ca|edits|several` are plain settings the service reads from `SettingsStore` (`ProviderKeys.of(id, SettingKeys.ProviderEdits)`). Settings writes them before the first test.
- **Keys:** UI calls `GenerationService.setApiKey(id, chars)`; masked hints come from `SecretStore.hint(SecretIds.providerApiKey(id))`. Collector headers use `SecretIds.CollectorHeaders` (the telemetry exporter reads them).
- **Stored list entries** (`library.connected_folders`, `library.excluded_list`) are `"<label>\u001E<id>"` (`entryOf`/`entryLabel` in `ui/ListRows.kt`). The catalog observes both keys; Settings only removes entries (Undo restores the old list).
- **Consent defaults:** `ai.understand_enabled` and `ai.faces` default to `false`; onboarding consent writes `true`.
- `gen.monthly_cap`, `gen.ask_above` are cents (`Int?`, null = no limit).
- Debug diagnostics (`labs.debug_level`) must revert to Full after 30 minutes or restart; the telemetry module owns that timer.

## 4. Build

`:feature:settings` already depends on `:core:preferences` (api). `:app` must depend on `:core:preferences` directly (it contributes `DataStoreSettingsStore` and `KeystoreSecretStore`). Exclude `luma_secrets` and `luma_secrets_keyset_prefs` from backup rules.

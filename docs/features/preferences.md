# :core:preferences

## 1. What it does
Typed, observable user settings (DataStore, one string token per key) plus encrypted secret storage (Tink AEAD + Android Keystore) and the generated settings registry that drives the Settings UI, search and deep links. Spec: [docs/design/settings.md](../design/settings.md), decisions D21 to D25 in [docs/decisions.md](../decisions.md).

## 2. Entry points
Files in `core/preferences/src/main/kotlin/app/luma/core/preferences/`.
| API | Use |
|---|---|
| `SettingsStore.observe(key): StateFlow<T>` | One narrow flow per key; read it in the smallest composable. |
| `SettingsStore.read(key): T` (suspend) | Authoritative current source snapshot, for consent/policy decisions after writes; does not wait for UI caches. |
| `set / reset / resetAll(keys = countedKeys)` | Writes; `set` of the default stores nothing. |
| `isChanged(key)`, `changed: StateFlow<Set<id>>` | "Changed from default" dot, count, Reset all. |
| `SettingKeys.*` | Every stored key, typed (`SettingKey<Boolean/String/Int/Int?/ImmutableList<String>>`). |
| `ProviderKeys.of(providerId, SettingKeys.ProviderEnabled)` | Per-provider keys `provider.<id>.<field>`. |
| `SettingsRegistry` | `pages`, `descriptors`, `rooms`, `resolve(id)`, `path(pageId)`, `countedKeys`. |
| `SecretStore` / `SecretIds` | `put/get/remove/hint(id)`; UI only ever sees the masked hint. |
| `InternalKeys` | Non-registry state (Labs unlocked, spend offer shown). |
| `InMemorySettingsSource`, `InMemorySecretStore`, `SourceSettingsStore` | Fakes and tests. |

## 3. How it works
```
registry.js --generate-registry.mjs--> SettingKeys.kt + SettingsRegistryData.kt (committed)
SettingsStore(observe) <- SourceSettingsStore <- SettingsSource <- DataStoreSettingsSource (luma_settings)
SecretStore <- DataStoreSecretStore(ciphertext b64 + plaintext hint) <- TinkSecretCipher (AES-256-GCM, keyset in Keystore)
```
- Values are stored as string tokens; absent means default. `SettingKey.decode` falls back to the default on any bad token.
- One shared snapshot `StateFlow<Map>`; each `observe(key)` is `map { decode }.distinctUntilChanged().stateIn`, cached per id.
- `read(key)` decodes the source's first current snapshot, waiting for initial load naturally and preserving cancellation/default decoding. `set` acknowledges persistence; existing per-key UI caches can update later. Multiple reads are not an atomic transaction; callers that suspend external work must recheck consent/policy before acknowledging it.
- `SettingDescriptor` describes a row (label, type, options, synonyms, page, anchor, `countsAsChanged`); `key` links to the typed key.
- Secrets are encrypted with the secret id as associated data, so a ciphertext copied under another id fails to decrypt.

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| One string token per key | Single representation, option tokens compare directly, file stays small | Proto DataStore (schema churn per setting), one typed key per type |
| Default stored as absent | "Changed" is exact, Reset is a delete | Storing every value |
| Registry generated from `design/explorations/settings/registry.js` | One source for spec, prototype, UI, search | Hand-written Kotlin copy that drifts |
| `ai.precision` removed (generator `REMOVED`) | Embedding recall gate passed; nobody can choose it well | Keeping it under Fine-tuning |
| `ai.understand_enabled`, `ai.faces` default false (generator `DEFAULT_OVERRIDES`) | No AI work before consent in onboarding | Default on, then switch off |
| Money in cents, `Int?` null = no limit | Exact, no float | Double |
| Personal data (`countsAsChanged = false`: folders, providers, faces consent, reference) | Reset never deletes data | Counting everything |

## 5. Performance contracts
- Never collect `changed` or the raw snapshot in a screen; collect `observe(key)` or `isChanged(key)` in the leaf that shows it.
- A write wakes only collectors of the changed keys (one map lookup per observed key).
- DataStore I/O runs on the injected IO dispatcher; `decrypt` runs on IO and only right before a network call. Nothing here blocks Main.
- Registry lookups are precomputed maps; do not build lists per call.

## 6. How to extend
- **Add a setting:** edit `registry.js` (key, label, type, default, page/section, synonyms), run `node core/preferences/generator/generate-registry.mjs`, commit both generated files. It then appears in its page, search, "changed" and deep links with no UI code (custom UI: `:feature:settings` README).
- **Change a default:** `DEFAULT_OVERRIDES` in the generator if the design registry must stay as is; never edit generated files by hand.
- **Remove a setting:** add to `REMOVED` in the generator and update `SettingsRegistryTest` counts.
- **Per-provider value:** add a `provider.*` template in the registry; read it with `ProviderKeys.of`.
- **New secret:** add an id helper to `SecretIds`; store through `SecretStore`.

## 7. Wiring
- `DataStoreSettingsStore` and `KeystoreSecretStore` are `@ContributesBinding(AppScope)`; `:app` must depend on `:core:preferences` directly.
- Exclude `luma_secrets` and `luma_secrets_keyset_prefs` from backup rules.
- Settings UI wiring: [settings.md](settings.md).

## 8. Gotchas & TODOs
- Generated files carry a header; the generator output must match `SettingsRegistryTest` (140 descriptors, 88 keys).
- `SettingKey.isValid` rejects values outside the option set (battery floor is 20..90 in steps of 10).
- Registry subtitles are prototype mock text for some rows; the feature overrides them with live values (`SettingsCopy.liveIds`).
- TODO: migration path when a token set changes (decode falls back to default today).

## 9. Tests
Run: `./gradlew :core:preferences:testDebugUnitTest`; files in `core/preferences/src/test`.
- `AuthoritativeSettingsReadTest`: persisted writes are readable before a pre-existing UI flow delivers them.
- `SettingsRegistryTest`: unique ids, inventory counts, defaults valid, every id resolves to a page, personal data not counted, constraints.
- `DataStoreSettingsStoreTest` (Robolectric): round trip across instances, changed/reset, narrow per-key flows, invalid values rejected.
- `SecretStoreTest`: encrypt/decrypt via a fake cipher, hint masking, removal, `resetProvider`.

DataStoreSettingsStore explicitly contributes SettingsStore to the app graph; its SourceSettingsStore superclass is a reusable implementation, not the injection contract.

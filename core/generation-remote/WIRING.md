# :core:generation-remote wiring

The single network module (docs/architecture/generation-providers.md DG1, section 3.3). It implements
`app.luma.core.data.generation.RemoteGenerationGateway`; all policy (chain, spend, cache, retries,
offline queue) lives in `:core:data` under `app.luma.core.data.generation`. Features never depend on
this module: they use `GenerationService` (`app.luma.core.data.api`) plus `GenerationQueue` and
`GenerationProbes` (`app.luma.core.data.generation`).

Dependency direction: `:core:generation-remote -> :core:data`. `:core:data` has no HTTP dependency.

## 1. Gradle

`settings.gradle.kts`, in the `include(...)` list:

```kotlin
":core:generation-remote",
```

`app/build.gradle.kts` (Metro graph lives in `:app`; every module contributing bindings must be a
direct dependency):

```kotlin
implementation(projects.core.generationRemote)
implementation(projects.core.preferences) // SettingsStore, SecretStore bindings (if not already there)
```

Catalog entries added: `okhttp` (5.3.0, verify it resolves), `okhttp-mockwebserver` (tests, legacy
`okhttp3.mockwebserver` API). `:core:data` gained `core.preferences`, `datastore-preferences`,
`work-runtime`, `kotlinx-serialization-json` and the `kotlin.serialization` plugin.

Only this module may depend on `libs.okhttp`. TODO: enforce with a lint/ArchUnit-style check that
bans `okhttp3.*` / `java.net.URL(Connection)` imports elsewhere (section 3.3).

## 2. Manifest

Merged automatically from `src/main/AndroidManifest.xml`:

- `android.permission.INTERNET` (declared only here)
- `android.permission.ACCESS_NETWORK_STATE`

Add to `app/src/main/AndroidManifest.xml`, on `<application>`:

```xml
android:networkSecurityConfig="@xml/luma_network_security_config"
```

The resource ships in this module (`src/main/res/xml/luma_network_security_config.xml`): cleartext is
permitted at the platform level because static rules can't list user-entered LAN addresses;
`CleartextPolicyInterceptor` + `PolicyDns` are the sole gate (http only to localhost, and to LAN after
the one-time per-provider confirmation `provider.<id>.cleartext_ok`). System CAs only.

Backup exclusions (`dataExtractionRules` / `fullBackupContent`): exclude
`datastore/luma_secrets.preferences_pb`, `shared_prefs/luma_secrets_keyset_prefs.xml` (keys) and
`datastore/luma_generation.preferences_pb` (providers, disclosures, spend, queue). The
`files/generated/` render cache may be excluded too (re-creatable, can be large).

Optional, app-level: `android.permission.POST_NOTIFICATIONS` for the quiet queue/ready notifications
(they are skipped silently without it).

## 3. DI (Metro, AppScope)

Contributed here: `DefaultRemoteGenerationGateway` (RemoteGenerationGateway), `BitmapImageSanitizer`
(ImageSanitizer), `RemoteHttp` (scoped OkHttp setup).

Contributed in `:core:data`: `DefaultGenerationService` (GenerationService),
`WorkManagerGenerationQueue` (GenerationQueue), `DefaultGenerationProbes` (GenerationProbes),
`DataStoreGenerationStateStore`, `FileCutoutBytesSource`, `AndroidNetworkStatus`,
`AndroidGenerationQueueNotifier`.

Required from elsewhere: a binding for `app.luma.core.data.api.ReferencePhotoStore` (the reference
pixels are read only through `openForGeneration`), `SettingsStore`, `SecretStore`, `LumaDatabase`,
`LibrarySync`, `Context`.

## 4. WorkManager (offline queue, DG6)

The queue worker needs injected dependencies, so `:app` supplies the factory and disables the
default initializer:

```kotlin
// App graph
val generationWorkerFactory: GenerationWorkerFactory

// Application
class LumaApplication : Application(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder()
            .setWorkerFactory(graph.generationWorkerFactory) // or add to a DelegatingWorkerFactory
            .build()
}
```

```xml
<provider
    android:name="androidx.startup.InitializationProvider"
    android:authorities="${applicationId}.androidx-startup"
    tools:node="merge">
    <meta-data android:name="androidx.work.WorkManagerInitializer" tools:node="remove" />
</provider>
```

Unique work name `luma.gen.queue`; constraint `UNMETERED` (Wi-Fi only, default) or `CONNECTED`
(`gen.queue_network = any`). After the user changes that setting, call `GenerationQueue.reschedule()`.

## 5. Intents from notifications

`AndroidGenerationQueueNotifier` launches the app's launcher activity with:

- action `app.luma.action.GEN_QUEUE_NETWORK_SETTING` -> route to Settings > Wardrobe > Image
  generation > Send queued previews (the settings shortcut of section 4.2);
- action `app.luma.action.OPEN_RENDER` + extra `app.luma.extra.RENDER_KEY` -> screen 20.

`MainActivity` should map both onto the Navigation 3 back stack (`onNewIntent` too).

## 6. Tests

JVM unit tests (written, not yet run): `AdaptersTest`, `NetworkPolicyTest`, `MetadataStripperTest`
here (MockWebServer on localhost), and `GenerationPolicyRulesTest` in `:core:data`.
`./gradlew :core:generation-remote:testDebugUnitTest :core:data:testDebugUnitTest`.

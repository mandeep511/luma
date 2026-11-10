# feature/onboarding wiring

How `:app`, `feature/all`, `feature/search` and `feature/settings` plug into first run. Spec:
`docs/design/first-run.md`. Features never depend on each other, so everything below is an interface
or a callback owned here and implemented or called by `:app`.

## 1. Shape

First run is **an overlay on All, not a navigation destination** (the grid must be real underneath
the wall, and the permission result, the first page query and the hang share one window).
`OnboardingRoute` stays only for deep links and is not used by the flow. The privacy page
(`privacy.PrivacyScreen(onBack)`) is a normal child route opened from `onPrivacy`.

Draw order in `:app`'s root `Box`, bottom to top:

1. All (+ the dock), reading `hang` for ghosts and dock arrival
2. `OnboardingOverlay` (wall and panels; fades itself out when done)
3. `AiAwakeningLayer` (callout, consent sheets, ready/done pills; idle = no draw, no touches)

`Modifier.finishHangOnTouch(hang)` goes on the **root Box that holds All and the overlay**
(Initial pass, never consumes). It cannot go on the overlay itself: a pointer-input node on a front
sibling would stop touches reaching the grid.

## 2. Objects `:app` creates once (process scope)

```kotlin
val scope: CoroutineScope                     // app scope, Default
val store = AndroidOnboardingStore(context, scope)          // prefs + noBackupFilesDir marker
val controller = OnboardingController(store, BuildConfig.VERSION_CODE.toLong())
val hang = FrameHangController()              // shared with All and the dock
val env: IndexEnvironmentSource               // see 5; Fake until :core:data publishes it
val progress = IndexingProgressSource(indexingStatusSource, env, scope)
val sink = PreferencesAiConsentSink(settingsStore, indexingControl, peopleRepository)
val ai = AiAwakeningController(store, sink, scope) { env.environment.value }
```

No DI annotations are used in this module: a Metro `@Inject` model would require bindings for
`OnboardingStore` and `IndexEnvironmentSource` that don't exist yet, and would fail graph
validation. Contribute the bindings in `:app` when wanted.

Read the grant off the main thread (`checkSelfPermission` is cheap, but derive the level with
`accessLevelFrom` from `access/MediaAccessRequest.kt`) and pass it as `access: MediaAccessLevel?`
(null until known). Re-read it in `onResume` and call `controller.onAccessObserved(level)`.

## 3. The instant grid hand-off (first-run.md 6)

### `OnboardingOverlay(controller, hang, access, firstGrid, onPrivacy, onAccessGranted, onFirstRunFinished)`

- `onAccessGranted(outcome)` fires **synchronously in the permission callback** (Full or Partial),
  before the step changes. feature/all's callback must start the first-page MediaStore query on an
  IO dispatcher right there (6.2 item 1), and the access-level state it exposes flips to Full or
  Partial. It must not block.
- `onFirstRunFinished(variant, outcome)` fires once on `Done` (also on returning launches, with
  `outcome == null`). In it: if `variant == ReinstallRestored` call `ai.resumeRestoredConsents()`;
  if `variant == FirstRun` call `ai.firstRunEndedUnasked()` (keeps `ai.understand_enabled` off
  until consent; see section 7).
- Until `controller.step` leaves `Loading`, All should not reveal its first tiles (it is under the
  overlay's canvas anyway). `hang.isGhost(i)` is true for positions 0..7 in the waiting phase, so
  returning users get un-ghosted by `hang.finish()` as soon as the step is `Done`, one frame after
  prefs load.

### `FirstGridHost` (interface in `hang/FirstGridHandoff.kt`), implemented by feature/all

feature/all exposes an implementation through `:app` (a small adapter class `:app` builds from All's
state holder). It is read once, on the frame the hang starts:

| Member | Contract |
|---|---|
| `tileRectInRoot(position)` | Bounds of tile `position` (0..7, reading order) in **root** coordinates, computed arithmetically from grid geometry (inset, gutter, column width, header heights), not from `onGloballyPositioned`. Null if not laid out |
| `thumbnail(position)` | The tile's thumbnail from the memory LRU, or null. Never decodes |
| `readyThumbnails: StateFlow<Int>` | How many of the first 8 thumbnails are in the LRU. The hang starts when 8 are ready or at 300 ms (`hangDecision`), else skips and the wall just fades |

### What feature/all must do with `hang` (a `FrameHangController`)

- **Tile draw node, positions 0..7 only:** draw at alpha 0 while `hang.isGhost(position)`. Read it
  inside the draw/`graphicsLayer` lambda, never in composition; positions 8+ return false without
  reading state. The ghost flips on the same frame the overlay stops drawing that photo.
- **Reveal ("develop"):** `LumaMediaTile` draw node gets `revealStartNanos` (0 = normal), per
  first-run.md 6.4. Tiles reveal in reading order, each only after its predecessor started or 120 ms
  passed. Not part of this module.
- **Dock:** `LumaRootDock(modifier = Modifier.firstRunDockArrival(hang), ...)`. It reads
  `hang.dockArrival()` in `graphicsLayer` (alpha plus a 12dp rise; fade only under reduced motion).
- **Touch:** the ninth tile onward is touchable from 0 ms. The overlay doesn't consume touches during
  the hand-off.
- **Catalogue catches up behind** (6.2 item 7) and "no AI runs before consent" (item 8) are All's
  and the runtime's job. Nothing in this module loads a model or hashes.

## 4. All: access panels and the limited-access card

```kotlin
val recovery = rememberAccessRecovery(controller) { cardOutcome, level -> /* refresh grant, sync */ }
```

`recovery` owns one system launcher for every re-ask. In `onResult`, re-read the grant, update All's
access state and kick the incremental sync; on `CardOutcome.Full` the library fills in place at the
same scroll position.

**Panels** (above the grid, below the header, replacing the empty state):

```kotlin
val kind = accessPanelFor(access, prefs.lastOutcome, prefs.everGranted, partialSelectionCount)
if (kind != null) AccessPanelHost(kind, recovery)
```

`accessPanelFor` has the precedence from empty-edge-states 6 (revoked first). Prefs values come from
`controller` (`store.prefs`); expose them to All via `:app`. The Blocked panel and a stale Blocked
outcome go straight to Android settings (`recovery.chooseAccess()` handles it).

**Limited access card** (Android 14+ only): one full-span grid item after the last tile, key
`"limited-access-card"`, own `contentType`, so it composes only when scrolled to:

```kotlin
LimitedAccessFooterHost(controller, recovery, access, selectedCount, hasPhotos, hasVideos)
```

It composes nothing for full access, Android 13 and earlier, 0 items chosen (the partial-none panel
owns that), `first_sync` or any higher-precedence state: pass `blockedByOtherState` by not placing
the item at all in those states. Reappearance rules (30-day snooze, plain after 3 dismissals,
Keep current selection counts as a dismissal) are in `LimitedAccessPolicy` and unit tested. "Allow
all photos" returning with nothing changed in under 250 ms opens Android settings (`NoDialog`).

## 5. Search circle, ring, invitation

```kotlin
val ring = rememberAiRingState(progress)                        // 4 Hz, quantized to 0.5%
LumaRootDock(
    ..., onSearch = onSearch,
    searchModifier = Modifier.aiSearchRing(ring, onSearch),     // 2dp ring + semantics, draw only
)
```

The ring draws 4dp outside the 52dp circle (do not clip the dock). `ring` is read only in draw and
semantics; the dock never recomposes for progress. The ring never completes before the first full
index (D22) and shows the charger wait whenever the first pass is off power.

```kotlin
AiAwakeningLayer(
    controller = ai, progress = progress, environment = env, store = store,
    signals = { InviteSignals(...) },        // see below
    inviteEnabled = access != None && controller.step is Done && noPanelShown,
    onOpenSearch = ..., onPrivacy = ..., onFreeUpSpace = { /* ACTION_MANAGE_STORAGE */ },
    calloutBottom = dockTop + 24.dp, pillBottom = ..., peopleCount = { peopleCountNow },
)
```

`signals` is read only inside the invitation's polling loop (every 200 ms until a decision), never in
composition. feature/all keeps these as plain fields written from its event paths and exposes them
through `:app`: `viewportCompletedAtMs` (when the first viewport's thumbnails were all in, uptime
ms), `lastTouchAtMs` (any pointer down/up, Initial pass), `scrolling`, `visiblePhotos`. All times use
`SystemClock.uptimeMillis()`.

Other entry points call the controller directly:

- Search's coverage line, "Turn on describe to find": `ai.openSearchSheet()`
- Snackbars: `AiAwakeningLayer` collects acknowledged `ai.messages` once in `AiConsentFeedback` using the existing Luma host; hosts outside the layer must collect their own controller messages.
- The status sheet and Settings, Photo understanding use `AiStatusLine(phase, { progress.value })`;
  each number is a `LiveCount` leaf in a fixed-width slot.

### `IndexEnvironmentSource` (new seam, `ai/IndexingStatusAdapter.kt`)

`IndexingStatus` doesn't carry what the consent sheets and the ring need: `consented`, `charging`,
`online`, `unmetered`, `freeMb`, `packMb`, `downloadedMb`, `firstIndexComplete`, `upgrading`. The ML
runtime already tracks all of them to schedule work, so `:core:data` should publish
`IndexEnvironmentSource` next to `IndexingStatusSource` (same rules: coarse, at most ~4 Hz,
`distinctUntilChanged`). Until then `:app` uses `FakeIndexEnvironmentSource`. `progressOf` (pure,
tested) maps status plus environment to the UI's `IndexProgress`.

## 6. Welcome, access, returning, upgrade, reinstall

All driven by `OnboardingController.start(access)` once prefs and the grant are known:

| Variant | Step | Notes |
|---|---|---|
| FirstRun | Welcome, then Access, system dialog, Handoff, Done | |
| Returning, Upgrade | Done immediately | no what's-new, nothing asked |
| Revoked (done before, was granted, now None) | Done immediately | All shows the revoked panel |
| ReinstallRestored (prefs restored, install marker missing) | WelcomeBack | Show my photos, or Start fresh (clears consents) |

The install marker is a file in `noBackupFilesDir` written by `AndroidOnboardingStore`; the
preferences file rides Auto Backup. Make sure the backup rules include `luma_onboarding.xml` shared
prefs and exclude nothing else of ours (check `data_extraction_rules.xml`).

Permissions requested (`mediaPermissionsFor`): API 34+ `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`,
`READ_MEDIA_VISUAL_USER_SELECTED`, `ACCESS_MEDIA_LOCATION`; API 33 images, video, location; below,
`READ_EXTERNAL_STORAGE` and location. They must be declared in the app manifest (`:app`). Never
`MANAGE_EXTERNAL_STORAGE`, never notifications at launch.

## 7. Consent, settings and one open conflict

`PreferencesAiConsentSink` writes `ai.understand_enabled`, `ai.model_downloads` (`wifi` or `any`),
`ai.faces`, calls `PeopleRepository.setConsent` and `IndexingControl.resume()`. Nothing runs before
consent (D21).

**Conflict to resolve:** `SettingKeys.AiUnderstandEnabled` defaults to **true** in
`core/preferences`, but first-run says no model loads, no hashing and no download until the person
says yes. `keepOffUntilAsked()` writes false once at the end of first run when no consent was given,
but a returning/upgrade launch of an install that predates this module is unaffected. Cleanest fix:
make the runtime also require `consented` (it does in `IndexEnvironment`), or change the registry
default to false. Decide in the settings/ML integration.

The battery slider inside "How it works" is display-only here (shows the current threshold, 50 by
default); Settings, Photo understanding owns the writable control (`ai.battery_floor`). Pass the
live value as `batteryThresholdPercent`.

## 8. Not done here (TODO)

- Telemetry (first-run.md 17): events are enums and numbers only; hook `onAccessGranted`,
  `onFirstRunFinished`, `FrameHangController.outcome`, consent answers and `CardOutcome` once
  `:core:telemetry` has a stable call site. Record calls must not allocate on hot paths.
- The "morning note" sheet (9.5) when the first index finished while the app was closed. Today
  `AiAwakeningLayer` delivers the Done pill once on the next open instead.
- Finish now and its notification pre-prompt (9.6): `:app` and settings own it
  (`IndexingControl.finishNow`).
- Real `IndexEnvironmentSource` (section 5).
- SD cards and other sources footer (5.5): empty-edge-states owns it.
- Verify on a Pixel 9 benchmark build: first All frame after dismiss, hang start rule, `shouldShowRequestPermissionRationale`
  based Denied vs Blocked classification (Android auto-blocks after the second denial), whether the
  Android 14 re-request dialog is suppressed (`NO_DIALOG_THRESHOLD_MS`), recomposition counts
  (overlay at most a handful per run; ring, status line numbers and pills 0 per second except
  `LiveCount` leaves).

## 9. Tests (written, not run)

Unit: `OnboardingFlowTest`, `OnboardingControllerTest`, `LimitedAccessPolicyTest`, `HangDecisionTest`,
`FrameHangControllerTest`, `AiRingStateTest`, `InvitePolicyTest`, `IndexingStatusAdapterTest`,
`AiAwakeningControllerTest`, `ReadyMomentsTest`, `AndroidOnboardingStoreTest`.
Compose/Roborazzi: `OnboardingOverlayTest` (hand-off end to end), `WelcomeSnapshotTest`,
`FrameHangScreenshotTest`, `LimitedAccessCardScreenshotTest`, `PrivacyScreenshotTest`,
`AiSnapshotTest`, `AiStatusLineRecompositionTest`, `DockRingSnapshotTest` (new goldens in
`src/test/snapshots/ai/dock_ring_*`, record with `:feature:onboarding:recordRoborazziDebug`).

### Application-owned Search setup

The production `FirstRunOverlay` passes `LumaApplication.aiConsentSink` and `onboardingScope` to the controller; its environment sampling remains composition-owned. `LumaApplication.searchSetup.start()` runs after the main-process graph is initialized. Use `setSearchConsent` for a deliberate choice and `reconcile()` to retry/recover existing Settings consent/policy. Never enqueue after `indexing.resume()` or in a screen lifetime. Consent feedback acknowledges durable queue acceptance, not actual worker RUNNING or semantic readiness. Settings' real progress adapter is a separate integration.

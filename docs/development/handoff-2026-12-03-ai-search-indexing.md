# Handoff — AI search and background indexing reliability

**Date:** 3 December 2026
**Owner report:** “shirt” returns 0 results while “bench” works; several planned search
features are unreliable; photo indexing stops when Gallery is paused instead of continuing in
the background; GPU indexing feels slow.
**Current state after resumed validation:** implemented, host checks green, and installed/tested on
the Pixel 9. The shared working tree remains uncommitted; unrelated changes were preserved.
The earlier validation narrative below is historical and superseded by this section.

## Resumed validation and delivery

- `:core:data:testDebugUnitTest`: **519 tests, 0 failures**.
- `:feature:search:testDebugUnitTest`: **107 tests, 0 failures**.
- `:core:ml:testDebugUnitTest`: **259 tests, 0 failures**.
- `:core:ml-scheduler:test`: **179 tests, 0 failures**.
- Total affected-suite coverage: **1,064 tests, 0 failures**. Some unchanged ML/scheduler tasks
  reused Gradle's successful up-to-date results; counts are from their XML reports.
- `:app:lintDebug`: **0 errors**, 180 warnings and 8 hints; no baseline was expanded.
- `:app:assembleDebug`: successful. APK copied to
  `dist/gallery-ai-reliability-2026-12-03-debug.apk` (214,515,584 bytes).
- APK SHA-256: `ffebe0aa03843fe9825931a2e686349b7c963d0143b1a5f14a4fd661e51f7e25`.
  Package `app.luma.gallery.debug`, version `0.1.0` / code 1, min SDK 29, target SDK 37;
  packaged ABIs arm64-v8a, armeabi-v7a, x86, x86_64. Debug packaging is not broad device qualification.
- Installed with `adb install -r -t`; no app data was cleared. Base source HEAD was
  `1dd4b4b693a959654a112a7176452f7612c7777c`, plus the shared uncommitted candidate.

The five data-suite failures left by the prior run are resolved. Three cold-image fixtures seeded
the same unique source twice; they now seed the required photo count once. The hanging-encoder
test explicitly reports Ready, keeping its deadline assertion separate from cold preparation.
The People incremental-publication fixture now explicitly forces the clean regroup it intended
instead of fabricating a count delta that selected attachment-only refresh; assertions are intact.

Final review also fixed a real migration race: query vectors are keyed by space and normalized
text, detached text preparation shares only within its expected space, and suspended text/image
encodes plus attribute queries validate that space before ranking/returning results. The three
deterministic `SemanticSpaceRaceTest` regressions passed.

The first resumed full run had a Windows SQLite error 14 in a migration fixture because the
workspace temp prefix made its path too long. Using the normal shorter LocalApplicationData
test root fixed it; the complete data suite was rerun successfully. Normal sandbox execution
also lacked Robolectric dependency network/report access, so the final checks ran with host
access. Commands and outcomes are retained locally in
`../artifacts/ai-complete-validation.log` and `../artifacts/ai-final-data-lint.log`.
The scoped formatting/reproduction helper is `.runtime/verify-ai-complete.ps1`; it selects only
the owned Kotlin files and uses JDK 21, two Gradle workers and in-process Kotlin compilation.

### Installed Pixel 9 checks

- Cold startup produced a bounded Preparing result; once ready, a warm `shirt` probe returned
  **145** semantic matches in **148 ms**. The actual Search screen then delivered Final with
  **145 shown**, no unavailable reason (11:14:48 device time).
- Actual `bench` search kept **73** lexical results through a RuntimeBusy semantic deadline,
  automatically retried once, then delivered Final with **200 shown**, unavailable=null
  (11:15:15). This verifies recovery through the production UI/controller/repository path.
- Home started the real `IndexingForegroundService` with an ongoing, silent dataSync notification.
  Searchable photos increased **18,179 -> 18,244** while the app was hidden (by 11:18:14).
- Keep-going off published Paused and removed the keeper; returning to Settings and restoring it
  to true, then leaving, restored Running, the foreground keeper and continuing image invokes.
  Understanding and keep-going were left on; native explicit bulk pause was false throughout.
- A short active GPU window recorded **40 images / 34,925 ms (~68/min), batch=16**. Image invoke
  p50/p95 was **917/948 ms**, actual decode **225/242 ms**, decode/admission wait **17/18 ms**,
  append **3/3 ms**. This debug sample confirms batching and the new stage timers, not a controlled
  speedup or sustained thermal-performance claim. Model/precision/vector dimensions were unchanged.

Private local evidence: `../artifacts/ai-installed-device.log`,
`ai-installed-search-doctor.log`, and `ai-installed-services.txt`. Do not commit private device
catalogs, query logs or photos. A controlled 30-minute drain, complete-library indexing, broad
labelled relevance calibration and multi-device performance remain separate qualification work.

---

## 1. What was measured on the owner’s phone

Device: Pixel 9 (`51031VDAQ0008S`, debug build `app.luma.gallery.debug`). The phone was
disconnected at the end of the probe; all commands below were read-only except enabling the
app’s own **Photo understanding** setting through the app’s debug intent.

### 1.1 “shirt” returning 0 was a consent state, not a retrieval failure

The saved app settings had **Photo understanding off** even though 18,061 photos already had
vectors. With consent off, the semantic phase reports `SearchUnavailable.IndexNotStarted` and
returns no visual hits. “Bench” still worked because it also matches exact/object labels, which
do not need the semantic path; “shirt” had no lexical/object fallback in that library.

Enabling understanding made the same query return **145 semantic hits**:

```
12-03 04:43:10.478  debug receive app.luma.debug.SET_AI
12-03 04:43:10.512  debug ai settings applied
12-03 04:43:21.583  LumaSearch: semantic hits=145 unavailable=null ms=401
12-03 04:43:21.687  debug status phase=Running searchable=18061/22035
```

The historical `search-doctor.log` shows the same intermittent shape repeatedly: “shirt” at
`encoder=Missing`, `unavailable=IndexNotStarted`, `hits=0`; later the same query at
`encoder=Ready`, `semantic hits=145`. So the failure is a readiness/consent state, not a bad
query or a missing index.

### 1.2 Background indexing did continue while Gallery was away

After leaving Gallery with the silent persistent notification posted:

```
04:43:21  searchable=18061/22035  phase=Running
04:47:02  searchable=18178/22035  phase=Running
```

**117 additional searchable photos in ~221 s** (~32/min) with faces, objects and OCR also
running. The existing `IndexingForegroundService` (`dataSync`) is what keeps the `:ml` UID
perceptible; the notification is low-importance, silent and non-alerting.

### 1.3 Why GPU indexing is not “super fast”

Measured in the same window:

| Stage | p50 | p95 |
|---|---|---|
| Image embedding invoke | 902 ms | 1,026 ms |
| Vector append | 2 ms | 6 ms |
| Embedding preparation quantum | 179 ms | 929 ms |

The shipped LiteRT-LM batch API iterates requests and calls the single-request computation for
each; it is not a parallel GPU tensor batch. Passing several photos in one `computeEmbedding`
request would merge them into one vector and corrupt per-photo retrieval. The real ceiling here
is ~66 images/min invoke-only, and the observed ~32/min includes decode, face detection/
embedding, object detection, OCR, admission and query preemption.

A separate agent wrote the detailed GPU/batching evidence in
[`ai-reliability-2026-12-03.md`](ai-reliability-2026-12-03.md). **That document is not this
pass’s handoff**; treat it as the GPU-throughput companion note.

---

## 2. Root causes fixed in the tree

### 2.1 Search could get stuck in a transient “not ready” state

`SearchController` now:

- retries the *shown* query once when the encoder becomes ready, and again after the query
  finishes if readiness arrived before the final unavailable result
  (`feature/search/.../state/SearchController.kt`, `retryRecoveredQuery()` and its call at the
  end of `run`);
- re-runs the current query on the **consent edge** (off→on) and on the first committed vectors,
  without resetting results on ordinary index progress (`start()`, the `observeCoverage`
  collector);
- resubscribes the query collector after a failure instead of leaving an endless spinner
  (`collectQueries`);
- clears a stale `Preparing` reason once `encoderReady` is true (`unavailableNow`).

New regressions in `SearchControllerTest`:

- `changingUnderstandingConsentRefreshesTheCurrentQueryWithoutTyping`
- `reconnectingEncoderRetriesAnUnavailableQueryOnce`
- `firstCommittedVectorsRefreshAQueryThatHadNoIndex`
- `readinessArrivingBeforeAnUnavailableFinalStillRefreshesTheQuery`

### 2.2 Cold image and text queries could cancel the model load

`SearchEngine` now owns the first cold encode on the application scope instead of tying it to
the query subscription:

- text preparation waits for a **non-ready** encoder (Missing included), so service startup is
  not cancelled by supersession;
- image preparation is detached, keyed by source revision + region + vector space, shared across
  sources, consumed on delivery, and re-checks the revision before returning;
- a failed lexical phase is reported as `RuntimeError`, not silently treated as “no matches”
  (`CatalogSearchRepository`).

### 2.3 Search filters and label matching

- Collection-name matches now apply the same scope/visibility SQL **before** the bounded member
  limit (`SearchEngine.collectionMembers`), so a Favorites/person/date/folder filter cannot admit
  unrelated members or crowd out a valid match.
- Document-label fallback requires a whole query token (`uniform` no longer implies `form`).
- Object labels normalize ordinary plurals and sibilant `-es` forms (`benches`, `buses`) without
  turning `hot dogs` into `dog`.

### 2.4 The empty/not-ready state now tells the truth

When visual consent is off, Search says **“Turn on photo understanding”** and offers **Open
Settings** instead of the generic “index not started / no results” copy. The same consent edge
adds the Settings action to the Coverage sheet. Timeouts/runtime failures offer **Try again**.

Files: `SearchStates.kt`, `SearchStatus.kt`, `SearchSheets.kt`, `SearchContent.kt`,
`feature/search/src/main/res/values/strings.xml`, plus `SearchEmptyStateTest`.

### 2.5 Background indexing policy is actually wired

“Keep going after you leave Gallery” (`ai.keep_going_away`, default on) was a setting with no
runtime effect. It is now carried end-to-end:

- `IndexPolicy.backgroundEnabled` (wire version **12 → 13**);
- persisted in the `:ml` process (`SharedPrefsRuntimePrefs`);
- read from settings by `CoreMlGateway`;
- `Governor.backgroundPaused` blocks C3+ hidden work and load admission;
- `IndexScheduler.schedule` cancels hidden chains when the switch is off and the app is not
  visible; returning to Gallery re-arms permitted work without clearing an explicit Pause;
- `MainActivity.onPause` starts `IndexingForegroundService` only when understanding **and**
  keep-going are on, using `shouldStart(progress)` so leaving during an interaction gate still
  reserves the legal foreground start;
- `IndexWatchdog` constraints now follow the policy (charging-only vs battery-permitted) and it
  checks each required drain chain separately, so a charging request parked on its constraint
  cannot hide a missing battery chain.

New tests: `IndexWatchdogTest` (parked charging work, battery-permitted recovery, keep-going off
cancels/re-arms) and `IndexingForegroundServiceTest` (interaction-gate start).

### 2.6 Smaller reliability/performance fixes present in the same area

- `IndexingForegroundService` builds and posts notices on `Dispatchers.Default`, never on the
  main looper.
- `SystemMonitor` reads `/proc/self/smaps_rollup` instead of walking 75k-line `smaps` at 1 Hz
  (`ProcessPieces.kt`, `SmapsRollupTest`).
- `MlRuntime` caches ledger aggregates until the ledger changes instead of recounting twice a
  second (another lane’s change; included in the dirty tree).

---

## 3. Validation status — read this before trusting the pass

**Not green yet.** The only scoped test attempt (`artifacts/ai-search-tests.log`, 04:57) failed
before tests ran:

```
Execution failed for task ':core:data:compileDebugKotlin'
java.io.IOException: Unable to delete directory
  .../built_in_kotlinc/debug/compileDebugKotlin/classes
  - .../EncryptedReferencePhotoStore$...class
  New files were found ... (metro/hints, app/luma/core/data/wardrobe)
```

That is a Windows file-lock/shared-build collision, not a compilation error. At 05:04 two other
lanes were still running Gradle (`:feature:editor:testDebugUnitTest :app:assembleBenchmark` and
`:core:designsystem:testDebugUnitTest :app:assembleDebug`), so a third invocation was not
started (repo policy: one Gradle invocation at a time on this host).

Nothing in this pass has been installed on the phone after these changes. The phone currently
has the earlier build (the one probed above).

### Exact commands to run when the tree is free

The shell's default `JAVA_HOME` on this host can point at **AdoptOpenJDK 13**, which Gradle
rejects before it reads a line of project code ("Gradle requires JVM 17 or later"). Pin the
repo's JDK 21 first:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
java -version   # must say 21
```

Then run one at a time, from `C:\Projects\android-stuff\gallery-app\app`. Note that
`:core:ml-scheduler` is a plain JVM module, so its task is `test` (not `testDebugUnitTest`):

```powershell
.\gradlew.bat :feature:search:testDebugUnitTest --no-daemon --max-workers=2 --console=plain
.\gradlew.bat :core:data:testDebugUnitTest --no-daemon --max-workers=2 --console=plain
.\gradlew.bat :core:ml:testDebugUnitTest --no-daemon --max-workers=2 --console=plain
.\gradlew.bat :core:ml-scheduler:test --no-daemon --max-workers=2 --console=plain
.\gradlew.bat :app:assembleDebug --no-daemon --max-workers=2 --console=plain
```

If `:core:data:compileDebugKotlin` hits the same lock again, stop the other Gradle/Kotlin
daemons and delete only that module’s `build/intermediates/built_in_kotlinc` directory; do not
run a whole-tree clean against the shared dirty baseline.

Expected new regressions:

- `SearchControllerTest` (4 new recovery/consent tests + selection/trash test)
- `SearchEmptyStateTest.disabledUnderstandingExplainsTheCauseAndOpensSettings`
- `IndexWatchdogTest` (3 new)
- `IndexingForegroundServiceTest.leavingDuringAnInteractionStillHostsThePendingDrain`

---

## 4. Device verification matrix (after install)

Use the owner’s phone only when connected. Never `pm clear`, uninstall or delete owner data.

1. **Consent-off truth**
   - Turn Photo understanding off in the app.
   - Search `shirt`.
   - Expect the state panel: “Turn on photo understanding” + **Open Settings**; no results grid,
     no spinner, no “no matches”.
2. **Consent edge refresh**
   - Leave Search open with `shirt` showing the consent panel.
   - Open Settings → enable understanding → return.
   - Expect the same query to re-run automatically and return semantic hits (no retyping).
3. **Cold-start recovery**
   - Force-stop the app, relaunch, immediately search `shirt`.
   - Expect one bounded wait, then either results or an honest retry state; the query must not
     stay in `Preparing` after the encoder reports ready.
4. **Filtered collection match**
   - Apply Favorites (or a folder/date/person filter), then search a collection name.
   - Expect only members that satisfy the filter, and a valid member not to be crowded out by
     unfiltered ones.
5. **Document false positives / plurals**
   - Search `uniform`; expect no Documents results.
   - Search `bench` and `benches`; both should find detections; `hot dog` must not match `dog`.
6. **Background indexing while paused**
   - With keep-going on and understanding on, note `searchable=N/M`.
   - Press Home; confirm the silent persistent notification appears.
   - Wait 5+ minutes; re-check `searchable`; it must increase.
   - Confirm no heads-up/no sound.
7. **Keep-going off**
   - Turn keep-going off; press Home.
   - Hidden bulk work must pause (no FGS keeper, chains cancelled); the app must remain usable.
   - Return to Gallery; permitted work re-arms. An explicit user Pause must remain paused.
8. **Watchdog recovery**
   - With battery-permitted policy, cancel the Battery unique work while the Charging request is
     parked on its constraint; the watchdog must enqueue the missing battery chain.
   - Confirm the watchdog constraints do **not** require charging when battery is permitted.

Evidence to capture: `dumpsys activity services` (FGS presence), the `LumaIndex: debug status`
searchable counts before/after, `dumpsys notification` for the silent channel, and
`LumaSearch:` phase lines for the consent edge.

---

## 5. Files this pass touched

The tree is shared, so this list is by modification time (04:44–04:57) and by subject; it is not
a claim that every line in each file is this pass’s work.

**Search runtime**
`feature/search/.../state/SearchController.kt`, `ui/SearchStates.kt`, `ui/SearchStatus.kt`,
`ui/SearchSheets.kt`, `ui/SearchContent.kt`, `res/values/strings.xml`,
`core/data/.../search/SearchEngine.kt`, `core/data/.../search/CatalogSearchRepository.kt`.

**Background policy / keeper**
`core/ml-scheduler/.../api/Control.kt`, `scheduler/Governor.kt`, `wire/Wire.kt`,
`core/ml/.../work/IndexWork.kt`, `service/IndexingForegroundService.kt`, `service/MlHost.kt`,
`core/data/.../ml/CoreMlGateway.kt`, `core/data/.../ml/MlGateway.kt`,
`app/.../MainActivity.kt`.

**Tests**
`SearchControllerTest`, `SearchEmptyStateTest`, `SearchFailureTest`, `ObjectSearchTest`,
`HybridSearchTest`, `SemanticPreparationTest`, `IndexWatchdogTest`,
`IndexingForegroundServiceTest`, `GovernorTest`, `WireTest`.

**Docs**
`docs/features/search.md`, `docs/features/ml.md`.

**Explicitly not this pass**
`docs/development/ai-reliability-2026-12-03.md` (GPU/batching, written by another lane),
`MlRuntime.kt` count-cache work, viewer/memories/editor/design-system/photo-action changes.

## 6. Why indexing can still look stopped

Before declaring a regression, read the `LumaIndex: debug status` line. The runtime reports a
real `wait` reason; these are legitimate pauses, not a lost worker:

- `Charging` — first full index is charging-only by product rule.
- `Battery` / `Saver` — below the battery floor, or Battery Saver.
- `Thermal` — the governor is protecting the device.
- `InUse` — the user is interacting; it clears when the app is left.
- `Consent` / `Model` — understanding off, or a pack is missing.

If `wait=null` and `searchable` is not moving, that is the real defect to chase (check the
watchdog and the required drain chains). If `searchable` is moving at ~30/min, it is working;
the full 20k+ corpus simply takes hours while faces/objects/OCR share the device.

## 7. Open risks and decisions

- **Wire version bump.** `Wire.VERSION` is now 13 so the app and `:ml` must be installed
  together; an older `:ml` is rejected at bind by design.
- **First full index still waits for a charger.** That is the existing product rule. “Keep
  going” does not override the first-pass charging gate; only **Finish now** does.
- **GPU throughput is unchanged by this pass.** No parallel batching was added. The measured
  ~0.9 s/photo invoke is the model/runtime, not vector writes. A real speedup needs a controlled
  benchmark-build comparison and either a different execution path or reduced competing
  face/OCR/decode work; do not claim one from the debug numbers.
- **Dirty shared baseline.** Many unrelated files are modified (viewer, memories, editor,
  design system, photo actions, ML count caching). Preserve them. Do not commit or format the
  whole tree.
- **The GPU note is another agent’s.** `docs/development/ai-reliability-2026-12-03.md` was
  written by a different lane; this handoff is the search/indexing reliability pass.
- **Attribution is approximate.** If a listed file contains changes you did not expect, check the
  surrounding lane before reverting anything.

---

## 8. One-paragraph pickup

The 0-result “shirt” was consent-off, not a broken query; enabling understanding returned 145
hits and background indexing continued (18,061 → 18,178 in 221 s). The tree now makes that
state honest and recoverable (consent copy + Settings action, one-shot readiness retry, consent
edge refresh), detaches cold text/image model loads from query supersession, fixes collection
filtering / document false positives / plural labels, and wires “Keep going after you leave
Gallery” into policy, the scheduler, the watchdog and the foreground keeper. Finish the job by
running the five scoped Gradle commands above until green, installing, and executing the device
matrix — especially the consent edge and the paused-indexing count.

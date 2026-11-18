# Subject cutout (viewer)

## 1. What it does
A long-press on a still asks the on-device segmenter for the object under the finger. The photo is
uncovered **from the bottom upward** while the finger is down (the reveal is the wait; nothing
spins), the subject's existing contour arrives with it, and a small card anchored to the subject
offers **Copy photo** and **Copy sticker**. Share / Save cutout / Add to collection / Edit stay one
disclosure away under the card's chevron. The original file is never modified.

**The automatic highlight is off by construction (2026-11-16 owner pass).** The hint still exists
behind its default-off Labs flag, but in production it only prepares and seeds the mask; it draws
nothing. An unsolicited outline that shows no actions is a promise withheld, and the absolute rule is:
*a highlight appears only when the long-press it teaches lands on the seeded mask and produces
actions.* The only shipping highlight is therefore the `Ready` contour produced by a real
long-press. The research glow remains testable with `CutoutHintController(glow = true)` and still
passes the same promise preflight before it may draw.

## 2. Entry points
| API | File |
|---|---|
| `MlGateway.segmentSubject(mediaId, point, supersedeKey: String?)`, `segmentAll(mediaId)` | `core/data/.../ml/MlGateway.kt` |
| `SubjectCutoutResult` (`Ok` = alpha + bbox + contour + coverage + score + `calibrated`; `Failure(reason)`), `SubjectCutoutFailure`, `SubjectCutoutSource` | same |
| `CoreMlGateway` implementation | `core/data/.../ml/CoreMlGateway.kt` |
| `CutoutController` (state machine, one-mask cache), `CutoutUi`, `CutoutPhase`, `Cutout` | `feature/viewer/.../cutout/CutoutController.kt` |
| `CutoutHintController` (hint state machine, timing, repeat policy), `CutoutHintUi`, `CutoutHintPhase` | `feature/viewer/.../cutout/CutoutHintController.kt` |
| `CutoutContour`, `CutoutHintGlow`, `CutoutActionBar`, `CutoutCollectionSheet` | `feature/viewer/.../cutout/CutoutOverlay.kt` |
| `CutoutGate` (`GateStats` → `Verdict.Glow` / `Verdict.Silent(reason)`), `HintFacts`, band constants | `core/data/.../cutout/CutoutGate.kt` |
| `CutoutHintStore` (row repository, pre-inference facts), `CutoutHintRepository`, `HintRecord` | `core/data/.../cutout/CutoutHintStore.kt` |
| `CutoutMaskStore` (PNG alpha + JSON sidecar, 64-entry / 24 MB LRU) | `core/data/.../cutout/CutoutMaskStore.kt` |
| `CutoutHintAudit` (NDJSON calibration instrument) | `core/data/.../cutout/CutoutHintAudit.kt` |
| `CutoutRender` (mask × photo → PNG bitmap), `CutoutStaging` | `feature/viewer/.../cutout/CutoutRender.kt` |
| `CutoutActions` (clipboard, share, MediaStore save) | `feature/viewer/.../cutout/CutoutActions.kt` |
| `CutoutGeometry` (mask → bbox/contour, fit/zoom mapping, orientation) | `core/data/.../cutout/CutoutGeometry.kt` |

The gesture lives in `ViewerPage`’s `detectTapGestures(onLongPress)`; the bar and sheet live in
`ViewerContent`; the controller is owned by `ViewerViewModel` (`viewModel.cutouts`) so rotation keeps
the mask and its pending actions.

## 3. How it works
```
long-press (screen px)
  → ViewerZoomState.imagePoint (fit + zoom inverse) → NormPoint
  → CutoutController.request(item, point)
  → MlGateway.cutoutAvailability()                 ← cheap pre-flight, before any queue
        Ready?  → CutoutUi.Working → bottom-up press reveal (no spinner)
        TooWarm / BatteryLow? → CutoutUi.Waiting(calm line, 4.5 s, no job)
  → MlGateway.segmentSubject(id, point, "viewer.cutout:{id}")
        :ml: SegmentPrepare (encoder, one per asset+revision)
             SegmentPoint(one +1 point)  → Mask(1024², score)
        mask copied to ByteArray, bbox/coverage/contour measured off-main
  → CutoutUi.Ready(cutout) → existing contour arrives bottom-up, 1.02 carry lift
  → subject-anchored card: Copy photo / Copy sticker (+ More disclosure)
  → action renders only on demand (mask × decoded preview → transparent PNG)
```
- `segmentAll` uses `MlTask.SubjectMatte` (automatic, no prompt) on the **ormbg (ISNet)** slot:
  176 MB fp32 LiteRT, fixed 1024² NCHW RGB `x/255`, GPU-resident (246/246 nodes), min-max normalized
  output. It replaced BiRefNet_lite, whose ONNX fp16 graph had no GPU path in this build. The point
  path still uses EdgeTAM through the SAM-2 contract. `Wire` needed one addition for the hint's
  residency hint (`Hint.MatteLikely`); the task shapes themselves were already encoded.
- The automatic matte runs at **C1** (`Priority.Visible`); a long-press is C0 and preempts it.
- The mask is rejected as `NoSubject` when coverage is below 0.15 %, above 97 %, the bbox area is
  smaller than 0.08 % of the frame, or (point path) the tapped pixel is background.
- `Cutout` keeps `alpha` (≈1 MB), the normalized bbox, the traced contour and the source revision.
  Only one photo is cached; a new photo clears it, and a cached mask is reused only for the same
  media id **and** revision when the new point lands inside it.
- The contour is `CutoutGeometry.contour`: marching squares over a ≤192 px downsample, one Chaikin
  pass, Douglas–Peucker, ≤360 points. It is a closed normalized polyline, built off-main.

## 4. Visual & gesture rules
- **The press reveal (the one bold moment).** On the long-press, a low warm veil and the subject
  contour are uncovered from the **bottom of the photo upward**, tied to the press. `Animatable` 0 →
  1 over **380 ms** (`LumaEasing.Standard`); release before **0.92** reverses over **180 ms** and
  cancels the pending job; after that the gesture is committed and the card arrives when the mask
  does. The contour is the existing `CutoutGeometry.contour` clipped to the same rising edge, with a
  **260 ms** arrival after the mask lands. Only transform/opacity/draw are animated; no layout.
  **All four numbers are design guesses until measured on a device.**
- **Contour:** drawn *inside* the photo box so fit, zoom, pan, EXIF orientation, dismiss and the
  lift all come from one transform. A 1 px-blurred canvas halo plus a crisp bronze 1.6 px line,
  both scaled by `1/zoom.scale` so the weight stays 4dp/1.6dp on screen. Round joins, no dash,
  no repeating animation. The Ready edge fades in over 120 ms; there is no sweep.
- **No spinner, no caption:** `Working` draws nothing but the reveal. The old bottom status pill is
  gone; an indeterminate ring where the system knows nothing is a lie.
- **Lift:** `Animatable` 1 → 1.02 on `LumaSprings.carry`; translation is compensated so the photo
  scales about its centre. Reduced motion snaps. The photo stays fully opaque.
- **Actions belong to the subject:** the card is placed just below the subject's `bbox`, flips above
  it when the subject is low, and clamps inside the viewport (`CutoutAnchor`, pure and unit-tested).
  It fades and lifts 8 dp into place over 200 ms after the reveal. It never sits on the screen edge
  unless the subject is at the edge.
- **No dim until intent:** the scrim is a transparent tap catcher; only the small card appears.
  Tap/scrim/back/page-scroll dismisses; `BackHandler` owns Back while the overlay is up.
- **A refusal is not modal:** `Waiting` is a single calm line at the bottom that never catches the
  photo's gestures, never blocks paging, and retires itself after **4.5 s**. No red, no icon, no
  spinner.
- **Haptic:** one `Detent` tick when a mask lands.
- **Not triggered** while paging (`pagerState.isScrollInProgress`), while details/pane is open,
  on video, or before the page is `Open`. The long-press detector cancels on touch slop or a second
  finger.
- **Arbitration with text:** a long-press first asks the committed OCR words. On a selectable word
  it becomes [text selection](text-selection.md) (one grammar: long-press takes the thing under the
  finger); anywhere else — including a word below the confidence gate — it is the cutout prompt. A
  long-press that lands on blank photo while a text selection is open dismisses the selection
  instead of starting a cutout. Both overlays share the `Detent` tick.

## 5. Actions
The card's primary pair is exactly **Copy photo** and **Copy sticker**; the chevron discloses the
rest. Every action is real; none is a label over a missing capability.

| Action | Path | Notes |
|---|---|---|
| **Copy photo** | `CutoutActions.photoClip` → `copyPhoto` | the original photo's content URI and catalog MIME as a `ClipData` URI (full quality, no decode). If the source has no content URI, a bounded opaque preview is staged and copied; the UI never claims a copy that did not happen |
| **Copy sticker** | `CutoutActions.stage` → `copySticker` | a transparent PNG (`image/png`) whose alpha is the subject mask, carried as a `ClipData` URI. The system grants read. Paste targets that honour alpha get a sticker; a target that flattens onto white is making its own rendering choice |
| Share | stage → `Intent.ACTION_SEND` | `image/png`, read grant, chooser “Share cutout” |
| Save cutout | render → `saveToPictures` | transparent PNG in `Pictures/Luma`, `IS_PENDING` published |
| Add to collection | `CutoutCollectionSheet` | manual collections only; creates one with the item as first member |
| Edit | `ViewerDestination.Editor` | same destination as the bottom bar |
| Cancel | tap, scrim, Back, page scroll | cancels the ML job; a cached mask stays cached |

Staged files live in `cacheDir/cutouts/`; `reference_paths.xml` exposes only that path through the
existing `${applicationId}.reference` FileProvider. `CutoutStaging.prune` keeps the three newest.
`Copy sticker` was verified only by build and unit test in this pass; the real paste targets are
**unverified without a device**.

## 6. The hint: gate, timing, repeat policy

**Shipping condition (not a caveat).** The glow ships only after its gate reaches precision ≥ 0.90 at
≥ 50 % recall on ≥ 200 of our own labelled photos. It also needs a product reason to exist: the
owner rejected an unsolicited outline that shows no actions, so the shipping viewer passes
`glow = false` to `CutoutHintController` and the hint only prepares the mask. The Labs switch
(`labs.cutout_glow`, default **off**) now gates that silent prefetch, not a visible glow. The gate,
audit and state machine remain live and tested with `glow = true`. No automatic matte has a quality
or IoU head; the four statistics are an honest *reject* filter, never a promise.

**Preflight before any work.** Both the explicit gesture and the hint call
`MlGateway.cutoutAvailability()` first. Only **measured** facts may refuse:
- `TooWarm` when the platform's thermal **status** is at or above `SEVERE` (or hotter);
- `BatteryLow` when the battery is below `AI & search › Battery floor`.

**The 10-second thermal forecast is deliberately not a gate.** It is a prediction used by the bulk
lane; the scheduler serves a C0 query at the same forecast (even above 0.85), so a forecast-only
refusal for a C0 user gesture would be a different answer to the same conditions. The observed
status-0 / forecast-0.87 phone is the regression test. An unknown reading proceeds.

A refusal queues nothing: no reveal, no spinner, no red error. The explicit path shows one calm
`Waiting` line for 4.5 s. A `Throttled` that still leaks through the runtime is mapped to the same
calm `Busy` line, never to `Failed`.

The explicit point matte is `Priority.Interactive` → **C0**, the same class as a text query, so it
preempts the drain at the scheduler's item boundary. The automatic hint matte is C1 by design; under
a hot forecast the scheduler may still defer that silent prefetch. That is not a user-visible
refusal and does not produce a `Waiting` line.

**The four statistics** (one pass over a ≤256² box-averaged downsample, off-main):

| Signal | Definition |
|---|---|
| Ambiguous fraction | `count(0.2 < α < 0.8) / count(α ≥ 0.2)` — mask-relative, not frame-relative |
| Area fraction | `count(α ≥ 0.5) / (W·H)` |
| Border contact | share of the mask boundary lying on a frame edge |
| Largest-component share | largest 8-connected component / mask pixels (plus components ≥ 2 %) |

**Reject floor (frozen):** ambiguous > 0.06; area < 0.03 or > 0.90; border > 0.35; component < 0.70;
bbox span > 0.98 of either axis; frame aspect outside 0.25–4.0. Area is checked first so a zero mask
reads as `AreaOutOfBand`, not a mushy edge.

**Glow band (PROPOSED, calibrate this only):** ambiguous ≤ 0.03; area 0.08–0.50; border ≤ 0.12;
component ≥ 0.90; components ≥ 2 % ≤ 3; bbox span ≤ 0.92. After three ignored glows the session
requires the tighter half: ambiguous ≤ 0.015, area ≤ 0.29, border ≤ 0.06, component ≥ 0.95,
bbox span ≤ 0.80.

**Vetoed before inference:** video, a committed Documents label for the current revision, screenshots
(`Screenshots` path/name, or PNG at display size), and panoramas outside the aspect band. No download
prompt, no retry loop, no "unsure" badge.

**Timing:** compute starts 150 ms after the page settles; the cue is at 1,200 ms; hard cutoff 2,000 ms.
During the compute **nothing is drawn** — no ring, no hairline, no progress copy. A mask that lands
late is cached but does not glow on that open. The pass is 240 ms bloom in + core 80 ms later over
200 ms + 640 ms hold + 420 ms out = **1,300 ms, one pass**. Three strokes (9 dp / 4.5 dp / 1.5 dp;
Parchment100 at 16 % / 26 %; Bronze300 at 88 %), all divided by zoom. Touch exits in 90 ms; a
long-press inside the contour cross-fades to the static `Ready` edge in 120 ms at the same geometry.
Reduced motion: core only, 70 %, 120 ms in/out, 1,600 ms hold. No travel, dash, scale, loop or hit area.

**Repeat policy:** once per `(mediaId, revision, modelVersion)`, ever, persisted in `cutout_hint`;
≤ 3 glows per viewer session, ≥ 20 s apart; after three ignored glows one more is allowed and must be
in the tight band; the first successful lift retires the hint globally (`cutout.hint.lifted`); the
existing **Things you touch in the viewer** switch is the opt-out. A revision or model change is a new
promise.

**Space-independent.** `cutout_hint` is a UI affordance, not a vector: no `space` column, no store id,
no producer marker. A semantic-space migration, `SPACE_UNDO` or a rebuild must not touch or re-key it.
Its only invalidators are the photo revision, the matte producer version and the user's opt-out.

**Caches:** `CutoutController` keeps the two newest masks in memory (~1 MB each) and the hint seeds
it, so a press inside the contour is `Ready` with zero inference. `CutoutMaskStore` is a separate
64-entry / 24 MB LRU in `cacheDir/cutout-masks` (PNG alpha + JSON sidecar with contour, statistics and
verdict), pruned on viewer open; it is **never** the thumbnail cache. The mask is cached whether or
not the gate glows.

**Residency:** one matte at a time, never co-resident with the embedder. `holdMatteWarm()` asks for a
C1, hinted load on viewer entry and returns null when the runtime is disconnected or the embedder is
resident above Mapped; the lease closes on viewer exit and the runtime's TTL bounds a killed activity.
If admission is refused, the affordance simply does not appear.

**Audit:** with the flag on, every attempt appends one NDJSON line to
`cacheDir/cutout-hint-audit/audit.jsonl`: hashed photo id, revision, model, the four statistics, the
band/reason, whether the mask was computed, whether the glow was withheld, gate/mask timings and the
source (`memory` / `disk` / `inference` / `veto`). `labels.tsv` stores a human "a glow here would be
honest" per photo; `AuditSummary` computes the confusion matrix and `meetsShippingCondition`.

## 7. Fallbacks (no dead controls)
| Reason | Viewer copy |
|---|---|
| `ModelMissing` | “The cutout model isn’t on this phone yet…” |
| `RuntimeUnavailable` | “The AI runtime is restarting…” |
| `NoSubject` | “No subject there. Try a spot on the thing you want.” |
| `OutOfScope` | “This photo can’t be opened right now.” |
| `Video` | “Videos can’t be cut out.” (gesture never starts) |
| `TooLarge` | “This photo is too large to cut out on this phone.” (>60 MP) |
| `Throttled` | **not a failure**: `Waiting(Busy)` — "The phone is busy — try again in a minute." |
| Pre-flight **measured** severe heat | `Waiting(TooWarm)` — "The phone is too warm to lift a subject just now. It will still be here when it cools." |
| Pre-flight low battery | `Waiting(BatteryLow)` — "The battery is low. Plug in when you can — the subject will still be here." |
| `Cancelled` / `SessionLost` / `Failed` | honest retry/cancel copy |

Every failure is dismissible; a missing model does not offer a fake mask.

## 8. Performance contracts
- No decode, no mask scan, no contour trace, no gate pass and no audit append on the main thread. The
  gateway copies alpha and measures geometry on `Dispatchers.Default`; the mask store, hint row and
  audit run on `Dispatchers.IO`; rendering and MediaStore writes are IO/Default.
- State changes only at transitions; the glow is one `Animatable` progress read in draw, and the
  contour `Animatable` is read in draw only. No layout animation, no per-frame recomposition.
- One cached mask per viewer; alpha ≈1 MB; the disk LRU is 64 entries / 24 MB; rendering is capped at
  2048 px long side. The grid does zero hint work.
- Cancellation: the caller’s coroutine cancellation cancels `MlClient`’s remote job; supersession
  key `viewer.cutout:{mediaId}`; a generation counter drops stale results. A page change supersedes
  the hint; a pointer down cancels its job and cue.

## 9. Wiring
- `ViewerViewModel` injects `MlGateway` + `SettingsStore` + `CollectionsRepository` +
  `CutoutHintStore`; exposes `cutouts` and `hints`. `ViewerScreen` passes both to `ViewerContent`;
  previews may pass null.
- `CutoutHintStore` is an app-scoped `@Inject` singleton over `Context`, `CutoutHintDao` and
  `SearchDao`; `cutout.hint.lifted` lives in `kv_state`.
- Schema **v10**: `cutout_hint(media_id, revision, model, verdict, features, glowed_at, created_at)`,
  PK `(media_id, revision, model)`, index on `created_at`; `MIGRATION_9_10` creates it and recreates
  the trigger set (the media cascade and the revision invalidation now delete hint rows). v9 is the
  vault's step (`vault_entries`), integrated in the same tree, so the chain is 8 → 9 → 10 and a real
  v8 device upgrades in two steps. The table is space-independent (no `space` column) and is never
  touched by a space migration or `SPACE_UNDO`.
- `Wire.VERSION = 10`: the hint's `MatteLikely` is control byte 5 (text copy's OCR word boxes and
  this value share the one 9 → 10 bump).
- The study flag is the generated Labs setting `labs.cutout_glow` (default off), with a one-line
  reason in `design/explorations/settings/registry.js`.
- Manifest: no new provider; `app/src/main/res/xml/reference_paths.xml` gained `cutouts/`.
- `:feature:viewer` adds `androidx.core.ktx` for `FileProvider`.

## 10. Gotchas / TODO
- `Mask.score` is not a calibrated probability. Do not surface it as a percentage, and do not gate
  anything on `calibrated`.
- The matte path is one automatic mask; multi-subject selection and negative prompts are not in
  this pass. Edge quality (hair, straps) is model-bound; validate on device.
- Save uses the preview (≤2048 px), not a full-resolution matte composite. Document any change.
- The glow is **off by construction** (`glow = false`) *and* the Labs switch is off. The research
  glow may return only with the calibration above and a product decision that it leads somewhere.
- **The reveal numbers are guesses**: 380 ms reveal, 180 ms release, 0.92 commit, 260 ms contour,
  220 ms veil out, 200 ms card in, 8 dp card lift, 4.5 s refusal, 0.07 veil. Measure on a Pixel 9
  benchmark build at 1× before calling the feel done.
- **Retraction (18 November 2026):** the gate briefly refused at `getThermalHeadroom(10) > 0.85`,
  the bulk lane's forecast threshold. That produced a *warm* refusal on a status-0 phone whose
  forecast sat at 0.87 while C0 queries ran. The forecast is no longer read; only measured status
  ≥ `SEVERE` or the battery floor refuses, and contention says *busy*, not *warm*.
- Device-only, unmeasured: ormbg G4 latency and RSS, the embedder's peak next to it, the gate's
  precision/recall, frame time during the reveal, and whether the first GPU compile (2.6 s) ever
  lands inside the 2.0 s cutoff. `onTrimMemory` is not yet forwarded to the hint store (the LRU is
  pruned on viewer open instead).
- Needs device/model validation: EdgeTAM, MagicTouch and ormbg packs, cold-load latency,
  thermal refusal, real share/clipboard targets, alpha preservation in real paste targets, and
  large-image behaviour.

## 11. Tests
| Test | Covers |
|---|---|
| `core/data/.../cutout/CutoutGeometryTest.kt` | bbox/coverage/contains/contour, fit+zoom mapping, EXIF orientation |
| `core/data/.../cutout/CutoutGateTest.kt` | solid subject → Glow; full frame; sky band; 2 % speck; two islands; 0.60 area; mushy edge; degenerate alpha; every band edge; pre-inference vetoes |
| `core/data/.../cutout/CutoutMaskStoreTest.kt` | PNG + JSON round-trip, revision miss, corrupt entry, entry and byte LRU |
| `core/data/.../cutout/CutoutHintAuditTest.kt` | disabled writes nothing, confusion matrix, 200-photo shipping condition, hashed ids |
| `core/data/.../CatalogCutoutHintMigrationTest.kt` | v9 → v10 table, round-trip, media cascade, revision invalidation |
| `core/data/.../cutout/CutoutAvailabilityPolicyTest.kt` | status 0 / LIGHT / MODERATE proceed; SEVERE+ is `TooWarm`; battery floor; unknown readings; heat wins over battery |
| `core/data/.../ml/CoreMlGatewayCutoutTest.kt` | prepare→point prompt, automatic matte, no-subject, out-of-scope, model absent, lost session, disconnected runtime, status-0/light/severe thermal adapter |
| `feature/viewer/.../cutout/CutoutControllerTest.kt` | ready/failed states, cache per photo/revision, video, seeded hint mask reused with zero inference, press outside falls through, pre-flight warm/low-battery refusal before inference, runtime throttle is a calm `Waiting`, release-before-commit cancels, hint preflight |
| `feature/viewer/.../cutout/CutoutAnchorTest.kt` | below/above placement, viewport clamp, no-bbox fallback, zoom/pan transform |
| `feature/viewer/.../cutout/CutoutHintControllerTest.kt` | warm mask zero inference, cold once, 150/1,200/2,000 timing, late mask cached but no glow, pointer/cross-fade, once-per-photo, silent terminal, retired, residency refusal, flag off, session cap and 20 s gap, three ignores → tight band, screenshot veto, **glow off prepares the mask and draws nothing** |
| `feature/viewer/.../cutout/CutoutOverlayTest.kt` | the two copy verbs and the More disclosure, Copy photo's URI/MIME clip, RTL/2× type, honest failure copy, each refusal names its real cause and shows no spinner |
| `feature/viewer/.../cutout/CutoutHintOverlayTest.kt` | no click/semantics target, empty contour draws nothing, reduced motion still draws the core (research instrument) |

Run: `.\gradlew.bat :core:data:testDebugUnitTest --tests "*Cutout*"` and
`.\gradlew.bat :feature:viewer:testDebugUnitTest --tests "*Cutout*"`.

# Subject cutout (viewer)

## 1. What it does
A long-press on a still asks the on-device segmenter for the object under the finger; a quiet
contour appears, the photo lifts 2 %, and Copy / Share / Save / Add to collection / Edit are offered.
The original file is never modified. A suggestion path can offer an automatic subject, but it never
lifts or dims anything on its own.

## 2. Entry points
| API | File |
|---|---|
| `MlGateway.segmentSubject(mediaId, point, supersedeKey: String?)`, `segmentAll(mediaId)` | `core/data/.../ml/MlGateway.kt` |
| `SubjectCutoutResult` (`Ok` = alpha + bbox + contour + coverage + score + `calibrated`; `Failure(reason)`), `SubjectCutoutFailure`, `SubjectCutoutSource` | same |
| `CoreMlGateway` implementation | `core/data/.../ml/CoreMlGateway.kt` |
| `CutoutController` (state machine, suggestion policy, cache), `CutoutUi`, `CutoutPhase`, `Cutout` | `feature/viewer/.../cutout/CutoutController.kt` |
| `CutoutContour`, `CutoutActionBar`, `CutoutCollectionSheet` | `feature/viewer/.../cutout/CutoutOverlay.kt` |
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
  → MlGateway.segmentSubject(id, point, "viewer.cutout:{id}")
        :ml: SegmentPrepare (encoder, one per asset+revision)
             SegmentPoint(one +1 point)  → Mask(1024², score)
        mask copied to ByteArray, bbox/coverage/contour measured off-main
  → CutoutUi.Ready(cutout) → contour drawn in the photo box, 1.02 carry lift
  → action renders only on demand (mask × decoded preview → transparent PNG)
```
- `segmentAll` uses `MlTask.SubjectMatte` (automatic, no prompt). The point path uses the existing
  SAM-2 contract. **No wire change was needed:** `SegmentPrepare`, `SegmentPoint` and `SubjectMatte`
  were already encoded by `Wire` (version 7) and carried refs through `MlClient`. A point prompt is
  a first-class request, not a fake tap encoded as a box.
- The mask is rejected as `NoSubject` when coverage is below 0.15 %, above 97 %, the bbox area is
  smaller than 0.08 % of the frame, or (point path) the tapped pixel is background.
- `Cutout` keeps `alpha` (≈1 MB), the normalized bbox, the traced contour and the source revision.
  Only one photo is cached; a new photo clears it, and a cached mask is reused only for the same
  media id **and** revision when the new point lands inside it.
- The contour is `CutoutGeometry.contour`: marching squares over a ≤192 px downsample, one Chaikin
  pass, Douglas–Peucker, ≤360 points. It is a closed normalized polyline, built off-main.

## 4. Visual & gesture rules
- **Contour:** drawn *inside* the photo box so fit, zoom, pan, EXIF orientation, dismiss and the
  lift all come from one transform. A 1 px-blurred canvas halo plus a crisp bronze 1.6 px line,
  both scaled by `1/zoom.scale` so the weight stays 4dp/1.6dp on screen. Round joins, no dash,
  no repeating animation. The suggestion path gets one 900 ms sweep (`PathMeasure`), never a loop.
- **Lift:** `Animatable` 1 → 1.02 on `LumaSprings.carry`; translation is compensated so the photo
  scales about its centre. Reduced motion snaps. The photo stays fully opaque.
- **No dim until intent:** the scrim is a transparent tap catcher; only the small action bar
  appears. Tap/scrim/back/page-scroll dismisses; `BackHandler` owns Back while the overlay is up.
- **Haptic:** one `Detent` tick when a mask lands or a suggestion is offered.
- **Not triggered** while paging (`pagerState.isScrollInProgress`), while details/pane is open,
  on video, or before the page is `Open`. The long-press detector cancels on touch slop or a second
  finger.
- **Arbitration with text:** a long-press first asks the committed OCR words. On a selectable word
  it becomes [text selection](text-selection.md) (one grammar: long-press takes the thing under the
  finger); anywhere else — including a word below the confidence gate — it is the cutout prompt. A
  long-press that lands on blank photo while a text selection is open dismisses the selection
  instead of starting a cutout. Both overlays share the `Detent` tick.

## 5. Actions
| Action | Path | Notes |
|---|---|---|
| Copy | `CutoutActions.stage` → `copy` | `ClipData.newUri` FileProvider URI; system clipboard grants read |
| Share | stage → `Intent.ACTION_SEND` | `image/png`, read grant, chooser “Share cutout” |
| Save cutout | render → `saveToPictures` | transparent PNG in `Pictures/Luma`, `IS_PENDING` published |
| Add to collection | `CutoutCollectionSheet` | manual collections only; creates one with the item as first member |
| Edit | `ViewerDestination.Editor` | same destination as the bottom bar |
| Cancel | tap, scrim, Back, page scroll | cancels the ML job; a cached mask stays cached |

Staged files live in `cacheDir/cutouts/`; `reference_paths.xml` exposes only that path through the
existing `${applicationId}.reference` FileProvider. `CutoutStaging.prune` keeps the three newest.

## 6. Suggestion policy
One shot per photo, ≥2 s between attempts, 6 s expiry, suppressed under reduced motion / details /
zoom / selection. Setting: **AI & search › Things you touch in the viewer** (`AiObjectActions`).
It requires `Ok.calibrated == true` **and** `score ≥ 0.90`.

**Calibration truth:** no segmenter or matte slot on this build reports a calibrated confidence;
`Mask.score` is the decoder’s IoU estimate (or a hardcoded 1f for the matte), so `Ok.calibrated` is
always false here and the suggestion never appears in production. The policy, sweep and lift are
tested with a calibrated fake. When a calibrated slot lands, set `calibrated` in `CoreMlGateway`;
do not map an uncalibrated score to 1.0.

## 7. Fallbacks (no dead controls)
| Reason | Viewer copy |
|---|---|
| `ModelMissing` | “The cutout model isn’t on this phone yet…” |
| `RuntimeUnavailable` | “The AI runtime is restarting…” |
| `NoSubject` | “No subject there. Try a spot on the thing you want.” |
| `OutOfScope` | “This photo can’t be opened right now.” |
| `Video` | “Videos can’t be cut out.” (gesture never starts) |
| `TooLarge` | “This photo is too large to cut out on this phone.” (>60 MP) |
| `Throttled` | “The phone is too warm or too low on power…” |
| `Cancelled` / `SessionLost` / `Failed` | honest retry/cancel copy |

Every failure is dismissible; a missing model does not offer a fake mask.

## 8. Performance contracts
- No decode, no mask scan, no contour trace on the main thread. The gateway copies alpha and
  measures geometry on `Dispatchers.Default`; rendering and MediaStore writes are IO/Default.
- State changes only at transitions; `Animatable` values are read in `graphicsLayer` / draw only.
- One cached mask per viewer; alpha ≈1 MB; rendering is capped at 2048 px long side.
- Cancellation: the caller’s coroutine cancellation cancels `MlClient`’s remote job; supersession
  key `viewer.cutout:{mediaId}`; a generation counter drops stale results.

## 9. Wiring
- `ViewerViewModel` injects `MlGateway` + `SettingsStore` + `CollectionsRepository`; exposes
  `cutouts`. `ViewerScreen` passes it to `ViewerContent`; previews may pass null.
- Manifest: no new provider; `app/src/main/res/xml/reference_paths.xml` gained `cutouts/`.
- `:feature:viewer` adds `androidx.core.ktx` for `FileProvider`.

## 10. Gotchas / TODO
- `Mask.score` is not a calibrated probability (above). Do not surface it as a percentage.
- The matte path is one automatic mask; multi-subject selection and negative prompts are not in
  this pass. Edge quality (hair, straps) is model-bound; validate on device.
- Save uses the preview (≤2048 px), not a full-resolution matte composite. Document any change.
- Needs device/model validation: EdgeTAM, MagicTouch and BiRefNet packs, cold-load latency,
  thermal refusal, real share/clipboard targets, and large-image behaviour.

## 11. Tests
| Test | Covers |
|---|---|
| `core/data/.../cutout/CutoutGeometryTest.kt` | bbox/coverage/contains/contour, fit+zoom mapping, EXIF orientation |
| `core/data/.../ml/CoreMlGatewayCutoutTest.kt` | prepare→point prompt, automatic matte, no-subject, out-of-scope, model absent, lost session, disconnected runtime |
| `feature/viewer/.../cutout/CutoutControllerTest.kt` | ready/failed states, cache per photo/revision, video, suggestion gating (calibrated/score/opt-out), one-shot + expiry, lift |
| `feature/viewer/.../cutout/CutoutOverlayTest.kt` | all five actions, Copy callback, honest failure copy |

Run: `.\gradlew.bat :core:data:testDebugUnitTest --tests "*Cutout*"` and
`.\gradlew.bat :feature:viewer:testDebugUnitTest --tests "*Cutout*"`.

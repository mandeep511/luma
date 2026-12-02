# The cutout affordance: a glow that teaches long-press

**Date:** 2026-11-16 · **Branch:** `feature/cutout-affordance` · **Scope:** docs only; no Gradle, no device.
**Question:** the long-press cutout exists. Can a brief glow-outline, one or two seconds after a photo
opens, honestly teach it — and if so, what exactly may it promise?

**Evidence labels** (same discipline as the Google teardown; `D/I/O/P` in that document map to
`DOCUMENTED/INFERRED/UNVERIFIED/PROPOSED`):

| Tag | Means |
|---|---|
| **DOCUMENTED** | Read in an artefact (APK, model card, source) or in our own code. |
| **MEASURED** | Someone ran it, with a device and a stage named. |
| **INFERRED** | A chain of evidence with one unproven link. |
| **UNVERIFIED** | Not measured / not recovered. Never presented as a fact. |
| **PROPOSED** | A Luma design decision, not a claim about a model or a competitor. |

Companion reading: [segmentation model decision](models/segmentation-2026-11-16.md) (the chosen
model, its cost and the four gate statistics), [Google Photos cutout and text
teardown](google-photos-cutout-text-2026-11-14.md) (the shimmer's exact values), [cutout feature
doc](../features/cutout.md) (what ships today), [ML runtime](../architecture/ml-runtime.md)
(priority classes, residency, preemption), [lens motion](../design/motion.md).

---

## 0. Shipping condition (read this first)

> **The glow ships only after its gate reaches precision ≥ 0.90 at ≥ 50 % recall on ≥ 200 of our own
> labelled photos. Until that calibration exists, the affordance is long-press → `Finding the subject.` →
> terminal `No subject there. Try a spot on the thing you want.` (the shipped copy), and the glow never
> fires.**

This is a shipping condition, not a caveat. The reason is in the survey and it is not fixable with a
better formula: **no automatic-matte model in the shortlist has a quality or IoU head.** ormbg, DIS,
U²-Net, MODNet and BiRefNet emit a sigmoid alpha and nothing else. (EdgeTAM has an IoU head, but only
for a prompted mask, and it is an estimate rather than a calibrated probability.) The four derived
statistics below are honest as a
**reject filter** — they catch "it grabbed the background", "it grabbed the whole frame", "it is
scattered" — and dishonest as a **promise**. "This outline is a subject you will want to lift" is a
promise. A statistical reject filter cannot make it.

The gate may be built and measured before it is trusted. The glow may not ship on the gate's first
guess, and an uncalibrated alpha must never be mapped to a confidence number in the UI.

---

## 1. What exists, verified — and what is actually missing

The brief's prior-work claims check out, with one correction.

| Claim | Evidence in this tree | Verdict |
|---|---|---|
| Long-press subject cutout with actions | `ViewerPage` `detectTapGestures(onLongPress)` → `CutoutController.request`; Copy / Share / Save / Add to collection / Edit in `CutoutOverlay.kt` | **EXISTS** |
| Point-prompted mask | `MlGateway.segmentSubject` → `SegmentPrepare` + `SegmentPoint`; EdgeTAM, 1024², ONNX CPU (`Slots.kt`, 160 MB hot) | **EXISTS** |
| Automatic matte | `segmentAll` → `MlTask.SubjectMatte`; BiRefNet_lite fp16 ONNX, 114,538,221 B, 1024², CPU-big, 1,500 ms prior | **EXISTS** |
| Contour and 1.02 lift | `CutoutGeometry.contour` (≤192 px march, one Chaikin, DP ≤360 points); `CutoutContour` 5 px canvas halo + 1.6 px bronze; `carry` 1→1.02 | **EXISTS** |
| Text-line overlay | `TextSelectionOverlay.kt`, `TextSelectionController.kt`, More → Select text; OCR line geometry | **EXISTS** |
| Schema v7 (`accd0b7`) | `accd0b7` added **`media_text.lines`** for the text overlay (`MIGRATION_6_7`). The cutout added no table; masks live in memory. The database is now **v8**. | **EXISTS, but not a cutout schema** |
| Suggestion policy | `CutoutPhase.Suggestion`, `liftSuggestion()`, one 900 ms sweep, `calibrated == true && score ≥ 0.90` | **DEAD BRANCH** |
| Calibrated confidence | `CoreMlGateway.kt`: `calibrated = false` unconditionally; `Mask.score` is the decoder's IoU estimate, and `1f` on the matte path | **ABSENT, by design** |
| The glow | No hint state, no gate, no timing, no mask cache, no repeat rule, no memory/contention design | **MISSING** |

**Precisely what is missing.** The suggestion exists as a state machine with a pill and a sweep, but it
is unreachable in production because `calibrated` is always false; only a calibrated fake in
`CutoutControllerTest` ever reaches it. And that branch is not this feature: it offers an automatic
subject with a "Lift subject" pill. The requested affordance is visual-only — a brief outline, no pill,
no lift, no action bar — that teaches a gesture and then gets out of the way. What is missing is
therefore the **hint**: the gate, the timing, the trace, the cache, the repeat policy, and the decision
to stop teaching once the user has learned.

The one part worth keeping is the inference: the hint and the first long-press can share the same
automatic mask, so the glow's cost also makes the first cutout instant (see §4.5 and §8.2).

---

## 2. Brief and dial

```
WHO:        Someone who opened one photo to look at it — 11pm, one hand, 20,000 photos,
            has never long-pressed one.
FEELING:    "It noticed the thing in my photo." Recognition, not an effect.
ACTION:     Press and hold the subject; then copy, share or save it.
ONE THING:  The gesture is taught by the photo itself, once, and then never explained again.
KILLED:     (1) Google's four-second travelling white shimmer — a demo, not an affordance;
            (2) a permanent "Hold to find the subject" pill — copy explaining a gesture,
            on every photo, forever.
MOMENT:     The outline brightens around the actual dog; when they press, the light does not
            vanish — it becomes the edge of the thing they are holding.
```

**Dial for this moment:** **VARIANCE 3 · MOTION 5 · DENSITY 2.**

The gallery default is 5 / 4 / 7. This is a deliberate override for one surface, not a new house
style. **Variance 3** because the photo is the composition; the only asymmetry is the subject's own
contour. **Motion 5** because a non-user-initiated hint spends the viewer's one orchestrated entrance,
and nothing else in the viewer may. **Density 2** because during the hint the screen is a photo and a
line: no chrome, no progress, no caption. Every point of density we add here is a point taken from the
photo.

The glow is the viewer's **one deliberate wrong thing**: a photograph that outlines its own subject
before you ask. It is load-bearing, not a gimmick — it is the only visual discovery path for the
gesture — and it retires after the first successful lift, so it never becomes a convention.

---

## 3. Observed competition — what Google Photos actually does

Source: [Google Photos 8.0 teardown](google-photos-cutout-text-2026-11-14.md), APK 8.0.0.1011730683.

| Question | What the artefact shows | Class |
|---|---|---|
| When does it appear relative to open? | The pager's overlay slot binds, asks eligibility, then runs the automatic pass. A **2,000 ms** minimum interval, a **6,000 ms** window and a **4,000 ms** sweep are direct. The exact offset from page open was not recovered; those numbers are consistent with a start within the first two seconds, but that is an inference. | values **DOCUMENTED**; offset **UNVERIFIED** |
| Once per photo, or every open? | Auto path passes `count = 1`: one pass per suggestion. The photo-fragment overlay variant passes `Integer.MAX_VALUE` / `1000`, so only the auto path is proven one-shot. Reopen semantics were not recovered. | **DOCUMENTED** for one pass; **UNVERIFIED** for reopens |
| Every subject? | No. One suggestion slot, one count, a media eligibility predicate (`blkx.a(media)`), and "Shimmer blocked by UI". The predicate's exact rules were not recovered. | call site **DOCUMENTED**; rules **UNVERIFIED** |
| No subject? | No mask or score below the gate means no shimmer; the manual path's no-mask state is "Mask not found" → `UNSUPPORTED`. The auto path's exact empty state was not read. | **INFERRED** |
| Stroke width / colour / falloff | **4 dp** stroke, **1 px** `BlurMaskFilter`, **4 dp** corner radius, white vertical gradient `α 0 → 0.8 → 0` over a **400 px** band (`±200 px`), travelling bottom+200 → top−200 over **4,000 ms**. Scrim 30 % black, **167 ms** fade. | **DOCUMENTED** |
| True mask or simplified hull? | It draws `MaskInfo.contours` — polyline geometry returned by the segmenter — not an edge filter over the photo. Whether those polylines are simplified before drawing was not recovered. | source **DOCUMENTED**; simplification **UNVERIFIED** |
| Gates | **0.94** for the automatic suggestion, **0.6** for an explicit long-press. The same score; different tolerance for being wrong. | **DOCUMENTED** |
| Opt-out / motion | "Show shimmer" switch; the settings copy tells the user to turn off system "Remove animations", and the shimmer is suppressed. | copy **DOCUMENTED**; API **INFERRED** |
| Haptics | No sticker-specific haptic call found. | **INFERRED** (absence) |
| Actions | Copy sticker, Copy photo; the sticker is auto-saved to Collections. | **DOCUMENTED** |

**What transfers.** The 0.94-vs-0.6 split is the single best idea in the artefact: *explicit intent
tolerates a much lower confidence than an unsolicited suggestion.* Our version of that idea is the
two-band gate in §4: a permissive reject floor for the explicit gesture, a tight glow band for the
unsolicited hint. The rest — one pass, a six-second window, a user switch, respect for the system's
animation setting (as a static form here, §5), a single suggestion slot — is discipline we should keep.

### The anti-reference

**Google's four-second vertical white sweep is the thing not to copy.** It is a 400 px band travelling
across the subject for four seconds, on a photo the user did not ask to edit. It is long enough to feel
like a demo of the model rather than an offer to the user; it implies "scanning" after the scan has
already finished; and its single white stroke disappears on a white sky, a bright wall or a document —
exactly the photos where a cutout is least likely and most confusing. It is also the reason the effect
needs a settings switch: it is loud enough that some people must turn it off.

The second anti-reference is the reflex replacement: a looping neon pulse. A loop says "I am still
here, still offering" on every frame; that is wallpaper, and it makes the hint a status indicator
instead of an event. One breath, then gone.

---

## 4. Detection design

### 4.1 Which model

Full comparison: [segmentation survey](models/segmentation-2026-11-16.md). The decision, folded in:

| Option | Model / size | Phone latency | Native quality signal | GPU | Use |
|---|---|---|---|---|---|
| **ormbg (ISNet)** — chosen | 176 MB fp32 `.tflite`, fixed 1024², Apache-2.0 | **246 ms** + readback on Pixel 8a GPU; **361 ms** with pre/post `MEASURED`; ~220–300 ms G4 `INFERRED`; 2.6 s first GPU compile | **None.** Sigmoid alpha only. | **Yes**: 246/246 nodes delegated, 1 partition | Automatic matte and hint (the explicit point lift stays on EdgeTAM) |
| BiRefNet_lite — shipped today | 114.5 MB fp16 ONNX, 1024² | Slot prior 1,500 ms; no published phone number; **no GPU claim** | None (`score` hardcoded `1f` on the matte path) | No — ONNX CPU, 4 threads | Replace with ormbg |
| EdgeTAM — shipped today | ONNX fp32, 1024²; 160 MB hot | Encoder ~110–220 ms Pixel 8a GPU in community ports; this build runs ONNX CPU | Decoder IoU head — an estimate, not calibrated | Not in this build | **Keep** for the point prompt only |
| ML Kit Subject Segmentation | ~200 KB SDK; model via Play services, unbundled | **No latency published anywhere**; first use needs a download | Per-pixel foreground confidence mask; **not** a quality score | Not stated | Parity baseline only; rejected for now |
| MediaPipe Image Segmenter (DeepLab-v3) | 257² `.tflite`; size not listed on the task page | 123.9 ms CPU / 103.3 ms GPU on Pixel 6 `DOCUMENTED` | Optional `qualityScores[]`, model-dependent | Yes | Rejected: 21 fixed classes, not a subject lift |
| MediaPipe Interactive (MagicTouch) | 30.5 MB int8, 768² | 208 ms CPU / 581 ms GPU on Pixel 10 `DOCUMENTED` | Confidence mask for the prompted object | Yes | Fallback when no automatic subject; prompt-only |

**Why ormbg.** It is the only model in the shortlist with a *documented fully-resident GPU graph*, a
permissive licence, and a soft alpha we can gate. The shipped BiRefNet has no GPU path in our build and
is 4× slower in the slot's own prior; ML Kit has no published latency and an opaque, unbundled model;
DeepLab is semantic, not subject; MagicTouch needs a prompt, so it cannot answer "is there a subject
here?" on its own. EdgeTAM stays because the explicit gesture needs a point-prompted mask.

Two models in the viewer is acceptable if only one is resident at a time (§7.3). The happy path — a
press inside the hint contour — never loads EdgeTAM at all.

### 4.2 The confidence signal does not exist

No shortlisted model reports a quality or IoU score for an automatic mask. The only honest gate is
geometry over the alpha. Four statistics, all cheap, all on a ≤256² downsample of the 1 MP mask,
off-main:

| Signal | Definition | What it catches |
|---|---|---|
| **Ambiguous fraction** | `count(0.2 < α < 0.8) / count(α ≥ 0.2)` — the share of the *subject's* pixels the matte is undecided about | The model guessing at the boundary; a soft, ambiguous edge |
| **Area fraction** | `count(α ≥ 0.5) / (W·H)` | Screenshots, documents, walls, sky, "nothing" |
| **Border contact** | share of the mask's boundary that lies on a frame edge | It lifted the background, not a subject |
| **Largest-component share** | largest 8-connected component / mask pixels (and the count of components ≥ 2 %) | A scattered prediction, a crowd, a texture |

> The survey's threshold table says "ambiguous fraction > 0.06 of pixels". It does not pin whether the
> denominator is the frame or the mask. This spec defines it **mask-relative** (a 10 % subject and a
> 50 % subject are judged by the same edge quality). Pinning that denominator is the first calibration
> task; if the survey meant frame-relative, divide the threshold by the area fraction.

### 4.3 Two bands: reject, then glow

The survey's gate is the **reject floor** — it answers "is this junk?". A glow needs more: "is this an
obvious, clean subject?". Use both.

**Reject (never glow, mark `Silent`) if any:**

| Signal | Reject when |
|---|---|
| Ambiguous fraction | > 0.06 |
| Area fraction | < 0.03 or > 0.90 |
| Border contact | > 0.35 |
| Largest-component share | < 0.70 |
| Bbox span | width or height > 0.98 of frame |
| Frame aspect | outside 0.25–4.0 |

**Glow band (all must hold) — `PROPOSED`, to be calibrated:**

| Signal | Glow when |
|---|---|
| Ambiguous fraction | ≤ 0.03 |
| Area fraction | **0.08–0.50** |
| Border contact | ≤ 0.12 |
| Largest-component share | ≥ 0.90 |
| Components ≥ 2 % | ≤ 3 |
| Bbox span | ≤ 0.92 of either dimension |

The gap between the bands is deliberate. A mask at 0.60 area, or one touching two edges with 0.20
contact, is plausibly a real thing but too big or too boundary-bound to promise. **Precision first:
a missed glow is invisible; a false glow is a lie.** The gate may be tightened after calibration, never
loosened to chase recall.

**What the glow keys off:** the automatic mask's own contour, and nothing else. Not a bounding box, not
a convex hull, not the object detector's labels, not `Mask.score`. If the mask is absent, the glow is
absent.

### 4.4 Cold and warm paths

```
page settles
  └─ 150 ms debounce
       ├─ mask in memory cache?         → gate → glow scheduled at 1,200 ms
       ├─ mask in disk cache?           → decode off-main → gate → glow at 1,200 ms
       ├─ hints active, residency OK?   → one C1 SubjectMatte (ormbg)
       │     ├─ lands ≤ 2,000 ms        → gate → glow on arrival (≈1.2–1.6 s)
       │     └─ later                   → drop the glow for this open; keep the mask
       └─ otherwise                     → no glow, no promise
```

- **Compute starts 150 ms after settle**, per the survey, so the mask is ready before the glow's cue.
- **The glow starts at 1,200 ms after settle**, only if the mask is ready and the gate passed. This
  lets the open transition finish and the eye land on the photo before anything moves.
- **Hard cutoff 2,000 ms.** A mask that arrives later is cached but does not glow on this open. A glow
  that appears while the user is reading the photo is worse than no glow.
- **Never** during paging, zoom, details/pane, selection, the open transition, or after a pointer down.
  A touch cancels the job and the cue.
- **One in flight.** A page change supersedes the previous hint (`viewer.hint:{id}`).

### 4.5 Caching

| Layer | Key | Size / eviction | Why |
|---|---|---|---|
| `CutoutController` mask cache | `(mediaId, revision)` | 2 entries, ~1 MB each, in memory | A press inside the hint is instant; the same subject is not re-segmented |
| Hint disk cache | `(mediaId, revision, modelVersion)` | `cacheDir/cutout-masks/`, 64 entries / 24 MB, LRU; PNG alpha + JSON (contour, four statistics, verdict); pruned on open and `onTrimMemory` | Second open is instant; survives process death |
| Hint state | `(mediaId, revision, modelVersion)` | `cutout_hint` table, one small row per viewed photo, **no alpha** | Once-per-photo; calibration export; survives restarts |
| Thumbnail cache | — | **Never written** | The grid must not pay for the viewer's hint |

The disk cache is deliberately separate from the thumbnail cache (the survey says "beside the
thumbnail"; we keep it beside, not inside, so grid eviction and viewer reuse cannot fight). Alpha is
~1 MB raw but compresses to tens of KB as a PNG mask; the contour is ≤2.9 KB.

**The mask is cached whether or not the gate glows.** The gate governs the light, not the cutout: a
mask that is too ambiguous to *promise* is still a real mask, and a long-press inside it should be
instant. Only the glow is withheld.

### 4.6 Repeat behaviour — once per photo, ever

**The glow fires once per `(mediaId, revision, modelVersion)`, not once per open.** The argument is the
Gallery taste skill's, not an optimisation:

- **Motion is not wallpaper.** A 1.3 s entrance on every open of 23,000 photos is the anti-pattern the
  skill names. Repetition turns the glow into chrome, and chrome that moves is wallpaper.
- **One deliberate wrong thing.** The affordance works because it is unexpected: a photo that quietly
  outlines itself once. A second time it is a convention; a twenty-third time it is a status light.
- **Consequence.** The first successful lift retires the hint for the whole library. The lesson changes
  the app's later behaviour; a repeating hint changes nothing.

Additional caps, all persisted:

| Rule | Value |
|---|---|
| Per photo | once, ever, per revision and model version |
| Per viewer session | ≤ 3 glows, ≥ 20 s apart |
| After the first successful lift | hints retire globally (`hint.lifted = true`) |
| After 3 ignored glows | session cap drops to 1; the tighter half of the glow band is required |
| Opt-out | the existing **AI & search › Things you touch in the viewer** switch; no new setting |
| Redownload / model change | a new model version re-eligibles the photo (different mask, different promise) |

The hint never becomes a control: no tap target, no invisible 48 dp zone, no "Lift subject" pill. A tap
on the photo still means what it meant before.

---

## 5. Animation spec

**Trace source.** The mask contour from `CutoutGeometry.contour`: marching squares over a ≤192 px
downsample, one Chaikin pass, Douglas–Peucker with ≤360 points, in normalized image coordinates. Not a
hull, not a box, not the alpha's blurred silhouette. It is drawn inside the photo box, so fit, zoom,
pan, EXIF orientation and the close transform come from the same matrix as the photo. Every stroke
width is divided by `max(0.35, zoom.scale)`, exactly like `CutoutContour`, so the rim stays constant on
screen.

**Three path strokes, no bitmap blur except the bloom's path blur:**

| Layer | Width | Colour (Umber viewer) | Alpha | Blur |
|---|---|---|---|---|
| Bloom | 9 dp | `Parchment100` `#F1E9DD` | 16 % | 3.0 dp |
| Separation | 4.5 dp | `Parchment100` | 26 % | 1.2 dp |
| Core | 1.5 dp | `Bronze300` `#CFA373` | 88 % | none |

Pearl pairing (if the viewer is ever light): bloom/separation `canvas` `#F6F2EB`, core `accent`
`Bronze700` `#7A542E`. The viewer ships dark by default, so Umber is the primary case. Round joins,
round caps, closed path, no dash, no gradient along the path.

**Timing.** Compute at 150 ms; glow cue at 1,200 ms; hard cutoff 2,000 ms.

| Phase | Duration | Easing |
|---|---|---|
| Bloom in | 240 ms | `CubicBezier(0.2, 0, 0, 1)` |
| Core in (80 ms after bloom) | 200 ms | same |
| Hold | 640 ms | — |
| Core out | 420 ms | `CubicBezier(0.4, 0, 1, 1)` |
| Bloom out (40 ms after core) | 420 ms | same |
| **Total** | **1,300 ms** | one pass |

Light arrives first, the line resolves 80 ms later; on exit the line leaves first, the light lingers
40 ms. That is the entire choreography. **No travel, no scale, no breathing loop, no particles, no
per-frame haptics.** The glow does not follow the finger and is not a hit target.

**During the ~360 ms while the mask is computed: nothing.** No hairline progress, no indeterminate
ring, no `Finding the subject.`. The hint is not an action the user took, so there is no promise to
account for until the mask exists; a ring where the system knows nothing is a lie, and a progress
line is chrome on a photo the user is simply looking at. The glow appears when it has something true
to show, or not at all. `Finding the subject.` belongs to the explicit long-press, where the user *is*
waiting and the line answers a real state. If the mask misses 2.0 s, the cue is dropped; the mask is
still cached for the gesture.

**Entrances and exits.**

- A pointer down anywhere exits in **90 ms** (`EXIT_QUICK`), bloom first. The gesture the finger is
  making wins.
- A long-press **inside** the contour: the glow holds, then cross-fades to the static `Ready` contour in
  **120 ms** at the same geometry. No scale, no move. The light becomes the edge of the thing being
  held — the moment in the brief.
- A long-press **outside** the contour: the glow exits in 90 ms; the point path runs normally.
- Page scroll, details/pane, selection, zoom, app pause, viewer close: exit immediately, no tail.

**Reduced motion.** Do not suppress the information — suppress the motion. Draw the **core only**
(1.5 dp, 70 %, no bloom, no separation) with a 120 ms `FADE_REDUCED` in/out and a **1,600 ms** hold.
Appearing and disappearing are state changes, not movement; the gesture stays discoverable. This
refines the current `!reduced` suppression in `ViewerContent.kt`, which removes the *sweep* and, with
it, the only hint. The older research doc's "no hint at all under reduced motion" conflated the two.

**In one paragraph.** At 1.2 s after the page settles (compute starts at 150 ms; a warm mask lands
around 510 ms), the automatic mask's own contour blooms in three path strokes — a 9 dp `Parchment100`
bloom at 16 % with a 3 dp blur, a 4.5 dp separation at 26 %, and a 1.5 dp `Bronze300` core at 88 %, all
divided by zoom — fading in over 240 ms on `cubic-bezier(0.2,0,0,1)`, holding 640 ms, and leaving over
420 ms on `cubic-bezier(0.4,0,1,1)`; 1,300 ms total, one pass, no loop, no travel, no dash, no scale.
A touch exits it in 90 ms; a long-press inside the contour cross-fades to the static `Ready` contour in
120 ms at the same geometry. Reduced motion is the core alone, 70 %, 120 ms in/out, 1,600 ms hold. If
the mask is not ready by 2.0 s, no glow.

---

## 6. Failure and absence

The rule for every row: **no glow, no promise.** The hint is never a failure state; it is simply absent.

| Situation | What the user sees | What the system does |
|---|---|---|
| No subject (gate reject) | Nothing | Mark `Silent` for `(revision, model)`; no retry; the explicit long-press still works |
| Low confidence (ambiguous edge, area out of band, border contact, fragmentation) | Nothing | Same; no "unsure" badge, no percentage, no log spam |
| Model not downloaded | Nothing on the hint path; **no download prompt** | The explicit long-press shows the existing `ModelMissing` copy and a real size. A 176 MB download is never triggered by opening a photo |
| Runtime restarting / `:ml` dead | Nothing | No retry loop; the explicit path shows `RuntimeUnavailable` |
| Residency refuses the matte (would evict the embedding engine) | Nothing | Skip the hint; the explicit gesture may still load it, because the user asked |
| GPU drain holds the model | Nothing | Bounded wait; if the mask misses 2.0 s, drop the cue; keep the gesture C0 |
| Mask cannot be admitted / timed out | Nothing | Terminal for this open; a later open may retry if the mask was not cached |
| Viewer closed mid-animation | Nothing (gone) | Cancel job and animation; `glowed_at` was written when the glow started, so it counts as shown; the mask may be cached |
| Viewer closed before the cue | Nothing | No `glowed_at`; the mask may be cached; the next open can glow |
| Photo is a screenshot | Nothing | Fastest veto, **zero inference**: document label when indexed; else PNG + display-sized + no camera EXIF + `Screenshots` path (2 of 4). The gate is the backstop |
| Photo is a document | Nothing | `DocumentScoring` label is the hard veto; without it, area > 0.50 and border contact > 0.35 reject at the gate |
| Video | Nothing | Never starts; the hint is images only |
| Panorama / very wide | Nothing | Aspect outside 0.25–4.0 rejects before inference |
| Revision changed (edited / replaced) | Nothing until the new mask is gated | The old hint row is invalid; a new mask may glow |
| User has lifted a cutout before | Nothing | Hints retired globally; the gesture is known |
| User opted out | Nothing | `AiObjectActions` off; no inference for hints |

The explicit long-press is never gated by the glow's gate. If the gate says "not obvious enough to
teach", the user can still press and get the real cutout (or the honest failure copy).

---

## 7. Cost

### 7.1 Where it runs

| Item | Value | Class |
|---|---|---|
| ormbg invoke + readback | 246 ms Pixel 8a GPU; ~220–300 ms G4 | `MEASURED` / `INFERRED` |
| + pre/post (1024² resize, NCHW, mask upscale, four statistics) | ~115 ms → **~360 ms wall** | `INFERRED` |
| First GPU load | ~2.6 s compile + warm-up | `MEASURED` (card) |
| Model weights | 176 MB | `DOCUMENTED` |
| Our embedding working set | 1.03 GB invoke `MEASURED`; ~2.4 GB engine peak reported, not yet re-measured | `MEASURED` / `UNVERIFIED` |
| Four-statistic gate | one pass over ≤256², target < 3 ms | `PROPOSED`, `UNVERIFIED` on G4 |
| Glow draw | one path, three strokes, 1.3 s; no bitmap work | `PROPOSED` |

### 7.2 Per open, per session, per library

| Scope | Cost |
|---|---|
| Warm memory / disk mask | 0 ms inference; disk decode ~20–40 ms off-main; glow at 1.2 s |
| Cold, model resident | ~360 ms wall; glow at ~1.6 s |
| Cold, model not resident | 2.6 s load → no glow on this open; the load continues and the next eligible photo can glow |
| Per viewer session | ≤ 1 model load (2.6 s, 176 MB), ≤ 3 masks (~1.1 s GPU), ≤ 3 glows |
| Per photo, lifetime | ≤ 1 mask per `(revision, model)`; the hint row prevents repeats |
| Grid | **0** — no prefetch, no thumbnail change, no work in `onBind` |
| Library | **0 by design.** 23k × 0.36 s ≈ 2.3 h of GPU is the number this avoids |

### 7.3 Memory and contention (the three constraints)

1. **Memory.** 176 MB is not free next to a ~2.4 GB embedding engine. **One model resident at a
   time.** The matte may load for the hint only if residency grants it **without evicting the
   semantic text encoder**; otherwise no glow. Start the load when the viewer opens (hints active,
   current photo passes the cheap veto); the mask *request* itself is still debounced 150 ms after
   settle. Release on viewer exit (`onStop` / `DisposableEffect`). If admission fails, the explicit
   gesture may still load it, because the user asked. Never co-resident with the embedder; never on
   the grid.
2. **Contention.** A mask run competes with the indexing drain exactly like a query. It uses the same
   preemption lane, one C1 request, a bounded wait (hard cutoff 2.0 s), and answers with what is
   available rather than stalling the viewer. The explicit long-press is C0 and preempts. If the drain
   is in a foreground `Finish now` window, hints are off. If the app is hidden, hints are off.
3. **Caching.** Key `(mediaId, revision, modelVersion)`. Memory LRU 2 (the existing
   `CutoutController` cache, ~1 MB each); disk LRU 64 entries / 24 MB in `cacheDir/cutout-masks/`;
   `cutout_hint` row per viewed photo, no alpha. Not the thumbnail cache. Prune on open and
   `onTrimMemory`. A revision or model change invalidates both.

The C2 line in the ML runtime — "segmentation encoder on the dwelt-on photo only where calibrated
cheap (NPU, ≤ 30 ms)" — is why this is **C1**, not C2: on a GPU-only G4 the mask is 360 ms, not 30 ms.
It is "visible work for something one gesture away", which is C1's definition. It is not speculative
C2 work, and it must not be scheduled as such.

---

## 8. Implementation plan

### 8.1 Files

| File | Change |
|---|---|
| `core/ml/models/Slots.kt` | Replace `BiRefNetMatte` with an ormbg LiteRT GPU slot (`SlotIds.Matte`, `ormbg@…`, fixed 1024², GPU, 176 MB); keep `EdgeTamSegmenter` for the point path |
| `core/ml/models/ModelPacks.kt` | Pin `litert-community/ormbg-LiteRT/ormbg.tflite` (176 MB, SHA-256, Apache-2.0); update the pack licence string; remove BiRefNet from the pack |
| `core/data/cutout/CutoutGate.kt` (new) | Pure gate: `GateStats` → `Verdict.Glow` / `Verdict.Silent(reason)`; reject and glow bands as named constants; no Android imports |
| `core/data/cutout/CutoutGeometry.kt` | Add `GateStats.of(alpha, w, h)`: ambiguous fraction, area, border contact, component shares, bbox span; one pass on a ≤256² downsample, off-main |
| `core/data/cutout/CutoutHintStore.kt` (new) | Disk mask cache (PNG + JSON), `cutout_hint` repository, once-per-photo lookup, calibration export |
| `core/database` | Schema **v9**: `cutout_hint(media_id, revision, model, verdict, features, glowed_at, created_at)`, PK `(media_id, revision, model)`, cascade on media delete; `MIGRATION_8_9`; DAO |
| `feature/viewer/cutout/CutoutHintController.kt` (new) | State machine `Silent / Computing / Glow(contour) / Shown`; 150 ms debounce, 1.2 s cue, 2.0 s cutoff; session cap, retire, opt-out, cancellation |
| `feature/viewer/cutout/CutoutController.kt` | Delete the `Suggestion` policy and `calibrated && score ≥ 0.90`; keep `segmentAll` as `liftAutomatic()` for the More row; seed the mask cache from the hint; a press inside the cached mask goes straight to `Ready` |
| `feature/viewer/cutout/CutoutOverlay.kt` | Add `CutoutHintGlow`; remove the suggestion pill and the 900 ms `PathMeasure` sweep; reuse the path builder |
| `feature/viewer/ViewerContent.kt` | Replace `suggestionsAllowed` with `hintsAllowed`; schedule `onSettled`; cancel on touch/scroll/zoom/details/close; pass the hint to the photo box; add the More row |
| `feature/viewer/src/main/res/values/strings.xml` | Delete the unused `cutout_point_hint`; keep the failure copy; no new copy for the glow |
| `docs/features/cutout.md` | Replace §6 (suggestion policy) with the hint policy, the gate, the shipping condition, the cache and the repeat rules |

### 8.2 Reuse, not a second cutout

The hint is the **same automatic mask** the explicit flow would use. It seeds
`CutoutController`'s one-mask cache; a long-press inside the cached contour goes to `Ready` with **zero
inference** and the same `Cutout` object. That is what makes the glow's cost do double duty and the
cross-fade exact: the light becomes the edge. A press outside the contour falls through to the point
path (EdgeTAM), exactly as today.

The existing `CutoutContour` path builder, transform, zoom compensation and `Ready` overlay are reused.
No second contour implementation, no second transform, no second cache owner.

### 8.3 Tests that prove the glow only fires when it should

| Test | Covers |
|---|---|
| `CutoutGateTest` (pure JVM) | Solid centred object → `Glow`; full frame; sky band touching 3 edges; 2 % speck; two equal islands; 0.60 area; 0.03 ambiguous boundary; 0.20 border contact; NaN/degenerate alpha. Assert the exact `Silent(reason)` |
| `CutoutHintPolicyTest` (pure) | 150 ms debounce; 1.2 s cue; 2.0 s cutoff; one per `(revision, model)`; ≤ 3 per session; 20 s gap; retire after lift; 3 ignores → cap 1; opt-out; revision change re-eligibles |
| `CutoutHintControllerTest` (coroutines) | Warm mask glows with **zero** `segmentAll`; cold calls exactly once; a second settle on the same photo does not re-call; page change cancels; pointer down cancels; model absent never glows; admission refused never glows; late mask never glows |
| `CutoutHintReuseTest` | A long-press inside the hint contour reaches `Ready` with zero `segmentSubject` calls and the same contour; a press outside calls the point path |
| `CutoutHintOverlayTest` (Robolectric) | The glow has no click/semantics target and does not intercept touches; absent when `hint == null`; reduced motion draws the static core; the glow stays inside the photo box |
| `CutoutControllerTest` (rewrite) | Delete the calibrated-fake suggestion tests; assert the new gate never reads `calibrated` or `score` |
| `CutoutHintAudit` (debug-only) | ≥ 200 labelled photos: write `(id hash, gate stats, verdict, gate reason, elapsed)`; human accept/reject; compute precision/recall for the glow band. Not a shipping screen |

### 8.4 Calibration

1. Freeze the **reject floor** from the survey; tune only the **glow band**.
2. 200+ photos spanning portraits, groups, pets, food, products, landscapes, night, hair/straps,
   screenshots and documents.
3. Label "a glow here would be honest" (the subject is obvious and the mask hugs it), not "the mask is
   good".
4. Accept only **precision ≥ 0.90 at recall ≥ 0.50**. Report the confusion matrix, not a vibe.
5. Measure on a Pixel 9: mask p50/p95 cold/warm, peak RSS, load time, frames > 16.7 ms during the glow,
   and the viewer→search round trip after releasing the matte.
6. If the gate fails, **do not ship the glow**. Ship the honest path and say what would make it
   shippable: a model with a real quality head, ML Kit under 150 ms with a clean confidence gate, a
   small accept/reject verifier on the crop, or a one-time onboarding on a bundled sample photo (which
   teaches the gesture without pretending to detect).

---

## 9. Recommendation

**Ship-behind-calibration.** Build the ormbg matte swap, the four-statistic gate, the hint state
machine, the mask/hint caches and the debug audit first. Keep the glow behind a default-off flag.
Run the 200-photo study. Turn the glow on only at precision ≥ 0.90 / recall ≥ 0.50. Until then, the
shipping affordance remains long-press → `Finding the subject.` → the shipped terminal failure copy, with an
added More-sheet `Lift subject` row as the accessible entry.

**Why not "ship".** The model has no confidence head, and the four statistics are a reject filter.
The only thing that converts them into a promise is measurement on our own photos. Without it, the
glow is decoration that lies — the exact failure the Gallery taste skill calls "fake capability".

**Why not "don't".** The structural signals are strong enough to be worth calibrating: background
grabs touch borders, full-frame masks have a degenerate area, scattered predictions have low component
share, and a mushy edge has a high ambiguous fraction. On a 200-photo set, a precision-first band has a
real chance of clearing 0.90. The cost is bounded (one 360 ms mask per photo, ever, viewer-only,
retired after learning), and the same mask makes the first long-press instant.

**What would change the answer.**

- ormbg measures > 600 ms or > 700 MB on the Pixel 9 → drop the glow, or move to U²-Net/MODNet per
  subject class.
- The gate cannot reach 0.90 precision on 200 photos → do not ship the glow; keep the explicit path.
- ML Kit measures < 150 ms and its confidence mask gates cleanly → use it; the confidence question
  becomes Google's.
- A model with a real quality/IoU head lands → revisit the shipping condition; the gate could then be a
  score, not a heuristic.

---

## Appendix — constants

```
hint debounce after settle          150 ms
glow cue after settle               1,200 ms
hard cutoff                         2,000 ms
glow in / hold / out                240 / 640 / 420 ms  (1,300 ms total)
core / separation / bloom widths    1.5 / 4.5 / 9 dp
core / separation / bloom alpha     88 / 26 / 16 %
bloom blur                          3.0 dp
cue exit on touch                   90 ms
cross-fade to Ready                 120 ms
reduced-motion hold                 1,600 ms (core only, 70 %, 120 ms fades)
reject: ambiguous / area / border / component
                                    > .06 / <.03 or >.90 / >.35 / <.70
glow:  ambiguous / area / border / component
                                    ≤ .03 / .08–.50 / ≤ .12 / ≥ .90
per photo                           once per (media, revision, model)
per session                         ≤ 3, ≥ 20 s apart
retire                              first successful lift
```

# Google Photos 8.0: subject cutout, suggested outline, text selection — evidence and a Luma design

**Date:** 2026-11-14
**Artifact:** Google Photos **8.0.0.1011730683** (versionCode 52642450), locally pinned in
`validation/apks-2026-11-13/google-photos/`.
**Scope:** read-only analysis. No Gallery/Luma source was changed. No proprietary code or assets are
stored in the repo; decompiled classes and resources remain in the temp teardown directory.
**Question:** how does Google Photos select and lift a subject, how does it suggest a cutout, and how
does it select text — and what should Luma build, with its own models, motion and taste?

Companion reading (not repeated here):

- [Google Photos image pipeline teardown](../development/google-photos-teardown-2026-11-13.md) — decode
  tiers, thumbnails, cache, handoff.
- [Google Photos face teardown](../development/google-photos-face-teardown-2026-11-13.md) — how Google
  ships and downloads on-device models, and the evidence style used here.
- [Segmentation model decision](segmentation.md) — EdgeTAM / BiRefNet / MagicTouch choice, licences,
  phone latencies.
- [Viewer, crop and editor research](viewer-editor.md) — the product contract for the viewer and editor.
- [Lens motion language](../design/motion.md), [design tokens](../design-tokens.md),
  [ML runtime](../features/ml.md), [viewer feature doc](../features/viewer.md).

---

## 0. The answer in one page

1. **The cutout is local, native and prompt-based.** Google Photos 8.0 ships a
   `NativeSegmenter` JNI surface (`foreground_masks_jni`) with `nativeAllocate(Bitmap)`,
   `nativeMaskAtPoint(x, y, metadata, modelData)`, and `nativeAllObjectsMask(...)`. It returns a
   byte-per-pixel alpha mask, a bounding box, a segmentation score and contour polylines. The model is
   an encrypted TFLite file named `raid_foreground_mosaic_512_qat_tpu_26.tflite.enc` — a 512-input,
   quantisation-aware, TPU-targeted foreground model delivered through Google's on-device module
   downloader. It is **not** the ML Kit Subject Segmentation API and it is **not** a server call.
2. **Long-press is the explicit gesture; "shimmer" is the automatic suggestion.** Long-press on the
   photo runs segmentation at the pressed point, gates the mask at a **0.6** score, and shows a small
   floating card anchored to the selection with **Copy sticker** and **Copy photo**. The cutout is
   saved to the user's Stickers collection automatically (the artifact can sync; the inference is
   local). Separately, opening a photo can run an
   automatic foreground pass; that suggestion only appears at a **0.94** score, has a **2 s** minimum
   interval, is suppressed while other UI owns the screen, respects the system "Remove animations"
   setting, and can be turned off under grid controls ("Show shimmer").
3. **The suggested outline is a single vertical sweep, not marching ants.** The contour is the mask's
   polyline, stroked at **4 dp**, blurred by **1 px**, corner-rounded by the stroke width, and painted
   with a vertical gradient that is transparent → **80 % white** → transparent over a **400 px** band.
   The band travels from **200 px below the image** to **200 px above it** over **4000 ms**; the whole
   suggestion window is **6000 ms** with **one** pass. A separate scrim fades in/out over **167 ms**.
   That is the entire "shimmer" — no loop, no particles, no per-frame haptics.
4. **Text is split between two systems.** In-photo **MagicMode text** is a Compose overlay backed by
   on-device OCR (ML Kit `TextRecognizer` is present; the bitmap is capped at **1024 × 1024**). It
   exposes `hasText`, `isCopyModeActive`, `isLoading`, per-line `gleams` with normalized bounding
   boxes, and `fullTextWithLineBreaks`; the actions are **Copy All** and **Close**. The richer
   **Google Lens** flow owns "Select text in image" with **Copy text / Listen / Search / Translate**;
   that UI is Lens, not Photos. There is no evidence of character-level selection handles inside
   Photos' own overlay.
5. **For Luma, the right move is not to copy the shimmer.** Luma already has the local models
   (EdgeTAM, BiRefNet, MagicTouch), a committed OCR pipeline with normalized line quads, a bounded
   image pipeline and a motion language that forbids bounce and shadow-dependent lift. Build a
   long-press cutout with a quiet static-then-breathing contour, a critically damped lift, five
   real actions, honest fallbacks and an opt-out suggestion — and keep the flashy sweep out.

---

## 1. Artifact and method

| Item | Value | Confidence |
|---|---|---|
| Build | `versionName=8.0.0.1011730683`, `versionCode=52642450`, minSdk 32, targetSdk 37 | D |
| Base APK | 74,846,184 bytes, SHA-256 `4f9d0cda3651a81b34c3e2d770947a1c515c276c232d0e3180d3b19d00ca6889` | D |
| Splits | `arm64_v8a` 85,742,624 B, `en` 1,118,418 B, `xxhdpi` 816,742 B | D |
| Dex | **9** dex files, 73,895 class definitions, 354,174 strings, ~645k fields/methods | D |
| Resources | `apktool d -s` of the base APK; `res/values/strings.xml`, layouts, `public.xml` | D |
| Class inspection | DEX string table + `class_data` member index + `const-string` cross-reference, then focused `jadx --single-class` (≈20 s/class). No full export. | D |

**Why the method looks like this.** Unlike 7.56, most of Google Photos 8.0's app code is renamed into
single-letter classes (`Lbkic;`, `Lblnb;`, …). The real package names survive in the string table and
in kept entry points (activities, JNI bridges, proto messages). So the reliable route is:

1. extract every DEX string;
2. extract every class's declared fields/methods;
3. find the class whose bytecode contains the `const-string` for a distinctive literal;
4. decompile only that class (and its immediate collaborators).

Every class cited below was read in this build. Where a symbol is a single letter, the identity comes
from a literal in its own code, its call site, or a `toString()` — never from a guess.

Confidence labels:

| Tag | Meaning |
|---|---|
| **D — Direct** | Read in this 8.0.0 artifact: class, method signature, string, resource or literal. |
| **I — Indirect** | A chain of direct evidence with one unproven link (e.g. a filename plus a call site). |
| **O — Outside** | Consistent with public Android/ML Kit/Compose behaviour, not provable from the APK. |
| **P — Proposed** | Luma design judgement, not a claim about Google. |

### 1.1 Consolidated evidence ledger

| ID | Claim | Primary evidence | Confidence |
|---|---|---|---|
| E1 | Cutout inference is a native, on-device point-prompted segmenter | `NativeSegmenter` JNI methods; `foreground_masks_jni` | D |
| E2 | The result is a byte alpha mask + bbox + score + contours | `MaskInfo.toString()` | D |
| E3 | The model is a 512-input encrypted TFLite foreground model | filename `raid_foreground_mosaic_512_qat_tpu_26.tflite.enc` | D for file/512; I for role |
| E4 | Explicit long-press gate is 0.6 | `blmo` vs `blns.a()`; `cvfs` default | D |
| E5 | Automatic suggestion gate is 0.94 | `blno` vs `blns.b()`; `cvfs` default | D |
| E6 | Suggestion interval 2 s, count 1, window 6 s | `bllv`; `blns.j/e/c`; `blne.k` | D values; I semantics |
| E7 | Contour is 4 dp, 1 px blur, white gradient band | `bqag`; `blnb.a`; `blnb.f` | D |
| E8 | One 4000 ms vertical sweep | `blna.d`; `tween(4000, …)` | D duration; I easing |
| E9 | Scrim fade is 167 ms | `blnb.c`; `tween(167, …)` | D duration; I application |
| E10 | Long-press handler is `SegmentationLngPrsHdlr` | `blmo`; `OPEN_STICKER_MENU` | D |
| E11 | Action card is Copy sticker + Copy photo | `agon` cases 17/18; resource ids | D |
| E12 | Saving is automatic to Stickers, and can sync | dialog string; backup error string | D |
| E13 | Drag/scale/rotate/drop are not evidenced | no handler/target in the overlay | I |
| E14 | "Show shimmer" opt-out and reduced-motion suppression | setting strings; `blkx`/`vrn.c()` | D copy; I API |
| E15 | MagicMode text: OCR at 1024, line gleams, Copy All/Close | `bady`, `badv`, `badq`, strings | D |
| E16 | Lens owns Copy/Listen/Search/Translate and "Select text in image" | `photos_mediadetails_lens_*`; Lens SDK | D presence; O ownership |
| E17 | OCR path is local; translation is a separate capability | ML Kit `TextRecognizer`; `ON_DEVICE_TRANSLATOR_*` | D/I |
| E18 | The text overlay exposes line boxes, not a word map | `fullTextWithLineBreaks`, `gleams` | D |
| E19 | Segmentation is cancellable and memory-traced | `nativeCancelAll`; `Photos.StickersSegmentationMemory*` | D |
| E20 | No sticker-specific haptic was found | absence in the cutout path | I |

---

## 2. Subject cutout and lift

### 2.1 The model and where it runs

The cutout path is entirely on-device. The public-looking bridge is
`com.google.android.apps.photos.ondevicemi.segmentation.jni.NativeSegmenter`:

| Member | Meaning | Confidence |
|---|---|---|
| `nativeAllocate(Bitmap inputImage) -> long` | Build a native session for one decoded bitmap; returns a handle. | D |
| `nativeMaskAtPoint(long, float x, float y, byte[] metadata, byte[] modelData) -> MaskInfo` | Segment the object under a point. The point is in the allocated bitmap's pixel space. | D |
| `nativeAllObjectsMask(long, byte[] metadata, byte[] modelData) -> MaskInfo` | Foreground/object mask without a prompt. | D |
| `nativeCancelAll(long)` / `nativeResetCancelAll(long)` | Cooperative cancellation for the native inference. | D |
| `nativeDispose(long)` / `close()` | Release the session. | D |

The native target name is in the build as
`//java/com/google/android/apps/photos/ondevicemi/segmentation/jni:foreground_masks_jni` — a
first-party JNI library, not a generic ML Kit module.

The model is not shipped as a plain asset. Strings in `classes6.dex` contain
`raid_foreground_mosaic_512_qat_tpu_26.tflite.enc`; the `.enc` suffix, the `qat_tpu` tag and the
`512` are all direct. The surrounding pipeline (`ondevicemi`, `SharedOnDeviceMiModuleInstallWorker`,
`SEGMENTATION_MODEL_DOWNLOAD`, `debug.photos.force_download_segmentation_model`) shows a downloadable,
checksum-pinned on-device module rather than a Play Services dependency. The exact URL and hash were
not recovered; mark the *role* as indirect.

**Input size.** The filename says 512; no code path was found that contradicts it. Luma's own
segmentation inputs are already a stretched square resize, not a letterbox, with 1024² final and 256²
low-res masks ([ML runtime](../features/ml.md) §8). Google's mask is likewise smaller than the photo:
`MaskInfo.maskWidth` is independent of the input bitmap, and `mask.length / maskWidth` gives the mask
height.

**Output contract** (`MaskInfo`, direct from its `toString()`):

| Field | Meaning |
|---|---|
| `byte[] mask` | Alpha, one byte per pixel. Not a bitmap; no colour. |
| `int maskWidth` | Mask row width; height is `mask.length / maskWidth`. |
| `float x, y, width, height` | The subject's bounding box (image coordinates). |
| `float segmentationScore` | The confidence used by both the manual and automatic gates. |
| `List<List<PointF>> contours` | Polylines for drawing. This is what the outline uses — not an edge filter over the photo. |

### 2.2 The explicit path: long-press → mask → menu

The handler is `blmo` (`SegmentationLngPrsHdlr`), which calls `blnz.c(OPEN_STICKER_MENU, …)`. The
request object is `bllb` / `SegmentationRequest`:

```
SegmentationRequest(mediaModel, bitmap, isUserRequested, coords: PointF?, onResult)
```

- `coords` is normalized (0..1) at the gesture boundary and multiplied by the decoded bitmap's width
  and height before the JNI call. This is why a long-press at the visual point selects the object under
  the finger even when the decode is not at screen resolution.
- `isUserRequested` selects the coroutine priority: `STICKERS_PRIORITY` for a long-press,
  `STICKERS_SHIMMER` for the automatic pass.
- The scheduler (`bllg`) allocates the native session once per decoded image, reuses it while the same
  `mediaModel` is active, and cancels the previous job when the media changes. A different image gets
  a new session; the old one is disposed.

The explicit gate is **`segmentationScore >= 0.6`**. `blmo` compares
`maskInfo.segmentationScore` with `blns.a()`, and `blns` reads that float from the Phenotype-backed
config object `cvfs`, whose default is `0.6`. Below it: no cutout, a cancelled segmentation event,
and the normal viewer remains.

The result is cached as `blkz` / `SegmentationResult(mediaModel, inputBitmap, maskInfo)` inside the
view model. A repeat long-press on the same photo can reuse the mask; a page change or
`onCleared()` releases it.

### 2.3 The menu and what the actions actually do

The overlay is a full-screen Compose view (`photos_stickers_overlay.xml` → `ComposeView`), inflated by
`blne` / `blmq`. The visible action card is rendered by `blnb` + `blmv`:

- an **8 dp** rounded surface with `photos_stickers_menu_padding`, anchored to the selection by a popup
  positioning strategy (`blmf`) rather than a bottom sheet;
- **up to two** icon-and-label rows; each row receives an enabled flag from the overlay state (`!this.a`):
  - **Copy sticker** — `R.drawable.gs_sticker_vd_theme_24`,
    `R.string.photos_stickers_copy_sticker_button`;
  - **Copy photo** — `R.drawable.gs_content_copy_vd_theme_24`,
    `R.string.photos_stickers_copy_photo_button`.

The callbacks are `onCopyStickerPressed` and `onCopyPhotoPressed` (`bkic` cases 4 and 5). Copy sticker
logs `COPY_STICKER` and `SAVE_STICKER`, creates the sticker from the mask, writes it to the user's
Stickers collection (the build contains *"Failed to get backed up stickers for account %d"*, so the
saved artifact can sync; the inference itself is local), and puts it on the clipboard. The strings are
explicit about the model:

- *"To create a sticker, press and hold on the subject in a photo. Tap 'Copy Sticker.'"*
  (`photos_stickers_empty_state_body`)
- *"Stickers you create are automatically saved inside Collections."*
  (`photos_stickers_sticker_created_dialog_body`)
- *"Paste this sticker in your chats, socials and more."*
- *"Copy sticker"*, *"Copy photo"*, *"Copying sticker…"*.

So the **evidenced action set is Copy sticker + Copy photo**, plus automatic save to the Stickers
collection. There is no
Share, Add to, or Edit button in this card. Share is mentioned only as a downstream consequence of
pasting the copied sticker; the string *"Encountered error while sharing sticker"* exists, but no share
action is bound in the overlay. Treat "Share" as an Android share-sheet follow-on, not a Google Photos
button.

The saved sticker is a real file with alpha, XMP and a fingerprint: strings *"Failed to compress
sticker bitmap"*, *"Failed to save sticker file to storage"*, *"Exception occurred while writing
sticker XMP data"*, *"Failed to generate fingerprint for sticker"*, *"GPhotosSticker"*. The exact
container (PNG vs WebP) was not recovered; [I].

### 2.4 Lift, drag, scale, rotate, drop — what is actually there

| Question | Evidence | Confidence |
|---|---|---|
| Is there a lift animation? | `debug.photos.enable_stickers_lift_animation` flag; `blnb.a` holds an `Animatable<Float>` initialised to `1.0f` and scales the cutout around the selection rect. | D for the scale primitive; I for the target value |
| What is the lift scale? | The animation callback (`bida`, cid 19) is not decompilable in this build. No constant was recovered. | **Unknown** |
| Does the cutout follow the finger? | The overlay is anchored by a popup positioner (`blmf`) and the action card is laid out around the selection. No drag handler was found in the cutout overlay. The viewer's pager motion is explicitly intercepted while the overlay is active (`MotionInterceptLinearLayout` + `blnc`). | I (absence of evidence) |
| Scale / rotate with two fingers? | No evidence in the sticker overlay. | I |
| Drop targets? | No evidence. The only destinations are the clipboard and the Stickers collection (account-backed). | I |
| Is it a layer in a non-destructive editor? | No. It is a viewer overlay; the saved sticker is a derivative file. The editor is a separate pipeline. | D |
| Background treatment | A scrim colour exists next to the contour colours (`blnb.b` = 30 % black), and the scrim fades over 167 ms. The photo itself stays put; the cutout is drawn above it. | D for the colour/fade; I for exact application |

This matters for Luma: **no evidence for drag/scale/rotate/drop was found in this build.** The only
proven gesture is long-press → lift → Copy.

### 2.5 Failure, cancellation and memory

The sticker path is unusually honest about failure, and Luma should copy the taxonomy, not the code:

| Failure | Evidence | Confidence |
|---|---|---|
| Model absent | `blnz` catches `blkw` → *"Segmentation model not found"*, status `UNSUPPORTED`; UI can force a download (`debug.photos.force_download_segmentation_model`). | D |
| No mask | *"Mask not found"*, `UNSUPPORTED`. | D |
| Native status not OK | `StatusNotOkException` mapped through `bllh` codes, logged as *"NativeSegmenter failed to segment."* | D |
| Low score | *"Segmentation mask score below threshold"*, `CANCELLED`. | D |
| Cancellation | `CancellationException` → `cancelled` event; `nativeCancelAll` exists; the job is cancelled when the media changes or the view model clears. | D |
| Memory | `Photos.StickersSegmentationMemoryDiff` / `Photos.StickersSegmentationMemorySnapshot` trace slices around segmentation. | D |
| Empty result | *"Segmentation result does not exist"* when copy is pressed without a mask. | D |
| Storage | *"You're out of storage. You need more storage to automatically save new stickers."* | D |

The memory behaviour is bounded by construction: one session per image, a byte mask (not a colour
bitmap), a cached `SegmentationResult`, and a decode that is a preview rather than the original. The
exact decode size is not exposed at the call site; [I].

---

## 3. The suggested cutout ("shimmer")

This is the most interesting part of the teardown and the easiest thing to over-copy.

### 3.1 Trigger chain

The suggestion is a Compose overlay slot, not a per-photo loop:

1. The photo pager registers a shimmer slot (`blnq`, a `bafk` factory returning a `bafj` composable).
2. When the page's overlay slot is bound, it asks `bllv.c(media)` whether a suggestion is allowed.
3. If yes, `blno` runs the same on-device segmentation with `SHIMMER_STICKER`, scores the mask, and
   builds `blnm(context, mask, count, durationMs, enableLift, …)`.
4. `blnm` renders `blnb.d(...)`, which draws the cutout, the contour and the action affordances.

The automatic pass is a *separate* request from the long-press. It has its own priority
(`STICKERS_SHIMMER`), its own eligibility checks, and its own event name (`SHIMMER_STICKER`).

### 3.2 The gates (this is the product design)

All of these are direct reads from `bllv`, `blno`, `blmo` and `cvfs`:

| Gate | Value / behaviour | Confidence |
|---|---|---|
| Mask score | **0.94** for the automatic shimmer (vs 0.6 for explicit long-press). | D |
| Minimum interval | **2000 ms** between suggestions (`bllv.b` timestamp; `blns.j`). | D |
| Suggestion budget | `count = 1`; if the config is `<= 0`, shimmer is disabled. | D |
| Window | **6000 ms** total. | D value; I semantics |
| User setting | "Show shimmer" switch; off means no suggestion. | D |
| System animation setting | The settings subtitle says: *"To show shimmer, turn off 'Remove animations' in your device's Accessibility settings."* The check is in `blkx` / `vrn.c()`. | D for the copy/setting; I for the exact API |
| UI occupancy | If any current UI surface claims the shimmer slot (`bafl.h().e()`), it logs *"Shimmer blocked by UI"* and does nothing. | D |
| Media eligibility | A media predicate (`blkx.a(media)`) plus the viewer's own eligibility; not every item. The exact rules were not recovered. | D call site; I rules |
| Video | The same media gate is expected to exclude video; no video-specific branch was read. | I |

The 0.94 vs 0.6 split is the single most transferable idea: **explicit intent tolerates a much lower
confidence than an unsolicited suggestion.** Google is willing to be wrong after a long-press (the user
can try again) but almost never wrong when it outlines something on its own.

### 3.3 What is drawn

The contour is built from `MaskInfo.contours` through `bmzz.l(mask, rect)` and drawn by `bqag`:

| Property | Value | Confidence |
|---|---|---|
| Stroke width | **4 dp** (`gnb.fd(4.0f)`). | D |
| Blur | `BlurMaskFilter(1.0f, NORMAL)` — a 1 px soft edge. | D |
| Corner treatment | `CornerPathEffect(strokeWidth)` — rounded joins at the same 4 dp. | D |
| Gradient | Vertical `LinearGradient`, colours `[white α0, white α0.8, white α0]`, positions `[0, 0.5, 1]`, `CLAMP`. | D |
| Band height | 400 px total (`f2 - 200` to `f2 + 200`). | D |
| Scrim colour | 30 % black (`blnb.b`). | D for the literal; I for use |
| Cutout | The decoded bitmap clipped by the mask path, scaled around the selection rect. | D |

White is not a theme colour in Google Photos; it is a deliberate contrast choice that works on most
photos. It is also why the effect can disappear on a white sky, a bright wall or a document — a real
limitation. Luma should not repeat it as a single stroke; use a dual-stroke rim instead.

### 3.4 The animation, exactly

`blna.d(...)` is the whole sequence:

1. Snap the gradient centre to `image.bottom + 200 px`.
2. Set `shimmerVisible = true`.
3. `animateTo(image.top - 200 px, tween(durationMillis = 4000, delayMillis = 0, easing = …))`.
4. Set `shimmerVisible = false`.

| Property | Value | Confidence |
|---|---|---|
| Travel | bottom + 200 px → top − 200 px (the band enters and exits the frame). | D |
| Duration | **4000 ms** for the travel. | D |
| Easing | The spec object is `tween(4000, 0, bwt.a, 2)`; `bwt.a` is a Compose easing constant, most likely linear. | I |
| Repeats | One pass per suggestion (`count = 1`). | D auto path; I manual |
| Total window | 6000 ms; the remaining 2000 ms is the settle/afterglow before dismissal. | I |
| Scrim | `fadeIn(tween(167))` / `fadeOut(tween(167))`. | D |
| Loop on scroll | None in the auto path; the overlay is tied to the page's overlay slot. | D slot; I scroll |
| Per-frame work | One gradient shader and one path; no bitmap blur, no particles. | D |

That is a **4-second single sweep**, not a perpetual pulse. It is also why the feature can be turned
off without losing anything: the information ("this is liftable") is carried by the contour, not by the
motion.

**One caveat.** The auto path (`blne`) passes `count = 1`, `window = 6000`; the photo-fragment overlay
(`blmq`) passes `Integer.MAX_VALUE` and `1000` to the same composable. That could be a repeating
held-state variant rather than the auto suggestion. Only the **auto suggestion's one-pass behaviour**
is claimed here; the manual mode's repeat semantics are [I] and not used in the Luma design.

### 3.5 Haptics, sound, and reduced motion

- No sticker-specific haptic call was found in the cutout path. The repo-wide haptic strings are
  generic. Do not claim a haptic tick on the shimmer; **none is evidenced** [I].
- No sound.
- Reduced motion is handled by suppressing the shimmer entirely, per the accessibility notice. That is
  a strong, honest choice: if animation is off, the unsolicited suggestion is off.
- The setting is an explicit opt-out ("Show shimmer"), not a hidden long-press.

### 3.6 Why it avoids false suggestions

Five independent brakes:

1. **0.94 score** — a much higher bar than the manual 0.6.
2. **A single subject slot** — if another surface owns the slot, no suggestion.
3. **A 2 s interval and a one-shot budget** — no repeated nagging.
4. **A 6 s window** — the suggestion expires; it does not persist.
5. **A user setting and the system animation setting** — two ways to never see it.

The weakness is that it still runs *unsolicited* on a photo the user just wanted to look at. Luma can do
better by making the suggestion rarer and quieter, or by making it intent-only.

---

## 4. Text selection

### 4.1 Two different systems, often conflated

| System | Where it lives | What it does | Evidence | Confidence |
|---|---|---|---|---|
| **MagicMode text** | Inside the photo viewer, Compose overlay | Detects text on the photo, shows line highlights, enters a copy mode with **Copy All** / **Close**. | `badu` (overlay mixin), `bady` (`MagicModeTextViewModel`), `badv` (`MagicModeTextUiState`), `badq` (`MagicModeTextOcrDel`), `R.string.photos_photofragment_magicmodetext_*`. | D |
| **Google Lens** | Lens SDK / external Lens flow | "Select text in image", **Copy text**, **Listen**, **Search**, **Translate**; "Search inside this photo". | `photos_mediadetails_lens_*`, `photos_suggestedactions_lens_*`, `com.google.lens.sdk.LensApi`, `LENS_COPY_TEXT`, `PhotosOneLensLaunchEvent`. | D for presence; O for Lens owning the selection UI |

The in-Photos overlay is not a text editor. It is a **copy surface**: detect, highlight, copy all. The
word/line/handle selection people associate with Google Photos is the Lens experience.

### 4.2 The OCR path

| Step | Evidence | Confidence |
|---|---|---|
| Entry | A deliberate action: the "Copy Text" accessibility description / overlay stub; no automatic overlay on every photo. | D |
| Bitmap | Decoded through Glide with `.S(1024, 1024)` — a 1024 cap. | D |
| Recognizer | `play-services-mlkit-text-recognition` and `com.google.mlkit.vision.text.TextRecognizer` are in the build; `badq` is the OCR delegate (`MagicModeTextOcrDel`) and wraps a task. | D for dependency/class; I for the exact `TextRecognizer` call |
| Output | `MagicModeTextUiState(hasText, isCopyModeActive, isLoading, gleams, fullTextWithLineBreaks)`. | D |
| Geometry | `DrawableTextGleam(normalizedBoundingBox=…)`; `BoundInfo(textLineBounds=…)`. Bounding boxes are normalized, not screen pixels. | D |
| Empty result | `hasText=false`; the overlay has nothing to show. | D |
| Cancellation | The view model cancels the OCR job on clear; the delegate has a `volatile boolean` cancel flag. | D |

The 1024 cap is a good default: enough for a receipt or screenshot, cheap enough to run on demand, and
it does not require the original decode. Google does not re-OCR on zoom; the overlay is a vector layer
over the photo.

### 4.3 The selection model

- The overlay draws **line-level gleams** (normalized boxes) over detected text. The state has a
  single `fullTextWithLineBreaks`, not a map of words.
- **Copy mode** is a boolean; when active, the overlay offers "Copy All" and "Close". That is a
  whole-block copy, not a drag-handle selection.
- Lens adds chips for Copy text / Listen / Search / Translate. It is a separate surface with its own
  selection mechanics; those mechanics are not in this APK (the Lens SDK is a client to the Google
  app).
- No evidence of word-level handles, caret placement, or per-character selection inside Photos' own
  overlay [I].

### 4.4 On-device status

- OCR: on-device in this path. The `play-services-mlkit-text-recognition` dependency and
  `TextRecognizer` are present; the exact packaging (bundled model vs Play Services-managed) is not
  proven, but the bitmap is handed to a local task and never to a network call in this path.
- Translation: `ON_DEVICE_TRANSLATOR_TRANSLATE` and `TRANSLATE` events exist; ML Kit on-device
  translation is a separate downloadable model. The Lens "Translate" chip may route to Lens/cloud
  depending on the build and region. Do not claim all translation is local [I/O].
- Search: Lens search is a Lens/Google surface; the in-Photos "Search inside this photo" section is a
  Lens entry point. Luma should not imitate a cloud search from a local gallery.

---

## 5. Animation and feel ledger

Separating what the artifact proves from what is taste.

### 5.1 Evidenced

| Moment | Value | Confidence |
|---|---|---|
| Photo fade in viewer (existing pipeline) | 200 ms, old layer fades out over new | D (companion teardown) |
| Sticker scrim | fade in/out 167 ms | D |
| Shimmer travel | 4000 ms, one pass | D |
| Shimmer window | 6000 ms | D value; I semantics |
| Shimmer band | 400 px tall; ±200 px around the animated centre | D |
| Shimmer stroke | 4 dp, 1 px blur, 4 dp corner radius | D |
| Manual mask gate | 0.6 | D |
| Auto mask gate | 0.94 | D |
| Suggestion interval | 2000 ms | D |
| Suggestion budget | 1 | D |
| OCR bitmap cap | 1024 × 1024 | D |
| Cutout lift | an `Animatable<Float>` starting at 1.0 | D |
| Cutout drag/rotate | not evidenced | I |

### 5.2 Not recovered

- The lift scale target and spring. Google's callback is not decompilable; no constant appears in the
  surrounding class.
- The exact easing of the 4000 ms sweep.
- The exact `blnm` semantics of `count` / `duration` (read here as one pass / 6000 ms window).
- Any haptic on lift or shimmer.
- Whether the automatic pass ever runs on video.
- The model URL, hash and bytes for `raid_foreground_mosaic_512_qat_tpu_26.tflite.enc`.

### 5.3 Taste inference (do not present as Google fact)

- The lift *feels* like a 1.02–1.05 scale with a soft contact shadow; the only proof is the
  `Animatable` at 1.0. **P**
- The white 4 dp contour reads as a "marker" outline, not a premium material. **P**
- A 4 s sweep on a photo the user did not ask to edit is long enough to feel like a demo. **P**
- A 0.94 gate is the right *shape* of idea, but the exact number is Google's model, not Luma's. **P**

---

## 6. Luma: the design

### 6.1 Design intent

**The photo is the interface. A cutout is a held object, not a sticker store.**

- **Reader:** someone showing, sending or reusing one photo. They are in the viewer, often one-handed,
  often in a hurry, sometimes in a dark room.
- **Emotion in the first second:** *"It picked the right thing."* Not *"look at this AI effect."*
- **Action:** copy or share the subject, or take it into the editor. One decision, then back to the
  photo.
- **Hook:** the contour lands on the actual edge of the thing they pressed, and the photo dims by a
  few percent — the room notices, the photo does not perform.
- **The best version of this:** a lifted object that feels physically held — a 1.5 dp rim light, a
  critically damped 2 % scale, and a small paper card of actions that appears where the thumb already
  is. No sweep, no sparkle, no "Sticker Created!" confetti.

Luma is not Google Photos. It is local-first, it owns its motion language, and it ships both pearl and
Umber. The design below uses Luma's tokens (Ivory100 `#F6F2EB`, Taupe900 `#30261B`, Bronze700
`#7A542E`, Night950 `#12100D`, Parchment100 `#F1E9DD`, Bronze300 `#CFA373`) and Luma's springs
(`focus` 900/1, `carry` 600/1, `glide` 380/1) rather than Google's numbers. All timings below are
**targets** to tune on a Pixel 9 benchmark build; none is a measurement.

**Local-first contract.** Segmentation, mask refinement, contour extraction, OCR and text geometry
never leave the device. The only network paths are an explicit model download when a slot is missing,
and a share the user initiates. Telemetry is counts, durations and failure classes — never pixels,
mask bytes, recognized text or a photo identifier sent to a service.

### 6.2 Build now — the cutout

**Gesture and state machine**

```
Idle
  └─ long-press on photo (≥ 400 ms, at fit scale, not on chrome)
       ├─ move > touch slop before threshold → cancel; pager/zoom wins
       └─ threshold → HapticFeedbackType.LongPress
            └─ Segmenting (coarse)
                 ├─ score < gate → "No clear subject here. Tap the subject to try again."
                 ├─ model missing → honest download row
                 └─ score ≥ gate → Lifted
                      ├─ one-finger drag on the subject → move (bounded by photo rect)
                      ├─ two-finger pinch/rotate → scale/rotate the held layer
                      ├─ release ("drop") → settle with `carry`; no snap, no bounce
                      ├─ action card → Copy / Share / Save sticker / Add to / Edit
                      └─ tap outside, Back, drag down, page change, screen off → Dismiss
```

**Why the viewer can afford a cutout mode.** The viewer already owns one-finger pan, two-finger zoom
and horizontal paging — but only while it is *not* holding a subject. Long-press is a deliberate mode
change: the pager is blocked, the photo's zoom is suspended, and the finger now manipulates the held
layer. That is unambiguous because the mode is visible (scrim, rim, card) and dismissible from every
edge. Scale/rotate live here too, because they are the same physical idea as moving a held object. A
durable, layered composition still belongs in the editor; "Edit" opens the cutout as a
non-destructive layer there. This is more capable than Google's overlay (which only copies) without
turning the viewer into an editor.

**Segmentation strategy**

| Stage | Model | Input | Output | Budget |
|---|---|---|---|---|
| Coarse (first lift) | MagicTouch (CPU-first, low-end) or EdgeTAM encoder + point decoder | preview ≤ 1280 long side, stretched square | 256² mask + contours | p50 ≤ 300 ms, p95 ≤ 800 ms |
| Refine (on demand) | EdgeTAM point decoder; the automatic suggestion may use BiRefNet_lite end-to-end | same preview | 1024² mask | p50 ≤ 250 ms after coarse |
| Cached | — | — | `SegmentationResult` keyed by `(assetId, revision, model@version, promptHash)` | LRU ≤ 8 MB |

- Decode **once** at `min(display long side, 1280)` for segmentation; never decode the original.
- Use `Bitmap.Config.ALPHA_8` for the mask. 1024² is 1 MiB; 256² is 64 KiB. The contour is a few
  thousand floats, not a bitmap.
- The mask cache is revision-keyed, so an edited or replaced photo never reuses a stale mask.
- Drop the session and the preview on dismiss, on page change, on `onTrimMemory`, and after 1 s idle
  in the lifted state.
- Run the encoder once per image, not per tap. A second tap is a decoder call, not a new encoder.
- Cancel with a `Job` and, where the slot supports it, the native cancel; check `isActive` between
  stages. UI cancellation must complete within one frame.

**The lift (visual)**

- Scale **1.0 → 1.02**, `carry` spring (k=600, ζ=1, 240 ms), transform origin at the selection
  centroid. Not 1.05; this is a photograph, not a toy.
- No drop shadow. The lens language says shadow-based lift falls apart in Umber. Use:
  - a **rim light**: 3 dp `canvas`/`Night950` at 35 % under a 1.5 dp `surface`/`Parchment100` stroke;
  - a **scrim** from the theme surface: `canvas` at 22 % in pearl, `Night950` at 32 % in Umber;
  - the photo stays in place; the subject does not float away from its own geometry.
- The rim is drawn from the contour path, not a blurred bitmap. One path, one stroke, one shader.
- The action card appears after the lift settles (not simultaneously), `focus` spring, 8 dp from the
  selection edge; if the selection is within 96 dp of the bottom, it docks above the bottom chrome
  instead of covering the subject.

**The action card**

One surface, 16 dp radius, `surface` in pearl / `Night800` in Umber, 8 dp padding, 48 dp rows, icon +
label, separated by 8 dp. Five actions, no overflow:

| Action | Behaviour | Notes |
|---|---|---|
| **Copy** | PNG with alpha to the clipboard (`ClipboardManager` + `ClipData` + `FileProvider` URI). Toast: *"Subject copied."* | The primary action. No dialog. |
| **Share** | `ACTION_SEND`, `image/png`, `FLAG_GRANT_READ_URI_PERMISSION`. | Android share sheet only; no backend. |
| **Save sticker** | Write to Luma's local `Stickers` collection (a normal album/collection, reversible). | No cloud, no "sticker store". |
| **Add to** | Album/collection picker. | Reuses the existing picker. |
| **Edit** | Open the editor with the cutout as a non-destructive layer. | This is where move/scale/rotate/drop live. |

Copy and Save are different: Copy is ephemeral; Save creates a durable local derivative with a
recipe/asset link. The UI says which one happened. No "Sticker Created!" modal; a quiet snackbar with
Undo for Save.

**Cancellation and background**

- Tap outside, Back, predictive back, drag-down, page change, screen off, or a call: dismiss, cancel
  inference, release the session, restore chrome.
- The background is a scrim, not a blur. No expensive real-time blur.
- The viewer's pager is blocked while the cutout mode is active (the same idea as Google's
  `MotionInterceptLinearLayout`). The photo's own pan/zoom is suspended; one-finger drag moves the
  held subject, two-finger pinch/rotate transforms it. Dismiss restores the viewer exactly.
- Process death: the cutout is not persisted; reopening the photo starts at Idle. The saved sticker is
  the only durable artifact.

### 6.3 Build now — suggested subject, without nagging

Do **not** ship Google's 4 s sweep on every photo. Ship a suggestion that is rarer, shorter and
strictly opt-out.

**When it may run**

- The viewer has been settled on one photo for **500 ms**.
- The photo is not a video, not a screenshot/document, not a panorama wider than 3:1.
- The user has not opted out (`Settings → Viewing → Suggest subjects`, default **on** but quiet).
- The system "Remove animations" setting is off; if it is on, **no automatic suggestion at all**
  (same honesty as Google, but without the explanatory nag).
- Battery > 20 %, thermal status < `MODERATE`, not in battery saver.
- The asset has not been suggested in this session; after a dismissal, suppress for 30 days.
- At most **one** automatic inference per photo per session.

**The gate (Luma's own, calibrated — not Google's 0.94)**

- segmentation score ≥ **0.90** (calibrate; the shape matters more than the number);
- subject area between **6 % and 60 %** of the frame;
- one dominant connected component; discard masks with many small islands;
- the mask does not cover > 80 % of a document-like page;
- if a face detector finds a face, the mask must overlap it or be a clear object, not a random patch.

**What it looks like**

- A **1.5 dp contour** fades in over **220 ms**, holds **900 ms**, fades out over **260 ms**. No
  sweep, no gradient band, no loop, no scrim, no haptic.
- The colour is the same rim as the lifted state, at 80 % alpha. It reads as a quiet edge, not a
  selection.
- Tapping the contour is equivalent to long-press; long-press anywhere still works. The hint is a
  shortcut, not the only route.
- In reduced motion: no hint at all. The user can still long-press.
- Never in the grid, never during scroll, never on a photo that is still decoding or still in the
  open transition.

This is the "suggested subject" without the sticker-store energy: it teaches the gesture once, on a
photo where the model is confident, and then gets out of the way. **The hint is not the cutout.** It
never lifts, dims, opens the card or runs the refine pass; it only says "this edge is available".
Intent still starts the cutout.

### 6.4 Build now — text selection

**Entry (deliberate, not automatic)**

- A **Text** chip appears in the viewer chrome only when the OCR ledger has committed lines for the
  current revision, and only after the user taps to show chrome. It is a quiet affordance, not a
  permanent overlay.
- Details also exposes a **Text (N lines)** row; TalkBack exposes a custom action **Select text**.
- No auto-highlight on every screenshot; no OCR on scroll; no OCR while the photo is still decoding.

**Overlay**

- Reuse `OcrResultLine(text, confidence, normalizedQuad)` from `core/ml` — the geometry already exists
  and is normalized to the image, not the screen.
- Dim the photo by 12 % (pearl) / 20 % (Umber). Draw each line quad with a 1.5 dp `Bronze700` /
  `Bronze300` border and an 8 % fill.
- Selected line: 16 % fill, 2 dp border, and two 48 dp handles at the line's leading/trailing edge
  (visual 2 dp, hit area 48 dp).
- **Word-level selection only when the recognizer returns per-word quads.** Luma's PP-OCRv6 line
  output is line-level; do not fabricate word boxes. Line selection is the honest default. If a
  future model gives word boxes, the same overlay can select words without changing the geometry
  contract.
- Drag a handle to extend by line (or word when available). Drag on empty photo pans the image; pinch
  zooms and the overlay follows the same matrix. No re-OCR on zoom.
- Long-press a line for a magnifier only if needed; the system text magnifier does not apply to image
  coordinates, so build a small lens if the experiment shows it helps.

**Actions**

- **Copy** — the selected text, exact characters, no trailing newline surprises.
- **Search** — open Explore/Search with the selected text quoted. Exact-match retrieval, not an
  embedding guess. Preserve the query so Back returns to the photo.
- **Translate** — only when an on-device translator slot is present and the language pair is
  supported. Otherwise **do not show the action**; do not ship a dead button or a cloud fallback.
- **Copy all** — in overflow, for the whole page.
- If confidence is low: show the line at a lower opacity and say *"Some text may be unclear"* only
  after the user asks. Never invent words.

**Geometry and accessibility**

- Store quads in normalized image coordinates; transform to screen with the viewer's matrix. A line
  remains selectable at any zoom, rotation or letterbox.
- Each line is a virtual accessibility node: *"Line 3 of 12: …"*. Custom actions: Copy, Search,
  Translate (when available). Handles have 48 dp targets and content descriptions.
- Use the app theme's surface tokens for the scrim, and keep the line/text colours from the theme.
  Do not force a dark overlay the way Google Photos does; a pearl viewer should stay pearl.

### 6.5 Build now — fallbacks and honesty

This is part of the feature, not an edge case.

| Situation | What the user sees | What the app does |
|---|---|---|
| Model missing | A row: *"Subject tools need the on-device model. Download on Wi-Fi."* with the real size from the model pack and a Download action. Long-press does not fake a mask. | No inference; the viewer still works. |
| Model missing and offline | *"Connect to download the on-device subject model. Everything else still works."* | No inference; no retry loop; the download is user-initiated. |
| Low confidence (manual) | *"No clear subject here. Tap the subject to try again."* | One retry with the new point; no action card. |
| Low confidence (auto) | Nothing. | No hint, no log spam, no nag. |
| Segmented but tiny/large | No lift; same message as low confidence. | Area gate. |
| No text | *"No text found in this photo."* only after the user taps Text. | Overlay stays closed. |
| OCR low confidence | Lines shown at lower opacity; *"Some text may be unclear"* on request. | No fabricated words. |
| Video | *"Pause the video to lift a subject."*; Text disabled with *"Text is available on paused frames."* | Frame capture at the playhead only when paused. |
| Huge image / 200 MP | No spinner; the cutout arrives from the preview. If refine takes > 250 ms, a 2 dp progress arc at the press point. | Decode ≤ 1280; never full-res; tile path untouched. |
| Thermal throttled / battery low | Auto hints off. Manual still allowed with the lightest model until `THERMAL_STATUS_SEVERE`; then *"Subject tools are cooling down. Try again in a moment."* | Gate on `PowerManager` thermal status and battery saver. |
| Out of storage (Save) | *"Not enough space to save this sticker."* with the required size and a different destination. | Write to a temp file, finalize only on success. |
| Share target missing | Standard share sheet empty state. | No custom backend. |
| Permission revoked / file gone | *"This photo is no longer available."* | Cancel, close, return to the viewer. |
| Process death | Viewer returns to the photo; no cutout state. | Nothing persisted except saved stickers. |

### 6.6 Experiment-gated

These need a model, data or a backend Luma does not have. They are not "later"; they are gated on a
specific capability, and the UI is absent until the gate passes.

| Capability | Why gated | Gate to pass |
|---|---|---|
| **Remove / inpaint background pixels** | Needs a generative inpainting model; none is slotted. | On-device inpaint model with acceptable quality on hair/glass; < 1.5 s; < 300 MB. Until then, "remove background" is not offered. |
| **Translate** | Needs an on-device translation model and language packs; cloud translation violates local-first. | Translator slot present, language pair supported, model downloaded; otherwise the action is absent. |
| **Server-quality segmentation / cloud refine** | Violates local-first and the privacy contract. | Not planned. Local models only. |
| **Pets / arbitrary objects beyond the current models** | EdgeTAM is generic, but quality on pets, thin straps, glass and fur is unmeasured. | 100-photo evaluation with hair/straps/glass; if the mask is not better than the manual tap, do not surface a "pet" promise. |
| **Video subject tracking / cutout** | Needs temporal propagation and a video-capable slot. | EdgeTAM video mode qualified on Pixel 9; per-frame mask budget; cancel on scrub. |
| **Word-level text selection** | Depends on per-word quads from the recognizer. | PP-OCRv6 word boxes or a second model; otherwise line-level only. |
| **Social / sticker-store integrations** | Need a backend and an account model; Luma is local. | Android share sheet is the integration. No store. |
| **Automatic subject suggestions on every photo** | Needs a calibrated gate and a battery/thermal policy. | The Build-now hint ships with a gate; "on every photo" is not a goal. |

### 6.7 Visual and motion tokens

| Element | Pearl | Umber | Motion |
|---|---|---|---|
| Scrim | `canvas` @ 22 % | `Night950` @ 32 % | 160 ms fade; snap under reduced motion |
| Contour rim (under) | `canvas` @ 35 %, 3 dp | `Night950` @ 45 %, 3 dp | static |
| Contour rim (over) | `surface` @ 95 %, 1.5 dp | `Parchment100` @ 95 %, 1.5 dp | 160 ms fade-in |
| Lift scale | 1.0 → 1.02 | same | `carry` (600/1, 240 ms), interruptible |
| Action card | `surface`, 16 dp radius, 8 dp padding | `Night800`, same | `focus` (900/1, 195 ms), 8 dp offset |
| Action row | 48 dp; ink label; 20 dp icon | `Parchment100` label; `Bronze300` icon | press 90 ms |
| Save snackbar | `snackbar-bg` | `Night760` | 150 ms; Undo |
| Text line | `Bronze700` 1.5 dp + 8 % fill | `Bronze300` 1.5 dp + 8 % fill | 120 ms fade |
| Text selected | 16 % fill + 2 dp | same | 120 ms |
| Suggestion hint | rim at 80 % | rim at 80 % | 220 ms in, 900 ms hold, 260 ms out; none under reduced motion |

Rules:

- Animate only `graphicsLayer` (scale/alpha/translation) and draw alpha. Never layout.
- One `Animatable` per value that a finger can touch; stop on pointer down; retarget from the current
  value and velocity. No fire-and-forget `animate*AsState` for the lift.
- No bounce, no elastic. Critically damped only. Exits are faster than entrances (~75 %).
- No looping animation. The suggestion is one shot; the contour is static.
- No blur, no shadow animation, no per-frame bitmap work. The rim is a path stroke.
- Haptics: one `LongPress` at threshold, one light tick when the mask lands (if the system allows),
  one `Confirm` on Copy/Save. Never per frame, never on the suggestion.

### 6.8 Performance budgets

Targets for the Pixel 9 (`benchmark` build, physical device). These are budgets to verify, not claims.

| Stage | Budget | How to measure |
|---|---|---|
| Viewer settled → auto hint contour | p50 ≤ 350 ms, p95 ≤ 900 ms; cancel if > 1.2 s | `FrameTimeline` + `Trace` slice from settle to first contour frame |
| Long-press → first contour (coarse) | p50 ≤ 300 ms, p95 ≤ 800 ms | `Trace` from `LongPress` to `Canvas` invalidate |
| Long-press → action card enabled | p50 ≤ 500 ms, p95 ≤ 1100 ms | Same trace, plus mask score |
| Refine to 1024² | p50 ≤ 250 ms after coarse | Decoder/encoder slices |
| Text overlay first frame | ≤ 80 ms after lines are available | `FrameTimeline` |
| OCR (1024 screenshot) | p50 ≤ 400 ms, p95 ≤ 900 ms | `Trace` around PP-OCR |
| Jank during lift | 0 frames > 16.7 ms; ≤ 2 dropped frames | `FrameTimeline`, 120 Hz device |
| Transient memory | ≤ 64 MB above viewer baseline | `Debug.getNativeHeapAllocatedSize`, `dumpsys meminfo` |
| Mask cache | ≤ 8 MB, revision-keyed | Cache counters |
| Cancellation | UI stops ≤ 16 ms; native cancel ≤ 1 frame | Trace |
| Auto inference | ≤ 1 per asset per session; 0 during scroll | Counters |
| Thermal/battery | auto hints off at `MODERATE`+ or < 20 % battery | `PowerManager` + `BatteryManager` |

Hard rules (already in the repo):

- No decode, inference, OCR or DB on the main thread.
- No allocation in draw/gesture callbacks; the contour path is built off-thread and reused.
- No full-screen recomposition because the mask progress changed; read progress in the smallest leaf.
- No layout shift when the card appears; the photo does not resize.
- The feature works with zero models (fallback), and with the `:ml` process dead (honest error).

### 6.9 Accessibility, both themes, TalkBack

- **Long-press is not discoverable.** Add a **Subject** custom action to the viewer's accessibility
  actions and a **Subject** row in the More sheet. Long-press remains the fast path.
- Announce the state: *"Subject lifted. 5 actions."* The action card is a real focus scope; Back
  dismisses it before the viewer.
- Action rows are 48 dp, labelled, and have content descriptions that say the outcome ("Copy subject
  with transparent background").
- The contour is decorative to TalkBack; the subject's bounding box is the accessible node.
- Text lines are virtual nodes with line numbers and text. Handles are 48 dp with *"Start of
  selection"* / *"End of selection"* descriptions.
- Both themes are first-class. The rim is dual-stroke so it survives a white sky and dark hair; the
  scrim is theme material, not black.
- Reduced motion removes: the suggestion entirely, the lift scale (a 100 ms fade instead), the card
  spring (a 100 ms fade), and the text overlay fade (snap). Nothing becomes unusable.
- Large font: the action card grows vertically; the photo area shrinks, never the labels. The card
  scrolls if it must, but five rows should fit on a 360 dp-wide phone.

---

## 7. The cheapest experiments

Each one is designed to invalidate a design choice before it becomes code.

| # | Question | Method | Pass gate |
|---|---|---|---|
| 1 | Is long-press → contour fast enough on a Pixel 9? | 50 photos (portrait, group, pet, product, document, night); EdgeTAM GPU vs MagicTouch CPU; cold and warm; `Trace` + `FrameTimeline`; peak RSS. | p50 ≤ 300 ms coarse, p95 ≤ 800 ms; no jank; < 64 MB transient. |
| 2 | Is the 0.90 auto gate right for Luma? | 200 photos; score distribution for masks a human accepts/rejects; simulate the 0.90 gate; count false hints. | < 5 % false suggestions; < 15 % missed obvious subjects; dismissal rate < 20 %. |
| 3 | Does the contour read on bright skies, dark hair and busy backgrounds? | 12 photos × pearl/Umber × dual-stroke vs single white vs Google-style white; 5 people rank legibility and taste. | Dual-stroke wins or ties on legibility; no "marker" votes. |
| 4 | Is the lift scale 1.02 enough to feel held? | A/B 1.00 / 1.02 / 1.04 with the `carry` spring; 10 users; measure "did it move?" and "did it feel like a sticker?". | 1.02 is noticed as intentional, not as a jump; 1.04 is called "toy". |
| 5 | Does the action card fit and stay reachable? | 360 dp, 412 dp, 600 dp, landscape; 5 actions; thumb reach; TalkBack traversal. | All rows ≥ 48 dp; no card under the gesture bar; 5 rows fit or scroll without hiding the subject. |
| 6 | Is line-level text selection honest and useful? | 50 screenshots/receipts/notes; PP-OCR line quads; copy success; search success; translate availability. | ≥ 95 % of selected lines copy exactly; no fabricated words; TalkBack reads every line. |
| 7 | Does the viewer gesture still win? | 20 users / robot: long-press vs pan vs pinch vs pager; 100 attempts each. | < 1 false lift per 100 long-presses; 0 blocked pans; 0 accidental page changes. |
| 8 | Does the auto hint cost battery/thermal? | 30 photos in 5 min; auto hint on/off; battery delta and thermal status. | < 2 % battery; no `MODERATE`+ thermal; auto hint skipped when throttled. |
| 9 | Does cancellation actually cancel? | Dismiss at 50/150/400 ms; page change mid-inference; screen off. | No late mask, no crash, no leaked session; RSS returns to baseline. |
| 10 | Does Save → reopen work? | Save 20 stickers; kill the process; reopen; verify alpha, revision, and collection membership. | 20/20 readable; no duplicate; Undo restores. |

---

## 8. Open questions

1. What is Google's long-press timeout? The app uses the platform/Compose default; no custom constant
   was found. [I]
2. Is there a haptic on lift? No call was found in the sticker path. [I]
3. What is the lift scale and spring? The animation callback is not decompilable; not recovered. [I]
4. Does Google support drag/scale/rotate/drop? No handler or target was found. [I]
5. Are `blnm`'s `count`/`duration` really one pass and 6000 ms? The call site reads like it; the
   composable's `b()` is not decompilable. [I]
6. Is `raid_foreground_mosaic_512_qat_tpu_26.tflite.enc` the sticker model, or the general foreground
   model used by several features? The name and the 512 input fit; the exact binding is [I].
7. Is Google's text overlay line-only? The state has `fullTextWithLineBreaks` and line gleams; no word
   map was found. [I]
8. Does Google's Translate chip run on-device? The event name says on-device translator, but Lens may
   route to cloud by region/build. [I/O]
9. How does the automatic pass treat video? No video-specific branch was read. [I]
10. What is the real false-positive rate of the 0.94 gate? Only a device study can tell. [P]

---

## 9. Build split (summary)

**Build now:** long-press subject cutout with the existing EdgeTAM / MagicTouch / BiRefNet slots; the
quiet static contour and 1.02 lift; Copy / Share / Save sticker / Add to / Edit; cancellation and the
full fallback set; line-level text overlay with Copy and Search; a confidence-gated, opt-out,
one-shot subject hint; both themes, 48 dp, TalkBack, reduced motion.

**Experiment-gated:** inpainting/remove, on-device translation, server-quality segmentation, pets and
arbitrary objects beyond the current models, video tracking, word-level text boxes, and any backend
share/sticker store.

Everything else in this document is a build decision.

---

## Appendix A — symbol map (8.0.0)

| Symbol | Identity | How proven |
|---|---|---|
| `NativeSegmenter` | JNI bridge for foreground masks | real class; `nativeMaskAtPoint`, `nativeAllObjectsMask`, `nativeAllocate`, `nativeCancelAll` |
| `MaskInfo` | mask + bbox + score + contours | real class; `toString()` field names |
| `bllt` | Segmentation view model | `SegmentationViewModel`; `CREATE_STICKER`, `SAVE_STICKER`, `STICKERS_SHIMMER_SETTING_LOAD`; `g(media, isUser, point)` |
| `blnz` | Segmentation runner / reliability | `StickersReliabilityLgr`; memory slices; status mapping |
| `bllg` | Segmentation scheduler | `SegmentationScheduler`; `nativeAllocate` + priority |
| `blkz` | `SegmentationResult(media, bitmap, mask)` | own `toString()` |
| `blmo` | `SegmentationLngPrsHdlr` | own log tag; `OPEN_STICKER_MENU`; threshold |
| `blmq` | Photo-fragment sticker overlay mixin | `stickers_overlay_photo_fragment_viewstub`; `onCopyStickerPressed` |
| `blne` | Pager sticker overlay / shimmer mixin | `stickers_overlay_viewstub`; `SHIMMER_STICKER` |
| `blnb` | Cutout + contour + card composables | `shimmer_canvas`; `bqag`; `blna`; `agon` |
| `blna` | Shimmer sweep coroutine | snap → animateTo 4000 ms → hide |
| `bqag` | Contour paint/path | stroke, blur, gradient, `drawPath` |
| `blmv` / `agon` | Action card + rows | `photos_stickers_copy_sticker_button`, `photos_stickers_copy_photo_button` |
| `blnf` / `blmf` | Popup anchor/positioner | `gpl.a(...)` returns packed position |
| `blno` | Auto-shimmer pipeline | score gate 0.94; "Shimmer blocked by UI" |
| `bllv` | Shimmer eligibility/cooldown | 2000 ms interval; settings |
| `blns` | Sticker flags + thresholds | `enable_stickers_lift_animation`, float/long providers |
| `cvfs` / `cvfr` | Config defaults | 0.6, 0.94, 2000, 6000, 3000, 1 |
| `badu` | MagicMode text overlay mixin | `photos_photofragment_magicmodetext_overlay_stub` |
| `bady` | `MagicModeTextViewModel` | `MAGIC_MODE_TEXT_OCR`; 1024 cap |
| `badv` | `MagicModeTextUiState` | `hasText`, `isCopyModeActive`, `isLoading`, `gleams`, `fullTextWithLineBreaks` |
| `badq` | `MagicModeTextOcrDel` | OCR delegate; cancel flag |
| `DrawableTextGleam` | line-box drawable | `normalizedBoundingBox` in `toString()` |

## Appendix B — constants worth citing

```
manual mask gate          0.6
auto shimmer gate         0.94
shimmer interval          2000 ms
shimmer count             1
shimmer window            6000 ms
shimmer travel            4000 ms, bottom+200 → top-200
shimmer band              400 px (±200)
shimmer stroke            4 dp
shimmer blur              1 px
shimmer corner            4 dp (stroke width)
shimmer colour            white 0 → 0.8 → 0
scrim                     30 % black
scrim fade                167 ms
OCR bitmap cap            1024 × 1024
mask                      byte alpha, maskWidth × (len / maskWidth)
```

## Appendix C — reproduce

The artifact is pinned in `validation/apks-2026-11-13/google-photos/`. The teardown lives in
`%TEMP%\gphotos-8` (not in the repo). Minimal route:

```bash
# 1. extract DEX strings and class members (Python, no full export)
python dexstr.py        # strings.txt
python dexclasses.py    # classes.txt
python dexmembers.py    # members.txt

# 2. find the defining class for a literal
python xref.py          # targets.txt -> class + method + code offset

# 3. decompile only the candidate
jadx --no-res -j 4 --single-class blnb --single-class-output out-single base.apk
```

The class names in this report are the obfuscated 8.0 names. They are not stable across builds; the
literals and the resource names are.

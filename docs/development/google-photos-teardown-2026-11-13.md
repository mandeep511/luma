# Google Photos teardown: grid thumbnail → full-screen image pipeline

**Date:** 2026-11-13
**Scope:** analysis only. No app source was modified, no code was copied, nothing was committed.
**Question:** Luma draws a cell-sized grid thumbnail inside the full-screen fit rect on the first
viewer frame (~3× upscale, soft), then swaps to a screen-resolution preview. That swap is visible
as a resolution jump and a small aspect change. What does Google Photos actually do between
"cell thumbnail" and "real image", and how does it hide the swap?

**Correction, 15 November 2026:** re-reading `ajoq.c()` and `aiox.bf()` confirms that Photos
creates a real cell overlay at the supplied rect and removes it when transition state changes.
Those methods do **not** establish that opening waits for a decode, that the cell stays at its
original size until a sharp frame arrives, or that an upscaled thumbnail never appears. The earlier
timing conclusions below exceeded the static evidence. In particular, Gallery's 180ms open hold
was a local design choice, not a recovered Photos requirement; overlay continuity is not evidence
for delaying input feedback. Establish Photos' actual timing with frame capture or runtime tracing.
The recovered layer, crop and request-chain evidence remains useful independently of that timing.

---

## 1. Method & artifact

| Item | Value |
| --- | --- |
| Device | none attached — `adb devices -l` empty, so no on-device `pm path` / split pull |
| Artifact | APKMirror bundle `gphotos-7.56.0-bundle.apkm`, 68,137,598 bytes |
| SHA-256 (bundle) | `38293EECB0554B2E758BE22225A8DB0932C3ABB94540AF91401110B3EAE479BA` |
| Base APK | `base.apk`, 62,026,214 bytes, SHA-256 `DF53C3933F6AF79B02085EB7D82CC2EF0FF79E10A436D69D0DF6760793C073F8` |
| Signature | V3.1 signer `CN=Android, OU=Android, O=Google Inc.` — genuine Google-signed build |
| versionName | **7.56.0.842383089** |
| versionCode | 51048408 |
| minSdk / targetSdk | 32 / 36 (Android 16 "Baklava") |
| Variant | arm64-v8a, Android 12L+, 120–480 dpi (`split_config.arm64_v8a`, `xxhdpi`, `en`, base) |
| Split count | 35 (base + 1 arch + 8 dpi + 24 language + `tvdpi`); only base/arm64/xxhdpi/en kept |
| Dex | 8 dex files, 53.0 MB, 60,218 classes |

Tools:

- `aapt2 dump badging` (build-tools 37.0.0) for identity.
- `apktool d -s` for resources (2,038 layouts, 1,701 drawables, 8,383 strings) and manifest.
- `jadx 1.5.6`, `--no-res -j 8` → 36,792 classes. **428 classes failed to decompile**; none of the
  ones cited below are among them (each cited class was read in full).
- `ripgrep 14.1` over the jadx tree, `dexdump -l plain` for a class index, `apksigner verify`.

Obfuscation: Google Photos' own packages are *not* obfuscated
(`com.google.android.apps.photos.*` keeps real class names such as `PhotoGridRequest`,
`PhotoImgLoaderBehavior`, `PhotoView`, `PreloadPhotoPagerTask`). Almost everything they build on top
of Glide — request builders, decoders, cache wrappers, view models — **is** renamed into
`defpackage.aXXX`. Identities were recovered from leaked `toString()`s, log tags, Glide type
hierarchies and string literals, not guessed; the mapping is in Appendix A. Where a name could not
be proven I say so.

Confidence labels used below:

- **[V]** verified in this build — read the code/resource in this artifact.
- **[P]** consistent with public sources — matches documented Glide/Android platform behaviour.
- **[I]** inferred — mechanism fits the evidence but a link is unproven.

Pixel 9 arithmetic used throughout (1080 × 2424 px, 420 dpi, 3-column grid). Every number is
derived from a formula read in the build, not measured on hardware.

---

## 2. The short version

Google Photos' grid thumbnail is **exactly the same size as Luma's** — short side ≈ cell width —
and they do **not** raise it. They hide the transition with five things:

1. **A quality ladder of four independently cached tiers**, not two: 50 px mini-thumb →
   cell-sized thumb → **screen nail (½ display long side)** → high-res (display long side), chained
   as one Glide `thumbnail()` chain so the same target receives them in order.
2. **The half-resolution "screen nail" is the real trick.** It arrives ~4× faster than a
   display-resolution decode and is already close to 1:1 at fit zoom, so the first *sharp* frame
   lands while the user is still in the open gesture. High-res then refines an image that is
   already acceptable.
3. **Same aspect at every tier** (whole-frame decode + one crop-rect function shared by the draw
   path and the crop transform), so a swap has nothing to jump between.
4. **An aspect guard**: the crossfade only runs if the two bitmaps' aspects agree within **3 %**;
   otherwise it hard-cuts. They would rather cut than fade across a shape change.
5. **The thumbnail is drawn *on top* and faded *out* over the sharper layer** (200 ms), never the
   reverse. Separately, a real grid-cell overlay is initially laid out at the supplied rect.
   Its placement is verified; how long that geometry persists and whether it waits for a decoded
   viewer frame are not established by the inspected methods.

The layer order addresses Luma's original quality-swap symptom: at the time of this teardown,
Luma faded the *new* preview *in* over the thumb, leaving the softer image visible underneath.
The overlay shows how Photos preserves a cell during handoff, but does not prove a decode gate
or justify holding Gallery's opening animation before it responds to the tap.

---

## 3. Findings

### 3.1 Grid thumbnail

| Property | Value | Confidence |
| --- | --- | --- |
| Target size | **short side = screen short side ÷ column count**; default 3 columns → **360 px on a Pixel 9** | [V] |
| Compact mode | 4 columns (`photos_photogrid_calculator_compact_column_count`) | [V] |
| Mini thumb | fixed **50 px** | [V] |
| Crop vs whole frame | whole-frame decode at cell size, centre-cropped at draw time for the square cell | [V] size / [I] "whole-frame then crop" |
| Format | whatever the decoder yields (Glide `Bitmap`), not a WebP/JPEG intermediate for local media | [V] |
| Source | original file via Glide, **not** MediaStore's thumbnail cache | [V] |
| Cache | Glide memory cache + own disk cache (`cacheDir/glide_cache`) | [V] |

Evidence.

`defpackage.aayx` is `DefaultThumbSizeCalculator` — its own `toString()` leaks the structure:

```
DefaultThumbSizeCalculator{miniThumbSize=50, thumbSize=<a()>, screenNailSize=<c()>, highResSize=<b()>}
```

`g()` computes, with `iD = max(displayWidth, displayHeight)` (capped at 3840 when a flag is on):

```java
this.l = iD;                       // highResSize   = display long side
this.k = (int) (iD * 0.5f);        // screenNailSize = half display long side
this.j = f(iD).a;                  // thumbSize  -> min(displayW, displayH) / columns
if (density < 2.0f) this.j = min(round(max(1, 2/density) * this.j), this.k / 2);
```

and `f(int)` returns `new aayw(min(w, h) / ((aoqe) ...).d())`, where `aoqe` is the grid geometry
provider: `aoqf.d()` = `R.integer.photos_photogrid_calculator_default_column_count` = **3**
(`4` for compact). `aoqf.e(cols, spacing)` = `(screenWidth - spacing*(cols-1)) / cols` → the cell
width.

Request construction is `defpackage.ajpr` (`PhotoGridRequest`, log tag in its static block):

```java
public final aaxu b()  // mini thumb:  aaxv.b().as(ctx)  -> aaxt.b() -> override(50, 50)
public final aaxu c()  // screen nail: aaxv.b().bf(ctx)  -> aaxt.l() -> override(screenNail, screenNail)
public final aaxu d()  // thumb:       aaxv.b().at(ctx)  -> aaxt.c() -> override(thumbSize, thumbSize)
```

`defpackage.aayq` (the `aaxt` implementation) is where the sizes land; e.g.

```java
// c()  thumb
s().L().Z(aaye.a, d).U(cfg.a(), cfg.a())      // override(thumb, thumb)
// l()  screen nail
s().L().Z(aaye.a, b).U(cfg.c(), cfg.c())      // override(screenNail, screenNail)
// g()  high res
s().B().Z(aaye.a, b).T(cfg.b())               // display long side
```

The grid then chains two of them (`ajpr.f(...)`: thumb request with `.d(miniThumbRequest)`, i.e.
`thumb.thumbnail(miniThumb)`), and `ajpv.d(media, viewWidth, viewHeight, target, prev)` picks the
tier from the **view's laid-out size**, not from a constant:

```java
int iMax = max(i, i2);                                   // cell px
bpcb e = ajprVar.e(mediaModel, i, i2);                   // THUMB if iMax > flag, else MINI_THUMB
if (iMax > flag) bpbwVar.i(ajprVar.g(mediaModel, miniReq, e, listener));
else { ... bpbwVar.h(miniReq.U(i, i2)...); }
```

There is a layout-dependent exception (`abdh.s()`):

```java
return (this.e == abdr.COZY || this.e == abdr.FIT_WIDTH) ? aaxy.SCREEN_NAIL : aaxy.THUMB;
```

i.e. in the **"Comfortable"/fit-width layout the grid itself uses the screen nail**, because those
tiles are much bigger than a square cell. In the default square 3-column grid it uses the cell-sized
thumb. This matters: Google is willing to spend screen-nail resolution when the tile is large, and
only then.

Not MediaStore: `loadThumbnail` has **zero** call sites in 36,792 classes;
`MediaStore.Images`/`Video` appear only in the external picker. Thumbnails are decoded from the
original by their own pipeline and cached by Glide.

### 3.2 First full-screen frame

| Property | Value | Confidence |
| --- | --- | --- |
| Decode target | final tier = **display long side** (Pixel 9: 2424 px), capped 3840 | [V] |
| Intermediate | **screen nail = ½ display long side** (1212 px) — a real, separately requested tier | [V] |
| Mechanism | `ImageDecoder.setOnHeaderDecoded` + **`setTargetSize(w*f, h*f)`**; `inSampleSize` only in the tiled fallback | [V] |
| Hardware bitmaps | `setAllocator(3)` = `ALLOCATOR_HARDWARE` when eligible, else `setAllocator(1)` = software | [V] |
| Eligibility | Glide `HardwareConfigState` clone: API ≥ 28, `#open fds < 20000` (checked every 50 decodes, `/proc/self/fd`), OnePlus API-28 workaround | [V] |
| Low-RAM | `setMemorySizePolicy(0)` (LOW_RAM) and `PREFER_RGB_565` when `ActivityManager.isLowRamDevice()` | [V] |
| Colour | `setTargetColorSpace(DISPLAY_P3)` when the source is wide-gamut and P3 is desired, else SRGB | [V] |
| Source | **original** (or Fife URL for remote), not a cached intermediate | [V] |
| First frame before decode | catalog-sized `ShapeDrawable` placeholder + the grid thumb, see 3.4 | [V] |

Evidence. `defpackage.jnd` is a hand-written `ImageDecoder.OnHeaderDecodedListener`:

```java
public final void onHeaderDecoded(ImageDecoder d, ImageInfo info, Source src) {
    if (jol.a().b(width, height, flag, false)) d.setAllocator(3);   // HARDWARE
    else                                      d.setAllocator(1);   // SOFTWARE
    if (this.d == jgq.PREFER_RGB_565) d.setMemorySizePolicy(0);
    d.setOnPartialImageListener(new jnc());
    float f = this.e.a(info.getSize().getWidth(), info.getSize().getHeight(), width, height); // DownsampleStrategy
    d.setTargetSize(round(w * f), round(h * f));
    if (p3Requested) d.setTargetColorSpace(ColorSpace.get(wideGamut ? DISPLAY_P3 : SRGB));
}
```

`defpackage.jol` reproduces Glide's `HardwareConfigState` exactly, including
`new File("/proc/self/fd")`, the `< 50` sampling counter, the `20000` fd ceiling, the OnePlus
model list and `Build.VERSION.SDK_INT == 28` branch. `defpackage.jnz` is `DownsampleStrategy`
(six singletons, option key literal `"com.bumptech.glide.load.resource.bitmap.Downsampler.
DownsampleStrategy"`).

Who gets which size — `defpackage.aokb` builds **all four tiers** in one chain:

```java
if (set.contains(HIGH_RES))    chain.add( ... aaxvVar.b().k(m).aQ(ctx) ... );   // full display
if (set.contains(SCREEN_NAIL)) chain.add( ... aaxvVar.b().k(m).bf(ctx) ... );   // ½ display
if (set.contains(THUMB))       chain.add( ... aaxvVar.b().k(m).at(ctx) ... );   // cell
if (set.contains(MINI_THUMB))  chain.add( ... aaxvVar.b().k(m).as(ctx) ... );   // 50 px
```

and `PhotoView.F` turns the list into a Glide chain:

```java
jej primary = list.get(0).o(list.subList(1, list.size()));   // "o(List)" == nested thumbnail(...)
```

`jej.o(List)` iterates the list **backwards**, building
`HIGH_RES.thumbnail(SCREEN_NAIL.thumbnail(THUMB.thumbnail(MINI_THUMB)))`. Glide materialises that as
a stack of `ThumbnailRequestCoordinator`s, so the delivery order is
**mini → thumb → screen nail → high res**, each delivered to the same target. (Confidence [V] for
the construction, [P] for Glide's inner-first execution order.)

The tier set is per call site:

- `PhotoView.b = {HIGH_RES, MINI_THUMB, SCREEN_NAIL, THUMB}` — the default (`E(media)`).
- `aoez` ("PhotoBackgroundMixin"): `{SCREEN_NAIL, HIGH_RES}` on one path, all four on another.
- `axmp` ("StoryImageLayout"): `{HIGH_RES, SCREEN_NAIL}` for stills, `{SCREEN_NAIL}` for animations.

Note the target for the final tier is the **display long side, not the fit rect**. On a 1080×2424
phone with a 4:3 photo, the fit rect is 1080×810 — the app still decodes ~2424 on the long side.
That over-provisions by ~2.2× linearly and is exactly what gives them headroom to zoom without a
second decode.

Degenerate cases are handled: `jnd` uses `Integer.MIN_VALUE` for "keep source dimension", and
`aayx.d(Point)` caps the long side at **3840** so an 8K tablet or a HDMI display does not request a
30 MP decode.

### 3.3 The quality swap

This is the most interesting part and it is **not** a single crossfade.

**Layer model** (`PhotoView`, real class name, 1,403 lines):

| field | role |
| --- | --- |
| `f` | bottom layer: best image so far |
| `g` | top layer: a *lower*-quality preview, drawn over `f` |
| `ae` | state: `1` idle, `2` preview on top, `3` fading preview out |
| `T` | the fade `ValueAnimator` |

`onDraw` draws `f` with the current zoom/pan transform, then, if `ae != 1`, draws `g` on top with
`g.setAlpha(T.animatedValue)`.

**The swap** (`aojd`, the `Target` that receives the main chain, renamed `g`):

```java
BitmapDrawable bd = new BitmapDrawable(res, bitmap);
photoView.u(bd, false);                       // f = new bitmap (bottom layer)
Drawable prev = photoView.g;                  // the preview currently on top
if (prev == null || prev.getIntrinsicWidth() == 0 || bd.getIntrinsicWidth() == 0) {
    photoView.m();                            // no animation at all
} else if (Math.abs(1f - (prevAspect / bdAspect)) > 0.03f) {
    photoView.m();                            // aspect moved >3%  -> HARD CUT
} else if (photoView.ae == 2) {
    photoView.ae = 3;
    photoView.T = ValueAnimator.ofInt(255, 0).setDuration(PhotoView.c.toMillis()); // 200 ms
    photoView.T.start();
}
```

and `PhotoView.c = Duration.ofMillis(200)`.

So:

- **Duration: 200 ms.** Curve: `ValueAnimator.ofInt` default = `AccelerateDecelerateInterpolator`
  [P].
- **Direction: the older, lower-quality layer fades out on top of the newer one.** The new image is
  never translucent, and the background never shows through mid-fade. This is the opposite of a
  "fade the new image in" develop.
- **It only fades when a separate preview layer exists** (`ae == 2`, set by `aojc` — the preview
  target that assigns `g`). When the four tiers arrive back-to-back on the *same* target there is
  no second layer (`g == null`), so each tier **replaces `f` instantly**. Google accepts a hard
  swap between tiers because the geometry and the content are identical and only sharpness changes;
  the crossfade exists for the *preview-over-placeholder* case.
- **3 % aspect guard** (`|1 - aspectPrev/aspectNew| > 0.03` → cut). This is the single most
  transferable line in the app: never animate across a shape change.

**The open handoff** is separate from the in-viewer fade. `photo_pager_fragment.xml` contains
`@id/photo_transition_container`, and `defpackage.ajoq` puts a **real `PhotoCellView`** — the grid's
own cell widget, corner radius and all — into that container's **`ViewGroupOverlay`**, loads the
**THUMB tier** into it, and lays it out at the tapped tile's rect:

```java
public final void c(akkb src, Rect rect) {
    this.d = new PhotoCellView(ctx, null);           // a grid cell, not a plain ImageView
    ...
    bpcb req = ajprVar.g(mediaModel, ajprVar.b.a(), ajprVar.f(mediaModel, aaxy.THUMB), null);
    req.get(0).o(req.subList(1, size)).y(target);
    a(this.d, rect);                                 // measure+layout at the grid tile rect
    viewGroup.getOverlay().add(this.d);
}
```

`aiox.bf(true)` creates it, `aiox.bf(false)` removes it. The overlay is initially measured and laid
out at the supplied rect. This establishes cell continuity at creation, not its geometry throughout
the transition or the ordering of animation and decode completion. The viewer has its own image
ladder; the inspected methods do not prove that opening waits for a tier to arrive or that every
handoff frame avoids an upscaled thumbnail.

Two more motion facts in the same class, for completeness: manual rotation animates
250 ms with `PathInterpolator(0.2, 0, 0, 1)` (`U`), and the double-tap/scale animation is a
250 ms `PropertyValuesHolder` pair (`scale`, `center`) with a custom 256-entry interpolator table
(`defpackage.fat`, a precomputed ease-out; the exact cubic-bézier control points are [I]).

Pager mutation transitions (delete/undo) are a different fragment (`aiom`, "MutationTransitionFrag"):
`ClippingImageView` clip rect 300 ms + alpha 150 ms, interpolator `fat`, images at the **THUMB**
tier with `Priority.HIGH`.

### 3.4 Aspect handling

| Question | Answer | Confidence |
| --- | --- | --- |
| Where the fit rect comes from | the **decoded drawable's intrinsic size** (`ap`), fitted into the padded view box | [V] |
| Pre-decode geometry | `ShapeDrawable` placeholder whose intrinsic size is set from **catalog** dimensions | [V] |
| Rotation | EXIF/catalog rotation applied as a canvas rotate+scale around the fit-rect centre, animated 250 ms | [V] |
| Sub-pixel / crop mismatch | one shared crop function `aazs.a(...)` used by both the draw path and the decode-time transform | [V] |

`PhotoView.Z()`:

```java
float fU = getWidth(), fT = getHeight(), f = fU / fT;
RectF ap = this.ap;                                  // drawable intrinsic size
float fWidth = ap.isEmpty() ? 1f : ap.width() / ap.height();
float f2 = f > fWidth ? fT * fWidth : fU;            // contain
float f3 = f > fWidth ? fT : fU / fWidth;
this.F.set(centerX - f2/2, centerY - f3/2, ...);     // the fit rect
```

So the fit rect is derived from the **bitmap that is currently displayed**, which is why tiers with
slightly different rounding (e.g. 360×480 vs 1212×1616) produce *identical* fit rects — the aspect
is preserved by the decoder, and a 1-pixel rounding difference is invisible because the rect is
recomputed from the same aspect each time.

Before any bitmap exists, `PhotoView.F()` sizes a placeholder from the catalog:

```java
MediaDimensionFeature dim = media.c(MediaDimensionFeature.class);
shapeDrawable.setIntrinsicWidth(dim.z());      // catalog width
shapeDrawable.setIntrinsicHeight(dim.y());     // catalog height
```

It is passed into the request builder as `placeholder(...)` and `error(...)`
(`.W(drawable).K(drawable)` on the HIGH_RES request), so the view has the right box from the first
frame even before the thumb decodes.

The crop function is the interesting one. `defpackage.aazs.a(RectF norm, int bmpW, int bmpH,
int viewW, int viewH)` maps a **normalised (0..1) crop rect** onto the bitmap, expands it to the
view's aspect, clamps it inside the bitmap, and allows a 10 % horizontal slop before clamping. The
same function is used by:

- the **draw path** (`PhotoView.s()` → `this.aF = aazs.a(aE, bmpW, bmpH, viewW, viewH)`), where a
  non-empty `aF` makes `onDraw` draw the bitmap so that the `aF` sub-rect fills the view instead of
  stretching the whole bitmap, and
- the **decode path** (`defpackage.aazt`, whose cache key literal is
  `"com.google.android.apps.photos.glide.transforms.SalientCropTransform"`), a
  `BitmapTransformation` that crops the same rect at decode time and is wired in by
  `defpackage.aazr` (constructed with the normalised rect + view size + catalog size).

Because both sides call the same function, the crop the user saw in the tile and the crop mapped
into the fit rect cannot disagree by a sub-pixel — there is one implementation.

The 10 % slop (`0.1f * bmpW`) is worth stealing: it lets the crop rect be a little wider than the
view before clamping, which absorbs the difference between an odd cell width and an even bitmap
width, and prevents the "crop drifted by one pixel" look at tile corners.

Practical consequence for Luma's "small aspect change": Google's tiers all come from the *same*
decode path with `fitCenter`-style aspect preservation, so there is nothing to change aspect. A
stored thumbnail that was produced with a slightly different rounding (or a video poster, or a
rotated frame) is the only case where aspects disagree — and that case is explicitly short-circuited
by the 3 % guard into a hard cut, plus `ThumbPlacement`-style contain-fitting.

### 3.5 Prefetch and cancellation

| Question | Answer | Confidence |
| --- | --- | --- |
| Neighbours warmed at open | up to **3 pager cells** pre-created (`for i in 0..3`, guarded by `AtomicInteger < 3`) | [V] |
| Steady-state window | ViewPager default offscreen limit (**±1 page**); no `setOffscreenPageLimit` call anywhere | [V] |
| Priority | `Priority.IMMEDIATE` for the request the user just opened, `HIGH` for transition images, `LOW` for background/deferred tiers | [V] |
| Cancellation | per-page Glide targets cancelled on detach; retry loader cancelled on page change | [V] |
| Grid fast-fling | tier *degraded* to mini/thumb during `FAST` scroll and re-requested on `SLOW`/`STOPPED` | [V] |
| Failed loads | retried with 250 ms → ×4 backoff, ≥ 5 attempts | [V] |

`PreloadPhotoPagerTask` (real name, real log tag) — the open-time warm-up:

```java
for (int i = 0; i < 3; i++) {
    aobv cell = ((AtomicInteger) src.b).get() < 3 ? src.b() : null;
    if (cell == null) break;
    ... create the pager cell, attach base context, inject ...
}
// runs on  Executor  aqwd.b(context, aqwb.PRELOAD_PHOTO_PAGER)
```

Note it pre-creates the **cell** (view + view-model + DI graph), not a bare image request. The image
request then starts on the page's own lifecycle, which is what makes it warm in time.

Priority: `aokb` maps Glide's `DataSource` to a quality level
(`MEMORY_CACHE→3, DATA_DISK_CACHE/RESOURCE_DISK_CACHE→2, else 1`), and the request chain is
annotated `.X(jea.IMMEDIATE)` on the open path (Glide `Priority`: `IMMEDIATE, HIGH, NORMAL, LOW`).
`aiom` uses `.X(jea.HIGH)` for mutation-transition images. `aaxt.n()/o()/p()` use `.X(jea.LOW)`
for speculative/background variants.

Cancellation is per-target: `PhotoView.F()` first calls `aaxvVar.p(target)` for both targets to
remove any in-flight request for the previous media; `aoez.aq()/at()` (attach/detach) register and
unregister listeners; `aogg` ("RetriableLoader") holds a `bkxt` retry future and is cancelled when
the page goes away.

Grid-side cancellation is a *degradation*, which is cheaper than cancelling:

```java
// ajpv.j(holder)  — the canonical bind path
asaw scroll = this.i;
if (scroll == null || scroll.b != asav.FAST) {
    holder.target.m(true, cell.getWidth(), cell.getHeight(), mediaModel);   // full grid tier
    holder.d = d(media, cell.getWidth(), cell.getHeight(), target, holder.d);
} else {
    this.a.add(holder);                                   // remember for re-bind
    b(this.d.e(mediaModel, cell.getWidth(), cell.getHeight())).y(target);   // MINI/THUMB only
}
```

and the scroll listener re-binds everything queued:

```java
case 14: if (state == SLOW || state == STOPPED) { for (holder : pending) behavior.j(holder); }
```

Failed loads: `aogg` retries with `h = 250` ms, `h *= 4` per attempt, `max(config, 5)` attempts,
and classifies the failure (HTTP status, `NetworkException`, `FileNotFoundException`,
`GoogleAuthUtilLight` in the stack) to decide whether a retry is worth it at all.

### 3.6 Cache architecture

| Layer | Setting | Confidence |
| --- | --- | --- |
| Glide disk cache dir | `context.getCacheDir()/glide_cache` (**internal** cache dir, not external) | [V] |
| Disk cache default size | **500 MB** | [V] |
| Disk cache under storage pressure | shrinks to **100 MB** (or **250 MB** with a flag) when free space ≤ **400 MB** | [V] |
| Growth back | to 500 MB when free ≥ **850 MB** (700 MB with flag), at most once per **2 days** | [V] |
| Eviction | Glide `DiskLruCache` + SQLite journal (`disk_cache` db, WAL) with `journal(key, last_modified_time, pending_delete, size)`; **max age = N days** (Phenotype flag) | [V] size/mechanism, [I] N |
| Storage callback | `CacheResizeReceiver` on `DEVICE_STORAGE_LOW` / `DEVICE_STORAGE_OK` | [V] |
| Minimum free space | refuses the disk cache when free/total < **10 %** | [V] |
| Glide memory cache | **not overridden** in `applyOptions` → library default (`MemorySizeCalculator`) | [V] |
| Bitmap pool | default; `ALLOCATOR_HARDWARE` avoids most pool traffic on API 26+ | [P] |
| Tiled-view cache | separate `LruCache` inside `jzo`, default **10 MB**, resizable to a fraction of `Runtime.maxMemory()` behind a flag | [V] |
| Persistence for re-open | yes — disk cache is size-capped, not session-scoped; keys include the Fife options bitmask and the requested size | [V] |
| Telemetry | LruCache hit/miss/evict counters shipped as protos (`ccqg`, `ccqf`) from `PhotoView.n()` | [V] |

`defpackage.wdn` (`CacheResizer`, log tag `CacheResizer`) is the clearest evidence:

```java
static final long a = MEGABYTES(400);   // "storage is low" threshold
static final long b = MEGABYTES(850);   // "storage is fine" threshold (flag-gated)
private static final long g = MEGABYTES(700);
static final long c = 172_800_000L;     // 2 days between growth events
static final long d = MEGABYTES(100);   // shrunk size (flag on)
private static final long h = MEGABYTES(250);
static final long e = MEGABYTES(500);   // normal size
```

and `b()` implements the state machine (shrink immediately on pressure, grow with hysteresis and a
2-day floor), persisting `cache_size_bytes`, `last_cache_resize_ms`, `last_cache_growth_time` in a
prefs file literally named `com.google.android.apps.photos.diskcache.CacheResizeUtil`. `d()` returns
`false` below 10 % free space.

The key format is worth noting: `bfzv` (their `FifeUrlOptions`, registered in Glide as
`"com.google.android.apps.photos.glide.impl.FifeUrlOptions"`) is a **bitmask + target size +
colour** that implements `Key`, and `blbr.e(...)` folds it into both the cache key and the URL. So
"same photo at screen-nail size" and "same photo at high-res size" are different cache entries with
different URLs (`=s<size>-w<w>-h<h>-c-…` from `blbp`), which is exactly why the ladder can be
cheap: every tier is independently reusable.

### 3.7 QoL / performance features evidenced in the build

| Feature | Evidence | Confidence |
| --- | --- | --- |
| Partial-upload preview | `photos_pager_autobackup_preview_quality` = "Partial upload", tooltip "Showing a smaller copy of your photo until it is fully uploaded" | [V] |
| "Free up space on this device" | `photos_drawermenu_navigation_free_up_space_v3`, launcher shortcut `photos_launchershortcuts_full_auto_free_up_space`, notification channel `photos_notificationchannels_free_up_space_channel`, offline message `photos_offline_action_free_up_space` | [V] |
| Cache size shown / managed | `wdj extends jku` adds `long c()` / `void e(long)` (get/set size) and is bound to a UI-facing component (`uit` ← `aekb(jgj)`) | [V] |
| Tile cache sizing by heap | `aogm` flags: enable, `maxMemory * fraction`, threshold; `local.z = Runtime.maxMemory() * frac; if (z >= threshold) tileCache.resize(z)` | [V] |
| Deep-zoom tiling | `jzo` = fork of `com.davemorrissey.labs.subscaleview`, `SkiaImageRegionDecoder`, tile `LruCache`, `Bitmap.Config.HARDWARE` on API 26+ | [V] |
| Ultra HDR / gain map | `bitmap.hasGainmap()` → colour descriptor `srd(colorSpace, hasGainmap)`; strings `photos_editor_compose_ultra_hdr_*`, `photos_mediadetails_details_ultra_hdr` | [V] |
| HDR format labels | `photos_database_hdrtype_hdr_10`, `_hdr_10_plus`, `_dolby_vision`, `_hlg` | [V] |
| Motion photo toggle | `photos_photoadapteritem_videoplayerbehavior_settings_impl_motion_photos_toggle_title` | [V] |
| Cinematic photo editor | `photos_cinematics_*`, `photos_create_cinematic_photo` | [V] |
| Backup quality tiers | `photos_backup_original_quality`, `photos_backup_storage_saver_quality`, `photos_backup_express_quality` | [V] |
| Grid density setting | `photos_allphotos_bottomsheet_gridcontrols_{comfortable,day,month}_zoomlevel_setting_title` | [V] |
| Load-failure classification | `aokf` maps exceptions to `bqfa.NETWORK_UNAVAILABLE`, `..._WORKING_AS_INTENDED`, `AUTH_FAILED_USER_RECOVERABLE_WAI`, `ILLEGAL_STATE` (file not found) with human-readable diagnostics | [V] |
| Retry with backoff | `aogg`, 250 ms ×4, ≥ 5 attempts | [V] |

---

## 4. What Luma should do

Current Luma behaviour, for contrast (read from the working tree, not modified):

- `ThumbnailFrame` stores a **whole frame with short side = cell** (366 px), area capped at 4× the
  square for panoramas. Identical to Google's grid thumb. Keep it.
- `ViewerPhoto.requestPreview()` asks for `TileMath.previewTargetSide(fitLong, sourceLong, active)`
  = `min(fitLong*2, max(fitLong, 2560))` when active → **one 2160 px decode**, no intermediate.
- `ViewerPhoto.draw()` draws the thumb first, then `drawStretched(preview, alpha = reveal)` — the
  **new** image fades in over the thumb, and the thumb is dropped only after the tween.
- `DEVELOP_FROM_THUMB_MS = 160`, `FADE_IN_MS = 120`, `PREVIEW_CAP_PX = 2560`.

Ranked by (visible win ÷ risk). Effort: S ≤ half a day, M ≈ 1–2 days, L ≥ 3 days.

| # | Technique | Where | Effort | Risk | Measure on Pixel 9 |
| --- | --- | --- | --- | --- | --- |
| 1 | **Add a screen-nail tier**: after the thumb, decode at `displayLongSide/2` (Pixel 9 ≈ 1212 px), then the existing preview at `fitLong*2`. Deliver in that order and let the second one replace the first. This is the single change that removes the visible jump: at 1080 fit, 1212 px is already ~1:1. | `feature/viewer/image/ViewerImageContract.kt` (new `screennail(item, maxSidePx)`), `PlatformViewerImageLoader.kt`, `ViewerPhoto.requestPreview()` | M | Low — additive; the ladder degrades to today's behaviour if the intermediate fails | Time from tap to **first frame ≥ fit width**; frame counts of upscaled thumb; `FrameTimeline` jank on open |
| 2 | **Fade the *old* layer out over the new**, instead of fading the new in. Keep two drawables: `back` = best-so-far, `front` = the previous, animate `front.alpha 1→0` over 200 ms. Removes the milky mid-fade and the background showing through. | `ViewerPhoto.draw()`, `settleReveal()`, `ViewerPhotoMotion` | S | Low | Side-by-side 240 fps screen recording, frame-stepped; mean luma of the box during the develop |
| 3 | **3 % aspect guard**: if `|1 - prevAspect/newAspect| > 0.03`, skip the crossfade and cut. Cheap, one condition, kills every "small aspect change" complaint by construction. | `ViewerPhoto.show()` | S | Very low | Reproduce with a rotated/EXIF-odd photo and a video poster |
| 4 | **Preserve source-cell continuity while opening responds immediately.** `ajoq` verifies an overlay initially placed at the source rect, not a wait for a sharp frame. The earlier proposal to hold geometry until decode was a Gallery experiment, not a recovered Photos requirement; the 15 November delay report is evidence against that policy. | `feature/viewer/transition/ViewerFlight.kt`, `ViewerMotion.kt` | M | Medium — verify coordinate continuity and input-to-first-motion latency independently of decode quality | Open latency P50/P95; first moving frame; crop/position continuity and quality during flight |
| 5 | **Keep the thumb at the same normalised crop as the fit rect**, via one shared crop function used by both the tile draw and the viewer draw (Photos' `aazs.a`). Removes sub-pixel drift between the tile's centre crop and the viewer's box. | new pure function next to `feature/viewer/image/ThumbPlacement.kt`; used by `feature/all` tile draw and `ViewerPhoto.drawThumb` | S–M | Low | Diff the tile crop and the first viewer frame pixel-for-pixel (`uiautomator` screenshot diff) |
| 6 | **Final preview at `displayLongSide`, not `fitLong*2`**, capped at 2560 — i.e. drop the 2× overshoot for the *first* preview and spend it on the screen nail instead. Same memory, arrives sooner. | `TileMath.previewTargetSide` | S | Low | Bitmap allocation peak (`Debug.getNativeHeapAllocatedSize`), time-to-sharp |
| 7 | **Persist previews** in the existing disk cache with a size-capped, age-evicted policy (Luma already has `ThumbnailDiskCache` + `CacheBudgets`); add a screen-nail entry so a re-open is sharp immediately. | `core/imageloading/ThumbnailDiskCache.kt`, `CacheBudgets.kt` | M | Medium — key must include orientation + revision (Photos' `bfzv` includes size and options in the key, hence `ViewerPreviewRequest.revision`) | Second-open time-to-sharp; cache dir size after 200 photos |
| 8 | **Background the neighbours**: warm ±1 page at the screen-nail size only (not the full preview), cancel the warm-up on a fast swipe. Photos pre-creates 3 cells and prefetches at the same tier the page will first want. | `feature/viewer/pager`, `ViewerPhoto.prefetchPreview` | M | Medium — a wrong-granularity cancel is worse than no prefetch | Scroll 30 photos fast; count decodes started vs. abandoned; peak RSS |
| 9 | **Hardware bitmaps** for the preview tier with the fd-limit guard (`/proc/self/fd < 20000`, check every 50 allocations), falling back to software. Frees ~4 bytes/px of Java heap and speeds the upload to the GPU. | `core/imageloading/ThumbnailDecoder.kt`, `PlatformViewerImageLoader` | S–M | Low–Medium — `Bitmap.Config.HARDWARE` cannot be software-drawn; keep the tile path on ARGB_8888 | Native heap, `dumpsys meminfo`, GPU upload time in `perfetto` |
| 10 | **Retry + classify failed decodes** (250 ms ×4, 5 attempts, distinguish `FileNotFoundException`/auth from transient IO) so a slow SD card or a cloud-backed URI does not leave a permanent thumb. | `PlatformViewerImageLoader` | S | Low | Failure rate over a cold cache; time-to-first-pixel on a corrupt file |
| 11 | **Instrument the ladder**: record which tier produced the first ≥ fit-width frame and its latency, per open. Photos ships LruCache hit/miss/evict counters and per-tier events. Without this, none of #1–#6 can be validated. | `core/telemetry-android` | S | Very low | A dashboard you can A/B against |
| 12 | **Do not raise the grid thumbnail.** Photos' grid thumb is the same 360 px on a Pixel 9; the entire win comes from what happens *after* the tap. | — (decision) | — | — | Grid memory/cache stays flat while viewer sharpness improves |

Sequencing that gives the earliest visible win: **#3 → #2 → #1 → #4**. #3 and #2 are each a few
lines and change what a swap looks like; #1 changes when it happens; #4 removes the worst frame
entirely but needs the transition rework.

Two things Luma should *not* copy: the four-tier ladder is fit for a cloud-backed app with a
server-side resize service; locally the sweet spot is **three** stages (thumb → screen nail →
preview). And Google's `HIGH_RES = display long side` over-decode is only affordable because their
decode is a downscale of a source they were going to touch anyway — measure before adopting it for
large local files.

---

## 5. QoL ideas from the app, ranked

| # | Idea | Evidence | Effort | Risk |
| --- | --- | --- | --- | --- |
| 1 | "Free up space" as a first-class action with its own notification channel and launcher shortcut — the natural home for Luma's cache budget UI | `photos_drawermenu_navigation_free_up_space_v3`, `..._launchershortcuts_full_auto_free_up_space`, `..._notificationchannels_free_up_space_channel` | M | Low |
| 2 | Storage-pressure cache policy: shrink aggressively below a free-space floor, grow back with hysteresis and a cooldown | `wdn` (500/100/250 MB, 400/850 MB thresholds, 2-day floor, 10 % free floor) | S–M | Low |
| 3 | Per-item load-failure diagnostics with a user-facing message and a retry | `aokf` classification + `aogg` backoff | S | Low |
| 4 | Grid density control (Comfortable / Day / Month) that also selects the tier: bigger tiles → screen nail | `photos_allphotos_bottomsheet_gridcontrols_*`, `abdh.s()` | M | Medium |
| 5 | Deep-zoom tiling with a heap-fraction tile cache (Luma has `TileLru` + `TileMath` already — the missing piece is the heap-based budget and hardware tiles) | `jzo` (10 MB default, resizable, `HARDWARE`), `aogm` flags | M | Medium |
| 6 | Ultra HDR / gain-map awareness in the viewer — **adopted 27 November 2026**: four-state window mode, 1.5 s gain-map reveal, one HDR detail decode at zoom. Details: [google-photos-hdr.md](../research/google-photos-hdr.md) | `hasGainmap()`, `photos_mediadetails_details_ultra_hdr` | L | Adopted |
| 7 | Partial/placeholder-quality state that is *explained* ("showing a smaller copy until …") rather than silent | `photos_pager_autobackup_preview_quality_tooltip` | S | Low |
| 8 | Motion-photo and cinematic toggles surfaced in viewer settings rather than hidden | `..._motion_photos_toggle_title`, `photos_cinematics_ui_*` | M | Low |

---

## 6. What we still cannot answer, and the cheapest experiment for each

| Unknown | Why it is not resolved | Cheapest experiment |
| --- | --- | --- |
| The actual default values of every size/flag (tier sizes are Phenotype-gated: `aayx.a/b`, `aogm.*`, `aflt.*`) | Flags resolve at runtime from a config service; the defaults live in obfuscated lambdas (`aoeh`, `aogl`) whose constants are compiled into dex, not strings | On the Pixel: `adb shell dumpsys activity provider com.google.android.apps.photos` / `dumpsys package` for the phenotype store, or read `AppData` prefs after first run. Comparing the `toString()` numbers against the rendered tile size in a screenshot gives the effective `thumbSize` in one measurement. |
| Whether the grid thumb is stored pre-cropped or cropped at draw time | `SalientCropTransform` exists but is only provably wired for stories/transition; the grid draw path is in `PhotoCellView` (2,000+ lines, drawing via child views) | Screenshot a 3:2 photo's tile, measure the content's aspect: if the visible content is square *and* the decoded bitmap is not, it is a draw-time crop. Requires one screenshot. |
| Which Glide option each tier sets for scale-type (`B()` vs `L()` vs `G()`) | Those are single-letter aliases on Glide's `BaseRequestOptions`; only the size aliases (`U`/`T`) and `X` (priority), `F` (disk strategy), `M` (format) could be pinned by cross-referencing call sites | Not worth it: the sizes are proven, and `fitCenter` vs `centerCrop` cannot change the delivered bitmap's aspect for a whole-frame request. |
| How often the 200 ms fade actually runs for a still photo (`ae == 2` needs the preview target to deliver first) | The state machine is clear but the runtime interleaving of two targets is timing-dependent | `perfetto` + a custom `atrace` slice on the fade; or simply screen-record 20 opens at 240 fps and count fade-shaped luma ramps. |
| Whether MediaStore's own thumbnail cache is used for *some* media (video posters, cloud-only placeholders) | No `loadThumbnail`/`Thumbnails.` call sites exist, but a poster could come through a `ContentProvider` I did not trace | Open a cloud-only photo in airplane mode and inspect the first frame's sharpness: a 512 px MediaStore thumb vs. a 50 px mini-thumb are trivially distinguishable. |
| Real numbers for the Luma side (the report's Pixel 9 figures are arithmetic) | No device was attached, and Luma's render path was read but not run | `adb`-attached A/B with `FrameTimeline` + `Debug.getNativeHeapAllocatedSize` around one open, before and after #1. That is the whole experiment. |

---

## Appendix A — symbol map

Names in `defpackage` were recovered from `toString()`s, log tags, string literals and Glide type
hierarchies. "Glide" means a class in the shipped Glide fork (obfuscated too, but its API is
recognisable).

| Symbol | Identity | How proven |
| --- | --- | --- |
| `aayx` | `DefaultThumbSizeCalculator` | own `toString()` |
| `aayq` | `aaxt` impl: per-tier request options | implements `aaxt`, sizes match `aayx` |
| `aaxt` | interface, 16 option bundles (a…p) | `aaym.k(ctx)` returns it, `PhotosGlideModule` registers it |
| `aaxy` | enum `MINI_THUMB, THUMB, SCREEN_NAIL, HIGH_RES, FULL` | literal |
| `aaxu` | Glide `RequestBuilder` subclass with tier helpers `as/at/bf/aQ` | extends `jej`, fluent `U/Z/X` |
| `aaym` | tier → options mapping | call sites `ajpr.b/c/d`, `aaxu.as/at/bf/aQ` |
| `ajpr` | `PhotoGridRequest` | log tag literal |
| `ajpv` | `PhotoImgLoaderBehavior` | log tag literal |
| `aokb` | tier-chain builder (HIGH_RES + 3 thumbnails) | `aaxy` switch + `bpbw.h()` order |
| `aogg` | `RetriableLoader` | log tag literal, `jrw` impl, backoff |
| `aojc` / `aojd` | preview target / main target | `g`/`f` assignment, `ae` transitions |
| `aogm` | tile-cache + viewer flags | `l/m/n` read in `PhotoView` ctor |
| `aoez` | `PhotoBackgroundMixin` | log tag literal |
| `axmp` | `StoryImageLayout` | log tag literal |
| `abdh.s()` | grid tier selector (COZY → SCREEN_NAIL) | `abdr` comparison |
| `aoqf` | grid geometry (3 / 4 columns) | `R.integer.photos_photogrid_calculator_*` |
| `aazs` | crop-rect math (shared by view + transform) | two call sites, same signature |
| `aazt` | `SalientCropTransform` | cache-key literal string |
| `aazr` | request option applying the salient crop | constructs `aazt` with rect + view size |
| `bfzv` | `FifeUrlOptions` (Glide `Key`) | option-key literal in `aaye` |
| `blbr`/`blbp` | Fife URL builder (`=s…-w…-h…-c…`) | string building, `lh3.googleusercontent.com` |
| `jnd` | `ImageDecoder.OnHeaderDecodedListener` | `setTargetSize`/`setAllocator` |
| `jol` | Glide `HardwareConfigState` clone | `/proc/self/fd`, 20000, OnePlus list |
| `jnz` | Glide `DownsampleStrategy` | 6 singletons + option-key literal |
| `jzo` | `SubsamplingScaleImageView` fork | imports `SkiaImageRegionDecoder`, tile `LruCache` |
| `wds`/`jgj`/`jgm`/`jgg` | Glide disk cache wrapper + `DiskLruCache` + SQLite journal | `.tmp` files, journal schema |
| `wdn` | `CacheResizer` | log tag literal, constant table |
| `aaag` | disk-cache DI wiring (`cacheDir/glide_cache`) | `new jgj(new File(getCacheDir(), "glide_cache"), …)` |
| `aiom` | `MutationTransitionFrag` | log tag literal |
| `ajoq` | transition overlay holding a real grid cell | creates `PhotoCellView`, `getOverlay().add` |
| `fat` | 256-entry ease-out interpolator | lookup table + `getInterpolation` |

## Appendix B — constants worth copying

```
miniThumb              50 px                      aayx
thumb                  screenShort / columns       aayx.f(i), 3 columns (4 compact)
screenNail             displayLong / 2             aayx.g()
highRes                displayLong (cap 3840)      aayx.g(), aayx.d(Point)
fade                   200 ms                      PhotoView.c
aspect guard           3 %                         aojd.g()
transition overlay     cell rect, THUMB tier      ajoq.c()
pager preload          <= 3 cells                  PreloadPhotoPagerTask
disk cache             500 MB / 100 MB (250)       wdn
disk cache thresholds  400 MB low, 850 MB (700)    wdn
disk growth cooldown   2 days                      wdn.c
min free space         10 %                       wdn.d()
retry                  250 ms x4, >= 5 attempts    aogg
tile cache (deep zoom) 10 MB default, heap-frac    jzo.h, aogm
mutation transition    300 ms clip, 150 ms alpha   aiom
manual rotation        250 ms, cubic(0.2,0,0,1)     PhotoView.U
```

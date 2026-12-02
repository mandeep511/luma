# Google Photos HDR: what it supports, and what Luma adopted

**Date:** 27 November 2026
**Artifact:** `com.google.android.apps.photos` **8.1.0.1020990585**, versionCode 52683123,
`base.apk` + `split_config.arm64_v8a.apk` (compile/target SDK 37). Decompiled with jadx into
`C:\Projects\reverse-engineering\binaries\gphotos\jadx-src`.

Evidence labels: **[V]** read in the decompiled Java or resources, **[D]** Android/Google
documentation, **[I]** inferred from the two. Class names are the obfuscated names in this build;
they will move between releases, the behaviour will not.

**Design dial:** VARIANCE 5 / MOTION 4 / DENSITY 7 (the gallery defaults). The one bold move is
the real 1.5 s lighting ramp; the window mode, the chrome and the tiles stay quiet around it.

## 1. The short version

Google Photos does not "enhance" a photo when it opens. It changes the **window's colour mode**
and lets the file's own **Ultra HDR gain map** through:

- The grid is deliberately **SDR** ([D]: Google Photos Help, "In the main photos grid, all photos
  and videos show as thumbnails in SDR").
- The 1-up viewer reads the decoded bitmap's `hasGainmap()` and switches the window to
  `COLOR_MODE_HDR` when the display can show it [V: `yny`, `ymr`, `axew`].
- On entering HDR it ramps the gain map's `ratioMax` from its minimum to its full value over
  **1500 ms** with an accelerate–decelerate curve, invalidating the photo every frame [V:
  `azcd` case 19, `yng`, `atfu` case 14].
- Region tiles get a crop of the same gain map, scaled to a quarter of the tile, so deep zoom
  stays HDR [V: `axew.h`].
- Wide-gamut photos without a gain map get `COLOR_MODE_WIDE_COLOR_GAMUT` instead [V:
  `yny.i()` state 3].

That is the entire "glow up": real display headroom plus a 1.5 s lighting ramp. No AI, no tone
curve, no auto-enhance.

### Which files get it

The discriminator is the **gain map in the file**, not the camera, the scene or the colours:

| Gets HDR | Does not |
|---|---|
| Pixel 7/8/9 camera JPEGs (Ultra HDR, default on Android 14+) [D] | Screenshots (PNG/SDR) |
| Samsung "Super HDR" JPEGs [D] | SDR camera JPEGs and most DSLR exports |
| iPhone iOS 18+ HEIC with an Adaptive HDR / ISO 21496-1 map [D] | PNG/WebP and most social re-encodes |
| Google Photos "Ultra HDR"/"HDR effect" edits and Lightroom gain-map exports [D] | WhatsApp/Telegram copies (the map is stripped) |
| Any JPEG with `hdrgm:Version` or ISO 21496-1 metadata [V]/[D] | Videos (a separate HDR10/HLG/Dolby Vision path) |

The display side matters as much as the file: an HDR panel with enough current headroom, and on
Android 16 the **Enhanced HDR brightness** setting [D]. At low brightness in a bright room the
system simply applies less of the map; the photo falls back toward its SDR rendition. `hasGainmap`
is authoritative and covers formats whose metadata our scanner does not name.

## 2. The window state machine [V]

`ScreenColorModeMixin` (`yny`) computes a four-state request per displayed photo:

| State | Condition | Applied as |
|---|---|---|
| 1 default | no special colour | the app's configured default mode |
| 2 SDR | sRGB frame, config allows | `COLOR_MODE_DEFAULT` |
| 3 wide gamut | `colorSpace.isWideGamut()` and wide-colour output works | `COLOR_MODE_WIDE_COLOR_GAMUT` |
| 4 HDR | `ColorInfo.hasGainmap` **and** `Display.isHdrSdrRatioAvailable()` **and** the 1-up flag | `COLOR_MODE_HDR` |

`ColorInfo` is `ymr(colorSpace, hasGainmap)`, published by the viewer's display model (`asvy.d`).
The decision is per photo and re-evaluated on `onResume` and model changes, not per frame.

**API 35+** writes `WindowManager.LayoutParams.colorMode` and
`desiredHdrHeadroom` in one `setAttributes` transaction [V: `yny.x()`/`h()`]. The desired headroom
is `0f`, i.e. "let the system choose" — not a hard boost. **API 34** uses
`Window.setColorMode(COLOR_MODE_HDR)` and, on entering HDR, runs a 100 ms `ObjectAnimator` that
multiplies the decor alpha by 1.0001 to force a colour-mode redraw [V: `yny.j()`]. **Below 34**
HDR is unavailable; wide gamut is the ceiling.

The HDR path is gated by `photos.enable_hdr_everywhere`, `photos.enable_hdr_images_1up`,
`hdr_sdr_ratio_check` and a display capability probe; `photos.enable_hdr_memories` adds Memories
and `photos.use_wcg_everywhere` adds wide colour outside the viewer [V: `ymw` static flags].

## 3. The reveal [V]

`PhotoBackgroundMixin` (`azfg`) subscribes to the colour-state publisher (`ynz`) only when the
1-up HDR flags are on. When the state becomes HDR **and this page is the current page**
(`azfg.n == true`, set by `azfgVar.n = aswqVar == azfgVar.d`), it does:

```java
Gainmap g = ((BitmapDrawable) photoView.f).getBitmap().getGainmap();
ObjectAnimator.ofObject(g, yng.a /* ratioMax */, new FloatArrayEvaluator(),
        g.getRatioMin(), g.getRatioMax())
    .setDuration(1500)
    .start();
```

`yng` calls `Gainmap.setRatioMax(r, g, b)`; the update listener is
`((PhotoView) view).invalidate()` [V: `atfu` case 14]. `Gainmap` metadata is mutable and the
hardware canvas reads it on each draw, so no bitmap or texture is replaced. Cancelling restores the
stored `ratioMax` [V: `azju.onAnimationCancel`].

Consequences worth copying:

- The ramp is **once per HDR entry**, not per page view. Swiping between two HDR photos keeps the
  window in HDR and does not pulse.
- The first HDR frame is at `ratioMin` (the SDR rendition), then the file's highlights come up.
  Nothing is synthesised; a map whose maximum equals its minimum has nothing to show.
- It only runs on the photo the user is looking at; neighbours are not animated off screen.

## 4. Tiles and the zoom path [V]

The 1-up renderer is a `PhotoView` (a `ViewGroup`) with a `BitmapDrawable` preview and a
`SubsamplingScaleImageView` tile layer. When a tile lands (`axew.h`), it:

1. Takes the preview bitmap's gain map.
2. Scales its contents to `preview.width / 4 × preview.height / 4`.
3. Crops the region corresponding to the tile (`rect / 4`).
4. Copies the metadata (ratio min/max, gamma, epsilons, display ratios) onto the cropped map.
5. `tile.setGainmap(crop)`.

So the tile is an SDR base plus the matching slice of the same HDR intent. This is why zooming in
Google Photos does not flatten the highlights. (Their config also has an optional native-resolution
`SurfaceView` + `HardwareBufferRenderer` path, `debug.photos.enable_native_renderer` [V: `azkh`,
`azke`]; it is not required for HDR correctness.)

### What the 1-up actually does on zoom [V]

The smali for `PhotoView.s()` (jadx skipped the method; recovered with apktool) settles the
apparent contradiction in the owner's report:

- The normal 1-up is the **display-sized `BitmapDrawable` `f`**, drawn in `PhotoView.onDraw` and
  transformed by the canvas. That is the single HDR picture; it does not change while zooming.
- Only once the scale is above **1.0** does `s()` set the original URI into the
  `SubsamplingScaleImageView` base layer (`n.D(ImageSource)`), with size/aspect and memory
  thresholds and a base-layer scale.
- That SSIV's `SkiaImageRegionDecoder` uses **`BitmapRegionDecoder.decodeRegion`**; the decompiled
  decoder has no gain-map code. Google's *deep-zoom detail tiles are SDR*.
- Therefore Google Photos looks unchanged at normal zoom because the HDR `f` preview is still the
  visible layer; at deep zoom its detail tiles flatten the HDR. It does not have a magic HDR tile
  path. Luma keeps HDR by re-decoding the whole photo as one detail bitmap; normal zoom stays on
  the preview.

Google's reveal is also tied to the window's HDR **state transition**, not to each page; an
HDR→HDR swipe keeps the state and does not ramp [V: `yny`, `azcd`]. Luma deliberately ramps every
settled HDR page instead, because the owner asked for the same lighting change on swipes.

This is why the first Luma zoom looked like a grid: it started tiles while the preview was still
oversampled, and the tile gain map was black or in the wrong frame. The final fix removes the HDR
tile path entirely: normal zoom is preview-only, and HDR detail is one higher-resolution decode
faded in over the preview.

## 5. The rest of the HDR surface

| Capability | Evidence | Notes |
|---|---|---|
| Ultra HDR stills (JPEG + gain map) | [V] `hasGainmap` in `axew`, `ihw`, `ijb`, `tcu`; `image/jpeg_r` asset type | The 1-up path above |
| Wide-gamut stills | [V] `yny.i()` state 3, `ymw.l(colorSpace)` | P3 window without HDR |
| HDR videos | [V] `photos_database_hdrtype_hdr_10`, `_hdr_10_plus`, `_dolby_vision`, `_hlg`; Media3 | The video editor drops the window to wide gamut while its SDR surface is visible and restores HDR after [V: `aypb.jc()/jd()`] |
| HDR Memories | [V] `photos.enable_hdr_memories` | Memories carousel can render HDR [D] |
| Editor HDR preview/export | [V] `HDR_GAINMAP` effect, `RenderResult.getGainmap()`, `NativeRenderer` gain-map compute/attach | Window set to HDR when the editor supports the gain map [V: `auaz`, `auvm`, `axbs`] |
| Gain-map reconstruction after edits | [V] `GainmapTransfer.transferGainMapNative(...)` (Pixel 8+, per Google Research) | An ML model rebuilds the map after operations that cannot transform it analytically |
| Gain-map-preserving transforms | [V] `aywx` detaches/re-attaches the gain map around scaling; `Bitmap.createScaledBitmap`/`createBitmap` transform it on API 34+ | Rotation/crop scale the map with the base |
| SDR grid | [D] Google Photos Help; [V] the grid path never calls `hasGainmap` | Deliberate: scroll cost and consistent thumbnails |
| Backup keeps HDR, share/export may flatten | [D] Google Photos Help | Not an app-side viewer concern |

## 6. What Luma adopted (27 November 2026)

| Google behaviour | Luma implementation |
|---|---|
| Per-photo colour request | `ViewerColorFacts` + `ViewerColorPolicy` (`feature/viewer/image/ViewerColor.kt`) |
| Four window states | `ViewerColorMode.Default / WideGamut / Hdr`; `chrome/ViewerColorWindow.kt` |
| API 35 atomic mode + headroom | `LayoutParams.colorMode` + `desiredHdrHeadroom` in one transaction |
| API 34 `setColorMode` | same, with a draw invalidation; the alpha nudge is omitted because the reveal invalidates every frame |
| 1500 ms gain-map ramp | `HdrReveal` + `HdrGainmap` in `ViewerPhotoNode`, draw-only invalidation |
| Reveal on each page | the host issues a reveal token for every settled HDR page, including HDR→HDR swipes; Google only ramps on the window's HDR entry |
| Normal zoom is one picture | below 1.5× and while the preview is within 5% of screen density, no tiles are requested at all; the display-sized HDR preview is scaled |
| HDR remains at deep zoom | one whole-photo decode at up to 3840 px with its gain map (`ViewerPhotoNode.startDetail`), faded in over 200 ms; never a tile set, so no per-tile gain-map frame can disagree |
| Reduced motion | the ramp is skipped; the full rendition is applied immediately |
| Restore on leave | previous window mode/headroom captured once and restored on pause, dispose and page-to-SDR |
| Mixed SDR/HDR UI | Details sheet lowers `desiredHdrHeadroom` to 2x (API 35+); the photo alone uses the system default |
| No extra chrome | no HDR badge, no filter, no synthetic glow |

Deliberately **not** copied: the optional native-resolution SurfaceView renderer (a performance
experiment behind a debug flag, not required for HDR), gain-map regeneration after edits (the
editor remains SDR for now; documented in [editor.md](../features/editor.md)), and any automatic
enhancement of SDR photos.

### The tile-channel trap (fixed 27 November 2026)

The first implementation zoomed into a **dark grid**. The preview was correct; every region tile
was dark. The cause is a channel-layout detail, not the HDR maths:

- An Ultra HDR gain map is usually single-channel `ALPHA_8`.
- Our preview is a `HARDWARE` bitmap, so the portable way to read its gain map is
  `Bitmap.copy(ARGB_8888)`. That conversion puts the single channel in **alpha** and leaves RGB at
  zero (it is the same conversion AOSP's `allocateHardwareGainmap` corrects with its
  `alphaToOpaque` matrix).
- HWUI treats an `ARGB_8888` gain map as a 3-channel map and samples **RGB**. Zero RGB means the
  map's `ratioMin` at every pixel; Pixel maps often have `ratioMin < 1`, so each tile is darkened.
- Google Photos never converts: its `Gainmap.getGainmapContents()` stays `ALPHA_8` through
  `createScaledBitmap`/`createBitmap`, so HWUI samples alpha and the tile matches the preview.

A second block pattern appeared only on some photos. The gain map is stored in the primary's
**stored** frame while the preview is EXIF-oriented. On a 90/270 photo the preview can be portrait
while the map is landscape. Cropping that map in the preview's frame puts the gain in the wrong
place, and because the map is low frequency the mismatch shows as rectangular brightness blocks at
zoom. Detecting the frame by aspect fixed that case, but the owner's report made the conclusion
clearer: **any** per-tile gain-map crop is a second rendering intent that can disagree with its
neighbour.

The final implementation removes HDR from the region-tile path. At zoom, the whole photo is
re-decoded once at up to 3840 px with its own gain map and faded in. There is exactly one HDR
rendering of the photo, so no channel layout or frame choice can produce a block boundary. The
tile path remains only for photos without a gain map. The channel-layout and frame findings above
are kept because they explain the failed intermediate design and because they still apply to any
future tiled HDR attempt.

## 7. Device facts and open checks

- Pixel 9 exposes `Display.isHdrSdrRatioAvailable() == true`; Android 16 also has the system
  **Enhanced HDR brightness** setting, which scales the effect [D].
- Screenshots are tone-mapped to SDR by the platform [D], so screenshot tests cannot assert the
  boost; the reveal curve and the colour decision are unit-tested instead.
- AOSP confirms the preview path keeps the gain map: `ImageDecoder` extracts it for hardware
  bitmaps and scales it with the target size; only the `LOW_RAM` memory policy or a post-processor
  skips it, and Luma uses `MEMORY_POLICY_DEFAULT`. A real Ultra HDR file is still the device check.
- Open: whether Compose's hardware draw path applies the map exactly like `ImageView` (the
  official Compose sample says it does).
- Open: HDR detail decode time and memory on a 50 MP source. It is one bitmap capped at 3840 px on
  the long side (about 44 MB at 4:3), decoded on the IO lane; the owner confirmed the visual result,
  but the decode latency itself has no device measurement.
- Resolved by construction: an EXIF-rotated (90/270) Ultra HDR photo at zoom. The detail path
  decodes through the same oriented preview path as everything else, so there is no raw-frame crop
  to mismatch.
- Open: the light viewer theme. The viewer is dark by default, but a user can follow a light app
  theme; the SDR ivory chrome next to an HDR photo is the perceptual mixed-scene case the platform
  blog describes. The Details sheet already caps headroom at 2x; the always-visible chrome does not.

## 8. References

- [Google Photos Help — HDR photos](https://support.google.com/photos/answer/14159275)
- [Android — Ultra HDR image format](https://developer.android.com/media/platform/hdr-image-format)
- [Android — Display Ultra HDR images](https://developers.android.com/media/grow/ultra-hdr-display)
- [Android Developers Blog — HDR and User Interfaces](https://android-developers.googleblog.com/2025/09/hdr-and-user-interfaces.html)
- [Google Research — HDR photo editing with machine learning](https://research.google/blog/hdr-photo-editing-with-machine-learning)

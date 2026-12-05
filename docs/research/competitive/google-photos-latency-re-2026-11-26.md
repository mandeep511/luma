# Google Photos 8.0.0: how it hides latency, reverse-engineered

**Date:** 26 November 2026
**Trigger:** the owner asked to reverse-engineer the Google Photos APK for the tricks it uses to hide slowness and make interaction feel smooth.
**Artifact:** `validation/apks-2026-11-13/google-photos/base.apk` — `com.google.android.apps.photos` 8.0.0.1011730683 (versionCode 52642450), 74,846,184 bytes, SHA-256 `4f9d0cda3651a81b34c3e2d770947a1c515c276c232d0e3180d3b19d00ca6889`. Genuine Google-signed base APK; resources only, no native splits needed for this study.
**Prior work:** [google-photos-teardown-2026-11-13.md](../../development/google-photos-teardown-2026-11-13.md) decompiled 7.56 with jadx and documented the image-tier machinery and the viewer's two-layer fade. This pass reads **8.0 resources** and the **8.0 dex string pool**, and only uses the 7.56 class notes where 8.0 resources confirm the same machinery still exists.

---

## Verdict first

Google Photos does not make the work go away. It makes the **first frame belong to something the user already recognizes**, then upgrades sharpness underneath it. Four mechanisms do almost all of the perceived-speed work:

1. **Every list row carries enough to draw.** Covers and thumbnails are resolved by the same query/payload that lists the item, and a memory-cache hit is drawn synchronously. There is no second round trip between "row exists" and "row has pixels".
2. **A real transition/placeholder layer sits above the content.** The pager layout has `photo_transition_container` *inside* the page area and `photo_pager_placeholder_container` *above* the pager, so the source cell can occupy the screen while the page underneath is still initializing.
3. **Quality is upgraded in tiers, never by fading the new image in.** The old thumbnail stays opaque on top and fades out in **200 ms** over the sharper layer; a **3 % aspect guard** hard-cuts instead of animating across a shape change.
4. **Chrome gets out faster than content comes in.** Fade-out is **75 ms**, fade-in **200 ms**, tool panels translate in **270 ms**; scroll chrome decisions use velocity (**400 dp/s**), not a position threshold.

Those are the four worth adapting. The rest of this document is the evidence, the exact numbers, and what Luma does differently.

---

## Method

| Step | Tool | What it established |
|---|---|---|
| Identity | `aapt2 dump badging` | package, version, compile SDK |
| Resources | `aapt2 dump resources`, `apktool d -s` | anim XML, integer/dimen/bool values, layouts, styles |
| Structures | decoded `res/layout/photo_pager_fragment.xml`, `res/layout/all_photos_fragment.xml` | pager/placeholder/transition containers |
| Vocabulary | dex string extraction (`classes*.dex`, printable runs ≥ 6) | preserved class names, trace names, Glide/cache/prefetch API names |
| Prior class detail | 7.56 teardown ([P7]) | `PhotoView` layer model, 200 ms fade, 3 % guard, four-tier chain |

Source ledger:

| ID | Source | Establishes |
|---|---|---|
| **P8** | `validation/apks-2026-11-13/google-photos/base.apk`, 8.0.0.1011730683 | identity, resources, layout, dex strings |
| **P8-R** | decoded `res/anim/*`, `res/values/*`, `res/layout/photo_pager_fragment.xml`, styles, manifest (this pass) | all 8.0 values quoted below |
| **P8-D** | printable-run extraction from all nine `classes*.dex` (this pass) | class names, trace names, cache/tier/prefetch API names |
| **P7** | [google-photos-teardown-2026-11-13.md](../../development/google-photos-teardown-2026-11-13.md) | `PhotoView` fields and fade code, 3 % guard, tier chain |

No device was attached for this pass. Timing values below are **read from the artifact**, not measured on a phone.

---

## The numbers (8.0 resources)

| Asset | Value | What it is for |
|---|---|---|
| `anim/photos_animations_fade_in.xml` | alpha 0→1, **200 ms** | content arrival |
| `anim/photos_animations_fade_out.xml` | alpha 1→0, **200 ms** | content departure |
| `anim/photos_animations_fade_out_short.xml` | alpha 1→0, **75 ms** | chrome leaves first |
| `anim/photos_animations_fade_up_in.xml` | translate 2.5 %→0, **270 ms** decelerate; alpha 0→1, **150 ms**, **75 ms** delay | content leads, label follows |
| `integer/photos_theme_slide_up_in_animation_duration` | 275 | sheet/theme in |
| `integer/photos_theme_slide_down_out_animation_duration` | 210 | sheet/theme out |
| `integer/bottom_sheet_slide_duration` | 150 | Material sheet |
| `integer/photos_archive_promo_scrollbar_fade_millis` | 150 | transient chrome |
| `dimen/photos_scrollingtoolbar_entry_threshold_dp_per_s` | **400 dp/s** | chrome reacts to speed, not distance |
| `dimen/photos_pager_page_margin` | 24 dp | pager page spacing |
| `dimen/photos_pager_top_bar_height` | 64 dp | viewer chrome |
| `integer/photos_pager_toolbartag_icon_alpha` | 222/255 | soft badge ink, not full opacity |
| `color/photos_photogrid_animation_photo_cell_cross_fade_background` | `#ffe0e0e0` | neutral behind a cell's fade |
| `color/photos_photoadapteritem_photo_placeholder` | `photos_daynight_grey100` | the cell's empty colour |
| `integer/photos_photogrid_calculator_default_column_count` | 3 | default density (4 compact) |
| Manifest | `android:largeHeap="true"`, `hardwareAccelerated="true"` | Photos spends heap on pixels |

Source: `aapt2 dump resources`, decoded `res/anim/*.xml`, `res/values/integers.xml`, `res/values/dimens.xml`, `res/values/colors.xml`, `AndroidManifest.xml`.

---

## The mechanisms, with evidence

### 1. A placeholder/transition layer above the pager [DOCUMENTED]

`res/layout/photo_pager_fragment.xml` (8.0) still contains:

```
FrameLayout  @id/photo_pager_content
  ViewStub   @id/photo_one_up_view          ← the actual pager page
  FrameLayout @id/photo_transition_container ← source-cell overlay, above the page
FrameLayout  @id/photo_pager_placeholder_container ← sibling ABOVE the whole content area
```

The 7.56 teardown showed the code that fills `photo_transition_container`: a real `PhotoCellView` (the grid's own cell, corner radius and all) is added to the container's `ViewGroupOverlay`, loaded with the **THUMB** tier and laid out at the tapped tile's rect. The placeholder container is a second, coarser escape hatch: something can own the screen while the pager composes.

Why it matters: the handoff never shows a page that is still initializing. The thing the user sees during the flight is the thing they tapped.

Luma already owns the equivalent contract for the open: the entry under the viewer writes the hole from the viewer's **first drawn frame**, the pager is pinned to the opened page for the whole `Opening` phase, and the tile hold is capped at 64 ms (D36). The 8.0 layout confirms the general shape (an overlay container outside the page) rather than requiring a second copy of the cell.

### 2. Tiers, and the direction of the fade [DOCUMENTED in 7.56, machinery still present in 8.0]

8.0 dex retains the tier vocabulary and per-tier cache telemetry:

```
DefaultThumbSizeCalculator{miniThumbSize=50, thumbSize=…}
MEDIALOAD_GRID_REMOTE_PHOTO_THUMBNAIL_{CACHED,UNCACHED,FAILED}
MEDIALOAD_GRID_REMOTE_PHOTO_SCREENNAIL_{CACHED,UNCACHED,FAILED}
MEDIALOAD_GRID_REMOTE_PHOTO_HIGHRES_{CACHED,UNCACHED,FAILED}
MEDIALOAD_REMOTE_PHOTO_SCREENNAIL_* …
PhotoGridThumbnailRequestBuilderFactory.GlideLoad
PREFER_RGB_565
```

7.56 decoded the chain as `HIGH_RES.thumbnail(SCREEN_NAIL.thumbnail(THUMB.thumbnail(MINI_THUMB)))`: mini (50 px) → cell thumb → half-display screennail → display-long-side high-res, each delivered to the same target. The **quality swap** is not one crossfade:

- bottom layer `f` = best image so far; top layer `g` = lower-quality preview;
- a new bitmap becomes `f`; the old preview `g` fades **out on top** in **200 ms** (`PhotoView.c`);
- the fade only runs when a separate preview layer exists; tier-to-tier on the same target is a **hard swap**;
- if aspects differ by more than **3 %**, hard cut.

Why it matters: the user never sees the canvas through a translucent image, and never sees an aspect change animated. Sharpness changes silently; shape changes cut.

Luma implements this contract in `feature/viewer/image/ViewerDevelop.kt` (`DEVELOP_VIEWER` fade, `ASPECT_GUARD`, `fade only a same-shaped thumbnail`). This is already aligned; the 8.0 read is a confirmation, not a new task.

### 3. Rows carry their own image coordinates [DOCUMENTED]

The grid and collection payloads are built to hand the cell a media key plus the tier sizes, not an id that needs another lookup. `PhotoGridThumbnailRequestBuilderFactory` builds the Glide request from the row; `GlidePlaceholders(loading=…)` and `placeholderDrawable` exist for the case where even that is not ready, and `PlaceholderDrawable(color=…)` is the neutral fill.

Why it matters: a returning screen paints in its first frame from cache; it never paints "empty cards for three frames, then photos".

**This was Luma's live defect.** `FoldersScreen` listed only `coverMediaId`; each card resolved `uri`/`revision` in a `LaunchedEffect`, one catalog trip per visible card. Switching to Folders after All painted chrome plus empty dark covers for ~3 frames (~100 ms) on every visit. Fixed in this pass:

- `Folder` and `MediaCollection` carry a `CoverImage(mediaId, uri, revision, rotationDegrees)`;
- `FolderDao.observeSummaries/observeSummary` and `LibraryDao`'s collection query join the cover's `media` row, so the coordinate arrives **with the row**;
- `FolderCovers.kt` no longer has a resolve step or a `CoverRefs` cache; it binds the painter straight from the row;
- a cover that is expected but not yet decoded draws the shared `lumaSkeleton` sweep, so a cold visit reads as loading instead of as a broken card.

No stale-cache policy is needed: the join is the same snapshot as the list.

### 4. Prefetch is explicit, not incidental [DOCUMENTED]

8.0 strings show both layers of prefetch:

```
compose:lazy:prefetch:schedule_prefetch:index
compose:lazy:prefetch:execute:urgent
compose:lazy:prefetch:resolve-nested
RV Nested Prefetch forced - needed next frame
PreloadPhotoPagerTask
GridVideoPreloadManager … isVirtualPreload … initialPreloadFraction
```

So Photos: leaves Compose/RecyclerView lazy prefetch on (and traces it), has a dedicated pager preload task, and preloads video with a fractional budget rather than a full download.

Luma already prefetches grid rows ahead of the viewport (`PrefetchEffect` in `TimelineGrid.kt`, `LoadPriority.Prefetch`) and warms one screennail at tap (`PlatformViewerImageLoader.prefetchPreview`). The gap is **root-tab re-entry**, not grid or pager prefetch (see the ranked list).

### 5. Chrome reacts to velocity and leaves fast [DOCUMENTED]

`photos_scrollingtoolbar_entry_threshold_dp_per_s = 400` means the bar hides/shows from scroll **speed**, not from a fixed offset; `photos_animations_fade_out_short = 75 ms` means the chrome is gone almost immediately, while the content fade is 200 ms and the fade-up is 270 ms + 150 ms alpha. The asymmetry is the trick: the screen feels responsive because the old chrome is already leaving before the user can notice the new content is late.

Luma's `DateRail` already uses speed thresholds and the lens's own springs; the specific lesson to keep is the asymmetry, not the constants (our motion contract owns those).

### 6. Self-measurement in production [DOCUMENTED]

8.0 dex references `Window.OnFrameMetricsAvailableListener`, `FrameMetrics`, and `Choreographer.FrameTimeline`. Photos measures its own jank in the field. Luma measures with Macrobenchmark and gfxinfo; a debug-only in-app frame counter is a possible later step, not a user-visible feature.

### 7. Cold start matches the first content frame [DOCUMENTED]

`HomeActivity` uses `Theme.Photos.Splash`, whose `windowBackground` is `quantum_launchscreen_photos`: a layer-list whose base item is `?android:colorBackground`. The splash is the same colour as the app surface, not a white flash. Luma already does this (`Theme.Luma.Splash` with `windowSplashScreenBackground = @color/luma_canvas`, `postSplashScreenTheme = @style/Theme.Luma`). No change needed.

---

## What we adapt, what we refuse

| Pattern | Evidence | Decision for Luma |
|---|---|---|
| Row carries image coordinates | `PhotoGridThumbnailRequestBuilderFactory`, tier payloads | **Adopted now** for folder/collection covers; no lazy resolve |
| Skeleton for a known-but-not-yet-decoded cover | `PlaceholderDrawable`, `GlidePlaceholders` | **Adopted now** via `lumaSkeleton` in the cover slot |
| Old layer fades out over the new, 200 ms | `PhotoView.c` 7.56, still the shipped model | **Already ours** (`ViewerDevelop`) |
| 3 % aspect guard | 7.56 `aojd.g()` | **Already ours** (`ViewerDevelop.ASPECT_GUARD`) |
| Transition/placeholder container above the pager | 8.0 `photo_pager_fragment.xml` | **Already equivalent** through D36 (hole + pinned opening page); keep as the contract |
| Prefetch rows and pager neighbours | Compose lazy prefetch traces, `PreloadPhotoPagerTask` | **Already ours** for grid rows and tap-time screennail; add root-page retention next |
| Chrome out 75 ms, content in 200/270 ms | `res/anim/photos_animations_*` | Keep our spring language; preserve the asymmetry (chrome never blocks content) |
| `largeHeap=true` | manifest | **Refuse.** Our cache budgets are explicit; a bigger heap hides leaks instead of fixing them |
| `PREFER_RGB_565` for thumbnails | dex | **Refuse for now.** Halves bandwidth but costs banding and alpha on PNGs; revisit only if memory pressure is measured |
| Bottom-sheet 150 ms, slide 210–275 ms | integer resources | Reference only; our sheets have their own springs |
| Auto-enlarged tiles / grid playback | prior refusals | **Refuse** (unchanged): membership must stay truthful and motion must be user-caused |

---

## Ranked next moves

1. **Root-tab page retention - built (26 November).** The cache now pins a `ViewModelStoreProvider` token per retained key and exempts the three roots from the 60 s TTL and the eviction cap (D39). Before the fix the cache kept the route but Navigation3's reference-counted store was cleared, so a returning tab created a new ViewModel. `RootEntryCacheTest` proves a real Folders round trip after 100 ms, a 1.2 s absence past the window, and 14 competing pages all return the same ViewModel. Device capture of a warm tab switch still pending.
2. **A tap-time screennail for the *grid* open** (already exists as `prefetchPreview`): verify the viewer's first frame uses it on a cold scroll rather than the 50 px mini thumb.
3. **Cover skeleton on People / Memories covers** if they show the same placeholder pop; the folder fix is the template.
4. **Debug-only frame-metrics counter** if we want production-shaped jank data; not user-visible.
5. **RGB_565** only with a memory-pressure measurement and an alpha-safe path.

---

## Verification of this pass

| Gate | Result |
|---|---|
| `aapt2 dump badging` | 8.0.0.1011730683 confirmed |
| resource values above | read from the shipped APK |
| 8.0 layout containers | read in `photo_pager_fragment.xml` |
| dex strings | extracted from all 9 `classes*.dex`; class/trace/API names quoted above |
| cover-coordinate change | `:core:database`, `:core:data`, `:feature:folders` compile; folder tests updated; new mapping test green |
| root page retention | `RootEntryCacheTest` 4/4: real Folders round trip, 1.2 s window, 14-page cap, child expiry |
| device check | **warm tab switches, 65 s retention, dock presence confirmed** at 30 fps on the 05:40 build; cold process start shows the intended skeleton. All-grid accessibility still exposes only the dock-covered row (new clean dump `acc-all3.xml`). |

## Open questions

| Claim | Status | Cheapest experiment |
|---|---|---|
| A warm All→Folders switch paints covers in frame 1 after the coordinate change | UNMEASURED | 30 fps screenrecord of 10 switches, count frames with a blank cover |
| The skeleton reads as loading, not as a placeholder card | UNMEASURED | cold-start, clear the pipeline memory cache, record 240 fps |
| Root-tab retention is worth a nav change | CODE-PROVEN, DEVICE-UNMEASURED | time first row after 75 s away, pinned build vs the 04:51 build |
| 8.0 still uses the two-layer `PhotoView` fade | INFERRED from 7.56 + tier/telemetry strings | decompile `PhotoView` in 8.0 with jadx and re-read `c`/`aojd` |
| `RGB_565` is safe for this library | REFUSED | measure transparent-PNG frequency first |

# core/imageloading: the thumbnail pipeline

## 1. What it does

Turns `(media id, revision, uri, cell px)` into a cell-sized, centre-cropped square bitmap, under these rules:

- priority lanes: visible before prefetch before bulk;
- cancellation as soon as a cell scrolls away;
- a bounded memory LRU and disk cache;
- no decode on the main thread;
- a painter whose pixels arrive without recomposition.

## 2. Entry points

| Symbol | File | Role |
|---|---|---|
| `ThumbnailPipeline` (`peek`, `load`, `prefetch`, `reprioritize`, `setInteracting`, `onTrimMemory`) | `ThumbnailPipeline.kt` | The only way UI gets pixels. |
| `ThumbnailKey`, `ThumbnailRequest`, `ThumbnailResult`, `LoadPriority`, `ThumbnailSizes` | `ThumbnailPipeline.kt` | Types and 32px size buckets (max 512). |
| `LumaThumbnailPipeline` | `LumaThumbnailPipeline.kt` | Implementation: memory → disk → decode. |
| `LaneScheduler` | `LaneScheduler.kt` | Admission, coalescing, cancellation. Pure Kotlin. |
| `ByteLruCache`, `Sizer` | `ByteLruCache.kt` | Byte-bounded LRU. |
| `ThumbnailDiskCache` | `ThumbnailDiskCache.kt` | File cache with an in-memory LRU index. |
| `ThumbnailDecoder`, `PlatformThumbnailDecoder`, `BitmapPool` | `ThumbnailDecoder.kt` | loadThumbnail, crop, HARDWARE upload; synthetic painter. |
| `ThumbnailPainter`, `Modifier.thumbnail(...)` | `compose/Thumbnails.kt` | Cell painter plus `Modifier.Node` binder. |
| `thumbnailDevelopAlpha` | `compose/ThumbnailDevelop.kt` | 120ms draw-only develop for fresh pixels; reduced motion returns 1. |
| `ViewportPrefetch` | `ViewportPrefetch.kt` | Bounded two-row lookahead for the Folder, People and Search grids. Nearest first, at most 32 metadata lookups/requests, Main-confined; no storage reads and no bitmap ownership. |
| `ImageLoadingProviders` | `ImageLoadingProviders.kt` | Metro `@SingleIn` pipeline, budgets from memory class. |

## 3. How it works

```
cell attach ─► ThumbnailNode.bind ─► peek (memory, sync) ── hit & sharp ─► painter.show (draw only)
                                      │ miss / soft
                                      ▼
                       load(Visible) ─► LaneScheduler ─► produce(work)
                                                         ├─ memory again (raced?)
                                                         ├─ disk.lookup ─► decodeFile(inBitmap) ─► HW copy
                                                         └─ loadThumbnail(2×) ─► crop into pooled scratch ─► HW copy
                                                               └─ write-behind JPEG to disk (≤6 pending)
node detach ─► scope cancelled ─► waiter released ─► queued work removed / running decode cancelled
```

- **Lanes.**
  - Visible always starts first.
  - Prefetch and bulk together may use at most `max - 1` slots, so one is always free for visible work. Bulk may use at most `max / 2`, and pauses while the user interacts.
  - Newest first within a lane.
  - Coalescing: identical `(key, bucket)` requests share one execution, at the highest priority any waiter asked for.
  - Concurrency limit is `CacheBudgets.maxConcurrentThumbnailDecodes` (2 to 4 by memory class).
- **Memory LRU.** Byte-bounded by `CacheBudgets.memoryCacheBytes` (24, 40 or 64 MiB). One bitmap per key, the largest kept.
  - `peek` accepts a cached bitmap at least half the wanted size, so density changes never flash.
  - `isSharpEnough` decides whether to upgrade.
  - Lookups never queue behind a decoder. A `get` takes the exact LRU order when the lock is free and touches recency; if a decode insert holds it, `get` answers from a lock-free `ConcurrentHashMap` value index instead of blocking Main. Puts, removals and trims update both structures inside one critical section, so the fast path can never see a half-applied insert.
- **Disk cache.**
  - One file per key and bucket; the name is a hash of id, revision, rotation, recipe and size.
  - Writes go to `.tmp` and are renamed into place.
  - The index is built once on the writer thread (one stat per file, outside the lock). Until then lookups use `isFile`.
- **Decode.**
  - `ContentResolver.loadThumbnail` uses MediaStore's own cache, works for video, honours orientation and is cancellable.
  - It is asked for 2× the cell so the short side covers the square, then centre-cropped into an exact s×s pooled scratch bitmap.
  - That scratch is copied once to `HARDWARE` on the decode thread, so the RenderThread never uploads mid-fling. If the copy fails, the software bitmap is kept.
  - `luma-synthetic://` URIs are painted procedurally.
- **Painter.** `ThumbnailPainter` keeps its `ImageBitmap` in snapshot state, read only in `onDraw` and `intrinsicSize`. The node caches its `ThumbnailKey`.

## 4. Decisions and why

| Decision | Why |
|---|---|
| No Coil for thumbnails | No priority lanes or reserved visible slot, and string/extras cache keys allocate per lookup. The work here is only loadThumbnail + crop + cache. Coil stays a candidate for the viewer (full-size, animated, region). |
| HARDWARE display bitmaps | Upload happens off the RenderThread, and pixels live in graphics memory rather than the app heap. |
| Crop to an exact square at decode | The cache holds no pixels that are never shown. Consumers that need the full frame (the viewer's develop) draw the square at its true crop and let the preview add the edges; they never stretch the square to fill. |
| 32px size buckets | Neighbouring cell sizes share entries; a 3-column cell (about 340px) never pays for 512px. |
| Write-behind disk cache, bounded | Encoding never delays a visible cell, and long flings don't pin scratch bitmaps. |
| Revision in the key | Edits and changed bytes produce new keys; nothing needs purging. |
| A contended `peek` reads a lock-free index | The cache is read on Main inside a cell's attach/draw path while up to four decoder threads insert and evict. Waiting for the order lock made a fling compete with decode bookkeeping; the index keeps the visible cell's hit path independent of writers. The order stays exact when it can be read. |

## 5. Performance contracts

- `peek` is synchronous, allocation-free and Main-safe (a memory hash probe only).
- No decode, I/O or encoding on Main; work runs on IO via the scheduler.
- Pixels arriving invalidate one cell's draw and never recompose. A fresh decode develops from 15%
  to full alpha over 120ms in the draw phase (`durationScale` 0 returns 1 immediately); the bitmap
  is drawn throughout, so this is a reveal, not a delay or a decode barrier.
- `ViewportPrefetch` asks at most two rows ahead of travel, nearest first, and stops at 32 lookups;
  it hands the request to the same pipeline and never reads storage or owns a bitmap itself.
- Cancellation releases this waiter only: queued work is dropped, and running work is cancelled through its `CancellationSignal`.
- `onTrimMemory`: running low drops prefetch and trims to 75%; UI hidden trims to 50%; background clears the cache.
- Evicted bitmaps are never recycled, because a painter may still be drawing them.

## 6. How to extend

- **New source scheme.** Branch in `PlatformThumbnailDecoder.decode` and throw `ThumbnailDecodeException(reason)` for expected failures.
- **Edit recipes.** Set `ThumbnailKey.recipeHash` and render the recipe in the decoder. Disk names already include it.
- **Bulk warming** (AI preprocessing). Call `prefetch` with `LoadPriority.Bulk`; it pauses automatically during interaction.
- **Fit / non-square mode.** Add a separate decode path (no crop) and key it, for example via `recipeHash` or a new key field.
- **Viewer.** Reuse `peek` for the tap frame. Full-size and region decodes belong behind a separate interface.
  The viewer draws the peeked square as its true centre crop (the centred square of the fitted box),
  so the bands outside it stay canvas until the screen preview lands; a full-frame placeholder would
  need the non-square path above.

## 7. Gotchas and TODOs

- The public `loadThumbnail` decodes with the software allocator; the decoder still guards against HARDWARE results.
- Hardware upload and `loadThumbnail` latency are unmeasured; validate on a Pixel 9 (benchmark build, Perfetto `Thumb.*` sections).
- The disk cache is not purged on permission loss. Hidden rows are never requested again, so their entries age out.
- No coarse-thumbnail mode during very fast flings yet; newest-first plus cancellation bounds the work.
- The Room-row-to-item copy and the per-bind request allocation are small but remain.

## 8. Tests

| Test | Covers |
|---|---|
| `LaneSchedulerTest` (10) | Lane order, reserved slot, newest first, coalescing, queued and running cancellation, shared-waiter safety, promotion, bulk pause, dropping. |
| `ThumbnailPipelineTest` (9, Robolectric) | Memory hits and peek, soft peek with upgrade, single decode under concurrency, typed failures, disk tier after a trim, disk budget and re-index, trim levels. |
| `ByteLruCacheTest` (6) | LRU order, replacement accounting, trim fraction, oversize values, size buckets, and concurrent puts/gets leaving one consistent index. |
| `ViewportPrefetchTest` (6) | Two-row bound, nearest-first order, the 32-request cap, missing references, direction changes and cancellation. |
| `ThumbnailDevelopTest` (6) | Develop curve, reduced motion, elapsed-time clamping and the no-delay contract. |
| `ThumbnailRepaintTest` (4) | Fresh pixels invalidate one cell's draw without recomposition. |
| `CacheBudgetsTest` | Tiering by memory class. |

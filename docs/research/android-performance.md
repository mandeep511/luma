# Android gallery: storage reality, performance architecture and quality gates

Research date: 7 October 2026. This is a proposed engineering design, not a claim that an app has been implemented or benchmarked. Numerical budgets below are initial acceptance targets to validate on named physical devices.

## 1. What “all photos” can honestly mean

The product promise should be **all accessible photos, across your connected sources**. A normal app cannot guarantee every file on a device. We should make coverage intelligible without making permissions the home screen.

| Source | Access approach | Product treatment |
|---|---|---|
| Indexed local images/videos | MediaStore with appropriate broad media access | Included in All by default when access is granted |
| Removable SD media | Enumerate accessible MediaStore volumes; optionally connect eligible directory trees | Show source identity; disconnected card becomes unavailable rather than looking deleted |
| User-selected files only | Android partial photo permission or picker grants | Clear quiet label: Selected access; “Add photos” and “Allow all” where available |
| Additional shared folders not represented in index | User grants eligible SAF directory trees; incremental directory catalog | Explicit “Connect folder”; async discovery; no requirement to wait for full traversal |
| Hidden or `.nomedia` content | Only through a location the app can access; separately enabled inclusion | Respect exclusion by default; let user opt in per source; distinguish hidden from securely locked |
| Downloads | MediaStore where indexed and accessible; SAF for other documents/providers | Connect eligible subfolders or individual items; do not imply unrestricted Downloads tree access |
| Cloud provider | Explicit connector/provider capability or selected cloud picker content | Never pretend it is local; show download state and offline capability |
| Other apps’ private internal files, Android/data and obb | Not a general gallery capability | Explain limitation only in coverage diagnostics; never ask for impossible permissions |

Android documents partial visual-media access from Android 14; permissions can change outside the app. SAF grants apply to chosen trees and have Android 11 restrictions, including internal/eligible SD roots, Downloads root, Android/data and obb. Persisted grants can become invalid after moves/deletions. Broad all-files access still excludes other apps’ app-specific directories and has Play restrictions. [S1–S3]

**Recommendation:** launch with MediaStore + explicitly connected SAF sources. Do not make `MANAGE_EXTERNAL_STORAGE` a baseline requirement. If a later dedicated file-management distribution needs it, evaluate actual eligible core use and store policy; it remains no route into every app sandbox. Photo library and file-management special access are different capabilities.

Coverage UI: a small source count in library details opens **Sources** with media count, last successful refresh, permission scope, excluded subfolders and disconnected status. A temporary header should appear only when a change materially reduces visible coverage. Refresh should retain last known usable data while reconciling; it must not blank the app.

## 2. Evidence of problems to design against

These are user reports, not independently reproduced benchmarks or proof of prevalence.

| Evidence | Reported friction | Engineering implication |
|---|---|---|
| Fossify #1092, Jul 2026 [S4] | 30,000 images across hundreds of subfolders; folder taps sometimes delayed 5–20+ seconds; refresh freezes | Render useful data immediately; never tie interactivity to whole-library traversal |
| Signal #14566, Jan 2026 [S5] | 10k–50k+ media picker appears frozen for minutes; reporter identifies full materialization, allocations and sorting | Bound queries/results, avoid full Kotlin object graphs, independently verify diagnosis |
| Fossify #301 [S6] | Photos cannot open until previews load | Tap/open has priority over prefetch; cancel stale work |
| Fossify #440 [S7] | Same screenshot displayed twice; excluding a location removes both appearances | Identity/canonicalization across source adapters; separate identical bytes from duplicate references |
| Reddit: thumbnail cache [S8] | Video thumbnails repeatedly slow; hundreds of folders costly to update | Retain useful bounded disk cache, prioritize folder covers and current viewport |
| Reddit: SD indexing [S9] | 15k SD photos, black thumbs and repeated indexing | Reconnect-aware source catalog; persistent metadata; error-specific thumbnail retry |
| Reddit: full-size thumbs/filesystem [S10] | Users want uncropped thumbs and hierarchical folders together | Density and fit controls; persistent folder tree, not flat buckets only |

## 3. Architecture: never make the library wait for intelligence

Proposed native Kotlin architecture: Compose shell, bounded image pipeline, Room/SQLite catalog, Paging, source adapters and isolated AI jobs. Use a rendering abstraction so a benchmarked RecyclerView or custom View grid can replace the central grid if Compose fails the same quality gates (see `../decisions.md`). Neither framework deserves an unconditional speed claim; image decoding, query strategy and recomposition behavior matter more than slogans.

Compose practices supported by Android guidance include stable lazy keys, deferred state reads, avoiding expensive work during composition and reducing unnecessary recomposition. Ship release builds with R8, startup/baseline profiles covering the actual navigation, scrub and edit journeys. Evaluate on physical devices; debug-build speed is not an acceptance result. [S11, S12]

### Catalog and consistency

- Source adapter exposes capabilities: read, thumbnail, export, write, rename, move, trash, permanent delete; availability and grant scope are separate from media existence.
- Identifier is `(source, volume/provider identity, item ID)`; maintain reference aliases. Avoid treating filename or basename as globally unique. SAF identity and MediaStore identity can refer to the same bytes; reconcile only when reliably established, and retain uncertainty otherwise.
- Lightweight records include URI identity, type, normalized sort time, dimensions, source/folder ID, revision and minimal flags. EXIF parsing, hashes, face data and vectors are lazy side tables.
- Date policy: date taken when valid, then modification/import fallback; preserve original timezone ambiguity. Offer date correction for bad imports; mark undated rather than inventing certainty. Cache day/month section counts.
- First meaningful viewport comes directly from bounded metadata query/cache; initial full catalog sync continues behind it. Paging does not require loading every row into memory. [S13]
- Use indexed keyset pagination for chronological access: `(sortTime, stableID)` tie-breaker. Keep row-count/time-section aggregates to jump distant dates; do not scan 100k rows for every scrub tick. Benchmark provider query support on OEMs; catalog queries provide predictable semantics once populated.
- Observe MediaStore changes, coalesce events, persist per-volume version/generation tokens. Android documents generation tracking as more robust than mutable timestamps; a version change requires full sync. Deletion detection still requires reconciliation; generation-added/modified alone is not a deletion log. [S14]
- Permission loss changes scope, not truth: invalidate inaccessible view data and cancel outstanding decoding/inference; do not interpret filtered query results as irreversible deletion. Purge derived private data according to chosen policy when source is removed.
- Directory discovery runs off main thread in batched provider queries. Some SAF providers have expensive per-file operations; avoid repeated DocumentFile property calls across a huge tree. Store folder counts/covers incrementally. Do not recurse on every Folders tab visit.

### Image pipeline and memory

Bound concurrency separately for metadata IO, thumbnail decode, full-size decode and inference. Start with 2–4 thumbnail tasks and one AI inference lane, then adapt from measured device performance. Queue order: gesture-critical request, visible cells, viewer neighbors, near-future viewport, idle indexing. Cancel displaced prefetch and obsolete revisions before consuming resources.

Use provider thumbnails where available, then size-targeted decode. Android supports cancellable `ContentResolver.loadThumbnail`; its contract takes a desired Size. Decode thumbnail dimensions near physical display requirement, not camera dimensions. A 256×256 ARGB bitmap is about 256 KiB; 100 of them are about 25 MiB before other overhead. A 4000×3000 ARGB decode is about 45.8 MiB. These arithmetic examples are why “load everything” cannot be a memory strategy. [S15, S16]

- Shared LRU memory cache is byte bounded and adapted to memory class; initial 24–64 MiB decoded-thumb ceiling by device tier, subject to total PSS verification. Do not measure Java heap alone: GPU/native/model allocations count.
- Disk cache has separate budgets for thumbs, previews and generated images. Initial thumb budget 256–512 MiB by tier, configurable and automatically reducible under storage pressure. Never let derived cache grow in proportion to the complete originals indefinitely.
- Key caches by source ID, item revision, dimensions, rotation and edit recipe. Revocations/mutations invalidate affected entries; do not clear the complete cache whenever one photo changes.
- Hardware bitmaps may suit display paths; AI preprocessing/cropping often needs software buffers. Avoid accidental GPU readback and multiple full image copies. Profile chosen runtime/delegate rather than assuming NPU is always best.
- High-speed scrub loads inexpensive thumbs/representative covers; settling fills display-quality thumbs. Avoid every-cell crossfade and live blur during flings. Full-screen viewer opens from current thumb, decodes viewport preview, then region/tile refinement for zoom where format supports it.
- Video cell is a cached poster frame; no independent looping decoder for every visible cell. Play only the focused item, release on background. Warm next/previous bounded previews, never all videos.
- On memory pressure drop prefetch, unload idle models, reduce cache; preserve current image and recoverable edit state. Rotating or navigating back restores the anchor media ID plus offset.

## 4. Scrollcraft: date rail with gentle settlement

Three separate interactions:

1. **Ordinary scroll:** continuous native-feeling drag/fling. Rail fades in on deliberate scroll, date marker follows viewport. No gravity during direct finger drag.
2. **Rail scrub:** immediate mapping from rail position to date-index section. Small month/year label beside thumb; enough hit area for one-handed use; fine mode when dragging sideways away from rail so users can traverse a decade then land on a day. Thumb remains under the finger; content can preview asynchronously. Localized labels, RTL and text scaling must remain usable.
3. **Settlement:** after finger release and only below a velocity threshold, optionally settle to a nearby row/day header within a tiny spatial capture window. Start experiments at max 6–10 dp displacement, 90–150 ms critically damped motion; disable when target is further away. These are experiment values, not established perceptual facts. The user’s chosen stopping place takes precedence.

Keep date data small and precomputed; marker updates should not recompose the whole grid. Scrub requests supersede older requests; one position update per frame, bounded thumbnail request rate. Far jump immediately changes date label and paints cached target covers/neutral placeholders; no deceptive instant-photo promise when cold SD storage is slow.

No haptic on each row. Optional low-amplitude tick on intentional month/year crossing only, rate limited; honor system settings. Accessibility offers explicit jump-to-date and day/month increment actions so the rail is not the only route. Reduced motion disables settlement travel; normal touch remains continuous. Pointer/stylus hover previews show date/count, never an unexplained “hover” dependence on touch-only phones.

## 5. AI, battery and thermal budgets

Treat AI as an optional acceleration of useful actions, never a requirement for browsing. Progress should be understandable: “Search ready for 8,240 of 12,300 photos,” with useful results before completion. Latest/visible photos and user-requested subjects take priority; never hold All hostage to first-run embeddings.

Background bulk indexing: resumable small WorkManager batches, charging/battery-not-low constraints, checkpoint after each batch and stop promptly on cancellation. Persist model version, preprocessing version and asset revision so resumption is deterministic. Android 16 long-running workers can consume job quota even when backed by a foreground service. A permanent foreground AI scanner is not an escape hatch; foreground-service constraints still apply. [S17, S18]

Scheduler proposal:

- Browsing/scrolling: pause bulk inference and disk index compaction; keep only request-critical tasks.
- Idle foreground: low-duty-cycle batches, adapt to thermal status and latency.
- Charging/background eligible: bounded bulk work, still stop/decrease under thermal pressure.
- Battery saver, low battery or serious thermal state: pause optional bulk jobs and explain only when user opens indexing status.
- User-triggered image generation: explicit cost/time estimate when needed, cancellable, save checkpoints if supported, do not occupy renderer resources at the expense of navigation.

Android Thermal API provides status/headroom for sustainable workload adjustment. Polling limits and supported readings require implementation care; do not sample aggressively. [S19] Profile runtime delegate startup, working-set RAM, inference p50/p95 and energy per 1k images per hardware tier. Download AI packs only on demand; release heavy sessions between features. Image generation and face indexing should not run concurrently on low-memory devices.

Vector storage is a feature budget too: 100k × 768 float32 values ≈293 MiB before ANN overhead; int8 values ≈73 MiB. This is only dimensional arithmetic, not a claim about the requested model’s actual dimension. Choose dimensions/quantization based on measured retrieval quality. Re-ranking a shortlist from retained higher-quality vectors is a possible tradeoff. Quantization and LoRA solve different problems; a LoRA does not automatically repair quantization accuracy or memory behavior.

## 6. Editor, move/trash and privacy

Editor uses a non-destructive recipe graph: crop/rotate/straighten/adjust nodes, normalized source coordinates, small preview renders and undo history of parameters. Finger moves update transform/scissor/shader at frame cadence; full export runs after confirmation. Never re-encode original for each crop drag. Ratio presets include Original, Free, Square, 4:3, 3:2, 16:9 and custom; ratio switching reprojects around current focal point, with undo. Swap portrait/landscape is explicit and cheap. Minimum source resolution and output size are visible in expanded export controls, not permanently covering the image.

Use Save copy as the default; replace original is deliberate. Export to pending/new destination, validate success, then publish. Preserve relevant metadata intentionally; explain location stripping in share/export privacy control. Ultra HDR/wide-gamut and animated formats need tested retain/flatten behavior; do not silently turn a special image into a lossy SDR still.

MediaStore supports system write/trash/delete requests; default gallery/media-management capabilities affect whether additional prompts are necessary. Trash retention is system-defined, so do not claim a universal 30 days. SAF provider flags define operations supported; some providers lack trash or rename. [S14, S2]

Moves across providers/volumes are often copy-verify-delete workflows rather than atomic renames. Journal transaction stages; verify destination before removing source; handle card removal, no space, denied delete and name conflict. Failed delete after successful copy yields a clear “Copied; original remains,” not a false “Moved.” Undo only when implementation can actually reverse the completed operation.

Locked space must be an app-private encrypted capability with separate cache/key policy and background exclusions, not a `.nomedia` folder. Hidden folders remain accessible to other permitted apps. Face vectors, OCR and derived crops are sensitive personal artifacts: locally stored by default, deletion cascades, network inference is a distinct explicit action, and logs/crash traces must not contain faces or full photo paths.

## 7. Benchmark matrix and release gates

Measure release builds on physical devices, fixed refresh mode/brightness and comparable thermal state; collect p50/p95/p99, not a flattering average. Frame budget is 16.67 ms at 60 Hz and 8.33 ms at 120 Hz. App work gets only part of that deadline.

| Dimension | Mandatory cases |
|---|---|
| Hardware | 4 GB entry phone, 6–8 GB midrange, recent 12 GB flagship; at least one Snapdragon and one other SoC; SD-capable device |
| OS/provider | Android 13, 14 partial scope, 15, 16; selected OEM variants; MediaStore, local SAF and slow/cloud provider |
| Library | 1k, 10k, 100k and 250k metadata fixtures; realistic 100k on-device files where feasible; 1k+ folders |
| Media | JPEG/PNG/WebP/HEIF/AVIF supported by device, animated images, long videos, huge panoramas, corrupt entries, orientation/EXIF errors, HDR and RAW where supported |
| Cache | Cold install, warm restart, cold disk thumbs, memory cache warm, disk nearly full, thumbnail failure |
| Work | No AI; indexing active; thermal ramp; battery saver; model download/interruption; index/model migration |
| Mutation | Burst imports/deletes, date change, permission revocation/reselection, SD removal/reconnect, move/copy interrupted, process death during edit/export |

| Journey | Initial acceptance target to validate |
|---|---|
| Warm launch to usable grid | p95 <400 ms midrange; entry tier <700 ms |
| Cold launch to useful first viewport, existing catalog | p95 <1.0 s midrange; entry tier <1.5 s; separately record cold first-ever discovery |
| Open known folder | p95 <150 ms warm metadata; thumb completion separately tracked |
| Fling/rail scroll | Warm-path p95 frame overrun ≤0 ms, p99 ≤one refresh interval; target <1% missed frames; disclose cold decode conditions separately |
| Viewer opening | Cached visual continuity within one/two frames; p95 useful preview <200 ms warm; full detail latency separate |
| Date jump | p95 target metadata <100 ms; no main-thread complete-library scan |
| Crop drag | No full-resolution re-decode per input event; same frame-overrun gates as scrolling |
| Memory plateau | Initial non-AI PSS target <180 MiB entry / <250 MiB midrange with no growth over 20 min repeated navigation; revise after measurement |
| Index cancellation | Stop admitting new inference immediately; complete/abort current bounded unit; record actual stop latency |
| Data safety | Zero source loss in fault-injected move/export cases; restored edits survive process death; scope loss never counted as deletion |

Use Macrobenchmark startup/frame/trace metrics, Perfetto/System Trace, memory/native/GPU inspection and repeated 20-minute sessions. Android supplies `frameOverrunMs` on Android 12+, including high-percentile output; positive means missed deadline. PowerMetric is system-wide and hardware restricted, so energy measurements need controls and should not be described as exact per-app battery use. [S20] Add accessibility/screen reader, target sizing, contrast, reduced motion, gesture conflicts and tablet/multi-window checks as release gates alongside speed.

**Performance hypothesis to test:** the app feels exceptional because interaction is never blocked by catalog completeness, full-size image decode or optional AI; work admission and visual transitions are bounded. There is no useful engineering definition of being “faster than the best Linux kernel.” The defensible ambition is winning specified gallery journeys against current competitor builds on the same phones, datasets and energy conditions.

## Sources

- **S1:** Android selected access: https://developer.android.com/about/versions/14/changes/partial-photo-video-access
- **S2:** Android SAF access, restrictions/capabilities/persistence: https://developer.android.com/training/data-storage/shared/documents-files
- **S3:** All-files access restrictions/store notice: https://developer.android.com/training/data-storage/manage-all-files
- **S4:** Fossify folder freeze report: https://github.com/FossifyOrg/Gallery/issues/1092
- **S5:** Signal large picker report (reporter diagnosis, not independently established): https://github.com/signalapp/Signal-Android/issues/14566
- **S6:** Fossify preview blocking: https://github.com/FossifyOrg/Gallery/issues/301
- **S7:** Fossify duplicate references: https://github.com/FossifyOrg/Gallery/issues/440
- **S8:** Reddit thumbnail cache pain: https://www.reddit.com/r/SimpleMobileTools/comments/111c8ub/
- **S9:** Reddit SD indexing pain: https://www.reddit.com/r/googlephotos/comments/1tcn2ny/gphotos_slow_to_index_locally_stored_photos/
- **S10:** Reddit hierarchy/uncropped thumbs: https://www.reddit.com/r/androidapps/comments/1twg04b/photo_gallery_with_fullsize_thumbnails_and/
- **S11:** Compose best practices: https://developer.android.com/develop/ui/compose/performance/bestpractices
- **S12:** Baseline profiles: https://developer.android.com/develop/ui/compose/performance/baseline-profiles
- **S13:** Paging overview: https://developer.android.com/topic/libraries/architecture/paging/v3-overview
- **S14:** Media access, generation, batch modification: https://developer.android.com/training/data-storage/shared/media
- **S15:** ContentResolver thumbnail contract: https://developer.android.com/reference/android/content/ContentResolver#loadThumbnail(android.net.Uri,%20android.util.Size,%20android.os.CancellationSignal)
- **S16:** Size-aware bitmap decode: https://developer.android.com/topic/performance/graphics/load-bitmap
- **S17:** WorkManager long-running/quota: https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running
- **S18:** Background work/FGS constraints: https://developer.android.com/develop/background-work/background-tasks
- **S19:** Thermal API: https://developer.android.com/games/optimize/adpf/thermal
- **S20:** Macrobenchmark metrics and hardware limits: https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics

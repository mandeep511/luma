# GPU vision embedding - implementation and experiment (11 November 2026)

> **Historical (11 November 2026).** This records the first GPU vision experiment. Current state,
> config and failures are owned by
> [`research/embedding-acceleration/`](../research/embedding-acceleration/README.md); the bake-off
> gate here was replaced by retrieval agreement, and the CPU default no longer applies.

Scope: make the EmbeddingGemma **vision encoder** eligible for the LiteRT-LM GPU backend (ML Drift
over OpenCL) when the model container declares it, keep the 11.8 KB vision **adapter** on CPU, bound
every accelerated invoke with a watchdog, and add a debug bake-off that measures CPU vs GPU parity
and latency without Gradle or production UI.

Evidence for the device and the binaries is in
[acceleration-probe-2026-11-11.md](acceleration-probe-2026-11-11.md). Nothing here is a speedup
claim: no GPU latency number exists yet, and this change was not built or run by the author.

---

## 1. Root cause of the CPU-only plan

Three independent facts forced vision to CPU; the first two are code, the third is policy.

1. **The header parser collapsed the two vision sections.** `LiteRtLmHeader.parse` accumulated
   `tf_lite_vision_encoder` and `tf_lite_vision_adapter` into one `vision` constraint and let the
   **last** section win — `models/EmbeddingBackend.kt:450-456` at HEAD before this change:

   ```kotlin
   // EmbeddingBackend.kt (HEAD before this change), in parse()
   "tf_lite_vision_encoder",
   "tf_lite_vision_adapter" -> {
       vision.present = true
       // Last section wins, matching LiteRT-LM's DiscoverSections (the adapter is
       // usually last and carries the CPU constraint).
       vision.constraint = constraint
   }
   ```

   The pinned container's section order is encoder (5,204,824 B, *no* constraint → CPU+GPU,
   `prefer_activation_type=fp16`) then adapter (11,768 B, `backend_constraint=cpu`) — probe §4.1,
   sections 4 and 5. Last-wins therefore produced `vision = {CPU}`.

2. **The resolver trusted that single set.** `EmbeddingBackendResolver.choose`
   (`EmbeddingBackend.kt:260` at HEAD) computed
   `visionGpu = declared.visionSupports(BackendType.GPU)` → `false`, and `pairVision()`
   (`EmbeddingBackend.kt:296-304` at HEAD) returned `ResolvedBackend.Cpu` for every request.
   `EmbeddingGemmaSlot.openEngine()` (`Slots.kt:110-115` at HEAD) then passed
   `visionBackend = Backend.CPU()`, so the encoder never reached ML Drift.

3. **Nothing could select a backend anyway.** `embedding_backend` had a reader
   (`readEmbeddingBackendPreference`, `MlHost.kt:455-463` at HEAD) and **no writer anywhere in the
   source** (probe §9), and its default is `Cpu`.

The XNNPACK weight caches beside the model (`.text_encoder`, `.vision_encoder`,
`.vision_adapter`, probe §4) are the observable consequence: three CPU graphs, no ML Drift cache.

---

## 2. The change

### 2.1 Per-section header parsing — `models/EmbeddingBackend.kt`

`ModelBackends` now keeps the sections apart (`EmbeddingBackend.kt:57-70`; per-section routing at
`:494-501`; resolution at `:521-522`):

```kotlin
internal data class ModelBackends(
    val text: Set<BackendType>,
    val vision: Set<BackendType>,          // effective: encoder if present, else adapter
    val npuBrand: NpuBrand? = null,
    val socName: String? = null,
    val visionEncoder: Set<BackendType>? = null,
    val visionAdapter: Set<BackendType>? = null,
)
```

`parse()` routes `tf_lite_vision_encoder` and `tf_lite_vision_adapter` into separate accumulators and
resolves:

```kotlin
val visionBackends = encoderConstraint?.backends ?: adapterConstraint?.backends ?: emptySet()
```

The encoder decides the vision path; the adapter's `cpu` constraint is a **per-section** constraint
that LiteRT-LM applies itself (that is the same metadata `ModelInfo` exposes and the runtime's
`DiscoverSections` reads). The 11.8 KB adapter stays on CPU; the 5.2 MB encoder is free to use GPU.
If this runtime version instead forces the adapter onto the requested backend, the adapter is 11.8 KB
of cheap ops — the bake-off and the watchdog decide, no correctness is assumed either way.
`visionEncoder`/`visionAdapter` are also logged, so the decision is auditable:

```
embedding backend text=cpu vision=gpu(encoder=cpu/gpu; adapter=cpu) requested=gpu; ...
```

### 2.2 Selection — same file, `EmbeddingBackendResolver`

No new policy was added: `pairVision()` already asked `declared.vision`, which is now the encoder's
set. `Gpu`/`Auto` resolve vision to GPU when the encoder declares GPU **and** `DeviceProfile` passes
(API ≥ 29, GLES ≥ 3.0, 64-bit). `Npu`/`Auto` still require text+vision NPU declarations and a
packaged dispatch library, unchanged.

### 2.3 The missing writer — `service/MlHost.kt`

`embedding_backend` can now be written without Gradle or UI:

```
adb shell am broadcast -a app.luma.debug.SET_EMBEDDING_BACKEND --es backend gpu -p app.luma.gallery.debug
```

The receiver is registered by `MlHost` inside the `:ml` process, only when the app is debuggable
(`ApplicationInfo.FLAG_DEBUGGABLE`), so release builds expose nothing. The write is `commit()`ed,
then the resolver cache is invalidated **without** re-resolving: changing the plan under a live
engine would desynchronise the watchdog's CPU/GPU decision from the engine that is actually open.
The preference applies on the next engine open; restart `:ml` to apply it to the live session:

```
adb shell am force-stop app.luma.gallery.debug
```

**The default stays `Cpu`.** Flipping the default to `Auto`/`Gpu` is a policy decision that must
follow the parity gate in §5 — a wrong vector silently degrades every search result and is
unrecoverable once rows are written. This change makes GPU *selectable and safe*, not *default*.

### 2.4 Watchdog and engine lifecycle — `models/Slots.kt`

`EmbeddingGemmaSlot` keeps its CPU path exactly as it was (inline call, no thread hop) and wraps
only accelerated invokes:

| Case | Behaviour |
|---|---|
| Accelerated invoke returns | normal result |
| Returns after the timeout but within a 2 s grace | engine closed, `noteFallback(...)`, same input retried once on CPU |
| Does not return after timeout + grace | engine **abandoned** (not closed), `noteFallback(...)`, `EmbeddingInvokeTimeout` thrown |
| Later item while abandoned | waits up to 3 s for the abandoned call, then either recovers to CPU or fails fast |
| Abandoned call finally returns | next `compute()` closes the GPU engine and opens CPU, work resumes |
| `stepDown` while abandoned | deferred (`releasePending`); never closes an engine with a native call in flight |
| Never returns | every later item fails fast (no stall); the session needs a process restart |

Timeouts: **20 s** for the first image invoke (it includes vision-graph and shader setup), **10 s**
afterwards (and for text), 2 s grace, 3 s recovery wait, all in the companion of
`EmbeddingGemmaSlot`.

A watchdog timeout is **not** an asset failure. `EmbedImageExecutor` converts
`EmbeddingInvokeTimeout` into `CheckpointRequested`, so the runtime releases the batch and retries
after its backoff instead of burning an attempt on every item (the ledger would otherwise quarantine
a whole batch on the first hang).

There is never more than one EmbeddingGemma engine: the CPU engine is opened only after the
accelerator engine is closed, and a timeout never opens a second engine while the first is still
running a native call. Memory for the GPU backend is the publisher's 427 MB class; the slot keeps
`hotBytes = 700 MB` (worst case) so residency admission stays conservative.

### 2.5 Model identity

`embeddinggemma-2-tv-440m@e301f74d` is **unchanged**, and no vector is written by the bake-off. If
GPU and CPU vectors diverge materially the answer is to report it and leave GPU off, never to mix
the two spaces under one node key.

### 2.6 Code map (current line numbers)

| Concern | Location |
|---|---|
| `EmbeddingInvokeTimeout` | `models/EmbeddingBackend.kt:38` |
| `ModelBackends` per-section fields | `models/EmbeddingBackend.kt:57-70` |
| Encoder/adapter routing | `models/EmbeddingBackend.kt:494-501` |
| Effective vision resolution | `models/EmbeddingBackend.kt:521-522` |
| Reason string (encoder/adapter) | `models/EmbeddingBackend.kt:288-326` |
| `noteFallback` | `models/EmbeddingBackend.kt:226` |
| Slot open/release/close | `models/Slots.kt:111-178` |
| `computeLocked` (CPU inline, GPU watched) | `models/Slots.kt:196-225` |
| Watchdog + grace | `models/Slots.kt:260-302` |
| Abandoned-invoke recovery | `models/Slots.kt:240-258` |
| Bake-off (slot) | `models/Slots.kt:331-493` |
| Watchdog constants | `models/Slots.kt:503-518` |
| Bake-off orchestration | `service/MlHost.kt:403-481` |
| Debug receiver + writer | `service/MlHost.kt:493-552` |
| Backend preference reader | `service/MlHost.kt:620` |
| Timeout → checkpoint | `pipeline/BulkExecutors.kt:128-135, 152-172` |

---

## 3. Debug bake-off

`MlHost.debugBakeOff(ids: LongArray)` (`service/MlHost.kt`) resolves each asset id through the
ledger `RefCache`, encodes it once with `ImageSource.encodedForEmbedding` (outside the timed
region), then calls `EmbeddingGemmaSlot.bakeOff(images, dims)`:

1. close the live engine (the slot lock guarantees no invoke is in flight);
2. open a **CPU** engine (`backend=cpu`, `visionBackend=cpu`), embed every image, close;
3. open a **GPU vision** engine (`backend=cpu`, `visionBackend=gpu`), embed the same bytes, close;
4. truncate to the index width (256) and re-normalize exactly as indexing does, then cosine;
5. restore the previous engine if the residency lifecycle had one open.

One engine at a time, sequential, no index writes, no plan changes. A GPU hang at 30 s per invoke
is reported as a failed measurement and the GPU handle is deliberately left open (closing a native
call in flight is unsafe) — restart `:ml` before measuring again.

### Trigger

The `:ml` process must be alive (bind it, e.g. with the existing debug receiver first). Then:

```powershell
$adb = "C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
$S   = "51031VDAQ0008S"

# keep :ml alive (optional, but the receiver lives in that process)
& $adb -s $S shell am broadcast -a app.luma.debug.INDEX_PLAN -p app.luma.gallery.debug

# 20 frozen asset ids (comma-separated long array)
& $adb -s $S shell am broadcast -a app.luma.debug.EMBED_BAKEOFF -p app.luma.gallery.debug `
    --ela ids 1001,1002,1003,1004,1005,1006,1007,1008,1009,1010,1011,1012,1013,1014,1015,1016,1017,1018,1019,1020

& $adb -s $S logcat -s LumaIndex:I LumaBackend:W
```

Expected output, one line per asset and one summary:

```
I LumaIndex: bakeoff asset=1001 cosine=0.9997 cpuMs=3180 gpuMs=?
I LumaIndex: bakeoff summary n=20 meanCosine=... minCosine=... cpuMsPerPhoto=... gpuMsPerPhoto=... cpuInitMs=... gpuInitMs=...
I LumaIndex: bakeoff parity PASS|FAIL (per-asset >= 0.995, mean >= 0.999, min >= 0.99)
```

`gpuMs` is the number the experiment exists to produce. A `bakeoff error:` line means the run did
not complete (engine open failure or a 30 s invoke timeout) and no parity conclusion may be drawn.

There is no production UI and no AIDL change: the hook is the debuggable-only broadcast receiver in
`MlHost.registerDebugHooks()`.

---

## 4. What to measure (same 20 assets, CPU vs GPU)

Use the corpus and gate from the probe (§8), unchanged:

- **Corpus:** 20 fixed asset ids, frozen in the experiment record, covering JPEG/PNG/HEIC/WebP, a
  screenshot, a rotated asset, one very small and one very large image.
- **Per asset:** `cosine(CPU, GPU)` on the 256-D truncated, re-normalized vector, plus CPU ms and
  GPU ms from the same bake-off line.
- **Accept:** per-asset cosine ≥ 0.995, mean ≥ 0.999, none below 0.99.
- **Latency:** report p50/p95 over the 20 invokes, engine-open time separately (`cpuInitMs`,
  `gpuInitMs`); the first GPU invoke may include shader/graph setup and is not steady state.
- **Stability:** no `bakeoff error:` line; no watchdog timeout; `dumpsys thermalservice` at
  status 0 at start, abort at 2; peak PSS and `dumpsys gpu` memory delta recorded.
- **Kill criteria:** hang, cosine failure, p95 worse than CPU, or LMK → keep `embedding_backend=cpu`
  and record it. The watchdog already restores CPU for the rest of the session.

Only after that may a speedup be stated, as `p95(GPU) / p95(CPU)` on those assets at that thermal
state. This document makes no such claim.

## 5. Known limits

- The encoder's 224 `STABLEHLO_COMPOSITE` ops (probe §4.2) may partition the graph and make GPU
  slower; the bake-off is the only way to know.
- If a GPU invoke never returns, the engine cannot be closed safely and the session cannot recover
  without restarting `:ml`; the slot fails fast rather than stalling, and the preference must be
  reset to `cpu` before the next session if parity fails.
- The watchdog runs accelerated invokes on a dedicated `luma-ml-embed-watch` thread, not the lane
  thread, so that thread's nice value/priority does not apply to the native call. This is
  intentional (a bounded wait must not depend on lane scheduling) and should be noted when reading
  Perfetto traces.
- The bake-off closes the resident engine while it runs. Run it while indexing is idle or paused; a
  concurrent batch is released and retried (`CheckpointRequested`), not failed, but it will make no
  progress until the bake-off ends.

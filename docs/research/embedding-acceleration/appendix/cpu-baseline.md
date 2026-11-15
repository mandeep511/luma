# CPU baseline and CPU-only tuning — 15 November 2026

Scope: the CPU inference path only (decode, prep, `embed.image`, `ocr.latin`, WAL/ledger persist,
lane and batching policy) for the frozen 8–20 asset corpus. The GPU/NPU/delegate path, the Tensor
artifact pins, the accelerator bake-off policy and the `Auto` default are **out of scope** and were
not touched.

Measured on: **no device in this pass.** The only phone available was held by the GPU/NPU bake-off,
so this document contains (a) a code-level audit of the configured CPU path, (b) the two CPU
datasets that already exist from the 14–15 November harness runs and why neither can be adopted as
the baseline, (c) the instrumentation that produces the real table, and (d) four output-identical
CPU changes with tests. Every number that was not measured is written **`UNMEASURED`**. No figure in
this document is estimated, scaled, or copied from another device.

Worktree: `C:/Projects/android-stuff/gallery-app/cpu-perf`, branch `cpu-perf`, base `fc031dd`.

Legend used throughout: **measured** = produced by a run recorded in a report or a test in this
branch; **configured** = read from code, a fact about behaviour, not a performance claim;
**`UNMEASURED`** = no run exists.

---

## 1. Headline

- **The CPU baseline is not established.** Two debug-bake-off runs report ~18–22 s per CPU photo;
  the bulk-index log from the same sessions shows the `embed.image` stream starting an item every
  ~200 ms and never logging a completion. Those two observations are three orders of magnitude
  apart and the log cannot be reconciled internally (see §3.3). One of them is an artifact; until
  the stage trace runs on the device, the per-stage table is `UNMEASURED`.
- **Four CPU defects were found and fixed**, all output-identical and all covered by tests:
  1. Bulk batching was sized against the *interactive* quantum cap, so in the background every
     `embed.image` and `ocr.latin` claim was exactly **one item** — one claim query, one ledger
     transaction, one three-file `fsync`, one lease acquire per photo.
  2. `embed.image` decoded item *n+1* only after item *n*'s invoke finished, leaving the Decode lane
     idle for the whole ~175 ms invoke.
  3. The face paths decoded the disk thumbnail and then threw it away on every face-bearing photo,
     because the thumbnail size was checked *after* decoding it.
  4. There was no per-stage CPU measurement at all, so no CPU claim (including the 16.6 s/photo
     baseline that the 7.4× GPU ratio is computed against) could be checked.
- **CPU remains the default and the only qualified path.** No accelerator file was edited.

---

## 2. What the CPU path actually does (configuration audit, from code)

### 2.1 Threads

| Component | Threads | Nice | Source |
|---|---|---|---|
| Conductor (admission) | 1 (`luma-ml-conductor`) | 0 (`THREAD_PRIORITY_DEFAULT`) | `ProcessPieces.kt` `LaneThreads.conductor` |
| `Lane.CpuBig` | 1 | −2 (`THREAD_PRIORITY_FOREGROUND`) | `LaneThreads` |
| `Lane.CpuLittle` | 1 | +10 (`THREAD_PRIORITY_BACKGROUND`) | `LaneThreads` |
| `Lane.Decode` | 1 | +9 | `LaneThreads` |
| `Lane.Npu`, `Lane.Gpu`, `Lane.Net` | 1 each | +9 / −2 / +10 | `LaneThreads` |
| Job control flow (bulk loops, claims, commits) | `Dispatchers.Default` (shared pool) | 0 | `MlHost` (`control = Dispatchers.Default`) |
| EmbeddingGemma engine (XNNPACK intra-op) | created on `Lane.CpuBig` — inherits −2 | −2 | `EmbeddingGemmaSlot` (`Lane.CpuBig` in `FileSlot`) |
| YuNet face detect (ORT) | 1 | inherits +10 (opened on `Lane.CpuLittle`) | `Slots.kt` |
| ArcFace face embed (ORT) | 2 | inherits +10 | `Slots.kt` |
| PP-OCR det / rec (LiteRT CPU) | LiteRT default | det inherits −2, rec +10 | `Slots.kt`, `LiteRtRunner` |

Consequences that matter for the CPU baseline:

- Exactly **one** quantum per lane is in flight. `embed.image`, `detect.face`, `face.embed` and
  `ocr.latin` all list `Lane.CpuLittle` as their CPU lane (`BulkExecutors.kt`,
  `DetectObjectsExecutor`/`EmbedFacesExecutor`/`BulkOcrExecutor`), so on a CPU-only device those four
  streams serialise behind a single little-core thread while `Lane.CpuBig` is idle between loads.
- The XNNPACK workers that actually compute the 440M vision encoder were created on `CpuBig` (−2),
  so the invoke is *not* running at +10 — only the calling thread is. That is why moving the bulk
  embed lane to `CpuBig` is not obviously a win and is left `UNMEASURED` (§7).

### 2.2 Cost priors, caps and batching

| Fact | Value | Source |
|---|---|---|
| `Priors.IMAGE_CPU` (one vision invoke) | 175 ms | `AndroidTaskExecutor.kt` |
| `Priors.DECODE` | 25 ms | `AndroidTaskExecutor.kt` |
| `Priors.OCR_PRE/DET/POST/REC` | 30 / 90 / 25 / 10 (×8 lines ≈ 225 ms/photo) | `AndroidTaskExecutor.kt` |
| Quantum caps (Still / Background / ScreenOff) | 30 / 250 / 1000 ms | `Governor.quantumCapNanos` |
| Bulk admission cap in a background window | `max(laneCap, 15 s)` | `Governor.admits` (`BULK_QUANTUM_CAP_NANOS`) |
| Compiled batch shapes | `{1, 4, 8, 16}` | `GovernorConfig.compiledBatches` |
| Batch sizing | largest `b` with `predictedNanos(b) ≤ cap` | `Governor.bulkBatch` |
| Foreground bulk duty cycle | `clamp(1 − (headroom − 0.5)/0.35) × (charging ? 1 : 0.5)` | `Governor.dutyCycle` |

**Defect 1 (fixed).** `MlRuntime.bulkLoop` sized its claim with `laneCapNanos(lane, mode)`. In
Background that is 250 ms, and every bulk executor's `predictedNanos(batch)` multiplies a *per-item*
cost by the batch:

```
embed.image : 175 ms × b ≤ 250 ms  -> b = 1
ocr.latin   : 225 ms × b ≤ 250 ms  -> b = 1
detect.obj  :  18 ms × b ≤ 250 ms  -> b = 8
face.embed  :  24 ms × b ≤ 250 ms  -> b = 8
```

A batch is not one quantum. Every node executor issues one bounded quantum **per item** (one
decode, one invoke), and each of those is admitted separately. Sizing the claim by the interactive
cap therefore charged the cheapest possible amortisation — one item — and paid, per photo: one
`ledger.claim` query, one `index.flush()` (three `force()` calls on three mmap segments), one ledger
`complete` transaction, one `scope.acquire`/`close` pair. With `Priors.IMAGE_CPU` at 175 ms this was
guaranteed for the two most expensive streams on every background index.

### 2.3 Decode, prep and persist per photo

- `embed.image`: one Decode-lane quantum (`encodedForEmbedding`) then one invoke quantum, **strictly
  sequentially per item** — the Decode thread is idle during the invoke.
- `detect.face` decodes at 1280, `face.embed` at 1600, `ocr.latin` at 1280, `detect.obj` at the
  model's input size. There is **no shared decode** across nodes yet (`ml-runtime.md` §3.1 asks for
  one); each node re-decodes. That is a bigger change and is not attempted here.
- `ImageSource.decode` used to decode the thumbnail and then check its size. For 1280/1600 requests
  the thumbnail is always too small, so the decode was always wasted.
- Persistence is already correctly ordered: vector rows are mmapped, `flush()` fsyncs once, and the
  ledger commit is the publication point. The only problem was how often that once was.

---

## 3. The measured evidence that exists

### 3.1 Corpus

The frozen corpus in `ml/acceleration/frozen-ids.json` (acceleration-audit worktree) is
**10 assets**, ids hash `a8ea2a78fad49f0459a8920f9788d71f6115fa2ddd80c08ab8988c311627e2e3`, coverage
jpeg 4, png 3, heic 1, webp 1, screenshot 1, rotated 1, small 2, large 2. It satisfies the 8–20
requirement. It is **not** the full library and not a benchmark-build corpus.

### 3.2 CPU numbers from the existing harness reports (debug build, Pixel 9, Tensor G4)

Parsed with `tools/cpu-bench/summarize.py` from the two captures that contain per-asset CPU timings.
Both are `--candidate cpu/…` runs of the *debug* bake-off, integer-ms resolution.

| Run | CPU p50 (ms/photo) | CPU p95 (ms/photo) | CPU init (ms) | n | Source |
|---|---|---|---|---|---|
| `pixel9-cpu-a2` | 18 304 | 26 546 | 4 781 | 10 | `reports/pixel9-cpu-a2/logcat.txt` |
| `pixel9-cpu-b` | 22 474 | 24 432 | 3 367 | 10 | `reports/pixel9-cpu-b/logcat.txt` |
| `pixel9-cpu-a` | `UNMEASURED` | `UNMEASURED` | `UNMEASURED` | 0 | run did not produce a summary |

For context only (not a CPU claim, and not this branch's decision): the same runs report GPU
p50 2 437 / 3 143 ms and p95 2 966 / 4 082 ms, i.e. the ~6–9× ratio currently quoted against CPU.

**These are not adopted as the CPU baseline**, for three reasons:

1. They measure the *bake-off engine path* (fresh engine per phase, two untimed warm-ups, one image
   per `computeEmbedding` call), not the indexing path (warm engine inside the runtime).
2. They are debug-build numbers; the repo rule is that a performance claim comes from the
   `benchmark` build type.
3. They disagree with the bulk log by ~100× (§3.3), so at least one of the two is an artifact.

### 3.3 The same sessions' bulk-index log does not agree

From `reports/pixel9-cpu-a2/logcat.txt` during the bake-off window:

- `LumaIndex: EmbedImage.run items=1` appears **156 times** over **270 s** (p50 gap **202 ms**,
  p95 gap 398 ms) — a single bulk loop starting a new item roughly five times a second.
- `LumaIndex: EmbedImage invoke` appears **0 times** and `LumaIndex: EmbedImage done` **0 times**.
  `EmbedImage lease acquired` appears once.

A single-threaded loop that starts an item every 200 ms and never logs the invoke immediately after
it cannot be doing 22 s of work per item, and a loop blocked on an unadmitted quantum cannot start
156 items. The capture is not internally consistent (its per-tag lines are incomplete), so it
supports **neither** a throughput claim nor a per-stage split. This is exactly the gap the stage
trace in §4.1 closes.

**Conclusion: per-stage CPU baseline = `UNMEASURED`.** p50/p95 for decode, prep, embed, OCR, persist,
total per image, images/min under interactive and background policy, peak PSS, and battery/thermal
delta are all `UNMEASURED` for the current build. §6 is the sequence that produces them.

---

## 4. Wins implemented

All four are output-identical (same bytes into the model, same vectors out, same OCR rows, same
ledger rows) and are covered by host tests that run without a device.

### 4.1 W1 — stage trace so a CPU baseline can exist (measurement, not a speed change)

`core/ml-scheduler/.../StageTiming.kt` (`StageTimer`, `Percentiles`, `CpuStages`) and the wiring in
`MlRuntime.bulkLoop`, `EmbedImageExecutor`, `BulkOcrExecutor`.

- Fixed-size rings per stage, nearest-rank p50/p95 **pinned to the host harness definition**
  (`p50 = sorted[n/2]`, `p95 = sorted[ceil(0.95n)−1]`, same as `bakeoff/logcat.py`), so the app and
  the report cannot disagree about what p95 means.
- Emitted every 30 s per bulk stream as one line per stage:
  `perf bulk node=embed.image items=32 windowMs=30000 perMin=64 batch=16 stage=embed.image.invoke n=32 p50=171 p95=196 max=240 capped=false`
- Stages: `bulk.<node>.claim`, `bulk.<node>.run`, `bulk.<node>.commit`, `embed.image.{decode,invoke,
  append,item}`, `ocr.latin.{decode,engine,persist,item}`.
- Cost when off: one volatile read per sample. Off in release; **on by default in a debug build**
  (`MlHost.registerDebugHooks`), toggled by `app.luma.debug.CPU_STAGES` with `boolean enabled`.
- A capped ring says `capped=true` instead of reporting a percentile over a truncated window.

Evidence: `StageTimingTest` (percentiles match the harness; per-stage distributions; capped ring is
declared; drain clears the window) and `tools/cpu-bench/summarize.py --selftest`, which parses a
synthetic capture and asserts the same percentile definition and the `UNMEASURED` fallback.

### 4.2 W2 — background batches amortise claim/commit/fsync/lease

`Governor.bulkBatchCapNanos` + `GovernorConfig.backgroundBatchNanos` (15 s) + the one-line use in
`MlRuntime.bulkLoop`. Foreground behaviour is **unchanged** (Gesture/Animating → the Still cap,
Still → the lane/duty cap); only Background/ScreenOff use the window, where there is no frame to
protect and per-item admission still bounds every quantum.

| Stream | Claimed batch before | After |
|---|---|---|
| `embed.image` | 1 | 16 |
| `ocr.latin` | 1 | 16 |
| `detect.obj` | 8 | 16 |
| `face.embed` | 8 | 16 |
| `detect.face` | 16 | 16 |

Per 16 photos this removes 15 claim queries, 15 ledger transactions, 15 × 3 `fsync`s and 15 lease
acquire/release pairs, and it does not change one byte of any vector or OCR row. The per-photo invoke
count is identical (LiteRT-LM takes one image per call).

Evidence: `StageTimingTest.backgroundClaimsAFullBatchAndForegroundDoesNot` (with the real 175 ms
prior: Still → 1, Background → 16, and each item still admitted separately),
`BulkBatchingTest.backgroundBulkClaimsABatchInsteadOfOneItemAtATime` and
`aFullBatchStillCommitsEveryItem` (64 items → four claims of 16, all 64 processed).
**Device effect: `UNMEASURED`** — the saving is per-transaction, and the per-transaction cost on a
Pixel 9 is not measured.

### 4.3 W3 — the decode now overlaps the previous item's invoke

`core/ml-scheduler/.../BulkPipeline.kt` (`prefetchEach`) used by `EmbedImageExecutor`.

Before, per item: `decode` quantum → `invoke` quantum, sequentially, so the Decode lane was idle for
the whole invoke. Now item *n+1*'s Decode-lane quantum is issued while item *n*'s invoke runs. Every
step is still one bounded quantum with the same inputs; only the waiting order changes, so the bytes
and the vectors are identical. A decode failure is delivered to that item as a failed `Result` (so
one unreadable photo still fails alone), cancellation still propagates (leases released), and the
result order is still the claim order.

Expected shape (arithmetic, not a measurement): with decode `D` and invoke `I`, serial per batch is
`Σ(D+I)` and overlapped is `D₀ + ΣI`; at the configured priors (D 25 ms, I 175 ms) that hides ~12.5 %
of the per-photo wall time at most, and less if decode is cheaper than its prior. **Device effect:
`UNMEASURED`.**

Evidence: `PrefetchEachTest` — decode of the next item starts inside the current item's duration,
exactly one decode per item in order, a decode failure fails only that item, an empty batch does
nothing, the last item starts no extra decode.

### 4.4 W4 — no more guaranteed wasted thumbnail decode on the face paths

`ImagePrep.kt`: `ThumbnailFit.decide(thumbLongSide, neededSide)` + a header-only size read
(`BitmapFactory.Options.inJustDecodeBounds`).

Before: `decode(ref, 1600)` decoded the 512-px thumbnail, compared sizes, recycled it, then decoded
the original. For 1280 (face detect) and 1600 (face embed) that is always wasted; `ocr.latin` at
1280 too whenever the cache holds 512. After: sizes come from the header, so a known-too-small
thumbnail is skipped and an unknown one keeps the old decode-and-check behaviour (never "skip" on a
missing header, because that would change which pixels the models see).

Evidence: `ThumbnailFitTest` (four cases, including the unknown-size and unknown-asset-dimension
cases that preserve today's result). **Device effect: `UNMEASURED`.**

### 4.5 Deliberately not done

- **Moving the bulk embed lane to `CpuBig`.** Plausible, but the XNNPACK workers already inherit the
  `CpuBig` nice value, so the expected win is small and the risk to C0 latency is not measured. Left
  for a measured follow-up.
- **Shared decode across `detect.face` / `face.embed` / `embed.image` / `ocr.latin`.** It is the
  right long-term shape (`ml-runtime.md` §3.1) and the largest remaining CPU cost, but it changes
  buffer ownership across nodes and needs a memory measurement first.
- **Thread-pool sizing for ORT/LiteRT** (`YuNet` 1 thread, `ArcFace` 2, LiteRT default). Changing
  thread counts changes nothing about the output but changes thermal behaviour, and the duty cycle a
  background index sees on a phone is exactly what we have not measured.
- **Any GPU/NPU/delegate file, the `Auto` default, artifact pins, or the bake-off policy.**

---

## 5. Recommended CPU configuration

| Setting | Recommended | Why |
|---|---|---|
| Backend | **CPU** (unchanged default) | The only qualified path; no parity record exists for anything else. |
| Background/ScreenOff claim cap | **15 s** (`GovernorConfig.backgroundBatchNanos`) | Amortises claim/commit/fsync/lease; per-item admission still bounds each quantum. |
| Foreground claim cap | unchanged (Still lane/duty cap) | Gesture must stop bulk at the next item; Still is duty-cycle budgeted. |
| Compiled batch shapes | unchanged `{1,4,8,16}` | 16 is the largest static shape the executor loop needs; larger batches only lengthen the commit window. |
| `embed.image` decode | **prefetch one item ahead** | Hides the decode under the invoke. |
| Thumbnail selection | **header size first** | Removes a guaranteed wasted decode on the face/OCR paths. |
| Stage trace | **on in debug builds** | A CPU baseline that cannot be re-measured is not a baseline. |
| Bulk lane choice (`CpuLittle` vs `CpuBig`) | **unchanged** | `UNMEASURED`; needs the trace plus a thermal reading before changing. |

---

## 6. The device sequence (run after the GPU/NPU bake-off releases the phone)

Nothing here installs, roots, or writes the vector index. It needs the debug build from this branch
and the model pack already downloaded. One Gradle invocation at a time; the build is step 0.

```powershell
# 0. Build + install the debug build with the stage trace (host).
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = 'C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk'
$env:GRADLE_USER_HOME = 'C:\Projects\android-stuff\gallery-app\.gradle-local'
$env:PATH = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:PATH"
.\gradlew.bat :app:assembleDebug --no-daemon --max-workers=2 --console=plain
$adb = 'C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe'
& $adb -s <serial> install -r app\build\outputs\apk\debug\app-debug.apk

# 1. Identity for the report (no numbers here, just the labels they are scoped to).
& $adb -s <serial> shell getprop ro.product.model
& $adb -s <serial> shell getprop ro.soc.model
& $adb -s <serial> shell getprop ro.build.fingerprint
& $adb -s <serial> shell dumpsys package app.luma.gallery.debug | Select-String versionName

# 2. Cool and pin the state: thermal 0, charging, screen on.
& $adb -s <serial> shell dumpsys thermalservice | Select-String 'Thermal Status'
& $adb -s <serial> shell dumpsys battery | Select-String 'status|level|AC powered'

# 3. Force CPU (the default; this makes it explicit) and restart :ml so the engine reopens.
& $adb -s <serial> shell am broadcast -a app.luma.debug.SET_EMBEDDING_BACKEND --es backend cpu
& $adb -s <serial> shell am force-stop app.luma.gallery.debug

# 4. Confirm the trace is on in this build (it is on by default when debuggable).
& $adb -s <serial> shell am broadcast -a app.luma.debug.CPU_STAGES --ez enabled true

# 5. Start the capture, then run the index over the frozen corpus, FOREGROUND first.
& $adb -s <serial> logcat -c
& $adb -s <serial> logcat -v time > cpu-foreground.log
# In the app: open the gallery so :ml binds, then run the foreground index ("Finish now")
# over the 10 frozen ids. Let it reach a Still window so bulk runs, at least 3 minutes.
# Stop the capture (Ctrl-C in the capture shell) when the progress line stops moving.

# 6. Background policy: leave the app (WorkManager window), keep the screen on, run 10 minutes.
& $adb -s <serial> logcat -c
& $adb -s <serial> logcat -v time > cpu-background.log

# 7. Sample the resources while step 6 runs (separate shell, every 10 s).
while ($true) {
  (Get-Date -Format o)
  & $adb -s <serial> shell dumpsys meminfo app.luma.gallery.debug:ml | Select-String 'TOTAL PSS'
  & $adb -s <serial> shell dumpsys thermalservice | Select-String 'Thermal Status'
  & $adb -s <serial> shell dumpsys battery | Select-String 'level'
  Start-Sleep -Seconds 10
}

# 8. Fold the captures into the table (host, this worktree).
python tools\cpu-bench\summarize.py cpu-foreground.log --out docs/research/cpu-run-foreground.md
python tools\cpu-bench\summarize.py cpu-background.log --out docs/research/cpu-run-background.md

# 9. Cross-check the engine path against the index path with the existing harness (read-only).
cd ml\acceleration   # in the acceleration-audit worktree; do not modify it
python -m bakeoff.cli run --serial <serial> --ids-file frozen-ids.json --candidate cpu --out reports\<date>-cpu
```

What each step is allowed to conclude:

| Step | Produces | Gate |
|---|---|---|
| 5, 8 | per-stage p50/p95, images/min in Still/foreground | valid only if `perf bulk` lines exist and `capped=false` |
| 6, 7, 8 | images/min in Background, peak PSS, thermal status, battery delta | thermal must stay ≤ 1 for the whole window |
| 9 | CPU open/invoke per photo from the engine path | **not** the index baseline; used only to explain the §3.3 disagreement |

If `perf bulk` lines are absent, the trace is off or no bulk window ran — say `UNMEASURED`, do not
substitute the bake-off number.

---

## 7. What remains unmeasured

- Every per-stage p50/p95 (decode, prep, embed, OCR, persist) and total per image on the current
  build. **`UNMEASURED`**
- Images/min under interactive (Still) and background policy. **`UNMEASURED`**
- Peak PSS, `MemAvailable`, thermal status/headroom and battery delta for a CPU index. **`UNMEASURED`**
- The real cost of one ledger claim / one `index.flush()` / one commit on the device, which is what
  W2 saves per photo. **`UNMEASURED`**
- How much of a photo's wall time decode actually is (W3's ceiling). **`UNMEASURED`**
- Whether `Lane.CpuLittle` (single thread) is the right CPU lane for the 440M vision encoder, and
  whether bulk work should ever use `CpuBig`. **`UNMEASURED`**
- The 100× disagreement between the bake-off CPU number and the bulk log. **Open**, and the first
  thing the trace settles.
- Benchmark-build numbers (this document is debug-build and code-level only). **`UNMEASURED`**
- Sustained 30-minute behaviour, LMK, and the full 23k index. **`UNMEASURED`**

---

## 8. Verification performed in this worktree

- `:core:ml-scheduler:test` — **61 tests, 5 failures**, all five **pre-existing at base `fc031dd`**
  (verified by stashing this branch's changes and rerunning: `47 tests, 5 failed`, the same five
  `ConductorSimulationTest` cases — `searchLikelyHintWarmsTheTextEncoder`,
  `interactiveStartsWithinOneBulkQuantum`, `identicalTasksCoalesceAndInheritTheUrgentClass`,
  `newerJobWithSameKeySupersedesOlder`, `faceConsentWithdrawalStopsOnlyFaceStreams`). The 14 tests
  added here pass.
- `:core:ml:testDebugUnitTest` — **25 classes, 0 failures**, including the new
  `ThumbnailFitTest` (4) and all existing model/pipeline/ledger tests.
- `python tools/cpu-bench/summarize.py --selftest` — passes; parser and percentile definition match
  the host harness. Parsing the two existing captures reproduces the table in §3.2.
- **Not run:** `assembleDebug`/`installDebug` (phone busy with the GPU bake-off), lint, the
  benchmark build, and every device measurement in §7.

## 9. Files touched

```
core/ml-scheduler/src/main/kotlin/app/luma/core/ml/scheduler/StageTiming.kt   (new)
core/ml-scheduler/src/main/kotlin/app/luma/core/ml/scheduler/BulkPipeline.kt   (new)
core/ml-scheduler/src/main/kotlin/app/luma/core/ml/scheduler/Governor.kt      (batch cap)
core/ml-scheduler/src/main/kotlin/app/luma/core/ml/scheduler/MlRuntime.kt     (cap use + stage trace)
core/ml-scheduler/src/main/kotlin/app/luma/core/ml/scheduler/fake/FakeModels.kt (test observability)
core/ml/src/main/kotlin/app/luma/core/ml/pipeline/BulkExecutors.kt            (prefetch + trace)
core/ml/src/main/kotlin/app/luma/core/ml/pipeline/BulkOcrExecutor.kt          (trace)
core/ml/src/main/kotlin/app/luma/core/ml/pipeline/ImagePrep.kt                (thumbnail header check)
core/ml/src/main/kotlin/app/luma/core/ml/service/MlHost.kt                    (debug trace default + toggle)
core/ml-scheduler/src/test/.../StageTimingTest.kt, PrefetchEachTest.kt, BulkBatchingTest.kt (new)
core/ml/src/test/.../ThumbnailFitTest.kt                                      (new)
tools/cpu-bench/summarize.py                                                  (new)
```

No file under the accelerator, delegate, NPU, Tensor-artifact or bake-off surfaces was modified, and
CPU remains the default backend.

---

## 10. Integration into the main checkout and the installed build (15 November 2026)

Merged into the `app` worktree (`main`, base `fc031dd`) **over uncommitted acceleration/face work**.
Three of this branch's files were merged hunk-by-hunk; nothing of the other work was reverted.

| File | Resolution |
|---|---|
| `MlRuntime.kt` | Claim-cap and stage-window hunks applied to their re-indented bulk loop; their changes kept. |
| `BulkExecutors.kt` | **Their `mapWithEmbeddingPrefetch` already implements the same decode/invoke overlap**, so it stays the only implementation; only the stage timings around prepare/invoke/append were added. `BulkPipeline.kt`/`prefetchEach` was **not** brought over: one implementation, not two. |
| `ImagePrep.kt` | Non-overlapping (their hunks are in `FloatPool`/`Tensors`); `ThumbnailFit` plus the header-size read added. |
| `MlHost.kt` | Trace default and `app.luma.debug.CPU_STAGES` added inside their much larger debug-hook block; all their actions keep working. |
| `Governor.kt`, `FakeModels.kt`, `BulkOcrExecutor.kt`, `StageTiming.kt`, tests, this doc, `tools/cpu-bench/` | Applied as-is (no overlap). |

Installed build: package `app.luma.gallery.debug`, versionName `0.1.0`,
`lastUpdateTime = 2026-11-15 03:06:50`, `primaryCpuAbi = arm64-v8a`, APK SHA-256
`e784c1e020c562ce078931949717be05d182bafe8df2d435a8747966e62f7459` (112 145 752 B, `arm64-v8a`
only: x86, x86_64 and armeabi-v7a stripped, zipaligned, debug re-signed), installed with
`adb install -r` so app data was preserved.

### Sanity run (short, not the baseline)

- App launches and stays up (UI pid 24221, `:ml` pid 24261); no `FATAL`/`AndroidRuntime` line.
- `LumaIndex: cpu stages enabled=true` — the trace is live in the installed build.
- `LumaIndex: EmbeddingGemma.open text=Cpu vision=Cpu (requested=cpu)` — backend unchanged.
- The trace already produced the **first measured per-claim cost** (one sample per node, integer ms):
  `bulk.ocr.latin.claim p50=945`, `bulk.embed.image.claim p50=892`,
  `bulk.face.embed.claim p50=692`, `bulk.detect.face.claim p50=593`, `bulk.detect.obj.claim p50=434`.
  That is exactly the per-batch work the batching change amortises: at 892 ms per claim, one item per
  claim paid ~0.9 s per photo before any inference.
- `batch=16` was **not observed on the device**: the owner's library has no pending rows, so no bulk
  window opened and no claim ran with work. The claim sizing is covered by `BulkBatchingTest` and is
  the first thing the measurement window will show.
- Not measured in this pass: per-stage p50/p95 under load, images/min, PSS, thermal, battery.

Committed from this branch on `main`: `StageTiming.kt`, `Governor.kt`, `FakeModels.kt`,
`BulkOcrExecutor.kt`, `StageTimingTest.kt`, this document, `tools/cpu-bench/summarize.py`. Left
uncommitted inside the four files that carry the acceleration/face work: `MlRuntime.kt`,
`BulkExecutors.kt`, `ImagePrep.kt`, `MlHost.kt`, plus `BulkBatchingTest.kt` and
`ThumbnailFitTest.kt`.

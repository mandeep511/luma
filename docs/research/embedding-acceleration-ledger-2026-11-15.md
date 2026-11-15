# Embedding acceleration ledger — CPU / GPU / NPU

**Status:** living ledger. Everything here is either measured on a physical device, explicitly
marked UNMEASURED, or explicitly RETRACTED. Do not upgrade a claim without a new measurement.

**Supersedes:** the acceleration conclusions in
[`../development/android-acceleration-research-2026-11-11.md`](../development/android-acceleration-research-2026-11-11.md)
(root-cause research, still authoritative for *why* the levers exist) and
[`acceleration-status-2026-11-14.md`](acceleration-status-2026-11-14.md) (superseded numbers).
Feature contracts stay in [`../features/search.md`](../features/search.md) and
[`../features/ml.md`](../features/ml.md).

---

## 1. The system under test

One model file (`EmbeddingGemma 2`, 387,710,976 B = 0.361 GiB) exposing **two encoders**:

| Encoder | Used by | Cost shape |
|---|---|---|
| vision | indexing each photo | long, batched, background |
| text | one search query | short, interactive, latency-critical |

They share one embedding space: an image vector and a text vector are comparable only if they came
from the **same** encoder configuration. That single sentence causes most of the confusion in this
document, so it is stated first.

Two distinct questions live here and were repeatedly conflated:

1. **Is the accelerator faster?** (throughput)
2. **Does moving encoders change the space we search in?** (quality)

The first is measured in milliseconds. The second is measured in **ranking**, not in cosine.

**Device:** Pixel 9 `tokay`, Tensor G4, API 37 (`CP2A.260805.005`). One device, debug builds,
USB charging unless stated.

---

## 2. Measurement method — read this before any number

Numbers in this ledger came from four different instruments and they **did not agree**. That
disagreement is itself a finding.

| Instrument | What it sees | Failure mode |
|---|---|---|
| In-app 100 ms `smaps_rollup` sampler | steady-state PSS | **Misses open-time transients.** The read serialises on `mmap_lock` while the delegate remaps weights |
| External `dumpsys meminfo` every 2 s | PSS/VmHWM incl. transients | Cannot label which stage produced the spike |
| Bake-off harness logcat timings | per-asset ms | Integer ms, debug build, includes init |
| Retrieval harness (host, Python) | ranking agreement | Needs vector dumps from the device |

**Rule:** a peak is only trustworthy when it has both a number and a stage label. Several early
figures in this ledger failed that rule and were retracted (§11).

---

## 3. CPU baseline

Bake-off harness, debug, n=10, frozen corpus (`frozen-ids.json`).

| Run | p50 | p95 | init |
|---|---:|---:|---:|
| `cpu-a2` | 18,304 ms | 26,546 ms | 4,781 ms |
| `cpu-b` | 22,474 ms | 24,432 ms | 3,367 ms |

**Caveat — this is not a clean baseline.** The same sessions' bulk log shows 156
`EmbedImage.run items=1` over 270 s with **zero** invoke/completion lines. A loop doing ~22 s per
item cannot emit 5 starts/s, and a loop blocked on admission cannot start 156 items. The capture is
internally inconsistent, so **per-stage CPU time is UNMEASURED** and the numbers above are usable
only as a rough order of magnitude.

Extrapolation at ~17 s/image: 23,499 assets ≈ **111 h**. That is the real reason CPU indexing never
finishes.

---

## 4. GPU vision encoder — it really runs

Evidence is from logcat, not inferred from timing:

- `vision=gpu` in the bake-off plan
- `Statically linked GPU accelerator registered`
- `Created OpenCL device from provided device id and platform id`
- per-asset `gpuMs` values from the GPU phase

The separate `libLiteRt*Accelerator.so` dlopen attempts fail, but LiteRT-LM's statically linked
ML Drift / OpenCL path loads and executes. **This is a real GPU run, not a silent CPU fallback.**

### Throughput (fp16, vision only, 10 assets)

| Run | GPU init | CPU p95 | GPU p95 | ratio |
|---|---:|---:|---:|---:|
| A | 41,307 ms | 26,546 ms | 2,966 ms | 8.95× |
| B | 11,707 ms | 24,432 ms | 4,082 ms | 5.99× |

GPU p95 moved 37 % between runs and init moved 3.5×. These are **smoke numbers, not a benchmark**.

### Cosine parity vs CPU (RETIRED as a gate — see §6)

| Scope | dtype | Mean | Min |
|---|---|---:|---:|
| stored 256-D | fp16 | 0.99695 | 0.9940 |
| full 768-D | fp16 | 0.99636 | 0.9926 |
| stored 256-D | fp32 | 0.99765 | 0.9955 |
| full 768-D | fp32 | 0.99725 | 0.9943 |

Repeatable failures: asset `1169` (PNG screenshot), asset `3480` (640×640 JPEG). fp32 improved
parity but never reached the mean ≥ 0.999 / per-asset ≥ 0.995 gate.

### Repeatability

GPU-vs-GPU on identical input: **1.0000 on every asset, twice.** The CPU↔GPU gap is a deterministic
numeric difference, not nondeterminism. This mattered: nondeterminism would have made the whole
idea unworkable.

---

## 5. GPU text encoder — the half nobody had tested

Every earlier GPU number was vision-only. Production logged
`EmbeddingGemma.open text=Cpu vision=Cpu`, and the bake-off forced `vision=gpu` alone. The **query
encoder had never run on GPU**. It does compile and run:

| Metric | CPU | GPU |
|---|---:|---:|
| init cold | 1,705 ms | **24,411 ms** |
| init warm | — | **4,804 ms** |
| query p50 | 299 ms | **188 ms** |
| query p95 | 360 ms | **201 ms** |

24/24 query vectors finite, unit-norm (0.99999947–1.00000038), unique. Text GPU-vs-GPU repeatability
**1.0000**. No `Failed to compile model`.

**Conclusion:** GPU queries are ~37 % faster than CPU. The obstacle is never query speed; it is
init (24 s cold) and memory.

---

## 6. The gate that replaced cosine: retrieval agreement

Cosine similarity asks "are the vectors numerically close?". That is the wrong question once the
corpus is rebuilt: a space that disagrees with the CPU by 0.3 % but ranks identically is fine, and a
space that agrees to 0.999 but reorders results is not.

**Retrieval agreement** compares rankings for a fixed query set across two spaces.

Criteria (written down before measuring, not adjusted afterward):

| Gate | Threshold |
|---|---|
| mean top-10 overlap | ≥ 0.90 |
| min per-query top-10 overlap | ≥ 0.80 |
| CPU top-10 retained in GPU top-50 | 1.00, every query |
| mean Spearman | ≥ 0.80 |
| any CPU top-10 hit outside GPU top-50 | **FAIL** |

Harness: `ml/acceleration/bakeoff/retrieval.py`, 24 queries (`queries.json`) including `aadhaar` and
`black tshirt`.

| Scope | Mean top-10 | Min top-10 | Top-50 | CPU top-10 in GPU top-50 | Spearman | Verdict |
|---|---:|---:|---:|---:|---:|---|
| full 768-D | 1.000 | 1.000 | 1.000 | 1.000 | 0.968 | **PASS** |
| stored 256-D | 1.000 | 1.000 | 1.000 | 1.000 | 0.973 | **PASS** |

Every query returns an identical top-10, including `aadhaar` and `black tshirt`. Lowest per-query
Spearman 0.842 (`menu`).

**Mixed GPU-image / CPU-text** also scored 1.000 top-10 overlap — and this is explicitly **not
permission**. Ten visually varied assets are not a corpus, and the configuration stays structurally
forbidden by the space guard.

**Limit:** 10 assets, 24 queries. A larger sample remains UNMEASURED.

### Correction (added 15 November, host-side)

**Those 1.000 figures were partly a tautology.** Top-10 of a 10-asset corpus is *every* asset, so
"mean top-10 overlap 1.000" could not have been anything else — including the mixed-space diagnostic
that also reported 1.000. Only Spearman carried information.

Re-measured with **recall@5** and a per-dimension forensic comparison
(`acceleration-audit/ml/acceleration/bakeoff/embedding_diff.py`):

| Comparison | Full cosine mean / min | NN identical | recall@5 mean / min |
|---|---|---|---|
| GPU vs GPU (repeat) | 1.000000 / 1.000000 | 10/10 | 1.000 / 1.000 |
| CPU vs GPU fp32 | 0.997380 / 0.994517 | 9/10 | 0.975 / 0.800 |
| CPU vs GPU fp16 | 0.996456 / 0.992809 | 9/10 | **0.950 / 0.800** |
| Production role split vs both-encoder | — | 10/10 | **0.933 / 0.600** |

Established: **zero sign flips, zero dimensions above 0.01 mean delta, L2 norm exactly 1.000000 on
both sides** — it is numeric drift on the same map, not a rotated basis. GPU is perfectly
deterministic. Every retrieval loss is a boundary move to **rank 6 or 7**, never a collapse.

Consequence: **do not mix spaces, and do not adopt the role split on agreement alone.** Agreement
validates a *migration* (the reference space was proven in use). It cannot choose between new shapes;
that needs labelled relevance over a corpus bigger than k.

---

## 7. Memory — the actual blocker, and the actual cause

### Attribution (external `dumpsys`, fp16 unless stated)

| Run shape | Peak PSS | VmHWM | Native |
|---|---:|---:|---:|
| vision-only, 10 images | **0.88 GiB** | 0.89 GiB | 407 MB |
| text-only, 24 queries | **2.14 GiB** cold / 2.07 warm | 2.23 GiB | 349 / 277 MB |
| both encoders, 10 images | **2.77 GiB** | — | 441 MB |
| both encoders, FP32 | **4.10 GiB** | 3.97 GiB | 338–361 MB |

Steady state is only **1.1–1.7×** the model file. These are **open-time transients**, not resident
copies.

### Arithmetic that reframes the problem

Model file = 0.361 GiB.

| Run | Peak / file |
|---|---:|
| vision-only | 2.4× |
| text-only | 5.9× |
| both, FP32 | 11.4× |

Four gigabytes would need ~11 model-sized allocations. The static audit found **no path** that
holds more than one production engine (the only exception was the debug `SPACE_DUMP` probe, now
fixed). So the 4 GiB is not duplication — it is scratch/prepack during open.

### Cause

**The text encoder is the expensive one** (5.9× the file for a few tokens), and the app never set
the two fields that bound it. Both were listed as `not set` in our own earlier research:

| Field | Was | Now | Effect |
|---|---|---|---|
| `maxInputLength` | unset (engine default) | **128** | Scratch sized for a query, not a long context |
| `visionTokensPerImage` | unset (140) | **70** | Halves vision compute and memory |
| `activationDataType` | FP32 forced experimentally | **null** (model default) | −~1.5 GiB at open |
| prep marker | — | `prep-v2-txt128-img70` | Part of the compiled-cache key |

**Confirmation is still pending:** a `maxInputLength` sweep (32/64/128/256) with peak PSS + query
latency + retrieval behind each point. The hypothesis is strong (activation memory scales with
sequence length; a 20-token query was paying for a context it never fills), but it is a
**hypothesis until the sweep runs**. The values 128 and 70 are reasoned choices, not measured ones.

### Engine lifecycle

- `Slots.open()` closes before reopening; only one handle by construction.
- `qualify()` (GPU → CPU → GPU comparison) was the one production path that re-initialises three
  times. It could leave `engine == null` with `needsPortableRecovery` unset if the CPU reopen threw,
  permanently bricking the lease. **Fixed.**
- The debug `SPACE_DUMP` probe opened its own engine without closing or restoring the slot's — the
  only confirmed two-engine path. **Fixed.**
- `bakeOffHung` deliberately leaks one handle and blocks further opens until `:ml` restarts. Intentional.

---

## 8. OCR

PP-OCRv6, both graphs, `CompiledModel(Accelerator.GPU)` + FP32 GPU options:

```
ocr.det GPU open failed; CPU fallback   — LiteRtException: Failed to compile model
ocr.rec GPU open failed; CPU fallback   — LiteRtException: Failed to compile model
```

**No GPU OCR exists on this stack.** There is no latency and no parity result. OCR stays CPU until a
delegate-compatible artifact or a newer runtime exists. This is a settled negative, not a to-do.

---

## 9. NPU

**UNMEASURED.** Tensor G4 is not supported by the Tensor SDK for this model, and no exact-SoC
artifact exists for it. Nothing was attempted. A Pixel 10/11 (G5/G6) run is the only way to get a
number. Treat "NPU" as a hypothesis about future hardware, not a capability of this device.

---

## 10. The space model

A vector is only meaningful with its producer. `VectorSpace` (`core/ml/.../space/VectorSpace.kt`)
records producer, backend, model, prep marker, dims, and the index header is written atomically
before the first append. A mismatched append is rejected; mixed-space search throws
`MixedSpaceException`.

**Role split.** Indexing and querying never need both encoders:

| State | Engine | Measured peak |
|---|---|---:|
| `Idle` | closed | — |
| `Index` | `vision=Gpu`, text never invoked | 0.88 GiB |
| `Query` | `text=Gpu`, vision never invoked | 2.14 GiB (pre-fix) |

Measured consequence: role-split indexing shifts image vectors by up to **0.9865** cosine versus an
engine that also has the text graph loaded — *larger than the CPU↔GPU gap* — while query vectors are
bit-identical. Retrieval agreement against the both-encoder reference is **0.933 recall@5, min 0.600**
(`menu` loses two of five), so "identical retrieval" is not accurate. Therefore the **index role must
be fixed and tagged**, or a corpus indexed in two shapes is subtly two spaces. Adopting the role split
also needs labelled relevance, not an agreement score (§6 correction).

**Status:** the plans (`EmbeddingRole.Index` / `EmbeddingRole.Query` pinning the sibling to CPU)
exist; the **runtime switch that actually opens separate engines is NOT wired**. Production still
opens one combined engine.

---

## 11. Retractions and corrections

Recorded because each one changed a decision.

1. **"GPU peak is 1.03 GB."** RETRACTED as a peak. It was an in-app sampler reading that missed
   open-time transients. Same run, external `dumpsys`: 4.10 GiB at FP32, 2.77 GiB at fp16.
2. **"552 MB native heap is duplicated CPU+GPU weights."** RETRACTED. Native heap is only
   ~340–440 MB. The memory is scratch/prepack, not copies.
3. **"Cosine parity ≥ 0.999 is the gate."** RETRACTED. It blocked a configuration whose ranking is
   identical. Retrieval agreement replaced it (§6).
4. **"The five `ConductorSimulationTest` failures are pre-existing timing flakes."** WRONG. Four of
   them were the same real defect: `Governor.admitsLoad()` admitted loads only inside a bulk window
   or while the app was hidden, so a foreground search could never load the text encoder (§12).
5. **"Raise the memory budget to 1.2 GB."** WITHDRAWN. Fitting a budget to an unexplained spike is
   how an overnight job dies at hour 9 with no diagnosis.

---

## 12. The search defect that outranked all of this

Measured on device, four queries, identical outcome:

```
semantic q="black tshirt" hits=0 unavailable=RuntimeBusy ms=2503
```

Not one query was ever embedded. Mechanism:

```kotlin
// Governor
return bulkWindowOpenNow() || !visible
```

A foreground Search screen opens no bulk window, so the hinted `Semantic` load was never admitted;
`embedText` blocked on a load that could not happen; the 2.5 s deadline cancelled it; `RuntimeBusy`
was reported forever. Semantic search had **never worked in the foreground**.

Fixed on `query-warm` (`2cf00ea`): loads admitted by class (C0/C1/hinted) outside a bulk window,
`SearchEngine.prepareText()` before the deadline, load never cancelled by the deadline, a real
`Preparing` state, 30 s warm lease renewed on focus, 64-entry query LRU.

**Consequence for acceleration work:** no accelerator benchmark on this device is meaningful until
this fix is installed, because the interactive path it feeds did not exist.

### Device result, build `be75450b` (`query-warm` + config port), 2026-11-15 17:03

The **honest state landed**: a cold query reports `Preparing` with an indeterminate ring instead of
`RuntimeBusy`, and lexical results still appear beside it.

```
semantic q="black tshirt" hits=0 unavailable=Preparing ms=1803
exact    q="aadhaar"      fts="aadhaar"* sources=1 hits=2 ms=153
```

But **the encoder never opened**. No `EmbeddingGemma.open`, no `warmUp begin/done`, no engine-open
line at all. So the warm never reached `Hot`, and there are still no semantic hits on device.

Two defects surfaced, neither of which is the admission deadlock:

1. **A stuck thermal gate in the runtime.** During the run the device hit system thermal
   **3 (SEVERE)** and the runtime correctly refused loads (`phase=Waiting wait=Thermal`). After
   cooldown — system thermal **1**, battery 39–41 °C, charging — the runtime **still** reported
   `wait=Thermal` and still refused to open. A direct `embedText` probe outside the search deadline
   returned in ~0.3 s with `unavailable=RuntimeBusy` and no engine open. So the governor's thermal
   signal appears **latched**: it enters the severe state and never recomputes. That contradicts
   `admitsLoad` being the only blocker, and it means a phone that once got hot may refuse semantic
   work until the `:ml` process restarts.
2. **`RuntimeBusy` still lies.** `CoreMlGateway` maps `MlResult.Failed`, `Restarting` and
   `Throttled` all to `RuntimeBusy`, and the runtime logs no fine-grained reason. A swallowed
   internal failure is indistinguishable from contention — exactly the class of dishonesty this
   ledger exists to remove.

Measurement state for the record: catalog `user_version=7`, ml `user_version=3`, both identities
unchanged across the install; no downgrade, no `pm clear`, no uninstall; media 23,509 → 23,526 from
a normal startup sync; `indexSize=1051`, `spaceModel=embeddinggemma2-e301f74d-256`.

---

## 13. Index coverage

1,051 of 23,509 assets carry a vector (**4.5 %**). At GPU throughput (~3 s/image) the corpus is
~20 h; at CPU (~17 s/image) it is ~111 h. **Full coverage is the precondition for semantic search
feeling correct**, independent of which backend produces the vectors.

---

## 14. Reproduce

Harness (in `acceleration-audit`, not main):

| Path | Purpose |
|---|---|
| `ml/acceleration/bakeoff/` | device orchestration, gates, logcat parsing, report generation |
| `ml/acceleration/bakeoff/retrieval.py` | retrieval-agreement comparison |
| `ml/acceleration/queries.json` | the 24 fixed queries |
| `ml/acceleration/frozen-ids.json` | the frozen 10-asset corpus |
| `ml/acceleration/patches/0001..0006` | optional pack, CPU default, OS gate, cache key, bake-off truth, memory fixes |
| `ml/acceleration/reports/` | every raw report: `pixel9-cpu-a*`, `pixel9-cpu-b`, `pixel9-gpu-fp32`, `viability/*` |
| `ml/acceleration/reports/viability/*.json` | the actual vector dumps (`space-dump-cpu`, `space-dump-gpu*`, `dump-role-a`, `dump-role-b`) |
| `app/tools/cpu-bench/summarize.py` | CPU per-stage log summariser |

Host-side retrieval comparison needs no device:

```bash
python -m bakeoff.cli retrieval \
  --cpu-images reports/viability/space-dump-cpu.json \
  --gpu-images reports/viability/space-dump-gpu.json \
  --cpu-queries reports/viability/space-dump-cpu.json \
  --gpu-queries reports/viability/space-dump-gpu.json \
  --dim full --out reports/viability/retrieval-full
```

The existing dumps already contain 10 CPU image embeddings and 10 GPU image embeddings. **The
CPU-vs-GPU ten-embedding comparison can begin with no device at all** — see the handoff.

External references:

- LiteRT-LM `EmbeddingEngineConfig`: <https://github.com/google-ai-edge/LiteRT-LM/blob/main/kotlin/java/com/google/ai/edge/litertlm/EmbeddingEngine.kt>
- LiteRT GPU delegate: <https://ai.google.dev/edge/litert/android/gpu>
- LiteRT NPU / Tensor SDK: <https://ai.google.dev/edge/litert/next/npu>
- MediaPipe Image Embedder (the cautionary GPU-slower-than-CPU benchmark): <https://ai.google.dev/edge/mediapipe/solutions/vision/image_embedder/android>

---

## 15. Open questions, ranked

1. **Why does the runtime stay at `wait=Thermal` after the device cools to thermal 1?** Find the
   latch, make the thermal signal live, and prove a load is admitted and an engine opened at thermal
   1 while charging. Nothing else matters until an encoder actually opens on device.
2. **Make `RuntimeBusy` honest.** `MlResult.Failed` must not be reported as contention. Log and
   surface the fine-grained reason (`NoRoom`, lane ban, executor exception, pack missing) so a
   swallowed failure can never masquerade as a busy runtime again.
3. **Does `maxInputLength=128` collapse the text peak?** Sweep 32/64/128/256 → peak PSS, p50/p95,
   retrieval behind each point. If yes, the 4 GiB was a config bug and the GPU space is viable under
   a gigabyte.
4. **Do ten CPU-built and ten GPU-built embeddings behave the same in retrieval?** Already partially
   answered (1.000 top-10) but only on 10 assets; needs a larger sample and inspection of the actual
   vectors.
5. **Is 70 vision tokens acceptable?** It changes image vectors; retrieval must re-pass.
6. **Does the role switch work end to end?** Separate engines for index and query, no PSS ratchet
   across repeated A→B→A→B switches.
7. **Sustained GPU throughput and thermals** over 30 min — the 20 h estimate depends on it.
8. **Warm query latency after a real cold start**, measured from Search focus to first result.
9. **NPU** on G5/G6 hardware only.

## 16. Decision log

| Decision | Reason |
|---|---|
| CPU remains the default | Needs a persisted qualification; never flipped on hope |
| Cosine parity retired as a gate | Ranking agreement is the product-relevant question |
| OCR stays CPU | The GPU delegate cannot compile either graph |
| NPU out of scope on this device | G4 unsupported, no artifact |
| Role split designed, switch gated | Only worth wiring once the text peak collapses |
| Mixed spaces forbidden structurally | Fastest way to ship silent relevance drift |
| **Choose the index backend before the first large drain** | A CPU pass before a GPU migration is pure waste: ~5 h at 4.5 % coverage, ~111 h at full coverage |

---

## 17. Device results — `gpu-index`, 15 November 2026

Build `F45AF63C…`, `lastUpdateTime=2026-11-15 20:21:18`, catalog schema **v8**.

### The role split works on the real accelerator path

```
EmbeddingGemma.open role=Index text=Cpu vision=Gpu (requested=gpu)
EmbeddingGemma.open role=Query text=Cpu vision=Cpu
EmbeddingGemma.role switch -> Query
semantic hits=8 unavailable=null ms=2206
```

### v8 migration on real data: 1,051 vectors preserved, no re-embed

Verified by reading the database file directly, not from logs: `user_version=8`, `media_vectors=1051`,
`vector_spaces` = one row `('embeddinggemma2-e301f74d-256', active=1)`. The pre-existing corpus
answered semantic queries immediately after the upgrade with the corpus signature unchanged
(`19f339de…`).

### GPU indexing throughput

| Measure | Value |
|---|---|
| Steady throughput | **15.6 images/min** |
| Per asset, end to end | **~3.8 s** |
| GPU invoke alone | 1.6–1.9 s |
| Implied overhead per asset | **~2 s** (decode, prep, persist) |
| Full corpus at this rate | **~25 h** of running time |

The GPU is no longer the bottleneck. **Two thirds of wall time is non-inference work**, which is
exactly what the unmerged `cpu-perf` branch (decode/invoke overlap, batch 16) attacks. Merging it
before a 25 h drain is worth more than any further accelerator tuning.

### The real blocker is now thermal duty, not the accelerator

The drain runs while the thermal forecast is below **0.85** and stops at or above it:

```
debug status phase=Waiting wait=Thermal
governor mode=Still window=false visible=true thermalSevere=false headroom=0.864
```

So a 25 h job will duty-cycle against the 0.85 forecast and take appreciably longer than 25 h of wall
clock. Any drain plan must assume pauses, resumability, and a cool phone — not a single overnight run.

### Three defects the device found that tests did not

1. **v7 → v8 threw on device** — `error in trigger media_cascade_delete: no such table:
   main.media_vectors` — and rolled back cleanly. `CatalogVectorMigrationTest` passed in Robolectric
   while the real upgrade failed. Fixed by dropping the trigger set before the table rebuild;
   the test fixture now installs that trigger so it can fail the same way.
2. **A plain upgrade re-keyed `embed.image`** — 1,034 completed items became 21 and **23,088 were
   re-queued**, i.e. a full CPU re-embed triggered by an upgrade rather than a migration. Only a
   non-adopted space may qualify the version now.
3. **The identity marker was written at drain time**, which hid the old corpus from rollback.
   Ingestion writes it only for a published store; `publish()` re-points it in the activation
   transaction.

Lesson worth keeping: a green unit test on a schema migration is not evidence the migration works.
The device is the only place that ran the real v7 file.

### Current state

Space restored to the CPU space by `SPACE_UNDO` (writes nothing, deletes nothing). Coverage is
**1,051 of 23,534** (4.5 %). Migration is not promoted; the GPU space exists only as a cancelled
target.

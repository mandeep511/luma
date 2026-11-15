# 03 — Measurements: every number, its instrument and its stage

**Data only.** `01-state.md` says what works; `04-failures.md` says what is dead; this file says what was
measured, how, and on which stage. No row interprets.

Labels: `MEASURED` (a capture exists), `DOCUMENTED` (someone else's published run), `UNMEASURED` (no capture,
or the capture lacks the number). Device percentiles were recomputed from the raw logs with the repo's
nearest-rank definition (`p50 = sorted[n/2]`, `p95 = sorted[ceil(0.95n)−1]`), so they can differ from prose
elsewhere by 1 ms at integer resolution.
## 1. Measurement integrity
| Instrument | Sees | Failure mode | Never use it for |
|---|---|---|---|
| In-app 100 ms `smaps_rollup` sampler | steady-state PSS/native | **Misses open transients.** The read serialises on `mmap_lock` while the delegate remaps weights | peak memory, any stage that allocates during open |
| External `dumpsys meminfo`, 2 s | PSS, native, VmHWM **including** transients | Cannot label which stage produced a spike; 2 s can miss a short one | attributing a peak to a stage |
| Bake-off `LumaIndex: bakeoff asset=` logcat | per-asset wall ms | **Integer-ms**, debug build, init and parity work inside the loop | benchmark-build percentiles, deployed invoke cost |
| Host retrieval harness (Python, device vector dumps) | ranking agreement | Only as good as the corpus; `k ≥ corpus` makes any overlap vacuous | throughput, latency, memory |

The phone rows use `space dump … initMs=` and `space query|image … ms=` from logcat, both integer-ms, and
`capped=true` is a truncated window, not a percentile. The 1.03 GB "GPU peak" is a sampler artefact — the
same run under external `dumpsys` is 4.10 GiB FP32 and 2.64 GiB fp16. **Per-stage CPU timing is
`UNMEASURED`**: `pixel9-cpu-a` has no summary, `cpu-images-raw.json` is `not prepared` for all 10 assets, and
the `perf bulk` line in `appendix/cpu-baseline.md` §4.1 is a format, not a capture.
## 2. Throughput
One row per run shape. Do not compare across the debug-build group and the deployed group.

| Run | Metric | Value | Instrument | Stage | Label |
|---|---|---:|---|---|---|
| `pixel9-cpu-a` | assets completed | 0 (no summary, no parity line) | bake-off logcat | full image embed | `UNMEASURED` |
| `pixel9-cpu-a2` | p50 / p95 / init | 18 304 / 26 546 / 4 781 ms | bake-off logcat, int ms, n=10 | both stages, CPU | `MEASURED` |
| `pixel9-cpu-b` | p50 / p95 / init | 22 474 / 24 432 / 3 367 ms | bake-off logcat, int ms, n=10 | both stages, CPU | `MEASURED` |
| `pixel9-cpu-a2` | candidate p50 / p95 / init | 2 750 / 2 966 / 41 307 ms | bake-off logcat, int ms, n=10 | both stages, GPU fp16 | `MEASURED` |
| `pixel9-gpu-fp32` | candidate p50 / p95 / init | 3 258 / 3 750 / 34 891 ms | bake-off logcat, int ms, n=10 | both stages, GPU FLOAT32 | `MEASURED` |
| `log-role-a`, role=index | invoke p50 / p95 / min / max | 1 204 / 1 749 / 1 008 / 1 749 ms | `space image … ms=`, n=10 | **vision encode only**, GPU | `MEASURED` |
| deployed, pre-fix | invoke alone | 1.6–1.9 s | session logcat (ledger §throughput) | vision encode, GPU | `MEASURED` |
| deployed, pre-fix | end to end per asset | 3.8 s (≈15.6 images/min) | session logcat (ledger §throughput) | decode + invoke + persist | `MEASURED` |
| deployed, current | invoke | ≈1.0 s | series docs (`README.md` §state, `05-design.md` §67) | vision encode, GPU | `MEASURED` |
| deployed, current | drain | ≈32–50 images/min | series docs (`README.md` §state) | full pipeline, queries interleaved | `MEASURED` |
| deployed, current | `embed.image.{decode,invoke,append,item}` | — | — | — | `UNMEASURED` |
| published, 440M | text + vision | Pixel 11 Pro TPU 49 ms (8.3 ms text); S26 Ultra GPU 119 ms / CPU 175 ms | publisher model card | both stages | `DOCUMENTED` |

The `UNMEASURED` stage row is deliberate: the only four-stage line in the tree shows the line **format**
(`appendix/cpu-baseline.md` §4.1, `…stage=embed.image.invoke n=32 p50=171 p95=196…`), not a capture.

## 3. Latency
| Run | Query | Value | Instrument | Stage | Label |
|---|---|---:|---|---|---|
| `viability-logcat` | text encode, fp32 | p50 188 / p95 201 ms, n=24 | `space query … ms=`, int ms | text encoder, GPU | `MEASURED` |
| `log-fp16-default` | text encode, fp16 default | p50 109 / p95 117 ms, n=24 | `space query … ms=`, int ms | text encoder, GPU | `MEASURED` |
| `log-role-b-warm` | text encode, text-only role, warm | p50 101 / p95 105 ms, n=24 | `space query … ms=`, int ms | text encoder, GPU | `MEASURED` |
| ledger §latency | text encode, CPU | p50 299 / p95 360 ms | session logcat | text encoder, CPU | `MEASURED` |
| `viability-logcat` | engine open, GPU, cold | 24 411 ms | `space dump … initMs=` | open + first compile | `MEASURED` |
| `log-fp16-default` | engine open, GPU, cold, fp16 | 14 510 ms | `space dump … initMs=` | open + first compile | `MEASURED` |
| `log-role-a` | engine open, GPU, vision-only, cold | 10 598 ms | `space dump … initMs=` | open + first compile | `MEASURED` |
| `viability-logcat-gpu2` | engine open, GPU, warm, same process | 4 804 ms | `space dump … initMs=` | reopen, program cache hit | `MEASURED` |
| `log-role-b` → `-warm` | engine open, GPU, text-only, cold → warm | 8 026 → 2 248 ms | `space dump … initMs=` | reopen, program cache hit | `MEASURED` |
| `pixel9-cpu-a2` / `-b` | engine open, CPU | 4 781 / 3 367 ms | bake-off logcat | open | `MEASURED` |
| — | preemption wait (query queued behind a bulk item) | — | — | queue | `UNMEASURED` |
| ledger §preemption | whole query under indexing load | 2 206 ms (`hits=8 unavailable=null`) | session logcat | wait + encode + ANN | `MEASURED` |
| series docs | whole query, current, no load | 0.3–1.0 s | `README.md` §state | wait + encode + ANN | `MEASURED` |

`initMs` is one literal, so cold/warm differ only by process history; warm rows are a **second open in the
same process** (same pid), not a cross-process restart, which stays `UNMEASURED`. Only the encode component
of a query is measured — the preemption wait is not. The `pixel9-cpu-b` GPU candidate pass (p50 3 453 /
p95 4 082 / init 11 707 ms, fp16) is in its `report.md`, omitted here for space.

## 4. Memory
PSS = external sampler `maxPssKb`; GiB = KiB / 1 048 576. One row per run shape.

| Run shape | Peak PSS | VmHWM | Native | Instrument | Label |
|---|---:|---:|---:|---|---|
| vision-only role, 10 images, no queries (`mem-role-a`, `log-role-a`) | 0.88 GiB (925 510 KiB) | 0.78 GiB (821 332 KiB) | 398 MB (407 476 KiB) | external 2 s | `MEASURED` |
| text-only role, **cold**, no images, 24 queries (`mem-role-b`) | 2.14 GiB (2 248 362 KiB) | 2.23 GiB (2 337 124 KiB) | 341 MB (348 984 KiB) | external 2 s | `MEASURED` |
| text-only role, **warm**, same process, 24 queries (`mem-role-b-warm`) | 2.07 GiB (2 172 782 KiB) | 2.23 GiB | 271 MB (277 252 KiB) | external 2 s | `MEASURED` |
| both encoders, 10 images, fp16 default (`mem-fp16-default`) | 2.64 GiB (2 771 197 KiB) | — | 431 MB (441 607 KiB) | external | `MEASURED` |
| both encoders, 10 images, FLOAT32 (`mem-gpu-single`) | 4.12 GiB (4 325 472 KiB) | — | 353 MB (360 969 KiB) | external | `MEASURED` |
| both encoders, 10 images, FLOAT32 (`pixel9-gpu-fp32`) | 1 029.6 MB | — | 552.1 MB | **in-app 100 ms** | `MEASURED` — misses the transient |

The 0.88 → 2.14 GiB step is **which encoder is open**, not dtype or token budget. Never subtract across rows.

## 5. Quality
Host harness over device vector dumps: 10 images, 24 queries, `k=5`; `recall@5` = fraction of A's top-5
surviving in B's top-5.

| Comparison | Full 768 cosine mean / min | NN identical | recall@5 mean / min | Label |
|---|---:|---:|---:|---|
| GPU vs GPU, same config repeated | 1.000000 / 1.000000 | 10/10 | 1.000 / 1.000 | `MEASURED` (ledger) |
| CPU vs GPU, FLOAT32 | 0.997380 / 0.994517 | 9/10 | 0.975 / 0.800 | `MEASURED` (`diff-cpu-gpu-fp32.json`) |
| CPU vs GPU, fp16 | 0.996456 / 0.992809 | 9/10 | 0.950 / 0.800 | `MEASURED` (`diff-cpu-gpu-fp16.json`) |
| Production pairing: index vision-only vs query text-only | 0.996058 / 0.986464 | 10/10 | 0.933 / 0.600 | `MEASURED` (`diff-production-pairing.json`) |

Every loss is a boundary item moving to rank 6–7; `diff-*.json` records the displaced rank per query.

**Retracted:** an earlier table reported **"mean top-10 overlap 1.000, min 1.000"** for every pair. With 10
assets and `k = 10` the metric cannot return less, so it also "passed" a knowingly mixed space; not evidence
of agreement, and not reproduced here (`04-failures.md`).
## 6. Video (laptop, not the phone)
**RTX 3060 Laptop**, bfloat16, the **real** `google/embeddinggemma-2` checkpoint (1.5 GB) through the host
harness — a different model build and device from every other row here. 33 stills + 7 clips, 14 video
queries, one relevant clip per query, chance R@1 = 0.025; values are `results_tables.md` pool-40, "all".

| Strategy | R@1 | R@3 | MRR | Label |
|---|---:|---:|---:|---|
| mean of 4 frames | 1.000 | 1.000 | 1.000 | `MEASURED` (laptop) |
| native video modality, fps 1 / 0.5 / 2 (all three identical) | 0.929 | 0.929 | 0.946 | `MEASURED` (laptop) |
| first frame only | 0.643 | 0.857 | 0.774 | `MEASURED` (laptop) |
| max-pool of 8 frames | 0.643 | 0.786 | 0.730 | `MEASURED` (laptop) |
| 140 vs 280 vision tokens, mean-8 image path | cos 0.9868, R@1 1.000 both | — | — | `MEASURED` (laptop) |

All clips saturate on the 7-candidate pool, so only pool-40 discriminates. No phone video latency is claimed:
the phone figure in this series is an `ESTIMATE` from the 70-token invoke.

## 7. Levers, from the runtime disassembly
Evidence: **symbol** (exported `.dynsym` extent), **string** (`.rodata` constant), **disassembly** (control
flow read), **experiment** (device capture). Addresses in
[`appendix/litert-runtime-re.md`](appendix/litert-runtime-re.md).

| Lever | Evidence | Expected effect | Status |
|---|---|---|---|
| `computeEmbeddingBatch` | disassembly + symbol | none — `for` loop at both layers, no batch dimension | **dead** |
| N images in one `computeEmbedding(List)` | disassembly | none, and returns **one joint vector** | **dead** (correctness trap) |
| `visionTokensPerImage` sweep | string + disassembly + experiment | 70 is the floor; 70/140 only, out-of-range fails validation | **dead** |
| `outputSize = 256` | string + disassembly | none — truncation happens after the encoder | **dead** |
| Per-invoke setup (arena / session rebuild) | disassembly | none — already zero; state lives on the engine object | **dead** |
| Prepacked model artifact | symbol | none — no `litert_serialize_compiled_model` in the C API surface | **dead** |
| Vision-stage thread count | symbol | does not exist in 0.19.1 | **dead** |
| `activationDataType` | symbol + string | fp16 faster but NaN/degraded; FLOAT32 mandatory for correctness | **live** (quality, not speed) |
| `maxInputLength = 256` | string | smaller signature set and scratch; large enough for 140-token images | **live**, deployed (128 was the earlier value; 128 cannot hold a 140-token image) |
| `cacheDir` → ML Drift weight/program cache | string + symbol | warm open 24 411 → 4 804 ms in-process; cross-process unproven | **live**, cross-process `UNMEASURED` |
| `Backend.CPU(threadCount)` | disassembly | CPU path only; unexercised (app passes `-1`) | **live**, `UNMEASURED` |
| Native JPEG decode of the 512 px thumb | string | small; input is already 512 px | **live**, `UNMEASURED` |
| Non-invoke pipeline work (~2 s/asset pre-fix) | experiment | largest single term in the 3.8 s | **live** |

## 8. Where the raw reports live
Bake-off runs: `acceleration-audit/ml/acceleration/reports/pixel9-cpu-a{,2}/`, `-cpu-b/`, `-gpu-fp32/` (each
`logcat.txt`, `report.json`, `report.md`). Viability evidence: `…/reports/viability/` — `log-*.txt` and
`mem-*.txt` (timings, memory samplers), `space-dump-*.json` and `dump-role-*.json` (CPU, GPU fp32, GPU fp16,
roles A/B vectors), `diff-*.json` and `retrieval-*/` (agreement, per-query losses), `cpu-images-raw.json`.
Host: `app/ml/experiments/video_embedding_20261115/` (`results.json`, `results_tables.md`,
`token_budget_probe.json`, `emb.npz`, labels) and `app/ml/acceleration/` (`forensics.py`, `preflight-*.json`,
`vector-forensics-*.json`).

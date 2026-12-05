# Embedding acceleration — index

One folder for everything about running EmbeddingGemma 2 on this device: what is true now, what the
configuration must be, what we measured, what already failed, and how to reproduce it.

Latest operational follow-up (4 December): [queue recovery and resident query admission](../../development/queue-recovery-2026-12-04.md).
The [3 December throughput measurements](../../development/ai-reliability-2026-12-03.md) distinguish
scheduler batches from single-image model invokes. Backend/precision/vector-space configuration
is unchanged; these reliability fixes are not a new sustained throughput qualification.

Read in this order. Do not read the appendices first; they are raw evidence with no guarantee of being
current.

| File | Read it when |
|---|---|
| [01-state.md](01-state.md) | You want to know what works today, on device, with numbers |
| [02-config.md](02-config.md) | You are changing any model/backend/dimension/prefix setting — this is the authoritative table |
| [03-measurements.md](03-measurements.md) | You need a number, its instrument and its stage |
| [04-failures.md](04-failures.md) | You are about to try something — check it is not already dead |
| [05-design.md](05-design.md) | You are changing the pipeline: spaces, roles, preemption, durability |
| [06-reproduce.md](06-reproduce.md) | You are running an experiment |

`appendix/` holds the day-notes this was distilled from. They are **evidence, not contracts** — they
contain superseded numbers and are kept only so a wrong claim cannot be quietly made again.

| Appendix | What it is |
|---|---|
| [ledger-2026-11-15.md](appendix/ledger-2026-11-15.md) | The running ledger written during the work; superseded by files 01–06 |
| [litert-runtime-re.md](appendix/litert-runtime-re.md) | Instruction-level reverse engineering of `liblitertlm_jni.so` 0.19.1 |
| [litert-official-guidance.md](appendix/litert-official-guidance.md) | Primary-source review of Google's docs and sample apps |
| [ecosystem-2026-11-15.md](appendix/ecosystem-2026-11-15.md) | Quantised artifacts, dimensions in practice, use cases |
| [vector-forensics.md](appendix/vector-forensics.md) | Per-dimension comparison of CPU and GPU embeddings |
| [runtime-internals.md](appendix/runtime-internals.md) | Engine/backend internals gathered during the audit |
| [cpu-baseline.md](appendix/cpu-baseline.md) | CPU stage baseline and the wins landed on `cpu-perf` |
| [thermal-recovery.md](appendix/thermal-recovery.md) | What the thermal gate actually does under load |
| [basis-integration.md](appendix/basis-integration.md) | Notes on integrating a new embedding basis |
| [video-embedding.md](appendix/video-embedding.md) | Laptop experiment: pooled video vectors vs frames |

## State in ten lines

- GPU embedding runs on the Pixel 9 (Tensor G4). Both encoder stages are on the GPU; **FLOAT32 is
  mandatory** because the model card forbids fp16.
- Indexing throughput is **~32–50 images/min**; the invoke is ~1.0 s and is the floor on this device.
- A search **preempts indexing** at the item boundary, encodes on the same engine, and answers in
  **~0.3–1.0 s** with `unavailable=null`, then indexing resumes.
- Coverage is partial by design; the UI states it honestly ("Searched N of M · indexing continues").
- Every search reaches a terminal state: results, calm empty, or `TimedOut` with lexical kept.
- Spaces are pinned and never mixed; `SPACE_UNDO` restores the previous corpus without writing.
- The model is public: `litert-community/embeddinggemma-2-text-vision-440m-litert-lm`
  @ `e301f74d…`, 388 MB, text + images only.
- Video is a native modality of the 740M parent, but **mean-pooling 4 frames through the 440M we ship
  scores better** (R@1 1.000 vs 0.929 on 40 candidates), so no model upgrade is needed.
- NPU requires Pixel 10/11 (G5/G6); Tensor G4 has no path. Published: 49 ms, 125 MB.
- Open gaps and debt are the **Known gaps** table in [`01-state.md`](01-state.md).

## Rules for this folder

- Every number carries `MEASURED`, `INFERRED` or `UNMEASURED`. No third option.
- One authoritative table per subject. If two files would state the same setting, one points at the
  other.
- Retractions stay in `04-failures.md`. Deleting a wrong claim is how it gets made again.
- Appendices are frozen. New evidence goes into the numbered files.

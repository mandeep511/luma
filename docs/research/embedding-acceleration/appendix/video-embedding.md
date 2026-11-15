# Appendix — video: can one vector represent a clip?

**Frozen evidence, 15 November 2026.** Raw numbers in `ml/experiments/video_embedding_20261115/results.json`.
Dimensions, truncation and precision policy live in [02-config.md](../02-config.md).

## Environment (MEASURED)

| | |
|---|---|
| GPU | NVIDIA RTX 3060 Laptop, 6.0 GB, compute 8.6 — **host GPU, not the phone** |
| Driver / CUDA | 591.74 / CUDA 13.0 runtime, cuDNN 9.24.0 |
| torch / transformers / sentence-transformers | 2.14.1+cu130 / 5.23.0 / 6.3.0 |
| Model | `google/embeddinggemma-2` @ `f9972ac22e`, ungated, Apache-2.0, 744M params, **bfloat16** |
| Scope | **feasibility and relative quality only** — no phone latency, memory or thermal measured |

The real checkpoint the shipped 440M artifact is built from (`audio_config: None`), not a substitute.
Video is native: `{"video": [frames]}`, `{"video": {"array", "video_metadata"}}` and `{"text", "video"}`
each return one finite 768-D vector. Defaults: 1 fps, 140 soft tokens/frame, `max_frames = 32`.

## Result — 14 text queries, 40 candidates (33 stills + 7 real clips), chance R@1 = 0.025

| strategy | R@1 | MRR |
|---|---|---|
| mean of 4 frames, L2-renormalised | **1.000** | 1.000 |
| mean of 8 frames | **1.000** | 1.000 |
| frame-max reference (best frame scores the clip) | 0.929 | 0.964 |
| native video path @1 fps | 0.929 | 0.946 |
| first frame only | 0.643 | 0.774 |
| max-pool per dimension | 0.643 | 0.730 |

MEASURED on the host GPU, 0–10 s window per clip, frames embedded at 1 fps; the 7-candidate pool
saturates. Native video path = the model's own `<|video|>` sequence input at 1 fps.

## The answer

**Yes — one pooled vector represents a clip usefully, if it is a mean of real frames.** Mean of 4
frames retrieves the correct clip for **14/14** queries against 33 stills and 6 other clips (R@1 1.000,
chance 0.025), and beats the frame-max reference (0.929). It is not the model's own video path: native
`<|video|>` @1 fps scores 13/14, and the deficit is the marker, not the token budget — 140-token
image-path frames also score 14/14 (cosine 0.987 to the 280-token vectors). One first frame is **not**
the clip (9/14): static openings and title cards need the pool.

## What pooling cannot do

A pooled vector cannot return a timestamp — it answers "which clip", nothing about "when".
**Recommended design:** one mean-of-4 vector per clip (findability) **plus** 4 keyframe vectors with
timestamps ("the part where…"), same 4 invokes, no extra compute. Do not max-pool (worst strategy) or
interleave text with the video vector (no gain; it stops being a pure key).

## On-device cost

Per-invoke floor on the Pixel 9 (Tensor G4) is **~1.0 s MEASURED** at 70 vision tokens ([01-state.md](../01-state.md)).
Video frames default to **140 tokens → ~2.0 s/frame ESTIMATE** (2× the invoke; never run on device).

| clip | frames | @1.0 s (MEASURED rate) | @2.0 s est. (140 tokens) |
|---|---|---|---|
| 10 s @1 fps | 10 | 10 s | 20 s |
| 60 s | 32 (`max_frames` cap) | 32 s | 64 s |
| 5 min | 32 (same cap) | 32 s | 64 s |
| **recommended: 4 keyframes** | 4 | **4 s** | 8 s |

A 60 s and a 5 min clip get the same 32 frames: at 140 tokens/frame the 8,192-token context caps at
~58 frames, so "1 fps" becomes 0.53 fps then 0.11 fps. Four keyframes keep cost at 4 s.

## Model upgrade: recommend against

| option | artifact | video R@1 |
|---|---|---|
| ship: 440M text+vision, 4 frames mean-pooled | 388 MB | **1.000** |
| 740M multimodal, native video | 485 MB (+97 MB) | 0.929 |

+25% artifact size, an audio encoder we do not use, and **worse** measured video retrieval. Revisit only
for audio, or if the runtime later samples video more cheaply than N image invokes. **UNVERIFIED:** whether
the LiteRT-LM 740M build accepts video input at all — only the PyTorch reference was exercised.

## Caveats

| claim | status |
|---|---|
| First frame is insufficient (0.643 vs 1.000); mean beats per-dimension max | **robust** — 5-query gap, holds in both pools |
| Native video path ≈ mean pooling, neither clearly better | **not established** — one query apart (13/14 vs 14/14) |
| Exact R@1 = 1.000 | **fragile** — 7 clips, 14 queries; one query is 7.1 points |
| Long clips, motion, scene cuts, audio, LiteRT-LM video input | **unmeasured** — clips near-static; the one clip with a cut was the one failure; audio is a 300M encoder we never ran |
| Temporal descriptor (`[mean‖std]` → PCA) | **INCONCLUSIVE** — 7 samples cannot fit 1536→768 (6 components, EVR 1.0) |

## Where it runs

Scripts, labels, `results.json`, `results_tables.md`: `ml/experiments/video_embedding_20261115/`. Media
(git-ignored, per-file provenance): `ml/data/video-embed-2026-11-15/`. Weights: `ml/models/emb2-hf/`.

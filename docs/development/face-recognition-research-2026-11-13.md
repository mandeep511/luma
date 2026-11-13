# Face recognition research - 13 November 2026

Research note, no code changes. Question: what is the strongest practical **on-device face
recognition pipeline** for this gallery today, given that People currently splits one person
across groups, merges different people, and produces duplicates?

All sizes and accuracies below are **published or computed from published numbers**, not measured
by me on a Pixel. Latency figures are budgets derived from FLOPs and published mobile benchmarks;
they are labelled as estimates everywhere they appear. Where a number is vendor-reported it says
so.

---

## 0. Verdict in one page

1. **The embedder is the bottleneck, not the threshold.** We ship `buffalo_s` (MobileFaceNet).
   InsightFace's own model-zoo table gives it **MR-ALL 71.87** versus **91.25** for the
   ResNet-50 pack at the same 512-D output. The South Asian column is **73.39 vs 93.16**. A model
   whose genuine-pair scores sit near the decision boundary cannot be fixed by moving the boundary:
   the highest pair similarity observed anywhere in the library was 0.588, so the 0.57 assignment
   threshold sits at the top of the entire observed distribution. That is the signature of a weak
   embedder, not a badly tuned one.
2. **Detector is a real but secondary gap.** YuNet scores WIDER-FACE hard AP **0.7503** (OpenCV
   Zoo eval); SCRFD-2.5G scores **77.87** on the same protocol. Group photos and small faces are
   exactly where that difference lives, and a bad crop corrupts the embedding. Fix the input
   geometry (no square stretch) before buying a bigger detector.
3. **Best practical stack today:** SCRFD-2.5G_KPS (or 10G when the face is small) → 5-point
   similarity warp to the ArcFace 112×112 template → **ArcFace R50 @ WebFace600K (buffalo_l
   recognition model)** at fp16, optionally AdaFace IR-50 if we want the low-quality/occlusion
   margin. That is a 20-point MR-ALL jump for ~174 MB and ~30-50 ms per face.
4. **Clustering must stop being single-link nearest-centroid.** At 30k faces and k=20, there are
   ~600k candidate pairs; a per-pair false-match rate of 1e-3 already buys ~600 false edges, and
   single-link chaining turns one bad edge into a merged mega-cluster. Use a mutual-kNN graph with
   a hard floor + average-link or Chinese Whispers, and require more than one supporting edge
   before merging two people.
5. **Licence split matters.** For personal use the InsightFace weights are fine (non-commercial
   research terms). If this ever ships commercially, the drop-in is **AuraFace-v1 R100
   (Apache-2.0)** — same preprocessing, 112×112, 512-D — at a measurable accuracy cost.

---

## 1. What we run today

| Stage | Current | Notes |
|---|---|---|
| Detector | YuNet 2023mar (ONNX, MIT), 5 landmarks | 75,856 params. Fed a square-stretched 640 input, which is outside its design envelope (roadmap already flags this). |
| Alignment | 5-point similarity warp to the ArcFace template | `ImagePrep.alignedFace`, corrected to RGB, mean=std=127.5 |
| Embedder | ArcFace `buffalo_s` (MobileFaceNet), 512-D, 112×112 | 13 MB, 450 MFLOPs |
| Thresholds | 0.57 centroid / 0.66 nearest-exemplar, 0.04 ambiguity margin | Uncalibrated after the BGR→RGB fix |
| Clusterer | Online greedy nearest-centroid, conservative merge, must/cannot-link constraints | No chaining by construction, which is why we see splits |
| Producer id | `faces.yunet-buffalo_s@2023mar-rgb` | Version bump is the existing mechanism for invalidation |
| Storage | float32 bytes in `faces.embedding` (2 KB/face) | The entity doc says int8; the codec writes float32 |

### 1.1 The numbers that settle the diagnosis

InsightFace model zoo, recognition accuracy by pack (their own evaluation; vendor-reported):

| Pack | Detector | Recogniser | MR-ALL | African | Caucasian | **South Asian** | East Asian | LFW | CFP-FP | AgeDB-30 | IJB-C (E4) |
|---|---|---|---|---|---|---|---|---|---|---|---|
| **buffalo_s** (ours) | SCRFD-500M | MBF@WebFace600K | **71.87** | 69.45 | 80.45 | **73.39** | 51.03 | 99.70 | 98.00 | 96.58 | 95.02 |
| buffalo_l | SCRFD-10G | R50@WebFace600K | **91.25** | 90.29 | 94.70 | **93.16** | 74.96 | 99.83 | 99.33 | 98.23 | 97.25 |
| (R100@Glint360K) | — | R100 | 90.66 | 89.49 | 94.29 | 93.43 | 72.53 | — | — | — | not published |

Read the East Asian column: 51.03. buffalo_s is not "a bit weaker"; on the hardest slice of its
own vendor benchmark it is near coin-flip. A gallery of Indian/South-Asian family photos sits in
the column where buffalo_s is 20 points behind R50. Two consequences:

- The 0.57 threshold is not the bug. With genuine pairs clustering around 0.55-0.65 and impostors
  up to ~0.3, no single scalar separates the library; that is why we simultaneously split
  (threshold too high for the genuine tail) and merge (threshold too low for lookalikes).
- Our measured maximum pair similarity of 0.588 is consistent with this table, not with a healthy
  ArcFace space, where same-person medians of 0.68 (R50) and 0.71 (R100) are reported by an
  independent practitioner benchmark on LFW.

Caveat on MR-ALL: it is InsightFace's own multi-racial benchmark average, not NIST FRVT. NIST has
never evaluated any of these open checkpoints (ArcFace, AdaFace, EdgeFace, SFace). Treat MR-ALL as
directional vendor evidence, and LFW/CFP-FP/AgeDB as the standard academic protocols they are.

### 1.2 Why Gemma embeddings were never the right tool (settled)

This keeps coming up, so record the reasoning once.

- EmbeddingGemma is an **embedding model for search and retrieval**. v1 (`google/embeddinggemma-300m`)
  takes **text only** — "Input: text string" — and is trained with contrastive query/document
  objectives; its own card lists retrieval, classification and text clustering as intended use.
  The variant this repo benchmarks ("EmbeddingGemma 2", loaded with a vision tower) adds an image
  encoder, but the objective is still **cross-modal semantic alignment**.
- Identity is the opposite objective. A retrieval space is trained so that *"a man in a blue shirt
  on a beach"* lands near *another* man in a blue shirt on a beach. That is precisely the failure
  mode we are trying to avoid: two different people with the same clothing, background, pose or
  lighting become neighbours, while the same person at 12 and at 40 lands far apart.
- Face recognition is trained with an **angular-margin identity loss** on millions of labelled
  identities (ArcFace/CosFace/AdaFace). That supervision is what creates a space where
  within-identity variation is compressed and between-identity variation is pushed to the sphere's
  surface. No amount of scale substitutes for the objective.
- The input contract is wrong too: 112×112 aligned crops with the eyes/nose/mouth at fixed
  positions, versus a 224-448 px scene tile where the face is a few percent of the pixels. The
  embedding is then dominated by context.
- Empirically, general-purpose multimodal models are at chance on face verification: the 2025
  MLLM face benchmark reports LLaVA-v1.5-7B at **50.00%** on LFW, AgeDB-30, CALFW, CPLFW and
  CFP-FP, against 99.83/98.28/95.45/92.08/98.27 for IResNet-50 + AdaFace.
- Cost: a 300-440M-parameter transformer per 112 px crop, where a 1-5M CNN does the job better.

Conclusion: keep EmbeddingGemma for text/scene retrieval. Do not spend another hour testing it on
faces.

---

## 2. Pipeline components

### 2.1 Detectors

WIDER-FACE validation AP (single-scale). YuNet and SCRFD numbers are from their own repos; note
they were produced by different harnesses, so compare within a column, not across papers.

| Model | Params | Input | Easy | Medium | **Hard** | Est. latency, G4-class CPU | Licence |
|---|---|---|---|---|---|---|---|
| YuNet 2023mar | 75.8K | 320-640 | 0.884 | 0.866 | **0.750** | ~2-5 ms (paper: 1.6 ms on i7-12700K @320) | **MIT** |
| SCRFD-500M_KPS | 0.57M | 640 | 90.97 | 88.44 | 69.49 | ~5-10 ms | code MIT, **weights non-commercial** |
| SCRFD-2.5G_KPS | 0.82M | 640 | 93.80 | 92.02 | **77.13** | ~15-30 ms | same |
| SCRFD-10G_KPS | 4.23M | 640 | 95.40 | 94.01 | **82.80** | ~50-90 ms | same |
| RetinaFace-R50 | 29.5M | 640 | 94.92 | 91.90 | 64.17 | ~100 ms+ | code MIT, weights unclear |
| BlazeFace (MediaPipe) | 0.12M | 128/256 | — | — | ~59.5 (retrained) | ~1-2 ms | Apache-2.0 |

Notes that matter more than the AP column:

- **BlazeFace cannot feed ArcFace.** Its 6 keypoints include mouth *centre*, not mouth corners, so
  there is nothing to align on; UniFace's pipeline explicitly disables recognition when BlazeFace
  is the detector. Rule it out.
- **SCRFD-2.5G_KPS is the sweet spot**: hard AP 77.13 vs YuNet's 75.03, for ~0.8M params. 10G_KPS
  buys another +5.7 AP for ~12× the FLOPs; worth it only for dense group photos, and only if we can
  afford ~2× the indexing time.
- YuNet's own weakness is not speed, it is small/occluded faces and the fact that we feed it a
  **square-stretched** 640 frame. YuNet was trained on aspect-preserving scales; stretching
  distorts the very geometry the 5 landmarks are supposed to give us. Fixing that (letterbox or
  tile) is free and probably worth more than the detector swap for crop quality.
- Both SCRFD and YuNet give 5 landmarks, so the alignment code does not change.

### 2.2 Alignment

Keep the existing 5-point similarity transform onto the ArcFace template (eyes, nose, mouth
corners at the standard 112×112 positions). Two rules:

- Warp, do not crop-and-resize. A bbox crop with margin is what produces the "bad crops" symptom:
  it leaves in-plane rotation and scale error that the embedder then has to absorb.
- Landmark quality is the gate. If the 5 points are inconsistent (e.g. eye distance collapsed,
  nose outside the eye-mouth quad), drop the face rather than embed a warp that folds the face.

Alternatives considered: 106-point or dense 478-point landmarks (MediaPipe Face Mesh, Apache-2.0)
give a better warp for profile faces and are a legitimate later refinement, but ArcFace was
*trained* on the 5-point template; a different warp moves the input off the training distribution.
Evidence for that: UniFace measured that swapping RetinaFace for SCRFD moved a fixed model's score
by ~0.01 cosine purely through landmark differences. Change alignment only with a measured
before/after, never "because it is more accurate".

### 2.3 Embedders

| Model | Backbone | Params | fp32 size | MR-ALL (vendor) | South Asian | LFW | CFP-FP | AgeDB | IJB-C | Licence |
|---|---|---|---|---|---|---|---|---|---|---|
| buffalo_s (ours) | MobileFaceNet | ~1M | 13 MB | 71.87 | 73.39 | 99.70 | 98.00 | 96.58 | 95.02 | non-commercial |
| **buffalo_l / w600k_r50** | iResNet-50 | 43.6M | 174 MB | **91.25** | **93.16** | 99.83 | 99.33 | 98.23 | 97.25 | non-commercial |
| antelopev2 / glintr100 | iResNet-100 | 65M | 260 MB | 90.66 | 93.43 | — | — | — | not published | non-commercial |
| AdaFace IR-50 WebFace4M * | iResNet-50 | 43.6M | 166 MB | 91.48 | — | 99.78 | 98.99 | 95.98 | **97.01** (IJB-B 95.49, TAR@FAR 1e-4) | code MIT, weights WebFace4M research terms |
| AdaFace IR-18 WebFace4M * | iResNet-18 | ~24M | 92 MB | 89.55 | — | 99.58 | 97.80 | 95.52 | 94.79 (IJB-B 92.75, TAR@FAR 1e-4) | same |
| EdgeFace-S (γ=0.5) | EdgeNeXt | 1.77M | ~7 MB | — | — | 99.73 | — | — | 94.85 (IJB-B 92.67) | BSD-3-Clause weights, WebFace12M terms |
| EdgeFace-Base | EdgeNeXt | 18.2M | ~70 MB | — | — | 99.83 | 97.01 | 97.60 | — | same |
| **AuraFace-v1** | iResNet-100 | 65M | 260 MB | — | — | **99.65** | **95.19** | 96.10 | — | **Apache-2.0** |
| SFace | MobileFaceNet | ~1M | 37 MB (19 int8) | — | — | 99.40 (OpenCV eval) | — | — | — | **Apache-2.0** |

\* AdaFace rows use CVLFace's published column order (MR-ALL, LFW, CPLFW, CFP-FP, AgeDB-30, CALFW,
IJB-B, IJB-C); the IJB pair is TAR@FAR 1e-4. **AdaFace's MR-ALL is a different multi-racial
benchmark from InsightFace's MR-ALL** — do not compare those two columns across vendors. Only the
LFW / CFP-FP / AgeDB / IJB numbers are protocol-comparable.

What this table actually says:

- **buffalo_l is the highest-value single change.** It is the same preprocessing, same 512-D, same
  alignment, same ONNX→LiteRT path. The accuracy delta is not marginal: +19.4 MR-ALL, +19.8 South
  Asian, +23.9 East Asian.
- **AdaFace IR-50 is the better model on low-quality and occluded faces** (that is the whole point
  of the quality-adaptive margin), and it is the strongest of the open models on open-set rejection
  of unknown faces in a 2026 edge study. But it is *not* uniformly better: its AgeDB-30 is 95.98 vs
  98.23 for buffalo_l, i.e. it trades ~2 points of **cross-age** accuracy for low-quality
  robustness. For a family archive spanning decades that is a real trade, not a free win. Its
  weakness is also integration: PyTorch checkpoint only, community ONNX exports, WebFace4M terms.
- **R100 is not worth 1.5× the compute over R50** for a personal library. Published deltas are
  ~0.5-1.5 points on IJB-C, inside our labelling noise.
- **AuraFace buys licence cleanliness at a real cost.** Independent measurement in a locked
  pipeline: YuNet + AuraFace R100 = **99.56%** LFW versus SCRFD + ArcFace R50 = **99.83%** and
  R100 antelopev2 = 99.83%, with a narrower genuine/impostor margin (0.60 / 0.06 medians versus
  0.68 / 0.01). Its CFP-FP is 95.19 versus 99.33 for InsightFace R50: **a 4-point profile-face
  regression**. That is the wrong trade for a family album full of candid side-on shots, unless
  commercial shipping forces it.
- **SFace is permissively licensed but not an upgrade**: 99.40 LFW in OpenCV's own eval, i.e. no
  better than buffalo_s and trained on a smaller corpus. Do not "upgrade" to it.
- **EdgeFace** is the interesting small-model option: 1.77M params, IJB-C 94.85, and it was ranked
  top for verification among EFaR 2023 submissions (with RFW bias, XQLFW cross-quality and
  TinyFace low-resolution evaluations — the most relevant published robustness suite for us). Use
  it if the budget is a 5 MB model, not if the budget is 20 minutes of background indexing.

### 2.4 Latency budget on a Tensor G4

Estimates, from published FLOPs and mobile measurements. **Measure, do not quote these.**

| Stage | Compute @ input | Est. CPU (XNNPACK) | Est. GPU (fp16) |
|---|---|---|---|
| MobileFaceNet 112² | 0.45 GFLOPs | 2-5 ms | 2-4 ms |
| ArcFace R50 112² | ~6.3 GFLOPs | 25-45 ms | 10-20 ms |
| ArcFace R100 112² | ~12.1 GFLOPs | 50-90 ms | 20-40 ms |
| SCRFD-2.5G 640² | ~2.5-3.3 GFLOPs | 15-30 ms | 8-15 ms |
| SCRFD-10G 640² | ~10 GFLOPs | 50-90 ms | 25-45 ms |

Re-embedding 23k photos (~30k faces): at 40 ms/face that is **20 minutes**; at 90 ms/face,
45 minutes. Detection on the same set adds 6-20 minutes. This is a background-index-scale job, not
an interactive one — which is the entire feasibility argument for R50 over MobileFaceNet.

**Acceleration reality on Pixel (important, and it changes our plan):**

- There is **no public Tensor TPU delegate for third-party LiteRT apps** on Tensor G4. Google's
  position in the LiteRT tracker is that Pixel TPU support is "coming" via the experimental Tensor
  ML SDK, and that the GPU delegate is the path today.
- **NNAPI is deprecated as of Android 15 and is scheduled for removal starting 2027.** Our
  Cpu/GPU/NNAPI fallback ladder is partly built on a dying API.
- GPU delegate constraints that bite: it must be created and invoked on the same thread; quantised
  models are rejected unless `setQuantizedModelsAllowed(true)`; dynamic shapes and unsupported ops
  silently partition the graph and can be slower than CPU.
- Practical plan: **CPU+XNNPACK default, GPU (fp16, CompiledModel/prefer `litert-gpu`) for the
  bake-off**, drop NNAPI from new code paths. Model choice must not assume an NPU.

### 2.5 Preprocessing contract (where we already lost once)

Every candidate in the shortlist expects: RGB, `(x - 127.5) / 127.5`, 112×112, NCHW for ONNX /
NHWC for LiteRT, 5-point ArcFace template. We already shipped a silent BGR→RGB break that halved
same-person separation (34% of same pairs over 0.57, 5.7% of different pairs over it). Rules:

1. Pin channel order and mean/std in the model pack manifest, not in code comments.
2. Assert numerically: embed a known crop with both paths and require cosine ≥ 0.999.
3. A new embedder gets a new producer identity; never mix vectors across identities in one
   distance computation (the clusterer already refuses different-dimension joins — extend that to
   different model ids, not just dimensions, since R50 and AuraFace are both 512-D).

---

## 3. Quality evidence: what is real, what is claimed

### 3.1 Benchmark numbers

| Claim | Value | Source type |
|---|---|---|
| buffalo_s vs buffalo_l, MR-ALL / South Asian | 71.87/73.39 vs 91.25/93.16 | Vendor (InsightFace model zoo) |
| buffalo_l CFP-FP / AgeDB / IJB-C | 99.33 / 98.23 / 97.25 | Vendor, standard protocols |
| AdaFace IR-50 WebFace4M IJB-C | 97.01 TAR@FAR 1e-4 (IJB-B 95.49) | Third-party table (CVLFace/UniFace) |
| AdaFace open-set rejection @τ=0.60, edge device | 91.45% (AdaFace) vs 95.18% (Transformer-ArcFace) vs 77.45% (MagFace) | Peer-reviewed 2026 controlled study |
| Buffalo-L mean verification across LFW/CFP-FP/CPLFW/AgeDB | 0.9045, highest of 5 recognisers in a locked pipeline | 2026 paper (low-tier venue — weak evidence) |
| AuraFace R100 LFW / CFP-FP | 99.65 / 95.19 | Vendor card + independent locked-pipeline 99.56 LFW |
| EdgeFace-S IJB-C / IJB-B | 94.85 / 92.67 | Vendor/paper, EFaR 2023 |
| int8 quantised R100, AgeDB | 98.33 → 98.13 (real-data fine-tune) / 97.95 (synthetic) | QuantFace paper |
| int8 FaceNet512, TAR@FAR 1e-4 | 58% → 50% | NXP model zoo measurement |

### 3.2 The behaviours we actually care about

Ranked by relevance to a phone gallery, with the honest state of the evidence:

1. **Cross-age** (the same person over 10-20 years). CALFW / AgeDB-30 are the proxies. InsightFace
   reports AgeDB-30 96.58 (buffalo_s) → 98.23 (buffalo_l); AdaFace paper is explicitly motivated
   by age-invariant quality. **No public benchmark covers "family photos of the same person from
   age 5 to 45"**, which is the actual case. This must be measured locally.
2. **Profile / non-frontal.** CFP-FP: 98.00 → 99.33 (buffalo_l); AuraFace 95.19. Profile is the
   single best discriminator between the options, and the reason I would not choose AuraFace for a
   candid-heavy library.
3. **Low light and motion blur.** No standard benchmark. AdaFace is the only candidate whose
   *training objective* targets this (feature norm as a quality proxy, adaptive margin), and the
   2026 edge study supports better open-set behaviour on degraded input. Treat as
   well-motivated-but-unmeasured-for-us.
4. **Occlusion (masks, hands, hair).** MFR benchmarks exist; the 2026 edge study is the closest
   to our setting and favours AdaFace over MagFace strongly. Still not our data.
5. **Small faces in group photos.** WIDER hard AP is the only reliable proxy; SCRFD-2.5G/10G
   dominate YuNet there.

### 3.3 Demographic coverage — flag the bias explicitly

- NIST FRVT Part 3/Part 8: false-match differentials are **much larger than false-non-match
  differentials**, vary by up to a factor of ~720 within-group in the extreme, and are elevated for
  South Asian, West/East African and East Asian faces, and for women. This is a property of
  algorithms trained on skewed data, not of the faces.
- InsightFace's own table shows the same shape: buffalo_s ranges 51.03 (East Asian) to 80.45
  (Caucasian) on its MR benchmark. That 29-point spread is a bias measurement as much as an
  accuracy measurement.
- None of ArcFace/AdaFace/EdgeFace/SFace has been through NIST FRVT. There is **no independent,
  demographic-stratified, phone-gallery-relevant evaluation** of any of them. Anyone who claims
  otherwise is quoting a vendor table or a paper's RFW slice.
- EFaR 2023 is the best available compromise: it evaluated submissions (including EdgeFace) on
  RFW for bias, XQLFW for cross-quality and TinyFace for low resolution — i.e. the three axes we
  care about, on efficient models. EdgeFace-S ranked first for verification in that field.
- For an Indian/South-Asian family library, the relevant directional evidence is the South Asian
  column: buffalo_s 73.39, R50 93.16, R100 93.43. All options improve; R50 captures nearly all of
  the available gain.

---

## 4. Quantisation: what practitioners actually ship

### 4.1 Does int8 hurt embeddings?

Short answer: **fp16 is free, dynamic-range int8 is nearly free, full-int8 depends on the
operating point, and the damage shows up at low FMR, not in top-1 accuracy.**

| Recipe | What it is | Measured effect | Ship? |
|---|---|---|---|
| fp16 weights, fp32 compute | cast only | cosine 0.999956 (AuraFace CoreML), 0.999999 (fp16 safetensors) | **Yes**, it is the GPU default |
| Dynamic-range int8 | int8 weights, float activations | cosine **0.998** mean vs fp32 (AuraFace TFLite); SFace quant LFW 0.9940→0.9932 | **Yes** for CPU; rides the GPU delegate |
| Full int8 w8a8, calibrated | int8 weights + activations | R100 AgeDB 98.33→98.13; ONNX-zoo R100 LFW 99.80 vs 99.77 with 1.78× speedup | Yes **only with our own calibration set** |
| Full int8, no calibration care | default min/max | FaceNet512 TAR@FAR 1e-4 **58%→50%** | No |
| int8 **embedding** storage | quantise the vector | InsightFace claims "accuracy-preserving"; not independently verified | Optional, measure cosine delta |

The NXP FaceNet result is the one to internalise: at FAR 1e-4 the quantised model loses 8 points of
TAR while its headline accuracy barely moves. Our clustering operates in exactly that regime
(false links are catastrophic, missed links are merely annoying). So:

- **Do not certify quantisation on LFW accuracy.** Certify on our own same/different score
  distributions at the operating FMR: report TAR@FMR=1e-3 and EER before/after.
- **Recalibrate after quantising.** The embedding field shifts slightly; a threshold tuned on fp32
  is not valid on int8. This is the same class of mistake as the BGR/RGB break.
- Prefer **fp16 on GPU** and **dynamic-range int8 on CPU**; skip full-int8 unless the speedup is
  needed and a calibration set of ~200-500 real crops is available.

### 4.2 Conversion pitfalls (LiteRT / ONNX)

1. **NCHW → NHWC.** `onnx2tf` handles ArcFace/AdaFace fine (the AuraFace TFLite conversion is
   exactly this, batch fixed to 1). Verify output parity, not just that it loads.
2. **Dynamic shapes.** ArcFace graphs are usually exported with a dynamic batch. Fix batch=1 and
   a static 112×112 before conversion or the delegates will bail out. Conversely YuNet ships a
   *fixed* input in the Zoo build; OpenCV 5 / ORT need dynamic dims for variable sizes — that
   mismatch is a known issue, and it is why our square-stretch hack exists.
3. **5-point alignment is not part of the model.** Every ONNX face pack assumes an already-aligned
   crop. If the conversion pipeline resizes a bbox instead of warping landmarks, accuracy silently
   collapses and every downstream benchmark lies.
4. **Colour and normalisation.** `(x-127.5)/127.5`, RGB. Some community ONNX exports are BGR
   (the AdaFace ONNX card explicitly documents BGR). Check the card, then assert parity.
5. **GPU delegate + quantised model** requires `setQuantizedModelsAllowed(true)`; the delegate is
   thread-affine; unsupported ops get partitioned and can make things slower.
6. **NNAPI**: deprecated (Android 15) and slated for removal from 2027. Do not add new NNAPI
   paths; migrate to GPU/CompiledModel or CPU.
7. **Pixel TPU**: no public delegate for Tensor G4. Budget for CPU/GPU only.

---

## 5. Clustering at 20-50k faces

### 5.1 The arithmetic that decides the design

- 30k faces, k=20 neighbours → ~600k directed neighbour checks (≈300k undirected pairs).
- A per-pair false-match rate of 1e-3 (a plausible operating point for a 512-D ArcFace space at a
  permissive threshold) predicts **~300 false edges**. Spread over ~2k identities, that is
  hundreds of poisoned links, and every one of them is a merge waiting to happen.
- Under **single-link** clustering, one false edge between two people merges their entire clusters.
  A handful of bad edges is enough to produce the "different people merged" symptom, and the damage
  is not recoverable by lowering the threshold afterwards.
- Under **average-link / label propagation on a mutual-kNN graph**, a false edge needs corroboration
  to move a cluster boundary. This is the structural fix.

Independent support: Otto, Wang & Jain (TPAMI 2018) report that applying hierarchical clustering
directly "formed large impure clusters early on in the process, leading to poor results overall",
which is why they use approximate rank-order clustering (F=0.87 on LFW, dropping to 0.27 once 123M
distractors are added — scale destroys naive methods).

### 5.2 Options compared

| Method | Behaviour at 30k | Chaining risk | Evidence | Verdict |
|---|---|---|---|---|
| Online nearest-centroid (current) | O(n·clusters), trivial | Low (by design) | Splits by construction; no repair pass | Keep for incremental assignment only |
| DBSCAN / kNN-DBSCAN | needs eps + minPts; density-sensitive | Medium (core-point reachability) | Immich ships a DBSCAN derivative at scale | Good with density gate |
| HDBSCAN | auto density, marks noise | Low | Sends sparse identities to noise (coverage <1 in the LFW-80 grid) | Good for outliers, bad for "person seen 3 times" |
| **Chinese Whispers** | linear, no k, robust | Medium | Chosen over DBSCAN by an independent practitioner comparison (more accurate, fewer knobs); 53.9 F at 584K with weak features | **Good default** |
| **Agglomerative average-link on mutual kNN** | O(n²) worst, fine sparse | **Low** | Standard practice; FastHAC variants used at scale | **Good default** |
| Rank-order | needs NN lists; strong on distractors | Low | F=0.87 LFW, 0.27 with distractors | Good, more code |
| k-reciprocal re-ranking | O(n·k) preprocess | Neutral | +~10% mAP in person re-ID; **no face-clustering evidence found** | Optional experiment, do not ship blind |
| GCN / learned clusterers (GCN-V/E, Infomap) | needs training/infra | Low | Big wins at 584K (F 53.9 → 94.0) | Out of scope on-device |

The honest read: on well-separated identities, DBSCAN, HDBSCAN, Chinese Whispers and agglomerative
all score ARI 0.998-0.999 — **the algorithm is not the differentiator**. Graph hygiene (mutual kNN,
hard floor, no single-link), the embedder, and the quality gate are. Algorithm choice becomes
decisive only at 100k+ scale or with weak features, which is not us.

### 5.3 Recommended shape

```
quality gate (hard floor)
  → mutual kNN graph, k=20-30, edge iff cos ≥ t_floor (start 0.45)
  → average-link agglomeration (or Chinese Whispers, 20 iters) with
      - cannot-link as hard constraint
      - must-link as pinned person set (survives re-cluster)
  → cluster repair pass: merge A,B only if
      medoid(A)·medoid(B) ≥ t_merge  AND  ≥3 of top-5 cross pairs ≥ t_merge
  → incremental: new face → nearest medoid of top-8 exemplars, not raw centroid
```

Design details that are cheap and fix real symptoms:

- **Nearest *medoid*, not centroid, for assignment.** A centroid drifts toward whichever pose is
  most common and becomes a blurry average that matches nobody well. Keep 8-24 exemplars per
  person and score against the best one (the current `STRONG_EXEMPLAR_THRESHOLD` idea, generalised).
- **Centroid for matching, medoid for display.** Evidence is split: for template matching, complex
  clusters are better represented by a (quality-weighted) centroid; for the visible cover photo, a
  medoid is better because it is a real, sharp, frontal face. Do both, for their respective jobs.
- **Two-threshold merge with corroboration** prevents the "duplicates" and "merged people" pair of
  symptoms from being traded against each other. A single global threshold cannot satisfy both, and
  that is exactly what Immich's tuning guide dances around.
- **Never re-cluster across model identities.** Different model id ⇒ separate graph. Enforce it in
  the constraint join, not just on dimension.

### 5.4 Calibrating the threshold from data (the part we have never done)

1. Build a pair set from the library: ~200-400 same-person pairs (same identity, different photo,
   deliberately spanning years/lighting/pose) and 2,000-5,000 different-person pairs.
2. Score all pairs, plot the two distributions. Report **EER**, **TAR@FMR=1e-3**, **TAR@FMR=1e-4**,
   and the overlap region.
3. Choose the operating threshold at a target FMR with margin — not at the midpoint, and not at
   "the max we observed" as we did last time.
4. Convert per-pair FMR into cluster risk: `expected_false_edges ≈ pairs_examined × FMR`. If that
   number is not ≪ number_of_identities, raise the threshold or require corroboration.
5. Re-run steps 1-4 per model id, per quantisation, per preprocessing change. Store the pair set
   (embeddings + labels, no images) as a fixture so this is a 30-second check, not a project.
6. For the people who matter (family), hand-check a 200-face labelled slice and report pairwise
   precision/recall. That is the number the user actually feels.

---

## 6. Face quality gating

We already store `quality`, `sizePx`, `frontal`, `sharp`, `occluded`. The gap is that quality is a
*weight*, not a *gate*, and the cover face is chosen by heuristic.

**Hard gate (face never starts or joins a person):**

| Signal | Rule of thumb | Why |
|---|---|---|
| Face width after alignment | < ~48 px | Below this, the 112 warp is upsampling noise |
| Detection score | < 0.6 | YuNet/SCRFD low-score boxes are usually background faces |
| Landmark sanity | eye distance / bbox width outside 0.15-0.45 | Catches bad warps before they poison a cluster |
| Estimated yaw | > ~35-40° from 5-point geometry | Profile crops are the main false-merge source; store, do not cluster |
| Blur | Laplacian variance in the bottom quartile of the library | Motion blur is the dominant defect in phone photos |

**Soft quality (weight, best-N, cover selection):**

- Weighted centroid: weight by quality clamped to 0.1-1.0 (already the design).
- Best-N: keep the top 8-12 faces per person by quality for matching and display; do not let a
  300-face person accumulate 300 mediocre exemplars.
- Cover: medoid among the top-quality quartile, preferring frontal + sharp + recent. This is a
  visible-quality issue as much as a matching one; the WACV 2023 profile-image work found a learned
  filter over quality features beat raw quality scores for "which face is a good headshot".
- Learned FIQA (CR-FIQA, SER-FIQ) is **not worth shipping**: CR-FIQA is the best performer in
  independent comparisons but needs a second network, and SER-FIQ needs multiple stochastic
  forward passes through the embedder. Our cheap geometric signals cover 80% of the value.

Important asymmetry: a false *gate* (dropping a good face) costs a split; a false *accept* costs a
merge. Given the user's complaint set, gate the obvious junk and keep everything else.

---

## 7. Shortlist, ranked by (quality gain × feasibility) / effort

Scores are my judgement on a 1-5 scale, shown so the ranking is auditable.

| # | Stack | Detector | Embedder | Gain over today | Effort | Score |
|---|---|---|---|---|---|---|
| **1** | **Balanced** | SCRFD-2.5G_KPS | ArcFace R50 (buffalo_l `w600k_r50`), fp16 | +19.4 MR-ALL, +19.8 South Asian, +1.3 CFP-FP; same 512-D, same alignment | M | **4.4** |
| **2** | **Minimum** | YuNet, aspect-correct, tiled | ArcFace R50 (same as above) | Nearly all of #1's embedder gain, without the detector change | S | **4.0** |
| **3** | **Best** | SCRFD-10G_KPS (small-face retry) | AdaFace IR-50 WebFace4M, fp16 | #1 plus low-quality/occlusion margin; best open-set on degraded input | L | **3.1** |
| 4 | Licence-clean | YuNet or SCRFD-2.5G | AuraFace R100 (Apache-2.0) | +~MR-ALL vs buffalo_s but **−4 CFP-FP** vs R50; 260 MB | M | 2.3 |
| 5 | Tiny/permissive | YuNet | EdgeFace-S / SFace | Small, permissive, but ≤ buffalo_l and below R50 | S | 1.8 |

### 7.1 Stack #1 — Balanced (recommended)

| Item | Value |
|---|---|
| Detector | SCRFD-2.5G_KPS ONNX (`scrfd_2.5g_bnkps.onnx` in the community packs), 640×640, 5 landmarks |
| Detector size | ~3.3 MB fp32 (0.82 M params); ~0.9 MB dynamic-int8 |
| Detector licence | code MIT, **weights non-commercial research only** |
| Align | existing 5-point similarity warp, 112×112, RGB, `(x-127.5)/127.5` |
| Embedder | `w600k_r50.onnx` from `buffalo_l`, 174 MB fp32, 512-D |
| Embedder licence | non-commercial research only (contact `recognition-oss-pack@insightface.ai` for commercial) |
| Conversion | ONNX → `onnx2tf` (NCHW→NHWC, batch 1) → LiteRT fp16; or ONNX Runtime Mobile directly |
| Runtime | CPU+XNNPACK default; GPU fp16 for the bake-off; no NNAPI dependency |
| Est. cost | 15-30 ms detect + 25-45 ms embed per face (CPU) ⇒ ~30-45 min for 30k faces |
| Delivery | model pack download, not in the APK: 174 MB fp32 or ~87 MB fp16 for R50 (+3.3 MB detector). Current pack is 16-24 MB, so this is a visible one-time download and a storage decision. |
| Storage | unchanged (512 × float32 = 2 KB/face, ~60 MB at 30k) |

Expected gain, stated honestly: **the embedder swap is the only change with published evidence of
a double-digit improvement for exactly our demographic and quality profile.** The detector swap is
a smaller, well-evidenced recall/crop-quality improvement (WIDER hard 0.750 → 0.771, plus fewer
missed small faces). Neither is a claim about *our* library; §9 is what converts them into one.

### 7.2 Stack #2 — Minimum (if we want one change, one afternoon)

Keep YuNet. Stop square-stretching it (letterbox to 640×640 preserving aspect, or tile into 2×2
for group photos). Swap only the embedder to `w600k_r50`. Recalibrate. If the labelled-set result
is within noise of the full stack, we saved the detector integration entirely.

### 7.3 Stack #3 — Best

SCRFD-10G_KPS as a second pass only when the 2.5G pass finds ≥3 faces or a face < 64 px; AdaFace
IR-50 as the embedder. AdaFace's integration risk is real (PyTorch checkpoint, community ONNX,
WebFace4M terms, BGR-vs-RGB conventions per export) and its advantage is concentrated in the
low-quality regime we cannot yet measure — while it gives back ~2 points on AgeDB cross-age.
Do it after #1 ships and the pair fixture exists, and only if the library's blur/profile share is
high, so the decision is measured rather than argued.

---

## 8. Staged migration plan

**Guiding rule: the user's named people and merge decisions are the most valuable data in the
app.** Model upgrades must never destroy them.

### Stage 0 — Make the current state measurable (no model change)

1. Freeze a labelled pair fixture: ~40 identities, ~400-600 faces, spanning years and lighting,
   stored as `(faceId, personId, embedding, quality)` plus a pair list. No images leave the phone.
2. Add a one-off calibration report: same/different distributions, EER, TAR@FMR 1e-3/1e-4, and
   expected false edges for the current thresholds. This alone tells us whether 0.57 is even the
   right ballpark and gives the rollback baseline.
3. Fix the detector input geometry (letterbox/tile). This changes crops, so it is a producer bump
   even without a model change — do it *now*, so the embedder swap is measured against a correct
   baseline.

### Stage 1 — Embedder swap, shadow mode

4. Bump producer to e.g. `faces.scrfd2.5g-arcface_r50@2026-11`.
5. Add a model id (not just dimension) to the face identity/constraint join. Two 512-D spaces must
   never be compared.
6. Re-embed in the background under the new identity. **Do not delete old vectors yet.** Keep
   `faces.embedding` plus a shadow column/table for the previous identity (or rely on re-derivable
   blobs), so a bad rollback costs a re-index, not the library.
7. Re-cluster from scratch into a *new* generation of `face_clusters`; keep the live clusters
   readable throughout.

### Stage 2 — Cut over with constraints preserved

8. Re-apply `face_constraints`: must-link pins a face to a person across generations; cannot-link
   forbids it. This is what makes the upgrade non-destructive, and the schema already supports it —
   the work is making the re-cluster honour constraints loaded from the *previous* generation, not
   just the current one.
9. Promote the new generation. Keep a **single-step undo** (snapshot of person↔face assignments +
   cluster keys). Undo must restore names, merges and covers, not just groupings.
10. Never port a threshold. Each (model id, quantisation, preprocessing) tuple gets its own
    calibrated constants, persisted alongside the producer id.

### Stage 3 — Clustering upgrade

11. Replace greedy single-link assignment in the maintenance path with the mutual-kNN +
    average-link/Chinese Whispers pass; keep the online clusterer for incremental ingest, but make
    it score against exemplars and treat "new cluster" as a proposal.
12. Add the corroborated duplicate merge (medoid + ≥3-of-5) and the ambiguity band → review queue.
13. Add the quality gate and the medoid cover selection.
14. Optional experiment, gated: k-reciprocal re-ranking. Only ship if the pair fixture improves.

### Stage 4 — Recalibrate and verify

15. Re-run Stage 0's report on the new stack. Ship only if TAR@FMR=1e-3 improves and expected false
    edges drop; otherwise the clustering change, not the model, was the win — record that.
16. Device gate: CPU vs GPU fp16 parity (cosine ≥ 0.999 per face), latency, and a 30-minute
    background run. No speedup claim without the bake-off (existing rule, still right).

### Rollback

- Model: revert producer id, re-embed lazily; constraints are untouched.
- Clustering: restore the generation snapshot; names/covers/merges come back with it.
- Never migrate in place without a snapshot written first.

---

## 9. What we cannot know without a labelled set

This section is deliberately blunt. Every number above is either vendor-reported or from someone
else's dataset.

1. **The actual TAR at our operating FMR.** Without same/different distributions from *this*
   library, the threshold is a guess — which is how 0.57 happened.
2. **Whether the split/merge symptom is embedder, detector or clusterer.** Plausible splits: weak
   embedder (likely), bad crops (likely), greedy no-repair clustering (certain contributory). The
   pair fixture distinguishes them; argument cannot.
3. **Whether South-Asian MR numbers transfer to this family.** Vendor MR data is not this library:
   different cameras, ages, and a decade of phone JPEG pipelines.
4. **How much of the library is profile / motion-blurred / low-light.** That ratio decides whether
   AdaFace's low-quality advantage is worth its integration cost.
5. **The real face-per-photo distribution.** 23k photos could be 25k faces or 60k. It changes both
   indexing time and the false-edge arithmetic.
6. **Whether int8 costs us anything at our FMR.** Published evidence says the damage is at low FMR;
   ours is low FMR. Must be measured, not assumed.
7. **Age span per identity.** If a parent appears from 1995 to 2026, CALFW-style behaviour dominates
   everything else and no benchmark we have covers it.
8. **Whether duplicate *photos* (bursts, re-saves, WhatsApp copies) are inflating clusters.** If
   the same frame is embedded 6 times, centroid drift and false confidence follow. Needs a
   perceptual-hash/EXIF pass, which is a separate (cheap) win.
9. **Ground truth for "different people who look alike"** — siblings, twins, parent/child. These
   are the merges users notice most and the ones benchmarks undersample.
10. **Any NIST-style assurance.** None of these models is in FRVT. Our evidence ceiling is
    "published academic protocols + vendor tables + our own few hundred labelled faces".

---

## 10. The cheapest experiment that proves the upgrade is worth it

**One Python script, no app change, no new model on device.**

1. Take 300-500 photos from the library that contain the ~20-40 people the user actually cares
   about. Re-detect with the *current* YuNet settings and with SCRFD-2.5G; label the faces once
   (person id per face) — 1-2 hours of work, the only irreducible cost.
2. Embed the same aligned crops with three models: `buffalo_s` (baseline), `w600k_r50`,
   `glintr100` (antelopev2 R100) or AuraFace R100 if the licence matters. Same 112×112 RGB
   `(x-127.5)/127.5` contract.
3. Report, per model: same/different score histograms, **EER**, **TAR@FMR=1e-3**, **TAR@FMR=1e-4**,
   and the expected false-edge count at 30k faces. Also report the detector's per-face recall and
   the fraction of faces whose 5-point warp passes the sanity gate.
4. Decision rule, written down *before* running it: ship the upgrade only if TAR@FMR=1e-3 improves
   by ≥5 points **and** expected false edges fall by ≥2×. Otherwise the remaining problem is
   crops + clustering, and we spend the effort there.

Why this is the cheapest sufficient experiment: it reuses `ml/scripts/bench_detection.py` and the
existing model registry, needs no Gradle, no device, and no schema change; it produces the pair
fixture that Stage 0 needs anyway; and it separates "model is weak" from "our pipeline is weak" —
which is the only question that has been blocking this decision.

A useful null result is also a win: if buffalo_s and R50 separate equally well on *our* crops, then
every future hour belongs in alignment, quality gating and clustering, and we should stop shopping
for embedders.

---

## 11. Sources

**Models, licences, official numbers**

- InsightFace model zoo (pack table, buffalo_s vs buffalo_l MR/racial/LFW/CFP-FP/AgeDB/IJB-C; MFN 450 MFLOPs, 13 MB) — <https://github.com/deepinsight/insightface/blob/master/model_zoo/README.md>
- InsightFace licence statement (code MIT, weights non-commercial; 2025-11-24 commercial-licensing contact) — <https://github.com/deepinsight/insightface>
- InsightFace commercial licensing page — <https://www.insightface.ai/>
- SCRFD README (params, FLOPs, WIDER AP incl. 2.5G_KPS / 10G_KPS) — <https://github.com/deepinsight/insightface/tree/master/detection/scrfd>
- SCRFD paper (WIDER hard distribution, AP 77.87) — <https://arxiv.org/abs/2105.04714>
- YuNet README (MIT, 0.8844/0.8656/0.7503, int8 block-quant variant) — <https://github.com/opencv/opencv_zoo/blob/main/models/face_detection_yunet/README.md>
- YuNet paper (75,856 params, 81.1 hard AP, 1.6 ms @320 on i7-12700K) — <https://link.springer.com/article/10.1007/s11633-023-1423-y>
- SFace README (Apache-2.0, 0.9940 / quant 0.9932) — <https://github.com/opencv/opencv_zoo/blob/main/models/face_recognition_sface/README.md>
- AdaFace repo (MIT code, benchmark table) — <https://github.com/mk-minchul/AdaFace>
- AdaFace IR-50 MS1MV2 ONNX card (BGR + `(x-127.5)/127.5`, dataset-terms caveat) — <https://huggingface.co/globalnebula/adaface-ir50-ms1mv2-onnx>
- UniFace AdaFace model table (IR-18/IR-50/IR-101 IJB-B/C TAR@FAR 0.01%) and licence matrix — <https://yakhyo.github.io/uniface/modules/recognition> , <https://yakhyo.github.io/uniface/license-attribution>
- UniFace model-selection write-up (EdgeFace XXS ~5 MB; BlazeFace cannot feed recognition; detector choice moves scores ~0.01) — <https://yakhyo.github.io/blog/2026/09/face-recognition-adaface-arcface-edgeface>
- AuraFace-v1 (Apache-2.0, LFW 99.65 / CFP-FP 95.19 / AgeDB 96.10 / CALFW 94.70 / CPLFW 90.93) — <https://huggingface.co/fal/AuraFace-v1>
- AuraFace TFLite dynamic-range int8, cosine 0.998 vs fp32 — <https://huggingface.co/eungsang/auraface-v1-tflite>
- AuraFace CoreML fp16, cosine 0.999956 — <https://huggingface.co/RuiSumida/AuraFace-v1-CoreML>
- Locked-pipeline measurement: YuNet+AuraFace 99.56% LFW vs buffalo_l 99.83%, score medians 0.60/0.06 — <https://huggingface.co/nynxz/Zentrainer>
- AuraFace swap PoC with recalibration warning (threshold ~0.35, thinner margin, 260 MB cost) — <https://github.com/silviosotel/teko-verify/blob/master/docs/specs/auraface-poc.md>
- EdgeFace paper (variants, 1.77M params, LFW 99.73 / IJB-B 92.67 / IJB-C 94.85) — <https://publications.idiap.ch/attachments/papers/2024/George_IEEETBIOM_2024.pdf>
- EFaR 2023 (bias/RFW, XQLFW, TinyFace evaluation of efficient models; EdgeFace-S top verification) — <https://arxiv.org/abs/2308.04168>
- GhostFaceNets (0.99-1.1M params, 439 MFLOPs, 4 MB, 99.55% LFW) — <https://github.com/HamadYA/GhostFaceNets>

**Why identity ≠ retrieval**

- EmbeddingGemma-300m model card ("Input: text string", retrieval/classification/clustering intended use, MTEB) — <https://huggingface.co/google/embeddinggemma-300m>
- MLLM face-recognition benchmark (LLaVA-v1.5-7B 50.00% on LFW/CFP-FP/AgeDB/CALFW/CPLFW vs IResNet-50+AdaFace 99.83/98.27/98.28/95.45/92.08) — <https://arxiv.org/pdf/2510.14866>
- ArcFace paper (margin-based identity supervision) — <https://arxiv.org/abs/1801.07698>
- AdaFace paper (quality-adaptive margin, low-quality focus) — <https://arxiv.org/abs/2204.00964>

**Quantisation**

- LiteRT post-training quantisation (dynamic-range vs full-int8 vs fp16, delegate support) — <https://developers.google.com/edge/litert/conversion/tensorflow/quantization/post_training_quantization>
- LiteRT accuracy-safe quantisation recipes (fp16 free; dynamic int8 for encoders; weight-only when embeddings degrade; host emulation is pessimistic) — <https://github.com/google-ai-edge/litert-samples/blob/main/skills/accuracy-safe-quantization/SKILL.md>
- QuantFace (w8a8 AgeDB 98.33 → 98.13/97.95; w6a6 much worse) — <https://arxiv.org/abs/2206.10526>
- ONNX Model Zoo ArcFace R100 int8 (LFW 99.80 vs 99.77, 1.78× speedup) — <https://huggingface.co/onnxmodelzoo/arcfaceresnet100-11-int8>
- NXP FaceNet512 int8 (TAR@FAR 1e-4 58% → 50%) — <https://github.com/NXP/eiq-model-zoo/blob/main/tasks/vision/face-recognition/facenet512/README.md>
- Ef-QuantFace (small-data w8a8, IJB-C 96.15%) — <https://arxiv.org/abs/2402.18163>
- LiteRT GPU delegate API constraints (thread affinity, quantised models) — <https://developers.google.com/edge/litert/android/gpu>

**Android acceleration reality**

- No public Tensor TPU delegate for Pixel (G2/G3/G4); GPU delegate is the path — <https://github.com/google-ai-edge/LiteRT/issues/969>
- Play Services LiteRT exposes only GPU + XNNPACK; NNAPI deprecated, Tensor delegate "coming" — <https://github.com/google-ai-edge/LiteRT/issues/3936>
- Tensor compiler plugin status ("coming soon", Tensor ML SDK) — <https://github.com/google-ai-edge/LiteRT/issues/6501>
- LiteRT in Play Services, CompiledModel GPU ~1.4× legacy delegate, NNAPI removal from 2027 — <http://developers.googleblog.com/smaller-apps-and-faster-gpu-inference-with-litert-in-google-play-services>
- MobileFaceNet 112×112 at 24 ms on Snapdragon 820 CPU (2016 reference point for the FLOP scaling) — <https://arxiv.org/abs/1804.07573>

**Clustering**

- Otto, Wang, Jain, *Clustering Millions of Faces by Identity* (direct hierarchical clustering forms impure clusters early; F=0.87 LFW → 0.27 with 123M distractors) — <https://arxiv.org/abs/1604.00989>
- Immich facial recognition (DBSCAN-derived, core points / min recognised faces, 0.3-0.7 distance band) — <https://docs.immich.app/features/facial-recognition>
- Immich better-clusters guide (progressive min-faces 20 → 10 → 3 on large libraries) — <https://immich.app/docs/guides/better-facial-clusters>
- Reproducible LFW-80 clustering comparison (DBSCAN 0.999, HDBSCAN 0.999 @90% coverage, Chinese Whispers 0.998, agglomerative 0.998; honest framing of the easy regime) — <https://github.com/ritvikmaini/face-embedding-clustering>
- Infomap / CW / DBSCAN at 584K (CW F=53.9 vs Infomap 93.98) — <https://github.com/xiaoxiong74/face-cluster-by-infomap>
- Chinese Whispers vs DBSCAN practitioner comparison (CW more accurate, less hyperparameter-sensitive) — <https://medium.com/pythons-gurus/clustering-faces-with-python-aef799514cd8>
- k-reciprocal re-ranking (CVPR'17, +~10% mAP in re-ID) — <https://arxiv.org/abs/1701.08398>
- Product-scale field notes (DSFD + InsightFace + DBSCAN; 60% of optimisation time on detection recall; "threshold found empirically on labelled libraries") — <https://www.venkatasubramaniansrinivasan.com/blog/computer-vision-photo-retention>
- HN: self-hosted photo library thread (Immich/PhotoPrism/Ente clustering experience; PhotoPrism slows at a few thousand tagged faces) — <https://news.ycombinator.com/item?id=44426233>
- Nextcloud Recognize cluster-quality thread (28% of detected faces clustered; dlib/children failure mode) — <https://github.com/nextcloud/recognize/discussions/754>

**Quality assessment**

- SER-FIQ (unsupervised, stochastic embedding robustness) — <https://openaccess.thecvf.com/content_CVPR_2020/papers/Terhorst_SER-FIQ_Unsupervised_Estimation_of_Face_Image_Quality_Based_on_Stochastic_CVPR_2020_paper.pdf>
- CR-FIQA (best FIQA in independent comparisons; needs a second network) — <https://openaccess.thecvf.com/content/CVPR2023/papers/Boutros_CR-FIQA_Face_Image_Quality_Assessment_by_Learning_Sample_Relative_Classifiability_CVPR_2023_paper.pdf>
- Bias in FIQA (EUSIPCO 2022) — <https://eurasip.org/Proceedings/Eusipco/Eusipco2022/pdfs/0001037.pdf>
- Representative-face selection for profile images (WACV 2023 workshop; learned filter beats raw quality score) — <https://openaccess.thecvf.com/content/WACV2023W/WVAQ/papers/Pandya_Face_Image_Quality_for_Actor_Profile_Image_Curation_WACVW_2023_paper.pdf>
- Centroid vs medoid vs weighted centroid as templates (mixed results; centroid/weighted centroid better for complex clusters, medoid better for outliers) — <https://www.scitepress.org/papers/2014/49063/49063.pdf> , <https://pmc.ncbi.nlm.nih.gov/articles/PMC10422394>

**Bias**

- NIST FRVT Part 3: Demographic Effects (false-positive differentials up to ~10-100×; South Asian elevated) — <https://nvlpubs.nist.gov/nistpubs/ir/2019/NIST.IR.8280.pdf>
- NIST FRVT Part 8: Summarizing Demographic Differentials (720× spread; FP ≫ FN) — <https://pages.nist.gov/frvt/reports/demographics/nistir_8429.pdf>
- NIST FRTE demographics hub (updated 2025-03-05) — <https://pages.nist.gov/frvt/html/frvt_demographics.html>
- Review of demographic bias in face recognition (Idiap RR 01-2025) — <https://publications.idiap.ch/attachments/reports/2025/Kotwal_Idiap-RR-01-2025.pdf>
- Synthetic-data accuracy/bias study (high LFW ≠ high IJB-B/C; RFW bias) — <https://arxiv.org/pdf/2507.20782>
- CounterFace (AdaFace most robust of the open models to counterfactual attributes; ArcFace/FaceNet older and weaker) — <https://arxiv.org/pdf/2407.13922>

**Edge / low-quality behaviour**

- *Real-Time Occluded and Open-Set Face Recognition on Edge Devices* (AdaFace vs MagFace vs Transformer-ArcFace, 480 ms on Raspberry Pi, open-set rejection 91.45 / 77.45 / 95.18 at τ=0.60) — <https://www.techscience.com/cmc/online/detail/28908>
- FaceBench locked-pipeline comparison (Buffalo-L highest mean verification 0.9045; AdaFace/MagFace faster but weaker on hard pose) — <https://cspub-ijcisim.org/index.php/ijcisim/article/view/5120>
- AQUAFace (age-invariant quality-adaptive FR, CALFW/CPLFW/TinyFace SOTA; South-Asian-relevant dataset work) — <https://ojs.aaai.org/index.php/AAAI/article/download/32165/34320>

# 04 — Failures: what is already dead

Read before trying anything. Every row is a thing that has been tried, believed, or shipped, and the
reason it will waste your week. **Deleting a wrong claim is how it gets made again.**

Four kinds, because they need different responses:

- **bug** — shipped and fixed. Write or keep a regression test; do not "simplify" it back.
- **dead end** — measured or structurally impossible. Do not retry; no test needed.
- **wrong conclusion** — the belief was corrected, the evidence stands. Read the evidence before
  re-deriving the belief.
- **debt** — deliberate and still in the code. Fix it when its feature lands, not before.

| Claim | Why it looked right | Evidence that killed it | Do instead |
|---|---|---|---|
| **`wrong`** — cosine parity ≥ 0.999 is a valid gate | Two backends of one model on one map should agree; CPU↔GPU cosines were 0.996–0.997 | It blocked a configuration whose ranking was identical, and never caught one whose ranking was not. Cosine measures coordinate distance, not retrieval | Gate on **retrieval agreement**: mean top-10 ≥ 0.90, min ≥ 0.80, Spearman ≥ 0.80, corpus ≫ k |
| **`wrong`** — the replacement gate was fine too, because top-10 overlap was 1.000 | 24 queries, 10 assets, every query returned 1.000 | With 10 assets and k = 10 the metric cannot return anything else; it also "passed" a knowingly mixed space | Never gate where `k ≥ corpus size`. Use recall@k with distractors, and check a negative control |
| **`wrong`** — GPU peak is 1.03 GB, so GPU is cheap | In-app 100 ms `smaps_rollup` sampler reported a steady figure | External `dumpsys`: **4.10 GiB** FP32, **2.77 GiB** fp16. The sampler serialises on `mmap_lock` and misses open-time transients | Peak = number **plus stage label**, sampled externally. In-app sampling is for steady state only |
| **`wrong`** — 552 MB native heap is CPU+GPU duplicated weights | The number was large and duplication is the obvious story | Native heap was 340–440 MB; the real cost is scratch/prepack during open, not copies | Attribute before explaining. No code change followed, and none was needed |
| **`dead end`** — batching improves throughput | `computeEmbeddingBatch(List<List<InputData>>)` exists and looks like a throughput API | It is a `for` loop at both layers. No batch dimension, no parallel hardware path, no per-invoke setup to amortise | One engine, one image per call. Amortise *our* work (decode, commits, fsync), never the model's |
| **`bug`** — pass N inputs to `computeEmbedding` to save calls | The API accepts a list; "N inputs, N vectors" is the natural reading | It returns **one joint vector** over all inputs. Every photo would have been indexed as a blend of itself and its neighbour | Single-input is structural now. Enforce it at the call site type, not in review |
| **`dead end`** — a mixed backend split (CPU text / GPU image, or any mixed space) is a free optimisation | Measured recall@5 was 0.95 (fp16) and 0.975 (fp32); every loss was a boundary move to rank 6–7 | That is enough to forbid it and far too small to *notice* in product. The role split scored 0.933 mean, **0.600 min** — `menu` lost two of five | One pinned, tagged space per corpus; `SPACE_UNDO`, never mix. "Small enough not to matter" is the failure mode |
| **`dead end`** — a quantised artifact is the shortcut around the 388 MB bundle | 141 public quants; GGUF is 168 MB; 0.3B files everywhere | Text GGUFs are the 270M backbone; vision lives in a separate `mmproj` (529 MB Q8). MLX/CoreML are Apple-only. No published Android evidence of vision via llama.cpp/ORT. Any foreign encoder is a different space | The official LiteRT `.litertlm` is the only viable multimodal path on this device. See [`appendix/ecosystem-2026-11-15.md`](appendix/ecosystem-2026-11-15.md) §3 |
| **`wrong`** — GPU OCR is a settled negative | Both PP-OCRv6 graphs failed `CompiledModel(Accelerator.GPU)` with explicit FP32: `ocr.det GPU open failed` / `ocr.rec GPU open failed — LiteRtException: Failed to compile model`. It was recorded as a platform conclusion | The failure is graph-level, not family-level. [PP-OCRv5-LiteRT](https://huggingface.co/litert-community/PP-OCRv5-LiteRT) runs **fully on `LITERT_CL`** on a Pixel 8a (777/777 detector and 827/827 recognizer partitions delegated, ~9 ms per graph, live Android sample), and its card documents the Mali fix: the DB head's `ConvTranspose2d` is replaced by `ZeroStuffConvT2d` because **`TRANSPOSE_CONV` is Mali-rejected**. Our PP-OCRv6 detector has the same DB head — **INFERRED, strong**. PP-OCRv6's own card validates GPU on a Galaxy S26 with explicit FP32 and says other GPU families are unvalidated | Keep CPU as the **current default**, not a conclusion. GPU OCR is blocked by the artefact; a re-authored v6 or PP-OCRv5-LiteRT is a trial. Do not claim GPU OCR works — we have not run it. Survey: `docs/research/models/ocr-2026-11-16.md` on `feature/text-copy` |
| **`dead end`** — upgrade to the 740M for video search | 740M is the native video/audio model; 440M "has no video" | Mean-pooling **4 frames through the 440M** matched or beat the 740M's native `<|video|>` path: R@1 1.000 vs 0.929 on 40 candidates (33 stills + 7 clips), 14 queries | Pool frames, keep the model, +0 MB. Revisit only if audio becomes a product requirement |
| **`bug`** — fp16 is a memory win | `activationDataType = null` resolves to FLOAT16 on GPU; it saved ~1.5 GiB at open | The model card forbids it ("NaN or silently degraded embeddings"). We shipped it as the default and produced degraded vectors | **FLOAT32 on GPU, always.** It is not a perf trade-off, it is a correctness requirement |
| **`dead end`** — sweep vision tokens below 70 for speed | 70 is "just a number"; lower must be faster | 70 and 140 are the only signatures in the bundle; a request outside them fails validation rather than degrading | 70 is the floor. Buy speed elsewhere; buy quality at 140 (needs `maxInputLength ≥ 256`) |
| **`wrong`** — the thermal signal is latched, so indexing is blocked by heat | `wait=Thermal` persisted at system thermal 1; the status line repeated it | A per-model **load lock was held across the admission wait**. The thermal status was truthful about *bulk* admission, not about the open | Read the lock graph before blaming a sensor. Never "fix" a latch that is not there |
| **`bug`** — one deadline for load and encode | 2.5 s is a fine search budget | The same deadline cancelled multi-second model loads, so semantic search **never once ran in the foreground** | Residency (load, warm, lease) is separate from encoding. Only encoding gets the deadline |
| **`wrong`** — the 4 GB peaks need a bigger memory budget | Fitting the budget to the peak seemed pragmatic | The peak was an unset `maxInputLength` (every signature loaded), then dtype — not hardware | Fix configuration before arithmetic. A budget sized to an unexplained spike is how a job dies at hour 9 |
| **`bug`** — trust the ledger hint as an upper bound | The hint is the only cheap bound the index exposes | After an aborted migration, `recover(0)` truncated a **1,052-row** index to zero | Verify the hint against the store before using it as a bound. An index that can be silently emptied is worse than a slow one |
| **`bug`** — qualifying a version on a plain upgrade is harmless | Space qualification had run before; upgrades are routine | A plain upgrade re-keyed `embed.image`: 1,034 completed items became 21 and **23,088 were re-queued** — a full CPU re-embed caused by an install | Only a **non-adopted** space may qualify a version. Test upgrade paths, not just fresh installs |
| **`debt`** — store the truncated vector at write time | 256-D was the chosen dimension; storing 768 looked wasteful | It made dimension a **migration** instead of a query-time knob, and blocks testing 512 on a corpus we already have | Store 768, truncate + renormalise at read. 72 MB is 0.02 % of the model file |
| **`dead end`** — drop to 128-D, the card says it suits text | 4× less storage, 6× compression ratio, "best suited to text-only workloads" | MMEB **45.65 vs 59.01** (−22.6 %); image retrieval 54.7 vs 65.8; VisDoc 51.9 vs 70.6; multimodal retrieval 50.7 vs 65.4 | 512-D at int8 is **12 MB total** and keeps 98.9 % of MMEB. 128 only for clustering (81.3 → 79.3) |
| **`wrong`** — a green migration test proves the migration | `CatalogVectorMigrationTest` passed in Robolectric | The real v7→v8 upgrade threw `no such table: main.media_vectors` on a trigger and rolled back | The device is the only honest migration test. Seed the test fixture with the real trigger |
| **`wrong`** — "NPU is out of scope" as a standing statement | True on Tensor G4, where no artifact or compiler exists | Public `_Google_Tensor_G5/G6` bundles exist for this exact model (Pixel 10/11): 49 ms, 125 MB | Say "out of scope on G4". A G5/G6 device is a full re-index, not a drop-in |

Notes the cells cannot carry:

- **Cosine gate.** Retired for a *product* reason: a space that agrees to 0.999 but reorders results is
  worse than one that disagrees and does not. Agreement validates a migration; it cannot choose
  between two new shapes.
- **Top-10 overlap.** The same defect in a different costume — a metric whose maximum is guaranteed is
  always perfect. Keep a negative control in every harness.
- **1.03 GB peak.** Transients recur. Every peak number needs the stage that produced it, or it is a
  measurement of the sampler.
- **Joint vector.** Nothing in the Kotlin docstring warns you. It is the class of API that silently
  produces plausible, wrong vectors — which is why the single input is enforced in the type.
- **740M for video.** The 1.000 vs 0.929 gap is *one query* out of 14, and the appendix calls it not
  established. The decision rests on +97 MB and an unused 300M audio encoder for no measured gain.
- **Vision tokens.** `64` is accepted as `70` by some runtimes and is *not* a third tier. Do not treat
  it as one, and do not report it as a sweep point.
- **Load vs encode.** The fix separated three lifetimes — process residency, engine lease, per-call
  deadline — and that separation is what made the defect impossible to reintroduce.
- **GPU OCR.** The compile failure was real and is kept; only the *conclusion* is retracted. A graph
  that fails `CompiledModel(GPU)` tells you about that graph, not about the GPU family. The v5
  sibling proves the delegate can run a DB-head OCR pipeline once `TRANSPOSE_CONV` is removed; our
  v6 detector still carries it. CPU remains the current default because no GPU-viable v6 artefact
  has been built or run.
- **PP-OCRv6 languages.** The supported set is Simplified Chinese, Traditional Chinese, English,
  Japanese and 46 Latin-script languages — **no Devanagari**. "Multi-script" is an overstatement.
  The planned second head is `devanagari_PP-OCRv5_mobile_rec` (5.6 M params, Apache-2.0), not
  integrated.
- **Card drift.** The PP-OCRv6 card's `examples/android/` link is stale; the live Android sample is
  `samples/litert_model_zoo` in `google-ai-edge/litert-samples`.

Related: retraction history and full evidence in
[`appendix/ledger-2026-11-15.md`](appendix/ledger-2026-11-15.md) §11;
quantisation dead ends in
[`appendix/ecosystem-2026-11-15.md`](appendix/ecosystem-2026-11-15.md) §3.

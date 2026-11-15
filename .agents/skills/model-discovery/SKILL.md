---
name: model-discovery
description: Evaluate and choose on-device models before writing integration code. Use whenever a task needs a model (segmentation, OCR, detection, embedding, depth, matting, speech), when a model is already in the tree and its behaviour is assumed rather than read, or when the user says "check Hugging Face", "what models exist for", "is there a better model", "which one should we use".
version: "1.0"
---

# Model discovery

A model is not a dependency you install; it is a contract you inherit. Every surprise we have paid for
came from assuming a card's summary instead of reading the card: fp16 that silently degrades, a
"video" model that is a different checkpoint, quants that are text-only, a batch API that is a loop.

**Read the card before the code.** Twenty minutes here saves a week.

---

## The pass

Do these five steps, in order. Stop early only when a step disqualifies the model.

### 1. The card, top to bottom

Not the summary — the whole card. Extract, verbatim:

| Field | Why it matters |
|---|---|
| **Modalities** | Text-only vs image vs video vs audio. Check the *variant table*, not the family name |
| **Input sizes** | Discrete signatures. "70 or 140" is a constraint; "up to 140" is a lie |
| **Precision rules** | Search for `float16`, `bf16`, `NaN`. A prohibition is a bug report waiting to happen |
| **Quantisation scheme** | Per-channel int4 QAT is not the same as post-hoc int8; it changes the output |
| **Output shape** | Native dims, truncation support, whether re-normalisation is required |
| **Licence** | Non-commercial weights, AGPL runtimes, gated access |
| **Latency table** | Which device, which backend, which build. A laptop number is not a phone number |
| **Best practices** | Prefixes, sampling rates, task instructions. These are usually where quality hides |
| **Limitations** | The section authors write last and readers skip first |

**Write down the exact strings.** Prefixes, token budgets and dtype rules end up in code and in space
identities. A paraphrase becomes a bug.

### 2. The files tab

- Which artefacts exist: `.litertlm`, `.tflite`, `.onnx`, `.gguf`, `.safetensors`.
- Multiple files usually means **multiple modalities or precisions** — the one you want may be a sibling
  file, not the default.
- Gated? Note the access path; never guess credentials.
- Check the repo's **quantised derivatives**: `?other=base_model:quantized:<repo>`. Look at the param
  count on each: a 0.3B quant of a 0.7B multimodal model is the **text backbone only**, and cannot do
  vision.

### 3. Task pages, paginated

Hugging Face task search is the fastest way to see the field, not just one model:

```
https://huggingface.co/models?pipeline_tag=image-segmentation&library=litert
https://huggingface.co/models?pipeline_tag=image-text-to-text&sort=trending
https://huggingface.co/models?other=base_model:quantized:<org>/<repo>
```

Useful filters: `library=litert|tflite|onnx|gguf`, `other=4-bit`, `sort=trending|downloads|modified`,
and the task's own page for the canonical evaluation metric.

Read **several** candidate cards in parallel, not one at a time. Then build the table in §Recording.

### 4. Real usage, not promises

A card says what the authors intended. Code says what works.

- **GitHub code search** for the model id and for the task (`"<model>" android`), plus the runtime's
  own samples: `google-ai-edge/litert-samples`, `google-ai-edge/gallery`, MediaPipe samples.
- **HF Spaces** using the model — running demos are evidence of feasibility.
- **Issues and discussions** — where the fp16 warnings, the "NaN on GPU" reports, and the unsupported
  platform notes actually live.
- **Official docs** for the runtime, not the model: the delegate's supported ops, the NPU matrix.

If nobody has run it on Android, say so. "No evidence of Android use" is a finding, not a gap to fill
with optimism.

### 5. Decide against our constraints

Our constraints are not generic: 6–12 GB RAM, a G4-class NPU-less SoC, one model resident at a time,
background indexing that must not fight the UI, and a corpus that must never be re-embedded casually.

Score each candidate on: **fits**, **runs on this device**, **has a licence we can ship**, **has an
artefact for our runtime**, **quality evidence**, **integration cost**, **space/migration cost**.

---

## Recording

One table. Every row a link and an evidence class.

```
| Candidate | Task | Params/Size | Artefact | Runtime | Device evidence | Licence | Verdict |
```

Evidence classes — use them literally:

- `DOCUMENTED` — stated in the card or official docs, quoted.
- `MEASURED` — we ran it, with instrument and stage.
- `INFERRED` — reasoned from something adjacent; say what.
- `UNVERIFIED` — plausible, nobody checked.

The verdict is one of **use / trial / no**, and a `no` names the disqualifier.

---

## Red flags

| Flag | What it usually means |
|---|---|
| "Supports video/audio" without a file that accepts it | A different checkpoint in the family |
| Latency table with no device or build type | Marketing number; treat as an upper bound at best |
| A quantised file at a suspiciously round size | The text backbone only |
| No dtype warning, but a tiny activation range | fp16 may be silently wrong; test NaN and norm |
| A "batch" API | Check whether it loops. Ours did |
| Same-quality claim at ¼ the size | Check the evaluation set, then check it on your data |
| Card says Android-friendly, repo has no Android sample | Port cost is yours alone |

---

## Then, and only then, integration

- Put the **decision** in `docs/research/` with the table and the links.
- Put the **contract** in `docs/features/` — modalities, sizes, precision, prefixes, caching.
- Put the **constants** in one place, and make the space identity depend on them.
- Write the parity test **before** switching: same input in, same output out, within a stated tolerance.

## Worked examples from this project

- **The video trap.** The 440M text+vision bundle does not accept video; the 740M parent does. Reading
  the *variant table* rather than the family summary would have told us in one minute instead of a day.
- **The fp16 trap.** The card says "do not use float16 — returns NaN or silently degraded embeddings".
  Our default resolved to fp16 on GPU. We shipped degraded vectors until we read the line.
- **The quant trap.** 141 quantised derivatives existed; almost all were the 270M **text** backbone.
  Vision was a separate `mmproj`. The size comparison was meaningless.
- **The batch trap.** `computeEmbeddingBatch` exists and loops. Instruction-level inspection settled it;
  the name had been costing us a hypothesis for days.

The pattern: **the card knew, and we assumed.** Read it first.

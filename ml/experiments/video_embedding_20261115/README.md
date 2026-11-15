# Video embedding experiment - 15 November 2026

Bounded host experiment behind
[`docs/research/embedding-acceleration/appendix/video-embedding.md`](../../../docs/research/embedding-acceleration/appendix/video-embedding.md):
can a single vector represent a whole video, and how does it compare with embedding frames separately?

Model is the **real** `google/embeddinggemma-2` (ungated, Apache-2.0), bfloat16, on the laptop GPU.
No proxy model and no synthetic clips.

## Files

| file | job |
|---|---|
| `fetch_media.py` | 33 stills + 7 real clips from Wikimedia Commons, licence-filtered, provenance in `ml/data/video-embed-2026-11-15/manifest.json` |
| `contact_sheet.py` | contact sheets used to write ground truth by eye |
| `window_sheet.py` | the exact 0-10 s evaluation window, frame by frame |
| `labels.json` | captions, families, 14 video queries, 10 image queries - written from the sheets, not from search titles |
| `run_experiment.py` | embeddings (cached in `emb.npz`), pooling, retrieval, clustering, cost; `--reuse` re-scores without re-embedding |
| `still_query.py` | cropped-still-at-5 s cross-modal query vectors (`img2video.npz`) |
| `token_budget_probe.py` | rules out the 140-vs-280 token budget as the cause of the native video gap |
| `results.json`, `results_tables.md`, `emb_meta.json`, `token_budget_probe.json` | raw output |

## Reproduce

```powershell
cd ml
uv sync
.\.venv\Scripts\python.exe -I scripts\download_models.py --yes emb2-hf
.\.venv\Scripts\python.exe -I experiments\video_embedding_20261115\fetch_media.py
.\.venv\Scripts\python.exe -I experiments\video_embedding_20261115\contact_sheet.py
.\.venv\Scripts\python.exe -I experiments\video_embedding_20261115\run_experiment.py
.\.venv\Scripts\python.exe -I experiments\video_embedding_20261115\still_query.py
.\.venv\Scripts\python.exe -I experiments\video_embedding_20261115\run_experiment.py --reuse
.\.venv\Scripts\python.exe -I experiments\video_embedding_20261115\token_budget_probe.py
```

Wall clock: ~3 min of GPU work on an RTX 3060 Laptop once the 1.5 GB checkpoint is cached.

## Cautions

- Seven clips and 14 queries. One query is 7.1 points; single-query differences are noise.
- The 7-candidate pool saturates (most strategies reach 1.000). The 40-candidate pool
  (33 stills + 7 clips) is the discriminating test.
- Laptop GPU results are feasibility and relative-quality evidence only; on-device cost is modelled
  from the phone's own measured 70-token invoke and is labelled ESTIMATE in the note.
- The PCA temporal descriptor is INCONCLUSIVE: 7 samples cannot identify a 1536 -> 768 projection.

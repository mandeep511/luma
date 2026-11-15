# Pixel 9 search relevance investigation — 13 November 2026

> **Raw experiment log.** The authoritative analysis and fix record for the same investigation is
> [search-embedding-diagnosis-2026-11-13.md](search-embedding-diagnosis-2026-11-13.md); where the two
> differ, that document wins. This file is kept for its reproduction commands and query-vector
> evidence.

The user reported that searching **black tshirt** returned unrelated photos, increasingly so while scrolling. This investigation uses the actual connected Pixel 9 library, not a public-image demonstration. Personal images, database snapshots, query-vector exports and diagnostic rankings remain outside the repository under the ignored workspace `validation/search-debug-20261113/` directory. Nothing was uploaded. No library-wide deletion or reindex was performed.

## Findings reproduced

- The first screenshot showed 564 of 23,477 photos searchable. A subsequent database snapshot held 605 image vectors; indexing continued during the session. Coverage was approximately 2.6%, so absence from results cannot establish a model's failure to recognize an unindexed photo.
- The user suspected separate searches for “black” and “tshirt” were merged. The source and the actual catalog disprove that implementation explanation: `semanticHits` calls the gateway once with the entire phrase; FTS generates `"black"* "tshirt"*` with implicit AND; object lookup uses the whole label. The snapshot had zero compound FTS matches, zero `tshirt` matches and zero compound object-label matches (`black` alone had two FTS matches). The observed query therefore came from semantic ranking.
- The grid displays the supplied hit list with stable media-ID keys. It does not fetch differently ordered pages while scrolling. Scrolling exposes progressively weaker entries in the same ranked list.
- Six query embeddings were obtained through the production `graph.mlGateway.embedText` path on the phone. The actual query model and corpus model both identify `embeddinggemma2-e301f74d-256`; vectors are 256 dimensions and normalized. Catalog float scales decode little endian; quantization coordinates are signed int8; sign bits decode little endian. Runtime CPU/GPU parity is covered by the parent acceleration investigation, independently of this relevance issue.
- For **black tshirt**, the snapshot's approximate cosine scores span 0.548–0.718, median 0.630. Every one of the 500 prefilter candidates exceeds the existing 0.08 floor. That floor does not separate relevant matches from unrelated images for this corpus/model. Returning the best 200 neighbors is not a calibrated relevance decision.
- Sign-only Hamming preselection loses genuine high-scoring candidates. On this query, its top-20 recall against an exhaustive int8 dot-product ranking was 75%; against normalized decoded-vector cosine it was 70%. The distinction matters: Hamming preselection and omitted decoded-vector normalization are separate errors, not a combined claimed 30% gain in recognition accuracy.
- Decoded catalog vectors have norms approximately 0.977–1.002, median 0.9946. Median saturated coordinates are 1.56%. First-batch per-coordinate scaling is not lossless, but current observed distortion does not support calling it the dominant failure. `vectorOf` normalizes decoded values while final scan originally did not, producing inconsistent similarity definitions.
- Private visual inspection confirmed that the leading repeated T-shirt burst is teal/blue, one high-ranking black garment is a black blouse, and some black result tiles really are nearly black photos. They are not missing thumbnails. The query's color and garment description are not reliably bound by the current whole-image embedding.

## Query experiments and limits

The initial ablations were `black tshirt`, `black`, `tshirt`, `a person wearing a black t-shirt`, `white tshirt` and `blue tshirt`. A second batch tested hyphenation and natural-language/photo templates. Some rewrites moved dark floor/trousers and almost-black images above the blue T-shirt burst. None demonstrated reliable color-plus-garment grounding. No such rewrite is justified for production from this sample.

Query-only natural-language changes do not fix incomplete indexing, nor can they guarantee a logical conjunction over attributes. Do not describe these experiments as exponential recognition improvement. The inspected subset does not yet include a confirmed indexed true black T-shirt, so a complete black-T-shirt recall claim would be unsupported.

The original model card and LiteRT conversion guide may use different task-prefix contracts. The parent owns a bounded raw-prefix experiment using the same on-device embedding engine. Compare current-prefix, model-card-prefix and unprefixed inputs on the same image vectors; full 768-D evaluation also requires re-embedding a bounded photo subset at 768 dimensions. A 768-D query alone cannot be compared against the existing 256-D image catalog to establish full-dimensional retrieval quality.

## Reproduction and continuation

Debug builds expose `app.luma.debug.EMBED_TEXT` on the existing `DebugIndexReceiver`. Supply a string extra named `queries` containing a JSON array (at most 12 strings, each bounded to 512 characters). The receiver calls the real data gateway and writes `files/search-query-vectors.json` in app-private storage. This code is absent from release builds. Launch the app first so the runtime client is bound; an immediate post-install background broadcast returned unavailable results before foreground binding.

Pull the SQLite catalog together with its WAL and the query-vector export using `adb exec-out run-as`. Keep all files outside Git. Run:

```text
python ml/experiments/search_debug_20261113/analyze_queries.py --catalog <catalog.db> --queries <query-vectors.json> --out <private-ranking-report.json>
```

The script reproduces sign preselection, int8 dot ranking and exhaustive decoded-vector cosine. Its reports contain private metadata and must not be committed. Preserve a consistent snapshot and exact source-revision/model identities when extending this experiment.

Regression tests are `SemanticSearchPhraseTest` (whole-phrase gateway call and FTS conjunction) and `FlatVectorRankingTest` (high-cosine candidate with many tiny opposite signs; normalized score consistency). Validation results and final implementation must be recorded after the shared Gradle run, not inferred from source inspection.

Next quality work: establish a labeled, locally held subset across several compound queries, compare prompt contracts/full dimensions, and test person/garment-region embeddings or an on-device reranker before choosing a relevance cutoff. A guessed fixed threshold would suppress photos without proving correctness.

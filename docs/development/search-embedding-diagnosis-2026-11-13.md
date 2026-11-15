# Semantic search diagnosis: "black tshirt" on the owner's Pixel 9 (13 November 2026)

> **Historical, partly superseded.** The document prefix was corrected on 15 November to
> `title: … | text: …` (untitled: `title: none`); the current value is owned by
> [`02-config.md`](../research/embedding-acceleration/02-config.md). The ranking findings and evidence
> below remain valid for their snapshot; the current runtime is the one pinned GPU space in
> [01-state.md](../research/embedding-acceleration/01-state.md).

Scope: explain why `black tshirt` returned unrelated photos on a real ≈23,477-photo library, separate
"the model cannot do it" from "the ranking is broken" from "most photos have no vector", and fix the
parts that are code. Everything below is measured on the owner's catalog/ML databases and on the
installed debug build; no synthetic fixture is used.

Device: Pixel 9, package `app.luma.gallery.debug` (`versionName 0.1.0`, `versionCode 1`), app data
preserved. The phone was disconnected at 22:29 while the evidence pull was in progress, so the free
-space figure and the after-install screen capture are missing; both are called out below.

Evidence artifacts (git-ignored, not committed): `validation/search-diag/`
(`cat-ro.db`, `ml-ro.db` read-only copies, `screen-00.png`, `ui-00.xml`, the probe dumps in `before/`,
`tops.json`). Photos pulled for visual checks stayed in `%TEMP%`, not the repository.

## 1. What the screen actually showed

`Screen-00.png` was captured with Gallery already foreground (no app switching, no notifications).

- Query: `black tshirt`
- Coverage line: **`601 of 23,477 photos searchable`** (2.56 %). The `uiautomator` dump taken a few
  seconds after the screenshot read `605`, so the index was moving at a few photos per minute rather
  than stalled completely.
- First 20 result ids and scores returned by the real pipeline on that build (debug probe, exact
  values the grid rendered):

| # | id | score | what the tile is |
|---:|---:|---:|---|
| 1 | 546 | 0.7188 | man in a **teal/blue** "RARE RABBIT" t-shirt |
| 2 | 547 | 0.7128 | same man, next frame |
| 3 | 602 | 0.7092 | **pitch-black frame** (mean pixel 0.0) |
| 4 | 516 | 0.7083 | woman in a **black** off-shoulder top |
| 5 | 573 | 0.7071 | pitch-black frame |
| 6 | 574 | 0.7071 | pitch-black frame |
| 7 | 571 | 0.7071 | pitch-black frame |
| 8 | 553 | 0.7036 | same teal t-shirt man, mirror selfie with his mother |
| 9 | 550 | 0.6987 | same teal t-shirt man |
| 10 | 665 | 0.6970 | grey jacket held up in a shop |
| 11–20 | 551, 180, 760, 756, 552, 183, 188, 600, 759, 4693 | 0.686–0.697 | more of the same teal burst, a chat screenshot, a birthday card |

The screen matches this list tile for tile: row 1 is 546, 547 and the black 602; row 2 is 516 and two
more black frames. **The ranking pipeline is faithfully returning the model's order.** The failure is
what is in the index and what the model considers "black tshirt", not a reorder between page 1 and
page 2.

The black tiles are not a thumbnail bug: ids 571, 573, 574 and 602 are real 3072×4080 JPEGs whose
decoded pixels are uniformly black (mean 0.0, std 0.0). They are valid library photos and valid
embeddings; they simply have no visual content.

## 2. Vector counts (the dominant root cause)

Read-only copy of `databases/luma-catalog.db` + `luma-ml.db` (`run-as`, never committed):

| Fact | Value |
|---|---|
| Visible photos | 23,477 (`media` 23,492, 15 hidden) |
| `media_vectors` rows | **627**, all current and visible (`kind = 0`, accessible, identity matches) |
| Space / model | `image`, `embeddinggemma2-e301f74d-256`, one active model |
| Dimension / storage | 256-D; 32-byte sign bits + 256-byte int8 per row, 627 distinct `seq` 1…627 |
| Producer mix | **one** model version; no float/int8 mix, no CPU/GPU split |
| Reconstruction | dequantized norm mean 0.9937; `|quant|` mean 43.7; 6.2 exact zeros/vector |
| Coverage by folder | DCIM/Camera 410, WhatsApp Images 169, Screenshots 34, Downloads 6, Snapchat 2, other 6 |
| Date range of embedded photos | Nov 2025 – Nov 2026, but **502 of 627 are Nov 2026 and 104 are Oct 2026** |

ML ledger (`ml_work_item`, node `embed.image`): **22,350 pending, 1 running, 617 done, 89 skipped**
(the catalog had 627 rows moments later, so a batch was landing while the evidence was pulled).
Face and object nodes have run across the library (detect.face 22,828 done, detect.obj 22,730), so
this is not a dead runtime: the C3 bulk vision node has never had a complete charging/screen-off
window. The semantic index is a 2.6 % sample concentrated in the newest photos.

**The photos shown for "black tshirt" all have vectors.** The problem is the opposite of the
hypothesis in the brief: unembedded photos are not appended, they are simply unsearchable. 97.4 % of
the library — including its actual black t-shirts — cannot appear for any query.

The sample is also burst-heavy. Within the 627 vectors:

- median pairwise cosine **0.653**, nearest-neighbour cosine p50 **0.968**;
- 226 clusters at cosine ≥ 0.90; largest clusters **64, 64, 27, 27, 20**;
- the two 64-frame clusters are bursts from 8 November 2026, seconds apart.

So ~20 % of the whole visual index is two bursts of one subject. Any query with "t-shirt" in it
returns that subject repeatedly, because he is the only t-shirt-wearer that was embedded.

## 3. The ranking path, read end to end

`SearchController` → `CatalogSearchRepository.search` → `SearchEngine.semanticHits` →
`FlatVectorIndex.search` → `scanLocked`.

Checked and **not** the bug:

- score order is descending, one global list; the UI has no keyset page 2 to reorder;
- filters (`ScopeSql`) are applied to the candidate bitmap *before* scoring;
- `search()` validates candidate `seq` against the current revision, so stale/duplicate vectors do
  not leak;
- text queries use the **text** encoder, not the image encoder;
- both sides are 256-D, L2-normalised, and the int8 dot product folds the same per-dimension scales.

Found and fixed:

1. **The query instruction prefix was not the model's.** `AndroidTaskExecutor` embedded queries as
   `task: search query | text: …`; `google/embeddinggemma-2` documents the retrieval query prefix as
   `task: search result | query: …` and the document prefix as `title: … | text: …` (images take no
   prefix). The wrong instruction is out of distribution and collapsed the text space:
   - `black tshirt` vs `blue tshirt`: 0.888 cosine (old) → 0.835 (new),
   - `dog` vs `sunset`: 0.790 → 0.728.
   Fixed. It does **not** change the top of the photo ranking (rank correlation old/new 0.96–0.99,
   top-10 overlap 8–10/10), so it was not the cause of the screenshot, but it is a real correctness
   defect and it widens the separation the ranker needs.

2. **The sign-bit prefilter dropped 127 of 627 vectors before scoring.** `kPre = min(500, count)`
   is an optimization for 50k+ corpora, but at 627 it silently excluded 20 % of the candidates. The
   exact top 20 differs from the prefiltered top 20 in 1–6 positions depending on the query. Fixed:
   corpora ≤ 8,192 vectors are reranked exactly; above that the prefilter is at least `8 × k` and
   never narrower than 500 (a 200-result query gets ≥ 1,600 candidates).

3. **The relevance floor was 0.08, which is below the corpus baseline.** Every query returned the
   full 200-hit cap, including `dog` and `sunset`. With the old prefix the #200 hit scored 0.6487 for
   `black tshirt` and 0.6210 for `dog`, while the median *pairwise photo* cosine is 0.653: the bottom
   of the list is less related to the query than two random photos are to each other. That is exactly
   "scrolling makes it more random". Fixed: the list now stops at `max(0.08, 0.92 × top)` — the same
   boundary `SearchEvidence` already calls a *Strong* match. On this index that yields 62 hits for
   `black tshirt`, 2 for `dog`, 50 for `sunset` instead of 200 each.

## 4. The embedding space and the model's limit

The offline A/B used the **same** LiteRT-LM model file as the phone
(`litert-community/embeddinggemma-2-text-vision-440m-litert-lm`,
`embeddinggemma-2-text-vision-440m.litertlm`, 387,710,976 bytes, CPU backend). Reproduction check
against the vectors captured on the phone under the old prefix:

| query | cosine(phone, desktop) |
|---|---:|
| `black` | 1.000000 |
| `black tshirt` | 0.999758 |
| `dog` | 0.999739 |

That is close enough to treat the desktop text vectors as the phone's, and it lets the new prefix be
ranked against the real 627 image vectors offline.

The image space is strongly anisotropic (all vectors are cosine 0.70–0.89 to the corpus mean; first
principal component ≈ 11 % of variance), which is why absolute cosine values are high and why the old
0.08 floor was meaningless. After mean-centering, pairwise cosine is ≈ 0, so the space is usable;
centering both sides is a possible future improvement, but it reorders everything and could not be
validated without labelled photos. It is **not** included.

The model does understand black clothing when the photo supports it: `black dress` returns the
black-dress shopping session at #1–#6 and on mannequins at #7–#20 (see the contact sheet in
`%TEMP%\luma-search-diag\sheet-black-dress.png`). The t-shirt failure is colour binding:

| query | teal t-shirt (546) | real black top (516) | margin |
|---|---:|---:|---:|
| `black tshirt` (new prefix) | **0.6980** | 0.6955 | teal wins by **0.0025** |
| `blue tshirt` (new prefix) | 0.7215 | 0.6428 | blue wins by 0.079 |

So the model ranks a teal t-shirt 0.0025 above a black top for "black tshirt". Combined with the
pitch-black frames (which are literally black) and the 64-frame teal bursts, the first page is what
the owner saw. **No reordering code can fix that**; it needs (a) the missing 97 % of the library and
(b) colour/garment semantics the current vector does not carry.

## 5. The fix (this branch)

| Change | File | Why |
|---|---|---|
| Documented query instruction `task: search result \| query:` | `core/ml/.../Slots.kt` | The old string is not a model-card instruction; it collapses the text space |
| Exact rerank for corpora ≤ 8,192; prefilter ≥ max(500, 8·k) above | `core/data/.../FlatVectorIndex.kt` | 127/627 candidates were dropped before scoring; up to 6 exact top-20 hits lost |
| Relative Strong floor `max(0.08, 0.92 × top)` | `core/data/.../SearchEngine.kt` | Every query padded to 200; the tail was below the corpus median similarity |
| Results footer: "Strongest matches among N of M photos searchable" + Coverage action | `feature/search/.../ResultsGrid.kt`, `state/Coverage.kt`, `strings.xml` | A partial semantic index must say at the end of the list what it actually searched |
| `hasVisualResults` on the controller | `feature/search/.../SearchController.kt` | The footer appears only for semantic results, never for a literal/metadata list |
| Debug-only `app.luma.debug.SEARCH_PROBE` | `app/src/debug/.../DebugIndexReceiver.kt`, `AppGraph.kt` | Dumps the real query vector and full score list for the next device session |
| Tests | `CatalogV2Test`, `StateLogicTest` | Exact top-k on a 500+ corpus; descending global order; relative floor; footer honesty states |

Not changed at that date: `DOCUMENT_PREFIX` was still `task: search result | text: …`; only the `texty` OCR
gate uses it and its `0.32` threshold was calibrated against that string, so changing it needs a
re-measured gate (`BulkExecutors.TEXT_PROBE_THRESHOLD`). The next model step is a `title: none |
text: …` probe with a fresh calibration.

## 6. Before/after on the owner's library

The "after" column is the exact new pipeline replayed on the real 627 vectors with the same model
file. The prefix and ranking changes are separable:

| Query | before: hits shown | before: top 5 ids | after: hits shown | after: top 5 ids |
|---|---:|---|---:|---|
| `black tshirt` | 200 | 546, 547, 602, 516, 573 | 62 | 546, 516, 547, 573, 574 |
| `blue tshirt` | 200 | 546, 547, 550, 551, 552 | 30 | 546, 550, 547, 551, 214 |
| `black dress` | 200 | 472, 475, 476, 474, 473 | 28 | 472, 475, 476, 474, 470 |
| `dog` | 200 | 329, 589, 518, 602, 574 | 2 | 329, 589 |
| `sunset` | 200 | 4693, 593, 5365, 594, 595 | 50 | 4693, 593, 5365, 594, 595 |
| `black` | 200 | 602, 571, 573, 574, 438 | 11 | 602, 571, 574, 573, 28 |

Honest relevance read:

- `black dress` is genuinely good and is the control that proves the ranker works: black dresses at
  #1–#6, more on mannequins; one red dress is dragged in by the red fitting-room light.
- `blue tshirt` puts the teal/blue t-shirt session first, correctly.
- `black tshirt` still puts the teal t-shirt first. The real black top moves from #4 to #2, and the
  list now ends at 62 strong matches instead of 200 with a noise tail, but the query is not solved.
- `dog` still has only two defensible matches in the index, both WhatsApp photos; 7 of its former
  top 20 were chat screenshots (see §7).
- `black` returns four pitch-black frames, which is literally correct and useless.

The honest conclusion: **the ranking path is fixed; this query cannot become right on this device
until the library is embedded and the model can bind "black" to a t-shirt.** The UI now says that in
the footer instead of implying the library was searched.

## 7. What still needs a device / a labelled set

1. **Finish the visual index.** 22,350 `embed.image` items are pending. This needs a charging,
   screen-off window (the node is C3 bulk; it does not run at the Still 30 ms cap). Nothing else in
   this report dilutes until that number moves. The Coverage sheet's count is the progress meter.
2. **Re-run the on-device prefix probe.** The hook is ready:
   `adb shell am broadcast -a app.luma.debug.SEARCH_PROBE -p app.luma.gallery.debug --es q 'black tshirt'`
   then pull `files/search-probe/probe-*.txt` with `run-as`. The installed build only reached the
   prefix + exact-scan stage before the phone disconnected; the floor/footer build was not installed.
3. **Screenshot the new footer and the new end-of-list state** on both themes and font scale 2.0.
4. **Screenshots/chat images should not rank as photos.** 7 of `dog`'s former top 20 were
   `Pictures/Screenshots` chat images. The indexer already computes a `texty` fact and uses it to
   gate OCR, but the fact never reaches the catalog, so the visual ranker cannot filter it. Next
   step: carry `texty` into `media_vectors` (schema bump + bridge field) and skip texty candidates
   for photo queries unless the Documents scope is active.
5. **Blank-frame hygiene.** Ids 571/573/574/602 are uniformly black. `embed.image` could skip
   near-uniform frames (cheap mean/std on the already-decoded thumbnail) so a colour query is not
   answered with four black rectangles.
6. **Colour/garment semantics.** The current 256-D embedding ranks teal and black t-shirts 0.0025
   apart. A garment detector + attribute embedding (the Wardrobe pipeline already has
   `garment_observations`/`detectGarments`, currently 0 rows) or a captioner is the next model step;
   a hybrid literal path cannot help because the catalog has no colour field (COCO labels are
   `person`, `chair`, …).
7. **Calibrate the floor on labels.** `0.92 × top` is the existing Strong boundary and is honest, but
   it is not learned. A labelled query set (20–30 queries × 20 judgements) would let the floor and
   `MatchStrength` bands be measured instead of asserted.
8. **Free space** was not captured before the disconnect; record `df /data` and the app data size
   with the next device session.

## 8. Verification

- `:core:data:testDebugUnitTest` — 131 tests pass (includes the new exact-top-k and floor tests).
- `:feature:search:testDebugUnitTest` — 72 tests pass (includes `ResultsEndTest`).
- `:app:testDebugUnitTest` — 103 tests pass.
- `:app:assembleDebug` — `BUILD SUCCESSFUL`, APK 356,908,168 bytes, built 2026-11-13 22:57.
- Device install: the prefix + exact-scan build (`adb install -r`, data preserved) succeeded at
  ~22:28; the final floor/footer build was not installed because the phone disconnected. No app data
  was cleared.

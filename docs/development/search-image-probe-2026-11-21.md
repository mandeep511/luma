# Image search probe — Pixel 9, 21 November 2026

A manual, read-only qualification of the on-device image-query path (`FindSimilarRoute` →
`SearchEngine.semanticHits` → `MlGateway.embedRegion` → `MlTask.EmbedImage` wire 12). The debug
receiver gained an `app.luma.debug.IMAGE_PROBE` action (debug source set only) that runs the exact
production path and writes per-hit scores; no UI state and no owner data were changed.

## What was run

```
adb -s 51031VDAQ0008S shell am broadcast -n app.luma.gallery.debug/app.luma.app.DebugIndexReceiver \
  -a app.luma.debug.IMAGE_PROBE --el mediaId <id> [--ef left .. --ef top .. --ef right .. --ef bottom ..]
```

Device: Pixel 9 `51031VDAQ0008S`, build `AD8C1A54…` (v6 grouping + this debug probe only),
catalog 21,818 media / 7,216 stored vectors.

| Case | Path | Result |
|---|---|---|
| media 2553, whole image (collage, vector stored) | stored vector, no encode | **6 hits in 653 ms**; top 2559 `.989`, 2563 `.967`, 2568 `.961`, 2557 `.952` — all variants of the same birthday collage |
| media 2553, region `(0.2,0.45)-(0.8,0.9)` | on-demand `EmbedImage` of the crop | **6 hits in 1,875 ms**; same collage family (`.913`, `.911`, `.906`…) |
| media 23726, whole image (**no stored vector**) | on-demand `EmbedImage` | **24 hits in 1,872 ms**; top results are the same young woman in different photos (`.858`, `.830`, `.829`, `.828`, `.821`…), including different clothing and settings |
| same, immediately after `force-stop` + start | cold encoder | `fine hits=0 reason=Preparing ms=4`; encoder load admitted 6 s later, `Prepared` after **36 s** because the phone was locked (`visible=false`, `refusal=thermalPacing`) |

## Findings

1. **The engine works.** Text search (`"tshirt"`: 30 semantic hits, 71 ms warm) and image search both
   return real, visibly related photos from the on-device model and the stored vectors. Region
   search encodes and ranks correctly. Nothing is faked: every score above is from
   `FlatVectorIndex.search` in the probe file.
2. **The cold-start path is honest but slow.** With the app not visible and the CPU under bulk
   indexing, the semantic slot is parked by thermal pacing; the query returns `Preparing` in 4 ms
   instead of blocking. It is retried once when the encoder becomes ready. On a locked phone that
   took 36 s. The UI therefore looks like "nothing happened" unless the preparing state is visible
   and the retry lands.
3. **The stored-vector fast path is the good path.** An indexed photo answers in ~0.65 s with zero
   inference. An unindexed or region query costs ~1.9 s warm and cannot be served while the encoder
   is absent.
4. The probe also shows the app retrying text encodes in the background during the cold window
   (`text encode bounded out after 8000ms`), i.e. the 8 s backstop is doing its job but the warm
   keeps losing admission to the bulk drain. This is the admission/residency lane, not an image
   encoding defect.

## What this does *not* establish

- No visual precision/recall claim: the top hits were checked by eye on a small sample.
- No claim that every failure the owner saw is explained. The UI flow (picker → route → picker
  return) was not walked because the phone was locked; the probe covers the engine path only.
- No performance claim for the benchmark build; this is a debug build on a charging, indexing
  phone.

## Commands and artefacts

Probe files live under the app sandbox: `files/search-probe/image-<ts>.txt` (scores only, no images).
Private result contact sheets and the source snapshots are under the git-ignored
`validation/`/local temp areas and are not committed.

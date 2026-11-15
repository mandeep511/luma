# 01 — State

What is true on device today, what is deliberately not, and what will bite you. Numbers here are
summarised; `03-measurements.md` owns the evidence.

Last verified: 2026-11-16, build `lastUpdateTime=2026-11-16 00:09:20`, Pixel 9 (Tensor G4).

## Running configuration

The artifact, backends, precision, text signature, vision budget and stored width are owned by
[`02-config.md`](02-config.md) — do not restate them here. At last check the live space marker was
`embeddinggemma-2-tv-440m|gpu|e301f74d|prep-v2-txt256-img70-f32|256`.

## What works

| Capability | State | Number |
|---|---|---|
| GPU image embedding | working, drain running | invoke ~1.0 s |
| Sustained indexing | working | **32–50 images/min** |
| Search during indexing | working, preempts indexing | **0.3–1.0 s**, `unavailable=null` |
| Automatic GPU adoption | working | no broadcast needed |
| Resume after a query burst | working, repeatedly | verified across four bursts |
| Space publish / undo | working | undo writes nothing, deletes nothing |
| Lexical search | always available | unaffected by indexing |

Preemption, measured:

```
EmbeddingGemma.query preempted indexing: waitedMs=735 encodeMs=239 totalMs=974
                                        shape=text=gpu,vision=gpu openedNow=false
semantic q="kissing" hits=44 unavailable=null ms=290
```

`openedNow=false` is the design: a query borrows the producer's engine at an item boundary rather
than reopening one.

Drain resumed after four separate query bursts: rows 1,991 → 2,047 → 2,095 (00:22–00:26).

## What is deliberately not true

| Thing | Why not |
|---|---|
| Full-corpus coverage | 2,095 of 23,550 at last check; the drain continues while charging and cool |
| Sub-2-hour full index | the invoke itself is ~1.0 s on a G4 at FLOAT32; ~6–9 h is the floor here |
| NPU | Tensor G4 unsupported; needs Pixel 10/11 (published 49 ms, 125 MB) |
| GPU OCR | PP-OCRv6 fails `CompiledModel(GPU)`; the cause is graph-level — a Mali-rejected `TRANSPOSE_CONV` in the DB head (**INFERRED, strong**; PP-OCRv5 ships the `ZeroStuffConvT2d` fix). CPU is the current default, not a platform conclusion. No GPU OCR run exists |
| Devanagari OCR | PP-OCRv6 covers zh, zh-Hant, en, ja and 46 Latin-script languages only. The planned second head is `devanagari_PP-OCRv5_mobile_rec` (5.6 M, Apache-2.0); not integrated |
| One vector per video, natively | works on the 740M, but mean-pooling 4 frames through the 440M scores better |

## Known gaps

| # | Gap | Impact | Fix |
|---|---|---|---|
| G1 | ~~**`app/` is stale against `gpu-index/`**~~ — **closed 16 November** | The merge brought `EmbeddingPrep`, FLOAT32 and the model-card document prefix into `main`; a build from `app/` is now the reference implementation | Merged; no action |
| G2 | Stored width 256, read 256; no store-768 / read-512 | ~4.7 % MMEB left on the table; dimension is a migration, not a knob | Cross-module dimension change, then re-embed |
| G3 | Documents cannot use 140 vision tokens without a second space | VisDoc +23 % relative is unavailable | Decide: corpus-wide 140, or a separate document space |
| G4 | `detect.obj` first item costs ~31 s — the model load is charged to the item | Starves the bulk lane, makes the app feel frozen | Hoist the acquire out of the timed item (~30 lines) |
| G5 | Installed APK predates `observeEncoderReady` | First cold query shows "Preparing" until the next keystroke | Install the next build |
| G6 | Space published at 232 rows while ~22.7k roots were queued | The "complete before publish" invariant is relaxed once | Complete the drain, re-publish |
| G7 | **Hypothesis: the drain may not re-arm after a window closes** — `mode=Background window=false` twice, ~4 min after the window closed | If true, unattended completion is impossible | **Under test:** observe 20–30 min with the screen off and gates satisfied. If windows reopen on their own, this is not a defect and the row is deleted |
| G8 | Invoke p50 drifted 1.00 s → 1.23 s on an unchanged APK (cleanest recent window) | `INFERRED` sustained-load/SoC drift; needs a cold screen-off A/B | Confirm with an A/B before treating it as real |

Fixed recently and no longer listed: the `rows=0` truncation (ledger hint used as an upper bound),
the fp16 default, the document prefix, the foreground load-admission deadlock, the query spinner.

## Debt (accepted, not scheduled)

- Printing/document prefix A/B has never been measured; the model card's strings are implemented.
- The query wait budget (1.5 s) and phase bounds (4.5 s whole query) are chosen, not derived.
- Ranker relevance for colour/garment queries: dark non-garment images still pass the band.
- Throughput: claim/load churn costs ~10–20 % versus the invoke ceiling.

## How to tell it is healthy

```
adb shell am broadcast -a app.luma.debug.SPACE_STATE -p app.luma.gallery.debug
adb logcat -d | Select-String 'LumaSpace|LumaSearch'
```

Expect `state=Active`, a `rows` that grows between samples, and `semantic … unavailable=null`.
`wait=Thermal` with no growth means the phone is above the bulk gate, not that the app is broken.

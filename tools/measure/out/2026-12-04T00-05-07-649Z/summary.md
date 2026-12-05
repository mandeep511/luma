### Create on sdk_gphone64_x86_64 (API 36)

| Journey | Wall ms | Frames | Janky | p50 ms | p90 ms | p95 ms | p99 ms | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Collage open (9 photos) | 55476 | 127 | 62.2% | 53 | 81 | 93 | 121 | 108151 |
| Collage route open (8 photos) | 5697 | 10 | 60% | 61 | 81 | 81 | 81 | 116607 |
| Collage edit (pan/format/style) | - | 33 | 54.55% | 42 | 69 | 69 | 73 | 115597 |
| Collage save (export + publish) | 6395 | 15 | 60% | 48 | 69 | 69 | 69 | 232148 |
| Collection write (3,000) | 22681 | 110 | 55.45% | 46 | 73 | 125 | 150 | 111745 |

- Package `app.luma.gallery`, benchmark build, 3000 catalog items (seed 3000).
- Wall time is the full journey including 250 ms automation polling, so it is an upper bound.
- Frame percentiles are `dumpsys gfxinfo` over the bucket, not macrobenchmark FrameTimingMetric.
- Undo is offered after the write; if the snackbar had expired the benchmark collection stays in the app's own catalog. No owner photo is read; re-seeding or clearing app data removes it.

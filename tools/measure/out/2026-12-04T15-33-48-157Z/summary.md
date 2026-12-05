### Create on sdk_gphone64_x86_64 (API 36)

| Journey | Wall ms | Frames | Janky | p50 ms | p90 ms | p95 ms | p99 ms | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Collage open (9 photos) | 95070 | 68 | 97.06% | 150 | 700 | 850 | 2300 | 84077 |
| Collage route open (8 photos) | 7132 | 13 | 92.31% | 129 | 150 | 200 | 200 | 78290 |
| Collage edit (pan/format/style) | - | 20 | 95% | 150 | 350 | 700 | 700 | 91481 |
| Collage save (export + publish) | 18303 | 20 | 100% | 101 | 150 | 200 | 200 | 131822 |
| Editor open (real photo) | 7434 | 9 | 100% | 150 | 200 | 200 | 200 | 86817 |
| Editor Adjust panel | - | 4 | 100% | 300 | 300 | 300 | 300 | 85453 |
| Editor slider drag | - | 0 | 0% | 4950 | 4950 | 4950 | 4950 | 83765 |
| Collection write (54) | 46382 | 142 | 88.03% | 93 | 250 | 350 | 700 | 89249 |

- Package `app.luma.gallery`, benchmark build, 54 catalog items (seed 0).
- Wall time is the full journey including 250 ms automation polling, so it is an upper bound.
- Frame percentiles are `dumpsys gfxinfo` over the bucket, not macrobenchmark FrameTimingMetric.
- Undo is offered after the write; if the snackbar had expired the benchmark collection stays in the app's own catalog. No owner photo is read; re-seeding or clearing app data removes it.

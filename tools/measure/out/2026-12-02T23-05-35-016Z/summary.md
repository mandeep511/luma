### Create on sdk_gphone64_x86_64 (API 36)

| Journey | Wall ms | Frames | Janky | p50 ms | p90 ms | p95 ms | p99 ms | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Collage open (9 photos) | 63511 | 151 | 35.1% | 32 | 53 | 85 | 550 | 93443 |
| Collage edit (pan/format/style) | - | 38 | 23.68% | 24 | 38 | 57 | 73 | 100230 |
| Collage save (export + publish) | 10847 | 303 | 16.5% | 32 | 46 | 53 | 73 | 217458 |
| Collection write (3,000) | 18680 | 121 | 36.36% | 34 | 69 | 81 | 117 | 86240 |

- Package `app.luma.gallery`, benchmark build, 3000 catalog items (seed 3000).
- Wall time is the full journey including 250 ms automation polling, so it is an upper bound.
- Frame percentiles are `dumpsys gfxinfo` over the bucket, not macrobenchmark FrameTimingMetric.
- Undo is offered after the write; if the snackbar had expired the benchmark collection stays in the app's own catalog. No owner photo is read; re-seeding or clearing app data removes it.

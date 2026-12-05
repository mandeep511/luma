### Create on sdk_gphone64_x86_64 (API 36)

| Journey | Wall ms | Frames | Janky | p50 ms | p90 ms | p95 ms | p99 ms | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Collage open (9 photos) | 80112 | 128 | 51.56% | 40 | 93 | 150 | 700 | 95262 |
| Collage edit (pan/format/style) | - | 35 | 34.29% | 34 | 57 | 77 | 93 | 101007 |
| Collage save (export + publish) | 10849 | 231 | 35.5% | 38 | 65 | 81 | 150 | 217892 |
| Collection write (3,000) | 19461 | 135 | 51.11% | 44 | 73 | 113 | 133 | 92808 |

- Package `app.luma.gallery`, benchmark build, 3000 catalog items (seed 3000).
- Wall time is the full journey including 250 ms automation polling, so it is an upper bound.
- Frame percentiles are `dumpsys gfxinfo` over the bucket, not macrobenchmark FrameTimingMetric.
- Undo is offered after the write; if the snackbar had expired the benchmark collection stays in the app's own catalog. No owner photo is read; re-seeding or clearing app data removes it.

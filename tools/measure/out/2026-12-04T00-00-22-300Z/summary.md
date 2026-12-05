### Create on sdk_gphone64_x86_64 (API 36)

| Journey | Wall ms | Frames | Janky | p50 ms | p90 ms | p95 ms | p99 ms | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Collage open (9 photos) | 55569 | 122 | 68.03% | 53 | 73 | 105 | 200 | 106354 |
| Collage edit (pan/format/style) | - | 31 | 54.84% | 44 | 69 | 81 | 93 | 113516 |
| Collage save (export + publish) | 6502 | 15 | 60% | 40 | 65 | 69 | 69 | 229917 |
| Collection write (3,000) | 23170 | 117 | 52.14% | 44 | 85 | 105 | 150 | 110359 |

- Package `app.luma.gallery`, benchmark build, 3000 catalog items (seed 3000).
- Wall time is the full journey including 250 ms automation polling, so it is an upper bound.
- Frame percentiles are `dumpsys gfxinfo` over the bucket, not macrobenchmark FrameTimingMetric.
- Undo is offered after the write; if the snackbar had expired the benchmark collection stays in the app's own catalog. No owner photo is read; re-seeding or clearing app data removes it.

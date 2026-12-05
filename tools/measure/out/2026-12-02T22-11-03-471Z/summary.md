### Create on sdk_gphone64_x86_64 (API 36)

| Journey | Wall ms | Frames | Janky | p50 ms | p90 ms | p95 ms | p99 ms | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Collage open (9 photos) | 63826 | 146 | 36.3% | 31 | 73 | 97 | 250 | 98836 |
| Collage edit (pan/format/style) | - | 26 | 50% | 30 | 53 | 53 | 150 | 104997 |
| Collage save (export + publish) | 8796 | 126 | 26.98% | 34 | 57 | 61 | 125 | 222101 |
| Collection write (3,000) | 22083 | 134 | 46.27% | 34 | 89 | 109 | 133 | 94106 |

- Package `app.luma.gallery`, benchmark build, 3000 catalog items (seed 3000).
- Wall time is the full journey including 250 ms automation polling, so it is an upper bound.
- Frame percentiles are `dumpsys gfxinfo` over the bucket, not macrobenchmark FrameTimingMetric.
- Undo was offered after the write; the snackbar had expired, so the benchmark collection remains in the emulator app's own catalog. No owner photo was read or changed.

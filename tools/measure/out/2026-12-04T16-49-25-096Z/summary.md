### Create on Pixel 9 (API 37)

| Journey | Wall ms | Frames | Janky | p50 ms | p90 ms | p95 ms | p99 ms | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Collage open (9 photos) | 68662 | 205 | 2.93% | 8 | 11 | 17 | 40 | 194778 |
| Collage route open (8 photos) | 6675 | 15 | 6.67% | 8 | 19 | 24 | 24 | 191933 |
| Collage edit (pan/format/style) | - | 29 | 10.34% | 6 | 25 | 34 | 36 | 190185 |
| Collage save (export + publish) | 7748 | 20 | 5% | 5 | 9 | 19 | 19 | 233932 |
| Editor open (real photo) | 8014 | 10 | 10% | 10 | 53 | 53 | 53 | 238291 |
| Editor Adjust panel | - | 8 | 12.5% | 10 | 28 | 28 | 28 | 246044 |
| Editor slider drag | - | 15 | 6.67% | 10 | 23 | 36 | 36 | 248752 |

- Package `app.luma.gallery`, benchmark build, 22065 catalog items (seed 0).
- Wall time is the full journey including 250 ms automation polling, so it is an upper bound.
- Frame percentiles are `dumpsys gfxinfo` over the bucket, not macrobenchmark FrameTimingMetric.
- This run used the real library with the owner's permission: the collage and editor journeys read the selected photos; no original was modified. The collection write is skipped unless `--write-collection` was passed.

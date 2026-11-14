# Search device pass — 14 November 2026

Device: Pixel 9 (`tokay`, arm64), `app.luma.gallery.debug`.
Base merge: `f72174b` (search-embeddings onto main). Fix build: `app-debug.apk` (universal, contains
arm64-v8a), 211,248,262 bytes, sha256
`517CDFCF4116A918CB1128E98E848F66071380124BB7A97F11177F16971047F1`.
Screenshots and raw dumps: `validation/search-2026-11-14/` (git-ignored).

## What the pre-fix build showed

### `aadhar`

`aadhar_1.jpg` and `aadhar_2.jpg` are accessible catalog rows and match `media_fts` by filename.
With the Documents scope chip active the grid said "No photos match" because those rows have no
`media_documents` label. With the chip removed, both thumbnails rendered immediately while the
status still said "Looking through 23,499 photos" (`11-aadhar-spinner-exact-results.png`). The
final phase was waiting on the embedding runtime, not on the catalog or the vector scan.

Logcat from the same session (`10-blacktshirt-logcat.txt`) shows continuous 64 KB image embedding
calls (`IMlService` code 8) of 6.4–8.5 s and a text call (code 16, 92 bytes) of 6.7 s while bulk
indexing was active. There was no deadline, so the spinner had no upper bound.

### `black tshirt`

The full result set (`15b-blacktshirt-row2.png`, `15c-blacktshirt-bottom.png`) includes teal
t-shirts, a black/red/yellow colour-block jersey, a yellow top, a grey folded shirt, a plastic jar,
a plate, a document screenshot and a WhatsApp screenshot. Footer:
"Strongest matches among 1,050 of 23,499 photos searchable".

Probe (`16-blacktshirt-probe.txt`): model `embeddinggemma2-e301f74d-256`, 256-D, norm 1.0, active
space model `embeddinggemma2-e301f74d-256`, 1,050 vectors, 33 UI hits. Top full scores:

`964 .7267, 992 .7242, 995 .7127, 991 .7098, 965 .7077, 975 .7054, 1012 .7011, 1001 .6993,
1078 .6992, 546 .6986, 516 .6969, 974 .6915, 547 .6907, 1009 .6906, 571/573/574 .6894, 942 .6894,
602 .6881, 830 .6878, 813 .6845, 1003 .6824, 756 .6809, 553 .6806`.

Component vectors (`17-component-vectors.json`) and the stored vectors give the separation table in
`docs/features/search.md`; the teal t-shirt's colour ratio is 0.858 and the black object's t-shirt
ratio is 0.856, while real black t-shirts sit at 0.92/0.94.

## What passed

- **Paging:** tap `aadhar` result 1 → swipe left → result 2 → Back returned to the same two-result
  grid order (`02`–`04`).
- **Media 1422:** exact filename search `160817470` found `PXL_20260923_160817470.jpg`
  (`05`); thumbnail (`05`) and full viewer (`06`) both show **man left, woman right**. The pulled
  original is 3648×2736, EXIF orientation **1**, same orientation (`media1422-original.jpg`). The
  thumbnail and viewer are not mirrored.

## Fix build verification

The 2.5 s semantic deadline, exact results under the Documents scope, and the colour+garment hybrid
were built and installed once (`4a71caf`; `lastUpdateTime=2026-11-15 01:10:02`). The owner was using
the phone and then testing manually, so the automated pass was not run on that artifact.

## 15 November hybrid build

The hybrid commit on `main` adds the lexical+semantic ranker (weighted RRF), fuzzy name/OCR/path, and
the `likelyText` OCR admission with the ml DB v3 migration. The clean build produced a universal
APK (354,436,994 bytes); an arm64-only repack (only `lib/arm64-v8a`, debug keystore) is:

- `validation/search-2026-11-14/app-debug-arm64-hybrid.apk`
- 157,537,431 bytes
- sha256 `2C72C5088C55F9CD71C5855EA091B96A1990354B7CF8ED58DEFE19FDF648B9F7`

It is **not installed and not device-verified** yet. Tests on the clean worktree: `:core:data`,
`:feature:search`, `:feature:viewer`, `:app` pass; `:core:ml-scheduler` has five pre-existing
`ConductorSimulationTest` timing failures reproduced on the base commit. `WireTest` passes with the
new `likelyText` field. The manual pass must check:
`aadhaar` (double a) with Documents on/off, `black tshirt`, swipe/Back, and media 1422.

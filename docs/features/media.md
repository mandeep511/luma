# core/media: sources and file access

## 1. What it does
Reads and writes the device's media. It turns MediaStore volumes (and a synthetic fixture) into
catalog records, resolves dates, watches for changes, and does every file-level operation:
MediaStore writes, EXIF/XMP reads, the provenance container pass, bounded re-encodes. No catalog
logic lives here.

## 2. Entry points
| Symbol | File | Role |
|---|---|---|
| `MediaSourceAdapter`, `MediaStoreSourceAdapter`, `SafTreeSourceAdapter` | `MediaSourceAdapter.kt` | Batched source reads, sync tokens, present keys |
| `MediaStoreVolumeAdapter`, `MediaStoreVolumes` | `mediastore/` | Files-collection keyset scan, generations, attached volumes |
| `MediaStoreWriter` + `StoreWrite` | `mediastore/MediaStoreWriter.kt` | Trash/delete/write requests, in-place move, pending-copy protocol, free space, name conflicts |
| `MediaChangeObserver` (`MediaStoreChangeObserver`) | `MediaChangeObserver.kt` | ContentObserver + mount broadcasts, conflated |
| `MediaPermissions` | `MediaPermissions.kt` | Full / partial / none, requested permission set |
| `MediaDateResolver`, `ExifDates`, `ExifDateReader` | `date/` | Sort time and source, day stamping, EXIF capture date |
| `MetadataSource` (`MediaMetadataReader`) → `MetadataSnapshot` | `metadata/MediaMetadataReader.kt` | Details pass: camera, GPS, offsets, Ultra HDR, motion photo, video creation time |
| `ProvenanceMetaSource` (`ProvenanceMetaReader`), `ProvenanceMetaParser` | `provenance/` | Cheap `prov.meta` pass: XMP/IPTC, EXIF Software, PNG text, C2PA marker |
| `ImageRecoder` | `image/ImageRecoder.kt` | Bounded decode → crop → JPEG/PNG without metadata |
| `MediaPaths` | `MediaPaths.kt` | Path normalize, display/parent names, volume of a URI, name conflicts |
| `SyntheticMediaSource` | `synthetic/` | Deterministic fake library (tests, debug seed, benchmarks) |

## 3. How it works
- **Scan.** One `Files` query per batch (`_id DESC`, SQL `LIMIT`), keyset on `_id`. Batches are
  newest first, so the top of the timeline fills first. `revision` = `GENERATION_MODIFIED` (API
  30+), else modified⊕size. Pending and trashed rows are excluded by MediaStore defaults.
- **Incremental.** `GENERATION_MODIFIED > since` (API 30+). Deletions are not logged, so the caller
  compares `presentCount` and fetches `presentKeys` (a sorted `LongArray`) only on a mismatch.
- **Dates.** `MediaDateResolver.resolve` picks DATE_TAKEN, else EXIF, else modified/added, else undated, and
  stamps local days DST-correctly. Zone-less EXIF is read in the device zone.
- **Writes.** Methods never launch UI. Consent comes back as `StoreWrite.NeedsConsent(IntentSender)`
  or as a request sender (`trashRequest`, `deleteRequest`, `writeRequest`). Copy protocol: `createPending` →
  `copyBytes` (256 KiB chunks, cancellable) → `sizeOf` verify → `publish`; `discardOwn` cleans up.
- **Provenance parse.** Walks JPEG markers up to SOS, PNG chunks before IDAT, top-level BMFF
  boxes and RIFF chunks. Per-segment (1 MiB) and total (8 MiB) read caps. Never decodes pixels.

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| `Files` collection, one ordered stream | Images and videos interleave by `_id` with one cursor | Separate Images/Video queries merged |
| Keyset + SQL LIMIT | Provider never builds a library-sized window | One cursor over everything |
| Consent returned, not launched | The data layer has no UI; screens own `StartIntentSenderForResult` | Activity references in adapters |
| Own container walker for provenance | Sub-ms, no dependency, bounded | Full XMP/XML parser; c2pa reader for every file |
| `ImageDecoder` target size + crop | Peak memory bounded by the output, EXIF orientation applied | `BitmapFactory` full decode |

## 5. Performance contracts
- Everything that touches a file or a provider runs on the injected IO dispatcher and is
  cancellable. Queries use `CancellationSignal` (`cancellableBlocking`); copies check between chunks.
- No method materializes a whole library: batches, primitive key arrays, conflated change signals.
- The observer callbacks arrive on binder threads (`ContentObserver(null)`); sync consumes the
  first signal immediately and coalesces later signals at 250ms, retaining the trailing signal.

## 6. How to extend
- **New source kind:** implement `MediaSourceAdapter` (batched `scan`, `presentKeys`, optional
  `syncToken`), add a `SourceKind`, and teach `CatalogLibrarySync` when to run it.
- **New write:** add a `MediaStoreWriter` method through `write(label)` so platform exceptions map
  to `StoreWrite`.
- **New metadata field:** add it to `MetadataSnapshot` and `fromExif`, then to `MediaMetadataEntity`
  (migration) and the details builder in `:core:data`.
- **New provenance signal:** extend `ProvenanceMeta` and the walker, bump
  `ProvenanceMetaReader.PARSER_VERSION` (forces re-checks), then classify in `ProvenanceClassifier`.

## 7. Wiring
Metro bindings: `MediaStoreChangeObserver`, `MediaMetadataReader`, `ProvenanceMetaReader`
(`@ContributesBinding`). `MediaStoreWriter`, `ImageRecoder`, `MediaPermissions`, `MediaStoreVolumes`
and `ExifDateReader` are `@Inject` classes. Deps: `:core:model`, `:core:common`, `androidx.exifinterface`.

## 8. Gotchas & TODOs
- Android 10 has no system trash, `createTrashRequest` or generation columns. Writes to foreign items
  raise `RecoverableSecurityException`, mapped to `NeedsConsent`.
- HEIF XMP stored in `mdat` (via `iloc`) is not found by the cheap pass; only inline/idat XMP is.
- `.nomedia` folders are invisible under scoped storage; the `has_nomedia` flag is best effort (TODO).
- `freeBytes` needs API 30 (`StorageVolume.directory`) and returns null on API 29.

## 9. Tests
`core/media/src/test` (JVM). Run with `./gradlew :core:media:testDebugUnitTest`.
- `MediaDateResolverTest`: date precedence and plausibility, day stamping.
- `ProvenanceMetaParserTest`: JPEG XMP/APP11/EXIF Software, PNG text before IDAT, truncation,
  unknown formats, `MediaPaths`.

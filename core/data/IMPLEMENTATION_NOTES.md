# core/data implementation notes (integration hand-off)

Written by the data-layer agent; nothing here was compiled or run. Developer docs:
`docs/features/data.md`, `docs/features/database.md`, `docs/features/media.md`.

## Dependencies added
| Module | Added | Why |
|---|---|---|
| `:core:data` | `projects.core.ml` | `ml/CoreMlGateway.kt` (only file naming `:core:ml` types) |
| `:core:data` | `libs.tink.android` | reference photos encrypted at rest |
| `:core:data` | `libs.kotlinx.serialization.json` (already added by the generation agent) | JSON tree API for recipes/queries, no plugin needed |
| `:core:data` test | `libs.kotlinx.coroutines.test` | (also present from the other agent) |
No new catalog entries were needed in `gradle/libs.versions.toml`.

## core/ml API assumptions (`core/data/.../ml/CoreMlGateway.kt`)
Written against ml-runtime.md §8. Adjust names in that one file:
- `app.luma.core.ml.{Ml, MlTask, MlResult, Priority, SupersessionKey, Hint, AssetId, DetectKind}`.
- `MlTask.EmbedText(text, dims = 256)` returns a `Vector` with `values: FloatArray`.
- `MlTask.Detect(AssetId(mediaId.value), DetectKind.Face | DetectKind.Garment)` returns `List<Detection>` with `box` (`left/top/right/bottom`), `label: String`, `score: Float`.
- `AssetId(Long)` = catalog `MediaId.value`.
- `ml.coverage(IndexSpace)` (core.model `IndexSpace`) returns `StateFlow<Coverage>` with `done`/`total`.
- `ml.hint(Hint.SearchLikely)` returns a lease; the gateway never closes it (ttl).
- Not in the sketch, so stubbed to "unavailable": region embedding, garment embedding, finish-now/pause/resume, `RuntimeState` mapping, `enqueueBulk(BulkPlan)`.
- **Results streams** (`imageVectorUpdates`, `ocrUpdates`, `faceUpdates`) default to `emptyFlow()`. The runtime needs to expose committed results (or call `FlatVectorIndex.put` / `CatalogPeopleRepository.ingest` itself from `:app`). `MlResultsBridge` commits them; `CatalogLibrarySync.start()` starts it.
- If `:core:ml` is not ready, bind `UnavailableMlGateway` instead of `CoreMlGateway` (remove the `@ContributesBinding`).

## Schema (Room version 2)
- `Migrations.MIGRATION_1_2` (additive; keeps the catalog): `media.hidden` + visibility-leading indices, `folders.has_nomedia`, rebuilt `media_fts` (+`place`, `ocr`), 31 new tables. Old triggers dropped; `CatalogTriggers` recreates the v2 set on open.
- **`schemas/app.luma.core.database.LumaDatabase/2.json` was not hand-written**: the Room compiler exports it on the next build. Commit it. The migration SQL mirrors Room's generated DDL; if open-time validation reports a mismatch, diff the migration against `2.json`'s `createSql`.
- Recommended: add a `MigrationTestHelper` test 1→2 (not written).
- Folder ids for v1 rows are backfilled once by sync (`kv_state` flag `catalog.folders.backfilled.v2`).

## Contract gaps (interfaces not changed)
- `TrashRepository.undo` returns `Outcome`, so it cannot ask for consent. Untrashing foreign system-trash items needs consent unless Gallery has "Media management"; such an undo fails with `AccessRevoked`. Suggest `undo(token): WriteAttempt<Unit>`.
- `FoldersRepository.executeMove` emits `MoveEvent` with no consent event. Same-volume moves of foreign items without "Media management" fail with "needs permission" (original untouched). Suggest `MoveEvent.NeedsConsent(intentSender, ticket)`, or request `MANAGE_MEDIA` in onboarding.
- `onConsentResult` returns `Completed(null)` when the user declines (state already rolled back).
- `ExploreRepository.addSpace(LiveCollection)` has no collection parameter, so it returns `NotFound`. Pin live collections via a new member.
- `MediaDetailsRepository.setDateOverride` does not move the item in the timeline (sort key unchanged). TODO: make sync honour overrides.
- Excluded folders are hidden from catalog search and the vector scan. The ML runtime should also skip them; it has no API for that yet.

## Other assumptions and TODOs
- Zone-less EXIF times are read in the device zone (as MediaStore does). `DateDetails.utcOffsetSeconds == null` means "format in the device zone, show no zone".
- No offline gazetteer: `placeName` is always null and Places/Explore stay empty until one lands.
- Grid glyph setting and reference staleness interval are hard-coded defaults; they should read `SettingsStore`.
- Provenance is keyed by (media id, revision), not content fingerprint. C2PA is detected but not validated (P1.5). Integration must schedule the bulk pass `ProvenanceIndexer.indexPending()` (charger/idle worker).
- `generated_renders` is owned here but written by the generation service (`DetailsDao.upsertGenerated`). Render files are deleted by that service; `ReferencePhotoStore.remove(alsoDeletePreviews)` only drops the rows.
- Semantic scales: the first vector batch of a model fixes the per-dim int8 scales (max |x| × 1.25 / 127). Better: the runtime supplies corpus scales. `MIN_SCORE` and the strength tiers are uncalibrated.
- `.nomedia` detection is best effort (`folders.has_nomedia`, nothing sets it yet: scoped storage hides non-media files).
- Wardrobe cutouts are rectangular JPEG crops until masks exist. Item retrieval vectors need `embedGarment`.

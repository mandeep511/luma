# core/database: the catalog

## 1. What it does
The Room 3 SQLite catalog (`luma-catalog.db`, bundled SQLite driver): media metadata plus every
Gallery-side table (folders, collections, trash, edits, search, people, wardrobe). SQL triggers
keep the derived summaries exact, so no read ever scans the library.

## 2. Entry points
| Symbol | File |
|---|---|
| `LumaDatabase` (v6), `DatabaseProviders` (Metro) | `LumaDatabase.kt` |
| `LumaDatabase.configure(builder)`: driver, migrations, triggers; **every builder uses it** | `LumaDatabase.kt` |
| `Migrations.MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`, `MIGRATION_4_5`, `MIGRATION_5_6` | `Migrations.kt` |
| `CatalogTriggers` | `CatalogTriggers.kt` |
| DAOs: `MediaDao`, `SourceDao`, `FolderDao`, `LibraryDao`, `DetailsDao`, `SearchDao`, `PeopleDao`, `WardrobeDao`, `MemoriesDao` | `dao/` |
| `TimelineSql` (raw keyset/seek statements for All) | `dao/TimelineSql.kt` |
| Entities | `model/*Entities.kt`, `MediaEntity.kt`, `FolderEntity.kt`, `MediaFtsEntity.kt` |

## 3. How it works
Tables by area (entities in `model/`):
| Area | Tables |
|---|---|
| Catalog | `media`, `sources`, `date_buckets`, `folders`, `folder_prefs`, `media_fts` (FTS5) |
| Library | `collections`, `collection_members`, `favorites`, `trash`, `move_ops`, `move_items` |
| Details | `media_metadata` (EXIF cache per revision), `media_overrides`, `edit_recipes`, `ai_provenance`, `generated_renders` |
| Search | `media_text` (OCR, stamped with the source revision), `media_objects` (COCO labels per revision), `media_documents` (semantic paper labels per revision), `media_vectors`, `vector_spaces`, `search_recent`, `explore_spaces`, `kv_state` |
| People | `persons`, `faces`, `face_clusters`, `face_constraints` |
| Wardrobe | `cutouts`, `wardrobe_items`, `wardrobe_views`, `garment_observations`, `wardrobe_scans`, `outfits`, `outfit_pieces`, `outfit_previews`, `reference_photos` |
| Memories | `memory_stories` (+ `detail_json`), `memory_items`, `memory_read_items`, `memory_story_state`, `memory_hidden_ranges`, `memory_hidden_refs`, `memory_type_prefs`, `memory_person_blocks`, `memory_place_blocks`, `memory_subjects`, `memory_surface_log`, `memory_selection_cache`, `memory_buckets` |

Key `media` columns and indices:
- Ids are AUTOINCREMENT, so `id` doubles as the ingest sequence (timeline snapshots hold back `id > S`).
- `accessible` = scope (0 means out of grant or detached, never deleted). `hidden` = Gallery bits
  (1 Trash, 2 excluded). Visible means `accessible = 1 AND hidden = 0`.
- Each sort has a precomputed local day column. Indices are `(accessible, hidden, day_X, key_X, id)`
  for Taken/Added/Modified, so timeline pages are a single range.
- `(folder_id, accessible, sort_taken, id)` serves folder pages and the cover probe.

Triggers (`CatalogTriggers`, created on every open, same transaction as the row change):
```
media INSERT/UPDATE/DELETE ─▶ date_buckets (3 counters/day, visible rows)
                           ─▶ folders.item_count / cover / latest (not in Trash)
                           ─▶ media_fts (name, path)
                           ─▶ collections.item_count (visibility flips), mirrored sort keys
media DELETE ─▶ cascade: members, favorites, trash, metadata, overrides, OCR, vectors,
                provenance, edits, faces (+constraints), candidate observations, memory items/reads/hidden refs
collection_members INSERT/DELETE ─▶ collections.item_count
media INSERT/UPDATE/DELETE + favorites ─▶ memory_buckets (per kind/day counts)
```

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| Triggers for derived counts | Exact and in the same snapshot as rows, O(log n) | Periodic recount; app-side counters (drift) |
| Bundled SQLite | Same version and FTS5 everywhere, row values | Platform SQLite (OEM variance) |
| No foreign keys | Cascades stay explicit in one trigger; Room FK validation adds friction to migrations | `ForeignKey(onDelete = CASCADE)` |
| Enum ordinals for stable enums, names for long ones (`GarmentCategory`) | Compact vs reorder-safe | Ordinals everywhere |
| Vectors as BLOB rows, scanned in memory | Room is the commit point; the scan is RAM-resident | sqlite-vec |
| Keyset row-value SQL in raw queries | Room's verifier and row values; index-range plans | OFFSET paging |

## 5. Performance contracts
- No query on a user path scans `media`. Timeline, folder, collection, person and favorites pages
  are index ranges. Exceptions are bounded and off the UI path: bulk provenance paging, the
  vector visibility bitmap (covering index range) and filter-only search.
- Flows used by grids observe small tables. Any flow touching `media` is invalidated by every
  sync batch, so keep it cheap and add `distinctUntilChanged` upstream.
- Triggers must stay O(log n) per row: index probes only, no aggregates over `media` (the cover
  probe reads the first row of an index range).

### The writer floor (`CatalogWrites`)
One writer connection serves every write. Two rules keep a starved writer from becoming a silent
stall (the 16 November 2026 incident: no catalog write landed for over half an hour and the vault
move never inserted its row):

- **Contention throws.** Room 3.0.3 defaults to `onTimeout = PRINT_AND_RETRY`, so an acquire
  timeout printed a stack trace and retried forever. `CatalogWrites.makeTimeoutsVisible` switches
  the pool to throw at open (Room exposes no builder option; the switch is best-effort and logged if
  a future version moves the internals). A contended write now fails, and the surface reports it.
- **A started transaction finishes.** `LumaDatabase.criticalWrite` wraps a DB-only transaction in
  `NonCancellable`, so a caller's deadline or screen cancellation cannot abandon it half-acquired.
  Use it for short, committed transitions (vault moves, the vector index's sequence watermark) —
  never for a body that copies bytes, calls MediaStore or awaits a flow.

## 6. How to extend
- **Add a column/table:** edit or add the entity, add it to `@Database(entities)` → bump
  `version` → add `MIGRATION_n_n+1` to `Migrations.ALL`, mirroring Room's DDL (`Migrations.table/index`
  helpers; index names `index_<table>_<cols>`; `NOT NULL` defaults via `@ColumnInfo(defaultValue)`).
  Build to export `schemas/.../<n+1>.json` and commit it.
- **Change a trigger:** edit `CatalogTriggers.statements`, keep the name in `names`, and drop it
  in the next migration (`CatalogTriggers.dropAll`), because `IF NOT EXISTS` keeps the old body.
- **New side table keyed by media:** add a `DELETE` to `media_cascade_delete`. If the row is
  derived from the file's contents, also delete it from `media_analysis_revision` (a revision change
  invalidates it in the same transaction) and stamp the row with the revision it describes.
- **New page query:** row-value keyset over an index whose prefix matches the filter. Assert the
  plan in a test (`TimelineQueriesTest.queryPlan`).

## 7. Wiring
`DatabaseProviders` provides the database and DAOs in `AppScope` with the IO query context.
Convention plugin `luma.android.room` (KSP Room compiler, schema dir `core/database/schemas`).

## 8. Gotchas & TODOs
- `1.json`–`3.json` are historical exports; `4.json` (semantic document labels), `5.json`
  (memories) and `6.json` (provider detail + blocked places) are compiler generated and match
  (memories) and `6.json` (`media_text.lines` for OCR line boxes) are compiler generated and match
  `Migrations.MIGRATION_3_4`/`MIGRATION_4_5`/`MIGRATION_5_6`.
  `media_analysis_revision` deletes text, objects and document labels in the same transaction, so
  old contents never answer after a file change. Run `CatalogMigrationTest` against every migration
  before shipping.
- `media_text.lines` holds `OcrLineCodec` data. Since 16 November 2026 the codec writes `v2|…`
  with derived word boxes inside each line; rows written earlier (`n|…`) still decode with no word
  geometry. This is a text-column format change, not a schema change; it did not bump the Room
  version (then 8). The current schema is **10**: 9 added `vault_entries`, 10 added `cutout_hint`.
- Memories keep their bucket index exact with triggers; changing a `memory_bucket_*` body requires
  dropping it in a migration. `memory_hidden_refs` is a relation, not a counter: overlaps compose,
  and the read gate also checks range days so later imports are covered.
- Room `@Update` rewrites every column. That fires `UPDATE OF` triggers, so every trigger has
  a `WHEN` that tests real changes.
- `kv_state.key` and `cutouts.key` are keywords; quote them with backticks in SQL.
- Provenance rows key on (media id, revision) until content fingerprints exist here.

## 9. Tests
The database has no test sources of its own. Catalog behaviour is tested in `core/data/src/test`
(`TestCatalog` builds an in-memory DB via `LumaDatabase.configure`): `SourceSyncerTest` (bucket
triggers), `TimelineQueriesTest` (plans), `CatalogV2Test` (folders, trash, cascades, collection counts).

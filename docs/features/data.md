# core/data: repositories

## 1. What it does
The only layer features talk to. It implements the contracts in `app.luma.core.data.api`
([contracts](../architecture/contracts.md)) and the All-grid read model. It sits on the Room catalog
([database](database.md)), the source adapters ([media](media.md)) and the ML runtime ([ml](ml.md)).

## 2. Entry points
| API | Implementation (`app.luma.core.data…`) |
|---|---|
| `TimelineRepository`, `MediaRepository`, `FolderRepository` (legacy) | `CatalogRepositories.kt` |
| `ViewerNeighborsRepository` (bounded All/folder/manual-collection bidirectional pages) | `ViewerNeighborsRepository.kt` |
| `LibrarySync` | `sync/CatalogLibrarySync.kt` + `sync/SourceSyncer.kt` |
| `FoldersRepository` (+ move/copy) | `library/CatalogFoldersRepository.kt`, `library/MoveEngine.kt` |
| `CollectionsRepository`, `FavoritesRepository` | `library/CatalogCollectionsRepository.kt`, `library/CatalogFavoritesRepository.kt` |
| `TrashRepository` | `library/CatalogTrashRepository.kt` |
| `PhotoActionRunner` (trash, Locked move in/out, Locked delete and their consent handshake) | `action/PhotoActionRunner.kt` |
| `PhotoActionSession` (a surface's outcome/consent/share window onto the runner) | `action/PhotoActionSession.kt` |
| `MediaDetailsRepository`, `EditRepository` | `details/CatalogMediaDetailsRepository.kt`, `details/CatalogEditRepository.kt` |
| `SearchRepository`, `ExploreRepository` | `search/CatalogSearchRepository.kt` (core in `SearchEngine`, `FlatVectorIndex`), `search/CatalogExploreRepository.kt` |
| `PeopleRepository` | `people/CatalogPeopleRepository.kt` |
| `MemoriesRepository` | `memories/CatalogMemoriesRepository.kt` (+ `MemoriesGenerator`, `MemorySelection`, `MemoryWindows`) |
| `WardrobeRepository`, `ReferencePhotoStore` | `wardrobe/CatalogWardrobeRepository.kt`, `wardrobe/EncryptedReferencePhotoStore.kt` |
| `ProvenanceRepository` | `provenance/CatalogProvenanceRepository.kt` (+ `ProvenanceIndexer`) |
| `IndexingStatusSource`, `IndexingControl` | `indexing/MlIndexing.kt` |
| `GenerationService` | `generation/` (see [generation](generation.md)) |

## 3. How it works
```
MediaStore ─▶ SourceSyncer (batches, diff) ─▶ media rows ─▶ triggers ─▶ date_buckets, folders, fts, counts
                                                   │
features ◀── repositories (Room flows + keyset pages) ◀┘
              ▲                 ▲
   MlGateway (CoreMlGateway) ── MlResultsBridge (vectors, OCR, faces into the catalog)
```
- **Timeline (All grid).** `layout(sort)` reads `date_buckets` and `MAX(id)` in one read
  transaction, so a `TimelineLayout` is primitive arrays. `block()` does a keyset continuation, or a
  day seek plus an in-day offset for far jumps (`TimelineSql`). `snapshotSeq` holds back newer rows.
  `CatalogVersion` tells the grid whether rows only arrived ("New items") or mutated (re-snapshot).
- **Sync.** One worker, coalesced requests, immediate first observer delivery then at most one
  latest signal per 250ms (continuous notifications cannot postpone sync indefinitely). Per volume it runs a no-op,
  incremental (generation) or full scan, then reconciles. Each batch resolves folders, keeps the
  Gallery `hidden` bits and spots external trash restores. Scope loss hides rows; it never deletes.
  After the volumes: one-time folder backfill, EXIF date backfill, expired-trash purge. EXIF
  enrichment checks for pending fresh-media work between files, commits completed results and
  leaves unread files pending for the next pass. Activity resume requests reconciliation even
  when permission level is unchanged; it does not require a new observer event.
- **Visibility.** `media.accessible` is scope. `media.hidden` is Gallery state (1 = Trash,
  2 = excluded folder). Every user-facing query filters `accessible = 1 AND hidden = 0`.
- **Undo.** Each repository registers the inverse of a commit in `util/UndoRegistry`
  (owner-scoped, 64 entries, single use).
- **Search.** `SearchEngine.plan` turns phrases into filters ("AI images", "August 2026", person
  names). Phases: Coarse (FTS + filters, or Hamming order for image queries), then Final (+
  semantic). `FlatVectorIndex` keeps 256-bit signs + 256-D int8 resident; prefilter K=500, then int8
  rerank, after the visibility/scope bitmap.
- **Moves.** Journaled in `move_items` before each effect. Same volume: rewrite `RELATIVE_PATH`.
  Otherwise: pending copy, verify, publish, then delete the source. `recover()` runs on sync start.
- **Photo actions.** `PhotoActionRunner` is the one write path behind the grid batch bar and the
  viewer More sheet. It wraps `TrashRepository.trash`/`onConsentResult` and the vault's
  `moveIn`/`onMoveConsent`/`moveOut`/`delete`, keeps the small in-memory ticket bookkeeping a
  configuration change needs, and returns a typed `PhotoActionOutcome` (trashed, moved, deleted,
  needs consent, declined, failed). Availability is a separate pure rule in `core:model`
  (`PhotoActions`); the words are in `core:designsystem`. Undo tokens belong to the repository that
  wrote, and the runner only forwards them.
- **Memories.** `CatalogMemoriesRepository` builds date stories from bounded day/range lookups and
  the trigger-maintained `memory_buckets`, adds trips/places (EXIF coordinates), similar-shot bursts
  (stored vectors or dHash), annual counts and object-label themes, applies one policy gate, selects
  with deterministic caps/cooldowns, and persists the ordered list (`memory_selection_cache`). Feed
  reads never scan `media`; `materialize` is checkpointed by catalog/feature/people stamp, policy
  revision, local day and consent. See [memories](memories.md).

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| Hidden bit on `media`, ahead of `day` in the timeline indices | Trash/exclude stay O(index range), and sync never clobbers it | Reusing `accessible` (sync revives it); filter after the index (breaks the OFFSET seek) |
| Counts and covers by trigger | Opening Folders/Collections reads tiny tables | Counting at read time |
| Flat in-memory vector scan | Exact privacy filtering, ms-level at 250k ([ml-runtime §6](../architecture/ml-runtime.md)) | HNSW/sqlite-vec |
| Literal hits first, semantic hits appended | Tiles under the finger never reorder | RRF re-sort per phase |
| Moves run in the app scope | Leaving the screen never stops a move halfway | Cancel-on-collector |
| JSON tree API (kotlinx) for recipes/queries | No compiler plugin; lenient towards newer writers | org.json; serialization plugin |
| `MlGateway` adapter | `:core:ml` names change in one file | Calling `Ml` from repositories |

## 5. Performance contracts
- Every `suspend` function is main-safe (`withContext(io)`), and every flow uses `flowOn`. No DB,
  JSON, decode or crypto on Main.
- Pages are keyset with row values (`library/PageSql.kt`, `TimelineSql`); no OFFSET over the library.
- Flows read small tables (`folders`, `collections`, `favorites`) and use `distinctUntilChanged`.
  Live numbers are throttled: coverage 1 Hz, candidate tray 1 Hz, indexing 4 Hz, search phases ≥ 250 ms apart.
- The vector scan allocates nothing per item: heap arrays are reused under the index lock. The
  visibility bitmap is rebuilt only after `media` invalidation.
- Bind lists are chunked to ≤ 900 (`util.bindChunks`).

## 6. How to extend
- **New repository:** put the interface in `api/` (contract change, see contracts.md) and the
  impl in a package here with `@Inject @SingleIn(AppScope::class) @ContributesBinding(AppScope::class)`.
  Inject `LumaDatabase` + `@Dispatcher(IO)` + `Clock`. Return `Outcome` through `util.guarded`, and
  register an undo with `UndoRegistry` for reversible changes.
- **New table/column:** see [database](database.md) §6. If a media delete should remove it, add it
  to the cascade trigger.
- **New search filter:** add it to `SearchScope` (model), then `ScopeSql.build` and `SearchQueryCodec`.
- **New ML result kind:** add a flow to `MlGateway`, map it in `CoreMlGateway`, commit it in
  `MlResultsBridge`. Paged transports go through `AnalysisPaging` (bounded cursor, null page = "no
  news", no advance = stop the cycle); the commit re-checks visibility, revision and consent inside
  the write transaction, and a replay must be idempotent.
  OCR and object labels are the two delivered examples: `writeOcr` (empty read clears older text)
  and `writeObjects` (a record replaces the photo's whole label set).

## 7. Wiring
- All bindings are `@ContributesBinding(AppScope::class)`. `:core:data`, `:core:database` and `:core:media` are direct `:app` deps.
- Deps: `:core:database`, `:core:media`, `:core:ml`, `:core:preferences`, Room 3,
  `kotlinx-serialization-json`, `tink-android`.
- `LibrarySync.start()` (from `:app`) also starts `MlResultsBridge` and move recovery.
- `src/main/AndroidManifest.xml` declares normal `ACCESS_NETWORK_STATE` permission for
  `AndroidNetworkStatus` validated-network and unmetered checks. The library owns this contract for
  standalone lint and manifest merging; it requires no runtime permission request.

## 8. Gotchas & TODOs
- The open contract gaps are in `core/data/IMPLEMENTATION_NOTES.md`: consent for trash undo and
  moves, date overrides not re-sorting, region/garment embeddings, object page production in `:ml`.
- OCR ingestion obeys `AiUnderstandEnabled` and `AiReadText`. The library plan also names
  `IndexSpace.Text` only while `AiReadText` is on, because the runtime seeds DAG roots per space;
  turning the setting off stops new plans and ingestion immediately. Already-queued OCR ledger work
  is not cancelled by the data layer (that needs a text flag on `IndexPolicy`, runtime-owned).
  `AiTextLanguages` has no script mapping in the page contract yet (TODO in `CoreMlGateway`), so it
  is not applied.
- Object labels are stored lowercase so `media_objects.label` is an index probe; the UI sentence-
  cases them for display.
- Trash consent tickets live in memory. An unconfirmed mirror row older than 10 min is treated as
  restored when MediaStore still reports the item.
- Live collections cache their evaluation per catalog stamp; the first page after a change re-runs the query.
- People consent lives in `kv_state` (`PeopleConsent.KEY`). Without it, flows are empty and commands fail with `AccessRevoked`.
- TODO: gazetteer place names, a grid-glyph setting, C2PA validation, the bulk provenance schedule.

## 9. Tests
`core/data/src/test` (Robolectric + bundled SQLite JVM, `TestCatalog`). Run with
`./gradlew :core:data:testDebugUnitTest`.
| Test | Covers |
|---|---|
| `TimelineQueriesTest` | layout/blocks, keyset vs seek, query plans (no scans/sorts) |
| `SourceSyncerTest` | diffing, scope vs deletion, bucket triggers, EXIF backfill |
| `CatalogV2Test` | folder triggers, exclusion, Trash + undo, cascades, collection counts, folder paging, vector visibility |
| `PhotoActionRunnerTest` | trash token, consent grant/deny, unknown ticket, Locked move-in consent, move-out/permanent delete, Undo forwarding |
| `CodecsTest` | recipe/query JSON, FTS expression, snippets, date phrases |

## Integration update (9 October 2026)

CoreMlGateway now maps the real ML client API and CatalogAssetRefResolver supplies bounded readable, visible catalog metadata. The compile pass required local snapshots of nullable projection fields in edit state, media details and search evidence: Kotlin cannot smart-cast public properties from a separately compiled database module. Null semantics and user-facing behavior remain the same. Catalog schema v2 was exported by Room.


The host migration test reads the committed v1 schema through the Gradle-provided luma.catalogSchemas directory and upgrades a real SQLite library to v2. This avoids Android unit-test classloader filtering of an added schema classpath directory. Migration verification now passes in integration-build-14.log, alongside PeopleConsentIntegrationTest and ReferenceThumbnailTest.

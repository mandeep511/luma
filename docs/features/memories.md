# Memories (`:core:data` + `:core:database`)

## 1. What it does
Rediscovery backend for Gallery/Luma: **on this day**, rolling **week** and **month** recaps, a **person over years** chronology, **trips and places** from EXIF coordinates, **similar-shot** bursts, an **annual recap** with checkable counts, and **themed** stories from existing object labels. The engine is metadata/local-signal first; no network, no reverse geocoder, no fabricated city or person. There is no Compose screen, route or `:app` wiring here; the UI agent owns surfaces. Policy (hidden dates, hidden people, hidden places, disabled types, scope/trash) is applied by one gate on membership, cover, counts, titles, export and notifications.

## 2. Entry points
| Symbol | File |
|---|---|
| `MemoriesRepository` (contract) | `core/data/src/main/kotlin/app/luma/core/data/api/MemoriesRepository.kt` |
| `CatalogMemoriesRepository` (implementation, Metro binding) | `core/data/.../memories/CatalogMemoriesRepository.kt` |
| `PeopleConsentSource`, `SettingsPeopleConsentSource` (face-grouping gate) | `core/data/.../api/PeopleConsentSource.kt`, `.../people/SettingsPeopleConsentSource.kt` |
| `PerceptualHasher`, `AndroidPerceptualHasher` (dHash/sharpness fallback) | `core/data/.../api/PerceptualHasher.kt`, `.../memories/AndroidPerceptualHasher.kt` |
| `MemoryId`, `MemoryCard`, `MemoryStory`, `MemoryGeo`, `MemoryStats`, `MemoryThemeInfo`, `MemoryDetail`, `MemoriesPolicy`, `MemoryNotification`, `MemoryDebugDump` | `core/model/.../Memories.kt` |
| `MemoriesDao` (stories, items, read state, policy, buckets, places, selection cache, provider queries) | `core/database/.../dao/MemoriesDao.kt` |
| Entities (`memory_*`) | `core/database/.../model/MemoriesEntities.kt` |
| Date policy (`on-this-day`, Feb 29, nearby, recap windows) | `core/data/.../memories/MemoryWindows.kt` |
| Candidate generation | `core/data/.../memories/MemoriesGenerator.kt` |
| Trips/places | `core/data/.../memories/PlaceProvider.kt`, `MemoryGeoMath.kt` |
| Similar shots | `core/data/.../memories/SimilarShotsProvider.kt` |
| Annual recap | `core/data/.../memories/AnnualRecapProvider.kt` |
| Themes | `core/data/.../memories/ThemedProvider.kt`, `MemoryThemes.kt` |
| Selection, cooldowns, caps, balance | `core/data/.../memories/MemorySelection.kt` |
| Tests | `core/data/src/test/.../memories/` |

## 3. How it works
```
catalog (media days, buckets, favourites, people, places, objects, vectors)
   │  bounded point lookups / index ranges / tight bursts
   ▼
MemoriesGenerator ── on this day, week, month, person, annual, trips, places, similar, themes
   ▼
MemoriesPolicy gate ── hidden dates, scope/trash, disabled types, blocked people/places
   ▼
MemorySelection ── min items, media/person/place/theme caps, cooldowns, one per day/event, balance
   ▼
persist stories + sparse item ranks + structured detail + selection cache (checkpointed)
   ▼
observeFeed / observeStory ── small-table reads, never recompute on rotation
```
- **Story identity is content-independent where the basis allows**: `on_this_day:2026-11-14`, `recent_week:<endDay>`, `recent_month:<year-month>`, `person:<id>`, `annual:<year>`, `theme:<id>`, `place:<key>`, `trip:<start>:<cell>`, `similar:<day>:<minMediaId>`. Regeneration keeps read state and user edits.
- **On this day** combines every matching previous year into one story (newest first, at most 8 frames/year). Feb 29 matches only leap years exactly; without a leap-year match (or with no exact day) it shows a **labelled nearby window** (`Near this day`, `approximateDate = true`) within ±7 days. Capture days are the ingest-zone `day_taken`; only "today" uses the current device zone.
- **Recaps** are the last seven local days and the month-to-date (from the 10th) or previous complete month. Items are grouped into events by a 6-hour capture gap, bounded to the largest events, then shown chronologically.
- **Person over years** uses one existing user-named `persons` row, samples at most six distinct years with one best frame per year, and requires at least two years/three items. Gated by the live `ai.faces` setting. No identity merge, no age inference.
- **Trips** are time-gap + coordinate clusters: sessions break on an 18-hour gap or an 80 km jump; sessions merge across a 48-hour/200 km boundary; a trip needs ≥2 days, ≥3 items and either ≥50 km from the median located area or ≥80 km internal span. **Places** are recurring coordinate cells or existing `place_name` groups with ≥6 items and either two years or four days. A name appears only when the catalog already has one; otherwise the card is `Trip`/`Place` and `MemoryGeo` exposes the centroid, window and stable key. No network, no map, no guessed city.
- **Similar shots** are **temporal bursts only** (≤4-second gaps, same day, max 8 frames). A stored 256-bit image vector is preferred (Hamming ≤72); otherwise a 64-bit dHash over a small decoded thumbnail (Hamming ≤12). Semantic neighbours are never consulted, so lookalike scenes on different days never merge. Membership is ordered by capture time; the computed best-shot cover uses thumbnail sharpness then resolution (user cover wins); `unstack` hides the story without deleting frames.
- **Annual recap** appears from 15 December (year-to-date, labelled "so far") through 31 January (completed previous year). Counts come from the same gate: photos/videos, distinct days, places only when derivable (named or coordinate cells), named people only with consent and no block. `partial` is true when a source is not full-access or rows are inaccessible. Coverage states the denominator.
- **Themes** come only from current COCO object labels (`media_objects`) in a closed six-theme vocabulary, with a 0.45 score floor, ≥4 distinct photos, and the semantic document verdict as a veto. A theme with <6 photos or average score <0.55 keeps a neutral `Photos from …` title; `MemoryThemeInfo` still carries the basis and confidence.
- **Rank resume**: `memory_items.position` is sparse (0, 1000, …). Regeneration appends new items and never renumbers survivors. Resume is the first item with `rank > memory_story_state.furthest_rank`; per-item seen rows key on `(story_id, media_id)` and the item revision, so a replaced file is not treated as seen.
- **Cover** is the pinned override if it passes the gate, else a computed provider cover (burst best shot) if eligible, else the best passing member. A suppressed cover falls back; it never fails the story. User removal is kept as an `EXCLUDED` item.
- **Counts and subtitles** are computed from post-policy items on every read. Annual stats are the one intentional exception: they are precomputed from the same gate at materialization so the year counts are exact; a policy change rematerializes them. `MemoryDetail.totalItems` exposes the full basis when the reader shows a bounded sample.
- **Policy application**: candidate queries exclude hidden ranges inline; reads re-check scope, trash, hidden refs/ranges and the range itself; person blocks remove the subject and mask the title; place blocks drop the whole trip/place card; notifications resolve again at post and tap time.

### States the UI must distinguish
| Result | Meaning |
|---|---|
| `MemoriesFeed.state = NotReady` | no materialization for this catalog/policy/day yet; never render "no memories" |
| `Empty` | materialization ran, nothing eligible |
| `Ready` | ordered persisted list |
| `Disabled` | every creation type is off |
| `MemoryNotification.Suppressed(reason)` | type disabled, blocked person/place, date-hidden, dismissed or empty after policy |
| `MemoryNotification.Expired` | story is older than its notification TTL |
| `MemoryNotification.NotFound` | no such story |

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| One story per day combining years | One card per day; G12's one-per-day rule | One story per previous year (dropped extras lose content) |
| Window days describe the reference day; item days stay on items | A 2019 anniversary shown in 2026 is honest; recaps keep real bounds | Pretending an item was captured on the reference day |
| Feb 29 exact-only, then labelled nearby | Never invent an anniversary; explicit and testable | Mapping Feb 29 to Feb 28 as if identical |
| Sparse integer ranks, never renumbered | Resume survives inserts/deletes (G13/G14) | Array index or capture timestamp |
| Hidden dates as ranges + per-media refs | Overlaps compose; originals never change | Boolean per photo; counter-only |
| Place blocks by `MemoryGeo.key` | A coordinate-only place needs no name; one card can be dropped without touching photos | Hiding by guessed city name |
| Trips from local gaps/coordinates | Works offline; no visit history is claimed | Server-style place clustering or a map |
| Similar shots strictly temporal | Keeps semantic neighbours a separate relation | Global embedding clusters |
| Annual counts precomputed at materialization | Exact year totals survive a bounded member sample | Recomputing counts from the 12 displayed months |
| Themes from object labels + document veto | Credible existing signal; no fabricated theme from a colour | A new classifier or unlabelled guesses |
| Our own ranking/cooldown constants | Proprietary weights were not recovered (G7-G19, S10); transparency beats a fake parity claim | Pretending a formula is Google's/Snapchat's |
| People from existing `persons`/`faces` | No parallel identity system; corrections and blocks win | Auto-merging across years |

## 5. Performance contracts
- Never scans `media` on open. Reads are point/range lookups: `(accessible, hidden, day_taken, …)`, bucket `(kind, day)`, story/member ids, small policy tables.
- Bounded work per materialization: 30 anniversary years, 6 anniversary years, 4 nearby years, 24-48 frames/story; 240-600 recap rows; 12 people × 400 face rows; 3,000 located rows over 2 years for trips and 4,000 over 6 years for places; 1,200 burst images over 1 year; 1,000 year members; 1,500 object rows over 6 years.
- Buckets are trigger-maintained; an anniversary is a point lookup. The checkpoint also includes a cheap feature stamp (`media_objects` max rowid, `media_vectors` max seq, `media_metadata` max read time, `media_documents` max update) so new labels/vectors/coordinates trigger a rebuild without a full media scan on every feed read.
- `materialize` is cancellable, idempotent and checkpointed by `(catalog stamp, feature stamp, people stamp, policy revision, local day, consent)`. An unchanged open reuses the persisted list.
- All DB work is on `@Dispatcher(IO)`; flows emit complete immutable snapshots and do **not** write. The dHash decodes only tight-burst thumbnails, at most 8 per candidate.
- Soft-deletes only: short-lived date stories older than 120 days are `is_deleted=1`; long-window stories (person/trip/place/annual/theme) are kept. Originals and read state are untouched.

## 6. How to extend
- **New provider**: add a `MemoryType` id in `MemoryCodec`, a `Candidate` builder with bounded queries and a stable `eventKey`, a `minItems`/cooldown entry in `SelectionPolicy`, and a detail payload if the UI needs more than title/subtitle. Add tests and a debug reason.
- **New policy axis**: store it in its own small table, load it in `loadPolicy`, add one predicate to `passes`/`buildStory`, and cover membership + cover + notification in tests. Keep one gate.
- **New selection rule**: add it to `MemorySelection.select` with a `MemoryReason`; keep it a pure function of `(candidates, policy, exposure, now)`.
- **New notification surface**: call `resolveNotification` at post and tap time; never use a stored title or cover without re-resolution.
- **New title style**: keep it grounded in selected items/dates/people/places/objects; never invent a place, person or life event.

## 7. Wiring
`CatalogMemoriesRepository`, `SettingsPeopleConsentSource` and `AndroidPerceptualHasher` are Metro `@ContributesBinding(AppScope)` providers; `SystemZoneSource` binds `ZoneSource`. `core:data` is already a direct `:app` dependency, so the graph picks them up with no `:app` edit. The catalog is v6 with `MIGRATION_5_6` (story detail JSON + `memory_place_blocks`); `core/database/schemas/.../6.json` is committed. No manifest or route changes.

## 8. Gotchas & TODOs
- Titles are deterministic English date/place/theme labels. The UI may localise from the structured fields or override with `setTitle`.
- `recordImpression` is a UI responsibility: call it when a card actually becomes visible. Recap cooldowns are per type; person cooldowns per person; place/theme caps are per stable key.
- `materialize` must run when the home surface opens and after a sync; a changed catalog reports `NotReady` until it does.
- Trips/places expose coordinates; never render them as a guessed city. A catalog `place_name` is the only allowed name, and `setPlaceBlocked(geo.key)` drops the card.
- Similar-shot thresholds and sharpness are our heuristics; do not present them as objective quality. `unstack` is reversible, never deletes.
- Only genuinely blocked work remains: pets need a separate pet detector; notifications/widget/secondary-screen delivery need product sign-off and a scheduling policy; cinematic export needs a renderer and licensed audio. None of these is stubbed as if alive.

## 9. Tests
`core/data/src/test/.../memories/`: `MemoryWindowsTest` (Feb 29, nearby, week/month bounds, labels), `MemorySelectionTest` (one-per-day, event/place/theme/person/media caps, cooldowns, balance, determinism, feed cap), `MemoriesEngineTest` (anniversary, Feb 29, sparse, recaps, hidden-range overlap + originals, type disable, post-policy counts, cover fallback, rank resume insert/delete, dismiss/restore, consent/block/show-less, notification states, checkpoint, dump, buckets, remove/undo), `MemoriesProvidersTest` (trips/places + blocks, vector and pHash bursts, best-shot cover, unstack/undo, annual counts/partial/season/blocks, themes/document veto/low confidence, feature-stamp rebuild, trip resume), `MemoryThemesTest` (closed vocabulary and geo-cell stability). `CatalogMigrationTest` covers v1→v6, the seeded buckets, the detail column and place-block table. Run `.\gradlew.bat :core:data:testDebugUnitTest --tests "app.luma.core.data.memories.*" --tests "app.luma.core.data.CatalogMigrationTest"`.

## Implementation notes for the UI agent
Call order for the home surface:
1. `observeFeed()` render `state`: `NotReady` → loading, `Empty`/`Disabled` → copy, `Ready` → cards.
2. On open and after a sync: `materialize()` (safe/cancellable; no-ops when checkpointed).
3. When a card is actually visible: `recordImpression(card.id)` (once per showing).
4. On opening a card: `observeStory(id)`; use `items`, `card.resumeMediaId`/`resumeRank` and `seenCount`.
5. When the reader reaches an item: `markSeen(storyId, mediaId)`. Resume is rank-based; never use an item index.
6. Menu actions: `dismiss`/`restore`, `setCover`, `setTitle`, `removeItem`, `unstack` (+ `undo(token)`).
7. Settings: `observePolicy()`, `hideDateRange(epochDay, epochDay)`, `unhideDateRange(id)`, `setTypeEnabled`, `setPersonBlocked(personId, Block|ShowLess|null)`, `setPlaceBlocked(geo.key, true|false)`.
8. Export/share: use `story(id)` (already policy-filtered), not a cached card. Notifications/deep links: `resolveNotification(id)` at post and at tap; render `neutralTitle` on a lock screen.
9. Debug: `dump()` returns every candidate with its selection reason plus `render()`, which omits titles, names, coordinates and paths.

`MemoryCard.approximateDate` must change the label (`Near this day`). `MemoryCard.geo` supplies trip/place coordinates, the stable block key and any existing place name; `stats` supplies annual counts/coverage; `theme` supplies the closed theme id, label and confidence; `totalItemCount` is the full basis when `itemCount` is a bounded sample. `itemCount`/`seenCount` are post-policy: do not recompute them from cached items.

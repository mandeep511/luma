# Memories (`:core:data` + `:core:database`)

## 1. What it does
Rediscovery backend for Gallery/Luma: an **on-this-day** story, rolling **week** and **month** recaps, and a **person over years** story built from the existing consented people groups. Metadata first — dates, visibility, favourites and people rows are enough; no ML pass is required. There is no Compose screen, navigation or `:app` wiring here; the UI agent owns those. Policy (hidden dates, hidden people, disabled types, scope/trash) is applied by one gate on membership, cover, counts, titles, export and notifications.

## 2. Entry points
| Symbol | File |
|---|---|
| `MemoriesRepository` (contract) | `core/data/src/main/kotlin/app/luma/core/data/api/MemoriesRepository.kt` |
| `CatalogMemoriesRepository` (implementation, Metro binding) | `core/data/.../memories/CatalogMemoriesRepository.kt` |
| `PeopleConsentSource`, `SettingsPeopleConsentSource` (face-grouping gate) | `core/data/.../api/PeopleConsentSource.kt`, `.../people/SettingsPeopleConsentSource.kt` |
| `MemoryId`, `MemoryCard`, `MemoryStory`, `MemoriesFeed`, `MemoriesPolicy`, `MemoryNotification`, `MemoryDebugDump` | `core/model/.../Memories.kt` |
| `MemoriesDao` (stories, items, read state, policy, buckets, selection cache) | `core/database/.../dao/MemoriesDao.kt` |
| Entities (`memory_*`) | `core/database/.../model/MemoriesEntities.kt` |
| Date policy (`on-this-day`, Feb 29, nearby, recap windows) | `core/data/.../memories/MemoryWindows.kt` |
| Candidate generation | `core/data/.../memories/MemoriesGenerator.kt` |
| Selection, cooldowns, caps, balance | `core/data/.../memories/MemorySelection.kt` |
| Tests | `core/data/src/test/.../memories/` |

## 3. How it works
```
catalog (media days, buckets, favourites, people)
   │  bounded point lookups / index ranges
   ▼
MemoriesGenerator ── candidates (on this day, week, month, person)
   ▼
MemoriesPolicy gate ── hidden dates, scope/trash, disabled types, blocked people
   ▼
MemorySelection ── min items, media/person/event caps, cooldowns, one per day, old/recent
   ▼
persist stories + sparse item ranks + selection cache (checkpointed by catalog/policy/day)
   ▼
observeFeed / observeStory ── small-table reads, never recompute on rotation
```
- **Story identity is content-independent**: `on_this_day:2026-11-14`, `recent_week:<endDay>`, `recent_month:<year-month>`, `person:<id>`. Regeneration keeps read state and user edits.
- **On this day** combines every matching previous year into one story (newest year first, at most 8 frames per year). Feb 29 matches only leap years exactly; without a leap-year match (or with no exact day at all) it shows a **labelled nearby window** (`Near this day`, `approximateDate = true`) within ±7 days. A thin but real anniversary stays exact. Capture days are the ingest-zone `day_taken`; only "today" uses the current device zone, so a zone change shifts the reference day, never the recorded capture day.
- **Recaps** are the last seven local days and the month-to-date (from the 10th) or the previous complete month. Items are grouped into events by a 6-hour capture gap, bounded to the largest events, then shown chronologically. A recap is never presented as an anniversary.
- **Person over years** uses one existing `persons` row (user-named only), samples at most six distinct years with one best-quality frame per year, and requires at least two years/three items. It is gated by the live `ai.faces` consent setting (`PeopleConsentSource`), never merges identities or infers age.
- **Rank resume**: `memory_items.position` is sparse (0, 1000, …). Regeneration appends new items and never renumbers survivors. Resume is the first item with `rank > memory_story_state.furthest_rank`; per-item seen rows key on `(story_id, media_id)` and the item revision, so a replaced file is not treated as seen.
- **Cover** is the pinned override if it still passes the gate, else the best passing member (favourites and resolution first). A suppressed override falls back; it never fails the story. A user removal is kept as an `EXCLUDED` item, so regeneration cannot silently re-add it.
- **Counts and subtitles** are computed from post-policy items on every read. A hidden member lowers the count; no stored count is trusted.
- **Policy application**: candidate queries exclude hidden ranges inline; reads re-check scope, trash, hidden refs/ranges and the range itself; person blocks remove the subject and mask the title; notifications resolve again at post and tap time.

### States the UI must distinguish
| Result | Meaning |
|---|---|
| `MemoriesFeed.state = NotReady` | no materialization for this catalog/policy/day yet; never render "no memories" |
| `Empty` | materialization ran, nothing eligible |
| `Ready` | ordered persisted list |
| `Disabled` | every creation type is off |
| `MemoryNotification.Suppressed(reason)` | type disabled, blocked person, date-hidden, dismissed or empty after policy |
| `MemoryNotification.Expired` | story is older than its notification TTL |
| `MemoryNotification.NotFound` | no such story |

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| One story per day combining years | One card per day, no year lottery; G12's one-per-day rule | One story per previous year (dropped extras lose content) |
| Window days describe the **reference day**, item days stay on items | A 2019 anniversary shown in 2026 is honest; recaps keep real bounds | Pretending the item was captured on the reference day |
| Feb 29 exact-only, then labelled nearby | Never invent an anniversary; explicit and testable | Mapping Feb 29 to Feb 28 as if identical |
| Sparse fallback labelled `Near this day` | Honest for 3-photo libraries | Empty feed or a fake anniversary |
| Sparse integer ranks, never renumbered | Resume survives inserts/deletes; the single most reusable recovered mechanic (G13/G14) | Array index or capture timestamp |
| Hidden dates as ranges + per-media refs | Overlaps compose; removal of one range cannot unhide; originals never change | Boolean per photo; materialized counter only |
| Gate checks ref **and** range day | New imports into a hidden range are covered without a ref | Ref-only (misses later imports) |
| Persisted selection cache | Rotation and cheap opens show the same list; no per-frame work | Recompute in `observeFeed` |
| Our own ranking/cooldown constants | Proprietary weights were not recovered (G7–G19, S10); transparency beats a fake parity claim | Pretending a formula is Google's/Snapchat's |
| People from existing `persons`/`faces` | No parallel identity system; user corrections and blocks win | Auto-merging across years |
| Trips/places and similar shots deferred (P1) | Need a tuned coordinate heuristic and vector decoding; not metadata-cheap on every open | Shipping a guessed trip boundary |

## 5. Performance contracts
- Never scans `media` on open. Reads are point/range lookups: `(accessible, hidden, day_taken, …)`, bucket `(kind, day)`, story/member ids, small policy tables.
- Bounded work: 30 candidate years, 6 anniversary years, 4 nearby years, 24-48 frames/story, 240-600 range rows, 12 people × 400 face rows when consented.
- Buckets are trigger-maintained, so an anniversary is `SELECT count WHERE kind=1 AND day=?`; the current gate is a range existence check.
- `materialize` is cancellable, idempotent and checkpointed by `(catalog stamp, people stamp, policy revision, local day, consent)`. An unchanged open reuses the persisted list.
- All DB work is on `@Dispatcher(IO)`; flows emit complete immutable snapshots and do **not** write. No model inference on the main thread or in this layer.
- Soft-deletes only: stories older than 120 days are `is_deleted=1`; originals and read state are untouched. Media deletion cascades item/read/hidden-ref rows via the catalog trigger.

## 6. How to extend
- **New provider** (trip, place, similar shots): add a `MemoryType` id in `MemoryCodec`, a `Candidate` builder in `MemoriesGenerator` with bounded queries, a stable id, and a `minItems`/cooldown entry in `SelectionPolicy`. Add a test and the debug reason.
- **New policy axis**: store it in its own small table, load it in `loadPolicy`, add one predicate to `passes`/`buildStory`, and cover membership + cover + notification in tests. Keep one gate.
- **New selection rule**: add it to `MemorySelection.select` with a `MemoryReason`; keep it a pure function of `(candidates, policy, exposure, now)`.
- **New notification surface**: call `resolveNotification` at post and tap time; never use a stored title or cover without re-resolution.
- **New title style**: keep it grounded in selected items/dates/people; never invent a place or event. User titles set `MemoryEditedFields.TITLE` and survive regeneration.

## 7. Wiring
`CatalogMemoriesRepository` is `@Inject @SingleIn(AppScope) @ContributesBinding(AppScope)`; `SystemZoneSource` binds `ZoneSource` and `SettingsPeopleConsentSource` binds `PeopleConsentSource` to the live `ai.faces` setting. `core:data` is already a direct `:app` dependency, so the graph picks them up with no `:app` edit. The catalog is v5 with `MIGRATION_4_5`; `core/database/schemas/.../5.json` is committed. No manifest or route changes.

## 8. Gotchas & TODOs
- Titles are deterministic English date labels (`On this day`, `This week`, month names). The UI may localise from the structured fields or override with `setTitle`.
- `recordImpression` is a UI responsibility: call it when a card actually becomes visible. Recap cooldowns are per type and person cooldowns per person; per-person caps depend on it. `dismiss` is separate and longer.
- `materialize` must run when the home surface opens and after a sync; a changed catalog reports `NotReady` until it does.
- `unhideDateRange`/type/person changes rematerialize immediately; membership returns at the end of the rank list, not at its old rank.
- Person stories are P1 and consent-gated; without face consent the rest of memories still works.
- TODO: trips/places (EXIF coordinates, no inferred names), similar shots (temporal + existing vectors), annual recap, widget/notification scheduling and export renderer — deliberately left to later slices/UI.

## 9. Tests
`core/data/src/test/.../memories/`: `MemoryWindowsTest` (Feb 29, nearby, week/month bounds, labels), `MemorySelectionTest` (one-per-day, event cap, person/media caps, cooldowns, balance, determinism, feed cap), `MemoriesEngineTest` (multi-year anniversary, Feb 29 exact/nearby, sparse, recaps, hidden-range overlap + originals, type disable, post-policy counts, cover fallback, rank resume insert/delete, dismiss/restore, consent/block/show-less, notification states, checkpoint, dump, buckets). `CatalogMigrationTest` covers v1→v5 and the seeded bucket index. Run `.\gradlew.bat :core:data:testDebugUnitTest --tests "app.luma.core.data.memories.*" --tests "app.luma.core.data.CatalogMigrationTest"`.

## Implementation notes for the UI agent
Call order for the home surface:
1. `observeFeed()` render `state`: `NotReady` → loading, `Empty`/`Disabled` → copy, `Ready` → cards.
2. On open and after a sync: `materialize()` (safe/cancellable; it no-ops when checkpointed).
3. When a card is actually visible: `recordImpression(card.id)` (once per showing).
4. On opening a card: `observeStory(id)`; use `items`, `card.resumeMediaId`/`resumeRank` and `seenCount`.
5. When the reader reaches an item: `markSeen(storyId, mediaId)`. Resume is rank-based; never use an item index.
6. Menu actions: `dismiss`/`restore`, `setCover`, `setTitle`, `removeItem` (+ `undo(token)`); all are reversible except dismiss (restore is explicit).
7. Settings: `observePolicy()`, `hideDateRange(epochDay, epochDay)`, `unhideDateRange(id)`, `setTypeEnabled`, `setPersonBlocked(personId, Block|ShowLess|null)`.
8. Export/share: use `story(id)` (already policy-filtered) rather than the card or a cached list. Notifications/deep links: `resolveNotification(id)` at post and at tap; render `neutralTitle` on a lock screen and switch to the full card only after unlock.
9. Debug: `dump()` returns structured counts plus `render()`, which omits titles, names, coordinates and paths.

`MemoryCard.approximateDate` must change the label (`Near this day`), and `itemCount`/`seenCount` are already post-policy: do not recompute them from cached items. `ranking` and `subtitle` are ours and explainable, not a parity claim.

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

## 10. UI module and routes (`:feature:memories`)

The surface is its own feature module, not part of `feature:search`: Search owns finding, Memories owns rediscovery, and features may not depend on each other. `:app` owns the back stack and the cross-feature callbacks.

| Route | Screen | Placement |
|---|---|---|
| `MemoriesRoute` | `MemoriesScreen` | Child task above Explore |
| `MemoriesPersonRoute(storyId)` | `MemoriesPersonScreen` | Child task above the page; a chronology, not a pager |
| `MemoriesStoryRoute(storyId, origin…, startAtItemId)` | `MemoriesStoryScreen` | Overlay above the page/person; the page stays composed |

Host wiring:
- Explore receives `MemoriesExploreCard` as a slot (`memoriesCard`) from `:app`; Explore never imports the feature. The card shows up to three covers and the reason or an honest "No memories yet".
- All receives `AllMemoriesLine` as the `memoriesLine` slot inside its scrolling title item. It appears only for an exact On this day story and only while the stored toggle is on; a tap opens that story directly, with no source rect.
- `MainActivity` owns the manifest filters for `gallery://memories` (page), `gallery://memories/story/{storyId}` and `gallery://memories/person/{personId}`. It parses the URI into a `MemoriesLink` and hands it to `:app`, which resolves before pushing any route.
- `MemoriesDeepLinks` is the one parser/resolver for deep links, notification taps and widget taps. It returns ready/neutral; suppressed, expired and missing all produce the neutral page notice with no title, reason or name. `routesFor` puts a story or person above the page so Back lands on the page.
- A notification tap is a `gallery://memories/story/{storyId}` `PendingIntent`, so it uses exactly the same resolver as an external link. A widget tap opens the page.
- The old `EXTRA_DESTINATION = "memories:<storyId>"` route remains accepted for compatibility, but the notifier no longer uses it.

## 11. UI contract

**Page.** One task app bar ("Memories", overflow). Cards sit on canvas with no surface, elevation or gradient. Kicker (caption, muted), cover, title (serif headline for the hero, section for the rest), meta (body, muted), part-seen 2dp hairline. Hero 4:5 is reserved for an exact On this day; person is 1:1; everything else 3:2. The engine's twelve-card cap is authoritative. No "See all", no feed, no placeholder card.

**Card copy.** `MemoryCopy` is the one formatter: kicker is the reason (On this day / Near this day / This week / Month / Over the years / Trip / Place / Similar shots; Theme/Annual when their provider adds a type), title is the date/name from structured fields, meta is real post-policy counts plus years when the story spans years. A generic "Memory" kicker is the honest fallback for a type the UI does not yet know. The whole card is one TalkBack node: reason, title, meta, "Partly seen" when 0 < seen < total, "Opens this memory"; "More actions" is a custom action.

**Story.** Plate fit on canvas, caption below, pager with an end page, filmstrip, chrome toggle, counter, overflow. No scrim, no type on the photo, no full-bleed player. Resume is `resumeMediaId`/`resumeRank`; `startAtItemId` from a chronology row wins when present. Seen is written after a one-second settle and on close. End card offers Open All and Done; there is no date-scoped All jump yet, so the action is named "Open All", not a fabricated exact destination.

**Editing.** Story overflow: Why this (inline reason), Start over, Change cover, Edit title, Remove this photo, Hide this memory, Not now, Hide these dates. Every mutation calls the engine and offers Undo for the reversible ones; title saves silently. The card sheet carries Why this, Hide, Not now and Memories settings.

**Why this.** The reason is repeated verbatim in the sheet and story; it names only the window, person, place or theme the engine holds. No ranking explanation.

**Settings.** Until Settings › Library › Memories ships as a room, the same controls live in a page sheet: Show on All, type switches, hidden dates with Show, Hidden people (opens People, one list), Reminders (opt-in, quiet hours), Clear what you've seen (confirmed, not undoable), How memories work. Hidden counts are never shown.

**States.** Loading (`NotReady`, never "no memories") uses an indeterminate status line and the reference date. A persisted list refreshing shows the partial status line. Empty today, disabled, error/retry, and the neutral unavailable story are distinct. Suppressed, expired and not-found deliberately share the neutral page answer and reveal neither title nor reason. A story that shrinks below its minimum shows "This memory has changed." and closes. Model/consent gaps are stated in How memories work and Settings, never as a fake card.

**Adaptive/accessibility.** One column, 16–24dp margins, content beside the rail via `rootModifier`; 48dp every target; font 2.0 wraps titles and grows the caption while the plate shrinks; both themes; RTL uses start/end; reduced motion removes travel and settle but keeps direct paging and 120ms fades.

**Performance.** Cards bind covers through `ThumbnailPainter` in draw; a cover landing invalidates that card's draw only. Stable `story_id`/`media_id` keys and constant content types. One persisted feed read; no per-card query. The story pager changes one caption leaf and the filmstrip's selected ring. No main-thread I/O.

## 12. Notifications and widget

- **Notifications:** opt-in, off by default. The `memories` channel is created only when the user turns the reminder on: `IMPORTANCE_LOW`, no sound, no vibration, no badge, `VISIBILITY_PRIVATE`. `POST_NOTIFICATIONS` is requested in context, not at launch. At most one anniversary a week, only 09:00–20:00, On this day only; person/place stories are never notified. The public version is "A memory from 2021" / "Tap to look." and carries no cover, name, place or count. The tap is a broadcast that re-resolves at tap time, cancels the notification and opens the story only if it still resolves to ready; otherwise the neutral page. WorkManager is only the clock; it runs daily and the notifier owns every suppression rule.
- **Widget:** a home-screen-only provider (never keyguard). It shows the cover, kicker, date and real count for an exact On this day, or "No memory today." / "Reading today's photos…" with tap-through to Memories. It does not rotate during the day, does not show a person name, and uses the same persisted feed. The provider never fabricates a sample cover.

## 13. Provider gaps (honest unavailable, not fake)

The UI is written against the engine types, so a provider that lands later renders through the same card/story/settings path. Current gaps:
- **Trips/places:** `MemoryType.Trip`/`Place` exist; their generator and place-name resolver are parallel work. Until it lands no trip card is created; a trip without a resolved name keeps a neutral date title.
- **Similar shots:** `MemoryType.SimilarShots` exists; the burst provider is parallel. The card/story already handle its frames.
- **Themes and annual recap:** no `MemoryType` exists yet. When the engine adds them, map the new ids in `MemoryCopy` (the generic "Memory" fallback is intentional) and keep the stat counts post-policy. No disabled theme tab, no "coming soon" card.
- **Pet recognition, map/place database, cross-year face merge, LLM titles, rendered highlight with music, social/shared memories:** experiment- or model-gated. They have no control in this build; How memories work says so rather than drawing a dead switch.
- **Person chronology:** built from the engine's sampled years. A "See all photos" action opens People; there is no second person directory. Cross-year merging and aging are never presented.

## 14. Testing

- Unit: copy/kicker/meta, state mapping, resume, controller edits/undo, route origin/start item, notification opt-in/quiet hours/weekly cap/channel privacy, deep-link parse/resolve (page, story, person, suppressed/expired/missing → neutral), and notification-tap resolver reuse.
- Robolectric/Compose: page/story/person states, TalkBack semantics, settings rows, light/dark goldens in `feature/memories/src/test/snapshots/memories/`.
- Device: not run in this worktree; no install on the owner's phone. Performance claims wait for a benchmark build on a physical device.

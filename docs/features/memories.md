# Memories (`:feature:memories` + `:core:data` + `:core:database`)

## 3 December 2026 surface update

The approved design is in `docs/superpowers/specs/2026-12-03-motion-memories-design.md`.
All owns the photographic discovery surface: a bounded shelf of up to six ready stories with real
covers, keeping the repository's order, respecting Show on All. Explore deliberately keeps only a
quiet page-level row (never a second shelf), so Memories stays reachable when the shelf is off or
has no ready covers. Each cover opens its own story, while See all opens Memories.
Person stories retain their chronology route. The shelf region claims horizontal drags, so a swipe
over the carousel or its caption row scrolls the shelf instead of changing the root page.
During shelf dragging, additions and reordering
wait; missing stories disappear immediately and retained stories use their current cover details.

The Memories page gives the first story a landscape lead image and uses compact pairs below when
width and font size permit. Empty, disabled and loading states describe the whole memories system,
not only anniversaries. Provider switches cover every live generator. User titles remain visible
for date-based memories instead of being overwritten by UI date formatting.

Stories advance manually. Previous/Next controls complement paging and the filmstrip. Share photo
rechecks current membership through the repository before invoking the app's existing share flow;
it opens the Android chooser for a filtered original URI. It does not export a rendered story
or create a location-stripped copy; original-share metadata limitations remain explicit. Cover and title
editing, hide, remove-from-memory and Undo continue through the existing repository operations.

Verification is pending central build/test integration; this section records intended behavior,
not device performance evidence.

## 1. What it does
Rediscovery backend for Gallery/Luma: **on this day**, rolling **week** and **month** recaps, a **person over years** chronology, **trips and places** from EXIF coordinates, **similar-shot** bursts, an **annual recap** with checkable counts, and **themed** stories from existing object labels. The engine is metadata/local-signal first; no network, no reverse geocoder, no fabricated city or person. Native Compose surfaces live in `:feature:memories`, with routes wired by `:app`. Policy (hidden dates, hidden people, hidden places, disabled types, scope/trash) is applied by one gate on membership, cover, counts, titles, export and notifications.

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
- **Exposure and cooldowns**: `recordImpression` records one surface-log row and one story-state impression when a card becomes visible. Selection compares **local epoch days**, never raw timestamps: a same-day impression never rejects a card, because those cards are still the current surface. Only an impression from an earlier local day starts a type cooldown (rounded up to whole days); `OnThisDay` ignores type cooldowns entirely because its basis changes with the calendar date. Media/person/place/theme caps likewise count previous-day impressions only, so rendering the current feed cannot cap the current feed. A dismissal is separate and always applies.
- **No exposure-only empty feed**: if normal selection is empty and every rejection was exposure-derived (cooldown or a cap), `MemorySelection` retries once with those maps cleared and puts the on-this-day card first. Policy, dismissals, minimum size, one-per-day/event, balance and the feed cap still apply. `recordImpression` no longer clears the checkpoint (same-day impressions do not change selection); the snapshot contains the local day, so the next day rematerializes.
- **Stale-empty cache guard**: if `memory_selection_cache.story_ids` is empty while live `memory_stories` rows exist, `materialize` ignores the matching checkpoint/cache and rebuilds instead of reproducing the empty list.

### States the UI must distinguish
| Result | Meaning |
|---|---|
| `MemoriesFeed.state = NotReady` | no materialization for this catalog/policy/day yet; never render "no memories" |
| `Empty` | materialization ran, nothing eligible (never produced by exposure-only rejection; see the fallback rule) |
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
| Impressions cool only on a later local day | The surface records every rendered card; rejecting them on the same day emptied the feed while the cards were still on screen | Wall-clock cooldowns that apply to the current surface |
| Exposure-only empty selection retries without cooldowns/caps | Keeps an existing candidate set and the on-this-day card; dismissals and all non-exposure rules still win | Persisting `Empty`, or disabling cooldowns globally |
| People from existing `persons`/`faces` | No parallel identity system; corrections and blocks win | Auto-merging across years |

## 5. Performance contracts
- Never scans `media` on open. Reads are point/range lookups: `(accessible, hidden, day_taken, …)`, bucket `(kind, day)`, story/member ids, small policy tables.
- Bounded work per materialization: 30 anniversary years, 6 anniversary years, 4 nearby years, 24-48 frames/story; 240-600 recap rows; 12 people × 400 face rows; 3,000 located rows over 2 years for trips and 4,000 over 6 years for places; 1,200 burst images over 1 year; 1,000 year members; 1,500 object rows over 6 years.
- Buckets are trigger-maintained; an anniversary is a point lookup. The checkpoint also includes a cheap feature stamp (`media_objects` max rowid, `media_vectors` max seq, `media_metadata` max read time, `media_documents` max update) so new labels/vectors/coordinates trigger a rebuild without a full media scan on every feed read.
- `materialize` is cancellable, idempotent and checkpointed by `(catalog stamp, feature stamp, people stamp, policy revision, local day, consent)`. An unchanged open reuses the persisted list, except when the cached `story_ids` is empty while live stories exist: that stale-empty cache is rebuilt rather than reproduced.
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
- `recordImpression` is a UI responsibility: call it when a card actually becomes visible. A same-day impression never removes a card from the current surface; it only starts a cooldown on the next local day. Recap cooldowns are per type; person cooldowns per person; place/theme caps are per stable key; `OnThisDay` ignores impression cooldowns. `recordImpression` does not invalidate the checkpoint.
- `materialize` must run when the home surface opens and after a sync; a changed catalog reports `NotReady` until it does.
- Trips/places expose coordinates; never render them as a guessed city. A catalog `place_name` is the only allowed name, and `setPlaceBlocked(geo.key)` drops the card.
- Similar-shot thresholds and sharpness are our heuristics; do not present them as objective quality. `unstack` is reversible, never deletes.
- Only genuinely blocked work remains: pets need a separate pet detector; notifications/widget/secondary-screen delivery need product sign-off and a scheduling policy; cinematic export needs a renderer and licensed audio. None of these is stubbed as if alive.

## 9. Tests
`core/data/src/test/.../memories/`: `MemoryWindowsTest` (Feb 29, nearby, week/month bounds, labels), `MemorySelectionTest` (one-per-day, event/place/theme/person/media caps, same-day vs previous-day impressions, exposure fallback, dismissals, balance, determinism, feed cap), `MemoriesEngineTest` (anniversary, Feb 29, sparse, recaps, hidden-range overlap + originals, type disable, post-policy counts, cover fallback, rank resume insert/delete, dismiss/restore, consent/block/show-less, notification states, checkpoint, stale-empty cache rebuild, rendered-card impressions, cross-day cooldown, dump, buckets, remove/undo), `MemoriesProvidersTest` (trips/places + blocks, vector and pHash bursts, best-shot cover, unstack/undo, annual counts/partial/season/blocks, themes/document veto/low confidence, feature-stamp rebuild, trip resume), `MemoryThemesTest` (closed vocabulary and geo-cell stability). `CatalogMigrationTest` covers v1→v6, the seeded buckets, the detail column and place-block table. Run `.\gradlew.bat :core:data:testDebugUnitTest --tests "app.luma.core.data.memories.*" --tests "app.luma.core.data.CatalogMigrationTest"`.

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
`MemoryCard.approximateDate` must change the label (`Near this day`), and `itemCount`/`seenCount` are already post-policy: do not recompute them from cached items. `ranking` and `subtitle` are ours and explainable, not a parity claim.

## 10. UI module and routes (`:feature:memories`)

The surface is its own feature module, not part of `feature:search`: Search owns finding, Memories owns rediscovery, and features may not depend on each other. `:app` owns the back stack and the cross-feature callbacks.

| Route | Screen | Placement |
|---|---|---|
| `MemoriesRoute` | `MemoriesScreen` | Child task above Explore |
| `MemoriesPersonRoute(storyId)` | `MemoriesPersonScreen` | Child task above the page; a chronology, not a pager |
| `MemoriesStoryRoute(storyId, origin…, startAtItemId)` | `MemoriesStoryScreen` | Overlay above the page/person; the page stays composed |

Host wiring:
- Explore receives `MemoriesExploreEntry` as a slot (`memoriesEntry`) from `:app`; Explore never imports the feature. It is one list row with the honest state caption and no covers: the photographic shelf belongs to All and is never duplicated. The row stays when Show on All is off or no story is ready, so the page and its settings remain reachable.
- All receives `AllMemoriesLine` as the `memoriesLine` slot inside its scrolling title item. It shows the photographic shelf of up to six ready stories only while the stored Show on All toggle is on; the shelf region claims horizontal drags, and a cover opens its own story with its measured rectangle (See all opens the page).
- `MainActivity` owns the manifest filters for `gallery://memories` (page), `gallery://memories/story/{storyId}` and `gallery://memories/person/{personId}`. It parses the URI into a `MemoriesLink` and hands it to `:app`, which resolves before pushing any route.
- `MemoriesDeepLinks` is the one parser/resolver for deep links, notification taps and widget taps. It returns ready/neutral; suppressed, expired and missing all produce the neutral page notice with no title, reason or name. `routesFor` puts a story or person above the page so Back lands on the page.
- A notification tap is a `gallery://memories/story/{storyId}` `PendingIntent`, so it uses exactly the same resolver as an external link. A widget tap opens the page.
- The old `EXTRA_DESTINATION = "memories:<storyId>"` route remains accepted for compatibility, but the notifier no longer uses it.

## 11. UI contract

**Page.** One task app bar ("Memories", overflow). Cards sit on canvas with no surface, elevation or gradient. Kicker (caption, muted), cover, title (serif headline for the hero, section for the rest), meta (body, muted), part-seen 2dp hairline. Hero 4:5 is reserved for an exact On this day; person is 1:1; everything else 3:2. The engine's twelve-card cap is authoritative. No "See all", no feed, no placeholder card.

**Card copy.** `MemoryCopy` is the one formatter: kicker is the reason (On this day / Near this day / This week / Month / Over the years / Trip / Place / Similar shots; Theme/Annual when their provider adds a type), title is the date/name from structured fields, meta is real post-policy counts plus years when the story spans years. A generic "Memory" kicker is the honest fallback for a type the UI does not yet know. The whole card is one TalkBack node: reason, title, meta, "Partly seen" when 0 < seen < total, "Opens this memory"; "More actions" is a custom action.

**Story.** Plate fit on canvas, caption below, pager with an end page, filmstrip, chrome toggle, counter, overflow. No scrim, no type on the photo, no full-bleed player. Resume is `resumeMediaId`/`resumeRank`; `startAtItemId` from a chronology row wins when present. Seen is written after a one-second settle and on close. End card offers Open All and Done; there is no date-scoped All jump yet, so the action is named "Open All", not a fabricated exact destination.

**Cover flight lifecycle.** The sourced cover overlay exists only while the open/close flight is running (`p < 0.999`); at rest it is removed from composition, not left at alpha 0 above the pager. The open animation starts when the story is ready, not when plate bounds happen to be measured. No origin bounds (deep link, notification, widget, chronology) never composes the overlay. A configuration change/process restore marks the flight as already used, so it settles directly on the plate instead of replaying stale card coordinates. Fast Back retargets the same progress to 0 and only pops after it lands.

**Editing.** Story overflow: Why this (inline reason), Start over, Change cover, Edit title, Remove this photo, Hide this memory, Not now, Hide these dates. Every mutation calls the engine and offers Undo for the reversible ones; title saves silently. The card sheet carries Why this, Hide, Not now and Memories settings.

**Why this.** The reason is repeated verbatim in the sheet and story; it names only the window, person, place or theme the engine holds. No ranking explanation.

**Settings.** Until Settings › Library › Memories ships as a room, the same controls live in a page sheet: Show on All, type switches, hidden dates with Show, Hidden people (opens People, one list), Reminders (opt-in, quiet hours), Clear what you've seen (confirmed, not undoable), How memories work. Hidden counts are never shown.

**States.** Loading (`NotReady`, never "no memories") uses an indeterminate status line and the reference date. A persisted list refreshing shows the partial status line. Empty today offers **Check again** (a fresh `materialize`) and Open All, and says a resting memory will come back; it does not treat an empty snapshot as proof that nothing exists. Disabled, error/retry, and the neutral unavailable story are distinct. Suppressed, expired and not-found deliberately share the neutral page answer and reveal neither title nor reason. A story that shrinks below its minimum shows "This memory has changed." and closes. Model/consent gaps are stated in How memories work and Settings, never as a fake card.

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

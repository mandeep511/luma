# Google Photos 8.0.0.1011730683

[← index](README.md) · [references](references.md)

## Architecture

| Layer | Component | Evidence |
|---|---|---|
| Curation | Server produces memories (render types, membership, cover, title, music). Client stores them. | G8/G10, strings `PhotosWebReadCarouselMemories`, `PhotosWebReadGridMemories` (I) |
| Local store | Room-style SQLite in classes.dex (`aauk` = schema owner) | G10 |
| Local generation | "On-device memories" for exactly three concepts: n-years-ago, weekend recap, best of month | G7, G18 |
| Query | Obfuscated DAO + a composable SQL builder (`aamg`) shared by grid, search, carousel | G11 |
| Browse API | `MemoriesContentProvider` for allow-listed external callers | G1 |
| Presentation | Carousel mixin, story player, grid highlights, weekly/monthly grouping | G12, G14 |
| Policy | Hidden dates (refcount), hidden people, disabled creation types, private-memory override | G11, G15, G2, G3 |
| Notifications/widgets | Resolve → state update → trampoline activity; widget pinning | G19 |

Client-side **candidate scoring is not in the APK** for server types. What is local: window arithmetic, schema, gating predicates, read state, grouping and cover projection.

## Render types

`codn` implements `cpym`; each enum constant carries a stable int used as `memories.render_type` (G8). Grouped:

| Family | Ids |
|---|---|
| Core | 0 UNKNOWN, 1 CAROUSEL, 5 RECENT_HIGHLIGHTS, 6 PEOPLE_GROUPS, 7 PEOPLE_MACHINE, 8 PEOPLE_MACHINE_DUETS, 62 DAILY, 65 USER_CREATED, 66 EXPERIMENTAL_TALLAC, 67 EXPERIMENTAL_ON_DEMAND |
| Time / place | 24 RECENT_TRIPS, 56 BEST_OF_MONTH, 57 TRIPS_GRID, 60 EVENTS, 61 LOCATIONLESS_TRIPS, 68 MULTIDAY, 69 END_OF_YEAR, 70 LOCATION, 77 ON_DEVICE_N_YEARS_AGO, 78 ON_DEVICE_WEEKEND_RECAP, 79 ON_DEVICE_BEST_OF_MONTH |
| People / pets | 50 SINGLE_PERSON, 10 BABY_GROWN_UP, 15 DOG_GROWN_UP, 31 PET_GROWN_UP, 58 PHOTOBOOK_THEY_GROW_UP_SO_FAST, 47 CAT_OVER_TIME, 48 DOG_OVER_TIME |
| Theme / activity | 54 ACTIVITIES_AND_HOBBIES, 55 DELIGHTFUL_THEMES, 74 OCEAN, 71 MINER, 76 STORY_STUDIO |
| Occasion / guided | 9 APRIL_FOOLS_CAT, 11 BRAZIL_CARNIVAL, 13 CHRISTMAS_MORNING, 14 CHRISTMAS_YEAR_AFTER_YEAR, 16 FATHERS_DAY, 18 MOTHERS_DAY, 21 WHITE_DRESS_WEDDING, 27 FOURTH_OF_JULY, 28 HANUKKAH_YEAR_AFTER_YEAR, 33–44 GUIDED_* |
| Creation / media | 63 FEATURED_VIDEO, 64 FEATURED_CREATION, 29 HIGHLIGHT_REEL, 30 MOVIE_TRIP, 25 MOVIE_MANUAL, 26 FEEL_THE_RHYTHM, 72 BLUEJAY_IMAGE, 73 BLUEJAY_VIDEO, 75 PHOTO_DUMP_CREATION, 80 GAME |

Remaining ids are deprecated aliases (2–4 creation pivots, 51/53 DEPRECATED_*, 52 MEMORY_LANE_PROTOTYPE, 45–49, 59 INVISIBLE_MEMORIES, 12 CHILD_FRIENDLY_LITE, 17 LULLABY, 19 SUMMER_OF_SMILE, 20 THEY_GROW_UP_SO_FAST_VIDEO_ONLY, 22/23 YEAR_OF_SELFIE/SMILE). The list is evidence of naming, not of enablement.

`cznv` is a **second** id space (G9) used by on-device generation: `THIS_DAY_IN_HISTORY(5)`, `RECENT_TRIPS(3)`, `RECENT_PLACES(6)`, `TRIP(7)`, `RECENT_HIGHLIGHTS(10)`, `YEAR_IN_REVIEW(33)`, `BEST_OF_MONTH(34)`, `SINGLE_PERSON(36)`, `END_OF_YEAR(48)`, `MEMORIES_ON_DEVICE_*(56–58)`. Do not mix with `render_type`.

## Schema (G10)

| Table | Purpose | Key columns |
|---|---|---|
| `memories` | One row per story | `memory_key`, `render_start/end_time_ms`, `years_ago`, `render_type`, `subtype`, `relevance_type`, `title`, `subtitle`, `title_type`, `ranking_value`, `read_state_key`, `media_curated_item_set BLOB`, `cover_media_local_id`, `full_width_cover_media_local_id`, `music_track_id`, `parent_collection_id`, `is_shared`, `is_owned`, `is_user_saved`, `is_user_managed`, `is_persistent`, `is_deleted`, `show_hidden_items_in_private_memory`, `can_pregenerate_title_suggestion`, `regeneration_state`, `is_on_device`, `on_device_generation_info`, `stale_sync_version`, `is_dirty`, `optimistic_write_time_ms`, unique `(memory_key, is_shared)` |
| `memories_content` | Ordered membership | `memory_id`, `page_id`, `media_local_id`, `item_dedup_key`, `ranking`, `hidden_date_ref_count`, `is_disabled_creation`, `duration REAL DEFAULT 5.0`, `effect_render_instruction BLOB`, `is_thumbnail`, `is_full_width_thumbnail`, `is_souvenir`, `souvenir_label`, `shareable_type`, `shareable_asset_type`, `is_shared` |
| `memories_pages` | Chapters within a story | `page_type`, `ranking`, `duration_secs`, `effect_render_instruction`, `is_soft_deleted` |
| `memories_content_info` | Time span of the content | `start_time_ms`, `end_time_ms` |
| `memories_read_state` | Per-read-key progress | `read_state_key UNIQUE`, `furthest_viewed_item_timestamp_ms`, `last_viewed_item_timestamp_ms`, `last_viewed_item_local_id` |
| `memories_content_read_state` | Per-item seen | `(read_state_key, item_local_id, item_dedup_key)` unique |
| `memories_read_items_pending` | Deferred read marks | `(memory_media_key, item_dedup_key)` unique |
| `memories_subjects` | Person/group links | `memory_id` → `memories._id`, `cluster_media_key` → `search_clusters` |
| `memories_title_suggestions` | Candidate titles | `memory_row_id`, `title_suggestion` |
| `memories_promos` | In-story/promo lanes | `promo_memory_key`, `promo_memory_id`, `promo_id`, copy columns, question-lane ranking/times |
| `memories_carousel_schedule` | Availability index | `date_secs`/`date` PK, `memories_count` |
| `memories_key_proxy` | Local ↔ remote media | `local_id` PK, `remote_media_key` unique |
| `ambient_memories_content` | Ambient/TV surface | `memory_id`, `media_id`, `title`, `subtitle`, `media_ordinal`/`media_order` |

Repair literal worth copying conceptually: `DELETE FROM memories_content WHERE rowid NOT IN (SELECT min(rowid) FROM memories_content GROUP BY memory_id, media_local_id)` — dedupe by keeping the first membership row.

## Query layer

`aamg` is a builder, not a DAO. `toString()` exposes its switches, which is how to read it without chasing every caller (G11):

| Flag | SQL effect |
|---|---|
| `skipHiddenMemoriesContent` | `(memories_content.hidden_date_ref_count = 0 OR memories.show_hidden_items_in_private_memory = 1)` |
| `filterDisabledCreationsInMemories` | `(memories_content.is_disabled_creation = 0 OR memories.show_hidden_items_in_private_memory = 1)` |
| `hideShownLessFaceClusters` | adds `LEFT JOIN memories_subjects … LEFT JOIN search_clusters` when combined with `skipHidden…` |
| `joinWithMemoriesItemReadStateTable` | left join on `read_state_key` **and** (`item_local_id` or `item_dedup_key`) |
| `deleteFilter` | `EXCLUDE_DELETED` / `ALLOW_DELETED` / `REQUIRE_DELETED` |
| burst flags | `LEFT JOIN burst_media USING (dedup_key)`, `INDEXED BY burst_paging_idx` (API ≥ 34), `expandAllBurstTypes`, `burstTypesToExpand` |
| `groupByDateHeaderUtc` | group by `media.date_header_utc_timestamp` instead of `media.dedup_key` |
| `queryType` | `MEDIA` / `COUNT` / `DATE_HEADER_COUNT` |

The card query is assembled as `memories → memories_content → remote_media → media`, with a view-state subquery keyed by `memory_key`, ordering by read state and `ranking_value` (G14, G10). Item order inside a story is `memories_content.ranking`; the "unread only" predicate is `memories_content_read_state.read_state_key IS NULL` (G13).

`memories_content.ranking > ifnull(view_state_ranking, -1)` is the resume rule: items with a rank ≤ the last viewed rank are behind you.

## External provider (G1)

`MemoriesContentProvider.hu` flow, in order:

1. `memoriesApiFlags` disabled → return null, log status 2/2.
2. `memoriesApiSecurityVerifier` rejects the calling package → null.
3. Package not in the allowed set (`q`) → null.
4. Calling-app id lookup (`m`) fails → null.
5. `featuredMemoriesCollectionProvider.a(callingAppId, null)` loads collections; empty → empty cursor.
6. Per collection: cover from `bman` (alternative cover) or `olx` (collection cover); missing → log only.
7. Cover media re-resolved with features; on success, grant a read URI permission to the first package of the caller UID and emit `id:hash`, title, cover URI.

Consequences for Luma: an equivalent provider needs a caller allow-list, a signature/hash identity, and per-caller URI grants. The row id is `<caller-scoped id>:<hash(memoryKey)>` — opaque and caller-scoped, not a media id.

## Settings surfaces (I)

`MemoriesSettingsActivity`, `MemoryTypesActivity` (+ `CreationTypesActivity`), `MemoriesDateHidingActivity` (+ worker G2), `MemoriesPeopleHidingActivity` (G3), `MemoriesSettingsDeepLinkActivity` (+ alias), `SharedMemoriesActivity`. CLP keys in resources: `MEMORIES_ENABLED`, `TIME_BASED_MEMORIES_ENABLED`, `RECENT_HIGHLIGHTS_MEMORIES_ENABLED`, `THEMED_MEMORIES_ENABLED`, `INTERACTIVE_MEMORIES_ENABLED`, `INBOUND_SHARED_MEMORIES_ENABLED`, `GEN_AI_MEMORIES_ENABLED`, each with a `*_NOTIFICATIONS_ENABLED` sibling for the time-based/themed pairs.

## Notifications and widgets (G19)

| Symbol | Role |
|---|---|
| `MemoriesNotificationResolverTask` | payload → memory lookup |
| `NotificationStateUpdateTask` | persist notification state |
| `MemoriesNotificationTrampolineActivity` | deep-link target; closes if the API is disabled |
| `memories_notification_category` | channel/category name |
| `expired_notification_memory_count` | counters for stale notifications |
| `MemoriesWidgetPinningActivity`, `CheckWidgetMemoryRedirectionTask` | widget pin/redirect |
| `MEMORIES_SOUVENIR_NOTIFICATION_SETTINGS` | souvenir-specific opt-in |

No interval, quiet-hours rule or lock-screen redaction policy was recovered; treat scheduling as unknown.

## Limits

- Trip/place detection, face clustering thresholds, duplicate/similarity scoring, quality scoring and music selection live server-side or in native code and were not recovered.
- `show_hidden_items_in_private_memory` is the only recovered override that re-admits suppressed content; do not expose such a toggle without a product decision.
- The provider path is browse-only. Do not infer generation from it.

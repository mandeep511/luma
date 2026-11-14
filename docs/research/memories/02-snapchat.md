# Snapchat 14.31.0.56

[← index](README.md) · [references](references.md)

## Architecture

Snapchat keeps **two** media planes that must not be conflated:

| Plane | Storage | Used by |
|---|---|---|
| Saved Memories | `memories_entry` + `memories_snap` (+ sync/upload/order tables) | Flashbacks over saved Snaps, stories, search, export |
| Device camera roll | `CameraRollMetadataIndex` + `CameraRollCreationDateForFlashback` | Daily/weekly/monthly/random camera-roll flashbacks and featured stories |

Both feed a **client-or-server generated featured story** pipeline. The client can generate stories itself (`MEMORIES_ANDROID_ENABLE_CLIENT_GENERATED_FEATURED_STORIES`, S4/S10) and can fetch server-curated ones (`FeaturedStoriesFetchDurableJob`, S1).

Everything below the job boundary is server-controlled; the client holds type ids, buckets, schemas and config keys.

## Saved-Memories schema (S7)

| Table | Key columns |
|---|---|
| `memories_entry` | `_id` PK, `seq_num`, `snap_ids BLOB`, `highlighted_snap_ids BLOB`, `latest_snap_create_time`, `create_time`, `last_auto_save_time`, `status`, `title`, `is_private`, `retry_from_entry_id`, `external_id`, `earliest_snap_create_time`, `source`, `orientation`, `is_local`, `servlet_entry_type`, `cached_servlet_media_types/formats BLOB`, `folder_type`, `mem_data_id` |
| `memories_snap` | `_id` PK, `media_id`, `media_type`, `create_time`, `time_zone_id`, `width/height/duration`, `memories_entry_id`, `has_location`, `camera_orientation_degrees`, `front_facing`, `snap_source_type`, `camera_roll_id`, `snap_status`, `content_score REAL`, `snap_capture_time`, `multi_snap_group_id`, `is_favorite`, `latitude`/`longitude`, `media_key`/`media_iv`, `encrypted_media_key`/`_iv`, `visual tags`-adjacent BLOBs (`media_attributes`, `tool_versions`), `snapdoc`, `external_metadata` |
| `memories_snap_entry_order` | `(snap_id, entry_id)` PK, `snap_order` |
| `memories_meo_confidential` | `user_id` PK, `hashed_passcode`, `master_key`, `master_key_iv` |
| `memories_sync_entry` | entry mirror for sync (`seq_num`, `snap_ids`, `status`, `servlet_entry_type`, …) |
| `memories_media` | download state (`download_url`, `format`, `size`, `has_synced`, `redirect_info`) |
| `memories_remote_operation` | queued ops (`operation`, `operation_state`, `schedule_state`, `priority`, `max_retries`) |
| `memories_upload_sessions` | `(snap_id, session_id, media_package_index)` |
| `memories_profile` | generic key/value |

Three mechanics fall out of the schema rather than out of any decompiled method:

1. **Membership is an ordered id blob, and curation is a second blob.** `snap_ids` is the story, `highlighted_snap_ids` is the selected subset. Editing a story does not renumber rows; it rewrites two arrays.
2. **Private content is a flag plus a separate key material table.** `memories_entry.is_private` marks the entry; `memories_meo_confidential` stores a hashed passcode and a wrapped master key/IV. The exact mapping between the flag and the vault is not proven, and no plaintext MEO media path appears in the schema.
3. **Quality and grouping are per-snap columns** — `content_score` and `multi_snap_group_id` — not derived at read time.

## Flashback buckets (S5)

```sql
CREATE TABLE IF NOT EXISTS CameraRollCreationDateForFlashback (
    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    camera_roll_featured_story_type INTEGER NOT NULL,
    creation_date_since_1970_in_seconds INTEGER NOT NULL,
    count INTEGER NOT NULL
)
```

The in-schema comment is the important part: the timestamp "will always be the start of the day for the local timezone, such as 2023-10-19 07:00:00 +0000 in PDT", and `count` is "Number of valid Camera Roll items created on that date for the given type".

That is the whole daily-anniversary mechanism at the storage level: bucket camera-roll items by local day and story type, count them, then let the story generator pick buckets. It also explains why "one year ago" is cheap — the query is a point lookup on (type, day-epoch), not a scan of media.

`CameraRollMetadataIndex` provides the candidate attributes: `is_favorited`, `is_screenshot`, `media_type`, `is_front_facing_camera`, `latitude`, `longitude`, `creation_date_since_1970_in_seconds`, `visual_tags BLOB`, `tiny_clip_captions BLOB`, with `batch_id` FK into `CameraRollIndexBatchState` (batch-oriented scanning, resumable by batch).

Minimum counts per bucket are **not** in the schema and were not recovered.

## Featured story types (S6)

`smw` carries explicit ints; the flashback-relevant ones:

| Id | Type | Reading |
|---|---|---|
| 0 | YEAR_END_STORY | annual recap |
| 2 | MONTHLY_FEATURED_STORY | monthly recap |
| 3 | TRIPS_TO_FEATURED_STORY | trip collection |
| 1 | FLASHBACK_FEATURED_STORY | generic "on this day" |
| 29 | FLASHBACK_TRIP_STORY | trip anniversary |
| 32 | WEEKLY_FLASHBACK_STORY | weekly |
| 33 | HOLIDAY_FLASHBACK_STORY | calendar holiday |
| 38 | CAMERA_ROLL_WEEKLY_FLASHBACK_STORY | camera-roll weekly |
| 39 | RANDOM_FLASHBACK_STORY | random day |
| 44 | CAMERA_ROLL_DAILY_FLASHBACK_STORY | camera-roll "one year ago" |
| 45 | CAMERA_ROLL_MONTHLY_FLASHBACK_STORY | camera-roll month |
| 47 | CAMERA_ROLL_RANDOM_FLASHBACK_STORY | camera-roll random |
| 48 | PLACE_FLASHBACK_STORY | place-based |
| 49 | SNAPCHAT_RECAP_STORY | annual recap variant |
| 66 | CLUSTERED_RECENT_CR_STORY | clustered recent camera roll |
| 67 | WEEKEND_RECAP_STORY | weekend |
| 72 | GENERIC_SNAP_FEATURED_STORY | fallback |

Also present: `SUPERCUTS_STORY_01…20` (9–28), `TOPIC/OUTINGS/TOP_DESTINATIONS_FEATURED_STORY` (34–36), `CAMERA_ROLL_RECENT_STORY(37)`, `RECENTLY_SAVED_FEATURED_STORY(46)`, `BIRTHDAY_STORY(58)`, `GEN_AI_*_DREAM_STORY` (50–65), collages (54–57), `FALLBACK_STORY(68)`.

Two independent vocabularies exist: this enum and the string set `CAMERA_ROLL_*_FLASHBACK_STORY` / `PLACE_FLASHBACK_STORY` / `HOLIDAY_FLASHBACK_STORY` in other DEX units. Treat the ints as the stable key.

## Jobs and pipeline

| Job / processor | Plane | Evidence |
|---|---|---|
| `CameraRollMetadataScanKickoffDurableJob`, `…ScanRecurringDurableJob`, `…UploadDurableJob`, `CameraRollMetadataDbPurgeDurableJob` | camera roll | S3 |
| `MemoriesResurfaceCameraRollScanDurableJob`, `MemoriesResurfaceMediaCheckDurableJob`, `BackgroundOperationResurfaceJob` | camera roll → story eligibility | S3, S9 |
| `ScheduleSnapClientGenerationDurableJob`, `FeaturedStoriesFetchDurableJob`, `CameraRollFeaturedStoriesUploadJob` | story generation | S1, S2 |
| `MemoriesSnapIndexingDurableJob`, `ClientSearchSyncTagsDurableJob`, `EmbeddingPersistDurableJob` | search/index | S3 |
| `FaceClusteringJob`, `MemTwoTundraJob`, `MemTwoFaceTundraJob` | faces | S2 |
| `FootstepsMemoriesBackfillDurableJob(Processor)` | map | S9 |
| `SaveJob`, `MemoriesUploadJob`, `MemoriesUpdateEntryJob`, `TranscodingJob`, `MemoriesThumbnailRepairJob` | persistence | inventory |

Config keys that matter for behaviour (defaults unknown): `MEMORIES_ANDROID_HOURLY_BACKUP_RESURFACE_PERIOD`, `ENABLE_MEMORIES_RESURFACE_SCANNING_AND_STORY_GEN`, `MEMORIES_SHOULD_SELECT_ALL_UP_TO_LIMIT`, `MEMORIES_LABEL_COOLDOWN_IN_HOURS`, `MEMORIES_ENABLE_FOR_MULTISNAP_MERGE`, `MEMORIES_ANDROID_DEDUPE_PREVIEW_SAVES`, `MEMORIES_ANDROID_FACE_CLUSTERING`, `MEMORIES_FACE_TAGGING_ENABLED`, `MEMORIES_SEARCH_CONFIDENCE_MAP_CONFIG`.

## Friendship flashbacks (S8)

```sql
friendship_flashbacks(friendship_flashback_id PK, conversation_id, start_timestamp, end_timestamp,
                      title, subtitle, state /* 0=UNSEEN, 1=SEEN */)
friendship_flashbacks_flashback_to_message_map(id, friendship_flashback_id, message_id)
friendship_flashbacks_message(message_id PK, creator_user_id, is_unavailable)
```

The row is delivered by the network (`FriendshipFlashbacksManager:networkRequest:getFriendshipFlashbacks`, `FriendshipFlashbacksRepository`) and is valid only inside `[start_timestamp, end_timestamp]`. Staleness is expressed in chat days (`ANDROID_FF_FLASHBACK_STALE_CHAT_DAYS_2`, `flashbackStaleChatDays`). Selection is server-side; the client stores and renders.

## Map and Footsteps (S9)

`FootstepsMemoriesBackfillDurableJob` + `FootstepsMemoriesBackfillDurableJobProcessor` call the map service (`/snapchat.maps.footsteps.Footsteps/StreamMemories`), with `MAP_FOOTSTEPS_MEMORIES_BACKFILL` and success/termination analytics. UI seams: `MapFootstepsTrayComponent`, `MemoriesMapLayerComponent`, `MapMemoriesProviderComponent`, `fetchMemoriesInArea`, pivot handlers `onPlaceTap` / `onMemoriesPivotTap` / `onFootstepsPivotTap`.

Implication: Snapchat's place memories are **server groups keyed by place**, not a local geo-clusterer. No local geographic-discontinuity algorithm was recovered.

Friendship flashbacks are equally server-side and chat-derived. A local gallery cannot read third-party chats, contacts or private app data; the only honest equivalent is a user-selected shared album or a two-person collection built from the user's own photos.

## What is not visible

- Story selection, thresholds, ranking, and any "best of month" scoring for Snapchat.
- Obfuscation: leaf class names in `com.snap.memories.*` are mostly readable, but method bodies beyond constructors were not recovered for the durable jobs; earlier method-level attempts stalled (see [00-scope-and-method](00-scope-and-method.md)).
- Whether the camera-roll flashback path requires cloud backup of the camera roll; the tables are local but the story generator may not be.

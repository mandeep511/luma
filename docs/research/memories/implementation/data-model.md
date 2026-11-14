# Data model

[← index](../README.md) · [plan](plan.md) · [references](../references.md)

A proposal (P) shaped by the recovered schemas — not a copy of either app's tables.

## Story

```
memory_story
  id                    TEXT PK            -- stable, content-independent
  type                  INTEGER            -- our own registry, one id space
  subtype               INTEGER
  window_start_day      INTEGER            -- capture-local day key (YYYYMMDD or epoch-day)
  window_end_day        INTEGER
  anchor_year           INTEGER            -- years_ago equivalent, nullable
  title                 TEXT
  title_source          INTEGER            -- USER | GENERATED | DATE | PLACE | FALLBACK
  subtitle              TEXT
  ranking_value         INTEGER NOT NULL DEFAULT 0
  cover_media_id        TEXT               -- explicit override
  cover_mode            INTEGER            -- WHOLE | CROP | FACE_CROP
  read_state_key        TEXT
  generation_revision   INTEGER
  catalog_revision      INTEGER
  policy_revision       INTEGER
  model_revision        INTEGER
  regeneration_state    INTEGER NOT NULL DEFAULT 0
  user_edited_fields    INTEGER            -- bitmask: title | cover | membership | order
  is_deleted            INTEGER NOT NULL DEFAULT 0
```

Invariants:

- `window_end_day >= window_start_day`.
- a single-day story has `window_start_day = window_end_day` (anniversary).
- a month story ends on the last day of its month; a weekend story is Friday→Sunday.
- `cover_media_id` must resolve to a member that passes the policy gate; if it does not, fall back, do not fail the story.

## Membership

```
memory_item
  story_id              TEXT
  media_id              TEXT
  position              REAL               -- order; gaps allowed
  role                  INTEGER            -- NORMAL | COVER | THUMBNAIL
  duration_ms           INTEGER NOT NULL DEFAULT 5000
  render_instruction    BLOB               -- optional, per item
  PK (story_id, media_id)
```

Cap: `UNIQUE(story_id, media_id)` dedupes within a story. Cross-story duplication is allowed; cap it in selection, not in storage.

Chapters (optional, later):

```
memory_page
  id, story_id, page_type, position, duration_ms, render_instruction, is_soft_deleted
memory_item.page_id
```

## Read state

```
memory_read_state
  story_id, item_id, seen_at_ms, dedup_key_at_seen
  PK (story_id, item_id)

memory_story_state
  story_id, furthest_position, last_position, last_viewed_at_ms, impression_count, last_impression_at_ms, dismissed_at_ms
```

Resume rule: first item whose `position > furthest_position`. This mirrors Photos' `ranking > ifnull(view_state_ranking, -1)` while remaining index-stable. Store `dedup_key_at_seen` so a replaced file is not treated as seen.

## Policy

```
memory_hidden_range      (id, start_day, end_day, source, created_at)
memory_hidden_ref        (media_id, range_id)        -- composition lives here, not in a count
memory_type_pref         (type, enabled)
memory_person_block      (cluster_id, mode)          -- BLOCK | SHOW_LESS
```

Prefer a relation over a materialized counter. If a counter is unavoidable for query cost, keep the recovered discipline: `+1` on bind, `-1` with a `> 0` guard on unbind, absolute set on rebind, notify a content URI.

Never add a per-story "show hidden" override unless the product explicitly wants one; Photos' `show_hidden_items_in_private_memory` re-admits date/type-hidden content and is easy to misuse.

## Selection bookkeeping

```
memory_surface_log
  story_id, surface, shown_at_ms, reason_code
memory_selection_cache
  snapshot_revision, type, story_ids, generated_at_ms
```

The selection function takes (catalog snapshot, read state, dismissal log, policy revision, now) and returns an ordered list with reasons. Persist the same list the UI showed; do not recompute on rotation.

## Policy application points

| Point | Rule |
|---|---|
| Candidate query | policy predicate inline (date ranges, type prefs, blocked people) |
| Cover | re-validate the override, else pick a passing member |
| Title | if any named subject is blocked, drop the name and regenerate a neutral title |
| Counts | compute after the gate |
| Export/share | re-run the gate per item; abort the item, not the export |
| Notification | re-run at post and at tap; expire if the story is gone |
| External/deep link | resolve → ready / expired / suppressed / not-found |

## Revisions

| Revision | Invalidates |
|---|---|
| `catalog_revision` | membership when media/date/place changes |
| `model_revision` | semantic groups, face clusters, themes |
| `policy_revision` | any derived output that included now-suppressed media |
| `generation_revision` | increases on each automatic regeneration; user edits are keyed separately |

User edits survive regeneration when their media is still eligible. If the media is not eligible, keep the edit but exclude the item.

## Invalidation

Recompute or re-filter a story when any of these change; keep manual edits when their media stays eligible.

| Change | Effect |
|---|---|
| Member hidden, trashed, inaccessible, permission revoked | drop the member; recompute counts and cover |
| Person merge/split/rename/block | subject links and person stories |
| Capture date, place or EXIF correction | window membership and place scoping |
| Manual edit (title/cover/membership/order) | user fields win over regeneration |
| Model revision (faces, embeddings, themes) | semantic groups and themed stories only |
| Policy revision | every derived output, including notifications in flight |

Selections are persisted rather than recalculated per frame: the UI shows the same list it was given, and a snapshot change is a new `catalog_revision`.

## Why not copy the recovered schemas

- Photos keys read state by an opaque `read_state_key` after migrating away from `years_ago`; that migration is evidence *against* year-keyed state.
- Snapchat stores membership as id blobs plus a second curated blob; that is efficient for a server-synced app and awkward for a local Room/Paging catalog.
- Both apps keep a materialized suppression counter; a relation is simpler to reason about and test. Take the counter only if profiling demands it.

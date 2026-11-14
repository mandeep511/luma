# On this day / anniversary

[← index](../README.md) · [references](../references.md) · related: [recaps](recaps.md), [resurfacing](resurfacing.md), [privacy](privacy-and-suppression.md)

**Definition.** A memory tied to today's calendar date in an earlier year — Snapchat "one year ago"/daily flashback, Photos n-years-ago.

## Trigger

| App | Trigger | Evidence |
|---|---|---|
| Snapchat | A camera-roll flashback bucket exists for (story type, today's local day-epoch) | S5 |
| Snapchat | A server friendship flashback is inside its validity window | S8 |
| Photos | `render_type = 77` (`MEMORIES_ON_DEVICE_N_YEARS_AGO`) or a server daily type (`62 DAILY`, `5 RECENT_HIGHLIGHTS` sibling) | G8 |
| Photos | Local candidate: `N_YEARS_AGO` with a single-day window | G7 |

No "only when the library is large enough" rule was found for either app. Snapchat's bucket table stores a count, so a threshold is plausible but not visible.

## Data

| Need | Snapchat | Photos |
|---|---|---|
| Capture day | `CameraRollCreationDateForFlashback.creation_date_since_1970_in_seconds` = **start of day in the local timezone** (explicit comment) | `memories.render_start_time_ms` / `render_end_time_ms` plus `display_date_secs` in older schema; per-item `memories_content_info.start/end_time_ms` |
| Age | `camera_roll_featured_story_type` distinguishes daily/weekly/monthly/random | `memories.years_ago`, migrated into `read_state_key` (G16) |
| Media | `CameraRollMetadataIndex` batch rows | `memories_content.media_local_id` + `item_dedup_key` |
| Read state | not in the flashback tables | `memories_read_state` keyed by `read_state_key` (G10) |

Snapchat stores **day buckets**, not per-year day-of-year keys. Photos stores windows as epoch ranges plus `years_ago`.

## Mechanics

### Candidates
- Snapchat: count camera-roll items per (type, local day). A daily flashback is a lookup of the day N years ago; weekly/monthly/random variants are separate types over the same bucket table.
- Photos: build `LocalDate` windows and convert to render start/end instants. `N_YEARS_AGO` is a single day; the server also delivers `display_date_secs` ordering.
- Photos computes a local `YearAndDayOfYear{year, dayInYear}` value type (`amuq`), i.e. matching is by year + day-in-year, not by a formatted string.

### Filtering
Both rely on the general eligibility predicate before display: accessible media, not trashed, hidden-date refcount = 0, disabled-creation = 0, shareable/souvenir excluded from covers, `remote_media.state` valid (G11, G10). Snapchat's MEO entries are `is_private = 1` (S7).

### Ranking / selection
- Photos: the grid keeps **at most one memory per calendar day**; when several claim the same day it takes `max(comparator)` and logs `More than one memory for day %s, extra memories dropped` (G12). Per-story items are ordered by `memories_content.ranking ASC` (G13).
- Snapchat: no selector recovered. `content_score` on `memories_snap` is the only per-item quality column in the schema.

### Diversity
No per-year cap was recovered. Photos' one-per-day rule is the only recovered dedupe, and it is per day, not per year.

## UI

- Photos: carousel card with date header, cover, title/subtitle, `years_ago`-derived subtitle; day-level grid grouping; resume index into the item list (G14).
- Snapchat: a featured story card in Memories/chat, with an explicit validity window for friendship flashbacks (`start_timestamp`/`end_timestamp`) and seen state.

## Privacy

- Hidden dates: membership rows carry `hidden_date_ref_count`; increment on hide, decrement with a `> 0` guard on unhide (G15). A photo inside two hidden ranges is not double-blocked after one removal.
- Snapchat: `is_private` entries belong to My Eyes Only; key material only in `memories_meo_confidential`.
- Neither app was observed replacing a suppressed anniversary with a "hidden" placeholder — items simply disappear from the set.

## References

[S5](../references.md#snapchat) · [S6](../references.md#snapchat) · [S8](../references.md#snapchat) · [G7](../references.md#photos) · [G8](../references.md#photos) · [G10](../references.md#photos) · [G11](../references.md#photos) · [G12](../references.md#photos) · [G13](../references.md#photos) · [G15](../references.md#photos) · [G16](../references.md#photos)

## Confidence

High for both storage/bucketing designs (D). Medium for Photos window semantics (D body, unclear which caller enables it). Low for any claim about minimum item counts, Feb 29 or sparse-library fallback.

## Luma notes

Reusable: bucket by **capture-local** day, store the day-epoch and a count, then treat the anniversary as a point lookup. One card per day. Keep read state keyed by story identity, never by "years ago".

Must not claim: that either app uses a nearby-date window for sparse libraries, or that a photo's file-modified time is used. Neither was observed; our policy (P) should be explicit and documented.

## Unknown

- Feb 29 behaviour (no leap-day symbol or branch found in either memories package).
- Whether Photos' `display_date_secs` or the capture zone wins on a device-zone change; `day_taken` in Luma is ingest-zone precomputed.
- Snapchat's minimum items per day and whether cloud backup is required.
- Photos' comparator `apqd.b` — body not decompiled.

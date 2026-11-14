# Resurfacing policy

[← index](../README.md) · [references](../references.md) · related: [on-this-day](on-this-day.md), [recaps](recaps.md), [notifications-and-widgets](notifications-and-widgets.md)

**Definition.** What the app chooses to show again, how often, and how it avoids repeating itself — read state, resume, cooldowns, dedupe across cards.

## Trigger

Resurfacing is evaluated when a surface asks for memories (carousel, grid, widget, notification), not on a global timer that the client controls. Photos' notification path is separate (G19).

## Data

| Concept | Photos | Snapchat |
|---|---|---|
| Story read state | `memories.read_state_key` | `friendship_flashbacks.state` (0 UNSEEN / 1 SEEN) |
| Progress | `memories_read_state(furthest_viewed_item_timestamp_ms, last_viewed_item_timestamp_ms, last_viewed_item_local_id)` | not recovered |
| Item seen | `memories_content_read_state(read_state_key, item_local_id, item_dedup_key)` | not recovered |
| Deferred marks | `memories_read_items_pending(memory_media_key, item_dedup_key)` | not recovered |
| Ranking | `memories.ranking_value`, `memories_content.ranking` | `content_score` per snap |
| Availability | `memories_carousel_schedule(date, memories_count)` | bucket counts in `CameraRollCreationDateForFlashback` |

## Mechanics

### Read state and resume
The exact SQL is recovered:

```
SELECT "%s" AS read_state_key, %s AS view_state_ranking …
memories_content.ranking > ifnull(view_state_ranking, -1)
```

so a story resumes at the first **unseen item by rank**, not by timestamp. `RESUME_INDEX` is computed as `count(1) - remaining_count` and exposed to the card (G14). Unread-only filtering is `memories_content_read_state.read_state_key IS NULL` (G13).

This is the single most reusable mechanic in the whole study: **rank-based resume is stable across inserts and deletions**, where item-index resume is not.

### Cooldowns
- Photos: no numeric cooldown constant was recovered. `ranking_value DESC` plus read-state ordering is the only deterministic signal. `MemoriesCarouselShowLessLoggerBackgroundTask` and `EXTRA_HAS_SHOWN_LESS_MEMORIES` indicate "show less" feedback is recorded, but the decay is not visible.
- Snapchat: `MEMORIES_LABEL_COOLDOWN_IN_HOURS`, `MEMORIES_FEATURED_STORY_ARCHIVED_SNAP_NOTIFICATION_COOLDOWN_IN_MINUTES`, `ANDROID_FF_FLASHBACK_STALE_CHAT_DAYS_2`, `MEMORIES_ANDROID_HOURLY_BACKUP_RESURFACE_PERIOD`. Names only; defaults unknown.

### Dedupe across cards
- Photos: one memory per calendar day in the grid (G12), one per month. There is no recovered rule preventing the same *media* from appearing in two different stories (a photo can legitimately be in an anniversary and a person story).
- Photos: `memories_content.item_dedup_key` and the unique index over `(memory_id, media_local_id, item_dedup_key, is_thumbnail, is_full_width_thumbnail, is_souvenir)` dedupe **within** a story, not across stories.
- Snapchat: `MEMORIES_ANDROID_DEDUPE_PREVIEW_SAVES` dedupes at save/preview time.

### Old vs recent balance
Not recovered. `MEMORIES_RECENT_HIGHLIGHTS` and `MEMORIES_DAILY` are distinct types, so the product does mix recent and old, but no ratio or cap exists in the client.

## UI

- Card shows unread count and resumes mid-story (G14).
- `MemoriesCarouselMixin.FirstLoad` / `FullLoad` separate fast and complete carousel states.
- A "show less" path exists (`MemoriesCarouselShowLessLoggerBackgroundTask`, `EXTRA_HAS_SHOWN_LESS_MEMORIES`, and a guard log: `Shown less cluster memories were being shown in the FMC.`) — this is a real bug class to test for.

## Privacy

Read state and suppression must be applied together. A story whose only unseen item is hidden must not read as "1 new". Re-evaluate the count after the policy gate, not before.

## References

[G10](../references.md#photos) · [G12](../references.md#photos) · [G13](../references.md#photos) · [G14](../references.md#photos) · [G16](../references.md#photos) · [G19](../references.md#photos) · [S7](../references.md#snapchat) · [S10](../references.md#snapchat)

## Confidence

High for the resume SQL, read-state tables and one-per-day rule (D). Medium for "show less" being a live policy (D symbols, no formula). Low for every cooldown number and for old/recent balance.

## Luma notes

Adopt this shape, with our own constants:

| Rule | Proposal (P) |
|---|---|
| Resume | first unseen item by stable rank |
| Seen | `(story_id, item_id)` row, dedup-keyed for edits |
| One card per day | yes, deterministic tie-break |
| Impression cooldown | per story type, e.g. 3 days; longer for person stories |
| Dismissal | stronger and longer than an impression; per type |
| Caps | per person and per place per week |
| Cross-card dedupe | allow duplicates but cap the same media to 2 cards per rolling week |
| Old vs recent | alternate: at least one older-than-1-year card in the first N |

Recent screenshots and documents stay browsable but must not dominate nostalgic surfaces: exclude them from memory candidates by default.

Keep the whole policy a pure function of (catalog snapshot, read state, dismissals, now) so it is testable.

## Unknown

- Google's actual ranking weights and cooldown values.
- Whether read state is per account or per device.
- Whether a dismissal removes only the card or the underlying story.
- How `memories_carousel_schedule` is regenerated and invalidated.

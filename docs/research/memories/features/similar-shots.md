# Similar shots, bursts and stacks

[← index](../README.md) · [references](../references.md) · related: [editing-and-covers](editing-and-covers.md), [resurfacing](resurfacing.md), [privacy](privacy-and-suppression.md)

**Definition.** Grouping visually related frames — exact duplicates, bursts, and user-facing stacks — and choosing which frame represents the group.

## Trigger

| App | Mechanism | Evidence |
|---|---|---|
| Photos | `burst_media` table joined by `dedup_key`; burst flags in the query builder | G11 |
| Photos | `AutoBestTakeMoment`, `FiloliCandidate`, `FiloliState` tables; `PHOTO_STACKS`, `PHOTO_STACK_SETTINGS`, `PHOTO_STACK_MULTI_SELECT`, `photo_stacks` strings | I (classes4/6) |
| Snapchat | `memories_snap.multi_snap_group_id`; `MEMORIES_ENABLE_FOR_MULTISNAP_MERGE`; `MEMORIES_ANDROID_DEDUPE_PREVIEW_SAVES` | S7, S10 |

## Data

Three distinct relations, and neither app collapses them:

| Relation | Key | Meaning |
|---|---|---|
| Exact duplicate | `dedup_key` (content identity) | Same bytes/content, possibly different file |
| Burst / multi-snap | `burst_media`, `multi_snap_group_id` | Same capture session, ordered frames |
| Semantic neighbour | search cluster (`search_results`, `search_clusters`) | Visually similar, often different scene |

`dedup_key` is Photos' content identity; it is the join key for `burst_media`, `edits`, `backup_queue`, `search_results`, safety and saliency tables. A stack is therefore *not* a similarity listing — it is a separate relation with its own table.

## Mechanics

### Candidates
- Photos: burst membership is materialised in `burst_media`; the query builder expands bursts selectively:

| Flag | Effect |
|---|---|
| `isBurstSelectionPresent` | `LEFT JOIN burst_media USING (dedup_key)` |
| `burstTypesToExpand` | which burst types to expand |
| `expandAllBurstTypes` | expand all |
| `useBurstPagingIndex` | `INDEXED BY burst_paging_idx` (API ≥ 34) |
| `burstJoinWhere` | extra WHERE on the burst join |

- Photos best-take: `AutoBestTakeMoment(dedupKey, momentId)` and `FiloliCandidate(burstId, captureTimestamp, dedupKey, filoliState, numOfAttempts)` show a **moment to candidate to state** machine with retry accounting, not a one-shot score.
- Snapchat: `multi_snap_group_id` groups frames; `highlighted_snap_ids` records the chosen subset within a story.

### Filtering
Standard eligibility (G11). Stacks are filtered by *cover* rules, not membership: Photos' cover projection requires `is_thumbnail = 0` and excludes `shareable_type = 1` and `(shareable_type = 0 AND is_souvenir = 1)` (G10).

### Ranking / selection
- Photos: cover comes from `memories.cover_media_local_id` (explicit override) or `full_width_cover_media_local_id`, else is resolved from features (`bman` alternative cover, `olx` collection cover) — see G1's provider body. `AlternativeMemoryCoverFeature` and `AlternativeMemoryCoverFeature{coverMedia=…}` exist as named features.
- Photos: `memories_content.ranking` orders members; the cover is a separate column, so changing the cover does not reorder the story.
- Snapchat: `content_score` per snap is the only quality scalar; selection logic not recovered.

### Diversity
No "one stack per event" rule recovered.

## UI

| Behaviour | Photos | Snapchat |
|---|---|---|
| Stack preview | `PHOTO_STACKS` / stack strings in classes4 | multi-snap group in Memories grid |
| Choose cover | alternative cover feature, `cover_media_local_id` | `highlighted_snap_ids` |
| Remove from stack | `RemoveMemoryItemOptimisticAction` + rollback (`MemoriesRollbackStore`, `Failed to rollback item removal`) | story edit (`memories_snap_entry_order`) |
| Delete | soft delete/restore counters (`soft_delete_count`, `soft_restore_count`) | `has_deleted`, remote operation queue |

Snapchat's `MEMORIES_ANDROID_DEDUPE_PREVIEW_SAVES` implies duplicate suppression at *save/preview* time, i.e. before the memory layer sees the item.

## Privacy

Stack membership must be revalidated when a member becomes hidden: Photos' membership rows carry the suppression flags, but the **cover** path is independent and is re-resolved (G1 step 6). A suppressed frame can still be a stored cover id; the reader must re-check.

## References

[G10](../references.md#photos) · [G11](../references.md#photos) · [G1](../references.md#photos) · [S7](../references.md#snapchat) · [S10](../references.md#snapchat)

## Confidence

High for the existence and column shape of burst/stack relations (D). Medium for cover precedence (D bodies plus provider behaviour). Low for any similarity threshold, best-shot score, or `FiloliState` transition semantics.

## Luma notes

- Keep three tables: `dup_group` (exact), `burst` (session), `similar_edge` (semantic). Never merge them transitively.
- Cover override is a per-story column; changing it must not touch `ranking`.
- Unstack and "remove from story" are reversible and never delete originals. Use optimistic writes with a rollback store, as both apps do.
- Best-shot: compare within a burst only, bounded decode, user override wins. Do not present a score as objective quality.

## Unknown

- Photos' burst detection (time gap + visual similarity?) and `Filoli` state semantics.
- Whether Snapchat's `content_score` is computed locally or delivered.
- Cover selection when no alternative cover feature exists.
- What `is_souvenir` means for cover eligibility beyond "not a cover".

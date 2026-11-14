# Editable memories: membership, covers, titles, chapters

[← index](../README.md) · [references](../references.md) · related: [similar-shots](similar-shots.md), [resurfacing](resurfacing.md), [privacy](privacy-and-suppression.md)

**Definition.** A story the user can change — remove/add items, reorder, rename, choose a cover, split into chapters — without touching originals, and with the change surviving regeneration.

## Trigger

User action only. The recovered edit surfaces are explicit: `MemoryEditTitleDialogFragment`, `RemoveMemoryItemDialog`/`RemoveMemoryItemConfirmationDialog`, `RemoveMemoryDialogFragment`, `MemoriesRemixToggleConfirmationDialog`, `EditMemoriesCCLauncher`/`EditMemoriesCCVM`, `MEMORIES_EDITING_LIMIT` (Snapchat).

## Data

| Concept | Photos | Snapchat |
|---|---|---|
| Story row | `memories` (`memory_key`, `title`, `subtitle`, `title_type`, `subheader_type`, `render_type`) | `memories_entry` (`title`, `servlet_entry_type`, `is_private`) |
| Membership | `memories_content` rows with `ranking`, `page_id` | `memories_snap_entry_order(snap_id, entry_id, snap_order)` plus `snap_ids BLOB` |
| Curated subset | `media_curated_item_set BLOB` on the memory; `is_thumbnail` rows | `highlighted_snap_ids BLOB` |
| Chapters | `memories_pages(page_type, ranking, duration_secs, effect_render_instruction, is_soft_deleted)` | not recovered |
| Cover | `cover_media_local_id`, `full_width_cover_media_local_id`, alternative-cover feature | `highlighted_snap_ids` + `content_score` |
| Titles | `title`, `memories_title_suggestions(memory_row_id, title_suggestion)`, `can_pregenerate_title_suggestion` | `title`, `FriendshipFlashbacks.title/subtitle` |
| Edit state | `is_dirty`, `optimistic_write_time_ms`, `regeneration_state`, `is_user_managed`, `is_user_saved`, `stale_sync_version` | `memories_remote_operation` queue |

Two independent representations, both non-destructive:

1. **Photos: rows plus rank.** Membership is a database relation ordered by `memories_content.ranking`; the cover is a *separate* column. Reordering and re-covering are orthogonal.
2. **Snapchat: id arrays.** `snap_ids` is the ordered membership blob; `highlighted_snap_ids` is the curated subset. The story is edited by rewriting arrays, and `snap_order` preserves entry-local order.

## Mechanics

### Membership edits
Photos uses optimistic actions with a rollback store:

| Action | Effect |
|---|---|
| `MEMORIES_REMOVE_ITEM_OPTIMISTIC_ACTION` | remove one item, keep the story |
| `MEMORIES_REMOVE_OPTIMISTIC_ACTION` | remove the story |
| `MEMORIES_SAVE_OPTIMISTIC_ACTION` | persist a user-saved story |
| `MEMORIES_EDIT_TITLE_OPTIMISTIC_ACTION` | rename |

Failure paths are explicit: `Failed to rollback item removal, memoryKey=…, dedupKey=…, sharedState=…`. That is a real requirement: an offline removal must be reversible.

### Covers
Precedence recovered from the schema and provider:

1. `cover_media_local_id` (explicit user override)
2. `full_width_cover_media_local_id`
3. alternative-cover feature (`bman`, `AlternativeMemoryCoverFeature`)
4. collection cover (`olx`)

The provider re-resolves the cover with media features and can fail while the story still renders (`No cover media found for collection.`). A cover is *not* `memories_content.ranking = 0`.

### Titles
`title_type` distinguishes the title source (user / generated / fallback) without storing the source text. `memories_title_suggestions` holds **several** candidates per story, and `can_pregenerate_title_suggestion` gates precomputation. The prompt behind generation is in G17: it is grounded in date, moment summary, albums, people/pets, and coordinates.

Snapchat stores a single `title` plus optional `subtitle` and a `MEMORIES_EDIT_STORY_NAME_DIALOG`.

### Chapters / pages
`memories_pages` with `page_type`, `ranking`, `duration_secs`, `effect_render_instruction`, `is_soft_deleted` gives an ordered chapter list whose deletion is soft. Items point at a page via `memories_content.page_id`. This is the only recovered chapter model; it is richer than a flat item list and worth copying for multi-part stories.

### Return-to-photo anchor
The story player carries `media_dedup_key_to_scroll_to` (several mixins read it). The viewer returns to the exact originating photo rather than the start of the story.

## UI

- In-place rename dialog; remove-item confirmation; remix toggle confirmation.
- Editing limit exists on Snapchat (`MEMORIES_EDITING_LIMIT`) — there is a cap on how much can be edited, value unknown.
- `StoryGenerationProgressFragment` (Snapchat) shows generation progress, distinct from editing.

## Privacy

Removing an item from a story is not deletion and must not delete the original. Conversely, a hidden item must leave the story even if the user had explicitly kept it — policy outranks curation, but the user's edit should be preserved in case the item becomes eligible again.

## References

[G1](../references.md#photos) · [G10](../references.md#photos) · [G14](../references.md#photos) · [G17](../references.md#photos) · [S7](../references.md#snapchat)

## Confidence

High for schema, cover precedence and optimistic/rollback actions (D). Medium for title-source semantics (`title_type` ints not enumerated). Low for chapter behaviour in the player and for editing limits.

## Luma notes

- Model membership as ordered rows (`memory_item(memory_id, media_id, position)`), not an array blob, so a single removal is a keyed delete and Paging can read it.
- Cover is its own column with an explicit "user chose this" flag.
- Keep `edited_by_user` per field (title, cover, membership, order) and never overwrite a user edit on regeneration.
- Persist `generation_revision` and `catalog_revision`; a manual edit outlives both.
- Return-to-photo anchor is mandatory for continuity.

## Unknown

- `title_type` / `subheader_type` value meanings.
- Whether `media_curated_item_set` is a redundant cache of membership or a distinct curated set (both `snap_ids` and `highlighted_snap_ids` exist in Snapchat; Photos has the blob *and* rows).
- Chapter generation (automatic vs manual).
- Snapchat's `MEMORIES_EDITING_LIMIT` value and what it limits.

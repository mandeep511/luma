# Suppression and privacy

[← index](../README.md) · [references](../references.md) · related: [on-this-day](on-this-day.md), [people-over-years](people-over-years.md), [notifications-and-widgets](notifications-and-widgets.md)

**Definition.** How hidden dates, hidden people/pets, disabled creation types and private vaults are applied to everything a memory exposes.

## Trigger

Policy is applied continuously: on candidate query, on cover resolution, on read-state counts, and again before export, sharing or notification.

## Data

| Control | Storage | Evidence |
|---|---|---|
| Hidden date ranges | per-membership `memories_content.hidden_date_ref_count` | G10, G15 |
| Hidden people | `memories_subjects` → `search_clusters`, filtered via `hideShownLessFaceClusters` | G11, G3 |
| Disabled creation types | `memories_content.is_disabled_creation`; settings `CreationTypesActivity`, `MemoryTypesActivity` | G10, G11, G3 |
| Hidden media set | query-time exclusion of `media.dedup_key NOT IN (<set>)` supplied by a config provider | G11 |
| Private-memory override | `memories.show_hidden_items_in_private_memory` (per story) | G10, G11 |
| My Eyes Only | Snapchat `memories_entry.is_private`, `memories_meo_confidential(hashed_passcode, master_key, master_key_iv)` | S7 |
| External access | calling-package verification + per-UID URI grant | G1 |

## Mechanics

### Hidden dates are reference-counted, not boolean
Recovered statements:

```sql
UPDATE memories_content SET hidden_date_ref_count = hidden_date_ref_count + ? WHERE media_local_id = ?
UPDATE memories_content SET hidden_date_ref_count =  ? WHERE media_local_id = ?            -- rebind
UPDATE memories_content SET hidden_date_ref_count = hidden_date_ref_count - ? WHERE media_local_id = ? AND hidden_date_ref_count > 0
```

The guard and the absolute-rebind case are the design: overlapping ranges compose, and removing one range cannot un-hide a photo still covered by another. Each mutation notifies a content URI so open cursors refresh.

### The gate is a single predicate
`skipHiddenMemoriesContent` expands to:

```sql
(memories_content.hidden_date_ref_count = 0 OR memories.show_hidden_items_in_private_memory = 1)
```

`filterDisabledCreationsInMemories` expands to:

```sql
(memories_content.is_disabled_creation = 0 OR memories.show_hidden_items_in_private_memory = 1)
```

So "private memory" is a per-story escalation that re-admits content hidden by *these two* controls only. It does not re-admit trashed or inaccessible media, and it does not bypass person hiding.

### Person suppression is a join, not a filter on media
`hideShownLessFaceClusters` adds the `memories_subjects → search_clusters` join. Hiding a person therefore removes the *subject link*; the story can survive without that person. `memories.skip_hidden_face_check` exists as a debug override — not a product behaviour.

### Private vaults
Snapchat's MEO stores only a hashed passcode and wrapped key material. Automatic memories read from the non-private tables; `memories_entry.is_private` marks a private entry (exact vault linkage not proven). Logout purges local state (`MemoriesLogoutPurgeComponent`, `MEMORIES_PURGE_LOCAL_DATA`; names only). No MEO content appears in the flashback bucket table.

## UI

| Control | Surface |
|---|---|
| Hidden dates | `MemoriesDateHidingActivity` + `MemoriesDateHidingWorker` (G2) |
| Hidden people | `MemoriesPeopleHidingActivity` (G3) |
| Disabled types | `MemoryTypesActivity`, `CreationTypesActivity` |
| In-story hide | `MemoriesHideMenuDialog`, `MEMORIES_HIDE_FACES_TOOLTIP`, `show_memories_hide_tooltip`, `memories_hide_tooltip_seen_count` |
| Vault | Snapchat `MEMORIES_MEO_*` pages (create/reconfirm/forgot passcode) |

## Cross-surface application

| Surface | What must be re-checked | Recovered evidence |
|---|---|---|
| Membership | predicate at query time | G11 |
| Cover | independent resolution path; can succeed for a suppressed frame | G1 step 6, G10 cover columns |
| Title | generated from people/place; must be regenerated or masked after a hide | G17 |
| Read count | unread count is computed from joined rows, so it follows the gate | G14 |
| Export/share | separate action, separate media resolution | `MemoryVideoExportVM`, `SplittiMemoryActivity` |
| Notification | resolved again at tap; can expire | G19 |
| External API | caller identity + URI grant per package | G1 |

## References

[G1](../references.md#photos) · [G2](../references.md#photos) · [G3](../references.md#photos) · [G10](../references.md#photos) · [G11](../references.md#photos) · [G15](../references.md#photos) · [G17](../references.md#photos) · [S7](../references.md#snapchat) · [S10](../references.md#snapchat)

## Confidence

High for the refcount mechanism, the predicate text and the query flags (D). Medium for person suppression being driven by cluster state (join present; cluster flags not decompiled). Low for any UI copy or for what "show less" does numerically.

## Luma notes

- Two levels, documented: **block** (never appears) and **show less** (lower priority, still allowed). Do not copy an irreversible "hide" without an undo.
- Represent hidden dates as ranges in their own table plus a per-item computed flag; if a materialized count is used, keep the same ±/rebind discipline and a `> 0` guard.
- Apply policy through one repository function used by list, cover, title, export and notification paths. A second implementation will drift.
- Private/vault content is excluded from automatic memories entirely; no override.

## Unknown

- What `show_hidden_items_in_private_memory` is exposed as in the UI and when it is set.
- The hidden-media key set's origin (`aamq` provider) — likely a locked folder, not confirmed.
- Whether a hidden person also hides a *group* memory in which they appear, or only single-person stories.
- Whether either app redacts titles/covers in notifications.

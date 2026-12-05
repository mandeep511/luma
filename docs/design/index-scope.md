# People: You first, and the AI folder scope (25 November 2026)

## Lifecycle implementation — 4 December 2026

Source revocation/deletion and hidden revision/folder changes notify analysis after catalog commit,
including hidden/trashed owners. Notifications are coalesced, bounded and retried; an in-flight edit
of the same ID remains pending. Removing the last fingerprint owner retires native work; shared
duplicates keep theirs. Late callbacks cannot recreate work with no owner. Folder AI-off continues
to retain cached evidence, so temporary scope exclusion does not become a destructive forget.
The [queue recovery report](../development/queue-recovery-2026-12-04.md) records regression coverage.

Dial: **VARIANCE 5 / MOTION 4 / DENSITY 7** (project default). The photos stay the loud element;
the two decisions below are quiet chrome that changes what the grid means.

## Brief

```
WHO:        the owner scrolling People at 11pm to find themselves, and the owner who does not
            want screenshots, downloads or old WhatsApp folders shaping People and Search.
FEELING:    "that's me, right there" and "nothing is hiding" — one tap, one switch, no doubt.
ACTION:     open yourself first; or switch a folder off and watch its people leave without a
            confirmation, a delete or a spinner.
ONE THING:  identity is a pinned place, and the AI folder scope is a reversible choice, never a
            deletion.
KILLED:     a full-width "You" hero duplicating the first grid cell (it competes with the photos
            and breaks the 2-column rhythm); a Settings-only master list with no photo counts (the
            user cannot tell what a switch will hide).
MOMENT:     flipping a folder off makes its people disappear; flipping it on brings the same
            people back instantly because nothing was re-encoded.
```

## You first

- **Source of truth.** `persons.is_me` already exists and CatalogPeopleRepository preserves it
  through merge. The catalog query now orders `is_me DESC` first; `stablePeopleOrder` also hoists
  the current "You" explicitly, so re-marking someone moves them to the top in the same visit
  instead of waiting for a name/count change.
- **Stable and quiet.** The cell is the ordinary cover cell plus the existing `You` badge; no
  larger card, ring or animation. The scroll indicator says "You" when the person has no name, and
  the person page title does too. `stateDescription` announces "You" to TalkBack.
- **Zero-photo identity.** "You" is kept in the list when every in-scope photo is gone, showing
  `0 photos` honestly. Hiding "You" moves it to Hidden people like anyone else. "This isn't me"
  clears the flag; the previous person returns to name order.
- **Surrounding surfaces.** Person pickers, merge sheets and This-is-me in Settings use the same
  ordered directory; no second copy of the ordering exists.

## AI folder scope

- **Default on.** Every folder, including folders the phone gains later, is in scope. Absent
  `folder_prefs` means included, so an upgrade never silently removes People or Search results.
- **One preference, no deletion.** `folder_prefs.ai_indexed = 0` stops new analysis and hides the
  folder from People, Search, object/text understanding and the indexing plan. Faces, names,
  corrections, OCR and vectors stay on disk; turning it back on restores them without re-embedding.
- **Immediate truth.** A scope write refreshes affected person counts/covers in one bounded
  transaction and prunes an unnamed shell only if it now has no evidence. A folder move between
  folders is handled by a person trigger; a deleted media row is handled by the existing delete
  trigger, both scoped to the current scope.
- **Fast re-add.** Only in-scope, visible, in-folder media is paged back to the ML gateway. Work
  already completed in the runtime ledger is skipped; no library-wide scan is needed.
- **Honest denominators.** Indexing status, Search coverage and People coverage count in-scope
  photos, so a disabled folder cannot leave a progress bar permanently short. The library, Folders
  and the viewer keep counting every photo.
- **Entry point.** People overflow → **Indexed folders** (the surface where a missing person is
  noticed), opening one sheet. Each row has the real trigger-maintained photo count, source and
  parent when ambiguous, and a switch. The header says "N of M folders" and the in-scope photo
  total; the footer says new folders start on and names/corrections are kept.
- **States.** Loading ("Checking your folders"), empty ("No folders with photos yet"), all off
  (People page says "No folders are indexed" with one action to reopen the sheet), no scope change
  possible (write failure → one error snackbar, switch stays where the catalog says).

## Edge cases walked

| Situation | Behaviour |
|---|---|
| Folder deselected after indexing | Counts/covers refresh; faces and vectors kept; People may show fewer photos; Search stops returning them. |
| Folder reselected | Counts return immediately; only missing vectors are queued; no re-encode of existing evidence. |
| Last in-scope photo deleted | Person count falls through the delete trigger; unnamed empty shells are pruned; out-of-scope faces remain. |
| Photo moved into/out of scope | `media_people_folder` refreshes affected persons in the same transaction. |
| Folder excluded from the library | Already hidden from library/AI; not offered in the scope sheet; its `ai_indexed` preference survives if the exclusion is undone. |
| SD card detached | Folder is unavailable; kept out of the sheet until it returns; preference survives. |
| New folder or new photo | Folder defaults included; the existing sync observer queues new in-scope media; out-of-scope media is visible in the library but not queued. |
| New photo in a deselected folder | Library shows it; scope queries exclude it; `indexableIds` refuses it; no vector is created. |
| Rename on disk | Sync creates/uses the new folder row; a new folder starts included. This is a known limitation of path-keyed preferences. |
| Pinned person cover is in a hidden folder | Cover falls back to an in-scope face and the pin is cleared, matching the existing Trash/Locked behaviour. |
| You marked, then the folder is deselected | "You" stays first with 0 photos; no identity is lost. |
| Folder scope write fails | Snackbar "Couldn't update indexed folders"; the switch keeps the catalog's truth. |
| All folders off | People shows the dedicated all-off state; Search reports an honest empty index, not "no results". |

## Reference

Google Photos 8.1's Photos view (reverse-engineering note 08) defaults the main grid to DCIM/RAW and
lets per-app overrides add other folders; its Locked folder is private and not readable by other
apps (note 09). We keep the per-folder mental model, but **default every folder on** so an upgrade
never silently removes existing People/Search coverage, and we never touch the Locked folder. The
Locked/excluded bits remain separate from this scope.

## Tests

- `:core:data` `IndexScopeTest` — default on; off drops counts but keeps faces/vectors; on restores;
  folder move trigger; delete trigger; You first with zero photos; repository switch path.
- `:core:data` `IndexScopeSqlTest` — every search fragment carries the scope; scope alone does not
  force the full-library BitSet.
- `:feature:people` `PeopleOrderingTest` — You first across count/name changes, re-marking, and zero
  photos.
- `CatalogMigrationTest` — v12 adds `ai_indexed` and the folder person trigger; upgraded installs
  stay included.

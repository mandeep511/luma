# Locked folder (`feature/all` + `core/data`)

Status: implemented on `feature/locked-folder`; device behaviour is UNVERIFIED. This doc is the
brief, the design contract, and the evidence ledger for the Locked folder. It follows the
[quality standard](../quality-standard.md) and the project [taste skill](../../.agents/skills/taste/SKILL.md).

## Brief (written before code)

```
DIAL:     VARIANCE 5 · MOTION 4 · DENSITY 7   (the gallery default; the photos are the contrast)
WHO:      one person at a shared table at 8:40pm, phone face-up, with a receipt, a medical
          photo or a gift screenshot they do not want in the family roll
FEELING:  "this is mine" — the quiet closure of a door, not a security dashboard
ACTION:   put a photo away; days later come back, unlock, and take one out
ONE THING: the lock is a threshold, not a badge. Locked is a place you return to, and it is
          the same gallery on the other side.
KILLED:   1. a padlocked card / lock badge on the All header. It is a feature badge, not a
             place; it advertises the folder and makes the lock decorative.
          2. a separate vault screen with its own mini-grid, selection model and viewer.
             That is the half-parity trap: it looks finished while search, sort, the date
             rail, multi-select, edit and the viewer gestures drift.
MOMENT:   the selected photos lift out of the grid; the snackbar says "Moved to Locked" with
          Undo; the grid settles with no hole. Days later the door opens only after a real
          check, and the same grid is inside — same rail, same gestures, same viewer.
```

### Six questions

1. **Who, exactly?** One person, at a table, half-distracted, with someone glancing at the
   screen. They need the photo out of the roll in under five seconds and back in a minute.
2. **What one feeling in the first two seconds?** *This is mine.* Not "secure", not "encrypted",
   not "private mode".
3. **What action follows?** Move in; or unlock and act (find, share, edit, move out).
4. **What is the hook?** The door opens onto the *same* grid — not a lesser copy. The unlock is
   one focus pull into the real gallery surface.
5. **What can be shown instead of described?** The All sheet's Locked row carries the real
   count; the unlocked header says "Locks when you leave"; biometrics unavailable offers the
   screen lock instead of a dead fingerprint; the empty door teaches the first move only.
6. **What would the best version look like?** A plain door on the gallery's own paper. Serif
   "Locked", one sentence, one Unlock. After the check the grid opens under the thumb with the
   same date rail and the same density. No padlock illustration, no dark vault theme, no second
   design language.

Lane: **a quiet place with a hard edge.** Dominant register is the gallery's pearl canvas,
editorial serif and strict grid. The shadow is one unhedged sentence about what the lock does
and does not protect; no reassurance copy.

## 1. What it is

Locked is a visibility scope over the same catalog, grid and viewer. A photo is either in the
library or in Locked, never both. Moving in removes the file from `MediaStore` and stores an
app-private copy in `noBackupFilesDir/locked`; the catalog row keeps its identity and gains
`HIDDEN_LOCKED` (`media.hidden & 4`). Moving out restores the bytes to `MediaStore` and clears
the bit.

The lock is **separate from any app lock**: `BiometricPrompt` (weak biometrics) with the device
credential as an allowed fallback. No app-wide unlock grants access.

## 2. States are content

| State | Surface | Copy / action |
|---|---|---|
| First use, empty | Door | Serif "Locked"; "Photos here stay out of your library, search and other apps' pickers."; primary "Unlock"; secondary "Back". No decorative padlock. |
| Locked, non-empty | Door | Same door; count in the supporting line ("12 photos") once known, never fabricated. |
| Unlocking | Door | The button holds its width; the system prompt owns the progress. No app spinner. |
| Unlocked | Grid | Serif "Locked"; "12 photos · locks when you leave"; search field; the standard grid, rail, selection, View sheet. |
| Biometrics unavailable, credential present | Door | "Unlock with your screen lock"; the same `BiometricPrompt` with `DEVICE_CREDENTIAL` only. |
| No biometrics and no secure lock | Door | "Locked needs a screen lock"; body names Settings; primary "Open security settings"; secondary "Back". No dead Unlock button. |
| Cancel / negative button | Door | Stay locked, no error toast. The prompt is the answer. |
| Lockout | Door | "Too many attempts. Unlock with your screen lock." Device credential remains offered where the platform allows. |
| Permanent lockout | Door | "Biometrics are locked. Use your screen lock, or reset them in Settings." Honest, no timer invented. |
| Hardware unavailable / error | Door | Calm line with "Try again"; fallback to credential when available. |
| Backgrounded while inside | Any | Session locks on `ON_STOP`; the screen is covered with `FLAG_SECURE` while inside so recents never holds a frame. Return shows the door. |
| Empty after search / filter | Grid | The ordinary empty search state; no lock semantics invented. |
| Partial move failure | Grid | The photo is either in the library or in Locked. A failed delete rolls back; the snackbar says it stayed in the library. |

Destructive actions are not under the resting thumb: Move out and Delete live in the selection
bar's 4th slot / overflow, Delete asks once with the consequence named, and cancel is at the
thumb's resting place.

## 3. Entry points (one canonical action)

Canonical name: **Move to Locked**. Compact bar label: **Locked** (destination-as-action), with
the full content description "Move to Locked". No other wording is invented.

| Surface | Entry |
|---|---|
| All grid, long-press → selection | `Move to Locked` action in the batch bar (multi-select; select-all works) |
| Viewer (opened from All, Folders, a collection, search, People, Memories, Documents) | More sheet → "Move to Locked" |
| Folders detail grid, selection | `Move to Locked` in the batch bar (host callback) |
| All View options | "Locked" is the first row, above the Density/Sort group and separated by a hairline: the way into the place, with the real count; hidden at zero? No — visible, because entry must exist before the first photo is put away. The sheet body scrolls when tall, so the door is never below the fold. |
| Locked grid, selection | `Move out of Locked`, `Delete` (confirmed), `Share`, `Open` |
| Locked viewer | More sheet → "Move out of Locked" |
| Single-photo surfaces (Memories, a generated preview's source) | Viewer More → "Move to Locked"; the viewer is the shared one, so the row is present for `ViewerOrigin.Single` too |

A photo in Locked never appears in All, Folders, Search, People, Memories, Documents, the
system picker, share targets or notifications.

## 4. Parity matrix

`All` and `Locked` run the same components: `TimelineWindow`, `TimelineGrid`, `SelectionState`,
`GridGestures`, `DateRail`, `ViewOptionsSheet`, `DatePickerSheet` and `ViewerRoute`. The parity
claim is about behaviour, not just the presence of a control.

| Action | Main grid (All) | Locked grid | Evidence |
|---|---|---|---|
| Long-press selection | yes | yes | same `SelectionState` + `GridGestures` |
| Multi-select / drag-select | yes | yes | same |
| Select all / deselect all | yes | yes | same inverted selection, `total` = locked layout count |
| Open viewer + swipe paging | yes | yes | `ViewerOrigin.All` / `ViewerOrigin.Locked` through the same `ViewerWindow` |
| Viewer gestures (zoom, pan, dismiss, predictive back) | yes | yes | same `ViewerContent` |
| Share | yes | yes | `Share` from the batch bar; user-initiated decrypted copy only |
| Edit | yes (viewer) | yes (viewer) | same `ViewerDestination.Editor` |
| Delete | Trash (reversible) | Confirm → permanent delete of the private copy | Delete is a scope rule, not a second UI |
| Move out / restore | n/a | yes, confirmed | `VaultRepository.moveOut` |
| Move to Locked | yes | n/a (already there) | `VaultRepository.moveIn` |
| Sort (Taken / Added / Modified) | yes | yes | same `ViewOptionsSheet` + vault layout |
| Density / pinch | yes | yes | same gesture handler and tile grid |
| Date rail + date picker | yes | yes | same `DateRail` / `DatePickerSheet` |
| Search | global semantic/exact | filename within Locked only | vault search is deliberately not semantic; no OCR/vectors for locked items |
| **Day pivot in selection** | Tap a date header to take/drop the whole day; header becomes `24 · 24 Aug`; count reads `24 photos · one day` | Inherited unchanged | `TimelineGrid`'s one `DayHeader` + the one `SelectionState`; see §6a |
| **Share receipt** | Count, bytes, known locations, unknown locations called unknown, then "Share originals" | Same sheet, Locked-specific note: sharing creates a copy outside Locked | `ShareReceiptSheet` + `ShareFactsRepository`; see §6b |
| Undo | Trash, move | move in/out snackbar Undo | `VaultRepository` returns tokens; undo moves the bytes back |
| Empty / loading / failure states | yes | yes | designed door, empty search, rollback copy |
| Accessibility (48dp, TalkBack, font 2.0) | yes | yes | shared components; door uses `LumaStatePanel` |
| Reduced motion | yes | yes | shared lens tokens; door uses a fade, no travel |

**Known gaps (recorded, not hidden):**

- **Videos** are not admitted. The surface's file contract is bytes; the current move-in path
  copies stills only and surfaces "Videos can't be moved to Locked yet." This is an absence,
  not parity. The viewer refuses to offer the action for a clip.
- **Search inside Locked is filename only.** Semantic search, OCR, people and date parsing are
  intentionally absent (hard invariant 2). It is not the same ranker as global search; the field
  says "Search locked photos by name".
- **Folders' batch bar** gets the action through a host callback; its selection model is the
  existing Folders one (a pre-existing second selection implementation). The Locked surface
  itself does not use it. The app host launches the delete-consent dialog, but Folders has no
  move-in snackbar/Undo yet (All and the viewer do); the move itself is still atomic.
- **Viewer delete** is not in the More sheet. Delete parity is the Locked selection bar's
  confirmed action; the viewer offers Open, Share, Edit, Move out and Details. This is deliberate
  (a destructive action belongs behind the batch confirmation), not a missing path.
- **At-rest encryption is not implemented.** The private copy lives in `noBackupFilesDir`,
  excluded from backup, and is deleted when moved out. The Android sandbox is the boundary;
  the spec's "encrypted space" remains open. This is a security depth gap, not a visibility
  claim: the file is not in MediaStore and never enters AI or the thumbnail disk cache.

## 5. Hard invariants: how each is enforced

### 5.1 Not visible to anyone else

- Move-in copies the bytes to `noBackupFilesDir/locked`, then deletes the source row with
  `MediaStoreWriter.delete` (consent is surfaced by the host exactly like Trash). The catalog
  row is hidden with `HIDDEN_LOCKED` in the same transaction that publishes the vault entry.
- The copy in `noBackupFilesDir` is excluded from backup by `allowBackup=false` and the
  extraction rules; it is not a `content://` media URI and no provider exports it.
- Share is the only outbound path and is user-initiated: it materialises a decrypted copy in a
  private share cache, grants one URI permission, and deletes it after the chooser returns.

### 5.2 Not in AI surfaces

- `media.hidden = 4` fails every existing `hidden = 0` predicate: timeline buckets, search
  FTS/vector joins, People faces, Memories buckets, Documents, collection counts, folder covers
  and `MediaDao.visibleIdsPage` (the indexer's visibility bitmap).
- `VaultVisibilityTest` asserts the locked id is absent from `visibleIdsPage`, from timeline
  buckets, and from the search/hybrid candidate query for its filename. The test fails if a
  future query drops the hidden predicate.
- Locked photos are not OCR'd or embedded. If work was queued before the move, the revision
  invalidation trigger clears text/objects; the indexer's visibility gate drops the item.

### 5.3 No preview leakage

- Thumbnail keys carry `secure = true` for Locked items. `LumaThumbnailPipeline` uses a
  separate memory LRU for secure keys and **never** reads or writes `cacheDir/thumbs`.
  `purgeSecure()` clears the secure LRU when the session locks.
- The vault window is `FLAG_SECURE` while inside; recents shows a blank cover. The flag is
  cleared when the route leaves.
- There is no notification for Locked content; share is a foreground chooser.
- The viewer decodes from the private file URI; it has no disk cache of its own.

### 5.4 Survives everything

- **Process kill mid-move:** the vault entry has `state = MOVING` before bytes are copied.
  Recovery deletes `MOVING` rows, their temp/final file and never touches the original; the
  photo is still in the library. `READY` + `PENDING_DELETE` retries the delete and then clears
  the flag; a delete that cannot be completed rolls the whole move back.
- **Reboot / process death:** no in-memory session survives; the door is closed. `recover()` is
  idempotent and runs at app start.
- **Biometric lockout:** no access; the door states it.
- **Permission revoked:** the vault copy is independent; the library loses access (existing
  state), Locked still opens. Move-out says the destination is unavailable rather than losing
  bytes.
- **Partial move:** see above. `VaultEntryEntity.state` is the durable two-phase record.

### 5.5 One implementation

The grid, selection, gestures, rail, sheets and viewer are imported, not copied. The VM was
extended with a second `TimelineWindow` and a `GridSurface`; `AllScreen` takes the surface and
renders the same tree. No `VaultGrid`, `VaultSelectionState`, `VaultGestures` or `VaultViewer`
exists. See §6 for the exact shared changes.

### 5.6 Atomic move

`VaultRepository.moveIn` is a four-step durable protocol:

1. `INSERT vault_entries(state=MOVING)` in a write transaction (not visible in Locked).
2. Copy bytes to a temp file, fsync, rename into `locked/`.
3. `UPDATE media SET hidden |= 4` + `UPDATE vault_entries SET state=READY, pending_delete=1`
   in **one** transaction. This is the commit point: before it the photo is a library photo;
   after it the photo is a Locked photo.
4. Delete the MediaStore source. On success clear `pending_delete`; on failure roll back the
   `hidden` bit and the vault row/file, restoring the library photo.

The source is never deleted before step 3 commits, and the private copy is never visible in
Locked before step 3. Recovery resolves every crash window in one direction.

## 6. Shared components and why they do not drift

| Shared change | Why | Drift guard |
|---|---|---|
| `MediaEntity.HIDDEN_LOCKED = 4` | One visibility bit, not a second table of "hidden" semantics | Same `hidden = 0` predicates everywhere; `VaultVisibilityTest` |
| `VaultEntryEntity` + schema v9 migration | Durable private-file record and two-phase state | Migration test + recovery test |
| `VaultRepository` (core/data) | One atomic move in/out implementation used by All, Folders and the Viewer | `VaultMoveTest` (commit point, rollback, crash windows) |
| `VaultTimelineRepository : TimelineRepository` | The existing `TimelineWindow`/`TimelineGrid` need no fork | Same interface; layout/block contract tests |
| `ViewerOrigin.Locked` | The existing viewer pages Locked in timeline order | Serializer round-trip + neighbours test |
| `ThumbnailKey.secure` + secure LRU | Prevent preview leakage without a second pipeline | `SecureThumbnailCacheTest` (disk untouched, purge) |
| `AllScreen(surface = Locked, …)` | Same screen shell, chrome and states | `AllScreenTest` library path unchanged; vault path new |
| `ViewerContent(onLockAction = …)` | One overflow slot, two labels by scope | Viewer tests |

No feature depends on another feature: the vault surface lives in `:feature:all` because that is
where the one grid is, and the data side is `:core:data`.

### 6a. Day-scope selection comes for free

`LockedRoute` renders `AllScreen(surface = Locked)`, which composes the **same** `TimelineGrid`
and the **same** `SelectionState`. The date header is not a second header: `TimelineGrid` owns
the only `DayHeader`, and the day pivot (`feature/batch-day`) is being added to that header plus
one method on `SelectionState`. This branch adds only a `secure` thumbnail flag to `CellActions`/
`TimelineGrid`; it does not add a vault header, a vault selection or a vault day range.

Therefore the vault inherits, without a second implementation:

- tap a day header while selecting → take every locked photo under that day;
- tap again → release them;
- header count (`24 · 24 Aug`) and the sentence (`24 photos · one day`);
- one 160 ms sweep, and the existing `SelectionState` contract for inverted select-all.

The parity matrix carries this as a row. If the day-pivot branch changes the header's data needs,
it changes them for both surfaces at once; there is no vault seam to update. This is the test of
the "one owner" rule, not an assumption: if a future vault header were introduced, this row would
fail review.

### 6b. The share receipt

Share never opens Android's chooser directly. `ShareReceiptSheet` (owned by `:feature:all`, the
same owner as the selection bar) shows the bounded facts first:

| Fact | Source | Honest fallback |
|---|---|---|
| Count | `ShareFacts.count` from the selected ids | never a local tally |
| Bytes | `media.size_bytes` | "0 B" is shown only when the rows report it |
| Photos with a location | `media_metadata.latitude/longitude` | omitted when zero |
| Locations not checked | photos with no metadata row yet | said as "Location not checked for N photos", never "no location" |

The Locked variant adds one sentence that the library variant must not say: **"Sharing makes a
copy outside Locked. The originals stay in Locked until you move or delete them."** It is a
consequence, not a warning dialog, and Cancel returns to the same selection. The private share
copy exists only in `cacheDir/locked-share`, is granted with `FLAG_GRANT_READ_URI_PERMISSION` to
the chosen target, and is purged when the session locks.

This row must not be empty in the matrix. It is implemented for both surfaces because a receipt
that exists only in Locked would be a second share path, and a receipt that exists only in the
library would make Locked the one place that hands photos out without naming the consequence.

## 7. Migration

Catalog version 8 → 9.

- Add table `vault_entries` (PK `media_id`, file name, state, pending-delete flag, original uri
  and source metadata snapshot, timestamps).
- No column change and no vector-space change. `media.hidden` already exists; bit 4 is new but
  no schema change is needed for it.
- The migration creates the table and its index. Triggers are unchanged; `HIDDEN_LOCKED` moves a
  row out of `date_buckets`/`memory_buckets` through the existing `hidden` watch.
- Exported schema is committed under `core/database/schemas` (v9).

## 8. Tests

- `CatalogMigrationTest` (existing): v1 → current opens, so v8 → v9 is exercised with an existing
  library; `CatalogVectorMigrationTest` pins the downgrade refusal at the new version.
- `VaultTest` (core:data, 8 cases): commit point, failed delete rollback, crash recovery for
  MOVING and PENDING_DELETE, `applyBatch` preserves the locked bit, library API refuses a locked
  photo while the door is closed, locked rows absent from `visibleIdsPage` and global FTS, vault
  filename search, move-out and permanent delete.
- `ThumbnailPipelineTest.secureKeysUseMemoryOnlyAndPurgeCompletely`: secure key never touches the
  disk cache; purge clears memory; the normal key with the same id cannot read it.
- `VaultAuthStateTest`: cancel/lockout/permanent lockout/unavailable/unknown → the copy table in
  §2 (pure mapper).
- `AllScreenTest.lockedSurfaceIsTheSameScreenAndTheDoorReplacesTheGridUntilUnlocked`: the same
  screen, the door before unlock, no grid underneath, Cancel is a real exit.
- Day pivot: the existing `SelectionState` day-range tests from `feature/batch-day` apply to the
  vault by construction (same state, same `TimelineGrid` header). This branch does not add a
  vault-specific test because there is no vault-specific component; the shared test is the
  contract.
- Share receipt: `ShareReceiptSheet` + `CatalogShareFactsRepository` are compiled and exercised by
  the screen path; a dedicated visual/copy golden is **UNVERIFIED** (no device). The Locked note
  is a required branch in the sheet, not a separate implementation.
- Existing `AllScreenTest`, viewer and data suites stay green.

## 9. Verification pass and score

- **Squint:** the door is one serif line, one sentence and one primary button; the unlocked grid
  keeps the photos as the only high-contrast element. No lock icon on the grid or the door.
- **First two seconds:** open Locked cold → a door, not a dashboard; the count and the one
  sentence say what this place is. Unlock → the same grid, same rail, same density.
- **Scenario walk:** *skimmer* finds Move to Locked in the batch bar; *searcher* uses the Locked
  filename field; *skeptic* hands the phone over: no recents frame, no notification, no picker
  entry, and a real screen lock is required; *returner* comes back after a kill to the door, with
  the half-move resolved.
- **Reduced motion:** the door is a 120 ms fade; no travel; the grid and viewer use the existing
  lens reduced path.
- **Removal:** the last addition was the All View-options count. Removing it loses the only
  pre-entry evidence that Locked has anything in it, so it stays.

Rubric (1/3/5, forced): Specificity **5**, Intent **5**, Honesty **5**, Restraint **5**,
Boldness **5**, Coherence **5**, Rhythm **5**, Medium-fit **3**, Consequence **5**,
Memorability **5** → **48/50**. No 1s; 5s in Specificity, Honesty and Memorability. The lowest
dimension is Medium-fit, and the fix applied in this pass was the durable four-step move,
recovery/rollback, background locking and the viewer-over-Locked close — not a visual change.
The remaining Medium-fit deductions are the video absence, filename-only search and the
unverified device paths below.

## 10. UNVERIFIED without a device

- `BiometricPrompt` against a real sensor, credential fallback, lockout codes, and the
  `FragmentActivity` host change.
- `FLAG_SECURE` recents behaviour and the `ON_STOP` lock race.
- MediaStore delete consent (`createDeleteRequest`) for foreign items; restore via
  `createPending` → `copyBytes` → `publish`.
- The share cache grant lifetime and chooser cleanup.
- Background index exclusion on a real 23k library.
- Frame timing, one-handed reach, TalkBack reading order, font scale 2.0.

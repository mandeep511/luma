# Locked folder (`feature/all` + `core/data` + `core/vault`)

Status: implemented on `fix/vault-door`; the crash path and the setup were exercised on an API 36
emulator, while the physical Pixel 9 detached before the verification run (see §13). This doc is
the brief, the design contract, and the evidence ledger for the Locked folder. It follows the
[quality standard](../quality-standard.md) and the project
[Gallery taste skill](../../.agents/skills/gallery-taste/SKILL.md).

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
| No biometrics enrolled, secure lock present | Door | "Unlock with your screen lock"; the prompt allows `DEVICE_CREDENTIAL` only, with no negative button. |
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
| Locked viewer | More sheet: "Move out of Locked", "Delete from Locked" (confirmed, permanent) |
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
- **Viewer delete is in the More sheet (16 November 2026).** Outside Locked it is the grid's
  reversible Trash; inside Locked it is the confirmed permanent "Delete from Locked". Both use
  `core:model`'s `PhotoActions` for availability, `core:data`'s `PhotoActionRunner` for the write
  and `core:designsystem`'s photo-action copy, so the batch bar and the viewer cannot disagree.
  The previous "batch-only" rule was half-parity: a photo read in the viewer could not be deleted
  from it without leaving the surface.
- **At-rest encryption is not implemented.** The private copy lives in `noBackupFilesDir`,
  excluded from backup, and is deleted when moved out. The Android sandbox is the boundary;
  the spec's "encrypted space" remains open. This is a security depth gap, not a visibility
  claim: the file is not in MediaStore and never enters AI or the thumbnail disk cache. The
  first-use setup says it plainly ("Not encrypted at rest — a private copy inside Gallery, not a
  scrambled file") instead of implying more than the app does.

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

**Every step that writes runs through `LumaDatabase.criticalWrite`** (`core:database`). The body is
database work only; the byte copy stays outside it. A move is started by a tap and may be cancelled
by the screen that started it (viewer close, route pop), so a transaction that has begun must reach
its terminal state. The catalog's single writer connection is too precious to be abandoned
half-acquired: on 16 November 2026 a starved writer stalled every catalog write for 30+ minutes and
the move silently never inserted its `MOVING` row.

### 5.7 Refresh after a move

The vault's own count flow (`VaultDao.observeLockedCount`) is the invalidation signal. Every
`AllViewModel` collects it; a committed move changes the count, so the library timeline drops the
row and the locked timeline gains it **in place**, keeping the scroll anchor and selection. No
full reload, and the surface behind another route is already correct when it returns. Date buckets,
folders, collections and search are trigger- or query-derived, so they follow the same commit. A
failed move changes nothing and therefore refreshes nothing.

Failure is one calm line: *"Couldn't move this photo."*, or *"Not enough space to move this
photo."* when the writer reports `NoSpace`. No spinner, no error panel, and the photo stays exactly
where it was.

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
- Exported schema is committed under `core/database/schemas` (v9; the integrated tree is v10 after
  the cutout's 9 → 10 step).

## 8. Tests

- `CatalogMigrationTest` (existing): v1 → current opens, so v8 → v9 → v10 is exercised with an
  existing library, and the test now asserts both new tables exist; `CatalogVectorMigrationTest`
  pins the downgrade refusal at the new version.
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

## 10. The door's prompt contract (`core:vault`)

`VaultPrompt` is the one place that builds a `BiometricPrompt`. It exists because the door crashed
with:

```
java.lang.IllegalArgumentException: Negative text must not be set if device credential
authentication is allowed.
```

The rule is now structural, not a comment: when `DEVICE_CREDENTIAL` is in the allowed
authenticators, the system draws its own "Use PIN / pattern / password" action, so a negative button
must not be set. `vaultPromptConfig` is a pure table and `VaultAuthStateTest` fails if any
credential-allowed configuration carries a negative button.

| Device state | Allowed authenticators | Negative button | Door button |
|---|---|---|---|
| Biometric + secure lock | `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` | never | "Unlock" |
| Secure lock only (no enrolled biometric, or the owner chose screen lock) | `DEVICE_CREDENTIAL` | never | "Unlock with your screen lock" |
| No secure lock | no prompt | n/a | "Open security settings" |
| API 29 | `setDeviceCredentialAllowed(true)` (the only official credential path) | never | as above |

Every documented `BiometricPrompt` error is named; no raw code reaches the screen and no path
throws into a click:

| Code | Result | Copy |
|---|---|---|
| `ERROR_NEGATIVE_BUTTON`, `ERROR_CANCELED`, `ERROR_USER_CANCELED` | `Cancelled` | no error; the prompt is the answer |
| `ERROR_LOCKOUT` | `LockedOut` | "Too many attempts. Unlock with your screen lock." |
| `ERROR_LOCKOUT_PERMANENT` | `PermanentlyLockedOut` | "Biometrics are locked. Use your screen lock, or reset them in Settings." |
| `ERROR_NO_BIOMETRICS` | `Unavailable("no biometrics")` | "Couldn't check just now. Try again." + credential fallback |
| `ERROR_HW_NOT_PRESENT` | `Unavailable("hardware absent")` | same |
| `ERROR_HW_UNAVAILABLE` | `Unavailable("hardware busy")` | same |
| `ERROR_SECURITY_UPDATE_REQUIRED` | `Unavailable("security update required")` | same |
| `ERROR_UNABLE_TO_PROCESS`, `ERROR_TIMEOUT` | `Unavailable(...)` | same |
| unknown | `Failed(null)` | same; the platform text is never shown |

`availability()`, `canAuthenticate`, the builder and `authenticate` are each wrapped: a malformed
configuration or a second prompt becomes a door state, never a crash. On API 29 the code does not
call `canAuthenticate(DEVICE_CREDENTIAL)` (that combination throws below API 30); the keyguard
answers instead.

**Host check:** `MainActivity` is already a `FragmentActivity`
(`app/src/main/kotlin/app/luma/app/MainActivity.kt:31`), so `BiometricPrompt` has its required
host. The context lookup still walks `ContextWrapper` and returns null rather than casting, and a
null host shows "Open security settings" instead of faking a prompt.

## 11. First-use setup (`feature:onboarding` + `:app`)

Today a Move to Locked is the first time the owner learns the folder exists. The setup inverts
that: the first use of the action opens a short sheet, and the move is held until the check is
proved. `:app` owns the gate (`LumaNavDisplay`), so All, Folders and the viewer share one path; a
feature only reports the intent (`beforeMoveToLocked` / `beforeVaultMove`).

Order and exact copy (one decision per screen):

1. **What it does** — title "Locked"; three statements:
   - "Hidden from your library, search and other apps' pickers."
   - "Locks when you leave the app."
   - "Not encrypted at rest — a private copy inside Gallery, not a scrambled file."
   Primary "Continue", secondary "Not now".
2. **Where it lives** — title "Where it lives"; body "Not a tab. The grid button in the top bar
   opens View options, and Locked is the first row."; the miniature; caption "Find it later: View
   options → Locked". Primary "Continue", secondary "Not now".
3. **How it opens** — title "How should Locked open?"; radio cards "Fingerprint or face" (supporting
   "Your screen lock stays as the fallback.", or "Only a weak biometric is enrolled here. Your
   screen lock will carry the check." when only Class 2 is enrolled) and "Screen lock only"
   ("PIN, pattern or password every time."); note "Gallery never sees your fingerprint or face.
   Android only answers yes or no." Primary "Continue", secondary "Not now". With no enrolled
   biometric the biometric card is absent and the honest line is "No fingerprint or face is enrolled
   on this device."
4. **Prove it once** — title "Check it once"; body "Locked will ask the same way every time you
   open it." The system prompt runs on entry. A cancel says "No check yet. Nothing has moved." (no
   red styling) and offers "Try again"; a lockout says "Too many attempts. Use your screen lock."
   and offers "Use my screen lock" (a credential-only proof; the chosen preference is kept).
   Unavailable hardware says "Couldn't check just now. Try again.".
5. **Complete the move** — only a successful proof writes the setup and then runs the pending move.
   The grid shows the photo gone with "Moved to Locked" and Undo. Cancelling anywhere drops the
   pending move: the photo never left the grid, and the selection is preserved because All clears
   it only when the move actually starts.

Later opens use the chosen method directly: the door reads `VaultSetupStore.method` and never shows
the explainer again. The setup state is stored under `internal.vault_setup_complete` and
`internal.vault_unlock_method` (not a user-facing setting, not reset by Settings › Reset).

### The miniature

`LockedEntryIllustration` is drawn in Compose from
`docs/design/locked-entry-illustration.svg` (the SVG is a review reference and is not shipped). It
uses only tokens (`canvas`, `surface`, `content`, `accent`, `divider`) so both themes work by
construction; labels are real `Text` nodes; the ring, connector, lock and hairlines are `Canvas`.
The scene is 640 x 380 at 1x, shrinks with width and stops growing at 0.62x. At font scale 2.0 the
sheet grows downward with its labels (the ring and connector re-anchor to measured positions) rather
than clipping; the instruction also exists as real caption text outside the drawing, and the whole
drawing is one TalkBack node: "View options, then Locked".

Motion is one pass: ring 280 ms, connector 320 ms starting 80 ms later, Locked row tint/hairlines
200 ms after the connector lands. Reduced motion shows the final state; a tap or scroll on the sheet
finishes it immediately. A tap never replays it.

## 12. Recovery without the UI

A locked folder whose door is broken must never be a one-way trip. The debug-only receiver
(`app/src/debug`, never in release) accepts:

```
adb shell am broadcast -n app.luma.gallery.debug/app.luma.app.DebugVaultReceiver \
  -a app.luma.debug.VAULT_RESTORE
adb shell am broadcast -n app.luma.gallery.debug/app.luma.app.DebugVaultReceiver \
  -a app.luma.debug.VAULT_RESET_SETUP
```

The explicit component (`-n`) is deliberate: an implicit manifest broadcast is restricted on
Android 8+ and would look like a broken recovery path.

`VAULT_RESTORE` calls `VaultRepository.restoreAll()`: every READY entry goes back into MediaStore,
the catalog row's `hidden & 4` is cleared and the `vault_entries` row is removed; MOVING entries are
discarded (their source was never touched). It logs one line per entry and a summary
(`restored / reused / discarded / failed`) under the `LumaVault` tag, including failures and which
duplicate case happened — it never claims success it did not have.

**Duplicate rule.** The vault snapshot remembers the source row (`source_uri` / `source_item_key`).
On restore, `VaultRestorer` tries that exact row, then a row with the same name, folder and size (a
scan can re-add a file under a new id). If the row exists and is writable it is **reused** (bytes
overwritten, snapshot name/folder/date restored, pending/trash cleared); the catalog's re-scanned
duplicate row is deleted in the same transaction, so exactly one row remains. If the row exists but
cannot be written it is **deleted before one copy is inserted**. If deleting is also refused the
restorer inserts nothing (that would clone the photo) and leaves the entry in Locked with an honest
failure. If no source row exists, exactly one copy is inserted and the log says so.

**Date rule (measured).** On API 36 the provider **dropped `DATE_TAKEN` on insert and ignored the
follow-up update**; `DATE_ADDED` was overwritten with the restore time as well. The restorer still
writes `DATE_TAKEN`/`DATE_ADDED` and re-reads the row, and reports `date kept on insert`,
`date accepted on update`, or `provider re-dated; snapshot pinned`. MediaProvider is therefore not
the authority: `restoreInternal` re-applies `date_taken`, `sort_taken`, `date_source =
VaultRestore` and `day_taken` from the vault snapshot, and `SourceSyncer` keeps those dates for a
row whose source is `VaultRestore` instead of re-deriving them on a later scan.

## 13. Tests and evidence

- `core:vault` `VaultAuthStateTest` (10 cases): every error code, the credential/negative-button
  invariant across all method × availability pairs, the API-29 rule, availability mapping, token
  round-trip.
- `core:vault` `VaultSetupStoreTest`: the setup is incomplete until a proved choice is recorded;
  reset brings the explainer back.
- `core:data` `VaultTest` (13 cases) adds `restoreAllPutsEveryCommittedPhotoBackAndLeavesNoRow`,
  `restoreAllDiscardsAHalfMovedRowWithoutTouchingItsSource`, and the two measured checks:
  `restorePinsTheSnapshotDayAndTheSyncCannotRedateIt` (the catalog `sort_taken`/`day_taken`/
  `date_source` survive a provider re-scan), `restoreReusesAnExistingSourceAndMergesTheDuplicateCatalogRow`,
  and `restoreInsertsOneCopyWhenTheSourceWasDeleted`.
- `core:data` `VaultRestorerTest` (5 cases): insert → re-read → explicit update (the provider drops
  `DATE_TAKEN` on insert), a provider that refuses both honestly reports `SnapshotOnly`, an existing
  source is reused with one row, an unwritable source is deleted before one copy is inserted, and an
  unwritable/undeletable source leaves the photo in Locked instead of duplicating it.
- `feature:onboarding` `LockedEntryIllustrationTest` renders the miniature in light/dark and at
  font scale 1.0/2.0 (`src/test/snapshots/locked-entry-*`).
- `AllScreenTest.lockedSurfaceIsTheSameScreenAndTheDoorReplacesTheGridUntilUnlocked` now asserts the
  honest no-lock door (Robolectric has no secure lock) instead of a fabricated "Locked" title.

Device evidence for this pass:

- **Physical Pixel 9: none recorded.** The phone detached before the install/verify run, and the
  owner's photo is still safe in the vault on it. See §12 for the one-command recovery.
- **Emulator (Pixel-class AVD, API 36, PIN `1234`, the measured 9 Oct fixtures):**
  - View options → Locked opens the door. No `IllegalArgumentException` (the old crash path).
  - On a PIN-only device the door says "Unlock with your screen lock"; the system prompt appears,
    accepts the PIN and opens the Locked grid.
  - The first-use setup ran Explain → Where it lives (miniature) → How it opens (biometrics absent,
    the honest line shown) → Check it once (auto prompt) → move. The grid emptied and the snackbar
    said "Moved to Locked" with Undo.
  - Home → return while inside Locked showed the door again.
  - **Date fix, normal path:** moved `2026-11-16-sample-one.png` (catalog day 9 Oct) into Locked and
    ran `VAULT_RESTORE`. After insert, the log measured `taken=null … (snapshot taken=1791562060000)`;
    after the explicit date update it was still `taken=null`, so `provider re-dated; snapshot
    pinned`. `vault_entries` was empty, the catalog row had `sort_taken = 1791562060000`,
    `date_source = 5` (`VaultRestore`) and `day_taken = 20735`, and All showed the photo under
    **Oct 9, 2026** — not today.
  - **Duplicate fix, source still exists:** re-added `2026-11-16-sample-two.png` to `Pictures/` after
    it was locked, so the source row (id 87) existed again. `VAULT_RESTORE` logged
    `merged 1 duplicate catalog row(s) for source 87` and
    `restored 23556 … (reused source, provider re-dated; snapshot pinned; reused source content://…/87)`,
    `VAULT_RESTORE done: restored=1 reused=1 discarded=0 failed=0`. MediaStore held exactly **one**
    row for the name (no `(1)`), the duplicate catalog row was gone, and All showed it under
    **Oct 9, 2026**.
  - The first attempt on that foreign row, before media write access was granted, logged
    `source … exists but cannot be replaced; left in Locked` and `failed=1` — no duplicate was
    created.
- **Not verified:** the owner's actual photo restore, move-out from Locked, force-stop re-lock
  (Home/return was verified) and the physical-phone paths above.

## 14. UNVERIFIED without a device

- `BiometricPrompt` against a real sensor, credential fallback, lockout codes, and the
  `FragmentActivity` host change.
- `FLAG_SECURE` recents behaviour and the `ON_STOP` lock race.
- MediaStore delete consent (`createDeleteRequest`) for foreign items on the physical phone; the
  emulator exercised it for an own item.
- Restore via `createPending` → `copyBytes` → `publish` on the physical phone's provider (the
  emulator measured DATE_TAKEN refused on insert and update; the catalog pin is the authority), and
  the exact owner photo (still on the phone's vault).
- Move-out from Locked and force-stop re-lock on a device (Home/return re-lock was verified on the
  emulator).
- Background index exclusion on a real 23k library.
- The share cache grant lifetime and chooser cleanup.
- Frame timing, one-handed reach, TalkBack reading order, font scale 2.0 on a device (the JVM
  render covers the illustration, not the whole sheet).

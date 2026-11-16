# Open work - branches and unmerged features

A living index of work that exists but is **not on `main`**. One row per branch, with what it does,
what is verified, and what is not. When a branch merges, delete its row and let the commit carry the
detail - this file is a queue, not a history.

Last updated: 2026-11-16, after the seven-branch integration into `wave/2026-11-16`.

---

## The branch to install

| Branch | Contains |
|---|---|
| **`wave/2026-11-16`** | The integrated wave: Locked Folder, text copy, the day pivot, the cutout affordance (glow **off**) and the seven overnight fixes merged below. DB **v10**, wire **v10**. Gradle gate green: 1,500 tests, 0 failures, 2 `@Ignore`d. |

Merged into the wave, in order: `fix/vault-door` (`c3f887c`), `feature/cutout-delight` (`bb5509e`),
`fix/locked-entry` (`492cfaf`), `fix/progress-truth` (`f4db285`), `fix/ground-truth` (`7c1a79f`),
`fix/drain-successor` (`9f6d42b`), `fix/reseed-skip` (`feecd8b`). `main` (`6a1ed80`) still holds the
drain-completion fix only; the wave is what to install and judge.

**The install is one-way.** The phone was on DB v8; the wave runs `8 → 10`. After installing, an older
build cannot open the database.

---

## Features in the wave

| Feature | Source branch | Verified | Not verified |
|---|---|---|---|
| **Locked Folder** - private surface, own door, full grid parity | `feature/locked-folder` `16dad1d` | DB v9 `vault_entries`, move in/out, crash recovery, secure thumbnails, `VaultTest`, `VaultAuthStateTest`, `ThumbnailPipelineTest`, migration chain | Biometric unlock, real SAF move, FLAG_SECURE recents, ON_STOP race, TalkBack |
| **Text copy** - long-press a word, widen to line/paragraph | `feature/text-copy` `c9875f7` | CTC word boxes, threshold 0.40, clipboard provenance, gesture map, unit tests | Real-photo word accuracy, haptics, TalkBack order, Devanagari-only photos |
| **Day pivot** - the date header as a batch unit in selection | `feature/batch-day` `8772347` | Scope model, 160 ms draw-only sweep, copy strings, `DayPivotTest` + `AllScreenTest` | Sweep feel, haptics, rail legibility, font scale 2.0 / RTL, a day of thousands |
| **Cutout affordance** - glow hint for long-press cutout | `feature/cutout-affordance` `c4f6417` | ormbg swap, alpha gate, audit, hint state machine, caches, `cutout_hint` v10 | Everything device-side; glow is **default off** behind `Labs > Cutout hint glow` |
| **Locked door** - total door, photo recovery, first-use setup | `fix/vault-door` `c3f887c` | Prompt configuration table (a credential prompt never carries a negative button), every platform error mapped, `NoScreenLock` named, `restoreAll`, setup gate and illustration, `core:vault` prompt/state tests, `VaultTest` restore cases | The owner's photo restore, a biometric (not credential) prompt on hardware, delete consent for foreign items |
| **Cutout delight** - reveal, gate pre-check, calm refusals, Copy photo/sticker | `feature/cutout-delight` `bb5509e` | Controller/gate/hint unit tests, anchor and overlay tests, Copy photo clip test | Real mask quality, reveal feel, a warm/low-battery refusal on a physical phone |
| **Sheet scroll and entry order** | `fix/locked-entry` `492cfaf` | `LumaBottomSheetScrollTest`, `ViewOptionsSheetTest` (font scale 2.0, 320dp, debug tools, group order, zero count) | Real-device feel |
| **One progress number** | `fix/progress-truth` `f4db285` | `IndexProgressTest`, `IndexNoticeTest`, `IndexingConsentStatusTest`; notification copy is `N of M searchable` | A notification captured on a device with the drain actually running |
| **Storage and counts truth** | `fix/ground-truth` `7c1a79f` | One `DeviceStorage` fact, committed coverage in the Sources row, density is one owner (3/4/5/7), trash retention from `library.trash_days`, nullable "Checking..." states, `FlashStateTest`, `GridDensityTest` | A real phone's trash expiry and storage number |
| **Drain successor** | `fix/drain-successor` `9f6d42b` | The successor commit is awaited and read back; 15-minute watchdog; `IndexSuccessorTest`, `IndexSuccessorInWorkerTest`, `IndexWatchdogTest` | A watched 30-minute background drain |
| **Ledger reseed** | `fix/reseed-skip` `feecd8b` | `versionOf` at both stale-key call sites, `adoptResults`, result-aware `reseedRoots`, `LedgerReseedTest` 9/0, `RoomLedgerStaleKeyTest` 2/0 | The same evidence on a physical device after a real relaunch |

### Three deliberate gaps to decide on

1. **Locked Folder is not encrypted at rest.** App-sandboxed and excluded from backup, not encrypted.
   The spec's encrypted space is open.
2. **Videos are not admitted** to Locked.
3. **Search inside Locked is filename-only** - no OCR, no vectors, by design.

---

## This pass's device evidence (emulator, API 36)

The owner's Pixel 9 was **not attached** for this run. The device available was the API 36 AVD
(`sdk_gphone64_x86_64`, 1080×2400, 420 dpi). Everything below was measured there; nothing below is a
substitute for the owner's photo or for a Tensor G4 run.

- Install: `adb install -r` (no uninstall, no `pm clear`). `lastUpdateTime=2026-11-16 14:03:23`,
  on-device APK SHA-256 `f32e9b470cb497594cb5470a5d31fa36439d4ce73291a4cf4767fdfee220b7af`
  (matches the host APK).
- Cold launch: no FATAL; catalog `user_version = 10`, 60 tables, `vault_entries` present, no migration
  error on a fresh database.
- Migration: a copy of the real v8 catalog (23,534 media rows, 58 tables, no vault) replaced the app's
  catalog; the next cold launch migrated it to **v10** (`vault_entries` and `cutout_hint` created),
  with no Room error and no FATAL. The catalog then reconciled to the 4 photos actually present on
  the emulator. This proves the `8 → 10` schema path, not a 23k-photo migration's duration.
- Door: View options → **Locked opens**. With no screen lock it shows "Locked needs a screen lock" and
  "Open security settings"; with a PIN it shows "Unlock with your screen lock", the credential prompt
  opens (no `IllegalArgumentException`), and the PIN lands on the empty Locked surface. No FATAL.
- First use: Move to Locked on a photo opens the setup explainer ("Hidden from your library, search
  and other apps' pickers", "Not encrypted at rest"), then "Where it lives", then "How should Locked
  open?" with **only** "Screen lock only" and "No fingerprint or face is enrolled on this device."
  Cancelling keeps the photo in All.
- Density: View options reads Locked → Recently deleted → hairline → 3/4/5/7 → Sort → explainer →
  More → debug.
- Restore: `VAULT_RESTORE done: restored=1 discarded=0 failed=0`; `vault_entries` empty; the catalog
  row's `hidden` is 0; the photo is back in All. **But** with a source the app did not own: MediaStore
  keeps the original row **and** the restored copy, named `... (1).png`, and the restored row's
  `datetaken` is `NULL`, so the catalog re-dates it to the restore time (the All header showed
  "16 Nov 2026" instead of the source's "9 Oct 2026"). The `DATE_TAKEN` fix did **not** preserve the
  day on this emulator. A foreign item also needs the platform delete consent to avoid the duplicate;
  that path was not exercised.
- Cutout: long-press on a photo showed no spinner, no error, one calm line - "The phone is warm. Let
  it cool for a minute - the subject will still be here." (The AVD reports skin ≈30 °C, so "warm" is
  the emulator's own threshold, not a hot phone.) The model packs are not installed, so a real reveal
  was not possible.
- Search: "sample" answered from filenames (3 photos). The Coverage sheet reads Visual "0 of 3 photos
  searchable", Text "0 of 3 photos checked for text", People "0 of 3 photos checked for faces".
  Semantic results (and their footer) need the embedding pack and consent, which this install does
  not have.
- Notification: none. Photo understanding is off, so no drain ran; the fresh install also has
  `POST_NOTIFICATIONS` at `importance=NONE`. The string table is `N of M searchable` (unit-tested),
  but no device capture exists.
- Idle: charging, level 100 %, 25 °C battery / 30.1 °C skin, `Thermal Status: 0`.

---

## Open, in order

1. **The owner's photo.** It is still in the vault on the detached Pixel 9 (media id `23574`,
   `IMG-20261116-WA0001.jpg`, 16 Nov 2026 02:12:56 IST). Run the restore there when the phone is
   attached and prove: the summary line, empty `vault_entries`, one MediaStore row, `hidden = 0`, the
   photo under 16 Nov 2026.
2. **Restore day preservation.** Measured failing above: `DATE_TAKEN` is `NULL` after restore and the
   catalog takes the restore time. Until fixed, a restore moves a photo to today. The owner's photo
   happens to be from today, so its All header will look right for the wrong reason.
3. **Foreign-item source delete.** A move from a folder Gallery does not own left the original in
   MediaStore and produced a `... (1)` duplicate on restore. The consent path needs a device test and,
   if it is not shown by the viewer/setup continuation, a fix.
4. The 30-minute background drain on a physical phone, and the full 23k index.
5. Locked encryption, videos and Locked search are still the three deliberate gaps above.

---

## Needs a contract change

### Runtime connectivity on the shared indexing status

**Problem.** `IndexingStatus` / `RuntimeSnapshot` (`core:model`, `core:data`) carry a phase and a
`WaitReason` but no "the `:ml` process has not answered" state. When the link is down,
`MlIndexingStatusSource.build()` falls through to `Waiting` and invents `WaitReason.Charger`, so
Folders → Sources says "Waiting for a charger" and People's stage line can say "0 of N photos
scanned" while the catalog already holds vectors and faces. Settings AI copy and the indexing
notification read the same status, so this is one contract change, not three UI fixes.

**Field.**
- `RuntimeSnapshot.connected: Boolean` - the producer fact; `UnavailableMlGateway` emits `false`.
- `IndexingStatus.runtimeConnected: Boolean?` - `null` means "no current answer from `:ml`"
  (startup, restart, process death); `true`/`false` otherwise. Null is never treated as
  `IndexingPhase.Idle` and never as a wait reason.

**Semantics.**
- `runtimeConnected == false` outranks phase and wait: no charger, battery, thermal or "paused"
  claim, and no determinate progress.
- `runtimeConnected == null` renders as absence, not as zero: no "0 of N", no ETA.
- Coverage counts stay committed-catalog facts (`SearchRepository.observeCoverage()`); they do not
  depend on connectivity and must keep rendering when it is `false`.

**Producer.** `MlIndexingStatusSource` (`core/data/indexing/MlIndexing.kt`) maps `MlGateway`
connectivity into both fields and stops inventing `WaitReason.Charger` when disconnected.

**Readers.** `feature/folders` Sources headline; `feature/people` stage line (`peopleStage`);
Settings AI readiness copy (`fix/progress-truth`); `IndexNotice` mapping and
`IndexingForegroundService`; the onboarding ring (`IndexingProgressSource`).

**Tests.** Disconnected `MlIndexingStatusSource` → `runtimeConnected = false` and no invented wait
reason; Sources and People render absence (no number, no charger claim); committed coverage counts
are unchanged.

---

## Next actions, in order

1. Attach the Pixel 9 and run the owner's restore; fix the two restore defects it exposes.
2. Watch a 30-minute background drain on that phone; confirm the successor row exists after the
   close and that the ledger does not re-seed complete photos on the next launch.
3. Decide the Locked Folder encryption question before calling it private.
4. Land the runtime-connectivity contract above.

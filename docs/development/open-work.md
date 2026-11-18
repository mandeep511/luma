# Open work — branches, pending device runs, and what is not done

Current 19 November implementation/evidence is in [HANDOFF.md](../../HANDOFF.md) and the
[verification ledger](verification-ledger.md#19-november-2026-people-runtime-and-cutout-integration).
The historical lane roster and schema-10 snapshots below do not describe the current
schema-11 installed candidate. Deep People queues now target 7-minute slices against a
3-minute semantic floor; the older 45-second/15-minute policy remains for shallow queues.
Full graph refinement and labelled identity evaluation remain open.


A living index. One row per branch, one section per pending device operation. When something lands,
delete its row and let the commit carry the detail — this file is a queue, not a history.

Last updated: 2026-11-18, evening.

---

## The branch to try

| Branch | Contains |
|---|---|
| **`main`** | The `a397450` wave baseline and the People and derived catalog lifecycle fixes. The wave includes: Locked Folder + first-run setup + illustration, text copy (CTC word boxes), the day pivot, cutout affordance (glow **off**) and the delight pass, scrolling sheets with Locked promoted, vector-based progress on every indexing surface, one storage fact, density 3/4/5/7, trash retention, "Checking…" states, drain successor + watchdog, per-launch reseed fix, vector certification (`CERTIFY_VECTORS`), the vault door crash fix + honest errors, post-move refresh on both surfaces, grid+viewer action parity (one `PhotoActions` provider), the catalog writer fix (`criticalWrite`, throw-on-timeout), the extracted unlock-ripple design reference, the drain-stall fix (a refused climb parks, never spins — device-proven at 36–55 images/min), the pack lifecycle self-heal with honest Models rows, the measured-heat cutout gate, and the device-integrity rule. DB **v10**, wire **v10**. |

`main` is the integration branch. The consolidated wave at `a397450` is retained as
provenance. Build and install from `main` for the combined fixes. The current integration
uses catalog schema 10, matching the daily Pixel 9 catalog. The combined APK was
installed in place at 21:20 on 18 November 2026 and launched successfully. The
on-open People repair marker was present in the retained catalog. APK SHA-256
`ab9b00e2d98911e6ae25be2bd7a3cfcb42c0edee6776911a28b9b6dfa48d89ff`.

**Always pass `-s 51031VDAQ0008S`.** An emulator is usually also attached; a bare adb command will
silently target whichever is first. The cable is suspect — the phone has dropped off USB 6+ times.

---

## Landed on the wave — all three merged

All three lanes are merged into `wave/2026-11-16`: the drain stall (`acf48d5` — a refused climb parks
with a reason, never spins; **device-proven at 36–55 images/min**), the pack lifecycle (`98022af`,
merge of `f0b7585`), and the cutout gate + its one seam (`861a226`). All three are installed in regular Gallery. The pending checks below are for device behavior.

| Lane | Where | The problem (measured) | The fix in progress |
|---|---|---|---|
| **Drain window stall** | on `wave/2026-11-16` directly (device agent) | Windows open every ~9 min but nearly nothing completes: `embedder.face Mapped->Prepared` retries every ~1.5 s from eight threads and never commits; `embed.image` claims 1 item and never invokes; vectors flat at **2,823** for two days — every "done" was a re-embed of an already-vectorized photo. Diagnosis, measured on device: **not the pack** (the face pack is intact on disk) — a residency eviction war: the semantic engine (525–612 MB) and the face embedder (360 MB) cannot coexist in the 614 MB budget and both climb on one lane; retries were unbounded and unlogged, and a parked climber held its pin, freezing eviction everywhere. | A load that cannot be admitted parks once and logs why — never spins. A damaged pack fails loudly and refetches. The embedding drain is the reason the window exists; a lower-priority model never starves it. Then prove a window doing ≥10 images/min and run the certification below. Device proof captured: 36–55 images/min sustained, parks with reasons, `remaining` moving down across windows, the durable vector index growing across a restart. People recognition and catalog repairs were integrated separately on `main`. |
| **Pack lifecycle** | `fix/pack-lifecycle` (worktree `packs`) | `ormbg.tflite` (176,240,148 B) **never downloaded** — the phone was at 100 % storage the day the cutout build installed. No ormbg file, no `.ok` marker, no retry for two days; the gesture honestly said "cutout canceled". **Cutouts cannot work on device until this pack lands.** | Self-heal: re-arm on freed space/network with bounded backoff (one unique work per pack preserved), pre-flight space check, a quiet charging health pass, honest Models-page rows (`Needs ~180 MB free · 3.0 GB available`), and consuming surfaces that point to the download instead of a bare "canceled". The combined install has `ormbg.tflite` and its `.ok` marker on the Pixel. The cutout gesture still needs a device walk. |
| **Cutout gate honesty** | `feature/cutout-delight` `c604167` | The gate refused with "The phone is warm" on a phone at `Thermal Status: 0` — it was refusing on the bulk lane's 10-second **forecast** (0.81–0.89 against the 0.85 threshold) while queries at the same forecast preempt and run. Same class C0, opposite treatment; and the copy attributed a refusal to heat that wasn't measured. | Measured-heat-only refusal: `THERMAL_STATUS_SEVERE` or battery below the floor; the forecast is out of the decision entirely; unknown readings proceed. Copy names the real cause — *too warm* only for measured heat, *battery* for the floor, *busy* for contention. 50 + 44 cutout tests green; the exact observed case (status 0, forecast 0.87 → attempted) is asserted. |

---

## People regrouping priority

The owner still sees incorrect legacy groups after the lifecycle update. A read-only
Pixel audit found 1,365 person/photo combinations with separate automatically assigned
face boxes and a largest group spanning 3,293 photos. See the
[People audit and rebuild requirements](../features/people.md#18-november-device-audit-and-required-regrouping).
The clean stored-vector rebuild is implemented and device-qualified on the Pixel 9
(18 November 2026): one broadcast regrouped the owner-deleted, re-grown evidence (550
faces, 16→21 visible groups, 6→0 person/photo combos with multiple suggested faces,
largest 147→126, 17 confirmed faces and 30 constraints retained, marker `complete`,
second run `changed=false`). Identity convergence itself is unlabelled and unproven —
the confirmed anchor of the largest identity absorbed only 4 of its photos while 126 sit
in a separate unnamed group — so provenance, threshold calibration against a labelled
set, and the full-library split/merge refinement remain the open work.

## Pending device runs

### 1. Certify the vectors the resets orphaned

`done` climbs while vectors stay at 2,823 — the drain re-embeds photos that already have vectors.
~2,700 rows were previously estimated. The combined APK deferred certification while
image work was active (`inflight` and `busy`), so there is no fresh certified total.
Retry when the image ledger is idle. Keep normal indexing available.

```powershell
adb -s 51031VDAQ0008S shell am broadcast -a app.luma.debug.CERTIFY_VECTORS -p app.luma.gallery.debug
```

Prove it: one `certify done scanned=… certified=… vectorsBefore=2823 vectorsAfter=2823`, no
`certify mismatch`, `queued − certified == queued_after`, `failed` unchanged at 286, catalog
`media_vectors` unchanged. A second run must certify **0**. Run it **after** the drain-stall fix —
throughput numbers stay polluted until then.

### 2. Owner UI walks (the owner performs every step; agents read logs/DB/screenshots after)

1. Vault: move a photo into Locked from the grid; both surfaces refresh; move it back out; it
   returns under its own day.
2. Viewer action parity: More → Trash, Move to Locked, Move out, Delete from Locked — from both
   the grid and the viewer.
3. Long-press cutout (with the ormbg pack present): the bottom-up reveal, no warm line at
   thermal status 0.
4. The cutout gate sequence: forced `SEVERE` → the warm line; battery below the AI floor → the
   battery line; runtime contention → the busy line; each retires after 4.5 s, no spinner, no red.

### 3. The cutout breeze adaptation

The reference is extracted from the phone's own `SystemUIGoogle.apk` — AGSL shader sources parsed
out of `classes2.dex`: **3 shader layers over 800 ms**, sparkle peaks at 100 ms, fill at 120 ms,
ring at 160 ms, and **no exit** — growth and exit are the same tween (opacity peaks 20 % in, then
decays linearly while the radius keeps growing). Four frames + spec table:
`docs/design/cutout-breeze-reference.svg` + `.md`. **Waiting on the owner's taste pass over the
four frames** before implementing the adaptation (dwell pulse ≈100 ms feedback, a transient veil
while the matte computes, one ~360 ms orchestrated entrance, retract on failure).

### 4. The delete-reseed healing (`74897ff`) — device proof pending USB reattachment

Host-verified (374 data / 242 ml / 142 scheduler / 52 people / 127 app tests green), merged to
main, **not yet proven on device**. The moment the phone is back: install
`dist\app-debug-main-74897ff.apk`, launch, and expect
`LumaIndex: face evidence forgotten requeued=5174… embedRowsDeleted=3521 reason=catalog-purge` —
the already-purged phone healing itself — then re-pull `luma-ml.db` (`detect.face` Done → 0,
Queued +5,121; `face.embed` rows gone) and watch a window re-detect. Delivery of faces back into
the catalog additionally needs the results bridge (All grid visible or `FINISH_NOW`), a recorded
adjacent seam: **background WorkManager alone delivers nothing** (`docs/features/people.md`).

### 5. Owner decision — the face lane vs the drain — **DECIDED 19 November: time-share**

Measured: **`face.embed` has committed nothing for ~22 h** — the drain-priority policy (`acf48d5`)
parks ArcFace's climb behind the pinned semantic engine, so with a thermally-gated 20k-row drain,
faces embed only after the drain completes. Not a bug; a policy consequence. **The owner chose
time-share (19 November 2026): faces get scheduled lane time while the drain runs** — People groups
form while indexing continues, at some cost to drain speed. Implementation constraints: the semantic
drain must still own its windows (the eviction war must never return), the thermal gates are
untouched, and the time-share must be bounded and measured — both lanes' rates reported honestly.

**Implemented 19 November on `fix/face-timeshare` (branch tip, not merged).** Shape chosen: a
demand-driven starvation floor — the protected drain yields one bounded 45 s slice after holding a
waiting lower-priority climb for 15 min; the clock restarts on every lease, so no ping-pong and the
drain keeps the large majority of every window (simulated: 93% of window lane time, face cadence one
slice per interval, 352 face commits in ~56 min against a 20k-row drain). Thermal gates, park
machinery and the drain-priority invariant untouched; two latent defects the simulations exposed
were fixed alongside (the transient retry's residency-wait never suspended; the bulk fake ran one
quantum per batch instead of per item). The full contract, constants and log lines:
[docs/features/ml.md §4 "The face-lane share"](../features/ml.md). Host gates green
(`:core:ml-scheduler:test` 151, `:core:ml:testDebugUnitTest` 242, `:core:data:testDebugUnitTest`
374, `:app:testDebugUnitTest` 127, `:app:assembleDebug`). **Device proof still pending USB
reattachment** — same session as the delete-reseed healing capture above: one drain window's
per-node commits, the face slice firing within the stated bound, literal `load parked …
reason=lane-shared` / `drain yields lane` lines, and the thermal streak cadence unchanged.

---

## Known defects not yet fixed

| # | Defect | Evidence | Impact |
|---|---|---|---|
| W1 | **The watchdog is blind** | `index watchdog decision=idle reason=app-visible pending=-1 scheduled=1` | It cannot read the pending count, so it will not rescue a lost successor. It fails safe, but it isn't the safety net it was built to be. |
| W2 | **The phone drops off USB mid-run** | Six-plus drops across passes, most recently today | Each drop costs a full build-install cycle. Suspect the cable before the next device pass. |
| W3 | Drain throughput is low while other nodes are backlogged | ~1 item/window today versus 32–50 images/min measured on 16 Nov | Polluted by the face-load spin and duplicate work; re-measure after the stall fix + certification. |
| W4 | `IndexWork.shouldShow` still tests only `kind != Off` | code | With no keeper alive it could post an idle/complete line. The keeper owns the ID while hidden, so it does not happen in practice. |
| W5 | People / Viewer "checked for faces" read the ledger | code + owner report 18 Nov: after "Delete face data" the coverage popup still said "3,612 of N photos checked for faces" over an empty `faces` table | **Popup fixed on `fix/message-truth`**: the Coverage sheet's People row now counts live face rows (`SearchDao.observeFacePhotoCount`) and the copy names the evidence ("Faces found in N of M photos"), never a scan history; Text copy follows the same rule; a zero-evidence scan says "No face data on this phone" instead of claiming "the rest have no faces". **Still open**: the Viewer People panel ("N of M photos scanned for people") and the People stage line read the shared `IndexingStatus` Faces ledger count; the purge also leaves the ledger's done rows, so a re-consent never re-detects. Terminal fix is the durable per-photo face-analysis marker (recorded task, People lane — see [message-truth-sweep](message-truth-sweep.md)). |
| W6 | `processing` is modelled but never published | code | The `N processing` copy exists and is tested; nothing supplies the number. Left `null` rather than faked. |
| W7 | Disconnected runtime still claims a wait reason | §Needs a contract change | "Waiting for a charger" can show while the ML link is down. Needs `RuntimeConnected` on the shared status. |
| W8 | `docs/design/memories/scope.md` has committed conflict markers | pre-existing | Cosmetic, but it is a doc that no longer parses as one. |
| W9 | **The certification guard is unreachable while the drain is healthy** | 60+ `CERTIFY_VECTORS` broadcasts on 18 November, across window gaps, a dense 15 s retry loop, and a cold start 15 s after force-stop — every one refused `certify refused reason=inflight running=8–24`. The cold-start refusal proves the guard reads **stale ledger lease rows** as inflight; there is no startup lease-release pass, and the drain's live claims keep the count nonzero besides. | The ~2,700 re-queued vectors stay queued; the drain spends real windows re-embedding photos it already has (done 406, all re-embeds; vectors flat at 2,823). Fix lane: `fix/certify-quiesce` — expired leases are not inflight; a quiet image writer must be reachable while indexing is active. |

---

## Needs a contract change

**Runtime connectivity on the shared indexing status.** `RuntimeSnapshot.connected: Boolean` plus
`IndexingStatus.runtimeConnected: Boolean?` (null = no answer); false/unknown outranks phase and wait;
counts stay committed-catalog facts. Producer `MlIndexingStatusSource`; readers: Sources headline,
People stage, Settings AI copy, notification, onboarding. Wants tests per reader. Not applied because
it spans four merged surfaces.

---

## Research branches (docs only)

| Branch | Contains |
|---|---|
| `explore/ui-ux` | `docs/research/competitive/gallery-patterns-2026-11-16.md` — decompiled Gallery 1.9.4 and Photos 8.0.0 strings, three patterns to steal, second-maximum refusals, three signature moments |
| `acceleration-audit` | Retrieval-agreement harness, embedding-space forensics, labelled-relevance harness, acceleration reports and patches |

On the wave: the research series at `docs/research/embedding-acceleration/`, the model surveys at
`docs/research/models/`, the cutout spec, the unlock-ripple reference, and the two skills —
`.agents/skills/taste` (v2.0) and `.agents/skills/model-discovery`.

---

## Deliberate gaps in shipped features

1. **Locked Folder is not encrypted at rest.** App-sandboxed and excluded from backup, not
   scrambled. The spec's encrypted space is open, and the setup flow says so in plain words.
2. **Videos are not admitted** to Locked.
3. **Search inside Locked is filename-only** — no OCR, no vectors, by design.
4. **The cutout glow is off.** It enables only after the 200-photo calibration clears precision
   0.90 / recall 0.50; the audit harness (`cutout-hint-audit/`) is what makes that study possible.
5. **The vault photo stays in the vault.** The owner accepted that `IMG-20261116-WA0001.jpg` (media
   23574) remains Locked; its restore failed only because storage was at 100 %. `VAULT_RESTORE`
   exists (`docs/features/locked-folder.md` §12) if he ever changes his mind. Do not loop on it.

---

## Incident log (device)

- **2026-11-18 — heads-up notifications buried phone-wide.** `settings get global
  heads_up_notifications_enabled` returned `0` — a key not exposed anywhere in the Settings UI,
  reachable essentially only via `adb shell settings put` — which silently buried every heads-up
  notification (calls, NoBroker approvals, everything) in the shade for days. Restored to `1` and
  verified; DND was off, no OTA, no per-app demotion — the one key explains every symptom.
  Attribution: the key is adb-only-reachable and the automation window matches; no recorded command
  sets it. New rule, now in AGENTS.md, HANDOFF.md, workflow.md and the quality standard: agents may
  **read** device-global state, **never modify it**; a required device-level change is proposed to
  the owner first.

---

## Next actions, in order

1. Continue fixes on `main`, as the owner explicitly requested on 18 November. All
   committed wave changes through `a397450` are already ancestors of `main`. This names
   the default integration point, not a prohibition on branches: when the owner asks for
   a separate branch — exploration, a parallel lane, an isolated experiment — create and
   work on it as this repo always has, and merge when it lands.
2. The wave worktree still has uncommitted edits across 217 tracked files, including
   formatting and People changes overlapping main. Its owner should review the diff,
   preserve useful changes, and integrate verified groups into main. This audit has
   not imported that uncommitted snapshot.
3. Complete vector certification with a properly quiesced image writer. Repeated
   `inflight` refusals do not prove new-photo coverage is growing. Verify unique
   vectors, searchable coverage and queued work before and after.
4. Implement the clean People generation and refinement described above.
5. Complete the pending cutout and Locked Folder device walks, W1 durable-count
   watchdog fix, and W7 connectivity contract.

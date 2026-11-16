# Open work — branches and unmerged features

A living index of work that exists but is **not on `main`**. One row per branch, with what it does,
what is verified, and what is not. When a branch merges, delete its row and let the commit carry the
detail — this file is a queue, not a history.

Last updated: 2026-11-16, after the overnight wave.

---

## The one branch to try

| Branch | Tip | Contains |
|---|---|---|
| **`wave/2026-11-16`** | `c365e25` | The integrated wave: Locked Folder, text copy, the day pivot, and the cutout affordance (glow **off**). DB **v10**, wire **v10**. Builds green: 1,283 tests, 0 failures. |

`main` (`6a1ed80`) holds the drain-completion fix only. The wave is the branch to install and judge.

**The install is one-way.** The phone was on DB v8; the wave runs `8→10`. After installing, an older
build cannot open the database.

---

## Features in the wave

| Feature | Source branch | Verified | Not verified |
|---|---|---|---|
| **Locked Folder** — private surface, own door, full grid parity | `feature/locked-folder` `16dad1d` | DB v9 `vault_entries`, move in/out, crash recovery, secure thumbnails, `VaultTest`, `VaultAuthStateTest`, `ThumbnailPipelineTest`, migration chain | Biometric/credential unlock, real SAF move, FLAG_SECURE recents, ON_STOP race, TalkBack |
| **Text copy** — long-press a word, widen to line/paragraph | `feature/text-copy` `c9875f7` | CTC word boxes, threshold 0.40, clipboard provenance, gesture map, unit tests | Real-photo word accuracy, haptics, TalkBack order, Devanagari-only photos |
| **Day pivot** — the date header as a batch unit in selection | `feature/batch-day` `8772347` | Scope model, 160 ms draw-only sweep, copy strings, `DayPivotTest` + `AllScreenTest` | Sweep feel, haptics, rail legibility, font scale 2.0 / RTL, a day of thousands |
| **Cutout affordance** — glow hint for long-press cutout | `feature/cutout-affordance` `c4f6417` | ormbg swap, alpha gate, audit, hint state machine, caches, `cutout_hint` v10 | Everything device-side; glow is **default off** behind `Labs › Cutout hint glow` |

### Three deliberate gaps to decide on

1. **Locked Folder is not encrypted at rest.** App-sandboxed and excluded from backup, not encrypted.
   The spec's encrypted space is open.
2. **Videos are not admitted** to Locked.
3. **Search inside Locked is filename-only** — no OCR, no vectors, by design.

---

## Open fixes (not in the wave)

| Branch | Tip | State |
|---|---|---|
| `fix/drain-successor` | `6a1ed80` + work in progress | **In flight.** The drain still stops: the window close logs `next=successor delayMs=120000` but **no successor is enqueued** — `WorkSpec` shows one row, `state=2 (SUCCEEDED)`. Fixing the enqueue, adding a 15-minute watchdog, and adding `work-testing` tests. Device verification pending. |
| `fix/progress-truth` | `6a1ed80` + work in progress | **In flight.** The notification said `240 of 23562 first pass` while the UI said `2825 of 23560`. Replacing pass-relative counts with **cumulative vectors** (`embedded / total`, plus `processing`), one model for every surface, and copy grounded in settings and live state. |

### The two root causes behind those numbers

- **The successor is lost at close.** The decision is honest (`source=durable-ledger`, `decision=gate`),
  but the enqueue does not survive the worker returning. Until this is fixed the corpus still stops
  silently — the original complaint.
- **The ledger re-seeds already-embedded assets.** After an install, ~2.8k photos with vectors were
  queued again. The progress change stops the *display* from lying about it; the **wasted re-embedding
  is still open** and belongs with the seeding logic.

---

## Research branches (docs only, no code)

| Branch | Tip | Contains |
|---|---|---|
| `explore/ui-ux` | `e1cecae` | `docs/research/competitive/gallery-patterns-2026-11-16.md` — decompiled Gallery 1.9.4 and Photos 8.0.0 strings, three patterns to steal, second-maximum refusals, three signature moments, 8–12 ranked proposals |
| `acceleration-audit` | `959b33d` | Retrieval-agreement harness, embedding-space forensics, labelled-relevance harness, acceleration reports and patches |

Also on `main`: the research series at `docs/research/embedding-acceleration/` (state → config →
measurements → failures → design → reproduce), the model surveys at `docs/research/models/`
(segmentation, OCR), the cutout spec at `docs/research/cutout-affordance-2026-11-16.md`, and the two
skills — `.agents/skills/taste` (v2.0) and `.agents/skills/model-discovery`.

---

## Merged and retained as provenance

`gpu-index` `6c4a209` · `cpu-perf` `3b612d3` · `query-warm` `597892d` · `grid-parity` `f72174b` ·
`memories-integration` `5f5c63c` · `search-embeddings` `4dfb089` · `fix/drain-completion` `0a7916f`.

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
- `RuntimeSnapshot.connected: Boolean` — the producer fact; `UnavailableMlGateway` emits `false`.
- `IndexingStatus.runtimeConnected: Boolean?` — `null` means "no current answer from `:ml`"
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

1. Install `wave/2026-11-16` and judge the four features. Keep/cut each.
2. Land `fix/drain-successor` — the corpus must not stop unattended.
3. Land `fix/progress-truth` — one number, everywhere, grounded in state.
4. Fix the ledger re-seed so already-embedded photos are not queued again.
5. Decide the Locked Folder encryption question before calling it private.

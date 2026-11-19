# Continue Gallery

**Owner paused implementation on 19 November and requested a documented handoff.**
**Do not control the phone. Explain the desired device action and let the owner perform it.**

Read [Indexing controls and People throughput — current handoff](docs/development/indexing-controls-handoff-2026-11-19.md)
first. It is sufficient to resume without chat or ignored runtime artifacts.

## Current state

- Integration directory: `C:\Projects\android-stuff\gallery-app\app`, branch **main**.
  The desktop-provided embedding-open checkout is stale; do not edit there.
- The paused implementation batch is **committed as `31685d5`** and the control-truth follow-up
  as **`1ca5b3e`**: indexing control, memory reservations, fair People handover, moderate-heat
  pacing, GPU lifecycle/fences/recovery, OCR rejection, one-photo face publication, the repaired
  all-queue fixture, **resume-confirmation toasts** (a confirmed Resume says "Indexing resumed";
  a newer inverse Pause stays silent; failure toasts and rolls back), and **pause/resume shade
  truth** (`IndexNotice.visible` is the one may-post predicate — a user pause removes the
  notification, a new run clears any stale status line, completion posts no trophy).
  Gates: **1,078 tests, 0 failures** (scheduler 169, ml 247, data 383, people 56, folders 91,
  app 127) and `assembleDebug`.
- **Installed on the Pixel 9 (19 Nov 22:46:54): `73205536…`**
  (`dist\app-debug-main-1ca5b3e.apk`, built from `1ca5b3e`; on-device base.apk SHA-256 verified
  byte-identical, in-place `-r`, data retained). The previous build `b78e2e01` — the one that
  carried the owner's live Pause/Resume complaint — is history; this build is the one the walk
  below verifies.
- People progressed beyond one face: WAL snapshot28 face records/17 completed face photos;
  later UI46 learned faces. This proves liveness, not grouping accuracy or sustained speed.
  The owner's 19 Nov evening read: a mixed early group (a named face + an unprocessed person +
  a false-positive candidate) and `Finding faces` stalled at 33 of 23,657 — consistent with the
  durable Pause left set on the old build plus thermal gating. Judge grouping only after the
  corpus completes and the owner's labelling session.
- Actual final Pause/Resume device walk, native GPU lifetime/recovery, sustained fairness,
  labelled identity quality and cutout animation/options feel remain open.

## Resume in order, when the owner asks

1. Read the [detailed handoff](docs/development/indexing-controls-handoff-2026-11-19.md),
   [project state](docs/project-state.md), [open work](docs/development/open-work.md),
   [quality standard](docs/quality-standard.md), [workflow](docs/development/workflow.md)
   and [Windows setup](docs/development/windows.md). Follow applicable AGENTS/skills.
   The fixture repair, full gates (1,078/0) and the source commits `31685d5` + `1ca5b3e` are
    **done**.
2. The owner authorized the install; it is **done** (22:46:54, `73205536...` on the phone,
   data retained). Read only evidence that settles the open questions when the walk produces
   them: queue movement on Resume, litert GPU registration across eviction/reopen,
   `face.embed` provenance. No autonomous taps/probes; no phone-global setting changes.
3. Give the owner the manual People/Sources/notification Pause → Resume walk (below) —
   only he can confirm the instant state change, the toast-on-failure contract and the
   notification consistency.
4. Establish sustained face progress/GPU behavior before threshold tuning. Owner labelling
   (confirm10–20 representative faces) is required to measure identity convergence.

## Historical context and product contract

[Previous People/cutout handoff](docs/development/people-cutout-handoff-2026-11-19.md) records the
schema11 provenance, earlier face-majority policy and EdgeTAM empty-box fix. Its clean-tree and
installed-APK claims are superseded by the current handoff. The diagnostic lane subsequently
proved two native cutout masks; do not repeat expensive probes merely to reconfirm them.

[Verification ledger](docs/development/verification-ledger.md) preserves frozen results;
[slowdown investigation](docs/development/embedding-face-slowdown-review-2026-11-19.md) explains
how this implementation evolved. [Spec](docs/spec.md) is the desired-product authority;
[original brief](docs/brief.md) is immutable. Work on the normal `app.luma.gallery.debug` app,
not a separate test app. Preserve library media and reversible operations. Historical32–50
images/min measurements do not qualify current sustained speed.

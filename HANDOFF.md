# Continue Gallery

**Owner paused implementation on 19 November and requested a documented handoff.**
**Do not control the phone. Explain the desired device action and let the owner perform it.**

Read [Indexing controls and People throughput — current handoff](docs/development/indexing-controls-handoff-2026-11-19.md)
first. It is sufficient to resume without chat or ignored runtime artifacts.

## Current state

- Integration directory: `C:\Projects\android-stuff\gallery-app\app`, branch **main**.
  The desktop-provided embedding-open checkout is stale; do not edit there.
- HEAD before this docs checkpoint: `5505d3f`. Always inspect current HEAD/status.
- A substantial **uncommitted source batch belongs to the handing-off agent**: indexing control,
  memory reservations, fair People handover, moderate-heat pacing, GPU lifecycle/fences/recovery,
  OCR rejection and one-photo face publication. Preserve it. No pending merge/schema change.
- Earlier full integration passed **1,066 tests, zero failures**. Final expanded scheduler
  regression: **169 tests, one failure**; its Harness omits the OCR model. The follow-up repair
  did not execute because the owner paused work. Exact next change is in the detailed handoff.
- Installed normal Gallery debug APK SHA starts **b78e2e01**. Newest assembled **9a7c5882** is
  **not installed**. Do not conflate source/build/install/device qualification.
- People progressed beyond one face: WAL snapshot28 face records/17 completed face photos;
  later UI46 learned faces. This proves liveness, not grouping accuracy or sustained speed.
- Actual final Pause/Resume device walk, native GPU lifetime/recovery, sustained fairness,
  labelled identity quality and cutout animation/options feel remain open.

## Resume in order, when the owner asks

1. Read the [detailed handoff](docs/development/indexing-controls-handoff-2026-11-19.md),
   [project state](docs/project-state.md), [open work](docs/development/open-work.md),
   [quality standard](docs/quality-standard.md), [workflow](docs/development/workflow.md)
   and [Windows setup](docs/development/windows.md). Follow applicable AGENTS/skills.
2. Repair the all-queue test fixture, strengthen its second Resume assertion, run affected
   tests and scoped formatting. **One Gradle invocation at a time.** Do not weaken the existing
   numerical FaceLaneShare throughput assertions. Commit verified source plus its feature docs.
3. Tell the owner the manual People/Sources/notification checks needed. No automated device
   taps/probes/installs until authorization is renewed. No phone-global setting changes.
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

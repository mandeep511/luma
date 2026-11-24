# Continue Gallery — indexing and viewer work, 25 November 2026

## Performance guardrails

See [performance gates](docs/development/performance-gates.md) for the checks already wired into
Gradle and CI. The goal below is for adding enforceable checks for specific regressions.

### Copy into the goal runner

> Make specific classes of performance bugs fail Gallery's normal code checks. Expand the set
> of narrow, enforceable rules that reject regressions before merge. Work on main in the existing
> checkout. Read HANDOFF.md#performance-guardrails, inventory the candidate patterns, and
> work through them in priority order. Ship each check only when you can show a failing bad case,
> a passing legitimate case, and enforcement through the normal Gradle or CI entry point. Use
> symbol-aware lint for identifiable API misuse and deterministic tests for behavior. Treat
> profiling and app fixes as supporting work when they establish a rule, repair a violation, or
> validate its signal. Stop when the scoped inventory has been implemented or each deferred
> candidate has a specific technical reason and a practical way to revisit it. Preserve unrelated
> edits, run one Gradle invocation at a time on this host, and commit verified changes locally.

### What we found

| Finding | Evidence and action |
|---|---|
| Photo details waited for optional data | A five-way Flow combination delayed basic facts already on the current photo. The viewer now seeds those facts locally. Swipe-up and More both have a host regression with enrichment suspended indefinitely. |
| Duplicate index replay could publish pointless work | Assert that replaying an unchanged vector produces no changed IDs and preserves the publication sequence. Keep a changed-payload control. An explicit identity replacement is intentionally a write. |
| App-only custom lint misses library analysis | Each source module now loads the rules via Gradle conventions. App lint aggregates the results. A real missing filmstrip content type failed lint before repair. |
| Resolved call mappings can be incomplete | Timeline and Recently Deleted both had the required arguments. Lint lost their mapping with the compiled grid span signature. Read explicit names from Kotlin PSI, then use argument resolution for positional calls. Both real modules pass their rule scans with this correction. |
| Old errors blocked the normal lint gate | Replaced configuration-insensitive Compose string reads, moved the sampled Models stream to session ownership, and handled notification permission revocation at the call site. The empty baseline is preserved. |

### Enforcement queue

Review the existing rules and tests first. For each candidate, record the exact prohibited
behavior, affected scope, legitimate exceptions and intended enforcement mechanism. Start with
these candidates and advance only when the signal is reliable.

| Candidate | Check to try | Proof |
|---|---|---|
| High-frequency state invalidates a parent screen or row | Drive a real component with the test hooks in `core/designsystem/.../NewComponentsTest.kt`. Assert bounded parent recomposition and expected leaf updates. | A parent-level state read fails the test. The leaf-level version passes. Start with one real Viewer, Settings or index-status path. |
| Synchronous work reaches rendering through a known API | Extend symbol-aware lint for a specific call and a provable render or main-thread context. | A blocking call in the prohibited context fails. A same-named unrelated method and an off-main or deferred call pass. |
| Ready content waits on optional work, or replay repeats writes | Extend the behavioral tests to a second production path where the same invariant holds. | Keep optional work suspended or replay identical input. Check useful state or publication counts, with a positive control for legitimate enrichment or an actual change. |
| Scope, cancellation or queue policy allows unbounded work | Test the production entry point with competing demand, a fake clock or a blocked dependency. | A broken cancellation or fairness policy fails a deterministic assertion. The supported retry or scheduling path passes. |

Reuse existing detectors, conventions and host fixtures. Keep diagnostics actionable and preserve
the empty lint baseline. Use a targeted trace only when it helps establish the pattern or decide
whether a candidate can be checked reliably. Device availability does not gate the host work.

### Taste and examples

- Let the gesture own the motion. Use the existing lens tokens for continuity and reduced motion.
  Keep the open photo anchored, render the details already available, and add enrichment in place.
  Preserve the original touch target and make interrupted drags and rapid Back safe.
- Make a ticking count update its own fixed-width text slot. In Compose, read frequently changing
  transform state in a layout or draw lambda. A test should drive the production component and
  count updates at both the parent and affected leaf.
- Keep work off interaction paths. For example, cache decoded geometry by media revision and
  cancel stale work when the item changes. Measure decoding and allocations before expanding caches.
- Avoid blanket Flow bans, broad lint suppression, layout animations driven by scroll, eager
  library scans at screen open, and tests that pass after arbitrary sleeps. Keep unknown status
  distinct from empty. Keep private media and vectors on the device or approved local workspace.
- Preserve scheduling limits. Bulk throughput work must keep touch and interactive queries
  responsive and retain the charger, thermal and cancellation policies.

### Web research workflow

For each candidate guard, use web search to identify the Android behavior and existing ways to detect it. Try
`Android Compose lazy grid fling Perfetto frame overrun`, `Compose binder image decode
composition trace`, or `Jetpack Compose progress drawing deferred state reads`.
Use Android documentation and AndroidX source first. Then look for engineers' firsthand write-ups
or open-source changes with traces, benchmark code, before/after measurements and stated device
conditions. Check the publication date and library versions against `gradle/libs.versions.toml`.
Record the direct link, mechanism, proposed check, known exceptions and local experiment. Treat unsourced
rules of thumb as hypotheses.

- [Compose performance best practices](https://developer.android.com/develop/ui/compose/performance/bestpractices) and [Compose phases](https://developer.android.com/develop/ui/compose/performance/phases).
- [Android's measured Compose performance codelab](https://developer.android.com/codelabs/jetpack-compose-performance).
- [Macrobenchmark setup](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview), [slow rendering](https://developer.android.com/topic/performance/issues/render), and [Baseline Profiles](https://developer.android.com/topic/performance/baselineprofiles/overview).
- [Android Lint partial analysis](https://googlesamples.github.io/android-custom-lint-rules/api-guide/partial-analysis.md.html).

### Acceptance

- Each shipped guard identifies a specific failure mode and runs through the normal Gradle or CI
  gate. Its bad example fails and its legitimate controls pass.
- The verified repo baseline passes the new checks. Keep suppressions narrow and justified.
  Run the detector fixtures, app lint, strict prototype lint and affected regression suites.
- The scoped candidate inventory records what shipped and why remaining patterns could not be
  enforced reliably. Include the evidence or tooling that would make each deferred check viable.
- Record the affected modules, reproduction, command and result. Physical traces support decisions
  about candidate checks where needed. Follow the device integrity rule in the [workflow](docs/development/workflow.md).

### Verified on 25 November 2026

App debug lint passed on the shared working tree with 0 errors, 155 warnings and 6 hints.
The four detector fixtures, six Viewer action tests, seven vector lifecycle tests and 102
Settings tests passed. Strict prototype lint returned zero errors and warnings across 32 files.
The shared People draft had a scalar Float compile typo corrected in the working tree. That
draft and unrelated launcher work belong to their existing lanes. Physical frame timing and a screen-off charging run remain open under the app performance and indexing work.

## Indexing and viewer status

The 25 November build on Pixel 9 includes People v13 and the background result delivery path.
Read the [current scope and remaining work](docs/development/open-work.md#25-november--indexing-and-viewer-recovery)
and the [verification ledger](docs/development/verification-ledger.md). The older v13 install
notes below describe the 22 November attempt.

Searchable vectors rose from 8,818 to 9,505 while Gallery was hidden. The follow-up removes
no-op replay writes and moves document scoring out of the result write path. The residency
scheduler gives lower-priority OCR and Objects a short turn after their own wait floor even while
People has a deep backlog. Verify both stores and all job deltas across a full charging window
with the screen off and USB disconnected. Native point cutout passed a probe. Copy/Save,
hardware OCR selection and real-device details latency still need viewer verification.

Work on **main** in `C:\Projects\android-stuff\gallery-app\app`; embedding-open is stale.
Read [start here](docs/start-here.md), [quality](docs/quality-standard.md),
[workflow](docs/development/workflow.md), [People](docs/features/people.md), and the
[current measured investigation](docs/development/people-vector-refinement-2026-11-22.md).
The v13 source gate is commits `ffa5966` (evidence + catalog surfaces) and `fbc3bf4` (UI, scroll,
sheet gesture fix). Preserve unrelated dirty launcher artwork.

## Current state: v13 installed and audited

Installed 25 November 01:23:43 IST, in place: `base.apk` SHA-256
`e39924e3468594a0b9c2d061a9bd456d3fbc68f235355fea139a055ccf55fd04`, 213,633,678 bytes. The
device hash matches; the v13 marker is `complete` on **8,912** face rows. The build also includes
the background publication/immediate-details commits that landed before assembly. Local artifact:
`dist/app-debug-main-people-v13-2026-11-22.apk`.

Read-only post-publication audit: 175 persons (172 visible), integrity `ok`, **0** anchored faces
with a cluster id, **0** empty unnamed persons, 0 orphan clusters, 178 two-photo faces
Review-reachable, 1,777 ambiguous. Named empties (Harleen 541, Rouge 1/2) are retained. 599
Mandeep has 2,031 faces / 1,953 photos; 718 is absent.

Measured on the frozen pre-manual-merge snapshot: weak below-seed faces may attach at `.42` with
three distinct host photos (the `.85` seed floor and `.68/.62` strong path are untouched). The
owner-confirmed 718->599 duplicate recovers **78/116**, up from 23; **0** identity conflicts; the
labelled mixed/object cohorts are unchanged; replay is deterministic. 38/116 remain outside the
primary core and are documented, not hidden.

UI: the People page and Explore show real rebuild/first-load states; the vertical scroll thumb is
now a grab target with a live name/position pill and does nothing under two viewports; the sheet's
no-op overscroll effect was swallowing every touch scroll delta and is fixed. The debug receiver now
lists `app.luma.debug.REGROUP_PEOPLE` in its intent filter, so the regroup can be triggered without
UI navigation.

## Next (owner taste pass)

1. On the installed build: grab the thumb on Folders, Search and a person's grid; check the pill's
   name/position, the 1.2 s linger and the two-viewport cutoff.
2. Open Explore cold and on an empty library: the "Opening Explore" state and the honest
   "spaces appear as Gallery indexes" empty state.
3. Open People during a stored-vector regroup: full panel before the first list, inline lead above a
   stale grid, real face count and one indeterminate line.
4. Reopen Review → No → "Move to a different person": the row must swipe and open on the suggested
   face. This was the sheet touch-scroll bug.

Do not claim library-wide People precision from the two labelled cohorts. The remaining 38/116
duplicate faces need labels or a safe fragment-merge rule, not a lower global threshold.

## Previous installed build and accuracy context

v12 added mutual fragment consolidation and same-photo attachment arbitration; its saved-catalog
replay matched v11 on all 6,976 observations. The historical pre-merge duplicate recovered only
23 of 116 there, versus 99 in v10 before the stricter gate that suppressed object groups. That
tradeoff drove the v13 corroboration rule. See the
[verification ledger](docs/development/verification-ledger.md).

## Latest owner intent and device boundary

The owner says manual merging was only an example: the **algorithm must automatically regroup**
all existing data, dismantle mixed groups, and apply changed grouping settings. Names may be lost.
The owner removed the phone for offline experiments, then reconnected it and authorized install/testing.
The earlier v11 APK was installed in the normal Gallery debug package. The normal repository
committed v11 under durable background ownership; cold-restart evidence is in the ledger. Native scan
Pause remains enabled. Do not confuse vector regrouping with resuming new face inference.

The earlier normal UI merge combined the confirmed duplicate into the primary group (1,374
unique photos). It is an owner correction, not proof of algorithm accuracy. Frozen evaluation uses
pre-merge data; names/person IDs are never special-cased in the solver.

## Delivered algorithm

Generation **people.regroup.batch.v11**:

- admits qualified YuNet detections as automatic seeds (confidence>=.85); weaker candidates need
  three independent-photo supporters and a competing-core margin, and cannot recruit/prototype;
  Stranger/Not-a-face observations cannot prototype. Explicit corrections remain authoritative;
- clears historical automatic identity/cluster IDs in the working proposal; preserves explicit
  corrections and producer isolation;
- dismantles weak proposals into reciprocal-neighbour, multi-photo cores; uncertain faces enter
  Review; attachments use frozen evidence and an ambiguity margin;
- reconsiders automatic uncertainty in later passes; it is not a permanent exclusion;
- checks owner/rejection constraints on current components in every repair; fixes truncated
  strong-witness search, splitter oscillation, age-gap splitting and single-vector isolation;
- namespaces cluster identity exactly once across model changes;
- preserves names/display IDs only through one-to-one overlap after solving; they never seed identity;
- starts automatically from the application results bridge, without visiting People or new inference;
  coalesces growth, uses visible counts, bounds comparable work, and never clears scan Pause;
- publishes transactionally with snapshot checks, refreshed counts/covers, orphan-summary cleanup,
  hidden-reference retention, cancellation and consent checks; subsequent passes update changed
  assignments/affected summaries only, preserving unrelated timestamps;
- skips identical versioned runtime replay, preserving IDs and refined membership; genuine
  replacement marks grouping dirty even if row count does not grow.

Catalog11 / ML3 / wire12 unchanged. Recognition model/preprocessing and GPU/NPU selection unchanged.
An exact O(n*d) cross-photo cohesion calculation avoids a dense library matrix. Current proposal
bound12k comparable vectors; refinement budget8M comparisons. Larger sets need bounded refinement.

## Evidence and artifact

The [verification ledger](docs/development/verification-ledger.md) records exact gates and device checks.
Installed: `dist/app-debug-main-people-v11-2026-11-22.apk`, normal Gallery debug package.
SHA-256 `d9f4ee622f9fca7e6b08fe99cbde6582621848d7a2e0a93ac0d310abb8136b65` (215,878,598 bytes), on-device verified,
22 November12:40:47 IST. Includes separately owned dirty launcher assets.1,034 scoped tests passed.

The owner rejected v10.1 recognition quality. Internal crop inspection exposed non-face detections
inside coherent groups; geometric consistency was not enough. v11's catalog committed12:27:16:
both reported mixed-label entries now have0 visible photos and no cover, through ordinary publication.
No names/IDs are special-cased.158 visible identities,1,717 unresolved observations. Some real weak
faces remain unresolved, and other same-person splits are not solved. Do not equate fewer groups,
rebuild completion, exact parity or test counts with recognition accuracy.

First v11 startup was killed while cached (`excessive binder traffic during cached`). Final startup
WorkManager fallback held job ownership during a headless rebuild without Activity navigation. Plan
128,305ms in background debug; coarse91,760ms. This is not a speed improvement/benchmark. Native
Pause remains enabled. The final full gate passed1,034 tests in2m29s. Unassigned ambiguity is now
reachable through Review (bounded50-item window); it was previously hidden by a Suggested-only query. Unresolved binder polling and prior native cutout compile crashes have
copy-ready bounded instructions in [open work](docs/development/open-work.md).

Final real-code laptop replay matches all6,010 comparable phone cluster keys.6,976 observation rows
are order-independent and idempotent. IDs/vectors/constraints retained;0 stale counts/covers/orphans.

Historical v10 pre-merge experiment (not current v11 quality acceptance):6,976 vectors;6,010 eligible for current geometry. Final real-code replay:
99/116 eligible duplicate faces join the primary automatically;17 remain unresolved/small.
The247-face mixed example becomes11 multi-photo cores (largest25), two other supported associations
and160 unresolved faces. The smaller mixed example also breaks apart. Three large example identities
stay intact. All6,975 tested face/owner assignments agree under reversed input order and a repeated
full generation. This is
structural evidence, not a labelled purity/precision/recall result. No special audit names/IDs in code.

## Laptop instance and reproducibility

Ignored directory: `validation/people-labelled-2026-11-22/`.
- `latest/catalog.snapshot.db`: current installed v12 catalog, integrity checked.
- `latest/replay-vectors.npz` and `.metadata.json`: raw/normalized vectors, eligibility, labels,
  constraints and revisions from the current installed state. Historical metadata/alternate exports
  are labelled by `latest/CURRENT.txt`; use the current replay-vectors pair.
- `catalog.snapshot.db`, `faces.npz`, algorithm/density JSON, private parity samples, `jvm/` replay
  sources/results and source hashes preserve the frozen before/after experiment.
- `owner-decisions.json` records the supplied same-person/mixed examples separately from inference.

Reusable read-only exporter: `tools/people/export_vectors.py SNAPSHOT --output PRIVATE.npz`.
`python -m unittest discover -s tools/people -p 'test_*.py'` verifies export/audit behavior.
Use `C:\Users\klinu\miniconda3\python.exe` (numpy/scipy/sklearn/ORT/OpenCV installed).
Raw inputs and outputs never enter Git or leave the laptop.

## Next work — concrete instructions

1. Inspect current HEAD/dirty tree; coordinate a freeze before builds. All other source/build lanes
   stood down for the last verification. One Gradle invocation, scoped formatting only.
2. Continue **automatic** evidence experiments, not a one-off merge. Compare reported-positive
   recovery, mixed-core purity, uncertainty and fragmentation separately. Confirm actual detected
   crops with the owner; whole-photo labels are not per-face identity labels. Use event holdouts.
3. Qualify small foreign series hidden inside coherent large groups, age/pose gaps, lookalikes,
   detector false positives and low-quality crops. Current weak-group screening does not prove
   universal purity. Do not lower thresholds globally or claim a recognizer limit from one sample.
4. Extend dirty-evidence invalidation to revision/access changes without delivered results; audit Undo across
   grouping generations. Startup/growth/decreasing visible counts and orphan publication are covered;
   every edit/restore path is not yet certified. See the investigation's follow-ups.
5. v11 is installed and published. Continue labelled crop/purity evaluation; no manual
   merge or SQL override is needed to apply this algorithm. Preserve explicit constraints and native
   Pause unless the owner asks to resume new indexing. Do not reinstall intermediate v10/v10.1 or the first v11 binary.
6. Repair cached binder polling and native cutout compile crashes using open-work instructions.
   GPU memory/admission churn, full screen-off indexing and cutout feel remain separate unfinished
   qualification. The vector solver does not fix them or use an accelerator lease.

A stable origin-person column can preserve provenance; it cannot make a historically wrong
assignment ground truth. v10 deliberately separates recognition evidence from display continuity.
Original specs/research remain; older handoffs describe historical v4–v8 experiments, not current
completion. Do not repeat their failed approaches without a new measurable hypothesis.

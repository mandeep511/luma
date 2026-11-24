# Performance checks handoff

Work on main in C:\Projects\android-stuff\gallery-app\app. Run git status and git rev-parse HEAD
before editing. Preserve other contributors' changes and use one Gradle invocation at a time.
The implementation and checks below landed in ee7668e. Check current source before reusing
the recorded verification results. The 25 November follow-up inventory is in
[performance gates](docs/development/performance-gates.md#scoped-inventory-25-november-2026):
`LumaBlockingRender` now rejects decode/metadata work in draw lambdas, and the Folders root no
longer waits for the optional trash badge before rendering.


See [performance gates](docs/development/performance-gates.md) for the checks already wired into
Gradle and CI. The goal below is for adding enforceable checks for specific regressions.

## Copy into the goal runner

> Make specific classes of performance bugs fail Gallery's normal code checks. Expand the set
> of narrow, enforceable rules that reject regressions before merge. Work on main in the existing
> checkout. Read HANDOFF.md, inventory the candidate patterns, and
> work through them in priority order. Ship each check only when you can show a failing bad case,
> a passing legitimate case, and enforcement through the normal Gradle or CI entry point. Use
> symbol-aware lint for identifiable API misuse and deterministic tests for behavior. Treat
> profiling and app fixes as supporting work when they establish a rule, repair a violation, or
> validate its signal. Stop when the scoped inventory has been implemented or each deferred
> candidate has a specific technical reason and a practical way to revisit it. Preserve unrelated
> edits, run one Gradle invocation at a time on this host, and commit verified changes locally.

## What we found

| Finding | Evidence and action |
|---|---|
| Photo details waited for optional data | A five-way Flow combination delayed basic facts already on the current photo. The viewer now seeds those facts locally. Swipe-up and More both have a host regression with enrichment suspended indefinitely. |
| Duplicate index replay could publish pointless work | Assert that replaying an unchanged vector produces no changed IDs and preserves the publication sequence. Keep a changed-payload control. An explicit identity replacement is intentionally a write. |
| App-only custom lint misses library analysis | Each source module now loads the rules via Gradle conventions. App lint aggregates the results. A real missing filmstrip content type failed lint before repair. |
| Resolved call mappings can be incomplete | Timeline and Recently Deleted both had the required arguments. Lint lost their mapping with the compiled grid span signature. Read explicit names from Kotlin PSI, then use argument resolution for positional calls. Both real modules pass their rule scans with this correction. |
| Old errors blocked the normal lint gate | Replaced configuration-insensitive Compose string reads, moved the sampled Models stream to session ownership, and handled notification permission revocation at the call site. The empty baseline is preserved. |

## Enforcement queue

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

## Taste and examples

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

## Web research workflow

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

## Acceptance

- Each shipped guard identifies a specific failure mode and runs through the normal Gradle or CI
  gate. Its bad example fails and its legitimate controls pass.
- The verified repo baseline passes the new checks. Keep suppressions narrow and justified.
  Run the detector fixtures, app lint, strict prototype lint and affected regression suites.
- The scoped candidate inventory records what shipped and why remaining patterns could not be
  enforced reliably. Include the evidence or tooling that would make each deferred check viable.
- Record the affected modules, reproduction, command and result. Physical traces support decisions
  about candidate checks where needed. Follow the device integrity rule in the [workflow](docs/development/workflow.md).

## Verified on 25 November 2026

App debug lint passed on the shared working tree with 0 errors, 155 warnings and 6 hints.
The four detector fixtures, six Viewer action tests, seven vector lifecycle tests and 102
Settings tests passed. Strict prototype lint returned zero errors and warnings across 32 files.
The shared People draft had a scalar Float compile typo corrected in the working tree. That
draft and unrelated launcher work belong to their existing lanes. Physical frame timing and a screen-off charging run remain open under the app performance and indexing work.

## Review of the smaller agent's guard work

Source reviewed at main db38a4c, including performance commit 2e4a603. The shared checkout
contains ongoing unrelated feature changes. Existing verification numbers describe the recorded
candidate and were not rerun during this documentation review.

The follow-up adds LumaBlockingRender for known Android decode/metadata calls in Compose draw
contexts, extends composition detection, unblocks the Folders root from its optional trash count,
and adds thumbnail lane and shared-cancellation tests. The detector fixtures include same-name
and deferred-callback controls for composition. The performance guide records the earlier gates.

Two review findings remain to address when continuing the guard work.

- PerformanceDetector.runsDuringRender walks through every enclosing lambda. A deferred callback
  created within a draw callback can therefore be reported as executing during drawing. Add a
  nested deferred-callback control, establish its execution boundary and correct the detector
  without losing direct draw-call coverage. Also validate context-sensitive cached preparation
  separately from per-frame drawing before broadening restrictions.
- ThumbnailPipelineTest.visibleLoadsStartWhileBulkIsPaused and
  cancellingAPrefetchHandleDoesNotCancelAVisibleWaiter use delay(80) for ordering. Replace that
  coordination with explicit signals or controlled scheduling. Assert the visible waiter has
  joined the shared decode before cancelling prefetch, so a later implementation cannot pass
  by cancellation followed by a fresh decode.

Apply the [guard design and exception policy](docs/development/performance-gates.md#promoting-findings-into-checks)
to future findings. These are source-review findings, with regression reproduction still pending.

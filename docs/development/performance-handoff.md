# Performance work handoff

**Start here.** Work on `main` in `C:\Projects\android-stuff\gallery-app\app`. Read the
[performance gates](performance-gates.md), [quality standard](../quality-standard.md) and
[product spec](../spec.md). The top-level [handoff](../../HANDOFF.md) still tracks People and indexing.

## Copy into the goal runner

> Make Gallery feel immediate and stay smooth under realistic on-device load. Turn each verified
> performance regression into the least expensive reliable automated check. Work on main in the
> existing checkout. Read docs/development/performance-handoff.md and follow its order. For every
> iteration, reproduce one user-visible symptom, inspect the actual path or trace, choose the
> smallest fix, prove the regression fails before the fix and passes after it, and record the
> evidence. Continue through the acceptance criteria. If physical-device access is unavailable,
> finish independent host work and record the exact remaining device run. Preserve unrelated
> edits, use one Gradle invocation at a time on this host, and commit verified changes locally.

## What we found

| Finding | Evidence and action |
|---|---|
| Photo details waited for optional data | A five-way Flow combination delayed basic facts already on the current photo. The viewer now seeds those facts locally. Swipe-up and More both have a host regression with enrichment suspended indefinitely. |
| Duplicate index replay could publish pointless work | Assert that replaying an unchanged vector produces no changed IDs and preserves the publication sequence. Keep a changed-payload control. An explicit identity replacement is intentionally a write. |
| App-only custom lint misses library analysis | Each source module now loads the rules via Gradle conventions. App lint aggregates the results. A real missing filmstrip content type failed lint before repair. |
| Resolved call mappings can be incomplete | Timeline and Recently Deleted both had the required arguments. Lint lost their mapping with the compiled grid span signature. Read explicit names from Kotlin PSI, then use argument resolution for positional calls. Both real modules pass their rule scans with this correction. |
| Old errors blocked the normal lint gate | Replaced configuration-insensitive Compose string reads, moved the sampled Models stream to session ownership, and handled notification permission revocation at the call site. The empty baseline is preserved. |

## Next work, in order

1. **Prove recomposition stays local.** Reuse the existing test-only hooks in
   `core/designsystem/.../NewComponentsTest.kt`. Drive frequent progress or scroll updates
   and assert that the containing screen or row stays stable while the intended leaf updates.
   Start with an actual Viewer, Settings or index-status path. If a test already covers the
   invariant, trace the next hot journey instead of duplicating the test.
2. **Measure user journeys on the benchmark build.** Extend the existing `ViewerBenchmarks`
   and `AllGridBenchmarks` where needed. Start with open photo → swipe-up → first useful
   details, long grid fling or rail scrub, and search while indexing competes for resources.
   Compare the same fixture and hardware with indexing idle and active. Record refresh rate,
   device/OS, build, fixture, power/thermal state, run count, time to useful content, and frame
   overrun p50/p95/p99. Compare against the existing spec budgets. Inspect Perfetto for outliers.
3. **Fix the measured bottleneck and keep its proof.** Use a behavioral test for dependency
   ordering, cancellation, write counts or lane fairness. Use symbol-aware lint for repeated
   misuse of a specific API. Use device traces for timing, allocation pressure and frame pacing.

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

For each bottleneck, use web search with the journey, platform and symptom. Try
`Android Compose lazy grid fling Perfetto frame overrun`, `Compose binder image decode
composition trace`, or `Jetpack Compose progress drawing deferred state reads`.
Use Android documentation and AndroidX source first. Then look for engineers' firsthand write-ups
or open-source changes with traces, benchmark code, before/after measurements and stated device
conditions. Check the publication date and library versions against `gradle/libs.versions.toml`.
Record the direct link, mechanism, why it applies here, and the local experiment. Treat unsourced
rules of thumb as hypotheses.

- [Compose performance best practices](https://developer.android.com/develop/ui/compose/performance/bestpractices) and [Compose phases](https://developer.android.com/develop/ui/compose/performance/phases).
- [Android's measured Compose performance codelab](https://developer.android.com/codelabs/jetpack-compose-performance).
- [Macrobenchmark setup](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview), [slow rendering](https://developer.android.com/topic/performance/issues/render), and [Baseline Profiles](https://developer.android.com/topic/performance/baselineprofiles/overview).
- [Android Lint partial analysis](https://googlesamples.github.io/android-custom-lint-rules/api-guide/partial-analysis.md.html).

## Acceptance

- Custom detector fixtures, strict prototype lint, app lint and affected regression suites pass.
- Each changed journey has a reproducible before/after result and an automated guard for the
  underlying mechanism. Previously verified journeys stay within the existing budgets.
- Evidence distinguishes simulated-time tests from device measurements. Record any unmeasured
  journeys as open. Follow the device integrity rule in the [workflow](workflow.md).

## Verified on 25 November 2026

App debug lint passed on the shared working tree with 0 errors, 155 warnings and 6 hints.
The four detector fixtures, six Viewer action tests, seven vector lifecycle tests and 102
Settings tests passed. Strict prototype lint returned zero errors and warnings across 32 files.
The shared People draft had a scalar Float compile typo corrected in the working tree. That
draft and unrelated launcher work belong to their existing lanes. Physical frame timing and
a screen-off charging run remain open.

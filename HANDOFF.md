# Gallery handoff — 18 December 2026

Work paused for asset review before integration testing. The new work is local.
Read [photo](docs/development/creation/photo.md), [video](docs/development/creation/video.md),
[timeline](docs/development/creation/timeline.md), [reel](docs/development/creation/reel.md),
[collage](docs/development/creation/collage.md), [selection](docs/development/creation/selection.md),
[sharing](docs/development/creation/sharing.md), [workloads](docs/development/creation/workloads.md)
and [icons](docs/development/creation/assets.md). Verify the combined build first,
especially AllNavigation's new sharing callbacks, and rerun the affected suites.
Earlier test results predate these changes.

[Ember left](design/assets/film/ember-left.png) is a generated film overlay for design review.
Try Screen blending at 20–40% over a portrait, preserving the dark center as neutral.
It is outside Android resources. Check framing, HDR and export parity before bundling.

Start with [the editor and selection continuation](docs/development/creation-review.md).
The owner still finds the editing menu restrictive and visually unfinished. Reopen the
real screens before proposing further changes. Older milestones below are historical.

## AI indexing follow-up — 14 December 2026

The debug build and focused rerun passed. The Pixel received the signed ARM64
update and showed 147 results for shirt. See the
[verification ledger](docs/development/verification-ledger.md) for the APK and
remaining device checks. Progress rules are in [Search](docs/features/search.md),
[People](docs/features/people.md) and [Settings](docs/features/settings.md).

## Photo/video editor — active code-first lane

**Latest owner direction:** docs, handoff and next plan first. Google Photos code/resources are
the reference; emulator visual evaluation comes later. Do not use the physical phone. Read the
[reference evidence](docs/research/editor-interactions.md),
[continuation plan](docs/superpowers/plans/2026-12-04-editor-code-first.md) and
[editor implementation](docs/features/editor.md).

Candidate is **committed on main** in the 5 December wave, from the recorded source base
`ec3043a4a90da0933ccb09be048008080c393dba`, in `C:/Projects/android-stuff/gallery-app/app`. The
tree was clean at commit time. No APK was delivered or installed by this editor pass.

Implemented: compact precise video endpoints/edge previews, media-first bounded tool tray,
scoped trim reset, canceled-drag rollback, explicit photo comparison, pinned landscape controls,
stable feedback, saved-copy receipts/open actions, terminal-safe cancellation, serialized
session-bound draft writes/removal, retryable export/storage failures, bounded off-main Look rendering.

**231 editor tests passed and one was skipped.** Editor debug lint reported 0 errors and
33 warnings. Earlier emulator checks covered trim, save and a frame receipt. Full runtime
acceptance remains open. See [open work](docs/development/open-work.md). Re-run after
further changes with:

```powershell
. ./tools/android-env.ps1
./gradlew.bat :feature:editor:testDebugUnitTest :feature:editor:lintDebug --no-daemon --max-workers=1 --console=plain
```

Log: `validation/video-study/editor-check-final.log`; XML:
`feature/editor/build/test-results/testDebugUnitTest`; lint:
`feature/editor/build/reports/lint-results-debug.*`. The [ledger](docs/development/verification-ledger.md)
distinguishes these saved reports from a fresh run. Scoped ktfmt 0.64 and whitespace checks
passed; independent read-only review findings were fixed and re-reviewed. This remains source
review, not visual/runtime acceptance.

Next, test cancellation during completion and draft cleanup failures. Then qualify one precise
cut through preview, encode and playback before exposing more tools. Video remains **stream-copy trim/mute/rotation**, with frame extraction. Pixel crop,
filters/adjustments, speed, text/music and multi-clip editing need a real render/encode pipeline.
These are planned gaps, not delivered features. Layout/motion and speed remain unmeasured.

## Scroll indicator pass — 4 December 2026

The generic `lumaScrollIndicator` now maps position as an item fraction over an optional
`expectedItemCount`, follows it with a frame-time spring (60/120 Hz equivalent), springs thumb
length separately, preserves the grabbed point under the finger, and stretches a little with scrub
speed. Folder detail passes the folder/collection count; Person detail passes the card's photo
count plus the whole nearby list. That removes the "page lands, thumb snaps up" behavior on both
paged surfaces. A scrub past the loaded pages now stops at the loaded edge with a 24dp elastic
give, asks for the next page, and returns at most that give on release; linger is 1800ms so the
thumb stays grabbable. The All date rail is untouched except that year pills now fade by distance
from the thumb instead of always painting every year. Evidence: `:core:designsystem`,
`:feature:folders` and `:feature:people` test suites green; the Robolectric append test asserts a
known-total append moves the thumb by ≤2 px, its no-total control moves it up, and the scrub test
drags beyond loaded content and asserts the thumb never reaches the unreachable bottom and release
moves it ≤30 px. On a 600-item emulator folder, 285 recorded frames showed at most 1 px of upward
jitter; a deliberate scrub reached the 400/601 pill and released with 50 px (19 dp) of return,
inside the 24 dp give. Details and file map are in
[the scroll indicator note](docs/development/scroll-indicator-2026-11-22.md#position-and-motion-rework-4-december-2026).

## Queue recovery follow-up — 4 December 2026

Continue from [the queue recovery report](docs/development/queue-recovery-2026-12-04.md).
The input/result queues now retain failed work, reconnect subscriptions and handle changing
fingerprint owners and new duplicates. Real-database People tests prove add/remove/visibility
summary repair without extra grouping scans. The installed-phone check also exposed resident
search admission being cancelled by its short UI deadline; the follow-up preserves that work.
The report records final verification, APK identity and device evidence. The tree is committed and
clean; work on main and run only one Gradle invocation at a time.

**Latest phone finding:** two outer limits also matter. The gateway has an eight-second request
budget and the Search controller previously cancelled the entire stream at 4.5 seconds. A resident
encoder can still be waiting for admission, so clearing Preparing merely because residency says
Ready was incorrect. The final follow-up adds bounded engine recovery, a phase-aware controller
window (4.5 seconds for silent stalls, up to 65 seconds for explicit preparation/busy recovery),
and keeps the pending reason visible. Regression coverage includes late hits, a silent stall and
an unending preparation. Verify cold `shirt` without a raw probe warming it first.

**Search status, 4 December:** exact/text hits now keep their grid while the status slot names the
visual phase instead of falling back to coverage. A cold model says **Loading the visual model ·
exact matches shown** with **Details**; a live query says **Exact matches · still looking for visual
matches**; a busy/preparing/paused/rebuilding/failed state gets its own plain line and an action. The
full panel uses the same split when there are no hits, so a cold model never reads as a failed search.
`Try again` is reserved for a ready model or a real failure, and the controller now re-runs the query
on every model-ready rising edge, after a manual retry, and on a recovered timeout. No banner, modal
or spinner is added, and a normal completed search still shows the ordinary coverage line.
`visualNotice` is the pure decision; `VisualSearchStatus` renders it. Search tests: 120/0, including
`SearchVisualStatusTest` 9/9. The cold-search stall itself is fixed: bulk image work could hold the
GPU lane while waiting for the engine (it now yields within 100ms when a search is active), the
`SearchLikely` hint no longer climbs to the optional Hot warm-up (Prepared is query-ready), and an
active search is exempt from the visible-GPU frame-gap rule while its own loading animation keeps the
governor in Animating. Final cold `shirt` on the installed Pixel: **145 results, 907ms**, no
timeouts/retries; `embed.text` 149–222ms. Scheduler, `core/ml` and search suites are green; the
Details sheet shows the real Visual/Text/People counts.

Current maintained docs: [Search](docs/features/search.md), [People](docs/features/people.md),
[index scope](docs/design/index-scope.md), [project state](docs/project-state.md),
[roadmap](docs/roadmap.md), [open work](docs/development/open-work.md),
[verification ledger](docs/development/verification-ledger.md). The dated report owns commands,
artifact hashes and device observations; GPU timings remain the 3 December baseline.

The following delivery/performance sections are historical reference, not the current task brief.

## Latest AI reliability delivery — 3 December 2026

The AI search/background-indexing fixes are installed on Pixel 9. Affected suites cover 1,064
tests with no failures; app lint has 0 errors, and debug APK assembly passed. Actual Search
returned 145 shirt matches, recovered bench from a busy semantic phase, and hidden indexing
increased searchable photos with a silent persistent notification. Keep-going off/on was checked.
See [the AI handoff](docs/development/handoff-2026-12-03-ai-search-indexing.md) for exact evidence,
the delivered APK identity and remaining long-run/relevance qualification. The tree is committed and
clean; the historical performance-check instructions below remain reference material.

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

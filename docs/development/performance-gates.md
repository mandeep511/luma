# Performance gates

Gallery checks performance at three levels. Android Lint rejects recognizable expensive code. Host
tests exercise responsiveness and bounded work under controlled conditions. Physical-device
benchmarks measure frame time, latency, throughput and memory.

## The viewer regression

Opening photo details used to wait for the first emission from a five-input Flow combination.
Provenance, People, edits, library and indexing settings could delay a panel whose date, name, size,
dimensions and path were already in the open item. The first useful render now comes from that
item. Optional details can arrive independently. A later catalog emission can still withdraw
content when it has lost visibility.

For any panel or screen opened with an existing model, render the useful subset from that model.
Combine only dependencies that are genuinely required together. Keep optional work lazy and scoped
to the current item and its revision. A pending optional result must remain visibly pending when
the difference from an empty result matters. Keep a production-entry test with the optional
dependency suspended indefinitely. Assert the content is usable before releasing that dependency.
Test late arrival, stale items and cancellation where they change the behavior. A generic ban on
Flow `combine` would miss this dependency distinction.

The viewer contract is exercised through both swipe-up and the More menu in
`ViewerActionDispatchTest`.

## Native lint

Run `./gradlew :tools:performance-lint:test :app:lintDebug` (use `gradlew.bat` on Windows). The
Android and JVM Gradle conventions install `tools/performance-lint` in each source module.
AGP analyzes the modules independently, then the app's lint task aggregates the results.
Error severity and the CI lint step make new diagnostics fail the build gate. The rule fixtures run in CI before assembly. Keep the Android Lint API version aligned with
AGP when either is upgraded. CI also runs the existing prototype performance linter with
`node tools/perf-lint/check_prototypes.mjs --strict`.

| Error | What it rejects | Fix |
|---|---|---|
| `LumaLazyItemReuse` | Repeated Compose list, grid or staggered-grid items without an explicit key and content type. | Use a unique, stable item ID and a type that describes the reusable row or tile structure. A homogeneous feed can share one type. |
| `LumaBlockingComposition` | Direct `runBlocking`, `Thread.sleep`, synchronous bitmap decode (`BitmapFactory`, `ImageDecoder`, `Bitmap.create*`), `MediaMetadataRetriever` metadata/frame reads or provider reads in a composable function body or its `remember` calculation. | Move the work to the repository or image loader, dispatch appropriately and render from observable state. |
| `LumaBlockingRender` | The same decode, metadata and provider calls inside a known Compose draw lambda (`Canvas`, `drawBehind`, `drawWithContent`, `drawWithCache`, `onDrawBehind`, `onDrawWithContent`). | Prepare pixels or values off the frame; draw only the ready bitmap or state. |
| `LumaRoomMainThread` | Disabling the main-thread guard on a production Room or Room 3 builder. | Use a suspend DAO call or observable query and perform blocking adapter work off Main. |

Lint resolves call symbols. The checks cover specific API usage and argument presence. Key
uniqueness, downstream calls and runtime thread ownership need behavioral tests or measurement.
Keep the existing app lint baseline narrowly scoped to inherited debt. Diagnose a new finding at
the call site. A deliberate exception should carry the exact rule ID and a local explanation of
the invariant and the evidence that makes it safe.

## What a performance regression test should prove

| Failure pattern | Test invariant | Existing anchor |
|---|---|---|
| Optional data stalls a panel or gesture | Primary state renders with optional work suspended. Late results stay with their item and the old work cancels. | `ViewerActionDispatchTest`, `PhotoUnderstandingControllerTest` |
| A fast counter, scroll position or gesture recomposes the whole screen | Drive many updates and assert the outer composition count remains stable. Assert text updates only for visible value changes. | [Compose audit](../architecture/performance-audit.md#compose) |
| Result replay causes redundant writes or catalog notifications | Re-ingest the same revision and payload. Assert an unchanged row and no new publication sequence for the replay. | `ImageVectorLifecycleTest.unchangedVectorReplayDoesNotAdvanceThePublicationSequence` |
| A bulk lane indefinitely delays interactive or lower-priority work | Use a fake monotonic clock and competing demand. Assert a bounded turn, cancellation or explicit retry. | `FaceLaneShareTest` and the ML scheduler suite |
| Decode, allocation, binder or inference work escapes a render or gesture path | Test cheap state delivery under a blocked dependency. Measure frame overrun and the work's trace sections on a physical device. | `ViewerBenchmarks`, `AllGridBenchmarks`, StrictMode |

For deterministic host tests, assert ordering, work counts or simulated-time bounds. Measure
absolute latency and sustained throughput on the benchmark build with the device, workload and
thermal state recorded. Apply the budgets in the [product specification](../spec.md).

## Scoped inventory (25 November 2026)

The enforcement queue was reviewed against the existing guards before adding anything. Nothing was
duplicated; the two gaps with a reliable signal became a lint rule and a production-entry test.

| Candidate | Guard shipped | Bad case that fails | Legitimate control |
|---|---|---|---|
| High-frequency state invalidates a parent screen or row | Existing production-component counters: `NewComponentsTest.liveSubtitleRecomposesOnlyItsLeaf`, `NewComponentsTest.readinessTicksNeverRecomposeTheHeader`, `RecompositionTest.indexingTicksNeverRecomposeTheRowOrRing`, `PeopleRecompositionTest.progressTicksDoNotRecomposeTheGrid`, `SearchRecompositionTest.coverageTick_recomposesNoGridOrCell` | Reading the live value in the parent (`LumaSettingRow`, readiness header, People root, Search screen or result cell) makes the asserted parent/root count grow while the leaf stops updating. | The same tests read the value in the leaf or draw lambda: parent stays at 1 while the leaf updates or the draw invalidates. |
| Synchronous work reaches rendering through a known API | `LumaBlockingRender` plus the extended `LumaBlockingComposition` API set in `PerformanceDetector` | `testBlocksDecodeAndMetadataWorkInsideDrawLambdas`: `ImageDecoder`, `Bitmap.createScaledBitmap` and `MediaMetadataRetriever` inside `drawBehind`/`Canvas` produce four errors. `testBlocksDecodeWorkDuringCompositionButAllowsADeferredCallback`: two composition errors. | A same-named `FakeDecoder.decodeBitmap` inside draw, and the same Android calls inside a deferred callback, remain clean. |
| Ready content waits on optional work, or replay repeats writes | Folders root renders from folders/collections and merges the trash badge independently. Existing Viewer and vector guards remain. | `foldersRenderBeforeTheOptionalTrashCountArrives`: restoring the old three-way `combine` leaves `state` unloaded while the count is gated. `ViewerActionDispatchTest` and `ImageVectorLifecycleTest` already fail if the optional path blocks details or replay advances the publication sequence. | The new test gates only `TrashRepository.observeCount`; folders are `loaded`, and the count updates the badge after release. The Viewer details and unchanged-vector replay tests keep their positive controls. |
| Scope, cancellation or queue policy allows unbounded work | `ThumbnailPipelineTest.visibleLoadsStartWhileBulkIsPaused` and `cancellingAPrefetchHandleDoesNotCancelAVisibleWaiter`, alongside `LaneSchedulerTest`, `FaceLaneShareTest` and `SearchControllerTest.typing_supersedesWithoutDebounce_oneQueryOwnsDelivery` | A policy that lets bulk decode start during interaction fails the first test; one that cancels a shared decode when a prefetch handle leaves fails the second. | Visible work starts immediately while bulk waits, and the shared decode completes for the remaining visible waiter. |

Deferred patterns and the reason they are not a blanket rule yet:

- **Any Flow `combine`.** The Viewer regression was a dependency distinction, not the operator. A
  generic ban would reject required joins. Revisit if a production screen can express required and
  optional inputs separately, or when AndroidX tooling exposes dependency metadata; until then the
  production-entry suspended-dependency tests above are the reliable signal.
- **All file or provider access in a composable/draw lambda.** Provenance, MediaStore and SAF calls
  are legitimate when a preloaded value is being read, and lint can prove context but not whether
  bytes are already resident. The shipped rule covers APIs whose cost is certain (decode, bitmap
  creation, metadata/frame extraction). Revisit with a `File`/SAF rule if a real drag or frame path
  is found calling them.
- **Frame timing and allocations.** `ViewerBenchmarks`, `AllGridBenchmarks` and StrictMode remain
  physical-device work; host tests assert order, counts and simulated-time bounds instead of
  absolute frame time.

Verified entry points for this inventory:

```text
gradlew.bat :tools:performance-lint:test
gradlew.bat :feature:folders:testDebugUnitTest --tests app.luma.feature.folders.FoldersViewModelTest.foldersRenderBeforeTheOptionalTrashCountArrives
gradlew.bat :core:imageloading:testDebugUnitTest --tests app.luma.core.imageloading.ThumbnailPipelineTest
gradlew.bat :app:lintDebug
```

CI already runs the detector tests and `:app:lintDebug`; the two behavioral suites run under the
normal unit-test step.

Results on 25 November 2026:

- `:tools:performance-lint:test`: 6 tests, 0 failures, including the four-error draw fixture and
  the two-error composition fixture with their deferred/same-name controls.
- `:feature:folders:testDebugUnitTest`: 8 tests, 0 failures. Restoring the old three-way
  `combine` made the new case time out; the repaired root passed after restoring the split.
- `:core:imageloading:testDebugUnitTest`: 9 tests, 0 failures, including both production
  lane/cancellation cases.
- `:core:designsystem:testDebugUnitTest` (`NewComponentsTest`, `RecompositionTest`): 10 tests,
  0 failures, covering the existing high-frequency-state guards.
- `:app:lintDebug`: 0 errors, 155 warnings, 6 hints. A temporary
  `drawBehind { ImageDecoder.decodeBitmap(...) }` in `:feature:folders` produced a
  `LumaBlockingRender` error and failed that module's normal `lintDebug` gate; after deleting the
  probe the module lint passed again.

## Promoting findings into checks

A verified performance defect should trigger a search for the general failure mechanism and an
existing guard. When that mechanism can recur and can be detected reliably, add or extend the
smallest suitable check and run it through the normal Gradle or CI gate.

1. Describe the cost, trigger and scope. Identify the supported use cases in which the same code
   is legitimate. Distinguish evidence from a hypothesis about a slow API.
2. Reuse a suitable guard. Prefer symbol-aware lint for identifiable API misuse, architecture
   checks for dependency boundaries, and production-entry behavioral tests for ordering,
   cancellation, bounded work or publication. Use measurements when the cost depends on inputs
   or hardware. A single-feature regression can protect that feature while a general rule is
   still unproven.
3. Demonstrate detection. Introduce a representative broken variant and observe the intended
   failure, restore the fix, and rerun. Include legitimate controls with the same API and a safe
   context, plus relevant aliases, wrappers or deferred callbacks. Keep fixtures focused on the
   actual semantic boundary.
4. Check adoption. Scan applicable modules, inspect findings and repair actual violations.
   Document scope and remaining blind spots. If a pattern cannot be enforced reliably, retain its
   behavioral regression or measured evidence and record why broader enforcement is deferred.

A check earns its place by catching the harmful behavior with acceptable false positives and
maintenance cost. Extra rules, more errors and a green build alone do not establish that outcome.
Review the rule when supported APIs or execution contexts change.

### Preventing reward hacking

Keep tests tied to observable outcomes and the intended resource or threading invariant. Moving
the same blocking work into an unexamined helper does not resolve a rendering defect. Deleting
assertions, weakening thresholds, excluding source paths, hiding errors in a baseline or returning
dummy data only to pass a gate needs the same behavioral justification as any other change.
Preserve the broken-case proof when refactoring a detector or its fixtures.

Use explicit synchronization or virtual time to establish test ordering. Wall-clock timeouts can
bound a test, but a sleep does not prove that competing work reached the point being tested.
An assertion about a queue or counter must exercise the production ownership and delivery path.

### Justified exceptions and rule changes

Contributors may use a local exception when the code is safe in the actual context, when a rule is
too broad, or when practical alternatives are unavailable. Record the exact rule, affected call,
reason, evidence and accepted cost or tradeoff beside the exception. Add an expiry or follow-up
only if a temporary condition warrants it. Routine justified exceptions need no extra approval
step beyond the existing workflow.

Use the narrowest suppression that expresses that exception and keep other violations detectable.
Correct a faulty detector when a legitimate class of code is misclassified, retaining regression
fixtures for both the valid and harmful forms. Necessary changes to a test or threshold should
explain the changed invariant and provide replacement evidence. Evaluate exceptions on their
technical merits and retain useful functionality.

### Examples of scope

- Bitmap decoding directly in a draw callback is a candidate for symbol-aware lint. A callback
  merely declared there and executed later needs different treatment. Check execution context.
- A panel opened with ready catalog data should remain usable while optional enrichment is
  suspended. A required join can legitimately wait. Protect the dependency contract in a
  production-entry test.
- Replaying an identical vector should avoid redundant publication. A changed identity can
  require publication even with identical vector bytes. Test both paths.
- An allocation can be expensive for large images and harmless for a tiny one-off object.
  Establish the harmful context or measure the cost before imposing a broad prohibition.

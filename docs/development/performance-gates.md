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
| `LumaBlockingComposition` | Direct `runBlocking`, `Thread.sleep`, synchronous bitmap decode or provider reads in a composable function body or its `remember` calculation. | Move the work to the repository or image loader, dispatch appropriately and render from observable state. |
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

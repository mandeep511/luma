# Editor workloads and cancellation

When someone requests a highlight, saves a frame and opens another clip in quick
succession, the previous clip must never supply the new clip's result or error.
Keep playback and touch input responsive while the previous decoder releases.

## What changed

In [VideoEditorViewModel.kt](../../../feature/editor/src/main/kotlin/app/luma/feature/editor/VideoEditorViewModel.kt),
one coroutine mutex per editor serializes filmstrip decoding, moment analysis,
frame saving and video export. Cancelling a coroutine can leave native work
running until its cleanup finishes. A second request can also replace the job
handle before a third request arrives. Waiting on the mutex covers both cases
without blocking the main thread while waiting.

- Opening a different clip cancels the previous frame job. Loading checks
  cancellation after suspended reads, including when someone returns to the
  original clip after opening another.
- A frame request captures the tap position and orientation, cancels moment
  analysis and waits for decoder access. Only the initiating editor session can
  receive its result, error or completion flag.
- Export keeps the existing retry and cancellation joins. Its collector checks
  the initiating session before publishing results. Frame requests are ignored
  during export and discard.

[VideoMomentAnalysis.kt](../../../feature/editor/src/main/kotlin/app/luma/feature/editor/video/VideoMomentAnalysis.kt)
already limits sampling to 15 frames when runtime state is unknown, indexing is
active or power and thermal conditions are constrained. The normal ceiling is
24. It reuses two small pixel buffers and yields between samples. This is
motion scoring. The change does not add model inference or change indexing policy.

## Verify

From the repository root in PowerShell, run the focused suite.

```powershell
. ./tools/android-env.ps1
./gradlew.bat :feature:editor:testDebugUnitTest --tests "*VideoEditorViewModelTest"
```

Check [VideoEditorViewModelTest.kt](../../../feature/editor/src/test/kotlin/app/luma/feature/editor/VideoEditorViewModelTest.kt).
The two new tests simulate work that continues briefly after cancellation.

- `frameSaveWaitsForCancelledAnalysisToReleaseTheDecoder` holds the analyzer
  during cleanup. The frame save must wait and the cancelled suggestion must
  never appear.
- `previousClipFrameFailureCannotReplaceNewClipState` releases an old frame
  failure after opening another clip. The new session must have no stale error,
  receipt or saving flag.

Also run `retryWaitsForCancelledCodecCleanup` and
`dismissingReceiptDuringCleanupDoesNotReopenIt` in the same suite. Confirm the
report contains the new cases before citing a test count. At writing, the local
XML predates these changes.

## Next checks and limits

1. On an emulator with synthetic media, request a highlight while the strip
   loads. Switch to Frame, save, go Back and open another clip. Repeat with
   export, cancel and immediate retry. Verify the published file and check
   for orphaned pending rows after interruption.
2. Exercise the sequence with a slow 4K source on hardware. Record decoder
   wait time separately from decode time, dropped preview frames, peak memory,
   thermal state and energy with indexing active and idle. Keep measurements
   aggregate and content-free. No battery or frame-time gains have been measured.
3. The lock covers complete operations, including frame writes and export
   receipt cleanup. A slow filmstrip or storage write can delay a foreground
   action. If traces show significant waits, prioritize foreground work by
   cancelling speculative decoding or narrowing the protected region after
   proving native resources have closed. Never release early on cancellation.
4. Playback, export planning, separate editor instances, photo suggestions and
   background indexing remain outside this gate. Check contention across them
   before introducing shared scheduling. Add a regression for rapid clip
   switches back to the same ID and for a late successful publish after exit.

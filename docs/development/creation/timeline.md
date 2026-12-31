# Video timeline handoff

## Files and behavior

- [VideoTimeline.kt](../../../feature/editor/src/main/kotlin/app/luma/feature/editor/video/ui/VideoTimeline.kt) owns the touch geometry, readout and filmstrip drawing.
- [VideoTimelineMathTest.kt](../../../feature/editor/src/test/kotlin/app/luma/feature/editor/video/ui/VideoTimelineMathTest.kt) adds two tests for sensitivity, stationary vertical movement, fractional motion, reversal and clip bounds.

The original touch selects the handle or scrub target. A handle starts at its existing timestamp even if grabbed off center. Tap seeking and suggestion markers remain available. During a drag the readout shows In, Out or Seek and millisecond time. The active handle changes color and a dark edge keeps the playhead visible over bright frames.

Movement accumulates in double precision. The first 24 dp of upward travel preserves normal horizontal speed. Between 24 and 96 dp, the horizontal gain decreases smoothly to the smaller of one eighth speed or 2 ms per dp. Lowering the finger restores normal speed without changing time until the finger moves sideways. Clamp at trim limits so reversing direction works immediately. The player still coalesces decoder seeks and the session owns snapping, undo and cancellation.

## Verification

The timeline source passed a whitespace diff check. Build, unit and device verification are assigned to the integration pass. Run from the app repository after loading the Android environment.

```powershell
. ./tools/android-env.ps1
./gradlew.bat :feature:editor:testDebugUnitTest --tests "*VideoTimelineMathTest"
```

1. Use a short clip and a several-minute clip. Drag each handle from its edge. Lift straight up, move sideways, then lower straight down. Check the timestamp stays still during vertical travel.
2. Push into the other handle and reverse immediately. Release and undo once. Scrubbing alone should leave history unchanged.
3. Check tap-to-seek, suggestion taps, rotation during a drag, cancellation, loop boundaries and resumed playback. Compare the released position with the first and last exported frames.
4. Verify the hint and Save copy fit together on a narrow phone, landscape and at large font scales. Check contrast on white and dark footage.

## Remaining risks

Millisecond feedback describes the requested timestamp. Decoder granularity, snapping and variable frame rates still need output checks. Evaluate whether the upward hint is discoverable, especially with large type. Profile long drags for allocation and frame cost. The live label formats timestamps during movement. If needed, isolate or sample that label while preserving the exact final position. Timeline zoom, multi-track clip editing and audio alignment remain separate work.

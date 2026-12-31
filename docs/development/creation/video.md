# Video workspace review

## Changes

All paths below are relative to `feature/editor/src/main/kotlin/app/luma/feature/editor/video/ui/`.

- `VideoEditorRoot.kt` keeps the preview and player composed while the user hides
  tools with Fit screen. Back and Close restore the workspace before leaving the
  editor. Portrait uses a stable tool height so switching between Speed and
  Captions leaves the picture in place. A separate saved vertical offset per tool
  restores the working position. A 560 dp wide landscape viewport can use a side
  inspector. Frame, Speed, Text, Captions and Reel use the custom VideoGlyphs.
- `VideoTreatmentPanels.kt` draws aspect and look choices from the existing
  filmstrip poster. The radio group uses one image reference and draw-time
  filters. This avoids repeated decoding or allocating transformed previews.
- `VideoControls.kt` gives left and right rotation equal space below the current
  angle. These controls live in Crop alongside aspect and mirror.
- `VideoExportSheet.kt` keeps warnings, progress, recovery and success actions
  inset from both edges. Save still uses the measured export plan.

## Verify on Android

1. Run `./gradlew :feature:editor:testDebugUnitTest :app:assembleDebug`. Use an
   emulator with a known clip. The integration owner runs the build. These notes
   describe expected behavior and do not certify device results.
2. Play, pause halfway, trim and preview without tools. Check the picture and
   clock before and after Back. Repeat in landscape and while playing. Ensure
   the media does not rebind during the review toggle. Verify actual reel output
   separately through Reel preview.
3. Scroll Crop down to rotation. Switch to Sound and back, then hide and restore
   tools. Confirm the offset survives. Exercise both rotations, reset, mirror,
   all four ratios and Undo. Compare preview and saved orientation.
4. Compare Original, Warm, Cool and Mono on one shot. Check empty filmstrip
   fallback, 320 dp width, 140% text and TalkBack. Test a portrait clip with
   rotation metadata. Inspect every panel for inaccessible controls.
5. Save an exact cut and a fast copy between keyframes. Verify the start time,
   audio, dimensions and output by reopening each file. Test a failed save,
   retry, cancellation and chooser dismissal.

## Open risks and next work

- Poster swatches are visual guides. They use the first available filmstrip
  frame and approximate color in display space. They do not simulate HDR,
  rotation, layered effects or the full Media3 render pipeline.
- Measure frame times, surface resizing and player stability on review entry
  and exit before adding any animated resize. Check narrow landscape with the
  keyboard visible and large type. Validate that scrolling a tool restores an
  appropriate position after rotation changes its width.
- Review timeline gesture and audio mix interactions with the corresponding
  owners. Keep preview timing and export parity ahead of extra animation.
- Use [real app references](../../design/reference-board.md) and the
  [creation review](../creation-review.md) for remaining cross-editor work.

# Collage framing and templates

The goal is to keep the subject under the fingers while the owner changes framing
and evaluates a new layout. See [the interaction atlas](../../design/interaction-atlas.md)
and [the remaining creation review](../creation-review.md).

## Implementation

Under `feature/all/src/main/kotlin/app/luma/feature/all/create/`:

- `CollageScreen.kt` keeps the controls at their current height on pinch. A tap
  still opens framing. Off-center zoom and rotation compensate the photo position
  around the previous finger centroid, bounded by the same covering crop as export.
  A long press lifts the photo, and a cancelled drag drops it back in place.
- `CollageSession.kt` keeps unsnapped coordinates in a gesture-local
  `CollageMotion`. Slow movements accumulate until the photo leaves the center
  or right-angle detent. Undo and redo lists are observable. A framing gesture
  commits its starting snapshot only when the final image changed, preserving
  redo if the person releases an unmoved photo.
- In `CollageScreen.kt`, the layout strip follows the active template when it
  would be out of view. Each tile uses the chosen aspect and background, existing
  decoded previews and the same `CollageExportMath.frameMatrix` as the canvas and
  export in `CollageExport.kt`. This avoids stretching every photo to a rectangle.
  A tile reuses its matrix and rounded clip paths.

## Verification

From the app checkout run
`./gradlew.bat :feature:all:testDebugUnitTest --tests "*Collage*"`.
The two new cases in `feature/all/src/test/kotlin/app/luma/feature/all/create/CollageLayoutTest.kt`
exercise very slow drags and rotation, and redo after an unchanged gesture.
The integration owner runs the build. These tests alone do not establish visual quality.

1. Start a two-photo collage with a portrait and a landscape. Collapse the tray.
   Pinch around a face near a corner, slowly twist beyond 3 degrees, then release.
   Check the tray stays clear, the subject tracks both fingers until coverage
   limits intervene and Undo restores the exact starting composition.
2. Long press one photo, hover another and trigger pointer cancellation.
   Confirm order stays unchanged. Repeat with a deliberate drop and Undo.
3. Choose Story, then Wide. Adjust border, pan, zoom and rotate. Compare
   the selected thumbnail against the canvas and a reopened saved image.
   Verify a late template remains visible after switching tools and undoing.
4. Repeat with nine photos, large text, landscape and TalkBack. Trace frame
   times and allocations while moving a photo with the layout strip visible.

## Remaining risks

Verify the finger anchor visually with two real pointers and assess the handoff
between long press and pinch. Tiny template slots can differ from export by pixel
rounding. Profile redraw cost before changing the preview cache. Test draft
restoration after a nine-photo replacement and process death. Verify Back during
a gesture and low-storage export recovery before accepting the entire flow.

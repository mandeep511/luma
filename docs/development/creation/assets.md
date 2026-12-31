# Video editor tool icons

[VideoGlyphs.kt](../../../feature/editor/src/main/kotlin/app/luma/feature/editor/video/ui/VideoGlyphs.kt)
defines five new vectors. [VideoEditorRoot.kt](../../../feature/editor/src/main/kotlin/app/luma/feature/editor/video/ui/VideoEditorRoot.kt)
uses all five in its tool list. I verified these references in source. Runtime
appearance still needs review alongside the current tool rail.

| Tool | Recognition cue |
| --- | --- |
| Frame | Capture corners around a landscape identify a still extracted from video. |
| Speed | A dial and needle distinguish playback rate from image adjustments. |
| Text | A serif T identifies a title overlay. |
| Captions | Two rows of broken lines suggest timed speech inside a screen. |
| Reel | A striped clapper and play triangle suggest sequencing clips. |

The icons follow the existing 24 dp viewport, rounded joins and 1.6 unit
stroke. Shared screen and disc paths keep the geometry consistent. Each
vector is built lazily once. The rail supplies color, tool names, selected
state and changed markers. Keep these out of the artwork so the vectors
also work when the theme or control state changes.

## Verification and remaining work

1. Build with `./gradlew.bat :app:assembleDebug` from the repository root.
   Open a video and scroll the rail from Trim to Motion.
2. Compare each icon at actual size on a narrow phone and in landscape.
   Check the speed ticks, caption gaps, Reel triangle and Frame sun for
   merging at low density. Verify Text and Captions are distinguishable.
3. Apply a change, collapse the selected tool and reopen it. Check badge
   and chevron clearance at 100% and 140% text. Confirm TalkBack announces
   the tool name once and conveys the changed state.
4. Capture the rail in both states with synthetic media. Adjust optical
   spacing in the paths if small details merge. Keep any changes to
   touch targets and label width in the shared rail.

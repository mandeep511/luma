# Selection and Create

The selection sheet belongs to the live All grid. Keep the selection, scroll
position and Memories shelf stable while the user explores actions. Start with
the [interaction atlas](../../design/interaction-atlas.md) and
[reference board](../../design/reference-board.md).

## Where to look

All paths below are relative to `feature/all/`.

- `src/main/kotlin/app/luma/feature/all/create/SelectionSheet.kt` owns the rail,
  panel motion, collection destinations and collage eligibility.
- `src/main/kotlin/app/luma/feature/all/create/CollageLayouts.kt` supplies the
  template geometry shared by Create and the collage editor.
- `src/main/kotlin/app/luma/feature/all/AllNavigation.kt` connects selection,
  collection actions and the viewer. The title stays measured while selection
  chrome covers it. `AllViewModel.kt` resolves eligible photos in pick order.
- `src/main/res/values/strings.xml` holds the action labels and eligibility copy.
- `src/test/kotlin/app/luma/feature/all/create/SelectionActionSheetTest.kt`
  exercises the panel and selection rules. `AllScreenTest.kt` covers grid stability.

## Interaction decisions

Dragging up from the rail or tapping the selection summary opens Overview.
Direct Create and Add to taps open shorter focused panels. Pulling farther up
from a focused panel reaches Overview. The spring starts at the current offset
even when switching to a shorter panel. Back or touching the grid folds the
panel first. Submitting a collection name now closes through the same motion
path so an empty reserved area cannot stay on screen.

The background extends through the gesture area. Controls respect the navigation
inset inside that surface. The reserved panel travels with the rail so dragging
does not resize the grid on each frame.

Create draws a small diagram of the default Grid layout from the eligible photo
count. No media decode is needed for the diagram. The query only runs for an
explicit selection of two to nine items while Overview or Create is visible.
The selection change token invalidates the candidate list even if a replacement
keeps the count unchanged. Mixed selections explain exclusions before opening.
Locked items and inverted select-all scopes must never enter this path.

## Verification

From the repository root, run the following in PowerShell.

```powershell
. ./tools/android-env.ps1
./gradlew.bat :feature:all:testDebugUnitTest --tests "*SelectionActionSheetTest" --tests "*AllScreenTest"
```

The new panel-switch test checks eligibility after same-count replacements
and confirms the final order passed to the editor. Check the parent build report
for actual results. Automated assertions do not establish gesture quality.

1. Long-press a tile below Memories, drag across a day and release. Compare
   bounds before and after. Select another item and verify neither tile shifts.
2. Drag up slowly, then fling. Check empty and populated collections, loading,
   retry, a long name and a missing cover. Switch among Overview, Create and
   Add to. Try Back during settlement and while naming a collection.
3. Create a collection and check that the sheet returns to its resting height
   even when the write fails. Confirm the user can retry without reselecting.
4. Replace one of two photos with a video, then another photo. Check the
   explanation, diagram, enablement, and order in the editor. Test nine, ten,
   select-all and Locked separately.
5. Repeat with large text, TalkBack, landscape, gesture and three-button
   navigation. Keep private device captures out of version control.

## Remaining work

- Check nested scrolling on short screens and during rapid reversals. A
  destination list arriving mid-drag can change the reserved height. Verify
  the last row remains reachable and the background stays opaque.
- Verify lookup failure and stale permission handling. The current fallback
  delegates a failed eligibility lookup to the editor for another attempt.
- Consider searching large destination lists and a mixed-media reel entry.
  Preserve ordering, scope, privacy and return behavior before adding actions.
- Profile large-library selection under indexing load. Check thumbnail request
  cancellation, frame timing and allocations during repeated drag and dismiss.

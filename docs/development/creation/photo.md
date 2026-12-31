# Photo editor · 18 December 2026

## What changed

- `feature/editor/src/main/kotlin/app/luma/feature/editor/ui/EditorRoot.kt`
  keeps a fixed open inspector height on phones so a tool change leaves the
  photo in place. Tapping the active mode still collapses it. Tool-local
  saveable state survives a switch. Back leaves comparison first. The options
  sheet separates export, preview, transfer and reset. Paste requires a source
  and reset requires an edited value.
- `feature/editor/src/main/kotlin/app/luma/feature/editor/adjust/AdjustPanel.kt`
  remembers the parameter and horizontal scroll of each group. Mixer bands use
  six hue swatches with a selection ring, an edited dot and spoken names.
  Tapping a curve point selects it. Dragging vertically edits that control with
  relative travel and one undo entry. The existing slider and one-point
  buttons remain available for keyboard, accessibility and exact values.
  The graph reads adjustment state in draw and uses the renderer's curve math.
  The extra Reset all button sits after fine controls to reduce accidental resets.
- `feature/editor/src/test/kotlin/app/luma/feature/editor/EditorScreenTest.kt`
  exercises returning to the selected colour after changing groups and tools.

## Verify

Run `:feature:editor:testDebugUnitTest --tests "*EditorScreenTest"` and the
full editor unit target. Check the actual Android editor using a portrait and
a landscape image. Compare with the [real reference board](../../design/reference-board.md).

1. Select Mixer, Green, Saturation. Change group and mode, collapse, rotate,
   and return. Check the selected band and channel. Check spoken selection
   with TalkBack. Verify a changed band is marked independently of hue.
2. Scroll Light to Mid curve. Drag each point, reverse direction, let go,
   then undo and redo. Check that a drag away from points scrolls the panel.
   Check interruptions with a second pointer and Back. Test a single tap
   without motion for unwanted undo entries.
3. Compare and press Back. Confirm the edit stays open. Check Copy, Paste,
   Reset, Undo and export with both empty and populated clipboard states.
4. Compare picture bounds on tool changes and inspect short windows and
   140–200% text. Check the tool rail, precision buttons and label truncation.

## Outstanding

The full-height inspector trades some unused space in short tools for stable
picture bounds. Review it on compact screens. Verify curve response and
scroll arbitration on hardware before tuning gain. Test with colour-vision
filters, large font and small landscape windows. Review future icon artwork
and look previews in the context of the actual photograph. This pass leaves
renderer, AI policy, export format and project persistence unchanged. Device
acceptance and performance measurements remain open.

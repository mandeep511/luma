# Reel editing review

Work under `feature/editor/src/main/kotlin/app/luma/feature/editor/video/ui/`.

- **ReelPanel.kt** shows project duration, highlights a drag destination and
  commits one reorder on release. Earlier and Later remain available for
  accessibility and moves beyond visible clips. A tap on a fully visible clip
  keeps the strip still. The audio slider covers 1–100% and writes history when
  the gesture finishes. A loop resets to 25%, a single pass to 100%.
- **ReelWaveform.kt** shows the chosen gain over the original peaks using the
  existing bounded decoder. Gain changes only redraw the overlay. It represents
  the first 30 seconds of the added track, not the final combined audio.
- **VideoCaptionsPanel.kt** follows the current cue with binary search and derived
  state. Editing captures the playhead once so Start here and End here have
  stable targets even when playback continues. Existing validation still blocks
  overlaps and invalid intervals.

## Verify before accepting

Build and run editor tests with the integration owner. This isolated pass did
not run builds or device tests. Use a duplicate clip, a silent clip, a loop and
a multi-cue SRT. Check reorder across Main, cancelled drag, repeated undo, RTL
and large text. Drag gain, check one undo step, then play and export the reel.
Confirm a moving playhead follows cues without overriding a manual scroll,
check timing at trim boundaries and verify the reopened export.

## Follow-up

Test nested drag conflicts with the surrounding editor on a short phone. Long
drags currently target visible clips only. Evaluate edge scrolling, clip
thumbnails from cached samples, and auditioning gain live while playing. The
current slider pauses playback and requires Play reel to hear the new mix.
Keep decoding off the gesture path. Verify caption scrolling and moving cues
after a large seek or after replacing the entire track.

# Editor interaction references

Code-first investigation requested 4 December 2026. Google artifacts are read-only references;
Gallery implementations use their own Compose components, design tokens and persistence owners.
No Google source code, assets or proprietary resources were copied into the product.

## Evidence and limits

`C:/Projects/reverse-engineering/binaries/gphotos/manifest.txt:3–4` identifies the supplied APK as
8.1.0.1020990585 (versionCode 52683123). The emulator's installed Photos reports 7.8.0.697873850.
The initial visual study paused for code review. The later AVD comparison covers 7.8 only.
It cannot establish the newer editor's layout or performance.

Labels below follow the Gallery evidence rules: `[DOCUMENTED]` names a resource, layout, dimension
or source line; `[INFERRED]` follows structure; `[MEASURED]` requires a Gallery device run.

| Evidence | What it establishes | Gallery decision |
|---|---|---|
| `[DOCUMENTED]` `en-res.txt:10759` `photos_photoeditor_commonui_leave_video_editing_title_v2` | Video exit is a distinct decision: “Exit video editor?” with “You have unsaved changes. Exiting the editor will discard these changes.”, “Stay in editor”, “Discard and exit” | Use the same decision shape and consequence-first body, adapted to Gallery's voice |
| `[DOCUMENTED]` `en-res.txt:18319,18345,18357,18469` (`photos_varenyky_effects_*`) | The newer video editor exposes Crop, Filters, Speed, Mute and Export frame as separate tools; export-frame success is a “Photo created” receipt with “View photo” | Keep Gallery's honest tool set (Trim, Frame, Orient, Sound); make frame success a receipt, not a toast |
| `[DOCUMENTED]` `en-res.txt:11539,11578,11592,11725` (`photos_photoeditor_fragments_editor3_*`) | Adjust, Crop/Rotate, Filters and Speed are first-class tabs in the single-clip editor; mute has a disabled description for silent clips | Separate tool decisions; disabled mute explains “no audio track” instead of hiding the control |
| `[DOCUMENTED]` `res/layout/photos_photoeditor_fragments_editor3_videotab_scrubber.xml` | The scrubber owns a timestamp line above the filmstrip (`trim_playhead_time` / `trim_playhead_duration`) and 16 dp horizontal, 10 dp top, 18 dp bottom padding | Put playhead and duration above the rail as one line; keep the rail inset and reachable |
| `[DOCUMENTED]` `.../ScrubberViewController.java:735–736` | The timestamp is `DateUtils.formatElapsedTime(playhead)` over the clip duration, not the selection length | Timestamp line reads playhead / duration; selection length is stated separately |
| `[DOCUMENTED]` `.../ScrubberViewController.java:903–904` | On open the playhead animates from its first position to the current position after a 500 ms delay over 700 ms | No decorative entrance; Gallery's playhead is already at the current position. Motion stays on state change |
| `[DOCUMENTED]` `.../ScrubberViewController.java:202,212,472,982`; `res/values/dimens.xml` (`photos_videoeditor_trimview_handle_offset_v2` = 16 dp, `trim_handle_touch_width_v3` = 48 dp, `trimview_view_handle_width_v2` = 24 dp) | Trim handles are large targets with a smaller visual bar, not a 2 dp line | Gallery: 16 dp visual handle inside a 48 dp touch target |
| `[DOCUMENTED]` `res/values/dimens.xml` (`photos_microvideo_stillexporter_beta_thumbnail_height_v2` = 48 dp, `timeline_corner_radius_v2` = 20 dp, `timestamp_bubble_height` = 32 dp, `playhead_width_v2` = 4 dp, `playhead_snap_radius` = 5 dp) | The strip is a rounded 48 dp filmstrip with a thin playhead and a real snap radius | 20 dp strip radius, 3 dp playhead (Gallery's pen weight), 84 dp total rail height for one-hand reach |
| `[DOCUMENTED]` `.../ScrubberDotView.java` and `.../ScrubberViewController.java:219–246` | Suggested/key moments are drawn as dots on the scrubber, with content descriptions and tap handling | Draw the measured suggestion on the rail and make its marker tappable; the panel row remains the explicit action |
| `[DOCUMENTED]` `jadx-src/.../photoeditor/fragments/editor3/TabContainerView.java:63–95` | The selected editor tab is scrolled to the centre with an animator and a shared-element transition, not left off-screen | `LumaToolRail` centres the selected tool; reduced motion scrolls without animation |
| `[DOCUMENTED]` `en-res.txt:11527–11529` (`a11y_mute_disabled`) | Silent videos explain that mute is disabled rather than presenting a dead switch | Sound panel disables the switch with “This clip has no audio track” |
| `[DOCUMENTED]` `en-res.txt:18463–18485` | Separate unsaved exit, keep editing, preview transport and timeline expansion actions | A clear exit decision and playback on the canvas; compact range controls |
| `[DOCUMENTED]` `en-res.txt:18711–18715` | Separately described start/end handles | Endpoint precision and a non-gesture time entry path |
| `[DOCUMENTED]` `en-res.txt:18729–18757` | Low-storage, saving, stabilization and trim-handle states | Preserve edits on failure, keep retry explicit; never promise an unsupported transformation |
| `[DOCUMENTED]` `en-res.txt:11441–11448,11855`; `jadx-src/sources/defpackage/awjo.java:20–26` | Photo discard/continue actions and a hold-original comparison hint | Comparison beside pixels and explicit interruption handling |
| `[DOCUMENTED]` `jadx-src/sources/com/google/android/apps/photos/varenyky/core/impl/VideoEditorActivity.java:40–75` | A distinct editor entry/lifecycle and shared-element transition setup | Keep editing as a child task preserving caller context |
| `[DOCUMENTED]` `.../varenyky/effects/crop/jni/NativeCropGestureTracker.java` | Dedicated drag start/update/end, zoom, ratio fitting, native allocation/deallocation APIs | Keep gesture state distinct from committed undo state; cancellation is rollback |
| `[INFERRED]` named Varenyky audio/text/crop resource families | Progressive tool-specific editing surfaces | Separate tool decisions instead of one permanent control column |

These resources establish vocabulary and capabilities, not current visibility, smoothness or exact
geometry. JNI declarations do not reveal the native crop algorithm. REA's local repository/skill was
inspected; no REA MCP/provider or built runtime was available in this session, so existing JADX and
resource artifacts supplied the static evidence.

## Video editor mechanisms adopted in this pass

The supplied 8.1 APK contains two video surfaces:

1. **Single-clip tools inside the photo editor** (`photoeditor/fragments/editor3`): Trim via
   `microvideo.stillexporter.beta.ScrubberView`, plus Mute, Stabilise, Speed, Crop/Rotate, Adjust and
   Filters. This is the closest reference for Gallery's child-task editor.
2. **The multi-clip video builder** (`varenyky`): timeline, music, text, templates, overlays, speed
   ranges and audio eraser. It establishes the vocabulary and the eventual direction, not a
   capability Gallery can ship without a decode/render/encode pipeline.

Gallery adopts the first surface's **interaction grammar**, not its tool list:

- The strip is the instrument. Playhead time and clip duration sit directly above it; the selected
  length is stated on the same line. A trim is read as a range, not typed into a form.
- Handles are physical: 16 dp bars with a 48 dp reachable area, a scrim outside the keep range and a
  bronze grip. Release snaps to the measured frame grid and commits one undo step.
- A measured suggestion is drawn where it applies: a bronze band across the suggested range and a
  tappable marker at its start. The row in the tool panel remains the explicit “Use” action.
- Tool tabs carry a dot when they hold a non-default decision (trimmed, muted, rotated). The dot has
  an accessibility state description, so the rail does not rely on colour.
- The selected tool is centred in the rail with reduced-motion support.
- Tapping the picture plays or pauses. The export sheet keeps the screen awake and asks the person
  to keep Gallery open, because the copy is written by this process.
- Frame export is a receipt: “Photo created”, the real file name, size, “View photo” and “Done”.
  The frame is decoded at the requested playhead (`OPTION_CLOSEST`), with a sync-frame fallback,
  so the printed time is the frame's time.
- Storage pressure is named with both numbers before saving; the save stays possible because the
  estimate is conservative.

### Capability inventory from the supplied APK

This is the full tool vocabulary the 8.1 video editor exposes, kept separate from what Gallery can
honestly write today.

| Google Photos tool | Evidence | Mechanism | Gallery status |
|---|---|---|---|
| Trim | `photos_varenyky_effects_*`; `microvideo.stillexporter.beta.ScrubberView` / `ScrubberViewController` | Drag in/out handles on a filmstrip; timestamp above; typed endpoints | **Shipped** as a keyframe-aligned stream copy |
| Mute | `photos_varenyky_effects_mute_title`; `editor3_a11y_mute_disabled` | Drop the audio track; disabled for silent clips | **Shipped**; silent clips explain the disabled switch |
| Export frame | `photos_varenyky_export_frame_*` | Save the playhead frame as a photo; “Photo created” receipt / “View photo” | **Shipped** with exact-playhead decode and receipt |
| Rotate | `photos_varenyky_effects_crop_rotate_label`; `crop_rotate_state_description` | Quarter turns, with the degree state announced | **Shipped** as a lossless container orientation hint |
| Mirror | `photos_varenyky_effects_crop_mirror_label` | Horizontal flip of pixels | Not shipped: needs decode → render → encode |
| Crop, Fit/Fill, Auto-crop | `photos_varenyky_effects_crop_title`; `fit_mode_*`; `crop_aspect_ratio_*` | Custom crop, aspect ratios, per-clip fit/fill | Not shipped: needs a render pipeline |
| Speed | `photos_varenyky_effects_speed_title`; `slowpoke_*` | Range selection and speed change | Not shipped: needs timestamp rewrite and audio handling |
| Filters | `photos_varenyky_effects_filter_*` (Alpaca, Amber, Aura, …) | LUT/filter carousel | Not shipped: needs render |
| Adjust | `photos_varenyky_effects_adjustment_*` | Brightness, contrast, highlights, shadows, warmth, tint, saturation, vignette, black/white point, skin tone, zoom | Not shipped: needs render |
| Enhance | `photos_varenyky_effects_adjustment_enhance_title` | Automatic measured correction | Not shipped: needs render + measurement |
| Stabilise | `photos_varenyky_effects_adjustment_stabilize_title` | Motion compensation | Not shipped: needs render |
| Music | `photos_varenyky_effects_add_music_title`; `audio_picker_*`; `music_*` | Add/replace/loop/fade/beat-match a track | Not shipped: needs audio mixing |
| Text | `photos_varenyky_effects_text_*` | Text boxes, fonts, colours, alignment, background | Not shipped: needs render |
| Templates | `photos_varenyky_effects_styles_title` | Multi-clip templates | Not shipped: needs a multi-clip timeline |
| Audio Eraser | `photos_varenyky_effects_audio_eraser_*` | Separate speech/music/wind/crowd and rebalance | Not shipped: needs a model and audio render |
| Multi-clip assembly | `photos_varenyky_multi_asset_*` | Add/replace clips, reorder, add music/text | Not shipped: a later timeline project |

Not adopted because the current stream-copy exporter cannot make it true: pixel crop, filters,
speed, stabilisation, music, text, audio eraser and multi-clip assembly. The plan for a real render
seam lives in `docs/superpowers/plans/2026-12-04-editor-code-first.md` §3.

## Visual reference: Google Photos 7.8 on the emulator

The supplied APK is 8.1, but the emulator's installed Photos is 7.8.0.697873850. On 5 December the
emulator was cold-booted with 4 GB RAM and an x86_64 Play Store image; a 3 s MP4 was pushed to
`/sdcard/Movies` and opened directly with
`am start -a android.intent.action.VIEW -d content://media/external/video/media/18 -t video/mp4 -p com.google.android.apps.photos`.
The viewer and editor were captured before any account or backup setup.

Evidence (screenshots in `.re/gallery-checks/`):

- `gphotos-7.8-video-viewer.png` — the video viewer: black stage, back/cast/overflow top bar,
  seek bar with `0:01 / 0:03` and speaker, then Share / Edit / Trash.
- `gphotos-7.8-video-editor.png` — the video editor: full black stage, `00:00 / 00:03` chip on
  the picture, rounded filmstrip with two white trim handles, circular tool carousel
  (Stabilize, Enhance, Export frame, Speed), then Video / Crop / Adjust tabs and a bottom
  Cancel / Save copy row.

Observed order, from the top of the screen down: **picture → time on the picture → trim strip →
tool actions → mode tabs → Cancel / Save copy**. There is no separate Trim mode: the strip is the
trim instrument. The editor has no top title bar; the picture owns the top of the screen.

| Observed Google Photos 7.8 | Gallery now | Decision |
|---|---|---|
| Near-black stage in both viewer and editor | `mediaStage` semantic role (`Night950`) behind video | **Adopted.** Video is emissive; a dark stage removes letterbox seams and makes the picture the only light source. Chrome stays the theme's own surface |
| Time chip sits on the picture, bottom centre | `VideoStageTime` chip on the media rect, 4 Hz, same position | **Adopted.** The strip header now states only what the copy keeps (`0:02.7 selected`) |
| The filmstrip is the trim instrument; no Trim tab | Filmstrip handles remain the primary trim; Trim tab carries only precision, reset and suggestion | **Kept, simplified.** The strip is always visible; the tab is not a separate mode you must find |
| Save copy at the bottom, disabled until edited | Save copy moved from the top bar to the strip header, lower half, disabled until edited | **Adopted in spirit.** It is now within thumb reach without adding a bottom bar; the top bar keeps close/undo/redo |
| Round tool wells in a carousel | Shared pill tool rail with state dots | **Kept.** One shared component for photo and video; the selected state, 48 dp targets and badge semantics are already measured and tested |
| Crop and Adjust tabs | Not offered; Frame/Orient are the lossless tools | **Deliberately not copied.** Stream copy cannot render pixel crop or adjustments; showing the tabs would be fake capability |
| Stabilize / Enhance / Speed | Not offered | **Deliberately not copied.** Same render/encode boundary; no live-looking dead controls |
| Cancel / Save copy bottom row | Top close + strip-header Save copy | **Partial.** The primary action moved down; the top close is Gallery's child-task grammar and preserves undo/redo room |

The visual pass also exposed a real interaction defect: a fast drag that started on a handle was
classified as a scrub, because Compose reports the drag-start position after touch slop. The handle
was only claimed if the finger was still within its 48 dp target when the slop was crossed. Gallery
now records the touch-down x before slop and decides the target from where the finger landed
(`VideoTimeline.downX`). On the emulator, a drag from the in handle then produced `Start 0:00.2`,
`0:02.7 selected`, the Trim badge and an enabled Save copy.

Still open after the comparison: the top bar still costs vertical space that Google's editor gives
to the picture; the tool rail is a tab rail rather than a carousel; and the render-dependent tools
remain absent. The first two are visual choices to revisit with the owner; the third is the render
seam in the plan.

## Capability boundary

Google documents trim, frame extraction, crop/rotate/mirror, adjustments, filters, stabilization,
speed, music and text, subject to device eligibility. Its newer editor also has a universal
multi-clip timeline and an adaptive canvas. Sources: [Android editing help](https://support.google.com/photos/answer/10729480?co=GENIE.Platform%3DAndroid&hl=en)
and [Google's editor announcement](https://blog.google/products-and-platforms/products/photos/new-video-editor-templates-custom-text/).

Gallery's current video exporter stream-copies tracks. It supports trim, mute, container rotation,
frame extraction and measured moment suggestions. Pixel crop, filters, speed, music mixing and text
require a decode/render/encode pipeline and output qualification. The interaction changes do not
pretend those capabilities exist. Photo rendering already supports its documented tools.

## Editor capability matrix

Status checked against main at `10a57567`. The [ledger](../development/verification-ledger.md)
records which journeys ran. The acceptance criteria below also cover untested paths.

| User goal | Gallery today | Next proof or implementation |
|---|---|---|
| Shorten a clip before sharing | `VideoTimeline` and `VideoTrimPlan` separate selection from keyframe limits. A handle hit-test fix and trim export were exercised on the AVD. | Choose a start between keyframes. Reopen the copy and compare its first visible frame and audio onset with the selection. Disclose any shift before saving. |
| Rotate, mute or take a still | `PlatformVideoExporter` can change orientation metadata or omit audio. Frame extraction saves a separate photo. | Verify silent clips explain unavailable mute, rotated copies play upright and View photo returns to the same edit. |
| Compare a photo or reuse adjustments | Photo Look, Adjust and `EditClipboard` operate on photo edits. | Exercise compare, undo, paste and Back after reopening a draft. A photo Look does not imply video filter support. |
| Leave or recover an interrupted save | The editor view models own receipts and cancellation. `EditorDraftWriter` orders changes and removals. | Block draft deletion, dismiss the receipt, then release deletion. Confirm it stays dismissed. Force deletion failure and retry without losing edits. |
| Cut exactly or change video pixels | Stream copy cannot render a crop, mirror or filter. | Route an unsupported cut to an encoder only after the same edit can be previewed. Test first and last frames, audio sync, rotation, color and cleanup on cancellation. |
| Add speed changes, music, text or multiple clips | These need timeline, mixing or compositing support. | Define timestamp mapping and track ownership before exposing controls. Keep existing single-clip saves working. |
| Use a Photos-specific enhancement | Reference resources alone cannot establish model availability or device eligibility. | Keep device-dependent AI outside the supported set until a local implementation and fallback are qualified. |

## Journey acceptance

| Route | Required behavior in this pass |
|---|---|
| Open, inspect, leave unchanged | Return without a discard prompt |
| Trim, mute, rotate, undo | Each action has its own history step; resetting trim preserves other decisions |
| Enter an out-of-range endpoint | Clamp that endpoint, retain the opposite endpoint |
| Interrupt a handle gesture | Restore the committed range without adding undo history |
| Cancel saving | Ask once while running; cleanup precedes exit; a completed copy keeps its receipt |
| Save successfully, view the result | Retain a real URI and a useful fallback if opening fails |
| Leave a successfully saved video | No false loss prompt; the saved recovery state is removed |
| Edit again after saving | Become unsaved and persist new recovery state |
| Save a frame | Receipt with the real name and URI; “View photo” opens it; failure keeps retry |
| Storage/write/removal failure | Stay in context with retryable feedback, never silently claim success |
| Long screenshot in Look | Bounded thumbnail memory; no per-tile main-thread filtering |

The earlier AVD pass demonstrated trim/save and a frame receipt. Large text, gesture smoothness,
storage pressure and process recovery still need separate checks.

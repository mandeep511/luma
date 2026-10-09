# Gallery research: viewer, crop and editor

Research date: 7 October 2026. Scope: single-item viewing, compare, crop, adjustments, privacy, reversible edits and video. Everything described under proposals is a design recommendation, not a benchmark or a claim that an implementation already exists.

## What the evidence changes

The highest-value innovation is trustworthy continuity: the photo stays where the fingers put it, the edit stays editable, the exported pixels match the preview, and the original remains safe. Cosmetic novelty alone will not solve the reported failures.

| Reported friction | Evidence | Product consequence |
|---|---|---|
| Viewer refresh can flash and reset an already-zoomed photo | Fossify Gallery issue 1101, July 2026 [S1] | Bind image identity and transform state independently from refreshed folder/pager data. Never remount the active viewer because siblings finished loading. |
| Crop handles compete with straighten controls | Signal Android issue 12525 [S2] | Reserve separate image and control hit regions, including inset, landscape, large text and one-handed states. Thin visual handles still need generous invisible targets. |
| Users disagree about saving copies, overwriting and preserving originals | Reddit reports [S3, S4] and Samsung/Android community reports [S5, S6] | Offer reversible in-app edits, explicitly labeled export copy, and a separate advanced replace-file action. Never label three different persistence semantics simply Save. |
| Blurry crop preview makes precise edits hard | Reddit moon-crop complaint [S7], krop issue 9 [S8] | Resolve visible high-detail tiles during manipulation. Detail sharpening must never be passed off as the actual image. |
| Users lose HDR after edits | ImageToolbox issue 1124 [S9] | Treat HDR preservation as an acceptance requirement and disclose any intentional SDR conversion before export. |
| Removing offline or automatic editing breaks trusted workflows | Samsung Members auto-straighten removal [S10], offline eraser thread [S11] | Keep deterministic offline crop/straighten/markup available even when AI is disabled, models missing or connectivity unavailable. |

Community reports are individual observations, not estimates of how prevalent a problem is. Some are historical; they expose durable failure patterns rather than prove current product behavior.

## The viewer: a photograph first, tools when wanted

**Resting state.** Image on a quiet neutral canvas. A compact bottom rail exposes Share, Edit, Favorite and More; back and date live at the top. The date is tappable for metadata rather than occupying a permanent details panel. Single tap hides chrome. Default opening does not silently crop an image to fill the display. Use the actual source aspect ratio.

**Continuity.** Open from the grid using the exact thumbnail bounds, then promote detail without changing composition. Dismiss by downward drag only at fit scale; image follows the finger while the originating grid location returns behind it. Cancelled dismissal returns to the same scale and location. A deleted/filtered origin returns to the nearest stable neighbor. Reduced-motion uses a brief fade and no scaling sweep.

**Gesture arbitration.** Pinch preserves the image coordinate under the two-finger centroid. Double tap targets that tapped detail and toggles a useful detail scale; a visible Fit action is an alternative. While zoomed, one-finger drag pans; paging activates only after the pan reaches its edge and additional deliberate outward movement crosses a measured threshold. No fling accidentally changes photos while someone studies a face. Zoom and pan survive data refresh, temporary sheet opening, screen rotation and return from another app. Horizontal photo paging remains an explicit accessible action too.

**Progressive detail.** Show the existing thumbnail immediately, then a screen-resolution decode, then detail tiles for the viewport. Avoid visible contrast jumps while promoting SDR previews into HDR. A small unobtrusive loading indicator appears only if detail takes long enough to be noticeable. A failed tile never blanks the already-visible preview.

**Related strip.** Swipe upward a little to expose a short contextual filmstrip, upward further for details. Burst/similar-shot groups get a Compare affordance only when confidently available. The normal viewer never shows permanent face boxes, AI chat, object labels and a thumbnail strip together.

**Compare that helps a decision.** Start with two chosen shots, matched by actual capture times. Synchronized zoom/pan allows eye sharpness, blink and expression comparison; matching by normalized coordinates works for nearly identical framing, optional detected-subject alignment helps changed framing. On phones use a draggable before/after divider or tap/hold A/B switch; landscape/tablets allow side-by-side. Mark Keep without deleting anything. Review remaining candidates separately. Detector confidence and sharpness should be optional explanations, never automatic taste judgments. Face alignment must be opt-in if face processing is off.

**Image and video states.** RAW+JPEG may appear as a visually unified pair with formats inside details, but never assume matching names alone mean a pair. RAW viewing can use its embedded preview, labeled as such when applicable; real RAW development is a later specialized pipeline. Unsupported formats explain what can be opened externally. Animated GIF/WebP and motion photos need explicit play/pause and reduced-motion controls. Motion-photo parsing is format-specific and requires validation, not just a video badge. Video has a compact play/pause control, duration and scrubbing rail; mute state is obvious and remembered by user preference. Do not autoplay every adjacent clip or keep multiple decoders alive.

## Crop studio: the frame is an instrument

Entering Edit reveals three primary modes: Frame, Adjust and Markup. AI suggestions live inside the relevant mode rather than occupying a fourth persistent toolbar. Initial state shows the entire photograph and the current reversible edit, never silently returns to the original or commits an auto enhancement.

### Frame controls

A bottom ratio row offers Free, Original, 1:1, 4:3, 3:2, 16:9 and a More sheet with custom ratios and output dimensions. Selected ratio is clearly active and includes an orientation swap. Show only a handful of ratios at once; custom presets can be pinned. Human labels such as Wallpaper accompany technical dimensions where useful.

Use one understandable default interaction: handles resize the frame; dragging inside repositions the photograph beneath it; pinch scales the photograph. A locked ratio constrains handle geometry. Selecting another ratio keeps the current crop center and as much content as possible, with a short interruptible transition. Never take the opportunity to apply AI framing automatically. Free mode exposes independent edges. Display a rule-of-thirds grid only during manipulation or when explicitly pinned.

**Precision without clutter.** Straighten appears as a separate fine dial with a degree readout. A subtle tolerance near zero gives optional haptic feedback but must not trap the dial. Tapping the degree value permits numeric input; accessibility exposes increment/decrement actions. Rotate 90 degrees and flip live next to the dial, not under the crop handles. Perspective has its own submode, four-corner handles and a reversible Fit bounds switch; its image content always stays within a reserved manipulation region above controls.

**Context-aware assistance.** One small Suggest frame button can offer three previews: Keep everyone, Subject and Composition. YOLO-like detectors can avoid cutting known people or important objects; saliency/composition scoring may improve suggestions but requires separate evaluation. Group inclusion is a geometric constraint, not a promise of beauty. Horizon estimation and document corners require suitable detectors, not generic embeddings. Tap preview to apply; Undo restores the exact previous frame. Suggestions explain a useful reason such as Keeps all four people. Confidence too low means no suggestion rather than a generic fake enhancement.

**Output intelligence.** Wallpaper preview accounts for display aspect ratio and optionally home-screen clock/icon safe zones. A small warning indicates actual exported pixel size when a tight crop risks poor print quality. Crop for share presets show how common target ratios cut the image; never hardcode volatile service rules without updating them. Smart frame batch copying uses normalized geometry only for similarly framed images, otherwise requests review.

**Crop versus expansion.** Extending beyond source bounds is a separate Generate extension action with clear generated-region preview. Deterministic crop never triggers generative fill. An offline unavailable model leaves every ordinary crop control usable. Generated expansion is a version with provenance, not an invisible alteration to the source.

### Adjustments and markup

Start Adjust with light, color and detail groups. A slider appears for the chosen parameter, with its neutral point marked and the image using nearly the entire remaining area. Press-and-hold Preview original temporarily compares; release returns. A labeled Compare control provides the same function for switch access or screen readers. Reset current adjustment is distinct from Reset all; all reset actions are undoable.

Avoid dozens of filters. A few restrained looks can be user-pinnable; a real-time intensity slider prevents a one-size preset from flattening the photo. Copy edits previews the target group and lets users exclude crop, local masks or HDR conversion. A parameter graph, rather than intermediate JPEG files, prevents repeated recompression.

Markup prioritizes pen, highlight, arrow, text and solid redaction. Recently used tools appear first, optional extras inside a sheet. Place controls clear of drawing area; support stylus pressure only where it improves the chosen tool. Text remains editable until export. OCR offers Copy text and document extraction without opening a chatbot. Detected URLs or dates appear only on explicit text selection; no surprising navigation.

## AI that earns its place

| Context | Useful assistance | Required beyond generic embeddings/detection | Safeguard and placement |
|---|---|---|---|
| Share a screenshot or document | Suggest masking email, phone, QR, account fields and faces | OCR, entity heuristics, optional barcode detector; faces detector | Share sheet Protect details row. User reviews every proposed mask; result is flattened and metadata sanitized. |
| Frame a group photo | Keep every visible face inside chosen ratio | Face/person detection, optional face landmarks | Crop suggestion previews only; allow exclude selected subject. |
| Pick a burst | Rank sharpness and possible closed eyes, align comparisons | Blur metric, landmarks/eye-state classifier; optional embeddings for grouping | Show candidates and reasons; never discard photos automatically. |
| Read a receipt, notes or whiteboard | Perspective correction, OCR, copy selected paragraphs | Document corner detector, OCR, optional translation | Contextual Extract action; original remains available. |
| Mark one object or garment | Subject mask, background cleanup, export cutout | Segmentation model, not bounding-box YOLO alone | Long press + visible Select subject alternative; edges review at detail zoom. |
| Apply a look across vacation shots | Reuse approved adjustments; optionally normalize exposure per image | Image statistics; advanced local processing optional | Batch sheet with representative previews and undo per item. |
| Protect bystanders in a video | Face blur with track review | Detection + tracking + mask/keyframe propagation | Later release: manual correction and gaps surfaced; never claim guaranteed anonymity. |

Privacy export must be deliberately different from reversible in-app edits. A crop may hide sensitive pixels while retaining them in an original, preview or edit recipe. A redacted share copy must omit source pixels outside the crop, edit history, alternate previews, original attachments, location and unwanted metadata. Solid masks are the default for secrets; cosmetic blur is not a secrecy guarantee. The private original remains separate and is never attached alongside the result. Validate exported files with a re-open check and metadata inspection.

## Persistence and failure semantics

1. **Done** commits a reversible recipe to the app library, keeping original bytes. The app renders this version consistently in grid/viewer. Other applications continue seeing the original unless an exported derivative exists; explain this once clearly.
2. **Export copy** makes a normal image/video other apps can read. Destination and format are visible, defaulting to a user-chosen folder. Link derivative and source internally; optionally stack them visually to avoid double-grid clutter.
3. **Replace file** is an advanced explicit action requiring Android write approval where applicable, an adequate backup policy, and a clear irreversible warning if original recovery cannot be guaranteed. Do not imply MediaStore alone provides our edit history.

Reversible recipes reference a stable source identity plus version/fingerprint so externally modified files cannot be edited against stale geometry. App uninstall removes private edit history unless it has been exported/backed up; this is a real product limitation to communicate. Never promise perpetual restoration from a tiny recipe alone when the source has been deleted.

Long export displays stages, cancel and destination. Write into a pending/temp output, finalize only after success and re-query the resulting item. Cancel/failure cleans incomplete output and retains the recipe. Insufficient space explains required space and offers a different destination; denied access returns to review with edits intact. Unsupported HDR encoding offers Preserve original / Export SDR choices rather than silently degrading. Background job restarts are idempotent, preventing duplicate copies.

Trash uses Android MediaStore trash/write permission flows where supported. UI can optimistically dim an item but should only remove it after confirmed success. Show Undo and a durable Trash destination; Undo failures remain visible when media is offline or permission changed. Batch actions report exact succeeded/failed counts and allow retry of failed items. Permanent deletion is distinct from Move to trash. Undo duration respects accessibility timing and is not the only route to restoration.

## Engineering requirements and honest feasibility

- Native Android image pipeline with measured gesture and frame-time budgets. At 120 Hz each frame is approximately 8.33 ms; at 60 Hz approximately 16.67 ms. No image decode, OCR, inference, metadata scan or export on the main thread. These are budgets, not achieved claims.
- 12-megapixel RGBA pixels alone consume about 48 MB; a 200-megapixel full RGBA decode about 800 MB before extra buffers. Never promise constant small memory while decoding everything at full resolution. Use size-aware previews and viewport tiles; Android BitmapRegionDecoder supports repeated regional decode [S12]. Format support and HDR gain-map handling of a tiled implementation must be verified independently.
- Keep the active page and at most bounded adjacent previews; release previous video surfaces, decoder and pixel buffers. Predictive prefetch depends on swipe direction and actual available memory, cancels stale work and yields to the active viewport.
- Store geometry and adjustment parameters in a small operation graph. GPU preview uses bounded resolution; final export renders from original through the same mathematically defined operations. Exporting very large HDR images may need a streaming/tiled codec path; a fast preview is not proof that full export will fit memory.
- Cache keys include source URI/fingerprint, orientation, requested sample, colorspace, HDR policy and recipe version. Crop transforms work in oriented source coordinates; rotation, EXIF mirroring and gain-map coordinates are test fixtures.
- Android basic bitmap rotation/crop/scale can preserve Ultra HDR gain maps; filters, stickers and other pixel modifications may require corresponding gain-map changes [S13]. HDR UI brightness, image promotion, masks and export all require physical-device checks.
- Media3 Transformer is a candidate for trim, rotate/crop and export [S14]. Its capabilities depend on device codecs; HDR editing and encoding are not universally available. Read actual format/capability documentation [S15], expose fallback choices, and avoid promising arbitrary lossless cuts.
- OCR can be bundled for instant/offline readiness or downloaded to reduce initial install size [S16]. Non-Google-Play devices require an explicit supported path. Avoid a first-use silent dependency download when user expects instant copy.
- Telephoto is a useful Compose media/zoom implementation candidate [S17], not a performance guarantee. Audit dependency licensing, format handling, accessibility, gesture arbitration and large-image behavior before adopting.

## Priority and verification

**P0:** stable viewer gestures and return position; screen-to-detail decode; reversible crop/straighten/rotate; explicitly labeled export; Android trash flow; metadata-aware share; accessibility and reduced motion; HDR crop/rotate preservation; low-memory/cancel/process-death correctness.

**P1:** compare bursts and synchronized detail; OCR/corner correction; reviewable private share; smart crop suggestions; batch adjustment copy; video trim and tested HDR fallbacks; RAW preview and explicit pair handling.

**P2:** object segmentation, generative fill/erase, tracked video redaction, professional RAW development and advanced local HDR adjustments. These must not delay the fast trustworthy basic gallery.

Acceptance fixtures include 200 MP photo, giant panorama, EXIF mirrored portrait, corrupted input, transparent PNG, SD card removal, permission revoked mid-edit, rotated/folded device, very large font, TalkBack, high-HDR image, low-memory pressure, app process death during export and outside-app source replacement. Measure input-to-visible-response, jank, tile latency, peak heap, sustained thermal state and export fidelity on at least low/mid/high-end devices. A functional boundary case is more valuable than a decorative animation benchmark.

## Sources

[S1] https://github.com/FossifyOrg/Gallery/issues/1101 — viewer zoom reset after delayed refresh.
[S2] https://github.com/signalapp/Signal-Android/issues/12525 — crop handle/control hit-region conflict.
[S3] https://www.reddit.com/r/GooglePixel/comments/1h9tftd — unwanted save-as-copy workflow.
[S4] https://www.reddit.com/r/GalaxyS22/comments/1374xxz — cropped original pixels retained unexpectedly.
[S5] https://us.community.samsung.com/t5/Samsung-Apps-and-Services/Gallery-App-Save-as-Copy/td-p/2914157 — original versus copy confusion.
[S6] https://discuss.grapheneos.org/d/5164-reverse-a-croppededited-photo-to-original — edit-copy destination/revert confusion.
[S7] https://www.reddit.com/r/GooglePixel/comments/1nbis3j/what_the_hell_happened_to_photo_editor/ — crop detail preview complaint.
[S8] https://github.com/avito-tech/krop/issues/9 — large-image blurry crop preview.
[S9] https://github.com/T8RIN/ImageToolbox/issues/1124 — edit pipeline loses HDR.
[S10] https://r2.community.samsung.com/t5/Galaxy-Gallery/Auto-Crop-Straighten-feature-removed-in-Photo-editor-OneUI6/td-p/15326602 — useful auto tool removal.
[S11] https://r2.community.samsung.com/t5/Galaxy-S/Offline-eraser-is-gone/td-p/22473019/page/2 — offline editing availability.
[S12] https://developer.android.com/reference/android/graphics/BitmapRegionDecoder — official regional decode API.
[S13] https://developer.android.com/media/grow/ultra-hdr/edit — official gain-map edit preservation rules.
[S14] https://developer.android.com/media/media3/transformer — official editing pipeline.
[S15] https://developer.android.com/media/media3/transformer/supported-formats — actual input/output/HDR constraints.
[S16] https://developers.google.com/ml-kit/vision/text-recognition/v2/android — OCR integration and installation modes.
[S17] https://github.com/saket/telephoto — Compose media experience building blocks.

# Text selection in the viewer

## 1. What it does
Long-press a word on a still that has a committed OCR read: the word under the finger is selected,
the photo does not lift or dim, and a compact bar offers Copy, Search and Close. Dragging while the
finger is still down extends the range by word. Double-tap the selected words to widen by one step,
word → line → paragraph. Tap inside the selection to hold it; tap anywhere else to dismiss.

The overlay never runs OCR, never invents boxes and never shows a percentage. Word geometry is
derived from the recogniser's own CTC steps (see [ml.md](ml.md)); a photo whose read has no usable
words is selected by line, and a photo with no read has no affordance at all.

Research decision: [ocr-2026-11-16.md](../research/models/ocr-2026-11-16.md).

## 2. Entry points
| API | File |
|---|---|
| Long-press on the photo | `ViewerContent.kt` → `ViewerPage` long-press detector → `TextSelectionController.beginAt` |
| **Details › Text › Select text**, **More › Select text** | `details/DetailsSheet.kt`, `ViewerContent.kt`; only shown when word/line boxes exist |
| TalkBack **Select text in this photo** | custom action on the photo node, only when boxes exist |
| `ViewerTextSource.observe(item)` (committed row only) | `text/ViewerTextSource.kt`, backed by `MediaDetailsRepository.observeText` |
| `TextSelectionController`, `TextUi`, `TextPresence`, `TextFailure` | `text/TextSelectionController.kt` |
| `TextGeometry`, `TextWord`, `LineWords`, `TextHit` | `text/TextGeometry.kt` |
| `TextSelection`, `TextUnit`, `TextBlocks`, `TextSpan` | `text/TextSelection.kt` |
| `TextSelectionOverlay`, `TextSelectionNotice` | `text/TextSelectionOverlay.kt` |

## 3. How it works
```
PP-OCRv6 det → line crops → CTC
  → OcrCtc.decode: (token, step, probability) per emitted token     [no new model]
  → OcrWordBoxes.build: bucket on the space token, map step span through the line quad,
                        mean token probability per word
  → OcrResultLines (durable :ml store, format marker -2, old blobs still readable)
  → Wire v9 OCR page (words appended per line; a page word budget drops geometry, never the page)
  → media_text.lines (OcrLineCodec v2; old `n|…` rows decode without words)
  → DetailsDao.observeOcr (current revision join)
  → MediaDetailsRepository.observeText   ← one indexed row per settled page, never OCR
  → TextSelectionController.follow: TextPresence.Ready(lines, words)
  → long-press: TextGeometry.hit → TextUi.Lines(selection)
  → TextSelectionOverlay: draw only, mapped through the live fit/zoom transform
```
- **Word boxes are derived, not detector-native.** A token at timestep `s` of `S` maps to
  `s/S × (recWidth/content)` of the line, then through the line's quad (TL, TR, BR, BL). The
  character range is exact (`OcrWord.start/end` index the line text); the box is an estimate of the
  pixels. It follows rotation and perspective instead of pretending the line is axis-aligned.
- **The confidence gate is 0.40.** Token probabilities are softmax values over 18 710 classes, not
  calibrated scores; below a mean of 0.40 the model is closer to uncertainty than to a committed
  glyph. A rejected word is a gap, never widened into a neighbour. Confidence is never displayed.
- **Legacy rows stay honest.** A line whose stored `words` list is empty (read before this change)
  is selectable as a whole line. A line whose words all fail the gate is not selectable at all, so a
  long-press there falls through to the subject cutout.
- **Blocks** are contiguous runs of lines with at most 0.9 line-heights of vertical gap and at least
  25 % horizontal overlap of the narrower line. The producer's reading order is kept; nothing is
  re-ordered behind its back.
- **Geometry is mapped per frame** with `CutoutGeometry.screenRect`, the same helper the cutout
  contour uses, from the same fit rect and `ViewerZoomState`. Rotation, pinch and pan cannot drift
  the boxes.

## 4. Gesture map
Before this change the page's long-press was cutout-only. After, it is arbitrated by what is under
the finger. Everything else is untouched.

| Gesture | Before | After |
|---|---|---|
| Tap | toggle chrome | selection open: inside holds, outside dismisses; otherwise toggle chrome |
| Double-tap | zoom about the point | selection open **on the selected words**: widen word → line → paragraph; everywhere else: zoom |
| Long-press | subject cutout prompt | on a selectable word: select the word, then drag extends by word; elsewhere: subject cutout (unchanged) |
| Pinch | zoom | unchanged (overlay is draw-only) |
| Pan (zoomed) | pan | unchanged |
| Swipe down | drag to dismiss | unchanged; the selection closes as the dismiss starts, so boxes never trail the moving photo |
| Swipe horizontally | page | unchanged; a page drag closes the selection |
| Handle drag | line handles | 48dp handles move one end by word (or by line in a line/paragraph selection) |

The overlay's only pointer surfaces are the two 48dp handles and the bottom bar; the canvas is a
draw layer, so pinch, pan and double-tap reach the pager page that owns them.

## 5. Feedback
| Moment | Signal |
|---|---|
| Word taken / granularity widened | one `LumaHapticEvent.Detent` (`SEGMENT_TICK` on API 34+, clock tick below); the same tick the cutout gives when a mask lands |
| Dragging across words | none — the highlight is the feedback; no tick per frame or per word |
| Copy succeeded | `Confirm` haptic + the Copy button becomes **Copied** with a check for **1 400 ms** (three 240 ms carries; long enough to read once, short enough for a second copy) |
| Copy failed / nothing to copy | the same button says **Couldn't copy** / **Nothing to copy** for 1 400 ms |
| Selection treatment | accent fill (24 %) under a dark halo (3.2dp, canvas 55 %) under a light edge (1.2dp, content 92 %): the two strokes always contrast with each other, so it survives a white document and a night sky. Handles keep the cutout's canvas disc + accent ring |
| Entrance | none. The selection is the feedback; no spring, no dim, no lift |
| Confirmation surface | the button that committed the action. No snackbar, full-width bar or toast covers the words |

While a selection is up, the viewer's top and bottom chrome (date, Back, actions) and both scrims
are hidden: the selection bar is the only chrome, so the words and the photo own the screen. Back
and the bar's Close both dismiss the selection first, then the viewer.

`COPY_CONFIRM_MS = 1_400` is a display hold, not a motion token; it is local to
`TextSelectionOverlay`.

## 6. Copy and metadata
- `ClipData.newPlainText(label, text)` with `label = "Text from <display name>"`.
- `ClipDescription.extras` carries `app.luma.text.sourceUri` (the media's content URI),
  `.mediaId`, `.revision` and `.lines` (selected line count). Extras are not guaranteed to reach
  every paste target; the label always survives.
- On API 33+, `ClipDescription.EXTRA_IS_SENSITIVE` is set when the copied text looks like a card
  number, email or phone number (`ocrTextFacts`), so a clipboard preview can mask it. That is a
  hint, not a promise that the rest is safe.
- Text is the exact committed characters: a word span keeps the original spacing inside the line,
  whole lines are `trimEnd`ed, lines are joined with `\n`. Empty selection or blank text writes
  nothing and says **Nothing to copy**.
- Copy failure (clipboard unavailable or a security exception) says **Couldn't copy**; it is never
  reported as success.

## 7. Fallbacks (no dead controls, no fake affordance)
| State | What the viewer does |
|---|---|
| No committed read | no More row, no Details chip, no TalkBack action, no long-press text target; the Details text section already says nothing was read |
| Read exists, no line boxes (legacy) | same: nothing is offered; opening it from another path says "Text was read before line positions were stored. Read this photo again to select text." |
| Read exists, lines but no word geometry (legacy) | long-press selects the whole line, never guessed words |
| All words below 0.40 | the line is not a target; long-press falls through to the cutout |
| Read found nothing (`NoText`) | no affordance |
| Video | no text affordance; the overlay refuses with "Videos don't have selectable text." |
| Devanagari / handwriting | PP-OCRv6 covers Latin/CJK only, so a Devanagari-only page usually yields no usable lines (and any low-confidence Latin garbage is filtered by the 0.40 gate), so **no affordance** appears; the UI does not claim the photo has no text. A second recognition head is the planned fix (survey §6.3), outside this branch |

## 8. Accessibility
- The drawing canvas is one semantics node whose `text` is the selected committed text, so TalkBack
  reads the words as text (not as a picture of words). `stateDescription` is the same readout the
  bar shows ("Word selected · double-tap to widen", "3 lines selected · double-tap to widen").
- Custom actions on that node: **Copy**, **Search**, **Select all text**, **Select the whole line**
  / **Select the paragraph**, **Select the previous line**, **Select the next line**, **Close text
  selection**. The toolbar buttons are separate labelled nodes; the Copy button announces its
  result through a polite live region.
- The photo itself offers **Select text in this photo** only while a committed read with boxes
  exists. No photo gets a hidden interactive layer it cannot read.
- Handles are 48dp touch targets with no semantics node (the custom actions are the screen-reader
  path). Toolbar actions use `widthIn(min = 64.dp)` and one-line labels, never fixed widths, so a
  2.0 font scale and RTL still lay out.
- One deliberate limitation: TalkBack can step by line, not by word, because words are not separate
  nodes (they have no view geometry). The text of the line is read, and copying is available at
  line and paragraph granularity.

## 9. Performance
- One indexed OCR row read per settled photo, off the main thread (`observeText` on IO). Word
  layout is a bounded filter over at most 64×64 boxes; the read is cancelled on the next page.
- Opening the overlay runs no query if the presence read is already current.
- Draw is one box per line plus one per selected line, plus two handles; no allocation per frame
  (`FloatArray` scratch). Selection changes recompose once per word change, never per pointer hex.
- No OCR, no decode, no model call at open time.

## 10. Decisions and why
- **Derived word boxes over a new model:** the CTC already emits the step and probability; ~20
  lines of Kotlin closes the gap without a download, a second producer or a schema version. The
  geometry is labelled derived in the docs and tests, and a degenerate box falls back to the line.
- **Store words in the existing `media_text.lines` TEXT column:** a new table would add a join for
  no query need. The codec is marked (`v2|`) so old rows keep decoding; no DB version moves.
- **One row read, not the details sheet:** the long-press must answer in the gesture frame, and the
  details sheet also loads provenance, faces, edits and collections. `observeText` is the narrow
  seam; `ViewerTextSource` is the feature-facing contract.
- **Gesture lives in the viewer page, not the overlay:** the page already owns tap, double-tap,
  long-press, pinch, pan and dismiss. The overlay is draw-only, so none of those are taken.
- **Confidence is a gate, not a number:** a percentage would imply calibration the head does not
  report.
- **No word-level TalkBack nodes:** positioning text semantics per word would need layout on every
  zoom frame. One text node with line stepping and the full text is the honest trade.

## 11. Wiring
- `MediaDetailsRepository.observeText(id)` → `CatalogMediaDetailsRepository` (one `DetailsDao.observeOcr`).
- `CommittedText` (`core.model`), `OcrWord` on `OcrLine`, `OcrResultLine.words`, `OcrLineCodec` v2.
- `OcrCtc.Result` carries `tokenSteps` / `tokenProbabilities`; `OcrWordBoxes` builds them.
- `Wire.VERSION = 10` (9 added the OCR page's per-line word count and the 20 000-word page
  budget; 10 adds the cutout's `Hint.MatteLikely` control value on the same integrated branch).
- `ViewerViewModel` injects `ViewerTextSource` (`RepositoryViewerTextSource`); `ViewerNavigation`
  passes `textSource` to `ViewerContent`.
- No Room schema change, no new column, no vector-space change.

## 12. Gotchas / TODO
- Existing OCR rows predate word geometry. They stay line-level until the read is redone; this
  branch does not queue a re-read, because OCR is consent/settings-gated and queued work is not an
  instant action.
- **Devanagari is not supported by PP-OCRv6** (zh, zh-Hant, en, ja + Latin-script only). Photos
  whose only text is Devanagari or handwriting produce no lines, so no affordance appears. The
  planned `devanagari_PP-OCRv5_mobile_rec` second head belongs to a separate model change.
- Derived word boxes are an estimate: a 100-photo gate should measure the miss distance
  (survey §7 trigger: >0.5 em on >10 % of words promotes ML Kit). Not measured here.
- Mixed-script lines are best effort; word order follows the recogniser's token order (LTR).
- **UNVERIFIED on device** (no device attached): real long-press timing and drag feel, haptics,
  clipboard extras reaching a paste target, TalkBack announcements, 2.0 font scale, RTL and
  Devanagari-only photos. Unit/Compose tests cover geometry, selection state and the overlay node.

## 13. Tests
| Test | Covers |
|---|---|
| `core/model/OcrLineCodecTest` | v2 word round-trip, old `n|…` rows, malformed word range |
| `core/ml/models/ocr/OcrCtcTest` | token steps/probabilities survive decode |
| `core/ml/models/ocr/OcrWordBoxesTest` | space bucketing, step→x mapping, right padding, punctuation, degenerate quad |
| `core/ml/ledger/OcrPageAssemblyTest` | durable blob round-trip with words; pre-word blob still decodes |
| `core/ml/wire/OcrPageWireTest` | wire v9 word round-trip and empty words |
| `core/data/OcrIngestionTest` | words persist to `media_text.lines` and replay is idempotent |
| `feature/viewer/TextGeometryTest` | confidence gate, legacy line, strict vs drag hit, letterbox mapping, paragraphs, spans |
| `feature/viewer/TextSelectionControllerTest` | presence states, word under finger, drag by word, widen steps, tap hold/dismiss, legacy line, low confidence, menu open, line stepping, video, copy/query caps |
| `feature/viewer/CutoutOverlayTest` | overlay semantics node, readout, Copy → Copied button, Search |

Run:
```
.\gradlew.bat :core:ml:testDebugUnitTest --tests "*Ocr*"
.\gradlew.bat :core:model:test --tests "*OcrLineCodec*"
.\gradlew.bat :feature:viewer:testDebugUnitTest --tests "*Text*" --tests "*CutoutOverlay*"
```

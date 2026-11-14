# Text selection in the viewer

## 1. What it does
Shows the committed OCR line boxes on the photo and lets the user select lines, copy them, or send
them to Luma search. Word-level selection is deliberately out of scope (experiment-gated). The
overlay never runs OCR, never invents boxes, and never dims the photo.

## 2. Entry points
| API | File |
|---|---|
| **Details › Text › Select text**, **More › Select text** | `details/DetailsSheet.kt`, `ViewerContent.kt` |
| `DetailsActions.selectText(id)`, `detailsActions.textSelectionRequests()` | `details/DetailsActions.kt` |
| `TextSelectionController`, `TextUi`, `TextFailure` | `feature/viewer/.../text/TextSelectionController.kt` |
| `TextSelectionOverlay` (boxes, handles, toolbar, fallbacks) | `feature/viewer/.../text/TextSelectionOverlay.kt` |
| `TextLine`, `MediaDetails.textLines` | `details/MediaDetails.kt` |
| `ViewerDestination.SearchText(query)` | `ViewerContract.kt`; mapped in `:app` `LumaNavDisplay.kt` to `SearchQueryRoute` |

## 3. How it works
```
committed OCR (:ml OcrUpdate.lines)
  → MlResultsBridge.writeOcr → media_text.lines (OcrLineCodec)
  → DetailsDao.observeOcr (current revision join)
  → CatalogMediaDetailsRepository.ocrLines → DetailsMapper → MediaDetails.textLines
  → TextSelectionController.open(item, detailsSource) — only while the overlay is open
  → TextUi.Lines(first..last) → TextSelectionOverlay
```
- Boxes are normalized to the **displayed** image, exactly like `OcrLine`s from `:ml`: the OCR
  engine decodes with EXIF orientation applied, and the viewer’s fit rect uses the oriented size.
  A box therefore maps with one affine step and cannot drift under rotation.
- `OcrLineCodec` is a length-prefixed compact string (line text may contain any delimiter),
  stored in `media_text.lines`. Schema v6 adds the column; migration 5→6 gives existing rows `''`.
- The catalog join only accepts the current `media.revision`, so a changed file never shows the
  previous contents’ boxes.
- `TextUi.Lines` starts with **all** lines selected (useful default), and a tap narrows to one line.
  The two handles extend/shrink the inclusive line range.
- Boxes and handles are drawn every frame from the live fit + zoom transform; the controller keeps
  no pixel geometry. Handle touch targets are 48dp; the visible dot is small. Both themes use
  `LumaTheme.colors` (accent for selected, content at low alpha for unselected).
- Copy joins the selected lines with `\n`. Search opens `SearchQueryRoute` with that text; the
  viewer closes the overlay first. There is no translate action in this pass.

## 4. Fallbacks (no dead controls)
| State | Copy |
|---|---|
| Video | “Videos don’t have selectable text.” |
| No committed read | “No read text is stored for this photo yet.” |
| Text exists but no boxes (legacy row) | “Text was read before line positions were stored. Read this photo again to select lines.” |
| No text found / unreadable | “No text in this photo.” / out-of-scope copy |
| OCR setting off or model missing | no text is produced; the overlay shows the stored-read fallback rather than a guessed line |

The affordance is hidden for video (More row), and the overlay explains every empty state.

## 5. Performance & accessibility
- Reading the details source starts only on open and is cancelled on close. It emits one snapshot.
- The overlay maps boxes in draw, no allocation per line; the range change is a single immutable
  copy. No per-frame recomposition.
- The canvas is one accessibility node named “Selected text” with custom actions **Copy selected
  text** and **Search selected text**; the toolbar buttons carry labels, the line count is announced
  as text. RTL is handled by Compose layout; boxes are symmetric.
- Font scale 2.0: toolbar actions use `widthIn(min=…)`, never fixed widths; labels are one line
  with content descriptions.

## 6. Decisions & why
- **Line-level only:** the camera/OCR pipeline produces line boxes (paragraph reconstruction is not
  reliable on phone screenshots). Words would require per-word CTC alignment and are experiment-gated.
- **No on-demand OCR:** the overlay is an evidence view. Missing evidence is stated; a fresh OCR run
  from a selection overlay would be surprising and expensive.
- **`lines` column, not a new table:** one row per photo, bounded text, same invalidation as
  `media_text`; a table would add joins without a query need.
- **Two entry points:** the Text section is the deliberate, discoverable one; More is a fast path.
  Long-press is reserved for the cutout, so it cannot fight the text overlay.

## 7. Wiring
- DB version 6 + `Migrations.MIGRATION_5_6`; schema `core/database/schemas/.../6.json` is committed.
- `MediaTextEntity.lines`, `OcrDetailsRow.lines`, `core.model.MediaDetails.ocrLines`.
- `:app` maps `ViewerDestination.SearchText` to `SearchQueryRoute(query)`.

## 8. Gotchas / TODO
- Legacy OCR rows show `NoBoxes` until re-read; there is no re-read action from the overlay because
  OCR is consent/settings-gated and queued work is not an instant action. A future “Read text now”
  should queue `IndexSpace.Text` for this revision and report queue truth, not completion.
- Word-level selection, translate, share-redaction and document tools remain gated.
- Needs device validation: real screenshot/scan text, RTL screenshots, 2.0 font scale, TalkBack.
- A line’s box may be split across two visual lines by the OCR engine; selection follows the
  producer’s line definition, not the rendered text.

## 9. Tests
| Test | Covers |
|---|---|
| `core/model/.../OcrLineCodecTest.kt` | round-trip incl. delimiters, empty, malformed tail |
| `core/data/.../OcrIngestionTest.kt` | lines persisted for the current revision; replay idempotent |
| `core/data/.../cutout/CutoutGeometryTest.kt` | EXIF orientation + fit/zoom mapping (shared with cutout) |
| `feature/viewer/.../text/TextSelectionControllerTest.kt` | all-lines default, tap/handle ranges, NoBoxes vs NotRead, video, close |
| `feature/viewer/.../cutout/CutoutOverlayTest.kt` | overlay node, selected count, toolbar search action |

Run: `.\gradlew.bat :feature:viewer:testDebugUnitTest --tests "*TextSelection*"` and the core tests
listed above.

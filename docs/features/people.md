# People (`:feature:people`)

## What it does
Face groups like Google Photos, but conservative: named and unnamed people in a 2-column cover grid, one-at-a-time review of ambiguous faces, and reversible corrections (merge, split, move, not this person, stranger, not a face, manual tag). Also hosts "This is me", which Wardrobe uses later. Product: `docs/spec.md` §07/§08, `docs/research/search-people.md`; states: `docs/design/empty-edge-states.md` (`faces_off`, `people_none`, `people_clustering`); layout: `docs/design/adaptive-layouts.md` §5.

## Entry points
| What | Where |
|---|---|
| `PeopleRoute`, `PersonRoute(personId)`, `PeopleReviewRoute(personId = ALL_PEOPLE)`, `PeopleChooseMeRoute`, `PeopleTagRoute(mediaId)` | `PeopleNavigation.kt` |
| `PeopleScreen(onOpenMedia, onBack?, onOpenPerson?, onOpenReview?, onChooseMe?, onNameAFace, onOpenSettings)`: root, plus in-place person/review/"me" pages when a callback is null | `PeopleNavigation.kt` |
| `PersonScreen`, `PeopleReviewScreen`, `ChooseMeScreen`, `TagFaceScreen` (stand-alone destinations) | `PeopleNavigation.kt` |
| `PeopleViewModel` (one for all surfaces) | `PeopleViewModel.kt` |

## How it works

Runtime identity proposals enter through `CatalogPeopleRepository.ingest`. Promotion uses the committed cluster observation count after the batch, then assigns earlier undecided observations as well as the latest one. Replaying a proposal keeps the existing person identity and counts; explicit face decisions and positive/negative constraints stay authoritative. Refresh touches only affected old/new cluster keys: SQL counts and at most eight representative IDs avoid loading an entire cluster's identity vectors. Hidden or inaccessible observations do not count toward promotion or become representatives. The existing three-observation threshold is a visibility gate, not a face similarity threshold. Actual identity matching still belongs to the calibrated face-model runtime; these ingestion fixes do not claim that model pipeline is available.

`PeopleClusterIngestionTest` runs against the real Room catalog and covers promotion of earlier observations, three observations in one photo, replay, negative decisions, stranger decisions and withdrawn consent.

```
PeopleRepository (core:data contract) ──flows──▶ models (feature/model) ──StateFlow──▶ stateless UI (feature/ui)
     ▲  correct/undo/rename/...                    PeopleRootModel   list, consent, reviewCount, progress
     └──────────── PeopleCommands ◀── UI events    PersonDetailModel header, PersonPhotos (keyset), suggestions
                    │ posts PeopleMessage          ReviewModel       queue + Session(skipped/resolved/committed/pinned)
                    ▼
            snackbar host (Undo → commands.undo)
PersonCoverResolver: Person ids → FaceRef(uri, revision, orientation, box)     FaceImageLoader: FaceRef → crop Bitmap
```
- `PersonCard`/`PeopleList`/`ReviewState` are immutable UI models; `PersonCard.of(person, cover)`.
- Covers: `peopleCards()` emits at once with cached covers, then again after missing ones resolve.
- Pixels: `Modifier.faceCrop` + `FaceCropPainter` (same shape as the grid's `Modifier.thumbnail`): sync memory peek on attach, else load in the node scope.
- Review: a decision hides the item at once (`resolved`); when it leaves the repo queue it becomes `committed`; if Undo brings it back it is `pinned` as current again.
- Person photos: `TimelineItem` keyset pages via `mediaPage`, drawn with `LumaMediaTile` + `Modifier.thumbnail`.

## Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| Person/review/"me" open in place by default (internal saved stack) | One ViewModel + one snackbar host, so Undo survives page changes | Separate routes only (Undo lost when the entry is popped) |
| One `PeopleViewModel` with sub-models | Each surface pays only for what it shows; list-detail shares state | Assisted ViewModels per screen |
| Face crops by `BitmapRegionDecoder` when orientation is known | Sharp covers for a few hundred KB per face | Cropping the 512px centre-square grid thumbnail (blurry, face may be cut off) |
| Review photo fitted in a fixed 1.12 stage | No layout shift when pixels land | Aspect-ratio box from the decoded bitmap |
| Merge hints only for unnamed look-alike groups | Identity is the user's call; named groups never get auto-hinted | Hints across named people |
| Split/"Not X"/Move act on this person's face in selected photos | Spec: moving observations never merges identities; others in a group photo stay put | Acting on whole photos |
| Merge motion is scale 0.92 + fade, ring lock, count roll, FLIP reflow | All `graphicsLayer`/draw; no position plumbing | Cover glides onto the target (needs cross-item bounds) |

## Performance contracts
- Progress ticks recompose neither `PeopleRootContent` nor any cover: `progress` is passed as `State` and read only in `ClusteringLine` leaves and one `derivedStateOf` flag (tested by `PeopleRecompositionTest` via `PeopleProbe`).
- A cover changes only when its `PersonCard` changes; cover pixels and merge motion are read in draw/layer blocks only. `FaceCropPainter` has no intrinsic size (no re-measure on load).
- Every lazy list has stable keys (`PersonCard.key`, media id) and `contentType`.
- Main thread: no decode, DB or face lookup. Decodes on `@Dispatcher(IO)` (max 2 at once, 28 MB LRU, hardware bitmaps); list mapping on `@Dispatcher(Default)`; cover resolution bounded to 4.
- Live text: tabular figures (`bodyNumeric`), count roll only on change.

## How to extend
- **New correction:** add to `PersonCorrection` (core:model), implement in the repository (+ the fixture's `apply`), add a `MessageKind` + string, call `commands.correct(...)` from the model, add a button/sheet row.
- **New root state:** branch in `PeopleRootContent` (`when (consent)` / `empty` slot), copy from `empty-edge-states.md`, add a shot to `PeopleScreenshotTest`.
- **New person-page action:** `PersonDetailModel` fun → `DetailCommands` field → overflow row in `PersonDetailBody`.
- **New snackbar text:** `MessageKind` + `PeopleMessage.text()` in `ui/PeopleMessages.kt` + `strings.xml`.

## Wiring
- `:app` today calls `PeopleScreen(onOpenMedia = openMedia)`, which works as is (in-place pages). Optionally pass `onBack = { backStack.removeLastOrNull() }`, `onNameAFace`, `onOpenSettings`, and add entries for `PeopleChooseMeRoute` (Wardrobe "Choose who you are") and `PeopleTagRoute` (Viewer "Name a face"); `PersonRoute`/`PeopleReviewRoute` are for deep links.
- DI bindings contributed here (`@ContributesBinding(AppScope)`): `PlatformFaceImageLoader`, `CatalogPersonCoverResolver`, and two stand-ins: **`InMemoryPeopleRepository`** (fixture, mock 07/08 data) and **`FakePeopleIndexing`** (face pass complete).
  - When `:core:data` binds `PeopleRepository`, delete the fixture's `@ContributesBinding` (else duplicate binding).
  - When `IndexingStatusSource`/`IndexingControl` are bound, replace `FakePeopleIndexing` with `StatusPeopleIndexing(status, control, @ApplicationScope scope)` via a `@Provides`.
- Needs `Context`, `ThumbnailPipeline`, `MediaRepository` and dispatcher bindings (all exist). `:feature:people` is already an `:app` dependency.
- Build: `androidResources`, `activity-compose`, `compose-animation`, Roborazzi/Robolectric test deps (`feature/people/build.gradle.kts`).

## Gotchas & TODOs
- Fixture media ids are synthetic (`luma-synthetic://people/<id>`); opening one in the Viewer finds nothing or a wrong catalog row. Resolver asks `SyntheticMediaSource` first for that reason.
- Route-based destinations each get their own ViewModel: a snackbar's Undo is lost if that entry is popped.
- Cover resolution misses are cached for the process; a photo that becomes available later keeps the placeholder until its cover changes.
- TODO: "Change cover" picker (contract's `FaceCluster.representatives` has face ids but no media ids); hinge-snapped split (`WindowLayoutInfo`) for list-detail; cluster-level split review; "Hide person" vs "exclude their photos from discovery" distinction; drag-to-folder from the detail pane.
- Face enablement is authoritative in `SettingKeys.AiFaces`. The repository retains the NotAsked/Declined history in `kv_state`, while People commands and Settings update the same enable switch.

## Tests
`feature/people/src/test/kotlin/app/luma/feature/people/`
- `data/FaceFramingTest`: crop framing, orientation mapping, sample size.
- `model/NameRulesTest`, `model/PeopleFlowsTest`: fixture consent gating, ordering/threshold, merge+undo exactness, split, not-a-face, review advance/skip/Undo-returns-same-candidate, root hidden split.
- `ui/PeopleScreenshotTest` (Roborazzi, phone + 1280dp tablet, light/dark): root, faces_off, clustering, first-groups, people_none, person, unnamed person, review, review + move sheet (mock 08), done, choose me, list-detail.
- `ui/PeopleRecompositionTest`: progress ticks don't recompose root/covers.
- Run: `./gradlew :feature:people:testDebugUnitTest`, record `:feature:people:recordRoborazziDebug`. Snapshots in `feature/people/src/test/snapshots` (not recorded yet).

## Integration update (9 October 2026)

The fixture repository and FakePeopleIndexing no longer contribute production bindings. StatusPeopleIndexing is contributed over the real status/control and application scope; People and Person routes have Back callbacks.
Validation: source wiring applied; awaiting first full assembleDebug and device checks. No performance targets are claimed as measured.

ReviewModel waits for the initial people directory before publishing a candidate. This preserves a known suggested person's identity on the first actionable review emission rather than briefly treating a directory still loading as a new person.

## Review and naming polish (11 November 2026)

UI-only pass over the root, person, review and naming surfaces. No identity accuracy is claimed and no clustering threshold changed; the face-model channel-order and threshold recalibration work remains open in `core:ml` / `core:data`.

| Change | File | Why |
|---|---|---|
| "Who is this?" review branch shows **Not a face** as its quiet action | `ui/Review.kt` | The old "No" opened a sheet whose other answers ("Choose a person", "Someone I don't know") were already the primary buttons. The one missing honest answer is now one tap away. Suggested matches keep **Not sure**. |
| Person-page "No photos here yet" moved into the grid (full-span item after the header rows) | `ui/PersonDetail.kt` | A centred overlay could cover the "Who is this?" card, a "Same person?" hint or the review banner. In the grid it always flows below them. |
| People search focuses its field on entry | `ui/PeopleRoot.kt` | Tapping Search now opens the keyboard with the field; Back still closes search and clears the query. |
| Root review banner carries "One face at a time, with its photo" | `ui/PeopleRoot.kt` | The previously unused `people_review_supporting` string makes the Review task predictable before entering it. |
| Whole-group merge commit survives leaving the root mid-glide | `ui/PeopleRoot.kt` | The 300 ms cover glide now commits inside `NonCancellable`, so opening Review (or any in-place page) immediately after Merge cannot drop the merge before it is sent. The command still runs on the ViewModel scope like every other correction, so popping the whole People entry is unchanged. The motion itself is unchanged. |

Copy stays honest about scanning versus understanding: `people_clustering_prefix` ("Grouping faces"), `people_clustering_first_body` ("The first groups appear after a few hundred photos"), `people_none_body` (the 3-photo visibility gate) and the paused prefix describe the face pass only. The empty state offers **Name a face** and **People settings** (see the wiring gap below); the faces-off gate keeps **Turn on face groups** and **Not now** for a first answer. Hidden people are reached from the overflow (with their count as supporting text), and the hidden list's own empty state explains that hidden people keep names and photos.

Stable keys are unchanged (`PersonCard.key`, media id, `"s" + suggestion key`, plus the new `"empty"` item). Nothing new reads state in composition that did not already.

Not changed here, and why:
- **"Name a face" is a no-op in the shipped app.** `PeopleScreen(onNameAFace)` still defaults to `{}` and `:app`'s `PeopleRoute` entry does not pass it, so the empty state's primary button does nothing. The fix is app wiring (open the catalog photo picker, then push `PeopleTagRoute(mediaId)`); it is outside this change's file ownership. The `TagFaceScreen` destination and `PeopleTagRoute` already exist and are correct.
- **Automatic duplicate merges have no UI signal.** `core:data`'s `DuplicatePersonMerger` folds duplicate people itself; the repository exposes no merge event or undo token for it, so People cannot honestly say "Gallery merged two groups". A repository-level event (and an undoable token) would be needed; this UI does not fabricate one.
- Merge hints still come only from `observeReviewQueue` (unnamed look-alike groups). The repository has no separate "possible duplicate person" flow.
- Manual tagging (`ui/TagFace.kt`) is drag-and-resize only; it needs an accessible move/resize alternative, which is a follow-up rather than a copy fix.

Tests: `PeopleScreenshotTest` gains `people_review_new_face_*` (light/dark), which composes the no-suggestion review branch. Existing `PeopleFlowsTest` and `NameRulesTest` are unchanged. Device walk still needed for: merge glide + Undo, search focus/keyboard, hidden/unhide, and both themes on a real IME.

## 13 November 2026 — create a person from "Name a face"; pop-safe writes (audit #3/#4)

**"Name a face" can complete with no people yet.** `TagFaceContent` now renders a
`CreatePersonAvatar` after the existing people. Choosing it reveals a name field; the primary
button reads "Create {name} and tag" and calls `PeopleRepository.tagNewPerson(mediaId, box, name)`,
which creates the person and inserts the manual observation in one transaction and returns one
undo token. Assigning to an existing person is unchanged. `PeopleCommands.tagNewPerson` posts the
same `Tagged` snackbar with `PeopleUndo.Tokens`, so Undo restores both the face and the person.

The correction is a repository method, not a new `PersonCorrection` subtype: the viewer's exhaustive
`when` over corrections is not ours to edit, and a repository method keeps the sealed contract
stable.

**A write is never cancelled by the pop that follows it.** The tag screen's confirm runs
`completeTag(write) { tagged = true }`: the write suspends to completion first. While it runs the
button and name field are disabled and `BackHandler` swallows Back, so the entry's `viewModelScope`
cannot be destroyed mid-write. A failure leaves the screen open with the normal failure snackbar.
`onNotNow` follows the same rule: `PeopleRootModel.notNowAwait()` completes the consent write before
`onBack` and the root disables the button while it runs.

**The tag's Undo is visible before the entry leaves.** `PeopleMessagesEffect` now takes an
`onClosed` callback and runs it after the snackbar has been dismissed, timed out, or its Undo has
completed (Undo is joined before the callback, so the pop cannot cancel it). `TagFaceScreen` pops
only on a closed `Tagged` message, so the photo stays on screen for the Undo window and the button
reads "Tagged" in the meantime. A failure or consent message does not pop the task. This keeps the
Undo inside the tag entry rather than a host that outlives it; moving the People host above
`NavDisplay` remains the larger alternative.

Tests: `ui/TagWriteOrderTest` (done only after a successful write; skipped on failure),
`model/PeopleFlowsTest.tagNewPersonCreatesThePersonAndTheObservationTogether` (one person, one
`ManualTag` face, exact Undo), and `ui/TagUndoHostTest` (the Tagged snackbar stays until Undo, and
the close callback fires only after it is taken).


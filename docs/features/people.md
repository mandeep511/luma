# People (`:feature:people`)

## What it does
Face groups like Google Photos, but conservative: named and unnamed people in a 2-column cover grid, one-at-a-time review of ambiguous faces, and reversible corrections (merge, split, move, not this person, stranger, not a face, manual tag). Also hosts "This is me", which Wardrobe uses later. Product: `docs/spec.md` §07/§08, `docs/research/search-people.md`; states: `docs/design/empty-edge-states.md` (`faces_off`, `people_none`, `people_clustering`); layout: `docs/design/adaptive-layouts.md` §5.

## People in Search (21 November 2026)

Search is a read-only consumer of these groups; it never clusters, names or edits a person.

| Concern | Contract |
|---|---|
| Directory | `SearchPeopleDirectory.observePeople()` -> `PersonLabel(id, name, photoCount, coverMediaId)`, visible people only, names only as the user typed them. |
| Match | `PeopleInSearch.matchingPeople(text, people)` matches a name as a contiguous, whole-token sequence after case/diacritic normalization. "Asha" matches; "ashamed" does not. Unnamed groups cannot match text. |
| Photos | An exact name is the engine's existing filter-only person query. A longer phrase adds one companion query per named person (max 2) with the remaining value text and `SearchScope.people = {id}`. Primary and companion streams share the query's 4.5 s bound. |
| Evidence | Companion hits get `SearchEvidence.Person(id, null)`; the existing evidence sheet renders "Asha is in this photo". No similarity score is exposed. |
| Strip | A people strip above the results shows real cover media (resolved through `PreviewLookup`), the name and the catalog's `photoCount`. If the cover is missing, the design system draws initials or the person glyph. An unknown person id in evidence is never rendered as a person. |
| Tapping | `SearchScreen(onOpenPerson)` is wired to `PersonRoute(id)` in all three `:app` Search entries. The existing People person page opens; it is not a second detail surface. |
| Face scope | "Hide people" is a per-query Search state, not a People setting. It strips `SearchEvidence.Person` and drops face-only hits; mixed hits keep literal/visual evidence. It never changes People membership, consent or hidden people. |
| Honesty | If faces are not indexed, Search shows no strip and no face toggle for a name; it does not claim a person was found. If every face-only hit is hidden, Search says `People are hidden`, not "no matches". |

Boundary: `:feature:search` depends only on core modules. It reuses `SearchRepository`, `PersonId`, `NormBox` and the shared cover thumbnail pipeline; it does not call cluster/rename/correct APIs and does not need a new `PeopleRepository` query. The one data-model addition is `PreviewRef.widthPx/heightPx` (default 0), used only to fit the region stage.

Tests live in `:feature:search` (`PeopleInSearchTest`, `SearchControllerTest`, `RegionMathTest`) because the behaviour is Search's. The People contract is unchanged; no People test needed a new fixture.

## Entry points
| What | Where |
|---|---|
| `PeopleRoute`, `PersonRoute(personId)`, `PeopleReviewRoute(personId = ALL_PEOPLE)`, `PeopleChooseMeRoute`, `PeopleTagRoute(mediaId)` | `PeopleNavigation.kt` |
| `PeopleScreen(onOpenMedia, onBack?, onOpenPerson?, onOpenReview?, onChooseMe?, onNameAFace, onOpenSettings)`: root, plus in-place person/review/"me" pages when a callback is null | `PeopleNavigation.kt` |
| `PersonScreen`, `PeopleReviewScreen`, `ChooseMeScreen`, `TagFaceScreen` (stand-alone destinations) | `PeopleNavigation.kt` |
| `PeopleViewModel` (one for all surfaces) | `PeopleViewModel.kt` |

## Producer-aware face evidence

Catalog schema 11 stores each vector's producer and media revision. The 10-to-11 migration
keeps legacy bytes and labels while leaving their provenance unknown. Runtime result
versions flow through FaceAnalysis into those fields. Seed selection filters the producer
before choosing per-identity representatives, and generated cluster keys are namespaced.
Duplicate reconciliation refuses unknown, mixed or incompatible producer groups. Clean
regroup v3 partitions compatible producers and keeps unknown vectors out of automatic
matching. Dormant decisions cannot compare identity vectors across producer versions.
Purge clears v1/v2/v3 completion markers as well as face evidence.

Calibration queries require the requested producer and current media revision. Named
identity counts are distinct people, and same-photo negatives need confirmed identities.
Reflections and duplicate detections no longer fabricate calibration negatives. The full
configuration/backend parity contract and event-held-out evaluation remain qualification
work. The result tag alone cannot retroactively establish missing legacy configuration.

The process starts the shared ML results bridge independently of visiting All. Consent
and app-visibility checks remain owned by the bridge and gateway. Completion can therefore
reach People and Search while another app surface is open.

## Current audit and photo progress

Finding faces now reads durable `detect.face` completion; face-bearing `face.embed` work and catalog
face imports are separate counters. Pause/Resume publishes current native phase before ACK;
Finish-now CPU wake ownership is described in [ML](ml.md). Imports can rise while inference stalls.

The [private audit report](../research/people-indexing-audit-2026-11-21.md) records compatible vectors,
72 groups and an owner-confirmed four-panel collage that should be one identity. The blanket
same-photo exclusion blocked that convergence in v3; the cohesion pass (v4→v6) below repairs it through
cross-photo witnesses rather than by merging same-photo faces. Statues/printed faces and
undersampled crowd crops also need measured quality policy. Do not remove group-photo protections
or infer identities from similarity alone. Contextual co-occurrence and full refinement remain
unimplemented. Private label is retained outside Git, without applying a catalog correction. No
Google-quality claim is made.

## Convergence design and owner labels

The proposed [convergence architecture](../architecture/people-convergence.md) defines
producer isolation, component checks, calibration gates and implementation lanes.
The [one-sitting labelling protocol](people-labelling.md) uses existing People actions.
These plans do not establish a measured recognition improvement.

## Corrected faces and unattended detection (21 November 2026)

A cannot-link means this face is not that person. It must not remove the face from every other
candidate identity. The clean regrouper previously excluded every face with any explicit rule;
now it passes cannot-links into the matcher and permits those faces to join another compatible
identity. Must-link decisions and confirmed anchors remain authoritative. Producer isolation,
co-occurrence exclusions and ambiguity quarantine remain in force. The v3 generation reruns once
for a catalog already marked v2-complete; original media and other indexes are untouched.

Face detection now commits each photo before the next admission boundary, matching face embedding.
The background-host and ONNX thread-pool corrections are described in [ML](ml.md#unattended-indexing-corrections-21-november-2026).
These are structural/liveness fixes. The multi-mode refinement in
[People convergence](../architecture/people-convergence.md) and held-out identity evaluation remain
open. Neither completing the scan nor reducing group count proves better recognition. No claim of
Google-quality parity, GPU face execution or a measured speed multiplier follows from this patch.
## Clean automatic regrouping

The first People visit after this upgrade computes a fresh grouping from stored face
vectors. `PeopleRegrouper` ignores previous automatic cluster and person assignments,
retains confirmed vector anchors and explicit corrections, and applies same-photo box
exclusions across stored seeds and the whole regrouping batch. New unnamed groups need
three distinct visible photos. Hidden automatic assignments are detached so restoration
cannot revive the old contaminated grouping.

### Cohesion pass (v6, 21 November 2026)

The v3 pass is order-dependent and treats a second face in a photo as a hard negative.
On the audited 1,796-vector library that split one owner-confirmed four-panel collage
across groups of 237, 5 and 34 faces plus one unassigned face, although every panel had
cross-photo matches at .905–.970 to the same identity. The embeddings were sound; the
grouping logic was not.

`PeopleCohesion` repairs that class of failure over the **same stored vectors**, with no
re-embedding, image decode or ML call:

- same-photo pairs never create a merge edge (ordinary group photos keep their
  protection);
- two automatic groups merge with a three-photo bipartite witness at cosine ≥ .66 and at
  least two participating faces per side. The .58 top-8-centroid gate is the default; a
  large diluted group may still merge when the evidence is overwhelming (best ≥ .88 with
  ≥10 and ≥5 independent photos and ≥20 strong edges, or ≥ .82 with ≥6/≥5 and ≥12), because
  a mixed group's centroid no longer represents one identity;
- an unassigned or unpromoted face joining a group that already contains its photo needs
  at least two strong cross-photo neighbours (the measured collage mechanism);
- a face already in the wrong group moves when its own component's best neighbour is below
  .55 and a supported component is ≥ .66 with a .15 lead; this is a **move**, not a split of
  every automatic group;
- confirmed/manual/stranger/not-a-face rows, anchors, constraints and names are never
  moved; two different named or anchored identities are never auto-merged;
- crops below 40 px may stay assigned but cannot found/witness a merge or promote a person,
  so 23 px pattern false positives no longer create People groups.

It runs inside `PeopleRegrouper.planProducer` for each compatible producer, then is keyed
deterministically by the smallest face id. A 512-bit sign prefilter rejects only pairs whose
Hamming distance is far outside the same-identity range; every surviving pair is still
scored exactly. `rebuildAutomaticGroups` uses the `people.regroup.cohesion.v6` marker (a
purge clears v1–v6), re-runs after 50 new faces up to 6,000 comparable faces, and logs the
plan time. Tests: `PeopleCohesionTest` (collage closure, ordinary group photo, single-face
bridge, named-identity guard, singleton attachment, constraints/anchors, shuffle
determinism, diluted-centroid merge, misplaced-face move).

The pass fixes fragmentation, unassigned faces and clear misplaced members; it does not
split an arbitrary mixed group into every possible identity. False-merge risk is bounded by
witness, photo-count and evidence gates; the owner can still correct individual faces. No
accuracy, precision or near-zero-error claim is made from synthetic fixtures.

### Batch rebuild (v7, 21 November 2026)

The live v6 audit still showed a small identity absorbed by a large one and a non-face series
inside a real person's group. The online pass plus cohesion cannot refuse those on local
geometry: person 665's 18 photos were split 9/9 between person 620's 492-face group and a
601/619 group, with a best cross edge of only .683 and 2 of 18 photos supported.

`PeopleBatch` replaces the online+cohesion combination for a **clean rebuild**. It runs on the
same stored vectors and never re-embeds:

1. **Centroid ladder.** Every eligible face starts as a cluster; a merge level is lowered from
   .74 to .34 in .02 steps, and at each level clusters whose centroids are at or above the
   level are merged (repeated until stable). This is centroid linkage: it keeps the long,
   varied tail of a large identity together and joins the age-gap and post-pass fragments the
   online pass split. The 512-bit sign prefilter is used at and above .42 only (the candidate
   filter can miss weak pairs), and every surviving pair is scored exactly.
2. **Separate an absorbed series.** Inside a group of at least 44 faces, a connected component
   of cross-photo edges >= .70 with 4–20 faces over >= 3 photos, internal mean >= .62, cross
   mean <= .52 and best < .78, whose majority prior person differs from the host's, becomes
   its own cluster. This separates 619's back-of-head series from 601 and the 665 half from
   620.
3. **Protect a split small identity.** A prior person with 3–40 faces split over at least two
   clusters, whose best evidence to the biggest host is < .72 and fewer than half of whose
   photos are supported at .66, is collected into one cluster. This closes 665's 18 photos and
   the small 606/618/671 cases.
4. **Split a small unrelated fusion.** A cluster of 8–80 faces whose two largest prior groups
   (>= 2 faces each) are weakly related to the *majority* host (best < .38, mean < .25) is
   separated. This is the 690 + 600 clutter case; it does not fire on 689/690 (best .411).
5. **Merge an evidenced fragment.** A cluster of 2–40 faces that is not owned by an anchor joins
   its best host when the best cross edge is >= .72 and at least three of its photos are
   supported at .66. A 41–150-face fragment needs >= .76 and at least half of its photos
   supported. A centroid merge also requires a face pair at >= .38 (`.28` let 690 fuse with 600
   through an average, not a face link).

Anchors (assignment >= Confirmed), ambiguous rows, constrained faces and crops below 40 px are
never moved. The prior person id is never a similarity input and never merges two different
prior persons; it only decides whether a tight series is a *different* identity than its host
(display-continuity evidence). Cluster keys are the producer-namespaced smallest face id, so a
replay of the same snapshot is stable.

On the audited snapshot (3,512 comparable faces) the batch produced 130 groups with at least
two faces, 274 singles, no duplicate-evidence pairs and 0.2% large-person fragmentation; 599
kept 817 faces, 600 517, 620 490, 602/603 one group each, 689/690 joined, and every owner
sample pair closed. On the live 5,206-face snapshot (4,452 comparable) the device pass produced
100 groups with at least three photos, **0** share-based duplicate-evidence pairs (v6: 4), and
the 1277 collage in one group; 665 is one 18-face group. The batch does **not** guarantee zero:
the owner-confirmed beige-cap photos (`599/726`) score only .731 against 599 in this space, and
689/690 score .411, so both remain split; 601/619 (back-of-head) and 690+600 (a small fusion)
also survive. Those are model/label limits, not a threshold to lower blindly. The experiment and
its limits are [here](../development/people-batch-experiment-2026-11-21.md).
`rebuildAutomaticGroups` uses the `people.regroup.batch.v7.4` marker (a purge clears v1–v7.4),
re-runs after 50 new faces up to 6,000 comparable faces, and logs
`comparable/clusters/separated/protected/mixed/fragments/ms`. Tests: `PeopleBatchTest`
(absorbed-series separation, split-identity protection, fragment merge, age-gap centroid merge,
anchors/small crops, constraints, shuffle determinism) and `PeopleRegrouperTest` (anchors,
cannot-link, same-photo singletons, producer isolation, shuffle).

Private replay (read-only, 21 Nov snapshot: 2,928 faces, 597 clusters, 153 persons): the
first v4 implementation produced **13** witness merges and attached **11** unpromoted faces;
the media-1277 collage reached one 516-face component. On the next live snapshot (4,162
faces) the owner's samples exposed the remaining classes: 603/698 (same person, cosine
.964, split by post-pass ingestion), 599/726 (same person, .899, blocked by the centroid at
.576), and 42 faces closer to another group. The v6 evidence override, move pass, small-crop
gate and 50-face re-run target those; the current audit is
[here](../development/people-audit-sample-2026-11-21.md). These are snapshot aggregates, not
a labelled accuracy result.


`CatalogPeopleRepository.rebuildAutomaticGroups` serializes ingestion, computes on
Default, and publishes on IO in one catalog transaction. It rechecks faces, constraints,
identities and visibility before publishing and retries a changed snapshot up to three
times. The `people.regroup.clean.v3` completion marker commits with the assignments;
the batch rebuild supersedes it with `people.regroup.batch.v7.4`.
Cancellation or process death before commit retains the previous generation and retries
on the next visit. People reports “Rebuilding people groups” during the operation.

This is a regroup of existing vectors. It does not establish their producer provenance,
re-run recognition, or provide a labelled accuracy result. Future preprocessing/model
migrations and full-library refinement still require the quality gates below.

Tests are `PeopleRegrouperTest` and the regrouping cases in `PeopleClusterIngestionTest`.
The debug-only `app.luma.debug.REGROUP_PEOPLE` action sent explicitly to
`app.luma.gallery.debug/app.luma.app.DebugIndexReceiver` invokes the same method.

### Device result, 18 November 2026 (MEASURED)

Installed regular APK `app-debug.apk`, SHA-256
`7e66b2ad0c6669230e39a88cee531b7bc5b5e20a358565f663e9da9549a30951`, 210,035,965 bytes,
installed 22:37 on the Pixel 9. The owner had deleted all People data from Explore first;
face evidence had re-grown to 550 rows (all with 512-byte embeddings) in 16 visible groups
with 17 retained confirmed faces and 30 constraints. Read-only catalog snapshots, before
and after one broadcast:

| Metric | Before | After |
|---|---|---|
| Face rows (evidence) | 550 | 550 (unchanged) |
| Visible groups | 16 | 21 |
| Largest group (photos) | 147 | 126 |
| Confirmed faces / constraints | 17 / 30 | 17 / 30 (retained) |
| Person/photo combos with multiple suggested faces | 6 (5 with separate boxes) | **0** |
| Ambiguous suggested faces | 4 | 19 |
| `people.regroup.clean.v1` | absent | `complete` |

`LumaPeople: clean regroup completed changed=true` (22:38:15); the second broadcast
reported `changed=false` (22:38:36). The dominant before-groups stayed coherent —
147→126 plus small fragments, 116→114, 79→61 — while one after-group absorbed faces from
several before-groups (62→72). Eleven old automatic persons now hold zero photos and never
surface.

Convergence is only half-proven. Same-photo identity leaks are structurally eliminated,
legacy seeds no longer propagate, and hidden memberships detach — but whether one person
now lands in one group is UNMEASURED without labels: the largest identity's photos spread
across four groups (126 unnamed / 4 on the confirmed person / 3 / 2), so the confirmed
anchor did not absorb the main body; the group count rose while the largest group fell,
consistent with splitting contaminated groups and with over-splitting alike. The
historical 0.57 threshold references are stale. Current source uses 0.45 for assignment,
0.60 for strong exemplar rescue and 0.66/0.58 for duplicate merging. The remaining
fragmentation requires producer-correct calibration and full-library refinement. Tuning
thresholds or adding refinement requires a labelled set first.

## Current recognition and deletion behavior

Online matching samples up to eight visible, non-ambiguous observations per identity or
unpromoted cluster, with confirmed faces first. A dominant group can no longer use up a
global prototype limit. Separate face boxes in one photo cannot automatically join the
same cluster. This can split reflections and composites with repeated faces. Uncertain matches go to Review without entering that person's collection
or helping promote a group.

Duplicate reconciliation uses visible, non-ambiguous evidence. It vetoes co-occurrence,
cannot-links and different names. A named group can absorb a corroborated unnamed
duplicate only when two independent photo pairs clear the existing strong-match
threshold and the centroids agree. This preserves the named identity in the normal case.

### Deleting face data is a ledger event

`setConsent(Declined, purge = true)` (Settings › AI's *Delete face data*, or the People
gate's delete-and-off) deletes the catalog's `faces`, `face_clusters`, `persons` and
`face_constraints` **and withdraws the runtime's durable face evidence in the same action**:
`detect.face`'s `Done` ledger rows return to `Queued` under their current key (evidence
cleared), `face.embed` rows are deleted, `face.result`/`detect.face` blobs are removed and the
face vector index is tombstoned — one pass owned by `FaceEvidence` (`core/ml/ledger`).
The purge applies whichever consent value accompanies it, so a future delete-and-reprocess
affordance works while consent stays granted.

Without the runtime half, the ledger kept claiming results nobody held: a re-consent adopted
the purged generation (`seed` leaves a same-key `Done` row untouched), a collection pass
replayed purged identities back into the catalog, and no window ever re-detected. That was the
18 November "deleted the old face data and new one is not getting processed" state — measured
on device as `faces = 0` with 5,121 `detect.face` rows still `Done`.

The already-purged phone heals without a data wipe: `CatalogPeopleRepository
.reconcilePurgedFaceEvidence()` runs at every consent change, at the face collection start and
once per app start, asking the runtime to forget its face results exactly when all four
catalog face tables are empty while the ledger still claims face results. Idempotent; a
missed runtime (dead `:ml`) is retried at the next of those points. `FacePurgeReseedTest`
runs the owner's literal sequence against the real purge path and the real runtime-side
forget: commit, purge, re-consent, re-detect, regrow.

One adjacent seam, noted not fixed here: the result collectors (faces, vectors, OCR, objects)
start with `CatalogLibrarySync.start()`, which currently runs when the All grid is first
composed or Finish-now starts the bridge — so a background WorkManager process alone delivers
nothing until the app is opened.

The existing ArcFace model and thresholds are unchanged. Measure false merges and splits
on a labelled device corpus before tuning them.

Media visibility changes and deletion refresh counts and covers for the affected people
in the same catalog transaction. A collection with zero visible photos disappears while
the identity is retained for restoration. When a selected cover becomes unavailable,
the pin is cleared and the best eligible face becomes the cover. Existing cached summaries and ambiguous assignments are repaired once on open.

The earlier [Google Gallery investigation](../research/google-gallery-face-re-2026-11-13.md)
identified a small, separate recognition model and a native clustering stage. It did
not establish the competitor's grouping rules. Main contains a YuNet letterbox experiment and corrected ArcFace landmarks.
The 18 November device audit found no persisted geometry override, so the current
runtime defaults to Stretch. Letterbox requires validation before adoption. The next quality gate is an offline replay
of current Android-produced embeddings with time and photo event held out. Compare
identity fragments, false merges, unassigned faces, and runtime before and after,
using separate slices for children or aging, relatives, side profiles, and group shots.
Include confirmed identities and explicit negative corrections. Score existing
confident legacy mistakes separately because this repair only revisits ambiguous
automatic assignments.


## Edited photos and late results

The catalog invalidates automatic faces and search-vector identities in the same transaction
as a photo revision change. OCR, Documents and Things already invalidate their
revision-bound rows there. A late face result must match the current revision and
visibility before it can be written. User decisions are retained privately while
stale, with no People membership or face overlay. A new detection can reactivate
a decision when geometry overlaps and its identity vector strongly agrees.
Manual tags without matching identity evidence stay dormant after a pixel change.

Source reconciliation queues changed and restored items for the existing consent
and power-gated indexing path. Face and object result streams order by completion
so a new result for a lower photo ID is delivered without restarting the app.
An empty current object result clears earlier labels. Conflicting strong centroid
and exemplar votes leave the face in Review and out of both groups.

Verification before integration used 66 targeted host tests and a synthetic Pixel 9
check covering edit, late result, fresh result and deletion across People, Documents,
Things, OCR and Search. The combined code runs in the regular Gallery package on
catalog schema 10. Real-photo recognition quality still requires the labelled replay
above.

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
- Progress ticks recompose neither `PeopleRootContent` nor any cover: `progress` and `stages` are passed as `State` and read only in `PeopleStatusLine` leaves and one `derivedStateOf` flag (tested by `PeopleRecompositionTest` via `PeopleProbe`).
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

Copy stays honest about scanning versus understanding: `people_stage_scanning_prefix` ("Finding faces"), `people_stage_learning_prefix` ("Learning faces"), `people_clustering_first_body` ("The first groups appear after a few hundred photos"), `people_none_body` (the 3-photo visibility gate) and the paused prefixes describe one stage each. The empty state offers **Name a face** and **People settings** (see the wiring gap below); the faces-off gate keeps **Turn on face groups** and **Not now** for a first answer. Hidden people are reached from the overflow (with their count as supporting text), and the hidden list's own empty state explains that hidden people keep names and photos.

Stable keys are unchanged (`PersonCard.key`, media id, `"s" + suggestion key`, plus the new `"empty"` item). Nothing new reads state in composition that did not already.

Not changed here, and why:
- **"Name a face" is a no-op in the shipped app.** `PeopleScreen(onNameAFace)` still defaults to `{}` and `:app`'s `PeopleRoute` entry does not pass it, so the empty state's primary button does nothing. The fix is app wiring (open the catalog photo picker, then push `PeopleTagRoute(mediaId)`); it is outside this change's file ownership. The `TagFaceScreen` destination and `PeopleTagRoute` already exist and are correct.
- **Automatic duplicate merges have no UI signal.** `core:data`'s `DuplicatePersonMerger` folds duplicate people itself; the repository exposes no merge event or undo token for it, so People cannot honestly say "Gallery merged two groups". A repository-level event (and an undoable token) would be needed; this UI does not fabricate one.
- Merge hints still come only from `observeReviewQueue` (unnamed look-alike groups). The repository has no separate "possible duplicate person" flow.
- Manual tagging (`ui/TagFace.kt`) is drag-and-resize only; it needs an accessible move/resize alternative, which is a follow-up rather than a copy fix.

Tests: `PeopleScreenshotTest` gains `people_review_new_face_*` (light/dark), which composes the no-suggestion review branch. Existing `PeopleFlowsTest` and `NameRulesTest` are unchanged. Device walk still needed for: merge glide + Undo, search focus/keyboard, hidden/unhide, and both themes on a real IME.

## 13 November 2026 — buffalo_l ArcFace R50, the landmark-order fix, recalibration

The embedder is now InsightFace **buffalo_l** (`w600k_r50.onnx`, iResNet-50 @ WebFace600K, 512-D)
instead of buffalo_s (MobileFaceNet). Same 112×112 RGB `(x−127.5)/127.5` NCHW contract, same
five-point warp, same ONNX Runtime CPU path: a model swap, not a new pipeline. The pin (174,383,860
bytes, SHA-256 `4c06341c…c619e43`, mirror revision `d0971591…`, non-commercial weights) and the
one-line rollback are in [model-packs.md](model-packs.md).

| Stage | Now | Producer identity |
|---|---|---|
| Detector | YuNet 2023mar, unchanged weights | slot `yunet@2023mar-lm` (decoder changed) |
| Embedder | ArcFace R50, 4 big-core threads, `hotBytes` 480 MB | slot `arcface-r50-w600k@d0971591-rgb` |
| Face result | 512-D, l2-normalised, RGB -1..1 | `faces.yunet-arcface_r50@d0971591-rgb` |

### The crop bug this exposed

`Geometry.decodeYuNet` used to reorder YuNet's five landmarks (`0↔1`, `3↔4`) on the belief that the
model emitted subject-relative eyes while the ArcFace template wanted image-relative ones. Both are
image-space orders: point 0 is the eye on the viewer's left in both. The swap asked the
similarity fit for a rotation where only a mirror correspondence existed, so **every aligned crop was
wrong**. Measured on this library's 21 user-confirmed faces with buffalo_s, same crops: different-
identity cosine p50 was **0.065 with the model's order and 0.52 with the swap**. The vectors already
in the catalog show the consequence: same-identity p50 0.481 versus different-identity p50 0.478, no
separation at all (EER ≈ 0.49). The 0.57 threshold was never the primary problem.

The decoder now keeps the model's order (`GeometryTest.yunetLandmarksKeepTheArcfaceTemplateOrder`).
Because the stored landmark blobs were written by the old decoder, the YuNet producer version was
bumped; that invalidates `detect.face`, and its new output digest re-seeds `face.embed`.

### Re-embed invalidation (was missing)

A producer bump changes a dependent node's key but leaves its upstream row `Done`, so
`seedMissingDependents` never sees it and `onComplete` never fires. `RoomWorkLedger.requeueStaleKeys`
now re-derives every committed root/dependent key from the current producer identity and the
upstream digest, and re-queues mismatches. Roots run first; a re-run detector then seeds the new
`face.embed` key itself, so a stale crop is never embedded twice. Stale rows reset attempts/crashes
and payload/digest fields: they were answering an older question, not failing. On the Pixel 9 the
first start after installing this build logged `producer bump requeued 10612 stale rows`.

### Threshold calibration path

Debug-only broadcast `app.luma.debug.CALIBRATE_FACES` calls `CatalogFaceCalibrationSource`, which
reads user-decided faces only (`assignment = Confirmed`, or a must-link constraint) plus the derived
int8 vectors — never pixels — and writes `files/face-calibration.txt`. The pure aggregator
(`FaceThresholdCalibration`) reports same/different/same-photo distributions, EER, TAR@FMR when the
pair count can support it, and a recommendation. It deliberately returns `null` rather than a
number when the sample is thin.

**Labels available today: 0 named people, 21 user-confirmed faces across 4 identities** (68 same
pairs, 142 different-person pairs, 38 same-photo pairs). Local measurement on those real crops with
the corrected alignment and R50:

| Distribution | p05 | p50 | p95 | max |
|---|---|---|---|---|
| Same identity (68 pairs) | 0.468 | 0.659 | 0.787 | 0.852 |
| Different people (142 pairs) | — | 0.069 | 0.184 | 0.210 |
| Same photo, different people (38 pairs) | — | 0.074 | 0.366 | 0.420 |

EER 0.044 at cosine 0.198. This sample cannot estimate FMR 1e-3/1e-4 (it would need ≥1k/≥10k
negatives), so those columns stay `n/a` and the threshold is a documented conservative choice, not a
measured operating point.

Chosen for the R50 space: **assignment 0.45**, **strong exemplar 0.60**, ambiguity margin 0.04 and
band 0.06 unchanged. 0.45 accepts 65/68 confirmed same pairs (95.6%), sits 0.03 above the hardest
observed impostor pair and 0.26 above the cross-person p95; 0.50 would lose another 4.4 points of
genuine pairs for no measured precision gain. The duplicate-person merger keeps 0.66 nearest /
0.58 centroid: an automatic, destructive merge needs a genuine-median pair *and* a corroborating
centroid, and this sample cannot justify lowering it.

### Ambiguity quarantine (13 November 2026, later)

`OnlineFaceClusterer` computed `ambiguous` and then called `cluster.add(...)` unconditionally. That
was a real contamination path: a face almost equally close to two people moved the winner's centroid,
exemplars and face set before the user resolved the review. The match is now **recorded without
reinforcement** when it is ambiguous: the result still carries the chosen `clusterKey` (the face
appears with its likely person and enters the one-at-a-time queue) but the prototype is untouched
until a user decision arrives. A newly created near-miss cluster is different — its founding vector
is its only evidence — so `createCluster` still adds it and the promotion stays flagged.

`ambiguousMatchIsRecordedButDoesNotReinforceThePrototype` feeds two identical observations against two
prototypes 0.6 rad apart. Both are 0.3 rad from each observation, so the gap is zero; the test
requires both evaluations to see the same `bestSimilarity` and both to be flagged. Before the fix the
second evaluation saw the contaminated centroid.

The quarantine also covers the persistence path: `PeopleDao.clusterSeeds` no longer returns
`ambiguous = 1` rows, and `FaceClusterKeys.forAnalysis`/`forBatch` drop them from their seed lists.
An unresolved face is shown with its suggestion but cannot attract or move a cluster; confirming it
clears `ambiguous`, so it becomes a normal prototype again. `ambiguousCatalogFaceDoesNotSeedNewClusters`
covers the adapter. This can create a duplicate proposal until review, which is the intended trade
(a split is repairable; a silent merge is not).

Thresholds were not changed in this change.

### Detector geometry screen: stretch vs letterbox (not adopted)

`AndroidTaskExecutor.detectFaces` now has an aspect-preserving letterbox path with the exact inverse
(`Tensors.letterboxBgr255` returns the `Letterbox` mapping; `normX/normY` map detector pixels back to
the displayed image). **Stretch remains the shipped default**; a debug broadcast
(`app.luma.debug.SET_FACE_GEOMETRY`) switches the next detections so a device run can A/B without a
rebuild. The producer identity is unchanged.

Screen on the 21 user-confirmed photos (desktop replication of the app mapping, buffalo_l, same
alignment and threshold; not Android Canvas parity, and no person-level held-out split is possible
with four identities):

| Geometry | Found | min IoU | same p05 | same p50 | same p95 | diff p50 | diff p95 | diff max | ≥0.45 same | ≥0.45 negatives |
|---|---|---|---|---|---|---|---|---|---|---|
| Stretch (shipped) | 21/21 | 0.9825 | 0.4645 | 0.6569 | 0.7875 | 0.0759 | 0.1860 | 0.2150 | 65/68 | 0 |
| Letterbox | 21/21 | 0.7912 | 0.4576 | 0.6717 | 0.7854 | 0.0692 | 0.1701 | 0.2298 | 65/68 | 0 |

The threshold decisions are identical; the genuine median moves +0.015 while the hardest impostor
moves +0.015 the other way. That is not evidence of an improvement on this sample and the held-out
requirement is unmet, so letterbox is **not adopted** and the 0.45/0.60 thresholds are unchanged.
The script is `ml/experiments/face_letterbox_20261113/letterbox_screen.py` (it takes a photo folder
and a labels JSON; no gallery images are committed).

### Golden-test status

`FaceStageDump` + `app.luma.debug.DUMP_FACE_STAGES` now persist decoded pixels, the 640 detector
tensor, raw and mapped landmarks, the 112 crop and the ArcFace tensor/embedding for one asset;
`ml/experiments/face_letterbox_20261113/compare_stage_dump.py` recomputes the same stages with OpenCV
and the pinned InsightFace graph. The protocol, formats and proposed acceptance bands are in
[face-golden-protocol.md](../development/face-golden-protocol.md). `LetterboxGeometryTest` pins the
inverse mapping in CI. **No Android dump has been captured or compared yet** (the Pixel was
disconnected), so Android/OpenCV pixel parity remains unverified.

### Limits and next steps

- **Transition risk:** the catalog has no per-face producer column. During the re-embed, seeds from
  photos not yet re-analysed are still the old (mirrored) space and are compared with new vectors by
  the online clusterer. The 0.45 threshold is high enough that the measured new-space impostor tail
  (max 0.42) does not merge with it in this sample, but the real fix is a producer id on the face
  row and a separate cluster graph per space (research Stage 1).
- **More labels, not a new algorithm:** the next calibration needs ~40 named people and ≥1k
  different-person pairs. Do not lower 0.45 on the current 21 faces.
- **Clustering is unchanged**: mutual-kNN/average-link remains a separate, measured step.

### Verification on the Pixel 9 (2026-11-13)

The People pack downloaded over Wi-Fi through the normal `ModelPackManager` path and the on-device
`sha256sum` matched `4c06341c33c2ca1f86781dab0e829f88ad5b64be9fba56e56bc9ebdefc619e43` at
174,383,860 bytes (the `.ok` marker held the same value). `/data` free fell from 1,776,248 KB to
1,605,272 KB; the pack stays on disk after verification.

The startup pass logged `producer bump requeued 10612 stale rows`. A debug-only
`app.luma.debug.FACE_PRIORITY` broadcast then moved the 21 confirmed photos to the front of their
queues: all 21 `detect.face` rows completed under the new `yunet@2023mar-lm` key and their
`face.embed` rows were re-queued under the R50 key. The device disconnected before those 21 embeddings
completed, so **per-face latency, peak PSS and a full re-embed estimate are not claimed for the
phone**. For reference only, the same R50 graph on the build host (CPU, 4 threads, 112×112, 100
invokes after warm-up) measured p50 100 ms / p95 167 ms; buffalo_s measured 12/20 ms. That is a host
number, not a Tensor G4 number.

What still needs a device: the per-face p50/p95 (`face.embed measured` log and the debug timing
slice), peak PSS with R50 resident, a full-library wall-clock estimate, the calibration broadcast
`app.luma.debug.CALIBRATE_FACES`, and a People render check after the slice is ingested.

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


## 13 November 2026 - two-stage status, honest counts, and a stable grid

**Two stages, two numbers.** The root status no longer calls detection and grouping one thing.
`PeopleStage` (`model/PeopleStages.kt`) maps two independent sources:

| Stage | Source | Line |
|---|---|---|
| Found (detection) | `IndexingStatus.spaces[Faces]` photo coverage (`FaceIndexProgress`) | *Finding faces · 10,708 of 23,057 photos* + determinate ring; supporting *8,957 faces found · 5,703 learned* |
| Learned (embedding) | catalog `faces.detected` / `faces.learned` (`PeopleRepository.observeFaceLearning`) | *Learning faces · 5,703 of 8,957 faces* + the session's only determinate ring; supporting "Groups appear as faces are learned, so this list can still fill in." |
| Both complete | the same two sources | quiet check line *People are up to date*; no bar |
| Nothing to report | no photos or no runtime answer | nothing (the list/empty state already says it) |
| Model missing | `SpaceCoverage.modelMissing` (verifiably absent) | alert line that learning waits for the model; never shown for `Unknown` |

`SpaceProgress`/`SpaceCoverage` gained a tri-state `modelMissing`, populated from the ML runtime's
`ModelPresence`; `FaceIndexProgress` carries it through. A missing or unknown value is never treated
as "learning is done" or "the model is gone". The supporting line under detection states both counts
(found and learned) so a half-learned library is visible before detection finishes.

`observeFaceLearning()` is one aggregate over the `faces` table:
`assignment != 5` (not "Not a face") counted as detected, `embedding IS NOT NULL OR assignment = 3`
(user tags need no vector) counted as learned. That is the product's honest boundary: a face with
an identity vector (or a user tag) can be grouped. It is a real count, re-emitted whenever the face
table changes. The runtime also keeps a `face.embed` work-node ledger with its own done/skipped
counts; exposing that from the app would need a new `core:data` channel (the faces `IndexSpace`
currently carries only photo coverage), so this UI does not claim it. The catalog query is the
smallest honest source that exists today.

Copy that promised more than the pipeline delivered was removed: "Grouping faces" is gone in favour
of "Finding faces"/"Learning faces", and the paused prefixes name the stage that is paused.

**A tap cannot open the person that moved into its place.** The root grid ordered unnamed groups by
photo count in the catalog, and clustering changes counts continuously; a reorder between
pointer-down and pointer-up could make the card under the finger differ from the one the tap
opened. `stablePeopleOrder` (`model/PeopleOrdering.kt`) keeps named people first (current name
order), freezes unnamed groups in the order they were seen for this visit, and appends newly formed
groups instead of inserting them above existing ones. Counts still update in place. Taps on a cover
that is mid-merge (`absorbing`) are ignored: it is about to leave and is not a stable target.

**The list-detail pane resolves the id it was given.** It no longer substitutes
`list.people.first()` when the selected id is temporarily absent (a merge, hide or list refresh
between the tap and the next emission). The pane shows that person, or their "gone" state which
clears the selection; it never opens a different person. `PersonDetailPane` is also one keyed
composition per person (`key(model.id)`), so the page's selection, sheets and scroll cannot leak
from A to B and a cached previous header cannot flash on the new page. `ReviewPane` is keyed the
same way.

Tests: `model/PeopleStagesTest` (scanning, learning, up-to-date, empty, model-missing, unknown
presence), `model/PeopleOrderingTest` (count reorder, append new group, named-first, removal, first
emission), `ui/PersonDetailIsolationTest` (open A, switch to a gated B, A's header never renders;
B renders once its flow answers). `PeopleRecompositionTest`/`PeopleScreenshotTest` were updated for
the new `stages` state. Device confirmation of the reorder behaviour still needs the phone (the
connected Pixel was locked; see the session report).

### Waiting and paused are their own states

`FaceIndexProgress` now carries the runtime's real `IndexingPhase` and `WaitReason`, copied from the
one `IndexingStatus` that the notification and Settings also read. People does not infer a wait
from its own counts and does not invent a second truth:

| Runtime phase | Wait reason | Status line while the active stage is incomplete |
|---|---|---|
| `Waiting` | `Charger` | *Waiting for a charger · 10,708 of 23,057 photos* |
| `Waiting` | `Thermal` | *Cooling down · 5,703 of 8,957 faces* |
| `Waiting` | `PowerSaver` | *Waiting for Battery Saver to turn off · …* |
| `Waiting` | `BatteryLow` | *Battery is low · …* |
| `Waiting` | `Storage` | *Waiting for free space · …* |
| `Waiting` | `DeviceInUse` | *Waiting until the phone is idle · …* |
| `Waiting` | `Model` | *Waiting for the face model · …* |
| `Waiting` | `Consent` | *Waiting for permission · …* |
| `Paused` | (none) | *Face scanning paused* / *Face learning paused · …* with **Resume** |
| `Running`/`FinishingNow` | (none) | the normal *Finding faces* / *Learning faces* line |

Only the active stage's real counts are shown, so a waiting screen still carries the found/learned
numbers. A wait received while the runtime has a reason that does not affect the reported stage is
ignored: once the face work is finished, another space waiting for a charger is not People's
business (the up-to-date line wins). A `Waiting` phase with no reason is shown as the normal line
rather than guessing. The determinate ring keeps its last real fraction (counts cannot advance while
held) and switches to `LumaProgressTone.Held`, a muted token, so it never reads as success or
movement. Pausing from People writes the real pause through `IndexingControl`; the status re-emits
as `Paused`, and resuming clears it. If the runtime reports `Complete` while a few faces ended
without a vector (a quality-gate skip), People does not claim an endless "Learning faces" stage.

Tests: `model/PeopleStagesTest` covers charger and thermal holds, pause, resume, a missing reason,
a finished face stage during another space's wait, and a resolved index with unvectorised faces;
`ui/PeopleStatusLineTest` renders the charger, pause and thermal lines at font scale 2.0, checks
the counts, and asserts the inline Resume invokes the host.

Device evidence (connected Pixel 9, 13 November 2026): the root showed *Finding faces · 5,953 of
23,477 photos* with *8,957 faces found · 8,957 learned*; Pause changed it to *Face scanning paused ·
5,953 of 23,477 photos* with Resume and kept both counts; resuming from the overflow menu cleared
the pause and the runtime logged `bulk loop start face.embed`. The reorder-under-finger case cannot
be reproduced on demand, so its fix is covered by the ordering unit tests rather than a tap.

## 14 November 2026 - in-place state survives push/pop and process death

The person page, review and Choose me open in place on a small internal stack inside `PeopleScreen`
(they are not Navigation entries on compact windows). That stack used to replace the root in one
composition slot, so the root's `rememberLazyGridState` was forgotten when the person page opened
and the cover grid restarted at row 0 on Back. The page slot is now a
`rememberSaveableStateHolder` keyed by page identity (`root`, `person:<id>`, `review:<id>`,
`choose-me`). Scroll position, search query, hidden filter and cover selection are saved on push and
restored on pop, rotation and process death; list-detail already keeps the root composed and is
unchanged. `PeopleRootScrollRestoreTest` pins the mechanism (scroll to row 12, push, pop, row 12 is
still visible).

## 18 November device audit and required regrouping

The installed lifecycle update retained old confident assignments. It did not rebuild
People. Temporary read-only catalog snapshots measured 10,849 faces with 512-byte
vectors, 8,911 Suggested assignments, 16 Confirmed assignments, 440 ambiguous faces,
101 stored identities and 85 visible groups. The largest group spans 3,293 photos.
There are 1,394 person/photo combinations with multiple Suggested faces, including
1,365 with at least two non-overlapping boxes. Reflections and composites can contain
one identity twice, so these are audit candidates rather than a measured false-match
rate. The live snapshots were read separately and are not a frozen benchmark corpus.
No names, photo paths or embeddings are retained in this report.

Why the update left incorrect groups visible

- The open-time repair only detaches ambiguous automatic assignments and refreshes
  summaries. Confident legacy assignments survive.
- OnlineFaceClusterer explicitly forces a re-observed seeded face into its old cluster.
  Replaying an old group as seeds therefore cannot repair its internal identity leaks.
- Seed clusters sharing a person are joined. Automatic person assignments can therefore
  propagate a contaminated identity into subsequent matching.
- DuplicatePersonMerger only merges. It cannot split contaminated groups. It selects
  eight quality-ranked exemplars per identity and uses centroid agreement, which can
  reject legitimate pose or age fragments while a contaminated centroid remains wrong.
- Duplicate reconciliation runs after ingestion and is throttled. There is no completed
  full-library refinement job that converges old assignments independently of new results.
- Catalog face rows retain 512-byte vectors without their producer identity. Dimension
  alone cannot distinguish old alignment, preprocessing or model versions. Runtime face
  result blobs do have producer versions, which should be carried into catalog evidence.

Required replacement, in implementation order

1. Add a versioned People rebuild job with persisted phases and completion counts. A new
   generation starts without automatic person or cluster seeds from the old generation.
   The user has authorized discarding experimental grouping and repeating recognition.
   Keep originals and other feature indexes outside this reset's scope. Prevent old
   runtime face pages from repopulating a new generation through generation/producer gates.
2. Validate current detection, landmark correspondence, RGB/BGR, orientation, crop and
   normalization against reference outputs on actual Android photos. Read producer
   identities from runtime results. Reuse only evidence proven compatible. Re-detect and
   re-embed unproven rows, writing producer and media revision with each observation.
3. Replace greedy-only grouping with incremental matching plus a resumable full-library
   refinement pass over compatible vectors. Build bounded nearest-neighbor candidates,
   use multiple independent photo matches, and enforce distinct-face co-occurrence and
   explicit cannot-links throughout clustering, including component merges. Do not let
   a single similarity edge merge two components transitively. Detect internally
   inconsistent groups and split them before further duplicate reconciliation.
4. Sample representative views across pose and time, with quality weighting. Treat
   confirmed decisions as anchors. Automatic assignments are hypotheses that refinement
   may revise. A name by itself does not establish every face in a contaminated group.
   Leave uncertain observations unassigned with a usable Review suggestion.
5. Publish a complete generation transactionally, refresh covers and counts, and display
   actual rebuild phases in People. Resume after process death. Edits, deletions, hiding,
   restoration and late work must update the active generation without reviving stale
   assignments. Reuse the lifecycle invalidation added in a9b436b.
6. Evaluate before publishing. Label an actual library subset with the owner, including
   relatives, children, aging, profiles and group photos. Hold out photo events. Report
   pairwise precision/recall, mixed identities per group, fragments per identity,
   unassigned coverage, runtime and peak memory. Include the current 1,365 collision
   candidates in structural checks. Test independent arrival orders and interruption.
   Do not claim recognition improvement from synthetic tests or lower group counts.

Resetting the existing groups alone is insufficient because the old seed propagation
and absence of full-library split/refinement would allow the defects to recur.
The clean stored-vector regrouping described at the top is implemented. Producer
provenance, fresh inference qualification, broader refinement and labelled evaluation
remain pending. Current model replacement is a separate decision after
preprocessing and grouping have been measured on compatible evidence.

### Bootstrap scheduling

Face detection and face embedding declare the same `people` sharing group. Majority-slice
eligibility accounts for the upstream detector backlog even before 2,000 crop rows exist.
Only a stage with pending work can use group demand. Residency pressure and thermal/window
gates still apply; see the ML feature doc for budget accounting and handover retry semantics.

### Pause and Resume

People shares the master indexing pause across semantic, object/OCR and face queues.
The control changes immediately with optimistic state; no spinner/disabled state is used.
Failure restores the observed state and shows a toast. Rapid inverse taps are ordered and
older replies cannot revert the newer intent. Resume explicitly restarts a foreground
work window instead of waiting for a whole-library scan or a charging-job successor.
Persisted Pause survives ML-process recovery; automatic pack-health scheduling preserves it.
Fingerprinting sleeps while paused and yields after checkpoints, avoiding the tight-loop
bug that previously starved the Resume command itself. Severe heat still pauses work;
moderate predictive pressure paces it (see the ML contract).

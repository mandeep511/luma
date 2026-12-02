# Handoff — People grouping, image search, face-in-search (22 November 2026)

> Superseded by [the current handoff](../../HANDOFF.md) and
> [automatic v10 investigation](people-vector-refinement-2026-11-22.md).
> This is the smaller lane's original handover snapshot. Its installed v8 identity is historical;
> its WIP failures were repaired/adopted in the later verified integration. It is not a claim that
> manual merges solve convergence or that old automatic origin IDs are identity truth.


This note is the current truth for the work done across 21–22 November 2026. It separates what is
**installed and verified** from **uncommitted work in progress**, and records the measurements that
decided the direction. Read it before touching the People or Search code.

## 1. State in one screen

| Item | State |
|---|---|
| `main` HEAD | `2f5e16d` (v7.4 batch) — **no commit was made after this** |
| Installed APK | `6dd775e14828ab63b521cc3e8251cd7d87c4090af15e6ecbcdd8c601b936ffa8`, installed **2026-11-22 03:48:15**, hash verified on device |
| Installed build contains | v8 batch (first cut), people-in-results presence, viewer **Find similar**, document/image source changes up to that build |
| Regroup marker | `people.regroup.batch.v8` = `complete`, `5915` faces |
| Device catalog at audit | **5,915 faces**, **5,112 comparable**, 139 persons with ≥3 photos |
| Source tree on top of the install | **27 modified files + 2 untracked docs/tests, not committed, does not pass tests** (see §4) |
| Uncommitted work installed? | **No.** The phone runs the 03:48 build, not the WIP |
| Launcher artwork | 8 dirty files untouched and **not** part of this work; preserve them |

The installed build passed, at the time it was made:

- `:core:data:testDebugUnitTest` **407 / 0**
- `:feature:search:testDebugUnitTest` **94 / 0**
- `:feature:viewer:testDebugUnitTest` **292 / 0**
- `:app:assembleDebug` **PASS**

The **current worktree** does not. See §4 before building.

## 2. What is on the phone (MEASURED)

The v8 pass ran on 5,915 faces and published atomically:

```
regroup plan faces=5915 personas=1166 ms=29741 comparable=5112 clusters=725
separated=1 protected=5 mixed=0 repaired=31 fragments=1 attachments=0 ms=29657
```

`repaired=31` is the new mixed-group repair detaching 31 intruder faces (non-faces or a second
person in a group) from otherwise coherent groups. The plan is **29.7 s**, down from 106.7 s for
v7.4, because the fragment pass was merged into the evidence merge.

Device audit on the published catalog (`validation/people-v8-2026-11-22/audit-v8.log`):

| Metric | v7.4 (5,206) | v8 (5,915) |
|---|---:|---:|
| Persons with ≥3 photos | 100 | 139 |
| Share-based duplicate-evidence pairs | 0 | **0** |
| Misplaced-face candidates | 15 | **15** |
| 599 / 600 / 620 / 602 | 1052 / 583 / 521 / 374 photos | 1161 / 626 / 538 / 391 photos |
| Media-1277 collage | one group | one group |
| v6-665 (the woman by the sea) | absorbed in 620 | **still absorbed in 620** |
| 718 (the beanie/turban man) | 107 separate | **112 separate** |
| 689 / 690 | split | split |

### Still visibly wrong (checked by eye on contact sheets)

The v8 contact sheets are preserved at `validation/people-v8-2026-11-22/v8-groups-0..5.jpg`.
They show four classes:

1. **Chains of different people with no same-photo contradiction.** Example groups: a smiling man
   in a red shirt chained with a Sikh man in a turban (`p1743`); a baby/boy chained with a woman and
   two girls (`p1759`); a beanie man chained with a different man in a blue shirt (`p1793`); a
   woman chained with a man in glasses (`p706`). The centroid ladder at `.34` can join two
   lookalikes across disjoint photos, which is why the aggregate duplicate metric misses them.
2. **Non-face groups that are internally coherent:** Ganesha/Krishna idol faces, a sculpted face, a
   cartoon baby (`p1716`), a white dog, a stall card. They are detector false positives. No
   clustering threshold turns them into "not a person"; the owner's **Not a face** correction is
   the honest gate.
3. **One identity split:** 718 (beanie/white turban) vs 599 (red turban/headband). Only 5 of 718's
   113 faces have two supported photos at .66 in 599; the median best is **.54**. Merging at .5–.6
   globally would import lookalikes.
4. **One identity absorbed:** v6-665 (18 photos, a different woman) is inside 620's 538-face group.
   A two-way split of 620 isolates a 15-face side, but its cross-mean **.37** equals its own
   coherence **.37** and 620's is **.46**; the geometry cannot tell "different woman" from
   "620's tail". It is not recoverable without a label or a better embedder.

The same-photo contradiction distribution that drove the repair (MEASURED on v7.4):

- 2,126 different-person same-photo pairs: p50 **.071**, p95 **.277**, p99 **.638**; only 15 ≥ .66.
- 149 same-photo pairs below .50 sat inside one cluster, across 11 clusters; most were AI-grid
  panels (`file_*.png`) or festival idol displays.
- In one v7.4 replica, a 224-face cluster held a sink drain, a coffee card, an ear, a back of a
  head, a swimmer and a real man's beanie photos.

## 2a. Earlier in this run (21 November, before the v8 work)

Committed on `main`:

- **`5312ef9` / `f8ca24d` — People cohesion (v4 → v6).** `PeopleCohesion` repaired the online
  clusterer's order dependence with three-photo witness merges, no same-photo merge edges, a
  diluted-centroid override, a misplaced-face move and a 40 px gate. The owner's live audit
  confirmed 603/698 (.964) and 599/726 (.899) but exposed residual absorbed/mixed groups.
- **`164d0aa` — image search.** The whole-image path required a stored vector; `MlTask.EmbedImage`
  (wire12) now encodes the example photo/region with the query role in `:ml`. A manual Pixel 9
  probe measured `"tshirt"` 30 hits / 71 ms, a collage at .91–.99, an unindexed photo at .80–.86,
  and a cold `Preparing` that took ~36 s on a locked phone. Evidence:
  `docs/development/search-image-probe-2026-11-21.md`.
- **`166dfea` — people and faces in search.** People strip with real covers/counts, per-query
  `Hide people`, a non-destructive region editor (draw/move/resize, no zoom), and a person route.
  `feature/search` 94/0; `:app:compileDebugKotlin` passed. Design notes:
  `docs/development/holistic-feature-parity.md`; the taste skill (`gallery-taste` since v3.0) gained
  an eight-question feature parity interview.
- **`2f5e16d` — v7.4 batch.** Centroid ladder .74→.34, absorbed-series separation, small-identity
  protection, unrelated-fusion split, evidenced fragment merge. Device audit: 0 share-based
  duplicate pairs (v6: 4), 15 misplaced, media-1277 collage closed. Residuals: 718/599, 689/690,
  601/619, 690+600.

Also produced and git-ignored: the interactive local report at
`app/validation/people-lab-2026-11-21/report/index.html` (126 groups, 80 cards, 374 crops,
constellation + t-SNE map + anomaly rail; subagent rubric 48/50), and the private audit snapshot
under `app/validation/people-lab-2026-11-21/`.

No commit was made after `2f5e16d`. The v8 work in §3 is uncommitted.

## 3. What changed in this session (all uncommitted)

### People grouping (`PeopleBatch`)

- **Mixed-group repair (`repairMixed`)**: for a non-collage same-photo pair below .50, detach the
  faces that also fail to match the rest of the cluster in other photos at .60. A collage panel
  matches the person's own other photos, so it is kept.
- **Divergent split (`splitDivergent` / `twoWaySplit`)**: split a cluster only when a two-way split
  has disjoint photos, both halves ≥3 photos and coherence ≥ .35, and the cross-mean is at least
  .08 below both halves' coherence. This is meant to catch `p1759`-style chains without touching
  599/600/620.
- **Tightened non-face series split**: internal .68, cross mean .46, best < .72 (v7.4 was
  .62/.52/.78). The tighter values stop a real look change (718's beanie) from being split as junk.
- **Prior-identity rescue**: a prior person of 3–40 faces wholly inside a host ≥4× its size, with
  weak host evidence (best < .72, <50% of photos supported, best < .68 or share < .25), is extracted.
  This is meant for 665/619; it cannot recover 665 once the prior id has already been rewritten to
  620 (see §5).
- **Evidence merge** replaced the old fragment pass: `max(2, 1 + 20% of photos)` supported at .58,
  or best ≥ .72 with four supporters. A strong multi-photo match (best ≥ .72, ≥6 supporters) is
  allowed through a same-photo conflict (collage/look change).
- **Lone-face attach**: best ≥ .68 *and* ≥2 distinct photos of the host at .62.

### Search

- **People in results (presence)**: new `SearchEvidence.PersonInPhoto`, a bulk
  `PeopleRepository.peopleIn(mediaIds)` + `PeopleDao.peopleByMedia`, and a bounded 900 ms lookup of
  the top 24 results in `SearchController`. The people strip now works for image/visual queries,
  not only for a name or a face-scoped query. `Hide people` strips the annotation and keeps the
  photo if it matched visually.
- **Viewer “Find similar”**: `PhotoAction.FindSimilar` is offered for a still, pushes
  `FindSimilarRoute`, and warms the encoder before the picker so the picked photo is not answered
  with a cold `Preparing`. Wiring is in `ViewerContent`, `ViewerNavigation`, `LumaNavDisplay`,
  `PhotoActionUi`, and `PhotoActions`.
- **People tab late-load**: when consent is granted but the first list has not arrived **and** the
  stage is `PeopleStage.Regrouping`, the People root now shows a calm “Rebuilding people groups”
  panel instead of a blank surface (`PeopleRoot.kt`, new body string).

### Debug tooling

- **`app.luma.debug.IMAGE_SEARCH_PROBE`** (`--el mediaId <id>`): runs
  `app.graph.searchRepository.search(SearchQuery(image = ImageQuery(MediaId(id))))`, collects every
  delivered phase, logs `LumaSearchProbe phase=… hits=… unavailable=… ms=…`, and writes
  `files/search-probe/ui-image-<ts>.txt` with the hits and scores. This is the headless way to
  qualify image search without the picker or the phone UI.
- `AppGraph.searchRepository` was exposed for that probe (debug-only callers; production binding).

### Docs updated (uncommitted)

- `docs/features/people.md`: v8 mechanism, .68/.46/.72 split, repair, evidence merge.
- `docs/development/people-batch-experiment-2026-11-21.md`: a new “v8” section with the measured
  different-person distribution, the 224-face junk cluster, the 665/718 limits.
- `docs/features/search.md`: presence, Hide people semantics, viewer Find similar.
- This handoff.

## 4. The worktree does not pass tests yet

Current `:core:data` run: **55 tests, 4 failed** (after the WIP). The failures:

1. `PeopleBatchConstraintRegressionTest.evidenceRepairCannotOverrideAFaceToPersonRejection`
   — expected different person ids; got the same. The new divergent/evidence passes do not yet
   respect a **cannot-link / rejection** in every path (the regression test is untracked; keep it).
2. `PeopleBatchConstraintRegressionTest.samePhotoRepairCannotSplitExplicitSamePersonAnchors`
   — expected 1 cluster, got 3. `splitDivergent` does not skip clusters containing anchors.
3. `PeopleBatchTest.separatesASmallIdentityAbsorbedByALargeGroup`
   — the expected 2-cluster result changed after the new passes.
4. `PeopleBatchTest.joinsAgeGapFragmentsByCentroidNotByBestPair`
   — the age-gap pair is now split by `splitDivergent` (synthetic coherence is ~1.0, so the
   relative margin is huge even though the cross-mean is only .44).

The immediate fixes are known:

- `splitDivergent`: skip any cluster with `ownerPerson != null` (anchors and must-link rows) and any
  cluster containing a face forbidden by a cannot-link. That addresses (1)/(2).
- Require the divergent split's **cross-mean ≤ .33** (absolute) in addition to the relative margin.
  That stops the synthetic age-gap split (cross .44) while still splitting `p1759` (cross .27) and
  not touching 599/600/620.
- Update the two synthetic expectations only after the mechanism is correct; do not weaken the
  constraint tests.

## 5. The architectural blocker (why “zero duplicates” is not reachable by tuning)

Every rebuild assigns fresh `person_id`s. A bad fusion therefore becomes the next run's **prior**,
and the prior is used by the separation/protection passes. 665 was correct in v6, absorbed by v7.4,
and cannot be recovered in v8 because its prior is now 620. The fix is a **stable
`origin_person_id`** set once at first observation and never rewritten, plus a schema migration and
a one-time backfill. Until then, residual stickiness is expected.

The honest next steps, in order:

1. Fix the four tests and install the WIP.
2. Run `IMAGE_SEARCH_PROBE` on the photo the owner actually used (see §6) and read the phase file.
3. Add the stable origin column and move the batch's separation/protection hints to it.
4. Add a People review/merge surface driven by **photo-supported** nearest groups (not the empty
   ambiguity queue). The existing `MergeSuggestion` needs this: it currently keys off
   `observeReviewQueue`, which is empty because every face has `ambiguous = 0`.
5. Ask the owner for a short labelling pass on the residual identities (718/599, 665/620,
   689/690) and calibrate against those labels.

## 6. Image search: what is known, and how to test it headlessly

Prior measured engine evidence (v7.4-era, `docs/development/search-image-probe-2026-11-21.md`):

- text `"tshirt"` → **30** semantic hits, 71 ms warm;
- a birthday collage photo → the collage family at **.91–.99**;
- an **unindexed** WhatsApp photo → the same woman across photos at **.80–.86**;
- a region crop → encoded and ranked (1.9 s warm);
- cold start on a locked phone → `Preparing`, encoder admitted after ~36 s.

The owner reports a real image search that still returned nothing. That has **not** been
reproduced with the new tools because the phone was locked or in use. Use:

```powershell
$adb = "C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
& $adb -s 51031VDAQ0008S shell am broadcast -n app.luma.gallery.debug/app.luma.app.DebugIndexReceiver `
  -a app.luma.debug.IMAGE_SEARCH_PROBE --el mediaId <id>
Start-Sleep 25
& $adb -s 51031VDAQ0008S logcat -d -v time -s LumaSearchProbe:V
& $adb -s 51031VDAQ0008S exec-out run-as app.luma.gallery.debug `
  sh -c "ls -t files/search-probe | head -1"
```

This exercises `SearchRepository.search` (the exact flow the controller collects), not the picker.
If it returns hits but the UI does not, the bug is in the controller/route; if it returns
`Preparing`, the encoder admission is still the problem.

## 7. Commands and safety

- Work in `C:\Projects\android-stuff\gallery-app\app`.
- JDK 21: `C:\Program Files\Android\Android Studio\jbr`.
- `ANDROID_HOME`/`ANDROID_SDK_ROOT`: `C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk`.
- `GRADLE_USER_HOME`: `C:\Projects\android-stuff\gallery-app\.gradle-local`.
- One Gradle at a time: the shared `LumaGradleBuild` mutex in the usual wrapper.
- Device serial **`51031VDAQ0008S`** (Pixel 9). Never `pm clear`, never uninstall; the owner's
  catalog and media are the test data.
- The phone may be **locked or in use**. `am start` does not unlock it; do not fight the owner for
  the screen. The debug probes work while locked.
- Preserve the 8 dirty launcher artwork files. They are unrelated to this work.
- The `dist/app-debug-main-people-v7.4-2026-11-22.apk` file is the **v7.4** artifact
  (`ca046f90…`), not the installed v8 build. Do not use it to describe the phone state.

## 8. Files touched (uncommitted)

Grouping:
`core/data/.../people/PeopleBatch.kt` (largest change), `PeopleRegrouper.kt`,
`CatalogPeopleRepository.kt`, `core/database/.../dao/PeopleDao.kt`, `PeopleRepository.kt`.

Search/viewer:
`feature/search/.../state/PeopleInSearch.kt`, `state/SearchController.kt`, `data/SearchPorts.kt`,
`ui/EvidenceSheet.kt`, `feature/search/src/main/res/values/strings.xml`,
`core/model/.../Search.kt`, `core/model/.../PhotoActions.kt`,
`core/designsystem/.../photo/PhotoActionUi.kt`, `.../strings_photo_actions.xml`,
`feature/viewer/.../ViewerContent.kt`, `ViewerNavigation.kt`.

People UI/debug:
`feature/people/.../ui/PeopleRoot.kt`, `feature/people/src/main/res/values/strings.xml`,
`app/src/debug/.../DebugIndexReceiver.kt`, `app/src/main/.../di/AppGraph.kt`,
`app/src/main/.../navigation/LumaNavDisplay.kt`.

Untracked: `core/data/src/test/.../people/PeopleBatchConstraintRegressionTest.kt`
(keep; it encodes rejection/anchor contracts that the WIP currently violates).

Docs: `docs/features/people.md`, `docs/features/search.md`,
`docs/development/people-batch-experiment-2026-11-21.md`, this file.

## 9. Artifacts preserved (git-ignored)

`app/validation/people-v8-2026-11-22/`:

- `luma-catalog-v8.db` — the pulled catalog at the v8 audit.
- `audit-v8.log`, `probe-v8.log`, `probe-v6map.log`, `split-probe.log`, `knn-620.log`.
- `v8-groups-0..5.jpg` — contact sheets of the promoted groups, the visual evidence for §2.
- `replica.py`, `audit_device_v7.py`, `probe_v8.py`, `probe_v6map.py`, `split_probe.py`,
  `knn_620.py`, `v8_check.py`.

The earlier interactive report is at
`app/validation/people-lab-2026-11-21/report/index.html` (126 groups, local only).

## 10. What I would do next if continuing

1. Make `splitDivergent` anchor/constraint-aware and cap its cross-mean at .33; fix the four tests.
2. Build and install; rerun `REGROUP_PEOPLE`; confirm the 31-face repair and that 599/600/620 stay
   whole.
3. Run `IMAGE_SEARCH_PROBE` on the owner's failing photo, then walk the actual UI once unlocked.
4. Add `origin_person_id` (schema + migration + batch hints) — the only durable fix for the
   generational prior churn.
5. Add the photo-supported merge suggestion so 718→599 and 665→620 are one tap, honestly labelled.

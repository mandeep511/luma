# Verification and artifact ledger

Portable reconciliation. Historical results apply to frozen source and are not whole-app
coverage; the device is named in each row — a **Pixel 11 Pro (API 37, 13,779 photos)** for the 11
November AI wave, and the owner's **Pixel 9 (API 37, 23,516 photos, serial `51031VDAQ0008S`)** for
everything since. Earlier rows describe their frozen snapshot; the **25 November section is
the current integration evidence**. Under U36 stale logs/checkpoints may be removed after
consolidation; the original transfer ZIP is preserved. Exact commands/limits are in the
[session records](session-2026-11-11.md) and commit messages; this ledger records outcomes, not
transcripts. Do not rerun Gradle merely to update docs.

## 25 November 2026 - consolidated schema-12 main build

The owner ended parallel work and asked for everything on `main`. The integrated tree builds and
installs as one debug package with the owner's launcher artwork:

- APK `dist/app-debug-main-consolidated-2026-11-25.apk`, SHA-256
  `7a230da2f82cecb75d0f2e27da0b4b0df3199e85e648447a1c288e5e9e838ce9`, 211,199,386 bytes,
  `lastUpdateTime` 25 November 2026 20:23:03 IST; device hash matches. Database schema is 12.
- v15 marker complete on **12,346** faces.
- The person-level strong pass attached **159** faces; the reviewed fallback attached the remaining
  free strong faces. Final: **280 people / 277 visible, 2,520 ambiguous, 30 Not-a-face, 0 empty
  unnamed, 0 anchored cluster ids, 0 orphan clusters**.
- 1852 and 2022 are **3 faces / 3 photos each**, protected by CANNOT_LINK in both directions; the
  older woman is restored, the younger remains separate.
- All 131 unowned two-photo clusters were opened as pair sheets. Eight were not people and were
  marked Not-a-face: Buddha statues, two Modi screen/poster pairs, a beauty-parlour poster, line-art
  portraits, Forrest Gump movie stills, two TV anchors, and a framed portrait painting. The
  remaining 123 pairs are real-face unknown people; best match to any person is .408.
- Three `>= .68` ambiguous candidates remain (`184879`, `182016`, `180305`); each is a real but
  different person inside a group/collage photo, so it stays ambiguous instead of being forced into
  the host.
- 599 2,366/2,285; 620 587/546; 1709 758/724; 600 1,100/1,090; 602 695/675.
- Gate: designsystem **133**, data **484**, people **69**, search **97** - **783 tests, 0
  failures** - plus assembly green.
- The v15/v14 sections below remain as provenance; the consolidated build supersedes them.

## 25 November 2026 - People v15 strong attachments and the split regression

The v14 build still reached the 8M comparison cap. A live audit found **81 ambiguous faces with
best >= .68 and two supporting photos**; 76 had no face of the host on their photo, so they were
true cap misses. A marked-photo check confirmed two: 187624 is the young man in 1825 and 186612 is
the turbaned man in 1709, both in group photos. Generation `people.regroup.batch.v15` adds
`PeopleStrongAttachments`, a bounded post-refinement pass over ambiguous assignment-0 rows. Hosts
are automatic clusters with at least three photos; eight representatives shortlist six clusters;
exact rules are best >= .68, two photos at .62, a .06 lead, no host face on the photo, and the
stronger same-photo corroboration. It has its own 4M budget, respects must/cannot-link, and freezes
hosts so new attachments cannot recruit each other.

Device result on the **11,290-face** catalog (installed `66a220412093c90a09ca500ece58299e102b2cbddc5996c83352a3356d0652b1`):
`strong=99 strongCapped=false`, while the main plan still reports `capped=true` at 8,000,000
comparisons. The post-publication reconciliation merged three more duplicates (2080->1802 .741,
2079->1801 .688). Totals after v15: **237 people / 233 visible, 2,436 ambiguous, 13 Not-a-face,
0 anchored, 0 orphan**, with 599 at 2,221 faces / 2,140 photos and 620 at 586 / 545.

The same run exposed a real correction bug. The manual 1852/2022 split only protected moved faces
against the old person, not the remaining faces against the new person. v15 reabsorbed the older
woman's three faces into 2022 and left **1852 empty**; the catalog audit shows one empty unnamed
person. The fix is in the working source and the clean-worktree APK: `Split` now adds CANNOT_LINK in
both directions, and a debug `MOVE_FACE` action restores a reviewed face. The pending APK is
`bcd1574886df8db7cb794c00087a17c3337147954f76ed0bd76d752ec4f5f09a`, 208,889,356 bytes; the
worktree gate is **core:data 459 tests, 0 failures** plus assembly. The phone disconnected before
this build could be installed, so the current device still has 1852 empty and 2022 at six faces.
An offline copy with the intended MoveFace transaction gives **1852 3/3 and 2022 3/3**, with
cannot-link in both directions. This is the outstanding device step.

## 25 November 2026 - People v14 fragment recovery and over-merge audit

Installed in place on the Pixel 9 at 03:49:09 IST: `base.apk` SHA-256
`99af96b9cb45fc618fec00783d19a6207b1cf558c53883ff79ec5dfc64ec4bc7`, 215,940,730 bytes. The
device hash was read back and matches. The catalog is intact (`pragma integrity_check = ok`) and
generation `people.regroup.batch.v14` is `complete` on **10,310** face rows. No data was reset.

What was inspected: every cluster pair was screened with a small-to-large fragment rule, then every
hit was opened as a photo contact sheet with the stored face box. The visual pass covered the five
large identities, the 13 clusters flagged by same-photo contradictions or 0.50 splits, and the
newest 3-17 photo people. The concrete defects were:

1. **Duplicate reconciliation never ran after a regroup.** The merger existed but was only called
   from face ingestion. A publication could therefore leave a small appearance mode as its own
   person indefinitely.
2. **A small fragment of a large multi-look identity was not adoptable.** The strong merger needs a
   .66 exemplar and a .58 centroid; profile, mirror and collage faces sit below both even when they
   are the same person. The old shared-photo veto also rejected collages and mirror selfies by
   treating every same-photo pair as two people.
3. **A high-mean core could contain two people from one group photo.** The refiner split only
   low-cohesion cores, so a mixed core at .65 cohesion survived.
4. **A confirmed anchor kept a cluster id after a manual split**, violating the publication
   invariant.

Changes, all in the People grouping path:

- `DuplicatePersonMerger` now has an asymmetric **fragment adoption** path: a group with at most 15
  photos may fold into one with at least 30 when at least two of its photos and three of the large
  identity's photos reach `.50`, the strongest pair reaches `.55`, the runner-up is at least `.10`
  behind, the target's own cross-photo cohesion is at least `.42`, and the supporting detections
  meet the `.85` seed-confidence floor. It cannot merge two small or two medium groups, which is
  where siblings and lookalikes live. Shared photos are allowed because a collage or a mirror is
  not two people; the photo evidence and margin carry the decision.
- `rebuildAutomaticGroups` calls duplicate reconciliation after publication, so the generation the
  owner sees is already consolidated.
- `PeopleEvidenceRefiner` treats a same-photo pair below `.50` as a contradiction in a core of at
  most 12 faces and rebuilds it. The cap is deliberate: the frozen replay showed that applying the
  same split to a large identity cut the 1,272-face core to 22 because duplicate detections and
  reflections are common there.
- A confirmed assignment now clears `clusterId`, and a debug maintenance action detaches any
  anchor that still carries one.
- `PeopleRebuildPolicy.GENERATION` moved to `v14` so the next publication uses the new rules.

Device result. Seven duplicate people folded into 620 in one reconciliation pass, each logged with
its evidence:

| From | Into | Strongest cross-photo |
|---|---|---|
| 706 | 620 | .774 |
| 1957 | 620 | .706 |
| 705 | 620 | .687 |
| 703 | 620 | .676 |
| 1960 | 620 | .656 |
| 1959 | 620 | .603 |
| 1958 | 620 | .573 |

620 now has **586 faces / 545 photos** (519 / 498 before the pass). The visual sheet after the
merge still shows one woman across the added profile, beach, pool and collage frames; the lowest
cosine is a mirror reflection, not a second person. The other large identities are stable: 599
2,179 faces / 2,097 photos, 600 983 / 973, 602 650 / 630, 1709 708 / 677.

One over-merge was corrected explicitly: 1852 held two different women (three photos each, best
cross-photo .674) and was split into 1852 (3 faces / 3 photos) and 2022 (3 / 3). The app's own
`Split` correction wrote MUST_LINK to 2022 and CANNOT_LINK to 1852, so geometry at .73 cannot
re-merge them; the three confirmed anchors were then detached from the automatic cluster. This is
a reviewed correction, not a threshold change.

Catalog after the pass and the Not-a-face correction: **205 people, 202 visible; 10,310 faces,
2,229 ambiguous; 13 Not-a-face rows; 106 unowned two-photo clusters / 214 faces Review-reachable;
0 one-photo unowned clusters; 0 anchored faces with a cluster id; 0 empty unnamed people; 0 orphan
clusters.** A second reconciliation after the correction returned `merged=0`, so no geometric
duplicate remains. The v14 plan ran 273 s and reached the 8,000,000-comparison cap (`capped=true`),
so this is not a claim that every possible pair was scored; unproven faces remain Review evidence.

Residual ambiguity is recorded rather than hidden. 1785 / 1983 have centroid .70 and best .65, but
the exact high-resolution comparison shows different women: 1983 has a longer face and sharper nose,
and 1785 is the rounder Holi portrait. 1785 / 1930 are visually similar under Holi powder, but their
best face pair is only **.530**, below the .55 fragment floor; they are not a merge candidate.
1771 / 1924 are children at .623 with one supporting photo each, so they stay separate. A
complete-linkage split at the .72 floor was implemented, tested against the device, and **rejected**:
it separated 1852 correctly but also cut person 1806, who is one man across two occasions. That
negative case is why the shipped refiner keeps only the same-photo split.

Two detector-false-positive people were removed on the device: 1715 was four generated Sikh artwork
images and 1716 was nine idol/statue faces. The Not-a-face correction now clears person and cluster,
and a debug entry point applies it and prunes the shells. The real Room test
(`PeopleCatalogSurfaceTest`) and the device both agree: **13 Not-a-face rows, 205 people / 202
visible, 0 empty unnamed, 0 orphan clusters**, and people 1715/1716 are gone. This is a
recognition/admission gap, not a clustering threshold; the pattern is likely to recur with more
generated or idol imagery.

Gate: `:core:designsystem` **118**, `:core:data` **453**, `:feature:people` **64**,
`:feature:search` **97** - **732 tests, 0 failures** - plus `:app:assembleDebug`. The audit tools
and contact-sheet commands are in `tools/people/`; private photos, vectors and generated sheets
remain outside Git.

## 25 November 2026 - indexing follow-up and immediate photo details

- At 00:56 IST the earlier build's hidden catalog had caught up to 9,505 searchable vectors and
  8,188 face rows (previously 8,818 and 7,938). Gallery stayed behind another app. The catalog
  can advance without opening Gallery. This was a USB-connected run.
- The follow-up APK removed replay writes and document-scoring waits from publication, and added
  short lower-priority lease opportunities without removing the People-majority allocation.
  From 01:06 to 01:11 IST, while Gallery was hidden, face embedding Done rose from 4,730 to 4,739.
  Image Done held at 9,294, Objects at 5,378, OCR at 727, and the catalog at 9,547 image vectors
  and 8,755 faces. OCR attempted cold load; diagnostics include busy CPU-big lane and
  thermal pacing near 0.88 forecast (status LIGHT). No throughput claim or full wall-charge,
  no-ADB qualification follows from this run.
- The next APK started photo details from the already loaded item and let optional sections
  join independently. The unresponsive-source regression still displayed the correct
  catalog-derived headline. Scheduler 175, ML 252, data 444, app 127 and viewer 295 tests
  passed with no failures or skips. APK assembly passed.
- Pixel 9 installed the normal Gallery debug package with the details change at approximately
  01:12 IST. Device and local SHA-256 match
  `aa8d9da418283459a917c1d085001c5cf64b9cbd1cd0a6e05bad6afffc9f3a14`.
  APK: `dist/app-debug-main-indexing-details-2026-11-25.apk`, 214,121,502 bytes.
  The shared checkout also had separately owned uncommitted launcher assets. The digest
  identifies the binary. Actual swipe timing, viewer OCR selection and cutout Copy/Save
  still need the physical interaction pass.

## 25 November 2026 — background delivery and viewer candidate

Main based on `ed9c6fb`, including the v13 People changes. The installed candidate is
`dist/app-debug-main-indexing-viewer-2026-11-25.apk`, 212,147,294 bytes, SHA-256
`b40f7d3655e0bb9920152b3b6ff6fe7e1ab99d07626f310077c3309f81196420`.
Pixel 9 install and base APK hash read-back verified at 00:47:22 IST. The installed catalog
committed the v13 generation over 7,938 face rows. This check does not measure People accuracy.

- Two pre-install hidden snapshots saw image jobs Done rise 9,153 to 9,234 and face embedding
  4,573 to 4,580 while catalog counts stayed flat. OCR and object jobs did not commit.
- The candidate adds a worker-owned gate for bounded background result publication and fixes
  transient window completion. In the initial combined-build trial, image Done rose 9,234 to
  9,251 and face embedding Done rose 4,580 to 4,610. At 00:52:18 the catalog still had 8,818
  image vectors, 596 OCR rows, 7,574 object rows and 7,938 face rows. This trial has not passed
  the catalog-advancement criterion. OCR Done stayed at 727 and object detection at 5,384.
- Logs show model residency waits, thermal pacing and an admission budget briefly below 50 MB
  with about 2.2 GB private memory in the ML process. These observations do not establish which
  native allocation retains the memory. The next experiment needs paired runtime and catalog
  samples through a full window, charging without USB, and an uninterrupted screen-off trial.
- The viewer now follows late OCR, can run explicit bounded one-photo OCR for a long press,
  and keeps speculative cutout load exceptions inside the runtime. A native point cutout returned
  a mask covering 21.05% of the fixture in 30.37 seconds. Copy and Save, OCR hardware selection
  and gesture latency are still unqualified. The native smoke did not navigate the viewer.
- Scoped formatting, 1,289 affected tests and APK assembly passed. Two additional focused
  controller regressions passed for a late OCR emission and on-demand text selection.

The [work inventory](open-work.md#25-november--indexing-and-viewer-recovery) lists the remaining
work and acceptance checks. Private inputs and raw logs remain in ignored validation.

## 22 November 2026 - v13 weak-evidence recovery and surface fixes (installed 25 November)

Two source commits carry this pass: `ffa5966` (People evidence + catalog surfaces) and `fbc3bf4`
(UI: rebuild states, scroll indicator, sheet scrolling, picker); the final UI skim pass and the
debug-regroup filter are in the follow-up commit. **v13 is installed** on the Pixel 9: `base.apk`
SHA-256 `e39924e3468594a0b9c2d061a9bd456d3fbc68f235355fea139a055ccf55fd04`, 213,633,678 bytes,
`lastUpdateTime` 25 November 2026 01:23:43 IST, device hash read back and matched. The earlier
attempt dropped off USB; this pass completed in place with no data reset.

Algorithm (generation `people.regroup.batch.v13`): the `.85` automatic seed floor and the strong
`.68/.62` attachment path are unchanged. Weak, below-seed observations remain attach-only and may
now attach at best `.42` when supported by **three distinct host photos** at `.42`, with the `.10`
ambiguity margin, anchors, cannot-link, same-photo and producer rules untouched. On the frozen
pre-manual-merge snapshot this recovers the owner-confirmed 718->599 duplicate at **78/116**, up
from 23/116, with **0** confirmed-identity conflicts, 322 attachments (v12: 145), 614 clusters,
and **no** weak-only cluster of three or more. The labelled object/mixed cohorts are unchanged:
1708 stays 245 unassigned plus two one-face entries; 1735 stays 16/16 unassigned. Global seed
floors `.83`/`.80` recovered only 15/18 and `.80` reintroduced a three-observation mixed cluster, so
the corroboration rule, not a lower seed, is the admission evidence. Replay is deterministic under
reversed and repeated input (6,975/6,975 exact, including keys); laptop JVM time ~8 s.

Catalog surfaces, from the independent v12 audit:

- faces in an unowned cluster with two or more visible photos are now Review-reachable instead of
  invisible (164 faces / 81 clusters on the snapshot; 1,542 -> 1,706 eligible);
- one-photo clusters are honestly ungrouped (`assignment = None`, no cluster/person), never
  promoted into singleton persons;
- empty unnamed person shells are pruned on publication (504 of 1,370 on the snapshot); named rows
  (`Harleen` 541, `Rouge 1/2` 1708/1735) are owner data and survive;
- confirmed anchors no longer carry a cluster id (14 -> 0), with person ids unchanged.

Device pass (25 November, read-only audit after the app's own v13 publication):

| Measure | Measured |
|---|---|
| v13 marker | `complete`, `v13.faces = 8,912` |
| Face rows / persons | 8,912 / 175 (172 with at least one visible photo) |
| Integrity | `ok`; 0 orphan clusters; 0 visible persons without a face |
| Suggested with a person | 6,438 |
| Ambiguous (Review) | 1,777 |
| Honestly ungrouped one-photo observations | 682 (`assignment = None`, no cluster) |
| Unowned clusters | 88 clusters / 178 faces, all two-photo and Review-reachable |
| Anchored faces with a cluster id | **0** |
| Empty persons | 3, all named (Harleen 541, Rouge 1/2); **0** unnamed |
| Mandeep 599 | 2,031 faces / 1,953 photos; 718 absent; 1708/1735 empty |

The 8,912 rows are a real growth from the 7,128-row v12 audit (+1,784) because face indexing
continued on the phone; only the **no-anchor-cluster**, **no-unnamed-empty-person** and
**no-invisible-Suggested-pair** results are v13 claims. 599's photo growth is not attributed to the
weak-evidence change alone.

UI: the People page and Explore's People card show a real indeterminate rebuild state from
`FaceLearning.regrouping` and the real learned-face count (full panel before the first list, inline
lead above a stale grid; no percent or ETA). The scroll thumb is now a grab target with a live
position/name pill, not paint; content under two viewports draws nothing. Explore has a real
first-load state and an honest "spaces appear as Gallery indexes" empty state. The sheet fix is
separate and important: `LumaBottomSheet`'s `NoOverscrollEffect.applyToScroll` returned
`Offset.Zero` **without performing the scroll**, so every touch scroll inside a sheet body was dead
in both axes while semantic scrolling passed. It now forwards `performScroll`. The Review picker
uses a `LazyRow` that opens on the suggested face and fades its edges only where more exists.

Gate: `:core:designsystem` 117, `:core:data` 443, `:feature:people` 64, `:feature:search` 97 -
**:core:designsystem** **118**, `:core:data` **444**, `:feature:people` **64**, `:feature:search`
**97** - **723 tests, 0 failures** - plus `:app:assembleDebug` successful. Local artifact
`dist/app-debug-main-people-v13-2026-11-22.apk`, 213,633,678 bytes, SHA-256
`e39924e3468594a0b9c2d061a9bd456d3fbc68f235355fea139a055ccf55fd04`; installed in place on
25 November 2026 at 01:23:43 IST and hash-verified. Pending: a human taste pass over the installed
scroll skim, Explore first-load/empty state, People refresh state and the Review picker on device.
Residual quality: 38/116 duplicate faces still sit outside the primary core; the weak
path verifies host-photo evidence, not the candidate's own cross-photo consistency; only two mixed
cohorts are labelled. No library-wide precision/recall claim.

## 22 November 2026 - v12 fragment and attachment safeguards

The owner requested completion of People recognition. This slice addresses two algorithm defects.
Refinement could split a broad group into separate cores but had no final merge stage to reunite
strongly supported fragments. The new comparison requires a cross-core mean of .42, a best
cross-photo cosine of .72, and bilateral support at .62 across at least three photos per side
covering at least 75% of the smaller photo count. Mutual best partners require a .06 lead over a
competing eligible match. Owner, rejection and same-photo contradictions veto merging. Tentative
same-photo attachments to the same group are compared with one another before publication.

The production replay on the saved phone catalog gave **identical assignments on all 6,976 rows**
between v11 and v12 and under reversed input and repeated rebuilding. This establishes that no
extra merges occurred on that snapshot. Three targeted tests cover fragment recovery, ambiguity
and owner rejection, and conflicting tentative attachments. The affected Gradle gate passed
**622 tests** (data 439, People 56, app 127) with APK assembly.

On the frozen, historical pre-manual-merge catalog, both v11 and v12 recover **23 of 116** eligible
faces in the owner-confirmed duplicate group. The earlier v10 replay recovered 99 of 116. Of the
82 now unassigned, all fall below the .85 seed-confidence cutoff. Against the primary core, only
8 have six distinct supporters even at cosine .52. Lowering one global threshold does not establish
a safe identity assignment. Exact offline trials at seed floors .83 and .80 recovered only 15 and
18 of 116 respectively. At .80, a three-observation cluster also returned in the original mixed
sample. The shipped candidate retains .85. This is a measured recall regression. Face validation and recognition
evidence need separate evaluation against confirmed hard positives and negatives.

Local artifact `dist/app-debug-main-people-v12-2026-11-22.apk`, 215,878,598 bytes,
SHA-256 `44f64f66a5a7156ee86fae580878159e4a164c1b080f1879e2131cd15824e553`.
Installed in place on Pixel 9 at 14:54:41 IST on 22 November. The on-device APK hash matches.
The normal repository, started by a headless debug request, committed v12 at 14:57:14 IST.
Plan time was 135,168 ms in background debug. The verified catalog has 6,976 face rows, 158 visible
people and 1,717 unresolved observations. Comparison with the saved v11 catalog shows zero changed
assignments or vectors, no changes to explicit decisions or constraints, and no stale counts,
invalid covers or orphan clusters. Both previously reported mixed entries still have zero visible
photos. Native scan Pause was already off at the first post-install read and remained off through
publication. The laptop snapshot was refreshed.

## 22 November 2026 - independent v12 catalog audit (read-only)

A second audit pulled the installed catalog without touching the device and reconciled the v12
claims. Device identity matched: Pixel 9/API 37, `app.luma.gallery.debug` 0.1.0/1, last update
14:54:41, installed `base.apk` SHA-256
`44f64f66a5a7156ee86fae580878159e4a164c1b080f1879e2131cd15824e553`, and the marker literal
`people.regroup.batch.v12` present once.

On the saved 14:58 snapshot every headline number reproduced exactly: **6,976 face rows**,
**158 persons with photo_count > 0**, **1,717 unresolved** (visible, assignment 0/1, ambiguous),
**6,010 comparable**. v11 vs v12 shared all 6,976 ids with **0** assignment/person/cluster/ambiguous
changes, **0** vector changes and all 14 constraints identical. Structural checks were clean:
integrity `ok`, all embeddings 512-D int8, 0 zero-norm, 0 revision mismatches, 0 orphan clusters,
0 bad covers, 0 cross-producer clusters.

The live catalog had already moved by 15:32: **7,128 faces, 162 visible people, 1,735 unresolved,
6,155 comparable**. 152 faces arrived at 15:28:36-39 on 30 older photos and a second v12 generation
published at 15:29:14; among the original 6,976, four faces gained a person id and nothing else
changed. The 6,976/158/1,717 state is therefore a **snapshot**, not the current phone state; this
ledger now names it that way.

Measured defects left by v12 (not visible to the replay gate):

- **535 faces invisible to People and Review.** 451 clusters carried `person_id = NULL`; every
  member was Suggested, `ambiguous = 0`, quality >= .85. People needs `photo_count > 0` and Review
  needs `ambiguous = 1`, so neither showed them. Composition: 369 singletons, 81 pairs, one
  4-face/2-photo cluster. v11 already had 454 such clusters / 537 faces.
- **1,260 empty person rows** (88.6% of 1,425): zero faces, constraints and photos, including named
  `Harleen` (541) and `Rouge 1/2` (1708/1735). v11 had 1,258.
- **14 confirmed anchors** across 7 persons still carried a cluster id, contrary to the rule that an
  explicit decision detaches the face from an automatic cluster. Cluster persons agreed, so no
  visible mislabel.
- Three stale cluster face counts existed in the 15:28:39 pre-pass state and were repaired by the
  15:29 publication; "no stale counts" holds only after a completed batch.

These are tracked for the v13 pass. Vector/DB evidence:
[people-v12-db-verification.md](people-v12-db-verification.md); raw pulls and queries in
`validation/people-v12-verify-2026-11-22/`. Observations are read-only; no device state changed.

## 22 November 2026 - v11 face admission; reported object groups withdrawn

The owner rejected v10.1 recognition quality despite successful rebuild/parity: mixed groups and
non-face images remained. Internal catalog/vector and detector-crop inspection (no UI navigation)
found false detections including trees, icons, food and fabric. Detector confidence was copied into
`quality`, and pose/blur/occlusion flags were placeholders. Coherent object vectors could pass the
old geometric screen. Name continuity also retained the old mixed label on a descendant.

Source: main `cde7f6d` plus the face-admission/worker changes in the commit containing this entry.
No schema/weights/preprocessing/accelerator changes. Known YuNet producers require.85 confidence
to found/prototype automatic identities; weak observations may attach with independent support,
remain reviewable otherwise, and cannot recruit more observations. Explicit decisions survive.
Stranger/Not-a-face prototypes are excluded. [Criteria/tradeoffs](people-vector-refinement-2026-11-22.md).

Sequential frozen gates (the final full rerun below supersedes the intermediate binary):

- Full affected command (same six-module tasks and assembly as below): **1,033 tests/0 failures**,
  BUILD SUCCESSFUL2m25s, scoped formatting first.
- Added real Room legacy-name withdrawal regression: :core:data:testDebugUnitTest **436/0**,
  BUILD SUCCESSFUL1m18s. Confirms zero photo count/cover for a weak legacy named group while IDs
  and vectors remain stored.
- Durable startup worker and Application wiring: :app:testDebugUnitTest :app:assembleDebug,
  **127/0**, BUILD SUCCESSFUL45s; scoped formatting first.
- Final distinct tests across these affected suites: **1,034/0 failures/0 errors/0 skipped**
  (model29,data436,People56,search94,viewer292,app127). No lint/benchmark/whole-repository claim.
- Final full six-module gate plus assembly after the Review query repair: **1,034/0**, BUILD
  SUCCESSFUL2m29s. The Room regression checks that unassigned ambiguous detections are returned
  through the public Review API, not merely flagged in storage. Updated Review SQL is present in
  the delivered APK DEX and its on-device hash matches.

Installed artifact `dist/app-debug-main-people-v11-2026-11-22.apk`, **215,878,598 bytes**,
SHA-256 **`d9f4ee622f9fca7e6b08fe99cbde6582621848d7a2e0a93ac0d310abb8136b65`**; on-device base.apk hash matches. Debug Gallery,
version0.1.0/code1,minSDK29,targetSDK37, same verified debug certificate and packaged ABI set as below.
Package lastUpdateTime **22 November12:40:47 IST**. Separately owned dirty launcher assets remain
included/preserved; binary hash identifies the candidate rather than a clean-source reproducibility claim.

The first v11 binary (`2483f0f2…`) installed but its cached process was killed before a generation
commit (reason9/subreason7, excessive binder traffic during cached). The final build adds a unique
ordinary WorkManager startup fallback. A headless explicit debug broadcast starts Application and
uses the same normal repository; no direct SQL repair, Activity navigation, native Pause override,
inference request or foreground notification was used. WorkerWrapper started PeopleMaintenanceWorker
at12:24:48; it held job ownership while the direct repository call computed. The launcher remained
foreground. Plan128,305ms (coarse91,760ms), publication completed12:27:16; worker succeeded with
changed=false because the serialized direct call had just published. This is slow background debug
diagnostic timing, not a benchmark or a speed improvement claim. Cached polling still needs repair.

Actual phone catalog after publication:

- `people.regroup.batch.v11=complete`, counter6,976;4,946 qualified seeds,6,010 comparable vectors.
- Both reported mixed-label person rows have **photo_count0 and cover_face_idNULL**; therefore
  neither is eligible for the ordinary People list. They were not merely renamed or manually merged.
-158 visible people,1,717 unresolved observations;145 attachments;6 weak proposals dismantled;
  4,987,544 exact comparisons, budget not capped. A smaller People list is not accuracy evidence.
- All6,976 IDs/vectors and explicit decisions retained;14 stored constraints unchanged.
  0 stale photo counts,0 invalid visible covers,0 orphan clusters,0 cross-producer clusters.
- Exact final production laptop replay agrees on all6,010 comparable cluster keys. All6,976 replay
  rows agree under reversed input and a second complete generation.

Cold headless restart and final Review-query APK update retained every ID/vector/assignment and
all person/cluster summary rows; no old contaminated group reappeared. The actual Review predicate
now accepts None/Suggested ambiguity:1,717 eligible observations, exposed in the existing50-item
window. The previous predicate hid unassigned ambiguity entirely. Native Pause remains true. Laptop
current catalog/vector export was refreshed. Background timing above was measured with identical
worker/grouping code before the final query-only repair; final installation did not repeat the heavy pass.

Unresolved observations include real difficult faces as well as false detections. Other same-person
splits remain a quality limitation. No universal purity/recall or Google-equivalent claim. Remaining
cached binder polling, native cutout compile crashes and bounded-performance work are in
[open work](open-work.md). Private snapshots/crops/replays stay ignored on the laptop.

## 22 November 2026 — installed v10.1, replay-safe catalog verified

The owner reconnected the Pixel9 and explicitly authorized installation and testing. Source:
main `132bec2` plus the replay repair in the commit containing this entry; unrelated launcher
resources remain preserved/uncommitted and included in this binary. APK:
`dist/app-debug-main-people-v10.1-2026-11-22.apk`, **213,940,511 bytes**, SHA-256
**`1ee3cc3cf6105e919b969eaaf6c1fd9c6df86b87cf5bb75b463f0074fa89228d`**. Installed in place, with on-device base.apk hash read-back matching;
package lastUpdateTime **22 November11:35:34 IST**. Normal debug Gallery package/version/signing,
SDK/ABI identity and catalog11/ML3/wire12 remain as described below. Signature verifies.

The first v10 install automatically completed, then cached result delivery deleted/reinserted500
existing automatic observations. The full observation/vector/provenance multiset was unchanged,
but old runtime proposals could overwrite refined memberships. A growth-only gate missed the
same-count replacement. This was a real device failure; initial installation alone was not accepted.

v10.1 skips identical producer/revision-qualified evidence replay before online clustering or
writes. Genuine replacement evidence marks the grouping generation dirty within its transaction,
including equal-count replacements. The generation bump automatically repairs affected catalogs.
Two real Room regressions verify preserved IDs/assignments/summaries after replay and automatic
regrouping of changed vectors without growth. Legacy unversioned proposal behavior remains covered.

The same full affected integration command listed below passed again: **BUILD SUCCESSFUL2m37s;
1,027 tests /0 failures /0 errors /0 skipped**: model29, data429, People56, search94, viewer292,
app127. Scoped formatting passed. No additional lint/benchmark/whole-repository qualification.

Actual device results:

- Automatic `people.regroup.batch.v10.1=complete`, `.faces=6976`;6,010 comparable vectors.
  Plan32,083ms while normal startup ran; this is debug diagnostic timing, not a benchmark.
- Repaired publication retained all6,976 face IDs, vectors/provenance and explicit decisions;
  14 stored constraints unchanged.9 weak proposals dismantled;459 unresolved observations.
- Exact production laptop replay of the phone's pre-repair evidence agrees on **all6,010**
  comparable cluster keys. No manual regroup broadcast or SQL catalog mutation was needed.
- Cold process restart: **zero changed face IDs/vectors/assignments**,197 visible identities
  before/after; no extra grouping pass.0 stale person photo counts,0 invalid visible covers,
  0 orphan cluster summaries,0 cross-producer clusters. Person and cluster summary rows also remain
  exactly unchanged from11:36:14 through11:40:03 IST, including the cold restart.
- Original247-observation mixed sample matched current evidence exactly:11 supported identities
  (largest25),162 unassigned. Original16-observation mixed sample: largest4, eight unassigned.
  These differ from the earlier frozen pre-merge replay because the intermediate old ingestion
  repeatedly changed observation IDs/inputs before repair; both results remain separately dated.
  Supported cores are not independently verified identity labels.
- Laptop `latest/catalog.snapshot.db` and `latest/replay-vectors.npz` refreshed to this installed
  state. Frozen pre-merge inputs remain preserved. Private evidence is under
  `validation/people-labelled-2026-11-22/device-v10/` and excluded from Git.

Native `bulk_paused=true` was preserved throughout. Rebuilding stored groups is complete; it does
not resume scanning new photos. Normal startup separately logged GPU query execution; this does
not certify GPU indexing/recovery, cutouts, long background survival or face recognition accuracy.
No new media was uploaded, no user media edited/deleted, no direct database repair used. Same-count
visibility/revision changes without an accepted delivery and Undo across generations remain open.

## 22 November 2026 — automatic stored-vector People rebuild v10

Source candidate: main `2f5e16d` plus the verified People/search/viewer integration in the commit
containing this entry. Other source/build lanes stood down before final verification. Separately
owned dirty launcher resources were preserved and included in this binary; they are excluded from
the source integration commit. No claim of a clean-source byte-reproducible APK is made.

Final serialized gate (Windows, Studio JBR, local Android SDK/Gradle home):

```powershell
.\gradlew.bat :core:model:test :core:data:testDebugUnitTest `
  :feature:people:testDebugUnitTest :feature:search:testDebugUnitTest `
  :feature:viewer:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug `
  --continue --no-daemon --max-workers=2 --console=plain
```

**BUILD SUCCESSFUL, 2m4s. 1,025 tests / 0 failures / 0 errors / 0 skipped:** model29,
data427, People56, search94, viewer292, app127. Scoped Spotless succeeded before the gate.
Read-only Python vector tools:2 tests passed. Real Room tests prove startup rebuild without a
People subscription/native backend, orphan-summary cleanup, hidden explicit-reference retention,
unchanged-pass stability, and changed-face publication preserving an unrelated identity/cluster.
Producer-key regression, constraint repair, frozen attachment, uncertainty reconsideration and
identity continuity are covered. Previous candidate failures were repaired before this final run.
This is the affected integration gate, not whole-repository tests/lint/benchmarks.

Artifact: `dist/app-debug-main-people-v10-2026-11-22.apk`, **213,937,895 bytes**,
SHA-256 **`99b64003557ab940fdfe45e1e62d7ef8dca3da5863e642722cf5b36e543de7ee`**. Package `app.luma.gallery.debug`, debug,
version `0.1.0`/code1, minSDK29; packaged native directories: arm64-v8a, armeabi-v7a, x86, x86_64.
APK signature verifies; certificate SHA-256
`b6f8621aa138cca63071f7a76bd3100272abfd18e3de1328f6fda56e8ab4ea23`.
Catalog11 / ML3 / wire12 unchanged. Recognizer, preprocessing and GPU/NPU selection unchanged.

The owner removed the phone and requested offline work. **This APK is not installed.** The last
read-back installed binary was the smaller lane's v8 `6dd775e14828ab63b521cc3e8251cd7d87c4090af15e6ecbcdd8c601b936ffa8`
(22 November03:48:15). Native scanning was persistently paused during the audit; v10's vector-only
maintenance does not clear Pause. Before removal, the owner-confirmed duplicate was manually merged
through the normal reversible UI into1,374 distinct photos. That correction is not algorithm evidence.

Offline evaluation uses pre-manual-merge associations:6,976 exported vectors,6,010 eligible,
6,975 observations replayed in actual production Kotlin. **99/116** eligible duplicate faces join
its primary anchor automatically;17 remain unresolved/small. The247-face mixed example becomes11
multi-photo cores (largest25), two other supported associations and160 unresolved observations.
All tested face/owner assignments agree under reversed input and a second full generation.
Nine weak proposals dismantled;474 Review flags;25 reattachments;1,761,117 comparisons; budget not
capped. Laptop JVM~7.8s is not an Android benchmark or recognition-accuracy measure.

[Investigation and criteria](people-vector-refinement-2026-11-22.md),
[feature contract](../features/people.md), [continuation](../../HANDOFF.md).
Still unqualified: core purity/library-wide precision/recall, same-count revision/access invalidation,
Undo across generations, full screen-off indexing, accelerator recovery and physical speed.
Private snapshots/images/labels and raw logs remain ignored on the laptop; no private input is in Git.

## 21 November 2026 — image search + People cohesion + bounded encode

The owner reported text search healthy but image search returning "Dates, places and file names work
now" for a photo outside the 7,143 embedded. Root cause: the whole-image path required a stored
vector (`IndexNotStarted` when absent) and `embedRegion` was a stub. Fix: `MlTask.EmbedImage`
(wire12) encodes the example photo/region with the query role in `:ml`; the catalog still ranks the
returned vector, so visibility and scope stay in one owner. The coarse phase stays stored-vector-only;
the final phase is deadline-bounded, waits a bounded slice for a cold slot (`Preparing`), and
distinguishes an unreadable reference (`ReferenceUnavailable`). `embedText`/`embedRegion` now bound
the client await at 8 s instead of hanging (the debug probe had ANR'd at 60 s).

People: the confirmed four-panel collage was split by grouping logic, not embeddings. `PeopleCohesion`
v4 runs after the online pass over the same stored vectors and merges existing groups only with a
three-photo bipartite witness at ≥.66 (two faces/side, top-8 centroid ≥.58); same-photo pairs never
create a merge edge; an unpromoted face in an already-represented photo attaches only with two
cross-photo strong neighbours. Anchors, confirmed/manual/stranger/not-a-face rows, constraints,
names, covers and display ids are preserved (one person per component). Marker
`people.regroup.cohesion.v4`, 200-face growth re-run below 4k, purge clears v1–v4.

Gates (full run): **1,082 tests / 0 failures** — scheduler174, ml251, data398, search76, people56,
app127 — plus `assembleDebug`. After the final two edits, `:core:data:testDebugUnitTest` 398/0 and
`assembleDebug` passed again; final APK SHA-256 `124ab58d5708514b9cbecee27c83732ceeaacfd084ea1efa983b8778fac7914b`.
Scoped ktfmt on every changed Kotlin file. No lint, benchmark or whole-app UI qualification.

Private replay (21 Nov snapshot: 2,928 faces, 597 clusters): **13** witness merges, **11** unpromoted
faces attached; the confirmed media-1277 collage reaches one 516-face component with its fourth face
attaching at .932 and three distinct-photo supporters. Snapshot aggregate, not accuracy.

### Device v4 result and owner-verified samples

Installed `124ab58d…` in place at **21:09:23**, on-device hash verified. The v4 pass ran on
**4,093** faces and logged `regroup plan ... ms=119155` — too slow for a People visit. The
media-1277 collage closed **3 of 4** panels; the fourth was a singleton cluster with an automatic
person and was treated as promoted. (The named person `Harleen` already had 0 photos in the
pre-pass snapshot; v4 did not cause that.)

A fresh read-only snapshot (4,162 faces, 3,953 analyzable, 193 persons) confirmed the owner's
report:

- 603/698: same person, best .964, 179 strong edges, witness 3, centroid .836 — split by
  **post-pass ingestion** (only 69 faces arrived after the 4,093 run).
- 599/726: same person (consecutive frames), best .899, 382 strong edges, 143/29 photos, centroid
  **.576** — blocked only by the .58 centroid gate.
- 599/711: .940, centroid .518; 711/718 .844/centroid .931; 600/678 .772/centroid .661.
- 42 automatic faces were at least .08 closer to another person; visual crops confirmed several
  (136876 own .643 vs .964; 136291 own .631 vs .899; 136214 own .567 vs .813; 135876 own .462
  vs .772).
- Two 23 px “faces” were an embroidered pattern (137054/136987), i.e. detector false positives.

v6 response: overwhelming-evidence centroid override, a .55-own-evidence move pass, 40 px minimum
for founding/witnessing/promoting, 50-face growth re-run under 6k, and a 512-bit sign prefilter.
`:core:data` **400/0** and `assembleDebug` pass after the change; APK SHA-256
`73489969532d89f94a08bd239b44b6fc2173639041a99ddd2dc2b9b76b01a657`, **staged, not installed**
(device removed). See the [sample audit](../development/people-audit-sample-2026-11-21.md).

### v7 batch rebuild — device result, 22 November 2026

The v6 pass still duplicated/mixed small identities on the live catalog (665 9/9, 619 inside 601,
the beige-cap 599/726 pair). `PeopleBatch` replaced the online+cohesion reconstruction for clean
rebuilds: centroid ladder .74→.34 with a .38 face-link floor, absorbed-series separation, small-
identity protection, unrelated-fusion split, and evidenced fragment merge. Marker
`people.regroup.batch.v7.4`.

- Host gates: `:core:data:testDebugUnitTest :app:assembleDebug` — **407 tests / 0 failures**
  (`PeopleBatchTest` 9, `PeopleRegrouperTest` contract), APK SHA-256
  `ca046f90cf048f6ed9800ee8fcd53ad29020453a3adbf5e75f8d13e5a6bcf5d1`.
- Installed in place on the Pixel 9 at 2026-11-22 00:46; `.v7.4` completed on **5,206 faces**
  (4,452 comparable), plan **106,695 ms**, `separated=2 protected=7 mixed=1 fragments=0`.
- Device audit on the published catalog: 100 persons with at least three photos, **0**
  share-based duplicate-evidence pairs (v6: 4: 603/739, 620/703, 620/705, 599/718), 15 misplaced
  faces (v6: 16), media-1277 collage one group, 665 one 18-face group, 1834/1836 with 599.
- Residual, documented: 718 (107 faces) is likely the owner-confirmed beige-cap person but scores
  only .731 to 599; 689/690 score .411 and stay split; 601/619 and 690+600 remain small mixed/junk
  groups; 706/1468 are small fragments. These need labels/review or a better embedder.
- The catalog grew from 4,162 to 5,206 faces during the work, so this is a live moving target. The
  plan is 31–107 s and runs on a 50-new-face trigger, not per photo.

See [the batch experiment](../development/people-batch-experiment-2026-11-21.md) and the
[interactive report](../../validation/people-lab-2026-11-21/report/index.html) (git-ignored).

## 21 November 2026 — installed follow-up and private audit

The commit containing this entry adds the post-`7d270db` follow-up; the earlier same-day host-only
stage below is historical. Scoped format then reconciliation gates: **BUILD SUCCESSFUL2m36s**;
subsequent wake-lease ML tests + APK assembly: **BUILD SUCCESSFUL1m1s**. Parsed final XML:
scheduler174, data390, ML251, People56 = **871 tests, zero failures/errors/skips**.
Python private-audit fixture1/1 passes. No lint, benchmark or whole-app device qualification.

Installed in place and device hash independently verified:
`dist/app-debug-indexing-final-2026-11-21.apk`, **211,793,595 bytes**, SHA256
`338d81ec6dd4f3b6f1dbc8611ba52c93e8b4f17af9eda80ef1247c3721098ea4`.
Normal `app.luma.gallery.debug` package, catalog11/ML3/wire11. Built artifact includes parallel,
uncommitted launcher assets; this commit preserves but does not own those resource edits.
The owner freshly confirmed installation and private catalog/vector/image audit authorization.

Proven: startup membership repair forgot1894 missing/hidden IDs, leaving zero stale/invisible assets;
semantic failed rows2154→3; named video skips; common Pause persisted and released CPU wake lease;
foreground Resume persisted false and reacquired it. Private snapshot integrity checks passed.
The owner confirmed all four portrait-collage faces are one identity; current co-face veto splits it.

Not proven: sustained inference after repair (Done counters stationary in final interval), GPU
throughput or successful final query, NPU use, uninterrupted screen-off/wall-charger progress,
recognition accuracy, every rapid-tap/lifecycle edge. Severe residency churn remains. Catalog faces
2154→2928 reflect delivery, not evidence of new inference. Old Faces679→1019 was learner coverage,
not detector throughput. Bulk perf items count attempts. Full details and labels distinction:
[audit](../research/people-indexing-audit-2026-11-21.md), [handoff](../../HANDOFF.md).

## 21 November 2026 — earlier host-only stage (historical)


Source candidate starts on clean main `073fc41`; the commit containing this entry and source fixes
identifies the tested tree. Separate scoped Kotlin formatting passed, followed by:

```text
:core:ml:testDebugUnitTest :core:ml-scheduler:test :core:data:testDebugUnitTest
:feature:people:testDebugUnitTest :app:assembleDebug
--continue --no-daemon --max-workers=2 --console=plain
```

**BUILD SUCCESSFUL, exit 0, 2m21s.** Parsed XML: scheduler170, ml250, data385, People56;
**861 tests, 0 failures/errors/skips**. App assembly passed. Full-app lint, benchmarks and
native physical qualification were not run. The final gates ran after scoped formatting completed,
with no concurrent source edits or second Gradle invocation.

Regressions were observed failing before repair: unobserved-ledger connected/idle publication,
ML binding scheduling flags, denied notification permission disabling FGS hosting, and two
cannot-link regroup cases. A separate v2-complete catalog upgrade test failed before the v3 marker
and now passes, including idempotent second call and unchanged face count. An intermediate
foreground-service test hit Robolectric's null fake Binder during teardown; declaring the ML
component unbindable isolates notification hosting. The repaired fixture and both service tests
pass. The original face-share numerical tests remain unchanged and pass in the scheduler suite.

Preserved APK: `dist/app-debug-indexing-2026-11-21.apk`, **212,949,517 bytes**.
SHA-256: `b9314300068d784daa4614e76b301a179f3291f0e0f5b677404c9374f04c258a`.
Package `app.luma.gallery.debug`, debug variant, versionCode1/versionName0.1.0,
minSdk29/targetSdk37. Signature verification passed; Android Debug certificate SHA-256
`b6f8621aa138cca63071f7a76bd3100272abfd18e3de1328f6fda56e8ab4ea23`.
Packaged ABIs: arm64-v8a, armeabi-v7a, x86, x86_64 (not proof of ML support on each).
This is the normal Gallery app, an in-place data-preserving upgrade.
**NOT INSTALLED by this agent.** No device commands, probes, taps or phone-global settings changed.
The last recorded installed artifact is the 19 November `73205536` build; current installation was
not independently inspected. Owner must perform the unattended wall-charger/screen-off test in
[HANDOFF](../../HANDOFF.md). A host gate does not certify GPU recovery, NPU execution, throughput,
cutout feel or identity quality. Full multi-mode People refinement remains unimplemented.

Mechanisms and primary references are in [ML](../features/ml.md) and [People](../features/people.md).
Ignored local logs (`validation/indexing-*.log`) support these portable facts, but are not required
to continue from the repo. Original media, semantic vector space and schema11 are retained.
## 19 November 2026 — control confirmation and shade truth (`1ca5b3e`)

The owner's device walk (on the old `b78e2e01` build) produced two follow-ups, both landed
post-`31685d5`: (1) **Resume confirms** — a short "Indexing resumed" toast on People and
Sources once the native ACK returns (the five-second bound and rollback already lived in
`OptimisticIndexingCommands`); a Resume ACK superseded by a newer inverse Pause stays silent;
a successful Pause stays silent because the stage line itself says "paused". (2) **Pause/resume
shade truth** — a user pause previously left a "Paused" status notification nothing ever
cancelled, so Resume posted fresh progress beside the stale line, and completion left a trophy.
`IndexNotice.visible` is now the single may-post predicate (false for Off, Idle, Complete,
WaitingInUse, user Paused); the quiet surfaces remove on pause; `FinishNowService` ends a
paused/complete run posting nothing and cancels `STATUS_ID` when a new run starts, so no prior
run's line survives a Resume. Gates for `1ca5b3e`: **690 tests / 0 failures** post-format
(scheduler 169, ml 247, people 56, folders 91, app 127) plus `assembleDebug`; APK
`732055366e82c1e6a38bbc055bf3522438f9be9d4d56ed62c6c50a75cbee07e2` staged as
`dist\app-debug-main-1ca5b3e.apk`, **not installed**. Device qualification of both behaviors
is the owner's next walk.

## 19 November 2026 — indexing controls committed; fixture repaired; gates 1,068/0

Successor to the paused checkpoint below: the fixture repair is applied (Harness registers the
fake `ocr.latin` model its node declares; the first-start assertion names any queue that did
not start), the previously failing all-queue regression passes, and the whole implementation
batch is **committed as `31685d5`** with its feature/spec docs. Full gates: **1,068 tests / 0
failures** — scheduler **169** (including `restorePersistedPauseAndResumeEveryQueue` with the
strengthened second-resume per-queue growth assertion), ML247, data383, People52, Folders90,
app127 — plus `assembleDebug`. Scoped ktfmt via `spotlessKotlin -PspotlessIdeHook` on the two
owned test files; the shared dirty-baseline rule was respected (no whole-tree apply).
A byte-identical rebuild of `31685d5` produces the `9a7c5882…` APK, copied to
`dist\app-debug-main-31685d5.apk`; it is **still not installed** — the phone runs the older
`b78e2e01`, which predates the control fixes the owner's Pause/Resume complaint needs. Manual
Pause → Resume device walk, native GPU lifecycle/recovery, sustained face-majority rate and
labelled identity quality remain unverified. Owner's evening read: an early mixed People group
and `Finding faces` stalled at 33 of 23,657 — judged consistent with the durable Pause left set
on the old build plus thermal gating; regroup quality is not measurable on a ~0.2% corpus.

## 19 November 2026 — indexing controls and throughput, owner-paused checkpoint

The [current handoff](indexing-controls-handoff-2026-11-19.md) carries exact source ownership,
commands, artifact identities and limits. Source remains uncommitted on main; do not describe
this documentation checkpoint as shipping the implementation. Full integrated test gate passed
1,066/0 (scheduler167, ML247, data383, People52, Folders90, app127) plus APK. Later
fairness/hint and one-photo face-cap affected gates passed. Final expanded all-queue scheduler
run: **169 tests,1 failure**, first start assertion in restorePersistedPauseAndResumeEveryQueue;
Harness omitted the OCR model. The proposed fixture repair/build was not executed after the
owner paused implementation. No final all-queue success claim.

Installed SHA256 `b78e2e01af4a7a24848605e4bba981dd12745b9970d6ace7f40f70b7d4759d45`.
Newest assembled APK (not installed):
`9a7c588218c228e069853244019a1cd17a29c25417c9aa29b9cea854b116041a`.
Pixel9 debug/WAL-aware18:32:33: faces28 (was1), face.embed done17, detect.face done585,
embed.image done6146/failed1788, catalog vectors6240. Later UI46 faces found/learned.
Catalog vector delta includes imported older output; it is not new-encoding throughput.
Warm invoke/query timings are diagnostic only. Final Pause/Resume UX and GPU-lifecycle recovery,
sustained face-majority rate and labelled identity quality remain unverified.

**Owner now forbids agent device control; propose manual steps instead.** No further UI/probes
or installation were performed after that instruction. Follow-up code/build was rejected by
automatic approval review because it conflicted with the docs-only pause; it was not retried.

## 18 November 2026 Android integration

The combined schema-10 wave and People lifecycle build passed the data, ML, scheduler,
app, Settings, and People test suites (1,018 tests, zero failures). The regular Pixel 9
package updated in place at 21:20 with matching APK SHA-256, cold startup succeeded,
SQLite remained at version 10, and the People repair marker was present. Heads-up
notifications still read `1`. The cutout pack file and ready marker were present.
Real-photo grouping quality, cutout and Locked Folder walks, and vector certification
were open at that date and are dispositioned in [open work](open-work.md) — certification,
the regroup and the healing have since landed (below).

## 19 November 2026 — truth, certification, regroup, delete-reseed healing

All numbers below are MEASURED (host gates on this machine, device rows on the Pixel 9).
Commits are on `main`; full root causes and guard lists are in the commit messages.

| Group | Commit / scope | Recorded evidence and limits |
|---|---|---|
| Coverage-popup truth (W5 popup half) | `c6a40c2`, merge `79e2514`; `SearchDao.observeFacePhotoCount`, `CatalogSearchRepository`, Coverage copy | Owner's exact purge sequence reproduced end-to-end (`FaceCoverageTruthTest`: 12 shown → purge → 0 shown while a fake ledger still claims 3,612). Gates: `:feature:search` 76, `:core:data` 365, `:feature:people` 52, `:app` 127 tests, 0 failures. Full 30-row surface audit: [message-truth-sweep](message-truth-sweep.md). Remainder routed (W5 durable marker, W6, W7). |
| W9 certify-quiesce | `948de76`, merge `fb2e349`; startup lease release, lease-aware running count, certification settle | Device (installed over main's build, `adb install -r`, no data touched): startup lease release `requeued=40`; `certify done scanned=22511 certified=2391 skipped=20120 vectorsBefore=2825 vectorsAfter=2825`; done 406 → 2797 (+2391, certified exactly), failed 286 unchanged, queued 22511 − 2391 = 20120; **second broadcast certified=0**. `certified` is honestly below the earlier ~2,700 estimate: the healthy drain had already re-embedded part of the backlog. Guards: `OrphanedClaimTest` (5), `VectorCertificationTest` +2. |
| Clean People regroup | `ccd2b7d`; `PeopleRegrouper` + `CatalogPeopleRepository.rebuildAutomaticGroups` | Device (Pixel 9, APK `7e66b2ad…`, 210,035,965 bytes): owner-deleted, re-grown evidence — 550 faces, 16 → 21 visible groups, largest 147 → 126, person/photo multi-face combos 6 → 0, 17 confirmed faces + 30 constraints retained, marker `complete`, second broadcast `changed=false`. Gates: 369 data / 52 people / 127 app / 92 all unit tests, 0 failures (2 skipped); scoped Spotless clean. **Limit:** identity convergence is unlabelled and unproven — the largest identity splits 126/4/3/2 and the confirmed anchor did not absorb the main body. |
| Delete-reseed healing | `74897ff`; `FaceEvidence` reconcile over the purge | Gates: `:core:ml-scheduler` 142, `:core:ml` 242, `:core:data` 374, `:feature:people` 52, `:app` 127 tests, 0 failures; `:app:assembleDebug` green. Device: the purge reconciles the ledger — `face evidence forgotten requeued=5121`, `embedRowsDeleted=3521 reason=catalog-purge` — and the same reconcile heals an already-purged phone at consent change, collection start and app start. `FacePurgeReseedTest` runs the owner's literal sequence; docs updated in the same commit (`people.md`, `ml.md`). |

## 19 November 2026 People, runtime and cutout integration

Final addendum: the multi-model acquisition fix passed the full scheduler suite
**158 tests, zero failures/errors**, and assembleDebug (session55535). Installed in place
successfully; host and device SHA-256 match
`919b901e36c27d2f0f6ae633029e0ee5f8850738e6dd8d01b6a0c8bbb54c417e`.
This supersedes the candidate hash below. First immediate probe saw RuntimeUnavailable
while service startup was incomplete; a later probe + FINISH_NOW were sent, outcome pending.
The [detailed handoff](people-cutout-handoff-2026-11-19.md) records the continuation order.

The combined gate (session 80073) passed: scheduler 157, ML 244 and assembleDebug.
The preceding frozen-source run passed data 379, selected cutout/viewer 48 and app 127.
All reports had zero failures/errors. Producer/revision schema 11, seed and duplicate
isolation, calibration label corrections, process-wide result bridge startup,
long-press commitment, local completion animation and explicit EdgeTAM decoder inputs
are included. The decoder input test reflects graph metadata extracted from the phone.

The APK was installed in place on Pixel 9; host and installed SHA-256 both read
`2406ff2c68e9821863440271973fa013746ef796ce16ff153332b2a0bc0b3025`.
Catalog user_version=11, faces=0, media_vectors=3501 at the first fresh snapshot.
Ledger detect.face done=1, face.embed skipped=1, embed.image done=3680.
This is installation/migration evidence, not face recognition quality or cutout success.

The native cutout probe exposed retained OCR leases while waiting for a second model.
A two-model scheduler regression reproduced the interactive timeout. A further runtime
fix checks revocation during acquisition retries and parked waits; its scheduler/APK
gate and fresh device probe are pending. See HANDOFF.md for live state and continuation.
Full graph refinement, labelled holdout evaluation, face GPU qualification and visual
motion/performance qualification remain open.

## Verified source groups

| Date / group | Commit / scope | Recorded evidence and limits |
|---|---|---|
|11 Oct telemetry|`9b52b32`; quota, idle flush, exact restart rollups|Build 34 success 1m 14s:80 tests/0 failures/0 errors; Buckets 7, Codec 10, Concurrency 4, DiagnosticsSupport 16, Flusher 15, Instruments 16, StandardCatalog 1, Storage 11. Heavy `fourHundredHeavyDaysStayUnderEightMebibytes` excluded. Corrects earlier 400KiB hard-cap failure; no full-app/device overhead/400-day claim.|
|11 Oct picker baseline|`25bc5ff`; broker/token/cancel|Six-case baseline; production UI/host and later revalidation separate.|
|25 Oct Editor redaction|`48fa3136a77f93df3688a6d4cc328485ad305ae2`; renderer, regression, doc|Full Editor test/compile/lint exit 0,3m 41s.14 suites,143 reported tests:142 executed,0 failures/errors,1 existing CropMath skip; 13 ExportRedaction cases. Controlled old-renderer comparison 13 cases/8 expected failures. Lint 0 errors/21 existing warnings(4 ConfigurationScreenWidthHeight,17 UseKtx). Scoped format/independent review passed; no physical export/HDR/whole Editor certification.|
|25–26 Oct picker/reference/consent batch|`1c2df023568f6b729e5915a7522b0c2767d67c44`,`6ea2c112f173a09253f6588dace0e8e4b17d5779`,`b17d10295743fc4ed75d3eb4b54bbd3f399b6ce5`|78 successful scoped cases:16 batch(broker 13, validator 2, reference 1), status 10, integration 52(All picker 3, Search image query 1, DataStore 4, registry 7, Wardrobe 37); 0 failures/errors/skips. Earlier intentional status RED/incorrect Wardrobe filter invocation not green. Reference-specific recreated-preferences fixture in-memory; generic DataStore has separate disk tests. Shared host callback uncommitted.|
|25 Oct permission prerequisite|`8add2779dd49184e97ac78d5eb00f17dab830f6b`; core:data manifest|`:core:data:lintDebug :app:processDebugManifest` exit 0,1m 56s; data 0 errors/0 warnings, merged permissions unchanged, ACCESS_NETWORK_STATE once. Closes earlier 2 MissingPermission errors. Earlier app lint 0 errors/111 warnings/4 hints, Wardrobe 0 errors/1 warning/2 hints, preferences 0/0 remain explicit. Not whole-project lint.|
|26 Oct model recovery/readiness|`cc49ec5d8c3231601ea3af088abb578d7da89cce`; ModelPacks, ModelsTest, recovery test, doc|Old-downloader RED 10 cases/6 expected failures, byte restoration checked. Full core:ml test/compile/lint GREEN exit 0,1m 28s:27 cases(Recovery 10, Manager 8, Geometry 2, Vector 7),0 failures/errors/skips. Lint 0 errors/10 existing warnings(StaticFieldLeak 1, UsableSpace 1, UseKtx 8). Final manager-test format only wrapping/comma. Fake HTTP/tiny artifacts; no weight download/inference.|
|26 Oct Settings access|Four-file component committed `d7d5c739412d16aaa18e766602c208204448faa8`; root integration saved/uncommitted|Final focused gate exit 0,2m 9s; app compile; 12 tests/0 failures/errors/skips:RootSettingsNavigation 3, RootSettingsAction 2, AllScreen 4, FoldersScreen 1, ExploreSettings 1, SettingsEntryContinuity 1.20 frozen hashes matched before curation. Labeled 48dp action and large-font light/dark-RTL checks. Host prerequisites absent HEAD; no isolated-HEAD/device/whole Settings claim.|
|26 Oct durable Search setup|Saved/uncommitted app AI, onboarding, WorkManager, authoritative read, test-resource convention|Final focused gate exit 0,1m 9s; app/onboarding compilation; 36 cases/0 failures/errors/skips:coordinator 15, real WorkManager DB/request 2, controller 17, actual Compose feedback 1, authoritative read 1. Independent review passed; race/stale-cache/restored-People observed RED first.20-path final freeze. Sole post-test difference approved resource copy “Search setup saved. Keep browsing.” then compiled into latest APK. Bootstrap source-reviewed, not runtime qualified. No whole-suite/lint/download/inference claim.|

|11 Nov baseline integration|`1a1d500` plus groups `0933246`/`05d6755`/`5560e37`/`f5a760e`|Saved tree protected (`validation/wip-baseline-2026-11-10/`), curated into five dependency-ordered commits; `:app:compileDebugKotlin` BUILD SUCCESSFUL (26 s). Broad `testDebugUnitTest`: 670 tests/1 failure/1 skip in 106 suites; failure `PeopleFlowsTest.reviewDecisionAdvancesAndUndoReturnsTheSameCandidate` fixed in `beab4ed` (PeopleFlowsTest green); People screenshot suite hangs in this host environment and was stopped. Not a clean-HEAD/whole-app claim.|
|11 Nov feature lanes|`48349ce` Settings AI, `7817241` Collections, `9c92389` Viewer understanding|`:app:compileDebugKotlin` green. Focused tests 0 failures: Settings/app 126 cases (incl. Settings factory/truth/WorkManager mapping), FoldersScreenTest + RootNavigationTest, full `core:data` and `feature:viewer` suites (incl. screenshots), ViewerAiSetupNavigationTest. Device: Settings real readiness, Collections tab, Viewer Understand routing, Changed-settings layout, Coverage differentiation + keyboard collapse, Back slide.|
|11 Nov indexing root causes + proof|Session changes in `core/ml`, `core/ml-scheduler`, `core/data`, `app` (uncommitted at write time)|Device Pixel 11 Pro API 37, 13,779 photos, pinned EmbeddingGemma verified (387,710,976 B + `.ok`). Fixed FGS `type none`, window-before-enqueue, DAG absent-model scheduling, load admission, lane-ban/duty veto, transient-wait cancellation, CPU fallback. Evidence: model `open`/warm-up on CPU; **42+ `EmbedImage done dims=768`** and committed `media_vectors` in one run; `INDEX_STATE` shows `FinishingNow`, Visual done increasing. Limits: not full 13.7k, no search-result/relevance qualification, no GPU/NPU success, no benchmarks, no full suite/lint after the changes.|
|11 Nov background understanding + notification|`core/ml` work/service/models, `core/ml-scheduler` Governor, `core/data` gateway, `app` host (committed in this pass)|Device Pixel 11 Pro API 37. Root cause: no `AppVisible`/`ScreenOn` signals reached `Governor`, so `mode=Still` and the 30 ms cap vetoed 45 ms C3 work; after signals, a cold 9.8 s sample exceeded the 1 s ScreenOff cap. Fixed by forwarding visibility/screen state, sending it from `IndexWorker`, and giving Background/ScreenOff C3 the 15 s bulk cap. Evidence: `LumaBackend text=cpu vision=cpu`; background `EmbedImage done 819..837 dims=768`; `dumpsys notification` shows `Understanding your photos`, `829 of 13,779 · Continues while you're away.`, progress 829/13779, `ONGOING|ONLY_ALERT_ONCE|SILENT`, LOW importance, private + public version. `GovernorTest` updated and green. Known limits: removal-on-return not visually observed (device locked); permission granted via adb for qualification; `:core:ml-scheduler:test` still has four simulation failures (Hot vs OnDisk; three 1-minute virtual-time timeouts); no full suite/lint yet.|
|11 Nov AI runtime (`e1ad1f2`)|`core/model` DTOs + `core/ml` models/pipeline/service/client/ledger + `core/ml-scheduler` DAG/Wire/AIDL|PP-OCRv6 Small (det/rec/vocab) and RF-DETR Nano packs pinned; OCR slots, DB/CTC engine, `ocr.latin` bulk node, `MlTask.Ocr`, ledger v2 and `ocrPage`; RF-DETR split-graph runner/executor and `objectPage`; `FaceResults` + `facePage`; corrected ArcFace landmark order (channel order was still BGR at this commit); DAG rebuild + always-on dependent backfill. Device: all four packs downloaded/verified; RF-DETR log shows `A args_0[1,3,384,384] -> output_0[1,576,91], output_1[1,576,4], output_2[1,576,256]; B args_0[1,576,256], args_1[1,300,4] -> output_0[1,300,4], output_1[1,300,91]`. `:core:ml` model+OCR subset 82 tests/0 failures. CPU at that date; the GPU compile failure is graph-level (`TRANSPOSE_CONV`), not a platform conclusion, and no GPU OCR run exists. See [04-failures](../research/embedding-acceleration/04-failures.md).|
|11 Nov AI catalog/search/UI (`d1bf179`)|`core/database` schema v3, `core/data` analysis/objects/OCR/people/search, `feature/search`, `feature/viewer`|`media_objects` + migration v3 + revision triggers; paged OCR/object/face ingestion; object literal search with `Thing` evidence; real Things space; Documents has-text scope; Viewer OCR text/objects. Fixed a transport bug: catalog decoded `:ml` float32 identities big-endian, making all faces near-orthogonal (max cosine 0.16); after the little-endian fix max 0.785, median 0.569. `:core:data` 114 tests/0 failures, `:feature:search` 49/0. Device catalog: 1,831 vectors, 1,099 object rows over 685 distinct photos (726 = `detect.obj` done), 49 text rows, 212 faces, 10 persons, 135 clusters. Partial index; no visual UI walk.|
|11 Nov model management (`6d1a227`)|`feature/settings` AI, `app/settings` pack monitor/actions/specs, `ModelDownloadWorker`, registry, debug hooks|Every catalog pack has real states and download/retry/cancel/remove/verify/reinstall/update; shadow promotion only after full verification; per-pack unique work; readiness link; static model count removed. `:app` Settings suite 36 tests/0 failures. Device: packs downloaded and `files/models/{search,objects,people,text}` verified with `.ok` markers; `RESET_PACK`+`DOWNLOAD_PACK` re-downloaded people. No network-failure matrix or storage-exhaustion run.|
|11 Nov later pass — All trash (uncommitted)|`feature/all` `AllTrash.kt`, `AllViewModel`, `SelectionState`, `AllSheets`, strings, tests|Code + JVM/Robolectric tests: `AllScreenTest` (trash asks, moves the real row, Undo restores, cancel keeps selection, select-all resolves the timeline, Recently Deleted opens), `AllTrashControllerTest` (grant/deny/failure/unknown ticket/token), `SelectionStateTest`. **Not device-verified:** no restore, delete-forever, empty-trash, system-consent or process-death run; no build recorded for the slice.|
|11 Nov later pass — Viewer open-flash fix (uncommitted)|`feature/viewer/image/ThumbPlacement.kt`, `ViewerPhoto.kt`, `ViewerPhotoScreenshotTest`|Root cause: the placeholder stretched the outermost thumbnail strip into bands the thumbnail has no pixels for. It now draws the true centre crop (`ThumbPlacement.squareIn`). `ThumbPlacementTest` pins centre, uniform scale and the preview's crop. **Not device-verified:** no 120 Hz recording; a screenshot test does not prove the transient is gone.|
|11 Nov later pass — video editor (uncommitted)|`feature/editor/video/*`, `VideoEditorNavigation/ViewModel`, `app/navigation/LumaNavDisplay.kt`, `ViewerDestination.VideoEditor`|Trim in/out with measured frame snap, mute, frame-difference "Suggest a moment", stream-copy export with keyframe-shift disclosure, draft restore, stale-pending cleanup. Tests: `VideoEditStateTest`, `VideoTimelineMathTest`, `VideoMomentMathTest`, `VideoExportMathTest`, `VideoEditorViewModelTest`. Route and Viewer entry exist in the tree. **Not built or device-run:** no muxer, MediaStore publish or keyframe cut proof.|
|11 Nov later pass — Documents v4 (uncommitted)|`core/data/search/DocumentClassifier.kt`, `DocumentScoringTest`|Two sharp positive probes, three specific negatives, 0.05 margin, hard veto at ≥2 % largest-face area; non-photo rows are deleted from `media_documents`. `DocumentScoringTest` covers accept/reject and the veto. **Not device-verified:** the pulled DB is schema v3 and has no `media_documents` table; no v4 build has run.|
|11 Nov later pass — People duplicate-merge crash (uncommitted)|`DuplicatePersonMerger`, `CatalogPeopleRepository`, `DuplicatePersonMergerTest`, `MlResultsBridge`|Chained merge (2→1 then 3→2, the second targeting a deleted person) fixed by a sequential plan; stale `NotFound` targets are skipped instead of aborting ingestion; ingest is serialized by a mutex; bridge isolation added. `DuplicatePersonMergerTest.planNeverChainsOrReusesAPerson` pins it. **Not device-verified:** no People tap after the fix; the earlier SQLite prepare crash is separately fixed in `2e02172`.|
|11 Nov later pass — ArcFace RGB + re-embed (uncommitted)|`core/ml/pipeline/ImagePrep.kt`, `core/model/AnalysisVersions.kt`|`alignedFace` now feeds RGB (publisher `swapRB=True`, mean=std=127.5) instead of BGR; producer identity is `faces.yunet-buffalo_s@2023mar-rgb`, so existing identities are invalidated and must re-embed. Earlier 212-face analysis under BGR: 34 % same-person vs 5.7 % different-person cleared 0.57 - weak separation, not a labelled evaluation. **No post-RGB measurement, no threshold recalibration, no device re-embed run recorded.**|
|11 Nov later pass — background indexing robustness (uncommitted)|`core/ml/work/IndexWork.kt`, `core/ml-scheduler/Governor.kt`, `MlRuntime.kt`, `MlLog.kt`, `core/data/ml/CoreMlGateway.kt`, `AnalysisPaging.kt`, `IndexWindowSettleTest`, `GovernorTest`|Worker ends a window only when `bulkRemaining == 0` after a 20 s cold grace (or Paused / a non-`DeviceInUse` wait), otherwise `retry`; WorkManager is armed before the whole-library plan with a 60 s plan bound; bulk streams catch per-node failures and log through `MlLog`; Governor clears lane bans, overrun suspicion and batch shrink in Background/ScreenOff; analysis polling backs off to 15 s and vector polling to 10 s, with a 15 s pause while hidden. Device-observed on Pixel 9: notification re-posts after open→close and the count rises; charging recognized; retries linear. **Limit:** the process is still frozen while cached; see the next row.|
|11 Nov later pass — `:ml` freeze and binder kill (device, Pixel 9)|`IndexWork`, `CoreMlGateway`, `AnalysisPaging`, system exit record|`dumpsys activity processes` showed the `:ml` process `isFrozen=true` mid-embedding: 0 % CPU, all 46 threads asleep; the invoke completed only when Gallery returned to the foreground. The app's exit record read `EXCESSIVE RESOURCE USAGE / EXCESSIVE CPU USAGE — excessive binder traffic during cached`. Four result streams polled once per second. **Conclusion:** background indexing cannot progress while frozen; a foreground service for the bulk window is the pending fix, and the dirty tree's `setForeground` attempt is unverified.|
|11 Nov later pass — GPU vision path (uncommitted)|`core/ml/models/EmbeddingBackend.kt`, `Slots.kt`, `pipeline/BulkExecutors.kt`, `service/MlHost.kt`, `EmbeddingBackendTest`|Encoder (5.2 MB, no constraint, fp16) and adapter (11.8 KB, CPU) are parsed separately, so the adapter no longer vetoes GPU; accelerated invokes are bounded by a 20 s/10 s watchdog with 2 s grace, CPU retry, abandoned-invoke recovery and `CheckpointRequested` on timeout; debug-only `SET_EMBEDDING_BACKEND` writer and `EMBED_BAKEOFF` exist. Default remains CPU. **Not built or run:** no GPU bake-off, no cosine parity, no latency, no speedup claim. The 224 `STABLEHLO_COMPOSITE` ops remain a partitioning risk.|

| 16 Nov GPU embedding space (`fbf51d8`, `82e2b9d`, `d8e6a8d`)|`gpu-index` merge: roles as intent, space journal + v8 migration, per-space indexes, FLOAT32 prep, persisted qualification, preemption, terminal search states|Pixel 9 build `2026-11-16 00:09:20`: GPU drain 32–50 images/min; query during drain `waitedMs=735 encodeMs=239 totalMs=974`, `unavailable=null`, semantic `hits=44 ms=290`; rows 1,991 → 2,047 → 2,095 across four bursts. Host: `:core:ml-scheduler:test` 70/0 (13 Nov run), focused suites and `:app:assembleDebug` green per the merge record. **Limits:** 2,095 of 23,550 at last check; no labelled retrieval gate; no 30-minute away drain; no benchmark. Config in [02-config](../research/embedding-acceleration/02-config.md).|

### Not verified (11 November later pass, historical) — do not claim

- **No build, full suite, lint or benchmark** exists for the uncommitted working tree (~80 paths at
  the start of this pass). The focused counts above are from earlier commits or JVM runs; four
  `ConductorSimulationTest` simulation failures remained at that date (the 13 November run recorded
  70/0).
- **No unlocked UI walk** of All trash/Recently Deleted, the Viewer open, the video editor,
  Documents/Things or People. No unlocked walk was possible during the 11 November checks;
  screenshots and tests are not taps.
- **No full-library index** on either device: about 1.8k of 13.8k visual on the Pixel 11 Pro; the
  Pixel 9 index is freshly partial and cannot drain while `:ml` is frozen.
- **At that date, no GPU/NPU parity, latency or speedup.** The bake-off had not been built or run;
  `litert-gpu` was absent; CPU was the default. The 16 November row supersedes this for GPU; NPU
  remains out of scope on G4.
- **No post-RGB face measurement.** The 34 %/5.7 % separation was measured under BGR; the 0.57
  threshold has not been recalibrated and no identity/naming quality is established.
- **No device proof for Documents v4.** The device DB is schema v3 and has no `media_documents`.
- **No device proof for trash, video export or the Viewer flash fix.**
- **No multi-device artifact.** The latest identified APK is 26 October and predates the AI wave;
  four packaged ABIs do not prove AI support on any device.
- **No real notification-permission dialog tap.** It was granted via adb for qualification.
- **No full-index search relevance.** No labelled query set exists; partial rows are not ranking
  quality.

Earlier useful commits: `24d08c7` generation HTTP cancellation,`d39e3d3` segmented-control height,`0384323` Search empty fallback,`48204d9` Viewer shutter/pager fixture. They do not qualify whole modules. Saved image-vector lifecycle/catalog clustering tests from 11 October establish narrow historical regression scope; model recovery does not commit the whole ML integration.

## Failures and supersession

Build 47(11 Oct) ended **FAILED**,1m 43s, not merely pending: app compilation completed; reference Skip 1/1 failure, picker broker 7/1 failure. Focused manager 8, redaction 3, validator 2, image-vector lifecycle 6, People clustering 5, People consent 1 had 0 failures/errors. Later closures above supersede named failures, not the failed build verdict. Build 25 interrupted lint/telemetry hard-cap failure are superseded only within build 34's explicit scope. Broader historical failures cannot be declared resolved from compilation/old XML alone.

## APK provenance

Hashes are SHA-256. Binaries/weights are not normal source artifacts and may be absent in a fresh clone. Rebuild from an explicitly reconciled source snapshot; saved-tree APK does not imply reproducible clean-HEAD build.

|Artifact/date|Identity|What it proves|
|---|---|---|
|Pixel 9 build 40,11 Oct|`167EC9273840ACADEED5F7942339C067163B8D392BF1600B2A2AFE6F53F7AD2E`|Installed/copied Downloads/Luma-latest.apk with matching device hash. Unlocked dark All/Explore empty-state/Search/image-query picker observed. Predates later source; no complete Wardrobe, cancel-return, rotation, light, accessibility, benchmark claim.|
|Batch 2 debug,25 Oct|`3FBEA1AE19F0F757BBA881EA82A2FC32BA76A979DAF279F0588A40DD15612EDC`; 353,387,242 bytes|Assemble passed. Android 16/API 36 emulator 1080×2400 install Success/start Status ok; settled Welcome screenshot, live PID/top-resumed, no Gallery PID crash. No interaction/permission grant: not picker/Skip/model proof.|
|Gallery-universal.apk,26 Oct|`54F38C131BC85F7F012EF4445B4E8906EB8AF0772FF2F45636BB9A4DFD156517`; 349,003,387 bytes|Fresh assemble/forced packaging plus 26 focused cases:broker 13, validator 2, status 10, reference 1; 0 failures/errors/skips. Baseline packaging **excludes `cc49ec5`, new Settings access, durable setup**. Repackaging does not imply new AI. No new install/runtime/inference.|
|Gallery-settings-ai-setup.apk,26 Oct; latest|`721C8B82C1B0292EB805A516991D468ECFA530C7F82C96B78BF5A6D861A4A27A`; 351,515,037 bytes|HEAD `591490c` plus saved integration:root Settings, durable setup, `cc49ec5`. `:app:assembleDebug --no-daemon --max-workers=2` exit 0,54s,396 tasks/20 executed, code/resources packaged. Prior separate Settings 12/AI 36 reused, not rerun or summed as coverage. No install/runtime/inference/physical performance.|

Both 26 October packages: `app.luma.gallery.debug`, version 0.1.0/code 1, minSDK 29(Android 10+), target 37, ABIs `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`. APK Signature Scheme v2 verified; same debug certificate SHA-256 `b6f8621aa138cca63071f7a76bd3100272abfd18e3de1328f6fda56e8ab4ea23`.16KB ZIP/native ELF alignment passed(latest 32 libraries, all PT_LOAD>=16384). Packaging checks do not establish model/device execution; 32-bit AI unsupported/unqualified. Debug signing is not release signing.

**No 11 November artifact exists.** The AI wave and the uncommitted working tree were exercised through
debug installs on the Pixel 11 Pro and Pixel 9; there is no new hash, size or signing record to add
here.

**18–19 November 2026 (current).** The identified daily-driver artifacts, all debug-signed
`app.luma.gallery.debug`: the combined schema-10 wave APK (SHA-256
`ab9b00e2d98911e6ae25be2bd7a3cfcb42c0edee6776911a28b9b6dfa48d89ff`, 210,031,953 bytes, installed in
place 18 November 21:20), superseded by the regroup build (APK `7e66b2ad…`, 210,035,965 bytes,
installed for the `ccd2b7d` device proof), then the delete-reseed healing build (`74897ff`,
device-proven 19 November; see the 19 November section). A signed multi-device release artifact
remains open.

**12 November 2026 — emulator walk and the fixes it drove.** `Medium_Phone` AVD (API 36,
x86_64, 1080×2400), debug APK with a 30,000-item synthetic library. 68 screenshots and the full
report are in `validation/emulator-2026-11-12/`. No crash, no ANR, no `FATAL EXCEPTION`; counts
reconciled exactly (30,000 ↔ 29,999 ↔ trash 1); selection/trash/cancel/undo, Recently deleted +
restore, viewer + details, Folders, Explore, People (including the repaired "Name a face" picker),
Collections, Search/Coverage/Filters, Settings/Library/Privacy/Storage/About and the video viewer
were all exercised. Defects found and fixed from it: the dead Appearance→Theme setting, People
coverage reading "Not available on this build" with consent on, nine ghost result tiles on empty
search, clipped coverage sentence and Filters footer, Explore→Documents hijacking to Settings,
duplicated/contradictory Storage copy and a 100 %-looking bar with a destructive action at 0 B,
clipped viewer-details bottom row and folder subtitle, dark status-bar icons on the black viewer,
and placeholder frames reading as loading in People empty states. Theme, Search, Storage and
Viewer/Folders fixes were compiled and their focused tests pass; the emulator re-check of the
fixed screens is the next step.

## Reusing evidence

Follow [Windows setup](windows.md), adapt local paths. One Gradle invocation at a time. Historical decisive gates were focused Editor and ML module test/compile/lint, the permission gate above, and:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests app.luma.app.ai.SearchSetupCoordinatorTest --tests app.luma.app.ai.WorkManagerSearchDownloadTest :feature:onboarding:testDebugUnitTest --tests app.luma.feature.onboarding.ai.AiAwakeningControllerTest --tests app.luma.feature.onboarding.ai.AiConsentFeedbackTest :core:preferences:testDebugUnitTest --tests app.luma.core.preferences.AuthoritativeSettingsReadTest --continue --no-daemon --max-workers=2
```

Future regression command, not a request to run during docs reconciliation. Settings 12 is a separate scoped navigation/component/UI run. At implementation resumption record actual command, source hashes/commit, exit, count/failures/errors/skips, lint findings, device/workload, limits. Reports were inspected for this ledger; prior PASS is not fresh verification of subsequent edits. Focus checks, then affected integration/lint at coherent freeze. Do not rerun Gradle merely to update docs.

**12–13 November 2026 — interaction pass.** Five user-reported bugs were fixed with regression
tests and committed (`c710469`…`c268b8f`): the viewer pager is anchored by media id so a window
prepend can no longer open a neighbour (`ViewerPagerAnchorTest`); share/edit resolve the settled id
at click time; a long press selects exactly the pressed photo (touch-slop arming in
`GridDragSelect`); thumbnails store the whole frame (`ThumbnailFrame`, `_f2` disk tag) so the viewer
does not flash a square crop; the video preview letterboxes at the clip's aspect
(`VideoPreviewMath`). The selection→viewer expand flow shipped with a persistent Select/Deselect
pill and a sticky selection. Evidence: `:core:imageloading` 31, `:feature:viewer` 152,
`:feature:all` 41, `:feature:editor` 188, `:app` 90 tests, 0 failures; `:app:assembleDebug` green;
APK 378,335,568 bytes, four ABIs, debug-signed, packaged content verified. Not verified: any of it on
physical photos, the 30+ minute away run, anamorphic video, font scale 2.0, per-cell benchmark cost.
The interaction audit and its open device checks are in `ux-audit-2026-11-12.md`.

A review of the thumbnail change found and corrected a regression before device use: the first
implementation clamped the long side while pinning the short side, which changed the aspect ratio
(a panorama was stored as a squashed 2:1 frame, so the grid crop was distorted and the viewer
placeholder letterboxed inside the photo's fit rect). `ThumbnailFrame` now keeps the source aspect
and bounds the **area** at 4× the square cell (`MAX_AREA_RATIO`), shrinking both sides for extreme
panoramas; the short side stays high enough for `ThumbnailPipeline.peek` to accept the frame. Unit
tests assert aspect truth, the area budget and the peek threshold from 1:1 to 32:1.

Open: the current tree's full tests/lint, current-source native visual/behavior across
themes/restoration, full pinned index/query, post-RGB People quality, Documents v4 on device,
video-editor export, multi-device packaging, physical benchmarks/profiles and the heavy telemetry
soak. The `:ml` background freeze has a fix (`IndexingForegroundService`) that was observed keeping
the process `prcp` while hidden; the 30-minute away run is still outstanding. Numeric budgets remain
targets.

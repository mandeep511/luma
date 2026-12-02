# Verification and artifact ledger

Portable reconciliation. Historical results apply to frozen source and are not whole-app
coverage; the device is named in each row — a **Pixel 11 Pro (API 37, 13,779 photos)** for the 11
November AI wave, and the owner's **Pixel 9 (API 37, 23,516 photos, serial `51031VDAQ0008S`)** for
everything since. Earlier rows describe their frozen snapshot; the **26 November section is
the current integration evidence**. Under U36 stale logs/checkpoints may be removed after
consolidation; the original transfer ZIP is preserved. Exact commands/limits are in the
[session records](session-2026-11-11.md) and commit messages; this ledger records outcomes, not
transcripts. Do not rerun Gradle merely to update docs.

## 26 November 2026 - capacity, generation-level attachment and the anchor band

Indexing resumed after the 25 November consolidation, and the catalog grew from 12,346 to
**17,141 faces** (15,301 current-vector, visible). The v15 generation was stale: complete on 13,519
faces while 1,617 observations were ungrouped and 3,711 sat ambiguous. Comparable faces had passed
the old 12,000 bound, so the policy refused to publish.

- Raised the bounded capacity to 20,000 comparable faces (`PeopleRebuildPolicy.MAX_FACES`,
  `PeopleCohesion.Config.maxFaces`), bumped to v16, then v17/v18 as the pipeline changed.
- A full generation now always ends with the person-level exact pass inside the ingest lock
  (`attachStrongLocked`), instead of leaving it to a debug broadcast. On v18 the plan stopped at the
  8M comparison cap with `review=3,798`, `strong=138`, `strongCapped=true`; the pass then attached
  **186** faces.
- Added the reviewed "very strong anchor" band, opt-in for the person-level pass only: best >= .85,
  two supporting photos at >= .55, lead >= .15, with the same-photo, duplicate and cannot-link
  guards unchanged. Nine attached faces were inspected on screen and are the same person:
  `182260` .962, `188789` .948, `188794` .936, `183832` .918, `187534` .910, `182322` .899,
  `182491` .894, `193998` .861, `194376` .855.
- The anchor band is deliberately restricted to the person-level pass: the cluster pass still uses
  the .62 support edge, and the band's 1.1 default disables it entirely there.
- APK `17335253aaf9c948a2604785d3aedf9fa178ba1889b06a5ef883f5ef47a0626c`, 212,651,314 bytes,
  `lastUpdateTime` 26 November 2026 17:09:49 IST; device hash matches.
- v18 marker complete on **17,141** faces. Final: **391 people / 388 visible, 3,474 ambiguous
  (2,235 current-vector), 30 Not-a-face, 0 empty unnamed, 0 anchored cluster ids, 0 orphan
  clusters**; 1852 is **4/4** and 2022 **3/3** with CANNOT_LINK both ways.
- 173 unowned two-photo clusters remain; their best match to any person is **.454**, so none is a
  person overlap. The 33 remaining `>= .68` candidates are explained: 16 have the person already on
  that photo (duplicate detection or a different person in a group/collage), 10 are second faces on
  a photo whose first face attached in the same pass, and 7 fall below the support/anchor evidence.
- The source now repeats the person-level pass until it stops moving (bounded to 3 rounds) and bumps
  to generation v19, which converges those 10 unlocked faces. People tests are **114, 0 failures**
  (three new anchor-band cases and the capacity test). The phone disconnected before the v19 device
  run, so v18 remains the installed artifact.

**22:05 device run and the marker ordering.** On the next window the v19 plan ran on 17,290 faces
and stopped at the comparison cap again (`review=3,868`, `strong=0`, `strongCapped=true`), but the
process was killed at 18:38 before the person-level pass logged an attachment. The generation
marker had already been written inside the publication transaction, so the catalog claimed v19
complete with the pass never done. The marker and count are now written **after** the pass
(`people.regroup.batch.v20`): a kill in that window leaves the generation incomplete, and the next
maintenance run replans instead of adopting it. People tests remain **114, 0 failures**;
`core:data:compileDebugKotlin` and `:app:assembleDebug` are green. The v20 device run is pending:
Gallery must stay in the foreground for the full plan and pass, and the owner was using other apps
at install time.

**26 November - Explore spaces are reversible.** Removing People from Explore could not be undone:
`chooseSpace` opened a setup kind's task without adding the space, so People/Wardrobe/Collections
returned unchanged from setup. The add sheet is now a **Spaces** sheet with one switch per space
(On Explore / Off), a setup kind is added before its task opens, and Edit keeps pin and move only.
`feature:search` tests **102, 0 failures**, including `aRemovedSpaceCanBeChosenAgain`; `core:data`
Explore tests **5, 0 failures**, including removal keeps the kind addable. Installed in the 22:05:54
build above.

**22:30 - durable People maintenance.** The v20 generation completed with the marker written after
the person-level pass: **17,290 faces**, the pass attached **219**, ambiguous fell **3,727 -> 3,508**
(2,265 current-vector), **397 people / 394 visible**, 30 Not-a-face, 0 empty unnamed, 0 orphan,
175 unowned two-photo pairs, 1852 **4/4** and 2022 **3/3**. Two independent DB copies then passed
`pragma integrity_check` (the first copy raced a WAL checkpoint and was discarded).

`PeopleMaintenanceWorker` is now a long-running **foreground** worker: `setForeground` runs before
the plan, so WorkManager's ten-minute limit and the cached-process freezer no longer cancel the
second half of a generation. It is scheduled once per process start plus a **six-hour periodic**
revisit (battery not low); the due gate stands down without posting anything. Device evidence:

- WorkManager rows: periodic `interval_duration=21,600,000` **ENQUEUED**; one-time **SUCCEEDED**.
- A no-work run logged `durable maintenance skipped: nothing due` and posted no notification.
- A forced qualification run (`RUN_PEOPLE_MAINTENANCE --ez force true`, debug builds only) promoted
  WorkManager's `SystemForegroundService`: `isForeground=true types=0x1`, channel `people_refresh`,
  title "Refreshing people", text "Grouping faces. You can keep using your phone.", flags
  `ONGOING_EVENT|FOREGROUND_SERVICE|SILENT`.
- That run finished while Instagram was the top activity: plan published on 17,326 faces, the
  person-level pass attached **368**, `durable maintenance completed changed=true`, the marker
  moved to **17,326** (after the pass), the notification and service cleared, and the periodic row
  stayed ENQUEUED.

**The 175-pair visual pass (same session).** All 22 pair sheets were opened. 166 pairs are real
people; the remaining 9 clusters were printed matter and were cleared with Not-a-face, **35 faces**
in total:

- cartoon family illustration (media 16053/16055, 8 faces);
- SS Mobile Diwali ad banner models (media 13, 2);
- college merit-list poster (media 13061, 6);
- Aadhaar ID cards (media 11270/16416, 2);
- birthday-invitation-card performers (media 14719/15794, 7);
- memorial/framed printed portraits of two different men (media 10893/14123, 2);
- political-banner unowned printed heads (media 7763/7764, 7);
- one hexagon ID portrait (media 13239, 1).

Printed faces that correspond to a real attendee already in the catalog (the banner grid carrying
p1872/p1869/p1814/...) were deliberately **kept**: the face and the person are the same identity,
and clearing them would delete genuine evidence. Pair count fell **175 -> 166**; seven clusters were
cleared entirely and two mixed clusters kept only their real face. No new cluster appeared.

Final audit: **398 people / 395 visible, 17,326 faces, 3,503 ambiguous (2,260 current-vector),
65 Not-a-face, 0 empty unnamed, 0 anchored, 0 orphan, 166 unowned pairs**, 1852 **4/4**, 2022
**3/3**, marker v20 complete on 17,326. The 28 remaining `>= .68` candidates were opened as a
contact sheet: every one is either a second face on a group photo that already contains the person
(the same-photo guard) or single-support evidence below the reviewed .85 anchor. No wrong identity
appeared.

**Person-neighbour overlap.** The closest automatic pair was opened at full album size. 2340
(5 photos) and 2369 (12) are the same demographic but clearly **two different women** - correct to
keep separate. 1852/2022 remains the deliberate split. 2395/2411 is a one-photo, constraint-backed
fragment, not a group.

2384 (18 photos) and 2413 (12), centroid .78 with no shared photo, were then compared as
side-by-side crops at 320 px. The four strongest cross-pairs are `.735` (191219-191599), `.729`
(191208-187725), `.709` (183940-187749) and `.670` (183122-187737). Every 2413 sample is a soft,
outdoor market shot; 2384 is sharp, indoor, often with a red tilak. The two men share the dense
beard, glasses and beanie style and could be one man on a trip, but the match distribution is thin
(only two pairs above .72 across 30 faces). The duplicate pass's evidence-weighted gate (.66
nearest, .58 centroid, shared-photo veto) did not merge them. **Recorded as an accepted lookalike**:
kept separate rather than risk a wrong 30-face merge; a manual Merge remains available.

**The five largest named albums at the 17k state.** Contact sheets were opened for 599 (2,899
faces), 600 (1,577), 602 (1,018), 620 (560) and 1709 (950), 15-16 members each, including the
lowest-cosine tiles. All sampled members are the correct identity; the weak tiles are profiles,
motion blur, coloured light or a younger/older appearance of the same person. No cross-contamination
between the five was found in this sample. Cohesion is low by design for the largest people (599
.500, 620 .472) because appearance modes vary across years; it is not evidence of mixing.

**Attempted rule rejected.** Excluding faces whose media has a current `media_documents` row looked
like the durable fix for ID-card and document faces. The catalog holds only **17** such faces, and
**six are already attached to real people** (599, 1709, 1743, 1826, 1864, 2008) through photos that
the document classifier also accepts. A blanket exclusion would detach genuine faces. The classifier
is not a printed-matter detector, so the cleanup stays data-level (Not-a-face) and the policy is
recorded in the People feature doc.

Fresh re-audit after the lookalike decision: new DB copies, `pragma integrity_check = ok`, counts
unchanged - **398 people / 395 visible, 17,326 faces, 3,503 ambiguous (2,260 current-vector), 65
Not-a-face, 0 empty/anchor/orphan, 166 unowned pairs, 28 strong candidates, 1852 4/4, 2022 3/3**,
marker v20 complete on 17,326.

People tests are **115, 0 failures**, including the new due-gate test.

**27 November 2026 - refresh speed and the 599 split.** A forced full refresh on 17,326 faces took
**4m09s**: the plan ran twice (241 s + 188 s) because indexing added faces and the exact-snapshot
check discarded the first plan, and the batch spent **81.6 s** in the ladder and **27.9 s** in the
divergent two-way split. Fixes, in the installed build:

- routine refresh is incremental: 50-399 new faces run only the person-level attach and advance the
  marker; a full clean rebuild is kept for a generation change, a deletion or a 400+ backlog;
- the ladder gate is per level (`(1-level)/2*512 + 32` sign bits) and passing pairs are generated
  in parallel before the deterministic sequential merge;
- the divergent split skips clusters above 512 faces;
- a purely additive new face no longer aborts a running plan;
- the person pass uses farthest-point representatives with a `.55` prefilter and an 8-host
  shortlist instead of an exact scan of every host and face.

The outliner host no longer stands down when the cluster contains a confirmed anchor - that was why
the 2,885-face cluster was invisible to the outlier pass and reported `outliers=0`. With the fix
the v23/v24 plan reported **`outliers=8`**, person 599 fell from **2,885 to 2,738** and stayed
there, and persons rose to **407**; the fragment veto kept the extracted series from being
re-adopted. The remaining measured after-state is pending: the app was killed during the forced
run while the phone was in use, so no second timing is claimed. People tests are **120, 0
failures**.

**Measured after the cache and incremental work.** Light refresh: **17.6 s** on its first scan (no
max-face marker yet) and **1.66 s** with no new faces; duplicate reconciliation: **9.9 s** (was
5m35s after the plan); full plan: **117 s** in one pass. The light path now records the newest face
id and scans only newer ambiguous faces, so routine refreshes do not re-examine the 3,600-face
Review pool. A full plan still covers everything. A later full refresh measured **108 s
end-to-end** (plan 69 s, reconciliation ~7 s, person pass 28 s).

**Edge faces at the extraction floor (27 November).** Three faces in 599 sat below the three-photo
extraction floor: a checkered-turban singleton, a yellow-shirt pair and a young striped-shirt face.
The checkered singleton and the cap trio were moved by eye, then the exact vectors showed the
mistake: the cap trio vs the suit group was .472, and the checkered singleton vs the checkered group
.205/-.009. MOVE_FACE trusts the reviewer, so it accepted different people. The correction restored
the cap man to his own three-photo person (2486), the singleton to a one-face person (2461), the
suit group to 4 (2502) and the checkered group to 5 (2511). The yellow pair and young striped face
remain accepted edge faces inside 599 below the extraction floor. Final 599: 2,754 faces, **29**
below .35 (2 owner-confirmed children + profiles/blur/Holi/white-turban modes + those accepted
faces); the four groups have zero below .35. One invisible empty unnamed shell (2450) remains,
held by the protective CANNOT_LINK rows from the reviewed moves.

**The clean rebuild after the correction.** With Gallery in the foreground, one full generation ran
end-to-end in **142 s** (plan 86 s, reconciliation ~11 s, person pass 42 s). It preserved the
correction exactly: **2502 = 4, 2511 = 5, 2486 = 3, 2461 = 1**, each with zero faces below .35;
person 599 = 2,745 faces with **29** below .35. Totals: **411 people / 407 visible, 17,326 faces,
3,623 ambiguous, 66 Not-a-face, one empty unnamed shell (2450)**; 1852 3/3, 2022 4/4. The three
accepted edge faces were re-checked against every other person: their best outside 599 is .354,
.348 and .338 with **zero** supporting photos, so there is no identity to move them to; they remain
accepted inside 599 below the extraction floor. The one-face person 2461 is the reviewed lookalike
singleton; the 2450 shell has no faces and no UI, and the prune keeps constraint-referenced persons
by contract.

**Post-v25 full screen.** Person 599 holds 2,749 faces; **33** are below .35 to its centroid -
profiles, blur, Holi/white-turban modes of the same man, the two owner-confirmed children, and a
few one/two-photo edge faces below the three-photo extraction floor (a checkered-turban singleton,
a yellow-shirt pair, a young striped-shirt face). All ten extracted groups have **zero** faces
below .35. The 15 confirmed anchors in 599 were rendered: 13 are Mandeep's own modes and 2 are the
children; f182494 failed to fetch in the sheet but was reviewed when moved.

**1852 / 2022 correction.** The v25 refresh moved face 191063 (2023 WhatsApp) from 1852 to 2022.
The album check shows it is the younger woman: 1852 is 3/3 (olive-top older woman) and 2022 is
4/4; the protected three-photo cores did not reabsorb each other. This is a correction, not a
split failure.

People tests are **120, 0 failures**.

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

**25 November 2026 - smoothness and interaction pass.** Host evidence, current tree: `:app:testDebugUnitTest`, `:core:designsystem:testDebugUnitTest`, `:feature:folders:testDebugUnitTest`, `:feature:viewer:testDebugUnitTest` and `:app:assembleDebug` green in one invocation (505 tasks, 2m15s). Result XML: **671 tests, 0 failures, 0 errors, 0 skipped** across 104 suites. `:app:lintDebug` green after fixing the seven pre-existing test-only `UnrememberedMutableState` errors and the configuration-aware resource read in `Sources.kt`: **155 warnings, 7 hints, 0 errors**. APK `app/build/outputs/apk/debug/app-debug.apk`, 213,181,606 bytes. Changed scope: the viewer tile hold (≤180ms) and no-tile focus-in, tap-time opening rect, first-frame viewport seed, bounded 60s page cache for browsable child pages, All's deferred inserts under a viewer and stopped viewport sampler, FolderDetail's visibility-gated/coalesced catalog reads, Folders trash-badge continuity, People/Person/Review/RecentlyDeleted/Things skeletons, the 60dp dock with a pill-shaped press wash, one owned dock with hoisted pill springs, opaque 18%-parallax page push/back, and the root/Folders focus arrivals. **Not verified:** physical frame timing and the feel of the new durations, and full-library memory pressure of the 8-entry page cache.

**25 November 2026 - generic photo-grid hand-off (follow-up).** `core/designsystem/photo/PhotoGridTarget.kt` now owns the grid bridge (`PhotoGridTarget`, `LazyPhotoGridTarget`, `LocalPhotoGridTarget` holder) so no feature depends on another feature. Folder/collection detail, PersonDetail and search results register a target in the holder `:app` creates per navigation entry; the Folders root holder also covers the in-place list-detail grid. `:app` captures the opening rect on the tap event and passes the target of the entry **directly under the viewer** (All keeps `AllFirstGrid`). Host evidence: `:app:assembleDebug` green; `:core:designsystem`, `:feature:folders`, `:feature:people`, `:feature:search`, `:feature:viewer` and `:app` unit suites green in scoped runs - **842 tests, 0 failures, 0 errors, 0 skipped** across 141 result suites, including the new `PhotoGridTargetTest` (2/2: a visible tile's root rect matches its semantics rect within 1.5px, an absent id is null, and the hole is the same state the cells read). Earlier full suite: 671/0. `:app:lintDebug` after the change: **155 warnings, 7 hints, 0 errors**. APK rebuilt at 216,868,738 bytes. Device pass on Pixel 9 (`51031VDAQ0008S`): the new APK installed and cold-launched (`TotalTime: 1354`, MainActivity focused); the All screen rendered with the 60dp dock and the PersonDetail grid rendered 61 photos. A scripted blind tap opened an unnamed/blank person page instead of the intended photo, so that recording is **invalid**; the phone then moved to Instagram and the owner's 5-minute window ended. Therefore the physical frame timing and the actual folder/person/search flight remain **unmeasured**; the next device step is the prepared Macrobenchmark `realPhotoOpenAndClose` / `warmRootRoundTrips` journeys with the app in the foreground, not coordinate taps. Also unverified: whether the underlying grid stays composed under the overlay for every route (the holder is cleared on dispose, so a disposed grid fades honestly).

**25 November 2026 - audited P1 follow-ups.** (1) `PeopleInSearch.NameIndex` precomputes normalized name tokens when the people directory changes; `SearchController.refreshPeople` and its person-query preparation now read that index instead of re-normalizing every named person on each keystroke. (2) `DateRail`'s pointer input is keyed on `motion`/`scrub` only and refreshes its layout landmarks from a plain holder on each pointer event, so a discovery relayout can no longer cancel a scrub mid-finger. (3) Loading gaps closed: Choose Me, the Memories story, the Memories person page and Sources' activity block paint their shape/loading row instead of a blank body or a false "no recent activity"; `SourcesViewModel.activityLoaded` distinguishes the first answer from an empty list. Host evidence: `:feature:all`, `:feature:search`, `:feature:folders`, `:feature:people`, `:feature:memories`, `:core:designsystem` and `:app` unit suites green in one invocation - **1005 tests, 0 failures, 0 errors, 1 pre-existing skip** across 166 result suites; `:app:assembleDebug` green (APK 217,370,194 bytes); `:app:lintDebug` **155 warnings, 7 hints, 0 errors**. The physical Macrobenchmark remains blocked: `adb devices` was empty after the owner's 5-minute window, so no `warmRootRoundTrips` / `realPhotoOpenAndClose` traces exist yet. The benchmark path itself is ready: `:app:assembleBenchmark` (target APK `app-benchmark.apk`, 127,111,957 bytes) and `:benchmark:assembleBenchmark` (instrumentation APK 51,140,309 bytes) both build. The benchmark target is the separate `app.luma.gallery` package, so the phone needs that app installed, onboarded and granted photo access before `:benchmark:connectedBenchmarkAndroidTest` can run; that is an owner step, not something the debug app's data provides. Thumbnail-cache lock contention and the remaining P2 audit items are unchanged.

**25 November 2026 - cache read path and composition read (P2).** `ByteLruCache` no longer makes a Main-thread `get` wait for a decoder: an uncontended read takes the exact LRU order through `tryLock` and touches recency, and a contended read answers from a lock-free `ConcurrentHashMap` value index. `put`, `remove`, `trimToFraction` and `clear` update both structures inside one critical section, so the fast path never sees a half-applied insert. New `ByteLruCacheTest.concurrentPutsAndGetsLeaveOneConsistentIndex` drives 2,000 puts on a writer thread against 2,000 contended reads and then asserts the two indexes agree. `rememberSystemReducedMotion` now seeds from `ValueAnimator.areAnimatorsEnabled()` instead of a `Settings.Global` ContentResolver read during composition; the observer still picks up a real setting change. Host evidence: `:core:imageloading:testDebugUnitTest` **40 tests / 0 failures** (6 cache, 2 budgets, 10 scheduler, 3 decoder, 10 frame, 9 pipeline); the combined scoped suite (`imageloading`, `designsystem`, `viewer`, `all`, `search`, `folders`, `people`, `memories`, `app`) is **1045 tests, 0 failures, 0 errors, 1 pre-existing skip** across 172 suites. `:app:assembleDebug` green (APK 217,370,194 bytes, 23:06); `:app:assembleBenchmark` green (127,115,489 bytes, 23:09); `:benchmark:assembleBenchmark` still green (51,140,309 bytes; the test APK did not need a rebuild). `:app:lintDebug` back to **155 warnings, 7 hints, 0 errors** after dropping an `SDK_INT` guard lint called obsolete at minSdk 29. Physical Macrobenchmark remains blocked: `adb devices` is empty, and the `app.luma.gallery` benchmark target still needs onboarding and photo access on the Pixel.

**26 November 2026 - physical frame timings captured (Pixel 9, real library).** The benchmark target `app.luma.gallery` (release-like, `isDebuggable = false`, `profileable`) was installed over the existing package (no data cleared), granted `READ_MEDIA_IMAGES`/`READ_MEDIA_VIDEO`, and onboarded (first run, access, AI opt-out). `:benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.luma.benchmark.RealLibraryBenchmarks` then ran on device `51031VDAQ0008S` against 21,905 photos.

`warmRootRoundTrips` (5 iterations, 2 x All→Folders→Explore→All per iteration, `CompilationMode.Partial`, `StartupMode.WARM`, `FrameTimingMetric`):

| Metric | P50 | P90 | P95 | P99 |
|---|---|---|---|---|
| `frameDurationCpuMs` | 6.1 | 18.9 | 29.5 | 91.1 |
| `frameOverrunMs` | −6.7 | 13.4 | 30.8 | 92.4 |

frameCount min 67 / median 81 / max 87 per iteration. Traces: `benchmark/build/outputs/connected_android_test_additional_output/benchmark/connected/Pixel 9 - 17/RealLibraryBenchmarks_warmRootRoundTrips_iter00{0..4}_*.perfetto-trace`. Reading: the median frame is comfortable and under budget; the P95/P99 tail (30/91 ms) is the dropped-frame population during root switches and is the next thing to attribute in Perfetto (first-frame thumbnail work, page composition, or the dock/scaffold). This replaces the previous "unmeasured" status for root switches.

`realPhotoOpenAndClose` **failed** in the same run: after clicking a real All tile, the harness did not find its close control within 10 s. The app did not crash (no `app.luma.gallery` tombstone; crash buffer entries are the daily `app.luma.gallery.debug`). The harness matched English chrome copy (`By.desc("Back")`) and required it `enabled`; the viewer's controls are disabled until its open transition reaches `ViewerPhase.Open`. The viewer and the back control now carry stable resource ids (`viewer_root`, `viewer_close`; Compose test tags surface as res ids via `testTagsAsResourceId`), and `RealLibraryBenchmarks` waits for `viewer_root`, then for an enabled `viewer_close`, with distinct failure messages so the next run distinguishes "did not open" from "opened but never interactive". The viewer flight is therefore still **unmeasured**, and the next device window should rerun only this journey.

**26 November 2026 - attributing the warm-root tail.** Two host-side analyses of the five captured traces; both scripts live in `validation/smoothness-2026-11-25/` (`analyze-frames.ps1`, `trace-attrib.py`) and need no device.

Per-frame, from `app.luma.benchmark-benchmarkData.json` (`sampledMetrics.*.runs` holds one array per iteration):

| Iteration | frames | p50 | >16.6 ms | >33 ms | max | where |
|---|---|---|---|---|---|---|
| 0 | 75 | 5.3 | 5 | 2 | 112 | frames 69-72 (end of block: final All settle) |
| 1 | 81 | 9.2 | **30** | **12** | 92 | frames 8-39 (sustained, not at a switch boundary) |
| 2 | 87 | 4.7 | 4 | 0 | 30 | switches |
| 3 | 83 | 6.1 | 2 | 0 | 17 | switches |
| 4 | 67 | 7.2 | 6 | 0 | 27 | switches |

Trace Processor (Perfetto v59.1) on iteration 1, the stall:

- Jank types: 40 Buffer Stuffing, 19 SurfaceFlinger Scheduling, 14 App Deadline Missed, 3 resynced jitter; iteration 3: 59 Buffer Stuffing, 4 App Deadline Missed.
- Our main thread: `traversal` 527 ms / 82 frames, of which `postAndWait` (waiting for RenderThread) 410 ms; `draw-VRI` 519 ms; `Recomposer:recompose` 96 ms; `measureAndLayout` 66 ms; five `Choreographer#doFrame` spikes of 77, 76, 59, 31, 30 ms. Net UI-thread work per frame is about 6 ms, with the frame time dominated by waiting on RenderThread/SurfaceFlinger.
- Our process also spent 187 ms in `Compiling baseline`, 113 ms in one baseline JIT, and 38 ms in a young-gen GC inside the measured window. The benchmark APK does ship `assets/dexopt/baseline.prof` (15,966 B) and `.profm`.
- **Contamination:** the owner's daily `app.luma.gallery.debug` and its `:ml` process were active in every trace (1.7 s + 1.7 s CPU), alongside MediaProvider 1.3 s, Teams, Authenticator, Wellbeing (4.0 s on one thread) and CachedAppOptimizer. Iteration 1's stall is concurrent with that load; iteration 3, with the same background apps but less binder/JIT churn, has 0 frames over 33 ms.

Conclusion: this run cannot attribute the tail to the app's own frame work. Two actions follow: (1) re-run the journey with the daily debug install stopped and the phone idle - I will not force-stop the owner's app, so this needs his go-ahead; (2) our own ~300 ms of baseline compilation inside the window says the shipped profile does not cover the root-switch/photo-open paths, so `:app:generateReleaseBaselineProfile` should be regenerated for those journeys on a quiet device and re-measured.

`BaselineProfileGenerator` now records that journey (`visitRoots`: All → Folders → Explore → All twice, with the same readiness markers the benchmark uses) and the viewer helper waits on `viewer_root` / `viewer_close` rather than `By.desc("Back")`; `:baselineprofile:compileBenchmarkKotlin` is green. Regenerating the profile and re-running `warmRootRoundTrips` + `realPhotoOpenAndClose` are the two device jobs left.

**26 November 2026 - the writer-timeout crash is fixed at its cause.** `CatalogPeopleRepository.ingestLocked` ran a catalog-wide duplicate scan inside its delivery write transaction; on the 21,905-photo library that held the catalog's single writer past Room's 10 s acquire timeout, and Room's own invalidation-refresh coroutine then threw `SQLException: Timed out attempting to acquire a writer connection` and killed the process (tombstones at 21:52, 22:13, 23:51 on 25 November). The scan now runs immediately after the transaction commits, still under the ingest mutex, and the regroup snapshot (`regroupFaces` + `regroupConstraints` + `regroupPersons`) reads in `withReadTransaction` instead of taking the writer. Contract recorded as D35 and in `docs/features/people.md`; audit row K-25. Host evidence: `:core:data:testDebugUnitTest` **484 tests, 0 failures** across 87 suites, including `PeopleClusterIngestionTest` (14), `PeopleIncrementalPublicationTest`, `PeopleBatchTest` (7), `PeopleBatchConstraintRegressionTest` (4) and `DuplicatePersonMergerTest` (13). Device confirmation of the tombstone's absence still needs a People-indexing session on the phone.

**26 November 2026 - integrated build: D40 confirmed, one page arrival, video poster develop.** The combined tree (this session's D38/D39/D40 plus the parallel agent's page-budget, thumbnail-admission, viewport-prefetch and thumbnail-develop work) built, tested and installed at 16:19 (216,768,338 B).

- **D40 is confirmed on the phone.** The fresh dump (`acc-final.xml`) exposes **14 media tiles / 17 `all_grid` children** (previously 6 tiles); the blank full-height node is gone. Every visible row is reachable.
- **One entrance grammar (D41), with a deliberate exception.** `Modifier.lumaPageArrival(key)` (86% → 100% alpha, 6dp → 0 lift over **220 ms**, draw-phase only) is applied by `LumaRootScaffold` to the **whole content slot** - title, headers, scope tabs and list - while the dock, snackbar and overlays stay put. The clock starts on the page's **first placement**, so a page slower to compose than the animation still shows it. Folders and Explore use it; **All opts out**, because it is the home anchor and returning to it is the dock pill's travel. That resolves the owner's report that Folders arrived only below its tabs, Explore only below its title, and All not at all: one rule (spaces arrive, the anchor does not) instead of three half-entrances. The clock starts on the page's **first placement** so a slow first composition cannot swallow the entrance. A warm 30 fps capture (17:06 build) could not isolate the 14% dip from the page content: on the pearl canvas the 86% blend of an already-ivory page is nearly the same colour, and the 6dp lift is below reliable frame-diff detection at 30 fps. The owner's hand verdict is the signal for whether the whole-page lift reads; the modifier's 86% start and full settle are pinned by `LumaPageArrivalTest`.
- **Video poster develop.** The poster now fades out over the clip's first rendered frame (`ViewerVideoScreenshotTest.thePosterFadesOutWhenTheFirstFrameRenders`) instead of cutting: 180 ms (`FADE_REDUCED` 120 ms under reduced motion), alpha in `graphicsLayer`.
- **Viewer hole tests made honest.** `ViewerReturnTargetTest` relied on incidental draw passes that the faster motion no longer produced; the tests now force the frame they assert about (`drawFrame()`), and `onPageDrawn` keys the hole by media id, not by pager "current" state. 9/9 green.
- **Dock left untouched** per the owner: another agent has updated it and it now feels right.

Suites at their last runs: `:core:designsystem` **143** (including the parallel snackbar deck), `:feature:viewer` **307**, `:feature:all` **106**, `:feature:folders` **103**, `:feature:search` **100** - **759 tests, 0 failures**. The deck landed after the 17:06 install, so the phone does not have it yet.

**Snackbar deck triage (26 November).** `LumaSnackbarStackTest.theFrontCardsActionStillResolves` failed because the new deck animates its height and card offset in; the test tapped Undo mid-entrance and the injected touch missed the moving card. Invoking the same node's semantics action, or waiting for the entrance to settle then tapping, both produce `ActionPerformed` and remove the card. One-line test fix: `rule.waitForIdle()` before the tap. No product change; the deck's action path is sound. A stale Kotlin incremental cache in `:core:designsystem` also had to be dropped once before the suite would compile; the module then ran clean.

**26 November 2026 - the All grid's missing accessibility nodes were a full-size rail node.** The clean device dump (`acc-all3.xml`) showed a blank, description-less semantics node at `[0,425][954,2151]` - exactly the grid area - and the exported media tiles were only the rows **above and below** it (title + 6 dock-covered tiles out of ~15 visible). Source: `LumaDateScrubber`'s full-width drawing `Layout` had `contentDescription = bubbleText()`, which is empty at rest. Fix (D40): the drawing layer carries no semantics; the 48dp rail strip remains the only accessible date control and the bubble keeps its own click. New guard `AllScreenTest.noWideSilentSemanticsNodeCoversThePhotoGrid` fails on the old code with `Rect.fromLTRB(0.0, 252.0, 1081.0, 2191.0)` and passes with the fix. `:feature:all` **105 tests / 0 failures**, `:core:designsystem` **137 / 0**, debug APK rebuilt 15:26. Not installed and not re-dumped: the owner paused device testing, so the on-device tree is still unconfirmed after the fix.

**26 November 2026 - the tab-switch fix is verified on the phone.** The 05:40 debug APK was installed over the owner's data (`lastUpdateTime` 15:09) and recorded at 30 fps (`validation/smoothness-2026-11-25/tabs-fix.mp4`, `tabs-retention.mp4`, contact sheets `tabs-fix-*.png`, `tabs-retention-return.png`). Results:

- **Warm tab switches paint covers in the first frame.** All -> Folders -> Explore -> Folders: every Folders return after the first has its covers in the first captured frame, including while the sand dock pill is still gliding. No empty cards, no cover pop.
- **A return after 65 s away still paints instantly.** Folders -> All, 65 s idle, Folders: covers and the preserved scroll position are present in the first frame; no skeleton, no re-query flash. That is the device confirmation of D39 (session-retained root ViewModels; before the pin fix this window rebuilt the ViewModel).
- **The dock never disappears** across any of the switches (D37 confirmed in motion; the 60 dp press feel still needs the owner's hand verdict).
- **A cold process start** shows the intended `LumaSkeletonGrid` (six cover slots plus two label bars each) for about half a second, then covers. That is the cold catalog/decode path, not a returning page.

**All-grid accessibility still wrong, with a clean dump.** Force-stopped, relaunched, settled 3.5 s: `acc-all3.xml` has 49 nodes and only **6 media tiles**, all in the dock-covered bottom row (y 2151-2424), while `acc-all3.png` shows roughly 15 tiles filling the screen. `all_grid`'s children are the title item plus those 6 tiles; a blank `[0,425][954,2151]` sibling (the date-rail drawing layer's area) is present. The middle rows are still absent, so this is not a transient pinch/scroll state. Cause remains open; it is the reason the All-based benchmark journey cannot tap a photo.

**26 November 2026 - the page cache now actually retains pages, and roots survive the session.** A focused test with a 1.2 s uncomposed window showed the page cache kept the route but returned a **brand-new `FoldersViewModel`**. Cause: Navigation3's `ViewModelStoreProvider` is reference-counted, the host passes only `takeLast(activeKeys.size)` entries to `NavDisplay`, so a popped page's store loses its last reference (display pop `clearKey` plus composition disposal) and is removed. Fix (D39): `rememberPinnedPageStores` acquires one `ViewModelStoreProvider.ReferenceToken` per key the cache keeps and releases it only when the key leaves the cache; the host decorates with `ViewModelStoreNavEntryDecorator(provider)` over that provider. Roots (All/Folders/Explore) are also exempt from the 60 s TTL and the 8-page eviction, matching Photos' session-live tabs. `RootEntryCacheTest` now proves four behaviours: a real `FoldersRoute` round trip after 100 ms keeps the same ViewModel; a 1.2 s absence past the window keeps it; 14 competing folder pages never evict it; a child page whose TTL expires is still cleared. `:app:testDebugUnitTest` **135 tests, 0 failures**; debug APK rebuilt 05:40 (214,927,178 B). Device capture still pending - the phone was not attached.

**26 November 2026 - covers are painted from the row, not a second round trip; Google Photos' latency tricks re-read.** Two entries in one pass.

*Cover fix.* The owner's 30 fps switch capture showed Folders painting chrome plus **empty dark cover cards for ~3 frames (~100 ms) on every visit**. The rows were already there; each card then resolved `uri`/`revision` in a `LaunchedEffect`, one catalog trip per visible card. `Folder`/`MediaCollection` now carry `CoverImage(mediaId, uri, revision, rotationDegrees)` built by the listing query (`FolderDao.observeSummaries/observeSummary` and `LibraryDao`'s collection select join the cover's `media` row); `CoverRefs` and `rememberCover` are deleted, and a card binds its painter straight from the row. A cover that exists but has not decoded draws the shared `lumaSkeleton` sweep instead of a bare placeholder. Contract: D38. `:core:designsystem`, `:core:database`, `:core:data`, `:feature:folders` tests green and `:app:assembleDebug` built; **not yet installed** - the phone was not attached when the build finished, so the 30 fps re-capture is still pending.

*Google Photos 8.0 latency study.* The 8.0.0 artifact `validation/apks-2026-11-13/google-photos/base.apk` was decoded with `aapt2`/`apktool` and all nine `classes*.dex` string pools were extracted. Recorded in [google-photos-latency-re-2026-11-26.md](../research/competitive/google-photos-latency-re-2026-11-26.md). The four mechanisms worth taking: rows carry image coordinates (adopted above); a transition/placeholder container sits above the pager (we already own the equivalent through D36); the older preview layer fades **out** over the sharper one in **200 ms** with a **3 % aspect guard** (already ours in `ViewerDevelop`); chrome leaves in **75 ms** while content arrives in **200/270 ms** (keep the asymmetry). 8.0 also ships `largeHeap`, `PREFER_RGB_565` and in-app `FrameMetrics`; largeHeap and RGB_565 are refused for now, with reasons in the study. Root-tab page retention is the remaining tab-switch risk (selecting All still pops Folders, so its ViewModel and catalog pass are rebuilt).

**26 November 2026 - the dock no longer blinks out on a tab switch.** The owner reported "the dock just disappears for a few frames when we go to some other page before reappearing". Cause: the dock was one `movableContentOf` instance gated by `dockOwnerIndex`; on a switch the outgoing root's scaffold stopped emitting it in the same composition, while the incoming scaffold had not composed and laid out its copy yet, so there were frames with no dock. Fix (D37): every root composes its own dock over the session-hoisted `LumaDockPillState`; only the root on screen drives `follow` (viewer delegates to the root beneath), and the others draw the same spring values in identical geometry. `LumaDockPillState` lost its stored selected index (`follow(motion, index)` takes it). `:core:designsystem` and `:app` unit suites green; debug APK rebuilt and installed (04:51). Owner retest requested for the tab switch and the press/size feel.

**26 November 2026 - clean photo-flight FrameTimingMetric, captured and preserved.** With the daily debug install force-stopped and the phone idle, `RealLibraryBenchmarks#realPhotoOpenAndClose` now runs the folder-grid journey (Folders → first folder → 3 open/close cycles per iteration) and passed. The viewer is detected by its page description (`Photo, …`), the post-close state re-enters the folder when the app lands on the Folders root, and the traces were copied out **before** any further Gradle run.

```
frameCount          128 / 130 / 130
frameDurationCpuMs  P50 3.0   P90 6.8   P95 8.5   P99 12.3
frameOverrunMs      P50 -10.1 P90 -6.3  P95 -4.7  P99 -1.2
```

Zero overrun frames in all five iterations; per-iteration CPU frames over 16.6 ms: 0, 0, 1, 0, 1 (max 21.3 ms). Compare the earlier contaminated All-based run (P50 5.7 / P95 18.6 / P99 77.7, overrun P99 88.1): the tail was the background debug install, and the corrected quiet measurement is far inside budget. Traces and data: `validation/smoothness-2026-11-25/metrics-photo/` (5 Perfetto traces + `benchmarkData.json` + additional output). The journey measures the viewer flight from a **folder** tile (the generic `LazyPhotoGridTarget`); All's grid is not usable for the harness until its accessibility tree is fixed. The target package was uninstalled afterwards.

**26 November 2026 - the photo journey now drives a folder grid.** The All grid's tree cannot be tapped (only the dock-covered row is exposed), so `realPhotoOpenAndClose` now opens **Folders → first folder card → its first photo**, which uses the generic `LazyPhotoGridTarget` and exercises the same viewer flight. Three real defects in the journey surfaced and were fixed on device: the folder card list goes stale while it animates (stale-safe lookup with retries), the viewer's open is detected by the viewer page's own description (`Photo, …`) rather than a `Back` that the folder screen also has, and a swallowed first tap retries up to three tiles. The run now gets through open and close; it still fails on the post-close "folder grid ready" assertion, i.e. after the viewer closes the app is not on the folder's photo grid (it appears to land on the Folders root). The next fix is to re-enter the folder after a close, or assert on the Folders root and re-open. No metric or trace was produced by these attempts, and the target package is uninstalled again. `:benchmark:compileBenchmarkKotlin` is green.

**26 November 2026 - owner confirms the cold-open flash is gone.** On the 04:02 debug build (pager `openingPage` guard + snapshot `hasTile` + 64 ms hold), the owner opened unopened photos and reported "now the flash is not there". That closes the headline complaint: the full-screen frame and the tap blink both came from the viewer's own layers, and both are fixed. D36 stands as the contract.

**26 November 2026 - the All grid's accessibility tree does not match the screen.** A fresh, settled dump (`uiautomator dump`, 4 s after launch) shows the `all_grid` node with seven children: one header at y 0-425 and six media tiles at y 2151-2424, all clipped at the screen's bottom edge - while the screenshot at the same moment shows a full grid of ~15 tiles from y 500 to 2100. Only the bottom row is reachable (it is also the row the floating dock covers), so:

- UiAutomator cannot tap a photo that is actually visible; `realPhotoOpenAndClose`'s node click is swallowed by the dock (this is why the journey needs coordinate guesses);
- a TalkBack user can reach only that bottom row of the grid, which is a real accessibility defect independent of the benchmark.

Probe (26 November, daily build, one scroll): before the scroll the tree exposed 5 media nodes, all at y 2151-2424. After one swipe the tree exposed **9**: the first visible row at y 93-425 and the bottom rows at y 2151-2424 again, while the screenshot showed ~15 tiles filling y 60-2100. Five seconds later the same 9 nodes. So the exported nodes are the **first and last rows of the viewport**; the middle rows are systematically absent, independent of scroll, time and loading. That is the signature to chase next (log each cell's ordinal/binding against the LazyGrid's visible-item ordinals, and check whether unbound cells draw cached pixels while hiding themselves from accessibility).

The mismatch is not transient (it is identical after 4 s and across launches) and not a dump-size limit. It needs its own investigation (grid item semantics bounds vs. the lazy layout's placement); a test tag alone will not surface a node the bridge already drops. Until it is fixed, the photo journey should open from a surface whose tree is correct (a folder or person photo grid) rather than All.

**26 November 2026 - the full-screen frame came from the pager, and is fixed.** The owner's own opens (logs, 03:58) finally showed the last layer: on a non-first photo the pager reported `settled=0 current=0` for one composition after the viewer opened on page 24. `ViewerPage` uses `page == settledPage` for "current", and a non-current page skips `applyPhoto`, so the photo drew with the identity transform at alpha 1 - full screen - then snapped to the tile and zoomed. The opened page (`openingPage`, resolved from the window) is now forced current for the whole `Opening` phase. Verification on device (page 1, 04:02): `openingPage=1 settled=0 current=0 isCurrent=true` at the exact frame that used to be `isCurrent=false`; the frame sequence is `p=0 scale=0.3139 -> 0.368/0.5667 -> 0.5747/0.7082 -> 1.0/1.0`, monotonic, with `hole` after the first drawn frame. D36 amended; `viewer.md` updated. `:feature:viewer:testDebugUnitTest` green (306 tests); debug APK rebuilt and installed (04:02). The dock feel still needs the owner's verdict, and the benchmark journey still needs a deterministic way to tap a grid tile.

**26 November 2026 - the photo journey finally produced FrameTimingMetric traces.** Two harness defects had kept `RealLibraryBenchmarks#realPhotoOpenAndClose` from ever opening a photo, both found on device:

- the viewer root merges its page semantics, so `viewer_root` is not exported as a resource id; the journey now waits on the back control's description (`Back`), the node the tree actually exposes;
- the accessibility tree exposes only the grid's **bottom row**, which sits under the floating dock, so a node click was swallowed. `openOneVisiblePhoto` prefers a node whose bounds clear the dock, otherwise scrolls the AI card off and tries tile positions until the viewer opens.

**The five traces from that successful run no longer exist on disk.** Gradle clears the benchmark's additional-output directory before each run, so the failed repeat deleted them. The metrics above survive (they were printed and parsed), but the raw traces must be copied out immediately after any future successful run - the runbook now carries the copy command. That is a process loss, not an app result.

A repeat on a quiet phone (daily debug install force-stopped, no luma process) failed to open the first photo: with the inline AI card in the feed at a slightly different position, every coordinate in `openOneVisiblePhoto`'s fallback missed a tile, and the tree exposes only the bottom (dock-covered) row. So the journey works when a physical tile is under one of the fallback points, which is layout-dependent. The next attempt should not guess: either drive the open from a surface without the inline card and dock (a person's photo grid, once People consent is set) or find the tile through a real semantics handle for the grid cells. No metric was produced by that attempt, and the target package was uninstalled again.

Result of the successful run (5 iterations, 3 open/close cycles each, `CompilationMode.Partial`, `StartupMode.WARM`):

```
frameCount           135 / 151 / 153
frameDurationCpuMs   P50 5.7   P90 13.0   P95 18.6   P99 77.7
frameOverrunMs       P50 -6.4  P90  1.9   P95 14.4   P99 88.1
```

Iterations 1 and 3 are clean (0-1 frames over the 16.6 ms budget, max 19.5 and 35.1 ms). The tail is iterations 2 and 4, and iteration 2's trace names the cause: the daily `app.luma.gallery.debug` + `:ml` were active again (12.7 s CPU in the window), with MediaProvider 10.5 s, Mixplorer 23 s on one thread and Google Photos decoding. Jank types: 11 App Deadline Missed, 21 Buffer Stuffing, 9 SurfaceFlinger Scheduling, 7 Dropped Frame - the same contamination pattern as the first warm-root run. Traces: `benchmark/build/outputs/connected_android_test_additional_output/benchmark/connected/Pixel 9 - 17/RealLibraryBenchmarks_realPhotoOpenAndClose_iter00{0..4}_2026-11-25-21-5*.perfetto-trace`. The benchmark package was uninstalled afterwards; the next quiet-device run should repeat this journey with the debug install stopped to close the tail.

**26 November 2026 - the cold-open blink was a missing invalidation, not a hole ordering (device logs).** The owner reported the blink persisted, as "the photo appears full-screen for a frame, then jumps back and zooms". Per-frame logs from the installed debug build (`LumaViewer photo#N`, phase/progress/alpha/hasTile/scale/tx/ty/clip) showed:

- before (03:04): `open` 23.384 -> `hole=23838` 23.409 -> first visible tile frame 23.466. `open()` filled the tile snapshot but flipped a **plain** `hasTile` field, so the photo layer had nothing snapshot-observable to invalidate it; the first draw waited for the spring's first tick. The grid's draw-only hole does not wait, so the tile was blank for ~57 ms.
- after (`hasTile` is `mutableStateOf`, 03:08): `open` 00.805 -> first visible tile frame 00.814 (scale 0.3139 at the tile) -> `hole` 00.898 -> flight `held=false` 00.901 -> zoom from p=0.136 at 00.933. The tile is drawn before it is hidden, so no frame can be blank.

No frame in either log shows the photo at a fit-scale transform before the flight (the pre-open draws are `alpha=0`), so the viewer layer itself never renders full-screen early. Contract amended in D36 and `viewer.md`; `:feature:viewer:testDebugUnitTest` green (306 tests). The same instrumented build remains installed for the owner's retest.

**26 November 2026 - the photo flight and the quiet root tail are now measured.** With the daily debug install force-stopped and the phone otherwise idle:

**Photo open/close** (`validation/smoothness-2026-11-25/measure-photo-flight.ps1`, instrument `dumpsys gfxinfo <pkg> framestats`, 60 Hz budget; the app's own submitted frames, not FrameTimingMetric). Three consecutive runs on the real library:

| Run | Open frames | Open P50 / P90 / P95 / P99 | Open >16.6 ms | Close frames | Close P50 / P90 / P95 / P99 | Close >16.6 ms |
|---|---|---|---|---|---|---|
| 1 | 25 | 9.3 / 13.0 / 16.6 / 24.2 | 2 | 15 | 6.9 / 12.5 / 17.9 / 17.9 | 1 |
| 2 | 28 | 8.7 / 17.5 / 18.0 / 24.8 | 3 | 15 | 8.5 / 17.7 / 22.5 / 22.5 | 2 |
| 3 | 25 | 9.6 / 14.7 / 17.6 / 22.1 | 2 | 15 | 8.0 / 12.8 / 16.6 / 16.6 | 0 |

No frame over 33 ms in any run. Phase split on run 1's open: traversal 0.1 ms, draw 0.3 ms, sync 0.2 ms, issue 2.4 ms, gpu 3.3 ms (P50) - the flight is GPU/present-bound, not composition-bound.

**Warm root round trips, quiet device** (`RealLibraryBenchmarks#warmRootRoundTrips`, 5 iterations, `FrameTimingMetric`, same 21.9k-photo library): `frameDurationCpuMs` **P50 5.1, P90 9.0, P95 14.2, P99 21.1**; `frameOverrunMs` **P50 -8.7, P90 -3.2, P95 1.3, P99 6.4**; frameCount 57/59/69. Per iteration, 0-2 frames over 16.6 ms CPU (max 24.6 ms) and **zero overrun frames** in all five. Compare the earlier run with the debug install indexing in the background: P50 6.1, P90 18.9, P95 29.5, **P99 91.1**, overrun P95 30.8 / P99 92.4. That confirms the earlier P99 tail was contention, not the root-switch frames. Traces: `benchmark/build/outputs/connected_android_test_additional_output/benchmark/connected/Pixel 9 - 17/RealLibraryBenchmarks_warmRootRoundTrips_iter00{0..4}_2026-11-25-20-31-*.perfetto-trace`.

**Baseline profile regeneration is still not done, and three separate generator defects were the reason.** `:app:generateReleaseBaselineProfile` runs the generator against the `nonMinifiedRelease` variant. Five attempts, each failing further along:

1. Folders header absent on round 2 - the journey ended on a child screen (a viewer opened by a stray tap), so the dock was gone. Fixed: `requireDock()` presses Back up to twice before every tab click, and a tab click waits on the dock's own `selected(true)` instead of data-dependent content.
2. `viewer_root` never appears - the viewer root merges its page semantics, so its test tag is **not exported** as a resource id (this also explains the earlier `realPhotoOpenAndClose` harness failure). Fixed: the journey waits on the back control's description (the node the accessibility tree actually exposes); the tags stay in the app for a future semantics fix.
3. `Back` is never `clickable(true)` - the description is on the icon, the click action is on its parent. Fixed: a gesture at the node's bounds, which is what a finger does.

It now completes roots + the full open/close journey, and fails at `scrollAllGrid`: `all_grid` is absent for 10 s after selecting All, even though the dock reports All selected and the viewer journey just found real photos. That is the profile target's own state (seeded non-minified release), not the journey. Regenerating needs a deliberate decision on the profile target - e.g. generate against a build variant where `luma.seedSynthetic` is honoured, or seed the release target explicitly - because the grid journey is the one the audit (K-12) insisted must not be silently skipped. The shipped profile (15,966 B) is unchanged, and the generator still fails loudly rather than produce a grid-less profile. `:baselineprofile:compileBenchmarkKotlin` is green.

**26 November 2026 - the cold-open blink, measured and fixed.** The owner reported "the thumbnail or whole image flashes for a milli sec and then zoom in animation happens", only for photos not opened recently. `LumaViewer` logs on the benchmark build (cold 3072x4080 photo, 1080x2424 screen) showed the mechanism:

- before: `open` and `hole=63` in the same millisecond (21.027), the viewer's first frame at the tile **27 ms later** (21.054), and the flight only at 21.192 (`held=true`, +165 ms). The grid applies its draw-only hide immediately; the viewer's page needs composition/measure first, so on a cold page the tile was blank for a frame - the blink - and the tap then froze at the tile for 165 ms before the zoom.
- after: `open` (27.016) → `hole=63` at 27.038 (+22 ms, now written from `ViewerPhoto`'s first drawn frame) → `flight` at 27.083 (`held=false`, +67 ms) → nail at 27.145 (+129 ms, mid-flight, developing over the moving photo).

Fix: the hole is written by the viewer's first drawn frame instead of at `open()`, with a flight-end fallback for a page that never draws pixels; the hold cap is 64 ms instead of 180. Contract in D36 and `docs/features/viewer.md`. Tests updated for the new contract (`ViewerMotionTest` hold window; `ViewerReturnTargetTest` still pins hide-on-open-once, drag quiet, close hide/clear, dispose clear). `:feature:viewer:testDebugUnitTest` **305 tests, 0 failures** after the change. The `LumaViewer` lines (`open`, `hole`, `flight`, `frame`) are temporary device diagnostics to remove once the feel is signed off.

**26 November 2026 - fallback instrument ready.** `validation/smoothness-2026-11-25/measure-photo-flight.ps1` measures the same journey without the host trace processor: it installs the benchmark APK if absent, grants media access, walks the three first-run decisions (Show my photos → Allow all → Choose access → Not now), opens the first real `Photo` tile, waits for the `viewer_root` resource id, captures `dumpsys gfxinfo <pkg> framestats`, closes with Back, captures again, and reports P50/P90/P95/P99, frames over the 60 Hz and 2x budgets, and the traversal/draw/sync/issue/gpu phase splits - labelling itself as `gfxinfo framestats`, not FrameTimingMetric. The parser was verified against a synthetic 10-frame dump with two 30 ms frames: `frames=10 P50=12.3 P90=30.3 >budget=2`, `traversal P50=8.0 P95=24.0`, `issue P50=2.0 P95=4.0`. The benchmark target `app.luma.gallery` (127,115,565 B, including the viewer tags and D35 writer fix) is installed again but **not onboarded**; the owner was using Twitter throughout this window, so no journey ran.

**Benchmark follow-up, same day.** The prepared `realPhotoOpenAndClose` rerun aborted twice on the host before any trace was written: `java.net.SocketTimeoutException` from `androidx.benchmark.traceprocessor.TraceProcessorHttpServer.startServer` (the benchmark's own local trace-processor server never answered). No app code is involved, and no trace or metric was produced. The device was force-stopped cleanly (`adb shell am force-stop app.luma.gallery.debug` / `.gallery`) and no Luma process remained before the run. The owner then returned to WhatsApp mid-run. Pending: rerun the journey when the host's trace processor starts normally, or measure the same open/close with `dumpsys gfxinfo framestats` as a secondary instrument and label it as such.

**Separate finding, daily debug app (not this build's benchmark target).** `adb logcat -b crash` holds repeated `android.database.SQLException: Timed out attempting to acquire a writer connection` from `CatalogPeopleRepository.ingestLocked` and the Room invalidation tracker (21:52, 22:13, 23:51 on 25 November, `app.luma.gallery.debug`). That is a real writer-starvation crash under People ingest and is now open work; it is unrelated to the benchmark run but matches the owner's "sluggish under background processing" report.

**25 November 2026 - last audited main-thread paths.** (1) `IndexingForegroundService` now resolves and posts each changed indexing notice inside `withContext(Dispatchers.Default)`: resource lookup, `NumberFormat`, `PendingIntent`, the permission check and `notify` no longer run on `Main.immediate` while the app is finishing its last frames. The collector awaits each post, so notices stay ordered and the shade never shows an older line after a newer one; the mandatory `startForeground` promotion at start is still synchronous. `:core:ml:testDebugUnitTest` **252 tests / 0 failures** across 51 suites, including both `IndexingForegroundServiceTest` cases. (2) The viewer's "PhotoUnderstandingController Main collection" finding does **not** reproduce: `CoreMlGateway.observeImageIndexed` maps the catalog/journal read and applies `flowOn(Dispatchers.IO)` (`core/data/.../CoreMlGateway.kt:471-492`, unchanged in the working tree), so the controller's collection on `viewModelScope` only writes a per-photo `StateFlow` on Main; the viewer doc now states this explicitly. Host evidence after the change: `:app:assembleDebug` green (APK 217,370,194 bytes, 23:16); `:app:lintDebug` **155 warnings, 7 hints, 0 errors**. The Pixel is still absent (`adb devices` empty), so `warmRootRoundTrips` / `realPhotoOpenAndClose` frame timings remain unmeasured.

**27 November 2026 - scrolling does not decay; the governor was never told the UI was moving.** The owner reported that "the more we stay on the gallery the slower the scroll becomes". Two instruments were run on the installed debug build, each resetting `dumpsys gfxinfo` per cycle. The phone itself is capped at 60 Hz by the owner's system setting (`settings get system peak_refresh_rate` = `60.0`, `mActiveModeId=1`; the app requests no rate), so 16.6 ms is the budget these numbers are measured against:

| Pattern | Frames | Janky | P50 | P95 | Slow UI thread |
|---|---|---|---|---|---|
| Constant-velocity drag, 5 x 1200 ms, 3 cycles | 422 / 423 / 422 | 1.18% / 1.18% / 0.95% | 10 ms | 15 ms | 5 / 5 / 4 |
| Full fling + settle, 8 per cycle, 3 cycles | 657 / 655 / 667 | 1.07% / 0.76% / 1.05% | 9 ms | 16 / 15 / 16 ms | 7 / 5 / 6 |

PSS went 507 -> 462 -> 421 MB across the fling cycles. There is **no upward trend** in the same region and no monotonic memory growth: the "decay" is not accumulation in the scroll path. The earlier 34-101 ms P95 / 9-29% janky run reproduced only while the `:ml` process was burning 26-93% CPU, and the 14-48% janky runs came from injecting a new 140 ms swipe on top of a live fling (a synthetic input pattern, not a frame-cost regression). All jank is `Slow UI thread`; GPU P95 is 3-5 ms and bitmap uploads are 0.

The real gap was on the ML side. `Governor.mode()` treats `Still` as the *most permissive* interactive state (C3 bulk duty-cycled at 30 ms, C2 speculation allowed) and only leaves it when frames, touches or scrolls are reported. Nothing in the app ever sent `UiSignal.FrameActivity` or `UiSignal.FrameOverrun`, so a drag produced `mode=Still`. Device A/B with `am broadcast -a app.luma.debug.GOVERNOR_STATE` during a 2 s drag:

- before: `mode=Still window=false visible=true`
- after: `mode=Animating` during the drag, `mode=Still` ~250 ms after it ends

Fix: `MlFrameFeedback` (`app/src/main/kotlin/app/luma/app/perf`) is added to `TelemetryOptions.frameListeners`; it sends frame activity at most every 100 ms and an overrun window `[now - total, now]` at most every 200 ms, through the new `MlGateway.signal(UiSignal)`. `FrameCollector.onFrame` now computes the frame window before the telemetry-level gate and invokes listeners even when recording is off, so release builds (where telemetry is stripped) keep the feedback. `MlFrameFeedbackTest` 5/5 (window, 10 Hz activity coalescing, clean-frame silence, 5 Hz overrun limit, sustained-jank cadence). `:app:assembleDebug` green, APK 216,481,853 B, installed 00:46; the temporary `LumaPerf` probe used to prove the callback fires was removed before this build (no such line in logcat).


**27 November 2026 - the idle ML process was rescanning its ledger ~2x/s (42% of a core).** While chasing the owner's "slower the longer we stay", a per-thread CPU and I/O read of `:ml` showed a sustained, non-burst cost that was not gated by bulk pause and printed nothing: 8 `DefaultDispatcher` workers, ~4.2 s of CPU per 10 s, and `rchar` at **55.9 MB/s** (20.9 GB in ~4 minutes) against a 31 MB `luma-ml.db` that was not being written. The cause is structural, not a leak: `publishLoop` wakes on `dirty` (a 1 Hz thermal sample and the memory sampler both bump it), and `publishOnce` re-ran `WorkLedger.coverage` for five index spaces - each a join plus `COUNT(*)` per state, plus `assetCount` - and a pending count per node, roughly **30 aggregate queries per publish**, about twice a second, forever.

Fix (D43): the publish loop now reuses cached aggregates; only a ledger-writing path (enqueue, commit, skip/requeue, forget, fingerprint seed, DAG rebuild, `notifyWorkQueued`) marks them stale, with a 10 s safety refresh and an exact default for on-demand callers. The same invalidation removed the analogous 5 s probe of declared-but-absent nodes (`blockedOnMissingModel`), whose every call was another pending count over the work table; it now rechecks on a ledger change with a 30 s safety net. `PublishCountsCacheTest` 2/2 (a passive publish does not touch `coverage`/`unfingerprintedCount`; `notifyWorkQueued` forces the next one to). Full `:core:ml-scheduler` suite **177 tests / 0 failures**. `:app:assembleDebug` green; APK built 01:10 (the 01:06 install carries the primary cache, the 01:10 build adds the blocked-probe change and awaits a quiet phone).

Post-fix device numbers, measured on the 01:12 install with the app process started by the debug `INDEX_STATE` receiver so the owner's foreground app was never disturbed:

| `:ml` while idle, 30 s after start | Before | After |
|---|---|---|
| CPU (10 s window) | 4.2 s / 10 s (42% of a core) | **0.0 s** |
| `rchar` (10 s window) | ~56 MB/s (20.9 GB in ~4 min) | **0.0 MB** |
| Threads | 8 `DefaultDispatcher` workers busy | 25 total, 0 running, all sleeping |

(One earlier post-install window showed 5.5 s / 253 MB because it included `:ml` start-up; the steady state above is 30 s after launch.) The scroll re-run is still pending: it needs the gallery in the foreground and the owner was actively using other apps (WhatsApp, then LinkedIn) during this session. The pre-fix scroll numbers stand at ~1% janky, P50 9-11 ms, P95 15-16 ms, and this change only removes background work, so the remaining signal is the owner's verdict.

**27 November 2026 - HDR display path implemented; the HDR pixels themselves are device-unverified.** Gathered from the decompiled Photos 8.1.0 APK (`ScreenColorModeMixin`, the 1500 ms `Gainmap.ratioMax` animator in `azcd`, the per-tile gain-map crop in `axew.h`): the viewer now picks a four-state window mode from the sharpest frame (`ViewerColorPolicy`), applies `COLOR_MODE_HDR` + `desiredHdrHeadroom` (API 35 atomic; API 34 `setColorMode`), ramps the gain map from `ratioMin` to full over 1.5 s only on the page that enters HDR, restores on pause/dispose, and gives each region tile the matching quarter-resolution crop so zoom stays HDR. Evidence: `:feature:viewer:testDebugUnitTest` **328 tests / 0 failures / 0 errors** (new `ViewerColorPolicyTest` 5/5, `HdrRevealTest` 4/4, `GainmapCropTest` 5/5, `GainmapChannelsTest` 5/5, plus the `rawToOriented` round-trip in `TileMathTest` 19/19), `:feature:viewer:lintDebug` green after moving the API-34 handle behind an API-agnostic interface (12 `NewApi` errors -> 0), `:app:assembleDebug` green for the first build (APK 219,593,725 B). No Pixel HDR check yet: Android tone-maps screenshots to SDR, so the real gain-map presence, the 120 Hz ramp feel and the light-viewer contrast need one owner session. Decompiled evidence and the capability matrix: [research/google-photos-hdr.md](../research/google-photos-hdr.md).

**27 November 2026 - zoom turned every HDR tile dark; the gain-map channel layout was the cause.** The owner reported that pinching an HDR photo produced a dark grid, while Google Photos kept the image stable. The preview was correct; the region tiles were not. An Ultra HDR map is usually single-channel `ALPHA_8`; the portable read of the hardware preview map (`Bitmap.copy(ARGB_8888)`) puts the value in alpha and leaves RGB at zero, and HWUI samples RGB for an ARGB gain map. Every tile therefore applied `ratioMin` instead of the map. `GainmapChannels` now probes the layout (A8 copy), lifts a single channel into opaque grayscale RGB (`max` of channels, so either readback convention works), leaves true 3-channel maps untouched, and falls back to SDR tiles on failure. The tile crop is taken in the **oriented** frame after rotation (`TileMath.rawToOriented` + normalized `GainmapCrop`), matching the preview's map rather than the raw JPEG frame. Evidence: `GainmapChannelsTest` 5/5 (alpha-only lift, A8 ends, gray RGB preserved, genuine 3-channel preserved, black stays black), `GainmapCropTest` 5/5, `TileMathTest` 19/19 including the `rawToOriented` inverse and a rotated tile mapping; the full viewer suite is **328 tests / 0 failures**. The same-day follow-up also recovered `PhotoView.s()` with apktool: the normal 1-up is the display-sized `BitmapDrawable`; only zoomed-in photos are handed to `SubsamplingScaleImageView`, whose `SkiaImageRegionDecoder` uses `BitmapRegionDecoder` (no gain map). So Google's normal zoom is one HDR preview and its deep-zoom detail is SDR. Luma now keeps the preview below 1.5x / 5% headroom, fades the detail layer in over 160 ms, and ramps **every settled HDR page** (including HDR-to-HDR, a deliberate step beyond Google's window-state-only reveal). The owner then reported a flash at the start of a swipe: the incoming page was fulled for one frame before the reveal token arrived and was then re-armed to the minimum. The fix removes that activation fallback, lets an outgoing ramp finish instead of jumping to full, and makes the **media id itself the reveal token**, passed in the same composition as the settled page (no `LaunchedEffect` lag). A page already at full is not re-armed; a partial ramp resumes. `:feature:viewer:testDebugUnitTest` 328/0; `:app:assembleDebug` green (APK 12:38:15). The Pixel was disconnected before the install (`adb devices` showed only `emulator-5554`), so this build awaits the owner reconnecting the phone.

**27 November 2026 - the tap-target and accidental-touch contracts re-run on today's tree.** The dock half of the owner's brief (`the pill feels small, both in size and its tap area ... the tap animation stutters`) is already guarded, so it was re-run rather than reimplemented: `LumaDockContinuityTest` asserts every destination and the Search circle is **at least 56 x 56 dp** at font scale 1 and 2 and inside a 320 dp window, and that no target's bounds move during the pill switch (8 frames sampled); `IndicationCancellationTest` (1), `InteractionTest` (3), `LumaRootScaffoldTest` (3) and `RootPageGestureTest` (9) cover press-wash cancellation, selection, dock clearance and the root back/edge gesture. **20 tests, 0 failures** on the tree that includes today's ML and frame-feedback changes. Geometry tokens: dock height 60 dp, `minTarget` 60 dp, rail item 52 dp (`LumaSpacing.kt`), all above the 48 dp floor.

**3 December 2026 - HDR blocks at zoom were per-tile gain-map crops; HDR detail is now one whole-photo decode.** The owner reported rectangular blocks on some HDR photos at zoom on the 01:29 build, after the 27 November channel-layout and frame fixes. Those fixes made each tile HDR-correct in isolation, but every 512 px region still carried its own crop of a low-frequency gain map; any channel, scale or frame disagreement between neighbours read as a rectangle. HDR was removed from the region-tile path: ViewerPhotoNode.syncTiles() starts startDetail() instead of 	iles.start() when the sharpest frame has a gain map, and startDetail() decodes the whole photo once at the displayed density (long side capped at 3840 px, 1.05 headroom), faded in by ViewerDevelop as a quality upgrade over 200 ms. Below 1.5x the display-sized HDR preview remains the whole image; SDR keeps its tiles and their 160 ms fade. The single-detail build was installed at 01:43:46 (APK 212,292,220 B) and the owner confirmed the blocks were gone ("this does looks good"). Dead tile plumbing was removed with it: HdrTileSource/	ileSource(), GainmapCrop, GainmapChannels, mapSharesDisplayFrame, TileMath.rawToOriented, ttachGainmap/gainBase, Bitmap.gainMapBytes, and the hdr parameter of openRegions; GainmapChannelsTest, GainmapCropTest, GainmapFrameTest and the awToOriented cases went with them. Evidence: the HDR-only tree (clean HEAD plus this change) ran `:feature:viewer:testDebugUnitTest` **312 tests / 0 failures / 0 errors**; the device-checked 01:43 APK carried the same reachable behaviour, and the later removal only deleted the unreachable tile path. The working tree also carries other lanes' in-progress viewer tests, which is why its report is larger. The 27 November entries above describe the intermediate tiled design and are kept as history.

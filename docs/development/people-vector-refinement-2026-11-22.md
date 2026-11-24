# People automatic vector refinement — 22 November 2026

## Scope and evidence

The owner identified a mixed group and two groups that should be one identity, supplied more labels,
and authorized private device/catalog/vector inspection. A WAL-aware laptop snapshot passed integrity
checks: **6,976 face rows and512-D signed-int8 vectors**, of which **6,010** meet current source,
revision, assignment and40px filters. One observation is explicitly excluded; automatic ambiguity
is reconsiderable. Private names, vectors, originals and per-face reports stay in ignored validation.

The owner later removed the phone and requested continued **offline** experiments. The normal UI
merge performed before that point is an owner correction, not algorithm evaluation. Experiments
use the frozen snapshot from before it. The refreshed local export is under
`validation/people-labelled-2026-11-22/latest/`; the final device pass below refreshed that pair
to the installed v10.1 state. Original pre-merge inputs remain frozen in the parent directory.
No original photo was changed or uploaded. No new GPU/NPU inference was required for clustering.

## Root causes measured or reproduced

1. **A stopped repair loop.** Scheduling cut off at6,000 total rows while the exact builder allowed
   12,000 comparable vectors. The library had already grown to6,976. A different algorithm can be
   installed while old groups persist if no new generation runs. The old entry point was a People
   subscription; the bridge now schedules maintenance without opening that screen.
2. **Permissive proposals became identities.** The centroid ladder descended from.74 to.34 with
   one cross-photo edge at.38 sufficient to authorize a join. Mixed groups may have similar means;
   subsequent coarse passes do not establish purity. Current automatic IDs were also used as
   split/protection hints, making one bad generation influence the next.
3. **Inconsistent constraints.** The ladder checked owners/rejections; later repair unions did not
   re-check current components. A rejection could be overwritten. Same-photo repair could split
   positive anchors. Both failures were reproduced before their fixes, without relaxing assertions.
4. **Truncated witness search.** The first moderate match could stop a scan before a later strong
   witness. A synthetic regression fails on the old implementation and passes after repair.
5. **Splitter defects.** Two-means assigned the opposite boolean side while accumulating its means,
   causing label oscillation up to its iteration cap. Relative separation alone also split a
   synthetic age-gap identity; the intended absolute cross-mean ceiling is now enforced.
6. **Producer-key cancellation.** A producer namespace was applied twice using an XOR salt. The
   second application cancelled the first; a model revision could reuse an observation's old
   cluster key. A failing same-observation/two-producer regression now guards the single namespace.
7. **Lost uncertainty and continuity.** A rebuild cleared ambiguous flags even when evidence remained
   unresolved, and created new person rows for automatic components. Review evidence and names
   could disappear. Identity continuity is now assigned after solving, with one old ID per new
   component and rejection checks. Names never influence geometric matching.

Cosine is a similarity, not a probability or a universal identity threshold. In the owner-reported
positive duplicate, only11 of116 eligible faces had a cross-group neighbour≥.66; its strongest edge
was.731. The mixed group had within-pair median.345 versus.529 in the large primary group. These
are diagnostics, not a calibrated precision/recall result.

## Experiments and limits

The fixed snapshot was replayed through26 graph/hierarchical configurations: connected components,
mutual-kNN at several k/edge floors, and average/complete linkage. Loose components recovered more
reported-positive matches but joined existing distinct anchors; tight mutual graphs fragmented
long appearance tails. Eighteen local density configurations compared repair versus uncertainty.
No configuration was selected from an independently held-out accuracy set. Group labels are not
per-face ground truth, and fewer groups does not imply better recognition.

Fifteen authorized originals were also processed **on the laptop** with the existing YuNet and
ArcFace R50 weights and the publisher's alignment/RGB conventions. Stretch redetection matched13
stored boxes; stored-vector agreement median.9858 (min.8437). Letterbox matched11, agreement median
.9283. Redetection and Android decoding differ: this is not bit-exact stage parity. On25 common
reported-positive cross-group pairs, median cosine was.259 for stretch and.318 for letterbox.
Neither established a separation that justifies a global threshold drop or preprocessing switch.
The production model/producer and preprocessing remain unchanged.

References: [InsightFace alignment](https://github.com/deepinsight/insightface/blob/master/python-package/insightface/utils/face_align.py),
[ArcFace ONNX input](https://github.com/deepinsight/insightface/blob/master/python-package/insightface/model_zoo/arcface_onnx.py),
[YuNet reference](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet).
Confidence/edge-quality research motivates evaluating connectivity, not copying an unqualified
trained graph model: [confidence edges](https://openaccess.thecvf.com/content/ICCV2023/html/Wu_Face_Clustering_via_Graph_Convolutional_Networks_with_Confidence_Edges_ICCV_2023_paper.html).

## Implemented automatic generation v10

`PeopleRegrouper` now removes **automatic person/cluster IDs** before proposing groups. Explicit
positive/rejection decisions and producer partitions remain. Coarse grouping is a proposal stage;
`PeopleEvidenceRefiner` validates its geometry before publication:

1. Compute exact mean cross-photo cosine. A low-cohesion promotable proposal is dismantled;
   the code never checks an audit label or a particular person ID.
2. Rebuild it from reciprocal top3 neighbours at.62. Preserve positive anchors; refuse incompatible
   owner/rejection unions and weak same-photo automatic joins. Require three distinct photos for
   an automatic core. Unsupported faces become unresolved evidence rather than invented identities.
3. Reconsider unresolved faces against **frozen** supporters. Require best≥.68, support from two
   different photos at.62 and a.06 lead over a competing supported core. Same-photo conflict needs
   stronger corroboration. Newly attached faces cannot recruit the next face in the same pass.
4. Keep uncertain faces in Review. A later generation re-evaluates current automatic ambiguity,
   allowing new evidence to resolve it. Low-quality/unusable evidence remains reviewable.
5. Publish only against the same face/constraint/person snapshot. Recompute covers/counts and
   retain display IDs by deterministic one-to-one overlap after clustering; old IDs are never seeds.

Starting parameters are inspectable configuration, not accuracy guarantees. Explicit corrections
are preserved. Similar statues, artwork and detector false positives still need recognition/quality
work or Not-a-face feedback; vector clustering does not establish that an object is a real person.

The cohort mean uses the exact identity
`(|sum(v)|² - sum_photo |sum(v_photo)|²) / (n² - sum_photo n_photo²)`.
It avoids a dense n×n matrix. Local neighbour storage is O(3n); exact scoring has an8M-comparison
budget. Exhaustion leaves unproven observations in Review and cannot authorize a partially ranked
attachment. The current exact builder is bounded to12,000 comparable vectors. Larger evidence sets
still need bounded candidate/index refinement; no unlimited-library performance claim is made.
Cancellation checkpoints cover the coarse ladder and new scoring work. This is CPU catalog
maintenance and does not request a model slot or evict a GPU/NPU engine.

`MlResultsBridge` owns a conflated, application-scoped maintenance consumer. Startup/consent,
visible-face count changes and committed face pages request it. Growth is coalesced at50 observations;
decreasing counts can request a repair. New algorithm settings require a generation-key bump.
Consent is checked again at publication. The scan's persisted Pause is not cleared.
Purge clears all `people.regroup.*` markers and counters. Catalog11/ML3/wire12 are unchanged.

## Replay acceptance and remaining risks

Final production replay before the manual correction: the mixed247-vector proposal has11
multi-photo cores (largest25), two other supported associations, and160 faces left unresolved.
The second mixed16-vector example also breaks apart (largest4, six unresolved). The primary
identity's1,314 eligible faces and two other large identities (665 and441) remain together.
**99/116** eligible duplicate faces join the primary anchor automatically;17 remain unresolved
or in small components. The earlier103/116 and162-review numbers describe an intermediate variant,
not the final acceptance result. The manual merge/alias was not supplied to these replays.

All6,975 tested observation assignments, including owner IDs, agree exactly when input order is
reversed, and on a second full generation applied to its own result (idempotence). Final replay:6,010 comparable vectors, nine weak proposals dismantled,474 review flags,
25 reattachments,1,761,117 exact comparisons, budget not capped. The laptop JVM run took~7.8s;
this is a debug/offline diagnostic, not an Android benchmark. Gate/APK identity is in the
[verification ledger](verification-ledger.md).

This does not prove the purity of the11 cores or library-wide precision/recall. A small foreign
appearance series inside an otherwise coherent large identity can escape a mean-based screen.
Age, hats, profiles and low-resolution crops can overlap impostor scores. Need independently
labelled positive/negative faces, event-separated holdouts, false-merge/fragment/coverage metrics,
and a recognizer/preprocessing comparison before claiming broad quality or model limits.

Publication uses visible-face counts and prunes unreferenced old cluster summaries in the same
transaction, retaining clusters still referenced by hidden evidence. A real-catalog integration test
covers startup, visible count, orphan cleanup and hidden explicit-reference retention. Publication
writes only changed assignment rows and affected summaries on subsequent passes; an independent
three-identity catalog regression moves one face and checks that the unrelated identity and cluster
remain byte-for-byte unchanged. Initial generations and visibility decreases refresh all summaries.
Same-count vector
revision/access changes still need an explicit dirty-evidence epoch or equivalent invalidation;
count-based growth alone is insufficient for every edit. Undo across a changed grouping generation
also needs a generation-validity audit. Existing revision fences and snapshot checks are retained.

Photo-level labels and face-level labels differ: a group can show a photo containing the intended
person while its linked detected box belongs to someone else. Future label collection should mark
the highlighted observation, including which boxes are not faces. Current group labels are useful
diagnostics but do not establish a per-face held-out accuracy set.
No Google-equivalent or zero-error recognition claim is made.

### 25 November v15: strong leftovers and the split symmetry bug

The live ambiguity report broke the 2,229 unresolved faces into: 957 below the 40 px evidence floor,
121 high-confidence eligible, and **81 with best >= .68 and two supporting photos**. 76 had no face
of the host on the photo; two marked-photo checks (187624 -> 1825, 186612 -> 1709) confirmed real cap
misses. `PeopleStrongAttachments` runs after the refiner with its own 4M budget, eight
representatives, a six-cluster shortlist, and the refiner's `.68/.62/2/.06` rules. On the
11,290-face device catalog it attached **99** faces while the main plan remained capped at 8M.

That run also proved the manual Split was asymmetric: the 1852/2022 split protected moved faces from
returning to 1852, but did not protect the older woman's remaining faces from joining 2022. v15
reabsorbed them, leaving 1852 empty. Split now writes CANNOT_LINK in both directions, and a debug
MOVE_FACE action restores a reviewed face. The pending APK
`bcd1574886df8db7cb794c00087a17c3337147954f76ed0bd76d752ec4f5f09a` includes both and builds with
459 data tests; the phone disconnected before install. The modeled corrected catalog is 1852 3/3 and
2022 3/3 with cannot-link both ways.

## Reproduce

`tools/people/export_vectors.py SNAPSHOT --output validation/people/faces.npz` exports raw signed and
normalized vectors, source/revision/assignment eligibility, person metadata and constraints from a
read-only catalog. It preserves automatic ambiguity for reconsideration. Never commit its output.
`python -m unittest discover -s tools/people -p 'test_*.py'` checks export and audit behavior.
Kotlin regressions live in PeopleEvidenceRefinerTest, PeopleBatchConstraintRegressionTest,
PeopleIdentityContinuityTest, PeopleRebuildPolicyTest, PeopleRegrouperTest and
PeopleAutomaticMaintenanceTest and PeopleIncrementalPublicationTest. These use a real Room catalog and unavailable inference
backend to verify that startup rebuild needs neither a People subscription nor model inference,
and that incremental publication preserves unrelated identities.

Private local scripts/data: `baseline.py`, `experiments.py`, `density_post.py`, `image_parity.py`,
`jvm/Replay.kt`, per-pass labels/logs, `owner-decisions.json`, and `latest/` under
`validation/people-labelled-2026-11-22/`. They are optional evidence; implementation and contracts
are in committed code/tests and this report. Re-export a fresh snapshot before future evaluation.

## Reconnected-device finding and v10.1 repair

The owner reconnected the Pixel9 and authorized installation/testing. The v10 APK hash was verified
on-device; startup automatically completed the generation over6,976 rows (plan30,004ms). However,
result delivery subsequently replayed500 existing observations, deleting/reinserting their automatic
rows with old runtime cluster proposals. Counts stayed6,976, so the completed growth gate missed the
replacement. This directly reproduced a same-count invalidation gap; an installed algorithm alone
was insufficient.

v10.1 compares current, producer/revision-qualified detection evidence before clustering/ingestion.
An identical replay preserves catalog face IDs, assignments, user decisions, summaries and timestamps;
runtime cluster proposals cannot overwrite a completed catalog refinement. A genuinely changed
replacement marks the grouping generation dirty in its ingestion transaction, including equal-count
changes. A generation bump repairs already-affected installs. Real Room regressions cover identical
replay after rebuilding and a changed vector moving between identities without count growth.

This fixes delivered-evidence replacement invalidation. Same-count visibility/revision transitions
with no accepted delivery, and Undo across generations, remain separate qualification gaps. The
[ledger](verification-ledger.md) records final build, installation and catalog checks; initial v10
installation is an intermediate result, not the final device qualification.

## Owner rejection of v10.1 quality; internal-data audit and v11

The owner reported that labelled mixed groups still contained multiple people and non-face images,
and requested inspection of internal data rather than UI operation. The prior successful rebuild,
replay parity and count consistency were **not recognition-quality acceptance**. Retaining a name
on a split descendant also made a contaminated label remain visible; this was insufficient.

A fresh current-catalog audit found29 comparable observations in one retained mixed label and four
in the other. Locally inspecting33 detector crops (no identity matching, no uploads) exposed palm
trees, a screen icon, food, fabric and other non-face regions. Real/partial face detections were mixed
with those regions. All comparable observations in those two retained groups had detector confidence
below.83. Their maximum cosine against confidence>=.90 observations was only.21. Repeated object
patterns can produce high mutual ArcFace cosine; a coherent component is not proof of a human face.

Code evidence: Geometry.decodeYuNet accepts score>=.60. BulkExecutors copies detector confidence
into `quality` and hard-codes frontal=true/sharp=true/occluded=false. These are not calibrated pose,
blur or occlusion assessments. [OpenCV's YuNet reference](https://github.com/opencv/opencv_zoo/blob/main/models/face_detection_yunet/demo.py)
uses a.90 detection default. The app keeps weak observations for recall, but should not let them
establish automatic identities or become prototypes. v11 does not claim a new quality assessor or
change recognizer/preprocessing/GPU selection.

Whole-catalog experiments:

-6,010 comparable observations; confidence>=.90 retains3,381 seed candidates and loses too much
  current cohort coverage. It was not adopted as a blanket filter.
-A two-tier YuNet-specific policy at.85 permits4,946 seeds. Below-threshold candidates may attach
  only against frozen independent cores: best>=.62, support from3 different photos>=.58, and a.10
  margin over another supported core. They cannot found groups or recruit subsequent candidates.
  Other producers retain their own score contract; no generic detector calibration is inferred.
-Strong candidates keep the prior.68/.62/two-photo/.06 attachment rules. Explicit confirmations,
  manual tags and positive decisions bypass automatic seed confidence; rejections remain hard.
-Online ingestion and prototype building use the same admission policy. Stranger/Not-a-face rows
  are explicitly excluded as prototypes; previously the online seed filter only excluded negative
  assignments and ambiguity, so an excluded row retaining a vector/key could attract observations.
-Weak observations remain stored/reviewable; no photo or vector is deleted. Unsupported names/counts
  disappear from the ordinary People surface through normal transactional publication, not special
  label handling or SQL overrides.

On current inputs, private v11 replay:4,946 comparable seeds,6 weak proposals dismantled,145
reattachments,1,717 unresolved observations across all stored rows;4,987,544 comparisons, uncapped.
Both reported retained mixed cohorts have no automatically promoted identity. The large current
cohorts retain1,318/1,450,650/674,434/442 in their largest components; the fourth retains496/561 in
its largest component with several smaller pieces. These are membership-retention counts, **not
identity accuracy**. Some genuine difficult faces are still unresolved; reduced group count alone
is not success. The stricter experiment and its coverage cost are preserved privately.

Cross-core analysis initially found39 candidate pairs. Many strongest links were repeated object
regions, so blindly adding a merge pass would have amplified the defect. After admission there are
only six cross-core candidates at mean>=.30 and best>=.58; the strongest also has same-photo
contradictions. No blanket cross-core merge was introduced. Remaining duplicate identities require
better face evidence/quality evaluation rather than merging these scores indiscriminately.

Regression scope: producer-specific confidence bounds, coherent weak-object series, corroborated
weak-face attachment, low-confidence explicit decisions, cannot-links, and invalid/weak online
prototypes. Final gates, installed artifact and catalog results are recorded in the ledger.

### Durable startup ownership

The first v11 install had no generation commit before Android killed the cached main process:
exit-info reason9/subreason7, `excessive binder traffic during cached`,22 November12:16:26 IST.
A standalone application coroutine was insufficient for this installation path. A unique ordinary
WorkManager startup fallback now holds durable job ownership while calling the same serialized,
transactional repository method. The direct bridge and job coalesce through the repository mutex;
there is no extra inference, Pause override or foreground-service notification. Cancellation leaves
an uncommitted generation for WorkManager retry; explicit failures use bounded exponential retry.

The worker build was started through an explicit debug broadcast, without opening an Activity.
WorkerWrapper confirmed PeopleMaintenanceWorker started while the launcher remained foreground.
Phone-side final commit/results, exact timing and artifact identity are in the ledger. Cached binder
polling itself and the separately observed native cutout crash remain in the open-work queue.

### Unassigned Review reachability

The final audit also found that `observeReview` required assignment=Suggested while unresolved
rows with no cluster are stored as assignment=None plus ambiguous=true. Those candidates were
retained but hidden from Review. The query now accepts None/Suggested ambiguity, with the same
consent/visibility and optional-person filters. The real Room legacy-name withdrawal regression
also verifies those candidates are returned through the public Review API. Existing Review models
already support null suggestions; no new UI navigation or forced identity is required. The queue
retains its bounded50-item window; pagination/skip-through beyond that batch remains a follow-up.

## v13 candidate — weak-attachment corroboration (22 November 2026)

**Status:** source candidate, offline replay only. No APK was built, installed or verified on a
device in this pass. The generation key is `people.regroup.batch.v13`, so an installation would
recompute stored vectors automatically. This section is **MEASURED** unless marked **INFERRED**.

### What changed

- Seed admission is unchanged: a qualified YuNet/ArcFace observation still needs detector
  confidence>=.85 to found or prototype an automatic identity. Weak observations stay stored and
  reviewable and still cannot seed or recruit another observation.
- Only the attach-only band changed. A below-seed observation may join a **frozen, seed-qualified
  core** when at least three different host photos support it at cosine>=.42 and its best host
  cosine is>=.42, keeping the existing .10 lead over a competing supported core. The previous band
  was .62 best / .58 support / three photos.
- The strong path (.68 best, two photos>=.62, .06 lead), explicit anchors, cannot-link, same-photo,
  producer and fragment rules are unchanged. No name, person ID or audit label enters the solver.
- Calibration came from the frozen snapshot, not intuition. The owner-labelled mixed cohorts (1708:
  247 eligible rows, 1735: 16) reached at most **one** host photo at .42 (two at .40; one face
  reached three only at .38). The duplicate identity's weak faces reached three or more host photos
  at .42 in 56 of the 82 rows v12 left unassigned. The three-photo rule therefore carries the
  separation, so the global seed floor did not need to move.

### Replay result on the frozen pre-merge snapshot

All rows are replayed through the production `PeopleBatch`/`PeopleEvidenceRefiner` on the JVM.
"Recovered" is the strict primary-core definition: eligible person-718 rows sharing the largest
person-599 cluster.

| Candidate | Recovered /116 | Confirmed conflicts | 1708 / 1735 composition | Weak-only* clusters | Attachments | Review |
|---|---|---|---|---|---|---|
| v12 shipped (.62/.58, 3 photos) | 23 | 0 | 245 unassigned + two 1-face clusters / 16 unassigned | 0 | 145 | 1,719 |
| global seed floor .83 | 15 | 0 | unchanged | 0 | — | — |
| global seed floor .80 | 18 | 0 | one 3-observation cluster in 1708 | 3 | — | — |
| attach .56 / support .50 | 40 | 0 | unchanged | 0 | 224 | 1,640 |
| attach .52 / support .48 | 53 | 0 | unchanged | 0 | 249 | 1,615 |
| attach .50 / support .46 | 57 | 0 | unchanged | 0 | 266 | 1,598 |
| attach .46 / support .42 | 71 | 0 | unchanged | 0 | 306 | 1,558 |
| attach .44 / support .40 | 80 | 0 | unchanged | 0 | 328 | 1,536 |
| attach .42 / support .40 | 82 | 0 | unchanged | 0 | 331 | 1,533 |
| attach .40 / support .38 | 83 | 0 | **one 1708 row joined the 599 core** | 0 | 347 | 1,517 |
| **v13 shipped .42/.42, 3 photos** | **78** | **0** | **245 + two 1-face / 16** | **0** | **322** | **1,542** |
| v10 reference (not shipped) | 103† | 0 | ten weak-only clusters of 3–27 rows | 10 | — | — |

\* A cluster of >=3 rows with no detector-confidence>=.85 member and no explicit anchor.
† The earlier v10 acceptance run recorded 99/116 using a slightly different eligible set; this
export's strict label definition gives 103/116. Either way v10 also published the weak mixed
clusters that v11 removed.

Further MEASURED details for the shipped candidate:

- 6,975/6,975 rows agree exactly under reversed input and under a second full generation, including
  cluster keys. Same 4,946 comparable vectors, 607 batch clusters, 614 published clusters.
- 4,986,464 exact comparisons, budget not capped; ~8.0 s on the laptop JVM debug replay (not an
  Android benchmark; v12 was ~8.4 s on the same machine).
- The 599 core grows from 1,304 to 1,395 members; +55 of the added rows are person-718
  observations. The two 1708 singleton clusters keep their single seed members; 1735 still has no
  published component. No new junk cluster appears.
- 180 rows move from Review into a cluster (review count falls 1,719→1,542; three rows move the
  other way). Of those moves, 56 are the owner-confirmed 718 series, 34 were v10 person-599 rows,
  9 had no prior person, and the rest rejoin their own prior identity's core.

### Why .42 rather than the lower recall frontier

The labelled junk cohort is the binding constraint, not a global threshold. At support .42 every
1708/1735 row has at most one supporting host photo; at .40 two junk rows reach two photos; at .38
one reaches three and attaches to the main person. The shipped .42/.42 leaves two photos of margin
above every labelled object row while still recovering 55 more duplicate faces than v12. The .40
and .38 trials are recorded but not shipped.

### Residual risks (honest limits)

- **38/116 are still outside the primary core** (INFERRED from geometry, MEASURED counts): 26 stay
  unassigned with insufficient multi-photo evidence; 10 form a strong 718-only fragment (best .714
  to the main core, cross-mean .330, group-photo same-photo conflicts); 2 form a two-photo strong
  cluster. Recovering the fragment would need a lower fragment-merge mean, a lower photo share or
  removal of the same-photo veto. The same snapshot contains a 620↔706 candidate (mean .398, best
  .774) that such a relaxation could wrongly merge, so it was not shipped.
- The weak path verifies a candidate against **host** photos, not the candidate's own consistency
  across its own photos. An unlabelled object with three host matches at .42 could still attach.
  The measured labelled junk did not; that is a sample, not a guarantee.
- Nine non-duplicate attachments crossed prior automatic identities (5 at 706→620, 2 at 1715→1709,
  1 at 1892→1886, 1 at 1910→599). Prior automatic IDs are not truth and these rows passed the same
  three-photo bar, so they may be fragment rejoins rather than errors. No ground truth settles it.
- Only two mixed groups have owner labels and there are no per-face negatives for other identities.
  This is not a purity, library-wide precision/recall or Google-equivalent claim. The 599 group's own
  group-photo membership (several faces per photo) remains a known quality limitation.
- Runtime is a laptop diagnostic. Device performance and publication behavior were not re-measured.

### Catalog surface repairs (independent v12 audit follow-up)

The independent catalog audit (`people-v12-db-verification.md`) found three defects that a plan-only
replay cannot see. They are fixed in this lane; the generation stays `people.regroup.batch.v13`
because v13 has not been installed and this is the same unpublished generation.

1. **Invisible Suggested faces.** Publication used to give every solved face a cluster and clear
   `ambiguous`, but created a person only for clusters with >=3 distinct photos. One- and two-photo
   clusters were therefore `Suggested` with `cluster_id` set and `person_id` NULL: invisible to
   People (which needs `photo_count > 0`) and to Review (which needed `ambiguous = 1`).
   - `PeopleDao.observeReview` now also returns faces in an unowned cluster with at least two
     visible, non-ambiguous photos. The new `cluster_photos` CTE counts distinct photos once per
     query. On the frozen snapshot this is **81 clusters / 164 faces** (one cluster holds four faces
     over two photos).
   - The v13 weak-attach band did not absorb these small components: the snapshot still produced
     **455 unowned <3-photo clusters / 538 faces** (374 one-photo, 81 two-photo), close to the
     device audit's 451 / 535. They are a publication/query gap, not a clustering-threshold gap.
   - A one-photo unowned cluster is now published honestly ungrouped: `assignment = None`,
     `cluster_id = NULL`, `person_id = NULL`. It is not a person and not a Review candidate, so the
     bounded queue is not flooded with single observations. A later generation can propose it again.
   - `PeopleBatch` still produces those small components as evidence; only the publish mapping and
     the Review query changed.
2. **Empty person shells.** `PeopleDao.pruneEmptyUnnamedPersons` deletes rows that are unnamed, not
   hidden/"me", and have no face, constraint or cluster reference. It runs after summary refresh on
   a full publication and on the no-change publication path. Named rows are owner data and are
   never deleted: the device audit names `Harleen` (541) and `Rouge 1/2` (1708/1735); the frozen
   snapshot's only empty named row is `Harleen` 541; after v13 the named `Rouge 1/2` rows
   (1708/1735) also become empty because their mixed faces stay unresolved, and both are retained by
   name. On the frozen snapshot **504 of 1,370** persons were pruneable before publication; the
   device audit measured 1,257 unnamed of 1,260 empty rows.
3. **Confirmed anchors inside automatic clusters.** The publish mapping now clears `clusterId` for
   every `assignment >= Confirmed` row while leaving `personId` and the assignment untouched. The
   cluster summary is recomputed from the remaining members and an anchor-only cluster is pruned.
   On the frozen snapshot **14** confirmed anchors carried a cluster (14 of the 15 confirmed rows;
   one was already detached), and all 14 are detached now.

Measured on the frozen pre-merge snapshot (MEASURED; the device will differ by its 152 later rows):

| Measure | Before | After |
|---|---|---|
| Faces in unowned <3-photo clusters with no surface | 538 (374 one-photo + 164 two-photo) | 0 invisible Suggested identities |
| Two-photo unowned faces reachable | 0 | 164 in Review |
| One-photo unowned clusters | 374 clusters / 374 faces, Suggested | 374 ungrouped observations (documented) |
| Review-eligible rows (ambiguous + unowned pairs) | 1,542 | 1,706 |
| Review window | 50 | 50 (unchanged) |
| Confirmed anchors carrying `clusterId` | 14 | 0 |
| Pruneable empty unnamed persons | 504 of 1,370 | 0 |
| Duplicate 718->599 recovered | 78/116 | 78/116 |
| Confirmed-identity conflicts | 0 | 0 |
| Reversed / second-generation rows | exact | 6,975/6,975 exact |

The queue remains bounded at 50 items. Ordering is unchanged (quality first), and on the frozen
snapshot the first window would hold **37 two-photo candidates and 13 ambiguous rows** (lowest shown
quality .916); the eligible pool is 1,706, so this does not claim the window shows everything. The
374 single-photo observations are intentionally not reviewable: surfacing them would add a
one-photo flood that the audit explicitly warned against, and a single observation is not a stable
identity. If the owner prefers ambiguous rows to outrank two-photo candidates, that is an ordering
change for the UI owner, not a solver change.

Regression coverage is in `PeopleCatalogSurfaceTest` (real Room catalog): one-photo ungrouping and
two-photo Review reachability, named/evidenced person survival against the prune, and confirmed
anchor detachment with unchanged person ids. The People package gate is **84 tests, 0 failures**;
the broader `People*` publication/ingestion classes also pass **18 tests** (not the whole module).

Residual limits: the snapshot counts are pre-device-publication and the 152 later device rows were
not replayed; the prune runs only when a generation publishes, so an install must complete one
pass; and a two-photo unowned cluster is surfaced for review without being promoted to a person.

### 25 November v14: fragment recovery and over-merge audit

The owner asked for a manual pass over small and medium clusters, a comparison against large ones,
and algorithm changes for the wrong groups. The audit used the live 10,199-row catalog, decoded every
stored int8 vector, and opened the actual face boxes as photo contact sheets. The screen is in
`tools/people/` (`fragment_screen.py`, `person_neighbours.py`, `cluster_inspect.py`,
`contact_sheet.py`); private sheets stay under the ignored temp/validation area.

The one large systematic failure was **fragmentation of a named identity**. Seven people (706, 1957,
705, 703, 1960, 1959, 1958) were visually the same woman as person 620, published separately. Their
strongest cross-photo scores to 620 were .774, .706, .687, .676, .656, .603 and .573; their centroids
were diluted by profile, beach, pool, mirror and collage frames. The strong merger needed .66 at the
exemplar and .58 at the centroid, so 705/703 failed; shared collages vetoed 706. The new asymmetric
fragment path folded all seven into 620 in one device reconciliation, logged by the repository.
620 became 586 faces / 545 photos. A post-merge sheet still shows one woman across every added
frame; the 0.23-cosine lowest face is her mirror reflection.

The inverse failure was an **over-merge in a small core**. Person 1852 held two different women
(three photos each), plus faces from a group photo. The cluster mean was .876, above the .40 floor,
so the mean-only split never ran. A same-photo contradiction in a core of at most 12 faces now
forces a rebuild; on the frozen replay this changed exactly 11 faces and left the 599/718 labelled
duplicate metrics identical to a control run without the rule. On the device it separated the group
photo; the two women were then split explicitly into 1852 and 2022 with the app's `Split`
correction (MUST_LINK to 2022, CANNOT_LINK to 1852), and the confirmed anchors were detached.

A **complete-linkage split at .72** was also tried and rejected. It separated 1852's two women but
also cut person 1806, one man photographed on two occasions, into two people. The tool remains as
`hard_split_preview.py` for review triage, not as production logic.

Residual ambiguity is deliberate: 1785/1983 have best .65 but the high-resolution crops show
different women (1983's face is longer with a sharper nose); 1785/1930 look similar under Holi
powder but their best face pair is only **.530**, below the .55 fragment floor; 1771/1924 are
children at .623 with one supporting photo each. None is auto-merged, and no further merge is
justified by the evidence. No library-wide precision or recall is claimed.

Detector false positives were removed on the device: 1715 was four generated artwork images and
1716 nine idol faces. The Not-a-face correction clears person and cluster, the real Room test covers
it, and the device applied all 13 marks. The catalog is now 205 people / 202 visible with 13
Not-a-face rows, 0 empty unnamed and 0 orphan clusters; people 1715/1716 are gone.

Device result after the correction: 205 people / 202 visible, 10,310 faces, 2,229 ambiguous, 106
unowned two-photo clusters / 214 Review-reachable faces, 13 Not-a-face rows, 0 anchored cluster
ids, 0 empty unnamed people, 0 orphan clusters, and a second reconciliation returned `merged=0`.
Generation `people.regroup.batch.v14` is complete; the plan reached the 8M comparison cap
at 273 s, so unproven faces remain Review evidence.



```powershell
pwsh -File validation/people-labelled-2026-11-22/v13-exp/run.ps1 -Prefix v13-prod
python validation/people-labelled-2026-11-22/eval_labels.py v13-prod
python validation/people-labelled-2026-11-22/audit_snapshot.py v13-prod
```

`run.ps1` compiles the current production `core/data/.../people` sources plus the validation-only
`Entities.kt`, `Embedding.kt` and `Replay.kt` shims and runs against
`validation/people-labelled-2026-11-22/v12-replay/premerge` (the frozen pre-manual-merge input).
The replay label file carries `id, cluster, person, assignment, ambiguous`, so the audit script can
model the publication mapping. Use `-Prefix v13-prod-reverse` and `-Prefix v13-prod-repeat` for
order and idempotence checks. `eval_labels.py` prints recovered/116, confirmed conflicts and
mixed-cluster composition; `audit_snapshot.py` prints invisible/unowned counts, ungrouped
singletons and the review-eligible total. Private snapshots, labels and scripts stay ignored; no
photo, vector or name is committed.

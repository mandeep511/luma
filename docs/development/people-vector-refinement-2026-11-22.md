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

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

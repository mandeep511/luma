# People identity convergence

Updated 21 November 2026. Proposed refinement design; current evidence is in the
[private audit report](../research/people-indexing-audit-2026-11-21.md).
The current clean rebuild is the **batch ladder** (`PeopleBatch`, v7): centroid linkage from
.74 to .34, then a separate pass for an absorbed coherent series and a protect pass for a small
identity split across groups. It supersedes the online+cohesion reconstruction for rebuilds over
the same stored vectors. The earlier cohesion pass (v6) remains in the history as the first
conservative half of `§2.3–2.4` (witness merges, collage attachment, an evidence override for
diluted large groups, and a misplaced-face move). Core construction, full labelled
split/refinement, staging and the calibration gates below remain unimplemented. Schema-11
producer/revision
fields, compatible seed selection and calibration input isolation are now implemented.
The owner supplies identity labels; product corrections use existing People actions. Authorized
private local audit copies are permitted; production processing remains on-device and no evidence
is uploaded. Never infer a person's name from a model.

## 22 November implemented subset

The [current investigation](../development/people-vector-refinement-2026-11-22.md) supersedes the
older implementation-status paragraphs below. v10 clears automatic priors in the proposal,
validates weak components with reciprocal-neighbour cores, keeps uncertainty in Review and
reconsiders it when evidence changes. Publication keeps IDs/names by overlap after solving,
checks constraints/current snapshot, and prunes unreferenced summaries. Bridge maintenance makes
the update automatic. Producer keys are namespaced once. Source is covered by focused and
integration tests; the ledger identifies the artifact and physical limits.

This is a bounded implemented subset of the architecture below. It does not provide full learned
edge confidence, event-held-out calibration, persistent staging, an unbounded ANN candidate graph,
or a universal split/merge guarantee. Mean-based screening can miss small foreign modes in a
coherent large identity. Historical origin-person IDs must not become identity truth.

## Problem and current evidence

The clean regroup removes inherited automatic seeds and same-photo collisions, but it
replays an online matcher once. A confirmed identity with four photos remained separate
from an unnamed group with 126 photos in the recorded 550-face run. That observation
requires owner labels before calling the groups one identity. The later empty face
catalog is a scheduling/evidence recovery issue, handled by the time-share lane.

Current code uses assignment cosine 0.45, ambiguity margin 0.04, ambiguity band 0.06,
strong exemplar 0.60, and duplicate merge nearest 0.66 plus centroid 0.58. The handoff's
0.57 is historical. `PeopleRegrouper` constructs `OnlineFaceClusterer()` without an
override. None of these constants establish accuracy after a producer change.

The older 21-face/four-identity report is insufficient for library-wide guarantees. The new
1796-vector audit has current producer/revision evidence; 1795 observations are eligible.
Unknown legacy and incompatible evidence must still be recomputed under a pinned producer.
The owner confirmed all four panels in the audited portrait collage should be one identity.
Thus a universal distinct-face/same-photo veto is a confirmed failure, not a valid hard
identity constraint. Nine strong cross-group pairs are blocked by shared-photo vetoes.
Other images contain statues/printed artwork; detector confidence is not face-recognition quality.

## Decisions

Use conservative identity cores, appearance modes, provisional members, and a bounded
candidate graph. Separate membership evidence from the display identity. One confirmed
person can own several appearance modes across age, pose and lighting. Their vectors
need not agree with a single average. An automatic member cannot immediately become
an anchor for another merge. Old automatic assignments are never ground truth.

Use the current recognizer until producer-correct evidence demonstrates its limits.
The proposal does not claim to reproduce Google's proprietary clustering. Published
face-graph methods motivate checking edge quality, but introduce trained components
and datasets we have not qualified. The first implementation uses explainable scores
and constraints with owner review. [Confidence edges paper](https://openaccess.thecvf.com/content/ICCV2023/html/Wu_Face_Clustering_via_Graph_Convolutional_Networks_with_Confidence_Edges_ICCV_2023_paper.html)

## Evidence and constraint contract

Persist a producer identity containing detector weights, input geometry, channel order,
orientation handling, landmark order, alignment template, embedder weights, normalization
and quantization configuration. Include backend identity until numerical compatibility
has been qualified. Dimension equality never proves compatibility. Store media revision,
face observation revision, producer, consent epoch and evidence epoch with every result.
An epoch fences results that were in flight during a purge or producer transition.

An explicit Confirm or Move is a positive owner label. A name or This is me selection by
itself does not label every member of the group. A manual tag without a vector remains a
valid user association, but supplies no recognizer evidence. Not this person is a directed
face-to-person prohibition. Stranger is unknown identity, not an impostor label against
every person. Not a face is detector feedback and excluded from identity metrics.

Capture correction origin and scope. A whole-group Merge is an explicit identity decision
for that generation, but must not fabricate per-face recognition labels for its automatic
members. New evaluation labels need face-level owner confirmation.

Co-occurrence is contextual evidence. Distinct people in an ordinary group photo require
protection, but collages, reflections and printed portraits can repeat one identity. Explicit
owner must-links must not be contradicted by inferred same-photo negatives. Introduce provenance
for inferred constraints; ambiguous composites stay unresolved rather than becoming universal
cannot-links. Add the owner-confirmed four-panel same-identity fixture and ordinary multi-person
photo fixtures before changing publication behavior. This contextual rule is not yet implemented.

Collapse explicit must-links before proposing automatic unions. Propagate cannot-links
through components, including a face-to-person prohibition against any component that
contains that person's confirmed anchors. Contradictory explicit corrections enter a
resolvable conflict state. No arbitrary ordering silently wins. Ambiguous or stale
constraints never create a guessed assignment. Independent groups with owner-established
identities merge through the owner's existing Merge action.

Separate boxes in one displayed photo veto an automatic identity union. This is a
conservative product rule, with known exceptions for mirrors and composites. An explicit
owner correction can resolve those exceptions. Suppress duplicate overlapping detections
before applying the rule. Same-photo pairs without owner labels are not statistical
negative identity examples. [Interactive clustering research](https://proceedings.mlr.press/v162/angell22a.html)

## Refinement procedure

1. Snapshot compatible visible evidence, correction labels, negative constraints and the
   epochs above. Exclude stale revisions, zero vectors, Not a face, and dormant labels.
   Keep excluded counts by reason so low coverage cannot masquerade as precision.
2. Construct top-k cosine candidates in cancellable blocks. Start with exact blocked
   dot products for an instrumented baseline. Test k=16,32,64 on the development labels.
   Candidate search only proposes comparisons. A missing neighbor is not a cannot-link.
   Adopt approximate search only after measuring neighbor recall on an exact audit subset.
3. Build small, high-confidence cores from reciprocal candidates with calibrated pair
   scores and corroboration across independent photo events. A singleton can remain a
   singleton. Explicit must-link anchors may span multiple appearance cores.
4. Evaluate component unions strongest-first. Require no propagated prohibition, no
   validated contextual co-occurrence conflict across ALL members, no distinct owner identities,
   and corroborated cross-component evidence. Start development with three disjoint
   event-pair witnesses, covering at least three events on each side. Burst copies count
   once. This witness count is a proposed safety heuristic, not an accuracy guarantee.
   Components too small to satisfy it go to review or remain provisional.
5. Recompute the component checks after every accepted union. All constituent appearance
   cores need direct evidence to the proposed identity's trusted cores. An A-B match and
   a B-C match cannot by themselves merge A and C. Freeze the pass's trusted evidence so
   newly attached members cannot create a cascade of self-supporting matches.
6. Attach remaining observations provisionally to the best compatible identity only
   when its calibrated attachment score and runner-up margin pass. A face matching two
   competing identities remains unassigned with both suggestions available to review.
   Provisional observations do not establish merge witnesses. Promote evidence only in
   a subsequent validated core pass, with independent event support and core consistency.
7. Split an old automatic group by reconstructing its cores from face evidence. Explicit
   labels anchor identities, while unsupported automatic members detach or form new cores.
   Route cross-pose cores lacking enough direct support to review rather than claiming a
   measured identity relationship. Avoid complete-link over every face, which rejects
   genuine pose/age changes merely because their weakest pair is low.
8. Store a staged proposal with merge witnesses, rejected unions, ambiguity margins,
   affected IDs and algorithm/configuration identity. Run the validation gates below.
   Publish the generation only while its snapshot epochs still match.

For an implementable first scorer, keep up to eight quality/diversity-selected event
representatives per appearance core. Compute a bipartite graph between the two cores'
events, with an edge when the representative cosine passes T_pair. Require a matching
of size three, so neither endpoint event can supply repeated corroboration. Define the
core score as the largest bottleneck cosine admitting that three-edge matching. If
insufficient events exist, the automatic score is unavailable. For components A and B,
define S(A,B) as the minimum, over cores in BOTH components, of that core's best direct
core score to the opposite component. Require S(A,B) >= T_component, plus veto checks
and a calibrated runner-up margin. Never substitute an indirect path for a direct score.
This makes the A-B-C bridge test executable. User-reviewed positive identity decisions
can connect appearance modes that this deliberately conservative score leaves apart.

The component score uses witness count, runner-up gap and quality/event diversity. Keep a small deterministic threshold grid for development.
Do not train a high-capacity confidence model on 100-300 correlated labels. The training
and evaluation of the WHOLE procedure decides the operating point, not pair EER alone.

## Calibration and evaluation

Use the [one-sitting protocol](../features/people-labelling.md). Split photo events before
examining held-out labels. Near-duplicates and bursts stay in one split. Keep the locked
label manifest private on the device. Corrections affect the live product immediately,
but replay evaluation withholds evaluation corrections from the proposed solver.
Capture pre-correction predictions or replay a frozen snapshot to prevent label leakage.

Development uses about two thirds of the labelled events, with at most 20 declared
configuration candidates. Choose the highest identity recall among candidates with zero
observed false identity joins and zero constraint violations. Lock configuration and run
once on the remaining events. Any tuning after inspecting test results requires new
untouched events. If disjoint identities are available, reserve some for a separate
unseen-identity stress slice. Otherwise report familiar-library performance only.

Report genuine/impostor score distributions per producer and per identity, plus difficult
slices. Weight identities and events rather than allowing a large burst to dominate.
Negative examples must include similar-looking people and actual competing candidates.
Maintain a separate random audit of proposed automatic decisions. An actively selected
hard-case set diagnoses failures but cannot estimate overall deployment prevalence.

Measure pairwise precision/recall on known labels, macro identity recall, fragments per
known identity, mixed-label groups, unassigned coverage and review burden. Include all
unassigned labelled faces in recall denominators. Report proposed joins and membership
moves, their affected photo counts, and the worst observed contamination event. Untagged
faces remain unknown. A pure labelled subset is not proof that a whole group is pure.
Bootstrap by identity/event blocks where enough blocks exist, and show the number of
independent blocks. Labelled face-pair count is not independent trial count.

With zero errors in n independent audited decisions, the one-sided 95% binomial upper
bound is 1 - 0.05^(1/n). For n=60 it is 4.87%, n=100 gives 2.95%, and n=300 gives 0.994%.
About 2995 independent zero-error decisions are needed for a 0.1% upper bound. Correlated
family/event decisions weaken those interpretations further. These are statistical
calculations, not measured app error rates. A 100-300 confirmation sitting supports a
local pilot and ranking improvements, not a near-zero global false-merge claim.
[Exact binomial intervals](https://www.itl.nist.gov/div898/software/dataplot/refman2/auxillar/exacbici.htm)

Proposed release gates are zero explicit constraint violations, zero observed false joins
on locked labels, and lower fragment count than the frozen current algorithm without
increased mixed-label groups or reduced labelled assignment coverage. Report uncertainty
and each difficult slice. If no configuration meets the precision gate, keep uncertain
unions in owner review and improve evidence. No arbitrary recall percentage is asserted
before a post-producer baseline exists. Automatic cross-group unions remain in shadow
until this gate passes. Ordinary owner corrections stay available throughout.

## Persistence, publication and reruns

Proposed new records are FaceProducer, FaceEvidence (revision/epoch), IdentityDecision
(origin/scope), RefinementRun, StagedMembership and MergeProposal (witnesses/reasons).
Adapt existing entities where practical. Any entity change needs the next available Room
schema version, migration tests and committed schemas. No version bump is performed by
this document. Existing `FaceEntity` membership fields can remain the compatibility
projection, written only by the publication transaction, while consumers are migrated.

Debounce new evidence and corrections into one unique maintenance request. Prototype a
trigger at 100 new compatible observations or ten minutes since the first dirty event,
whichever arrives first while scheduling permits. These are tuning candidates. Explicit
review/correction triggers the affected neighborhood promptly. Periodically run the full
pass to recover candidates missed by bounded neighborhoods. Consent withdrawal cancels
work and deletes staged private evidence. Producer changes create a fresh evidence epoch
and re-embed rather than relabel old vectors. Access loss, edits and deletion invalidate
affected observations and proposals immediately. Restoration needs current evidence.

Checkpoint phase, snapshot epochs, cursor and immutable configuration after each bounded
block. Cancellation returns without publication. Resume only against matching epochs,
otherwise discard/restart staging. A completed run with no assignment differences is a
no-op. Recompute affected persons, covers and review counts in the same publication
transaction as assignments and the active generation pointer. Preserve stable display IDs
through a deterministic one-to-one overlap match AFTER clustering. Old IDs influence
continuity only, never identity matching. Expire or generation-check old Undo tokens.

A merge proposal references stable observation IDs/revisions and the generation that
produced it. Review validates those references before applying. Owner Merge/Confirm/Move
and Undo update the same decision store. A deleted photo or split group cannot leave an
executable stale suggestion. Release the DB writer before graph computation. Use the
existing scheduler's maintenance budget, bounded work and query preemption. Coordinate
with the separate face-majority time-share lane rather than inventing another scheduler.

## Cost and experiments

10000 x 512 float32 vectors occupy 20.48 MB before object/index overhead. A dense float32
similarity matrix occupies 400 MB. Unique all-pairs evaluation requires 49995000 dot
products, or 25597440000 scalar multiply-accumulates. Fits-in-memory does not imply a
cheap phone pass. A directed top-32 ID/score graph uses 2.56 MB before overhead. Stream
scores in blocks and retain bounded candidates. Account for mappings and model residency.

Prototype against current compatible evidence without publishing, then measure on the
Pixel benchmark build. Record candidate-search time, graph/refinement time, cancellation
latency, peak RSS/PSS, model reload overhead and energy/thermal impact. Measure exact and
approximate candidate recall independently of identity quality. Do not promise GPU/NPU
speed from the embedding backend. Face inference and graph search have separate backend
qualification and numerical parity requirements.

Required adversarial cases include A-B-C bridge chains, two similar relatives in one
photo, reflections resolved by owner correction, duplicated crops, low-quality bridges,
age-separated appearance modes, all-neighbor ties, conflicting positive/negative labels,
producer mixes, late results after purge, edits during staging, process death and Undo
from a superseded generation. Arrival-order permutations must preserve constraints and
produce deterministic results for the same complete snapshot.

## Implementation lanes and ownership

| Lane | Owned responsibility | Deliverable and dependency |
|---|---|---|
| P0 | Producer/revision/epoch schema in database and face-result transport | Provenance and fences. Freeze schema/API with scheduler owner before migrations. |
| P1 | Existing correction/review flows and private evaluation manifest | Label origin, event splits and frozen predictions. Depends on P0 identities. No separate labelling app. |
| P2 | Pure solver in `core:data/people`, candidate graph and component checks | Deterministic shadow proposals and adversarial tests. Develop with fixtures, qualify using P0/P1. |
| P3 | Repository publication, dirty epochs, maintenance scheduling and recovery | Staging, cancellation and atomic publish. Sole owner of shared repository hunks. Depends on P0/P2. |
| P4 | Existing People Review, proposal evidence and reversible corrections | No auto-name, stale-proposal checks, source photos and Undo. Depends on P1/P3 contracts. |
| P5 | Frozen-snapshot replay, benchmark and private reports | Before/after labels, uncertainty, memory/time and gates. Depends on all frozen interfaces. |

Do not start overlapping builders before the schema and correction contract freeze.
Run one Gradle invocation at a time. Keep the in-flight time-share lane's runtime files
outside these solver changes. First milestone is provenance plus replayable shadow
proposals, followed by owner review and measured publication. The current one-shot clean
regroup remains the rollback baseline. The existing SQL/cascade lifecycle work is reused.

## Adjacent hard problems

Retrieval agreement needs its own frozen query/corpus relevance labels. Have the owner
judge results for text and image queries, including no-match queries. Use event-separated
holdouts, nDCG@k/Recall@k, no-result behavior and latency. CPU/GPU top-k overlap is numerical
agreement, not relevance. Partial corpus coverage must be reported for both backends.
Preserve one compatible vector space. Do not borrow People identity labels for semantic
search evaluation. Continue the existing acceleration harness in its owning lane.

W7 is a shared connectivity contract. A disconnected or unknown runtime must outrank
wait-reason copy, while committed counts remain valid. Implement one producer and test
all readers, including Sources, People, Settings, notification and onboarding. It is a
separate bounded task and does not require changing this clustering algorithm.

# People (`:feature:people`, `core:data/people`)

## What it does

Explore hosts named/unnamed face groups, source photos, Review and reversible corrections.
The repository owns assignments; the shared runtime supplies detected faces and vectors.
Product/design contracts: [spec](../spec.md), [empty states](../design/empty-edge-states.md),
[adaptive layouts](../design/adaptive-layouts.md), [convergence design](../architecture/people-convergence.md).
Current measured scope: [22 November investigation](../development/people-vector-refinement-2026-11-22.md).

## Entry points

- PeopleRoute/PersonRoute/PeopleReviewRoute/PeopleChooseMeRoute/PeopleTagRoute in PeopleNavigation.
- PeopleViewModel and its root/detail/review models expose immutable leaf state and corrections.
- CatalogPeopleRepository implements consent, ingestion, snapshots, publication and Undo.
- MlResultsBridge starts result delivery and automatic maintenance independently of visiting People.
- PeopleRegrouper → PeopleBatch → PeopleEvidenceRefiner produce a pure stored-vector proposal.

## Evidence and consent

Catalog11 stores vector producer and media revision. Unknown/incompatible legacy vectors do not
enter automatic matching. Current runtime: YuNet + ArcFace R50 RGB; no model swap in this pass.
Face results, seeds and calibration require compatible provenance; dimensions alone are insufficient.
Names are user labels, never inferred identities or ground truth for every face in a group.

Faces require shared face consent. Without it, flows empty and mutations fail AccessRevoked.
The bridge rechecks consent/source revision/visibility when committing runtime results. Acknowledged
Pause remains shared across scan queues; rebuilding stored vectors does not resume native indexing.

## Automatic grouping generation v11

Automatic prior person/cluster IDs are cleared in the working proposal. Explicit anchors,
Not-this-person decisions and producer partitions remain. Old automatic membership is never truth.
YuNet/ArcFace automatic seeds require detector confidence>=.85 (not a probability of identity).
Weak detections remain candidates but cannot establish groups or act as prototypes. Explicit positive
corrections remain authoritative. `quality` currently stores detector confidence; pose/blur/occlusion
flags are placeholders, not a real assessor. Other producers need their own admission calibration.
The coarse ladder proposes components; density validation then dismantles weak mixed proposals:

- Weakness uses exact mean cross-photo cosine (starting floor.40), computed in O(n*d) by vector sums.
- Reciprocal top3 neighbours at.62 form supported cores; three different photos promote an automatic
  core. Current-component owner/rejection checks apply to every union. Same-photo weak joins are
  conservative; explicit positive decisions remain authoritative.
- Unsupported observations go to Review. Reattachment needs best≥.68, two photo supporters≥.62 and
  a.06 competing-core margin. Supporters are frozen, so tentative assignments cannot self-reinforce.
- An unowned automatic cluster with two or more photos is reviewable even though it has no person
  row; a one-photo cluster is published as an honestly ungrouped observation (`None`, no cluster,
  no person) rather than a Suggested identity. This keeps single observations out of the bounded
  Review queue.
- Weak YuNet candidates attach only with best>=.42, three independent-photo supporters>=.42 and
  a.10 lead over another supported core. Frozen supporters prevent weak-candidate chaining. v13
  lowered only this attach-only band from .62/.58: the labelled mixed/object cohort reached at most
  one host photo at .42, while weak faces of the confirmed duplicate identity reached three or more.
  The .85 seed floor, the strong .68/.62 path and the fragment rules are unchanged.
- Future passes reconsider current ambiguous vectors. Review is uncertainty, not permanent rejection.
- Final display IDs are matched one-to-one by overlap, after solving. Names/covers can survive on
  the largest compatible descendant; they cannot force a geometric merge or override a rejection.

Parameters are inspectable starting values, not calibrated probabilities. The algorithm has no
special-case person IDs, names, audit groups or paths. Small foreign series inside a coherent large
identity and low-quality/non-face inputs remain quality risks requiring labelled evaluation.

The v12 build adds a final fragment comparison after weak proposals are split. Each merger needs
support from both groups across distinct photos, a clear lead over other eligible matches, and
compatible ownership, rejection and same-photo evidence. Only mutual best matches merge.
Tentative attachments to the same group are also compared with each other when they come from one
photo. Incompatible candidates without a clear winner stay in Review.

### v14 fragment adoption and over-merge split

Generation `people.regroup.batch.v14` adds two evidence-backed paths after the 25 November device
audit. Both are inspectable constants, not person/name/path special cases.

- **Asymmetric fragment adoption.** A small group (at most 15 photos) may fold into a large identity
  (at least 30 photos) when at least two of its photos and three of the target's photos reach a
  `.50` cross-photo edge, the strongest pair reaches `.55`, the runner-up is at least `.10` behind,
  the target's exact cross-photo cohesion is at least `.42`, and the supporting detections meet the
  `.85` seed-confidence floor. It never merges two small or two medium groups, so a pair of
  lookalike siblings cannot be collapsed by this path. Shared photos do not veto the path: a
  collage or a mirror selfie is not two people, and the independent-photo support carries the
  decision. A confirmed owner decision still wins, and a cannot-link pair is never adopted.
- **Same-photo contradiction split.** In a core of at most 12 faces, two faces on one photo below
  `.50` force a rebuild. One photo cannot contain the same identity twice at unrelated angles; a
  group photo that fused two people must be split. The cap is deliberate: duplicate detections and
  reflections in a large identity are common, and the frozen replay showed an uncapped version cut
  a 1,272-face core to 22.
- **Reconciliation after publication.** `rebuildAutomaticGroups` calls the duplicate merger after
  the generation commits. A promoted small appearance mode can no longer stay a separate person
  until the next ingestion batch. The merger logs each `from -> into` pair and its strongest
  cross-photo score.
- **Confirmed anchors are not cluster members.** `assign(confirm = true)` clears `clusterId`, and
  publication also detaches anchors. A maintenance action exists for an explicit split that ran
  outside publication.

A complete-linkage split at the `.72` merge floor was also implemented and **rejected**: it
separated the two women in one cluster but cut person 1806, who is one man photographed on two
occasions, into two people. The shipped refiner keeps only the same-photo contradiction split.
Residual lookalike pairs (different centroid/evidence trade-offs) stay separate and are left for
Review or a manual Merge; they are not auto-merged.

## Scheduling, publication and lifecycle

A unique WorkManager startup fallback in app/people owns durable catalog maintenance across Activity
backgrounding/process restart. It calls the same mutex-serialized repository, checks loaded consent,
and retries bounded failures without inference, foreground notification or native Pause changes.
An application-scoped conflated consumer in MlResultsBridge requests maintenance at startup,
consent/count changes and face deliveries. Fifty new observations coalesce growth work; decreases
are eligible for repair. The current exact proposal bound is12k comparable vectors; refinement has
an8M-comparison limit and O(3n) neighbour storage. A capped/ambiguous result stays reviewable.
No dense library matrix, original decode, native model load or GPU/NPU lease is used.

CPU work runs on Default, I/O off main, with cancellation checks. Publication compares the captured
faces, constraints and people before one transaction; a concurrent correction retries the proposal.
Counts/covers refresh together; unreferenced cluster summaries are pruned while hidden references
survive. Later passes write only changed assignments and affected cluster/person summaries;
an unchanged pass preserves unrelated timestamps. A generation change or visibility decrease refreshes
all summaries. Progress/growth use visible counts and capacity uses comparable evidence. Purge clears all
regroup generations/counters, face data and decisions
according to the existing consent flow. Media lifecycle fences remain shared with other indexes.
Audit same-count revision/access invalidation and Undo across generations; see the report.

Changing parameters/algorithm bumps PeopleRebuildPolicy.GENERATION so existing vectors are rebuilt
automatically. No manual merge or re-embedding is needed to apply a grouping generation. Producer keys are
namespaced exactly once; changed recognizers cannot silently reuse an old observation's cluster key.
Versioned identical runtime replays preserve face IDs, assignments and summaries, ignoring old
runtime cluster proposals. Actual replacement evidence marks the generation dirty even without count
growth. Legacy unversioned proposals retain their compatibility behavior.
Stranger/Not-a-face and weak automatic observations cannot be online cluster prototypes.
Models/preprocessing changes require a new producer identity and their own qualification/re-embedding.

## Corrections and continuity

Confirm/Move create positive ownership; Not this person creates a directed rejection, leaving other
identities eligible. Stranger is unknown; Not a face excludes detector feedback from recognition.
Both also clear the automatic cluster id; a person or cluster left empty is pruned, so a corrected
false positive cannot remain a People row. The device pass removed 1715 (generated artwork) and 1716
(idols) this way: 13 Not-a-face rows, 205 people / 202 visible, 0 empty unnamed, 0 orphan clusters.
Merge/Split/Tag/Hide/Set cover/This is me keep their existing transaction and Undo behavior.
A manual group merge is an owner correction and must not be counted as an automatic accuracy result.
Naming alone changes no recognition labels. Publishing detaches confirmed anchors from automatic
clusters while keeping their person id; a confirmed assignment also clears the cluster id at the
correction itself, so an explicit decision is never a machine cluster member.
Unnamed empty automatic person shells are pruned after summary refresh. Named rows and any row with
a face, constraint or cluster reference are retained. Review includes ambiguous None/Suggested rows,
unassigned candidates without a proposed person, and faces in unowned clusters with at least two
visible photos; explicit Stranger/Not-a-face rows are excluded. Its bounded50-item window is not the
full unresolved count.

## Performance and wiring

Progress and learning counts remain leaf flows. Finding faces measures detector coverage; learned
faces are catalog evidence. A stored-vector rebuild is its own state: with a list already loaded it
is a quiet indeterminate lead above the usable grid; before the first list it is the full state
panel. Both say "Refreshing people" and use only the real learned-face count (omitted when absent).
The body names what is safe in plain words - names and corrections stay exactly as they are - and
says the owner can keep using Gallery. The full panel also carries one indeterminate status line,
because there is a real wait with no honest percentage; it is not a fake bar.
Stable keys/content types and leaf state preserve selection/scroll.
No DB/vector work belongs in composition, gestures or frame callbacks. UI instant Pause/Resume,
ordered ACKs and error rollback follow [ML](ml.md). The native model scheduler still owns inference,
thermal policy and interactive GPU preemption; grouping uses stored data in the app process.

Bindings use Metro/AppScope; feature depends on core modules. People exposes routes through app
navigation. Search consumes visible catalog people via the PeopleRepository bulk presence method.
Wardrobe consumes This is me. Excluded/stale/invisible evidence must not become identity evidence.

## Tests and extension

Run :core:data:testDebugUnitTest and :feature:people:testDebugUnitTest; app assembly verifies wiring.
Tests cover hard constraints through repair, positive anchors, producer isolation, input order,
review retention/reconsideration, frozen supporters, capped work, ID continuity, purge and automatic
startup maintenance without native inference. They establish mechanics, not recognition accuracy.
Use the read-only [vector export tool](../../tools/people/export_vectors.py) for private laptop trials.
Keep outputs ignored; evaluate held-out photo events and report false merges, fragments and coverage
separately. Preserve ordinary group photos, collages/reflections, aging, lookalikes, cancellation,
source changes and repeated publication in future algorithm checks.

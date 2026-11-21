# People re-clustering plan — 21 November 2026

> **Status addendum (same day, later pass).** The conservative half of this plan shipped as
> `PeopleCohesion` v4: witness-gated merges of existing groups (three cross-photo photos per side at
> ≥.66), no same-photo merge edges, and attachment of unpromoted faces via two cross-photo strong
> neighbours. It preserves anchors, names and constraints and reuses the stored vectors. The
> ordered core builder, full split/refinement, staging and calibrated thresholds below remain the
> next lane; this document is still the design of record for them.

Read-only design plan. No source, schema, device, Gradle or private-evidence change was made.
The private snapshot was read only to compute aggregates; no names, paths, vectors or face ids are
reproduced here. Numeric tags:

- **[M]** measured: recomputed for this plan from the 21 Nov private catalog snapshot, or quoted
  from its audit JSON.
- **[D]** documented: recorded in
  [the indexing audit](../research/people-indexing-audit-2026-11-21.md) or
  [the convergence design](../architecture/people-convergence.md).
- **[P]** proposed: an implementation starting value or estimate, not a measured result.

No accuracy, precision or near-zero-error claim is made. The owner-confirmed four-panel collage label
stays a private evaluation fixture and is not applied to the live catalog by this document.

## 1. Verdict: logic, not embeddings

| Check | Result | Tag |
|---|---|---|
| Vectors, dimension, producer | 1,796; all 512-byte int8; one producer `faces.yunet-arcface_r50@d0971591-rgb` | [D] |
| Zero vectors | 0; raw norm min 126.04, median 127.17, max 128.00 | [D] |
| Eligible compatible observations | 1,795; one excluded assignment (`Stranger`) | [D] |
| Current groups / named people / constraints | 72 groups; 1 named identity; 0 constraints | [D] |
| Faces closer to another group's nearest by >.04 | 51 | [D] |
| Cross-group pairs, nearest top-8 ≥.60 / ≥.66 | 13 / 9; all nine share a photo | [D] |
| Same-photo pairs in the cohort | 2,715; current same-group same-photo pairs: 0 | [M] |
| Different-person cross-photo cosine | p95 .207, p99 .486 | [M] |
| A-B-C style fragmentation | 559 graph components at a single .60 edge, largest 290 (naive diagnostic) | [M] |

The decisive case is the owner-confirmed collage. Its four faces are one identity, are in one photo,
and have pairwise cosines **.333, .394, .485, .715, .723, .753** [M]. They currently sit in three
different persons of **237, 5 and 34** faces, plus one unassigned face [M]. Each face has a
cross-photo match at **.905–.970** [M]. The embeddings therefore place them with other photos of the
same identity; the grouping split them because a same-photo pair was treated as a hard negative and
because greedy seeds were order-dependent. Two of the six collage pairs are below the assignment
threshold, so no pairwise-threshold tweak can close the collage either.

**Conclusion: this is a grouping-logic failure, not an embedding failure. The stored 1,796 vectors
are usable for re-clustering without re-embedding.** Caveats are real but separate: 210 crops are
under 40 px and 306 detections are below .8 detector confidence [D]; statues and printed faces are
indexed [D]. Those call for quality policy and review, not a new model.

The existing destructive merge bar should not be lowered. The repair is a deterministic graph pass
with the **existing** .66 nearest / .58 centroid component gate, three-photo corroboration, and no
blanket same-photo veto.

## 2. Replacement batch algorithm

New pure-JVM class `BatchFaceReclusterer` in `core/data/people`, independent of Room and Android.
`PeopleRegrouper.plan` becomes a thin adapter. The online clusterer remains for live ingestion until
a later incremental pass; this plan replaces the one-shot rebuild over existing vectors only.

The pass is `eligible → FaceGraph.build → CoreBuilder.build → ComponentMerger.merge →
ComponentAttacher.attach → PersonContinuity.resolve`; every stage is pure and deterministic.

### 2.0 Inputs, exclusions, order

- Include only visible rows with `embedding != null`, a non-null producer, current media revision and
  `assignment in 0..3`; partition by producer and dimension. Ordinals are `0 None, 1 Suggested,
  2 Confirmed, 3 ManualTag, 4 Stranger, 5 NotAFace`; only `0/1` are recomputable, `2/3` are anchors,
  `4/5` are fixed negatives. Constraint kinds are `0` must-link / `1` cannot-link. Zero-norm rows are
  excluded.
- Collapse duplicate boxes with IoU > .50 (keep higher quality); do not merge distinct boxes.
- Canonical order `(mediaId, boxTop, boxLeft, boxRight, boxBottom, faceId)`; ties on face id, then
  component key. Seeds need `sizePx >= 40` [P]; non-seeds may attach but cannot found a core or
  supply a merge witness. Quality is a weight in `0.1..1.0`, never a hard exclusion.

### 2.1 Exact cosine candidate graph

- Score with exact int8 dot products and stored raw norms (`cos = dot/(normA*normB)`); 512 terms fit
  Int32 [M arithmetic], so there is no float-normalization drift.
- Process 256-row blocks [P] with a top-`k` heap per face (`k = 32` [P]); retain candidates at `>= .55`
  [P]. A candidate is a proposal, never a negative label; store `(from, to, cosine, samePhoto)`.
- Cost: 1,795 faces = 1.61M unique pairs / ~824M multiply-adds; 10k = 50M pairs / ~25.6B [M
  arithmetic; D for 10k]. Never allocate a dense 10k² matrix.

### 2.2 Conservative cores (no greedy order)

- Rank seeds by `(seedEligible, degree, quality, faceId)`; iterate deterministically.
- Start a core from the best unassigned seed. Add neighbour `j` when all hold [P]:
  - cross-photo with the seed and with every existing member;
  - `cos(seed, j) >= 0.62`;
  - support fraction `count(cos(j, m) >= 0.50) / members >= 0.60`;
  - core size < 32.
- A core is a medoid star with majority support, not single-link. This stops an A-B-C chain: C may
  match B but fails support to A, so it cannot join A's core. A face that joins no core stays
  unassigned or attaches later; it does not create a person by itself.

### 2.3 Component merge with three independent photo witnesses

- Candidate core pairs come from cross-photo edges at `>= .66` [P; the existing destructive bar].
  Build a strongest-first bipartite matching requiring **3** edges, **3** distinct photos per side and
  **2** participating faces per side; a single bridge face or burst cannot carry it.
- Also require top-8 centroid `>= .58` [D/P], no different names, no cannot-link or contradiction,
  and all witnesses cross-photo. Merge strongest-first and recompute from frozen witness edges only;
  a union needs a direct matching, never an indirect path. That is the A-B-C guard.
- Measured feasibility on the confirmed collage: the three affected group pairs have `3/5, 21/115,
  5/139` distinct witness photos at `.66` and top-8 centroids `.779–.849` [M]. These clear the photo
  and centroid gates; replay must confirm that at least two faces per side participate, so closure is
  a testable expectation, not a claimed result.

### 2.4 Same-photo policy (fixes collages, protects group photos)

Same-photo co-occurrence is **context**, never a universal negative and never a core edge.

| Situation | Core | Component merge | Attachment | Review |
|---|---|---|---|---|
| Cross-photo, thresholds pass | yes | yes | yes | no |
| Same-photo, no owner label | no | only through the cross-photo three-photo matching above | allowed only with ≥2 cross-photo strong neighbours in the target | yes at ≥.66 |
| Same-photo, owner must-link | pinned | pinned | pinned | no |
| Same-photo, cannot-link | never | never | never | conflict item |
| Overlapping duplicate boxes, IoU > .50 | collapsed | collapsed | collapsed | no |

The attachment override is the measured collage mechanism. An unassigned face in a photo already
represented in a component may join only with at least two cross-photo neighbours in that component
at `>= .66` from distinct photos; the confirmed fourth collage face has three at `.887–.932` [M].
An ordinary second person in a group photo lacks that support, so the default veto still protects
the photo. A two-face collage with no other photos stays split and becomes a "Same person?" review
suggestion; the owner's must-link resolves it durably.

### 2.5 Attachment and ambiguity

For each remaining face, against each eligible component: `nearest` is the best cosine to a member;
`centroid` is the cosine to the top-8 distinct-media centroid. Attach when either [P]:

- `nearest >= 0.66` and `nearest - runnerUpNearest >= 0.06`; or
- `centroid >= 0.58`, `nearest >= 0.55`, and `centroid - runnerUpCentroid >= 0.06`.

Apply the same-photo rule from §2.4 before accepting. Use the existing ambiguity convention: margin
`< 0.04` with a runner-up inside the `0.06` band records the likely cluster but leaves `person_id`
null and `ambiguous = 1` for review. Never reinforce a quarantine face into a centroid in this pass.

### 2.6 Constraints and conflicts

- Collapse explicit must-links before automatic unions. A face must-linked to person P pins to the
  component carrying P's confirmed/manual anchors; if none exists, it creates a component already
  owned by P. A cannot-link excludes every component containing P's anchors and propagates to all
  members; it is a directed prohibition, not a global exclusion from other identities.
- If a component would contain anchors of two different named persons, or a must-link and cannot-link
  for the same pair, do not guess: keep the old assignment, mark the face/component for review, and
  report a conflict count. No arbitrary iteration order wins.

### 2.7 Promotion, stable ids, and names

- A component becomes a person when it has **3 distinct visible photos** [D], any confirmed/manual
  anchor, or a reused named person. A named person with zero surviving members keeps its row and
  name with 0 photos. Manual tags supply membership, not a vector.
- Reuse `persons.id` by continuity: confirmed/manual overlap first, then named-person overlap, then
  automatic overlap; strongest one-to-one wins, ties go to the lower old id. A named person's id is
  never transferred to a component with no member from that person.
- If a named identity splits, the name stays with the component holding the majority of its
  confirmed anchors; other fragments become unnamed. If two named people would merge, block it and
  create a review item.
- New cluster keys are deterministic: `faceProducerKey(minFaceId, producer)`, collision-checked.
  Rerunning the same snapshot yields the same partition and person mapping. `persons.id` is the
  stable display identity; `face_clusters.id` is internal metadata.

### 2.8 Starting thresholds and validation grid

| Parameter | Start | Basis | Tag |
|---|---:|---|---|
| `TOP_K` | 32 | Bounded candidate graph; exact search is cheap at 1.8k | [P] |
| `MIN_EDGE_COSINE` | .55 | Above measured different-person cross-photo p99 .486 | [M]/[P] |
| `CORE_COSINE` | .62 | Below documented genuine p50 .659; above different p99 .486 | [D]/[P] |
| `CORE_FLOOR_COSINE` | .50 | Above different p99 .486; majority support, not complete-link | [M]/[P] |
| `CORE_SUPPORT_FRACTION` | .60 | Prevents a low-similarity bridge joining a core | [P] |
| `WITNESS_COSINE` | .66 | Existing destructive merge bar; documented genuine median .659 | [D]/[P] |
| `WITNESS_MATCHING` | 3 photos/side | Independent-event corroboration; not an accuracy guarantee | [P] |
| `COMPONENT_CENTROID` | .58 | Existing `DuplicatePersonMerger` centroid gate | [D]/[P] |
| `ATTACH_COSINE` | .55 | Above different p99 .486 | [M]/[P] |
| `ATTACH_CENTROID` | .58 | Same conservative bar as destructive merges | [D]/[P] |
| `MARGIN` | .06 | Wider than the .04 ambiguity margin; avoids ties | [P] |
| `MIN_SEED_SIZE_PX` | 40 | 210 measured crops are below 40 px | [D]/[P] |

Development grid: `MIN_EDGE {.50,.55,.60}`, `CORE {.60,.62,.66}`, `k {16,32,64}`,
`witness {2,3,4}`, `attach {.52,.55,.58}`. Do not run the full Cartesian product; declare at most
20 candidates around the start values, evaluate on the development event split, and select the
highest labelled recall with **zero** observed false joins and **zero** constraint violations. Lock
the choice and run once on the held-out split. With four private labels this can validate the
specific collage failure, not estimate library-wide precision.

## 3. What is preserved, what is recomputed

| Data | Rule |
|---|---|
| `faces.embedding`, `embedding_producer`, `embedding_revision`, box, quality, flags | Never touched. No re-embedding, no media read. |
| `assignment >= 2` (`Confirmed`, `ManualTag`) and `assignment 4/5` (`Stranger`, `NotAFace`) | Never moved, made ambiguous, cleared or overwritten. `2/3` are anchors; `4/5` are excluded from the graph and promotion. |
| `face_constraints` rows | Never deleted or rewritten. Must/cannot links win over every automatic edge. |
| `persons.name`, `isMe`, `hidden`, `cover_face_id`, `persons.id` | Names never invented or cleared; names follow anchored members. `id` is preserved by overlap continuity and never renumbered wholesale. A pinned cover is kept when its face remains; if it detaches, clear the pin and choose the best eligible face (existing behavior). |
| Automatic `person_id`, `cluster_id`, `assignment 0/1`, `ambiguous` | Recomputable. |
| `face_clusters.face_count`, `representatives`, `persons.photo_count`, `pending_review` | Recomputed. Representatives are 8 best faces on distinct media, not 8 from one burst. |
| `media`, ML ledger, runtime evidence | Untouched. The pass is catalog-only. |

The one named identity is a **display name**, not a confirmation of its automatic members (documented
audit). It participates in id continuity, not vector anchoring, unless individual faces are Confirmed
or must-linked.

## 4. Minimum schema and repository change

**No schema bump.** Reuse `faces.cluster_id/person_id/assignment/ambiguous`, `face_clusters`,
`persons`, `face_constraints` and `kv_state`. No new tables, no migration, no producer-pin change.

### 4.1 Repository and DAO

- `PeopleDao`: add only read query `regroupClusters()` for the before-image. `regroupFaces()`,
  `regroupConstraints()` and `regroupPersons()` already exist.
- `PeopleRegrouper.planGraph(faces, constraints, config)` returns a richer `Plan`: `rows`,
  `anchoredPeople`, `clusters`, `createdPeople`, `summary`, `beforeImage`.
- `CatalogPeopleRepository.rebuildAutomaticGroups` switches its marker to `people.regroup.graph.v4`,
  calls `planGraph`, and publishes through `publishRegroup`.
- `PeopleDao.resetRegroupGeneration` must clear v1/v2/v3 **and v4** on purge. The existing v3 marker
  stays complete; it is not reset.

### 4.2 Publication transaction

```
snapshot = db.withWriteTransaction { Snapshot(regroupFaces(), regroupConstraints(),
                                               regroupPersons(), regroupClusters()) }
plan     = withContext(Default) { PeopleRegrouper.planGraph(snapshot, config) }
before   = plan.beforeImage()          // recomputable rows only
before.writeAtomically(generationFile) // fsync before the writer opens

db.withWriteTransaction {
  if (!granted()) return@withWriteTransaction false
  if (!sameSnapshot(snapshot.faces, dao.regroupFaces()) ||
      snapshot.constraints != dao.regroupConstraints() ||
      snapshot.persons != dao.regroupPersons()) return@withWriteTransaction false
  val inserted = insertPersons(plan.createdPeople)   // new-person slots -> real ids
  val out = plan.materialize(inserted)               // binds clusters, faces, person updates
  upsertPersons(out.people)                          // names/covers preserved
  upsertClusters(out.clusters)
  upsertFaces(out.faces)                             // automatic rows only
  detachInvisibleAutomaticFaces()
  refreshPersons(all ids, now)
  kv.putKv(KvEntity("people.regroup.graph.v4", "complete"))
}
```

Retry the snapshot up to three times, as today. Compute outside the write transaction; never hold the
DB writer while scoring. Cancellation before commit leaves the old generation untouched. A changed
snapshot causes a retry; a third failure leaves the old generation and retries on the next People
visit. A run with no membership difference writes only the marker and reports `changed = false`.

### 4.3 Undo and rollback

- `RegroupUndoStore` writes a compact private before-image of
  `(faceId, personId, clusterId, assignment, ambiguous)` for every automatic row, the ids this run
  created, a generation hash and a CRC, to `filesDir/people/regroup/<generation>.before`. No vectors,
  boxes, names or paths.
- Register one `UndoToken` with the existing `UndoRegistry`. The token carries the generation hash;
  a later rebuild makes it stale and it must fail cleanly rather than partially restore.
- `restore(before)` is one transaction: restore face membership, delete created persons/clusters only
  if still empty, rebuild the derived cluster rows from the restored faces, and refresh persons.
  Names, `isMe`, `hidden`, covers and confirmed/manual rows are never modified, so they need no
  before-image.
- A "Restore previous grouping" action in People settings can use the same file for 24 hours [P], so
  Undo survives process death. Crash safety: the file is written before commit (orphan harmless),
  SQLite rolls back a mid-commit crash, and the marker re-runs after a post-commit crash.

### 4.4 One-shot run on the current 1,796 vectors

- Trigger: the first People visit after upgrade (`observePeople().onStart` already calls
  `rebuildAutomaticGroups`), or a debug broadcast `app.luma.debug.REGROUP_PEOPLE_GRAPH` beside the
  existing `REGROUP_PEOPLE`.
- The pass reads stored catalog vectors and constraints only. It makes no ML/binder call, decodes no
  image, and writes no embedding. It runs against the **current live catalog**, not the frozen
  snapshot; the snapshot is for replay only.
- Proposed budget [P]: sub-second to a few seconds for 1.8k faces on a Tensor G4, with cooperative
  cancellation and phase logging. This is an estimate, not a device measurement; no device was used.
- Above ~5k compatible faces, keep the blocked top-k path and never fall back to a dense matrix.

## 5. Test plan

### 5.1 Pure-JVM fixtures (`BatchFaceReclustererTest`, `PeopleRegrouperTest`)

| Fixture | Assertion |
|---|---|
| Collage-shaped: 4 faces, one photo, one low pair, each with 2–3 cross-photo copies | One component/person; no split |
| Collage with no other photos | Not auto-merged; review suggestions; owner must-link closes it |
| Ordinary group photo: 3 distinct people, each with own 3-photo group | 3 components; no same-photo union |
| A-B-C bridge: A-B .72, B-C .72, A-C .20, B one face | A and C stay separate |
| Relatives/lookalikes: cross-photo max .58–.62 | Separate; no automatic merge; review |
| Low-quality bridge: 30 px face at .70 between groups | Excluded from core/witness; groups do not merge |
| Arrival permutations: 10 shuffles | Identical partition and person ids |
| Must-link inside a collage; cannot-link/contradiction | Must-link closes it; cannot-link/contradiction produces no assignment and a conflict item |
| Named person: name, cover, confirmed face; named split; two named people | Same id/name/cover; split keeps name on anchor majority; two names never auto-merge |
| Manual tag with no vector | Row unchanged |
| Rerun same snapshot; cancellation before publish | `changed = false`; catalog byte-identical |
| Publish then Undo; stale Undo after a newer run | Exact before-image restored; stale token rejected |
| Purge | v4 marker cleared with v1/v2/v3 |

### 5.2 Room/publication tests

Extend `PeopleClusterIngestionTest` with a real Room catalog: atomic publish, snapshot-conflict
retry, invisible/hidden detachment, constraint preservation, person-id continuity, cover preservation,
named zero-photo person retention, and undo. Use the existing `TestFs`/temporary database conventions;
do not write fixtures to the machine temp root.

### 5.3 Private replay

- `PeopleReclusterReplayTest` (JVM, `core:data` test) reads
  `-Dluma.people.snapshot=<path>` and `-Dluma.people.labels=<path>`; skips when absent. It runs the
  production solver and prints only aggregates: components, persons, changed faces, collage closure,
  named preservation, constraint violations, cross-group joins, runtime and peak allocation. It never
  copies the snapshot or labels into `build/`.
- Replay once against the 21 Nov `after-soak` snapshot with `owner-labels.json` as a positive
  must-merge expectation. Also replay the frozen v3 result as the baseline. Report collage closure,
  fragments for the labelled identity, and the number of automatic faces changed. Four labels cannot
  support an accuracy estimate.
- Device-side shadow: `REGROUP_PEOPLE_GRAPH` with `dryRun=true` runs the same solver against the live
  catalog, writes aggregate counts and witness face ids to a private `files/people/regroup-report.json`,
  and does not publish. `dryRun=false` uses the same publication path. For a literal frozen replay on
  a device, a debug-only scratch Room import under `files/people/replay/` can run the same solver; it
  must never touch the live catalog and is deleted afterwards. The host JVM replay is the primary
  frozen check because it avoids copying biometric evidence into a second database.
- Threshold grid: run the declared 20 candidates on the development event split, then lock and run
  the held-out split once. Any tuning after seeing held-out results requires new untouched events.

## 6. Risk register

| Risk | How it becomes a false merge | Detection | Mitigation / UX |
|---|---|---|---|
| Relatives or lookalikes | Three cross-photo witnesses at .66 | Different names; review sample; mixed-label groups | Name guard, centroid gate, cannot-links, review; do not lower .66 |
| Ordinary group photo | Two same-photo faces attach to one component | Count components with >1 face from one photo and no override | Same-photo edges excluded from cores; attachment needs 2 cross-photo strong neighbours |
| Collage still split | No other photos of that identity | Owner label; same-photo suggestions | Owner must-link; "Same person?" review; no blanket veto removal |
| Named identity split / two named people merge | Name lands on a small fragment, or strong evidence crosses names | Named photo count drops; anchors spread; name conflict | Majority-anchor rule; confirmed faces never move; hard block and review for two names |
| Low-quality bridge | A blurry 30 px face joins two groups | Seed eligibility and witness participation logs | Non-seed, quality weight, 2 faces/side, 3 photos |
| Statues / printed faces | Detector false positives form groups | No `NotAFace` label; review | Never auto-name; owner "Not a face"; exclude from calibration |
| Person-id churn | New components get new ids | Continuity report; unmatched components | Overlap reuse, deterministic ties, no renumbering |
| Stale Undo / constraint contradiction | Old token applied later; must and cannot for one pair | Generation hash; conflict count | Reject stale token; no assignment; review |
| Coverage regression | Labelled faces become unassigned | Replay coverage denominator | Gate: labelled coverage not lower than baseline |

Review UX: after a changed run, one skimmable line ("People groups updated · Undo"), not per-face
noise. Ambiguous automatic faces stay in the existing one-at-a-time queue. A same-photo pair at
≥.66 that was not unioned is a stacked card with both crops and **Same person** / **Not this
person**; this is how unlabelled collages and reflections are resolved without weakening the default
group-photo protection. Named people never receive an automatic merge prompt against another name.

## 7. Implementation order and effort

| Order | File / function | Work |
|---:|---|---|
| 1 | `core/data/people/FaceGraph.kt`: `build`, `topK`, `cosineInt8` | Exact blocked graph, int8 scoring, deterministic ties |
| 2 | `BatchFaceReclusterer.kt`: `recluster`, `Config` | Cores, component merge, attachment, result model |
| 3 | `PeopleRegrouper.kt`: `planGraph`, `PersonContinuity.resolve` | Anchors, names, ids, promotion, before-image |
| 4 | `CatalogPeopleRepository.kt`: `rebuildAutomaticGroups`, `publishRegroup` | v4 marker, snapshot recheck, transaction |
| 5 | `PeopleDao.kt`: `regroupClusters`, `resetRegroupGeneration` | Read-only query plus v4 purge |
| 6 | `RegroupUndoStore.kt`: `write`, `read`, `restore`, `clear` | Private file, generation hash, 24 h restore |
| 7 | People UI: rebuild summary, Undo, Restore previous grouping, same-photo review card | One event/flow, no main-thread work |
| 8 | Tests: `BatchFaceReclustererTest`, `PeopleRegrouperTest`, `PeopleClusterIngestionTest`, `PeopleReclusterReplayTest` | Fixtures, Room publication, replay |
| 9 | Docs: `features/people.md`, `architecture/people-convergence.md`, this plan's outcome | Only after implementation and replay |

Proposed effort [P]: **7–9 engineer-days**. Critical path is steps 1–4 (about 4–5 days); UI and replay
can overlap once the result model is frozen. No device time is included; device validation and the
owner's labelling sitting remain separate.

Acceptance for the one-shot: zero explicit constraint violations; the four-face collage is one
component/person in replay; the ordinary group-photo and A-B-C fixtures do not merge; names, covers,
confirmed faces, manual tags and constraints are unchanged; a rerun is a no-op; Undo restores the
exact before-image; labelled coverage is not lower than the frozen v3 baseline.

## 8. Non-goals and non-claims

- No new recognizer, re-embedding, model swap, detector change or ML-runtime work; no schema bump or
  migration. No claim of Google-quality clustering, measured accuracy, or that a lower group count
  means better identity grouping.
- No live-catalog change from this document. The private owner label remains a fixture until the
  owner applies a normal People correction or the published pass is validated.

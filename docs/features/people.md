# People (`:feature:people`, `core:data/people`)

## Reading progress (13 December 2026)

Scanning counts photos checked by the face detector, including photos with no faces.
Learning counts individual faces with identity vectors or settled assignments. One group
can contain many faces and one photo can contribute several. The bar changes units with
the stage. When the detector reports zero pending work and learning has a backlog, show
learned faces over detected faces even if some photos lack a successful detector result.
An unknown pending count cannot trigger that switch. Regrouping still takes precedence.
Search separately shows the number of distinct photos that currently contain face records.

Recovery can propose a new person from similar unassigned faces across several photos.
It follows the same detector confidence rules as initial grouping. A weak YuNet detection
may remain available for review, but a set of weak detections alone cannot create a person.
This rule applies on the next regroup and leaves manual assignments intact.

## What it does

Explore hosts named/unnamed face groups, source photos, Review and reversible corrections.
The repository owns assignments; the shared runtime supplies detected faces and vectors.
Product/design contracts: [spec](../spec.md), [empty states](../design/empty-edge-states.md),
[adaptive layouts](../design/adaptive-layouts.md), [convergence design](../architecture/people-convergence.md).
Current measured scope: [22 November investigation](../development/people-vector-refinement-2026-11-22.md).
Coverage diagnosis and the path past 69 %: [coverage](people-coverage.md).

## Membership and delivery — updated 4 December 2026

Catalog triggers maintain counts/covers when media is deleted, source access changes, or a
same-count visibility swap occurs. They retain named people and manual decisions and avoid
rewriting unrelated summaries. `PeopleMediaLifecycleTest` verifies these paths against a real
database. No grouping thresholds or model weights changed in this reliability pass.

The runtime retires fingerprint work when its last owner leaves and refuses late ownerless
callbacks. A newly discovered duplicate receives completed face/object evidence through a fresh
publication cursor. Face result commits and automatic maintenance retry transient failures;
transport disconnections reconnect instead of silently stopping the subscription. See
[queue recovery](../development/queue-recovery-2026-12-04.md) for exact scope and remaining quality gates.

## Entry points

- PeopleRoute/PersonRoute/PeopleReviewRoute/PeopleChooseMeRoute/PeopleTagRoute in PeopleNavigation.
- PeopleViewModel and its root/detail/review models expose immutable leaf state and corrections.
- CatalogPeopleRepository implements consent, ingestion, snapshots, publication and Undo.
- MlResultsBridge starts result delivery and automatic maintenance independently of visiting People.
- PeopleRegrouper → PeopleBatch → PeopleEvidenceRefiner produce a pure stored-vector proposal.

## Feedback and keyboard

Corrections and indexing outcomes use the design system's feedback deck. The newest message is one
readable card; up to two older messages recede behind it as small scaled slivers, so the whole deck
keeps roughly one card's footprint instead of growing a column. A small "N more" handle fans the
deck only when asked and folds it back after six seconds. Only the front card runs its window;
hidden and fanned cards pause, so nothing expires unseen or mid-read. Every card keeps its own Undo,
visible Dismiss and horizontal swipe, and a fourth message retires the oldest. Control outcomes are
in-app cards, not system toasts, so they can be dismissed and read together.

Sheets own the IME inset as well as the navigation inset: a name field rides above the keyboard
instead of behind it, and opening a sheet clears focus from the field behind it. Feedback hosts use
the union of the IME and navigation insets, so a toast never hides behind a keyboard either.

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

### v15 strong leftovers

The 8M main-plan cap can leave observations with overwhelming evidence unassigned. A bounded
`PeopleStrongAttachments` pass runs after refinement, only on ambiguous assignment-0 rows. Hosts are
automatic clusters with at least three distinct photos; eight representatives shortlist six clusters;
the exact rules are best >= .68, two supporting photos at .62, a .06 lead, no host face on the
photo, and the stronger same-photo corroboration. It has its own 4M budget, freezes the hosts,
respects must/cannot-link, and permits one face per (photo, host). On the live 11,290-face catalog
the main plan capped while this pass attached **99** faces with `strongCapped=false`.

The pass now belongs to the generation itself (v17+), gained an opt-in `.85` anchor band for
whole-identity evidence and three converging rounds, and v20 writes the generation marker only
after it finishes. The device run on 17,326 faces attached **368** in the pass.

### Outlier series in a large identity

The centroid ladder keeps a real identity's long tail together, but it can also absorb a foreign
series: a second man photographed at the same wedding can end up inside a 2,000-face person even
though his mean cosine to that person's centroid is .06-.37. The prior-person guard cannot see it
because the absorption is stable from generation to generation.

A final pass (`separateOutlierSeries`) looks inside every cluster of 50+ faces with no confirmed
anchor. It builds connected components over cross-photo edges >= .62 and extracts a component when
all of the following hold:

- 4-100 faces over at least 3 photos;
- internal mean >= .64 (it is one coherent identity);
- mean cosine to the host centroid <= .42 and mean cross cosine to the rest <= .40 (it is not an
  appearance mode of the host);
- best cross edge < .66 (it barely touches the host);
- at least 20 faces remain in the host.

Measured on 599's 2,886-face cluster, the rule extracts the cap series at .249 and the suit series
at .372 while keeping Mandeep's red-beanie trip at .468 and his other modes. It runs after every
merge pass so the extracted series cannot be folded straight back in.

The post-publication duplicate pass must not undo the split either. Its asymmetric fragment rule
(small <=15 photos into a host >=30) is photo-evidence based and would otherwise adopt the freshly
extracted cap/suit groups. Fragment adoption now also requires the small fragment's **centroid**
cosine to the large host to be at least `.38`: the true red-beanie mode (.468) still adopts, the
foreign .249/.372 series stay out. Generation `people.regroup.batch.v22`.

### Printed matter and artworkThe detector finds faces on drawings and printed material: cartoons, ad banners, posters, ID cards,
invitation cards and memorial portraits. Two such faces can form a two-photo Review cluster with no
person behind it. The visual pass clears a printed face with Not-a-face when it has no identity link
to the catalog — 35 faces on 13 media in the 26 November audit. A printed face that is the same
identity as a real attendee already in the catalog (the political banner carrying `p1872`, `p1869`,
`p1814`, …) is **kept**: the face and the person are the same, and clearing it would delete genuine
evidence. When a mixed cluster loses its printed half, the real face stays and the pair falls back
to a singleton. The 175-pair audit at 17,326 faces removed 9 printed clusters, dropped the pair
count to 166, and left no unexplained pair.

A blanket exclusion of faces on `media_documents` was evaluated and **rejected**: only 17 faces sit
on document media, and six of them belong to real people already in the catalog (599, 1709, 1743,
1826, 1864, 2008), so the document classifier is not a reliable printed-matter detector. The
printed/drawn cleanup therefore stays a reviewed data decision (Not-a-face), with the policy above
for which printed faces to keep.

### Isolated face inside a large identity

A single foreign face with no second photo cannot form a series for `separateOutlierSeries`. The
`detachIsolatedReviewLocked` pass (after the person-level attach) returns such a face to Review and
writes a CANNOT_LINK to the host. A face qualifies only when the host has **200+ faces**, the face's
cosine to the host centroid is **<= .30**, and its best cross-photo link to any host face is
**< .45**. Calibrated on 599: the checkered-turban stranger measured `.279 / .43`, while every
legitimate low-cosine profile (blur, profiles, Holi and white-turban modes) measured `.456` or
higher; three other big persons were screened and only one face each qualified, with no better home
anywhere in the catalog (best outside .247 / .215 / .441, zero supporting photos).

The rule is bounded: at most **2 faces per person** are ever detached, and a face with a confirmed
assignment or MUST_LINK is never touched. A genuinely mixed person is the outlier-series pass's job,
so this rule cannot mass-shed an identity if its thresholds meet an unfamiliar catalog.

### Photo exclusivity: one person cannot be two faces in one frame

A real group photo puts different identities in one frame at a cosine far below one person's own
modes. On 27 November, 602 owned **three different women in the same wedding photo** (cosines .174
and .293 between them), and p1709/1783/1825/599 held one or two stragglers each. The
`detachPhotoExclusiveLocked` pass (after the isolated-face pass) groups each person's faces by photo
and, for any pair below **.30**, returns the weaker face (lower cosine to the person centroid) to
Review with a CANNOT_LINK. The host-on-the-same-photo rule then prevents a later plan from putting
it back, so the decision is stable.

Calibration:
- real group photos: different identities at `.146-.30` in one frame;
- a generated multi-panel grid repeats one character at **`.31` or more** (a 16-panel image is ten
  detections of the same generated woman, owned by 620), so `.30` protects grids;
- a reflection or printed portrait of the same person stays above `.5`.

Two guards keep the blast radius small: an anchored or must-linked face is never shed, and the
victim must be a clear straggler (`centroid <= .55`). The second guard matters - a 50/50 mix can put
the weaker face at `.674`, where picking one would be a coin flip and the CANNOT_LINK would exile a
legitimate face; that case needs a split, not this rule.

**Measured on the phone, 3 December 2026.** A full foreground generation ran in **138 s** (plan
87.5 s, `changed=true`) and reported `person-level strong attached=345`, `isolated review detached=1`,
`photo-exclusive detached=8`, and a late duplicate merge of 1. The state then reports **0** remaining
photo-exclusive candidates and **no real same-photo pair below .30** (171 pairs, lowest `.313`), so
the rule converged. The same run separated a named person's confirmed anchor from an album that
measured only `.418` to it: the album was re-created as unnamed person 2529 (991 faces, 4 below .35),
and the name stayed on its own one-face person - the honest state, where before the name sat on a
mismatched cluster. 599 is 2,833 faces with **29** below .35, 620 558 with 13, 600 1,568 with 6 and
1709 943 with 2.

### Empty shell pruning

`pruneEmptyUnnamedPersons` is now a transaction that first deletes the stale constraints pointing
at an empty unnamed shell and then the shell itself. A CANNOT_LINK to a person with no faces has no
effect, and keeping it alive was the only reason an invisible shell (2450) survived; named people,
`is_me`, hidden people and anyone with a face or cluster are never touched.

### Duplicate reconciliation after the person pass

The post-publication duplicate pass ran before the person-level attach, which is the last writer of
a generation. A pair that was invisible to that comparison (counts not yet refreshed, or grown by
the attach) survived until the next generation: on 27 November, 2384 (18 photos) and 2507 (12) were
the same bearded man - centroid `.775`, best cross-photo link `.735`, disjoint photos, one producer,
no constraints - yet both survived a full run. The generation now runs the duplicate reconciliation
again after the person pass (force, ~10 s), and a regression test pins that exact pair shape. Pairs
the owner separated are protected by their two-way CANNOT_LINK rows and never merge.

The cross-person overlap audit on the 27 November snapshot (404 people, pairs with centroid >= .40
and a cross-photo link >= .52) found **16 candidate pairs**, all small/medium, none large-large.
Only 2384/2507 cleared the `.66` nearest gate; 1852/2022 (`.683`) are the owner's reviewed split and
carry two-way CANNOT_LINKs; the next candidates were `.675`, `.653`, `.634` and `.627` and stay
separate. The audit is a probe: the merge gate, not the audit, decides.

All remaining pairs were then inspected visually. None is mergeable: the children pairs (1771/1924,
1921/1771, 1921/1924) are different children or ages; 1785/2340 and 1930/1785 are different women;
1926 is eight shots of one printed Aadhaar card (cohesion .987), not a second person; and
1819/2333 - the closest visual lookalike - is only `.588` with **one** supporting photo, and neither
half has a better home anywhere (best outside .418/.462 with zero support). Lowering the merge gate
to reach them would also merge the children and the Holi lookalikes.

### Rejected: automatic split of a small two-block person

Five small persons really do contain two people (1748 red-shirt vs blue-shirt men, 2119 young woman
+ older woman, 2333 orange-polo vs light-blue men, 1877 jacket vs blue-shirt men, 2343 probably).
Three others with the same geometry are legitimate: 1718 is one child photographed from baby to
toddler, 2292 is one woman under face paint, 2345 is one woman in two outfits. The statistics do not
separate them:

```text
true mixes   cross-mean .264 (2119), .305 (1748), .355 (2333) [1877 .421, 2343 .312]
legitimate   cross-mean .286 (1718), .321 (2345), .346 (2292)
```

The true 2333 sits *above* the false 2292, so no threshold works; block cohesion and photo counts
overlap as well. A split rule with `cross <= .33` would have split 2345, 1718 and 2343 while missing
2333 - three wrong groups to fix one. **The rule is rejected.** These five stay as they are and are
candidates for the reviewed Split; the data here does not contain the signal that would make the
choice automatic.

Re-checked on the 3 December state (after the full generation): 1748 5 faces as 3+2, cross `.305`;
2119 11 as 2+9, `.264`; 2333 6 as 4+2, `.355`; 1877 6 as 2+4, `.421`; 2343 4 as 2+2, `.312`. **None
has a same-photo pair below `.45`** - every face sits on its own photo - so the photo-exclusive rule
cannot act on them, and none has a minority block with an external home (best below `.68` with
two-photo support, or `.75`), so a transfer would be a guess. Unchanged and still unsplittable on
this evidence.

Four further discriminators were then measured on the five true mixes and the three legitimate
controls (1718 child age progression, 2292 face paint, 2345 outfits):

```text
person      day-overlap   third-person Jaccard   clusters   size/quality
1748 TRUE   0.00          0.00                   1/1        122/78  .89/.90
2119 TRUE   1.00          0.00                   1/1        116/97  .90/.91
2333 TRUE   0.00          0.20                   1/1        115/68  .90/.88
1877 TRUE   1.00          0.92                   1/1         52/51  .90/.90
2343 TRUE   1.00          0.07                   1/1         52/110 .89/.92
1718 legit  1.00          0.15                   1/1         91/54  .90/.90
2292 legit  1.00          0.22                   1/1         58/217 .90/.88
2345 legit  1.00          0.14                   1/1        134/73  .90/.92
```

None separates the groups: 1877 is a same-event true mix with Jaccard `.92`, while 1718's legitimate
age progression sits on disjoint days; clusters are one block everywhere and size/quality overlap.
The automatic split stays rejected - not for lack of trying, but because every candidate signal
classifies at least one legitimate mode as two people.

### The remaining sub-threshold overlap pairs, inspected

All 12 pairs on the 3 December state were rendered: 1852/2022 is the owner's protected split;
2369/2340, 1785/2369, 1930/2369 and 1930/2340 are Holi/fort lookalikes; 1819/2333 is the two similar
men at `.588` with one supporting photo; 1926/2340 and 1926/2369 are eight shots of a printed Aadhaar
card against real women; 600/2531 is a woman against a **child** (party hat, traditional dress); the
rest carry zero or one supporting photo. None reaches the `.66` nearest gate, so none is merged.

### Inspected: the sub-.35 tails are hard modes, not foreign faces

The remaining faces below `.35` to their person's centroid were rendered against their nearest album
neighbours: 620 (13), 600 (6), 2529 (4), 1709 (2). Every one is the right person in a hard mode -
mirror selfies and low light in 600, glasses and wedding-string lighting in 2529, stage lighting in
1709, beach profiles with hands over the face and kisses in 620. None is a different identity, so
the counts are the model's pose/lighting limit, not a grouping defect. 599's 29 were reviewed
earlier (two owner-confirmed children, Holi/white-turban modes and three accepted sub-floor faces).

### Allowed: a divergent split when the halves share a photo

The divergent splitter used to refuse any halves that share a photo, because that is what a collage
or a reflection looks like. But one person cannot be two faces in one frame: two faces in one photo
at a low cosine are different people. The splitter now allows the split when **every** cross-half
pair in a shared photo is below `.45` (`sharedPhotoBlocksSplit`). Reflections and duplicate
detections stay above `.5`. Generated grids repeat one character at `.31-.58`, but every grid person
in this catalog exceeds the splitter's 512-face cap, so the cap - not this threshold - keeps grids
whole.

This is what the small-person rejection above cannot do: 1817's 9+8 blocks measured cross `.315`
(inside the `.33` gate), and its five shared photos placed the two men at `.288-.408` - a genuine
two-man mix that the old guard blocked. 1965 (cross .362) and 1887 (.353) stay above the cross gate
and are untouched. The guard is unit-tested at `.17`/`.26`/`.41` (allow) and `.5`/`.94` (block).

By 3 December the owner's own curation had already separated 1817's two men (it is a single
10-face, 10-photo identity with no two-block structure), so the full generation reported
`separated=0`; the guard remains as the general rule for the next such pair rather than a device
fix to 1817.

### Same-photo low-similarity pairs are generated grids

Auditing every person for two low-cosine faces in one photo found 268 pairs across 16 people, but
the top of the list is explained: 67 media named `file_*.png` in `Pictures/` are AI-generated
multi-panel grids (one 16-panel image is ten detections of the same generated woman, owned by 620;
other generated images carry 600/602/1709 faces and were split correctly by person). A grid puts the
same person in many panels, so the pairs are expected and correct. No wrong group came from this
signal.

### Review faces that satisfied the attach rules: the centroid prefilter

An offline replay of the person pass on the 27 November snapshot (2,380 ambiguous faces) found
**129 faces whose best link to a person was up to .968** yet stayed in Review. Every obvious cause
was ruled out: constraints (none), host drops (599/620 have no missing embeddings or small faces),
media dedupe (6), same-photo conflict (5) and visibility. A faithful replay of the pass found the
real gate: the shortlist is built from **eight far-point representatives**, and those representatives
cover a large identity's rare modes while missing its dense centre. For the 129, the whole shortlist
was empty - the best representative score was .29-.44 while the exact best link was .67-.97.

Fix: a second, cheap prefilter keyed on the host **centroid** (`centerFloor = .45`, eight extra
slots, union with the representative shortlist; the exact `.68`/`.85` rules still decide). The
person pass enables it; the cluster pass leaves it off (`centerFloor = 1.1`). A 403-host scan plus
exact comparison costs one dot per host per face and at most eight extra exact hosts.

Measured on the device with `LIGHT_REFRESH_PEOPLE --ez scanAll true` (an attach-only pass that
ignores the max-face marker): **115 faces attached in 39.4 s**, ambiguous 3,623 -> **3,508**. Every
one of the 115 has a cross-photo link >= `.683` (median .834), centroid >= `.461`, and **none shares
a photo with another face of its new person**. Distribution: 599 +89, 1709 +14, 620 +4, 602 +3,
1783 +3. Person 599 grew to 2,834 faces and still has **29** below .35, so the new members are
legitimate modes, not a new tail. A second identical pass attached **0** (converged), and the
duplicate reconciliation after the attach merged **0**.

Visual check of the ten weakest attachments (lowest centroid, .461-.52): each is a side profile,
sunset, beanie or turban mode of its person - 599's bearded man or 1709's portrait series - not a
different identity. Timing note: those two verification runs were executed with the screen off and
took 47.7 s and 52.5 s; the foreground numbers (5.5 s reconciliation, 39.4 s attach) are the
comparable ones, since a screen-off app is CPU-limited.

A manual Split is symmetric: moved faces get CANNOT_LINK to the old person, and faces that stayed
get CANNOT_LINK to the new person. Without the second direction, v15 reabsorbed the older woman from
the 1852/2022 split into 2022. The fix is shipped; 1852 is 4/4 and 2022 is 3/3 on device.

## Nearby photos (off by default)

A person album can include photos where that person's face is turned away, covered or too small.
The preference is a display-only switch in the People overflow (and Settings > AI & search >
People & faces); it is **off by default** and writes no face, person or cluster rows. Turning it off
restores the exact face-only album.

The pass is conservative. It requires at least two strong anchors (visible still, assigned face,
not ambiguous, face >=64 px and detector quality >=.85; manual tags and confirmed
assignments bypass the detector gate), a candidate within 30 minutes of an anchor, and current
whole-image vector cosine >=.97 against one of the eight nearest anchors in time. Adjacent time
windows are merged; the person's own photos are excluded in SQL; classified documents are filtered
out. A photo with another person's face is not rejected automatically, because group photos are
legitimate; the visual evidence has to carry it.

The nearby list is computed once per person-page model from stored vectors, in 512-id pages through
the same identity fence as search. It is merged with the existing keyset face pages by
`(sortKey, mediaId)` using a two-stream cursor, so paging stays one face query per page and the grid
still keys by media id. Inferred cells carry a quiet clock badge and a TalkBack description; the
person header states how many nearby photos are included. Because a nearby photo is not in the
person's face-neighbour set, opening one uses a single-item viewer rather than a pager that cannot
page it; the face photos keep the person pager.

"Not {name}" on an inferred photo stores a durable per-person media dismissal, because there is no
face row to constrain. The dismissal is one reversible token; a consent purge clears the nearby
state with the face evidence. Calibration, holdout numbers and the visual audit are in
[the 25 November investigation](../research/people-nearby-2026-11-25.md). Coverage is limited to
photos with current image vectors, and no library-wide precision claim is made.

## Scheduling, publication and lifecycle

A unique WorkManager path in app/people owns durable catalog maintenance across Activity
backgrounding/process restart and long idle periods: one attempt per process start plus a six-hour
periodic revisit (battery not low). Both are long-running foreground workers, so the pass is not
cancelled at WorkManager's ten-minute limit and the cached-process freezer cannot stall it. A
low-importance, silent "Refreshing people" notification is posted only when the same policy gate
says real work is due, and removed on completion. It calls the same mutex-serialized repository,
checks loaded consent, and retries bounded failures without inference or native Pause changes.
An application-scoped conflated consumer in MlResultsBridge requests maintenance at startup,
consent/count changes and face deliveries. Fifty new observations coalesce growth work; decreases
are eligible for repair. The current exact proposal bound is 20k comparable vectors; refinement has
an 8M-comparison limit and O(3n) neighbour storage. The generation marker and face count are
written after the person-level pass, so an interrupted run is retried instead of being adopted as
complete. A capped/ambiguous result stays reviewable. No dense library matrix, original decode,
native model load or GPU/NPU lease is used.

Routine refresh is incremental. A completed generation with 50-399 new faces runs only the
person-level attach pass and advances the count marker (seconds); a full clean rebuild is reserved
for a generation change, a deletion, or a 400+ backlog. The full plan was also cut down:

- the ladder's signature gate is per level (`(1 - level) / 2 * 512 + 32` bits) and its passing
  pairs are generated in parallel before the sequential merge, preserving determinism;
- the divergent two-way split skips clusters above 512 faces (it builds an O(n^2) matrix);
- a purely additive new face no longer aborts a running plan (`sameSnapshot`);
- the person-level pass uses farthest-point representatives with a `.55` prefilter and an 8-host
  shortlist instead of comparing every face against every host, plus a centroid-keyed second
  prefilter for the dense centre those representatives miss (see the Review-pool section).

Measured after these changes on 17,326 faces: light refresh **17.6 s** on its first scan and
**1.66 s** with no new faces; duplicate reconciliation **9.9 s** (was 5m35s); full plan **117 s**
in one pass (was 145 s, or 241 s + 188 s when retried); a whole-Review attach pass
(`scanAll`) **39.4 s** for 115 attachments. The light path records the newest face id
and scans only ambiguous faces newer than it, so routine refreshes touch the new faces only; a full
plan re-examines everything.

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

**Page journey (4 December 2026).** The person page requests the next face page a full page before
the end, so the append lands while the last row is still on screen instead of at the edge. Its grid
feeds the shared `ViewportPrefetch` two rows ahead of travel. The scroll-indicator rework removed the
"page lands, thumb snaps up" hitch on paged surfaces. Details and the measured emulator evidence are
in [the scroll indicator note](../development/scroll-indicator-2026-11-22.md#position-and-motion-rework-4-december-2026);
physical-device smoothness is still unmeasured.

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

`PeopleBatchGeneralizationTest` is the not-this-catalog check: 12 identities x 20 faces, four foreign
series and two singletons at 256 dimensions with noise scaled by `1/sqrt(dimension)` (within-identity
cosines around .95). It asserts **precision 1.0, recall 1.0 and exactly 18 clusters**, so a change
that only fits the owner's catalog fails a synthetic geometry. Calibration probes stay debugging
tools, not product flows: `RESET_FACE_AUTOMATIC` returns one face to automatic grouping and removes
its manual constraints, `DETACH_FACE` is the reviewed detach, and `PRUNE_EMPTY_PERSON` is the guarded
shell cleanup. The 27 November loop reset the experimental anchors and let the rules reproduce the
split; per-face edits were probes, and every confirmed case ended up as a rule (outlier series,
isolated-face detach, constraint-aware shell prune, late duplicate reconciliation).

## You first (25 November 2026)

`persons.is_me` is the only source of "You". `PeopleDao.observePeople` orders `is_me DESC` before
names and counts, and `stablePeopleOrder` hoists the current "You" explicitly so a change of identity
takes effect immediately rather than waiting for a rename or count tick. A zero-photo "You" stays in
the list and says `0 photos`; the person page keeps existing with its honest empty state instead of
reporting a merged/deleted person. The cover cell keeps the quiet `You` badge; the scroll rail and
unnamed person title also say "You". Design and edge cases:
[AI folder scope and You first](../design/index-scope.md).

## AI folder scope

The People overflow now owns **Indexed folders**. The sheet lists available, non-excluded folders
with photos, their real trigger-maintained counts and one switch each. Default is on for every
folder, including new folders, so an upgrade never removes results. `FoldersRepository.setIndexed`
writes `folder_prefs.ai_indexed`, refreshes affected person counts/covers and prunes an unnamed shell
only when it has no evidence left. It deletes no face, name, correction, vector or OCR row; turning a
folder back on refreshes the counts and queues only media without vectors.

All People queries that produce user-visible evidence (list counts, person pages, review, cluster
seeds/representatives, regrouping input, search presence, face-learning counts) carry the scope
predicate. `CatalogTriggers.refreshPeople` and the new `media_people_folder` trigger keep counts and
covers correct for media deletions and folder moves in the same transaction. `IndexScopeTest` covers
default-on, off/on with evidence retained, the move and delete triggers, You ordering, and the
repository path; `IndexScopeSqlTest` pins the search fragment. Known limit: folder preferences are
keyed by folder row, so an on-disk rename that creates a new folder row starts that folder included.

## Selection parity (25 November 2026)

Person detail uses the shared `lumaGridGestures`: long-press and drag-to-select now behave exactly
as All and folder detail, including reversing a drag and pausing over the "Who is this?" / "Same
person?" header rows. The tile's own long-click is gone so only one recognizer owns the anchor.

Because TalkBack cannot use that gesture, the person overflow gained **Select photos**. It arms the
selection with no photo chosen (`selecting` is remembered alongside the id set), so Back, the
contextual bar and the first tap all work before anything is selected. The bar and the normal bar
are the same `LumaTopAppBar` with the photo-count subtitle, so opening selection does not move the
grid.

**Normal photo actions (26 November 2026).** A selection on a person page is not a reduced
vocabulary. `PhotoActionSession` (shared with All and Search) and the same
`photo_action_*` copy drive **Share** (with the location receipt), **Move to Locked** (through the
host's first-use explainer), **Trash** (confirm, then Undo) and **Select all** here. The
person-specific actions stay beside them: **Split off**, **Not {name}** and, one tap away in the
selection bar's More sheet, **Move to…**. A nearby-only selection truthfully shows only the normal
actions. A finished write reloads the visible person pages, so a trashed or Locked photo leaves the
grid instead of waiting for a reopen.

Every photo in the grid — selected or not — carries `LumaTileExpandButton` (48dp target, 36dp in
dense grids) while selection is active, which opens the viewer without leaving the selection. On an
unselected photo the disc is subdued so the ring and check still lead; the open path is available
everywhere without becoming a second row of chrome over the photos.

**Viewer hand-off (25 November 2026).** `PersonDetail`'s photo grid registers a
`LazyPhotoGridTarget` with the `LocalPhotoGridTarget` holder for its navigation entry (the People
root and a standalone `PersonRoute` each provide one). Opening a person's photo now flies from the
tile to fit and back; the target accounts for the non-photo header rows, so a settle follows the
same media id through suggestions and the `Who is this?` banner.

**The writer is a shared, short-lived resource (26 November 2026).** The catalog has exactly one
writer connection, and Room's own invalidation refresh needs it too. Two holds were removed from
`CatalogPeopleRepository`:

- A delivery's write transaction (`ingestLocked`) used to end with
  `reconcileDuplicatePeople(now)`, a catalog-wide scan of every person, constraint, face and
  visible face. On a 21,905-photo library that held the single writer past Room's 10 s acquire
  timeout; Room's invalidation-refresh coroutine then threw
  `SQLException: Timed out attempting to acquire a writer connection` and took the process down
  (three tombstones on 25 November: 21:52, 22:13, 23:51). The scan is throttled to 30 s and already
  runs after the rebuild transaction commits, so it now runs right after the delivery commits, still
  under the ingest mutex.
- The regroup snapshot (`regroupFaces` + `regroupConstraints` + `regroupPersons`) reads three
  tables in `withReadTransaction` rather than `withWriteTransaction`: the snapshot must agree, but
  nothing writes, and taking the writer stalled every concurrent delivery and the invalidation
  refresh behind the planner.

The rule: a write transaction contains only this delivery's rows; catalog-wide scans and snapshots
are separate, read-only or post-commit.

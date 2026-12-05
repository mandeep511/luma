# People: coverage, and what it would take to reach 96 %

Measured 3 December 2026 on the device catalog (410 persons, 17,324 faces), with
`tools/people/coverage_audit.py`. Read that script before changing any threshold: it prints
every number quoted here.

## The short version

Precision is already ~99.9 %. Coverage is 68.8 %, and the missing 31 % is **not** a threshold
that is set too tight. With the current embedding model, the hard ceiling on coverage is
**89.7 %** - 1,527 parked faces have no cross-photo partner at cosine `.45` to *any* face in the
library, so no clustering policy can group them. Reaching 96 % therefore needs a better
representation (or a decision to materialise one-photo identities), not another tuning pass.

## Where the faces actually are

| Bucket | Faces | Share | What it means |
|---|---:|---:|---|
| Assigned to a person | 11,924 | 68.8 % | audited at ~99.9 % precision |
| Review (ambiguous) | 3,457 | 20.0 % | parked on purpose |
| Single-photo group | 1,507 | 8.7 % | no cluster at all |
| Unowned two-photo cluster | 337 | 1.9 % | linked but < 3 faces |
| Stranger / Not-a-face | 33 / 66 | 0.6 % | rejected |

Two structural facts explain most of the gap:

- **`MIN_CLUSTER_FACES = 3`.** An identity seen once or twice can never become a person. That is
  a deliberate product rule ("one-off strangers never fill the People grid"), and it is why the
  1,507 singletons and the 337 two-photo faces exist.
- **Parked faces are far from the people we have.** Of 3,548 parked faces (>= 40 px, with a
  vector), only **377** reach `.40` to any person centroid and only **285** reach `.45`. Attaching
  cannot rescue the pool; the pool is mostly *different people we have never grouped*.

## The ceiling, measured

For every parked face, the best cosine to any face on a **different photo**:

| Floor | Parked faces with a partner | Best-case coverage of all faces |
|---|---:|---:|
| `.35` | 2,520 (71.0 %) | 93.0 % |
| `.40` | 2,219 (62.5 %) | 91.0 % |
| `.45` | 2,021 (57.0 %) | **89.7 %** |
| `.50` | 1,823 (51.4 %) | 88.5 % |

1,527 parked faces have no partner at `.45`; 1,028 have none at `.35`. Those are one-off
appearances, artwork, or unusable crops - not a linking failure.

Linkability is **flat across face size** (53-62 % at every bucket from 40-48 px to 112 px+), so
for this parked set the loss is not resolution. The parked faces at 64-80 px are the *worst*
(53 %), because they are full-body and group shots.

## The parked pool is four different populations

Plain single-linkage at `.50` produces one 676-face component: hub faces chain unrelated people.
Reciprocal kNN (k=5) is the standard fix and raises the share of parked faces in plausible
(<= 60-face) groups from **27.0 % to 41.4 %**. Contact sheets of the largest reciprocal groups
show what is inside:

- **One real person across events** - 116 faces of a turbaned man, cohesion `.27`. Cohesion is
  *low* because he varies; the group is correct.
- **A chained wrong group** - 97 faces, cohesion `.53` (higher!), mixing a Ganesha poster, a
  banana bunch and a man. Cohesion cannot separate these two cases.
- **A hair hub** - 47 faces joining women seen from behind with a bearded man.
- **Artwork** - 36 faces of cartoons, Ganesha and Buddha, which should be Not-a-face.

Consequences: hub suppression is necessary but not sufficient (it must be paired with an
artwork filter), and **cohesion is not a correctness signal**.

## The gate must not be lowered

Rendered every parked face in `.40-.50` with margin >= `.06` (37 faces). The list is a mix of
genuine near-misses and a **Ganesha idol at cosine `.49`** to a real person. Opening `.45-.50`
imports printed matter, so the gate stays. That is also why the earlier calibration kept
assignment thresholds where they are.

## What the model market offers now

Current stack: YuNet detector + **ArcFace R50 @ WebFace600K**, 512-D, 112x112, stored int8.
That is a 2021-era recognizer. Relevant alternatives, from HuggingFace:

| Model | Size | IJB-B @1e-4 | IJB-C @1e-4 | TinyFace R1 / R5 | Notes |
|---|---:|---:|---:|---:|---|
| ArcFace R50 w600k (ours) | ~166 MB | ~94.5 | ~96.0 | ~55-60 (lit.) | 2021 |
| CVLFace IR101 AdaFace WebFace12M | 261 MB | 96.46 | 97.72 | 72.42 / 74.81 | MIT code, easy swap |
| CVLFace ViT-KPRPE AdaFace WebFace12M | 261 MB | 96.55 | **97.82** | **76.10 / 78.92** | best small-face number |
| LVFace-T (ByteDance, ICCV'25) | **77 MB ONNX** | 95.41 | 96.67 | n/a | mobile-plausible ViT-T |
| LVFace-B | 304 MB | 96.51 | 97.70 | n/a | 1st, MFR challenge |

Two things matter here. First, **TinyFace is the right benchmark for us**: parked faces are
40-80 px, and the spread there (55-60 -> 76) is far larger than on IJB-C (96.0 -> 97.8). Second,
LVFace-T is 77 MB with an ONNX export, which keeps a device swap realistic; CVLFace is a
straightforward drop-in if we accept 261 MB.

Also worth adding regardless of model: horizontal-flip TTA (average of the two embeddings),
and set/medoid templates instead of a plain mean centroid, which dilutes under varied pose.

### Measured on our own faces: the model is not the bottleneck

`tools/people/bakeoff_fetch.py` + `bakeoff_eval.py` pull 352 labelled faces (88 people,
median 64 px), align them with YuNet and the ArcFace template, and score each model by
verification (AUC, TAR at fixed FAR) and leave-one-out rank-1. Preprocessing is selected by
data: the best variant is RGB with `(x-127.5)/127.5`, and the wrong ones lose 2-3 points.

| Model | TAR@1e-3 | TAR@1e-3 + flip TTA | 40-56 px | 56-80 px | rank-1 |
|---|---:|---:|---:|---:|---:|
| ArcFace R50 w600k (ours) | **0.979** | **0.983** | **0.976** | 0.987 | 1.000 |
| LVFace-T | 0.930 | 0.939 | 0.911 | 0.987 | 1.000 |

**LVFace-T is worse than what we ship, especially on the small faces that matter.** Rank-1 is
saturated for both (88 people is an easy gallery), so the FAR tail is the informative column. The
published TinyFace spread did not reproduce on our crops - a 77 MB ViT-T trained on Glint360K does
not beat an R50 trained on WebFace600K here. The model swap is **rejected on our own data**;
CVLFace ViT-KPRPE remains the only untested candidate and its 261 MB cost now needs a reason.

Caveat, stated plainly: this probe set is drawn from faces the system already grouped. It measures
"can the model tell these people apart", not "can it find a partner for a parked face". The parked
tail needs labels, and the audit below is the substitute.

## Levers, ranked by measured or expected gain

| # | Lever | Where | Expected faces | Risk / cost |
|---|---|---|---:|---|
| 1 | Reciprocal-kNN recovery (`PeopleParkedRecovery`, implemented, flag off) | `core/data/people` | +621 faces if enabled | **blocked: top groups are artwork/statues** |
| 2 | Allow 2-photo persons (`MIN_CLUSTER_FACES` 3 -> 2) after a precision gate | `CatalogPeopleRepository` | +337 | low; person grid grows |
| ~~3~~ | ~~Embedding model swap (LVFace-T / CVLFace ViT)~~ | - | **rejected on our data** | see bake-off above |
| 4 | Flip TTA + medoid/set templates | embedder + `PeopleStrongAttachments` | +100-300 | low |
| 5 | Score normalisation (cohort z-norm) per person | attach/merge scoring | +100-200, fewer false merges | low |
| 6 | Artwork/printed-matter filter (CLIP/SigLIP zero-shot) | detector stage | removes ~200-500 from the pool | low, improves 1 |
| 7 | Materialise one-photo identities ("possible people") | product + schema | +1,500 (**the 96 % lever**) | product decision |
| 8 | Calibrated probability (cos, margin, quality, size) instead of hard gates | attach | better Review ordering | medium |

## The recovery pass: implemented, measured, not enabled

`PeopleParkedRecovery` (`core:data/people`) is now the concrete candidate. It clusters only parked
faces, uses **reciprocal** k-nearest neighbours (`k=5`, cosine `.45`) so a hub can reciprocate only
its own top-k instead of fusing everything it is near, requires `>= 3` faces on `>= 3` photos (the
promotion floor), refuses components over 60 faces, and has a `veto` seam for a semantic filter.
Nine mechanism tests cover the reciprocity guard, the same-photo rule, the cap, the veto, assigned
persons being untouched and key allocation; the People suite runs 139 tests, 0 failures.

Measured on the 3 December catalog with a mirror of the exact config:

```text
non-ambiguous faces only            1,302 candidates ->   0 groups
+ Review, no guard                  3,516 candidates -> 126 groups / 703 faces
+ Review, guard .55 (vs persons)    3,364 candidates -> 120 groups / 621 faces
```

The first line is the important one: **every recoverable identity sits in the Review pool**, so a
pass restricted to confident faces recovers nothing. Including Review, the largest groups are,
in order, a 47-face hair/pose hub (several different women plus a bearded man), 36 faces of
cartoons and Ganesha, 16 faces of a **statue of a goddess**, and a 14-face hub mixing food, a
lantern, game characters and a man in a pool. A guard on the weakest internal pair (`.20`) removes
the first two but leaves the statues and the random hub.

**Pure-embedding recovery alone is not safe to enable**: its biggest wins are the exact failure
modes the manual audit found. The per-member realness gate below is what makes it safe; the pass now
ships enabled with that gate.

### The semantic veto, evaluated

Three vetoes were built and measured on the same 120 groups.

| Veto | Statue group | Cartoons | Real face | Verdict |
|---|---:|---:|---:|---|
| CLIP ViT-B/32, face crop | `+.003` | `+.024` | `-.011` | too thin |
| CLIP ViT-B/32, whole frame | `+.033` | `+.031` | `-.011` | thin |
| SigLIP base, whole frame | `+.044` | `+.019` | `+.001` | not separable |

The scores are `max(similarity to an artwork prompt) - max(similarity to a photo prompt)`, so a
positive value means artwork. A real face at `+.001` next to a Buddha photograph at `+.016` is
noise, not a threshold. **Zero-shot image models are not a reliable veto at 112-190 px crops** in
this stack.

The supervised alternative does better because the owner already labelled 66 faces Not-a-face.
A logistic probe on the stored ArcFace vectors (66 negatives vs 1,200 assigned faces) scores
**5-fold AUC `.915`**, but 27 of 66 non-faces still score above `.5` - it separates the *easy*
non-faces, not object false positives. Its group medians are still useful: the statue group
`.105`, cartoons `.196`, mirror-selfie group `.966`.

Combining it with a structural guard (every member within cosine `.50` of the group centroid)
drops exactly the four audited-bad groups and keeps **111 groups / 492 faces**. But rendering the
survivors shows a 12-face group that still mixes real faces with food, a lantern, cartoon
characters and a pool photo: those false positives *were detected as faces* and their vectors look
like faces. Per-face pruning at `p < .2` removes only four faces in total and does not clean it.

So the veto removes artwork and statues but not **object false positives**, and the recovery pass
stays off. The missing piece is a face-verification/quality model over the crop (or owner junk
labels), not another embedding threshold. `keep00` - 28 mirror selfies of one woman - shows what the
pass recovers correctly when the group is clean.

### The conservative variant: every member must pass

Requiring **every** member of a group to pass the logistic probe, instead of the group median,
changes the picture. With the structural guard and `p >= .7` per member:

```text
every member >= .30: 102 groups / 439 faces
every member >= .50:  97 groups / 419 faces
every member >= .70:  86 groups / 366 faces   <- chosen
every member >= .80:  78 groups / 321 faces
every member >= .95:  62 groups / 252 faces
```

At `.7` the bad 14-face mixed group is **excluded**, and the largest survivors render clean:
28 mirror selfies of one woman, 10 photos of a turbaned man with his partner, 9 shots of one man in
a white cap, 8 shots of one man in a white shirt. The cost is a **false negative**: a legitimate
9-face group (an older man with glasses) also falls out.

The simpler two-centroid probe (`cos to people centroid - cos to not-a-face centroid`, AUC `.968`)
does **not** work for this: on the mixed group the weakest member scores `-.149`, while the
legitimate old-man group's weakest scores `-.121`. No threshold on that score separates them, so
the veto is only viable as the fitted 512-coefficient probe, not a two-vector rule.

That leaves one honest question: shipping those coefficients is a learned model fitted on 66 local
labels, so it needs the owner's explicit approval (and a generic face-verification model would
generalise better). The owner approved it, so `FaceLikenessProbe` now carries the folded weights
(one 512-float vector plus bias, verified against sklearn to `8e-8`), and the pass is enabled with
`minRealness = MIN_PROBABILITY` and `minCentroid = .50`.

One behavioural detail is worth recording: the gate runs **before** grouping, so a low-realness
face cannot bridge two subgroups. Re-running the exact shipped config on the 3 December state
therefore yields **102 groups / 442 faces** - more than the 366 measured when the gate was applied
after grouping, because removing a bridging false positive splits a dirty component into clean
subsets.

Device validation is pending: on 4 December the phone (`51031VDAQ0008S`) dropped off `adb`, so the
regroup, the post-run coverage audit and the contact sheets could not run. Reconnect it and run
`app.luma.debug.REBUILD_PEOPLE_NOW -ez force true`, then re-run `tools/people/coverage_audit.py` on
the fresh snapshot and sheet the new persons before trusting the 442.

## Device diagnostics: two bugs only the device could show

The first full device rebuild after enabling the pass reported `parkedCands=11167 parkedReal=10571`
and then **zero groups**. The plan's rows are pre-persistence, so almost every face still has
`personId == null`; filtering on that alone swept the whole library into one reciprocal component,
which exceeded `maxFaces` and was discarded. Restricting candidates to faces whose ladder cluster
has fewer than `minPhotos` photos - the clusters that cannot become a person - brought that to
`parkedCands=4314 parkedReal=3854` and produced `parked=157/771`.

But the persisted catalog did not move: `assigned` was identical before and after. The reason is in
the promotion rule, `automaticPhotos` counts only **non-ambiguous** faces, and recovered rows kept
the ladder's `ambiguous = true`. A recovered cluster therefore had too few promotable photos and
stayed an unowned cluster. Recovered rows now clear that flag; the probe and centroid gates are the
evidence that the grouping is confident.

Both are covered by tests (cluster scope, ambiguity clearing, plus a probe-parity test against a
real stored vector where Kotlin matches the fitted model to `.02`). The confirming device run is
pending: the phone disconnected three times during this sequence, and the last attempt never reached
`direct rebuild`.

## 4 December live state

The catalog grew again (`439` persons / `436` visible, `19,436` faces, `13,406` assigned, `3,965`
Review, `66` Not-a-face, `33` Stranger; `17,474` faces carry a vector at 40 px or more). Re-running
the audits on that snapshot:

```text
parked faces                      4,007
could attach to a person          .40 -> 579   .45 -> 457   .50 -> 358
ceiling with current embeddings   .45 -> 90.3% of vector faces (was 89.7%)
no partner at .45                 1,636 faces
reciprocal kNN k=5              45.2% in multi-photo groups, 37.2% in groups <= 60
overlap audit                    12 pairs, unchanged; no new duplicate above .66
```

The grouping structure is stable: the same 12 sub-threshold pairs, the five two-person persons
unchanged (1748 5, 2119 11, 2333 6, 1877 6, 2343 4 faces), the owner's 1852/2022 split intact, and
2529 now at 1,098 photos and still unnamed. The only growth in the overlap table is 600
(1,568 -> 1,816) from newly indexed photos.

Re-running the shipped recovery config on this snapshot predicts **113 groups / 465 faces**
(largest 14, 13, 10, 9), up from 102 / 442 on 3 December. That is the number the device run must
reproduce.

One device finding worth keeping: the first full rebuild on 19,436 faces logged
`comparisons=7,999,634 capped=true` - the main plan hit its 8M comparison budget, as it did on the
smaller catalog. The recovery pass is not the cause; the ladder is at its cap on this library.

## Coverage depends on the denominator

The 69 % is measured over all 17,324 detected faces, and **1,786 of those are below 40 px** — a
floor below which the system never assigns a face (`MIN_AUTOMATIC_FACE_PX`). Over the 15,538 faces
at 40 px or more, assignment is 76.7 %.

| Scope | Faces assigned | Share |
|---|---:|---:|
| All detected faces | 11,924 | 68.8 % |
| Faces >= 40 px (assignable) | 11,924 | 76.7 % |
| All faces, one-photo identities materialised | 15,440 | 89.1 % of all |
| Faces >= 40 px, same | 15,440 | **99.4 %** |

So "96 %" has two honest answers:

- **96 % of assignable faces is within reach.** Grouping the 2,021 linkable parked faces gives
  89.7 %; materialising the remaining 1,527 as one-photo identities gives 99.4 %. The blocker is the
  product rule `MIN_CLUSTER_FACES = 3`, not the algorithm.
- **96 % of every detected face is unreachable** while the 40 px floor exists. The ceiling is
  `(17,324 - 1,786 - 66 Not-a-face - 33 Stranger) / 17,324 = 89.1 %`.

The no-partner tail was inspected rather than assumed: 48 faces sampled across its size range show
mostly **real people who appear exactly once** (wedding guests in group shots), about a tenth
screenshots, illustrations and a chandelier, and the rest blurred or occluded. That is why no
clustering policy can place them — and why a face/not-a-face filter is worth more here than a
better embedder.

## Plan

1. ~~Model bake-off on our own faces~~ **done**: LVFace-T loses to the shipped model (see above).
2. **Reciprocal-kNN grouping** behind a flag, with the artwork filter, validated on the 337
   two-photo clusters and the 116-face turban group. Gate: no group with printed matter, no
   component over ~60 faces in the parked pool.
3. **Two-photo persons** only after (2), because they are the same linkage decision.
4. **One-photo identities** as a product decision with the owner: they change the meaning of the
   People grid.
5. Re-run `coverage_audit.py` after each step; the ceiling line is the progress bar.

## Rejected on evidence

- **Enabling the reciprocal-kNN recovery without a semantic veto**: its largest groups are a
  hair hub, cartoons and a statue; a `.20` internal-pair guard does not fix them.
- **Swapping the embedding model**: LVFace-T measured worse on our own aligned faces
  (TAR@1e-3 `.939` vs `.983` with flip TTA, and `.911` vs `.976` at 40-56 px).
- **Lowering the attach gate to `.40-.45`**: imports a Ganesha idol at `.49`.
- **Cohesion as a correctness signal**: the correct 116-face group has cohesion `.27`; the wrong
  chained group has `.53`.
- **Splitting the five two-person small clusters by similarity/session/co-occurrence**: four
  discriminators were measured and all misclassify a legitimate mode (see `people.md`).

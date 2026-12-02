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

## Levers, ranked by measured or expected gain

| # | Lever | Where | Expected faces | Risk / cost |
|---|---|---|---:|---|
| 1 | Reciprocal-kNN + hub suppression for grouping | `PeopleBatch`, `OnlineFaceClusterer` | +1,300-1,800 | medium: needs artwork filter |
| 2 | Allow 2-photo persons (`MIN_CLUSTER_FACES` 3 -> 2) after a precision gate | `CatalogPeopleRepository` | +337 | low; person grid grows |
| 3 | Embedding model swap (LVFace-T or CVLFace ViT) | `ModelPacks`, `ArcFaceEmbedder` | +500-1,000 | medium: new model pack, re-embed |
| 4 | Flip TTA + medoid/set templates | embedder + `PeopleStrongAttachments` | +100-300 | low |
| 5 | Score normalisation (cohort z-norm) per person | attach/merge scoring | +100-200, fewer false merges | low |
| 6 | Artwork/printed-matter filter (CLIP/SigLIP zero-shot) | detector stage | removes ~200-500 from the pool | low, improves 1 |
| 7 | Materialise one-photo identities ("possible people") | product + schema | +1,500 | product decision |
| 8 | Calibrated probability (cos, margin, quality, size) instead of hard gates | attach | better Review ordering | medium |

## The 96 % arithmetic, honestly

Non-Not-a-face, non-Stranger faces: 17,225. 96 % of that is 16,536, i.e. 4,612 more than today.

- Perfect grouping of everything linkable at `.45`: +2,021 -> **80.9 %**.
- Add the 1,527 no-partner faces as one-photo identities: -> **89.8 %**.
- The remaining ~1,000 faces need a model that gives them a partner at all.

So 96 % is reachable **only** with both a stronger model and one-photo identities counted. It is
not reachable by tuning thresholds on the current embeddings - the measurement above closes that
question. Precision at 99.9 % is already better than the 96 % target.

## Plan

1. **Model bake-off on our own faces** (next): pull ~400 aligned crops (assigned faces with known
   persons, plus the parked near-miss set), embed with ArcFace R50 and LVFace-T/CVLFace, and
   compare rank-1 against person centroids. This decides levers 3-5 with data instead of
   benchmarks. Gate: win on our data, not on IJB-C.
2. **Reciprocal-kNN grouping** behind a flag, with the artwork filter, validated on the 337
   two-photo clusters and the 116-face turban group. Gate: no group with printed matter, no
   component over ~60 faces in the parked pool.
3. **Two-photo persons** only after (2), because they are the same linkage decision.
4. **One-photo identities** as a product decision with the owner: they change the meaning of the
   People grid.
5. Re-run `coverage_audit.py` after each step; the ceiling line is the progress bar.

## Rejected on evidence

- **Lowering the attach gate to `.40-.45`**: imports a Ganesha idol at `.49`.
- **Cohesion as a correctness signal**: the correct 116-face group has cohesion `.27`; the wrong
  chained group has `.53`.
- **Splitting the five two-person small clusters by similarity/session/co-occurrence**: four
  discriminators were measured and all misclassify a legitimate mode (see `people.md`).

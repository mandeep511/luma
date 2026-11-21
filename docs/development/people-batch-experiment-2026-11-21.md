# People grouping experiment — 21 November 2026

Batch comparison on the clean v6 snapshot (4,162 face rows, 3,512 with a crop of at least 40 px).
Everything below is computed from the stored int8 vectors; no image was re-embedded and no result
is uploaded. Scripts and private snapshots live under the git-ignored `validation/`/local temp
areas; only aggregates and face/person ids appear here.

## What was compared

| Family | Configurations |
|---|---|
| connected components | threshold .62 / .66 / .70 / .74 / .78 |
| mutual-kNN components | k 3 / 5 / 8 at .60, k 5 at .65 / .70 / .74 |
| agglomerative | average / complete linkage, cuts .26–.55 |
| HDBSCAN | min_cluster_size 3/5/8, min_samples 1/3, cosine |
| label propagation | Chinese Whispers k 5 / 10 |
| batch refinement | mutual-kNN cores + evidence merge, Ladder + split + proportional-photo merge, Ladder + detach/rebuild, Ladder + seed separation + small-identity protection |

Metrics used, all from this snapshot:

- **groups**: clusters with at least two faces (the People grid requires three distinct photos, a
  stricter gate the repository applies after grouping);
- **frag**: share of the seven large prior persons' faces that are outside their largest cluster —
  the duplicate-group proxy;
- **dup**: pairs of clusters with best cross-cosine >= .72, at least eight strong edges and at least
  two distinct photos on each side;
- **POSrec**: share of cross-photo pairs at cosine >= .80 that remain in one cluster;
- **B3** against the transitive closure of those .80 pairs (an inferred reference, not truth).

The snapshot has no identity labels. `POSrec`/`B3` are inferred; the owner's crop-verified pairs
(media 2553/2559, 1940/1941, 1834/1836, 1519/3242 and the four-panel collage 1277) are the only
positive truth used.

## Results that decided the direction

| Grouping | groups | singles | largest | frag | dup | POSrec |
|---|---:|---:|---:|---:|---:|---:|
| live v6 | 97 | 507 | 818 | — | 3 | .997 |
| connected components @ .70 | 188 | 1,030 | 637 | — | 0 | 1.000 |
| connected components @ .78 | 250 | 1,540 | 425 | — | 0 | 1.000 |
| agglomerative average, cut .30 | 170 | 251 | 794 | — | 0 | 1.000 |
| HDBSCAN 8/3 | 41 | 1,188 | 545 | — | 13 | .970 |
| mutual-kNN 5 + cores | 495 | 1,034 | 124 | — | 334 | .319 |
| **Ladder .74 → .34** | **122** | **275** | **870** | **0.000** | **0** | **1.000** |
| Ladder + seed separation + protection (v7) | 130 | 274 | 866 | 0.002 | 0 | 1.000 |

Connected components has no duplicates by construction but splits every long tail (1,030–1,540
singles; 599 alone becomes dozens of groups). Mutual-kNN and complete linkage explode the same
tails into hundreds of duplicate pairs. HDBSCAN either collapses most of the library (mcs 5/1) or
fragments it. Average linkage at cut .30 keeps the large groups but still leaves 8 clusters for
599 and 5 for 620.

The **centroid ladder** (start every face as a cluster; lower a cosine level from .74 to .34 in .02
steps; merge clusters whose centroids are at or above the level, repeated until stable) produced the
cleanest large-group structure: 599 in one 870-face group, 600 548, 620 559 (including the 665
absorption), 602 311, 603 310, 601 151; the known duplicate fragments 600/678, 620/703, 603/739,
599/718 and 689/690 were all in one group; every owner sample closed.

## The two residual failures and the v7 passes

**665 absorbed by 620.** Person 665 (18 photos of a woman by the sea) had 9 faces inside 620's
492-face group. Evidence to 620: best .683, only 2 of 18 photos supported at .66, centroid .494.
The ladder merges at .34, so it cannot refuse this on geometry alone. A tight, coherent sub-series
inside a large group whose majority prior person differs from the host is now pulled out (connected
components at .70, 4–20 faces, at least 3 photos, internal mean >= .62, cross mean <= .52, best
< .78). The remaining half is collected by the small-identity protection pass (prior person 3–40
faces, split over at least two clusters, best to the host < .72, fewer than half the photos
supported). The result is one 18-face group.

**619's back-of-head series inside 601.** Same mechanism: 16 faces, 2 of 16 photos supported at
.66, best .661. The seed pass separates it; it is now its own 16-face group. The faces are a
detector false positive (back of a head), not a person; the separation prevents them from
contaminating 601.

The protection also separated three smaller prior identities: 606 (5 faces), 618 (5) and 671 (8).
`611/646/663` remains one 20-face group of **Ganesha idol faces** — a detector false positive class
that clustering cannot turn into people; it is visually coherent, so no geometric pass separates
it. 612 (a four-face idol series) is in the same class. `689/690` (the same girl as an infant and a
toddler) has best .411 and centroid .431; only centroid linkage joins it — no pairwise evidence
exists, so an evidence-only pass would split her. This is a model-capability limit, not a grouping
bug, and is left to the owner's merge action.

## Device result (Pixel 9, 22 November 2026)

The catalog kept indexing while this work ran, so the device snapshot grew from 4,162 to **5,206
faces** (4,452 comparable at least 40 px). The batch was installed and rebuilt in place four times
(`batch.v7` … `batch.v7.4`); each pass took **31–107 s** and published atomically.

On the final 5,206-face snapshot (`batch.v7.4`):

| Metric | v6 | v7.4 |
|---|---:|---:|
| persons with at least 3 photos | 112 | 100 |
| duplicate evidence (best ≥ .72, ≥8 edges, ≥40% of the smaller side's photos supported) | **4** | **0** |
| misplaced faces (another person at least .08 stronger, best ≥ .62) | 16 | 15 |
| collage 1277 | split 3/4 then closed in v6 | one group |
| 665 | split 9/9 | one 18-face group |
| 689 / 690 | split | **still split** |
| 601 / 619 (back-of-head) | merged | merged (v7.2 separated it; v7.4 did not) |
| 599 / 718 | v6 had an 8-face duplicate at .89 | 718 is 107 faces at .731 (see below) |

The v6 duplicate pairs 603/739 (.872), 620/703 (.923) and 620/705 (.729) are gone. The
`599/726` pair (owner-confirmed, .899) is inside the 599 group.

### What is still wrong, and why

- **599 / 718.** The new 718 group holds 54 of the prior 599 faces plus 11 of the prior 661 faces
  (the same man) and new beige-cap photos. Its best edge to 599 is **.731**; only 9 of its 101
  photos have an edge ≥ .66. The owner already confirmed the beige-cap pair 599/726 is one person,
  so 718 is probably a duplicate, but the embedding cannot separate "same man in a beanie" from
  "lookalike" at that score. Merging at .73 would be an unlabelled gamble across the whole library.
- **689 / 690.** Best pair .411, centroid .431. The same girl as an infant and a toddler has no
  pairwise evidence in this space. Only centroid linkage joins her, and a bad prior fusion with
  600 in one generation moved her centroid away on the next run. This is a model-capability limit.
- **601 / 619 (16 back-of-head faces)** are still in one group; they are a detector false positive,
  not two people. **690 + 600 (15 faces)** are still fused in one small group. Both want a
  non-face/quality gate or a one-tap correction, not a lower similarity threshold.
- **706 (10 of 620)** and **1468 (8 of 601)** remain small fragments. The fragment pass requires
  three supported photos and an eligible host; on this snapshot their best scores fell just under
  the bar.
- The prior automatic person id is rewritten by every rebuild. A bad fusion therefore becomes the
  next run's "prior", which is why 690/600 and 601/619 can persist across generations. The
  architectural fix is a **stable origin person id** set once at first observation and never
  rewritten; the current schema only has `person_id`.

### Honest status

The batch fixed every large duplicate that the v6 audit could prove, closed the collage, and
separated 665 and 619 in the runs where their geometry supported it. It cannot guarantee zero
duplicate or mixed groups on this library: the owner-confirmed pairs 599/726 (.899) and the
beige-cap 718 (.731), and 689/690 (.411), are beyond the embedding's separation at any threshold
that does not create false merges elsewhere. The next honest step is the owner's labelling
session plus a review/merge surface, not another unlabelled threshold drop.


- No labelled precision/recall. The owner's samples are the only positive labels; there is no
  negative set.
- The prior person id is used **only** to decide whether a tight series is a different identity
  than its host, and to collect a split small identity. It is never a similarity input and never
  merges two prior persons. On the first run it is the v6 grouping; afterwards it is the previous
  generation's own grouping, which is stable because the batch keys are deterministic.
- `611/646/663` and `612` (idols), `619` (back of head) and other non-face detections are a
  detector-quality problem. They are grouped consistently but should be marked "not a face" by the
  owner (or a future detector/quality gate), not treated as people.

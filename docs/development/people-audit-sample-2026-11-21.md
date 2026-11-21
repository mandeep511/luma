# People grouping audit — owner samples (21 November 2026)

Read-only analysis of the live catalog snapshot (`luma-catalog.db` + WAL) after the first v4
cohesion pass. No original media was modified or uploaded. Aggregate and face/group ids only; no
names, file names or images are reproduced here. The owner's report was "same person in different
groups, and some groups contain multiple people"; the samples below confirm both classes.

## Method

- 4,162 face rows, 3,953 analyzable (embedding present, assignment 0–3, not ambiguous).
- 193 person rows; 114 with at least 3 distinct photos; 687 faces had no person.
- Exact signed-int8 cosine on the stored 512-byte vectors (unit-normalized), cross-photo pairs only.
- For every person pair: strongest edge ≥ .66, distinct photos on each side, greedy three-photo
  matching, top-8-distinct-photo centroid.
- For every face: best same-person neighbour vs best neighbour in another person.
- Three same-person pairs and one false-positive pair were cropped from the original files for a
  visual check (private, not committed).

## Same identity in different groups (confirmed)

| Persons | Photos | Best cross-photo cosine | Strong edges | Witness photos | Strong photos | Centroid | Outcome |
|---|---|---:|---:|---:|---:|---:|---|
| 603 / 698 | 306 / 4 | **0.964** | 179 | 3 | 162 / 3 | .836 | passes every v4 gate; split was created by **post-pass ingestion** |
| 599 / 726 | 674 / 75 | **0.899** | 382 | 3 | 143 / 29 | **.576** | blocked only by the .58 centroid gate |
| 599 / 711 | 674 / 9 | **0.940** | 57 | 3 | 21 / 7 | **.518** | blocked by the centroid gate |
| 711 / 718 | 9 / 6 | **0.844** | 12 | 3 | 6 / 5 | .931 | passes the gate; post-pass split |
| 600 / 678 | 541 / 8 | **0.772** | 4 | 3 | 4 / 3 | .661 | passes the gate; post-pass split |
| 687 / 732 | 8 / 3 | 0.878 | 4 | 1 | 4 / 1 | .823 | blocked by the three-photo witness (only one photo on one side) |
| 601 / 687 | 147 / 8 | 0.842 | 13 | 2 | 5 / 3 | .316 | blocked by witness |

Visual crops confirmed 603/698 are the **same person** (blue turban, glasses, beard; two photos) and
599/726 are the **same person** (profile, beige cap; consecutive frames). 600/678 is also
consistent with one person (face-paint portrait pair at .772).

## Faces assigned to the wrong group

42 faces had another person's best neighbour at least .08 stronger than their own. Examples with
crop confirmation:

| Face | Own group | Own best | Other group | Other best | Note |
|---|---|---:|---|---:|---|
| 136876 | 698 | .643 | 603 | **.964** | same person as 603 (visual) |
| 136291 | 599 | .631 | 726 | **.899** | same person as 726 (visual) |
| 136214 | 726 | .567 | 599 | **.813** | same person as 599 (visual) |
| 135876 | 678 | .462 | 600 | **.772** | same person as 600 (visual) |
| 135854 | 678 | .462 | 600 | .667 | likely the same person |
| 136854 | 679 | .527 | 603 | .725 | candidate move |

## Non-face false positives found while checking

Two 23 px crops (faces 137054 and 136987) were an **embroidered pattern**, not people; cosine .878
because the pattern repeats. They formed/joined groups 732 and 687. Detector size/quality is the
relevant gate here, not identity clustering.

## Why the pass missed them

1. **Post-pass ingestion.** The v4 pass ran once at 21:11 on 4,093 faces. New detections arriving
   afterwards were grouped by the older online matcher; it has no cross-group witness step, so it
   created fragments (603/698, 711/718, 600/678). The growth re-run threshold was 200 faces, so
   these 69 new faces did not trigger it.
2. **Centroid dilution.** 599 is a large group with misplaced members and broad appearance. Its
   centroid no longer represents one identity, so pairs with overwhelming edge evidence (599/726:
   382 strong edges, 143/29 photos) were refused by a .58 centroid bar they missed by .004.
3. **No move step.** The v4 pass only merged groups and attached unpromoted faces. A face already
   in the wrong group (136291: own .631 vs .899) was never reconsidered.
4. **Small-crop noise.** 23 px pattern detections are indistinguishable from faces to the embedder
   and were allowed to found groups.

## What the current source changes (v6)

- **Evidence override**: a pair may merge past the centroid bar only with a high best cosine and
  independent photos on both sides (≥ .88 best / ≥10 and ≥5 photos / ≥20 edges, or ≥ .82 / ≥6 / ≥5 /
  ≥12); the ordinary .58 centroid remains the default.
- **Move pass**: an automatic face whose own component's best neighbour is below .55 and whose
  target is ≥ .66 with ≥2 distinct-photo supporters and a ≥ .15 lead moves to that component.
- **Minimum 40 px** to found or witness a merge; promotion to a displayed person also requires 40 px
  automatic evidence.
- **Growth re-run at 50 new faces** (up to 6,000 comparable faces), so post-pass ingestion is
  repaired on the next People visit instead of at +200.
- **512-bit sign prefilter** before the exact cosine pass; the v4 pass took 119 s on 4,093 faces,
  which is not acceptable on a People visit. Candidate filtering only; every surviving pair is
  scored exactly.

Tests: `PeopleCohesionTest` adds the diluted-centroid merge and the misplaced-face move; the
existing collage, ordinary group, A-B-C, named-identity, attachment, constraint and shuffle cases
remain. The samples above are the acceptance evidence to re-check on the next installed build.

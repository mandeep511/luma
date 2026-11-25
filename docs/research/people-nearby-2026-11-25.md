# People nearby photos: calibration and design (25 November 2026)

Status: **implemented behind an off-by-default preference**. The pass is display-only: it never writes a
face, person or cluster row, and turning the preference off restores the exact face-only album.

## What the feature does

A photo can show someone while their face is turned away, covered, too small, or missed by the
detector. The owner still expects it in that person's album when it was taken in the same moment as
a photo where the face *was* recognised.

The shipped rule is deliberately narrow:

1. **Strong anchors only.** A person's photo is an anchor when it has an assigned face (suggested,
   confirmed or manual tag), is not ambiguous, is a visible still, has a whole-image vector, and the
   face is at least 64 px with detector quality at least .85 (manual tags and confirmed
   assignments bypass the detector gate). At least two anchors with current vectors are required.
2. **Tight local time.** A candidate must be within 30 minutes of an anchor. Adjacent intervals are
   merged so a burst is visited once.
3. **Visual evidence.** The candidate's stored 256-D image vector must reach cosine **.97** against
   one of the eight nearest anchors in time. The candidate's own face is irrelevant to this score;
   group photos are not rejected just because another person's face is present.
4. **Current, visible evidence only.** Candidate vectors must pass the same `ml.image.identity`
   key as search, so an edited/reindexed photo cannot inherit an old vector. The person's already
   assigned photos are excluded in SQL. Classified documents are excluded from the result.
5. **Dismissals.** "Not {name}" on an inferred photo stores a durable per-person media dismissal
   (one reversible token), because there is no face row to attach a cannot-link to. A consent purge
   clears these with the face evidence.

The preference is **off by default** and appears as a switch in the People overflow ("Nearby
photos") and in Settings > AI & search > People & faces.

## Why these constants: a holdout experiment

The experiment ran read-only against the owner's 25 November catalog snapshot, not a device
benchmark:

- 20,075 visible images, 11,145 current whole-image vectors, 11,139 face rows, 223 people.
- 31 people had at least 20 photos. For each, the test held out every fifth face photo and built
  anchors from the rest. A held-out positive was a photo of that person; a negative was a sampled
  non-person photo inside the anchor windows. Negatives are unlabelled, so some are likely true
  unseen appearances rather than errors.
- Similarity was exact cosine against the eight nearest anchors in time, matching the shipped pass.

| Rule (30-minute window) | Positives hit | Near-person candidates accepted | Precision |
|---|---:|---:|---:|
| max cosine >= .94 | 1,110 / 1,182 (93.9%) | 194 / 10,069 (1.93%) | .851 |
| max cosine >= .95 | 1,098 / 1,182 (92.9%) | 111 / 10,069 (1.10%) | .908 |
| max cosine >= .96 | 1,073 / 1,182 (90.8%) | 45 / 10,069 (0.45%) | .960 |
| **max cosine >= .97 (shipped)** | **1,060 / 1,182 (89.7%)** | **17 / 10,069 (0.17%)** | **.984** |
| max cosine >= .975 | 1,053 / 1,182 (89.1%) | 6 / 10,069 (0.06%) | .994 |

The strong-anchor gate was the important precision step: with 40 px/.80 anchors the .96 rule
produced 118 accepted negatives; with 64 px/.85 it produced 58; at .97 it produced 17. The time
window barely changed the result past two minutes because the visual gate was doing the work.
A two-tier "close burst" band below .97 reduced precision and was rejected.

### Visual audit

Contact sheets were rendered for the no-face inclusions of the three largest people (50, 8 and 7
photos at the .96 starting rule):

- Person 599 (2,131 photos): 50/50 shown inclusions were the person, the same couple, or the same
  moment with the person partially visible (back turned, pool, rocks, night).
- Person 600 (1,046 photos): 8/8 were the person or the person with a companion.
- Person 620 (545 photos): one inclusion was a WhatsApp ID-card image. It was a byte-identical
  visual duplicate of a photo the detector had assigned via a small face inside the card. This is
  why the shipped pass filters classified documents and why anchors require a large, confident
  face rather than any assignment.

These are small, unlabelled samples. They establish that the rule is conservative enough to ship
behind a toggle; they are not a library-wide precision/recall claim, and they say nothing about
photos whose image vectors have not been indexed.

## Cost and paging

- One narrow id/time query over vector-bearing visible images in the anchor span.
- Anchor and candidate vectors are fetched in 512-id pages through the identity fence; decoding
  allocates only the float vector being scored.
- The hot loop is bounded at eight 256-D dot products per candidate. On the experiment's 11k
  vectors this is a few million multiply-adds, off the main thread; no model load, image decode or
  database write.
- `PersonPhotos` keeps face pages keyset-paged. The nearby list is computed once per person-page
  model and merged by `(sortKey, mediaId)` with a two-stream cursor, so a page still costs one face
  query and the grid keys by media id. The preference change rebuilds only the loaded window.

## Limits and follow-ups

- Coverage is limited to photos with current whole-image vectors (11,145 of 20,075 in this
  snapshot). A partial index yields fewer nearby photos, never fabricated ones.
- Thresholds are calibrated on one private snapshot and need a labelled held-out event set before
  any stronger claim. The owner's pending face-labelling session is the prerequisite.
- No physical-device performance result is claimed here. The pass is bounded and off-main, but the
  benchmark build on the Pixel remains the gate for a speed claim.

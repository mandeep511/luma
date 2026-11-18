# Label People in one sitting

Proposed protocol, 19 November 2026. Use the existing Gallery People screens. The target
is about 160-200 decisions, with an acceptable first pass of 100-300. Time depends on
how easily the photos can be found. No duration is promised.

The app currently supports the corrections below. Automatic event sampling, a frozen
baseline and a held-out evaluation manifest still need implementation in the convergence
plan. Labels collected now help your groups, but do not by themselves establish a fair
before/after evaluation. A developer must save predictions/configuration before labels
influence the evaluation replay. All labels and private reports stay on this phone.

## Before starting

Wait until real face evidence is available in People. An empty screen during indexing
cannot supply a useful sample. Pick six to ten people you know reliably. Include the
person whose main group remains separate from the confirmed group, and two similar-looking
people or relatives if available. Use only identities you can recognise confidently.

## The sitting

1. For each person, find about 15 individual face observations in existing groups and
   photos. Spread them across at least five separate occasions. A burst or copies of the
   same photo count as one occasion. Aim for roughly 120 positive labels across eight
   people. Use fewer people if necessary, and record the reduced scope.
2. Include a clear frontal view, a side view, different lighting and an older appearance
   where available. Include glasses, partial occlusion and group photos naturally present
   in the library. Do not force a quota for a condition the library does not contain.
3. Open the existing review flow and use Yes/Confirm for the correct person. If a face
   sits in the wrong group, use Move to the correct existing person. Reuse the same person
   across fragmented groups. If no correct identity exists, use the existing new-person
   flow. Naming a group or choosing This is me alone does not confirm each face in it.
4. Inspect roughly 40 competing or suspicious suggestions. Include lookalikes, relatives,
   profiles and the boundary between a named group and its apparent unnamed duplicate.
   Use Not this person for a wrong suggestion. Move the face if you know its actual
   identity. Leave uncertain faces alone. Stranger records that you do not know someone,
   and Not a face records a detection error, so use those only for those meanings.
5. For the fragmented main person, confirm individual observations in both fragments.
   Inspect a group before using the existing whole-group Merge. The action can improve
   your collection, but it does not turn every automatic member into a calibration label.
6. Stop when decisions become uncertain or repetitive. A shorter reliable set is more
   useful than guesses. There is no requirement to finish all 300 decisions.

## What the evaluation must preserve

The application records face ID, media revision, producer identity, owner decision and
its origin, plus an event split. Approximately two thirds of events are development and
the rest form a locked evaluation set. Burst copies never cross the split. Evaluation
corrections are withheld from the solver during replay even though your live correction
works immediately. Predictions come from the frozen pre-correction snapshot or replay.
You do not need to manage files, export photos, or enter an identity twice for this split.
These recording capabilities are planned work, not current product features.

## What a successful result looks like

The developer compares the same labelled evidence under the old and proposed grouping.
The report must show fewer fragments for known people, no observed false joins on locked
labels, retained corrections, and the fraction of labelled faces left unassigned. It must
also show uncertain slices and review workload. A lower total group count alone proves
nothing. You should be able to inspect the source photos for a proposed merge and undo
your decision using the existing flow.

A small sitting cannot prove a near-zero error rate across the whole library. With zero
errors among 100 independent audited decisions, the one-sided 95% upper bound is still
about 2.95%. Decisions from one family or event may be correlated. The calibration report
must disclose that uncertainty. [Convergence and evaluation design](../architecture/people-convergence.md)

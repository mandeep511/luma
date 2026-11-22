# Continue Gallery — automatic People refinement, 22 November 2026

Work on **main** in `C:\Projects\android-stuff\gallery-app\app`; embedding-open is stale.
Read [start here](docs/start-here.md), [quality](docs/quality-standard.md),
[workflow](docs/development/workflow.md), [People](docs/features/people.md), and the
[current measured investigation](docs/development/people-vector-refinement-2026-11-22.md).
The commit containing this handoff adopts the smaller agent's verified People/search integration
and adds general automatic refinement. Preserve unrelated dirty launcher artwork.

## Latest owner intent and device boundary

The owner says manual merging was only an example: the **algorithm must automatically regroup**
all existing data, dismantle mixed groups, and apply changed grouping settings. Names may be lost.
The owner then removed the phone and explicitly requested continued **offline laptop experiments**.
Do not depend on device control to continue. Earlier installation/private local audit authorization
remains recorded, but no further phone commands were used after its removal.

The earlier normal UI merge combined the confirmed duplicate into the primary group (1,374
unique photos). It is an owner correction, not proof of algorithm accuracy. Evaluation uses the
frozen snapshot from before that merge; names/person IDs are never special-cased in the solver.
The phone still has the previous v8 APK `6dd775e1…`; the new v10 artifact is not installed.

## Delivered algorithm

Generation **people.regroup.batch.v10**:

- clears historical automatic identity/cluster IDs in the working proposal; preserves explicit
  corrections and producer isolation;
- dismantles weak proposals into reciprocal-neighbour, multi-photo cores; uncertain faces enter
  Review; attachments use frozen evidence and an ambiguity margin;
- reconsiders automatic uncertainty in later passes; it is not a permanent exclusion;
- checks owner/rejection constraints on current components in every repair; fixes truncated
  strong-witness search, splitter oscillation, age-gap splitting and single-vector isolation;
- namespaces cluster identity exactly once across model changes;
- preserves names/display IDs only through one-to-one overlap after solving; they never seed identity;
- starts automatically from the application results bridge, without visiting People or new inference;
  coalesces growth, uses visible counts, bounds comparable work, and never clears scan Pause;
- publishes transactionally with snapshot checks, refreshed counts/covers, orphan-summary cleanup,
  hidden-reference retention, cancellation and consent checks; subsequent passes update changed
  assignments/affected summaries only, preserving unrelated timestamps.

Catalog11 / ML3 / wire12 unchanged. Recognition model/preprocessing and GPU/NPU selection unchanged.
An exact O(n*d) cross-photo cohesion calculation avoids a dense library matrix. Current proposal
bound12k comparable vectors; refinement budget8M comparisons. Larger sets need bounded refinement.

## Evidence and artifact

The [verification ledger](docs/development/verification-ledger.md) records the final exact gates,
APK hash and limits. Artifact: `dist/app-debug-main-people-v10-2026-11-22.apk`, normal Gallery debug
package. It includes handed-over search/viewer work and the separately owned dirty launcher assets;
its hash identifies the binary. It is **not installed** after the owner removed the device.
Final affected gate:1,025 tests/0 failures and APK assembly passed; read-only Python tools2/2.
APK SHA-256 `99b64003557ab940fdfe45e1e62d7ef8dca3da5863e642722cf5b36e543de7ee` (213,937,895 bytes).
No physical speed, full-library accuracy, uninterrupted background run or GPU recovery is certified.

Private pre-merge snapshot:6,976 vectors;6,010 eligible for current geometry. Final real-code replay:
99/116 eligible duplicate faces join the primary automatically;17 remain unresolved/small.
The247-face mixed example becomes11 multi-photo cores (largest25), two other supported associations
and160 unresolved faces. The smaller mixed example also breaks apart. Three large example identities
stay intact. All6,975 tested face/owner assignments agree under reversed input order and a repeated
full generation. This is
structural evidence, not a labelled purity/precision/recall result. No special audit names/IDs in code.

## Laptop instance and reproducibility

Ignored directory: `validation/people-labelled-2026-11-22/`.
- `latest/catalog.snapshot.db`: WAL-consistent private catalog, integrity checked.
- `latest/replay-vectors.npz` and `.metadata.json`: raw/normalized vectors, eligibility, labels,
  constraints and revisions. Associations are dated before the manual UI merge.
- `catalog.snapshot.db`, `faces.npz`, algorithm/density JSON, private parity samples, `jvm/` replay
  sources/results and source hashes preserve the frozen before/after experiment.
- `owner-decisions.json` records the supplied same-person/mixed examples separately from inference.

Reusable read-only exporter: `tools/people/export_vectors.py SNAPSHOT --output PRIVATE.npz`.
`python -m unittest discover -s tools/people -p 'test_*.py'` verifies export/audit behavior.
Use `C:\Users\klinu\miniconda3\python.exe` (numpy/scipy/sklearn/ORT/OpenCV installed).
Raw inputs and outputs never enter Git or leave the laptop.

## Next work — concrete instructions

1. Inspect current HEAD/dirty tree; coordinate a freeze before builds. All other source/build lanes
   stood down for the last verification. One Gradle invocation, scoped formatting only.
2. Continue **automatic** evidence experiments, not a one-off merge. Compare reported-positive
   recovery, mixed-core purity, uncertainty and fragmentation separately. Confirm actual detected
   crops with the owner; whole-photo labels are not per-face identity labels. Use event holdouts.
3. Qualify small foreign series hidden inside coherent large groups, age/pose gaps, lookalikes,
   detector false positives and low-quality crops. Current weak-group screening does not prove
   universal purity. Do not lower thresholds globally or claim a recognizer limit from one sample.
4. Add dirty-evidence invalidation for same-count revisions/access changes and audit Undo across
   grouping generations. Startup/growth/decreasing visible counts and orphan publication are covered;
   every edit/restore path is not yet certified. See the investigation's follow-ups.
5. When the owner reattaches the phone, install the preserved v10 APK in place, read back its hash,
   and verify the automatic v10 generation, source images, Review, counts/covers, corrections and
   no model reload caused by vector-only grouping. Preserve the owner's native Pause preference.
6. GPU memory/admission churn, full screen-off indexing and cutout feel remain separate unfinished
   qualification. The vector solver does not fix them or use an accelerator lease.

A stable origin-person column can preserve provenance; it cannot make a historically wrong
assignment ground truth. v10 deliberately separates recognition evidence from display continuity.
Original specs/research remain; older handoffs describe historical v4–v8 experiments, not current
completion. Do not repeat their failed approaches without a new measurable hypothesis.

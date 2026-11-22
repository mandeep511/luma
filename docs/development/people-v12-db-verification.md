# People v12 catalog and vector verification — 22 November 2026

Independent, read-only audit of the installed People v12 catalog on the owner's Pixel 9
(`51031VDAQ0008S`). No Gradle, no install/uninstall, no UI control, no broadcast, no device setting
was changed. All database work was performed on pulled copies.

## Result in one paragraph

The v12 **at its recorded 14:58 snapshot** reproduces exactly: 6,976 faces, 158 visible people,
1,717 unresolved observations, 6,010 comparable vectors, 14 unchanged constraints, zero bad covers,
zero orphan clusters and zero revision mismatches. The v11→v12 pair has identical values on all
6,976 face assignments, and all 6,976 embedding SHA-256 values match. The catalog did **not** stay
there. At 15:28:36–39 IST, 152 new face rows arrived on 30 older photos, and a second v12 generation
published by 15:29:14, taking the device to 7,128 faces / 162 visible people / 1,735 unresolved. The
ledger's counts are therefore reproducible on the saved snapshot but not on the device at audit
time. Two data-hygiene defects pre-date the v12 pass: the saved v11 catalog already has 454 unowned
clusters (537 faces) and 1,258 empty person rows. On the current device, 535 high-confidence faces
are in unowned clusters and are invisible to both People and Review, and 1,260 person rows are empty
shells.

## Evidence, time base and files

Device clock is IST (UTC+05:30). Snapshot pull window: **2026-11-22 15:32:42–15:32:45**. The device
was already quiet: successive pulls returned identical SHA-256 values for both the main file and the
WAL, and the 15:32 main file matches the post-checkpoint 15:28 copy (`EF249…`).

| Artifact | Size (bytes) | SHA-256 |
|---|---:|---|
| `snapshot-audit/luma-catalog.db` (device main file) | 27,389,952 | `EF249F67A1E2C4D07753DF9A6C7887ECA1E71EAD94F1A580DB458D62FAC1DDC9` |
| `snapshot-audit/luma-catalog.db-wal` (350 committed frames) | 10,386,552 | `B61D685949EBD574410A36F5E551E52FC2AA0ACE0E4E4746120F7811EF875938` |
| `snapshot-audit/luma-catalog.db-shm` | 32,768 | `F3C95CEB47EB9F7BE2FE1B8F38FA31C09ACAAE8DEEE54A0384159DCEFA520590` |
| `work-audit/luma-catalog.db` (WAL checkpointed, audited copy) | 27,435,008 | `FD2432D61350BEA2FCC56655DA39ADE97B7EBEDE2183DE425A13E7021EF6EAFD` |
| `snapshot-1528-prepass/luma-catalog.prepass.db` (15:28 state) | 27,389,952 | `EF249F67A1E2C4D07753DF9A6C7887ECA1E71EAD94F1A580DB458D62FAC1DDC9` |
| `validation/people-labelled-2026-11-22/latest/catalog.snapshot.db` (v12 14:58) | 27,283,456 | `8B2E055FFD7519ADE8A2D8A7A77E86E287007A766B9FC46470BB0691B5039A2C` |
| `validation/people-labelled-2026-11-22/device-v10/quality-v11-final/catalog.snapshot.db` (v11) | 27,287,552 | `48C81F1BA0BAAFE9EC7734FB5F956FFE153C2E05AE016DB410AD9E114E9DE61D` |
| `validation/people-v8-2026-11-22/luma-catalog-v8.db` (v8) | 26,648,576 | `70A715E6E5E82986D33B41144C000A98191E56E73729C678F6F3650FD04748CA` |

`latest/catalog.snapshot.db` is byte-identical to the 14:57:38 capture at
`device-v10/v12-committed/`, so the ledger's "refreshed laptop snapshot" is the same evidence.

The WAL mattered. Opening the main file alone showed `people.regroup.batch.v12.faces=6976`, 616
clusters and a latest person update of 15:28:39. Opening the main file with its `-wal`/`-shm` showed
`v12.faces=7128`, 613 clusters and a latest update of **15:29:14**; a passive checkpoint reported
`0|350|350` (350 committed frames). The audited copy is the checkpointed, WAL-aware one. The 15:28
state is preserved separately because it is the last state that still matches the ledger.

All copies and all named laptop snapshots return `PRAGMA integrity_check = ok`. The audited copy
reports `user_version = 11`, `journal_mode = wal`, `freelist_count = 0`.

## Exact commands

```powershell
$adb = "C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
& $adb devices -l
& $adb -s 51031VDAQ0008S shell date
& $adb -s 51031VDAQ0008S shell getprop ro.build.version.release
& $adb -s 51031VDAQ0008S shell getprop ro.build.version.sdk
& $adb -s 51031VDAQ0008S shell dumpsys package app.luma.gallery.debug
& $adb -s 51031VDAQ0008S shell pm path app.luma.gallery.debug
& $adb -s 51031VDAQ0008S shell sha256sum <base.apk from pm path>
& $adb -s 51031VDAQ0008S shell run-as app.luma.gallery.debug ls -la databases files

# Binary-safe pull (cmd.exe redirect, not PowerShell text redirection).
cmd /c "`"$adb`" -s 51031VDAQ0008S exec-out run-as app.luma.gallery.debug cat databases/luma-catalog.db > snapshot-audit\luma-catalog.db"
cmd /c "`"$adb`" -s 51031VDAQ0008S exec-out run-as app.luma.gallery.debug cat databases/luma-catalog.db-wal > snapshot-audit\luma-catalog.db-wal"
cmd /c "`"$adb`" -s 51031VDAQ0008S exec-out run-as app.luma.gallery.debug cat databases/luma-catalog.db-shm > snapshot-audit\luma-catalog.db-shm"

# Copy, then checkpoint the copy only.
Copy-Item snapshot-audit\* work-audit\ -Force
C:\Users\klinu\miniconda3\Library\bin\sqlite3.exe work-audit\luma-catalog.db "PRAGMA wal_checkpoint(TRUNCATE); PRAGMA integrity_check;"

# Full audit (queries are in audit-sql.sql / audit-sql-supplement.sql).
sqlite3 work-audit\luma-catalog.db ".read audit-sql.sql"
sqlite3 work-audit\luma-catalog.db ".read audit-sql-supplement.sql"
python audit_vectors.py
```

Raw outputs: `sql-audit-current.txt`, `sql-audit-supplement-current.txt`,
`sql-audit-ledger-snapshot.txt`, `sql-audit-ledger-supplement.txt`,
`sql-audit-prepass-1528.txt`, `sql-audit-supplement-prepass.txt`, `vector-audit.json`,
`v11-v12-diff.json`, `zero-visible-persons-current.csv`, `device-identity.txt`,
`snapshot-hashes.txt`, `device-files-listing.txt`, `logcat-tail-1541.txt`,
`table-counts-current.txt`, `table-counts-ledger-snapshot.txt`.

## Device identity

| Item | Measured | Expected / ledger | Verdict |
|---|---|---|---|
| Package | `app.luma.gallery.debug`, debug | same | MATCH |
| Version | `0.1.0` code 1, minSdk 29, targetSdk 37 | same | MATCH |
| `lastUpdateTime` | 2026-11-22 **14:54:41** | 14:54:41 | MATCH |
| `pm path` | `/data/app/~~3lb-2IPOMCaV5-6rR9XQag==/app.luma.gallery.debug-gCgZccUb6jDQ3C6jfYwldQ==/base.apk` | — | recorded |
| Installed `base.apk` size | 215,878,598 | 215,878,598 | MATCH |
| Installed `base.apk` SHA-256 | `44f64f66a5a7156ee86fae580878159e4a164c1b080f1879e2131cd15824e553` | same | MATCH |
| Local `dist/app-debug-main-people-v12-2026-11-22.apk` SHA-256 | `44f64f66…e553` | same | MATCH |
| Literal `people.regroup.batch.v12` in local APK | 1 occurrence; `…v11` 0 | code constant `PeopleRebuildPolicy.GENERATION` | MATCH |

Device: Pixel 9 (`tokay`), Android 17 / API 37, serial `51031VDAQ0008S`.

## Ledger reconciliation

Definitions used throughout:

- **visible media** = `media.accessible = 1 AND media.hidden = 0`.
- **face rows** = `count(*) FROM faces` (all rows, not just comparable ones).
- **visible people** = `persons.hidden = 0 AND persons.photo_count > 0`, which the UI query uses.
  A second query requiring at least one face with assignment in (1,2,3) on visible media returns the
  same value.
- **unresolved observations** = visible faces with `assignment IN (0,1) AND ambiguous = 1`. This is
  exactly the public Review predicate after the v11 query repair.
- **comparable** = visible, assignment 0–3, `size_px >= 40`, embedding and producer present.
- **marker face count** = `dao.regroupFaceCount()` = count of **visible** faces at publication, not
  total rows. `PeopleRebuildPolicy.GENERATION = "people.regroup.batch.v12"`.

The three headline queries are exactly:

```sql
SELECT count(*) FROM faces;                                                     -- 6,976 / 7,128
SELECT count(*) FROM persons WHERE hidden = 0 AND photo_count > 0;              --   158 /   162
SELECT count(*) FROM faces f JOIN media m ON m.id = f.media_id
 WHERE f.assignment IN (0,1) AND f.ambiguous = 1
   AND m.accessible = 1 AND m.hidden = 0;                                       -- 1,717 / 1,735
```

The first value is the saved 14:58 snapshot, the second the 15:32 device.

The 14:58 column is the saved v12 snapshot (`8B2E…`). The 15:32 column is the audited installed
catalog (`FD24…`).

| # | Ledger claim | Query / definition | 14:58 snapshot | 15:32 device | Verdict |
|---|---|---|---|---|---|---|
| 1 | v12 APK installed at 14:54:41, on-device hash matches | `dumpsys package`, `sha256sum base.apk` | — | 14:54:41, `44f64f66…e553` | **MATCH** |
| 2 | v12 generation completed | `kv_state['people.regroup.batch.v12']` | `complete` | `complete` | **MATCH** |
| 3 | marker `*.faces` matches pass | `kv_state['people.regroup.batch.v12.faces']` vs visible faces | 6,976 / 6,976 | 7,128 / 7,128 | **MATCH** |
| 4 | 6,976 face rows | `SELECT count(*) FROM faces` | 6,976 | **7,128** | **MATCH at 14:58; MISMATCH at 15:32** |
| 5 | 158 visible people | `persons.photo_count > 0` (and computed visible-face form) | 158 / 158 | **162 / 162** | **MATCH at 14:58; MISMATCH at 15:32** |
| 6 | 1,717 unresolved observations | visible, assignment 0/1, ambiguous=1 | 1,717 | **1,735** | **MATCH at 14:58; MISMATCH at 15:32** |
| 7 | 6,010 comparable vectors | visible, assignment 0–3, ≥40 px, embedding+producer | 6,010 | **6,155** | **MATCH at 14:58; MISMATCH at 15:32** |
| 8 | v11→v12 identical assignments on all 6,976 rows | field diff on shared face ids (assignment, person, cluster, ambiguous, size, quality, producer, revision) | 6,976 shared, **0 changes** | 4 `person_id` additions vs v11; nothing else | **MATCH at 14:58** |
| 9 | zero changed vectors | SHA-256 of every embedding on shared ids | 0 / 6,976 changed | 0 / 6,976 changed | **MATCH** |
| 10 | no changes to explicit decisions/constraints | 14 constraint rows diffed by id/face/person/kind/created_at | 14/14 identical | 14/14 identical | **MATCH** |
| 11 | no stale counts | person `photo_count` recomputation, cluster `face_count` vs members | 0 / 0 mismatches | 0 / 0 at 15:32; **3 cluster mismatches at 15:28:39** | **MATCH at 14:58; MISMATCH in the pre-pass interval** |
| 12 | no invalid visible covers | cover exists, same person, assignment 1–3, visible media | 0 of 158 | 0 of 162 | **MATCH** |
| 13 | no orphan clusters | cluster with no `faces.cluster_id` reference | 0 of 612 | 0 of 613 | **MATCH** |
| 14 | both mixed entries still have zero visible photos | persons 1708/1735 photo counts and face rows | 0 photos, 0 faces each | 0 photos, 0 faces each | **MATCH** |
| 15 | zero cross-producer clusters | `count(distinct embedding_producer) > 1` per cluster | 0 | 0 | **MATCH** |
| 16 | v12 committed 14:57:14; laptop refreshed | `updated_at` max, snapshot hash | 14:57:10 publication; capture 14:57:38 | same file `8B2E…` | **MATCH** (4 s between DB publication and recorded commit) |
| 17 | "production replay" identical on reversed input and rebuild | would require the JVM replay harness | — | — | **NOT COMPUTABLE** (no replay run; Gradle forbidden) |
| 18 | 622-test Gradle gate, 23/116 and 11/116 experiments | off-device tests/experiments | — | — | **NOT COMPUTABLE** (not re-run) |
| 19 | native Pause off through publication | runtime setting / logs | — | no People/ML log lines retained | **NOT COMPUTABLE** (not audited; no state read/write attempted) |

The three headline numbers therefore reproduce **exactly** on the artifact the ledger names, and
**none** of them reproduce on the live device 34 minutes later, for a measured reason rather than an
unexplained mismatch.

## Why the device moved

- 152 new face rows were inserted at **15:28:36–39** on 30 pre-existing photos (their
  `media.date_added` values are 2025-12-08/09), not on newly imported media: only one media row in
  the whole catalog has `date_added` after 14:54. The trigger (replacement delivery versus replay)
  is not recorded in the catalog; the timing and old media are consistent with delayed face-result
  delivery.
- A second v12 generation published by **15:29:14**: `persons.updated_at` and
  `face_clusters.updated_at` max out at that second, and `v12.faces` changed from 6,976 to 7,128 in
  that transaction. Plan start/duration was not measured; no `LumaPeople` logcat line survives in
  the 4,000-line buffer, so neither start nor duration is measured.
- Of the 152 new faces: 133 are `Suggested`, 18 are ambiguous `None`, 1 is a non-ambiguous `None`.
  Six person rows were created in the same ingest window (1961–1966); four have visible photos after
  publication.
- Among the 6,976 pre-existing faces, **4 gained a person id** (null → 1961/1963/1965). All four
  were already `Suggested` in clusters whose `person_id` was NULL and whose `face_count` was 1–2 in
  the 14:58 snapshot; in the current catalog those clusters have owners and 11/3/6 members. The
  cluster-owner promotion is measured; attributing it to the new photos crossing the 3-photo
  promotion threshold is a code-path inference. There were **zero transfers from one non-null
  person to another**, zero vector changes and zero cluster-id changes on the shared set.

## Catalog measurements at 15:32

The catalog has 54 application tables (excluding FTS shadow tables); full row counts are in
`table-counts-current.txt`, with the 14:58 snapshot alongside in
`table-counts-ledger-snapshot.txt`.

| Measure | Value |
|---|---:|
| `media` rows / visible / trashed | 21,826 / 21,825 / 1 |
| `faces` rows / visible / hidden / inaccessible / missing media / on trashed media | 7,128 / 7,128 / 0 / 0 / 0 / 0 |
| embedding NULL / non-NULL | 0 / 7,128 |
| embedding length distribution | 512 bytes × 7,128 (single producer `faces.yunet-arcface_r50@d0971591-rgb`) |
| `embedding_revision != media.revision` / revision NULL | 0 / 0 |
| int8 vector zero-norm / norm² range | 0 / 15,886 … 16,454 |
| exact duplicate vector groups / faces / largest group | 68 / 144 / 4 |
| duplicate groups sharing a photo / sharing a person | 0 / 68 |
| assignment 0/1/2/3/4/5 | 1,994 / 5,119 / 14 / 0 / 1 / 0 |
| ambiguous rows | 1,735 (all assignment 0) |
| size buckets <40 / 40–63 / 64–99 / 100+ px | 973 / 1,513 / 2,008 / 2,634 |
| quality (detector score) buckets 0.60–0.69 / 0.70–0.79 / 0.80–0.84 / 0.85–0.89 / 0.90–0.94 / ≥0.95 | 486 / 688 / 610 / 1,837 / 3,490 / 17 |
| quality min / median / mean / max | 0.6001 / 0.8992 / 0.8676 / 0.9602 |
| `persons` rows / hidden / `photo_count>0` / zero-visible | 1,422 / 0 / 162 / 1,260 |
| orphan person rows (no face at all) | 1,260 |
| stale `photo_count` / stale `pending_review` | 0 / 0 |
| bad visible cover (missing, wrong person, wrong assignment, invisible) | 0 |
| `face_clusters` rows / unowned (`person_id IS NULL`) / orphan / stale `face_count` | 613 / 451 / 0 / 0 |
| cluster/member person disagreement / cross-producer clusters | 0 / 0 |
| faces in clusters / faces outside clusters | 5,133 / 1,995 |
| cluster sizes 1 / 2–3 / 4–9 / 10–49 / 200+ | 369 / 130 / 72 / 37 / 5 |
| `face_constraints` rows / must-link / cannot-link | 14 / 14 / 0 |
| constraints with missing face or person / violated | 0 / 0 |
| confirmed faces (assignment 2) / persons with an anchor | 14 / 7 |
| confirmed faces that also carry `cluster_id` | 14 |
| persons with duplicate names | 1 name, 2 rows (`Harleen`: person 541 with 0 photos, person 600 with 660) |

All 1,260 zero-visible persons also have **zero face rows and zero constraints**; there is no person
whose evidence is merely hidden. The full list (id, name, counts) is
`zero-visible-persons-current.csv`.

### Owner anchors

Fourteen confirmed faces are spread over seven persons. No `ManualTag` rows exist.

| Person | Anchor faces (assignment 2) |
|---:|---:|
| 600 | 5 |
| 620 | 3 |
| 599 | 2 |
| 602 | 1 |
| 703 | 1 |
| 705 | 1 |
| 706 | 1 |
| **Total** | **14 / 7 persons** |

Every confirmed face has exactly one matching must-link constraint; there are no constraints on a
non-confirmed face, and no constraint person disagrees with its face person.

### Generation markers

`PeopleRebuildPolicy` in `core/data/src/main/kotlin/app/luma/core/data/people/PeopleRebuildPolicy.kt`
defines `GENERATION = "people.regroup.batch.v12"`, `MAX_FACES = 12_000`, `GROWTH = 50`. The installed
APK contains that literal exactly once (and no `…v11` literal in the DEX scan). Every batch marker
retained on the device has both a state and a count:

| Marker | State | `.faces` at pass |
|---|---|---|
| `v7` / `v7.1` / `v7.2` / `v7.3` / `v7.4` | complete | 4,162 / 4,251 / 5,147 / 5,206 / 5,708 |
| `v8` | complete | 5,915 |
| `v10` / `v10.1` | complete | 6,976 / 6,976 |
| `v11` | complete | 6,976 |
| `v12` | complete | 6,976 (14:58) / 7,128 (15:32) |

`clean.v1–v3` and `cohesion.v4/v6` are older non-batch markers and are also retained. No v12 key is
missing, and the count equals visible faces in both audited states. The 50-face growth threshold is
consistent with a rerun after +152 faces; the trigger itself was not logged, so that link is
inferred.

### 599/718

| Item | Person 599 | Person 718 |
|---|---:|---:|
| Present in `persons` | yes (name retained) | **no row** |
| Assigned face rows | 1,337 | 0 |
| Visible photos (assignment 1–3) | 1,262 | 0 |
| Must-link constraints | 2 | 0 |
| At 14:58 snapshot | 1,318 faces / 1,243 photos | absent |
| Faces whose `person_id = 718` | — | 0 |

The manual merge recorded in the v10 ledger is consistent with this state; 718 is absent and no
constraint, face or cluster references it. The duplicate is therefore **not still present as two
identities**.

### 1708/1735 (Rouge 1 / Rouge 2)

Both person rows exist with the names, `photo_count = 0`, `cover_face_id = NULL`, no faces and no
clusters. There are no stored assignments from which a mixed identity could be evaluated. This
matches the ledger's "both have zero visible photos" and extends it: they have zero evidence at all.

## v11 → v12 and current-state diffs

`v11-v12-diff.json`, produced by comparing every shared face id and the SHA-256 of each embedding:

| Pair | Shared ids | Only newer / only older | Assignment, person, cluster, ambiguous, size, quality, producer, revision | Vectors changed |
|---|---:|---:|---|---:|
| v12-committed vs v11-final | 6,976 | 0 / 0 | **0 changes** | 0 / 6,976 |
| v12-committed vs v11-delivered | 6,976 | 0 / 0 | **0 changes** | 0 / 6,976 |
| v12-committed vs v12-installed | 6,976 | 0 / 0 | **0 changes** | 0 / 6,976 |
| current 15:32 vs v12-committed | 6,976 | 152 / 0 | 4 `person_id` additions, nothing else | 0 / 6,976 |
| current vs `latest/luma-catalog.db` (04:18 export) | 2,996 | 4,132 / 3,980 | 606 person, 811 assignment, 765 ambiguous, 2,995 cluster | 0 / 2,996 |
| current vs v8 snapshot | **15** | 7,113 / 5,900 | 1 person, 14 cluster | 0 / 15 |

The v8 and 04:18 comparisons are **not** usable as assignment-regression evidence: those exports
share almost no face ids with the current catalog because face rows were deleted/reinserted between
generations. Only 15 of 5,915 v8 ids survive. The v11 comparison is the valid one and is exact.

Four pre-existing faces changed `person_id` in the second v12 pass (null → new owner):

| Face | Media | New person | Cluster | Assignment before/after | Vector |
|---:|---:|---:|---|---|---|
| 178971 | 6109 | 1965 | 715848361945897161 | 1 / 1 | unchanged |
| 180187 | 7793 | 1961 | 715848361945897993 | 1 / 1 | unchanged |
| 180720 | 8021 | 1961 | 715848361945897993 | 1 / 1 | unchanged |
| 181609 | 1267 | 1963 | 715848361945917115 | 1 / 1 | unchanged |

These are cluster-owner promotions, not relabels between known people.

## Duplicate vectors

68 SHA-256 groups cover 144 faces (2.0%). The largest group has 4 faces; all groups are within one
person and none shares a photo, i.e. distinct catalog rows on distinct photos produced identical
512-D int8 vectors. The same 68 groups / 144 faces exist unchanged in the 14:58 snapshot, so the v12
pass neither created nor removed them. This is exact evidence duplication; whether it comes from
copied or burst source images is not recorded in the catalog. It is not a measured identity error.

## Defects and integrity findings

Ranked by concrete, measured impact:

1. **535 faces are invisible to both People and Review.** 451 clusters have `person_id = NULL` and
   contain 535 visible faces. Every one is `assignment = 1` (`Suggested`), `ambiguous = 0`, quality
   ≥ 0.85, and has no person id. The People grid only lists `persons.photo_count > 0`; the Review
   query requires `ambiguous = 1`. Composition: 369 singleton clusters, 81 clusters of 2, plus one
   4-face/2-photo cluster. Code path: `PeopleBatch` gives every solved node a cluster key and
   clears `ambiguous`; publication only creates a person for clusters with ≥3 distinct photos. The
   result is 7.5% of all faces with no surface for naming or review. This is not a v12 regression:
   the saved v11 catalog has 454 unowned clusters / 537 such faces.
2. **1,260 empty person rows (88.6% of 1,422).** Zero faces, zero constraints, zero photos. 1,257
   are unnamed; the named three are person 541 (`Harleen`, duplicate name of active person 600),
   and the Rouge 1 / Rouge 2 shells (1708/1735). All have `created_at` values from 19–22 November
   and no surviving evidence; why each row was retained is not logged. They do not appear in People,
   but they bloat the catalog and leave stale labels. The saved v11 catalog already had 1,258 of them
   (of 1,416 persons).
3. **The ledger's "verified catalog" is no longer the device state.** 152 delayed face rows landed
   at 15:28:36–39 and a second v12 publication completed by 15:29:14. Measured delta: +152 faces,
   +4 visible people, +18 unresolved, +145 comparable, 4 pre-existing faces gained a person.
   Neither a catalog hash nor a capture time is pinned in the ledger, so the headline numbers are
   not self-verifying later.
4. **"No stale counts" is only true after a batch publication.** In the 15:28:39 pre-pass state,
   three clusters had `face_count` disagreeing with their members: cluster `592980991320790759`
   (person 1964) stored 4/actual 5, `6800271214313321459` (person 1966) stored 4/actual 5, and
   `3618760127259395913` (unowned) stored 0/actual 1. The 15:29 v12 pass repaired all three; the
   14:58 snapshot and the final state both measured 0. The mismatches are in the interval between
   online ingestion and batch publication; which writer produced each count was not logged.
5. **14 confirmed anchors remain inside automatic clusters.** All 14 `assignment = 2` faces carry a
   `cluster_id` and are counted in the cluster's `face_count`. Their cluster person ids agree with
   the face person ids, so there is no visible mislabel, but the stated
   `assignment >= Confirmed → clusterId = NULL` row rule is not what the published rows contain.

Additional measured points, not defects by themselves: 68 duplicate-vector groups (above); one
`Stranger` row (assignment 4) with no person, correctly excluded; 0 `NotAFace` rows; one trashed
media row with no faces; no hidden or inaccessible faces at all.

## What this audit did not measure

- No Gradle, so the 622-test gate, the three targeted fragment/ambiguity/attachment tests, and the
  JVM replay under reversed input/rebuild are unreproduced. Their verdicts are **not computable**
  from the database.
- The 23/116, 11/116, 99/116 and threshold-floor experiments are offline replay results and were not
  re-run.
- No UI was driven, so People rendering, Review pagination beyond the existing 50-item window,
  covers as displayed, Pause/Resume state and notification behaviour were not observed.
- No `LumaPeople`/`LumaMl` logcat line survives in the captured 4,000-line buffer; the only match
  in `logcat-tail-1541.txt` is the `adbd` wrapper line. Plan duration and the exact start of the
  second generation are therefore **inferred from commit timestamps**, not measured.
- `files/search-doctor.log` exists at 5,900 bytes (last modified 12:59) and
  `files/face-calibration.txt` at 502 bytes (21 Nov 18:47). They were listed, not opened.

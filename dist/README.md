# Current installed Gallery artifact

Pixel 9 runs `app-debug-people-v14-2026-11-25.apk` in the normal Gallery debug package. This is the
integrated build: People v14 fragment recovery and over-merge split, the scroll skim and
Explore/People states, the sheet touch-scroll fix, and the background publication / immediate-details
commits. SHA-256 `81369d70b145a3ad418263bf04f2516a3c79f8cada00d9fd1ca638478c49d7da`.
Size 215,940,730 bytes. Installed in place 25 November 2026 at 03:20:52 IST; the on-device hash
matches. No data reset.
The catalog marker is `people.regroup.batch.v14 = complete` on **10,310** face rows. Read-only audit
after publication and the manual split: 207 persons (204 visible), integrity `ok`, 0 anchored faces
with a cluster id, 0 empty unnamed persons, 0 orphan clusters, 106 two-photo clusters / 214 faces
Review-reachable, 0 one-photo unowned clusters, 2,229 ambiguous. 599 has 2,179 faces / 2,097 photos;
600 983 / 973; 602 650 / 630; 620 586 / 545; 1709 708 / 677.
The v14 pass folded seven duplicate people (706, 1957, 705, 703, 1960, 1959, 1958) into 620 with
strongest cross-photo scores .774… .573, and split the two women in 1852 into 1852 and 2022 with
cannot-link constraints. A complete-linkage .72 split was tested and rejected because it cut person
1806 (one man, two occasions) into two. Residual lookalike pairs remain separate by design.
Gate: designsystem 118, data 453, people 64, search 97 = 732 tests, 0 failures; assembly passed.
See the [verification ledger](../docs/development/verification-ledger.md) for coverage and limits.

# Pending build, not installed: Not-a-face cleanup

`app-debug-not-a-face-2026-11-25.apk`, SHA-256
`99af96b9cb45fc618fec00783d19a6207b1cf558c53883ff79ec5dfc64ec4bc7`, 215,940,730 bytes. Built from
the same source plus the Not-a-face correction and its debug action. The phone left USB before this
build could be installed, so it is **not device evidence**. A real Room test and an offline copy of
the final catalog both show the intended result: 13 Not-a-face rows (1715 four artwork faces, 1716
nine idol faces), 205 people / 202 visible, 0 empty unnamed people, 0 orphan clusters. Install with
`adb install -r`, then run `NOT_A_FACE` with `faces=181094,181089,181091,181093,181961,181963,181899,181900,181908,181909,181885,181882,181883`.

# Historical v13 artifact (superseded)

`app-debug-main-people-v13-2026-11-22.apk`; SHA-256
`e39924e3468594a0b9c2d061a9bd456d3fbc68f235355fea139a055ccf55fd04`, 213,633,678 bytes,
installed 25 November 2026 at 01:23:43 IST and superseded at 03:20. v13 marker on 8,912 faces;
718->599 recovery 78/116, 0 identity conflicts, mixed cohorts unchanged.

# Historical 01:12 artifact (superseded)

`app-debug-main-indexing-details-2026-11-25.apk`, SHA-256
`aa8d9da418283459a917c1d085001c5cf64b9cbd1cd0a6e05bad6afffc9f3a14`, 214,121,502 bytes,
installed around 01:12 IST and superseded by the current build at 01:23. Its commits are included
in the current build.

# Historical standalone v13 artifact

`app-debug-main-people-v13-2026-11-22.apk` from main `ffa5966` + `fbc3bf4`.

- Earlier local build SHA-256 `c5a9fdda85e5979c82a58bc5edbc791810d019ddc727f9d05ba1803a265844fd`;
  212,143,414 bytes. Never installed; superseded by the current integrated build.
- Evidence: 718->599 recovery 78/116 (was 23), 0 identity conflicts, mixed cohorts unchanged,
  deterministic replay. Surface fixes: review-reachable two-photo clusters, honest one-photo
  ungrouping, empty unnamed person prune, anchored clusters detached.

# Historical v11 artifact

Previously installed: `app-debug-main-people-v11-2026-11-22.apk`.

- SHA-256: `d9f4ee622f9fca7e6b08fe99cbde6582621848d7a2e0a93ac0d310abb8136b65`; 215,878,598 bytes.
- Normal debug Gallery: app.luma.gallery.debug,0.1.0/code1; signature verified.
- Pixel9 installed22 November12:40:47 IST; base.apk hash read-back matches.
- Source: maincde7f6d plus the face-admission/worker commit documented in the ledger.
- Includes separately owned dirty launcher artwork; binary hash is authoritative.
- 1,034 scoped tests passed; app assembly passed. No broad quality/speed certification.
- V11 catalog published: both reported mixed-label entries have0 photos/no cover.
- Native scan Pause preserved; unresolved candidates remain reviewable.

See `../docs/development/verification-ledger.md` and `../HANDOFF.md`.
The initial v11 binary2483f0f2… lacked the durable startup fallback and is superseded,
as are v10/v10.1 artifacts. Other filenames are historical, not installed-state evidence.

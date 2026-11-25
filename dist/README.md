# Current installed Gallery artifact

Pixel 9 runs the consolidated schema-12 main build in the normal Gallery debug package. SHA-256
`7a230da2f82cecb75d0f2e27da0b4b0df3199e85e648447a1c288e5e9e838ce9`, 211,199,386 bytes, installed
at 20:23:03 IST and hash-verified. It includes the owner's launcher artwork, the v15 People
generation, the strong-cluster and person-level attachment passes, the symmetric Split fix,
the Not-a-face cleanup, and the other integrated UI/performance/schema work.

Final read-only audit (`pragma integrity_check = ok`, v15 marker complete on **12,219** faces):

| Measure | Result |
|---|---|
| People | 280 total / 277 visible |
| Faces | 12,346 |
| Ambiguous | 2,520 |
| Not-a-face | 30 |
| Empty unnamed | 0 |
| Anchored cluster ids | 0 |
| Orphan clusters | 0 |
| Unowned two-photo clusters | 123, all visually opened |
| 1852 / 2022 | 3 / 3 faces each, cannot-link both ways |

The person-level pass attached 159 faces and the reviewed fallback attached the last free strong
faces. Every one of the 131 unowned two-photo clusters was then opened as a pair sheet. Eight were
not people and were marked Not-a-face: Buddha statues, two Modi screen/poster pairs, a beauty-parlour
poster, line-art portraits, Forrest Gump movie stills, two TV anchors, and a framed portrait
painting. The remaining 123 pairs are real-face unknown people; their best match to any person is
.408. Three strong ambiguous faces remain (`184879`, `182016`, `180305`); each is a real but different
person inside a group/collage photo, so they stay ambiguous rather than being forced into the host.
599 has 2,366 faces / 2,285 photos; 620 587 / 546; 1709 758 / 724; 600 1,100 / 1,090; 602 695 / 675.

Gate: designsystem 133, data 484, people 69, search 97 = **783 tests, 0 failures**; assembly green.

# Historical v15 grouping build (superseded)

Pixel 9 ran `app-debug-people-v15-splitfix-2026-11-25.apk`/v15 strong build; superseded by the
consolidated schema-12 build. The v15 pass attached 99 strong faces and exposed the asymmetric
Split regression that the consolidated build fixes.

# Historical Not-a-face build (superseded)

Pixel 9 ran `app-debug-not-a-face-2026-11-25.apk`, SHA-256
`99af96b9cb45fc618fec00783d19a6207b1cf558c53883ff79ec5dfc64ec4bc7`, 215,940,730 bytes, installed
at 03:49:09 and superseded by v15. It removed 1715's four artwork faces and 1716's nine idol faces:
205 people / 202 visible, 13 Not-a-face, 0 anchored, 0 empty unnamed, 0 orphan.

# Historical v14 grouping build (superseded)

`app-debug-people-v14-2026-11-25.apk`, SHA-256
`81369d70b145a3ad418263bf04f2516a3c79f8cada00d9fd1ca638478c49d7da`, 215,940,730 bytes,
installed at 03:20:52 and superseded at 03:49. It carried the same v14 grouping before the
Not-a-face correction; audit at that point was 207 persons / 204 visible, including 1715/1716.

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

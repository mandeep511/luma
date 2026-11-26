# Current installed Gallery artifact

Pixel 9 runs the durable-maintenance build in the normal Gallery debug package. SHA-256
`e6d48d9d913e4fc044bf516d4cf085a9a34f03d1dcae50e1ee9a2edf2c820e52`, 216,480,786 bytes, installed
26 November 2026 at 22:30:43 IST and hash-verified. It keeps the owner's launcher artwork, schema
12, the Explore Spaces sheet, and the generation-level People changes below.

The v20 generation completed **under the foreground worker while Instagram was in the foreground**:
the plan published on 17,326 faces, the person-level pass attached **368**, the marker was written
last, and the notification/service cleared on their own. The catalog is now:

| Measure | Result |
|---|---|
| People | 398 total / 395 visible |
| Faces | 17,326 |
| Ambiguous | 3,503 (2,260 current-vector) |
| Not-a-face | 65 |
| Empty unnamed | 0 |
| Anchored cluster ids | 0 |
| Orphan clusters | 0 |
| Unowned two-photo clusters | 166 (9 printed clusters removed) |
| 1852 / 2022 | 4 / 4 and 3 / 3, cannot-link both ways |

`PeopleMaintenanceWorker` is a long-running foreground worker (six-hour periodic revisit plus one
attempt per process start) with a silent "Refreshing people" notification only when work is due.
The marker is written after the person-level pass, so an interrupted generation is retried.

The 175-pair visual pass at 17,326 faces removed 35 printed/drawn faces on 13 media (cartoons, ad
banner, merit poster, Aadhaar IDs, invitation cards, memorial portraits, unowned banner heads),
dropping the pair count to 166. Printed faces that carry a real attendee's person id were kept —
their identity link is correct. The 28 remaining `>= .68` candidates were opened as a contact
sheet; every one is a second face on a group photo that already contains the person, or
single-support evidence below the reviewed .85 anchor.

The earlier v18 audit remains below as provenance. It grew the catalog from 12,346 to 17,141 faces,
raised the capacity to 20,000 and generation v18, and its marker is complete on **17,141** faces:

| Measure | Result |
|---|---|
| People | 391 total / 388 visible |
| Faces | 17,141 |
| Ambiguous | 3,474 (2,235 current-vector, visible) |
| Not-a-face | 30 |
| Empty unnamed | 0 |
| Anchored cluster ids | 0 |
| Orphan clusters | 0 |
| Unowned two-photo clusters | 173, best match to any person **.454** |
| 1852 / 2022 | 4 / 4 and 3 / 3 faces, cannot-link both ways |

Every full generation now ends with the person-level exact pass, so a capped cluster plan cannot
leave overwhelming evidence in Review. The v18 run's plan stopped at its 8M comparison cap
(`review=3,798`, `strong=138`, `strongCapped=true`); the in-generation pass then attached **186**
faces, including nine checked by eye as genuine misses of the correct person:
`182260` .962, `188789` .948, `188794` .936, `183832` .918, `187534` .910, `182322` .899,
`182491` .894, `193998` .861, `194376` .855.

The reviewed "very strong anchor" band is opt-in for the person-level pass only: best >= .85, two
supporting photos at >= .55, lead >= .15, and the existing same-photo, duplicate and cannot-link
guards. It exists because a different outfit or trip pulls the rest of a large identity below the
strict .62 support edge (the red-beanie snow photos of 599, Harleen's mirror selfie).

The 33 remaining strong candidates are all explained: 16 have the person already on that photo
(duplicate detection or a different person in a group/collage), 10 are second faces on a photo
whose first face attached in the same pass, and 7 fall below the support/anchor evidence. The
source now repeats the person-level pass until it stops moving (generation v19) to converge those
10; v19 is unit-tested (114 people tests, 0 failures) but the phone disconnected before its device
run, so v18 remains the installed artifact.

Gate for the v18 tree: designsystem, data, people and search tests green (People suite 114 tests,
0 failures) and `:app:assembleDebug` green.

# Historical consolidated build (superseded)

Pixel 9 ran the consolidated schema-12 main build, SHA-256
`7a230da2f82cecb75d0f2e27da0b4b0df3199e85e648447a1c288e5e9e838ce9`, 211,199,386 bytes, installed
25 November 2026 at 20:23:03 IST. It carried v15 on 12,219 faces, 280 people / 277 visible, 13
Not-a-face, and the symmetric Split fix. Superseded by the v18 build above.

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

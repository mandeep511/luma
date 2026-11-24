# Current installed Gallery artifact

Pixel 9 runs the v15 People strong-attachment build in the normal Gallery debug package. SHA-256
`66a220412093c90a09ca500ece58299e102b2cbddc5996c83352a3356d0652b1`, 206,888,957 bytes, installed
before the v15 plan at 04:43 IST and hash-verified. The v15 marker is complete on **11,290** faces.
The strong pass attached **99** faces while the main plan remained capped at 8M; the post-pass
reconciliation merged three duplicates. Totals: **237 people / 233 visible, 2,436 ambiguous, 13
Not-a-face, 0 anchored, 0 orphan**, and **one empty unnamed person**.

That empty person is a **known regression**: the manual 1852/2022 split only protected moved faces
against the old person, so v15 reabsorbed the older woman into 2022 and left 1852 empty. The source
now writes CANNOT_LINK in both directions and has a debug `MOVE_FACE` action. The fix is built as
`bcd1574886df8db7cb794c00087a17c3337147954f76ed0bd76d752ec4f5f09a`, 208,889,356 bytes, with
core:data 459 tests and assembly green, but the phone disconnected before install. The pending
device step is: install that APK, move faces 179686,179696,179702 to person 1852, then re-audit
(expected 1852 3/3 and 2022 3/3, cannot-link both ways).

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

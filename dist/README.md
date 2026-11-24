# Current installed Gallery artifact

Pixel 9 runs `app-debug-main-indexing-details-2026-11-25.apk` in the normal Gallery debug package.
SHA-256 `aa8d9da418283459a917c1d085001c5cf64b9cbd1cd0a6e05bad6afffc9f3a14`.
Size 214,121,502 bytes. Installed 25 November 2026 around 01:12 IST. The on-device hash matches.
Includes People v13, the background publication and scheduling fixes, and immediate photo details.
See the [verification ledger](../docs/development/verification-ledger.md) for coverage and limits.

# Historical standalone v13 artifact

`app-debug-main-people-v13-2026-11-22.apk` from main `ffa5966` + `fbc3bf4`.

- SHA-256 `c5a9fdda85e5979c82a58bc5edbc791810d019ddc727f9d05ba1803a265844fd`; 212,143,414 bytes.
- Gate: designsystem 117, data 443, people 64, search 97 = 721 tests, 0 failures; assembly passed.
- Evidence: 718->599 recovery 78/116 (was 23), 0 identity conflicts, mixed cohorts unchanged,
  deterministic replay. Surface fixes: review-reachable two-photo clusters, honest one-photo
  ungrouping, empty unnamed person prune, anchored clusters detached.
- Not installed: the phone dropped off USB during install. Do not treat as device evidence.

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

# Current installed Gallery artifact

Pixel 9 runs `app-debug-main-people-v12-2026-11-22.apk` from main `18b8c43`.
SHA-256 `44f64f66a5a7156ee86fae580878159e4a164c1b080f1879e2131cd15824e553`.
Size 215,878,598 bytes. Installed 22 November 2026 at 14:54:41 IST.
The on-device hash matches. v12 catalog publication completed at 14:57:14 IST.
See the [verification ledger](../docs/development/verification-ledger.md) for replay and quality limits.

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

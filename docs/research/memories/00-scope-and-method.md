# Scope and method

[← index](README.md)

## Builds analysed

| App | Version | versionCode | SHA-256 (base APK) | Bytes | SDK |
|---|---|---|---|---|---|
| Google Photos `com.google.android.apps.photos` | 8.0.0.1011730683 | 52642450 | `4f9d0cda3651a81b34c3e2d770947a1c515c276c232d0e3180d3b19d00ca6889` | 74,846,184 | minSdk 32 / target 37 |
| Snapchat `com.snapchat.android` | 14.31.0.56 | 325772 | `bde38fa60c375f5cdc9f8e7e22b662c75e174afcac58571e5d95b4b5a5df45c9` | 108,185,408 | minSdk 23 / target 36 |

## Local APK paths (no device needed)

Everything is under `validation/` (git-ignored), relative to the repository root.

| App | Path | Note |
|---|---|---|
| Photos | `validation/apks-2026-11-13/google-photos/base.apk` | analysed build |
| Photos splits | `.../google-photos/split_config.{arm64_v8a,en,xxhdpi}.apk` | not analysed |
| Snapchat | `validation/apks-2026-11-13/snapchat/base.apk` | analysed build |
| Snapchat splits | `.../snapchat/split_config.{arm64_v8a,en,xxhdpi}.apk`, `split_edgetpu*.apk`, `split_hexagon_v66_skel.apk`, `split_tnn*.apk`, `split_native_specs_crypto_lib*.apk` | presence only; no claim Memories uses them |
| Hashes | `validation/apks-2026-11-13/identity.json` | package, version, bytes, SHA-256 for every file |

Earlier pulls of the same two builds live in `validation/memories-re-20261113/{photos,snapchat}/` with the derived inventories listed below.

### Split APKs recorded in `identity.json`

| App | File | Bytes | SHA-256 |
|---|---|---|---|
| Photos | `split_config.arm64_v8a.apk` | 85,742,624 | `792e50109f29c0a5153969ba50eb9edff8f82dce7569b21a9e56158bcb71b33c` |
| Photos | `split_config.en.apk` | 1,118,418 | `4737f65f7a66a954efa8da19830b681dc324251847d98341c5a3428aec6101ac` |
| Photos | `split_config.xxhdpi.apk` | 816,742 | `04df6cf28e328d6075f6ad7156c5ac6390d6d0790ae2810ea3aadc15c5147a08` |
| Snapchat | `split_config.arm64_v8a.apk` | 97,966,088 | `58f2348cf821889f255fbc70456a490895d7dd66d77c526e56cd733a04e60aee` |
| Snapchat | `split_config.en.apk` | 1,888,665 | `911b9b6296a7a97664aac403a64f0c3c7fe91743c55470a612c1c948bfb21319` |
| Snapchat | `split_config.xxhdpi.apk` | 2,129,578 | `0182a6ce04f9924c7fa9121051834d184c3cdade1821184c68f6f6222599e4d2` |
| Snapchat | `split_edgetpu.apk` | 12,721 | `8ddfd21426b05f8635769c928257e93d9976415646d7793202fb0e0d3369f76a` |
| Snapchat | `split_edgetpu.config.arm64_v8a.apk` | 5,161,389 | `9c0fde86b0d91aea7df1b25e0d5379ccdbfcafaf86ad73fcaff77df7159d0b9c` |
| Snapchat | `split_hexagon_v66_skel.apk` | 659,905 | `52ba599353e04f11ac2fe63d47f34a7df06f57b1b541357d34ca7370bb8f6b77` |
| Snapchat | `split_native_specs_crypto_lib.apk` | 82,551 | `622a6a3c033cd5619cb110bc870c7cf94c92d7cdfef97c37acc6a7856c16dcbb` |
| Snapchat | `split_native_specs_crypto_lib.config.arm64_v8a.apk` | 1,896,875 | `ea6de90173d4f4960bd89ada27e79911226e3459ad869920eb1498d7083a23cd` |
| Snapchat | `split_tnn.apk` | 12,721 | `435e857cbe07f77d679f0444fb1eb4d0c3e51f64a36b9687c8d0099bd38466a7` |
| Snapchat | `split_tnn.config.arm64_v8a.apk` | 2,851,234 | `7f9959294ba01c7330f78ec34778d8a05638b6c7f174a1028faf11711ec70879` |

None of the splits were decompiled; the accelerator splits are recorded only so a later agent does not mistake their presence for Memories using them.

### Derived inventories

These files live in `validation/memories-re-20261113/{photos,snapchat}/`.

| File | Content |
|---|---|
| `identity.json` | installed package identity and pulled paths |
| `inventory.json` | ZIP member list |
| `feature-classes-exact.json` | exact class descriptors from raw DEX class defs |
| `selected-dex-methods.json` | encoded methods (name, descriptor, code offset, owning dex) |
| `feature-strings.json` | printable-string seed list; values may keep a leading DEX length byte and are cut at the first newline — use `dexstrings`-style extraction for multi-line SQL |
| `provider-query.json`, `provider-class.json` | REA envelopes for `MemoriesContentProvider` |
| `rea-memories-classes.json`, `rea-package.json` | REA class listings |
| `focused-jadx/*.json` | focused-JADX request/response envelopes (see limits) |

## Tools actually used

| Tool | Version / path | Used for |
|---|---|---|
| jadx CLI | 1.5.6, `%TEMP%\gphotos-teardown\jadx\bin\jadx.bat` (Java 13 on PATH) | `--single-class` decompiles; ~20 s per class on Photos, slower on Snapchat |
| REA 6.9.0 + JADX MCP 0.7.1 | envelopes in `validation/memories-re-20261113/` | the `MemoriesContentProvider.hu` body and class summaries; JAR SHA-256 `6e5eacf500b64292bfb73c49797c1958f6ee44646e43e868039ae7feb573ff75` |
| `dexstrings` (this study) | ~40-line Node DEX header/string-table reader, `%TEMP%\memdex\dexstrings.js` | full multi-line SQL and prompt literals |
| `dexxref` (this study) | same reader + method `code_item` opcode scan (`const-string` 0x1a / `const-string/jumbo` 0x1b) | string literal → owning class + method (`%TEMP%\memdex\dexxref.js`) |
| `dexclasses` (this study) | class_def + method_ids dump | greppable class lists, 73,895 Photos / 89,592 Snapchat descriptors |
| apktool | `C:\Windows\apktool.bat` | available; not needed (jadx + raw DEX sufficed) |

Tooling memory: Photos loads 70,586 jadx classes at 1536 MiB and decompiles a single class in ~20 s. Snapchat reaches 86,133 classes; loading needs ~2 GB and single-class decompiles are noticeably slower. Only focused class lists were decompiled — no full-app source export was performed. These numbers are tooling memory, not app runtime memory.

`ml/experiments/memories_re_20261113/focused_jadx.py` is an experimental helper, not a validated fast path; a Snapchat method request previously stalled. Prefer the CLI batch pattern above, and read the response error/status before promoting an inventory observation to a behavioural claim.

## Recovery status

| Layer | Status | Label |
|---|---|---|
| Photos SQL schema (13 memories tables, all columns, indices, migrations) | recovered in full as literals | D |
| Photos eligibility predicate (hidden date refcount, disabled creation, shareable/souvenir, remote state) | recovered in query-builder body + literals | D |
| Photos read-state resume SQL | recovered (`ranking > ifnull(view_state_ranking, -1)`) | D |
| Photos on-device recap window rules (Friday→Sunday, 1st→month end, single day) | recovered from constructor invariants | D |
| Photos grid dedupe (one memory per day, one per month) | recovered from `GridHighlightsGrouper.a` | D |
| Photos render-type and story-type registries (80 / 62 entries with stable ints) | recovered from enums | D |
| Photos title-generation prompt (grounding rules, moment-summary schema) | literal recovered | D for text, I for which model runs it |
| Photos server-side candidate scoring, face model, trip/place detection | **not recovered** (server or native) | — |
| Snapchat flashback candidate index (`CameraRollCreationDateForFlashback`) | recovered schema + comments | D |
| Snapchat featured-story type ids (73 entries) | recovered from enum | D |
| Snapchat saved-Memories schema (entry/snap/MEO/sync/upload/order) | recovered in full | D |
| Snapchat friendship-flashback schema + validity window | recovered | D |
| Snapchat minimum-item thresholds, ranking, story selection | **not recovered** | — |
| Date-hiding worker internals, notification scheduling policy, trip clustering | not recovered | I only |

## Honesty rules for downstream use

- A table named in a `CREATE TABLE` literal is evidence of a schema. It is not evidence that every build migrates to it or that the feature is enabled for an account.
- Client flags such as `memories.trips_show` or `MEMORIES_ANDROID_ENABLE_CLIENT_GENERATED_FEATURED_STORIES` are inventory, not enablement.
- Feb 29, DST and capture-zone handling were **not** found in either APK's memories code; do not attribute a policy to them.
- No proprietary prompt text, template, font, artwork or music may be copied into Luma.

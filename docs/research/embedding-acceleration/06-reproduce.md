# Reproduce

Commands that produced the evidence in `03-measurements.md`. Anything not listed here was not
measured by a script and should not be cited as if it were.

## Build and install

One Gradle invocation at a time on the shared host.

```powershell
cd app
.\gradlew.bat --no-daemon --max-workers=2 --console=plain `
  :core:ml-scheduler:test :core:ml:testDebugUnitTest `
  :core:data:testDebugUnitTest :feature:search:testDebugUnitTest :app:compileDebugKotlin
.\gradlew.bat --no-daemon --max-workers=2 --console=plain :app:assembleDebug
```

Strip to arm64, zipalign, debug-sign, then `adb install -r`. **Never** `pm clear`, never uninstall:
the catalog and vector corpus are the user's library.

Record identity before and after every run; if it changes mid-run the run is void:

```powershell
$adb = "C:\Projects\android-stuff\gallery-app\.toolchain\android-sdk\platform-tools\adb.exe"
& $adb shell dumpsys package app.luma.gallery.debug | Select-String 'lastUpdateTime'
& $adb shell sha256sum /data/app/*/app.luma.gallery.debug-*/base.apk
```

## Space control (debug broadcasts, `:ml` process)

| Action | Effect |
|---|---|
| `app.luma.debug.SPACE_STATE` | Log the authoritative record: state, active/target marker, batches, rows, store |
| `app.luma.debug.SPACE_MIGRATE --es target gpu` | Begin a rebuild into the GPU space; persists `Rebuilding` first |
| `app.luma.debug.SPACE_COMPLETE` | Publish the drained space in one write |
| `app.luma.debug.SPACE_UNDO` | Return to the previous space; writes no vectors, deletes nothing |
| `app.luma.debug.SPACE_DROP_OLD` | **The only path that deletes** old-space rows |

```powershell
& $adb shell am broadcast -a app.luma.debug.SPACE_STATE -p app.luma.gallery.debug
```

## Search and indexing probes

| Action | Use |
|---|---|
| `app.luma.debug.SEARCH_PROBE --es q "<query>"` | Runs the query outside the UI deadline; writes `files/search-probe/probe-*.txt` |
| `app.luma.debug.INDEX_STATE` | Indexer phase and counters |
| `app.luma.debug.INDEX_PLAN` | Re-plan work |
| `app.luma.debug.FINISH_NOW` | User-initiated foreground index pass |
| `app.luma.debug.SET_AI --ez enabled <bool>` | AI understanding on/off |

Log tags worth capturing: `LumaSpace`, `LumaSearch`, `LumaIndex`, `LumaBackend`. `LumaIndex` also
carries the `perf bulk` per-stage lines.

```powershell
& $adb logcat -c
& $adb logcat -d | Select-String 'LumaSpace|LumaSearch|LumaIndex'
```

## Host-side comparison harness

No device needed once the dumps exist. Work from `acceleration-audit\ml\acceleration`.

```powershell
python -m bakeoff.embedding_diff --a "reports\viability\space-dump-cpu.json" `
  --b "reports\viability\space-dump-gpu.json" --json "reports\viability\diff.json"

python -m bakeoff.cli retrieval --cpu-images <cpu-images.json> --gpu-images <gpu-images.json> `
  --cpu-queries <cpu-queries.json> --gpu-queries <gpu-queries.json> `
  --dim full --out reports\viability\retrieval

python -m bakeoff.relevance --labels ..\..\relevance-labels.json `
  --dump cpu=reports\viability\space-dump-cpu.json --k 5
```

- `embedding_diff` answers **do two spaces agree** (migration gate).
- `relevance` answers **does a space retrieve the right photo** (needs human labels; the label file
  is deliberately empty until someone labels it — with no labels it reports `nan`, not `0.000`).
- CPU per-stage logs: `python tools\cpu-bench\summarize.py <log>`.

CPU tests: `python -m pytest tests -q` (56 tests).

## Rules that change the outcome

| Rule | Why |
|---|---|
| **Screen off** for a drain | The governor refuses bulk above thermal forecast `0.85`; screen-on with no bulk window refuses C3 outright. A drain that "never starts" is usually this |
| Cool the phone before measuring | `headroom 0.87–0.89` blocks all non-C0 work; a whole session once produced zero measurements because of it |
| Charging, battery ≥ 20 % | Enforced by policy, not advisory |
| Never compare unlike run shapes | Vision-only, text-only, both-encoders, fp16 and FP32 have different peaks; the folder's history contains several comparisons that were wrong for exactly this reason |
| One device owner | A second `install -r` mid-run invalidates everything and can kill a bake-off |

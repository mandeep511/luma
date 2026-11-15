# Windows build and validation guide

This is a portable setup guide with a clearly labeled historical host inventory. **Implementation is
active again as of 11 November 2026; the first device-qualified pass ran on a Pixel 11 Pro (API 37)
and is recorded in [the session record](session-2026-11-11.md).** Use the commands below for the
current bounded task, one Gradle invocation at a time.

## Checkout and environment

The Gradle checkout is the directory containing `gradlew.bat`, `settings.gradle.kts`, `AGENTS.md` and the application module `app/`. Its parent holds local SDK/cache/validation/archive material and is not the Gradle root; see the historical inventory below for this host’s exact checkout path.

Use JDK 21. Studio's bundled JBR is sufficient; replacing the global Java installation or reinstalling the global SDK is unnecessary. The historical shell inherited Java 13 and an older ADB on PATH, so use explicit tool paths or a session-local environment. Adapt paths on another host; keep `local.properties` and caches local.

From the checkout root, the existing helper configures this PowerShell session only:

```powershell
. .\tools\android-env.ps1
```

It expects the workspace-local SDK's ADB and emulator to exist and uses the global SDK only to resolve existing AVD images. If you need build-only setup without those emulator prerequisites, configure the session explicitly (adjust the JBR path):

```powershell
$galleryCheckout = (Get-Location).Path
$galleryWorkspace = Split-Path $galleryCheckout -Parent
$env:JAVA_HOME = Join-Path $env:ProgramFiles 'Android\Android Studio\jbr'
$env:ANDROID_HOME = Join-Path $galleryWorkspace '.toolchain\android-sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:GRADLE_USER_HOME = Join-Path $galleryWorkspace '.gradle-local'
$env:PATH = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:ANDROID_HOME\emulator;$env:PATH"
# local.properties must select this SDK with sdk.dir using a valid escaped path.
```

Read-only preparation: inspect `local.properties`, `gradle/libs.versions.toml`, the helper and tool paths before deciding anything is missing. Check executable versions only when that execution is in scope. Do not install more dependencies merely because inherited PATH points elsewhere.

## Build discipline

Default to `--no-daemon --max-workers=2 --console=plain`. Keep one Gradle invocation active and choose the affected task scope from the current handoff. These broader gates are examples for a deliberately frozen integration batch, not instructions to run them during documentation work:

```powershell
.\gradlew.bat assembleDebug --no-daemon --max-workers=2 --console=plain
.\gradlew.bat testDebugUnitTest test --no-daemon --max-workers=2 --console=plain
.\gradlew.bat :app:lintDebug --no-daemon --max-workers=2 --console=plain
```

Preserve command, source snapshot, exit code, logs and scoped XML counts. Distinguish compilation, tests, lint, APK packaging, visual/runtime behavior and physical performance. Format only the owned changed Kotlin subset using ktfmt/scoped Spotless. Unrestricted `spotlessApply` would rewrite unrelated saved work and is inappropriate for this dirty baseline. Existing prototype edits have the separate guard `node tools/perf-lint/check_prototypes.mjs [dir]`.

Unit-test temp files stay out of the machine-wide temp root. The convention plugins set each test JVM's `java.io.tmpdir` to a short per-module directory (`%LOCALAPPDATA%/lt/<module-tag>`, falling back to the JVM temp root) and clear it before and after each test task, so repeated runs cannot accumulate. It is short on purpose: Robolectric's sandbox plus `databases/` under a module `build/` path exceeded Windows' 260-character `MAX_PATH` and surfaced as SQLite error 14. Model tests must not size a fixture from the shipped catalog (`RandomAccessFile.setLength` allocates real clusters); use `TestFs` in `core/ml` and inject the artifact. Historical leaks from before 14 November 2026 are removed with `pwsh tools/clean-test-temp.ps1` (dry run) / `-Apply`; the 14 November cleanup reclaimed 44.8 GB of `models*`, `acceleration*`, `vec*`, `face-results*`, `npu-libs*` and `tflite-meta*` directories.

On this Codex host, the checkout is outside the writable visualization root, so writes and some execution may require the tool's `require_escalated` approval path. That is a session access restriction, not an Android requirement or a rule for every host. Honor established user authorization; do not ask again merely because an older checkpoint describes an earlier permission prompt.

## Historical host inventory — checked 10 October 2026

These versions describe the restored environment; they are not a latest-version recommendation and were not revalidated on 10 November. Current portable scope and evidence are recorded in [verification-ledger.md](verification-ledger.md); old host logs/checkpoint reports are not required.

| Component | Recorded location/version |
|---|---|
| Checkout root | `C:/Projects/android-stuff/gallery-app/app` (parent workspace: `C:/Projects/android-stuff/gallery-app`) |
| Studio / build JDK | `C:/Program Files/Android/Android Studio`; bundled `jbr`, Java 21.0.5 |
| Wrapper | Repository `gradlew.bat`, Gradle 9.8.1 |
| Build SDK | Parent workspace `.toolchain/android-sdk`; platform 37 revision 2; build-tools 36.0.0 and 37.0.0 |
| Gradle cache | Parent workspace `.gradle-local` |
| Local ADB | `.toolchain/android-sdk/platform-tools/adb.exe`, 37.0.1, relative to parent workspace |
| Local emulator | `.toolchain/android-sdk/emulator/emulator.exe`, 37.2.12, relative to parent workspace |
| Global image SDK | `C:/Users/klinu/AppData/Local/Android/Sdk` |
| Inherited PATH pitfalls | Java 13.0.2; `C:/ADB/platform-tools/adb.exe` 34.0.4 |
| Command-line SDK manager | Expected SDK layout: `cmdline-tools/<version-or-latest>/bin/sdkmanager.bat`; installation/location is not established by the saved inventory or this documentation pass. Use an existing verified path if needed; do not assume it is on PATH. |

SDK archives were historically checksum-verified against Google's repository manifest. No global SDK/Studio replacement is required by that evidence.

## Emulator and device work, when authorized

`Medium_Phone` was API 36 x86_64; `Medium_Phone_API_36` actually referred to API 29. Inspect configuration/guest API instead of trusting a name. WHPX was usable. The registered global AVD hit a lock-file access failure, so testing used an ignored workspace-local clone while preserving the global AVD:

```powershell
.\tools\android-emulator.ps1 -Avd Medium_Phone_Runtime -AvdHome .\.runtime\android\avd-home -TimeoutSeconds 240
```

The helper launches hidden, with software graphics, cold boot, no snapshots and read-only guest state. Read-only changes disappear after shutdown; restore synthetic test media only when needed. Use explicit ADB and serial:

```powershell
$galleryAdb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
& $galleryAdb -s emulator-5556 shell getprop ro.build.version.sdk
& $galleryAdb -s emulator-5556 install -r .\app\build\outputs\apk\debug\app-debug.apk
& $galleryAdb -s emulator-5556 shell am start -W -n app.luma.gallery.debug/app.luma.app.MainActivity
# When ending the task, stop only the task-owned emulator:
& $galleryAdb -s emulator-5556 emu kill
```

Record relevant pending work and verified outcomes in the maintained state/ledger, then stop task-owned emulator/build processes as authorized so their memory is released. Preserve the local AVD clone when it remains useful; stale logs may be removed under the cleanup policy. Never stop unrelated Java processes or the user's phone. Prior functional evidence is summarized in the [verification ledger](verification-ledger.md); it does not establish current feature completion.

A physical Pixel 9 is optional for current documentation and deferred for implementation until device work is authorized/available; the user allowed continuation without it. Emulator checks cover startup, permissions, functional flows and layout. Frame timing, memory budgets, baseline profiles, GPU/NPU latency and thermal claims require a physical device and benchmark build. Do not repeat a connection/ADB permission request already answered in the session; an actual OS authorization dialog may still require the user's action when encountered.

## APK scope and release limits

The latest delivered artifact's exact identity and evidence are in [project state](../project-state.md) and [verification ledger](verification-ledger.md). Its Android 10/API 29 minimum and four packaged ABIs describe debug packaging, not verified support for every feature/device. Native model runtimes have their own 64-bit ABI requirements; 32-bit APK installability does not establish on-device ML support. Model availability, consent, real download/load/inference and representative results need separate qualification.

Release keys/signing are not configured. A request for a final, multi-device APK produced a debug artifact with packaging checks; it did not establish a production release or broad compatibility. The pre-consolidation source baseline `591490c` also lacks significant tested working-tree integration, so preserve and curate that baseline before claiming a fresh clone reproduces the artifact.

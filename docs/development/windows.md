# Local Windows build and validation

The restored Git checkout is `C:/Projects/android-stuff/gallery-app/app`.
The original handoff archives, bundle and LFS objects remain in its parent.
Read `RESUME.md` for the integration checklist and `docs/spec.md` for product contracts.

## Build environment on this machine

- JDK 21.0.5: `C:/Program Files/Android/Android Studio/jbr`.
- Gradle 9.8.1: the repository wrapper, downloaded and verified by `--version`.
- Workspace SDK: `../.toolchain/android-sdk`; `local.properties` points there.
- Android platform 37.0 revision 2, build-tools 37.0.0; AGP also installs its default build-tools 36.0.0.
- Gradle cache: `../.gradle-local`. Nothing requires replacing the global Java installation or existing Android SDK.
- SDK archives were checked against SHA1 values from Google's official repository manifest. Installer-generated platform `package.xml` is present at its canonical SDK path.

Run from the restored checkout:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:GRADLE_USER_HOME = 'C:\Projects\android-stuff\gallery-app\.gradle-local'
.\gradlew.bat assembleDebug --console=plain --max-workers=4
.\gradlew.bat testDebugUnitTest test --console=plain --max-workers=4
.\gradlew.bat :app:lintDebug --console=plain --max-workers=4
.\gradlew.bat spotlessApply --console=plain --max-workers=4
node tools/perf-lint/check_prototypes.mjs design/explorations
```

One Gradle invocation at a time. Preserve compiler/test/lint output and report failures honestly.
On another machine, change the local Java/SDK/cache paths; keep machine-specific files out of Git.

## Emulator and phone

`Medium_Phone` maps to the installed Android 36 x86_64 image. The differently named
`Medium_Phone_API_36` entry actually maps to Android 29: do not infer API level from an AVD name.
WHPX hardware acceleration is available. Use the workspace-local emulator and
[`android-emulator.ps1`](../../tools/android-emulator.ps1) for hidden cold boots with
software graphics, no snapshot load/save and read-only guest state. On this host, the
registered global AVD cannot create its lock file (Windows error 5), so runtime testing
uses the workspace-local clone described in
[Android runtime validation](android-runtime-validation.md). The global AVD remains untouched.

For install and launch, use the debug application ID:

```powershell
adb -s emulator-5556 install -r .\app\build\outputs\apk\debug\app-debug.apk
adb -s emulator-5556 shell am start -W -n app.luma.gallery.debug/app.luma.app.MainActivity
```

Use an emulator for install/startup, permissions, functional flows and visual checks.
Use the Pixel 9 and the benchmark build for scroll/frame timing, memory, baseline profiles,
GPU/NPU latency and thermal behavior. An emulator pass does not establish those targets.
Enable USB debugging on the phone and accept the computer's authorization dialog.

## Restore checks already run

- Repository HEAD on import: `c1ecda3` (108 commits on main).
- `git lfs fsck`: passes; 142 LFS working-tree paths materialized.
- Prototype performance guard: 32 files, zero errors and warnings.
- Build and runtime status are tracked in the local integration log and
  [Android runtime validation](android-runtime-validation.md).

For remaining product/host seams, use the current `docs/features/*.md` TODO sections.

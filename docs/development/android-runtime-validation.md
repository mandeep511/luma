# Android runtime validation

Checked 10 October 2026 on the workspace-local emulator stack. JBR 21.0.5, ADB
37.0.1, and emulator 37.2.12 were used. The guest is Android 16 / API 36 at
1080 × 2400 and 420 dpi. Cold boot, software graphics, no snapshot load/save,
and read-only mode were used.

The registered `Medium_Phone` AVD failed to create its lock file outside the
workspace (`snapshot.lock.lock`, Windows error 5) with both emulator 37.2.12 and
the installed global 35.4.9. The global AVD was left untouched. A runtime copy of
its configuration and data was placed under the ignored `app/.runtime/android/`
directory, with snapshots omitted. Launch it with:

```powershell
.\tools\android-emulator.ps1 -Avd Medium_Phone_Runtime -AvdHome .\.runtime\android\avd-home -TimeoutSeconds 120
```

The workspace-local emulator booted and rendered the launcher. Build 13 installed
successfully (`app.luma.gallery.debug`; SHA-256
`75A6378C91A777749F3D2130E13E8954E6D03F708DBD0E1D1768FAB30D17B4AE`), but its
first launch crashed while `LumaApplication` initialized telemetry:
`IllegalStateException: telemetry: error.raised: duplicate name` in
`Registry.freeze()`. The app never reached onboarding, so permission flows,
navigation, search, folders, viewer, editor, People, Wardrobe, settings, privacy,
or rotation remain untested pending a corrected APK.

Visual and log evidence is in `../../../validation/android/`: the booted launcher
(`emulator-current.png`), the Android crash dialog (`app-start.png`), and the
build 13 AndroidRuntime stack (`app-crash-build13.log`). No performance claims
were assessed on this emulator.

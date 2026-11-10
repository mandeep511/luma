# Android environment on this Windows host

Checked 10 October 2026. The project checkout is `C:/Projects/android-stuff/gallery-app/app`.

| Component | Installed location and version |
| --- | --- |
| Android Studio | `C:/Program Files/Android/Android Studio`; build `243.24978.46.2431.13208083` (2024.3) |
| Build Java | Studio's `jbr`, Java 21.0.5 |
| Build SDK | `C:/Projects/android-stuff/gallery-app/.toolchain/android-sdk`; platform 37 revision 2, build-tools 36.0.0 and 37.0.0 |
| Updated emulator | Workspace SDK `emulator/emulator.exe`, 37.2.12 stable |
| Updated ADB | Workspace SDK `platform-tools/adb.exe`, 37.0.1 |
| Global image SDK | `C:/Users/klinu/AppData/Local/Android/Sdk` |
| Existing global tools | Emulator 35.4.9 and platform-tools 35.0.2 |
| ADB on inherited PATH | `C:/ADB/platform-tools/adb.exe`, 34.0.4 |
| Java on inherited PATH | AdoptOpenJDK 13.0.2; inherited `JAVA_HOME` also points to Java 13 |

The shell's default Java is too old for this build. Dot-source the helper to set Java,
SDK, Gradle cache and tool PATH for the current PowerShell session:

```powershell
. .\tools\android-env.ps1
java -version
adb version
```

This sets `JAVA_HOME`, `ANDROID_HOME`, `ANDROID_SDK_ROOT` and `GRADLE_USER_HOME`.
It does not modify Windows user or system environment settings. `local.properties`
continues to select the workspace SDK. Use one Gradle invocation at a time.

## Emulator

`Medium_Phone` is Android 36 x86_64. Its metadata points to
`C:/Users/klinu/.android/avd/Medium_Phone_2.avd`; the system image is in the global SDK.
`Medium_Phone_API_36` is actually Android 29. Check the guest API instead of trusting names.
Windows Hypervisor Platform (WHPX) is installed and usable.

```powershell
.\tools\android-emulator.ps1
# Default task device is emulator-5556. Always select it explicitly:
adb -s emulator-5556 shell getprop ro.build.version.sdk
adb -s emulator-5556 install -r .\app\build\outputs\apk\debug\app-debug.apk
adb -s emulator-5556 shell am start -W -n app.luma.gallery.debug/app.luma.app.MainActivity
adb -s emulator-5556 emu kill
```

The helper starts a hidden window, uses a cold boot, disables snapshot load/save,
uses software graphics and opens the AVD read-only. It temporarily gives the emulator
the global SDK environment so its existing image resolves correctly; builds keep the local SDK.
The old saved host-GPU snapshot rendered black on this host. A read-only session's guest
changes disappear when stopped, so reinstall and recreate test media after a restart.
If the registered AVD cannot create its lock file on this host, use the workspace-local
runtime clone documented in the retired Android runtime validation report; use [Windows setup](windows.md) and the [verification ledger](verification-ledger.md) for current setup and historical evidence:
`-Avd Medium_Phone_Runtime -AvdHome .\.runtime\android\avd-home`. This leaves the
global AVD unchanged. Logs are in `../validation/android`. The helper fails if its port is already occupied;
choose another even console port with `-Port` if required.

Use emulator checks for startup, permissions, navigation, operations and screenshots.
Use the physical Pixel 9 with a benchmark build for frame timing, memory, baseline profiles,
ML GPU/NPU latency and thermal behavior. Do not infer those targets from an emulator.

## Update provenance

Google's [stable Studio release page](https://developer.android.com/studio/releases?hl=en)
lists Rabbit 1, 2026.2.1. The existing Studio installation remains usable; its large IDE
update is available through Help > Check for updates or the official download page.
It is not necessary to replace Studio to run the wrapper build with its JBR.

Google's [emulator release notes](https://developer.android.com/studio/releases/emulator?hl=en)
list 37.2.12 stable (1 October 2026). Emulator and platform-tools were downloaded from
the [official repository manifest](https://dl.google.com/android/repository/repository2-3.xml)
stable channel and verified against its SHA1 checksums before workspace-local extraction:

| Archive | Manifest SHA1 |
| --- | --- |
| `emulator-windows_x64-16428233.zip` | `488ed747e82de7e9bb5247becd1ac043c7e5e85d` |
| `platform-tools_r37.0.1-win.zip` | `e03e78b1d80b396f1c3358e31251cb31740e1110` |

The manifest and downloaded archives are retained under `../validation/android`.
Global Studio, SDK, Java and AVD image contents were preserved.

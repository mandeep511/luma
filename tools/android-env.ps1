# Dot-source to configure this PowerShell session; no machine-wide environment changes.
param(
    [string]$JavaHome = 'C:\Program Files\Android\Android Studio\jbr',
    [string]$ImageSdk = "$env:LOCALAPPDATA\Android\Sdk"
)
$GalleryWorkspace = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$GallerySdk = Join-Path $GalleryWorkspace '.toolchain\android-sdk'
foreach ($required in @("$JavaHome\bin\java.exe", "$GallerySdk\platform-tools\adb.exe", "$GallerySdk\emulator\emulator.exe")) {
    if (-not (Test-Path -LiteralPath $required)) { throw "Missing Android tool: $required" }
}
$env:JAVA_HOME = $JavaHome
$env:ANDROID_HOME = $GallerySdk
$env:ANDROID_SDK_ROOT = $GallerySdk
$env:GRADLE_USER_HOME = Join-Path $GalleryWorkspace '.gradle-local'
$env:PATH = "$JavaHome\bin;$GallerySdk\platform-tools;$GallerySdk\emulator;$env:PATH"
$GalleryAdb = "$GallerySdk\platform-tools\adb.exe"
$GalleryEmulator = "$GallerySdk\emulator\emulator.exe"
$GalleryImageSdk = $ImageSdk

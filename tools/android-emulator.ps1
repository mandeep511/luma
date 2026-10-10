param(
    [string]$Avd = 'Medium_Phone',
    [int]$Port = 5556,
    [int]$TimeoutSeconds = 240,
    [string]$AvdHome = ''
)
. "$PSScriptRoot\android-env.ps1"
if ($Port -lt 5554 -or $Port -gt 5682 -or ($Port % 2) -ne 0) { throw 'Use an even emulator console port between 5554 and 5682.' }
$serial = "emulator-$Port"
$existing = & $GalleryAdb devices
if ($existing -match "^$serial\s+device") { throw "Device $serial already exists; choose another port." }
$logRoot = Join-Path $GalleryWorkspace 'validation\android'
New-Item -ItemType Directory -Path $logRoot -Force | Out-Null
# The existing AVD resolves its system image relative to the global SDK.
# Set the child environment temporarily while retaining the local build SDK for the caller.
$buildSdk = $env:ANDROID_HOME
$buildSdkRoot = $env:ANDROID_SDK_ROOT
$previousAvdHome = $env:ANDROID_AVD_HOME
$previousAndroidUserHome = $env:ANDROID_USER_HOME
$androidUserHome = Join-Path $env:USERPROFILE '.android'
$avdHomePath = if ([string]::IsNullOrWhiteSpace($AvdHome)) { Join-Path $androidUserHome 'avd' } else { [System.IO.Path]::GetFullPath($AvdHome) }
try {
    $env:ANDROID_HOME = $GalleryImageSdk
    $env:ANDROID_SDK_ROOT = $GalleryImageSdk
    $env:ANDROID_USER_HOME = $androidUserHome
    $env:ANDROID_AVD_HOME = $avdHomePath
    $process = Start-Process -FilePath $GalleryEmulator -ArgumentList @('-avd', $Avd, '-port', $Port, '-no-window', '-no-audio', '-no-snapshot', '-read-only', '-gpu', 'swiftshader') -WindowStyle Hidden -PassThru -RedirectStandardOutput "$logRoot\emulator-$Port.stdout.log" -RedirectStandardError "$logRoot\emulator-$Port.stderr.log"
} finally {
    $env:ANDROID_HOME = $buildSdk
    $env:ANDROID_SDK_ROOT = $buildSdkRoot
    $env:ANDROID_AVD_HOME = $previousAvdHome
    $env:ANDROID_USER_HOME = $previousAndroidUserHome
}
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
do {
    if ($process.HasExited) { throw "Emulator exited. Inspect $logRoot\emulator-$Port.stderr.log" }
    $boot = & $GalleryAdb -s $serial shell getprop sys.boot_completed 2>$null
    $bootText = if ($null -eq $boot) { '' } else { ([string]($boot -join "`n")).Trim() }
    if ($bootText -eq '1') {
        & $GalleryAdb -s $serial shell input keyevent KEYCODE_WAKEUP
        & $GalleryAdb -s $serial shell wm dismiss-keyguard
        Write-Output "Ready: $serial (API $(& $GalleryAdb -s $serial shell getprop ro.build.version.sdk))"
        return
    }
    $launchLogs = @("$logRoot\emulator-$Port.stdout.log", "$logRoot\emulator-$Port.stderr.log")
    if (Select-String -Path $launchLogs -Pattern 'Unexpected error while creating' -Quiet -ErrorAction SilentlyContinue) {
        Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue
        throw "Emulator could not create its AVD lock. Inspect $logRoot\emulator-$Port.stderr.log"
    }
    Start-Sleep -Seconds 2
} while ((Get-Date) -lt $deadline)
Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue
throw "Emulator $serial did not finish boot within $TimeoutSeconds seconds."

# Reclaim temp directories leaked by older JVM unit-test runs.
#
# Unit tests used to create `models*`, `acceleration*`, `vec*` and friends directly in the
# machine-wide %TEMP% and never delete them. Model fixtures sized themselves from the shipped
# catalog, so a single test could allocate 388 MB (RandomAccessFile.setLength allocates real
# clusters). The Gradle convention plugins now point every test JVM's java.io.tmpdir at
# `build/test-tmp`, so this script only exists to clean the historical backlog.
#
# Default is a dry run. Add -Apply to delete. Directories modified in the last -MinAgeHours hours are
# skipped so a run that is still in progress is never touched.
#
#   pwsh tools/clean-test-temp.ps1
#   pwsh tools/clean-test-temp.ps1 -Apply
[CmdletBinding()]
param(
    [string]$TempRoot = $env:TEMP,
    [int]$MinAgeHours = 1,
    [switch]$Apply
)

$ErrorActionPreference = 'Stop'
$testDir = '^(models|acceleration|vec|face-results|npu-libs|tflite-meta|npu-recovery|luma-tel|luma-secrets|luma-settings|luma-test)\d+$'
$cutoff = (Get-Date).AddHours(-$MinAgeHours)
$rows = foreach ($dir in Get-ChildItem -LiteralPath $TempRoot -Directory -ErrorAction SilentlyContinue) {
    if ($dir.Name -notmatch $testDir) { continue }
    if ($dir.LastWriteTime -gt $cutoff) { continue }
    $bytes = (Get-ChildItem -LiteralPath $dir.FullName -Recurse -File -Force -ErrorAction SilentlyContinue |
        Measure-Object -Property Length -Sum).Sum
    [pscustomobject]@{
        Name    = $dir.Name
        MB      = [math]::Round(($bytes / 1MB), 1)
        Modified = $dir.LastWriteTime
    }
}

if (-not $rows) {
    Write-Host "No leaked test directories older than $MinAgeHours h in $TempRoot."
    return
}

$totalMb = ($rows | Measure-Object -Property MB -Sum).Sum
Write-Host ("{0} test directories, {1:N1} GB ({2:N0} MB)" -f $rows.Count, ($totalMb / 1024), $totalMb)
$rows | Sort-Object MB -Descending | Select-Object -First 20 | Format-Table -AutoSize

if (-not $Apply) {
    Write-Host 'Dry run. Re-run with -Apply to delete.'
    return
}

$freed = 0.0
foreach ($row in $rows) {
    try {
        Remove-Item -LiteralPath (Join-Path $TempRoot $row.Name) -Recurse -Force -ErrorAction Stop
        $freed += $row.MB
    } catch {
        Write-Warning "kept $($row.Name): $($_.Exception.Message)"
    }
}
Write-Host ("Deleted {0:N1} GB from {1}" -f ($freed / 1024), $TempRoot)

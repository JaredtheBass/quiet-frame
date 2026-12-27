<#
.SYNOPSIS
  Undoes tools\setup.ps1: re-enables / reinstalls everything it switched off and restores Google TV home.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File tools\restore.ps1 -TvIp <tv-ip>
  powershell -ExecutionPolicy Bypass -File tools\restore.ps1 -TvIp <tv-ip> -UninstallQuietFrame
#>
param(
    [Parameter(Mandatory = $true)][string]$TvIp,
    [switch]$UninstallQuietFrame
)

. (Join-Path $PSScriptRoot 'common.ps1')
Connect-Tv $TvIp

$log = Get-ActionLog
$entries = @()
if (Test-Path $log) { $entries = @(Get-Content $log | Where-Object { $_.Trim() }) }
[array]::Reverse($entries)

# Always bring Google TV home back, even if the log is missing.
$always = @('disable com.google.android.tungsten.setupwraith', 'disable com.google.android.apps.tv.launcherx')
foreach ($e in ($entries + $always | Select-Object -Unique)) {
    $action, $name = $e -split '\s+', 2
    switch ($action) {
        'disable' { $r = AdbShell "pm enable $name"; Write-Host "  enable  $name : $r" }
        'remove'  { $r = AdbShell "cmd package install-existing $name"; Write-Host "  restore $name : $r" }
    }
}

$dreamFile = Join-Path $StateDir 'screensaver-before.txt'
if (Test-Path $dreamFile) {
    $prev = (Get-Content $dreamFile | Select-Object -First 1).Trim()
    if ($prev -and $prev -ne 'null') { AdbShell "settings put secure screensaver_components $prev" | Out-Null }
    else { AdbShell 'settings delete secure screensaver_components' | Out-Null }
    Write-Host "Screensaver restored."
}

if ($UninstallQuietFrame) {
    $r = TvAdb uninstall $Pkg
    Write-Host "Uninstall Quiet Frame: $r"
}

AdbShell 'am start -a android.intent.action.MAIN -c android.intent.category.HOME' | Out-Null
if (Test-Path $log) { Move-Item $log "$log.restored-$(Get-Date -Format yyyyMMdd-HHmmss)" }
Write-Host "Restored. If the TV asks which home app to use, pick 'Google TV Home'." -ForegroundColor Green

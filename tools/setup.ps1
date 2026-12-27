<#
.SYNOPSIS
  Installs Quiet Frame on an Android TV / Google TV (written for Sony BRAVIA) and strips the
  stock home screen down to inputs + art.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File tools\setup.ps1 -TvIp <tv-ip>
  powershell -ExecutionPolicy Bypass -File tools\setup.ps1 -TvIp <tv-ip> -RemoveStreamingApps -RemoveAssistant -RemoveCast

  Everything is reversible with tools\restore.ps1.
#>
param(
    [Parameter(Mandatory = $true)][string]$TvIp,
    [string]$Apk,
    [switch]$RemoveStreamingApps,
    [switch]$RemoveAssistant,
    [switch]$RemoveCast,
    [switch]$SkipDebloat,
    [switch]$WhatIf
)

. (Join-Path $PSScriptRoot 'common.ps1')

if (-not $Apk) {
    $root = Split-Path $PSScriptRoot -Parent
    $Apk = @(
        (Join-Path $root 'QuietFrame.apk'),
        (Join-Path $root 'app/build/outputs/apk/debug/app-debug.apk'),
        (Join-Path $root 'app/build/outputs/apk/release/app-release.apk')
    ) | Where-Object { Test-Path $_ } | Select-Object -First 1
}
if (-not $Apk -or -not (Test-Path $Apk)) {
    throw "Quiet Frame APK not found. Download QuietFrame.apk from the project's Releases page into this folder's parent, build it with tools/build.ps1, or pass -Apk <path>."
}

Connect-Tv $TvIp
$log = Get-ActionLog
Write-Host "Actions are logged to $log (used by restore.ps1)."

# --- 1. Back up the current package state -------------------------------------------------
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$installed = Get-InstalledPackages
$installed | Set-Content (Join-Path $StateDir "packages-before-$stamp.txt")
(Get-DisabledPackages) | Set-Content (Join-Path $StateDir "disabled-before-$stamp.txt")
$prevDream = AdbShell 'settings get secure screensaver_components'
if (-not (Test-Path (Join-Path $StateDir 'screensaver-before.txt'))) {
    $prevDream | Set-Content (Join-Path $StateDir 'screensaver-before.txt')
}
Write-Host "Found $($installed.Count) packages. Backup saved in tools\state."

# --- 2. Install Quiet Frame ----------------------------------------------------------------
Write-Host "Installing $Apk ..."
if (-not $WhatIf) {
    $r = TvAdb install -r -g $Apk
    if ($r -notmatch 'Success') { throw "Install failed: $r" }
}
Write-Host "Installed." -ForegroundColor Green

# Let splash + scheduled art mode appear over HDMI.
if (-not $WhatIf) {
    AdbShell "appops set $Pkg SYSTEM_ALERT_WINDOW allow" | Out-Null
    AdbShell "appops set $Pkg WRITE_SETTINGS allow" | Out-Null   # Android-brightness dimming
}

# Create the art folder so push-art.ps1 can copy into it.
if (-not $WhatIf) {
    AdbShell "monkey -p $Pkg -c android.intent.category.LEANBACK_LAUNCHER 1" | Out-Null
    Start-Sleep -Seconds 3
    AdbShell "mkdir -p /sdcard/Android/data/$Pkg/files/art" | Out-Null
}

# --- 3. Make it the home screen --------------------------------------------------------
if (-not $WhatIf) {
    $r = AdbShell "cmd package set-home-activity --user 0 $Pkg/.HomeActivity"
    Write-Host "Set home activity: $r"
}

# --- 4. Debloat -----------------------------------------------------------------------
if (-not $SkipDebloat) {
    $groups = @('core')
    if ($RemoveStreamingApps) { $groups += 'streaming' }
    if ($RemoveAssistant) { $groups += 'assistant' }
    if ($RemoveCast) { $groups += 'cast' }
    Write-Host "Debloating groups: $($groups -join ', ')"

    $lines = Get-Content (Join-Path $PSScriptRoot 'debloat.txt')
    foreach ($raw in $lines) {
        $line = ($raw -replace '#.*$', '').Trim()
        if (-not $line) { continue }
        $parts = $line -split '\s+'
        if ($parts.Count -lt 3) { continue }
        $group, $action, $name = $parts[0], $parts[1], $parts[2]
        if ($groups -notcontains $group) { continue }
        if ($installed -notcontains $name) { continue }
        if ($name -match $KeepPattern) {
            Write-Host "  KEEP    $name (needed by the TV)" -ForegroundColor Yellow
            continue
        }
        if ($WhatIf) { Write-Host "  would $action $name"; continue }
        switch ($action) {
            'disable' {
                $r = AdbShell "pm disable-user --user 0 $name"
                if ($r -match 'disabled') { Write-ActionLog "disable $name"; Write-Host "  disabled $name" }
                else { Write-Host "  FAILED  disable $name : $r" -ForegroundColor Red }
            }
            'remove' {
                $r = AdbShell "pm uninstall -k --user 0 $name"
                if ($r -match 'Success') { Write-ActionLog "remove $name"; Write-Host "  removed  $name" }
                else { Write-Host "  FAILED  remove $name : $r" -ForegroundColor Red }
            }
            default { Write-Host "  unknown action '$action' for $name" -ForegroundColor Yellow }
        }
    }
}

# --- 5. Screensaver ----------------------------------------------------------------------
if (-not $WhatIf) {
    AdbShell "settings put secure screensaver_enabled 1" | Out-Null
    AdbShell "settings put secure screensaver_components $Pkg/$Pkg.ArtDream" | Out-Null
    Write-Host "Screensaver set to Quiet Frame."
}

# --- 6. Go home ---------------------------------------------------------------------------
if (-not $WhatIf) { AdbShell 'am start -a android.intent.action.MAIN -c android.intent.category.HOME' | Out-Null }

Write-Host ""
Write-Host "Done. On the TV:" -ForegroundColor Green
Write-Host "  1. Settings > Network & Internet > Home network > IP control:"
Write-Host "       Authentication = 'Normal and Pre-Shared Key', set a Pre-Shared Key, Simple IP control = On."
Write-Host "  2. Home > 'Quiet Frame' tile > TV control: enter the same key, then 'Test connection'."
Write-Host "  3. Settings > System > Power & Energy: turn OFF 'Idle TV standby' so art mode can run all day."
Write-Host "  4. Optional: tools\push-art.ps1 -TvIp $TvIp -Folder <your images> -Splash <splash.jpg>"
Write-Host "To undo everything: tools\restore.ps1 -TvIp $TvIp"

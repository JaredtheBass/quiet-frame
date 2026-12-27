<#
.SYNOPSIS
  Reinstalls a freshly built QuietFrame.apk on the TV, keeping its settings and art.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File tools\update.ps1 -TvIp <tv-ip>
#>
param(
    [Parameter(Mandatory = $true)][string]$TvIp,
    [string]$Apk = (Join-Path (Split-Path $PSScriptRoot -Parent) 'QuietFrame.apk')
)

. (Join-Path $PSScriptRoot 'common.ps1')
if (-not (Test-Path $Apk)) { throw "APK not found at $Apk. Run tools\build.ps1 first." }
Connect-Tv $TvIp
$r = TvAdb install -r -g $Apk
if ($r -notmatch 'Success') { throw "Install failed: $r" }
AdbShell "appops set $Pkg SYSTEM_ALERT_WINDOW allow" | Out-Null
AdbShell "appops set $Pkg WRITE_SETTINGS allow" | Out-Null
AdbShell 'am start -a android.intent.action.MAIN -c android.intent.category.HOME' | Out-Null
Write-Host "Updated Quiet Frame on the TV." -ForegroundColor Green

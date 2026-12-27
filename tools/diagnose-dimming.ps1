<#
.SYNOPSIS
  Checks, from your PC, why art mode can't change the TV's backlight. Prints a report and
  saves it to tools\state\dimming-report.txt so you can paste it back.

  1. Talks to the TV's IP control API directly (same calls the app makes).
  2. Optionally flashes the backlight down for 5 seconds and back (-TryDim).
  3. Reads Quiet Frame's own settings and log from the TV over adb (if adb is available).

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File tools\diagnose-dimming.ps1 -TvIp <tv-ip> -Psk 1234 -TryDim
#>
param(
    [Parameter(Mandatory = $true)][string]$TvIp,
    [string]$Psk = '',
    [switch]$TryDim,
    [switch]$SkipAdb
)

. (Join-Path $PSScriptRoot 'common.ps1')
$report = New-Object System.Collections.Generic.List[string]
function Say([string]$s, [string]$color = 'Gray') { Write-Host $s -ForegroundColor $color; $report.Add($s) }

function Invoke-Bravia([string]$Service, [string]$Method, $Params = @(), [string]$Version = '1.0') {
    $body = @{ method = $Method; id = 1; params = @($Params); version = $Version } | ConvertTo-Json -Depth 8 -Compress
    if (@($Params).Count -eq 0) { $body = $body -replace '"params":(null|\{\})', '"params":[]' }
    $headers = @{}
    if ($Psk) { $headers['X-Auth-PSK'] = $Psk }
    try {
        $resp = Invoke-WebRequest -Uri "http://$TvIp/sony/$Service" -Method Post -Body $body -Headers $headers `
            -ContentType 'application/json; charset=UTF-8' -UseBasicParsing -TimeoutSec 6
        $json = $resp.Content | ConvertFrom-Json
    } catch {
        $code = $null
        try { $code = [int]$_.Exception.Response.StatusCode } catch { }
        if ($code -eq 403) { return @{ error = "HTTP 403 Forbidden (wrong or missing pre-shared key)" } }
        return @{ error = "$($_.Exception.Message)" }
    }
    if ($json.error) { return @{ error = "Sony error $($json.error[0]): $($json.error[1])" } }
    return @{ result = $json.result }
}

Say "Quiet Frame dimming check — $(Get-Date)" 'Cyan'
Say "TV: $TvIp   key given: $(if ($Psk) { 'yes' } else { 'NO (writes will fail)' })"
Say ""

# 1. Reachability (no auth needed)
$r = Invoke-Bravia 'system' 'getPowerStatus'
if ($r.error) {
    Say "[FAIL] IP control not reachable: $($r.error)" 'Red'
    Say "       On the TV: Settings > Network & Internet > Home network > IP control > Authentication" 'Red'
    Say "       = 'Normal and Pre-Shared Key'. Also check the IP address." 'Red'
} else {
    Say "[ OK ] IP control reachable, power: $($r.result[0].status)" 'Green'
}

# 2. Picture settings available right now
$r = Invoke-Bravia 'video' 'getPictureQualitySettings' @(@{ target = '' })
if ($r.error) {
    Say "[FAIL] getPictureQualitySettings: $($r.error)" 'Red'
} else {
    $items = @($r.result[0])
    Say "[ OK ] Picture settings the TV exposes (for whatever is on screen now):" 'Green'
    foreach ($it in $items) {
        $cand = @($it.candidate)
        $range = if ($cand.Count -gt 0 -and $cand[0].max -ne $null -and $cand[0].max -ne -1) { "range $($cand[0].min)-$($cand[0].max)" }
                 else { "values: " + (($cand | ForEach-Object { $_.value }) -join ', ') }
        Say ("       {0,-22} = {1,-12} available={2,-5} {3}" -f $it.target, $it.currentValue, $it.isAvailable, $range)
    }
    if (-not ($items | Where-Object { $_.target -eq 'brightness' })) {
        Say "[WARN] No 'brightness' entry. This TV build may not allow backlight control over IP." 'Yellow'
    }
}

# 3. Power saving
$r = Invoke-Bravia 'system' 'getPowerSavingMode'
if ($r.error) { Say "[WARN] getPowerSavingMode: $($r.error)" 'Yellow' }
else { Say "[ OK ] Power saving mode: $($r.result[0].mode)" 'Green' }

# 4. Write test (same value) and optional real dim
if ($Psk) {
    $cur = Invoke-Bravia 'video' 'getPictureQualitySettings' @(@{ target = 'brightness' })
    if (-not $cur.error) {
        $before = (@($cur.result[0]) | Where-Object { $_.target -eq 'brightness' } | Select-Object -First 1).currentValue
        $w = Invoke-Bravia 'video' 'setPictureQualitySettings' @(@{ settings = @(@{ target = 'brightness'; value = "$before" }) })
        if ($w.error) { Say "[FAIL] Writing brightness: $($w.error)" 'Red' }
        else { Say "[ OK ] Key accepted for writing (brightness rewritten as $before)" 'Green' }

        if ($TryDim -and -not $w.error) {
            Say "       Dimming to 2 for 5 seconds — watch the TV..."
            Invoke-Bravia 'video' 'setPictureQualitySettings' @(@{ settings = @(@{ target = 'brightness'; value = '2' }) }) | Out-Null
            Start-Sleep -Milliseconds 800
            $mid = (@((Invoke-Bravia 'video' 'getPictureQualitySettings' @(@{ target = 'brightness' })).result[0]) |
                Where-Object { $_.target -eq 'brightness' } | Select-Object -First 1).currentValue
            Start-Sleep -Seconds 4
            Invoke-Bravia 'video' 'setPictureQualitySettings' @(@{ settings = @(@{ target = 'brightness'; value = "$before" }) }) | Out-Null
            Say "       Reported during dim: $mid (restored to $before). Did the screen visibly dim? Note it when you reply."
        }
    } else {
        Say "[FAIL] Reading brightness: $($cur.error)" 'Red'
    }
} else {
    Say "[SKIP] Write test: re-run with -Psk <your key>" 'Yellow'
}

# 5. What the app on the TV sees
if (-not $SkipAdb) {
    Say ""
    try {
        Connect-Tv $TvIp
        $xml = AdbShell "run-as $Pkg cat shared_prefs/quietframe.xml"
        if ($xml -match '<map') {
            $pskSet = if ($xml -match 'name="psk">([^<]+)<') { "set ($($Matches[1].Length) chars)" } else { 'NOT SET' }
            $host_ = if ($xml -match 'name="tvHost">([^<]*)<') { $Matches[1] } else { '(auto)' }
            $art = if ($xml -match 'name="artBrightness" value="(-?\d+)"') { $Matches[1] } else { '6 (default)' }
            Say "App settings on TV: key $pskSet, TV IP '$host_', art backlight $art"
            if ($Psk -and $xml -match 'name="psk">([^<]+)<' -and $Matches[1] -ne $Psk) {
                Say "[FAIL] The key saved in the app doesn't match the -Psk you gave here." 'Red'
            }
        } else {
            Say "App settings: not saved yet (open Quiet Frame settings once). $xml"
        }
        $log = AdbShell 'logcat -d -t 400 -s QF/ArtPower:* QF/Bravia:*'
        $lines = @($log -split "`r?`n" | Where-Object { $_ -match 'QF/' } | Select-Object -Last 25)
        Say "Recent app log ($($lines.Count) lines):"
        foreach ($l in $lines) { Say "  $l" }
    } catch {
        Say "[SKIP] adb part: $($_.Exception.Message)" 'Yellow'
    }
}

$out = Join-Path $StateDir 'dimming-report.txt'
$report | Set-Content -Path $out -Encoding UTF8
Write-Host ""
Write-Host "Saved to $out — paste its contents back if dimming still doesn't work." -ForegroundColor Cyan

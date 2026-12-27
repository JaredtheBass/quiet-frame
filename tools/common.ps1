# Shared helpers for the Quiet Frame scripts. Dot-source this file.

$script:Pkg = 'com.quietframe.launcher'
$script:StateDir = Join-Path $PSScriptRoot 'state'
New-Item -ItemType Directory -Force -Path $script:StateDir | Out-Null

# Never disabled or removed, whatever debloat.txt says: the TV needs these.
$script:KeepPattern = '^(' + (@(
    'com\.sony\.dtv\.tvx',                # Sony TV app: HDMI / antenna playback
    'com\.sony\.dtv\.tvinput\..*',        # input services
    'com\.sony\.dtv\.hdmicecutil',
    'com\.sony\.dtv\.sonysystemservice',
    'com\.sony\.dtv\.settings.*',
    'com\.android\.tv\.settings',
    'com\.android\.systemui',
    'com\.android\.providers\..*',
    'com\.android\.packageinstaller',
    'com\.google\.android\.packageinstaller',
    'com\.google\.android\.permissioncontroller',
    'com\.google\.android\.gms',
    'com\.google\.android\.gsf',
    'com\.android\.vending',
    'com\.google\.android\.inputmethod\..*',
    'com\.google\.android\.tv\.remote\.service',
    'com\.google\.android\.webview',
    'com\.android\.webview',
    'com\.quietframe\.launcher'
) -join '|') + ')$'

function Find-Adb {
    $cmd = Get-Command adb.exe, adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { return $cmd.Source }
    $candidates = @(
        "$HOME/Library/Android/sdk/platform-tools/adb",
        "$HOME/Android/Sdk/platform-tools/adb",
        "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe",
        "$env:USERPROFILE\Android\Sdk\platform-tools\adb.exe",
        "$env:USERPROFILE\Android\platform-tools\adb.exe",
        "$env:USERPROFILE\platform-tools\adb.exe",
        "$env:USERPROFILE\Downloads\platform-tools\adb.exe",
        "C:\platform-tools\adb.exe",
        "C:\Android\platform-tools\adb.exe"
    )
    foreach ($c in $candidates) { if (Test-Path $c) { return $c } }
    throw "adb not found. Install Android Studio, or download 'SDK Platform-Tools' from developer.android.com/tools/releases/platform-tools (on Windows, unzip it to C:\platform-tools; on macOS/Linux, put adb on your PATH)."
}

function Connect-Tv([string]$TvIp) {
    $script:Adb = Find-Adb
    $script:Serial = if ($TvIp -match ':') { $TvIp } else { "${TvIp}:5555" }
    Write-Host "Connecting to $script:Serial ..."
    $ErrorActionPreference = 'Continue'
    & $script:Adb connect $script:Serial 2>&1 | ForEach-Object { "$_" } | Out-Host
    Write-Host "If the TV shows 'Allow USB debugging?', choose 'Always allow from this computer' and OK."
    for ($i = 0; $i -lt 45; $i++) {
        $state = (& $script:Adb -s $script:Serial get-state 2>&1 | ForEach-Object { "$_" } | Out-String).Trim()
        if ($state -eq 'device') { Write-Host "Connected." -ForegroundColor Green; return }
        if ($i -eq 15) { & $script:Adb connect $script:Serial 2>&1 | Out-Null }
        Start-Sleep -Seconds 1
    }
    throw "Couldn't connect to the TV ($state). On the TV: Settings > System > About > tap 'Build' 7 times, then Settings > System > Developer options > turn on 'USB debugging'. Check the IP under Settings > Network & Internet."
}

# Runs adb against the connected TV and returns its output as one string.
# (Simple function + $args so flags like -r pass straight through to adb.)
function TvAdb {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'   # adb writes progress to stderr; don't treat it as an error
    try {
        $out = & $script:Adb -s $script:Serial @args 2>&1 | ForEach-Object { "$_" } | Out-String
    } finally {
        $ErrorActionPreference = $prev
    }
    return $out.Trim()
}

function AdbShell([string]$Command) { return TvAdb shell $Command }

function Get-InstalledPackages {
    $list = AdbShell 'pm list packages'
    return @($list -split "`r?`n" | Where-Object { $_ -like 'package:*' } | ForEach-Object { $_.Substring(8).Trim() })
}

function Get-DisabledPackages {
    $list = AdbShell 'pm list packages -d'
    return @($list -split "`r?`n" | Where-Object { $_ -like 'package:*' } | ForEach-Object { $_.Substring(8).Trim() })
}

function Get-ActionLog {
    $safe = ($script:Serial -replace '[^0-9A-Za-z\.]', '_')
    return Join-Path $script:StateDir "actions-$safe.log"
}

function Write-ActionLog([string]$Line) {
    Add-Content -Path (Get-ActionLog) -Value $Line
}

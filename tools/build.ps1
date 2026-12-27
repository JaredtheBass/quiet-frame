<#
.SYNOPSIS
  Builds QuietFrame.apk. Needs the Android SDK (installed by Android Studio).
  Works in Windows PowerShell 5.1 and in PowerShell 7 (pwsh) on Windows, macOS and Linux.

  Gradle 8.14 runs on Java 17-24. If your default Java is newer (e.g. 25), this script looks
  for another JDK, and on Windows, if there isn't one, it downloads a portable Temurin JDK 21
  into tools/.jdk (about 190 MB, used only for this build, nothing installed system-wide).

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File tools\build.ps1
  pwsh tools/build.ps1
#>
$root = Split-Path $PSScriptRoot -Parent
$minJava = 17
$maxJava = 24
$onWindows = ($env:OS -eq 'Windows_NT')
$javaExe = if ($onWindows) { 'java.exe' } else { 'java' }

function Get-JavaMajor([string]$home_) {
    $exe = Join-Path (Join-Path $home_ 'bin') $javaExe
    if (-not (Test-Path $exe)) { return 0 }
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $text = (& $exe -version 2>&1 | ForEach-Object { "$_" }) -join "`n"
    } finally { $ErrorActionPreference = $prev }
    if ($text -match 'version "(\d+)(\.(\d+))?') {
        $major = [int]$Matches[1]
        if ($major -eq 1 -and $Matches[3]) { $major = [int]$Matches[3] }  # 1.8 -> 8
        return $major
    }
    return 0
}

function Find-Jdk {
    $candidates = New-Object System.Collections.Generic.List[string]
    foreach ($p in @($env:JAVA_HOME,
            "$env:ProgramFiles\Android\Android Studio\jbr",
            "$env:LOCALAPPDATA\Programs\Android Studio\jbr",
            "$env:ProgramFiles\Android\Android Studio\jre")) {
        if ($p) { $candidates.Add($p) }
    }
    $globs = @(
        (Join-Path (Join-Path $PSScriptRoot '.jdk') '*'),
        '/usr/lib/jvm/*',
        '/Library/Java/JavaVirtualMachines/*/Contents/Home',
        '/Applications/Android Studio.app/Contents/jbr/Contents/Home',
        '/opt/android-studio/jbr',
        "$HOME/.sdkman/candidates/java/*",
        "$env:USERPROFILE\.jdks\*",
        "$env:ProgramFiles\Java\*",
        "$env:ProgramFiles\Eclipse Adoptium\*",
        "$env:ProgramFiles\Microsoft\jdk-*",
        "$env:ProgramFiles\Zulu\*",
        "$env:ProgramFiles\Amazon Corretto\*",
        "$env:ProgramFiles\BellSoft\*",
        "$env:ProgramFiles\Android\*\jbr",
        "$env:LOCALAPPDATA\Programs\*\jbr"
    )
    foreach ($g in $globs) {
        Get-ChildItem -Path $g -Directory -ErrorAction SilentlyContinue | ForEach-Object { $candidates.Add($_.FullName) }
    }
    $best = $null; $bestMajor = 0
    foreach ($c in ($candidates | Select-Object -Unique)) {
        $m = Get-JavaMajor $c
        if ($m -gt 0) { Write-Host ("  found Java {0,-3} {1}" -f $m, $c) }
        # Prefer 21, then 17, then anything else in range.
        $score = if ($m -eq 21) { 100 } elseif ($m -eq 17) { 90 } elseif ($m -ge $minJava -and $m -le $maxJava) { 50 + $m } else { 0 }
        $bestScore = if ($bestMajor -eq 21) { 100 } elseif ($bestMajor -eq 17) { 90 } elseif ($bestMajor -ge $minJava -and $bestMajor -le $maxJava) { 50 + $bestMajor } else { 0 }
        if ($score -gt $bestScore) { $best = $c; $bestMajor = $m }
    }
    return $best
}

function Install-PortableJdk {
    if (-not $onWindows) { throw "No Java $minJava-$maxJava found. Install JDK 21 (adoptium.net, or your package manager) and re-run." }
    $dest = Join-Path $PSScriptRoot '.jdk'
    New-Item -ItemType Directory -Force -Path $dest | Out-Null
    $zip = Join-Path $dest 'temurin21.zip'
    $url = 'https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jdk/hotspot/normal/eclipse'
    Write-Host "No Java 17-24 found. Downloading portable Temurin JDK 21 (~190 MB) to $dest ..."
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    $ProgressPreference = 'SilentlyContinue'   # makes Invoke-WebRequest much faster on PowerShell 5.1
    Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
    Expand-Archive -Path $zip -DestinationPath $dest -Force
    Remove-Item $zip
    $jdk = Get-ChildItem -Path $dest -Directory | Where-Object { Test-Path (Join-Path $_.FullName 'bin/java.exe') } | Select-Object -First 1
    if (-not $jdk) { throw "JDK download didn't unpack as expected. Install JDK 21 from adoptium.net and re-run." }
    return $jdk.FullName
}

Write-Host "Looking for a JDK $minJava-$maxJava ..."
$jdk = Find-Jdk
if (-not $jdk) { $jdk = Install-PortableJdk }
$env:JAVA_HOME = $jdk
$env:PATH = (Join-Path $jdk 'bin') + [IO.Path]::PathSeparator + $env:PATH
Write-Host "Using Java $(Get-JavaMajor $jdk): $jdk" -ForegroundColor Green

# Android SDK
$sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA/Android/Sdk", "$env:USERPROFILE/Android/Sdk",
        "$HOME/Android/Sdk", "$HOME/Library/Android/sdk") |
    Where-Object { $_ -and (Test-Path (Join-Path $_ 'platform-tools')) } | Select-Object -First 1
if (-not $sdk) { throw "Android SDK not found. Open Android Studio once so it installs the SDK, then re-run." }
Write-Host "SDK:  $sdk"
"sdk.dir=$($sdk -replace '\\', '/')" | Set-Content -Encoding ASCII (Join-Path $root 'local.properties')

Push-Location $root
try {
    # Stop any Gradle daemon that was started with the wrong Java.
    $gradlew = if ($onWindows) { '.\gradlew.bat' } else { './gradlew' }
    & $gradlew --stop | Out-Null
    & $gradlew --no-daemon "-Dorg.gradle.java.home=$jdk" assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Build failed (see errors above)." }
} finally { Pop-Location }

$apk = Join-Path $root 'app/build/outputs/apk/debug/app-debug.apk'
Copy-Item $apk (Join-Path $root 'QuietFrame.apk') -Force
Write-Host "Built: $(Join-Path $root 'QuietFrame.apk')" -ForegroundColor Green

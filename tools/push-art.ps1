<#
.SYNOPSIS
  Copies your own images (and optionally a splash image) to Quiet Frame on the TV.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File tools\push-art.ps1 -TvIp <tv-ip> -Folder "$env:USERPROFILE\Pictures\TV Art"
  powershell -ExecutionPolicy Bypass -File tools\push-art.ps1 -TvIp <tv-ip> -Splash C:\path\splash.png
#>
param(
    [Parameter(Mandatory = $true)][string]$TvIp,
    [string]$Folder,
    [string]$Splash,
    [switch]$ClearExisting
)

. (Join-Path $PSScriptRoot 'common.ps1')
Connect-Tv $TvIp

$base = "/sdcard/Android/data/$Pkg/files"
AdbShell "mkdir -p $base/art" | Out-Null

if ($ClearExisting) {
    AdbShell "rm -f $base/art/*" | Out-Null
    Write-Host "Cleared existing art on the TV."
}

if ($Folder) {
    $files = Get-ChildItem -Path $Folder -File | Where-Object { $_.Extension -match '^\.(jpe?g|png|webp)$' }
    if (-not $files) { Write-Host "No .jpg/.png/.webp files in $Folder" -ForegroundColor Yellow }
    foreach ($f in $files) {
        $r = TvAdb push $f.FullName "$base/art/$($f.Name)"
        Write-Host "  $($f.Name): $($r -split "`n" | Select-Object -Last 1)"
    }
    Write-Host "Tip: the file name becomes the title card (underscores become spaces)."
}

if ($Splash) {
    if (-not (Test-Path $Splash)) { throw "Splash image not found: $Splash" }
    $ext = [IO.Path]::GetExtension($Splash).ToLower()
    if ($ext -eq '.jpeg') { $ext = '.jpg' }
    if ($ext -notin @('.jpg', '.png', '.webp')) { throw "Splash must be .jpg, .png or .webp" }
    AdbShell "rm -f $base/splash.jpg $base/splash.jpeg $base/splash.png $base/splash.webp" | Out-Null
    $r = TvAdb push $Splash "$base/splash$ext"
    Write-Host "Splash: $($r -split "`n" | Select-Object -Last 1)"
    Write-Host "In Quiet Frame settings, set Splash style = 'Custom image' (the default)."
}

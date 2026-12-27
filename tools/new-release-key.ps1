<#
.SYNOPSIS
  One-time setup for the project maintainer: creates the key that signs official Quiet Frame
  releases and stores it in the GitHub "release" environment, where only an approved release
  run can use it. See docs/RELEASING.md.

  You choose the password; it is never shown, logged or written to disk by this script.
  Afterwards, back up the keystore file somewhere safe. It is created outside the repository.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File tools\new-release-key.ps1
  pwsh tools/new-release-key.ps1 -Repo yourname/quiet-frame -Keystore ~/keys/quietframe.keystore
#>
param(
    [string]$Repo = 'JaredtheBass/quiet-frame',
    [string]$Keystore = (Join-Path $HOME 'quietframe-release.keystore'),
    [string]$Owner = 'Quiet Frame'
)
$ErrorActionPreference = 'Stop'

function Find-Tool([string]$name, [string[]]$extra) {
    $cmd = Get-Command $name -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { return $cmd.Source }
    foreach ($glob in $extra) {
        $hit = Get-ChildItem $glob -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($hit) { return $hit.FullName }
    }
    return $null
}

$places = @(
    "$env:JAVA_HOME/bin/keytool*",
    "$PSScriptRoot/.jdk/*/bin/keytool*",
    "$env:ProgramFiles/Android/Android Studio/jbr/bin/keytool*",
    "$env:ProgramFiles/Eclipse Adoptium/*/bin/keytool*",
    '/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool'
)
$keytool = Find-Tool 'keytool' $places
if (-not $keytool) { throw 'keytool not found. Install a JDK, or run tools/build.ps1 once (it fetches one).' }
if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { throw 'GitHub CLI (gh) not found. Install it from https://cli.github.com and run: gh auth login' }
if (Test-Path $Keystore) { throw "$Keystore already exists. Refusing to replace a release key: move it away first if you really mean to start over." }

Write-Host "This creates the release signing key for $Repo."
Write-Host "Keystore file: $Keystore"
$first = Read-Host 'Choose a password for it (8 characters or more)' -AsSecureString
$second = Read-Host 'Type it again' -AsSecureString
$plain = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($first))
$again = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($second))
if ($plain -cne $again) { throw 'The two passwords differ. Nothing was created.' }
if ($plain.Length -lt 8) { throw 'Use at least 8 characters. Nothing was created.' }
if ($plain -notmatch '^[\x21-\x7E]+$') { throw 'Use only plain keyboard letters, digits and symbols (no spaces or accented letters). Nothing was created.' }

# The password reaches keytool and gh through environment variables and standard input, never
# on a command line (command lines are visible to other programs).
$env:QF_NEW_KEY_PASSWORD = $plain
try {
    & $keytool -genkeypair -keystore $Keystore -storetype PKCS12 -alias quietframe `
        -keyalg RSA -keysize 4096 -validity 18250 -dname "CN=$Owner release key" `
        -storepass:env QF_NEW_KEY_PASSWORD -keypass:env QF_NEW_KEY_PASSWORD
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $Keystore)) { throw 'keytool could not create the keystore.' }

    $encoded = [Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path $Keystore)))
    $encoded | & gh secret set QF_KEYSTORE_BASE64 --env release --repo $Repo
    if ($LASTEXITCODE -ne 0) { throw 'Could not store the keystore in GitHub. Is gh signed in as the repository owner, and does the "release" environment exist?' }
    $plain | & gh secret set QF_KEYSTORE_PASSWORD --env release --repo $Repo
    if ($LASTEXITCODE -ne 0) { throw 'Could not store the password in GitHub.' }
}
finally {
    Remove-Item Env:QF_NEW_KEY_PASSWORD -ErrorAction SilentlyContinue
    $plain = $null; $again = $null; $encoded = $null
}

Write-Host ''
Write-Host 'Done. The release environment can now sign official builds.' -ForegroundColor Green
Write-Host "Back up $Keystore (a password manager attachment or an offline drive) and remember the password."
Write-Host 'If both are lost, people will have to uninstall Quiet Frame before installing the next release.'

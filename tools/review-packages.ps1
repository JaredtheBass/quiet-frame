<#
.SYNOPSIS
  Lists the Sony and Google packages on your TV (and whether they're enabled) so you can decide
  what else to add to debloat.txt. Changes nothing.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File tools\review-packages.ps1 -TvIp <tv-ip>
#>
param([Parameter(Mandatory = $true)][string]$TvIp)

. (Join-Path $PSScriptRoot 'common.ps1')
Connect-Tv $TvIp

$all = Get-InstalledPackages
$disabled = Get-DisabledPackages
$thirdParty = @((AdbShell 'pm list packages -3') -split "`r?`n" | Where-Object { $_ -like 'package:*' } | ForEach-Object { $_.Substring(8).Trim() })
$listed = @(Get-Content (Join-Path $PSScriptRoot 'debloat.txt') | ForEach-Object { ($_ -replace '#.*$', '').Trim() } |
    Where-Object { $_ } | ForEach-Object { ($_ -split '\s+')[2] })

$rows = foreach ($p in ($all | Sort-Object)) {
    [pscustomobject]@{
        Package   = $p
        State     = if ($disabled -contains $p) { 'disabled' } else { 'enabled' }
        Kind      = if ($thirdParty -contains $p) { 'user app' } else { 'system' }
        InList    = if ($listed -contains $p) { 'yes' } else { '' }
        Protected = if ($p -match $KeepPattern) { 'KEEP' } else { '' }
    }
}

$out = Join-Path $StateDir "review-$(Get-Date -Format yyyyMMdd-HHmmss).csv"
$rows | Export-Csv -NoTypeInformation -Path $out
$rows | Where-Object { $_.Package -match 'sony|google|netflix|amazon|disney|hulu|apple|spotify|samba' } |
    Format-Table -AutoSize | Out-String -Width 220 | Write-Host
Write-Host "Full list saved to $out"
Write-Host "To remove more, add lines like 'core remove <package>' to tools\debloat.txt and run setup.ps1 again."
Write-Host "Avoid anything marked KEEP, and anything you don't recognise -- restore.ps1 can undo it, but a TV without its input service can't show HDMI."

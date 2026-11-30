# Downloads (or updates) TradeMate into C:\TradeMate\trademate
# Run in PowerShell with ONE line:
#   irm https://raw.githubusercontent.com/mrirani1986-hub/araco-live-app/ccr-f3720eb0-bwhk6p/trademate/get-trademate.ps1 | iex
#
# Safe to run again later to get updates: it only overwrites program files.
# Your .env, .venv and data folder (database, keys) are never touched.

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # makes downloads much faster in Windows PowerShell
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$repo   = 'mrirani1986-hub/araco-live-app'
$branch = 'ccr-f3720eb0-bwhk6p'
$dest   = 'C:\TradeMate\trademate'

Write-Host "Finding TradeMate files..." -ForegroundColor Cyan
$root = Invoke-RestMethod -UseBasicParsing "https://api.github.com/repos/$repo/git/trees/$branch"
$sub  = $root.tree | Where-Object { $_.path -eq 'trademate' -and $_.type -eq 'tree' }
if (-not $sub) { throw "trademate folder not found on branch $branch" }
$tree  = Invoke-RestMethod -UseBasicParsing "https://api.github.com/repos/$repo/git/trees/$($sub.sha)?recursive=1"
$files = @($tree.tree | Where-Object { $_.type -eq 'blob' })

$i = 0
foreach ($f in $files) {
    $i++
    $out = Join-Path $dest ($f.path -replace '/', '\')
    New-Item -ItemType Directory -Force -Path (Split-Path $out) | Out-Null
    Invoke-WebRequest -UseBasicParsing -OutFile $out `
        -Uri "https://raw.githubusercontent.com/$repo/$branch/trademate/$($f.path)"
    Write-Host ("[{0}/{1}] {2}" -f $i, $files.Count, $f.path)
}

Write-Host ""
Write-Host "Done: $($files.Count) files in $dest" -ForegroundColor Green
Write-Host "Next:  cd $dest\backend" -ForegroundColor Green

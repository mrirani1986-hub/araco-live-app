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
# files.txt lists every file of TradeMate (kept up to date in the project).
# Downloaded from raw.githubusercontent.com - no API, so no hourly limit.
$base  = "https://raw.githubusercontent.com/$repo/$branch/trademate"
$list  = (Invoke-WebRequest -UseBasicParsing "$base/files.txt").Content
$files = @($list -split "`r?`n" | Where-Object { $_.Trim() -ne '' })
if ($files.Count -lt 10) { throw "File list looks wrong ($($files.Count) entries)" }

$i = 0
foreach ($f in $files) {
    $i++
    $f = $f.Trim()
    $out = Join-Path $dest ($f -replace '/', '\')
    New-Item -ItemType Directory -Force -Path (Split-Path $out) | Out-Null
    Invoke-WebRequest -UseBasicParsing -OutFile $out -Uri "$base/$f"
    Write-Host ("[{0}/{1}] {2}" -f $i, $files.Count, $f)
}

Write-Host ""
Write-Host "Done: $($files.Count) files in $dest" -ForegroundColor Green
Write-Host "Next:  cd $dest\backend" -ForegroundColor Green

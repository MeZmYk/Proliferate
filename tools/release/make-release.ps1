# Prepares the files of a release, after tools\package-app.ps1 -Zip:
#   dist\Proliferate-<version>-windows.zip   (made by package-app.ps1)
#   dist\latest.json                         (version, date, notes, download link, size, sha256, Ed25519 signature)
#   dist\release-notes-<version>.md          (the notes, to paste into the GitHub release description)
#   dist\install.sh                          (the Mac's Terminal install, from tools\mac)
# Then upload the zip, latest.json, the Mac .dmg AND install.sh to a GitHub release tagged v<version> (docs\GITHUB-SETUP.md,
# docs\MAC.md). Put dist\Proliferate-<version>-mac.dmg (from the "Mac app" workflow) in place BEFORE running this: latest.json
# names it, and without it Mac players are told they are up to date and the site's Terminal line fails.
#
# Usage:  powershell -ExecutionPolicy Bypass -File tools\release\make-release.ps1 [-Notes docs\release-notes\0.3.0.md]
#         [-KeyFile <private key>] [-Repo account/name] [-Version x.y.z]
# The private key: -KeyFile, else env PROLIFERATE_SIGNING_KEY (CI), else %USERPROFILE%\.proliferate-release\proliferate-release-private.key
# Notes: -Notes, else docs\release-notes\<version>.md if it exists, else a short default text.
param([string]$Version = "", [string]$Notes = "", [string]$KeyFile = "", [string]$Repo = "", [string]$MacDmg = "")
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
if (-not $Version) { $Version = (Get-Content (Join-Path $root "version.txt") -Raw).Trim() }
if (-not $Repo) {
    $line = Get-Content (Join-Path $root "release.properties") | Where-Object { $_ -match '^\s*repo\s*=' } | Select-Object -First 1
    $Repo = ($line -replace '^\s*repo\s*=\s*', '').Trim()
}
$dist = Join-Path $root "dist"
$zip = Join-Path $dist "Proliferate-$Version-windows.zip"
if (-not (Test-Path $zip)) { throw "No $zip. Run first: powershell -ExecutionPolicy Bypass -File tools\package-app.ps1 -Zip" }

if (-not $Notes) {
    $candidate = Join-Path $root "docs\release-notes\$Version.md"
    if (Test-Path $candidate) { $Notes = $candidate }
}
$notesOut = Join-Path $dist "release-notes-$Version.md"
if ($Notes) { Copy-Item $Notes $notesOut -Force }
else {
    @"
## Proliferate $Version

- Bug fixes and improvements.
- New card scripts from Forge.

Your decks, results and settings are kept when you update.
"@ | Set-Content $notesOut -Encoding utf8
}

$java = "java"
if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) { $java = "$env:JAVA_HOME\bin\java.exe" }
# 0.3.3: only a checked zip is signed (it may be an older one still lying in dist)
Push-Location $root
try { & $java "$root\tools\release\VerifyPackage.java" $zip | Where-Object { $_ -notmatch '^OK ' } | Out-Host; $code = $LASTEXITCODE } finally { Pop-Location }
if ($code) { throw "$zip failed the check above; it was not signed. Run tools\package-app.ps1 -Zip again." }
$toolArgs = @("$root\tools\release\ReleaseTool.java", "sign", "--zip", $zip, "--version", $Version, "--repo", $Repo,
    "--notes", $notesOut, "--out", (Join-Path $dist "latest.json"))
if ($KeyFile) { $toolArgs += @("--key-file", $KeyFile) }
# 2026-12-20 Mac app: dist\Proliferate-<version>-mac.dmg (from the "Mac app" workflow) gets its own entry in latest.json
if (-not $MacDmg) { $MacDmg = Join-Path $dist "Proliferate-$Version-mac.dmg" }
if (Test-Path $MacDmg) { $toolArgs += @("--mac", (Resolve-Path $MacDmg).Path); Write-Host "Mac disk image: $MacDmg" }
Push-Location $root
try { & $java @toolArgs; $code = $LASTEXITCODE } finally { Pop-Location }
if ($code) { throw "signing failed (see above)" }
Write-Host ""
Write-Host "Release files ready in $dist :"
Write-Host "  Proliferate-$Version-windows.zip"
Write-Host "  latest.json"
Write-Host "  release-notes-$Version.md   (paste into the release description)"
[IO.File]::WriteAllText((Join-Path $dist "install.sh"), ([IO.File]::ReadAllText("$root\tools\mac\install.sh") -replace "`r`n", "`n"))   # bash needs LF
Write-Host "  install.sh                 (the Mac's Terminal install)"
if (Test-Path $MacDmg) {
    Write-Host "  $(Split-Path -Leaf $MacDmg)"
    Write-Host "Next: GitHub -> Releases -> Draft a new release -> tag v$Version -> attach the zip, the .dmg, latest.json and install.sh -> Publish."
} else {
    Write-Warning "No Mac disk image: latest.json has no Mac entry. Publishing it like this tells Mac players they are up to date and breaks the site's Terminal line."
    Write-Host "Next: run the 'Mac app' workflow, put its .dmg at $MacDmg and run this again. Then publish the zip, the .dmg, latest.json and install.sh together."
}

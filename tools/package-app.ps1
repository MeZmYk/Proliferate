# Builds the downloadable desktop app: dist\Proliferate\Proliferate.exe (+ bundled Java, Forge, card database, web pages).
# (The app was called Stackwise before 0.2.0; ProliferateMain copies an old Documents\Stackwise folder on first start.)
# Usage:  powershell -ExecutionPolicy Bypass -File tools\package-app.ps1 [-Zip] [-OwnerDecks] [-OutDir <folder>] [-Friends]
#   -Zip         also make dist\Proliferate-<version>-windows.zip (the file you share)
#   -Friends     2026-12-17: the friends build: online play on (release.properties online=on in bridge.jar's copy only;
#                the project file stays online=off) and the zip is named Proliferate-<version>-windows-friends.zip.
#                Without it the build is the public one (online=off: Play with friends says "Coming soon").
#   -OwnerDecks  include everything in my-decks\ as starter decks (default: only the public example deck)
#   -OutDir      R14 release: build into another folder instead of dist\ (test builds; make-release.ps1 reads dist\)
#   -Store       2026-12-18: the Microsoft Store build (release.properties store=on in bridge.jar's copy only): the
#                Store installs and updates it (no self-updater; Forge runs from %LOCALAPPDATA%\Proliferate\forge-run).
#                tools\package-store.ps1 calls this with -Store and wraps the result as an MSIX package.
#   -Version     normally left out: version.txt (project root) is the single source of truth for the version
# Also copies version.txt and release.properties (where app updates come from) into bridge.jar. For a release, run
# tools\release\make-release.ps1 afterwards (signs the zip, writes latest.json).
param([switch]$Zip, [switch]$OwnerDecks, [string]$Version = "", [string]$OutDir = "", [switch]$Friends, [switch]$Store)
if ($Store -and $Friends) { throw "-Store and -Friends can't be combined (the Store build is the public one)" }
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
if (-not $Version) { $Version = (Get-Content (Join-Path $root "version.txt") -Raw).Trim() }
if ($Version -notmatch '^\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?$') { throw "version.txt must hold a version like 0.3.0 (found '$Version')" }
$appVersion = $Version -replace '-.*$', ''   # jpackage accepts numbers only
$jdk = "C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"
if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\jpackage.exe")) { $jdk = $env:JAVA_HOME }   # CI (actions/setup-java)
if (-not (Test-Path "$jdk\bin\jpackage.exe")) { $jdk = Split-Path -Parent (Split-Path -Parent (Get-Command java).Source) }
$dist = if ($OutDir) { [IO.Path]::GetFullPath($OutDir) } else { Join-Path $root "dist" }; $stage = Join-Path $dist "staging"; $out = Join-Path $dist "Proliferate"

Write-Host "== 1/6 build the bridge (into dist\staging\classes, so a dev server running from bridge\build is not disturbed)"
Remove-Item -Recurse -Force $stage, $out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$stage\lib", "$stage\classes" | Out-Null
$forgeJar = Get-ChildItem "$root\engine\forge\forge-gui-desktop\target\*-jar-with-dependencies.jar" | Select-Object -First 1
# R14 release: say what is missing on a clean checkout instead of failing later with an odd error
if (-not $forgeJar) { throw "Forge is not built (no engine\forge\forge-gui-desktop\target\*-jar-with-dependencies.jar). Run setup.bat first." }
# 0.3.3 (hunt: a Forge jar built before the current engine\patches would ship without the engine fixes; the bridge's own test
# builds hide it, because they put the patched classes in front): the jar must carry today's patch fingerprint (written by
# "java bridge/Launcher.java setup" when it builds Forge). CI builds Forge from the patched sources every time (its cache key
# is the patches' hash), so a missing file there is only a warning.
$fpFile = Join-Path $forgeJar.DirectoryName "proliferate-patches.sha256"
Push-Location $root   # Launcher.java wants to be run from the project folder; this script may be started from anywhere
try { $fpNow = "$(& "$jdk\bin\java.exe" "$root\bridge\Launcher.java" patches-fingerprint | Select-Object -Last 1)".Trim() } finally { Pop-Location }
if ($fpNow -notmatch '^[0-9a-f]{64}$') { throw "Could not compute the engine\patches fingerprint (java bridge/Launcher.java patches-fingerprint)." }
if (Test-Path $fpFile) {
    $fpJar, $shaJar = @(Get-Content $fpFile | ForEach-Object { $_.Trim() })
    if ($fpJar -ne $fpNow) { throw "The Forge jar was built from older engine\patches (fingerprint $fpJar, now $fpNow). Run: java bridge/Launcher.java setup (it rebuilds Forge), then package again." }
    # the second line is the SHA-256 of the jar that was built then: an old jar put back beside this file is not that jar
    if ("$shaJar" -ne (Get-FileHash $forgeJar.FullName -Algorithm SHA256).Hash.ToLower()) {
        throw "The Forge jar is not the one that was built from today's engine\patches (its SHA-256 differs from proliferate-patches.sha256). Run: java bridge/Launcher.java setup (it rebuilds Forge), then package again." }
} elseif ($env:GITHUB_ACTIONS) {
    Write-Warning "No patch fingerprint next to the Forge jar (CI builds it from the patched sources)."
} else {
    throw "The Forge jar has no engine\patches fingerprint, so it may be missing Proliferate's engine fixes. Run: java bridge/Launcher.java setup (it rebuilds Forge), then package again."
}
if (-not (Test-Path "$root\engine\forge\forge-run\res\cardsfolder\cardsfolder.zip")) { throw "No packed card database in engine\forge\forge-run. Run: java bridge/Launcher.java test (it packs the cards)." }
# 0.3.3: the same for the card scripts (they are data, so the fingerprint above doesn't cover them)
Push-Location $root
try { & "$jdk\bin\java.exe" "$root\bridge\Launcher.java" packed-check; $old = $LASTEXITCODE } finally { Pop-Location }
if ($old) { throw "The packed card files are older than engine\patches (listed above). Run: java bridge/Launcher.java setup, then package again." }
$sources = Get-ChildItem "$root\bridge\src" -Recurse -Filter "*.java" | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' }
Set-Content "$stage\sources.txt" $sources -Encoding ascii
& "$jdk\bin\javac.exe" -d "$stage\classes" -cp $forgeJar.FullName -encoding UTF-8 -nowarn "@$stage\sources.txt"
if ($LASTEXITCODE) { throw "build failed" }

Write-Host "== 2/6 stage jars (with version.txt and release.properties inside bridge.jar: see Release.java)"
Copy-Item (Join-Path $root "version.txt") "$stage\classes\mtgar\bridge\version.txt"
# 0.3.2: this version's release notes, for the one-time "What's new" panel after an update (Release.notes)
$notesMd = Join-Path $root "docs\release-notes\$Version.md"
if (Test-Path $notesMd) { Copy-Item $notesMd "$stage\classes\mtgar\bridge\release-notes.md" }
# 2026-12-17: the build flavour (Release.onlineEnabled): online=on only in the friends build, online=off otherwise,
# whatever the project file says (a line is added when the file has none)
$relLines = @(Get-Content (Join-Path $root "release.properties") | Where-Object { $_ -notmatch '^\s*(online|store)\s*=' })
$relLines += "online=" + $(if ($Friends) { "on" } else { "off" })
$relLines += "store=" + $(if ($Store) { "on" } else { "off" })   # 2026-12-18: Release.storeBuild
[IO.File]::WriteAllText("$stage\classes\mtgar\bridge\release.properties", (($relLines -join "`n") + "`n"), (New-Object Text.UTF8Encoding $false))
Write-Host ("   build flavour: " + $(if ($Friends) { "friends (online play on)" } elseif ($Store) { "Microsoft Store (public; the Store installs updates)" } else { "public (online play off: Coming soon)" }))
& "$jdk\bin\jar.exe" --create --file "$stage\lib\bridge.jar" -C "$stage\classes" .
Copy-Item $forgeJar.FullName "$stage\lib\forge.jar"

Write-Host "== 3/6 Java runtime (jlink, keeps bin\java.exe for the server process)"
& "$jdk\bin\jlink.exe" --add-modules "java.se,jdk.unsupported,jdk.crypto.ec,jdk.zipfs,jdk.httpserver,jdk.net,jdk.localedata,jdk.management" `
    --strip-debug --no-header-files --no-man-pages --generate-cds-archive --output "$stage\runtime"   # R14 release: CDS archive = faster JVM start
if ($LASTEXITCODE) { throw "jlink failed" }

Write-Host "== 4/6 jpackage app image"
& "$jdk\bin\jpackage.exe" --type app-image --name Proliferate --app-version $appVersion --vendor "Proliferate (fan project)" `
    --input "$stage\lib" --main-jar bridge.jar --main-class mtgar.bridge.ProliferateMain --runtime-image "$stage\runtime" `
    --java-options "-Xmx512m" --icon (Join-Path $root "tools/assets/brand/proliferate-bloom.ico") --dest $dist
if ($LASTEXITCODE) { throw "jpackage failed" }

Write-Host "== 5/6 app content (web pages, Forge resources, starter decks, licenses)"
$home2 = Join-Path $out "home"
New-Item -ItemType Directory -Force "$home2\forge-run", "$home2\decks-seed" | Out-Null
# R14 release: the table's captured test messages (app\table\fixtures, ~6.5 MB) are for developers only
# R15 release: also the fixture player (table\standalone.html, useless without the fixtures) and the brand preview page
robocopy "$root\bridge\web" "$home2\web" /E /XD "$root\bridge\web\app\table\fixtures" /XF standalone.html preview.html /NFL /NDL /NJH /NJS /NP | Out-Null
# R15 final-shell: leave out THIS PC's card-update state (it told every new user "checked Dec 10 ... 12 cards you
# installed by hand stay as they are"): res\cardsync-check.json = the last "Check now" result and its GitHub date cache
# (the first check on the user's PC writes it again; until then Settings says "Not checked yet"), and
# res\cardsfolder\_cardsync + res\tokenscripts\_cardsync = loose files of a card update waiting for a restart.
# res\cardsync.json MUST ship, always (0.3.3: a fresh packing writes a new one). Without it the first check would take every
# card the last update installed for one installed by hand, and unzipping over an old version would keep that version's record. Proliferate's own card fixes (engine\patches\...\
# cardsfolder: the "installed by hand" scripts) are inside cardsfolder.zip and ship as before. backups\,
# cardsync-pending\, cardsync-auto.json, cardsync.lock, PACKED_FROM.txt and results\ are in forge-run\, not res\, so
# they are never copied.
$machineState = @("cardsync-check.json")
$machineStateDirs = @("_cardsync")
# R14 perf: leave out Forge's card-name translations (res\languages\cardnames-*.txt, 55 MB unpacked): Forge reads one
# only when its UI language is not English, which Proliferate never sets (a missing file is ignored, CardTranslation)
robocopy "$root\engine\forge\forge-run\res" "$home2\forge-run\res" /E /NFL /NDL /NJH /NJS /NP /XF "cardnames-*.txt" @machineState `
    /XD "$root\engine\forge\forge-run\res\music" "$root\engine\forge\forge-run\res\skins" @machineStateDirs | Out-Null
# R14 release: also Forge's desktop music (16 MB) and Swing skins (18 MB), unused by the web UI (checked: start + a full
# 4-player AI game, no errors). res\quest must stay: Forge's precons (random opponents) live there.
if ($OwnerDecks) { Copy-Item "$root\my-decks\*" "$home2\decks-seed\" -Force }
# R14 release: public builds seed only the published example deck (the old "first 3 *.txt" picked the owner's own decks)
else { Copy-Item "$root\my-decks\example-mutant-menace.txt" "$home2\decks-seed\" }
Copy-Item "$root\bridge\LICENSE" "$out\LICENSE-GPL3.txt"
Copy-Item "$root\tools\release\THIRD-PARTY-NOTICES.txt" "$out\THIRD-PARTY-NOTICES.txt"
Copy-Item "$root\NOTICE.md" "$out\NOTICE.txt"   # 2026-12-18: credits and the GPL 7(b) attribution term
$repoLine = Get-Content (Join-Path $root "release.properties") | Where-Object { $_ -match '^\s*repo\s*=' } | Select-Object -First 1
$repo = ($repoLine -replace '^\s*repo\s*=\s*', '').Trim()
$forgeCommit = (Get-Content (Join-Path $root "engine\FORGE_COMMIT") -Raw).Trim()
# 0.3.3: the unofficial notice; it no longer says the Fan Content Policy permits the app (rule 4: not for other games)
# 2026-12-18 final QA (7): online rooms are named only in the friends build (the public build has no online play)
$onlineNote = if ($Friends) { ", online rooms (only when you host or join one)" } else { "" }
@"
Proliferate $Version - free, unofficial fan-made card game table (rules engine: Forge, GPL-3.0).
Original Proliferate by Smiles. Copyright (C) 2026 Smiles; credits and the attribution term: NOTICE.txt.
Double-click Proliferate.exe. The first start reads the card database (up to a minute).
$(if ($Store) { "Installed from the Microsoft Store." } else { 'Windows may say "Windows protected your PC" (the app is not code-signed): click More info > Run anyway.' + "`nIf nothing happens at all: move this folder to a plain path such as C:\Proliferate (Windows cannot start it from a folder`nwhose name has a semicolon, or letters your Windows language does not use, for example inside some user folders)." })
Your decks: Documents\Proliferate\decks   Test reports: Documents\Proliferate\results   Logs: home\logs
(or %LOCALAPPDATA%\Proliferate\logs if this folder is read-only). If it does not start, a message shows the log.
$(if ($Store) { "Updates: the Microsoft Store installs new versions; Proliferate checks for new cards by itself (Settings > Card updates)." } else { "Updates: Proliferate checks for new versions and new cards by itself (Settings > App updates / Card updates).`nThe previous version is kept in previous-version\ after an update.`nUpdating by hand: close every Proliferate window, wait half a minute, then unzip the new version`nto the same place as before and let Windows replace the files.`nIf you had added new cards, install them once more." })
Upgrading from Stackwise: your old Documents\Stackwise folder is copied (not moved) to Documents\Proliferate.
Proliferate is a free, unofficial fan project. It is not approved or endorsed by Wizards of the Coast.
Portions of the materials used are property of Wizards of the Coast. (c)Wizards of the Coast LLC.
Card images are loaded from Scryfall at runtime and are not included.
Licence: GNU GPL v3 (LICENSE-GPL3.txt). Bundled components and their licences: THIRD-PARTY-NOTICES.txt.
Source code of this version (Proliferate and its changes to Forge in engine/patches): https://github.com/$repo
(tag v$Version). Forge: https://github.com/Card-Forge/forge at commit $forgeCommit.
Privacy: no account, no tracking. Network use: card images/prices (Scryfall), update checks (GitHub), optional deck
insights (Commander Spellbook, only when switched on)$onlineNote.
"@ | Set-Content "$out\README.txt" -Encoding utf8

Write-Host "== 6/6 done"
$size = [math]::Round(((Get-ChildItem $out -Recurse -File | Measure-Object Length -Sum).Sum) / 1MB)
Write-Host "$out ($size MB). Run $out\Proliferate.exe"
if ($Zip) {
    $zipPath = Join-Path $dist ("Proliferate-$Version-windows" + $(if ($Friends) { "-friends" } else { "" }) + ".zip")
    Remove-Item $zipPath -ErrorAction SilentlyContinue
    Compress-Archive -Path $out -DestinationPath $zipPath -CompressionLevel Optimal
    # 0.3.3: the finished file is checked, not the folders it came from; a zip that fails keeps another name, so nothing can ship it
    Write-Host "== check the zip (tools\release\VerifyPackage.java)"
    $check = @("$root\tools\release\VerifyPackage.java", $zipPath)
    if ($Friends) { $check += "--friends" } elseif ($Store) { $check += "--store" }
    Push-Location $root
    try { & "$jdk\bin\java.exe" @check | Where-Object { $_ -notmatch '^OK ' } | Out-Host; $code = $LASTEXITCODE } finally { Pop-Location }
    if ($code) {
        Move-Item $zipPath "$zipPath.NOT-OK" -Force
        throw "The finished zip failed the check above, so it was renamed to $zipPath.NOT-OK. Do not publish it."
    }
    Write-Host "zip: $zipPath"
}

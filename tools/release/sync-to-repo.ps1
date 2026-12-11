# Copies the publishable source of Proliferate from this working folder into the GitHub repository folder
# (default E:\Proliferate), so GitHub Desktop can show the changes, commit and push them. docs\GITHUB-SETUP.md.
#
# Usage:  powershell -ExecutionPolicy Bypass -File tools\release\sync-to-repo.ps1 [-Repo E:\Proliferate] [-WhatIf]
#   -WhatIf  only list what would change (nothing is copied or deleted)
#
# Rules (the same as .gitignore):
#   * Each included folder is mirrored with robocopy /MIR, so files deleted here are deleted there too.
#   * The repository's .git folder is NEVER touched (only the folders and files listed below are written).
#   * Not copied: dist\, backups\, build outputs (bridge\build, bridge\out, *.class, target\), logs, results\,
#     reports\, the Forge engine source and binaries (engine\forge: CI clones it at engine\FORGE_COMMIT), downloaded
#     tools (Maven, JDK), personal folders (my-decks except the example deck, irulan-tests\, research notes, the old
#     nested MTGsimV2\ copy), keys/secrets (*.key, *.pem). The release private key lives outside this folder anyway.
#   * Warns about any file over 50 MB (GitHub refuses files over 100 MB) and refuses to finish if something looks
#     like a private key.
param([string]$Repo = "E:\Proliferate", [switch]$WhatIf)
$ErrorActionPreference = "Stop"
$src = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$Repo = [IO.Path]::GetFullPath($Repo)
if (-not (Test-Path $Repo)) { throw "No folder $Repo. Clone the repository there first (GitHub Desktop: File > Clone repository)." }
if (-not (Test-Path (Join-Path $Repo ".git"))) { throw "$Repo has no .git folder, so it is not a cloned repository. Stopping (nothing copied)." }
if ($Repo.TrimEnd('\').StartsWith($src.TrimEnd('\'), [StringComparison]::OrdinalIgnoreCase) -or
    $src.TrimEnd('\').StartsWith($Repo.TrimEnd('\'), [StringComparison]::OrdinalIgnoreCase)) {
    throw "The repository folder must be outside the working folder (and the other way round)."
}
$started = Get-Date

# folder -> extra robocopy arguments (folders and files left out inside it)
$common = @("/XF", "*.class", "*.log", "*.key", "*.pem", "*.tmp", "Thumbs.db", "desktop.ini", "/XD", "target", ".git")
$folders = [ordered]@{
    "bridge"   = @("/XD", "build", "build-*", "out")    # R14 release: also the parallel QA build folders (build-qa-*)
    "docs"     = @("/XF", "EMAIL.txt", "README - how to send.md", "/XD", "QA-R14")   # R14 release: private outreach drafts; R15 release: internal QA notes (.gitignore)
    "tools"    = @("/XD", "apache-maven-*", "jdk-*", "sources", "__pycache__", "/XF", ".price-cache.json", "*.pyc")
    "engine"   = @("/XD", "forge")                      # FORGE_COMMIT, decks\, scripts; never the engine itself
    ".github"  = @()
}
# single files at the top of the repository: source -> name in the repository
$files = [ordered]@{
    ".gitignore" = ".gitignore"; ".gitattributes" = ".gitattributes"; "README.md" = "README.md"
    "bridge\LICENSE" = "LICENSE"; "version.txt" = "version.txt"; "release.properties" = "release.properties"
    "SECURITY.md" = "SECURITY.md"; "PRIVACY.md" = "PRIVACY.md"   # R14 release
    "app.bat" = "app.bat"; "setup.bat" = "setup.bat"; "test.bat" = "test.bat"; "tester.bat" = "tester.bat"
    "play.bat" = "play.bat"; "table.bat" = "table.bat"; "window.bat" = "window.bat"; "client.bat" = "client.bat"
}
# my-decks: only these (the tests and the public build's starter decks use the example)
$publicDecks = @("example-mutant-menace.txt", "README.txt")

$changes = New-Object System.Collections.Generic.List[string]
function Invoke-Mirror($from, $to, [string[]]$extra, [string[]]$only) {
    if (-not (Test-Path $from)) { return }
    $a = @($from, $to) + $only + @("/MIR", "/R:2", "/W:1", "/NP", "/NJH", "/NJS", "/NDL", "/FP", "/NS") + $common + $extra
    if ($WhatIf) { $a += "/L" }
    $out = & robocopy @a
    $code = $LASTEXITCODE
    if ($code -ge 8) { throw "robocopy failed for $from (code $code): $($out -join "`n")" }
    foreach ($line in $out) {
        $t = $line.Trim()
        if ($t -match '^(New File|Newer|Older|Changed|\*EXTRA File|Modified)\s+(.+)$') {
            $kind = $Matches[1] -replace '\*EXTRA File', 'deleted' -replace 'New File', 'new' -replace 'Newer|Older|Changed|Modified', 'changed'
            $changes.Add(("{0,-8} {1}" -f $kind, ($Matches[2].Trim() -replace [regex]::Escape($src), '' -replace [regex]::Escape($Repo), '')))
        }
    }
    $global:LASTEXITCODE = 0
}

foreach ($f in $folders.Keys) { Invoke-Mirror (Join-Path $src $f) (Join-Path $Repo $f) $folders[$f] @() }
Invoke-Mirror (Join-Path $src "my-decks") (Join-Path $Repo "my-decks") @() $publicDecks
foreach ($f in $files.Keys) {
    $from = Join-Path $src $f; $to = Join-Path $Repo $files[$f]
    if (-not (Test-Path $from)) { continue }
    $same = (Test-Path $to) -and ((Get-FileHash $from).Hash -eq (Get-FileHash $to).Hash)
    if (-not $same) {
        $changes.Add(("{0,-8} \{1}" -f ($(if (Test-Path $to) { "changed" } else { "new" })), $files[$f]))
        if (-not $WhatIf) { Copy-Item $from $to -Force }
    }
}

# checks on what is in the repository folder now (never inside .git)
$all = Get-ChildItem $Repo -Recurse -File -Force | Where-Object { $_.FullName -notmatch '\\\.git\\' }
$big = $all | Where-Object { $_.Length -gt 50MB }
$secrets = $all | Where-Object { $_.Name -ne "sync-to-repo.ps1" } | Where-Object {
    $_.Name -match '\.(key|pem)$' -or $_.Name -match 'private.*key' -or
    ($_.Length -lt 1MB -and $_.Extension -match '^\.(txt|properties|json|md|ps1|java|js|yml|yaml|cfg)$' -and
     (Select-String -LiteralPath $_.FullName -Pattern 'MC4CAQAwBQYDK2Vw|BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY' -Quiet))
}

Write-Host ""
Write-Host ("Synced {0} -> {1} in {2:N1} s{3}" -f $src, $Repo, ((Get-Date) - $started).TotalSeconds, $(if ($WhatIf) { " (WhatIf: nothing changed)" } else { "" }))
if ($changes.Count -eq 0) { Write-Host "No changes." }
else {
    Write-Host "$($changes.Count) change(s):"
    $changes | Select-Object -First 200 | ForEach-Object { Write-Host "  $_" }
    if ($changes.Count -gt 200) { Write-Host "  ... and $($changes.Count - 200) more (GitHub Desktop lists them all)" }
}
Write-Host ("Repository folder: {0} files, {1:N1} MB (without .git)" -f $all.Count, (($all | Measure-Object Length -Sum).Sum / 1MB))
foreach ($b in $big) { Write-Warning ("Large file ({0:N0} MB): {1}  (GitHub refuses files over 100 MB)" -f ($b.Length / 1MB), $b.FullName) }
if ($secrets) {
    foreach ($s in $secrets) { Write-Warning "Looks like a key or secret: $($s.FullName)" }
    throw "Something that looks like a private key is in $Repo. Remove it before committing (do NOT push)."
}
Write-Host "Next: open GitHub Desktop, review the changes, write a summary, click 'Commit to main', then 'Push origin'."

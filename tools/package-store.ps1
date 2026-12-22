# 2026-12-18: builds the Microsoft Store package: dist-store\Proliferate-<version>-x64.msix
# Usage:  powershell -ExecutionPolicy Bypass -File tools\package-store.ps1 [-SkipBuild]
#   1. tools\package-app.ps1 -Store -OutDir dist-store (the public build with store=on in bridge.jar's release.properties:
#      no self-updater, Forge runs from %LOCALAPPDATA%\Proliferate\forge-run because a Store install folder is read-only)
#   2. dist-store\msix-layout = that app image + AppxManifest.xml (the Store identity from Partner Center > Product
#      Identity) + the tile images in tools\assets\store
#   3. makeappx pack. The package is NOT signed: Partner Center signs it when the Store accepts it. To try it on this PC
#      before uploading, turn on Developer Mode and run:  Add-AppxPackage -Register dist-store\msix-layout\AppxManifest.xml
#   -SkipBuild  reuse dist-store\Proliferate (only re-make the layout and the package)
param([switch]$SkipBuild)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$dist = Join-Path $root "dist-store"
$Version = (Get-Content (Join-Path $root "version.txt") -Raw).Trim()
$appVersion = $Version -replace '-.*$', ''
$msixVersion = "$appVersion.0"   # the Store wants four numbers with the last one 0

# Partner Center > Proliferate > Product Identity (2026-12-18). The Publisher must match exactly or the upload is refused.
$identityName = "Proliferate.Proliferate"
$publisher = "CN=56B1C676-2D23-4EDB-A87E-944C58E52F0C"
$publisherDisplay = "Proliferate"

if (-not $SkipBuild) {
    & (Join-Path $PSScriptRoot "package-app.ps1") -Store -OutDir $dist
    if (-not $?) { throw "package-app.ps1 -Store failed" }
}
$app = Join-Path $dist "Proliferate"
if (-not (Test-Path "$app\Proliferate.exe")) { throw "No app image in $app (run without -SkipBuild)" }

Write-Host "== MSIX layout"
$layout = Join-Path $dist "msix-layout"
Remove-Item -Recurse -Force $layout -ErrorAction SilentlyContinue
robocopy $app $layout /E /NFL /NDL /NJH /NJS /NP | Out-Null
New-Item -ItemType Directory -Force "$layout\Assets" | Out-Null
Copy-Item "$root\tools\assets\store\*.png" "$layout\Assets\"
$manifest = @"
<?xml version="1.0" encoding="utf-8"?>
<Package xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10"
         xmlns:uap="http://schemas.microsoft.com/appx/manifest/uap/windows10"
         xmlns:rescap="http://schemas.microsoft.com/appx/manifest/foundation/windows10/restrictedcapabilities"
         IgnorableNamespaces="uap rescap">
  <Identity Name="$identityName" Publisher="$publisher" Version="$msixVersion" ProcessorArchitecture="x64" />
  <Properties>
    <DisplayName>Proliferate</DisplayName>
    <PublisherDisplayName>$publisherDisplay</PublisherDisplayName>
    <Logo>Assets\StoreLogo.png</Logo>
  </Properties>
  <Dependencies>
    <TargetDeviceFamily Name="Windows.Desktop" MinVersion="10.0.17763.0" MaxVersionTested="10.0.22631.0" />
  </Dependencies>
  <Resources>
    <Resource Language="en-us" />
  </Resources>
  <Applications>
    <Application Id="Proliferate" Executable="Proliferate.exe" EntryPoint="Windows.FullTrustApplication">
      <uap:VisualElements DisplayName="Proliferate" Description="Four-player Commander against AI, a deck lab and bracket checks. Free fan-made app."
                          BackgroundColor="transparent" Square150x150Logo="Assets\Square150x150Logo.png" Square44x44Logo="Assets\Square44x44Logo.png">
        <uap:DefaultTile Wide310x150Logo="Assets\Wide310x150Logo.png" />
      </uap:VisualElements>
    </Application>
  </Applications>
  <Capabilities>
    <Capability Name="internetClient" />
    <rescap:Capability Name="runFullTrust" />
  </Capabilities>
</Package>
"@
[IO.File]::WriteAllText("$layout\AppxManifest.xml", $manifest, (New-Object Text.UTF8Encoding $false))

Write-Host "== makeappx pack"
$kits = "${env:ProgramFiles(x86)}\Windows Kits\10\bin"
$makeappx = Get-ChildItem $kits -Recurse -Filter makeappx.exe -ErrorAction SilentlyContinue | Where-Object { $_.FullName -match '\\x64\\' } |
    Sort-Object FullName -Descending | Select-Object -First 1
if (-not $makeappx) { throw "makeappx.exe not found (install the Windows 10/11 SDK)" }
$msix = Join-Path $dist "Proliferate-$Version-x64.msix"
& $makeappx.FullName pack /d $layout /p $msix /o
if ($LASTEXITCODE) { throw "makeappx failed" }
# 0.3.3: the finished package is checked (engine fixes, card scripts, version, notes, store=on)
$java = "java"
if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) { $java = "$env:JAVA_HOME\bin\java.exe" }
Push-Location $root
try { & $java "$root\tools\release\VerifyPackage.java" $msix | Where-Object { $_ -notmatch '^OK ' } | Out-Host; $code = $LASTEXITCODE } finally { Pop-Location }
if ($code) {
    Move-Item $msix "$msix.NOT-OK" -Force
    throw "The finished package failed the check above, so it was renamed to $msix.NOT-OK. Do not upload it."
}
$size = [math]::Round((Get-Item $msix).Length / 1MB)
Write-Host "Package: $msix ($size MB). Upload it in Partner Center > Proliferate > Submission > Packages."

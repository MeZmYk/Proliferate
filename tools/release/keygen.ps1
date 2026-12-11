# Makes the Ed25519 key pair that signs Proliferate releases (run ONCE; keep the private key forever).
# Usage:  powershell -ExecutionPolicy Bypass -File tools\release\keygen.ps1 [-Dir C:\somewhere\outside\the\project]
# The private key goes to %USERPROFILE%\.proliferate-release\ (outside the project, so it can never be uploaded).
# Paste the printed "publicKey=..." line into release.properties. See docs\GITHUB-SETUP.md.
param([string]$Dir = (Join-Path $env:USERPROFILE ".proliferate-release"), [switch]$Force)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$java = "java"
if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) { $java = "$env:JAVA_HOME\bin\java.exe" }
$args2 = @("$root\tools\release\ReleaseTool.java", "keygen", "--dir", $Dir)
if ($Force) { $args2 += "--force" }
Push-Location $root
try { & $java @args2; $code = $LASTEXITCODE } finally { Pop-Location }
exit $code

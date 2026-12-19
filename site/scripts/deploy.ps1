# Build, test and deploy the website to Cloudflare Pages (production) in one step.
#   powershell -File site\scripts\deploy.ps1            (build + all tests + deploy)
#   powershell -File site\scripts\deploy.ps1 -NoDeploy  (build + tests only)
# Uses the Node 24 runtime the site was built with, Edge for the browser tests, and the Wrangler in site\.scratch\wrangler
# (signed in once with Pages-only permissions; revoke in Cloudflare > My Profile > Access Management).
param([switch]$NoDeploy)
$ErrorActionPreference = 'Stop'
$site = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $site
$env:PATH = "$env:USERPROFILE\.cache\codex-runtimes\codex-primary-runtime\dependencies\node\bin;" + $env:PATH
$env:BROWSER = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$env:ASTRO_TELEMETRY_DISABLED = '1'
$env:PUBLIC_REPO_LIVE = '1'
$env:SITE_URL = 'https://proliferatemtg.com'   # owner's domain since Dec 19; proliferate-92s.pages.dev forwards here
function Step($name, [scriptblock]$cmd) { Write-Host "== $name"; & $cmd; if ($LASTEXITCODE) { throw "$name failed ($LASTEXITCODE)" } }
Step 'build'   { node .scratch/cli/node_modules/npm/bin/npm-cli.js run build }
Step 'check'   { node node_modules/astro/bin/astro.mjs check }
Step 'static'  { node tests/static.mjs }
Step 'smoke'   { node tests/smoke.mjs }
Step 'privacy' { node tests/privacy.mjs }
if ($NoDeploy) { Write-Host 'Tests passed; not deployed (-NoDeploy).'; exit 0 }
Step 'deploy'  { node .scratch/wrangler/node_modules/wrangler/bin/wrangler.js pages deploy dist --project-name proliferate --branch main --commit-dirty=true }
foreach ($p in '/', '/download/', '/features/', '/guide/', '/privacy/') {
  $code = (Invoke-WebRequest -UseBasicParsing "https://proliferatemtg.com$p").StatusCode
  Write-Host "live $p $code"
}

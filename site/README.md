# Proliferate website

Windows-only Astro site. Treat the desktop app source, artwork and existing release files as read-only. Use this folder as part of the Proliferate repository. The preview bundle includes finished HTML, but a rebuild needs the parent repository.

## Quick start
Run PowerShell from the site folder with Node 24 and npm on PATH. Node 18 is too old. Start with the existing installation if present. On a clean checkout use `npm ci` and `npx playwright install chromium`. FFmpeg must install its binary via the ffmpeg-static install script. If using a system Chromium browser, set BROWSER to its full executable path, e.g. `$env:BROWSER='C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'`.

```powershell
npm run dev
```

To check the compiled version, run each command separately. Stop on failure.

```powershell
npm run check
npm run build
npm test
node tests/serve.mjs --preview
```

Open http://127.0.0.1:4376/ on the same machine. The preview command needs only Node, dist and tests/serve.mjs. Opening index.html directly breaks root-relative URLs. For development without the simulated production headers, use npm run preview.

## Inputs and outputs
- scripts/sync-release.mjs reads ../version.txt and ../release.properties. With RELEASE_ONLINE unset it creates a preview with no binary links. Online builds require a public stable GitHub release, a latest.json asset and a matching Windows ZIP. Check the version, URL, bytes, digest and updater compatibility before publishing.
- scripts/copy-assets.mjs reads ../bridge/web/app, ../docs, ../LICENSE and optionally the Forge precon directory. It extracts app tokens, generates audio and responsive images, and builds an illustrated replay from six desktop game frames. Keep the captures/combat.mp4 and .webm recordings. scripts/capture.mjs requires a separate isolated fixture server on loopback port 18758. It is not a build step.
- src/pages and src/components contain the layouts. The CSS design and breakpoints are in src/styles. Edit the token source only in coordination with the app team. public/site.js, demo.js and measure.js handle the gallery, audio, scripted vignette and privacy controls.
- scripts/finish.mjs writes headers, robots and the sitemap when SITE_URL exists. Deploy only dist. Never publish .scratch, captures, credentials, logs or game binaries with the site.
- tests/static.mjs checks local href and src targets, selected HTML rules, unsupported platform wording, page count and compressed sizes. tests/smoke.mjs runs headless Chromium with local assets only. tests/privacy.mjs intercepts all outbound requests with synthetic test configuration. npm run audit is a separate, longer Lighthouse run using local port 9337. Review .scratch reports and measure interactions separately.

## Releases and hosting
Read HANDOFF.md before setting configuration. Cloudflare Pages root is site, output is dist, build is npm ci && npm run build. A clean checkout must contain all parent inputs. Build with Node 24. A local preview defaults to no indexing, no analytics, no submission and no direct download. After a stable Windows release, verify the application updater and rebuild with RELEASE_ONLINE=1. Run npm run stats for recent public release counters. The release host is separate from the site. See LINKS.md for campaign naming.

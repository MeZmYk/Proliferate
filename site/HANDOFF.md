# Proliferate website · completion guide for Claude

**Owner decision · Windows only.** Preserve the design. Do not advertise, enable or link another app platform. Keep the website readable in narrow browsers. The owner has reserved setup and troubleshooting for Claude. Nothing has been published.

## Start here

Work in `E:\Proliferate\site`. Read README.md, AUDIT.md and LINKS.md. Review the working tree first. The parent game project has unrelated work. Keep website changes in site/ and never commit a parent project wholesale. Do not change, repackage or publish a game release without the owner’s approval. Use the existing app updater process for any new release.

For the quickest local review, open http://127.0.0.1:4376/ on the owner’s PC. If the preview is offline, use this PowerShell command from the site folder or the root of the extracted preview bundle.

```powershell
node tests/serve.mjs --preview
```

The preview is loopback-only. It does not require a public account. The included dist folder is ready for review. Rebuild inside the full repository.

## What is finished

- Nine static routes with the app's original bloom mark, colours and heading style. The homepage includes the table, proof strip, spell demo, six product chapters, comparison, download, feedback and FAQ. Other routes cover features, guide, download, release notes, suggestions, privacy, press and 404.
- The hero opens with a full illustrated table. Select the next item to play the annotated 18-second sequence of six consecutive desktop screenshots. It is a replay of still frames. The separate combat clip was captured from the app’s fixture and has text-only card faces. The training board uses three illustrative cards with a scripted two-damage spell. It runs without a game server.
- The app sources yielded 184 prebuilt decks, five formats, three variants and 61 kinds of sound. Version 0.2.0 is the local reference. The release ZIP is intentionally unavailable in the preview. The suggestion form copies to the clipboard. All optional integrations are off.
- The visual reference is in the supplied homepage and guided demo screenshots. Preserve the ink background, gold bloom lockup, celestial dial, tilted full table, warm italic title, gold primary action, visible focus, restrained audio and single Windows panel. Avoid cropping table screenshots or covering any controls with a sticky button.

## Local checks already run

The production build ran on Node 24.22.3 with npm 11.21.3. Astro reported zero errors, warnings or hints. Local static checks covered nine routes, selected HTML rules, links and fragments, platform wording and image exclusions. The largest HTML page plus all CSS was 17,699 bytes compressed. All three browser scripts totalled 7,818 bytes compressed. These counts exclude media.

Headless Edge passed checks on all nine routes at 360 and 1366 pixels wide. The homepage also ran at 320, 412, 768, 1024 and 1920. Tests included demo targeting and reset, keyboard resolution, gallery, replay, combat playback, sound toggle and theme state, navigation, search, copied feedback and card flip. Automated axe checks at 1366 reported no violations for the selected WCAG tags. Synthetic network tests passed with Do Not Track, Global Privacy Control, stored opt-out and measurement enabled. They used intercepted requests. No live provider was tested.

## 1. Reproduce the build

Use Node 24. The system Node 18 on this PC is too old for Astro. With a normal Node 24 installation, use the following from the repository. Use npm ci on a clean checkout, since it replaces installed dependencies. The current folder already has dependencies. If using downloaded Playwright Chromium, leave BROWSER unset.

```powershell
Set-Location -LiteralPath 'E:\Proliferate\site'
node --version
npm --version
npm ci
npx playwright install chromium
npm run check
npm run build
npm test
```

On this machine the already-tested local toolchain can also be used without changing system settings. Run from the site directory.

```powershell
$env:PATH="$env:USERPROFILE\.cache\codex-runtimes\codex-primary-runtime\dependencies\node\bin;" + $env:PATH
$env:BROWSER='C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$env:ASTRO_TELEMETRY_DISABLED='1'
node --version
node .scratch/cli/node_modules/npm/bin/npm-cli.js run build
node node_modules/astro/bin/astro.mjs check
node tests/static.mjs
node tests/smoke.mjs
node tests/privacy.mjs
```

If a fresh checkout fails, verify that docs/brand, docs/edhrec-pitch, docs/mobile-audit-r31/desktop, docs/release-notes, bridge/web/app/assets, the root version, licence and release properties, plus both combat recordings are present. The desktop reference folder's name is historical. Confirm FFmpeg installed. Check that the Windows-only test passes on a clean checkout. Generated media and local QA profiles must stay out of source control.

## 2. Release is the launch blocker

1. Check the configured repository and latest release from a signed-out browser. The anonymous requests returned 404 during the audit. Do not make a repository public to fix this without owner approval. Confirm corresponding source, Forge attribution, licence, third-party asset permissions, distribution rights, press screenshots and the Ko-fi destination with the owner.
2. Resolve the two different Windows archives named 0.2.0. The archived ZIP is 112,132,505 bytes and matched its manifest. The local rebuild is 112,329,007 bytes and has a different digest. See AUDIT.md. Never relabel the rebuilt archive with the old hash. Choose one approved artifact, preferably under a fresh version if shipping a rebuild.
3. Use the game's established signed updater workflow. Keep its flat latest.json contract intact, including the name, version, URL, size, SHA-256 and existing signature requirements. Publish the approved Windows ZIP with “windows” in its filename and latest.json on the same stable GitHub release. Confirm version.txt, tag, notes and manifest agree. Verify the signature with the game's updater tooling. The site checks bytes and digest, not that signature.
4. After release approval set `$env:RELEASE_ONLINE='1'`, then run `npm run build`. Expect one verified Windows asset. Independently download the file from the preview link, compare `Get-FileHash -Algorithm SHA256 -LiteralPath $zip` and `(Get-Item -LiteralPath $zip).Length` with the site and manifest, setting $zip to the downloaded file path. Test a clean Windows installation, bundled Java launch and update from the prior version on disposable machines.
5. Keep preview downloads disabled on any mismatch. Check the actual network setup for online play before making stronger claims. The configured default relay was empty.

## 3. Suggestions and bug reports

Use one public conversation venue. A separate website forum would split votes, sign-ins and moderation.

- **Site form** · Create a private Formspree inbox. Set PUBLIC_FEEDBACK_URL to the approved https://formspree.io/f/… endpoint and rebuild. Send a synthetic rating, topic and comment. Confirm receipt, retry after a failure, rate limiting, spam controls, access and retention. Do not cross-post private comments or personal details. Keep the clipboard-only state if there is no inbox.
- **Public ideas** · Enable Discussions in the approved public project. Create an Ideas category, pin guidelines asking people to search first, and invite votes. Link duplicates and publish decisions in one thread. Confirm anonymous read access before setting PUBLIC_DISCUSSIONS_LIVE=1. A GitHub account is needed to participate.
- **Bugs** · Enable Issues with a template for version, Windows build, cards, steps, expected result and actual result. Check the public route before setting PUBLIC_ISSUES_LIVE=1. Set PUBLIC_REPO_LIVE=1 only when the source link works. These flags are independent. Test all three links after rebuilding.
- Check suggestions weekly. Summarize repeated themes without identifying people. Ask the author before sharing a private submission. Keep account setup and public communications under owner control.

## 4. Measurement and privacy

Leave PUBLIC_POSTHOG_KEY empty until the owner approves measurement and the privacy review. Approved 2026-12-18: the owner's PostHog project is on US cloud (us.i.posthog.com); use only the public project key. No personal API token belongs in frontend code. Keep replay off. The current sender posts explicit events, with no SDK autocapture, heatmaps, surveys or replay. Any change to that scope needs a new privacy review and updated notice.

Use LINKS.md to build the Launch dashboard. Set a synthetic UTM on staging. Verify pageview, active time, scroll milestones, section visibility, CTA and download clicks, demo steps, sound, media, FAQ, outbound links and feedback in Live Events. Check that no comment or raw query is attached, no cookies appear, and opt-out, DNT and GPC suppress requests. Check the enabled form separately. Page identities reset on navigation, so use a same-page funnel and compare clicks against `npm run stats`. Keep all provider keys out of this file.

## 5. Hosting and final QA

1. Ask the owner for the domain, publishing approval, public source/release location, feedback inbox owner and analytics decision. Do not buy a domain or expose the repository without authorization.
2. Connect the approved repo to Cloudflare Pages. Set root to site, output to dist, Node to 24 and build to `npm ci && npm run build`. The build reads parent files. Verify a fresh branch checkout before enabling production. Keep SITE_URL empty on private previews for noindex. Protect any private preview separately. Noindex is not access control.
3. Put the approved HTTPS origin in SITE_URL for production. Enable only the flags verified above. Validate canonical URLs, sitemap, robots, JSON-LD, Open Graph image, asset caching, 404 status, HTTPS and the compiled _headers policy. Confirm no game binary is deployed to Pages.
4. Run `npm run audit` separately with local port 9337 available. The Lighthouse runner and full CI pipeline still need validation. Wire check, build, npm test, full HTML and external link validation, and performance audits into the owner-approved CI workflow. Confirm LCP below 2 seconds on throttled 4G, CLS below 0.02 and measured INP below 150 ms. Record actual evidence. Test current Chrome, Firefox, Edge and Safari, keyboard only, a screen reader, zoom at 200%, reduced motion, blocked storage, audio fallbacks, pause on tab hide, connection failure and dark/high-contrast settings.
5. For a continuous illustrated hero recording, capture a real desktop match with card art loaded in an isolated profile, without touching player data. Capture attacks, stack response and resolution. Preserve full frames, credits, muted playback, timing labels, transcript and the still-image fallback. The current still sequence is usable until that footage exists.
6. After staging approval, deploy the reviewed revision, recheck the actual ZIP and source links signed out, then retain the previous successful deployment for rollback. If a download breaks, disable RELEASE_ONLINE and rebuild the preview state. Never point to an unverified replacement.

**Return to the owner** with the preview URL, Windows asset hash, settings actually enabled, QA results, remaining failures and rollback revision. The owner decides when to publish.

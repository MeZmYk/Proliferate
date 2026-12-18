# Proliferate website: build brief for Codex

You are building the public website for **Proliferate**, a free Commander simulator (Windows desktop app and Android
app). You already know this repository well; this brief says what the site must be, how it must look, feel and sound, and
how it must be measured. Build it to the standard of a top-tier game launch site, not a template.

Read this whole brief before writing code. Where it names a file, open it: those files are the source of truth for
colours, logos, sounds, wording and features.

---

## 1. Goal

One site that makes a Commander player think "I need to try this" within ten seconds, shows every feature in a way they
can feel (not a wall of bullet points), and ends in a download. It will be posted on MTG forums, subreddits and Discords
to collect honest feedback, so it must also make leaving feedback easy and measure where visitors came from, what they
looked at and whether they downloaded.

**Success looks like:**
- A visitor from a forum link lands, sees the real table in motion, understands "free Commander vs AI, Deck Lab,
  play friends, PC + Android" without scrolling, and has a download button in view the whole time.
- Every section answers a real player question with something they can see or touch.
- Lighthouse: Performance >= 95, Accessibility = 100, Best Practices = 100, SEO = 100 on mobile and desktop.
- The owner can open one dashboard and see visits, sources (per forum post), time engaged, scroll depth, what was
  clicked, demo use, downloads per platform and feedback.

---

## 2. Hard rules (do not break these)

1. **Legal / brand.** Proliferate is unofficial Fan Content.
   - Every page footer carries this text, verbatim: *"Proliferate is unofficial Fan Content permitted under the Fan
     Content Policy. Not approved/endorsed by Wizards. Portions of the materials used are property of Wizards of the
     Coast. ©Wizards of the Coast LLC."*
   - No Wizards of the Coast or Magic: The Gathering logos, no official mana symbols, no real card back, no set symbols.
     Use Proliferate's own art only (its logo and card back are in `bridge/web/app/assets/`).
   - "Magic: The Gathering" may appear in plain text to say what the app is for, but never in the site name, domain,
     logo or page titles as if it were the product's name.
   - Card art may appear only inside real screenshots or recordings of the app, kept modest, never cropped out as
     standalone decoration.
   - Credit the Forge rules engine (GPL-3.0, link to https://github.com/Card-Forge/forge) and link Proliferate's own
     source and licence.
2. **Truth only.** Do not invent anything:
   - no testimonials, star ratings, "10,000 players", award badges or download counts;
   - no features that don't exist.

   Every claim must be something the app really does (check against the code and `docs/PROLIFERATE-GUIDE.md`,
   `README.md`, `docs/release-notes/`). If a number is shown (184 precons, formats, sounds), read it from the repo.
3. **Free, said plainly.** No ads, no paid features, no account. Tips (Ko-fi, `docs/DONATIONS.md`) are optional and
   never unlock anything. Never present tipping as a purchase.
4. **Privacy.**
   - Analytics run without cookies and without personal data (section 8). Nothing is sold or shared for advertising.
   - Ship a Privacy page in plain words that matches the setup exactly (base it on the tone of `PRIVACY.md`).
   - Never put the owner's personal email or name in the site; use a project contact (a GitHub link or a form).
5. **Don't touch the app.**
   - Build the site in a new top-level folder `site/` with its own `package.json`.
   - Do not modify anything under `bridge/`, `android/`, `engine/`, `tools/`, `my-decks/` or existing docs. Copy assets
     into `site/` at build time instead.
   - Keep Windows line endings in any file you edit that already uses them.
6. **Downloads come only from the official release location** (section 9). Show the SHA-256 of each file on the
   download page (read from the release's `latest.json`), and explain the Windows SmartScreen "unrecognised app" screen
   honestly (the README already words this well).

---

## 3. Brand: use the app's own design, not a new one

The site must feel like walking into the app. Take everything from the app.

### Colour (from `bridge/web/app/app.css`, first `:root` block)

| Token | Value | Use on the site |
| --- | --- | --- |
| `--bg0` | `#06080f` | page background (deepest) |
| `--bg1` | `#0b1020` | section backgrounds |
| `--bg2` | `#121a2e` | raised panels |
| `--panel` | `rgba(19, 27, 47, 0.78)` | glass panels over art |
| `--line` / `--line-strong` | `rgba(150,168,210,.14)` / `rgba(160,180,225,.26)` | hairlines, card borders |
| `--ink` / `--ink-dim` | `#e9edf7` / `#98a3bd` | text / secondary text |
| `--accent` | `#f4b860` | the gold: primary buttons, highlights, the download CTA |
| `--accent-2` | `#ffd98f` | gold highlight on hover, sparkles |
| `--accent-glow` | `rgba(244,184,96,.35)` | glows behind the CTA and hero |
| `--violet` | `#8f7cff` | secondary accent (online play, magic shimmer) |
| `--good` `--bad` `--info` `--target` `--attack` `--block` | see file | only where the app uses them (e.g. attack arrows in demos) |

Copy the tokens into `site/src/styles/tokens.css` with the same names, so the site and app can never drift. Radii:
`--radius-sm` 9px, `--radius` 14px, `--radius-lg` 22px. Shadow: `--shadow`. Easing: `--ease-out`
`cubic-bezier(0.22, 1, 0.36, 1)`, durations 120 / 240 / 400 ms.

### Type
- Headings: the app's `--font-heading` (Palatino Linotype, Book Antiqua, Palatino, Georgia, serif): the old-book feel.
  Display sizes use it with generous letter-spacing on small caps eyebrows.
- Body/UI: the app's `--font` stack (Segoe UI Variable Text, system-ui...).
- If you self-host a web font for consistency across OSes, choose an open-licence serif close to Palatino (e.g. EB
  Garamond or Cormorant Garamond, OFL) for headings and Inter (OFL) for body, subset and `font-display: swap`, total
  font payload under 120 KB. No Google Fonts requests at runtime (self-host).

### Logo and icons
- The app uses the **bloom** mark: `bridge/web/app/assets/brand/`:
  - `proliferate-bloom-symbol-color.svg` (symbol);
  - `proliferate-bloom-wordmark-gold.svg` (wordmark);
  - `proliferate-bloom-lockup-h-gold.svg` and `-stacked-*` (lockups);
  - `proliferate-bloom-icon-small.svg` (favicon).
- Use those (no other logo family on the site).
- App icons for social cards: `docs/brand/proliferate-icon-1024.png`, `proliferate-symbol-transparent-1024.png`.
- UI icons: `bridge/web/app/assets/icons.svg` (the app's own sprite).
- Card back for decorative cards: `bridge/web/app/assets/card-back.svg` (Proliferate's original back, never the real one).

### Sound (original, licensed for this project)
- **SFX:**
  - Location: `bridge/web/app/assets/sfx/*.ogg` (61 kinds: `ui_hover`, `ui_click`, `ui_confirm`, `ui_open`,
    `cast_*`, `attack_*`, `resolve`, `draw`, `shuffle`, `victory`, `cmd_*`...).
  - Levels per sound: `sfx/manifest.json`.
  - Sources and licences: `tools/audio/SOURCES.md`, CC0 recordings rendered by the project's scripts.
- **Music:** `bridge/web/app/assets/music/` ("Gathering Light" menu theme, "Clash of Banners", "Last Stand"), composed
  for the project. `music/manifest.json` has the loop points.
- Rules for sound on the site:
  - **Silent by default.** Never autoplay. A small sound toggle (speaker icon) in the header turns on UI sounds and
    offers "Play the menu theme".
  - Once on, use the app's own sounds:
    - `ui_hover` (very quiet) on primary buttons;
    - `ui_click` / `ui_confirm` on clicks;
    - `cast_*`, `attack_*`, `resolve` inside the interactive demo;
    - `victory` when a demo ends in a win.
  - Respect the manifest gains. Remember the choice in `localStorage`.
  - Music loops with the manifest loop points and fades in/out over 1.5 s. Pause it when the tab is hidden.
  - Provide MP3 fallbacks only if Safari support needs them (Safari 17+ plays Ogg Opus/Vorbis; test it).

### Motion and texture
- The app's backgrounds are deep navy with a faint arcane circle (see the table background in
  `bridge/web/app/table/table.css`). Echo that: a slow, subtle rotating rune circle behind the hero, light dust
  particles drifting upward in gold, soft vignette. All decorative motion pauses under `prefers-reduced-motion`.
- Cards in visuals lift on hover with the app's `--ease-out`, cast a gold glow, and tilt a few degrees toward the
  pointer (max 6 deg, disabled for reduced motion and touch).
- Section entrances: fade + 12 px rise, staggered 60 ms, triggered once by IntersectionObserver. No scroll-jacking.

---

## 4. Real media to capture first

The site lives or dies on real footage. Before building sections, capture media from the real app (not mock-ups).
- Existing screenshots to start from: `docs/edhrec-pitch/1-home.png`, `2-decklab-overview.png`,
  `3-decklab-real-curve.png`, `4-decklab-optimize.png`, `5-game-table.png`.
- Capture fresh ones from the current build (`dist/` or `java bridge/Launcher.java app`).
  - Run it with scratch folders (`--my-decks`, `--prefs`, `--records`, `--results` in a temp dir, plus
    `PROLIFERATE_DOCS_DIR` / `PROLIFERATE_DATA_DIR`), so the owner's real decks and settings are never touched.
    Never use ports 7778-7780.
  - Shots at 1920x1080 desktop and 412x915 phone, of:
    - Home;
    - Play setup;
    - a 4-player Commander game mid-combat with attack arrows;
    - the stack with a response;
    - a targeting moment;
    - Deck Lab (overview, real curve, sample hand, Test vs AI results);
    - online lobby;
    - the Android table upright and sideways.
- **Loops** (silent, 6-12 s, 1280 px wide, H.264 MP4 + VP9 WebM, under 2.5 MB each, with a poster frame):
  - casting a commander and the cast effect;
  - a combat with arrows and damage;
  - auto-pay lighting lands;
  - Deck Lab running AI test games with the win-rate bar filling;
  - a friend joining an online lobby.
- Export images as AVIF + WebP with `srcset` sizes (640/960/1440/1920). Every image has meaningful alt text.
- The table also runs standalone with recorded fixtures (`bridge/web/app/table/standalone.html?fixture=NAME`,
  fixtures in `bridge/web/app/table/fixtures/`). Use these to stage perfect, repeatable shots (e.g. `bigboard`,
  `attack`, `target`, `priority`, `qa-attach`).

---

## 5. Site map

Single-page home with deep sections, plus a few real pages:

| Route | Purpose |
| --- | --- |
| `/` | the showcase (section 6) |
| `/download` | platform picker, file sizes, SHA-256, install steps for Windows and Android, SmartScreen explanation, system requirements, release notes link |
| `/features` | the complete, searchable feature list grouped by area (Table, Rules & automation, Deck Lab, Formats, Online, Android, Accessibility, Sound) |
| `/guide` | "How to play in Proliferate": first game in 5 steps, controls, keyboard shortcuts (from the app's own help), FAQ |
| `/changelog` | rendered from `docs/release-notes/` |
| `/feedback` | short form + link to GitHub Discussions/Issues (section 8.4) |
| `/privacy` | exactly what is measured and why (section 8) |
| `/press` | logos (all bloom lockups, light/dark), icon PNGs, 6 hero screenshots, two-sentence and one-paragraph descriptions, Fan Content notice |
| `/404` | on-brand, with a "draw again" card flip and links home |

Header (sticky, glass): logo, Features, Download, Guide, Feedback, sound toggle, and a gold **Download free** button
that stays visible. On mobile: compact header + a bottom "Download free" bar that appears after the hero.

---

## 6. The home page, section by section

### 6.1 Hero
- **Left:**
  - an eyebrow in small caps: "FREE COMMANDER SIMULATOR";
  - headline (heading font, large): **"Your Commander pod, any time."** (Codex may offer 2-3 alternates in a comment);
  - one-line sub: "Play four-player Commander against smart AI rivals, test your decks over hundreds of games, and play
    friends online. Free on Windows and Android. No ads. No account."
- **Buttons:**
  - primary gold "Download for Windows". Auto-detect the OS, and on Android say "Get the Android app";
  - secondary "Watch it play" (scrolls to the demo);
  - a tiny line under them: "Free forever · Optional tips never unlock anything".
- **Right:** the **living table**. A looping, silent video of a real 4-player game, inside a tilted 3D frame with a gold
  rim light. Over it, 2-3 annotation chips fade in at the right moments ("Attack arrows show every attacker", "The stack
  shows what's waiting", "Your commander's tax, tracked for you").
- Background: rune circle, gold dust, vignette.

### 6.2 Proof strip
Four counters that animate up once, every number read from the repo:
- precons included (184, from the app's precon list);
- formats (count them);
- "100% free";
- "PC + Android".

No fake player numbers.

### 6.3 Interactive demo: "Try the table"
The centre-piece: a real, playable taste in the browser.
- **Preferred:** embed the app's own table in an iframe in **fixture mode** (`standalone.html` with a curated
  fixture), so visitors click real cards, see the real targeting arrows, hover previews and the stack. Wrap it in a
  guided overlay of 3-5 steps:
  1. "Click Lightning Bolt";
  2. "Choose a target: the arrow follows you";
  3. "Watch it go on the stack";
  4. "Let it resolve".

  Each step plays the matching app sound when sound is on.
  - Verify the standalone table works with no game server.
  - Card images load from Scryfall's image CDN as in the app: follow Scryfall's image guidelines (no cropping of the
    copyright line, credit Scryfall) and lazy-load.
  - If a fixture needs a server for an action, script that step instead of faking a rules result.
- **Fallback** (if embedding the real table is not reliable): a hand-built mini-board with three original
  placeholder cards (no real card art) and the same guided steps, clearly labelled "A taste of the table".
- Under the demo: "That was one click. The full game does the rules for you: priority, the stack, triggers, combat
  damage, commander damage and tax." Then a Download button.

### 6.4 Feature chapters (scroll story)
Each chapter is one row: media on one side, text on the other, alternating. Each has a 3-word heading, two sentences,
three short proof points and a real loop or screenshot:
1. **A real Commander table.** Four-player pods, commander zone, tax and damage tracked, attack arrows, the stack,
   priority stops you set per step, undo, hold priority, "End turn".
2. **It knows the rules.** Forge's rules engine (34,000+ card scripts), plain-English prompts, choices that are
   never answered for you (e.g. Norin the Wary's return, "may" abilities, replacement effects), smart auto-pay that
   keeps your instant-speed mana open.
3. **Deck Lab.** Import any list (paste from any site), mana curve and the real curve, colour sources, sample hands,
   mulligan practice, optimise suggestions, then "Test vs AI": hundreds of games with win rates and honest ranges.
4. **Every way to play.** Commander, Duel, Team battle, Brawl, Oathbreaker, Planechase, Archenemy (confirm the
   list in code); 184 precons ready to play; your own decks from the Library.
5. **Play your friends.** Host or join online lobbies (confirm the exact flows: LAN, relay, invite code), spectate,
   reconnect mid-game.
6. **In your pocket.** The Android app: the same engine on the phone, a table rebuilt for touch (drag to play, tap
   to target, works upright and sideways). Show the phone shots in a realistic phone frame (generic, no brand).
7. **Made to feel good.** Original music and 61 kinds of recorded-and-crafted sound effects; offer a "Hear the menu theme"
   button and a small sound board (6 sounds: cast, attack, resolve, draw, shuffle, victory), all off until clicked.

### 6.5 Comparison: "Why Proliferate"
A plain, fair table against playing paper alone or other free simulators in general terms ("vs other free simulators").
Never name or disparage another product; only state what Proliferate does: AI opponents, Deck Lab testing, phone
app, no account, free.

### 6.6 Download block
- Big panel with two cards, Windows and Android, each with:
  - its size;
  - the version (from `version.txt` / the release);
  - "What you get";
  - the button.
- Under them: system requirements (from README: Windows 10/11 64-bit, 8 GB RAM recommended, works on 4 GB; Android
  version from `android/app/build.gradle*`), then "Verify your download" (SHA-256) and "Why Windows shows a warning"
  (unsigned app, More info → Run anyway).

### 6.7 Feedback invite
"Tell us what to build next." A short form (section 8.4), plus a link to the GitHub discussions. Make it feel like
being part of the project, not a support ticket.

### 6.8 FAQ (accordion)
- Is it really free?
- Is it official? (no: Fan Content notice)
- Do I need an account?
- Does it work offline?
- Which cards are supported?
- Can I play my own decks?
- Is my data collected? (link to privacy)
- Mac / iPhone? (be honest: not yet)
- How do I report a rules bug?

### 6.9 Footer
Logo, links, source code, Forge credit, Fan Content notice, privacy, press kit, "Support the project (optional)" with
Ko-fi.

---

## 7. Technical standard

- **Stack:** [Astro](https://astro.build) (static output) + TypeScript, vanilla web components or small Preact islands
  only where interaction is needed (demo overlay, sound, counters, OS detection). No jQuery, no heavy UI kits, no CSS
  frameworks that fight the tokens; plain CSS with the copied tokens and CSS layers.
- **Budgets** (mobile, first load):
  - HTML+CSS < 60 KB gz;
  - JS < 90 KB gz before the demo is opened;
  - LCP < 2.0 s on 4G;
  - CLS < 0.02;
  - INP < 150 ms.

  Videos load lazily with posters; the hero video starts after LCP.
- **Responsive:** design at 360, 412, 768, 1024, 1366, 1920 widths. Nothing cut off, nothing overlapping, tap targets
  >= 44 px, readable at 200% zoom.
- **Accessibility:**
  - semantic landmarks, one `h1`, skip link, visible focus (the app's `--focus` ring);
  - captions or transcripts for any video with meaning;
  - colour contrast AA (AAA for body text where possible);
  - every motion has a reduced-motion version;
  - the demo works by keyboard.
- **SEO and sharing:**
  - per-page titles and descriptions;
  - Open Graph and Twitter cards (1200x630 image made from a real table shot with the logo);
  - JSON-LD `SoftwareApplication` (name, operatingSystem "Windows, Android", offers price 0, no fake ratings);
  - `sitemap.xml`, `robots.txt`, canonical URLs.
- **Quality gates in CI:**
  - type check;
  - Lighthouse CI (budgets above);
  - Playwright smoke tests: every route renders, download links resolve, the sound toggle stays silent until clicked,
    the demo's guided steps complete;
  - an HTML validator;
  - link check.
- **Structure:** `site/src/pages`, `site/src/components`, `site/src/styles`, `site/public/media` (generated),
  `site/scripts/copy-assets.mjs` (copies logos, icons, card back, chosen sounds and music from `bridge/web/app/assets`
  at build time), `site/README.md` (how to run, build, deploy, update the release info).

---

## 8. Measurement (what the owner wants to see)

### 8.1 Tool
Use **PostHog Cloud (EU region)** as the single analytics tool:
- page views;
- engaged time;
- scroll depth;
- clicks / autocapture;
- funnels;
- heatmaps;
- surveys for feedback;
- optional session replay with all text masked.

Its free tier covers a launch comfortably.

- Configure it **cookieless**: `persistence: 'memory'`, `disable_session_recording` unless the owner turns replay on,
  `mask_all_text: true` and `mask_all_element_attributes: true` for any replay, IP capture off ("discard client IP
  data" in project settings).
- Respect `navigator.doNotTrack` / Global Privacy Control: if set, load nothing.
- Load the script after first paint.

With no cookies and no personal data, no consent banner is needed in most places. Still, the Privacy page must say
exactly this, and the footer must have a "Turn off analytics" toggle that stores an opt-out in `localStorage`.

(Lighter alternative if the owner prefers simplicity over heatmaps/replay: Umami Cloud or Plausible, same event names.)

### 8.2 Events (exact names, all with `page` and `utm_*` properties)

| Event | When | Extra properties |
| --- | --- | --- |
| `$pageview` | every route | referrer, utm_source/medium/campaign/content |
| `engaged_time` | on page hide | seconds visible and active (stop counting after 30 s idle) |
| `scroll_depth` | at 25/50/75/100% | percent |
| `cta_click` | any Download / Watch / Try button | `cta` (hero_download, header_download, demo_download...), `os_guess` |
| `download_click` | a real file link is followed | `platform` (windows/android), `version`, `size_mb` |
| `demo_start` / `demo_step` / `demo_complete` | the guided demo | `step` number, `seconds` |
| `video_play` | a feature loop starts (in view) | `chapter` |
| `sound_on` / `music_play` | sound toggle / theme button | |
| `section_view` | a home section is 50% visible for 1 s | `section` |
| `faq_open` | an FAQ item opens | `question` |
| `outbound_click` | source code, Forge, Ko-fi, Discussions | `href` |
| `feedback_submit` | the feedback form is sent | `rating` (1-5), `wants` (tags), no free text in the event itself |

### 8.3 Downloads
Count downloads two ways:
- the `download_click` event;
- the official download counts of the release host (GitHub Releases' `download_count` per asset).

Add a tiny script `site/scripts/release-stats.mjs` that prints download counts per asset and version from the GitHub
API, so the owner can compare clicks with real downloads.

### 8.4 Feedback
- A 3-question form on `/feedback` and in the home section, built with PostHog Surveys (or a static form posting to
  Formspree if surveys are off):
  - How likely are you to try it again? (1-5)
  - What should we build next? (tags: Mac, iPhone, more formats, better AI, online, deck tools, other)
  - Anything else? (free text, optional)
- Free text is stored only in the survey tool, never in analytics events.
- Also link "Open a discussion on GitHub".

### 8.5 Tracking forum posts
Every link the owner posts gets UTM tags. Ship `site/LINKS.md` with a ready table, for example:
- `https://<domain>/?utm_source=reddit&utm_medium=forum&utm_campaign=launch&utm_content=r_edh`
- `...utm_source=mtgsalvation&utm_medium=forum&utm_campaign=launch`
- `...utm_source=discord&utm_medium=community&utm_campaign=launch&utm_content=<server>`

Also add a PostHog dashboard spec, "Launch":
- visitors by `utm_source`;
- the funnel landing → demo_start → download_click;
- median engaged time by source;
- scroll depth by source;
- top clicked CTAs;
- downloads per platform per day;
- feedback score.

---

## 9. Hosting and deploy

- **Website:**
  - **Cloudflare Pages**, connected to the GitHub repository, root `site/`, build `npm ci && npm run build`, output
    `site/dist`;
  - free, global CDN, HTTPS, preview deploys per branch;
  - custom domain through Cloudflare Registrar (at cost).
- **Download files:**
  - Pages has a 25 MB per-file limit, so the files (Windows zip ~110 MB, APK ~50 MB) are **not** put on Pages;
  - they are served from **GitHub Releases** of the public `Proliferate` repository, the same place the app already
    checks for updates (`release.properties`). The site's download buttons link to the latest release assets;
  - read the version, file names, sizes and SHA-256 at build time from the release's `latest.json` (fallback:
    `version.txt`), so a new release only needs a site rebuild. The rebuild can be triggered by a release webhook or
    manually.
- **Headers:**
  - strict Content-Security-Policy, allowing only self, the analytics host and the Scryfall image CDN for the demo;
  - HSTS, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy` minimal;
  - long cache for hashed assets.

---

## 10. Definition of done

- Every section in 6 exists with real media, real numbers and working buttons.
- All routes pass the CI gates in 7, and Lighthouse targets are met on mobile and desktop.
- The analytics events in 8.2 fire correctly (show a test session in the PostHog live view), DNT/GPC and the opt-out
  turn them off, and no cookies are set (check DevTools > Application).
- The download buttons fetch the real release files; the SHA-256 shown matches the files.
- Fan Content notice, Forge credit and Privacy page are present and accurate.
- Nothing outside `site/` was changed.
- `site/README.md` explains run/build/deploy and how to update after a release; `site/LINKS.md` has the UTM links.
- Hand-off note for the owner listing anything that still needs a decision (domain name, PostHog project key, whether
  to turn on session replay).

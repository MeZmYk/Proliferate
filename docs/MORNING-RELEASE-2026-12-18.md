# Good morning: Proliferate 0.2.1 after the overnight QA

Written overnight, 2026-12-17 → 18. Read section 1, do section 2 if you want to try it yourself, then follow section 3
to publish. Full test results: `docs\QA-RESULTS-0.2.1.md`. The test plan with every check: `docs\QA-PLAN-0.2.1.md`.

**Nothing is committed, signed, pushed or published. Those steps are yours.**

---

## 1. Where it stands

**The file to ship:** `E:\Proliferate\dist\Proliferate-0.2.1-windows.zip`

| | |
| --- | --- |
| Built | 2026-12-18, 13:35 (the 05:15 build plus the louder sound scale and your signature; items 9 and 10 below) |
| Size | 112,418,748 bytes |
| SHA-256 | `b2e449510243a0518ce2d17062c530a31c659ebeac9745afb37c63bd638aeaae` |
| Flavour | Public: Play with friends shows "Coming soon" |
| Approved | By you, 18 Dec: the 11:31 sound build, then "do it all" for the signature; this 13:35 file is the 0.2.1 release file |

Checked again before release: online play off (`online=off` in the app's own settings file); no personal decks (the
only deck is the sample `example-mutant-menace.txt`), no settings, logs, records, email or keys in the zip.

**Final confirmation pass on the 05:15 file (identical except the two sound files): clean. No blocker, no major new problem.**
- **Rules:** all 212 existing tests and all 131 newer ones pass on the final code, first time.
- **The zip, end to end:** size and SHA-256 match; contents right; ready in 5.5–5.8 s; import → Deck Lab → change
  commander → Play this deck → game → concede → Save log → Watch AI all work; Commander by default on 16 of 16 starts;
  closes in 16–18 s; unzipping over the used folder keeps decks and settings.
- **The table:** 0 wrong cards under the pointer in 36 crowded-board sweeps; 0 wrong clicks attacking and blocking
  with 16 creatures; a 58-turn game played through with no errors.

### What the night found and fixed

**Your bugs from last night**
- **Commander box missing, 20 life.** Two causes, both fixed. One click on Constructed was remembered for ever, even
  across restarts. And a commander picked in the Commander box was never saved into the deck file. Now Play and Deck
  Lab open on Commander every time (40 life, three rivals), other formats are one click away and never remembered,
  the pick is saved, and a Commander game can't start without a commander.
- **Game stuck on "Connecting…".** The app no longer shuts down when Edge restarts itself.
  (There is a second, separate cause on this PC that is not in the app: see point 4 under "Things you should know".)
- **Deck Lab not responding.** Card lookups no longer use every connection; Optimize opens in about 1.4 s (was 7–9 s).
- **Gold lines on the battlefield.** Gone.
- **Pariah's Shield.** The rules engine is right: all damage dealt at once goes to the equipped creature. A first
  striker deals its damage earlier, kills the creature, and the rest hits you. Two permanent tests now prove both.

**Found by the testers**
- **AI opponents often never cast their commander** (11 of 40 seats in 10 games). Fixed in the engine: 2 of 40 now,
  and the only commander the AI still skips is The Mimeoplasm.
- **Illegal decks said "Ready to play".** Every problem is now listed.
- **Unsaved Deck Lab edits vanished** when another deck was opened. It now asks Save / Discard / Cancel.
- **Deck names with "+"** (for example "Tymna + Thrasios") couldn't be opened. Fixed.
- **Crowded boards:** with 16 creatures in a row, clicks landed on the wrong card (14 of 16). Fixed: 0 wrong.
  Opponents' rows no longer spill out of their panels.
- **Clicking a creature that isn't a legal target** aimed the spell at its controller instead. Fixed: it does nothing.
- **Closing the window during a Test vs AI run** kept the app alive until the test ended (half an hour in one run),
  locking the folder. Now the test is stopped, finished games are kept, and the app exits in about 20 seconds.
- **The Duel chip** leaked 20 life into 4-player games; **"match my bracket"** dealt the same precon three times;
  **Optimize** cut Doubling Season from a counters plan. All fixed.
- About 40 smaller things: cut-off buttons, overlapping labels, stale messages, wording.

**New since you went to bed**
- Hover any counter in a player's corner for an instant explanation.
- Commander damage you deal shows in red on that opponent, also on the small tabs in Focus view.
- **Save log** in the Log panel and on the end-of-game screen: the whole game as a text file (players, decks,
  commanders, commander damage, who went out and why, every spell, every deck list, the play-by-play).
- Faster start: about 6 seconds to ready on later starts (was 11–17).
- Links (Ko-fi, GitHub, Scryfall) open in your default browser.

**Rules tests:** the existing 212 pass on the final code, plus the new permanent tests (131 run by name): Commander rules, multiplayer,
combat keywords, damage replacement, counters, triggers, mana payment, and 42 of the most-played Commander cards.
No rules bug was found, apart from one auto-pay quirk (now fixed).

### Things you should know

1. **AI opponents play differently now.** They cast their commander before combat instead of holding it for the
   second main phase. That is the fix, and 40 test games looked normal, but it is a change in how every AI game
   feels. To undo it: restore `backups\2026-12-18_engine\forge-jar-before.jar` over
   `engine\forge\forge-gui-desktop\target\forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar` and rebuild
   (you would also lose the faster start).
2. **Closing takes about 17–20 seconds**, not 5. That is the price of never shutting down mid-game. The README in the
   zip now says to wait about 20 seconds before unzipping a new version over the folder.
3. **The zip was rebuilt three times overnight (00:26, 02:48, 05:15).** Each confirmation pass was run on the
   finished file. The 02:48 pass found that the crowded-board fix had broken something new: a creature with an aura
   or equipment attached, in an overlapped row, could only be picked on a narrow strip. That was fixed and the zip
   rebuilt at 05:15, together with four small leftovers (see fix 20 in the results file).
4. **This PC's local networking stalls now and then, and it isn't Proliferate.** A few times overnight (about
   05:45, 06:00, 06:15, 06:30, 07:21), every local connection on the PC failed for one to three minutes. It also
   happened with no Proliferate running at all, against two unrelated tiny test servers. In the app it looks like a
   page or a game start hanging ("Connecting…") and then carrying on by itself; the game always resumed. I could not
   find the cause (nothing in Windows' event logs). If you see a hang like that, note the time and tell me: with you
   at the PC I can look at what is running at that moment (security software, a VPN or network driver are the usual
   suspects).
5. **Two tester slips on your desktop.** One opened a Scryfall "page not found" page in your default browser. One
   sent a single test mouse click (upper left part of the screen) that may have landed on whatever
   window was in front, because Windows would not bring the test window forward. Nothing else opened or was clicked,
   and no sound was played.
6. **Nine Deck Lab tests could not run** because they need your own deck file in `my-decks`, which the testers were
   told not to open. To run them: in PowerShell in `E:\Proliferate`,
   `java bridge/Launcher.java test optimizerScores optimizerStyles optimizerPlan optimizerInsights optimizerSynergy insightsConsent insightsCache labLadderSwaps labDamagedCaches`.
7. **Not tested:** phone layouts and the Android app (the web files they share changed), a start with no internet, a
   real click on an external link, the friends build. The friends zip and the Android APKs are still the old 0.2.0
   builds: don't ship those from `dist\`.
8. **Left as they are:** at 1366 wide with about 40 creatures per opponent in All view, cards become thin slivers
   and some can't be clicked as targets (click that opponent's panel for Focus view, where all of them can); the
   bottom edge of the cards in your lowest row doesn't respond to the pointer; two toasts overlap the turn banner by design; the saved log doesn't note a commander
   returning to the command zone (the engine doesn't log it); Forge's AI can take minutes on one turn with a huge
   board (seen once in 40 games).
9. **Sound scale changed at 11:31 (your request).** Every volume slider now starts at 100%. 50% plays as loud as
   100% did before; 50–100% is a boost, up to twice as loud, with a limiter so it doesn't crackle. Saved settings
   convert once and keep their loudness (an old 100% shows as 50%). Only `audio.js` and `audioui.js` changed; checked
   muted on the rebuilt zip (new player, converted settings, a reload, a slider change, a muted player). The other
   checks were run on the 05:15 build; the 05:15 zip is kept in `backups\2026-12-18_sound-boost\`.
10. **Your signature (13:35, your request).** "Original Proliferate by Smiles" on About & Help → Credits, in the
   zip's README.txt and in a new `NOTICE.md` (shipped as NOTICE.txt), which adds a GPL section 7(b) term: copies must
   keep that credit. "Copyright (C) 2026 Smiles" in the header of your 88 source files (Tyler Domingue's notices in
   his bridge files are untouched; he is credited in NOTICE.md only, never on a screen). All 202 music and sound files
   carry your tags (decoded audio checked identical, file by file). A maker line opens every launch log, and 7 quick
   clicks on the sidebar logo show a hidden "made by" card. The About screen no longer claims the sound effects use
   no recordings (they are built from CC0 recordings). Checked muted on this zip: every screen loads without errors,
   the credit and the egg work, no name but Smiles on any screen, music decodes to the same length, zip still public
   build with only the sample deck. How to search for copies: `backups\2026-12-18_signature\CANARIES-PRIVATE.md`
   (never committed). The 11:31 zip is kept in the same folder.

---

## 2. Try it yourself first (10 minutes)

1. Close Proliferate and wait 20 seconds.
2. Rename `Desktop\Proliferate` (keep it as a fallback), or unzip over it: both work now.
3. Extract `E:\Proliferate\dist\Proliferate-0.2.1-windows.zip` to the Desktop and start `Proliferate.exe`.
4. Your "Gary" deck: open it in the Deck Lab, pick the commander in the Commander box, **Save**. The Home tile
   should now show the commander's art. Press **Play this deck**: Commander, 40 life, three rivals, your commander
   in its box.
5. In the game: hover the counters in a player corner, hit someone with your commander (red number on their panel),
   open the Log and press the download button next to the X.

If anything looks wrong, tell me what you did and I'll look at the log.

---

## 3. Publish (your steps, in order)

### 3a. Before anything goes public

| # | Step | Why |
| --- | --- | --- |
| 1 | **Commit email: done (18 Dec).** This repository now commits as your GitHub no-reply address (set for this repository only), and the one existing commit was re-authored with it: same files, same date. Still to do on your side: on GitHub → Settings → Emails, tick "Keep my email addresses private" and "Block command line pushes that expose my email". Because the first commit was rewritten, GitHub Desktop will say the branch has diverged: at step 5 use **Force push origin** (Repository menu) the first time, not Pull. Other repositories on this PC still use your Gmail address. | Privacy |
| 2 | **Screenshots of your decks: replaced (18 Dec).** `docs\edhrec-pitch\1-home.png` to `4-decklab-optimize.png` showed your Firesong decks and the name of a private notes file; the website used 3 and 4 (Real curve, Optimize). They are now fresh shots from the release build: a new player's Home, and the Peace Offering precon (Ms. Bumbleflower) in the Deck Lab. The website's image sizes were rebuilt from them. Originals in `backups\2026-12-18_screenshots\`. The first commit was rewritten with the new images too (your OK, 18 Dec), so the old ones are not in the history you push; the same force push as step 1 covers it. | Privacy |
| 3 | **Decide which working notes go public.** I already kept out the 2.2 GB of audit screenshots and the two QA notes that contain this PC's user folder (added to `.gitignore`; the 11 images the website needs are kept). Still included unless you say otherwise: `docs\TONIGHT-LAUNCH-PLAN.md`, this file, `docs\QA-RESULTS-0.2.1.md`, `docs\NAME-IDEAS.md`, `docs\DONATIONS.md`, `docs\WEBSITE-BUILD-PROMPT.md`, the older QA round reports (they mention your deck names), `progress.md`. None contains a secret. | Your call |

The scan found **no keys, passwords or tokens** anywhere in what would be committed.

### 3b. Release

| # | Step | Who |
| --- | --- | --- |
| 4 | **Sign the zip.** PowerShell in `E:\Proliferate`: `powershell -ExecutionPolicy Bypass -File tools\release\make-release.ps1`. It writes `dist\latest.json` and `dist\release-notes-0.2.1.md`. Check that the SHA-256 it prints matches the one at the top of this file. | You (it uses your private key) |
| 5 | **Commit and push** in GitHub Desktop. Summary: `Version 0.2.1`. Look through the changed-files list first: about 100 changed and 300 new files (rules tests and boards, the website, the Android project, docs). This first push must be a **force push** (Repository → Force push origin), because the first commit was re-authored in step 1; never choose Pull here, which would bring the old Gmail-authored commit back. | You |
| 6 | **Make the repository public** (github.com/cmiles7888/Proliferate → Settings → General → Danger Zone → Change visibility). Tick **Issues** and **Discussions**; add an **Ideas** category in Discussions. | You |
| 7 | **Create the release:** Releases → Draft a new release → tag `v0.2.1` → title `Proliferate 0.2.1` → paste `dist\release-notes-0.2.1.md` → attach **only** `Proliferate-0.2.1-windows.zip` and `latest.json`. Never attach a friends zip or a 0.2.0 file. Publish as the latest release. | You |
| 8 | **Accounts for the website: done (18 Dec).** Cloudflare is set up. PostHog is on US cloud, so the site was switched to PostHog US (sender, security rules, privacy page); the public key is saved in `site\.env` (git-ignored) and the site's static, smoke and privacy tests pass with it. Optional later: Formspree for the feedback form. | You |
| 9 | **Build the live website:** tell me the site address (`https://proliferate.pages.dev` unless Cloudflare gives you another) and the PostHog key. I build it with the download switched on (it re-downloads the release and checks its size and SHA-256) and run the site tests. | Claude |
| 10 | **Upload the site:** Cloudflare → Workers & Pages → Create → Pages → Upload assets → project `proliferate` → drag in `E:\Proliferate\site\dist` → Deploy. | You |
| 11 | **Check it like a stranger** (phone on mobile data): the page loads, Download gives the 0.2.1 zip, it unzips and runs. | You + Claude |
| 12 | **Post**, with one tagged link per place (table in `docs\TONIGHT-LAUNCH-PLAN.md`, Part 6). Read each community's self-promotion rules first, and say up front that Windows shows a "protected your PC" warning (More info → Run anyway). | You |

### If something goes wrong after publishing
- **Bad download:** edit the GitHub release and remove the zip and `latest.json` (apps stop seeing the update); tell
  me and I rebuild the site with the download off.
- **Bad site deploy:** Cloudflare → your Pages project → Deployments → previous one → Rollback.
- **Every file changed overnight has a backup** under `backups\2026-12-18_*` and `backups\2026-12-17_*`.

---

## 4. After the release (not today)

- A friends channel in the updater: once the repository is public, a friends build would update itself to the public
  build and lose Play with friends.
- The table's biggest remaining speed item: about 150 CSS rules that make crowded boards slow on weak laptops.
- Licence texts readable inside the app; a "server has stopped" screen that appears as fast on visited screens.
- Rebuild the friends zip and the Android APKs from this code as 0.2.1.

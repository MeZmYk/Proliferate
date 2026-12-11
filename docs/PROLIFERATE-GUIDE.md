# Proliferate: quick guide

Proliferate is a free desktop table for playing your decks against Forge's AI, plus a deck lab with an AI test-runner built in. It was called Stackwise before version 0.2.0.

## Start it
- **Packaged app:** `dist\Proliferate\Proliferate.exe` (the whole `dist\Proliferate` folder is the download). The first start reads the card database (a few seconds). It opens in its own window.
- **From the project:** double-click `app.bat` (builds, then opens the same app).
- **Your decks** live in `Documents\Proliferate\decks` (packaged app) or `my-decks\` (project). Test reports go to `Documents\Proliferate\results`.
- **Upgrading from Stackwise:** on its first start Proliferate copies everything in `Documents\Stackwise` to `Documents\Proliferate` (only if the new folder does not exist yet). The old folder is never moved or deleted. Settings, recent decks and drafts stored by the app window carry over unchanged.
- **Switches (tests):** `PROLIFERATE_NO_WINDOW=1` (server only), `PROLIFERATE_PORT` / `PROLIFERATE_WS_PORT` (other ports), `PROLIFERATE_IDLE_EXIT` (seconds, 0 = never). The old `STACKWISE_*` names still work.

## Play a game
1. **Play**: pick your deck (My decks, paste a list, or a precon).
2. Choose 1–3 AI opponents (random, a precon, or a pasted list) and press **Start game**.
3. On the table:
   - **Glowing cards** can be played: gold = you can afford it, grey dashed = Forge isn't sure. Click a card to play it; a card with several abilities opens a small menu showing costs.
   - **Targeting**: an arrow follows your mouse; valid targets glow. Click one, Esc cancels, Tab cycles through targets.
   - **Attacking**: click your creatures, or use "All → player". Click an opponent's panel to change who you attack.
   - **Blocking**: click an attacker, then your blocker(s), or drag a blocker onto an attacker.
   - **Space** = pass / next / resolve. **E** = End turn (still stops if you're targeted or attacked). **H** = Hold priority (respond to your own spell). **R** = Resolve all.
   - **Hover** a card for its full text; **right-click** pins a detail panel.
   - The line above the main button says **why** the game stopped for you.
   - **Concede** is top right. After a game: **Rematch** or **Exit**.

## When the game asks you to act (smart stops)
- **Your turn:** it stops in your main phases.
- **Opponents' turns:** it stops only when you can actually respond and something matters: you're targeted or attacked, a board wipe hits everyone, or it's the end step right before your turn.
- **When it stops,** it shows everything you could do, so it never skips your abilities.
- Change any of this in **Settings → Stops**, or click a step on the phase rail.

## Deck Lab
- **Typo fixes:** paste or edit a list; unknown cards get "did you mean" buttons.
- **Overview:** card count, lands, average mana value, colors, mana curve and types.
- **Sample hand:** draw 7, mulligan, draw the next card.
- **Test vs AI:** run many games against AI decks (your buddy's tester, built in). It shows win rate with an honest range, how games ended, mana per turn, and per-card stats (correlation, not proof). It can be cancelled.

## Updates
- **New cards:** once a day Proliferate asks Forge's GitHub whether new or fixed card scripts exist. If they do, a
  small notice says so, for example "42 new cards available (from Forge)". Pick **Install** or **Later**. Restart
  the app to use them. To skip the question, turn on **Settings → Card updates → Install new cards automatically**.
  Offline? It tries again at the next start.
- **New versions:** once a day (or with **Settings → App updates → Check now**) it looks for a new Proliferate.
  "Proliferate 0.3.0 is available" offers **What's new** and **Download**. The download is checked (SHA-256 and the
  release signature) before anything is installed. Then pick **Restart to update**. The app closes, installs the new
  version and opens again. Your decks, results and settings are kept. The previous version stays in
  `previous-version\`, and a failed update puts it back by itself.
- "Updates not set up yet" / "Updates not available yet": nothing has been published for everyone yet. You can always
  unzip a new download over a fresh folder by hand.

## Support
The app is free; nothing is locked. The Support page and a small banner (after 5 sessions, never during a game) link to a tip page once the owner sets the links in Settings (`#/settings?owner=1`). Recommended: Ko-fi (0% fee on one-time tips), GitHub Sponsors as backup. See docs\DONATIONS.md.

## Build the download
`powershell -ExecutionPolicy Bypass -File tools\package-app.ps1 -Zip` makes `dist\Proliferate-<version>-windows.zip` (the version comes from `version.txt`). For a release, run `tools\release\make-release.ps1` next: it signs the zip and writes `latest.json` (see docs\GITHUB-SETUP.md). Add `-OwnerDecks` to include all your decks as starter decks; without it, a public build gets 3 examples.

Unofficial fan project, not affiliated with Wizards of the Coast. Card images come from Scryfall at runtime; the rules engine is Forge (GPL-3.0).

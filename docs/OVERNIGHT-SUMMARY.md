> Note (2026-12-10): the app is now called **Proliferate** (formerly Stackwise); see docs/PROLIFERATE-GUIDE.md.

# Overnight build summary (2026-12-10)

## Try it
- **The download:** `dist\Stackwise-0.1.0-windows.zip` (142 MB, built 05:58). Unzip it anywhere and double-click `Stackwise\Stackwise.exe`.
  - It bundles its own Java, the Forge rules engine and the updated card database.
  - It opens in its own window (Edge/Chrome app mode, no browser bars).
  - Your decks are already in `Documents\Stackwise\decks`.
- **From the project folder:** double-click `app.bat`.
- **How to play:** `docs\STACKWISE-GUIDE.md`.

"Stackwise" is a placeholder name; tell me what you want it called. No "Magic"/"MTG" appears in the name or UI, which keeps it inside Wizards' fan rules.

## What it is
| Area | What you get |
|---|---|
| Home | Play / Play my last deck vs 3 AI, recent decks with commander art, game status with Rejoin |
| Play setup | Your deck (My decks, paste, precon), 1–3 AI opponents (random / precon / pasted), Commander or 1v1 Constructed, optional Strong AI, deck check with "did you mean" fixes before you start |
| Table | 4-player layout. Arrow targeting, glowing playable cards, hover + pinned card inspection, grouped lands/tokens, combat with Attack all / drag-to-block / damage split, every Forge question as a clean dialog with card art. Smart stops tell you WHY the game stopped. Hold, Resolve all, End turn. Concede, Rematch, a "While you were away" summary, a game log, reconnect after a reload |
| Smart stops | Never skips your options. On opponents' turns it stops only when you can really respond and you're targeted/attacked, a board wipe happens, or it's the end step before your turn. A notice when you're targeted while tapped out. Answer-once memory (trigger order, "Always target X with Y", yes/no) |
| Deck Lab | Live deck check, curve/colors/types, sample hand + mulligan, Test vs AI (your buddy's tester, built in) with win-rate ranges, per-card stats, mana per turn, cancel |
| Card updates | Settings → Card updates: pulls new/changed card scripts from Forge on GitHub, validates them against this engine, installs with a backup/undo. First run installed 143 cards + 20 sets (e.g. Shai-Hulud, Abyssal Lotus) |
| Support | Free forever. Support tab plus a small banner (after 5 sessions, never in a game). Links are empty until you add yours (`#/settings?owner=1`). Recommended: Ko-fi (0% fee on one-time tips), GitHub Sponsors as backup (`docs\DONATIONS.md`) |
| Speed | AI thinks at most 2 s per decision (3 s with Strong AI). An optional 0.6 s pause after each opponent spell so you can see it |

## How it was built
1. **Research:** `reports\Best MTG client research.md`, plus `reports\Player feedback tracker.md` (220 player complaints and wishes, each mapped to a fix).
2. **Build:** parallel builders for the server, the app screens and the table.
3. **Four play-test rounds** by a tester playing full games through the real app, each followed by a fix round (`docs\QA-ROUND1..4.md`).

| Round | Issues found | Notes |
|---|---|---|
| 1 | 39 (3 blockers) | |
| 2 | 25 (0 blockers) | |
| 3 | 25 (1 blocker: a lost decision, since fixed) | |
| 4 | Mostly polish, all fixed | About 160 decisions with none lost; your Irulan draw steps cost 0 clicks once orders/targets were remembered; 0 JavaScript errors |

The full test suite (27 live tests) passes after every round.

## Known limits / next
- Mode choices (Charms) can't be cancelled once chosen (Forge itself doesn't allow it).
- AI turns can stretch to 16–20 s late in big games (Forge AI). The 2 s cap helps, but the AI itself is the next lever.
- **Card updates install scripts only.** Cards that need new engine code (105 in the first check) wait for an engine update.
- **Not built yet:**
  - online play with friends
  - loop shortcuts
  - undo
  - sound
  - a proper installer and auto-update
  - a mobile layout
- Test reports and backups from tonight are in `backups\2026-12-10_*`.

## Also done tonight (outside the app)
- **AI Center:** everything now points at your 3090; AI box dependencies are removed (backups in `E:\AIBOX_Linux\backups_box\pc_3090_only_20261209`).
- **Shared chats:** Open WebUI runs on the 3090 with your 5 old chats restored. The phone, the desktop app and any browser on your Tailscale network share one chat history (`E:\OpenWebUI\README-SHARED-CHATS.md`).
- **Still open:** rescuing the phone's recent chats.

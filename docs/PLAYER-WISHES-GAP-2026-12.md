# Player wishes: gap analysis (2026-12-10)

**What this is.** A check of what players of MTG Arena, MTGO, Forge/NeoForge, XMage, Cockatrice, the web playtesters and other digital card games asked for in 2025–2026, compared against what Proliferate already does. It is not a repeat of earlier research. I read these first and only list something here when it is still open in the code today or when there is new 2025–2026 evidence:
- `docs/WISHLIST-AUDIT.md` (220 tracker rows plus a top 25)
- `docs/QA-ROUND5-REFINE.md` (rounds 6–8)
- `docs/PROLIFERATE-GUIDE.md` and `docs/TESTER-REVIEW-2026-12-09.md`
- `MTGsimV2/reports/Best MTG client research.md`
- `MTGsimV2/neoforge-research/00-SUMMARY.md`

**How "still open" was checked.** By grepping the current code, not the docs (2026-12-10). Some examples:
- `table/table.js:2446` still shows "Undo is not available yet".
- `views/play.js:79` has "Best of three" disabled.
- `views/home.js:20` shows "Team battle" as Coming soon.
- There are no hits for `startingLife`, `monarch`, `initiative`, `history.jsonl`, `uiScale`, `goldfish` (except the importer), `api/report`, `artMode` or `Brawl`.
- `views/settings.js:71-81`: Display has only animation speed and card size. Accessibility has only reduced motion and the colourblind palette.

**Path shorthand:**
- `T/` = `bridge/web/app/table/`
- `V/` = `bridge/web/app/views/`
- `C/` = `bridge/web/app/common/`
- `J/` = `bridge/src/mtgar/bridge/`
- `F/` = `engine/forge/`

**Effort:** S is up to 1 day, M is 1–3 days, L is more than 3 days.

**Tags:**
- **NEW:** not in the earlier research or audit.
- **AUDIT #n:** in the audit's top 25, still not built, with fresh evidence.
- **AUDIT Fxxx:** a tracker row that is still open.

**Source caveat.** Reddit (`reddit.com` and `old.reddit.com`) refused automated fetches, and site-restricted searches returned nothing usable. Reddit sentiment therefore comes in second-hand, through articles that summarise threads (mtgrocks, Draftsim, MTGAZone). The main sources are primary ones instead: the Wizards feedback forum, the Forge and XMage GitHub trackers (queried through the public API), official MTGO and Arena posts, and release notes. Vote and comment counts were read on 2026-12-10.

---

## Executive summary

Proliferate already covers most of what players complain about in other clients:
- smart stops with reasons
- graded pass keys
- remembered answers with badges
- target arrows and off-table galleries
- multiplayer Focus, Split and All views
- opponent pacing
- sound
- daily card updates and signed app updates
- a deck tester with confidence ranges

MTGO only shipped a dynamic action button in November 2025, and Proliferate already has one. Moxfield and Archidekt text import arrived in XMage in October 2025, and Proliferate already has that too. **Of about 60 recurring request themes, roughly 35 are fully or mostly covered** (see "Already covered").

Most of the remaining gaps sit in five areas:

1. **The 2025–26 Commander ecosystem moved to brackets.** Wizards ran 4 bracket updates between February 2025 and February 2026. XMage added bracket calculation (1.4.58, October 2025), and MTGO added bracket choice to Custom Match (November 2025). Proliferate has no notion of bracket or Game Changers. Yet "match my AI opponents to my deck's power" is exactly the problem an AI Commander client should solve.
2. **Forge already contains content the app doesn't expose:**
   - 377 puzzles plus a "How to play" tutorial puzzle (`F/forge-gui/res/puzzle`, `res/tutorial/HowToPlay.pzl`)
   - 6 AI profiles: Default, Cautious, Reckless, Hard, Hardest, Experimental (`res/ai/*.ai`)
   - 97 cube lists, including "Arena Powered Cube v7.0 2026-10"
   - 37 challenge scenarios
   - the game types Brawl, Oathbreaker, Two-Headed Giant, Planechase, Archenemy, Momir, Draft and Sealed (`F/forge-game/.../GameType.java:20-58`)
   - card names in 8 languages

   The bridge can already start a game from a puzzle-format board state (`J/LiveGame.java:73,161`). This is the cheapest new content available.
3. **Practice tools that playtesters expect** from Moxfield, Archidekt, Playgroup.gg and Forge's own "cheat" request (#7328, April 2025): a goldfish dummy, a sandbox panel and a set-up board. None of these exist yet.
4. **The mana and undo pain points keep recurring.** The Forge tracker has auto-pay complaints in May 2025, February 2026 and November 2026 (twice), plus a November 2026 request to light up lands for hand costs. Undo is still a toast.
5. **Accessibility and readability.** Requests for text scale, high contrast and keyboard or screen-reader play come up again across 2025–26: Forge #12862 and #12507, XMage #13569, the AccessibleArena mod for Arena (2026), and the Euronews piece of September 2026. A web DOM client is unusually well placed to lead here.

**Top 10 by value for effort:**
1. Commander brackets (deck badge plus bracket-matched AI opponents)
2. AI difficulty and personality from Forge's `.ai` profiles
3. Player designation chips: monarch, initiative, day/night, speed, ring, blessing
4. Game recap with a life graph, plus per-deck history
5. Goldfish and sandbox practice table
6. Puzzle mode, daily puzzle and tutorial
7. Text and UI scale, plus high contrast
8. Undo tier 1
9. Smarter auto-pay with a tap preview
10. Best of three with sideboarding

---

## Ranked gaps (top 25)

Rank = player impact × how often it recurs ÷ effort. Fit sketches name the existing hook points.

| # | Gap | What players ask for | Evidence (date, recurrence) | Why it matters | Eff | How it fits Proliferate |
|---|---|---|---|---|---|---|
| 1 | **Commander brackets end to end** (NEW) | See which bracket (1–5) a deck is in, count its Game Changers, and play AI opponents of the same power | Wizards bracket updates on Feb 11, Apr 22 and Oct 21 2025 and Feb 9 2026. XMage 1.4.58 "deck bracket/EDH level calculation" (Oct 6 2025). MTGO Custom Match bracket setting (Nov 12 2025). SpellTable: 54% of bot-paired games use brackets (Card Kingdom citing Gavin Verhey). Moxfield and EDHREC Game Changer tools (2025). Arena Brawl complaints about power mismatch and "show a deck rating" (feedback forum). **Very high recurrence** | Today, "Random" opponents come from 184 precons of mixed power. A bracket-4 deck beats them and a bracket-2 deck loses, which hides what the player actually wants to learn | M (S for a Game Changers count alone) | Cache the Game Changers list (Scryfall `is:gamechanger`) next to card updates (`J/CardSync.java`). Show a "B3 · 2 GC" chip on deck tiles (`C/decktile.js`) and in the Lab overview (`V/lab.js`). Precompute each precon's bracket once. Add a `bracket:<n>` filter beside `random:<colors>` in `J/AppServer.java` `resolveDeck` (~line 825). Option: Commander Spellbook's `backend.commanderspellbook.com/estimate-bracket` (opt-in, sends the list) for combo-aware estimates |
| 2 | **AI difficulty ladder and personalities** (NEW; extends AUDIT #21) | Difficulty levels, harder bots, a bot that isn't the same every game, easier bots for learning | Arena: "Sparky needs upgrade, difficulty levels", "Sparky Enhancements – difficulty slider, deck selection", "Better Bot Matches", "Proposal to Enhance CPU Opponents" (several threads). Forge #9128 "more competitive default AI" (Nov 2025). Forge #11807 "dynamic difficulty / handicap" (Sep 2026). **High** | Only Standard and Strong are offered (`V/play.js:77`), yet Forge ships 6 profiles. Per-seat styles make 4-player games feel like different people | S–M | `setAiProfile(...)` is already used in `J/ScriptedGame.java:151`. Apply it per seat in the `J/LiveGame.java` seat setup from an `aiProfile` array in the start request. Setup offers Easy (Cautious + AI mulligan off + optional life handicap), Normal (Default), Hard (Hard), Brutal (Hardest + look-ahead), plus a "Mixed personalities" toggle (Reckless/Cautious per seat). Show the style on the opponent tab |
| 3 | **Player designation chips** (AUDIT #6, extended with 2025–26 mechanics) | See who is the monarch, who has the initiative, day or night, **speed** (Aetherdrift, 2025), the Ring's level, the city's blessing, dungeon progress | Audit spec P0 row 505. New mechanics since: Speed (Aetherdrift, Feb 2025). Forge getters exist: `Game.getMonarch()` (`Game.java:192`), `getHasInitiative()` (:206), `getDayTime()` (:1528), `Player.getSpeed()` (:1956), `getNumRingTemptedYou()` (:3467), `hasBlessing()` (:3769). **Medium**, but it is a rules-correctness issue | Player counters (rad, energy) are already sent (`J/ViewJson.java:96`). These designations are not, so a player can't see why the Monarch draw happens or who to attack | S | Add the fields in `J/ViewJson.java` next to `poison` (:84). Show chips on the player panel and opponent tab (crown, dungeon door, sun/moon, speedometer 1–4, ring). Add a feed line on change (`GameEventDayTimeChanged` already exists) |
| 4 | **Game recap and history** (AUDIT #16 + NEW recap) | After a game: what happened, a life chart, who dealt what, the best card. Over time: W–L per deck | Arena feedback: "Match history", "Add Match History Replay…", "Please add game replays". Steam thread "I wish MTGA had a Replay feature". Playgroup.gg "2026 Rewind" and tracker damage screen (Dec 1 2026). Archidekt playtester logs with charts. **High** | The game-over panel only lists decisions, clicks and auto-passes (`T/table.js` `showGameOver`). Deck owners want to learn why they lost | S (life graph) / M (history) | Client side: keep `{turn, life per player, cmdDmg}` from each `update` and draw a small SVG chart (`C/charts.js` exists) on the game-over box. Damage by source from `DamageDealt` events (already handled at `T/table.js:1833`). Server side: append the result, decks, seed and turns to `Documents\Proliferate\history.jsonl`, add `GET /api/history`, and show W–L on deck tiles. "Save as image" uses canvas export |
| 5 | **Goldfish and sandbox practice table** (AUDIT #7 + NEW sandbox) | Goldfish a deck with no opponent. Then cheats: add any card to hand or battlefield, set life, draw X, untap all, set the turn | Forge #7328 "Cheat codes implementation" (Apr 2025). Moxfield and Archidekt playtesters, plus Archidekt's logs update. Playgroup.gg Solo Playtest (2026). Tracker F117/F161/F163/F170. **High among deck builders** | It's the most common reason paper Commander players open a sim. Today they have to play a full AI game | M | Goldfish: one opponent seat with a basic-land deck, 999 life and no attacks (sketch in audit #7). Sandbox: add a "Practice tools" drawer that sends `{type:"cheat", op}`. The server applies it on the game thread through Forge's `GameAction` / `GameState` (the same path as the scenario start, `J/LiveGame.java:161`). Mark sandbox games as "practice" so they don't count in history |
| 6 | **Puzzle mode, daily puzzle and tutorial** (NEW) | "Win this turn" puzzles (Possibility Storm style) and a real first-game tutorial | Forge ships 377 puzzles and `tutorial/HowToPlay.pzl`. MTGO: "doesn't have a tutorial … hurts our ability to keep new players" (Nov 12 2025). Arena reviews praise its step-by-step tutorial but say it skips summoning sickness and lacks an in-app learning path (feedback forum; Kotaku). Possibility Storm's weekly puzzles are a long-running community staple. **Medium–high** | Free content with no balancing work. It brings players back every day and gets new players started | M | `J/LiveGame.java` already accepts a puzzle-format `GameState`. Add `GET /api/puzzles` (parse `[metadata]` Name/Goal/Turns/Difficulty/Description), a Puzzles tile on Home, and a goal banner. The win/lose check reuses Forge's `forge.gamemodes.puzzle.Puzzle` goal effects. "Daily puzzle" = puzzle index from the date. The tutorial = `HowToPlay.pzl` plus coach marks on the dock and arrows |
| 7 | **Text and UI scale, high contrast, Oracle text overlay** (AUDIT #5 remainder, #19; F193, F045) | Make text bigger and easier to read over art. Hide showcase frames | Forge #12862 "scale/scrollbar/language options" (Nov 2026). Forge #12507 "adjustable preview size for Windows scaling" (Oct 2026). XMage #13569 big-font dialog bug (Apr 2025, open). Arena text-size and alternate-style complaints (mtgrocks). colorblindgames.com readability column (Mar 2026). **High in accessibility feedback** | Card size now reaches the hand (round 6), but there's still no text scale, contrast mode or simplified frame. Low-vision players are a big share of older paper players | S (scale and contrast) / M (overlay) | `--ui-scale` on `:root` from a new "Text size" segment in `V/settings.js:71-75`. A "High contrast" option swaps the felt and panel tokens in `app.css` and `T/table.css`. The Oracle overlay is the audit #19 sketch (`T/cards.js` `setImage` / `frameHtml`) |
| 8 | **Undo tier 1** (AUDIT #17, F094/F095) | Take back a misclick: mana taps, a cast you haven't finished paying for | Arena feedback asks to "step back to an earlier board state" (NPE thread). Untap and XMage rollback (tracker). `z` still shows a toast (`T/table.js:2446`). **High; repeated in every source group** | Misclicks feel worst in a game with no human opponent to agree to a rewind | M | As in the audit: `{type:"undo"}` while a payMana or priority decision is open, then Forge's undo of the mana and stack on the game thread, then re-send the decision |
| 9 | **Smarter auto-pay plus a tap preview** (AUDIT #18, F075–F078) | Don't use pain lands or dorks first. Keep colours I'll need. Show which lands will tap | Forge #7621 "Autopay doesn't work with mana-dorks" (May 2025, 13 comments, open). #7658 "Auto Mana Payment Priorities/Options" (May 2025). #9848 "legacy algorithm for auto tapping" (Feb 2026). #12953 Utopia Sprawl (Nov 2026). #12899 "battlefield reflects cost of cards in hand" (Nov 2026). Arena: "Incorrect auto tap system" plus Steam threads. **Very high; still being filed in 2026** | Every turn uses it. A wrong auto-tap can cost a game and players blame the client | M–L | The audit #18 sketch (ranked sources, `plannedTaps` in the decision, outline on hover). Start with the hover preview, which can be S if the server sends `plannedTaps` from Forge's own pay plan |
| 10 | **Best of three with sideboarding and play/draw choice** (AUDIT #22, F203) | Real matches against the AI, with sideboarding between games | The button exists but is disabled (`V/play.js:79`). Arena expanded Bo1 sideboards back to 15 (Feb 2 2026), which shows how much sideboarding matters. QA4 A8. **Medium** | Constructed testing needs sideboard practice. The "Coming soon" label invites the question | M | Audit #22: count wins per seat in the `J/AppServer.java` run loop, send the loser a play/draw decision, show a sideboard dialog using the deck's Sideboard section (the parser already knows it, `J/DeckImport.java:47`) |
| 11 | **More formats Forge already has: Brawl, Oathbreaker, Two-Headed Giant / Team battle, Planechase, Archenemy, Momir** (F102, F217; "Team battle" Coming soon at `V/home.js:20`) | Brawl and Historic Brawl against AI; 2v2 with an AI ally; chaos modes for fun | Arena Ranked Brawl (June 2026) plus repeated Brawl matchmaking complaints. Momir in Arena's Midweek Magic (Jul 7–8 2025, MTGAZone guides). Warning, Forge team AI bugs: #11701 "AI targets its allies" (Aug 2026) and #7783 "Archenemy AI don't know they're allies" (Jun 2025). **Medium** | Variety at almost no rules cost. Brawl matters to Arena players moving across | M each (Brawl/Oathbreaker S–M; 2HG M plus AI testing) | `J/AppServer.java:544` has a commander/constructed switch. Turn it into a `GameType` from the request. Brawl/Oathbreaker: deck format checks plus life (25/20). Momir: `GameType.MomirBasic` auto-generates the deck. Planechase/Archenemy: random planar/scheme decks plus a command-zone UI for planes/schemes (plane die button). 2HG: team life in the panels, and test ally targeting first |
| 12 | **Draft, Sealed and Cube against AI** (F217/F218) | Offline drafts for free, any set or cube | Arena charges for bot drafts. Draftsim's Forge guide (updated Jul 22 2026) highlights offline drafting. Forge has `GameType.Draft/Sealed/CommanderDraft` and 97 cubes including "Arena Powered Cube v7.0 2026-10". **Medium–high among Limited players** | A whole second way to play, and a strong reason to use Proliferate over Arena | L | Forge's `BoosterDraft` and AI drafters run headless. New screens: a pick view (reuses card tiles and gallery), deck building (reuses the deck editor plus a basics stepper), then a Sealed/Draft "event" of 3 AI games |
| 13 | **Replays plus "watch a test game"** (AUDIT #20 + NEW) | Re-watch a game turn by turn. Watch the AI pilot my deck | Arena "Add Match History Replay with Turn-by-Turn Review", "Please add game replays". Steam replay threads. Forge #7750 "AI-only game tab autocloses" (Jun 2025) shows people watch AI–AI games. **Medium–high** | Learning and sharing. The deck tester's numbers become believable when you can see a game | M | Record every `update`/`decision` per seat to `results/replays/<id>.jsonl.gz` (`J/WebSocketServer.java` `Seat.send`). The standalone fixture player (`T/standalone.html`) already mounts the table from messages. Add a "Watch one game" button in the Lab test view that starts a spectated AI-only game with your deck |
| 14 | **Report a problem plus settings backup** (AUDIT #4, F200 + NEW) | One button that captures logs and state. Export and import my settings | Arena feedback "Please improve your bug report function" (top page, 6 votes). XMage's many "CLIENT – unhandled error in GUI" issues (2025–26) show a templated report flow. XMage #14806 "Import/Export Preferences" (Apr 2026, open). **Medium** | A donation-funded project lives on good bug reports. Settings backup protects the user's many stop and auto-answer choices | S | `POST /api/report` zips the log tail, last state, seed and decks into `Documents\Proliferate\reports\` and opens the folder (nothing is uploaded). Settings: Export/Import JSON in Settings → Data (`C/store.js` plus `C/prefsync.js` already sync prefs) |
| 15 | **Combat preview ("Oracle's Eye")** (NEW) | Before confirming attacks or blocks, see which creatures die and how much damage each player takes | Legends of Runeterra's Oracle's Eye (Riot support page) is the best-known example and is praised in reviews. Proliferate has only an incoming-damage/LETHAL chip (`T/decide.js`). **Medium** (an LoR pattern) | Combat maths is where new and returning players make mistakes. It's a strong teaching tool | M | On a declare-attackers or blockers decision, the server simulates with Forge's `ComputerUtilCombat` (predict damage and death given the current assignment) and sends `preview:{dies:[ids], dmg:{player:n}}`. The client shows skull badges and numbers while you assign |
| 16 | **Deck URL import and export** (AUDIT #13/#24, F145/F146/F158) | Paste a Moxfield or Archidekt link. Copy a deck as Arena or MTGO text | XMage 1.4.58 added Moxfield and Archidekt text import (Oct 2025), which Proliferate has. Link import is still missing. Commander Spellbook offers a public card-list-from-url endpoint (used by the open-source DeckFlow) as a fallback when Moxfield returns 403. **High in deck-tool feedback** | Fewer steps from "I saw this list" to "I'm playing it" | S (export) / M (URL) | Export: a "Copy as…" item in the deck tile menu (`C/decktile.js`). URL: `POST /api/deck/fromUrl`, trying Archidekt's JSON then the Spellbook fallback, and showing "paste the text export" on failure |
| 17 | **Combo finder and "AI can't pilot this" flags** (NEW + AUDIT #14) | Show the combos in my deck. Warn me about cards the AI misplays | Archidekt's built-in Commander Spellbook tools. Spellbook's find-my-combos and combo salt score (EDHREC). TESTER-REVIEW §2 (Mind Over Matter, Loran). **Medium** | Explains test results ("you won because of X+Y") and feeds the bracket estimate | S–M | Opt-in call to Spellbook's find-my-combos with the decklist, shown as a "Combos" card in `V/lab.js`. The AI flags come from `getAiHints().getRemAIDecks()` (audit #14) |
| 18 | **Play-setup options: starting life, Duel Commander, AI mulligans, opponents from My decks** (AUDIT #8, F105/F108/F115/F116) | 20-life Commander duels, custom life, AI that never mulligans, my own decks as opponents | Forge #9526 "20 starting life total option for Commander" (Jan 2026). Arena Sparky "deck selection, to include player-created decks". **Medium** | Small switches with big testing value | S | Audit #8 sketch: `RegisteredPlayer.setStartingLife` in the `J/LiveGame.java` seat setup, plus fields in `V/play.js` |
| 19 | **Shuffle and mulligan transparency** (NEW) | Prove the shuffler is fair. Optional smoothed opening hands for casual games | Arena feedback "game feels overly rigged" (6 votes, top page) and "Turn off your shuffler manipulation". Draftsim's explainer on Bo1 hand smoothing (updated May 23 2025). Steam reviews complain of "7–8 turns without a decent hand". Forge #12929 "AI keeps hand with only lands and auras" (Nov 2026). **Medium; it comes up all the time** | Trust. A free client can be open about its RNG in a way Arena isn't | S–M | Settings → Gameplay: "Opening hands: Random (paper) / Smoothed (Arena Bo1 style)", off by default. History gets a "Your opening hands" stat (lands per 7 against the hypergeometric expectation). Show the seed on game over (it already exists server-side) |
| 20 | **Opening-hand odds and colour sources in the Lab** (AUDIT #15, F165/F166) | Keep rate, chance to hit land drops and colours, pips against sources | Cockatrice 2.10 "Omenpath" (Feb–Mar 2025) and the 2.11 visual deck editor have Deck Analytics (curve, devotion, mana base). Moxfield. **Medium** | Answers "is my mana base OK?" in seconds, before a 100-game test | S | Client-side Monte Carlo in `V/lab.js` (audit #15 sketch) |
| 21 | **Budget and collection: "test before you buy"** (NEW; was N/A in the audit) | Deck price, cheapest printing, import my collection (ManaBox/Moxfield CSV), "only cards I own" | Forge #9521 "Copies Owned" (Jan 2026). Playgroup.gg collection and CSV import (Dec 1 2026). Arena's economy is the top Steam complaint (OpenCritic, Wargamer). **Medium** | The main audience is paper players deciding what to buy. A free sim that shows the price of an upgrade is unusually useful | M | Scryfall card objects already carry `prices`. Cache them with image lookups (`C/images.js`) and show a per-deck total and the most expensive cards in the Lab. Collection: CSV import into `Documents\Proliferate\collection.csv`, with an "owned" tick in the deck editor |
| 22 | **AI stall and loop safety** (F111/F113/F088) | The AI never thinks for minutes. Loops end. Offer a draw | Forge #8513 "AI spends 15+ minutes on doubling counters" (Aug 2025, 23 comments). #7749 "Doomsday Excruciator causes 67% CPU" (Jun 2025, open). #10797 "offer a Draw" (May 2026). Forge #12269 "AI willingly accepts lethal commander damage" (Oct 2026, open). **Medium** | One hang ruins a 40-minute Commander game. Proliferate has a 2 s per-decision cap and a watchdog, but no per-turn budget, loop detection or draw offer | M | Per-turn AI budget and a "skip AI turn" escape hatch after N seconds (audit R3). A draw offer: if every human agrees, end the game as a draw (`game.setGameOver(GameEndReason.Draw)`). Loop detection via a state hash, as in audit #25 |
| 23 | **Keyboard remapping, full keyboard play, screen-reader mode** (F194/F196) | Rebind keys. Play without a mouse. Get spoken game state | AccessibleArena (an unofficial Arena mod with NVDA/JAWS support, keyboard navigation for every zone and phase stops, 1 376 commits, active 2026). Hearthstone Access mod history (PC Gamer, GamesRadar). Euronews (Sep 21 2026): a blind player asks for an accessible Arena. **Low in volume, very high in impact; a real differentiator** | Proliferate is a DOM app with an ARIA live region already (`T/table.js` log). It's closer to accessible than any rival | S (remap) → L (full screen-reader play) | Phase 1: a key map in `C/store.js` and a Settings → Keys list (`T/table.js:2439-2447` reads from it). Phase 2: roving focus across hand, board and stack, F-keys that read life totals and the phase, and the stack announced on change |
| 24 | **Localisation** (F197) | Card text and UI in my language | Forge #8716 "Translatable Enums Meta" (Sep 2025, 18 comments). #12215 Chinese card text (Oct 2026). Forge ships `res/languages/cardnames-*.txt` (8 languages) and UI `.properties` (9). **Medium among non-English players** | Card text can come from Forge's files and Scryfall localised images, so the UI strings are the main job | L (UI) / M (card names and text only) | Phase 1: a "Card language" setting that swaps names and text in hover and inspect from Forge's cardnames files, and asks Scryfall for `lang=` images. Phase 2: a string table for the app's UI |
| 25 | **Play with friends (LAN or online) and Discord presence** (F173–F191, Phase 4) | Invite a friend into my AI game, 2 humans plus 2 AIs, spectate | Arena Challenge Lobbies (Feb 2026) and Discord integration (Dec 8 2026). SpellTable. XMage self-hosting. Playgroup Live updates (Dec 2026). **High overall, but outside "free solo client"** | The biggest missing pillar. Discord Rich Presence is a cheap first step that shows friends the app | L (network play) / S (Rich Presence) | The bridge already has a multi-seat WebSocket server with rejoin tokens (`J/WebSocketServer.java`). A second human seat over LAN is mostly lobby UI plus a host/join flow. Rich Presence: an optional local Discord IPC call from the Java side (no account or keys), showing "Commander · 3 AI · turn 12" |

**Just below the cut:**
- An opponent "cards seen" tab (AUDIT #11, S). `seenCards` already exists at `T/table.js:2066`.
- A beginning-of-combat stop, a bluff pause and a clear-all key (AUDIT #9, S).
- A "leave main with plays unused" confirm (AUDIT #10, S).
- Keyword reminder chips in inspect (F063, S).
- A "Why can't I play this?" reason on dimmed hand cards (NEW, M). Arena's tutorial gaps and the summoning-sickness complaint point to this.
- AI emotes and personality lines (NEW, S–M; Hearthstone/Snap presentation).
- 5–6 seats (F109, M).
- Choice of battlefield or playmat theme (Arena "choose battlefields", mtgrocks 2023; Playgroup playmats Dec 2026; S–M).

---

## Quick wins (about 1 day each)

| Quick win | Gap # | Notes |
|---|---|---|
| Monarch / initiative / day-night / speed / ring / blessing chips | 3 | Forge getters exist. Add 6 fields in `J/ViewJson.java` and chips in the player panel |
| "Text size" setting (`--ui-scale`) plus a high-contrast token set | 7 | `V/settings.js` Display section. Sizes in CSS via `calc(... * var(--ui-scale))` |
| AI style dropdown (Forge `.ai` profiles, per seat or mixed) | 2 | `setAiProfile` precedent at `J/ScriptedGame.java:151` |
| Starting life, a Duel Commander 20-life preset, an AI-mulligan toggle | 18 | `RegisteredPlayer.setStartingLife` |
| Life-over-time chart on the game-over panel | 4 | Client only, from the update stream. `C/charts.js` exists |
| "Copy as Arena / MTGO / plain" deck export | 16 | Tile menu in `C/decktile.js` |
| Game Changers count chip on deck tiles and in the Lab | 1 | Name list cached with card updates. The full bracket estimate comes later |
| Settings export/import (JSON) | 14 | Settings → Data |
| Report-a-problem bundle (local zip, opens the folder) | 14 | `POST /api/report`. Nothing is uploaded |
| Opponent "cards seen" tab | below cut | Reuses `inspect.openZone` |
| Key remap list (phase 1) | 23 | A key map read in `T/table.js:2439` |
| Discord Rich Presence (optional, off by default) | 25 | Local IPC only. Needs one small library or about 100 lines of named-pipe code |

---

## Already covered (so the owner can see how complete it is)

| Common request (where it recurs) | Proliferate feature |
|---|---|
| Pass priority without skipping my windows (Arena, NeoForge) | Smart stops with "worth responding" checks, and stops when targeted, attacked or hit by a mass effect (`J/SmartStops.java`) |
| End turn that still stops for threats (MTGO, Arena, NeoForge) | E plus "End turn still stops for threats" |
| Hold priority, Resolve all (MTGO, Arena) | H and R |
| Tell me why it stopped or passed (Forge, MTGO) | Stop reason above the button, plus "Auto-passed: <reason>" log lines (round 6) |
| A dynamic action button that names the next step (MTGO, Nov 2025) | "To combat / To blocks / To damage / Resolve X" labels (`T/decide.js:397-398`) |
| Auto-yield and remember "may" answers and trigger order (Forge, MTGO) | Yields by name, remembered answers, targets and orders, with a badge on the card (round 6) |
| Too many trigger animations (Arena feedback "skip long sets of triggers") | Animation queue speeds up past 5 and summarises past 20; Instant speed |
| AI acts too fast to follow (XMage #13319, Feb 2025) or too slow (NeoForge) | Opponent pace Fast/Normal/Relaxed with a 12 s cap per turn and a full-speed AI (round 8) |
| Clear targeting with arrows, plus off-table targets (Arena, NeoForge) | Arrows, Tab, Space to pick, a big-card gallery for graveyard, exile and library targets (round 8) |
| Damage assignment, menace, a lethal-block warning (XMage, Arena, NeoForge) | Damage-split dialog, confirm before skipping lethal blocks, incoming-damage chip |
| Commander tax and damage per opponent (Forge, SpellTable) | Commander boxes with "Tax +N · Cast N×", commander damage chips |
| Readable 4-player boards (NeoForge, Forge) | Focus / Split / All views, auto-follow, pins, piles with ×N, a creatures-front layout |
| Card zoom and inspect, including inside dialogs (Arena, NeoForge, MTGO's Jan 2025 zoom work) | Fixed-spot hover preview, right-click inspect, inspect inside galleries |
| Log with card hover (Forge #7137, Mar 2025) | Log with hover, plus Steps filter |
| Sound and music with separate volumes (Arena) | 4 buses, mute key, original music and SFX tuned to one key (rounds 6 and 8) |
| Reduced motion and a colourblind palette (general, Arena) | Settings → Accessibility |
| New cards on day one (XMage, Forge) | Daily Forge card-script sync with Install/Later |
| Easy updates (Arena, NeoForge) | Signed auto-update with rollback |
| Crash-free, reconnect (all) | Watchdog, auto-rejoin on reload, idle exit (rounds 6 and 7) |
| Import from Moxfield, Archidekt, Arena, MTGO text with typo help (XMage 1.4.58, Oct 2025) | Tolerant parser with did-you-mean |
| Deck library management (Arena) | Picture tiles, rename, delete to trash with Undo (round 8) |
| Sample hand and mulligan (Moxfield) | Lab sample hand with London mulligan |
| Meaningful win rates (Forge) | Test vs AI with 95% ranges and per-card stats |
| Choose AI opponent decks (Arena Sparky threads) | Random, a precon (184), a pasted list, or `random:<colors>` on the server |
| Stronger AI (Arena, Forge) | "Strong" look-ahead AI toggle |
| Free, nothing locked (Untap, Arena economy) | Donation-only; Support page |
| Offline play (NeoForge, XMage) | Local server |
| Concede and leave safety (XMage) | Confirm dialogs |
| Token pictures that match the game object (owner report) | Token image fix (round 8) |

---

## Sources (accessed 2026-12-10)

**Official and first-party**
- Wizards, Commander Brackets Beta: [Introducing (Feb 2025)](https://magic.wizards.com/en/news/announcements/introducing-commander-brackets-beta), [Apr 22 2025](https://magic.wizards.com/en/news/announcements/commander-brackets-beta-update-april-22-2025), [Oct 21 2025](https://magic.wizards.com/en/news/announcements/commander-brackets-beta-update-october-21-2025), [Feb 9 2026](https://magic.wizards.com/en/news/announcements/commander-brackets-beta-update-february-9-2026)
- MTGO [Quality of Life Improvements (Nov 12 2025)](https://www.mtgo.com/news/qol-nov2025), [New Player Experience Changes (Nov 12 2025)](https://www.mtgo.com/news/new-player-experience-changes), [Frame refactor and zoom](https://mtgo.com/news/frame-refactor)
- MTG Arena [State of the Game Spring 2025](https://magic.wizards.com/en/news/mtg-arena/state-of-the-game-2025-spring-edition), [Announcements Feb 2 2026](https://magic.wizards.com/en/news/mtg-arena/announcements-february-2-2026), [Announcements Dec 7 2026 (Discord)](https://magic.wizards.com/en/news/mtg-arena/announcements-december-7-2026), [Announcements Jun 22 2026](https://magic.wizards.com/en/news/mtg-arena/announcements-june-22-2026)
- Wizards feedback forum: [Product suggestions, top](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/category/394795/filters/top?page=1); [Match History Replay](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/50806568-add-match-history-replay-with-turn-by-turn-review); [Please add game replays](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/43625319-please-add-game-replays); [Match history](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/42386317-match-history); [Sparky needs upgrade](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/44114988-sparky-needs-upgrade-difficulty-levels-and-more); [Sparky enhancements](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/43022076-sparky-enhancements-1-difficulty-slider-2-deck); [Better Bot Matches](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/43203489-better-bot-matches); [Enhance CPU opponents](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/51172288-proposal-to-enhance-cpu-opponents-in-mtg-arena-usi); [Incorrect auto tap system](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/48242282-incorrect-auto-tap-system?edit=1); [Turn off hand smoothing](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/45616453-turn-off-hand-smoothing-and-get-rid-of-the-loser-q); [NPE / onboarding](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/51158458-new-player-experience-onboarding-existing-magic); [Brawl matchmaking](https://feedback.wizards.com/forums/918667-mtg-arena-bugs-product-suggestions/suggestions/51544505-brawl-matchmaking-overvalues-win-rate-and-underval)
- Riot, [Oracle's Eye](https://support.riotgames.com/en-us/legends-of-runeterra/gameplay/oracle-s-eye)

**Trackers and release notes**
- Forge GitHub issues (public API search, created since 2025): #7137, #7328, #7621, #7658, #7749, #7750, #7783, #8513, #8716, #9128, #9521, #9526, #9848, #10442, #10797, #11701, #11807, #12215, #12269, #12507, #12862, #12899, #12929, #12953, #13227 ([tracker](https://github.com/Card-Forge/forge/issues))
- XMage: [1.4.56 (Feb 1 2025)](https://newreleases.io/project/github/magefree/mage/release/xmage_1.4.56V1), [1.4.58 (Oct 6 2025)](https://newreleases.io/project/github/magefree/mage/release/xmage_1.4.58V1), [1.4.59 (May 27 2026)](https://newreleases.io/project/github/magefree/mage/release/xmage_1.4.59V1); issues #13319, #13569, #14806 and the "CLIENT – unhandled error in GUI" series ([tracker](https://github.com/magefree/mage/issues))
- Cockatrice: [visual deck editor docs (2.11 beta, Nov 2025)](https://cockatrice.github.io/docs/de/d6e/editing_decks_visual.html), [3.0.2 (Jun 2026)](https://playingtux.com/en/articles/2026/06/cockatrice-v302-released/)
- [Moxfield roadmap](https://moxfield.nolt.io/roadmap); Archidekt [Playtester Logs](https://archidekt.com/news/13186079); Playgroup.gg [Rewind 2026 (Dec 1 2026)](https://playgroup.gg/posts/103-rewind-2026-mot-s-sleeves-and-playmats-and-your-card-collection), [Solo playtest](https://playgroup.gg/playtest)

**Accessibility**
- [AccessibleArena mod](https://github.com/JeanStiletto/AccessibleArena); [Euronews, Sep 21 2026](https://www.euronews.com/culture/2026/09/21/accessibility-in-video-games-and-board-games-a-game-nobody-wants-to-miss); [PC Gamer on Hearthstone Access](https://www.pcgamer.com/the-creator-of-a-popular-hearthstone-accessibility-mod-has-ended-support-for-it); [GamesRadar on Blizzard's response](https://www.gamesradar.com/blizzard-promises-to-look-into-hearthstone-accessibility-after-crucial-modder-steps-down); [colorblindgames.com readability (Mar 2026)](https://colorblindgames.com/2026/03/22/readability-and-typography-with-matt-paquette/); [mtgrocks: Arena missing features (Feb 2023)](https://mtgrocks.com/mtg-arena-is-still-missing-critically-needed-features/)

**Community, press and tools**
- [Draftsim: Bo1 hand smoothing (May 2025)](https://draftsim.com/mtg-arena-bo1-hand-smoothing/); [Draftsim: Forge guide (Jul 2026)](https://draftsim.com/forge-mtg/); [Draftsim: Game Changers (May 2026)](https://draftsim.com/mtg-edh-game-changers/); [Card Kingdom on brackets](https://blog.cardkingdom.com/commander-brackets-beta-update-unbans-game-changer-swaps-and-more/)
- [MTGAZone: Momir guide](https://mtgazone.com/momir-midweek-magic-event-guide/); [mtgrocks: Timeless Brawl requests](https://mtgrocks.com/mtg-players-request-timeless-brawl-after-major-rebalances/)
- [Steam: MTG Arena](https://store.steampowered.com/app/2141910) (Mixed); [OpenCritic user reviews](https://opencritic.com/game/8346/magic-the-gathering-arena/user-reviews); [Steam replay thread](https://steamcommunity.com/app/2141910/discussions/0/4759829624077021891)
- [EDHREC: Spellbook salt score](https://edhrec.com/articles/introducing-commander-spellbooks-salt-score); [Commander Spellbook find-my-combos](https://commanderspellbook.com/find-my-combos/); [DeckFlow (Spellbook API use)](https://github.com/luntc1972/DeckFlow)
- [PC Gamer: LoR Path of Champions](https://pcgamer.com/legends-of-runeterra-has-quietly-become-the-best-multiplayer-card-game); [AV Club: LoR in 2025](https://www.avclub.com/legends-of-runeterra-2025-freedom-dead-game); [Game8: Shadowverse Worlds Beyond review (Jun 2025)](https://game8.co/articles/reviews/7671)
- [Mage Bench, LLMs on XMage (Show HN, Feb 2026)](https://hn.svelte.dev/item/47049227) (context only; an LLM opponent is out of scope because it needs paid APIs)

---

## Verified OK (coverage)

**Read in full:**
- `docs/WISHLIST-AUDIT.md`
- `docs/QA-ROUND5-REFINE.md` (rounds 6–8)
- `docs/PROLIFERATE-GUIDE.md`
- `docs/TESTER-REVIEW-2026-12-09.md`
- `MTGsimV2/neoforge-research/00-SUMMARY.md`

**Skimmed:** headings of `MTGsimV2/reports/Best MTG client research.md`.

**Code checked by grep or partial read:**
- `V/settings.js:50-89`, `V/play.js` (AI, Bo3), `V/home.js:13-26`
- `T/table.js` (message switch 504-567, keys 2439-2447, `seenCards` 2066, game-over strings)
- `T/decide.js:361-399`
- `J/ViewJson.java:37-248`, `J/AppServer.java:544-825`, `J/LiveGame.java:73-166`, `J/ScriptedGame.java:151`
- Forge `GameType.java:20-58`, `Game.java`, `Player.java` getters
- Forge `res/` folders: puzzle (377), tutorial, cube (97), ai (6 profiles), quest/challenges (37), languages

**Feature-absence greps over `bridge/web/app` and `bridge/src`** (no hits unless noted): goldfish, history.jsonl, startingLife, aiProfile (ScriptedGame only), monarch, initiative, uiScale, artMode, api/report, Brawl, planechase, archenemy, tutorial, keybind/remap, highContrast, fromUrl, sideboard UI.

**External:**
- 30+ web searches.
- GitHub API queries on Forge issues (since 2025: enhancements, most-commented, AI titles, option/feature/request titles) and XMage issues.
- Fetched: MTGO QoL and NPE posts, the Arena State of the Game and announcements, AccessibleArena, Playgroup, Archidekt, XMage release notes, the Wizards feedback top pages.

**Not possible:** Reddit (fetch refused, and site-restricted search returned nothing). Discord content isn't public. The Wizards "Barriers to Play" accessibility thread is behind a sign-in.

**Not done:** no code was edited and nothing was run apart from read-only greps. Effort estimates come from reading the hook points, not from prototypes.

# Proliferate 0.2.1: QA results (overnight run, 2026-12-17 → 18)

Status: **complete** (07:45, 2026-12-18). The file to ship is the zip built at 05:15; see "The shipped file". The plan with every check is
`docs\QA-PLAN-0.2.1.md`. Nothing is committed or published.

## Fixes made during the run

| # | Fix | State |
| --- | --- | --- |
| 1 | **Commander is the default every time.** Play setup opens on Commander, 40 life, 3 rivals, by every route and after a restart; Deck Lab always opens on Commander; Home quick-start is Commander vs 3 AI. Duel stays 1 rival at 20 life; Team battle stays 60. | Done, verified in the browser on every route |
| 2 | **The real cause of the missing commander box:** a commander picked in the Commander box was never written into the deck file. Deck Lab's Save and "Play this deck" now write it (`*CMDR*`). | Done, verified |
| 3 | **A Commander game can't start without a commander:** Start, Watch AI, Home quick-start, Test vs AI and Watch a game stop with a message and open the Commander box; the server refuses too. A deck tile with no commander says "No commander set". | Done, verified |
| 4 | **Table smoothness** (safe set): arrows are updated in place instead of rebuilt every frame; "auto-passed" messages no longer force a redraw each; the open log redraws only changed turns (long-frame time with a big log open: 14–19 s → 6–9 s in the replay); moving between card previews is instant after the first (0.5 s → 0.05 s); muted players no longer download music and sounds; a card whose picture failed to load retries instead of staying blank all session | Done. The log text is byte-identical to the old build on two recorded games; arrows identical on the test boards. Not done: skipping redraws for phase-only updates, and the big CSS rework (both judged too risky for tonight) |
| 5 | Library, import and Deck Lab findings F1–F8 and F19–F26 (16 fixes): every legality problem is listed and "Ready to play" only shows for a legal deck; unsaved edits ask Save / Discard / Cancel; the bracket checklist fits at every width; a counters plan keeps Doubling Season; a commander changed in the Commander box is saved even when the list already had a Commander section | Done, verified in the browser; 12 related rules tests pass |
| 6 | **AI opponents cast their commander.** Cause: Forge's AI held commanders for the second main phase, and by then combat had spent the mana; some commanders were dropped from its options entirely. Now a commander in the command zone is tried first. Seats that never cast it in 10 games: 11 of 40 before, 2 of 40 after (one is put onto the battlefield by its own ability) | Done; engine rebuilt (23:38). Changes how AI opponents play: see the morning notes |
| 7 | Forge AI error with Sevinne, the Chronoclasm on the battlefield | Done |
| 8 | **Faster start:** Forge read its deck-generation data byte by byte at every start (about 7 s). Now buffered | Done; engine rebuilt. Start time is re-measured on the final build |
| 9 | **Play setup:** the Duel chip's 20 life only applies one-on-one (changing to 2 or 3 rivals goes back to 40); rivals never get the same precon twice in a game, with or without "match my bracket"; starting a Commander deck in Constructed asks "Play as Commander (recommended) or as Constructed?"; Practice is no longer remembered; the deck grid uses the empty space at 1366 wide; "Play this deck" from an empty Deck Lab says "Add cards first" | Done. Retested: every route into Play opens Commander / 40 / 3 rivals, also after a restart with old saved settings; real games started at the right life for every life option |
| 10 | **Auto-pay:** a Talisman's or pain land's painless colourless mana now pays generic costs first, so you don't lose life later. Exotic Orchard and Fellwar Stone show their colours | Done; 36 card tests, 29 payment / castable / undo tests and 111 named tests pass on the rebuilt engine |
| 11 | The 126 new rules tests are wired into the test runner (run by name); the flaky network test no longer uses a fixed port | Done |
| 12 | **Table findings:** the Log's Save-log button sits beside the close X and both work; game-over buttons fit ("View board"); hover labels open below counters near the top so they never cover the top bar, and say "1 card"; your commander damage also shows on opponents' tabs in Focus view; the commander thumbnail is never shown rotated; leaving a watched game returns to where you started it; life loss in "About you" is filed under the right turn | Done, checked in real games at 1000, 1366 and 1920 wide |
| 13 | **Saved game log:** step-by-step "Phase" lines are gone, with a "-- Combat --" marker instead; a COMMANDER DAMAGE section; concessions noted; doubled prefixes and noise lines removed; a watched deck shows its real name | Done, checked on a real 51-turn game with commander deaths and recasts |
| 14 | **Closing during a Test vs AI run:** once the window is really closed, the test is stopped (finished games are kept, as with Cancel) and the app exits. A minimised window or a reload never stops a test | Done, verified with the real launcher and a real window: closed at 10 of 30 games → app gone in 20 s, folder renamable, 10-game report saved |
| 15 | **Settings layout:** no panel overflows at 100 / 115 / 130% text size at 1366 / 1600 / 1920 wide (90 cases measured, 0 px overflow) | Done |
| 16 | Card updates panel says "Installed: restart Proliferate to finish" with Install disabled; a stopped server shows "Proliferate's server has stopped. Close this window and start Proliferate again." within about 0.3 s | Done |
| 17 | **Links open in your default browser** (Ko-fi, GitHub, Scryfall, card shops), through a server route that only accepts https links to the sites the app uses | Done; verified with the route mocked (a real browser opening was not tested overnight) |
| 18 | **Second-round fixes from the re-test:** a commander changed again in the Commander box is saved every time, for every list style (39 checks pass); deck names with "+" and other odd characters open and play; an Oathbreaker or Brawl deck started in Commander asks which format (a normal Commander deck is never asked); Deck Lab's Constructed tab no longer wipes the known commander; three-button questions fit at every text size; a companion is never picked as the commander; rivals never mirror a named precon or your own precon; a concession is filed under the turn it was made; the open-in-browser route refuses odd characters; README says to wait about 20 seconds before unzipping over the folder | Done; 18 related rules tests pass; verified with real game starts |
| 19 | **Crowded boards:** in an overlapped row every card's visible strip selects that card (16-creature row: 14 wrong clicks before, 0 after, for attackers, blockers and targets at every width); opponents' rows always stay inside their own panel (cards outside a panel: up to 28 before, 0 after in 36 size / view combinations); "While you were away" no longer covers the dock; Focus tabs have instant labels; a watched game's end screen has Save log; dividing damage counts targets correctly | Done; verified by script at 1366 / 1600 / 1920 / 2560 and in a live practice game. At 1366 wide with 40+ creatures per opponent in All view the cards become thin slivers (they fit, but it isn't pretty) |
| 20 | **Last fixes (after the 02:48 confirmation pass):** a creature with an aura or equipment attached in an overlapped row is hovered, clicked and right-clicked on its whole visible picture again, while each attachment keeps its own visible strip (F58: 1,317 wrong points before, 0 after, across 36 size / view runs); clicking a card that isn't a legal target no longer aims at its controller (F59: 9 of 25 clicks wrong before, 0 after); a concession is filed under the turn the table shows (F43); a no-commander tile shows the card count under its name (F55); the import dialog's buttons stay inside the window at every text size (F56) | Done; zip rebuilt, see the last section |

## Check results by area

### Home, navigation, Deck Library, importing (sections 1–2)

| Check | Result |
| --- | --- |
| H1 first start, H2 tour, H5 navigation and Back, H6 30 rapid clicks (56–120 ms each), H7 five window sizes, H8 Coming soon | PASS |
| H3 Home tiles | FAIL (minor) on the snapshot: a deck with no commander showed wrong art. Covered by fix 3; retest on the new build |
| H4 Home buttons | FAIL (major) on the snapshot: Play kept the last Team battle / Duel / Constructed setup. Covered by fix 1; retest on the new build |
| L1 import styles (Moxfield, Archidekt, Arena, MTGO, TappedOut, Deckstats, plain), L2 partners / Background / companion / double-faced / accents, L4 naming and duplicates, L5 rename / delete / restore | PASS |
| L3 illegal decks | **FAIL (major)**: a 101-card deck with a banned and an off-colour card showed "Ready to play" and named one problem |
| L6 search with 137 decks | PASS; search is not accent-blind ("clavileno" misses "Clavileño"); no sort control |
| L7 Constructed deck | Opened Constructed setup on the snapshot. Covered by fix 1 |
| L8 discard question | FAIL (minor): Esc asks, the Cancel button doesn't |
| V1, V3, V4, V6 on these screens | PASS with minor notes (long deck name squeezed in Deck Lab's title; focus can leave the import dialog) |

### The table: playing a game (section 5)

Three games played as the human (Commander, 40 life) plus one watched game, at 1600×900 and 1920×1080.

| Check | Result |
| --- | --- |
| T1 game start (board in 0.8 s, 40 life, commander box "Tax +0", mulligan) | PASS |
| T2 lands, mana, targets, divided damage, aiming arrow, Undo | PASS (modal, X and kicker spells not cast here; covered by the rules tests) |
| T3 commander dies, goes home, recast at Tax +2 then +4 | PASS |
| T4 combat, T5 the stack, T7 previews, T8 views and speeds, T15 gear / help / stats / stops | PASS |
| T6 hover labels and **your commander damage in red on the opponent's panel** | PASS: seen working in real games (3, then 6 /21), survives a reload |
| T10 Save log | **FAIL (major)**: the new button in the Log header sits under the close X and closes the log instead. The game-over "Save log" button works |
| T11 game over, T12 reload and Resume mid-game | PASS |
| T13 Watch AI | PASS; Leave goes to Home, not back to where you started |

### Deck Lab (section 3)

Nine decks tested (Atraxa, five precons, a budget list, one with a banned card, one with typos, partners, an 18-land deck).

| Check | Result |
| --- | --- |
| D1 editor checks and suggestions, D5 Real curve, D7 Sample hand (London mulligan), D9 online insights (only card names and quantities sent), D11 rapid tab clicks (all under 0.5 s on a PC at 96% CPU) | PASS |
| D2 commander pick | FAIL (major) on the snapshot: the pick was lost after Save and reopen. Covered by fix 2; retest on the new build |
| D3 format default | FAIL on the snapshot (known). Covered by fix 1 |
| D4 Overview numbers | Numbers all correct (counts, lands, colours, curve, 21 Game Changers, 4 fast mana). **FAIL** on a banned deck's mixed messages and the checklist clipped at 1366 wide |
| D6 Optimize | 140 plans checked: all land in the target bracket, none adds a banned or off-colour card. **FAIL (major)** on plan quality: a +1/+1 counters plan cut Doubling Season |
| D8 Test vs AI | Run, progress, cancel (0.6 s) and results PASS; Leave on a watched game goes to Home |
| D10 Save / Share / Play this deck | Work. **FAIL (major)**: unsaved edits are lost without a question when another deck is opened |
| X3 first Optimize open | 1.4 s (Atraxa) to 4.1 s (under heavy load) |

### Rules: the existing suite, Commander rules, multiplayer, AI games (M1, M2, M7, M9)

| Check | Result |
| --- | --- |
| M1 the whole existing rules suite on tonight's code | **PASS**: 211 of the default set pass, plus 23 board tests and every named-only test. No regression from tonight's changes. 10 tests skipped because they need a deck in `my-decks` (not opened); one network test is flaky when several runs share its fixed port |
| M2 Commander rules | **PASS**, 10 new tests: 21 commander damage (also after a recast, and from a stolen commander); partners counted separately; Backgrounds with tax per commander; colour identity (12 deck checks); a clone of a commander deals no commander damage; tuck to library; no tax from hand |
| M7 multiplayer | **PASS**, 6 new tests: a leaving player's effects and permanents go; monarch and initiative pass correctly, also when their holder leaves; goad; "each opponent"; extra-turn order |
| M9 ten 4-player AI games | No stall (longest pause 5 s), every game ended normally in 34–57 turns. **FAIL on one point: 8 of 40 AI seats never cast their commander** |

New permanent tests: `bridge	est\mtgarridge\QaCmdTests.java` with 13 boards (`bridge\scenarios\qa-cmd-*.state`).

### Rules: combat, damage, counters, zones and triggers (M3–M6)

**All PASS: 55 new tests on 53 boards, run three times, no rules bugs found.** Every test checks exact life, poison,
zones, counters and damage, with a script playing your seat through the same path the table uses.

| Check | What was proven |
| --- | --- |
| M3 combat keywords (20 tests) | First strike, double strike, trample (over a chump, with deathtouch, over two blockers, over a protected blocker), deathtouch, lifelink, menace, flying / reach, vigilance, indestructible, protection, hexproof, ward paid and unpaid, attacking a planeswalker |
| M4 damage replacement and prevention (8 tests) | Pariah, Fog (and no lifelink from prevented damage), damage doubling, two replacement effects (the affected player is asked the order; both answers give the right totals), prevention shields, "can't be prevented" |
| M5 counters and alternate wins/losses (11 tests) | Poison at 10, infect on players and creatures, toxic, proliferate (you choose what), +1/+1 and -1/-1 cancelling, experience, energy, Thassa's Oracle, Laboratory Maniac, losing to an empty library |
| M6 zones and triggers (16 tests) | Dies and enters triggers fire once, exile-until returns, blink makes a new object, tokens vanish, clones, the legend rule (you choose), sagas, planeswalker loyalty, double-faced land, adventures, flashback, cascade, storm, ordering three triggers at once, sacrifice and recursion, split cards |

The automatic "Auto" damage assignment was checked specifically and is right in every case (exact lethal per blocker,
1 is lethal with deathtouch, the rest tramples over).

New permanent tests: `bridge	est\mtgarridge\QaRulesTests.java`, boards `bridge\scenarios\qa-rules-*.state`.

### Play setup and game start (section 4)

About 60 real game starts; the table, `/api/game/status` and the saved log agreed every time.

| Check | Result |
| --- | --- |
| P1 Commander default | **FAIL (blocker) on the snapshot, and exactly what you saw:** one click on Constructed was remembered for ever (even across restarts and a new browser profile), so a Commander deck played at 20 life with no command zone and the commander shuffled into the library. Covered by fix 1; retest on the new build |
| P2 no game without a commander | PASS |
| P3 rivals 1 / 2 / 3 / Practice, precon and pasted rivals, AI styles | PASS |
| P4 starting life | "Format" gives 40 with any number of rivals; 30, 20 and Custom apply. **FAIL (major):** the Duel chip followed by 3 rivals gives a 4-player game at 20 |
| P5 every format: Commander 40, Constructed 20 with no command zone, Brawl 25 / 30, Brawl 100, Oathbreaker 20 with Oathbreaker and Signature spell boxes | PASS |
| P6 Planechase, Archenemy, Team battle | PASS |
| P7 Match AI decks to my bracket | **FAIL (major):** a Bracket 5 deck got the same precon three times |
| P8 house rule "Allow banned cards" | PASS (records part not checked) |
| P9 Start twice, Start with a game running, Resume | PASS |
| T1 command zone on every Commander-family start | PASS |

### Rules: mana, payment and the most-played Commander cards (M8, M10)

A script played your seat through the table's own path: the castable list, automatic payment, targets, modes, X.

| Check | Result |
| --- | --- |
| M8 mana and payment (17 tests) | 16 PASS: commander-identity mana (Command Tower, Arcane Signet, Commander's Sphere), Sol Ring and rocks, filter and pain lands, Thalia's tax, commander tax (exactly the right lands tapped), Force of Will, Fierce Guardianship and Deflecting Swat (free only with your commander out), Cyclonic Rift both ways, auto-pay keeping blue open for a counterspell, floating mana, convoke, delve, improvise, kicker, X. **1 FAIL (minor):** auto-pay used two Islands where a Talisman's colourless mana would have saved 1 life later |
| M10 the most-played cards (19 tests, 42 cards) | **All PASS**: Sol Ring, Arcane Signet, Command Tower, Swords to Plowshares, Path to Exile, Beast Within, Generous Gift, Chaos Warp, Wrath of God, Toxic Deluge, Farewell, Blasphemous Act (cost drops per creature), Demonic and Vampiric Tutor, Rampant Growth, Cultivate, Kodama's Reach, Farseek, Lightning Greaves, Swiftfoot Boots, Skullclamp, Mother of Runes, Heroic Intervention, Teferi's Protection, The One Ring, Rhystic Study, Esper Sentinel, Mystic Remora, Smothering Tithe, Counterspell, Negate, Eternal Witness, Reanimate, Animate Dead, Reliquary Tower, Thought Vessel, Fellwar Stone, Exotic Orchard, Talisman, Mind Stone, Cyclonic Rift, Deflecting Swat |

New permanent tests: `bridge	est\mtgarridge\QaCardsTests.java`, boards `bridge\scenarios\qa-cards-*.state`.

### Settings, Support, About, updates, opening and closing (section 7), and the zip's contents (R2)

| Check | Result |
| --- | --- |
| S1 every Settings control saves at once and survives a restart | PASS |
| S2 app updates with no public release ("Updates not available yet", quietly) | PASS |
| S3 card updates: install, restart, new cards present | PASS for the install-and-restart path (61 cards installed in 19 s; a new card resolved after restart). The panel shows stale text afterwards (minor) |
| S4 Support page and the support nudge ("Hide for now" stays hidden) | PASS |
| S5 About: version 0.2.1, Fan Content notice, no Wizards logos or mana-symbol art | PASS. Licence texts can't be opened inside the app; the GitHub links give 404 until the repository is public |
| S6 closing the window | Idle: server gone in 19 s. Mid-game: 17 s. Reload mid-game: rejoins. Simulated Edge relaunch: server stays up. Folder renamable after each. **FAIL (major): during a Test vs AI run the server kept going until the test finished (29.5 min), locking the folder** |
| S7 two launches | PASS: second window opens; closing one keeps the app alive; closing the last ends it in 18 s |
| S8 port taken | PASS (moves to another port). No-internet and read-only folder not tested |
| S9 settings restored from `prefs.json` into a fresh browser profile | PASS |
| V5 server stopped while the window is open | "Server offline" shows within 6 s; the message on the next click is misleading (minor) |
| V6 keyboard on these screens | PASS |
| R2 inside the zip: version 0.2.1, `online=off`, README and licences present, no keys, logs, settings or personal decks | PASS |

## Final re-test on the finished build (zip built 00:26)

### Rules (R4): the whole suite on the final code and the rebuilt engine

**Everything that could run passed. No regression from tonight's changes.**

| Group | Passed | Failed | Skipped |
| --- | --- | --- | --- |
| Default rules suite | 212 | 0 | 9 (need a deck in `my-decks`, which was not opened) |
| New tests: combat / damage / counters / triggers | 55 | 0 | |
| New tests: Commander rules, multiplayer, mana, most-played cards | 52 | 0 | |
| Board tests (incl. Pariah's Shield) | 23 | 0 | |
| Named-only probes and wire tests | 19 | 0 | 1 |
| Memory, update, token tests | all | 0 | |

- The deck check's old answers are byte-identical to before on five decks; the new list of issues is right on each.
- **AI games on the final engine:** 40 four-player games (30 on the earlier seeds, 10 on new ones). Every game had a winner, no stall (longest pause 7.9 s), no time-outs. Seats that never cast their commander: **2 of 40 in every run** (before the fix: 11 of 40). The only commander the AI still never casts is The Mimeoplasm (it needs creatures in graveyards).
- Not covered by any automated test: the four Optimize tests that need your own deck file (`optimizerScores`, `optimizerStyles`, `optimizerPlan`, `optimizerInsights`). To run them yourself: `java bridge/Launcher.java test optimizerScores optimizerStyles optimizerPlan optimizerInsights` from `E:\Proliferate`.
- Seen, not fixed (stock Forge, the game carries on): one AI game ran 12.8 minutes on a huge board (events kept flowing); two kinds of AI error that Forge catches itself.

### The release zip, end to end (R1–R3, X1, S6, S7)

Tested from the real zip, unzipped fresh and started with a real window. **No blockers, no majors.**

| Check | Result |
| --- | --- |
| R2 inside the zip: 0.2.1, `online=off`, README and licences, only the example deck, no keys / logs / settings / personal paths | PASS |
| R1 fresh start: no errors, example deck seeded, About says 0.2.1, Play with friends says Coming soon | PASS |
| X1 start to "ready" (PC busy with other tests, 55–93% CPU) | First start after unzip 9.6–12.2 s; later starts **5.4–6.1 s** (was 11–17 s before the engine fix) |
| X3 first Optimize | 1.4 s |
| R3 full run: import → Deck Lab → Save (commander saved) → Play this deck → Commander, 40 life, 3 rivals, commander in its box → play → concede → Save log → Exit → Home tile with art and record → Watch AI → Leave | PASS. First board in 2.2 s |
| S6 closing: idle 16–18 s; mid-game 17 s; during a 30-game test 19 s (test cancelled, finished games kept); reload mid-game and mid-test keeps everything running | PASS |
| S7 second launch (second window in 1.1 s; closing one keeps the app; closing the last ends it) | PASS |
| **Extracting the zip over the used folder after closing** (your original "Access is denied") | **PASS**: all 15,606 files overwritten with no error, and the app started again |
| First five minutes: every screen at 1920×1080 and 1366×768 | PASS |

### Home, Deck Library, Deck Lab re-test (sections 1–3 on the final build)

| Check | Result |
| --- | --- |
| H1–H8 (start, tour, tiles, every button opens Commander, navigation, 24 timed screen switches 57–208 ms, five window sizes, Coming soon) | PASS |
| L1–L8 (14 list styles, partners / Background / companion, illegal decks name every issue, naming, rename / delete / undo, search over 141 decks, discard question) | PASS |
| D1, D3–D11 (editor, Commander default, numbers, Real curve, Optimize first open 1.2 s, Sample hand, Test vs AI with cancel and watch, Save / Share / Play, rapid tab clicks all under 0.36 s) | PASS |
| D2 commander pick | **FAIL (major):** the first pick is saved, but changing it a second time is lost |
| Fixes confirmed on the final build | F1–F8, F19–F26, Commander default, no-commander guard, default-browser links (mocked) |

Two bugs found by this pass are being fixed (F45, F46).

### Play setup and Settings re-test (sections 4 and 7 on the final build)

About 120 real game starts, each checked against the table and the saved log.

| Check | Result |
| --- | --- |
| P1 **Commander is the default by every route**: Home Play, left menu, Commander tile, deck tile → Deck Lab → Play this deck, quick start, after really playing Constructed / Brawl / Oathbreaker, and after six restarts with old saved settings (Constructed, Brawl, Duel-20, Team, Practice) | **PASS** |
| P2 no Commander game without a commander (every button and the server) | PASS |
| P3 rivals and deck sources; P4 every life option, Duel then 2 or 3 rivals goes back to 40, an explicit 20 stays; P5 every format; P6 variants; P8 house rules; P9 Start twice / Resume / Rematch | PASS |
| P7 no repeated rivals in 12 starts | PASS, with an edge case (a random rival can match a precon a later seat chose by name) |
| S1, S2, S4, S5, S9 Settings, updates text, Support, About, settings restore | PASS |
| V1 Settings / Support / About / Play at 100 / 115 / 130% text × 1366 / 1600 / 1920 | PASS (0 px overflow) except one new dialog (below) |
| Link safety: the open-in-browser route refuses http, other sites, odd characters, ports, `file:` and `javascript:` links | PASS |

Three problems found by this pass are being fixed (F48–F50).

### The table re-test (section 5, plus crowded boards and long games, on the final build)

Seven games played as the human (1, 2 and 3 rivals, one practice game), four watched games, crowded-board replays,
at 1366×768, 1600×900, 1920×1080 and 2560×1080, in Focus / Split / All.

**No regression from tonight's table changes, and no blockers.**

| Check | Result |
| --- | --- |
| T1 start (first board 0.45–1.5 s), T2 lands / mana / targets / divided and modal spells / Undo, T3 commander died twice and recast at Tax +2 then +4, T4 combat both ways, T5 the stack | PASS |
| T6 hover labels (instant, below counters near the top); commander damage in red on panels and Focus tabs | PASS |
| T7 previews (first 0.46 s, later ones instant; never a wrong card), T8 views / speeds / Pause / no gold lines | PASS |
| T10 Save log from the Log header and the game-over panel; X, L and Esc close the log | PASS |
| T11 loss, concede, loss to 21 commander damage, AI win, Rematch, Exit; T12 reload and Resume; T13 Watch AI and Leave; T15 gear / help / stats | PASS |
| T14 long game: 61 turns, 4 players, Fast, in 305 s | PASS: no AI stall, memory steady (8 → 12 MB), all four AI commanders cast 3–6 times each |
| X5 smoothness at Normal, 4 players, 1920×1080 | 59 frames a second, one frame over 0.1 s in 90 s |
| The log drawer against the saved file | Cast-for-cast identical; nothing missing, doubled or out of order |
| Arrows, old build against new, on the crowded replay | Identical |
| Sound: muted fetches nothing; sound on fetches and plays; muted again fetches nothing | PASS |
| T9 crowded boards (16 creatures in a row) | **FAIL (old bugs, not new tonight):** see F52 and F53 |

## Last confirmation pass on the shipped file (zip built 02:48)

### Rules suite, again, on the final code

**No regression.** Same totals as the earlier full run: 55 + 52 new tests, 23 board tests, the named probes, memory,
update and token tests all pass; the default suite passes apart from the same 9 tests that need a deck in `my-decks`.
Five network tests timed out once while the PC was loaded and passed on rerun.

- Companion handling checked on eight list shapes: a companion is never made or offered as the commander.
- The deck check's old answers are still byte-identical on five decks.
- The open-in-browser filter: 53 links tried directly (16 that should pass, 37 that shouldn't), 0 wrong.
- AI games: same result as before (2 of 40 seats never cast: The Mimeoplasm, and Derevi, which puts itself onto the battlefield).
- Seen, old, friends build only: a friend who asks the online lobby for a random deck can be dealt a precon with a
  banned card and be refused (about 7 of 184 precons). Not in the public build.

### The shipped zip, end to end

Size 112,389,032 bytes, SHA-256 `3e8d20c3311738d84d95c0e4b72396f8e55a8ae44bf5a79b8c4138286bd8d94a` (confirmed).
**Clean: nothing that should stop publishing.**

| Check | Result |
| --- | --- |
| R2 contents: 0.2.1, `online=off`, README (says to wait about 20 seconds before unzipping over the folder; no mention of online rooms), licences, only the example deck; 34,200 files searched, also inside both jars: no keys, no personal paths | PASS |
| R1 / X1 four starts with a real window: ready in **5.8–7.3 s** (PC at 65–83% CPU from other tests) | PASS |
| R3 full run: tour once → import → Deck Lab (Optimize in 1.4 s) → commander changed, saved, reopened, changed back: kept each time → Play this deck: Commander, 40 life, 3 rivals, commander in its box → play → concede → Save log → Exit → Home tile with art → Watch AI → Leave back to Play → a partner pair auto-named "Tymna + Thrasios" saved and played with both partners in the command zone | PASS |
| S6 / S7 closing: idle 15–20 s; mid-game 16 s; during a 30-game test 20 s (cancelled, 3 finished games kept); reload keeps game and test running; second window; lock held by another process keeps the server up | PASS |
| Unzipping the zip over the used folder after closing, then starting again | PASS |
| Every screen at 1920×1080 and 1366×768 | PASS |

### Screens on the shipped build

**Clean: no blocker, no major. Every second-round fix confirmed; 0 console errors; 0 requests over 2 s.**

| Check | Result |
| --- | --- |
| **Commander by default, every route** (Home Play, left menu, Commander tile, deck tile → Deck Lab → Play this deck, quick start; again after real Constructed, Brawl and Oathbreaker games; again after 7 restarts with old saved settings) | **PASS**: Commander, 40 life, 3 rivals, commander in its box, every time. About 40 starts, a normal Commander deck was never asked a question |
| F45 commander changed twice and saved (Commander section, `*CMDR*`, Archidekt tags, partners, Background, companion) | CONFIRMED |
| F46 deck names with `+ & % # =`, accents, apostrophes: art, open, play, rename, delete, undo | CONFIRMED |
| F48 Oathbreaker / Brawl deck asks which format; each answer gives the right life and command zone | CONFIRMED |
| F49 Constructed tab no longer wipes the commander; F50 three-button questions fit at every text size; F51 pasted list kept, no repeated rivals in 10 starts, stopped-server message | CONFIRMED |
| Smoke: Home, Library, every Deck Lab tab, Optimize, Sample hand, Test vs AI, each format and variant, Settings, Support, About | PASS |

### The table on the 02:48 build

| Check | Result |
| --- | --- |
| Hover, click and right-click on cards in rows (27 sweep runs at 1366 / 1920 / 2560, Focus / Split / All), tapping lands and Sol Ring in overlapped rows, untapping, equip menus, stops, stack arrows, opening piles | PASS, **except one regression (F58)** |
| Opponents' rows inside their panels; uncrowded boards match the previous build; nothing moves during a 26 s replay | PASS |
| "While you were away" clear of the dock; instant labels on Focus tabs; Save log on a watched game's end screen; divided damage count | PASS |
| A 37-turn game played as the human (casting, targeting, combat both ways, commander died and recast three times at Tax +6, Log, Save log, game over, Rematch); a 78-turn watched game at Fast (longest freeze 0.55 s, memory flat) | PASS |

**F58 meant the 02:48 zip was not the one to ship.** It was fixed (fix 20) and the zip rebuilt; see "The shipped file" below.

## The shipped file (zip built 05:15)

`dist\Proliferate-0.2.1-windows.zip`, 112,389,744 bytes, SHA-256
`9c61a594b28e6cecf721380a0447f5f6d70f61ffe455c82378fdefca2ce559b6`. It is the 02:48 build plus fix 20.

**Superseded again at 13:35 by the signed build** (owner's request): 112,418,748 bytes, SHA-256
`b2e449510243a0518ce2d17062c530a31c659ebeac9745afb37c63bd638aeaae`. Adds the author credit, NOTICE.md (GPL 7(b)
attribution term), copyright header lines, audio tags (stream copy; decoded PCM identical for all 202 files), a
launch-log maker line and a logo Easter egg. Muted check on the zip: six screens without page errors, credit on
About, egg on the 7th click only, music decode lengths unchanged in Edge, sliders 0-100, online=off, only the
sample deck, no personal data.

**Superseded at 11:31 by the sound-scale build** (owner's request): 112,390,448 bytes, SHA-256
`f13b1834306709e92a61f9441a48e279aaf8860cf2eefa4e799f2bc2349505c3`. Only `common/audio.js` and `common/audioui.js`
changed: sliders start at 100%; 50% = the old 100%; 50–100% raises the gain from 1× to 2× (+6 dB), game sounds after
their compressor; a limiter at −1 dBFS on the output; settings saved on the old scale are halved once (marked `vol2`),
with missing levels taken from the old defaults. Muted check on the rebuilt zip (quiet server, Edge `--mute-audio`,
bus gains recorded): new player 100% → music/UI ×2, effects 1 + boost ×2; old `{"master":0.58,"music":1}` → sliders
29/50/35/20, same gains as before; `{"muted":true}` untouched; Game sounds slider 50% → ×1; the conversion survives a
reload; no page errors. Everything below was measured on the 05:15 build.

### Rules suite on the final code

**No regression, and no test needed a rerun.**

| Group | Run | Passed | Failed |
| --- | --- | --- | --- |
| Default suite | 221 | 212 | 9 (the same 9 that need a deck in `my-decks`; testers were told not to open that folder) |
| New rules tests (55) | 55 | 55 | 0 |
| New card tests (36) | 36 | 36 | 0 |
| New Commander tests (16) and the AI pods test | 17 | 17 | 0 |
| Board tests, including Pariah's Shield and conceding mid-stack | 23 | 23 | 0 |
| The three concession tests on their own | 3 | 3 | 0 |

The five network tests that timed out once in the previous run all passed first time.

### The zip, end to end

**Clean: nothing that should stop publishing.**

| Check | Result |
| --- | --- |
| Size and SHA-256 | PASS, exact match |
| Contents: 0.2.1, `online=off`, README (wait about 20 seconds, no online rooms), licences, only the example deck. 69,533 files searched, also inside both jars: no keys, tokens, passwords or personal paths; the account name appears only as the repository name | PASS |
| Four starts with a real window: window in 1.8–2.4 s, ready in **5.5–5.8 s** | PASS |
| Tour once → import a 100-card list → Deck Lab (Optimize in 1.2 s) → commander changed, saved, reopened, changed back: kept each time → Play this deck: Commander, 40 life, 3 rivals, commander in its box → play → concede → Save log → Exit → Home tile with art → Watch AI → Leave | PASS |
| Commander by default: Home Play, left menu, deck tile → Deck Lab → Play this deck, quick start; before and after a quick-start game, after a full Constructed game, after a restart | PASS, 16 of 16 |
| Closing: idle 15.8 s and 18.3 s; mid-game 16.9 s; folder renamable each time | PASS |
| Reload mid-game keeps the game and the server | PASS (headless Edge; in the real window the reload key could not be sent) |
| Unzipping the zip over the used folder after closing, then starting again: deck and settings kept | PASS |
| Page errors | 0 |

Seen once (F60): one quick start took about 30 s instead of about 2 s, while the rules suite and the table checks were
loading the PC at the same time. Every other quick start took 1.4–2.4 s.

### The table on the 05:15 build

**Clean: F58 is fixed and nothing new is broken.** Every problem seen is also in the previous build.

| Check | Result |
| --- | --- |
| F58: is the card under the pointer the card painted there? 36 sweep runs (4 crowded boards × 1366 / 1920 / 2560 × Focus / Split / All), hover and right-click at every sampled point | **PASS: 0 card-to-card mismatches in all 36 runs** (02:48 build on the same board: 55–124 wrong points per attached creature) |
| Crowded clicks: attack with 16, block with 16 (27 runs, 56 clicks each) | PASS: 0 wrong, 0 failed |
| Target one of 38 creatures (9 runs) | PASS in 8 runs (38 of 38). **1366 wide, All view: 22 of 38**, same as the previous build (F63) |
| F59: clicking a creature that isn't a legal target does nothing; avatar, name, life and empty board still target the player (9 runs, 18–26 checks each) | PASS: 0 wrong |
| Uncrowded boards with attachments: hover, click, right-click on host and attachment | PASS |
| A real 4-player Commander game from Play setup with a precon: Commander, 40 life, 3 rivals, commander in the command zone; 58 turns; spells, commander cast with tax, attacks, blocks, targets, discard; Save log has every section | PASS |
| F43: conceded on an opponent's turn 24 with nothing to answer | PASS: the prompt, the game-over list and the saved log all say turn 24 |
| F55 no-commander tile; F56 import dialog at 130% on 1366×768 | PASS |
| Page errors | 0 |

Left open from this pass, all old: F63–F66.

### The local connection stalls seen during this pass (F60)

Both testers saw their test server become unreachable for about 19 seconds at a time, in bursts of one to two minutes,
at about 05:45, 06:00, 06:15 and 06:30. A thread dump taken during a stall shows the Proliferate server idle and
waiting, and its log shows no activity at those times. A second, unrelated one-file web server started beside it as
a control stalled at the same seconds. So the stall is in this PC's local networking, not in Proliferate.

To be sure, a probe then asked two tiny local servers (not Proliferate; no Proliferate server was running) for a page
once a second for 40 minutes with the PC otherwise quiet: 1,951 of 1,957 rounds answered in about a millisecond, and
from 07:21 to 07:24 the same stall appeared (connections failing after 18.9 s). **So it happens on this PC without
Proliferate.** The cause was not found: Windows' event logs show nothing at those times.

What it means in the app: a page or a game start can hang for up to a minute or two and then carry on by itself. In
the tests the game always resumed (the table reconnects), and the server never shut down during a stall.

## Open findings

| # | Rank | Finding | State |
| --- | --- | --- | --- |
| F1 | major | Illegal decks show "Ready to play" and list only the first problem (L3) | **Fixed**, verified in the browser |
| F2 | minor | Import dialog's Cancel discards a pasted list without asking (L8) | **Fixed**, verified in the browser |
| F3 | minor | Deck Lab Overview says "Unrecognized names aren't counted" when none are unrecognized | **Fixed**, verified in the browser |
| F4 | minor | A companion is counted in "All 101 cards" while the Cards tile says 100 | **Fixed**, verified in the browser |
| F5 | minor | Odd characters in a typed deck name become dashes (`Faldorn- -Wolves-`) | **Fixed**, verified in the browser |
| F6 | minor | Auto-name mixes long and short partner names ("Tymna the Weaver + Thrasios") | **Fixed**, verified in the browser |
| F7 | minor | Library search is not accent-blind | **Fixed**, verified in the browser |
| F8 | minor | Long deck name squeezed to ~200 px in Deck Lab's title at 1366 wide | **Fixed**, verified in the browser |
| F9 | minor | Game-over button text cut off ("Look at the boar"); "Team battle" wraps in Play setup at 1366 wide | **Fixed** |
| F10 | major | Log header: Save-log button hidden under the close X; the X does nothing (T10) | **Fixed**, checked in a real game: Save downloads, X / L / Esc close |
| F11 | minor | Saved log: noisy phase lines, "Life: Life:" doubled, no commander-to-command-zone line, no commander damage totals, concession missing from the play-by-play | **Fixed** |
| F12 | minor | "About you" log tab files combat life loss under the next turn | **Fixed** |
| F13 | minor | Hover labels on opponents' counters cover the top bar; "1 cards" | **Fixed** |
| F14 | minor | In Focus view, commander damage you dealt isn't shown for opponents shown as tabs | **Fixed** |
| F15 | minor | Toasts overlap the phase strip / turn banner; the "#" stats box covers a name | Not changed: the placements are deliberate and every other spot covers something else. A design choice for you |
| F16 | minor | Wording: "Turn 2" next to "Your turn 1"; "Treasure Token token"; ticker says "resolves" for a trigger going on the stack | Partly fixed ("Treasure Token token" in the saved log; "Your 4th turn"). The ticker's "resolves" wording is left |
| F17 | minor | After a reload, your commander's box shows it rotated | **Fixed** |
| F18 | minor | Leaving a watched game goes to Home instead of back to Play | **Fixed** |
| F19 | major | Unsaved Deck Lab edits are discarded without a question when another deck is opened (D10) | **Fixed**, verified in the browser |
| F20 | major | Banned deck: "Ready to play" chip, "Bracket 2" line and "Fits the limits: Yes" beside the BANNED row; Optimize keeps the banned card (D4) | **Fixed** (Overview and checklist now say not legal; Optimize notes that it keeps the banned card) |
| F21 | major | Bracket checklist clipped at 1366 wide (B4, B5 hidden); Recent games box stretched tall (V1) | **Fixed**, verified in the browser |
| F22 | major | Optimize "+1/+1 counters" plans cut counter-doublers such as Doubling Season (D6) | **Fixed**, verified in the browser |
| F23 | minor | Budget plans count cards with no known price as within budget | **Fixed** (labelled "N have no known price") |
| F24 | minor | Clearing Partner replaces the chosen commander; an illegal partner pair still says "Ready to play" | **Fixed**, verified in the browser |
| F25 | minor | Deck Lab tab row: arrow keys step from the selected tab, not the focused one | **Fixed**, verified in the browser |
| F26 | minor | Test vs AI deck picker: bracket badges overlap commander names | **Fixed**, verified in the browser |
| F27 | minor | "Lands" score says "Low · 96" for a deck of 96 Forests | Review |
| F28 | major | AI opponents often never cast their commander (8 of 40 seats in 10 games; e.g. Henzie, Estrid, Saheeli). Forge AI behaviour, probably not new | **Fixed** (11 of 40 seats never cast → 2 of 40) |
| F29 | minor | Forge AI throws an error (game continues) when Sevinne, the Chronoclasm is on the battlefield | **Fixed** |
| F30 | minor | One network test uses a fixed port and fails when runs overlap | **Fixed**, tests pass |
| F31 | major | Duel chip then 3 rivals: a 4-player Commander game at 20 life (P4) | **Fixed**, verified with real game starts |
| F32 | major | "Match AI decks to my bracket" gives three copies of one precon for a Bracket 5 deck (P7) | **Fixed**, verified with real game starts |
| F33 | major | A Commander deck started in Constructed plays at 20 life with the commander in the library, without a question | **Fixed**, verified with real game starts |
| F34 | minor | After Practice, no rival-count button looks pressed; a stale "deck needs fixing" message; deck grid clipped at 1366 wide; Brawl 100 calls off-pool cards "banned"; "Play this deck" from an empty Deck Lab | **Fixed**, verified with real game starts |
| F35 | minor | Auto-pay taps painless lands for generic mana when a Talisman's colourless would do, costing 1 life later | **Fixed**, tests pass |
| F36 | minor | Exotic Orchard and Fellwar Stone show no colour chips (payment itself is right) | **Fixed**, tests pass |
| F37 | major | Closing the window during a Test vs AI run leaves the server running until the test ends, locking the folder (S6) | **Fixed**, verified |
| F38 | major | Settings › Sound panel overflows at 115% and 130% text size | **Fixed**, verified |
| F39 | minor | Card updates panel shows stale text and an enabled Install button after an install | **Fixed**, verified |
| F40 | minor | With the server stopped, the app says "busy for a moment" and offers a dead Reload | **Fixed**, verified |
| F41 | minor | Links open inside the app's own browser window, not your default browser | **Fixed**, verified |
| F42 | note | README names the Forge commit of the engine, while the bundled card data is from a newer Forge commit (card updates) | For your decision; not changed |
| F43 | minor | A concession made during an opponent's turn is filed under your next turn in the game-over list and the saved log (the table itself shows the right turn) | **Fixed** (fix 20): the table sends its turn with the concession. Checked live: conceded on an opponent's turn 6 with nothing to answer, recorded as "conceded, turn 6" |
| F44 | minor | README doesn't say to wait about 20 seconds after closing before extracting a new version over the folder; it also mentions online rooms, which the public build doesn't have | **Fixed**, verified |
| F45 | major | A second commander change in the Commander box is lost on Save (the first one sticks) | **Fixed**, verified |
| F46 | major | Deck files with "+" in the name ("Tymna + Thrasios") can't be opened or played (an old server bug, exposed by tonight's partner naming) | **Fixed**, verified |
| F47 | minor | A companion in an unmarked list is auto-picked as the commander; the import dialog's Format choice is ignored; a watched game started from Test vs AI returns to Overview; 4+ issues scroll inside a small box; a banned deck still highlights a bracket column; a no-commander tile shows a random card's art | **Fixed**, verified |
| F48 | major | An Oathbreaker or Brawl deck started in the default Commander setup (or by "Play my last deck") plays as a Commander game with no question | **Fixed**, verified |
| F49 | major | Clicking Deck Lab's Constructed tab made the app think the deck has no commander | **Fixed**, verified |
| F50 | major | The new "This is a Commander deck" question has its Cancel button cut off | **Fixed**, verified |
| F51 | minor | "No commander set" printed twice on a tile; a pasted list isn't kept for the next visit though the Paste tab is; a random rival can match a later seat's named precon; a visited screen shows the old "can't reach" message when the server is stopped | **Fixed**, verified |
| F52 | major (old) | In a crowded creature row, a chosen attacker covers the next card's click area, so clicking the next card deselects the first | **Fixed**, verified by script at four widths |
| F53 | major (old) | With crowded boards in All / Split view, an opponent's rows spill outside their panel and can cover a neighbour's commander box | **Fixed**, verified by script at four widths |
| F54 | minor | "While you were away" covers the "Declare blockers" heading; Focus tabs use slow tooltips for life / hand; a watched game's end screen has no Save log; saved log says "You's commander" and "Conceded (conceded)" | **Fixed**, verified by script at four widths |
| F55 | minor | A no-commander tile still says "No commander set" a second time under the name, cut to "No co…" at 1366 wide | **Fixed** (fix 20) |
| F56 | minor | Import dialog at 130% text size on a 1366×768 or smaller window: the three buttons start below the window (reachable by scrolling inside the dialog) | **Fixed** (fix 20): checked at 100 / 115 / 130% on 1280×720, 1366×768 and 1920×1080 |
| F57 | minor | After reopening a saved commander + Background pair, the Background can show in the "Commander" box and the creature in "Partner" (display order only; the game is right) | Open |
| F58 | **blocker** (regression from fix 19) | In an overlapped row, a creature with an aura or equipment attached could only be hovered or clicked on a narrow strip; the rest of its picture picked the attachment | **Fixed** (fix 20), re-checked on the rebuilt zip |
| F59 | major (old) | When choosing targets, clicking a creature that isn't a legal target (or is already chosen) aimed at its controller instead | **Fixed** (fix 20) |
| F60 | environment (this PC) | One quick start from Home took about 30 s (the table's first connection was reset and retried; a small image took 34 s to arrive), while two other test jobs were loading the PC. Every other start took 1.4–2.4 s | Not a Proliferate fault: this PC's local networking stalls for a minute or two now and then, also with no Proliferate running (see "The local connection stalls"). The app recovered by itself each time. Cause not found |
| F61 | minor (old, same in 0.2.0) | The zip stores paths with backslashes. Windows Explorer and PowerShell unzip it correctly; some non-Windows tools would not. The app is Windows-only | Open, left as it is |
| F62 | minor | Home doesn't show "Resume game" for a game started from another window until it is refreshed | Open |
| F63 | major on small screens (old) | At 1366×768 in All view, an opponent with about 40 creatures: their rows shrink so far that 16 of 38 creatures can't be clicked as targets. Focus and Split views work (38 of 38) | Open. Workaround: click that opponent's panel to switch to Focus view |
| F64 | minor (old) | The bottom edge (4–20%) of the cards in your lowest row doesn't respond to hover or click: the empty hand area lies over it | Open |
| F65 | minor (old, smaller than before) | A 4 px strip at the right end of a tapped card in a tight opponent row goes to the row, not the card (1920 wide, Split view only) | Open |
| F66 | minor | After you concede, the saved log still lists your next turn as an empty turn and counts it in "Turns taken" | Open |

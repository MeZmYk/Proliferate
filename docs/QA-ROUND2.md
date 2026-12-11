# Stackwise QA, round 2 (2026-12-10)

Tester: QA play-test agent. Built-in browser, one tab on `127.0.0.1:7778`. Main viewport 1440x900, plus one check each at 1920x1080 and 1280x800.
The browser pane was hidden for the whole session, so CSS animations stayed paused. Every suspected visual bug was checked against the DOM
(`getBoundingClientRect`, `getAnimations`, `elementFromPoint`) before it went into this report. Half-faded dialogs and floating cards in
screenshots were confirmed to be paused animations and are not reported.

## Games played (all started from the UI)

| # | My deck | Opponents | Length | How it ended |
|---|---|---|---|---|
| 1 | firesong-v6b (My decks) | Ashling: Feline Ferocity. Brannoc: Calling All Angels. Corvina: random (Mazirek / Korvold deck) | turn 43, about 12 min | Ashling died turn 32 and Corvina died turn 38. I conceded 1v1 against a board of angels with the **Concede** button |
| 1b | Rematch of game 1 | same | turn 4 | Conceded in a 4-player game to test the "You are out" state, then Leave |
| 2 | irulan-budget-v4c (My decks) | Feline Ferocity, Tramplesaurus Rex (3 players) | turn 20, about 7 min | Replaced by game 3 through the "End the current game?" dialog |
| 3 | Calling All Angels (precon), **Constructed 1v1** | Feline Ferocity | turn 11, 3 min | **Won** (attacked with "All → Ashling") |
| 3b | Rematch of game 3 (after "Look at the board") | same | turn 2 | Conceded, to re-test the second game over (#8) |
| 4 | "Play my last deck vs 3 AI" (it picked qa2-firesong-copy) | 3 random | turn 20 | Viewport checks. Stopped with `POST /api/game/stop` |

What I exercised:
- Blocking: drag-to-block, plus click attacker → blocker. Two blockers on one attacker (Ghalta 12/12 trample). The trample damage
  preview was correct, and the life loss matched it: 35 → 24, which is 6 trample + 5 unblocked.
- Casting the commander, and recasting it with tax after it died: `Pay Mana Cost: {3}{W}{U}{B}`.
- Activated abilities:
  - Sting's equip (two times)
  - Jace's Archivist, activated in response to Bite Down
  - Irulan's tap ability, targeting a player
  - Clue
- X spell (Banefire X=2 at a player).
- Modal spell (Destroy Evil) and Esc cancel.
- Targeting players and creatures; Path to Exile on an attacker.
- Counterspell on an opponent's Curse of Bounty.
- Trigger ordering with Reverse.
- Hold priority, Always let X resolve, End turn interrupted by attacks.
- Concede in 1v1 and in 4-player games. Rematch twice. Rejoin after a full page reload with my own spell on the stack.
- Land Tax selection with 23 options, discard to hand size, MDFC land face menu.
- Deck Lab:
  - Typo, then the did-you-mean fix
  - Save as a new deck
  - Sample hand with two mulligans, bottom 1, keep, draw
  - A 4-game test that I cancelled at 3/4, then a full 4-game test

Files this session created through the app, as the task asked:
- `my-decks/qa2-firesong-copy.txt` (identical to firesong-v6b)
- `results/2026-12-10_02-49-53_qa2-firesong-copy/`

The owner may delete both.

Timing (no freezes, no soft-locks):
- **Game 1, 4 players:** one AI round, measured from pressing E to my next decision:
  - 3.0 s at turns 6-10
  - 4.6-6.6 s at turns 14-20
  - 7.6-9.1 s at turns 26-37 with full boards
- **Game 2, 3 players:** 2-2.5 s per round.
- **Game 3, 1v1:** about 1 s per AI turn.
- **Game 4:** single AI turns took 0.1-1.6 s each.
- Rematch reached the mulligan in under 1 s.
- **Lab test (4 games):** 157 s on the server; the report said "143.2 s".

Console (onlyErrors):
- 113 entries, all `Failed to load resource: 404` from missing local `/pic` images.
- **0 JavaScript exceptions** (no TypeError or ReferenceError).

---

## Part 1: Round-1 issues re-verified

Totals: **Fixed 25 · Partly 8 · Not fixed 4 · Can't verify 2** (39 issues).

| # | Round-1 issue | Status | Evidence |
|---|---|---|---|
| 1 | Two windows fight over the seat | **Fixed (code; not re-run live)** | `table.js:237-281` handles the "replaced" message (close code 4000). The overlay reads "This game is open in another window" with a "Play here instead" button, and the client stops reconnecting. I did not open a second window this round |
| 2 | Big dialogs push OK off-screen | **Fixed** | Land Tax with 23 options at 1440x900: the grid scrolls and the footer (All, Clear, Enter, Esc, Cancel, OK (3/3)) stays visible. Same for the Enlightened Tutor list (16 cards). `table.css:461` is `max-height: min(88vh,100%)` |
| 3 | Commander missing after Rematch | **Fixed** | After Rematch, `[data-cid="100"]` exists with parent `tw-cmdslot` |
| 4 | No concede button | **Fixed** | A "Concede" button in the header opens "Concede this game? You lose this game." (Keep playing / Esc / Concede). It worked in 1v1 and in 4-player games |
| 5 | Attachment shows parent's stats | **Fixed** | Irulan equipped with Sting shows 4/4 (base 3/3) and a "1" attachment badge. The tucked Sting has no stats. `cards.js:69-101` uses `:scope >` selectors |
| 6 | Mulligan flow | **Partly** | Fixed: "Keep this hand?" comes first, "Return 0" is answered silently, the bottom step takes N picks with a live "The hand you keep: 6 cards · 3 lands" preview, and the button reads "Put 1 on the bottom". Still wrong: (a) the hand behind the dialog keeps showing all 7 cards, including the bottomed Timely Ward, while the library already reads 93; (b) after bottoming, Forge asks "Keep this hand?" again, so you can bottom a card and then mulligan anyway; (c) the dialog never says the next mulligan costs a card ("the first may be free") |
| 7 | Eliminated player still prompted | **Fixed** | A "You are out" bar shows "You were eliminated (conceded, turn 4). The others play on: you can watch." with Keep watching / Leave. Hold and End turn are disabled and the action panel says "Watching". New layout problems are in R2-12 |
| 8 | Second game over shows no result | **Fixed** | Look at the board → Rematch → concede: `.tw-over` has no `tw-peek` and shows "Ashling wins … 2 turns". The header says "Game over" |
| 9 | Selection max disagrees with the card text | **Fixed** | The server now sends `max:3` for Land Tax ("Cancel" is no longer counted). "All" selects only the first 3 and shows OK (3/3) |
| 10 | Start silently replaces a running game | **Fixed** | Play shows "A game is in progress · turn 43 … Rejoin". Start game asks "End the current game? … (turn 43) …" with Cancel / "End it and start a new game" |
| 11 | Drag-to-block fails on fast drags | **Fixed** | A one-step `left_click_drag` of Scrawling Crawler onto Ghalta registered the block. `setPointerCapture` is at `table.js:200` |
| 12 | Hover inspector covers what you click | **Partly** | Fixed: no preview while a dialog or a payment is open (`inspect.js:84-86`), and there is a hover delay. Still wrong: when the pointer rests on a hand card, the roughly 520x330 preview opens over my own battlefield. On turn 17 of game 1, Path to Exile's preview covered all my lands |
| 13 | Board wastes space, tiny cards | **Partly** | Better: my battlefield cards are now 130x181 at 1440 (they were 60x84), and my hand cards 113-172 px wide. Still wrong: opponent cards are 38-86 px. In 1v1 the opponent's single creature sits in a full-width strip. The centre of the board is still empty at 1920x1080. The worst case is in R2-1 |
| 14 | Table scrolls and stays shifted | **Fixed** | After opening "Your graveyard", `.tw-table` scrollTop is 0 and scrollHeight 900 = clientHeight 900 |
| 15 | Modal spells have no guidance | **Not fixed** | Destroy Evil (cast from hand) still reads "You activated Destroy Evil - Choose a mode". Each row is prefixed "Destroy Evil:", there is no card image, and there is **no Cancel** in the mode dialog |
| 16 | X lists values you can't pay | **Not fixed** | Banefire: the server sends `"affordableMax":2`, but the stepper let me go to 3. The dialog only says "from 0", shows no card, and has no Max button |
| 17 | "N cards can be played" counts mana abilities | **Partly** | Mana abilities are no longer counted. Unaffordable cards still are: "6 cards can be played" with 0 untapped mana (game 1, turn 10). Felidar Sovereign (6 mana) could be started with 5 lands and led to a payment screen with only Cancel |
| 18 | E stops at your own declare attackers | **Fixed** | E in main 1 with untapped creatures went straight to the next turn (`SmartStops.endTurnSkipsAttack`) |
| 19 | "Always let X resolve" does not pass | **Fixed** | Clicking "Always let Mazirek … resolve" sent `{"seq":33,"choose":[0]}` at once (`table.js:180-181`) |
| 20 | Blocker wording and math | **Fixed** | The chip reads "11 damage to you (6 trample)" for a double block on 12/12 trample plus a 5/3 unblocked, and the actual loss was 11. The prompt updates: "2 blocks set. 2 on Ghalta… press Block (2)" |
| 21 | Lands jump while paying by hand | **Can't verify** | Every affordable spell was auto-paid; manual payment only appeared for an unaffordable spell |
| 22 | 9+ card hand runs under the action panel | **Fixed** | With 11 cards the last right edge is 1057 px, and the panel starts at 1101 px |
| 23 | Log raw and lost on reload | **Partly** | Fixed: "TURN 43 · YOUR TURN" headers, phase lines hidden, no "Life: Life:", history from turn 37 back after a reload and Rejoin. Remaining: every land tap is logged ("Mana Swamp - {T}: Add {B}."), raw Forge text ("[Zone Changer: Temple of Plenty]"), and card names are not hover-inspectable |
| 24 | Seats reorder on elimination | **Fixed** | Dead Ashling stays in the left slot, dimmed, with "Out: life reached 0" |
| 25 | Home says "in progress" when over | **Fixed** | After Exit: "Last game: Ashling won on turn 2. You, Ashling · just now · Look at the board / Rematch · New game". The similar case for an eliminated player is R2-13 |
| 26 | Lab test: no cancel, ETA rises, tab lost | **Fixed** | "Cancel test" works (status `cancelled`, 3/4). The ETA counts down: 80 → 75 → 45 → 35 → 30 → 20 → 15 → 10 s → almost done. Leaving and returning reopens the running test. See R2-19 |
| 27 | No notice of what you lost during End turn | **Not fixed** | Game 1: turn 23, Relic Crush destroyed my Sunforger. Turn 42, Angel of the Ruins exiled Land Tax and Ruby Medallion, and I took 13 damage (40 → 27). No toast, no summary, no highlight. I only found it in the log. See R2-2 |
| 28 | Hold priority invisible | **Fixed** | The Hold button gets `tw-on`, `aria-pressed=true` and a glow (`tw-hold-armed`). After casting: "you're holding priority" |
| 29 | Raw Forge text and ids | **Partly** | "Land Tax (38)" is gone. Still raw: "Felidar Sovereign - Creature 4 / 6 Pay Mana Cost: (4)(W)(W)", the stack line "Bite Down (208) - Hulking Raptor (260) deals 5 damage to Jace's Archivist (45).", "[Player: You]" in trigger ordering, and the truncated "Space: Resolve Well of Lost Drea…" |
| 30 | Identical basics listed separately | **Not fixed** | Land Tax still shows 14 Mountain and 9 Plains tiles |
| 31 | Leave button stays armed | **Fixed (code)** | The armed state clears after 3 s (`table.js:1171-1173`) |
| 32 | Precon search not focused | **Fixed** | After switching to the My decks or Precon tab, typing went straight into the search box |
| 33 | Loyalty shown twice | **Fixed (code)** | The loyalty counter chip is filtered out when there is a loyalty badge (`cards.js:89-90`). No planeswalker resolved in my games |
| 34 | Stack shows "* / *" | **Can't verify** | No characteristic-defining creature was on the stack |
| 35 | Library shows the full Windows path | **Fixed** | "Deck files in your **My decks folder**" plus an "Open folder" button (`library.js:14-36`) |
| 36 | Image 404 noise, wrong language, empty alt | **Partly** | Fixed: one origin, only once per card; Scryfall results with a language other than `en` are skipped; `img.alt = name`. Still: 113 console 404 errors in this session, so the console stays noisy |
| 37 | Unfinished Settings and Support | **Fixed** | No sound item or owner-link fields in Settings. Support says "Coming soon — Tipping isn't open yet" |
| 38 | Play view mounted under the table | **Partly** | The Play form is no longer in the accessibility tree during a game. The URL stays `#/play`, and a hash change (for example `#/library`) renders a view invisibly under the table |
| 39 | Sample hand tiny, wraps 6+1 | **Fixed** | 7 cards in one row, 105x147 each |

---

## Part 2: New issues (round 2)

Counts: **0 Blocker · 4 Major · 11 Minor · 10 Polish** (25 issues).

### R2-1. Dead players keep their seats' space; the survivor is crushed into a third of the screen
- **Severity:** Major
- **Area:** Layout (multiplayer endgame)
- **Steps:** Play a 4-player game until two opponents die (game 1, turns 38-43).
- **What happened:**
  - Ashling and Corvina, both out, still had 469 px panels each.
  - Brannoc's live board of 16 permanents (9 creatures) was squeezed into the middle 469 px panel.
  - Its cards were 38-84 px wide and overlapped each other.
  - The game was effectively 1v1 by then, against 10/12 and 11/11 angels.
- **Expected:**
  - Collapse eliminated seats to a thin chip.
  - Give the remaining opponents the width.
  - Switch to the 1v1 layout.
- **Evidence:** `.tw-opp` rects `[8,469] [485,469] [963,469]`; Brannoc 16 cards, min/max width 38/84.

### R2-2. "Stop when my things are targeted" goes silent whenever you're tapped out, and nothing tells you afterwards
- **Severity:** Major
- **Area:** Stops / notifications
- **What happened:** Opponents removed my permanents and none of it stopped me:
  - Relic Crush on Sunforger (turn 23)
  - Angel of the Ruins exiling Land Tax and Ruby Medallion (turn 42)
  - Bite Down on Jace's Archivist **did** stop me (turn 13), because I had mana up.
- **Cause:** `SmartStops.decide()` returns `pass("nothing you can afford right now")` (`SmartStops.java:184`) **before** the `targetsMine` check.
  Being tapped out is exactly when the player most needs to know.
- **Expected:**
  - When tapped out, at least a non-blocking toast or flash: "Ashling's Relic Crush destroys your Sunforger".
  - A "While you were away" summary when control returns (this is #27).

### R2-3. "Affects everyone" stops fire on things that don't affect everyone
- **Severity:** Major
- **Area:** Stops
- **What happened:** In game 1, about 8 false "mass effect" stops. Each one cancelled End turn:
  - Eumidian Wastewaker's attack trigger, which only makes you and the defending player discard
  - Mazirek three times
  - Wojek Investigator twice
  - Curse of Bounty, which enchants one player
- **Example prompt:** "Corvina's Mazirek, Kraul Death Priest ability affects everyone (End turn was cancelled)".
- **Expected:** `isMassEffect` only for real "each player / each opponent / all creatures" effects that matter to you. Offer
  "Don't stop for this card again" right on the stop.

### R2-4. Reveal and "look at" prompts don't show the cards
- **Severity:** Major
- **Area:** Dialogs
- **What happened:**
  - Game 4, turn 18: a Question dialog read "Looking at cards in Brannoc's hand" with the buttons **OK** and **End Turn**.
  - No cards were shown, and the decision carried no card list.
  - "End Turn" as the cancel label of a reveal is confusing (it is Forge's label).
- **Expected:**
  - Show the revealed cards, large, with one "OK".
  - The server should include the revealed cards in the decision.

### R2-5. Game-over stats are wrong after a reload or rejoin
- **Severity:** Minor
- **Area:** Game over
- **What happened:** Game 1 (43 turns, about 12 min; I rejoined at turn 43) ended with "**1 min** played · **0** decisions · **4** clicks
  · 444 auto-passes".
- **Cause:** The metrics live in the client and reset on rejoin.
- **Expected:** The server keeps the stats, or the client stores them per game.

### R2-6. Shortcuts stop working after clicking anything in the settings drawer
- **Severity:** Minor
- **Area:** Keyboard
- **Steps:** Press S, click "Every opponent spell and ability", then press S, E or Esc.
- **What happened:**
  - Nothing happens. The drawer stays open and End turn is not sent.
  - Focus stays on the checkbox, and the `typing()` guard ignores every key (`table.js:1186`).
  - The drawer only closes with the gear button.
- **Expected:** Esc and S work while focus is in the drawer, and checkboxes don't count as typing.

### R2-7. Commander chips show raw zone names
- **Severity:** Minor
- **Area:** Command zone
- **What happened:**
  - My own chip after conceding read "Firesong and Sunspeaker · **Stack** · +2". The state had `zone:"Stack"` after the player left.
  - A commander that was never cast read "· **None**".
  - Ashling's chip read "Stack · +2".
- **Expected:** "In command zone / On battlefield / Removed", or hide the chip.

### R2-8. Countering a spell uses a text list, not the stack
- **Severity:** Minor
- **Area:** Targeting
- **What happened:**
  - Counterspell opened "Choose · Select target card" with rows "Curse of Bounty - Attach Curse of Bounty to Brannoc." and "**None**".
  - Every other target uses arrows.
- **Expected:** Arrow targeting onto the stack item, and no "None" row.

### R2-9. Tapped cards render sideways and squashed inside selection dialogs
- **Severity:** Minor
- **Area:** Dialogs
- **What happened:** The Foundry Helix "Select Permanent to sacrifice" tiles for my tapped Mountain and two Plains were landscape and cramped next to
  the upright Land Tax.
- **Expected:** Dialog tiles always upright, with a small "tapped" badge.

### R2-10. The "You are out" bar covers opponents' names and life, and a raw toast lands on top
- **Severity:** Minor
- **Area:** Elimination
- **What happened:**
  - `.tw-outbar` sits at y 54-111, over the opponent panel headers.
  - The toast "client conceded" (a raw server string) rendered over it, so the text overlapped.
- **Expected:**
  - Put the bar in the centre or dock it in the action panel.
  - Toast text: "You conceded".

### R2-11. Home says "A game is in progress" after you're out
- **Severity:** Minor
- **Area:** Home / Play
- **What happened:**
  - After conceding in a 4-player game and choosing Leave, Home read "A game is in progress · turn 19. You, Ashling, Brannoc, Corvina — Rejoin".
  - The banner lists eliminated players everywhere.
- **Expected:** "You're out · the AIs are still playing (turn 19) · Watch / End it".

### R2-12. A game ended by the server leaves the table on "Reconnecting…" forever
- **Severity:** Minor
- **Area:** Connection
- **Steps:** With a table open, end the game on the server (`POST /api/game/stop`, or a crash or restart).
- **What happened:** In 35 s there were 7 socket closes (1005, then 1006, 1006…). The header still said "Reconnecting…" and nothing offered a way out.
- **Expected:** After 2-3 failed attempts and `/api/game/status` = stopped: "This game has ended" with Home / New game.

### R2-13. Single-pick dialogs submit on the first click
- **Severity:** Minor
- **Area:** Dialogs
- **What happened:**
  - "Cleanup Phase · Select 1 card(s) to discard" discarded the card I clicked immediately, with no OK.
  - Multi-pick dialogs need OK, so the behaviour is inconsistent, and a misclick throws away a card.
- **Expected:** Select first, then confirm (Enter), at least for discard, sacrifice and exile.

### R2-14. Occasional dropped inputs
- **Severity:** Minor
- **Area:** Input
- **What happened:** 2 of about 40 deliberate inputs sent nothing:
  - The first click on Sunforger right after playing a land (game 1, turn 10). The second click worked.
  - Space right after equipping, with the pointer resting on Irulan (game 2, turn 17).
- **Suspect:** Space while a card is hovered goes through the pin-inspector path (`table.js:1197`).
- **Expected:** Primary actions never drop. Space always means pass; holding Space pins.

### R2-15. Deck Lab: fixes are below the fold in a narrow column; the column width jumps
- **Severity:** Minor
- **Area:** Deck Lab
- **What happened:**
  - At 1440x900 the did-you-mean box ("line 6 Abrdae — did you mean Abrade / Abjure / Addle") was below the fold under the deck list.
  - The list column is about 240 px wide on Sample hand and about 380 px on Test vs AI, so names wrap ("Chandra, Torch of / Defiance").
  - While the line was unknown, the panel showed "99 cards" next to "Legality note: should have at least 99 cards".
- **What worked:** clicking "Abrade" fixed the line, and the panel went to "100 cards · Ready to play".

### R2-16. Lab: stale breadcrumb and duplicated toast after "Save as"
- **Severity:** Polish
- **What happened:**
  - The title changed to "qa2-firesong-copy", but the breadcrumb still read "DECK LAB · firesong-v6b.txt" until I left and came back.
  - The toast "Saved “qa2-firesong-copy”." appeared twice.

### R2-17. Lab: cancelling throws away finished games, and elapsed time rounds oddly
- **Severity:** Polish
- **What happened:**
  - Cancelling at 3/4 games gave "Test cancelled. No report was made." Offer the report for the 3 games that finished.
  - "2 min elapsed" was shown at 92 s.

### R2-18. Lab: progress re-renders the Cancel button every tick
- **Severity:** Polish
- **What happened:** The "Cancel test" element is replaced on every poll (my element reference went stale between two calls). A click that lands
  during a re-render can be lost.

### R2-19. Phase rail at 1280 px uses cryptic abbreviations
- **Severity:** Polish
- **What happened:** The rail reads "Un Up Dr M1 Co At Bl Dm EC M2 En Cl". Use icons with tooltips, or show only the current and next step names.

### R2-20. No drag-to-play from hand
- **Severity:** Polish
- **What happened:** Dragging Deserted Beach onto the battlefield did nothing, with no feedback. Drag is only bound for blocks (`table.js:189-215`). Arena
  players drag cards to cast.

### R2-21. Toasts overlap opponent panel headers
- **Severity:** Polish
- **What happened:** "Passing until your turn (still stops if you are attacked or targeted)" renders over Brannoc's name and life at the top
  centre.

### R2-22. Question, order and mode dialogs are text-only
- **Severity:** Polish
- **What happened:**
  - Land Tax "Use triggered ability?", trigger ordering and Destroy Evil modes show no card art.
  - Trigger rows end in "[Player: You]".
  - Titles are generic: "Select" for "Discard 3 cards", "Choose" for counter targets.

### R2-23. Two Cancel buttons while targeting
- **Severity:** Polish
- **What happened:** A small "Cancel" in the prompt and a big primary "Cancel" are both shown. Keep one, and make the primary button show the hint
  "Click a target".

### R2-24. A single legal target still needs a click
- **Severity:** Polish
- **What happened:** Sting's equip with only one creature asked me to click Irulan. Pre-select the only target so Enter or Space confirms it.

### R2-25. Start-of-game copy
- **Severity:** Polish
- **What happened:** The pill reads "You are You. Waiting for the game…". Suggest "Shuffling… you're seat 1".

---

## Part 3: The 10 most impactful improvements toward "beautiful and effortless"

1. **Seat-aware board layout (R2-1, #13):**
   - Collapse dead seats.
   - Give live opponents the space: at least 100 px cards at 1440, more at 1920.
   - Use the empty centre for combat lanes and the stack.
   - Make 1v1 a true two-row layout.
2. **A visible event feed (#27, R2-2):**
   - Animate and briefly highlight anything of yours that dies, is exiled or bounced, and every life change.
   - Give a one-line "While you were away: −13 life, lost Land Tax, Ruby Medallion" when control returns.
3. **Trustworthy stops (R2-3, R2-2):**
   - Fix the mass-effect classifier.
   - When you're tapped out and something targets your things, show a notice even without a pause.
   - Add "never stop for this card" right on the stop.
4. **Card-first dialogs (R2-4, R2-22, #15):**
   - Every question shows its source card.
   - Reveals show the revealed cards.
   - Modes appear as card-styled options with "Choose two (1/2)", with Cancel.
5. **X costs done right (#16):** clamp to `affordableMax`, add a "Max" button, show the available mana and the card.
6. **One text pipeline (#29, #23):**
   - Mana symbols as pips.
   - Strip "(208)" ids, "[Player: You]" and "Creature 4 / 6".
   - No mid-word truncation.
   - Log names that can be hovered.
   - Mana-tap lines hidden by default.
7. **Mulligan polish (#6):** the hand behind the dialog updates live, the cost of the next mulligan is shown, and there is no second "Keep?" after
   bottoming.
8. **Hand ergonomics (#12, R2-20):**
   - Drag to cast and to play lands.
   - Dock the hover inspector to a fixed side area, so it never covers your own board.
   - Space always passes.
9. **Fewer clicks in searches (#30, R2-24, R2-13):** group identical cards ("Mountain ×14" with a stepper), auto-select a single legal target, and
   confirm discard and sacrifice picks.
10. **Robustness polish (R2-5, R2-6, R2-12):** game stats kept by the server, keyboard focus that never traps shortcuts, and a clean "game ended"
    screen when the server stops a game.

## What feels great now

- **Combat:**
  - Drag or click to block.
  - Multiple blockers per attacker, with arrows.
  - The live "11 damage to you (6 trample)" math, which matched real damage exactly.
  - "All → Ashling" attack buttons.
  - "Brannoc attacks you with 2 creatures (End turn was cancelled)".
- **Concede, Rematch and game over:**
  - Confirmed concede.
  - The "You are out" watch mode.
  - Rematch reaches the mulligan in under 1 s with the commander present.
  - The second game over shows its card.
  - "Last game: Ashling won on turn 2" on Home.
- **Start-game guard and in-progress banners** on Home and Play.
- **Dialogs that fit the screen**, with Enter/Esc hints. Land Tax selections are clamped to the real max.
- **Rejoin after a full reload** restores the exact decision (my spell on the stack, holding priority) and the log history.
- **Targeting:**
  - Glowing players and creatures.
  - Esc cancels cleanly, and the card returns to hand with nothing paid.
  - The MDFC face menu ("Play land Needleverge / Pillarverge Pathway").
- **Interacting at instant speed:**
  - Counterspell and an Archivist activation in response.
  - Trigger ordering with Reverse.
  - Hold priority now visibly armed.
  - "Always let X resolve" passes at once.
  - Remembered answers ("Always give this answer" on Land Tax worked the next turn).
- **Equipment displays correctly** (4/4 on the creature, an attachment badge, nothing on the tucked equipment).
- **Deck Lab:**
  - Live did-you-mean fixes.
  - Save as.
  - A London mulligan simulator with "Keep (bottom 1/1)".
  - A cancellable test with an honest countdown ETA.
  - A results page with the 95% range, how games ended and the lands/mana chart.
- **AI speed:** AI turns are quick (rounds of 1-9 s), with no freezes in about 90 minutes of play. There were no JavaScript exceptions.

## Verified OK (coverage)

- **Starting games:** Home → Play (My decks, Precon search, opponent count 1/2/3, per-seat precon, Commander and Constructed) → Start. The
  "End the current game?" guard and Cancel. "Play my last deck vs 3 AI".
- **Mulligan:** Keep, two mulligans, bottom 1.
- **Turn flow:** land plays, casting spells and artifacts, auto-pay, the manual-pay screen and Cancel.
- **Commanders:** commander cast, death, return to the command zone (auto-answered), recast with +2 tax.
- **Targeting and spells:** creatures, players, the stack (Counterspell), an X spell, a modal spell, Esc cancel, sacrifice-cost Cancel (reverted
  cleanly).
- **Abilities and the stack:** activated abilities (equip, tap and draw, Archivist, Clue offered), trigger order, Hold, Always-resolve,
  remembered answer.
- **Combat:** attacks (single, All), blocks (drag, click, double block), trample math. End turn was interrupted by an attack and by targeting
  when mana was up.
- **Ending games:** concede (1v1 and multiplayer), out state with Leave, game over, Look at the board, Rematch twice, Exit.
- **Reload and log:** reload, then Rejoin; the log drawer (L) and the stops drawer (S).
- **Viewports:** 1440x900, 1920x1080 (layout, no overflow) and 1280x800 (no overflow, hand ends at 933 px before the panel at 978 px).
- **Deck Lab:** typo, fix, Save as, Sample hand and mulligan, a 4-game test cancelled at 3/4, a full 4-game test with the report.
- **Other pages:** Settings, Support, Deck Library copy (#35, #37).
- **Console:** checked; only `/pic` 404s.
- **Cleanup:** all my games stopped (`/api/game/status` = `stopped`), viewport reset to desktop, and the one tab is used.

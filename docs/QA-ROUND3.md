# Stackwise QA, round 3 (2026-12-10)

Tester: QA play-test agent, using the built-in browser with one tab on `127.0.0.1:7778`. The main viewport was 1440x900. I also checked 1920x1080 and 1280x800.
The browser pane was hidden, so CSS animations and transitions were paused. Before reporting any visual problem I checked the DOM
(`getComputedStyle`, `getAnimations`, `elementFromPoint`, rects). Half-faded panels and odd tapped-card renders in screenshots turned out
to be paused transitions, and they are not reported. I logged every WebSocket message in the page, and that log is the source of the timings and the
"sent nothing" evidence.

## Games played (all started from Home → Play)

| # | My deck | Opponents | Length | How it ended |
|---|---|---|---|---|
| 1 | **irulan-budget-v4c** (Commander, 4 players) | Feline Ferocity (cats, exalted), Tramplesaurus Rex (Ghalta), **Peer Through Time** (mono-U) | T2–T30 for me, about 17 min. Brannoc won on T37 | Conceded mid-game (T30). Watched the "You are out" state, then Leave |
| 2 | **firesong-v6b** (Commander, 3 players) | Feline Ferocity, **Counter Intelligence** (WUR) | T3–T24 | Ended with `POST /api/game/stop` on T24 to check the ended screen |
| 3 | **Planeswalker Party [CMM]** precon as me (Commander, 3 players) | Tramplesaurus Rex, **Arcane Wizardry** (UBR) | T3 | Conceded early (T3), then watched |
| 4 | Planeswalker Party, **Constructed 1v1** (20 life) | Tramplesaurus Rex | T6 | Conceded, then **Rematch** (reached the mulligan in 1.1 s), then stopped with the API |

What I exercised:
- **Mulligans:** free first mulligan, a second mulligan with the bottom step and the new "Mulligan again (keep 5)".
- **Scry:** scry 1 (twice).
- **Blocking:**
  - Drag-to-block (Queza onto Pridemage, Fog Bank onto Llanowar Elves).
  - Click-to-block with **two blockers on one first-strike attacker** (Seht's Tiger 3/3 FS, blocked by Queza 3/4 + Scrawling Crawler 3/2). First strike killed Crawler first, then Queza killed the Tiger. The rules were correct.
  - Clear, then No blocks.
- **Commander:** commander cast (Irulan, Firesong). Firesong was removed by Dispatch and auto-returned to the command zone.
- **Activated abilities:**
  - Irulan's {T} ability, 4 times, by click and by Tab+Enter.
  - Swiftfoot Boots equip.
- **X spells:** Starstorm (clamp test) and Banefire (Max).
- **Modal and alternate-cost spells:** Boros Charm modes, and Damn's overload menu.
- **Targeting:** players, creatures, a hexproof creature (correctly not targetable), and opponents' commanders.
- **Stack:** Hold (H), Resolve all (R), End turn (E) interrupted by attacks.
- **Event surfaces:** reveals, the "What happened" feed (W), "While you were away", the log (L), the tapped-out "targets your …" toast.
- **Ending and resuming:**
  - Concede at T30 (4 players), T3 (3 players) and T6 (1v1).
  - Rematch.
  - Rejoin after a full reload, twice.
  - The ended screen after `/api/game/stop`.
  - Home and Play banners.
- **Deck Lab:**
  - Typo → did-you-mean fix
  - Save as a new deck
  - Sample hand: mulligan, keep, draw
  - Test vs AI with 4 games (run twice), and one more run cancelled
- **Settings:** Settings → Card updates → **Check for updates** pressed once. I did not press Install or Undo.

Files this session created through the app:
- `my-decks/qa3-firesong-copy.txt` (a copy of firesong-v6b)
- `results/2026-12-10_04-30-27_qa3-firesong-copy/`
- `results/2026-12-10_04-31-18_qa3-firesong-copy/`

The owner may delete all three. The Lab's saved test options in `localStorage["stackwise.testOpts"]` now hold 3 opponents and round cap 15. The round cap had been **2**; see N5.

Timing:
- **Game 1, 4 players:** one AI round (from pressing E to my next decision) took 1.2 s (T2–6), 2.7 s (T10), 3.2–4.8 s (T14–26).
- **Game 2, 3 players:** 1.1–6.8 s per AI round.
- **Game 4, 1v1:** about 2.3 s per AI turn, except the **3-minute soft-lock on T5** (N1).
- **Rematch:** 1.1 s.
- **`/api/game/stop`:** the ended screen showed under 1 s later (socket closed with code 4001).
- **Lab:** a 4-game 1v1 test took 5.8 s.

Console (onlyErrors): **0 JavaScript exceptions and 0 `/pic` 404s.** There were 5 `ERR_CONNECTION_REFUSED` errors and one `WebSocket connection to 'ws://127.0.0.1:7779/' failed`,
all from the 21 s "Connecting…" gap described in N2.

---

## Irulan deck check (irulan-budget-v4c): Princess Irulan Corrino works

| Check | Result | Evidence |
|---|---|---|
| Commander cast from the command zone | OK | T10, with 4 mana (Temple, Island, Plains, Mind Stone). The chip changed to "Princess Irulan Corrino · Battlefield · +2" |
| {T} ability offered when available | OK | The card gets `tw-playable` plus a spark badge only when she is untapped and not summoning-sick (T14, T18, T22, T26). Clicking it gives "Choose a target … {T}: You and target opponent each draw two cards. Select target opponent" with one Cancel (Esc) |
| Targeting | OK | Click on an opponent panel, or Tab cycles (dashed arrow) and Enter confirms. Rejoin after a reload kept the open target decision (T26) |
| "Whenever you draw your second card each turn, you gain 2 life" | OK | T14: me 34 → 36 (my first Irulan draw was my 2nd card that turn). T18: Vision Skeins, me 31 → 35 (+2 Irulan, +1 +1 Queza) |
| "Whenever an opponent draws their second card each turn, they lose 2 life" | OK | T14: Corvina 40 → 38. T18 (Vision Skeins, each player draws 2): Ashling 39 → 36, Brannoc 40 → 37, Corvina 36 → 34 (−2 Irulan, −1 Queza each) |
| Does not fire on the 3rd or 4th card | OK | T18, second activation on Ashling: Ashling's loss came only from Queza (36 → 36, then Queza hits), with no extra −2. Me +2 from Queza only |
| Interaction with Font of Mythos / Scrawling Crawler | OK | T26: Ashling 34 → 28 = Queza 2 + Crawler 2 + Irulan 2. Correct |
| UX cost | **Poor** (N3) | Every activation asks for trigger order (2–5 identical-controller triggers) and then a separate target click for each Queza trigger. With Font of Mythos, one draw step cost 7 clicks. Order prompts also fire during **opponents'** draw steps and break End turn |

---

## Part 1: Round-2 issues and round-1 leftovers re-verified

Totals:
- **R2 (25 issues):** Fixed 12 · Partly 5 · Not fixed 1 · Can't verify 7.
- **Round-1 leftovers (14 issues):** Fixed 4 · Partly 7 · Not fixed 1 · Can't verify 2.

| # | Issue | Status | Evidence |
|---|---|---|---|
| R2-1 | Dead seats keep their space | Can't verify | In game 1 Ashling and Corvina died after I had conceded and left (game over at T37). No 1v1 endgame inside a multiplayer table was observed |
| R2-2 | Silent when tapped out and targeted | **Partly** | New toast: "Brannoc's Dispatch targets your Firesong and Sunspeaker · Commander sent to the command zone" (G2, T19–21, tapped out). But on T17 Brannoc's **Fumigate** killed my Balefire Liege. I got only a later toast "Balefire Liege went to your graveyard", and the T18 "While you were away" box did not mention it (N8) |
| R2-3 | False "affects everyone" stops | Fixed (not observed) | 0 false mass-effect stops in 3 games. Other unnecessary interruptions remain (N6, N7) |
| R2-4 | Reveals don't show cards | **Fixed** | Angel of the Ruins search shows the Glittering Massif card large, with "OK" and "OK, and pass until end of turn". Wording problems are in N7 |
| R2-5 | Stats wrong after rejoin | **Fixed** | 1v1 after a reload and Rejoin, game over: "6 turns · 3 yours · 5 min played · 10 decisions · 48 auto-passes". `/api/game/status.you` kept the values (decisions 108, elapsedMs 1012008 for game 1) |
| R2-6 | Shortcuts dead after drawer click | Can't verify | I did not click inside the S drawer this round. L and W toggled correctly from the board |
| R2-7 | Commander chip zone names | **Partly** | Good: "On the stack · +2", "Battlefield · +4". Inconsistent: a commander in the command zone after one cast or after exile shows a bare "+2" / "+4", while uncast ones show "tax 0" (Ashling and Brannoc headers, G1 T24–30) |
| R2-8 | Counterspell uses a text list | Can't verify | Negate was never castable when a target existed. The AIs never cast a counterspell at me in 3 games with blue opponents |
| R2-9 | Tapped tiles sideways in dialogs | Can't verify | No tapped permanents appeared in a selection dialog |
| R2-10 | "You are out" bar covers headers, raw toast | **Fixed** | The out state is now docked in the action panel ("You are out · You were eliminated (conceded…) · Leave the table"). No "client conceded" toast. A new turn-number bug is in N9 |
| R2-11 | Home says "in progress" after you're out | **Fixed** (fresh render) | "You're out (you conceded) · the AIs are still playing (turn 14). Ashling, Brannoc · Watch / End it". A stale view after Leave is in N10 |
| R2-12 | Server-ended game shows "Reconnecting…" forever | **Fixed** | `/api/game/stop` gave a 4001 close and, within 3 s, "This game has ended · The game was ended from the app · Look at the board / Home / New game". New game opened Play |
| R2-13 | Single-pick dialogs submit on first click | **Fixed** | "Choose one — click to select, then OK (double-click picks at once)". It caught a real misclick (selected Talisman, re-selected Temple Bell, then OK) |
| R2-14 | Dropped inputs | **Not fixed** | G2 T3: E pressed about 1 s after the land-play decision arrived. No message was sent; the next E at +5.5 s worked. G1 T26: the click on Ashling right after entering Irulan targeting was ignored (still "Choose a target" 2.5 s later) |
| R2-15 | Lab fixes below the fold, column jumps | **Fixed** | Did-you-mean "Aetherflux Reservdae → Aetherflux Reservoir / Car / Conduit" at y = 299 px, above the fold. The list column is 372 px on Overview, Sample hand and Test vs AI |
| R2-16 | Stale breadcrumb, double toast | **Fixed** | The breadcrumb changed right away to "DECK LAB · qa3-firesong-copy.txt". Only one live-region copy of "Saved “qa3-firesong-copy”." |
| R2-17 | Cancel throws away finished games, elapsed rounding | **Partly** | Elapsed is now "0:17". I cancelled at 0/4, so I could not check the partial report; the message was "Test cancelled before any game finished, so there is no report." |
| R2-18 | Cancel button re-rendered every tick | **Fixed** | The same `Cancel test` element was still `isConnected` after 4 s of polling |
| R2-19 | Cryptic phase rail at 1280 | **Fixed** | 1280x800 rail: "Main 1 · Combat · Attack · Block · Damage · End cmb · Main 2 · End · Cleanup" |
| R2-20 | No drag-to-play | Can't verify | Not re-tested |
| R2-21 | Toasts overlap opponent headers | Can't verify | Toasts were short-lived. I did not catch one overlapping in a rect check |
| R2-22 | Text-only question/order/mode dialogs | **Partly** | Mode (Boros Charm), X (Starstorm, Banefire), reveal, scry and exile-order dialogs now show the source card. Trigger-order rows are still text only, with raw "[Phase: You]" / "[Phase: Ashling]" (Font of Mythos) |
| R2-23 | Two Cancel buttons while targeting | **Fixed** | One "Cancel Esc" and a disabled primary "Click a target" |
| R2-24 | Single legal target still needs a click | Can't verify | Every equip had 2 or more legal creatures |
| R2-25 | Start-of-game copy | **Fixed** | Toast: "Shuffling… you're seat 1" |
| #6 | Mulligan flow | **Fixed** (copy issue left) | No second "Keep?" after bottoming. The bottom step offers "Mulligan again (keep 5)" and "Let Forge choose", with a live "The hand you keep: 6 cards · 2 lands", and the button reads "Keep · put 1 on the bottom". The copy still says "put 1 card on the bottom (you keep 6). In multiplayer the first mulligan may be free", and that line also shows in 1v1 Constructed |
| #12 | Hover inspector covers your board | Can't verify | Not measurable reliably with the pane hidden |
| #13 | Board space and small opponent cards | **Partly** | 1920: opponent cards 112–156 px. 1440 1v1: about 81 px, with a mostly empty centre. 1440 4-player: Brannoc's 7 creatures are about 63 px and overlapping |
| #15 | Modal spells | **Partly** | Boros Charm: card shown, "Choose one", clean mode text, and an illegal mode is hidden. Still **no Cancel, and Esc does nothing** (N4). The prompt says "You activated Boros Charm - Choose a mode" |
| #16 | X lists values you can't pay | **Fixed** | Starstorm: "From 0 to 1 · affordable with your untapped mana". + is disabled at 1. There is a Max button and the card is shown. No way out (N4) |
| #17 | Unaffordable cards can be started | **Not fixed** | G1 T6: Illusionist's Bracers (not glowing, 1 land) opened "Pay Mana Cost: {2}" with only Cancel. G2 T6: Survival Cache did the same. Both came from hand-fan misclicks (N11) |
| #21 | Lands jump while paying by hand | Can't verify | All payments were automatic |
| #23 | Log raw and lossy | **Partly** | Turn headers are fine. Raw lines remain: "Add To Stack…", "Resolve Stack…", "(Targeting: [[Ashling]])", "Scrawling Crawler - Creature 3 / 2", "MulliganYou has kept a hand of 7 cards", "Frost Titan was put into Graveyard from Battlefield", "You scried 1 card(s)" |
| #27 | Notice of what you lost during End turn | **Partly** | "While you were away" plus toasts exist and are useful ("Brannoc −6 life (22)", "Scrawling Crawler went to your graveyard"). Key events are missing (N8) |
| #29 | Raw Forge text and ids | **Partly** | Stack: "Deep-Sea Kraken - Creature 6/6", "Anguished Unmaking - Exile Arahbo… You loses 3 life", abilities shown with the source's P/T ("3/3 You ability …"). Button: "Resolve Ghalta, Primal Hu…" (truncated mid-word) |
| #30 | Identical basics listed separately | **Fixed** | Discard dialog: "Island ×2" with a − / + stepper ("2 of 2") |
| #34 | Stack shows "* / *" | Can't verify | |
| #36 | Image 404 noise | **Fixed** | 0 `/pic` errors in the console all session |
| #38 | Play view under the table, URL | **Partly** | The URL stays `#/home` or `#/play` while the table is open. Navigating to `#/play` during a session re-shows the table instead of Play |

---

## Part 2: New issues (round 3)

Counts: **1 Blocker · 7 Major · 10 Minor · 7 Polish** (25 issues).

### N1. A pending block decision never reached the client (soft-lock)
- **Severity:** Blocker
- **Area:** Connection / protocol
- **Steps:** Constructed 1v1, Planeswalker Party vs Tramplesaurus Rex. On T4 I pressed E with Fog Bank on the board.
- **What happened:**
  - On Ashling's T5 the table showed "Ashling is thinking…" for **more than 180 s**.
  - The last WebSocket message was an `update` at `t=…687351`. Nothing came after it.
  - `/api/game/status` said `playing, turn 5` the whole time.
  - After a full page reload and Rejoin, the server delivered a `decision kind:"block"` at once: Llanowar Elves was attacking me.
  - Without a reload the game is stuck forever, and nothing on screen says so.
- **Expected:**
  - Never lose a decision.
  - The client should re-request the current decision if there is no message for N seconds while the server reports `playing`.
  - Show "Still waiting for the AI… (Reconnect)" after about 20 s.

### N2. Starting a game while you are out of the previous one leaves "Connecting…" for about 21 s
- **Severity:** Major
- **Area:** Play / connection
- **Steps:** Concede in a 3-player game, Leave, then Play → Constructed → Start game.
- **What happened:**
  - No "End the current game?" guard. That is arguably fine when you are out, but it is silent.
  - The table sat on "Connecting…" while the server was already `waiting`.
  - The first join was sent at +21.2 s and the welcome arrived at +23.9 s.
  - The console logged 5 `ERR_CONNECTION_REFUSED` errors and one failed WebSocket.
- **Expected:**
  - Join within 1–2 s: retry quickly while `status=waiting`.
  - Optionally a one-line "Ending the game you were watching" note.

### N3. Trigger ordering and per-trigger targeting turn draw steps into click marathons
- **Severity:** Major
- **Area:** Stops / dialogs
- **What happened:**
  - With Irulan + Queza + Scrawling Crawler + Font of Mythos, every draw step, **mine and each opponent's**, raised 1–2 "Put these in order" dialogs.
  - On my turns, one "Choose a target" for each Queza trigger came on top.
  - Up to 7 clicks per draw step. End turn was broken on every opponent turn (T27: two order prompts during Ashling's draw step).
  - "Always use this order for these triggers" only matches the exact same set, so 3-trigger and 4-trigger sets each asked again.
  - The order did not matter in any of these cases.
- **Expected:**
  - Auto-order triggers that one controller controls when the order cannot change the outcome (life gain/loss, draws).
  - Offer "Always target: last opponent / lowest life / ask" for "target opponent" triggers.
  - Never stop End turn for an order prompt that has no consequence.

### N4. No way to back out of an X choice or a mode choice
- **Severity:** Major
- **Area:** Casting
- **What happened:**
  - Starstorm, "Choose X": the dialog has only − / + / Max / OK. Esc sent nothing and the dialog stayed. The card was already out of my hand, so I was forced to cast it.
  - Boros Charm, "Choose a mode": same, no Cancel and Esc is a no-op.
  - Compare targeting, where Esc returns the card cleanly.
- **Expected:** Cancel (Esc) in both dialogs, rewinding the cast as targeting does.

### N5. Lab test silently ran with "Round cap 2": 4 instant draws reported as a real result
- **Severity:** Major
- **Area:** Deck Lab
- **What happened:**
  - Test vs AI with 4 games finished in **0.8 s**: "0% · won 0 of 4 · true win rate between 0% and 49%".
  - How games ended: draw/time 4, "timeout/draw 4". The lands chart stopped at turn 2.
  - The cause was `localStorage stackwise.testOpts.maxRounds = 2`, hidden under the collapsed **Advanced** section.
  - With round cap 15 the same test gave a sensible 3/4 wins and a win round of 12.
- **Expected:**
  - Validate the round cap: a minimum of about 8 for Commander.
  - Show the effective caps on the Run button.
  - Flag a report where most games ended at the cap ("All 4 games hit the round cap of 2: results are not meaningful").

### N6. Pointless "order of cards into exile" prompts
- **Severity:** Major
- **Area:** Dialogs
- **What happened:**
  - Scavenger Grounds (G1 T24) and Soul-Guide Lantern (G2 T23) each made me order my own graveyard cards before they were exiled.
  - Both interrupted End turn. The checkbox reads "Always use this order for these **triggers**", which is wrong for this prompt.
- **Expected:** Auto-answer orderings of cards moving to a public zone where order does not matter (exile, a graveyard shuffle).

### N7. Opponent reveals and own-turn triggers interrupt play
- **Severity:** Major
- **Area:** Stops
- **What happened:**
  - "Looking at a hand · Looking at cards in Brannoc's hand" for Angel of the Ruins searching a Plains (G2 T8).
  - "Looking at cards in Ashling's hand · Selesnya Sanctuary" for a bounce land (G2 T16).
  - Both cancelled my "Passing until your turn".
  - On my own turns, Corvina's suspended Deep-Sea Kraken trigger stopped me after **every** spell (3 extra Spaces on T18).
  - The button read "Resolve Deep-Sea Kraken", which sounds like the creature resolves.
  - Titles are wrong: it is a reveal, not a look at a hand.
- **Expected:**
  - Show opponent reveals as a non-blocking side card ("Brannoc revealed Glittering Massif"), and log them.
  - Don't stop on your own turn for opponent triggers that do not touch you.
  - Button text: "Let it resolve".

### N8. "While you were away" misses the most important events
- **Severity:** Major
- **Area:** Event feed
- **What happened:**
  - G2: the T17 events were "Brannoc cast Fumigate" and "Balefire Liege went to your graveyard" (confirmed in the W feed).
  - At my T18 stop the away box showed only "Ashling cast Arahbo, Roar of the World", which is a T16 event.
- **Expected:** Summarise everything since your last decision, with board wipes and your losses first.

### N9. The out-bar's elimination turn counts up with the game
- **Severity:** Minor
- **Area:** Elimination
- **What happened:**
  - G1: I conceded on T30 (the server's `eliminated[].turn` is 30). The bar read "conceded, turn 32", and later "turn 35".
  - G3: I conceded on T3. The bar read "turn 6", then "turn 11".
- **Expected:** Use the elimination turn.

### N10. Home is stale after "Leave the table"
- **Severity:** Minor
- **Area:** Home
- **What happened:**
  - After Leave, Home showed "A game is in progress · turn 26 … Rejoin". That was the view rendered before Rejoin.
  - At that moment the status was `over` (Brannoc won on T37).
  - It was correct only after navigating away and back: "Last game: Brannoc won on turn 37".
- **Expected:** Re-render or re-fetch the status when the table closes.

### N11. The hand fan reflows under the pointer, causing misclicks
- **Severity:** Minor
- **Area:** Hand
- **What happened:**
  - The same card's hit centre moved between pointer positions (Boros Charm from 493 to 465 in screenshot coordinates), so the click hit a neighbouring card or a gap.
  - Twice it started an unaffordable neighbour instead (Survival Cache for Ruby Medallion; see #17).
- **Expected:**
  - Hover should lift only the hovered card, without spreading its neighbours.
  - Make non-glowing cards inert, or show "Not enough mana".

### N12. No feedback for clicks that do nothing
- **Severity:** Minor
- **Area:** Input
- **What happened:**
  - Clicking a second land after the land drop (Temple of Enlightenment) did nothing silently.
  - So did clicking hexproof Dungrove Elder while targeting.
- **Expected:**
  - A shake plus a short reason: "You already played a land this turn", "Dungrove Elder has hexproof".

### N13. Concede is unreachable during the mulligan
- **Severity:** Minor
- **Area:** Header
- **What happened:** The modal backdrop covers the header's Concede button (`elementFromPoint` hits the backdrop div). Many players concede on a bad 7.
- **Expected:** A Concede button inside the mulligan dialog, or keep the header button above the backdrop.

### N14. Scry 1 uses the full bottom-ordering dialog
- **Severity:** Minor
- **Area:** Dialogs
- **What happened:**
  - Temple of Silence and Temple of Triumph opened a full-screen dialog with the raw prompt "Move cards to top or bottom of library: choose the cards to put on the BOTTOM (in order; the rest stay on top)".
  - It has an empty drop zone, and "OK (0/1)" reads as if one pick were required.
- **Expected:** For one card: big "Keep on top" / "Bottom" buttons.

### N15. The block preview doesn't say a blocker will die
- **Severity:** Minor
- **Area:** Combat
- **What happened:** Queza 3/4 blocking a 6/6 showed only "Queza, Augur of Agonies → Qasali Pridemage". The chip said "6 damage to you" before the block.
- **Expected:** A skull or "dies" marker on blockers and attackers that will die, as the trample math already does for damage.

### N16. Mulligan copy is contradictory and shows in 1v1
- **Severity:** Minor
- **Area:** Mulligan
- **What happened:**
  - "then put 1 card on the bottom (you keep 6). In multiplayer the first mulligan may be free". In 4-player games the first mulligan **was** free (kept 7).
  - The same text appears in 1v1 Constructed.
- **Expected:** State the actual cost: "Free mulligan: you keep 7" or "You'll keep 6".

### N17. Sample hand cards shrank
- **Severity:** Minor
- **Area:** Deck Lab
- **What happened:** Cards are 83 px wide for 7 and 71 px for 8 (after a draw) in a roughly 680 px panel. Round 2 measured 105 px.
- **Expected:** At least about 105 px, and scale down only when needed.

### N18. Banefire's affordable max may ignore Ruby Medallion (unconfirmed)
- **Severity:** Minor
- **Area:** X costs
- **What happened:** With 5 untapped lands and Ruby Medallion on the battlefield, Banefire offered "From 0 to 4" (`affordableMax:4`). With the {1} reduction, X = 5 costs {4}{R}.
- **Expected:** `affordableMax` should include cost reducers. Please verify this on the server.

### N19. The feed and away box are noisy and unlabelled
- **Severity:** Polish
- **What happened:**
  - "You gained 1 life (29 → 30)" is listed 4 times per turn, one line per Queza trigger. Merge to "+5 life (26 → 31)".
  - The 1v1 away box says "−1 life (20 → 19)" with no subject.
  - Nothing says *who* hit me.

### N20. The stack shows the source's P/T on abilities, plus raw tags
- **Severity:** Polish
- **What happened:** "3/3 You ability Whenever an opponent draws…" and "[Phase: Brannoc]" in stack items. Formidable/Surrak showed "(Targeting: [[Dungrove Elder]]) [Phase: Brannoc]".

### N21. Stop buttons still offered while watching
- **Severity:** Polish
- **What happened:** After conceding, stack items still offer "Always let Surrak, the Hunt Caller resolve". Hide them in watch mode.

### N22. Copy that sounds like Forge
- **Severity:** Polish
- **What happened:**
  - "You activated Boros Charm - Choose a mode" (it is a spell).
  - "You gains 2 life" / "You loses 3 life" in Survival Cache and Anguished Unmaking prompts.
  - "Cleanup Phase · Select 1 card(s) to discard … (choose 1)" sits under a "Discard" title, followed by a second "Choose one".

### N23. Card updates numbers are confusing
- **Severity:** Polish
- **What happened:**
  - After an update that "left out 105", Check for updates reported "0 new cards, 105 changed cards" with an Install button.
  - These are most likely the same 105 scripts that need a newer engine, so Install would leave them out again.
- **Expected:** Say "105 changed scripts need a newer engine; nothing new to install".

### N24. The empty middle of the board
- **Severity:** Polish
- **What happened:** In 1v1 at 1440, the opponent strip is 1424x300 for 2 permanents and the centre band is empty, while my hand fan overlaps itself (#13).

### N25. The X dialog doesn't show the mana pool
- **Severity:** Polish
- **What happened:** "From 0 to 4 · affordable with your untapped mana" is good. Showing the pips (and Medallion's discount) would make it trustworthy.

---

## What feels great now

- **Irulan plays exactly right.** All three abilities fire with correct math in 4-player games, the tap ability glows only when legal, and Tab+Enter targeting works.
- **Combat:**
  - Drag or click blocks.
  - Double blocks with live "N damage to you".
  - First strike resolved correctly.
  - "Ashling attacks you with 2 creatures (End turn was cancelled)".
- **Card-first dialogs.** X (with clamp and Max), modes, reveals, scry, discard and exile order all show the source card. The discard tiles group identical basics with a stepper. Select-then-confirm caught a real misclick.
- **The new mulligan bottom step:** live "hand you keep", "Mulligan again (keep 5)", "Let Forge choose".
- **Robust endings:**
  - The `/api/game/stop` ended screen.
  - The docked "You are out" panel.
  - Rematch in 1.1 s.
  - Rejoin restored an open target decision.
  - Server-kept game stats.
  - Home's "You're out · the AIs are still playing · Watch / End it".
- **Event surfaces exist:** the W feed, the "While you were away" box, and toasts such as "Brannoc's Dispatch targets your Firesong…" when tapped out.
- **Deck Lab:** did-you-mean above the fold, a stable 372 px column, Save-as updates the breadcrumb, a 4-game test in 5.8 s with an honest range, and a cancel message that explains itself.
- **Fast AI:** 1–5 s rounds in 4-player games through T30. A clean console (0 JS errors, 0 image 404s). Layout holds at 1280, 1440 and 1920 with no scrollbars.

## The 10 most impactful next improvements

1. **Never lose a decision (N1, N2).** Add a watchdog: if the server is `playing` and nothing has arrived for about 15 s, re-request the current decision. Join retries quickly while the server is `waiting`.
2. **Kill the click tax of triggers (N3, N6).**
   - Auto-order triggers that cannot change the outcome.
   - Auto-answer exile and graveyard ordering.
   - Add a "target opponent" policy (last / lowest life / ask).
   - Never break End turn for these.
3. **Back out of anything (N4, #15).** Esc/Cancel in X and mode dialogs rewinds the cast, as targeting already does.
4. **Fewer, smarter interruptions (N7, R2-3).** Opponent reveals become non-blocking side cards. Opponent triggers on your own turn don't stop you unless they touch you.
5. **A trustworthy "While you were away" (N8, N19, R2-2).** Show everything since your last decision: board wipes, your losses, who dealt damage. Merge repeated life lines.
6. **Hand ergonomics (N11, N12, #17).**
   - Hover lifts one card without reflowing the others.
   - Non-playable cards explain why ("Not enough mana", "Land already played") instead of opening a dead payment screen.
7. **Lab safety rails (N5).** Validate the round cap and minutes, show the effective settings on Run, and flag reports where most games hit the cap.
8. **One text pipeline (#23, #29, N20, N22).** Strip `[[ ]]`, "[Phase: X]", "Creature 3 / 2", "You gains", the P/T on abilities and mid-word truncation, and humanise the log ("Add To Stack" → "cast").
9. **Seat-aware layout (#13, N24, R2-1).** Bigger opponent cards (at least 100 px at 1440), use the empty centre for combat and the stack, a real two-row 1v1, and collapse dead seats.
10. **Small state fixes (N9, N10, N13, N14, N16, R2-7, R2-14).** The correct elimination turn, Home refresh after Leave, Concede during the mulligan, a two-button scry 1, honest mulligan copy, consistent commander chips, and no dropped E or target clicks.

## Verified OK (coverage)

- **Starting games:** Home → Play: My decks, Precon search (autofocus), per-seat precon, opponent count 1/2/3, Commander/Constructed switch (auto 2 players). The Start guard was skipped for a game that was over or one I was out of. New game from the ended screen.
- **Mulligan:** free first mulligan, second mulligan, bottom 1, no second Keep, Keep.
- **Turn flow:** land plays, scry, rocks, auto-pay, Hold (H), Resolve all (R), End turn (E), Space, unaffordable payment then Cancel (Esc).
- **Commanders:** Irulan and Firesong cast. A commander removed and auto-returned to the command zone. The Ghalta recast tax was shown ("+4") on the opponent's side. My own recast with tax was not affordable in time and was **not exercised**.
- **Abilities:**
  - Irulan's {T} (4 times, click and Tab+Enter).
  - Boots equip.
  - Damn's alternate-cost menu.
  - Starstorm's cast/cycling menu.
- **Spells and targeting:** X spells (clamp, Max), modal spell, player, creature, a hexproof non-target and commander targets.
- **Combat:** attacks on me (1–2 attackers), drag block, click block, double block vs first strike, Clear, No blocks.
- **Event surfaces:** reveal dialogs, the W feed, the away box, the log (L), toasts.
- **Ending and resuming:** concede at T3, T6 and T30. Watch mode, then Leave. Rematch. Reload + Rejoin (twice). `/api/game/stop` and its ended screen.
- **Viewports:** 1440x900, 1920x1080 (scrollHeight = 1080), 1280x800 (hand ends at 934 px, panel at 978 px).
- **Deck Lab:** typo → fix, Save as (`qa3-firesong-copy.txt`), Sample hand (mulligan, keep, draw), Test vs AI 4 games twice, plus one cancelled run.
- **Settings:** Card updates → Check for updates (once). Install and Undo were not pressed.
- **Not exercised this round:**
  - Sunforger
  - Planeswalker activation (none drawn and castable in the time)
  - Counterspells: none cast by the AIs; Negate never had a target
  - Reverberate and other stack targeting
  - Drag-to-play
- **Console:** checked (onlyErrors). No JS exceptions.
- **Cleanup:** every game stopped (`/api/game/status` = `stopped`), viewport reset to desktop, and only one tab on 127.0.0.1:7778 was used (I closed two stale tabs at the start).

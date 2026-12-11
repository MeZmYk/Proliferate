# Stackwise QA, round 4 (2026-12-10)

Tester: QA play-test agent, using the built-in browser with one tab on `127.0.0.1:7778` (I closed a stale second tab at the start). The viewport was 1440x900, and I reset it to desktop at the end.
The browser pane was hidden, so CSS transitions were paused. I checked every visual suspicion in the DOM (rects, `elementFromPoint`, `scrollHeight`).
A page-side WebSocket logger and a 150 ms sampler of the action panel were the source of all timings and "sent / not sent" evidence.
I did not edit any project files, did not save decks, did not touch Card updates or donation links, and did not restart the server.

## Games played

| # | My deck | Opponents | Span | How it ended |
|---|---|---|---|---|
| 1 | **irulan-budget-v4c**, Commander, 4 players | Ashling (Tramplesaurus Rex), Brannoc (Arcane Wizardry), Corvina (Peer Through Time) | T1–T41: **11 of my turns**, about 22 min | Reload + Rejoin on T37. **Conceded** on T41, watched, Leave, then Home → **End it** |
| 2 | **firesong-v6b**, Commander, 4 players | same three | T3–T56: 14 of my turns | Ashling died on T47 (dead-seat check). Leave the table, then Play → "End the current game?" → End it |
| 3 | firesong-v6b, **Constructed 1v1** | Ashling (Tramplesaurus Rex) | T1–T8 | Attacked by 3 creatures, Bolt on their turn, conceded → **Rematch** (61 ms to mulligan) → T4, conceded → Exit |

What I exercised:
- **Turn control:** End turn (E) about 40 times. Hold (H), then Resolve all (R) on Dimir Signet. Space.
- **Combat:** click-block with the "dies" preview, and attacks with "All → player" (including a planeswalker option).
- **Commander:** casts and recasts with tax (+2, +4, +6).
- **Irulan:** her {T} ability 5 times; "Always target Brannoc"; the trigger-order dialog and "Always use this order".
- **X and modes:** Banefire X with Cancel and with Max. Abrade modes.
- **Responses:** a counterspell (An Offer You Can't Refuse) on Corvina's Dismiss.
- **Firesong:** lifelink and triggers (Lightning Helix → two Firesong triggers).
- **Smaller dialogs:** scry 1, discard, and the Pathway face menu.
- **Ending and resuming:** concede twice, Rematch, reload + Rejoin, Leave, End it, and the "End the current game?" guard.

**Timing (from pressing E to my next decision):**
- G1: 1.2 s (T1–5), 2.3–5.7 s (T9–21), 7.4–8.2 s (T25–41).
- G2: 1.2–6.1 s (T3–T27), 9.4 s (T41), **16.3 s (T51) and 19.6 s (T44–46)**.
- 1v1: 0.8–2.0 s.
- Start game to first decision: 1.1 s. Rematch: 61 ms. Rejoin: 33 ms. Opponents passing on my spell: about 1.3 s ("Waiting…").
- No freeze and no lost decision. The client sent one `{"type":"resend"}` (A1).

**Console (onlyErrors):** 0 JavaScript exceptions and 0 image errors. There were 24 `WebSocket connection to 'ws://127.0.0.1:7779/' failed` errors. All are tagged "from an earlier page load", so they predate my reload. The current page logged none.

**Built-in click counter (M), G2:** "51 decisions · 52 clicks · 11 routine answers given for you · 604 unimportant passes skipped".
1v1 end screen: "15 decisions · 12 clicks · 64 auto-passes · 1 auto-answers".

---

## Part 1: QA-ROUND3 issues re-verified

Totals: **Fixed 17 · Partly 11 · Not fixed 3 · Can't verify 6.**

| # | Issue | Status | Evidence |
|---|---|---|---|
| N1 | Lost decision / soft-lock | **Fixed** (not reproduced) | Over about 160 decisions in 3 games, every decision arrived. A watchdog now exists ("Still waiting · …no question has arrived. Ask the server again · Reconnect"). Side effect: A1 |
| N2 | 21 s "Connecting…" after being out | **Fixed** | A join with a stale token gets `error`, a fresh `join` follows 1 ms later, and `welcome` arrives 4 ms after that. First decision at +1.1 s after "End it and start a new game" |
| N3 | Trigger-order and targeting click marathon | **Partly** | Detail in the Irulan section below. "Always target" and saved orders work, and End turn now continues after an order prompt. Same-controller life-gain/loss and damage triggers are **still not auto-ordered**: there were 6 order prompts before I had saved 3 distinct sets (A2) |
| N4 | No back-out of X or mode choices | **Partly** | **X: fixed.** Banefire → Esc sent `choose:[0]`, the card went back to hand, and the lands stayed untapped. **Modes: not fixed.** Abrade shows a "⚠ Can't cancel" label and has no Cancel (A6) |
| N5 | Lab round cap 2 | Can't verify | I did not open the Lab this round |
| N6 | Pointless exile-order prompts | **Fixed** | Tormod's Crypt was auto-answered in 3 ms with the toast "Cards exiled in any order (it does not matter)" |
| N7 | Reveals and own-turn triggers interrupt | **Partly** | Reveals no longer block: they are auto-closing banners ("Brannoc revealed Swamp (Dimir Aqueduct)") and never cancelled End turn. The stack button now reads "Let it resolve". However, the banners sit **on top of my battlefield** (A4), and some titles are still raw: "Transformed cards in Corvina's battlefield", "Looking at cards in Corvina's library". The Kraken case was not seen |
| N8 | "While you were away" misses key events | **Fixed** | G1 T33: "You lost 9 permanents · Destroyed / died: Talisman of Hierarchy, Princess Irulan Corrino, … and 4 more" is listed **first**, then targets ("Brannoc's Crosis's Charm targets your Temple Bell"), casts and per-opponent life. The cause of a wipe is still not named (A13) |
| N9 | Out-bar turn counts up | **Fixed** | "conceded, turn 41" while the game was on T45 |
| N10 | Home stale after Leave | **Fixed** | Right after Leave: "You're out (you conceded) · the AIs are still playing (turn 48) · Watch / End it" |
| N11 | Hand reflow misclicks | Can't verify | One coordinate click landed on Plains instead of Pathway (T3, G2). With transitions paused I can't separate reflow from a stale rect |
| N12 | No feedback on dead clicks | **Fixed** | Reasons on hover and in `data-why`: "You already played a land this turn", "Only at sorcery speed (your main phase, empty stack)", "Lands only in your main phase, with an empty stack", "Not enough mana". An unaffordable commander click gives the toast "Not enough mana for Firesong… Click again to try anyway" |
| N13 | Concede unreachable in the mulligan | **Fixed** | The mulligan dialog has its own Concede button |
| N14 | Scry 1 used the full ordering dialog | **Fixed**, with a new copy bug | The dialog is now "Scry 1 · Bottom (B) / Keep on top (T)", and T worked. But it captions the *source* as the top card (A5) |
| N15 | Block preview doesn't show deaths | **Fixed** | "Jace's Archivist → Paradise Druid · ☠ Jace's Archivist dies, Paradise Druid dies" |
| N16 | Mulligan copy | **Fixed** | 4 players: "Free mulligan … you keep all 7". 1v1: "…put 1 card on the bottom. You'll keep 6." |
| N17 | Sample-hand size | Can't verify | Lab not opened |
| N18 | Banefire max vs Ruby Medallion | Can't verify | Medallion not drawn. Without reducers the max was correct (3 lands → "0 to 2"; later "0 to 6") |
| N19 | Noisy, unlabelled feed | **Partly** | Life lines are merged per player ("Corvina −5 life (23)"), but there is still no source ("Ashling −1 life (29)") |
| N20 | Stack shows the source's P/T and raw tags | **Not fixed** | The Temple of Deceit trigger on the stack reads "You  ability" |
| N21 | Stop controls while watching | **Partly** | The out panel still shows **Hold** and **End turn** next to "Leave the table" (G1 and 1v1) |
| N22 | Forge-sounding copy | **Not fixed** | "You, you have won the coin toss… (Click on the portrait.) (choose 1)", "You, you are going 3rd", "Cleanup Phase · Select 2 cards to discard to bring your hand down to the maximum of 7 cards. (choose 2)", "Select order for simultaneous abilities (first = Resolve first)" |
| N23 | Card-update numbers | Can't verify | Not touched, as instructed |
| N24 | Empty board middle in 1v1 | **Partly** | Opponent cards in 1v1 are now 87–98 px wide (81 in round 3). The centre band is still mostly empty |
| N25 | X dialog without mana pips | **Not fixed** | Still "From 0 to 6 · ✓ affordable with your untapped mana" |
| R2-1 | Dead seats keep their space | **Fixed** | Ashling (−2) collapsed to a thin column reading "Out: life reached 0 · −2". Brannoc and Corvina widened |
| R2-7 | Commander chip | **Partly** | "On the stack · tax +4" and "Battlefield · tax +6" are consistent. A face-down (Ixidron) commander shows a blank name: "· Battlefield · tax +6" (A11) |
| R2-8 | Counterspell target as a text list | **Fixed** | "Select target noncreature spell" shows Dismiss as a card |
| R2-14 | Dropped inputs | **Fixed** (not reproduced) | Target clicks sent 9 ms and 4 ms after the decision arrived were both accepted. 0 dropped E presses in about 40 |
| R2-22 | Text-only order dialogs | **Partly** | Order rows are still text-only. With 4 rows the 4th card is cut off horizontally |
| R2-24 | A single legal target still needs a click | **Partly** | Abrade auto-targeted the only legal creature ("Targeted Sea Gate Oracle"). The counterspell with one legal spell still needed select + OK |
| #17 | Unaffordable cards can be started | **Fixed** | Toast instead of a dead payment screen (see N12) |
| #23 | Raw log | **Partly** | Better ("You scried 1 card to the top of the library"). Still raw: "Brannoc cast Into the Roil targeting [Llanowar Elves]", "Land · Paradise Druid picked {G}", "Brannoc has mulliganed down to 7 cards" |
| #27 | Notice of what was lost during End turn | **Fixed** | See N8 |
| #38 | Play view and URL | **Partly** | The URL now changes to `#/game`. Navigating to `#/play` after Leave shows Play. The Start guard "End the current game? … End it and start a new game" works |
| — | Rematch | **Fixed** | 61 ms from Rematch to the mulligan decision. See A8 for who goes first |
| — | Rejoin after reload | **Fixed** | Home showed "A game is in progress · turn 37 · Rejoin". `welcome` arrived 2 ms after join and the open decision 31 ms after that, with the toast "Reconnected" |

### Irulan (owner's deck) click count, G1 T1–T41

| Situation | Before any saved rule | After "Always target Brannoc" + 3 saved orders |
|---|---|---|
| My draw step | **0 clicks** on all 11 turns (Irulan triggers only on the 2nd draw) | 0 |
| Irulan {T} activation | **3 clicks:** click Irulan, click an opponent, OK on the order of 2–4 triggers | **1 click.** Toast: "Targeted Brannoc (always, for Princess Irulan Corrino). Change it in settings. Ordered the way you saved" |
| Temple Bell with Fate Unraveler out | 2 (click, then order OK) | not re-tested |
| An opponent drawing their 2nd card on their own turn | **1 order prompt each** (T22 Ashling, T24 Corvina). End turn then **continued** | 0 (T26–T41: zero stops) |
| Total order prompts | 6 (T17 ×2, T21, T22, T24, T25) | 0 |

**Verdict on N3:** the tools work, but the owner has to teach them three times. Irulan + Fate Unraveler produce sets that differ only in how many Unraveler copies they hold, and each new count is a new "set".

**Rules check:** all correct.
- Corvina 40 → 38 and me 38 → 40 on the first activation.
- Ashling 40 → 35 from Bell + Irulan + 2× Unraveler.
- Brannoc 35 → 31.
- Two Firesong triggers from one Lightning Helix (lifelink plus the Helix's own gain): Brannoc 25 → 22 → 16.
- The commander returned to the command zone after Ixidron and Disk.

---

## Part 2: New issues (round 4)

Counts: **4 Major · 7 Minor · 4 Polish** (15 issues).

### A1. The watchdog flashes "Still waiting… no question has arrived" and fires a resend right after you answer
- **Severity:** Major (trust)
- **What happened:**
  - G1 T1: a priority decision arrived at …10520. I thought for 23 s, then played a land at …33832.
  - 27 ms later the panel read "Still waiting · The game should be asking you something, but no question has arrived. Ask the server again. · Reconnect". The real answer came at …33892.
  - It happened again at …84011 after an E press.
  - G2: I discarded at …87884, and the client sent `{"type":"resend"}` at …87942, 58 ms later.
  - Idling 28 s on a pending decision did **not** trigger it.
- **Diagnosis:** the timer is measured from the last *server message* instead of from your last answer.
- **Expected:** start the timer when you send an answer, and show the banner only after about 15 s without a reply.

### A2. Trigger auto-order is not generalised (rest of N3)
- **Severity:** Major
- **What happened:** "Always use this order" matches only the exact multiset. Irulan + n× Fate Unraveler raised 6 prompts across 3 distinct sets, 2 of them on opponents' turns.
- **Expected:** auto-order any batch of your own triggers whose order cannot matter (life gain/loss, damage to players, draws), and don't prompt at all. Keep the dialog for genuinely order-dependent stacks.

### A3. The "Always target X with Y" checkbox is half clipped and its centre is dead
- **Severity:** Major (the feature the owner asked for is hard to click)
- **What happened:**
  - The checkbox lives inside `.tw-dyn`, which is 58 px tall with `overflow:auto` (`scrollHeight` 84).
  - The label spans y = 777–820 inside a box that ends at 797.
  - `elementFromPoint` at the label's centre returns `.tw-actions`. My first click did nothing, and only the top 20 px worked.
- **Expected:** give the targeting prompt room (auto height), or put the option on its own row above the buttons.

### A4. Transient overlays cover your own battlefield while you must act
- **Severity:** Major (layout)
- **What happened:**
  - The "While you were away" box sits over the centre of my creature row. At the G1 T22 block decision it hid Irulan and Fate Unraveler.
  - The reveal banner (about 1440x320 px, y ≈ 290–610 CSS) covered my whole creature row during my main phase (G1 T41, G2 T50).
  - The Click counter popover (M) covers Brannoc's name.
- **Expected:**
  - Dock the away box at the right edge, under the stack, or make it collapse to a chip.
  - Show reveals as a small card stack near the revealing player's panel.

### A5. The Scry 1 dialog labels the source card as the top card
- **Severity:** Minor
- **What happened:** "The top card of your library: **Temple of Deceit**" sits next to the Temple thumbnail, while the actual top card shown was Arcane Signet. The action panel still repeats the raw "Move cards to top or bottom of library: choose the cards to put on the BOTTOM…".

### A6. Mode dialogs are honest but still inescapable
- **Severity:** Minor
- **What happened:** Abrade's dialog says "⚠ Can't cancel" and offers only OK. Targeting and X can now rewind.
- **Expected:** rewind the mode choice the same way.

### A7. "Leave the table" mid-game needs a fast second click, and the hint is nearly invisible
- **Severity:** Minor
- **What happened:**
  - The first click shows a low-contrast centre text: "Click again to leave. The game waits for you until you rejoin (or it times out). To give up, use Concede."
  - A second click about 10 s later re-armed instead of leaving. Only two quick clicks left the table.
- **Expected:** a real confirm popover anchored to the button.

### A8. Rematch: the winner goes first and the loser isn't offered play/draw
- **Severity:** Minor (rules/UX)
- **What happened:** I lost game 3, and the rematch began "Ashling is going first. You, you are going 2nd" with no choice offered.
- **Expected:** in MTG the loser of the previous game chooses play or draw.

### A9. The 1v1 game-over panel says "The others play on: you are watching"
- **Severity:** Minor
- **What happened:** After a conceded 1v1, the action panel showed "You are out · You were eliminated (conceded, turn 8). The others play on: you are watching" with Hold and End turn, under the "Ashling wins" card.

### A10. Auto-pay spends painless sources first and then pays life
- **Severity:** Minor
- **What happened:**
  - G1 T21: Orzhov Signet was paid with the Island.
  - Jace's Archivist ({1}{U}{U}) was then paid with Talisman of Progress and Adarkar Wastes (log: "Talisman of Progress deals 1 non-combat damage to You", "Adarkar Wastes deals 1…").
  - Caves of Koilos ({C}, painless) stayed untapped.
- **Expected:** prefer colourless and painless sources for generic costs. Look ahead within the turn, or at least within the cost.

### A11. A face-down commander loses its name in the chip
- **Severity:** Polish
- **What happened:** After Ixidron, my chip read "· Battlefield · tax +6".
- **Expected:** "Princess Irulan Corrino (face-down) · Battlefield".

### A12. AI rounds slow down late in 4-player games
- **Severity:** Minor
- **What happened:**
  - G2 T44–46 took 19.6 s and T51–52 took 16.3 s, with only 2 AIs left. G1 T25–41 took 7.4–8.2 s.
  - The round-3 maximum was 6.8 s.
  - There was no freeze, and "X is thinking…" stayed accurate.

### A13. Event copy lacks causes
- **Severity:** Polish
- **What happened:** The away box lists "You lost 9 permanents" without saying what did it (Corvina's Nevinyrral's Disk), and life lines have no source.

### A14. Hand summary wording
- **Severity:** Polish
- **What happened:**
  - "2 cards can be played (+6 you may not afford)" and "Nothing affordable (6 marked "?")", while the cards themselves say "Not enough mana".
  - "May not" reads as "aren't allowed to".
- **Expected:** "2 playable · 6 need more mana".

### A15. An extra stop after your own instant resolves on an opponent's turn
- **Severity:** Polish
- **What happened:** 1v1 T8: I Bolted during declare attackers. After it resolved I got priority again in the same step with an empty stack ("Ashling attacks you with 3 creatures · Space: Pass").
- **Expected:** once your response has resolved and nothing new happened, continue passing.

---

## Overall verdict (as the owner would see it)

**What is great now**
- **Nothing gets lost.** The game survived about 160 decisions, a reload + Rejoin (33 ms), a rematch (61 ms), the Start guard and End it, all with 0 JS exceptions.
- **Irulan plays itself.** After teaching it once, an activation is **1 click** with a toast that explains what was auto-picked. My draw steps cost 0 clicks across 11 turns.
- **Interruptions are smart.** Opponents' turns ran with 0 stops for whole rounds. Exile ordering and the commander-zone return are auto-answered. Reveals don't block. Tapped-out targeting becomes a toast. "604 unimportant passes skipped" in one game.
- **Mistake-proofing.** Cancel works on X. Dead clicks explain themselves. The block preview shows ☠ deaths. Unaffordable casts are refused with a reason. A single legal target is auto-picked.
- **Endgame polish.** Dead seats collapse. The out-bar shows the right turn. Home stays fresh after Leave. The end screen has real stats.

**What still annoys**
- The scary "Still waiting… Reconnect" flash after long thinks (A1).
- Having to teach trigger order three times for one deck (A2).
- The key "Always target" option being half hidden (A3).
- Banners and the away box sitting on top of your own creatures (A4).
- Forge-flavoured copy everywhere: "You, you…", "(choose 2)", "You  ability", raw reveal titles (N20, N22).
- Mode spells can't be backed out of (A6).
- Late-game AI rounds of 16–20 s.

## Next 15 improvements (prioritised)

| # | Improvement | Severity | Refs |
|---|---|---|---|
| 1 | Fix the watchdog baseline: time from your last answer, never flash on send, and no resend unless more than 15 s have passed | Major | A1 |
| 2 | Auto-order order-irrelevant batches of your own triggers. Generalise saved orders to "these trigger kinds, any count" | Major | A2, N3 |
| 3 | Unclip the "Always target" row (auto-height `.tw-dyn`), and also offer it on the first targeting of a trigger | Major | A3 |
| 4 | Move overlays off your battlefield: away box as a dockable side card, reveals near the revealing player, the click counter not over headers | Major | A4 |
| 5 | One text pipeline for every Forge string: "You, you", "(choose N)", "Cleanup Phase", "You  ability", "[Llanowar Elves]", "picked {G}", reveal titles, the scry action-panel text | Major | N20, N22, #23, A5 |
| 6 | Profile late-game AI turns (target ≤ 6 s per round). Show a per-AI timer if more than 8 s | Minor | A12 |
| 7 | Cancel and rewind for mode choices (Abrade, Boros Charm) | Minor | A6, N4 |
| 8 | Smarter auto-pay: generic costs from colourless or painless sources first | Minor | A10 |
| 9 | A proper Leave confirm popover. Hide Hold and End turn while out or game over. Fix "The others play on" in 1v1 | Minor | A7, A9, N21 |
| 10 | Rematch: the loser chooses play or draw | Minor | A8 |
| 11 | Add causes to the away box and feed ("Nevinyrral's Disk destroyed 9 of your permanents"; "Unraveler −1") | Minor | A13, N19 |
| 12 | Card art in trigger-order rows, and no horizontal clipping with 4+ rows | Minor | R2-22 |
| 13 | X dialog shows the mana pips and any cost reduction, and checks Medallion-style reducers | Polish | N25, N18 |
| 14 | Continue passing after your own response resolves. Auto-pick a single legal spell target as Abrade already does | Polish | A15, R2-24 |
| 15 | Chip and hand wording: face-down commander name; "2 playable · 6 need more mana" | Polish | A11, A14 |

## Verified OK (coverage)

- **Starting games:**
  - Home → Play: My decks (irulan-budget-v4c, firesong-v6b), Commander/Constructed, opponent count 3 and 1.
  - Start guard "End the current game?" → End it and start.
  - Home "End it" when out. Exit from the end screen.
- **Mulligan:** free (4 players) and paid (1v1) copy. Keep via Enter. Concede button present.
- **Turn flow:**
  - Land plays, including the Pathway face menu.
  - Auto-pay; casts from hand and the command zone; recast tax +2/+4/+6.
  - Hold (H) → Resolve all (R).
  - End turn (E) about 40 times. Space for combat and passing.
  - Discard at cleanup (3 times).
- **Abilities and spells:**
  - Irulan {T} (5 times, click target and auto target) and Temple Bell.
  - Banefire X: Cancel via Esc, then Max = 6 → target player.
  - Abrade modes with an auto single target.
  - Warleader's Helix, Lightning Helix and Lightning Bolt (own turn and opponent's turn).
  - Counterspell targeting (An Offer You Can't Refuse on Dismiss).
  - Firesong lifelink and triggers.
- **Combat:** attacks with All → player; attacked by Ghalta + Paradise Druid; click-block with the ☠ preview; attacked by 3 creatures in 1v1 (no blockers).
- **Event surfaces:**
  - The away box (4 instances) and reveal banners (4).
  - Targeted toasts (Crosis's Charm, Silumgar's Command, Tormod's Crypt).
  - The log (L) and the click counter (M).
- **Ending and resuming:**
  - Concede ×2 (4-player T41 with watch mode and Leave; 1v1 T8 and the rematch T4).
  - Rematch. Reload + Rejoin. Leave mid-game, then Rejoin banner on Home.
  - Dead-seat collapse (Ashling −2).
- **Layout at 1440x900:** `scrollHeight` 900 and `scrollWidth` 1440, with no scrollbars. Opponent cards in 1v1 are 87–98 px wide.
- **Not exercised:**
  - Deck Lab, Settings, Card updates.
  - 1280 and 1920 viewports.
  - Ruby Medallion X math.
  - Planeswalker activation.
  - Drag-to-block and drag-to-play.
- **Cleanup:** all games ended through the app (`/api/game/status`: `running:false`, `status:over`). Viewport reset to desktop. One tab used. No files changed except this report.

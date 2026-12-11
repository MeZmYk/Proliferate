# Stackwise QA, round 1 (2026-12-10)

Tester: QA play-test agent, built-in browser at 1440x900, app at http://127.0.0.1:7778/app/.
Games played through the UI (Home/Play, no start API needed):

| # | My deck | Opponents | Length | How it ended |
|---|---|---|---|---|
| 1 | firesong-v6b | Feline Ferocity, random, random (4 players) | turn 27, about 25 min | I conceded (no concede button, so I sent `concede` over the socket) |
| 2 | irulan-budget-v4c | Feline Ferocity, Goblin Storm, random (4 players) | turn 31, about 9 min | Replaced by game 3. Brannoc was eliminated along the way |
| 3a | Calling All Angels (precon) | Feline Ferocity (1v1) | turn 6 | Concede, game-over screen |
| 3b | Rematch of 3a | same | turn 8 | Concede, then Exit |

Also covered: Deck Library, Deck Lab (Overview, Sample hand, Test vs AI with 4 games: 1 win, 97 s), Settings, Support, About,
Rejoin after a page reload, and the console (no JavaScript errors; the only console errors were 81 image 404s, see #36).

Environment notes (these are not app bugs):
- The browser pane was hidden for most of the session. Web Animations then stay `pending` with `currentTime` 0 (verified with
  `getAnimations()`). Screenshots that looked mid-animation were checked against the DOM before I reported anything.
- When I started, a game (firesong-v6b vs Calling All Angels / Jeskai Striker / Feline Ferocity, started 18 min earlier) was
  running, with its table open in another tab of the same browser profile (tab `seed`). Starting my game ended it. To stop the
  reconnect fight in #1, I pointed that tab at `/app/assets/logo.svg`.
- At the end, my game was stopped with `POST /api/game/stop` (`{"ok":true,"stopped":true}`, status `stopped`) and the viewport
  was reset to desktop.

## Summary verdict

The foundations are good, and some parts are already better than Forge/NeoForge:
- the attack declaration UI (per-defender aim, "All → X" buttons, arrows)
- arrow targeting from the source
- stops that give their reason ("Brannoc attacks you with 2 creatures (End turn was cancelled)")
- remembered answers
- trigger ordering
- the pinned card panel
- the game-over summary
- the Deck Lab test report

It is **not yet "the cleanest card game interface anyone has used"**:
- Three bugs can strand a player:
  - two windows fight over the seat forever (#1)
  - the OK button of a big selection dialog is off-screen (#2)
  - after Rematch, your commander cannot be cast (#3)
- Several readability bugs show wrong information:
  - an equipped creature shows its base P/T, while the equipment shows the creature's P/T and damage (#5)
  - an eliminated player still gets "your turn" prompts (#7)
- Basic flows are missing:
  - no concede button (#4)
  - starting a game silently kills the running one (#10)
- The board uses only a small part of a 1440x900 screen, with 60x84 px battlefield cards (#13).

Counts: **3 Blocker, 10 Major, 14 Minor, 12 Polish** (39 issues).

Timing:
- AI turns took 1-2 s each early on and up to 5-7 s each with full boards (turns 20+). A full round of 3 AIs was typically
  3-10 s.
- No freezes and no soft-locks (apart from #2, which needs the Enter key).
- Responses to my clicks were immediate.

---

## Issues

### 1. Two windows of the app fight over the seat forever: the connection drops every ~2 s
- **Severity:** Blocker
- **Area:** Connection
- **What happened:** Right after Start game, the toasts cycled "Connection lost, reconnecting…" → "Reconnected" every 2 s and
  never stopped. A second tab of the same profile still had a table mounted, and both read the same token from localStorage.
  The server closes the old connection when a seat rejoins (`WebSocketServer.java:288`). Each client reconnects 800 ms later
  (`table.js:231`; `retry` resets to 0 on every welcome) and kicks the other one, endlessly. Nothing tells the user why.
- **Steps:**
  1. Open the app in two windows or tabs (for example the Edge app window and a browser tab, or Rejoin from both).
  2. Start or rejoin a game.
- **Expected:**
  - The replaced window shows "This game is open in another window" with a "Play here" button.
  - The replaced window does not auto-reconnect.
- **Evidence:**
  - 66 socket closes logged in about 70 s, each `{code:1000, reason:"Bye", life:~1190 ms}`, each after a fresh
    `welcome … "rejoined":true`.
  - Both tabs showed the same toast loop.
  - The loop stopped the moment the other tab navigated away.

### 2. Large selection dialogs push OK/Cancel below the screen
- **Severity:** Blocker
- **Area:** Dialogs
- **What happened:** Land Tax "Select up to 3 cards from your library" listed 24 basics.
  - The dialog was 925 px tall, from y=63 to y=990, in a 900 px viewport.
  - "Cancel" and "OK (3/4)" sat at y=941, off-screen.
  - Body overflow is hidden, so the mouse cannot reach them. Only the Enter key confirmed. A mouse-only player is stuck,
    which is tracker item F123.
- **Steps:** Play Land Tax (firesong-v6b) and let it trigger while the library holds 20+ basics, at 1440x900.
- **Expected:** The dialog fits the viewport, the card grid scrolls, and the footer is always visible.
- **Evidence and cause:**
  - `.tw-dlg` has `max-height: 88%` (`table.css:448`), but its parent `.tw-modal` is a `display:grid` with an auto row
    (`table.css:443`), so the percentage does not constrain it.
  - Measured: `.tw-dlg` scrollHeight 925, `.tw-dlg-body` 882/763.
  - Fix: use `max-height: 88vh`, or `grid-template-rows: 100%` on the modal.

### 3. After Rematch, your commander disappears from the command zone and cannot be cast
- **Severity:** Blocker
- **Area:** Rematch / command zone
- **What happened:**
  - In the rematch of game 3, my command zone showed only a "tax 0" chip with no card.
  - Forge offered `"Cast Giada, Font of Hope (You, #100)"` in the priority options, but no `[data-cid="100"]` element existed
    in the DOM, so there was nothing to click.
- **Steps:**
  1. Finish a game.
  2. Click Rematch (same decks, so the commander gets the same id 100).
  3. Look at your command zone.
- **Expected:** The commander card is shown and clickable.
- **Evidence and cause:**
  - `renderCommandZone()` caches `box._sig` (`table.js:473-474`). The "me" box survives `newGameReset()`, which only removes
    `.tw-opp` (`table.js:288-290`).
  - The signature is identical in the rematch, so the function returns early. It calls `cards.get(c)`, which builds a new
    element that is never appended, while the old element was removed by `newGameReset`.
  - Fix: reset `box._sig` (or the whole `.tw-me` box) in `newGameReset`.

### 4. No concede button anywhere in the table
- **Severity:** Major
- **Area:** Table / game flow
- **What happened:**
  - "Leave the table" only leaves ("Click again to leave. The game waits for you until you rejoin (or it times out)").
  - The settings drawer has no concede either.
  - The only way out of a lost game is waiting for the timeout or using the API. I conceded by sending
    `{"seq":N,"concede":true}` on the socket.
- **Expected:** A "Concede" item (with a confirmation) in the leave menu or settings drawer.
- **Evidence:** `grep concede table/*.js` finds only the incoming `case 'concede'` toast (`table.js:278`).

### 5. A card with an attachment renders its own stats into the attachment
- **Severity:** Major
- **Area:** Readability: P/T, damage, combat badges
- **What happened:** Brannoc's Rat Token was equipped with Behemoth Sledge (state: `power 3, toughness 3, attacking "You"`).
  - The rat showed **1/1** and a sword badge "C" (left over from an earlier attack on Corvina).
  - The tucked Sledge element held "3/3 (raised)" and sword "Y".
  - The prompt said "4 unblocked damage" while the board showed two 1/1s.
  - After the rat died, the unattached Sledge kept showing **"3/3", "−3" damage and a link count of "1"** for the rest of the
    game.
  - A page reload fixes it until the next attachment change.
- **Steps:** Get attacked by an equipped creature, or attach any aura/equipment, and compare the card's P/T with
  `state.players[].battlefield[].power`.
- **Expected:** Stats render on the card they belong to.
- **Evidence and cause:**
  - `cards.js:97` `e.querySelector('.tw-stats')` (and `:68-69` `.tw-frame`) finds the **first** match in DOM order.
  - The `.tw-tuck` child (attachments) comes before the card's own `.tw-ov`, so a parent's stats are written into the
    attachment.
  - Fix: use `:scope > .tw-ov .tw-stats` and `:scope > .tw-face .tw-frame` (and the same for badges).

### 6. Mulligan flow: you bottom cards before deciding, one card per step, and the hand never updates
- **Severity:** Major
- **Area:** Mulligan
- **What happened:**
  - After "Mulligan" the new 7 appear in a "Put cards on the bottom / Return 2 card(s)" dialog before the "Keep this hand?"
    question. The counter reads "OK (0/1)" and only one card can be picked.
  - After OK, the same dialog returns ("Return 1 card(s)") still showing **all 7 cards, including the one already
    bottomed**.
  - Then a third step, "Return 0 card(s)", appears with two buttons ("OK" and a disabled "OK (0/1)").
  - Only after that does "Keep this hand?" appear. A free first mulligan (4 players) shows a pointless "Return 0" dialog.
  - "Auto" submits immediately, with no review. In game 3 the resulting 6-card hand had 0 lands, while the 7 shown in the
    dialog had included a Plains.
- **Expected:**
  - One dialog: see the 7 → Keep/Mulligan → on Keep, pick N cards at once with a live "N of 2" counter.
  - The hand updates as you pick.
  - 0-card steps are skipped.
- **Evidence:** WS sequence `mulligan` → `mulliganBottom "Return 1 card(s)" min1 max1` → `mulliganBottom "Return 0 card(s)"`
  → `mulligan`. DOM after step 1 still lists Commander's Sphere, which had already been sent.

### 7. An eliminated player keeps getting live prompts
- **Severity:** Major
- **Area:** Elimination / game over (multiplayer)
- **What happened:**
  - After I conceded in a 4-player game (state `eliminated:true, lostBecause:"Conceded"`), the table showed no
    "You are out" state.
  - The prompt kept updating: "Main phase 2 (your turn) · Space: Resolve Annie Joins Up", then "Resolve H.E.R.B.I.E. …", with
    a live primary button and a floating "Main phase 2 (your turn)" pill.
  - Clicking it sent `{"seq":55,"choose":[0]…}` for a decision that no longer existed.
- **Expected:**
  - A banner: "You were eliminated (conceded, turn 27)".
  - Options: Watch / Leave / Start new game.
  - All action buttons disabled.

### 8. The second game over at the same table shows no result
- **Severity:** Major
- **Area:** Game over / Rematch
- **What happened:**
  - After "Look at the board" on game 3a, then Rematch and a loss in 3b, only the small bottom bar (Look at the board / Exit /
    Rematch) appeared.
  - The "Ashling wins" card with stats was never shown.
- **Evidence and cause:**
  - `.tw-over` still had class `tw-peek` (`table.js:870` toggles it), and `newGameReset()` does not remove it.
  - Also, the top-left label still says "Your turn" after the game ends.

### 9. Selection limits disagree with the card text
- **Severity:** Major
- **Area:** Dialogs / rules
- **What happened:** The Land Tax prompt says "Select up to 3 cards … (choose 0 to 3)", but the decision carries `"max":4`.
  - The button shows "OK (3/4)".
  - "All" selected 4 cards and enabled "OK (4/4)".
  - I did not submit 4, so the server's reaction is unknown.
- **Steps:** Land Tax trigger → click "All".
- **Expected:** The client clamps to the number in the card text (or the server sends max 3). "All" should not exist when
  max is less than the number of options.
- **Evidence:** WS `{"kind":"select","prompt":"Land Tax (38)\n\nSelect up to 3 cards … (choose 0 to 3)","min":0,"max":4}`.

### 10. Starting a game silently ends the running one; Play shows no "game in progress"
- **Severity:** Major
- **Area:** Play setup
- **What happened:**
  - Home shows "A game is in progress … Rejoin", but the Play page (including after a page reload on `#/play`) shows nothing.
  - Clicking Start game immediately replaced the running game, with no confirmation (this happened twice in this session).
- **Expected:**
  - Play shows the in-progress banner.
  - Start asks "End the current game (turn N) and start a new one?"

### 11. Drag-to-block does not register on a normal-speed drag
- **Severity:** Major
- **Area:** Combat / blocking
- **What happened:** Two drags, blocker onto attacker, did nothing: the prompt still said "No blocks". Click attacker → click
  blocker worked every time.
- **Cause:**
  - The drag threshold is checked in a `pointermove` listener on the card element itself (`table.js:185-187`), without
    `setPointerCapture`.
  - If the first move event after pointerdown is already outside the card (a quick drag), the drag never starts.
- **Expected:** Capture the pointer, or listen on `window` after pointerdown, so drags work at any speed.

### 12. The hover inspector covers what you are clicking
- **Severity:** Major
- **Area:** Card inspection
- **What happened:** The big hover preview (about 520x330 px) opens next to the cursor almost instantly:
  - **Paying mana by hand:** it covered the next lands to tap.
  - **Selection dialogs:** it covered neighbouring cards in Land Tax and discard (screens in the session).
  - **Settings drawer:** it covered the stops drawer.
  - **Hand cards over dialogs:** a raised hand card (Needleverge Pathway) also rendered **above** the discard modal, over its
    All/Clear buttons.
- **Expected:**
  - A delay of ~350-500 ms, or Alt/hold to inspect.
  - Never cover the source/target region.
  - No hover preview while a modal or payment is active, or place it away from the pointer.
  - Hand hover z-index below modals.

### 13. The board wastes most of the screen and cards are tiny
- **Severity:** Major
- **Area:** Readability / layout
- **What happened:** At 1440x900:
  - My battlefield cards are 60x84 px.
  - Tapped lands render as 50x50.
  - Opponent commanders are 30x42 px.
  - My permanents sit in a narrow column in the middle-left. The area from x≈700 to 1180 and y≈330 to 660 stays empty all
    game.
  - In 1v1, the single opponent panel spans the full width with its cards in the top-left corner.
  - Card names and P/T are hard to read without hovering, which is far from Arena's density.
- **Expected:** Scale card size to the available area per seat, use the empty centre, and give 1v1 a two-row layout.

### 14. The table container scrolls and stays shifted
- **Severity:** Minor
- **Area:** Layout
- **What happened:**
  - Opening "Your graveyard" scrolled `.tw-table` by 32 px. Its content is 932 px tall in 900 px with `overflow:hidden`.
  - The phase rail was cut off, and the user cannot scroll back.
  - It returned only when another control was focused.
- **Evidence:** `.tw-table` scrollTop 32, scrollHeight 932, clientHeight 900.

### 15. Modal spells give no "choose two" guidance
- **Severity:** Minor
- **Area:** Dialogs
- **What happened:** Lorehold Command:
  - The title says "You activated Lorehold Command - Choose a mode" (it was cast, not activated).
  - The second prompt is identical to the first, with no "mode 2 of 2" and no reminder of what was chosen.
  - Every row is prefixed "Lorehold Command :".
- **Expected:** "Choose two (1/2)", with chosen modes shown as checked chips.

### 16. The X choice lists values you cannot pay
- **Severity:** Minor
- **Area:** Mana / X costs
- **What happened:**
  - Well of Lost Dreams' "amount of mana to pay" offered 0-3 with all lands tapped. The dialog has no card image or name,
    and no "available: 0".
  - Choosing 1 opened "Pay the cost … {1}" with only a "Cancel" button.
- **Expected:**
  - Show the card and the available mana.
  - Grey out values you cannot afford.

### 17. "N cards can be played" counts mana abilities, causing pointless stops
- **Severity:** Minor
- **Area:** Stops
- **What happened:**
  - "14 cards can be played" included 6 "Tap for mana" options and a duplicated Pathway.
  - "last chance before your turn" stops fired when the only option was tapping Mind Stone.
- **Expected:** Do not count mana abilities (or count them separately), and do not stop when only mana abilities are
  available.

### 18. End turn (E) stops at my own Declare attackers without saying why
- **Severity:** Minor
- **Area:** Stops
- **What happened:** Pressing E in main 1 with untapped creatures opened "Declare attackers". "No attacks" was then
  needed, with no "(End turn paused: you can attack)" text.
- **Expected:** E means "no attacks" by default, or the reason is shown.

### 19. "Always let X resolve" does not pass the current stop
- **Severity:** Minor
- **Area:** Stops / stack
- **What happened:**
  - Clicking it changed the label to "Always resolves ✓", but the stop stayed open and I still had to press Resolve.
  - The button is also missing from the accessibility tree (`find` could not locate it), and its hit area is small (about
    20 px tall in the stack column).
- **Expected:** One click yields and passes.

### 20. Blocker UI wording and math
- **Severity:** Minor
- **Area:** Combat
- **What happened:**
  - "1 unblocked damage" ignored trample: a 3/3 trample deathtouch blocked by a 3/2 actually dealt 3 to me (41 → 38).
  - The chip "Spirit Token → Rat Token" is ambiguous with two identical rats.
  - The prompt still read "Now click the creature(s) that block it" after the block was assigned.
- **Expected:**
  - Show the trample excess.
  - Number duplicate names (Rat Token #1/#2) or highlight on hover.
  - Update the instruction ("1 block set · Block (1)").

### 21. Lands jump position while paying by hand
- **Severity:** Minor
- **Area:** Mana payment
- **What happened:** Each tap regroups the piles (untapped vs tapped). The next Mountain moved from x=336 to x=380 (frame
  units) between clicks.
- **Expected:** Keep positions stable during payment and regroup afterwards.

### 22. A hand of 9+ cards runs under the action panel
- **Severity:** Minor
- **Area:** Hand layout
- **What happened:** With 9 cards, the last card's right edge was at 1129 px while the action panel starts at 1110 px. With
  10-11 cards it overlapped "To main 2".
- **Expected:** Compress the fan within its area.

### 23. The game log is raw and lost on reload
- **Severity:** Minor
- **Area:** Log
- **What happened:**
  - Plain text with no card hover or links and no turn separators.
  - Every phase is logged ("Phase: Corvina's First Strike Damage Step").
  - Duplicate prefixes ("Life: Life: Corvina 40 > 38").
  - After a page reload or rejoin, earlier history is gone.
  - The close button has no label.
- **Expected:** Grouped by turn, phases hidden by default, card names hoverable, history restored on rejoin.

### 24. Opponent panels reorder when a player is eliminated
- **Severity:** Minor
- **Area:** 4-player layout
- **What happened:** When Brannoc (middle seat) died, Corvina jumped from the right slot to the middle, and greyed-out
  Brannoc moved to the right.
- **Expected:** Seats stay in place; the eliminated seat greys out where it was.
- **Also:** the "Out — Life Reached Zero" text is a raw enum.

### 25. The Home banner says "A game is in progress" when the game is over
- **Severity:** Minor
- **Area:** Home
- **What happened:** After Exit from a finished game, `/api/game/status` said `"status":"over"`, but Home still said
  "A game is in progress. You, Ashling … Rejoin".
- **Expected:** "Last game: Ashling won · Rematch / New game".

### 26. Deck Lab test: no cancel, rising ETA, tab state lost
- **Severity:** Minor
- **Area:** Deck Lab
- **What happened:**
  - "Running games…" offers no Stop button.
  - The ETA went from "about 20 s left" at 60 s to "about 31 s left" at 2 min.
  - Leaving and returning to the Lab reopened Overview instead of the running test.
- **What worked:** results appeared correctly after 97 s.

### 27. Losing a permanent while End turn is running goes unnoticed
- **Severity:** Minor
- **Area:** Stops / notifications
- **What happened:** During E, Ashling attacked and killed my Ob Nixilis. I had no untapped blockers, so no stop is fine,
  but no toast or summary told me when my turn came back. I found it in the log ("Ashling assigned Qasali Pridemage to
  attack Ob Nixilis…").
- **Expected:** A "While you were away" summary when control returns.

### 28. Hold priority is invisible until you act
- **Severity:** Minor
- **Area:** Priority
- **What happened:** H worked: "you're holding priority" appeared after casting. But pressing H shows no persistent "Hold
  armed" state on the button or keyboard hint, so it is easy to forget it is on.
- **Expected:** The Hold button stays highlighted while armed.

### 29. Prompts expose raw Forge text and internal ids
- **Severity:** Polish
- **Area:** Text
- **Examples:**
  - "Use triggered ability of Land Tax (38)?"
  - "Well of Lost Dreams (99) Well of Lost Dreams (99) - Pay Mana Cost: {1}"
  - "Firesong and Sunspeaker - Creature 4 / 6 Pay Mana Cost: {4}{W}{R}"
  - "Pay Mana Cost: (4)" versus "{4}"
  - prompt text truncated mid-word in the action panel ("…until end of")
- **Expected:** Clean card names, mana symbols as pips, no ids.

### 30. Library searches list every identical basic separately
- **Severity:** Polish
- **Area:** Dialogs
- **What happened:** Land Tax showed 14 Mountains and 10 Plains as 24 tiles.
- **Expected:** Group identical cards ("Mountain ×14") with a stepper.

### 31. The Leave button stays "armed" (red outline) for minutes
- **Severity:** Polish
- **Area:** Table header
- **What happened:** After the first Leave click, the red outline persisted long after the "Click again" toast disappeared.

### 32. Precon picker does not focus its search box
- **Severity:** Polish
- **Area:** Play setup
- **What happened:** After "Pick a precon", typing went nowhere until the search box was clicked.

### 33. Planeswalker loyalty is shown twice
- **Severity:** Polish
- **Area:** Readability
- **What happened:** Ob Nixilis showed a "Loyalty ×3" counter chip over the art plus the loyalty badge "3".
- **Expected:** Hide the loyalty counter chip when the loyalty badge is shown.

### 34. Stack shows "Creature * / *"
- **Severity:** Polish
- **Area:** Stack
- **What happened:** Psychosis Crawler on the stack read "Creature * / *". Show the current value or hide P/T for
  characteristic-defining creatures.

### 35. Deck Library shows the full Windows path including the user name
- **Severity:** Polish
- **Area:** Deck Library
- **What happened:** "Deck files in C:\Users\<user>\Desktop\MTGsimV2\my-decks". Suggest "my-decks folder · Open folder".

### 36. Image fallback noise and wrong language
- **Severity:** Polish
- **Area:** Images / console
- **What happened:**
  - Each missing local image is requested twice (`:7778/pic` then `:7779/pic`), giving 2 console 404s before Scryfall. That
    made 81 console errors in the session, which are the only console errors.
  - The Scryfall fallback by set/number gave a Japanese printing (`cards/pmda/4`) in the mulligan dialog.
  - Card `<img>` elements have empty `alt`.
- **Expected:** Probe one host, add `&lang=en` (or use a named lookup), and set alt to the card name.

### 37. Settings and Support expose unfinished or owner-only things
- **Severity:** Polish
- **Area:** Settings / Support
- **What happened:**
  - "Sound effects — No sounds are included yet".
  - The owner's Ko-fi/GitHub link fields are shown to players.
  - Support's main CTAs "Buy me a coffee" and "Sponsor on GitHub" are prominent although "The donation links aren't set up
    yet".

### 38. The Play view stays mounted under the table
- **Severity:** Polish
- **Area:** Structure / accessibility
- **What happened:** During a game, `main` still contains the Play setup form (all its buttons are in the accessibility tree
  and tab order), and the URL stays `#/play`.
- **Expected:** Give the table its own route (`#/table`) and hide or inert the view underneath.

### 39. Sample hand cards are tiny and wrap 6+1
- **Severity:** Polish
- **Area:** Deck Lab
- **What happened:** The 7 cards are about 85 px wide in a 700 px panel and wrap to a second row with one card. They should
  fill the row at a readable size, with hover inspect.

---

## What already feels great
- **Attack declaration:**
  - Click a player panel to aim, then click creatures.
  - "All → Ashling / Brannoc / Corvina" buttons.
  - "attacking here" tag, curved arrows and an "Attack (2)" count.
- **Targeting:**
  - The arrow comes from the source (stack card or permanent) and follows the cursor.
  - Valid targets glow and invalid ones dim.
  - Players are targetable via their panel and avatar.
  - Esc cancels cleanly and returns the card to hand.
- **Stops with reasons:**
  - "Brannoc attacks you with 2 creatures (End turn was cancelled)"
  - "Brannoc's Vandalblast affects everyone"
  - "last chance before your turn (Corvina's end step)"
  - Timeline sampling showed E skipping entire AI rounds in 1-3 s when nothing mattered.
- **Remembered answers:**
  - "Always give this answer" on the Land Tax trigger worked across turns, with a "Remembered answer: Yes" toast.
  - "Always use this order" on trigger ordering.
  - Settings shows "2 remembered · Forget all".
- **Trigger ordering dialog:** a clear numbered order, plus Reset/Reverse.
- **Manual mana payment:**
  - Usable lands highlight and the remaining cost counts down.
  - An Auto-pay button is always present, and Cancel works.
- **Pinned card panel (right-click):** large art, oracle text, P/T, "Summoning sick", "Commander · tax +2" chips.
- **Hover preview content:** image, oracle text, P/T and status chips (only its placement is a problem, #12).
- **Rejoin after reload:** the decision and board come back exactly (blocker declaration restored mid-combat).
- **Game-over card:** winner, turns, minutes, decisions, clicks, auto-passes, auto-answers; Look at the board / Exit /
  Rematch. Rematch starts in about 3 s.
- **Play setup:** precon search, colour pips, 1-3 opponents and a summary bar.
- **Deck Lab:**
  - Overview: curve, types, colour identity, commander card.
  - Sample hand: mulligan, free first mulligan toggle.
  - Test vs AI: progress in the sidebar ("Testing 3/4"), and the result page with a 95% range, how games ended and the
    lands/mana chart.
- **Settings:** stop toggles are well explained, with per-step stop grids for both my turns and theirs.
- **No JavaScript errors** in about 50 minutes of play, and AI turns never froze.

## Top 10 fixes I would make first
1. **Single-window seat ownership (#1):** the server tells a replaced client "replaced", and that client stops reconnecting
   and offers "Play here".
2. **Dialog height (#2):** `max-height: 88vh` on `.tw-dlg` so the footer is always visible. Add Enter/Esc hints on the
   buttons.
3. **Rematch command zone (#3) and rematch game-over (#8):** reset `.tw-me-cmd` `_sig` and the `tw-peek` class in
   `newGameReset()`.
4. **`querySelector` scoping in cards.js (#5):** `:scope >` for stats, frame and badges. This fixes wrong P/T, damage and
   attack badges on anything with an attachment.
5. **Concede button + eliminated state (#4, #7):** confirm dialog, "You are out" banner, disable all action buttons.
6. **Mulligan rework (#6):** keep or mulligan on the 7 first, then one bottom dialog with N picks, a live hand and no 0-card
   steps.
7. **Board scale (#13):** size cards to the seat area (aim for 100-130 px wide battlefield cards at 1440x900), use the empty
   centre, and a 1v1 layout.
8. **Inspector placement and delay (#12):** delay it and keep it off the interaction area. No hover preview during
   payment/dialogs. Hand hover z-index below modals.
9. **Start-game guard (#10) and Home/Play status (#25):** confirm before replacing a running game, and show the true
   status everywhere.
10. **Drag reliability (#11) and selection limits (#9):** pointer capture for drag-to-block, and clamp selections to the
    card's real max (no "All" when max is less than the number of options).

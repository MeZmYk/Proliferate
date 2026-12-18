# Mobile layout audit: the game table on a phone (R27 layout)

Owner verdict after many full games on Android: "it works, but it looks like the PC layout squeezed down, and many boxes
don't fit their contents." This audit covers in-game sizing and layout only (touch gestures and the out-of-game screens
were handled by other workers).

Method: the standalone table (`bridge/web/app/table/standalone.html?fixture=NAME&device=phone`) in the built-in browser,
emulated at 375x812, 360x780, 412x915 (upright) and 915x412, 780x360 (on its side). Every fixture was measured with a
script that lists, for the table: boxes that scroll (`scrollHeight > clientHeight`), buttons / card faces / prompts cut
by an overflow ancestor or the screen edge, clamped text, and overlapping docked boxes (top bar, opponent board, stack,
docked notices, board-overview chip, your life row, decision dock, hand). Screenshots for the visual items.

Fixtures used: priority, qa12-stack-resolve, qa3-stack-target, r18a-stack, r14b-triggers30, order, choose-modes,
qa2-modes2, qa-select-big, target, r26-anytarget4 (4-player Focus view), sweep-29-payMana, payMana, r26-holdup-warn,
r26-holdup-keep, r16-attack20, block, assignDamage, number-opts, libraryTop, r15p2-longlabel, r16p-synth-long,
qa-bighand, qa3b-away (steps=reply, End turn), and a new one, **r27-loopoffer** (r26-anytarget4 plus a `loopOffer`:
Kiki-Jiki, 3 players), for decide.js renderLoopOffer.

## Findings (before the fix)

### 1. Cards cut off when they lift or pop up
| # | Where | Sizes | Measured |
|---|---|---|---|
| 1.1 | Hand: the playable lift (`.tw-playable .tw-face` -7 px) inside a hand row that clips vertically (`overflow-y: hidden`, it scrolls sideways). The gold ring / glow and the top of the card are cut | all phone sizes | 3-8 cards per fixture cut by 2-8 px at the top; non-playable cards cut 2 px at the bottom (`translateY(2px)`) |
| 1.2 | Hand with Settings > Card size = Large: layoutHand made cards 1.1x the row's height | all phone sizes | card taller than its row: top cut (formula `(ch - 6) / CH * 1.1`) |
| 1.3 | Empty hand: the row is 0 px but the hand box overflowed it | 375x812 (r18a-stack, r15p2-longlabel) | hand 808..818 on an 812 screen |
| 1.4 | Touch lift sheet (touch.js), long-press preview, galleries (qa-select-big, libraryTop, mulligan tiles) | all | on screen (no issue found; lift sheet 153..676 at 375x812, 42..254 at 780x360) |

### 2. The decision dock needs scrolling
| # | Where | Sizes | Measured |
|---|---|---|---|
| 2.1 | `.tw-table.tw-m .tw-actions { overflow-y: auto }` + `max-height: 34vh`: the whole dock scrolled, the button row first to go | upright | loop offer 212/236 (Cancel and "Tap a target" cut 18 px); payMana with chips 35/110 in a squeezed layout |
| 2.2 | On its side the dock was the right third of the 96-126 px bottom row | 915x412, 780x360 | payMana 96/106 (Cancel + Auto-pay cut 4 px), loop offer 96/275 (all four loop buttons and Cancel / main button below the edge), stack target prompt cut to one line |
| 2.3 | R23 "lone Cancel on the button row" mode turned the dock into a row-wrap flex box: nothing could shrink, the offer box (`align-items: flex-end`) slid up over the prompt text | upright | loop offer covered "Lightning Bolt deals 3 damage..." |
| 2.4 | Loop offer: text in one long line cut at the right edge, buttons of uneven width (touch.css made them 44 px) | all | 3 rows of ragged buttons |
| 2.5 | Long lists of extra buttons (targets that are not cards, pay options, attack buttons) wrapped raggedly and grew the dock row by row; chips (Auto-pay will tap..., holdup warning, blocks) did the same | all | e.g. holdup-warn 2 chips + prompt pushed the button row down |
| 2.6 | Prompt text not tappable to read the rest when clamped | all | `.tw-ptext` clamped at 2-3 lines with no way to expand on touch |
| 2.7 | Top bar on its side: Pause and More 40 px tall in a 36 px bar | 915x412, 780x360 | Pause cut 2 px at the top |

### 3. The stack
| # | Where | Sizes | Measured |
|---|---|---|---|
| 3.1 | Opened stack (tap the bar) upright: a 64 % wide sheet over the right of your battlefield, with a strip of cards left of it; rows 105 px tall (2-4 lines of text + "Always let it resolve" on every row) | upright | 3 items: list 110/385, one and a half items visible |
| 3.2 | The board-overview chip (magnifier, count) drawn over the open sheet | upright | 51x36 overlap |
| 3.3 | On its side: a 212 px column at the RIGHT of your battlefield, under / beside the dock | landscape | list 71/346, rows 98 px |

### 4. Docked notices (While you were away, revealed cards)
| # | Where | Sizes | Measured |
|---|---|---|---|
| 4.1 | While you were away: the whole box scrolled; "Open the log" below the fold | 375x812 | 152/192, link cut by 30 px |
| 4.2 | Upright the dock spanned 70 % of your battlefield height | upright | covered most of your creatures |
| 4.3 | On its side the box's list got 0 px (header + link only) and the board-overview chip overlapped it | 780x360 | ul 0 px; 30x36 overlap |
| 4.4 | Folded chip: the close button 40 px tall in a 40 px chip, 2 px down | all | cut 7 px at the bottom |

### 5. Question sheets (dialogs)
| # | Where | Sizes | Measured |
|---|---|---|---|
| 5.1 | Ordering a big trigger pile (r14b-triggers30, `tw-olist-2col`): two columns on an upright phone, each row's text a one-word strip ("Trigger / Source / 1 / Wh / a / c...") | upright | |
| 5.2 | Footer: the option line, Reset / Auto and OK on three lines, OK half under the gesture bar | upright | OK at 757..803 of 812 |

### 6. Other
| # | Where | Sizes | Note |
|---|---|---|---|
| 6.1 | Opponent tabs 40 px (upright) / 30 px (on its side), under the 44 px touch guideline (touch worker's report) | all | |
| 6.2 | "Open the log (W)" shows the keyboard key on a phone when the box was built before the table knew it was a touch screen | all | text in table.js, not changed (see below) |
| 6.3 | Opponent boards with many permanents (r16-attack20): P/T and counter pills overlap on 20-30 px cards | upright | existing magnifier chip opens the board overview; not changed |
| 6.4 | Prompt wording written for a desktop ("Targets on the stack are marked in the stack column") | all | decide.js text, not changed |
| 6.5 | Desktop: the loop offer also overflows the 199 px desktop dock (button row at 783..835 of 800) | 1280x800 | desktop layout must not change; reported only |

## What a phone shows (the layout decided)
- Always: the top bar (turn, step, Pause, menu), every life total (opponent tabs + your life row), the focused opponent's
  board, your battlefield, the stack while it holds something (a one-line bar upright, a column on its side), the open
  question with its buttons, your hand.
- One tap away: the full stack (tap the bar), a stack item's whole text and "Always let it resolve" (tap its text), the
  prompt's whole text (tap it), the log / settings / help (menu), the other boards (tabs / swipe), a crowded board's
  overview (magnifier chip), While you were away (chip).

## Fixes (bridge/web/app/table/mlayout.css, loaded by table.js after table.css / frame.css; every rule under `.tw-table.tw-m`)
- 1.1 / 1.3: the hand row keeps 10 px of headroom (`padding-top`), cards sit flat (`transform: none`); none when empty.
  The "Playable now" tray gets the same headroom.
- 1.2: table.js layoutHand sizes phone hand cards for the room under the padding and never taller than the row.
- 2.1-2.5: the dock is a grid: question (one chip + 2 lines, 1 line when there is a "what it does" line), then three
  rows that may shrink to nothing and scroll on their own if they must (offer max 132 px, chips max 2 lines, extra buttons
  max 2 rows), then the button row, which never moves. Upright the dock takes the height it needs and the boards give
  way (bottom grid row `max-content`, boards keep their 140 / 110 px minimums). The lone-Cancel mode puts Cancel and the
  button row side by side in the same grid. Extra buttons (3+) are equal tiles two per row; chips one line each
  (tap one to read all of it); loop offer: one line of text (tap to read), the main choice across the width, the other
  three side by side; button labels wrap inside the button instead of running out.
- 2.2: on its side the dock is a column at the right from under the opponent's board to the bottom (height computed
  from the stage with container units); your battlefield gives it that width.
- 2.6: table.js: a tap on the dock's prompt, a dock chip or the loop-offer line toggles the full text (the existing
  tap-to-unclamp handler, extended).
- 2.7: Pause / More 32 px on its side.
- 3.1-3.3: stack rows: 28 px card (36 px for the item that resolves next), who + Spell / Ability and one line of text
  (two for the next one); tap the text for all of it and "Always let it resolve". Upright the opened sheet spans your
  whole battlefield and the magnifier chip steps aside. On its side the stack column is at the LEFT, above your life box,
  the same width (three columns: stack + you | board + hand | the question).
- 4.1-4.4: While you were away: header + close and "Open the log" always in view, only the list scrolls; upright the
  notice area is the lower two thirds of your battlefield; on its side a compact header and link (list keeps 2-3
  lines) and the magnifier chip moves left while a notice shows; the folded chip's close button fills its height.
- 5.1 / 5.2: one column for ordering on an upright phone; footer = the option line, then one row of buttons with OK at
  the right.
- 6.1: opponent tabs 44 px upright; on its side the visible tab stays 30 px and its touch area grows to 44 px.

## Verified after the fix
Measured with the same script (no scrolling dock, no cut button, no overlap) and screenshots:
- 375x812: priority, qa12-stack-resolve, qa3-stack-target, r27-loopoffer, sweep-29-payMana, r26-holdup-warn,
  r26-holdup-keep, r26-anytarget4, block, qa-bighand, r16p-synth-long, r14b-triggers30, assignDamage, number-opts,
  libraryTop, qa2-modes2, qa3b-away (expanded and chip), touch lift sheet.
- 360x780: qa3-stack-target, qa12-stack-resolve, sweep-29-payMana, r26-holdup-warn, target, r18a-stack, r16-attack20,
  block.
- 412x915: r27-loopoffer, qa12-stack-resolve with the stack sheet open, tap-to-expand on a stack row and the prompt.
- 915x412: r27-loopoffer, qa3-stack-target, sweep-29-payMana, qa12-stack-resolve, r26-holdup-warn, target, r18a-stack,
  block, qa3b-away.
- 780x360: qa12-stack-resolve, r27-loopoffer, r26-holdup-warn, block, qa3b-away, priority + touch lift sheet.
- Desktop 1280x800 (`device=auto`): qa3-stack-target and r27-loopoffer: every box's rectangle identical before and
  after (top, opponents, mid, field, stack, dock, life box, hand, decision dock, prompt, button row).

Left as designed scroll areas (they scroll inside, the buttons stay): the opened stack with 3+ long items at 360-375 px,
the stack column on its side (1-2 items visible, count in the title), a loop offer at 780x360 (the second row of
loop buttons scrolls inside the offer; Cancel and the main button stay), the While you were away list.

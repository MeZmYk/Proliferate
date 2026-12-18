# Phone table v2 (R28)

The owner, after playing on his phone on its side: "Look how insanely busy this screen looks ... this needs to be so much
simpler and cleaner." Rounds R21-R27 made the desktop table *fit* a phone. This round gives the phone its own table:
few things on screen, everything else one tap away.

Files: `bridge/web/app/table/phone.css` + `phone.js` (loaded by table.js, active only while the table root has `tw-m`,
i.e. a phone upright or on its side). Every rule is scoped to `.tw-table.tw-p2`, a class phone.js sets together with
`tw-m`, so the desktop never sees any of it. A player who wants the R27 layout back can set
`localStorage['tw.phoneLayout'] = 'classic'`, or add `?phone=classic` to the table's address (no UI for it: it is an
escape hatch and a before / after switch, not a setting).

## Landscape (primary): 780 x 360 CSS px and up

```
+----------------------------------------------------------------------------------------------+
| (P3) Main 1  T3 |  [P2 40] [P3 39 *] [P4 40]  |  P3 casts Lightning Bolt -> you    | || | ... |   32 px strip
+----------------------------------------------------------------------------------------------+
|                                                                                 [Stack 2 >] |
|        their creatures (big)                 their other permanents   [Lands 7]             |   focused opponent
|                                                                                             |
| - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - |
|        your creatures (big)                  your other permanents    [Lands 6]             |   your board
|                                                                                             |
+------+------------------------------------------------------------------+-------------------+
| You  |  hand card  hand card  hand card  hand card  hand card           | (banner when you  |
|  40  |  (whole cards, overlapped when many, never cut)                  |  must decide)     |
| [cmd]|                                                                  |  [...] [ Pass ]   |
+------+------------------------------------------------------------------+-------------------+
```

* **Top strip (32 px)**, left to right: the active player's initial and the step ("Main 1", "Blockers") with the turn
  number; one chip per opponent (initial or short name and life; a blue pulsing dot while they think; a gold ring on
  the active player; the board shown is filled; a pin mark when pinned; during a target question the chips whose board
  holds targets glow with a count, as the tabs did); the announcement line ("P3 casts Lightning Bolt") in the room
  that is left, one line, cut with "..."; Pause and More at the right. "While you were away" is a dot on More.
* **Boards**: the focused opponent's board on top, yours below, both the full width. No header row, no commander column,
  no frames: the opponent's name, life, counts and commander are in their chip. Lands are one stack per player
  ("Lands 7", untapped count while paying) that opens with a tap, and opens by itself whenever a question needs a land
  (paying mana by hand, a target, a land to sacrifice). Creatures get the room that frees up. A card shows at most two
  marks: power / toughness (or loyalty) and one dot when it has counters; everything else (counters by name, chosen
  colour / type, attachments, damage) is in the long-press details. No magnifier chips: "Whole board" is in each
  player's sheet.
* **Bottom row**: your chip (life; a tap opens your sheet), your commander as a card next to the hand (tap to cast, as
  before), the hand as whole cards (they overlap rather than shrink; nothing is cut at the bottom), and the action
  corner.
* **Action corner** (bottom right, no panel): the main button (Pass / Let it resolve / To main 2 / Confirm / Cancel ...)
  and a small "..." for Hold, End turn, Resolve all and Undo. Hold shows as a lit ring on "..." while it is on.
  When nobody waits for you the corner shows nothing but "..." (the thinking dot is in the top strip).
* **Prompt banner**: only when you must decide (target, attackers, blockers, pay, choose, number, unless-cost, loop
  offer, hold-up warning): one short line above the buttons ("Choose a target: Counterspell"), a tap shows all of it.
  A plain "you may play" stop shows no text at all: the playable cards glow.
* **Choices with many options** (players to target, ways to pay, loop offer, attack buttons) open as a small sheet
  above the buttons, scrolling inside itself; the main button never moves.
* **Stack**: nothing while empty. Otherwise one pill at the top right of the board: "Stack 2 · Lightning Bolt (P3)".
  A tap opens the sheet (the existing stack list, with "Always let it resolve" on a tapped row); a tap on its title
  closes it. A target question that needs a stack item opens it by itself (as before).

## Portrait: 375 x 812 / 412 x 915

```
+-----------------------------------+
| (P3) Main 1 T3          || ...    |  strip 1: turn, pause, more
| [P2 40] [P3 39 *] [P4 40]         |  strip 2: opponent chips (scroll sideways if many)
+-----------------------------------+
|  focused opponent's board         |
|            [Lands 7]   [Stack 2 >]|
|- - - - - - - - - - - - - - - - - -|
|  your board                       |
|            [Lands 6]              |
+-----------------------------------+
| (banner when you must decide)     |
| You 40 [cmd]          [...][Pass] |
| hand: whole cards, a fan          |
+-----------------------------------+
```

## One tap away

| What | Where |
| --- | --- |
| An opponent's hand / library / graveyard / exile counts, poison, counters, commander damage to you, status marks, commander card and tax, "Whole board", "Pin this board" / "Follow the game" | tap their chip (first tap shows their board, a tap on the chip of the board shown opens the sheet) |
| Your library / graveyard / exile, poison, counters, commander damage taken, floating mana, marks | tap your chip |
| The stack in full, "Always let it resolve" | tap the stack pill |
| Lands | tap the land stack |
| Hold, End turn, Resolve all, Undo | "..." in the action corner |
| Log, help, settings, concede, leave, While you were away | More (top right) |
| A card's full text, counters, attachments | long-press (unchanged) |

## Overlays

* The turn banner is a small pill under the strip for 1.2 s ("P3's turn · T24"), never a big title over the board.
* "While you were away" is never a floating chip on a phone: a dot on More, and its entry in More opens the log.
* Announcements only in the strip.
* Toasts sit just under the strip, one line.

## Dialogs (gallery, library search, discard, order, modes, numbers)

Title one line; the prompt text clamped to two lines (a tap shows all); the source card shown small; cards sized from
the height that is left after the title and the button row, so a row of cards is never cut; the button row is always
visible at the bottom.

## Visuals

No gold frames, corner ornaments or panel borders on a phone; flat panels in the same colours (`--t-panel`,
`--t-accent` gold for "your move", `--t-info` blue for "thinking").

## Android

`MainActivity` hides the status and navigation bars (sticky immersive: a swipe from the edge shows them for a moment)
and lays the page out into the display cutout on the short edges. The page tells the app when a game is on
(`window.ProliferateHost.setImmersive(true / false)`, a new method on the existing JS bridge: phone.js calls it when the
table mounts and unmounts, and a new page load turns it off). An older APK without the method simply stays as it was.

## Unchanged

The desktop (pixel-identical; checked by comparing every box of 8 fixtures at 1280 x 800 before and after), the touch
model (tap lifts a card into the preview sheet with Play / Keep mana open / Details / Back, long-press = details),
hold-up pin, loop offer, target glow on the opponent chips, "a mana tap taps and a second tap untaps".

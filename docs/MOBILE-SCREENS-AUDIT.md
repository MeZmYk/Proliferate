# Phone audit of the out-of-game screens (R27 screens, 2026-12-13)

Scope: Home, Play setup, Decks (library), the deck editor, Deck Lab (Overview, Real curve, Optimize, Sample hand, Test vs AI
and Home's focused Test vs AI page, with results), Settings, About, Support, Play with friends (host and join tabs),
`join.html` (a friend's phone browser), the tour, and the dialogs and pickers (import list, rename sheet, deck "..." menu,
precon picker). The game table and the Watch-AI table are out of scope (other workers).

How: the app server from source (`java bridge/Launcher.java app --quiet true --port 8803 ...`) with a scratch decks /
results / prefs / records / data folder, two copies of the seed deck (one with a long name), and one 2-game test run for
the results view. The built-in browser emulated 375x812, 360x780, 412x915 and 915x412. A script listed every element
past the right edge, every page-level sideways scroll, every clipped text and every control under 38-40 px; screenshots
backed it up. In landscape the emulator drops touch at 915 px, so landscape was checked with `?device=phone` (a real
phone on its side is coarse-pointer and gets `html.touch`).

Already fine before this pass (R21-R24 phone work): the app bar and bottom tabs, Home, the Play setup and its start bar,
Deck Library, the deck editor fold, Overview, the precon picker, the import dialog (full-screen page), the rename sheet
and the deck menu sheet, About, Support, Play with friends, the tour (all 10 steps keep their card inside the screen).

## Findings (before) and status

| # | Screen | Size(s) | Problem | Status |
|---|--------|---------|---------|--------|
| 1 | Test vs AI (Home's focused page `#/lab?tab=test&pick=1`) | 360, 375, 412 | "Use the list open in the Deck Lab: <name>" button ran to x=480: the whole page scrolled sideways (main 480 px wide) | Fixed: the button wraps, the deck name included |
| 2 | Deck tiles (Home, Decks, Play) | all phone | the "..." button (36x36) sat on the commander card's name and cost; under the 44 px target | Fixed: 40x40, moved under the card beside the colour pips; the whole card shows |
| 3 | Sample hand | all phone | New hand / Mulligan / Keep / Draw next card: four widths in a ragged 2 + 2 | Fixed: 2x2 equal buttons upright, one row of 4 equal on its side |
| 4 | Test vs AI form | all phone | Run test and Watch AI play it: two widths stacked at the left | Fixed: one row of two equal buttons (capped at 520 px on its side) |
| 5 | Test vs AI results, card table | 360-412 | 7 px wider than its panel: last column cut, headers on four lines | Fixed: tighter cells, plain header letters; fits at 360, 375, 412 |
| 6 | Test vs AI results, opponent table | 360-412 | 29 px wider than its panel ("Your win %" cut) | Fixed: fits at 360, 375, 412 |
| 7 | Test vs AI results, Commander stats | all phone | 3 stat boxes in a 2-column grid left a hole | Fixed: an odd last box spans the row |
| 8 | Test vs AI results, "Lands and mana per turn" chart | phone upright | end labels "Lands" / "Mana sources" sat on the lines, on each other and cut at the right edge | Fixed: the narrow phone drawing has no end labels (the legend above names the lines) |
| 9 | Real curve, Roles | all phone | the role chips were 30 px tall | Fixed: 40 px |
| 10 | Optimize, goals | all phone | the Style / Bracket / Budget label sat inline and the chips wrapped under it (ragged left edge) | Fixed: each label on its own line, chips from one left edge |
| 11 | Optimize, Bracket ladder | all phone | card lines (tap = the card) were 20 px tall | Fixed: about 30 px lines (5 px more above and below) |
| 12 | Play (Rivals 1/2/3), Test vs AI (Opponents 1/2/3) | all phone | number buttons 33-36 px wide | Fixed: 44 px minimum width for segment buttons on touch |
| 13 | Home | all phone | "Open library" a 20 px tall link | Fixed: 40 px tall (the tablet rule now applies to every touch device) |
| 14 | Settings, Card updates / Data | phone upright | a long label beside one button was squeezed into a narrow column ("Your card scripts": 11 lines) | Fixed: label on top, full-width button below (upright only) |
| 15 | Settings, Sound | all phone | "Reset sound settings" a 15 px tall link (inline padding 0) | Fixed: a 43 px invisible hit area; same layout |
| 16 | join.html (a friend's phone) | all phone | the name box had no `type`, so it got no app styling (21 px tall, grey, 13 px text); Join / Ready 38 px; quick chat 30 px | Fixed: `type="text"` (styled like every other text box), 44 / 40 px buttons on a touch screen |
| 17 | join.html | 360-412 | "Use this list" and "Let the host pick..." two widths on two ragged lines | Fixed: both full width |

Not changed (checked, reasons):

- Small buttons at 38 px (`.btn.sm` and the Optimize chips on touch): the R21/R22 phone layout chose 38 px for small
  buttons and 44 px for normal ones. They are under the 44 px guideline but every one was at least 38 px; raising all of
  them would change spacing on every screen. Left as designed; listed here for the owner.
- Inline text links in sentences (About / Support credits, "Turn on online insights", "Buy") are 34-39 px tall with an
  enlarged padding hit area (R23). Fine for links inside running text.
- The Format strip (Commander ... Oathbreaker) and the Deck Lab tab strip scroll sideways inside themselves by design
  (the selected tab scrolls into view; checked: Test vs AI shows when it is selected).
- "Show as table" under the mana chart (7 columns) scrolls sideways inside its own box; it is opt-in, and its data is
  the chart above.
- Settings > Sound > Music: a select shows only its chosen text ("Automatic (calm on menus, battle in ga..."); the native
  picker shows the full names. A select can't wrap.
- Online > "Open the room" and the Wi-Fi game list were not exercised (no room was opened: no router / UPnP traffic).
- The Watch-AI table and the game table: other workers' scope.

## Verified

After the fixes, the same script found no element past the right edge, no page-level sideways scroll and no clipped
text on Home, Play, Decks, Play with friends, Settings, About, Support, Test vs AI (focused page) and all five Deck Lab
tabs, at 360x780, 375x812, 412x915 (upright, emulated touch phone) and 915x412 (on its side, `?device=phone`). Each fix
above was also checked by screenshot or measured rectangles at 375 (all), 360 (tables, Play rivals) and 915x412
(Sample hand row, Test vs AI buttons).

Desktop: a layout fingerprint (every element's rectangle in the page) of Home, Play, Decks, Play with friends,
Settings, About, Test vs AI (focused), Deck Lab Overview / Real curve / Optimize / Test vs AI (with results) at
1280x800 was identical before and after. Sample hand deals a random hand, so only its element count and height were
compared (identical). `join.html` on the desktop changes on purpose (its name box now gets the app's text box style).

Tests: `java bridge/Launcher.java test statusMarkers onlineHostAndGuests` passed.

# Proliferate on a touch screen: the in-game gesture model (R27)

The phone table is the desktop table (table.js) with `tw-m` / `tw-touch` on its root. On a desktop the mouse has
three separate signals: **hover** (read), **click** (act), **right-click** (inspect). A finger has only one, the tap, and
the first touch on a card used to be the click: it played the card. This note sets out how the three desktop signals
are spread over touch gestures, and why.

## What touch players need that mouse players don't

General touch-UI and card-game patterns (no single game copied):

- **Read before you commit.** With no hover, a "select, then confirm" step is standard in touch card games: the first tap
  enlarges or lifts the card, and playing it needs a second, deliberate action (tap again, a button, or a drag).
- **Drag up to play** is the other common pattern: the drag is a deliberate gesture, so it needs no confirmation.
- **Long-press = secondary action.** Mobile platforms use a long-press (about 0.4–0.5 s) where a desktop would use a
  right-click: a context menu or a details view.
- **Targets of at least 44–48 px.** Platform guidelines give 44 pt (iOS) and 48 dp (Android) as the minimum touch target.
  Primary actions should be the biggest thing on the sheet.
- **Thumb reach.** On an upright phone the lower third of the screen is the easy zone. Actions go at the bottom of a
  sheet, near the hand, and the reading area goes above them.
- **Forgiving.** Any open sheet can be put away with a tap outside it or a Back button. A single stray touch never does
  anything irreversible, and routine actions (tapping a land to pay) still take one tap.

## The model

| Desktop | Touch |
|---|---|
| Hover a card: preview | **Tap** a card: it *lifts*. A big preview (centred above your hand, fully on screen) with its actions as big buttons under it |
| Click a playable hand / command-zone / "Playable now" card | **Tap the lifted card again**, tap its **Play land / Cast** button, or **drag the card up** onto the board |
| Click a permanent with abilities | **Tap** it: its abilities as buttons (one per ability, with the cost) |
| Click a card you can't play: shake + reason | Tap: it lifts so you can read it, with the reason in an amber line ("Not enough mana", "Only at sorcery speed…"). If it may still be payable, the button says **Cast anyway** |
| Right-click: details panel | **Long-press** (about 0.43 s), or **Details** on the lifted card |
| Click outside the panel: closes | Tap outside the lifted card: it goes back. **That tap does nothing else**, unless it lands on another card in your hand, which lifts that card instead |
| Click a land while paying: taps, second click untaps | Same: **one tap** taps, a second tap untaps (no lift during a payment) |
| Auto-pay off: click a land at priority taps it for mana | Same, one tap (and a second tap undoes it) |
| Click attackers / blockers / targets / a source | Same, **one tap**: these are already a deliberate step after you chose to attack, block or cast |
| Target arrows | Unchanged: the free end follows the finger only while it is down; a tap on a highlighted target picks it |
| Glowing opponent tabs while targeting | A tap opens that opponent's board (never picks them as a target); the arrow stays live |
| Stack items | A tap on a stack spell lifts it to read; long-press = details; "Always let it resolve" is a button |
| Ordering triggers | A tap on an item numbers it (one tap, as the click); long-press reads it |
| "Keep mana open for this" (holdup.js) | A **Keep mana open** button on a lifted hand card (also still in Details) |
| Loop offer ("keep repeating?") | Same buttons, at least 44 px tall on a touch screen |

### Why a lift and not a double-tap

A double-tap is hard to discover, and its first tap still has to do *something* visible. If that first tap reads the
card and the second plays it, that is the lift model. The lift makes the second step visible (a ring on the card, a
button that names what will happen and what it costs), so nothing is a surprise and nothing needs to be learned. For
the first few lifts a short hint says "Tap the card again or drag it up to play it".

### Safety details

- A button that appears under a finger is ignored for its first 350 ms, so a quick double tap on a board card cannot
  also hit the button that just appeared in its place.
- When the question changes while a card is lifted, its buttons are rebuilt for the new question. If the card left its
  zone, or the new question isn't a priority one, the card goes back.
- A card you can't afford never plays from a second tap on the card. Only its **Cast anyway** button tries.
- A board card or your commander is never covered by its own sheet: the sheet moves above or below it with a smaller
  image. A hand card sits under the sheet anyway.
- A mouse never reaches any of this. Every entry point checks that the press came from a finger, so the desktop
  (including a touch-screen laptop used with its mouse) is unchanged.

## Where it lives

- `bridge/web/app/table/touch.js`: the model (lift sheet, second tap, tap-outside rule, long-press to details hook).
- `bridge/web/app/table/touch.css`: its look. Linked by touch.js itself, once per document, like holdup.css.
- `table.js`: `activate()` asks `touch.intercept()` first. The hand render and `decide.render` call `touch.refresh()`.
- `inspect.js`: a long-press calls `ctx.touchLongPress` (the details panel) instead of the old long-press preview.


## Round 6 — look and text

Worker: look and text (2026-12-10). Backups of every file touched: `backups/2026-12-10_r6/look/` (same relative paths).
Screenshots: `reports/r6-look/before/` and `reports/r6-look/after/` (home, play setup, table; the table "before" is the
same game with `table/frame.css` switched off at runtime).

**Frame language (restrained, original).** Major panels (home mode tiles, panels, dialogs, start bar, hero; table:
opponent panels, my panel, decision dock, stack, inspect/pin, hover preview, dialogs, game-over box, viewer, log
drawer) get a 1px aged-gold gradient edge (masked ring, so translucent panels stay translucent), a faint inner hairline
that stops short of the corners, and one corner ornament (chamfered double bracket, diamond inlay, fine flourish; inline
SVG). Small controls (buttons, chips, segmented controls, list rows, dock buttons) get a clipped 4px bevel (7-8px on
large buttons); the bevel steps aside on keyboard focus so the focus ring stays visible. Headings (h1/h2, mode titles,
dialog titles, brand) use a system book serif stack ("Palatino Linotype", "Book Antiqua", Palatino, Georgia); body text
stays in the sans. Behind the shell and the table felt: a very faint (about 5%) engraved emblem of our own (concentric
rings with ticks, an abstract five-node compass, invented runes, constellation lines, S-curve filigree) plus a vignette;
the felt also has a centre medallion. No raster images, no web fonts, no filters or animations on battlefield layers.
Shell framing is in `app.css` (end of file), table framing in the new `table/frame.css`, linked by one line in
`table/table.js` right after `table.css`.

**Home.** "Jump in" tiles replaced by a mode grid: Commander, Duel, Test vs AI, Deck Library, Deck Lab (each with outline
icon in a ringed medallion, one-line description and a live status line such as "15 decks · 184 precons", "Continue
“My deck”", "Start a new one"), plus one "Team battle — Coming soon" tile. The hero's fanned cards show the commander
of your recent deck(s) when known.

**Play setup.** Opens with `?format=commander|constructed` from the mode tiles. "My decks" is now a grid of full card
pictures of each deck's commander with the deck name and commander underneath (decks without a commander get a colour
frame with initial and pips); pictures load only when scrolled into view; filters: W U B R G pips, All/Commander/Other,
search; arrow-key navigation. Precons get the same pip filter. Bottom bar: Rivals (1/2/3), AI difficulty
(Standard/Strong), Match length (Single game; "Best of three" disabled, Coming soon), summary, Start game.
Deck metadata filling moved from the library into `common/decksave.js` (`fillDeckMeta`), shared by both screens.

**Capitalisation.** Java at the source: `SmartStops` reasons ("Last chance before your turn (…)", "Nothing you can do",
"You're holding priority", "Resolve all", "End turn", …) plus a `SmartStops.cap()` safety net on every verdict and
notice; `Decider` capitalises every decision prompt, note/notice/error text, auto-decided detail and reply-validation
error ("The amounts must add up…", "Choose a button option…", "Client conceded"…); `HeadlessGui` validation/auto texts
("The number must be between…", "Assign lethal damage…"). Client fallback `capFirst()` (first letter only, card names
untouched) in `decide.js` (prompt reason + text, main button, stop banner) and `dialogs.js` (title, prompt, error,
server option buttons, mulligan buttons, key hints now "Enter Confirm · Esc Cancel"), and in `common/ui.js` for toasts
and error notices. Literals fixed: "No floating mana", "Ability" stack chip, "Steps" (log), "Off" (speed), "None",
table-settings notes ("Board wipes…", "The usual moment…", "Full control…", "Turn off to tap lands by hand", "When…",
"Off: an opponent showing you cards…"), game-over stats ("Decisions", "Clicks", "Auto-passes", "Auto-answers",
"Sec/Min played"), "Tapped" badge, "Lethal N", "Min", "Dies", "May not be affordable", "Affordable with your untapped
mana", "Attacking here" (CSS label, via frame.css), deck editor ("Line N", "Did you mean", "No similar card found",
"— Pick —", "None", server problem lines), Test tab captions ("Games at the same time…", "After the opening hand",
"Cast in…", "Left play…"), seed placeholder "Random".

Not changed (by design): text mid-sentence ("· vs random, random"), units after numbers ("2.8 nonland"), card names and
rules text, engine log lines except their first letter.

Verification: own server on 7794/7795; home, play setup, library, lab, support, import dialog and a 4-player Commander
game (coin toss, mulligan, scry dialog, inspect panel, several turns) checked in the browser with zero console errors.
`java bridge/Launcher.java test`: 26 passed, 1 failed (networkVsAi: ConnectException, a localhost port race with other
servers running); `test networkVsAi` on its own: PASS.

## Round 6 — board

Owner feedback on the game table, implemented in `bridge/web/app/table/table.js` (layout parts), `table.css`,
`inspect.js`, plus the exile icon in `table/util.js` (backups: `backups/2026-12-10_r6/board/`).

1. **Battlefield bands, every player.** Front band (nearest the centre line) = creatures, with planeswalkers and
   battles in their own area at its right end (thin divider). Back band = other artifacts / enchantments (left) and
   mana sources (right: lands, then `manaArtifact` / `produces` rocks first; mana creatures stay creatures).
   Opponents' fields are mirrored (`column-reverse`), so their creatures face the centre too (before: lands in front).
   Identical plain artifacts / enchantments now pile like lands and tokens. A crowded creature row (7+) wraps onto two
   lines when that keeps cards ≥15% bigger; lands alone are capped at 72% of the creature max. Creature max sizes
   unchanged (130 px yours, 150/126/110 px opponents).
2. **Pile badges** ("×3"): bold gold pill, 12.5–16 px, dark outline + shadow, hanging under the card edge.
3. **Commander**: own column (yours beside your life, ~80–116 px wide at 1440×900; opponents' left of their board,
   up to 100 px in Focus). In the command zone it is the real, castable card; elsewhere a dimmed copy with where it is.
   Caption: "Tax +N" pill and "Cast N×". Inspect panel shows "Tax +N · Cast N×".
4. **Zone counters**: exile icon is now an infinity sign; counters 13 px bold, 24 px high, brighter icons.
5. **Right-click toggles** the detail panel (same card closes, another card switches; stack items too). Esc / X kept.
6. **Opponents view** (`localStorage tw.oppView`; top-bar switch Focus | Split | All, shown with 2+ opponents, and
   Settings → Opponents → "Opponents view" incl. Automatic). Default: Focus for 3+ live opponents, Split for 2.
   Focus shows one board large plus a tab strip (avatar, commander thumbnail + name, life, hand, creature-power threat
   hint, pin badge; knocked-out players dimmed with the reason). Auto-follow order: pinned tab → opponent owning the
   cards of an open target question → whoever attacks / targets you → the defender picked by clicking a tab avatar
   during attacks → active opponent → on your turn whoever you attack / target → last shown. Tab click pins, again or
   "Auto" unpins; tab avatar = choose that player as target / defender. Split with 3+ shows focus + last viewed.
   Hidden boards stay rendered (`hidden`), so targeting / piles work; arrows, card fly-outs and player anchors to a
   hidden opponent go to their tab.
7. **Capitals**: "Casting", "Thinking…", "Active turn", "No floating mana", "Turns", zone captions, tab texts,
   CSS labels "— Empty", "Lethal", "· Open" (other literals were fixed by the framing worker the same day).

Fixtures added: `qa6-board4` (late-game 4-player: planeswalkers, a battle, 20+ lands, rocks, enchantments, equipment,
tokens, commander on the battlefield, 3 attackers), `qa6-board3` (2 opponents → Split), `qa6-elim` (knocked-out tab).

Verified: standalone with 19 fixtures (old + new) — zero JS errors (the only console errors are `/pic` 404s for the
invented fixture cards, by design of images.js); own server on 7790/7791 (TesterServer started from the existing
build, no recompile): a 4-player Commander game (≈6 turns: Focus auto-follow, pin/unpin, arrows to tabs after
conceding) and a 2-player game (≈4 turns, no view switch shown, 1v1 layout). Screenshots: `reports/round6-board/`.
Not covered: `bridge/test-window.sh` (Linux/headless Chrome only, old window client).

## Round 6 — performance

Java bridge only. Backups are in `backups/2026-12-10_r6/perf/`. Audit items R2, R1, R3 (ManaWatcher) and R9 from
`docs/WISHLIST-AUDIT.md`, plus the auto-pass reasons.

1. **AI pace** (`Decider.paceFor`). The pause now follows only opponent *spells*, not triggers or abilities. It stops
   at 1.5 s per turn, and it is skipped when you are out, when End turn / Resolve all is on, for a card you yield to,
   and when the client sends `"animSpeed":0` (Instant).
2. **Coalesced updates** (`Decider.flushPendingLocked`). Each event's update is queued, and the view is built at most
   once every 80 ms. The batch goes out at once before a decision, a pause, a knock-out or game end, before any other
   message, and before another bridge seat is asked. The view is still built on the game thread, because Forge's model
   getters fill caches and are not thread-safe. Message format is unchanged. `-Dmtgar.coalesceMs=0` restores the old
   behaviour.
3. `ManaWatcher` is now only subscribed in all-AI games (the deck tester). Override: `-Dmtgar.manaStats=true`.
4. **Window closed means the server exits.** New `TesterServer --idle-exit-seconds N`. `StackwiseMain` passes 150. The
   server exits when no `/api/...` call has arrived for N s and nothing is running (6 N if a game was left in progress).
5. New optional message `{"type":"autoPassed","reason",...}`, deduplicated per turn, step and reason. Documented in
   PROTOCOL.md; old clients ignore it.

**Timing.** Harness: `bridge/test/mtgar/bridge/PerfHarness.java`. Setup: 4-player Commander, irulan-budget-v4c (Greedy
bridge seat, app smart stops, pace 600), firesong-v6b, Mutant Menace, Animated Army; AI 2 s; capped at 40 turns. The
same seed gives the same game, and the before and after builds ran at the same time.

| seed | AI turns 8–15, before → after | AI turns 21–40 | worst late AI turn | views per turn |
|---|---|---|---|---|
| 11 | 1.43 → 0.87 s | 6.61 → 2.61 s | 11.1 → 5.3 s | 32 → 10 |
| 12 | 1.00 → 0.76 s | 3.37 → 1.33 s | 9.7 → 2.1 s | 28 → 7 |
| 13 | 0.82 → 0.73 s | 3.58 → 2.19 s | 7.5 → 6.2 s | 29 → 10 |

Whole game: 75/71/79 s → 38/38/56 s. With pace 0 the floor is 22/18/36 s, and one view takes 0.6–2 ms, so the pause
was the main cost. Full suite (`LiveTests`, own build): 27/27 passed. Idle exit was verified on 7796/7797: it does not
fire before the first page call, and the server ended about 19 s after one `/api/status` call with N = 15.

## Round 6 — audio

Original sound and music. Nothing comes from Forge/NeoForge or Kevin MacLeod: everything is synthesised by `tools/audio/render_sfx.py` and `tools/audio/render_music.py` (numpy + ffmpeg, re-runnable) into `bridge/web/app/assets/sfx/` (57 sounds × 2–4 variants, Ogg, 1.7 MB) and `assets/music/` (Clash of Banners 2:30 battle loop, Gathering Light 2:00 menu loop, Last Stand 0:55 low-life loop; −16 LUFS, seamless loop points, 4.2 MB).

- Engine `common/audio.js`: one AudioContext unlocked on the first gesture; master/music/effects/UI buses + mute (`app.audio`, only non-defaults stored; defaults 80/35/70/40 %); music crossfades and loops sample-accurately and ducks under stingers; Shift+M mutes everywhere (plain M too off the table, where M is the click counter); `window.__sfxLog` ring buffer.
- Owner feedback applied: effects normalised to about −30 LUFS (UI −38…−42), peaks ≤ −12 dBFS, ≤ 250 ms for most, 120 Hz high-pass, reverb ≤ 0.35 s; one sound per category per 150 ms, at most 2 effects at once (newest wins); each state plays 1 sound (AI turn) or 2 (your turn); AI turns are capped at 3 sounds (2 casts); silent: untaps, taps, opponents' draws/lands/abilities/board churn, shuffles in resyncs; effects muted for 2.5 s on open/rejoin and while the page unloads.
- Table hooks (`table/sfx.js`, 7 marked "R6 audio" lines in table.js): land by colour (yours), cast by type, your resolves, tokens/treasure (yours), your creatures dying / exiled, attacks on you, blocks, combat hits scaled by damage, life change (yours), turn start, attention cue, targeted-while-not-stopping warning, target lock, coin/die, victory/defeat, low-life tension music (+ optional heartbeat).
- Commander entrance: one soft stinger in its colour + a ~1.1 s canvas effect around the card per colour identity (G leaves/vines, R embers, U ripples/mist, W rays, B smoke/tendrils, colourless sheen; blended for multicolour; glow only under reduced motion). ViewJson now sends `colorIdentity` for commanders.
- Settings: Sound section in Settings and in the table drawer; credits in About.
- Verified on a private server (7792/7793): routes 200 `audio/ogg`, `max-age=3600`; 3- and 1-opponent Commander games; after the retune, AI turns measured 0–3 sounds (busiest: cast, dies, cast; combat turn: cast, attack, block + defeat stinger); no console errors from the new code.

## Round 6 — final QA

Worker: final QA + fix pass (2026-12-10). Own server on 7800/7801 (TesterServer from a scratch build of the current
sources; the 7778 dev server was not touched). Backups of every file touched: `backups/2026-12-10_r6/qa/` (same relative
paths). Screenshots: `reports/r6-final/` (01 home, 02 4-player Focus mid/late game, 03 late-game Split, 04 All view,
05 inspect panel, 06 scry dialog, 07 settings sound panel, 08 All view at 1920×1080). All testing ran with the app muted
(`app.audio` muted; `window.__sfxLog` still records every trigger, because `note()` runs before the mute check).

**Games played (live, built-in browser, 1280×720 unless noted):** 4-player Commander with `irulan-budget-v4c` to the end
(turn 38, 15 min; mulligan, land drops, commander cast twice incl. tax +2/+4, Anguished Unmaking with a target, attack
with defender chosen from a tab avatar, scry, End turn, reloads mid-game, pane closed and reopened, rematch, concede from
the mulligan dialog, leave → home); 4-player Commander with `firesong-v6b` to the end (turn 55, animation speed Instant);
1v1 Duel (precon, turn 22: coin toss, play/draw, cycling-land menu, remembered trigger answer, Hold, block with the lethal
warning). Home → play → table → exit → home, settings pages, library, lab, support, about checked for capitals.

**Owner feedback, re-verified live:** creatures in front of lands/artifacts on every board (mirrored for opponents),
planeswalker/other areas, piles with ×N badges (readable gold pills); commander column with "Tax +N · Cast N×";
exile = ∞, graveyard = gravestone; right-click on the same card closes the inspect panel (another card switches);
capitals OK on every screen scanned (only deck file names, card text and mid-sentence fragments start lower-case);
framing subtle; Focus/Split/All, auto-follow, pin ("Showing Corvina until you unpin"), knocked-out tabs; AI turns fast
(three AI turns in < 8 s at normal speed; 34 AI-only turns in 32 s after conceding).

**Sound counts (after the fixes):** every AI turn 0–3 effects (e.g. "cast_creature"; "cast_instant, dies,
cast_creature"; "attack, block, defeat"); no two effects started within 150 ms in any game (`close: []`); the commander
entrance stinger plays (cmd_W, Irulan / Nalia) with its canvas effect.

### Issues found → fixed (17)

1. **Sounds stacked on your turn** (`draw` + `turn_start` 4 ms apart; `ui_hover` + `ui_click` same ms). `common/audio.js`:
   never two effects started within 150 ms whatever their kind (victory/defeat excepted); a hover tick never follows
   another interface sound that closely; a table sound with a priority now *waits* for the gap to end instead of being
   dropped (only the most important one waits). `table/sfx.js`: one sound per state on your turn too; your turn's first
   draw is silent (the turn chime covers it).
2. **AI turn with 4 sounds** (warn, attack, life_loss, cmd_W): hard cap of 3 per opponent turn, everything included
   (warnings, priority cue, stingers); over the cap the commander entrance still shows, silently.
3. **Commander entrance stinger lost** behind its own cast sound (40 ms earlier): a commander creature spell no longer
   plays a cast sound; the stinger has priority 9.
4. **Board split ignored on 720p screens**: the `max-height: 760px` rule hard-coded 30% and overrode `--opp-h`, so in
   Focus the opponent's cards were ~40 px wide. Now `var(--opp-h)`; Focus gets +9% when your board is sparse (cap 50%).
5. **Decision dock overflow at 720p/768p**: on attack/block questions the main button was half hidden and Hold/End turn
   were invisible. The prompt now gives way (flex-shrink), and at ≤820 px height the main button, Hold and End turn share
   one line.
6. **Inspect panel covered the decision dock**: it now ends above the bottom bar (`--tw-bottom-h`, set in fitRows).
7. **Reload (F5) during a game landed on Home**: `shell.js` now rejoins straight away when the server game is running
   and you are still in it (finished games still show Home with "Look at the board / Rematch").
8. **New window rejoined the wrong server**: with the socket port only in `sessionStorage`, a new tab fell back to
   ws://127.0.0.1:7779 (another server's game: "that seat is not available"). `common/game.js` `gameState()` now stores
   the `ws` the server reports in `/api/game/status`.
9. **"Choose a source" loop** (Deflecting Palm): Forge's section rows ("--PERMANENTS:-- (#-1)") were choosable tiles;
   picking one asked again forever. `dialogs.js` `pick()` leaves them out.
10. **Rematch showed the previous game's elimination turn** ("conceded, turn 38" on turn 18): the out-turn key is cleared
    on a new game.
11. **After game over** the winner still showed "Thinking…" and the dock said "The others play on": both suppressed.
12. Server socket errors started lower-case ("that seat is not available"): capitalised in the toast and the
    "Not seated" prompt.
13. Log line "You lost Arcane Signet was exiled" → "Lost: Arcane Signet was exiled" (shown with a "Lost" tag).
14. Phase rail labels drawn over each other at 1024 px wide: clipped per step at ≤1180 px.
15. **Known item 1:** replies carry `"animSpeed"` (the table's speed; 0 = Instant), so the server skips its AI pace pause
    (verified: `"animSpeed":0` in the reply after switching to Off/Instant).
16. **Known item 2:** optional `autoPassed` message → quiet italic log line "Auto-passed: <reason>" (`.tw-log-quiet`);
    runs of the same reason in a turn show once unless "Steps" is on.
17. **Known items 3 and 4:** remembered-answer badge wired (`cards.js`: card names from remembered answers incl. trigger
    questions "Triggered by: X", remembered targets and "Always let … resolve"; tooltip says what is remembered);
    Settings → Card size scales your hand (sm .85 / md 1 / lg 1.2; measured 80.5 / 94.7 / 113.7 px with two cards).

Also found and fixed during the pass: a regex typo in my own `cards.js` edit briefly broke the table module (served to
every local server reading `bridge/web/app`, the 7778 dev server included) for a few minutes; all app modules now pass
`node --input-type=module --check`.

### Not fixed / remaining (by priority)

- Package not rebuilt and the exe not smoke-tested: the coordinator will package once at the end (change of plan).
- Java test suite not run: no Java file was changed in this pass.
- X spells were not exercised live (none drawn in three games); number dialog untested this round.
- Clicking an attacker a selected blocker cannot block (e.g. a flyer) does nothing, with no hint why.
- Focus auto-follow on a target question keeps the last viewed opponent if they own any legal target, even when most
  targets are elsewhere (by design, avoids jumping).
- All view at 1280×720 with three busy boards: opponents' cards ~40–50 px wide (readable via hover/inspect).
- Mid-sentence lower-case kept by design: tooltips like "Ashling: out (life reached 0)", "· since turn 6" in the
  away card, deck file names, screen-reader colour labels ("white, blue, black").
- Large card size cannot enlarge a crowded hand (width-limited by design).
- `shell.js` was edited here (auto-rejoin on reload, lines ~47-58); the auto-update worker also plans changes to it.

### Verified OK (coverage)

Mulligan (free + normal), keep, play/draw choice, land drops incl. modal cycling land menu, casting with targets (card
on a Focus-hidden board via tab pin), commander cast/recast with tax, attack with defender from tab avatar, "No attacks",
block assignment + lethal warning, scry (top/bottom), discard to hand size, library search, trigger confirm with
"Always give this answer", Hold ("You're holding priority"), End turn, concede (dialog + confirm), rematch, game over
panel, exit → home, reload mid-game (auto rejoin), browser pane closed/reopened (rejoin), Focus/Split/All, pin/unpin,
knocked-out tabs, inspect toggle, settings (sound sliders, mute, opponents view), console: no errors from app code.

## Round 7 — pre-play code scan (2026-12-10)

Quick read of the newest code (sound, opponents view, updates, blocking, number dialogs, idle exit). All 33 web modules pass a syntax and import/export check. Java: 27/27 live tests pass. Three edge cases fixed (originals in `backups/2026-12-10_r7-qa/`):

1. **Server could exit after the PC slept** (`TesterServer.startIdleExit`). A sleep made the "no window for N seconds" timer jump, so waking the PC could end the server, and a game with it. The watcher now notices the jump and starts counting afresh.
2. **Blocking** (`table/decide.js blockClick`):
   - Clicking an attacker that none of your creatures can block did nothing. It now says so.
   - With an attacker picked, clicking a blocker that could only block a different attacker quietly assigned it to that other one. It now says it can't block the picked attacker.
3. **X / number stepper** (`table/dialogs.js number`). The stepper was hard-capped at the estimated affordable amount, which could stop a legal bigger X (cost reducers, treasures, mana creatures). The estimate now guides: Max jumps to it and a warning shows above it. The real maximum is still the rules' limit.

Rebuilt and re-signed `releases/0.2.0/` after these fixes. Smoke test OK: the exe starts, serves the new code, starts a 4-player game with firesong-v6b, and quits.

## Round 8 — sound palette (2026-12-10)

Owner: "the sounds are good, but a little generic — the little dings when things entered need refining." Every effect was re-made in `tools/audio/render_sfx.py`. The music is unchanged. Originals are in `backups/2026-12-10_r8/` (sfx/ + manifest, the old scripts, sfx.js).

- **One sonic identity.** One small wood-panelled study (a synthesised 0.22 s room impulse response, shared by every sound) and a fixed set of materials: parchment and card (friction noise, granular crackle), felt-covered oak (damped modal knocks), aged gold/brass (dark, short metal modes), crystal, a singing bowl, breath (formant-filtered noise), a Karplus–Strong lute/harp pluck and a frame drum. Each sound is transient + body + a tiny tail.
- **Tuned to the music.** Every tonal layer is in D Dorian with A = 440, and the plucks are tuned within 0.3 cents. Variants change the note, never the tuning. `sfx.js` now plays tonal sounds with little or no random pitch spread (`TONAL`).
- **The "dings" are gone.** A permanent of yours entering now plays a new sound: a card laid on felt plus a faint shimmer for its type (creature: warm wooden tone; artifact: brass click; enchantment: glassy bloom; planeswalker: soft bowl). These are the new `enter_*` sounds, 4 variants each. They outrank `resolve` for the same spell.
- **Other events.** Lands: Plains open air, Island water drop, Swamp mud, Mountain gravel and embers, Forest oak and leaves, colourless stone. They are about 2 dB quieter than before. Casts: a breath with a small tonal hint. Resolve: the card settles. Draw: a paper slide. Shuffle: a real riffle, the bridge, then the deck squared up. Hits: cloth and wood, scaled by damage. Attack: a frame-drum tap plus a low horn swell. Your turn: A→D plucked over a bowl (the music's opening interval). Priority: a soft tick. Victory and defeat: short stingers in the key.
- **Analysis.** `tools/audio/review_sfx.py` → `tools/audio/review/` (compare.csv, index.html, before/after spectrograms). 61 sounds (57 before). Median length 0.28 s; 42 sounds ≤ 0.30 s (33 before). Median effect loudness −32 LUFS-ish (−30.1 before); UI −38…−42. Worst peak −12.2 dBFS (−10.9 before), now a hard ceiling for every sound. DC ≤ −69 dB. Last samples ≤ −73 dB and first samples ≤ −36 dB, so no clicks. The 2–5 kHz share of energy fell from a median of 5.1 % to 1.7 %. Paper sounds roughly halved (shuffle 73→32 %, cast_instant 82→33 %). The sharpest 2–5 kHz peak fell from 28 dB to 16 dB.
- **Cache.** The manifest "rev" was bumped. File names are unchanged.

## Round 8 — commander box and centring

Owner feedback: opponents' commanders were big and sat beside their creatures, so they looked already cast; the background rings were off centre.

- **Command boxes.** Each opponent's commander now sits in a small framed "Commander" window at the top right of their panel, right under the stat strip and beside the land rows, away from the creatures (`table.css` `.tw-opp-cmd` with `order: 2`; frame and label in `frame.css`). Thumbnails: 84 px in Focus/1v1, 72 px in Split, 54 px in All (`sizeCommand`). Your own commander uses the same style beside your life and counters (88 px at 1080p, 65 px at 720p) and stays clickable to cast, with the playable glow (fixture check: click sends `choose [9]`). If the commander is elsewhere it is shown at 85 % size, dimmed, with "On the battlefield" (etc.) and no battlefield badges. Partners or a background show as two thumbnails side by side with slimmer captions. The caption reads Tax +N · Cast N×. Hover shows the big preview.
- **Centring.** The emblem and medallion were at 41 % 57 %, and the two did not share a centre. At 1920×1080 that put the medallion −130/+42 px and the emblem −47/−22 px from the screen centre. At 1280×720 it was −87/+28 and −31/−15; at 2560×1440, −187/+67 and −104/+3. Both now sit on `.tw-table::after` (z-index −1, under the vignette) at 50 % 50 %, so the offset is 0/0 at every size. Docks and panels have no effect on it.
- **1280×720.** In All view, a full stat strip (poison and commander damage) wrapped the opponent's header onto two lines (68 px tall). It is now one 40 px line, using slimmer chips and an ellipsis name. Your panel no longer overflows (before, the stats and the mana pool ran 67 px past the bottom).
- Screenshots: `reports/r8-layout/`. Verified with qa6-board4, qa6-elim, priority and an injected partner state, plus a live 4-player game (irulan-budget-v4c, to turn 11). 0 console errors.

## Round 8 — home and decks (2026-12-10)

Worker: app screens (Home, Deck Library, Play picker). Originals: `backups/2026-12-10_r8/shell/` (same relative
paths). Screenshots: `reports/r8-shell/`.

- **No "Last game" banner.** `gameBanner`/`wireGameBanner` and the `#gameResume` banner are gone from Home. A game
  that is still running with you in it gets one quiet **Resume game · turn N** button next to Play (Home) and a slim
  strip with Resume (Play). A finished game, or one where you are out, shows nothing. Update notices (new cards / new
  version) now all have a × close: a version or card batch stays closed for good, a progress line for the session.
- **Rename / Delete on every deck tile** (Home, Library, Play picker; `common/decktile.js`): pencil and bin appear on
  hover at the top of the card; a "…" menu (also right-click, Shift+F10) lists Open / Rename / Delete; F2 and Delete
  work on a focused tile. Rename checks as you type (empty, unchanged, name taken, characters that get replaced) and
  never overwrites. Delete asks first, then moves the file to `<decks>/.trash/` and the toast offers **Undo** (15 s,
  pauses on hover). Metadata, recent decks, the Play lobby's deck and the Deck Lab draft follow a rename or delete.
  New routes `POST /api/deck/rename|delete|restore` (AppServer; path-safe; documented in docs/APP-API.md).
- **Full commander card as the tile picture** everywhere (no art crops). Partner commanders are fanned; a deck
  without a commander shows its most-played non-basic card ("Most played" chip) with colours from those cards; unknown
  decks get a framed placeholder. Name and colour pips sit under the card in a uniform grid.
- **Other fixes.** Lists refresh in place after rename/delete/undo (unchanged tiles are kept, so no flashing).
  Recent decks whose file is gone are dropped. Home draws its deck list once (no reorder flicker), and Home now
  fills in missing deck info. Tile clicks ignore a double click. Play clears a lobby deck that no longer exists. The
  Library search has an empty state.

Verified live on a test server (7816) with test copies only: API path checks (`../`, `..\`, `.trash` refused,
traversal names cleaned to stay inside), rename refuses an existing deck, case-only rename, delete → `.trash` with
side file, restore, restore refused while the name is taken, Undo, references followed, resume button/strip
shown only while running, update notice × stays closed across screens. Console: no errors.

## Round 8 — pacing and tokens

Java bridge + table image loader. Backups are in `backups/2026-12-10_r8/pace/` (same relative paths).

**1. Opponent pacing** (`Decider` "Round 8: opponent pacing", `SmartStops.paceFactor`). Owner: the AI decides fast, but
attacks, targets and resolutions flash by. The AI still thinks at full speed. Each visible action by another player is
now held on screen: land 350 ms, cast 900 (1300 with targets), trigger 500, resolution 700, attackers 1600 (+150 per
attacker past 2, max 2500), blockers 1200 (only if something blocks), combat damage 900. These are multiplied by the
new table setting **Opponent pace** (Fast 0.4 / Normal 1 / Relaxed 1.6; `"oppPace"` in `smartStops`, which replaces
the "Pause after each opponent spell" select). The cap is 12 s per turn (the Round 6 cap was 1.5 s). The update is sent
first. The pause is then *owed* and paid when the game goes on without asking you (your next automatic pass, the next
paced action, or a new step or turn). Time the AI spends thinking counts toward it. Any question to you drops the
pause, so prompts are never delayed. There is no pause when: smart stops are off (the tests), animation speed is
Instant, Resolve all is on, End turn was pressed during the current turn, the card is one you always let resolve, it
is a mulligan or turn 0, or your seat is disconnected. When you are knocked out and watching, pauses run at 0.3x. The
`-Dmtgar.paceLog=true` flag logs each pause.

Measured with `PerfHarness` (4-player Commander: irulan-budget-v4c Greedy seat, firesong-v6b, Mutant Menace, Animated
Army; AI 2 s; Normal pace):

| seed | AI turns 12–24: avg (min–max) | early AI turns (land only) | pauses | whole 24 turns |
|---|---|---|---|---|
| 11 | 5.3 s (0.7–12.5) | 0.4 s | 97, at most 11.8 s in one turn | 66 s (Round 6: about 38 s for 40 turns) |
| 12 | 3.6 s (1.1–7.7) | 0.4–0.5 s | 60, at most 7.2 s in one turn | 49 s |

Round 6 measured 0.7–0.9 s for AI turns 8–15.

**2. Token bug** (owner, firesong-v6b: "I created a spirit … it grabbed an actual card with effects"). The game object
was correct: Lorehold Command makes Forge's 3/2 red-and-white vanilla `Spirit Token`. Only the picture was wrong.
Forge files that token under the maker's set with the token's own number (`STX` #6, from the `[tokens]` list in the
edition file). `ViewJson` sent that as `set`/`collectorNumber`. The table (`table/images.js`) and `/play` then fetched
Scryfall `/cards/stx/6`, which is **Wandering Archaic**, a real card. This affects every token: Treasure → 2X2 #22,
Elemental → 2X2 #13, Goblin → FDN #18. A second, smaller bug was in the inspector: it looked up names, and `Goblin
Token` matched "Goblin-town" by typo.

Fixes:
- **`ViewJson`.** Script tokens no longer send `set`/`collectorNumber`/`art`. They send `tokenSet`, `tokenNumber`,
  `imageKey`, `tokenText`, `tokenPT`, and always `text`.
- **`table/images.js` and `common/images.js`.** Token pictures come only from: Forge's token file (`/pic?token=`), the
  Scryfall token printing (`t`+set, e.g. `tstx/6`), or a `t:token` search with the exact name, colours and P/T. Each
  candidate must also match on rules text, and a vanilla token matches only vanilla art. Otherwise the plain frame
  shows the engine's name, type, P/T and text. Cache keys are new, so old wrong entries are ignored.
- **`CardLookup`.** Never uses typo matching for "… Token".
- **`inspect.js` (one line).** No name lookups for tokens.
- **Docs.** PROTOCOL.md is updated.

New test `TokenLookTests` (run on its own) checks the Spirit token's JSON, the token lookups and the pace settings.
`LiveTests`: 27/27 passed, run on a private build.

## Round 8 — table interactions

Owner feedback on inspect, the hover preview, aiming arrows and off-table choices. Files changed: `inspect.js`, `arrows.js`, `decide.js`, `dialogs.js`, plus small marked parts of `table.js` (keys) and `table.css` (end of file). Originals are in `backups/2026-12-10_r8/table/`. New fixture: `fixtures/r8-gytarget.json` (graveyard target, a mixed table + graveyard target, a library search). Screenshots: `reports/r8-table/`.

1. **Inspect.** Right-click a card to open its details. Right-click another card to switch. To close: right-click the same card or anywhere else (empty table included), left-click anywhere outside the panel (the click still does its normal job), or press Esc. While an arrow is live, a right-click first puts the arrow away and then opens the card. Cards in your own graveyard no longer offer "Always let … resolve". During a target question the panel's button reads "Choose as the target".
2. **Hover preview.** It now has one place: centred, its bottom edge on top of the hand/dock band, for every card, galleries included. It moves only when that spot would cover the hovered card or a question's buttons (for example, your own creatures right above the hand). It then shrinks to fit or moves to the second fixed spot, centred under the top bar. It never sits beside the card. The text column is never taller than the image. The 450 ms delay and the instant hand lift are unchanged. A press hides the preview at once. Fixture sweep: 35 cards (hand, your board, opponents' boards), never over the hovered card.
3. **Aiming.** The arrow no longer blocks anything. The dock and its buttons keep working. Hovering or Tab-ing to a target turns the big button into "Target X `Space`". Space or Enter picks the target, and so does the button. Clicking empty table, right-clicking, or the first Esc puts the arrow away cleanly. Targets stay lit and a plain click still picks one. Tab brings the arrow back. The second Esc cancels the spell. The table's frequent re-renders no longer make the arrow jump back to its source. A picked target's arrow stays drawn until the stack shows it. The dock lists what is already chosen ("Chosen: …"); before this, that memory was wiped between two target questions of the same spell. Block aiming: an empty click cancels it cleanly.
4. **Card gallery.** A target question whose cards are not on the table (graveyard, exile, library, a hand, the command zone) opens a "Choose a target" window. It shows big card images with name and zone ("Your graveyard", "Alice's exile"). Click selects; double-click, the "Choose: X" button, Enter or Space picks. Cancel and Esc cancel; "Done" appears when the spell allows it. Hover and right-click work inside the window. Mixed questions show the off-table cards plus a button "N on the table: click there" (it opens View battlefield, and the arrow works). Select/choose windows whose cards are not on the table get the same big tiles with names and zones. Battlefield and stack targets keep the click-on-table arrow.
5. **Other fixes.** Space now presses a question window's main button, like Enter (before, it did nothing). Enter and Tab go to the window first when one is open. Space with nothing to pick explains what to do. Clicking a highlighted target with the arrow put away works through the normal click path; before, it was ignored.

Verified offline (r8-gytarget, target, block, qa2-target1 auto-pick, qa3-stack-target) and live on a 7812 server. A Commander game with a graveyard-recursion test list: Reclaim showed the graveyard gallery live (3 cards), Grapple with the Past and Satyr Wayfinder used the named select gallery, and inspect worked inside the gallery. A 3-player firesong-v6b game: Lightning Bolt's arrow showed "Target Genesis Hydra · Space", an empty click put the arrow away, right-click inspected the card, Tab brought the arrow back and Space picked. 0 console errors from app code.

Not done: a select of battlefield cards (sacrifice) still opens a window instead of clicking on the table. Inside a crowded window the preview is drawn small, because it never covers the hovered card.

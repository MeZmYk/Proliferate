// Proliferate: short plain-English help, shared by About & Help and the table's "?" panel (R15 newcomer).
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later. Plain HTML strings: no imports, so both the shell and the table can use them.

/** "How a turn works": the steps of the top bar, one line each, then priority and the stack in two sentences. */
export const TURN_HTML = `
<ol class="howto-steps">
  <li><b>Untap</b> Your tapped cards straighten up, ready to use again.</li>
  <li><b>Upkeep</b> Cards that say "at the beginning of your upkeep" do their thing.</li>
  <li><b>Draw</b> You draw a card.</li>
  <li><b>Main 1</b> Play one land a turn, and cast creatures and other spells you can pay for.</li>
  <li><b>Combat</b> The moment before attacks; a few cards act here.</li>
  <li><b>Attackers</b> You choose which untapped creatures attack, and whom. A creature usually can't attack the turn it arrives.</li>
  <li><b>Blockers</b> Each defender chooses which of their creatures block which attacker.</li>
  <li><b>Damage</b> Creatures deal damage. An unblocked attacker hits the player.</li>
  <li><b>End combat</b> Combat is over.</li>
  <li><b>Main 2</b> Like Main 1: cast what you held back, or play your land if you haven't.</li>
  <li><b>End step</b> "At the beginning of the end step" cards act. The usual moment for instants on another player's turn.</li>
  <li><b>Cleanup</b> Discard down to seven cards; damage on creatures wears off.</li>
</ol>
<p><b>Priority and the stack.</b> A spell or ability doesn't happen at once: it goes on the <b>stack</b> (the panel on the right), and every player in turn may answer it with an instant or an ability, which goes on top. When everyone passes, the top item resolves first, then the next.</p>
<p><b>Winning.</b> In Commander everyone starts at 40 life. A player is out at 0 life, after 21 combat damage from one commander, or with 10 poison counters.</p>`;

/** The buttons of the action panel (bottom right of the table). */
export const BUTTONS_HTML = `
<dl class="howto-dl">
  <dt>The big button</dt><dd>Moves the game on. Its label says what happens: <i>To combat</i>, <i>To main 2</i> (skip attacking), <i>To blocks</i> (you are attacked), <i>End turn</i>, <i>Let it resolve</i> (an opponent's spell happens), <i>Resolve</i> (your own), <i>Pass</i>.</dd>
  <dt>End turn</dt><dd>Passes until your next turn, but still stops if you are attacked or something targets you.</dd>
  <dt>Hold</dt><dd>The game stops once, at your next chance to act, after your next play, pass or attack. Use it to answer your own spell, to act when combat starts, or to copy your own ability: press Hold before activating Basalt Monolith so Rings of Brighthearth can copy its untap. You can press it while you are still casting a spell, too. While you hold, a click on a land taps it for mana, also with automatic payment on. On a phone you can also press it during a rival's turn: the game then stops at your next chance to act.</dd>
  <dt>Repeat (loops and combos)</dt><dd>When the same trigger keeps asking the same thing, or you run the same combo three times in a row (Kiki-Jiki and Zealous Conscripts, Food Chain, Gravecrawler and Phyrexian Altar), the panel offers to repeat it for you: type how many times and press Repeat. It stops by itself if anything changes, a new question comes, an opponent acts, or another round could cost your last life; Stop ends it at any moment.</dd>
  <dt>Resolve all</dt><dd>Lets the whole stack resolve; stops if an opponent's spell targets you.</dd>
  <dt>Undo</dt><dd>Takes back a land, a tap or a spell you just started, as long as nobody else has acted since.</dd>
  <dt>Pause · Slow / Normal / Fast</dt><dd>Top right: Pause stops the game, AIs included, until you press Play (P). The speed sets how long each opponent's action stays on screen and how fast the table animates.</dd>
  <dt>Concede / Leave</dt><dd>Top right: the flag gives up this game; the door leaves the table (an unfinished game can be resumed from Home). Closing the Proliferate window ends the game.</dd>
</dl>`;

/** Every table shortcut and mouse action. */
export const TABLE_KEYS_HTML = `
<p>You need a mouse or a finger to play a card, attack and block. The keys below do the rest.</p>
<div class="howto-keys">
  <span><kbd>Space</kbd></span><span>Press the big button (or the main button of a question window). An Auto-pay that says "could" or "may pay life" needs a click</span>
  <span><kbd>Enter</kbd></span><span>Confirm a question, or pick the target the arrow points at</span>
  <span><kbd>Esc</kbd></span><span>Close a panel or card view; cancel a target or a question that can be cancelled</span>
  <span><kbd>Tab</kbd></span><span>Next target (in a question window: the next button or card)</span>
  <span><kbd>E</kbd> <kbd>H</kbd> <kbd>R</kbd></span><span>End turn · Hold · Resolve all</span>
  <span><kbd>Z</kbd></span><span>Undo</span>
  <span><kbd>P</kbd></span><span>Pause / Play: the game and the AIs wait until you press it again (Watch the AI: <kbd>Space</kbd> too; Practice: the practice tools)</span>
  <span><kbd>Y</kbd> <kbd>N</kbd> …</span><span>The letter shown on a question's button presses it; <kbd>1</kbd>–<kbd>9</kbd> pick a mode or a pile</span>
  <span><kbd>V</kbd></span><span>Shrink a question window to look at the board, and bring it back</span>
  <span><kbd>L</kbd> <kbd>W</kbd></span><span>Log by turn · Log of what happened to you</span>
  <span><kbd>S</kbd></span><span>Stops and settings</span>
  <span><kbd>?</kbd></span><span>This help</span>
  <span><kbd>M</kbd> · <kbd>Shift</kbd>+<kbd>M</kbd></span><span>Click counter · mute all sound</span>
</div>
<div class="howto-keys">
  <span>Click</span><span>Play a glowing card, pick a target, choose an attacker or blocker</span>
  <span>Drag</span><span>Drag a card from your hand onto the battlefield to play it</span>
  <span>Hover</span><span>Shows the card large above your hand; hold <kbd>Space</kbd> over a card for its details</span>
  <span>Right-click</span><span>Card details (rules text, counters, what is attached); click elsewhere to close</span>
  <span>Portraits</span><span>Click a player's round portrait to target them or aim your attackers at them</span>
  <span>Top bar</span><span>Click a step name to make the game stop there (upper mark: your turn, lower: opponents')</span>
</div>`;

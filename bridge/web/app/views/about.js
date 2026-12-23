// Proliferate: About & Help (shortcuts, how stops work, credits, legal). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { icon, esc } from '../common/ui.js';
import { getUpdateStatus } from '../common/updates.js';
import { LEGAL_HTML } from '../common/legal.js';
import { TURN_HTML, BUTTONS_HTML, TABLE_KEYS_HTML } from '../common/howto.js';   // R15 newcomer: the same text as the table's "?" panel
import { androidApp } from '../common/platform.js';   // R21 android
import { onlineKnownOff } from '../common/features.js';
import { WALKTHROUGH_URL, YOUTUBE_CHANNEL_URL } from '../common/store.js';   // 2026-12-20 owner: video guides   // 2026-12-17: public build (Play with friends: Coming soon)

export function render(view) {
  const droid = androidApp || document.documentElement.classList.contains('android');   // R29 screens (m05): no PC words in the phone app
  const phone = droid || document.documentElement.classList.contains('phone');   // 0.3.3: a phone's browser is no desktop either
  const pc = document.documentElement.classList.contains('mac') ? 'Mac' : 'PC';   // 2026-12-20 Mac app
  view.innerHTML = `
    <div class="page-head about-brand"><img src="assets/brand/proliferate-bloom-lockup-stacked-color.svg" alt="Proliferate"><div><div class="eyebrow">About &amp; Help</div><h1>How Proliferate works</h1>
      <p>Proliferate is ${phone ? 'a card table' : 'a desktop table'} for playing your decks against Forge's AI and testing them over many games. Forge runs every rule; Proliferate shows the game and asks you only when it matters.</p>
      <p class="dim small">Unofficial fan project, free to play.</p>
      <p style="margin-top:10px"><button type="button" class="btn sm" data-tour-replay title="A one-minute tour of the app's screens">${icon('info', 'sm')} Take the tour</button>
        <a class="btn sm" href="${WALKTHROUGH_URL}" target="_blank" rel="noopener" data-walkthrough title="A short video on YouTube">${icon('play', 'sm')} Watch the walkthrough</a></p><!-- R19 tutorial: common/tour.js; 2026-12-20: the video -->
      <p class="dim small">Video guides: <a href="${YOUTUBE_CHANNEL_URL}" target="_blank" rel="noopener">Proliferate on YouTube</a> (opens in your browser).</p>
      <p class="dim small" id="aboutVersion"></p></div></div>
    <div class="about-cols">
      <section class="panel">
        <h2>${icon('keyboard')} Keyboard shortcuts</h2>
        <div class="keys">
          <span><kbd>Alt</kbd> + <kbd>1</kbd>–<kbd>7</kbd></span><span>Go to Home, Play, Deck Library, Deck Lab, Settings, Support, About</span>
          <span><kbd>/</kbd></span><span>Jump to the search box on this screen</span>
          <span><kbd>Tab</kbd> / <kbd>Shift</kbd>+<kbd>Tab</kbd></span><span>Move between controls (focus is always visible)</span>
          <span><kbd>↑</kbd> <kbd>↓</kbd></span><span>Move through deck and precon lists; <kbd>←</kbd> <kbd>→</kbd> switch Deck Lab tabs</span>
          <span><kbd>Enter</kbd> / <kbd>Space</kbd></span><span>Pick the focused item or press the focused button</span>
          <span><kbd>Esc</kbd></span><span>Close a dialog</span>
          <span><kbd>Alt</kbd> + <kbd>←</kbd> / <kbd>Backspace</kbd></span><span>Go back to the previous screen (so do the mouse's back button and a right-click on empty space)</span>
          <span><kbd>M</kbd></span><span>Mute or unmute all sound (during a game: <kbd>Shift</kbd>+<kbd>M</kbd>)</span><!-- R15 screens-firstrun: was "M / Shift+M ... (in a game: Shift+M)" -->
        </div>
        <p class="small dim" style="margin-top:14px">During a game the table has its own shortcuts (below, and behind the table's <b>?</b> button). Shortcuts never fire while you type.</p>
      </section>
      <section class="panel" style="margin-top:0">
        <h2>${icon('hourglass')} How stops work</h2>
        <p class="dim">In a real game, every player gets a chance to respond at many moments each turn. Asking you at every one would be exhausting, so Proliferate passes for you when nothing needs your attention — and stops when it does.</p>
        <div class="faq">
          <details open><summary>When does the game stop for me?</summary><p>At the steps you tick in Settings (by default your two main phases), and whenever something matters: a spell targets you or your permanents, you're attacked, a board wipe is cast, or it's the end of the turn before yours.</p></details>
          <details><summary>What does "End turn" do?</summary><p>It passes until your next turn. If "End turn still stops for threats" is on, a spell aimed at you or an attack still stops you so you can answer it.</p></details>
          <details><summary>Why did the AI's turn go by so fast?</summary><p>Set <b>Opponent pace</b> to Relaxed in Settings to pause briefly after each AI action, or turn on "Stop on every opponent spell".</p></details>
          <details><summary>What are remembered answers?</summary><p>When the table asks the same question again and again (like an optional trigger), you can tell it to remember your answer. Clear them any time in Settings → Data.</p></details>
        </div>
      </section>
    <section class="panel">
      <h2>${icon('play')} What you can do</h2>
      <div class="faq">
        <details open><summary>Play</summary><p>Commander against up to three AI rivals, or a Constructed duel (Deck rules there checks your deck for Standard, Pioneer, Modern, Pauper or Legacy). Setup also has Brawl, Brawl 100 and Oathbreaker, plus Planechase, Archenemy and Team battle. Use one of your decks, a precon, or paste a list.</p></details>
        <details><summary>Practice</summary><p>In Play setup, pick <b>Practice</b> to try your deck alone against a dummy that never acts: good for testing draws and combos. Practice games are not recorded.</p></details>
        ${onlineKnownOff() ? `<details><summary>Play with friends</summary><p>Coming soon: online play is being tested and will come in a free update.</p></details>` : `<details><summary>Play with friends</summary><p>One of you hosts and Forge runs the game on the host's ${droid ? 'phone or computer' : 'computer'}. Friends join with a room code (or, on the same home network, the host's address) and bring their own deck. Empty seats get an AI.</p></details>`}<!-- 2026-12-17: public build -->
        <details><summary>Your own decks</summary><p>In the Deck Library, <b>Import list</b> takes a list pasted from Moxfield, Archidekt, Arena, MTGO, TappedOut, Deckstats or plain text, and points out any name it does not know. ${droid ? 'Decks are saved inside the app, in your Deck Library; a deck file shared to Proliferate from another app opens in Import list.' : 'Decks are saved as plain .txt files in your My decks folder (<b>Open folder</b> shows it), so you can also copy files in.'}</p></details><!-- R15 screens-firstrun -->
        <details><summary>Card pictures and the internet</summary><p>Games, decks and tests run on your ${droid ? 'phone' : pc}. Card pictures come from Scryfall (or Forge's image cache), so without internet a card may show as a text frame with its name, and online extras (prices, combos, Play with friends codes, updates) wait until you are back online.</p></details><!-- R15 screens-firstrun -->
        <details><summary>Deck Lab</summary><p>Edit a list with live checks, see the curve and colours, draw sample hands, test the deck over many AI games, and get suggestions in <b>Optimize</b>.</p></details>
        <details><summary>Undo a misclick</summary><p>During a game, the Undo button (or <kbd>Z</kbd>) takes back the land you tapped or played, or the spell you just started, as long as no other player has acted since.</p></details>
      </div>
    </section>
    <section class="panel howto">
      <h2>${icon('hourglass')} How a turn works</h2>
      ${TURN_HTML.replace('<ol class="howto-steps">', '<ol class="howto-steps dim" style="padding-left:18px;display:grid;gap:4px">')}
      <h3>The buttons in a game</h3>
      ${BUTTONS_HTML.replace('<dl class="howto-dl">', '<dl class="howto-dl keys dim" style="align-items:baseline">').replaceAll('<dd>', '<dd style="margin:0">')}
    </section>
    <section class="panel howto">
      <h2>${icon('keyboard')} Keys and mouse in a game</h2>
      ${TABLE_KEYS_HTML.replaceAll('class="howto-keys"', 'class="keys" style="margin-bottom:14px"')}
      <p class="small dim">In a game, the <b>?</b> button in the top bar shows all of this without leaving the table.</p>
    </section>
    <section class="panel">
      <h2>${icon('flask')} Reading test results</h2>
      <p class="dim">Win rates come with a <b>95% range</b>: 100 games at 43% really means "somewhere around 33–53%". More games narrow the range.
        Per-card numbers are <b>correlation</b>: cards get cast more in long games and in games you're already winning, so they describe how games went, not how good a card is.</p>
    </section>
    <section class="panel">
      <h2>${icon('star')} Credits</h2>
      <p><b>Original Proliferate by Smiles.</b> <span class="dim">Copyright © 2026 Smiles. Free software under the GNU GPL v3 or later; copies and changed versions must keep this line (see NOTICE.md in the source).</span></p>
      <p class="dim">Rules engine and AI by the Forge project and its contributors. Many ideas for smarter AI opponents by RageOfAbyss. Card images from Scryfall. Interface, icons and logo drawn for Proliferate. Fonts are your system's own.</p>
      <p class="dim">Original music and sound effects made for this app: the tracks <i>Clash of Banners</i> (games), <i>Gathering Light</i> (menus) and <i>Last Stand</i> (low life), and every game and interface sound, are made for Proliferate by the app's own scripts (tools/audio): the music is composed and synthesised from scratch, and the sound effects are built from public-domain (CC0) recordings by Kenney, Freesound contributors and VSCO 2 CE.</p>
      <div class="divider"></div>
      <h3>Legal</h3>
      <div class="legal">${LEGAL_HTML}</div>
    </section>
    </div>`;
  // version (version.txt, via the server) and update state; Settings → App updates has the buttons
  getUpdateStatus().then(st => {
    const el = view.querySelector('#aboutVersion');
    if (el && st && st.version) el.innerHTML = `Version ${esc(st.version)} · ${esc(st.channel)} channel · <a href="#/settings">${st.configured ? esc((st.app && st.app.message) || 'Updates') : 'Updates not set up yet'}</a>`;
  }).catch(() => { /* older server: no version shown */ });
}

// The game table. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// mountTable(container, {ws, onExit}) builds the whole table inside `container`, plays one seat over the
// bridge WebSocket protocol (docs/PROTOCOL.md) and returns {unmount()}. Forge decides every rule; the
// table shows the game and picks among the options Forge offers. Messages apply instantly; animations
// catch up on their own queue and never hold a reply back.

import { el, esc, icon, sameCard, seenHidden, veil, nameOrBack, clamp, isLand, isCreature, isType, initials, loadSettings, saveSettings, PHASES, phaseIndex, reasonText, outHow, wonLine, drawText, cleanStackText, cleanForge, tidyDecision, fmtNum, appDialogOpen, windowKey, topWindow as findTop, taxTag, taxNext, unpackStack, sameGame } from './util.js';   // R14 table: fmtNum
import { setGameServer } from './images.js';
import { createAnimator } from './anim.js';
import { createArrows } from './arrows.js';
import { questionKey } from './util.js';   // 0.3.3 (J-32)
import { createOpenWatch, createJoinKey, longWait } from './openwatch.js';   // 0.3.3 (J-38)
import { createRowGuide } from './rowguide.js';   // 0.3.3 (J-36)
import { reducedMotion } from './commander-fx.js';
import { createCards } from './cards.js';
import { createInspector } from './inspect.js';
import { createDialogs } from './dialogs.js';
import { createDecider, capFirst } from './decide.js';
import { createSfx } from './sfx.js';   // R6 audio: sounds + commander entrance (hooks marked "R6 audio")
import { marksHtml, setMarks, dayNightHtml, MARKED_COUNTERS } from './marks.js';   // R10: player status markers
import { createCaptions } from './captions.js';   // fb-0177
import { picNamed, picHtml } from '../common/rivalpics.js';   // fb-0153
import { parseGameLog, mergeGameLog, claimWatch } from './gamelog.js';   // 0.3.3
import { createRecap } from './recap.js';   // R10: life chart + damage recap at game over
import { createSandbox } from './sandbox.js';   // R10 goldfish: Practice tools + summary (only when state.practice)
import { supportNote, bindSupportNote } from './supportnote.js';   // R10: occasional support line after a win
import { createVariants } from './variants.js';   // R10 formats: planes, planar die, schemes, teams (variants.js)
import { createTips } from './tips.js';   // R15 newcomer: the "?" help drawer and the first-game beginner tips
import { createWatch } from './watch.js';   // R18 watch: "Watch the AI" (only when the state carries "watch")
import { createPace } from './pace.js';   // R19 pause: Pause / Play + Slow / Normal / Fast in the top bar
import { androidApp } from '../common/platform.js';   // R21 android: the phone app pauses a game when it goes to the background
import { createCommanderFx } from './commander-fx.js';   // R19 commander: the commander entrance (the only special card display)
import { createHoldUp } from './holdup.js';   // R26 mana: "Keep mana open for this card"
import { createTouch } from './touch.js';   // R27 touch: tap lifts a card, a second tap / its button / a drag up plays it
import { createPhone } from './phone.js';   // R28 phone: the phone table v2 (phone.css / phone.js, docs/MOBILE-TABLE-V2.md)
import { device, onDeviceChange } from '../common/device.js';   // R21 mtable: the app's one phone / tablet / touch detector (R21 mscreens)

// Round 6: every battlefield has two bands. The front band (nearest the table centre) holds creatures and, in
// their own area beside them, planeswalkers and battles. The back band holds other artifacts / enchantments and
// the mana sources (lands, mana rocks). Opponents' fields are drawn mirrored (column-reverse), so for every
// player the creatures are the row nearest the centre line.
const FIELD_ROWS = `<div class="tw-band tw-band-front"><div class="tw-row tw-r-cre" data-row="cre"></div><div class="tw-row tw-r-pw" data-row="pw" aria-label="Planeswalkers and battles"></div></div>`
  + `<div class="tw-band tw-band-back"><div class="tw-row tw-r-oth" data-row="oth" aria-label="Artifacts and enchantments"></div><div class="tw-row tw-r-land" data-row="land" aria-label="Lands and mana sources"></div></div>`;
/** Opponents view (Round 6): 'focus' | 'split' | 'all'; no saved value = Focus for 3+ live opponents, Split for 2. */
const VIEW_KEY = 'tw.oppView';
const PIN_SVG = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M9 4h6l-1 5 3 3v2H7v-2l3-3zM12 14v6"/></svg>';

const TEMPLATE = `
<div class="tw-stage">
  <header class="tw-top">
    <div class="tw-turn"><span class="tw-av tw-turn-av"></span><div class="tw-turn-txt"><b class="tw-turn-who">Connecting…</b><small class="tw-turn-num"></small></div><span class="tw-marks tw-daynight" hidden></span></div>
    <ol class="tw-rail" aria-label="Turn steps. Markers show where the game will stop for you."></ol>
    <div class="tw-ticker" hidden role="status" aria-live="polite" title="What the opponent just did (point at the top bar to see the turn steps)"></div>
    <div class="tw-topbtns">
      <button class="tw-ibtn tw-b-log" title="Log: what happened, turn by turn (L) · what happened to you (W)" aria-label="Game log">${icon('log')}<span>Log</span><b class="tw-feed-n" hidden title="New events that matter to you"></b></button>
      <button class="tw-ibtn tw-b-metrics" title="Click counter (M)">#</button>
      <button class="tw-ibtn tw-b-settings" title="Stops and settings (S)">${icon('gear')}</button>
      <button class="tw-ibtn tw-b-concede" title="Concede this game">${icon('flag')}<span>Concede</span></button>
      <button class="tw-ibtn tw-b-exit" title="Leave the table" aria-label="Leave the table">${icon('exit')}</button>
    </div>
  </header>
  <section class="tw-opps"></section>
  <section class="tw-mid">
    <div class="tw-field tw-myfield">${FIELD_ROWS}</div>
    <aside class="tw-stack" aria-label="Stack"><h4 title="Spells and abilities waiting to happen. The top one resolves first, once every player has passed. Press ? for how a turn works.">Stack <span class="tw-stack-n"></span></h4><div class="tw-stack-list"></div></aside>
    <div class="tw-banner" hidden></div>
    <div class="tw-midcap" role="status" aria-live="polite"><span></span></div>
    <div class="tw-dock" aria-label="Notices"><aside class="tw-away" hidden role="status"></aside><div class="tw-reveal" hidden role="status" aria-live="polite"></div></div>
    <div class="tw-holdbar" hidden>${icon('hold')} Hold on: the game stops once, at your next chance to act <kbd>H</kbd> to cancel</div>
  </section>
  <footer class="tw-bottom">
    <div class="tw-me"></div>
    <div class="tw-hand" aria-label="Your hand"></div>
    <div class="tw-playzone" hidden role="group" aria-label="Playable now: cards you may play from other zones"><div class="tw-pz-head">Playable now</div><div class="tw-pz-cards"></div></div>
    <div class="tw-actions">
      <button class="tw-btn tw-undo" disabled title="Undo (Z)">${icon('undo')}<span class="tw-undo-l">Undo</span></button>
      <div class="tw-prompt"></div>
      <div class="tw-optrow"></div>
      <div class="tw-chips"></div>
      <div class="tw-dyn"></div>
      <div class="tw-btnrow">
        <button class="tw-btn tw-hold" aria-pressed="false" title="Stop once at your next chance to act: after your next play, pass or attack. To answer your own spell, or act when combat starts (H)">${icon('hold')} Hold</button>
        <button class="tw-btn tw-endturn" title="Pass until your next turn; still stops if you are attacked or targeted, or for a spell that hits everyone (E)">End turn</button>
        <button class="tw-btn tw-resolveall" hidden title="Pass until the stack is empty; still stops if an opponent's spell targets you (R)">Resolve all</button>
        <button class="tw-primary-btn" title="Space">Pass</button>
      </div>
    </div>
  </footer>
</div>
<svg class="tw-arrows" aria-hidden="true"></svg>
<div class="tw-fx" aria-hidden="true"></div>
<div class="tw-preview" hidden></div>
<div class="tw-menu" hidden></div>
<aside class="tw-pin" hidden></aside>
<div class="tw-viewer" hidden></div>
<div class="tw-modal" hidden></div>
<aside class="tw-drawer tw-log" hidden aria-label="Game log"><header><h3>Log</h3><div class="tw-logtabs" role="tablist"><button data-mode="turns" role="tab" title="Everything, grouped by turn, newest turn on top (L)">By turn</button><button data-mode="me" role="tab" title="Only what matters to you: your losses, your life, spells cast by opponents (W)">About you</button></div><label class="tw-check tw-logphases" title="Also show steps, mana and card draws"><input type="checkbox"> Details</label><button class="tw-x tw-logdl" title="Save the whole game as a text file: every turn, every deck list, who went out and why. Read it later or give it to an AI to ask why a game went the way it did." aria-label="Save the game log">${icon('download')}</button><button class="tw-x" title="Close the log (L or Esc)" aria-label="Close the log">${icon('close')}</button></header><div class="tw-loglines"></div></aside>
<aside class="tw-drawer tw-settings" hidden></aside>
<div class="tw-metrics" hidden></div>
<div class="tw-toasts" aria-live="polite"></div>
<div class="tw-over" hidden></div>
<div class="tw-outbar" hidden role="status"></div>
<div class="tw-ask" hidden></div>
<div class="tw-replaced" hidden role="alertdialog" aria-label="This game is open in another window"><div class="tw-replaced-box">${icon('eye')}<h2>This game is open in another window</h2><p class="tw-dim">Only one window can hold your seat. The game keeps going there.</p><button class="tw-primary-btn tw-ready tw-playhere">Play here instead</button></div></div>
<div class="tw-sr" aria-live="polite"></div>`;

/** R2-6: fields that really take typing (text, numbers, search). Checkboxes, radios, buttons, selects do not. */
function isTextInput(t) {
  if (!t || !t.tagName) return false;
  if (t.isContentEditable || t.tagName === 'TEXTAREA') return true;
  if (t.tagName !== 'INPUT') return false;
  return /^(text|number|search|email|password|url|tel|)$/i.test(t.type || '');
}

export function mountTable(container, { ws, onExit, remote } = {}) {
  // R10 online: a friend's table (ws://host:7780/r/CODE or wss://relay/g/CODE) plays a game that runs on the host, so
  // this computer's own /api/game/status knows nothing about it, and only the host starts a rematch
  const isRemote = remote ?? /\/(r|g)\/[A-Za-z0-9]+\/?$/.test(String(ws || ''));
  const faceOf = name => (!isRemote && picHtml(picNamed(name))) || esc(initials(name));   // fb-0153: an AI opponent's picture (a friend's table has its own AIs)
  const canSaveLog = !isRemote && !document.documentElement.classList.contains('android');   // 2026-12-17: Save log
  const abort = new AbortController();
  const signal = abort.signal;
  // the table brings its own stylesheet (once per document); hidden until it has loaded, so no unstyled flash
  const cssHref = new URL('./table.css', import.meta.url).href;
  let ownLink = null;
  if (![...document.styleSheets].some(s => s.href === cssHref) && !document.querySelector('link[data-tw]')) {
    ownLink = document.createElement('link');
    ownLink.rel = 'stylesheet'; ownLink.href = cssHref; ownLink.dataset.tw = '';
    // R29 (B3): a remount (Leave, then Resume / a new game without a reload) finds the phone / touch layout sheets still in
    // the page: table.css goes back BEFORE them, so they keep winning ties (it used to land after them: a broken phone layout)
    const layoutSheet = document.querySelector('link[data-tw-mlayout], link[data-tw-touch], link[data-tw-phone]');
    if (layoutSheet) document.head.insertBefore(ownLink, layoutSheet); else document.head.append(ownLink);
    { const fl = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: new URL('./frame.css', import.meta.url).href }); fl.setAttribute('data-tw-frame', ''); document.querySelector('link[data-tw-frame]')?.remove(); ownLink.after(fl); }   // Round 6: card-game framing, right after table.css
  }
  // R27 layout: the phone layout pass (mlayout.css: every rule scoped to .tw-m, so the desktop never sees it), after table.css / frame.css
  if (!document.querySelector('link[data-tw-mlayout]')) { const ml = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: new URL('./mlayout.css', import.meta.url).href }); ml.setAttribute('data-tw-mlayout', ''); document.head.append(ml); }
  const root = el('div', 'tw-table');
  root.tabIndex = -1;
  if (ownLink) {
    root.style.visibility = 'hidden';
    // R15 table-visual: what was measured before the sheet loaded (unstyled) is measured again: the "Playable now" tray's
    // width (it was the whole window: the hand was pushed off the screen until the next update) and the variants strip
    const show = () => { root.style.visibility = ''; requestAnimationFrame(() => { if (ctx.state) ctx.renderPlayZone?.(ctx.decision); variants.refit(); fitRows(); arrows.follow(60); rowGuide.fitted(); }); };
    ownLink.addEventListener('load', show, { once: true });
    ownLink.addEventListener('error', show, { once: true });
  }
  root.innerHTML = TEMPLATE;
  container.append(root);
  const $ = s => root.querySelector(s);
  // 2026-12-17 house rules: a small chip at the top of the table while the game allows banned cards (state.houseRules).
  // It sits in the top bar's own flow (never over the board); narrow tables and phones show the short form / the badge.
  const houseChip = s => {
    if (!s || !s.houseRules || root.querySelector('.tw-hr-chip')) return;
    const c = el('span', 'tw-hr-chip');
    c.setAttribute('role', 'note');
    c.setAttribute('aria-label', 'House rules: banned cards allowed');
    c.title = 'House rules: banned cards are allowed in this game, by agreement (Play setup › House rules). Such games count apart from your win–loss record.';
    c.innerHTML = '<b class="tw-hr-i" aria-hidden="true">HR</b><span class="tw-hr-long">House rules: banned cards allowed</span><span class="tw-hr-short">House rules</span>';
    const turn = $('.tw-turn');
    if (turn) turn.after(c);
  };

  const wsUrl = typeof ws === 'string' ? ws : (ws?.url || 'fake');
  setGameServer(typeof ws === 'string' ? ws : location.href.replace(/^http/, 'ws'));
  const tokenKey = 'play.token.' + wsUrl, yieldKey = 'play.yields.' + wsUrl;   // yieldKey: the seat whose game "Always let these resolve" is for
  const recap = createRecap('tw.recap.' + wsUrl);   // R10: life over the game + damage by source (game-over panel)

  // ------------------------------------------------------------------ shared context
  const ctx = {
    root, state: null, prevState: null, decision: null, me: null, lastSource: null, dragging: false,
    settings: loadSettings(),
    metrics: { clicks: 0, actions: 0, asked: 0, autoAnswered: 0, autoPassed: 0, started: Date.now() },
    // R15 table-polish (LO-14): a changed table setting also goes to the server at once ({"type":"settings"}), so it applies
    // to the turn in progress; before, it travelled only with the next answer
    saveSettings: () => { saveSettings(ctx.settings); if (ctx.me) send({ type: 'settings', smartStops: Object.assign({}, ctx.settings.stops) }); },
    send, toast, lookup,
    player: name => ctx.state?.players.find(p => p.name === name),
    signal,   // R21 mtable: inspect.js's window listeners end with the table
  };
  const anim = createAnimator(root, $('.tw-fx'), signal);
  const arrows = createArrows(root, $('.tw-arrows'), signal);
  ctx.anim = anim; ctx.arrows = arrows;
  const cards = createCards(ctx); ctx.cards = cards;
  ctx.holdUp = createHoldUp(ctx);   // R26 mana
  const inspect = createInspector(ctx); ctx.inspect = inspect;
  const dialogs = createDialogs(ctx); ctx.dialogs = dialogs;
  const decide = createDecider(ctx); ctx.decide = decide;
  let boardView = null;   // R23 table2: whose battlefield the board overview shows (declared before any render)
  { const dr = decide.render; decide.render = (...a) => { const r = dr(...a); if (boardView) renderBoard(); return r; }; }   // R23 table2: the board overview keeps the question's marks
  const touch = createTouch(ctx, { root, signal }); ctx.touch = touch;   // R27 touch (touch.js; a mouse never reaches it)
  { const dr = decide.render; decide.render = (...a) => { const r = dr(...a); touch.refresh(); return r; }; }   // R27 touch: a lifted card's buttons follow the question
  const phone = createPhone(ctx, { root, signal }); ctx.phone = phone;   // R28 phone: active only with tw-m (phone.js sets tw-p2)
  ctx.refit = () => { fitRows(); arrows.follow(200); };   // R28 phone: a land stack opened / folded
  { const dr = decide.render; decide.render = (...a) => { const r = dr(...a); phone.after(); return r; }; }   // R28 phone: banner / stack pill / sheet follow the question
  ctx.choose = decide.choose; ctx.reply = decide.reply;
  ctx.pickOption = decide.pickOption;
  ctx.bindInspect = e => inspect.bind(e);
  const sfx = createSfx(ctx, signal);   // R6 audio
  const cmdFx = createCommanderFx(ctx, { root, signal });   // R19 commander
  const sandbox = createSandbox(ctx, { signal, recap }); ctx.sandbox = sandbox;   // R10 goldfish
  const variants = createVariants(ctx, root);   // R10 formats
  const rowGuide = createRowGuide(root, { active: () => !!ctx.phone?.active, decision: () => ctx.decision, onMove: () => arrows.follow(450), calm: reducedMotion, signal });   // 0.3.3 (J-36)
  createTips(ctx, { signal });   // R15 newcomer
  const watch = createWatch(ctx, { root, signal, send, exit: () => exit(), addLog: (lines, turn) => addLog(lines, ctx.state, turn) });   // R18 watch
  // R19 pause: one group in the top bar (replaces the animation-speed button and Watch the AI's own Pause / speed row)
  const pace = createPace(ctx, { root, signal, send, anim, watch, isRemote, toast, onChange: () => { if (!$('.tw-settings').hidden) renderSettings(); } });
  watch.onChange = () => pace.draw();

  // ------------------------------------------------------------------ R21 mtable: phones and tablets
  // Scoped classes on the table root (table.css "R21 mtable"), derived from common/device.js so the shell and the table
  // switch at the same point: tw-m-port (a phone or tablet held upright), tw-m-land (a phone on its side; a tablet on its
  // side keeps the desktop layout, with touch), tw-m (either) and tw-touch (the main pointer is a finger). A desktop
  // with a mouse gets none of them, so the PC layout is unchanged. In both phone layouts the opponents show one
  // board at a time (Focus: a tab or a swipe across the board shows another one) and the top bar keeps the turn, the
  // current step and Pause; Log, Help, Settings, Concede and Leave fold into the "More" menu.
  const moreBtn = el('button', 'tw-ibtn tw-b-more', '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h.01M12 12h.01M19 12h.01" stroke-width="3.2"/></svg>');
  moreBtn.title = 'More: log, help, settings, concede, leave'; moreBtn.setAttribute('aria-label', 'More'); moreBtn.setAttribute('aria-haspopup', 'menu');
  const moreMenu = el('div', 'tw-moremenu'); moreMenu.hidden = true; moreMenu.setAttribute('role', 'menu');
  $('.tw-topbtns').append(moreBtn);
  $('.tw-top').append(moreMenu);
  const KEEP_TOP = '.tw-playgrp, .tw-viewsel, .tw-b-more';
  let folded = [];
  function foldTop() {
    for (const b of [...$('.tw-topbtns').children]) {
      if (b.matches(KEEP_TOP)) continue;
      if (!folded.includes(b)) folded.push(b);
      if (!b.querySelector(':scope > span') && !b.dataset.mlabel) b.dataset.mlabel = (ctx.touchText || String)((b.getAttribute('aria-label') || b.title || '').replace(/\s*\(.*$/, '').replace(/:.*$/, ''));   // R29 (m4): "Tap counter" on a phone
      b.setAttribute('role', 'menuitem');
      moreMenu.append(b);
    }
  }
  function unfoldTop() {
    const bar = $('.tw-topbtns');
    for (const b of folded) { b.removeAttribute('role'); bar.insertBefore(b, moreBtn); }
    folded = [];
    closeMore();
  }
  ctx.refold = () => { if (root.classList.contains('tw-m')) foldTop(); };   // R29 (M9): a button added later (Practice) goes into More too
  // R30b (F5): while "Who goes first?" leaves the strip uncovered (dialogs.js), the strip's menu opens over that window: it
  // lives at the table's top level meanwhile (inside the board's layer it stayed under the window)
  moreBtn.addEventListener('click', () => { const home = root.querySelector('.tw-modal.tw-modal-pregame:not([hidden])') ? root : $('.tw-top'); if (moreMenu.parentElement !== home) home.append(moreMenu); }, { capture: true, signal });
  function closeMore() { moreMenu.hidden = true; moreBtn.classList.remove('tw-on'); moreBtn.setAttribute('aria-expanded', 'false'); }
  moreBtn.addEventListener('click', ev => { ev.stopPropagation(); const open = moreMenu.hidden; moreMenu.hidden = !open; moreBtn.classList.toggle('tw-on', open); moreBtn.setAttribute('aria-expanded', String(open)); }, { signal });
  // a choice closes the menu (Leave stays open while it asks for the second tap)
  moreMenu.addEventListener('click', ev => { const b = ev.target.closest('button'); if (b) setTimeout(() => { if (!b.classList.contains('tw-armed')) closeMore(); }, 0); }, { signal });
  // R22 mobileux: on a phone the menu is an action sheet over a dimmed table: a tap on the dimmed part, or Back / Esc, closes it
  moreMenu.addEventListener('click', ev => { if (ev.target === moreMenu) closeMore(); }, { signal });
  addEventListener('keydown', ev => { if (ev.key === 'Escape' && !moreMenu.hidden) { ev.preventDefault(); ev.stopImmediatePropagation(); closeMore(); } }, { capture: true, signal });
  root.addEventListener('pointerdown', ev => { if (!moreMenu.hidden && !ev.target.closest?.('.tw-moremenu, .tw-b-more')) closeMore(); }, { capture: true, signal });
  let mobileKey = '';
  function mobileMode() {
    const w = root.clientWidth, h = root.clientHeight;
    if (!w || !h) return;
    const port = device.mobile && !device.landscape, land = device.phone && device.landscape, m = port || land;
    root.classList.toggle('tw-touch', device.touch);
    root.classList.toggle('tw-m', m);
    root.classList.toggle('tw-m-port', port);
    root.classList.toggle('tw-m-land', land);
    phone.sync();   // R28 phone
    if (m) foldTop(); else if (folded.length) unfoldTop();
    const key = port ? 'port' : land ? 'land' : '';
    if (key === mobileKey) return;
    const first = mobileKey === '' && !key;
    mobileKey = key;
    // a switch (a phone turned round) redraws: Focus on a phone, the saved view on a desktop
    if (!first && ctx.state) { oppShare = 0; render(); decide.render(); arrows.follow(450); rowGuide.fitted(); }
  }
  { const off = onDeviceChange(() => mobileMode()); signal.addEventListener('abort', off); }
  // no hover on a phone: a tap on a clamped line (the panel's "what it does", a stack item's text) shows all of it
  root.addEventListener('click', ev => {
    const t = root.classList.contains('tw-touch') && ev.target.closest?.('.tw-what, .tw-sitem-txt > p, .tw-actions .tw-ptext, .tw-actions > .tw-chips > .tw-chip, .tw-loop-what');   // R27 layout: + the dock's prompt, its chips, the loop offer's line
    if (t) t.classList.toggle('tw-unclamp');
  }, { signal });
  ctx.isMobile = () => root.classList.contains('tw-m');
  /** R21 mtable: a prompt / toast written for a mouse, said for a finger ("Click" -> "Tap", "right-click cancels" -> ...). */
  ctx.touchText = t => !(root.classList.contains('tw-touch') || device.touch) || typeof t !== 'string' ? t : t   // R29: device.touch too (a question drawn before the first layout set tw-touch kept "Click")
    .replace(/hover a card to read it, right-click for details/gi, 'long-press a card to read it')   // R29 (M14)
    // R31 (6): no keyboard words, engine ids ("Twinferno (94)") or engine name on the phone
    .replace(/(<span class="tw-dim">)—\s*/g, '$1')   // R31 (polish): no stray leading dash once the heading is the banner
    .replace(/<kbd>[^<]*<\/kbd>/g, '').replace(/,?\s*(?:or \s*)?press Enter\b/gi, '').replace(/,?\s*then Enter\b/gi, '')
    .replace(/\s\((\d{2,})\)(?=[\s.,:;!?)]|$)/g, '')
    .replace(/(^|[.!?]\s+)Forge('s)?\b/g, (m, a, s2) => a + (s2 ? "The game's" : 'The game')).replace(/\bForge('s)?\b/g, (m, s2) => s2 ? "the game's" : 'the game')
    .replace(/Hover the card to read it · right-click for details/g, 'Long-press the card to read it')   // R30b (M11)
    .replace(/\s*\(double-click (?:picks|taps) at once\)/gi, '').replace(/hover to read, right-click for details/gi, 'long-press to read')
    .replace(/\(?right-click(?:ing)? (?:cancels|to cancel)\)?/gi, m => (m.startsWith('(') ? '(' : '') + 'tap an empty spot to cancel' + (m.endsWith(')') ? ')' : ''))
    .replace(/\bright-click\b/gi, 'long-press').replace(/\bdouble-click\b/gi, 'tap')
    .replace(/\bClick\b/g, 'Tap').replace(/\bclick\b/g, 'tap').replace(/\bClicking\b/g, 'Tapping').replace(/\bclicking\b/g, 'tapping')
    .replace(/\bhover(?:ing)?\b/gi, 'long-press')
    .replace(/\s*\bSpace: [^.\n]*(?:\.|$)/g, '')   // keys are a desktop thing ("Space: Let it resolve")
    .replace(/\s*\((?:S|L|W|P|Esc|Tab|Enter|Space)(?: or (?:S|L|W|P|Esc|Tab|Enter|Space))?\)/g, '')   // R23 table: "Settings (S)", "Cancel (Esc)"
    .replace(/\s*· Esc cancels\b/g, ' · tap an empty spot to cancel')
    .replace(/\s*(?:and|,)?\s*Space accepts\b/g, '')
    // R29 (m4 / M14): the rest of the desktop wording ("CLICK 1 CARD", "Tab brings the arrow back. Esc cancels.")
    .replace(/\bCLICK\b/g, 'TAP').replace(/\bClicks\b/g, 'Taps').replace(/\bclicks\b/g, 'taps')
    .replace(/\s*\(Tab brings the arrow back\)/g, '').replace(/\s*\(?\bor Tab to aim again\)?/g, '').replace(/,? or Tab to aim again/g, '')
    .replace(/\bEsc (?:again )?(cancels|keeps the current target)\b\.?/g, (m, v) => v === 'cancels' ? 'Cancel takes it back.' : 'Cancel keeps the current target.')
    .replace(/\s*\(Esc cancels\)/g, '').replace(/,? or press Esc again to cancel/g, '').replace(/\bmarked in the stack column\b/g, 'lit in the stack list')
    .replace(/\btap the tab again or Auto\b/g, 'their chip › Unpin').replace(/\bthe tab, or Auto\b/g, 'their chip');

  // piles: representative id -> member ids (hidden behind it); member -> representative
  let pileMembers = new Map(), pileRep = new Map();
  const pzWraps = new Map();   // R11 "Playable now" tray: card id -> its wrapper (see renderPlayZone)
  let pzTurn = null;
  const expanded = new Set();          // pile keys opened by the player (or by a decision)
  const stackEls = new Map();
  let stackTopId = null;               // R12: the stack list scrolls back up when this changes
  ctx.pileMembers = id => pileMembers.get(id) || [];
  ctx.visibleEl = id => {
    const e = cards.cardEls.get(pileRep.get(id) ?? id);
    return e && e.isConnected ? e : null;
  };
  /** 0.3.3: how much poison loses the game: 10, or 15 for a team that shares its life (Two-Headed Giant; Archenemy has teams too, and 10). */
  ctx.poisonMax = () => ctx.state?.variant?.sharedLife ? 15 : 10;
  ctx.stackEl = sid => stackEls.get(sid)?.querySelector('.tw-card') || null;
  // Round 6: an opponent whose board is not shown (Focus / Split view) is reached through their tab
  const oppPanel = name => root.querySelector(`.tw-opp[data-name="${CSS.escape(name)}"]`);
  const oppTab = name => root.querySelector(`.tw-otab[data-name="${CSS.escape(name)}"]`);
  ctx.playerAnchor = name => {
    if (name === ctx.me) return $('.tw-me [data-anchor]');
    const p = oppPanel(name);
    // R29 (owner: "I couldn't target a player"): on the phone table an opponent IS their chip (the board's own header is
    // hidden): targets, attack lines and arrows end at the chip, never at a hidden (0 x 0) avatar
    if (ctx.phone?.active) { const t = oppTab(name); return t && t.offsetParent ? t.querySelector('[data-anchor]') : (p?.querySelector('[data-anchor]') || null); }
    return p && !p.hidden ? p.querySelector('[data-anchor]') : (oppTab(name)?.querySelector('[data-anchor]') || p?.querySelector('[data-anchor]') || null);
  };
  ctx.playerPanel = name => {
    if (name === ctx.me) return $('.tw-me .tw-me-chip');
    const p = oppPanel(name);
    if (ctx.phone?.active) { const t = oppTab(name); return t && t.offsetParent ? t : p; }   // R29: the chip (see playerAnchor)
    return p && !p.hidden ? p : (oppTab(name) || p);
  };
  ctx.findCard = id => {
    if (id == null) return null;   // 0.3.3 (E-10): a card you can't see has no id; it is not the first other one without
    for (const p of ctx.state?.players || []) for (const z of ['battlefield', 'hand', 'graveyard', 'exile', 'command']) {
      const c = (p[z] || []).find(x => x.id === id); if (c) return c;
    }
    for (const p of ctx.state?.players || []) { const c = (p.phasedOut || []).find(x => x.id === id); if (c) return c; }   // 0.3.3: to read it
    const s = (ctx.state?.stack || []).find(x => x.source?.id === id);
    return s ? s.source : null;
  };
  // R15 table-polish (perf, r14b-extreme): id -> controller is built once per state object (it was a scan of every zone
  // per call, called per card while drawing: quadratic on a 438-permanent board). Same first match as before.
  let ctrlState = null, ctrlMap = null;
  ctx.controllerOf = id => {
    const st = ctx.state;
    if (st !== ctrlState || !ctrlMap) {
      ctrlState = st; ctrlMap = new Map();
      for (const p of st?.players || []) for (const z of ['battlefield', 'hand', 'command']) for (const x of p[z] || []) if (!ctrlMap.has(x.id)) ctrlMap.set(x.id, p.name);
    }
    if (ctrlMap.has(id)) return ctrlMap.get(id);
    const s = (st?.stack || []).find(x => x.source?.id === id);
    return s ? s.controller : null;
  };
  let castingEl = null;
  ctx.showCasting = card => {
    if (!castingEl || castingEl._cid !== card.id) {
      castingEl?.remove();
      castingEl = el('div', 'tw-sitem tw-top-item tw-casting tw-mine');   // R19 table: tw-mine, like your items once they are on the stack
      castingEl._cid = card.id;
      castingEl.append(cards.copy(card), el('div', 'tw-sitem-txt', `<b>You</b> <span class="tw-chip">Casting</span><p>${esc(card.name)}</p>`));
    }
    const list = $('.tw-stack-list');
    if (castingEl.parentNode !== list || list.firstChild !== castingEl) list.prepend(castingEl);
    $('.tw-stack').classList.remove('tw-empty');
    return castingEl.querySelector('.tw-card');
  };
  ctx.hideCasting = () => { if (castingEl) { castingEl.remove(); castingEl = null; if (ctx.state && !ctx.state.stack?.length) $('.tw-stack').classList.add('tw-empty'); } };
  ctx.findCommander = id => { if (id != null) for (const p of ctx.state?.players || []) { const c = (p.commanders || []).find(x => x.id === id); if (c) return c; } return null; };
  // 0.3.3 (hunt): every pile with a legal target used to open: with 60 tokens each kept a few pixels and some could not be
  // reached. Now a pile stays a pile while you aim (its cards are the same: a click picks one of them); only cards that
  // differ in what you can do with them (not a legal target, already chosen) stand in a pile of their own.
  let aimSplit = null;   // {sig, legal: Set, picked: Set}
  const splitKey = id => !aimSplit ? '' : aimSplit.picked.has(id) ? '|picked' : aimSplit.legal.has(id) ? '|legal' : '';
  ctx.splitPiles = (legal, picked = []) => {
    const sig = [...legal].join(',') + '/' + [...picked].join(',');
    if (aimSplit?.sig === sig) return;
    aimSplit = { sig, legal: new Set(legal), picked: new Set(picked) };
    if (pileMembers.size) queueMicrotask(() => { render(); decide.render(); });
  };
  ctx.collapseAuto = () => {
    if (!aimSplit) return;
    aimSplit = null;
    queueMicrotask(() => { render(); decide.render(); });
  };
  ctx.setYield = (name, on) => {
    const list = ctx.settings.stops.yieldTo;
    const i = list.indexOf(name);
    if (on && i < 0) list.push(name); else if (!on && i >= 0) list.splice(i, 1);
    ctx.saveSettings();
    toast(on ? `${name} will resolve without stopping you for the rest of this game (unless it targets you)` : `${name} will stop you again`);
    if (ctx.state) renderStack();
    // the stop that is open right now is about this card: let it resolve at once (QA #19)
    const top = ctx.state?.stack?.[0];
    if (on && ctx.decision?.kind === 'priority' && top && top.controller !== ctx.me && top.source?.name === name) decide.passNow();
  };

  // ------------------------------------------------------------------ card interaction
  ctx.bindCard = e => {
    inspect.bind(e);
    let down = null;
    // Drag (QA #11, R2-20). Block mode: a blocker onto an attacker (arrow). Priority: a hand card onto the
    // board plays it (lands, spells, abilities); targets then follow as arrows. The press is followed on the
    // window and the pointer is captured once the drag starts, so a quick drag that leaves the card on its
    // first move still works. A plain click keeps working; if the click event itself gets lost because the
    // board re-rendered between press and release, the release activates the card instead (R2-14).
    e.addEventListener('pointerdown', ev => {
      // 0.3.3: with one blocker picked (its arrow out), dragging another blocker did nothing
      if (ev.button !== 0 || arrows.aiming && !(ctx.decision?.kind === 'block' && arrows.aimState?.kind === 'block' && ctx.decision.options.some(o => o.card.id === Number(e.dataset.cid)))) return;
      if (ev.target.closest?.('.tw-card') !== e) return;   // R9: a press on an attachment fanned out of this card is the attachment's
      const press = down = { x: ev.clientX, y: ev.clientY, dragging: false, mode: null, id: ev.pointerId, clicked: false, t: Date.now() };
      const move = mv => {
        if (down !== press || mv.pointerId !== press.id) return;
        if (arrows.panning) { stop(); return; }   // 0.3.3 (hunt): the finger scrolls the row (below)
        if (press.dragging) { if (press.mode === 'play' || press.mode === 'attack') dragPlayMove(e, press, mv); return; }
        if (press.pan) { const h = e.parentElement; if (h) h.scrollLeft = press.pan.left - (mv.clientX - press.x); return; }
        if (Math.hypot(mv.clientX - press.x, mv.clientY - press.y) <= 8) return;
        // R31 (M2): on the phone the hand takes no browser pan (touch-action none): a move that goes up at all (more than a
        // third of its sideways part) drags the card, a sideways one scrolls a hand that scrolls
        if (ctx.phone?.active && e.closest('.tw-hand')) {
          const dx = mv.clientX - press.x, dy = mv.clientY - press.y, h = e.parentElement;
          if (!(dy < -Math.abs(dx) / 3) && h && h.scrollWidth > h.clientWidth + 2) { press.pan = { left: h.scrollLeft }; h.scrollLeft = press.pan.left - dx; return; }
        }
        const mode = decide.dragStart(Number(e.dataset.cid));
        if (!mode) { stop(); return; }
        press.dragging = true; press.mode = mode; ctx.dragging = true; inspect.hide();
        try { e.setPointerCapture(press.id); } catch { /* pointer already gone */ }
        if (mode === 'play' || mode === 'attack') {
          e.classList.add('tw-dragplay'); root.classList.add('tw-dropping');
          // R31 (M1): on the phone the dragged card is a copy on the table's top layer (the hand clips its own cards)
          if (ctx.phone?.active) {
            const r = e.getBoundingClientRect(), R = root.getBoundingClientRect(), g = e.cloneNode(true);
            g.classList.add('tw-dragghost'); g.removeAttribute('data-cid');
            Object.assign(g.style, { position: 'absolute', left: (r.left - R.left) + 'px', top: (r.top - R.top) + 'px', width: r.width + 'px', height: r.height + 'px', margin: '0', translate: '', rotate: '', zIndex: '190', pointerEvents: 'none' });
            root.append(g); press.ghost = g;
          }
          dragPlayMove(e, press, mv);
        }
      };
      const up = upEv => {
        stop();
        if (press.pan) { down = null; return; }
        if (!press.dragging) {
          if (press.t <= (e._lpAt || 0)) { down = null; return; }   // R21 mtable: a long press showed the preview; lifting the finger plays nothing
          // R2-14: the click may never come if the card was moved in the DOM in between; activate on release then
          if (upEv.type === 'pointerup' && Math.hypot(upEv.clientX - press.x, upEv.clientY - press.y) <= 8) {
            setTimeout(() => { if (!press.clicked && down === press && !arrows.aiming) { down = null; activate(e, upEv); } }, 60);
          }
          return;
        }
        ctx.dragging = false;
        try { e.releasePointerCapture(press.id); } catch { /* fine */ }
        if (press.mode === 'attack') {   // R31 (m17)
          e.classList.remove('tw-dragplay'); root.classList.remove('tw-dropping', 'tw-dropok'); e.style.translate = ''; press.ghost?.remove(); dropOver(null);
          const u = upEv.type === 'pointerup' ? dropUnder(upEv, e) : null;
          const nm2 = u && !u.matches('.tw-card') ? (u.matches('.tw-me-chip') ? ctx.me : u.dataset.name || u.closest('.tw-opp')?.dataset.name) : null;
          if (nm2) decide.dropAttack(Number(e.dataset.cid), nm2);
          return;
        }
        if (press.mode === 'play') {
          e.classList.remove('tw-dragplay'); root.classList.remove('tw-dropping', 'tw-dropok');
          e.style.translate = '';
          press.ghost?.remove(); dropOver(null);
          if (upEv.type === 'pointerup' && overBoard(upEv)) {
            // R30 (m7): a spell dropped onto a card: that card is its target when the target question comes (decide.js);
            // R31 (B1): dropped onto a player's chip, that player
            const under = ctx.phone?.active ? dropUnder(upEv, e) : null;
            const tid = under && under.matches('.tw-card') ? Number(under.dataset.cid) : NaN;
            const pname = under && !under.matches('.tw-card') ? (under.matches('.tw-me-chip') ? ctx.me : under.dataset.name || under.closest('.tw-opp')?.dataset.name) : null;
            ctx.dropTarget = Number.isFinite(tid) ? { id: tid, at: performance.now() } : pname ? { player: pname, at: performance.now() } : null;
            decide.dropPlay(Number(e.dataset.cid), upEv);
          }
          return;
        }
        const under = document.elementFromPoint(upEv.clientX, upEv.clientY);
        const t = under && arrows.aimState?.targetOf(under);
        if (t) arrows.confirmSnap() || arrows.aimState?.onPick(t);
        else if (arrows.aiming) arrows.aimState.onCancel();
      };
      const stop = () => { removeEventListener('pointermove', move, true); removeEventListener('pointerup', up, true); removeEventListener('pointercancel', up, true); };
      addEventListener('pointermove', move, { capture: true, signal });
      addEventListener('pointerup', up, { capture: true, signal });
      addEventListener('pointercancel', up, { capture: true, signal });
    });
    e.addEventListener('click', ev => {
      if (down?.dragging) { down = null; return; }
      if (down && down.t <= (e._lpAt || 0)) { down = null; ev.stopPropagation(); return; }   // R21 mtable: the end of a long press
      if (down) down.clicked = true;
      down = null;
      if (arrows.aiming) return;                  // the arrow layer handles clicks while aiming
      if (ev.target.closest('.tw-countb')) { ev.stopPropagation(); togglePile(e); return; }
      ev.stopPropagation();
      activate(e, ev);
    });
  };
  // 0.3.3 (hunt): on the phone a row whose cards don't fit could not be scrolled: its cards take no browser pan
  // (touch-action none: a finger drags them, or the aim arrow). As in the hand, a sideways swipe scrolls the row and a move
  // that goes up at all stays a drag; so does one from the arrow's own card, or at the row's end (the next opponent).
  root.addEventListener('pointerdown', ev => {
    arrows.panning = false;
    const row = ctx.phone?.active && ev.pointerType !== 'mouse' && ev.isPrimary ? ev.target.closest?.('.tw-row.tw-p2-rscroll') : null;
    if (!row || arrows.aimState?.source?.contains?.(ev.target)) return;
    const x = ev.clientX, y = ev.clientY, left = row.scrollLeft;
    const move = mv => {
      if (mv.pointerId !== ev.pointerId) return;
      const dx = mv.clientX - x, dy = mv.clientY - y;
      if (!arrows.panning) {
        if (Math.hypot(dx, dy) <= 8) return;
        const over = row.scrollWidth - row.clientWidth, room = over > 12 && (dx < 0 ? left < over - 1 : left > 1);   // (a hair too wide is no row to scroll: a flat drag of a blocker)
        if (!room || dy < -Math.abs(dx) / 3 || Math.abs(dy) > Math.abs(dx)) { off(); return; }
        arrows.panning = true;
      }
      row.scrollLeft = left - dx;
    };
    const end = up => { if (up.pointerId !== ev.pointerId) return; off(); if (arrows.panning) setTimeout(() => { arrows.panning = false; }, 0); };
    const off = () => { removeEventListener('pointermove', move, true); removeEventListener('pointerup', end, true); removeEventListener('pointercancel', end, true); };
    addEventListener('pointermove', move, { capture: true, signal });
    addEventListener('pointerup', end, { capture: true, signal });
    addEventListener('pointercancel', end, { capture: true, signal });
  }, { capture: true, signal });
  function activate(e, ev) {
    if (touch.intercept(e, ev)) return;   // R27 touch: a finger's first tap lifts the card (touch.js); a mouse goes on as before
    inspect.hide();
    decide.onCardClick(Number(e.dataset.cid), ev);
  }
  /** The board (anywhere above your hand and action panel) accepts a dragged hand card. */
  function overBoard(ev) {
    const b = $('.tw-bottom').getBoundingClientRect(), t = $('.tw-top').getBoundingClientRect();
    // R31 (B1): on the phone a player's chip in the top strip takes a drop too (it targets that player)
    if (ctx.phone?.active && ev.clientY < b.top - 4 && dropUnder(ev)?.matches('.tw-otab, .tw-me-chip, .tw-opp-head')) return true;
    return ev.clientY < b.top - 4 && ev.clientY > t.bottom;
  }
  /** R31 (B1 / M1): the card or player chip under the finger while a hand card is dragged on the phone. */
  function dropUnder(ev, self) {
    for (const x of document.elementsFromPoint(ev.clientX, ev.clientY)) {
      if (x.closest?.('.tw-dragghost')) continue;
      const c = x.closest?.('.tw-otab[data-name], .tw-me-chip, .tw-opp-head, .tw-card');
      if (c && c !== self && !c.closest('.tw-hand, .tw-lift, .tw-dragghost')) return c;
    }
    return null;
  }
  let dropOn = null;
  function dropOver(el) { if (dropOn === el) return; dropOn?.classList.remove('tw-dropover'); dropOn = el; el?.classList.add('tw-dropover'); }
  function dragPlayMove(e, press, mv) {
    const t = `${(mv.clientX - press.x).toFixed(0)}px ${(mv.clientY - press.y).toFixed(0)}px`;
    if (press.ghost) press.ghost.style.translate = t; else e.style.translate = t;
    const ok = overBoard(mv);
    root.classList.toggle('tw-dropok', ok);
    if (press.ghost) dropOver(ok ? dropUnder(mv, e) : null);   // R31: what the finger is over lights up
  }
  function togglePile(e) {
    const k = e._pileKey; if (!k) return;
    const all = [...e.parentElement.children].filter(x => x._pileKey === k).reduce((n, x) => n + 1 + ctx.pileMembers(Number(x.dataset.cid)).length, 0);   // (while you aim, one pile can stand as two)
    if (all > SPREAD_MAX) { expanded.delete(k); toast('Too many to spread out. They are all the same: click the pile to use one of them.'); return; }
    const row = [...e.parentElement.children], stacked = row.some(x => x._pileKey === k && ctx.pileMembers(Number(x.dataset.cid)).length);
    if (!stacked) expanded.delete(k);
    else {   // fb-0207: the older and the new tokens spread out together ran off both ends of the screen: the other pile stacks itself again
      const open = row.filter(x => x._pileKey && x._pileKey !== k && expanded.has(x._pileKey));
      if (all + open.length > SPREAD_MAX) open.forEach(x => expanded.delete(x._pileKey));
      expanded.add(k);
    }
    render(); decide.render();
  }

  // ------------------------------------------------------------------ connection
  // One live socket per table. A dropped connection retries with backoff (1 s, 2 s, 4 s … 15 s); the
  // backoff only resets once a connection has stayed up for a while, so two clients can never kick each
  // other in a fast loop. When the server says another window took the seat ("replaced", QA #1) the table
  // stops reconnecting and offers "Play here instead".
  let incoming = null;                   // the decision whose state is being applied right now
  let sock = null, retry = 0, joinedWithToken = false, gameOver = false, waitingNewGame = false;
  let resultPending = false;   // 0.3.3: connected again on the result while the server still said "playing" (overBack)
  let idleSaid = 0;   // R30 (M8): "nothing to play" toasts said this game
  let reconnectTimer = 0, replaced = false, outage = false, welcomedAt = 0, ended = false;
  const lookups = new Map(); let lookupRef = 1;

  // 0.3.3 (J-38): the first connection, and every one after it
  // (a friend's page never tries again by key: the host may still have a version that doesn't know it)
  const joinKey = createJoinKey('play.joinKey.' + wsUrl), joinMsg = token => token ? { type: 'join', token } : { type: 'join', key: joinKey.get() };
  const mayRejoin = () => joinedWithToken ? !!localStorage.getItem(tokenKey) : !isRemote;
  let pageAt = Date.now(), openAt = 0, ghosts = [];
  // a friend's host opens the inner connection only when the join arrives, so the late join of a try we gave up counts as newer
  // there, whatever its version: then our own ghost "took the seat", once for each such try. On this computer the server refuses such a late join itself: there it is another window
  const ownGhost = () => { const now = Date.now(); ghosts = ghosts.filter(t => now - t < 180000); return isRemote && ghosts.shift() != null; };
  const opening = createOpenWatch({ remote: isRemote, mayRejoin });   // 0.3.3 (J-38)
  signal.addEventListener('abort', () => opening.stop());
  function connect() {
    if (signal.aborted || replaced) return;
    clearTimeout(reconnectTimer); reconnectTimer = 0;
    if (typeof ws === 'string') {
      if (sock) { const old = sock; old.onopen = old.onmessage = old.onclose = old.onerror = null; try { old.close(); } catch { /* gone */ } }
      try { sock = new WebSocket(ws); } catch { sock = null; scheduleReconnect(); return; }
    } else sock = ws;
    const my = sock;
    // it never opened, or nobody answers: as if it had closed, and nothing more is heard from it
    const drop = () => { const closed = my.onclose; my.onopen = my.onmessage = my.onclose = my.onerror = null; if (my.readyState === 1) ghosts.push(Date.now()); try { my.close(); } catch { /* gone */ } closed?.({ code: 0 }); checkStopped(); };
    if (typeof ws === 'string') opening.started(my, drop);
    const token = localStorage.getItem(tokenKey);
    const first = joinMsg(token);   // (its key is made and kept before anything is sent: a reload from here on finds it)
    const join = () => { openAt = Date.now(); if (typeof ws === 'string') opening.opened(my, drop); joinedWithToken = !!token; send(first); };
    my.onopen = join;
    if (my.readyState === 1) join();
    my.onmessage = e => { if (sock !== my) return; opening.heard(); let m; try { m = JSON.parse(e.data); } catch { return; } if (!/"name":\s*""/.test(e.data)) m._named = true; onMessage(m); };
    my.onclose = ev => {
      if (signal.aborted || sock !== my) return;
      opening.stop();
      if (replaced || ev?.code === 4000 && !ownGhost()) { showReplaced(); return; }
      // R3: close code 4001 = the server ended the game (app stop / new game / quit), even if the
      // {"type":"ended"} message itself got lost: same screen, never reconnect
      if (ev?.code === 4001) {
        if (!ended) showEnded({ reason: ev.reason && ev.reason !== 'ended' ? ev.reason : 'The game was ended from the app.' });
        return;
      }
      // R22 gamestart: 4002 = the server cannot send this game to the table (it would fail again on every reconnect)
      if (ev?.code === 4002) {
        if (!ended) showEnded({ reason: ev.reason || 'The game server could not send the game to this screen.' });
        return;
      }
      // R2-12: the game is over (or the server said it ended it): no point reconnecting
      if (ended) return;
      if (gameOver) { overLost(); return; }   // 0.3.3 (hunt): a short network drop on the result screen ended Rematch for good
      if (welcomedAt && Date.now() - welcomedAt > 20000) retry = 0;   // it was a healthy connection: start the backoff over
      welcomedAt = 0;
      scheduleReconnect();
    };
  }
  let failedTries = 0, everWelcomed = false, firstTries = 0;
  function scheduleReconnect() {
    if (reconnectTimer || replaced || ended || signal.aborted) return;
    // QA3 N2: before the first welcome the game server is usually just starting (the app starts the game a moment
    // after /api/game/start answers): retry every 350 ms for ~20 s, quietly, instead of a 1-2-4-8 s backoff
    if (!everWelcomed && firstTries < 60) {
      firstTries++;
      $('.tw-turn-who').textContent = 'Connecting…';
      if (firstTries === 12) checkStopped();
      reconnectTimer = setTimeout(() => { reconnectTimer = 0; connect(); }, 350);
      return;
    }
    const delay = Math.min(gameOver ? 4000 : 15000, 1000 * 2 ** retry);
    retry = Math.min(retry + 1, 6);
    if (!outage && !gameOver) toast('Connection lost, reconnecting…', 'bad');
    outage = true;
    failedTries++;
    if (!gameOver) { $('.tw-turn-who').textContent = 'Reconnecting…'; root.classList.add('tw-offline'); decide.render(); }   // 0.3.3: the board looked live and still counted what you can play
    // R2-12: after a couple of failed tries ask the app server whether the game still exists
    if (failedTries >= 2) checkStopped();
    reconnectTimer = setTimeout(() => { reconnectTimer = 0; connect(); }, delay);
  }
  async function checkStopped() {
    if (isRemote || !location.protocol.startsWith('http')) return;   // R10 online: the host's socket says "ended" itself
    try {
      const r = await fetch('/api/game/status', { cache: 'no-store' });
      if (!r.ok) return;
      const st = await r.json();
      if (signal.aborted || ended) return;
      if (gameOver) { if (st && (st.session === false || st.session == null && st.running === false && st.status !== 'over')) serverGone('The game server closed this game.'); return; }
      // R22 gamestart: a game that failed says why (status "failed" + "error"), never just "The game was stopped."
      if (st && st.running === false) showEnded({ text: wonLine(st.lastResult, ctx.me)
        || st.errorText || (st.error ? `This game stopped because of an error (${st.error}). Please start a new game.` : 'The game was stopped.') });
    } catch { /* the app server is down too: keep trying */ }
  }
  /** R10 online: "Waiting for Bob…" / "Waiting for Bob to reconnect (2:52)…" while another human decides. */
  let waitTimer = 0;
  let withFriends = false;   // 0.3.3: another person plays at this table (only then does the server say who it waits for)
  signal.addEventListener('abort', () => clearInterval(waitTimer));   // R15 live-friends: no timer after the table closes
  function showWaiting(m) {
    let w = root.querySelector('.tw-waiting');
    clearInterval(waitTimer); waitTimer = 0;
    if (!m || !m.name || gameOver) { if (w) w.hidden = true; return; }
    if (!w) { w = el('div', 'tw-waiting'); w.setAttribute('role', 'status'); root.appendChild(w); }
    w.hidden = false;
    if (m.disconnected && typeof m.graceLeft === 'number') {
      let left = m.graceLeft;
      const paint = () => { w.textContent = `Waiting for ${m.name} to reconnect (${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')})…`; };
      paint();
      waitTimer = setInterval(() => { left = Math.max(0, left - 1); paint(); if (!left) { clearInterval(waitTimer); waitTimer = 0; } }, 1000);
    } else {
      // R15 live-friends (M4): count up after 30 s, so a friend who stopped answering is visible; after 2 minutes the
      // host's table says the host can remove them (Play with friends: their seat concedes)
      const t0 = Date.now();
      const paint = () => {
        const s = Math.floor((Date.now() - t0) / 1000);
        w.textContent = s < 30 ? `Waiting for ${m.name}…` : `Waiting for ${m.name}… ${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
          + (s >= 120 && !isRemote ? ' · You can remove an idle player in Play with friends.' : '');
      };
      paint();
      waitTimer = setInterval(paint, 1000);
    }
  }

  const againBtn = () => $('.tw-over .tw-over-again') || $('.tw-over .tw-wagain');
  let lostAt = 0;
  /** 0.3.3: the connection dropped on the result screen: Rematch waits while the table reconnects (up to two minutes). */
  function overLost() {
    lostAt ||= Date.now();
    if (Date.now() - lostAt > 120000) { serverGone('The game server closed this game.'); return; }
    const again = againBtn(), note = $('.tw-over .tw-over-note');
    if (again && !isRemote) { again.disabled = true; again.textContent = 'Reconnecting…'; }
    if (note) note.textContent = 'Connection lost. Reconnecting…';
    scheduleReconnect();
  }
  /** 0.3.3: connected again with the result on the screen. A Rematch pressed as the connection dropped may not have arrived. */
  let backAsk = 0;
  async function overBack() {
    lostAt = 0; retry = 0;
    const note = $('.tw-over .tw-over-note'); if (note) note.textContent = '';
    const again = againBtn();
    if (!again || isRemote) return;
    let st = null; resultPending = true;   // "waiting" may come while we ask: it asks again, and only the newest answer counts
    const n = ++backAsk;
    try { const r = await fetch('/api/game/status', { cache: 'no-store' }); if (r.ok) st = await r.json(); } catch { /* no app server */ }
    if (n !== backAsk || !gameOver || ended || !again.isConnected) return;
    // the rematch is on its way, or the server is still saving this game's result: then it says "waiting" next
    resultPending = !!(st && st.status && st.status !== 'over');
    if (resultPending) { again.textContent = 'Starting…'; return; }
    again.disabled = false; again.textContent = 'Rematch';
  }
  /**
   * 0.3.3 (J-18): the server sends the result again to a page that comes back after the end: true = it is this one, already
   * on the screen (the result would be built again: its sound, "View board", a Rematch already pressed). The result of
   * another game, one that was played while the page was away, is shown.
   */
  let shownResult = '';
  function resultAgain(m) {
    const key = JSON.stringify([m.winner || '', m.winners || [], !!m.draw, m.turns ?? 0, m.durationMs ?? 0, (m.eliminated || []).map(e => [e.player, e.turn])]);
    if (gameOver && key === shownResult) return true;
    if (gameOver) newGameReset();   // another game's result: nothing of the last game stays (its life chart, biggest hits, log)
    shownResult = key;
    return false;
  }
  /**
   * 0.3.3 (hunt): the page was reloaded (or opened again) on a finished game whose table is still there: the server only says
   * who you are and the last state, so the table looked like a game that never goes on. Show the result, Rematch included.
   */
  /** 0.3.3 (G-4): a Room put into play with both doors locked has no name: it is called "Room" everywhere the page prints one
   *  (its picture is found by both halves, images.js). Other empty names stay as they are. */
  const roomIds = new Set();
  function nameRooms(m) {
    if (!m || m._named) return;
    const later = [];
    const walk = o => {
      if (!o || typeof o !== 'object') return;
      if (Array.isArray(o)) { o.forEach(walk); return; }
      if (o.name === '') {
        if (Array.isArray(o.lockedDoors) && o.lockedDoors.length || (o.subtypes || []).includes('Room')) {
          o.name = 'Room'; roomIds.add(o.id);
          const n = (o.lockedDoors || []).map(x => x && x.name).filter(Boolean);
          o.picName = n.length === 2 ? n.join(' // ') : '';
        } else later.push(o);
      }
      for (const k in o) if (o[k] && typeof o[k] === 'object') walk(o[k]);
      if (o.card?.name === 'Room' && /^\s*(?:\(|$)/.test(o.label ?? '-')) o.label = `Room ${o.label}`.trim();
    };
    walk(m);
    for (const o of later) if (roomIds.has(o.id) || roomIds.has(o.card)) o.name = 'Room';   // (a short mention of it: attached to, an event)
  }
  async function overOnArrival() {
    if (isRemote || typeof ws !== 'string' || !location.protocol.startsWith('http')) return;
    const s = sock, off = () => signal.aborted || s !== sock || gameOver || ended || ctx.decision || !ctx.state;
    let st = null;
    // 0.3.3 (hunt): one lost answer and the result never showed: four tries (the pace of common/api.js askAgainIn)
    for (const wait of [0, 2000, 4000, 8000]) {
      if (wait) await new Promise(r => setTimeout(r, wait));
      if (off()) return;
      try { const r = await fetch('/api/game/status', { cache: 'no-store' }); if (r.ok) { st = await r.json(); break; } } catch { /* asked again */ }
    }
    if (!st || !st.over || !st.lastResult || off()) return;
    onMessage({ ...st.lastResult, type: 'gameOver', state: st.lastResult.state || ctx.state });
  }

  /** After game over the socket closed: the result stays, but Rematch cannot work any more. */
  function serverGone(text) {
    ended = true;
    clearTimeout(reconnectTimer); reconnectTimer = 0;
    const again = againBtn();
    if (again) { again.disabled = true; again.textContent = 'Game closed'; again.title = text; }
    const note = $('.tw-over .tw-over-note');
    if (note) note.textContent = text + ' Start a new game from Home.';
  }
  /** R2-12: {"type":"ended"} from the server, or a stopped game found after reconnect attempts. */
  function showEnded(m = {}) {
    if (gameOver) { serverGone(m.text || m.reason || 'The game was ended on the server.'); return; }   // R15 live-friends: the server sends "reason" (e.g. "The host closed the room.")
    ended = true; dropConcede(); joinKey.done();
    clearTimeout(reconnectTimer); reconnectTimer = 0;
    ctx.decision = null; dialogs.close(); arrows.stopAim(); inspect.hide(); decide.render();
    root.classList.add('tw-gameover'); root.classList.remove('tw-myturn');
    $('.tw-turn-who').textContent = 'Game ended';
    $('.tw-b-concede').disabled = true;
    const over = $('.tw-over');
    over.classList.remove('tw-peek');
    const why = m.text || m.reason || 'The game was stopped.';
    over.innerHTML = `<div class="tw-over-box tw-ended">
      <div class="tw-over-icon">${icon('flag')}</div>
      <h2>This game has ended</h2>
      <p class="tw-dim">${esc(why)}</p>
      <div class="tw-over-btns"><button class="tw-btn tw-over-board">${icon('eye')} View board</button><button class="tw-btn tw-over-exit">${icon('exit')} Home</button><button class="tw-primary-btn tw-ready tw-over-new">New game</button></div>
    </div>`;
    over.hidden = false;
    over.querySelector('.tw-over-exit').onclick = () => exit();
    over.querySelector('.tw-over-new').onclick = () => { exit(); setTimeout(() => { if (location.hash.startsWith('#/home') || !location.hash) location.hash = '#/play'; }, 50); };
    over.querySelector('.tw-over-board').onclick = () => {
      const peek = over.classList.toggle('tw-peek');
      over.querySelector('.tw-over-board').innerHTML = peek ? `${icon('eye')} Show message` : `${icon('eye')} View board`;
    };
    focusOver();   // 0.3.3: as on the result screen: an Esc or Space still meant for the game doesn't leave it unseen
  }
  function showReplaced(text) {
    replaced = true;
    dropConcede();   // (that window plays on: this one must not concede later)
    clearTimeout(reconnectTimer); reconnectTimer = 0;
    const box = $('.tw-replaced');
    if (text) box.querySelector('p').textContent = text + ' Only one window can hold your seat; the game keeps going there.';
    box.hidden = false;
    dialogs.close(); inspect.hide(); arrows.stopAim();
    setTimeout(() => box.querySelector('.tw-playhere')?.focus(), 30);
  }
  $('.tw-playhere').onclick = () => {
    replaced = false; retry = 0; outage = false;
    $('.tw-replaced').hidden = true;
    toast('Taking the seat back…');
    if (typeof ws === 'string') connect();
    else send(joinMsg(localStorage.getItem(tokenKey)));
  };
  const online = () => !!sock && sock.readyState === 1;
  function send(obj) {
    // QA4 A1: every answer (a reply carries the decision's seq) restarts the lost-decision watchdog's clock
    if (obj && obj.seq != null && obj.type == null) { lastAnswerAt = Date.now(); waitsSince = 0; if (stalledShown) stalledShown = false; }
    if (online()) sock.send(JSON.stringify(obj));
  }
  function lookup(name) {
    return new Promise(res => {
      const ref = lookupRef++;
      lookups.set(ref, res);
      send({ type: 'lookup', name, ref });
      setTimeout(() => { if (lookups.delete(ref)) res(null); }, 6000);
    });
  }

  // ---------------------------------------------------------------- decision watchdog (QA3 N1)
  // A decision must never get lost. If the state says the game waits for us (we hold priority, or we are the
  // defender in the declare-blockers step) and no question is on screen, or nothing at all arrived for 15 s while
  // our seat could be asked, the table sends {"type":"resend"} (the server re-sends the open decision, if any),
  // at most every 10 s. Also when the window becomes visible again and after a reconnect. With nothing back for
  // 45 s it reconnects (a rejoin makes the server re-send the open decision too).
  // QA4 A1: the clock runs from the later of the last server message and the client's last answer, so the
  // banner never flashes right after you answer a question you thought about for a while. A resend needs the
  // "the game should be asking me" state to hold for 10 s after your last answer (and 10 s of silence); the
  // "Still waiting" banner needs 20 s of silence AND 20 s since your last answer.
  let lastMsgAt = Date.now(), lastResendAt = 0, resendSilentUntil = 0, stalledShown = false;
  let lastAnswerAt = 0, waitsSince = 0;
  const quietFor = () => Date.now() - Math.max(lastMsgAt, lastAnswerAt);
  // 0.3.3 (J-38): silence alone is no dead line: after sleep, or in a window hidden for minutes, the clock jumps. Only a question for a resend that stays unanswered is
  const unanswered = now => lastResendAt > lastMsgAt && now - lastResendAt > 4000;
  ctx.stalledFor = () => (ctx.decision || !ctx.state || gameOver || ended || ctx.paused || Date.now() - lastAnswerAt < 20000) ? 0 : quietFor();   // R19 pause: a paused game is quiet on purpose
  ctx.lastAnswerAt = () => lastAnswerAt;
  function seatMayBeAsked() {
    const s = ctx.state;
    if (!s || gameOver || ended || replaced || ctx.isOut() || ctx.watching) return false;   // R18 watch: never asked
    if (!sock || sock.readyState !== 1 || !ctx.me) return false;
    return true;
  }
  function stateWaitsForMe() {
    const s = ctx.state; if (!s) return false;
    if (s.priorityPlayer === ctx.me) return true;
    if (s.phase === 'COMBAT_DECLARE_BLOCKERS' && (s.combat || []).some(c => c.attacking === ctx.me && !(c.blockedBy || []).length)) return true;
    return false;
  }
  function resync(force) {
    if (!seatMayBeAsked() && !force) return false;
    const now = Date.now();
    if (!force && now - lastResendAt < 10000) return false;
    lastResendAt = now;
    resendSilentUntil = now + 3000;            // a server without "resend" answers with an error: keep it quiet
    send({ type: 'resend' });
    if (force && typeof ws === 'string' && now - lastMsgAt > 8000) {   // the button: also reconnect if the line is dead
      toast('Reconnecting to the game…');
      connect();
    } else if (force) toast('Asked the server for the open question again');
    return true;
  }
  ctx.resync = resync;
  ctx.stateWaitsForMe = stateWaitsForMe;
  const watchdog = setInterval(() => {
    // R19 pause: a paused game is quiet on purpose: no resend, no "Still waiting", no reconnect counts that time
    if (ctx.paused) lastMsgAt = Date.now();
    if (!ctx.state && !gameOver && !ended && !replaced && !ctx.paused && $('.tw-turn-who').textContent !== 'Could not join') {
      const t = longWait({ ms: Date.now() - pageAt, seated: !!ctx.me, open: sock?.readyState === 1 && Date.now() - openAt > 10000, mayRejoin: mayRejoin() });
      if (t && $('.tw-prompt').textContent !== t) $('.tw-prompt').innerHTML = `<span class="tw-ptext tw-longwait">${esc(t)}</span>`;   // (the first board or question draws over it)
    }
    // 0.3.3 (J-38): seated, and no first board: a big game may take its time to start, so ask first (a server that is there
    // answers), and take the seat again (with its token) only when nothing at all came for 45 s
    if (!ctx.state && ctx.me && sock?.readyState === 1 && !gameOver && !ended && !replaced && typeof ws === 'string') {
      const now = Date.now(), quiet = now - lastMsgAt;
      if (quiet > 45000 && unanswered(now)) { lastMsgAt = now; connect(); }
      else if (quiet >= 15000 && now - lastResendAt >= 10000) { lastResendAt = now; resendSilentUntil = now + 3000; send({ type: 'resend' }); }
      return;
    }
    if (!seatMayBeAsked() || ctx.decision || dialogs.current || ctx.paused) { waitsSince = 0; if (stalledShown) { stalledShown = false; decide.render(); } return; }
    const now = Date.now(), quiet = quietFor(), sinceAnswer = now - lastAnswerAt;
    // "should be asked" must hold continuously; its clock never starts before your last answer
    if (stateWaitsForMe()) { if (!waitsSince) waitsSince = now; } else waitsSince = 0;
    const waitedFor = waitsSince ? now - Math.max(waitsSince, lastAnswerAt) : 0;
    // 0.3.3 (J-38): before the next question for a resend: that one is due every 10 s, and this waited for 9 s without one, so it never came
    if (quiet > 45000 && unanswered(now) && typeof ws === 'string') { lastMsgAt = now - 20000; connect(); return; }
    if (sinceAnswer >= 10000 && quiet >= 10000 && (waitedFor >= 10000 || quiet > 15000)) resync(false);
    if (quiet > 20000 && sinceAnswer > 20000 && !stalledShown) { stalledShown = true; decide.render(); }
  }, 2000);
  signal.addEventListener('abort', () => clearInterval(watchdog));
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden' && androidApp) pace.pauseForBackground();   // R21 android: backgrounded = paused (plan 3.10)
    if (document.visibilityState !== 'visible' || ctx.decision) return;
    if (Date.now() - lastResendAt > 2000 && Date.now() - lastAnswerAt > 10000) quietResend();
  }, { signal });
  /** A resend outside the 10 s limit (window visible again, after a reconnect). */
  function quietResend() {
    if (ctx.decision || !seatMayBeAsked()) return;
    lastResendAt = Date.now(); resendSilentUntil = Date.now() + 3000;
    send({ type: 'resend' });
  }

  function onMessage(m) {
    unpackStack(m.state);   // 0.3.3 (A-143): before anything reads the stack
    nameRooms(m);
    // 2026-12-18 perf: an autoPassed / watch / pause message that comes while updates wait for their frame waits with them
    // (handled right after the update it followed: sideMessage), instead of drawing the queue at once (~300 autoPassed a
    // game each forced a full draw, outside the frame). Everything else still draws what is queued first: order kept.
    let side = false;
    if (m.type !== 'card' && m.type !== 'update' && upQ.length) {
      if (SIDE[m.type]) { const u = upQ[upQ.length - 1]; let a = sidesOf.get(u); if (!a) sidesOf.set(u, a = []); a.push(m); side = true; }
      else flushUpdates(true);   // R15 table-visual: order kept
    }
    if (m.type !== 'card') {
      lastMsgAt = Date.now();
      if (stalledShown && m.type !== 'error') { stalledShown = false; queueMicrotask(() => decide.render()); }
    }
    if (side) return;
    if (SIDE[m.type]) { sideMessage(m); return; }
    switch (m.type) {
      case 'welcome':
        welcomedAt = Date.now(); failedTries = 0; everWelcomed = true; firstTries = 0;
        localStorage.setItem(tokenKey, m.token); joinKey.done();
        ctx.me = m.name;
        if (!sameGame(m, localStorage.getItem(yieldKey))) forgetYields();   // 0.3.3 (A-72)
        localStorage.setItem(yieldKey, m.token);
        send({ type: 'settings', smartStops: { packStack: true } });   // 0.3.3 (A-143): this page reads a short stack; asked again at every join (and with every answer, decide.js)
        if (!ctx.state) $('.tw-turn-who').textContent = 'Shuffling…';
        pace.onWelcome(m);   // R19 pause: paused right now? (before the state, which may be older)
        seatToken = m.token;
        if (concedeLater && concedeLater.token !== m.token) dropConcede(true);
        else if (concedeLater) { concedeLater.ok = false; pace.release(); }   // (a held game never asks: the concession would wait for Play)
        if (!concedeLater) gameAt = 0;   // (read again at the next question: it may be another game now)
        root.classList.remove('tw-offline');
        if (gameOver) { outage = false; overBack(); break; }   // 0.3.3: the result stays on the screen; the next game's first message starts it
        if (m.state) { restoreLog(m.state); applyState(m.state); if ((m.state.turn || 0) > 0) completeLog().then(overOnArrival); }
        // R2-25: plain start-of-game copy
        toast(m.rejoined || outage ? 'Reconnected' : `Shuffling… you're seat ${m.seat || 1}`);
        if ((m.rejoined || outage) && !ctx.decision) setTimeout(quietResend, 1200);
        outage = false;
        if (ctx.state) renderTop(ctx.state);
        break;
      case 'replaced':
        if (ownGhost()) { connect(); break; }
        showReplaced(m.text);
        break;
      case 'update':
        if (gameOver && m.event !== 'GameOutcome' && m.event !== 'PlayerEliminated') newGameReset();
        if (m.state && !ctx.state) restoreLog(m.state);
        queueUpdate(m);   // R15 table-visual: drawn (and logged, logOf) at the next frame, with the updates that came with it
        break;
      case 'decision':
        if (gameOver) newGameReset();
        if (m.state && !ctx.state) restoreLog(m.state);
        logQuestion(m);
        // QA3 N1: the question on screen, sent again (resend / rejoin): keep it as it is (a half-made choice stays)
        if (ctx.decision && ctx.decision.seq === m.seq && ctx.decision.kind === m.kind && !m.lastError) {
          if (m.state) { incoming = m; applyState(m.state); incoming = null; }
          break;
        }
        tidyDecision(m);                  // 0.3.3: Forge's wording in ours (read ahead, counter types, "up to")
        peekEnds(m);                      // R29: a board shown for a moment goes back once its question is over
        incoming = m;                     // so the layout knows a payment is going on while the state lands
        if (m.state) applyState(m.state);
        incoming = null;
        if (typeof m.autoPassed === 'number') ctx.metrics.autoPassed = m.autoPassed;
        if (concedeLater && lateConcede(m)) break;   // 0.3.3 (hunt): conceded while the connection was down
        lastSeq = Math.max(lastSeq, Number(m.seq) || 0);
        if (!gameAt) noteGame();
        ctx.decision = m;
        ctx.decisionAt = performance.now();   // 0.3.3: see decide.js primary() (one press never answers two questions)
        if (!decide.autoAnswer(m)) {
          ctx.metrics.asked++; awayReport(); clearTheView(m); decide.render(); updateDock(); rowGuide.asked(m); inspect.refreshPin(); captionOnDecision(); sayQuestion(m);
          sfx.decision(m);   // R6 audio: soft cue when the table stops for you
          if (ctx.decision === m) decide.replayQueued();      // R2-14: a click or Space from the gap before it
        }
        renderMetrics();
        break;
      case 'error':
        if (joinedWithToken && !ctx.me) {           // stale token (a new server): join as a new player
          localStorage.removeItem(tokenKey); joinedWithToken = false; send(joinMsg('')); opening.again();
          break;
        }
        if (gameOver && !isRemote) {   // 0.3.3: a rematch the server refused (a rival's deck is gone): say why, and let the player go on
          const again = againBtn(), note = $('.tw-over .tw-over-note');
          if (again && /Starting/.test(again.textContent)) { again.disabled = false; again.textContent = 'Rematch'; if (note) note.textContent = capFirst(m.error || m.text || ''); again.focus({ preventScroll: true }); toast(capFirst(m.error || m.text || 'Error'), 'bad'); break; }
        }
        if (Date.now() < resendSilentUntil && /resend|unknown|reply needs|no open|not expected/i.test(String(m.error || m.text || ''))) break;
        toast(capFirst(m.error || m.text || 'Error'), 'bad');   // R6 QA: server socket errors start lower-case
        if (!ctx.me) { $('.tw-turn-who').textContent = 'Could not join'; $('.tw-prompt').innerHTML = `<span class="tw-why">Not seated</span><span class="tw-ptext tw-longwait">${esc(capFirst(m.error || m.text || ''))}</span>`; }
        break;
      case 'autoDecided': toast(`Forge answered for you: ${m.decision}`); break;
      // R2-10: never the raw server string ("client conceded")
      case 'concede': { const was = conceded; conceded = true; if (concedeLater) noteOutTurn(concedeLater.turn); if (!was) toast('You conceded'); decide.render(); updateOut(); break; }
      // 0.3.3 (SG-1): Shahrazad's game inside the game is over: whoever lost or conceded that one plays on in the real one
      case 'subgameOver': {
        inAgain();
        if (m.text) { addLog([{ text: m.text, hidden: true }], ctx.state); toast(m.text, '', 5000); pushFeed(m.text); }
        break;   // (no updateOut: the board on screen is still the subgame's, the next one says it)
      }
      case 'gameOver': if (resultAgain(m)) break; if (sandbox.gameOver(m, newGameReset)) break; showGameOver(m); watch.gameOver(m, $('.tw-over')); addWatchSaveLog(); break;   // R18 watch: its own results   // R10 goldfish: Reset = next game
      case 'sandbox': sandbox.onReply(m); break;         // R10 goldfish: a practice tool's answer
      case 'ended': showEnded(m); break;                 // R2-12: the server stopped the game
      case 'waitingFor': withFriends = true; showWaiting(m); break;          // R10 online: another human is deciding (or reconnecting)
      case 'chat': if (m.text) { addLog([{ text: `${m.from || 'Friend'}: ${m.text}`, hidden: true }], ctx.state); toast(`${m.from || 'Friend'}: ${m.text}`); } break;
      case 'notice': showNotice(m); break;               // a targeted spell you could not answer (server, Dec 10)
      // R19 rules (#11): a calm note only you get ("Timely Ward is on top of your library: you'll draw it next turn")
      case 'info': if (m.text) ctx.tell(m.text); break;
      // soak B7 (0.2.4 audit): Forge's own notes ("Carol picked You", die rolls, votes, error dialogs): log + feed, no toast
      case 'message': if (m.text) { addLog([{ text: m.text, hidden: true }], ctx.state); pushFeed(m.text); } break;
      case 'reveal': showReveal(m); break;               // R3: cards shown to you that need no answer
      case 'waiting': waitingNewGame = true; if (!gameOver) overOnArrival(); else if (resultPending) overBack(); break;   // 0.3.3: the result is saved now: a page that came in just before it shows it, or offers Rematch again
      // the answer to {"type":"resend"} when nothing is open for this seat: the game is simply busy elsewhere
      case 'noDecision': break;
      case 'card': { const r = lookups.get(m.ref); if (r) { lookups.delete(m.ref); r(m); } break; }
      // R26 loops: a loop repeating for you on the server (counter + Stop in the dock), or why it stopped (a quiet log line)
      case 'loop': decide.onLoop(m); if (!m.running && m.reason) addLog([{ text: `${m.source}: repeated ${m.done}× (${m.reason})`, quiet: true }], ctx.state); break;
    }
  }

  /**
   * 0.3.3 (split B #67): a question that arrived while a graveyard, exile or a whole board was open stayed hidden behind it
   * and the game looked frozen: the viewer closes, and so does the settings drawer, which covered the right third of a
   * question window. (A plain "your priority" stop leaves both: nothing waits behind them that needs reading.) The hover
   * preview goes too: the card under a still mouse kept covering what you aim at.
   */
  function clearTheView(d) {
    if (d.kind === 'priority') return;
    inspect.hide();
    if (inspect.viewing) closeBoard();
    if (!['target', 'attack', 'block', 'payMana'].includes(d.kind)) $('.tw-settings').hidden = true;
  }

  /** 0.3.3 (A-72): "Always let X resolve" ends with the game (the server counts it so too). */
  function forgetYields() {
    if (!ctx.settings.stops.yieldTo.length) return;
    ctx.settings.stops.yieldTo.length = 0;
    ctx.saveSettings();
    if (!$('.tw-settings').hidden) renderSettings();
  }

  /** A new game at the same table (Rematch): forget every per-game thing (QA #3, #8). */
  function newGameReset() {
    pageAt = Date.now();   // 0.3.3 (J-38): "longer than usual" counts from here
    gameOver = false; waitingNewGame = false; resultPending = false; ctx.gameIsOver = false; idleSaid = 0;
    pace.gameOver(false);   // R19 pause: a rematch starts playing
    forgetYields();
    const over = $('.tw-over');
    over.hidden = true; over.classList.remove('tw-peek'); over.innerHTML = '';
    root.classList.remove('tw-gameover', 'tw-out-me', 'tw-myturn');
    ctx.decision = null; incoming = null;
    decide.reset(); dialogs.close(); arrows.stopAim(); inspect.hide(); inspect.closePin(); inspect.closeZone();
    ctx.hideCasting();
    for (const e of cards.cardEls.values()) e.remove();
    for (const e of phasedEls.values()) e.remove(); phasedEls.clear();
    cards.cardEls.clear(); stackEls.clear(); expanded.clear(); aimSplit = null;
    pileMembers = new Map(); pileRep = new Map();
    root.querySelectorAll('.tw-opp').forEach(x => x.remove());
    $('.tw-me').innerHTML = '';                       // rebuilt (command zone included) by renderMe
    root.querySelectorAll('.tw-myfield .tw-row').forEach(r => r.replaceChildren());
    $('.tw-hand').replaceChildren(); $('.tw-stack-list').replaceChildren(); $('.tw-pz-cards').replaceChildren(); pzTurn = null;   // R11 tray
    $('.tw-banner').hidden = true;
    try { sessionStorage.removeItem(outKey()); } catch { /* ignore */ }   // R6 QA: a rematch showed the last game's "turn 38"
    ctx.state = null; ctx.prevState = null; ctx.lastSource = null; ctx.lastSourceCard = null; ctx.mulligans = 0; oppShare = 0;
    conceded = false; outShown = false; outTurn = 0; endTurnRun = null; ended = false; lastSeq = 0; gameAt = 0; dropConcede();
    ctx.bottomed = null; ctx.mullAfterBottom = null;
    feed.length = 0; feedUnread = 0; awayBase = null; veiled.clear(); hits.length = 0; diedIds.clear(); renderFeed(); $('.tw-away').hidden = true;
    $('.tw-outbar').hidden = true; $('.tw-ask').hidden = true;
    revealQueue.length = 0; nextReveal();
    capUnglow(); clearTimeout(capFadeT); clearTimeout(capSafeT); $('.tw-ticker').hidden = true; root.classList.remove('tw-tk-on'); midCap.clear(); capStack.clear(); capLeft = [];   // R9
    Object.assign(ctx.metrics, { clicks: 0, actions: 0, asked: 0, autoAnswered: 0, autoPassed: 0, started: Date.now() });
    clearLog();
    recap.reset();   // R10
    sandbox.reset();   // R10 goldfish
    $('.tw-turn-who').textContent = 'Game starting…'; $('.tw-turn-num').textContent = '';
  }

  // R15 table-visual (perf trial, perf.md P1/P2): the server sends a burst of 2-4 updates at once, each carrying the SAME
  // state (Decider.flushPendingLocked), and each used to re-render the whole table. Updates that arrive within one
  // animation frame with an identical state are now drawn once; every update's own event still captions, logs,
  // animates and counts exactly as before (the 2nd and later see "no change since the last state", as they did), and
  // the burst shares one sound. Different states are still drawn one by one, in order. An update without a state (a
  // server that attaches the state to the last message of a burst only) joins the next state, waiting at most 250 ms;
  // then its event is shown against the board as it is. Anything that is not an update (a decision, game over, ...)
  // first draws what is queued, so the order never changes. A hidden window draws at once (no frames come then).
  // Measured (R15 review, docs/QA-R14/review-table-visual.md): bigboard, bursts of 4: 132 -> 43-47 ms per burst at full
  // speed, 582 -> 66-258 ms at 4x CPU throttle; the 438-card board is unchanged (its 3.6 MB messages parse between frames).
  let upQ = [], upRaf = 0, upTimer = 0;
  // 2026-12-18 perf: messages that may wait in the queue behind the update they followed (onMessage). 2 = it also ends
  // that update's draw group (a pause: a later state of the same burst is drawn again after it, as before).
  const SIDE = { autoPassed: 1, watch: 1, pause: 2 };
  const sidesOf = new WeakMap();   // queued update -> the side messages that came right after it, in order
  function runSides(u) {
    const a = sidesOf.get(u);
    if (!a) return;
    sidesOf.delete(u);
    for (const m of a) sideMessage(m);
  }
  function sideMessage(m) {
    switch (m.type) {
      // R6 QA: optional server message: why the table passed priority for you (deduplicated per turn, step and reason)
      case 'autoPassed':
        // R17 mana: a quiet line like "Auto-passed: …" (the log showed it as a tag: "Nothing to play   turn passed")
        if (m.idle && m.reason) { addLog([{ text: m.reason, quiet: true }], ctx.state, m.turn); toast(ctx.phone?.active && /turn passed/i.test(m.reason) ? (idleSaid++ ? `Turn ${m.turn ?? ctx.state?.turn ?? ''}: nothing more to play, turn passed` : `Turn ${m.turn ?? ctx.state?.turn ?? ''}: nothing more to play, turn passed (Settings can stop this)`) : m.reason, '', 2200); break; }   // R30 (M8): short, one line; the settings hint once a game   // R14 engine: "Nothing to play: turn passed"; R29 (m8): on a phone it says which turn, and stays long enough to read
        if (m.reason) addLog([{ text: `Auto-passed: ${m.reason}`, quiet: true }], ctx.state, m.turn); break;   // R15 final-table: its own turn
      case 'watch': watch.onMessage(m); break;   // R18 watch: what the watched AI decided
      case 'pause': pace.onMessage(m); break;    // R19 pause: the host paused / played (every seat)
    }
  }
  function queueUpdate(m) {
    upQ.push(m);
    if (document.visibilityState === 'hidden') { flushUpdates(true); return; }
    if (!upRaf) upRaf = requestAnimationFrame(() => { upRaf = 0; flushUpdates(false); });
    if (!upTimer) upTimer = setTimeout(() => { upTimer = 0; flushUpdates(true); }, 250);
  }
  function flushUpdates(force) {
    if (!upQ.length || signal.aborted) return;
    if (!force && !upQ.some(u => u.state)) return;   // its state is on a later message of the burst (the timer caps the wait)
    if (upRaf) { cancelAnimationFrame(upRaf); upRaf = 0; }
    if (upTimer) { clearTimeout(upTimer); upTimer = 0; }
    const q = upQ; upQ = [];
    const groups = [];
    let cur = { evs: [], state: null };
    for (const u of q) {
      if (cur.state && (!u.state || !sameJson(cur.state, u.state))) { groups.push(cur); cur = { evs: [], state: null }; }
      cur.evs.push(u);
      if (u.state) cur.state = u.state;
      if (sidesOf.get(u)?.some(x => SIDE[x.type] === 2)) { groups.push(cur); cur = { evs: [], state: null }; }
    }
    groups.push(cur);
    for (const g of groups) {
      if (g.state) { const last = g.evs[g.evs.length - 1]; logOf(g.evs[0]); applyState(g.state, last, g.evs.slice(0, -1)); runSides(last); }   // later logs (and the earlier updates' side messages): applyState
      else for (const u of g.evs) { logOf(u); if (ctx.state && !gameOver) { feedEvent(u); animateEvent(u); caption(u); } runSides(u); }
    }
  }
  /** An update's own log lines, in the order they always came: before what its state shows ("Lost: …"). */
  function logOf(u) { if (u.log) addLog(u.event === 'SpellAbilityCast' && u.state ? withTargets(u.log, u) : u.log, u.state, u.turn); }   // R15 final-table: u.turn
  /** Deep equality of two parsed JSON values (stops at the first difference). */
  function sameJson(a, b) {
    if (a === b) return true;
    if (typeof a !== 'object' || typeof b !== 'object' || !a || !b) return false;
    if (Array.isArray(a)) {
      if (!Array.isArray(b) || a.length !== b.length) return false;
      for (let i = 0; i < a.length; i++) if (!sameJson(a[i], b[i])) return false;
      return true;
    }
    const ka = Object.keys(a);
    if (ka.length !== Object.keys(b).length) return false;
    for (const k of ka) if (!sameJson(a[k], b[k])) return false;
    return true;
  }

  /**
   * R19 finish (#3): a permanent spell that has resolved is not shown on the stack any more. The server sends the
   * "SpellResolved" state (and an opponent's short resolve beat) before Forge takes the item off the stack, while its card
   * is already on the battlefield: the stack item showed the permanent's P/T and summoning-sick chip for ~1.5 s (it is
   * the same card element). Done means gone, as for everything else (owner #13).
   */
  function dropResolved(s) {
    if (!s?.stack?.length) return;
    const onBf = new Set();
    for (const p of s.players || []) for (const c of p.battlefield || []) { onBf.add(c.id); for (const a of c.attachments || []) if (a?.id != null) onBf.add(a.id); }
    if (s.stack.some(it => it.spell && it.source?.id != null && onBf.has(it.source.id))) s.stack = s.stack.filter(it => !(it.spell && it.source?.id != null && onBf.has(it.source.id)));
  }

  // ------------------------------------------------------------------ state -> screen
  function applyState(s, update, earlier = []) {
    if (!s) return;
    if (gameOver && update?.event !== 'GameOutcome' && update?.event !== 'PlayerEliminated') { /* keep the final board */ }
    dropResolved(s);   // R19 finish (#3)
    ctx.prevState = ctx.state; ctx.state = s; ctx.me = s.you || ctx.me; veil(veiled, s);
    if (ctx.prevState && (ctx.prevState.subgame || 0) !== (s.subgame || 0)) {
      inAgain();   // 0.3.3 (SG-1): also when "subgameOver" was missed, the connection was down
      awayBase = null; ctx.prevState = null;   // another game's board: nothing on it is lost or gained against the one before ("You lost 3 permanents")
    }
    // turned face down on your side (Ixidron), then stolen: it was face down when you had it
    if (awayBase) for (const c of ctx.player(ctx.me)?.battlefield || []) if (c.faceDown) { const b = awayBase.bf.find(x => x.id === c.id); if (b) b.faceDown = true; }
    watch.onState(s);   // R18 watch
    pace.onState(s);    // R19 pause
    rememberCards(s);
    // R10: life chart samples. R15 final-table (acceptance F3): a batch's state can already be the next turn's; its life
    // totals are filed under the turn of the batch's last life change (updates carry "turn")
    if (!gameOver) recap.record(s, update ? [...earlier, update].reduce((t, u) => /Damage|Li(fe|ves)/.test(u.event || '') && u.turn ? u.turn : t, undefined) : undefined);
    const evs = update ? [...earlier, update] : [];                      // R15 table-visual: a coalesced burst's updates
    for (const u of evs) {
      if (u.event === 'DamageDealt' && !gameOver) recap.damage(u, s);    // R10: biggest hits
      // 0.3.3: another player took something back: said without what it was (it may be a face-down card), the name only if it is sent
      if (u.event === 'TakenBack') addLog([{ text: u.player && typeof u.player === 'string' ? `${u.player} took back their last action.` : 'The last action was taken back.', quiet: true }], s, u.turn);
      if (u.event === 'Undo') {                                          // R10: Undo for misclicks (server took it back)
        toast(u.undone ? `Undone: ${u.undone}` : 'Undone');
        addLog([{ text: `Undo: ${u.undone || 'your last action'} was taken back`, quiet: true }], s, u.turn);
      }
    }
    const old = anim.snapshot(cards.cardEls);
    const departed = new Map([...cards.cardEls].filter(([, e]) => e.isConnected).map(([id, e]) => [id, e]));
    render();
    // R19 finish (#4): a card that just went on the stack is not slid in from the hand / the caster's seat: the stack list
    // clips what is outside it (overflow), so the thumbnail looked empty for the whole slide and the arrow started from a
    // blank edge. It shows in place at once (a new one fades in, anim.flip; one moving inside the list still slides).
    const sl = $('.tw-stack-list'), L = sl.getBoundingClientRect();
    for (const e of sl.querySelectorAll(':scope > .tw-sitem > .tw-card')) {
      const id = Number(e.dataset.cid), r = old.get(id);
      if (r && (r.left + r.width / 2 < L.left || r.left + r.width / 2 > L.right || r.top + r.height / 2 < L.top || r.top + r.height / 2 > L.bottom)) old.delete(id);
    }
    rowGuide.draw();
    sandbox.state(s, update);   // R10 goldfish: practice chip + tools (nothing in normal games)
    houseChip(s);   // 2026-12-17: "House rules: banned cards allowed" (only in such games)
    // cards that left the table: fly to where they went
    for (const [id, e] of departed) {
      if (e.isConnected || pileRep.has(id)) continue;
      const dest = destinationOf(id);
      if (!dest.keep) cards.cardEls.delete(id);
      anim.ghost(e, old.get(id), dest.rect, dest.rect ? 'fly' : 'fade');
    }
    anim.flip(cards.cardEls, old, entryHints(old));
    // R19 commander (owner #14): no burst where a resolved stack item was (a gold pop in empty space when the stack panel
    // was covered); ordinary cards just leave the stack. A commander being cast gets the entrance instead:
    if (!gameOver) cmdFx.state(s);
    lifeChanges();
    sfx.state(evs.length > 1 ? evs : update);   // R6 audio: sounds from the state diff + server event(s); still one per state
    // 2026-12-18 (QA F12): life lines go under the turn the damage happened in (a batch's state can be the next turn's)
    lifeTurn = evs.reduce((t, u) => /Damage|Li(fe|ves)/.test(u.event || '') && u.turn ? u.turn : t, undefined);
    trackLosses();
    lifeTurn = undefined;
    // R9: caption. R15 table-visual: each update of a burst, the 2nd and later against "no change since the last state"
    // (as when each was drawn on its own: the same state twice)
    evs.forEach((u, i) => { if (i >= 1) { ctx.prevState = s; logOf(u); } feedEvent(u); animateEvent(u); caption(u); if (i < evs.length - 1) runSides(u); });   // 2026-12-18 perf: an autoPassed / watch line that came between two updates of the burst
    updateOut();
    decide.render();
    updateDock();
    // R19 combat (owner #13: "the arrow lingers ~2 s after the damage"): the line of a target you just picked (arrows.settle)
    // goes as soon as the spell is on the stack (the stack's own line takes over) or is done, not up to 2.5 s later
    if (evs.some(u => u.event === 'SpellAbilityCast' || u.event === 'SpellResolved' || u.event === 'DamageDealt')) arrows.clearSettled();
    arrows.follow(anim.instant() ? 30 : 480);
  }

  // ---------------------------------------------------------------- out of the game (QA #7) and concede (QA #4)
  // R2-10: the notice lives in the action panel (decide.js renders it with a Leave button); nothing floats over
  // the opponents' names any more.
  let conceded = false, outShown = false, outTurn = 0;
  // 0.3.3 (hunt): conceding while the connection was down was never sent: the table said you were out while the game went on
  // and passed your turns. The concession is kept and answers the first question after the reconnect (the server only
  // reads one at a question anyway); you are out once the server says so. It is only for the game it was pressed in: same
  // seat token, and the game this computer's server is playing began when that one did (another window of this seat may
  // have started a rematch). A friend's table can't ask that: there the question must not be a new game's first one (each
  // game counts them from 1): a later one than the last seen, or the same one with the same hand.
  let concedeLater = null, lastSeq = 0, seatToken = null;   // {token, at, seq, turn, hand, ok, held, asking, sent: {seq, at}}
  let gameAt = 0;   // when the game on screen began (/api/game/status startedAt), 0 = not known
  async function readGameAt() {
    if (isRemote || typeof ws !== 'string') return 0;
    try { const r = await fetch('/api/game/status', { cache: 'no-store' }); return r.ok ? Number((await r.json()).startedAt) || 0 : 0; } catch { return 0; }
  }
  function noteGame() {
    const s = sock, seq = lastSeq;
    readGameAt().then(v => { if (!gameAt && s === sock && lastSeq >= seq && !gameOver && !ended) { gameAt = v; if (v && !logData.at) { logData.at = v; recap.setGame(v, ctx.state); } } });
  }
  function checkGame(p) {   // the server could not be asked: again in 2 s, the concession waits
    p.asking = true;
    readGameAt().then(v => {
      p.asking = false;
      if (concedeLater !== p) return;
      if (!v) { p.asking = true; setTimeout(() => { if (concedeLater === p) checkGame(p); }, 2000); return; }
      if (v !== p.at) dropConcede(true); else p.ok = true;
      if (p.held) onMessage(p.held);
    });
  }
  const handKey = s => JSON.stringify((((s || {}).players || []).find(p => p.name === ctx.me)?.hand || []).map(c => [c.id, c.name]));
  function lateConcede(m) {
    const p = concedeLater, s = m.state || ctx.state, seq = Number(m.seq) || 0;
    if (p.at && !p.ok && p.token === seatToken) { p.held = m; if (!p.asking) checkGame(p); return true; }
    const same = p.token === seatToken && (p.ok || (s?.turn || 0) >= p.turn && (seq > Math.max(p.seq, 1) || (seq === p.seq && handKey(s) === p.hand)));
    if (!same) { dropConcede(true); return false; }
    // (the same question again right after the answer: the server's copy crossed it; much later = it never arrived)
    if (!p.sent || p.sent.seq !== seq || Date.now() - p.sent.at > 5000) { p.sent = { seq, at: Date.now() }; send({ seq, concede: true, turn: p.turn }); }
    return true;
  }
  function dropConcede(say) {
    if (!concedeLater) return;
    concedeLater = null;
    root.querySelector('.tw-conceding')?.remove();
    if (say) toast('This is a different game: nothing was conceded.');
    updateOut();
  }
  /** 0.3.3 (SG-1): a subgame began or ended: what you conceded or lost there, or meant to, doesn't count in the other game. */
  function inAgain() {
    dropConcede(true);
    conceded = false; outShown = false; outTurn = 0;
    try { sessionStorage.removeItem(outKey()); } catch { /* ignore */ }
  }
  // R15 live-owner: + this game's seat token. The names are the same in every game (You|Ashling|Brannoc|Corvina), so a new
  // game started from Home read the last game's saved turn: "You were eliminated (conceded, turn 23)" at the mulligan.
  const outKey = () => 'tw.outTurn.' + wsUrl + '#' + (localStorage.getItem(tokenKey) || '') + '#' + (ctx.state?.players || []).map(p => p.name).join('|');
  /** QA3 N9: the turn you went out on, recorded once (kept across a reload), never the current turn. */
  function noteOutTurn(turn) {
    if (outTurn) return;
    try { const saved = Number(sessionStorage.getItem(outKey())); if (saved) { outTurn = saved; return; } } catch { /* ignore */ }
    outTurn = turn || ctx.state?.turn || 0;
    try { if (outTurn) sessionStorage.setItem(outKey(), String(outTurn)); } catch { /* ignore */ }
  }
  // 0.3.3 (hunt): the game reads a concession before somebody next gets priority; until it says so ("concede") you are still in
  ctx.outWaits = () => conceded === 'sent' && !gameOver && !ended && !ctx.player(ctx.me)?.eliminated;
  ctx.isOut = () => !!conceded || !!ctx.player(ctx.me)?.eliminated;
  ctx.gameKey = () => wsUrl + '#' + (localStorage.getItem(tokenKey) || '');   // R15 table-polish: per-game keys (decide.js neverPay)
  ctx.outText = () => {
    const p = ctx.player(ctx.me);
    const why = reasonText(p?.lostBecause) || (conceded ? 'conceded' : '');
    return why ? `You were eliminated (${why}${outTurn ? `, turn ${outTurn}` : ''}).` : 'You were eliminated.';
  };
  ctx.exit = () => exit();
  ctx.askConcede = () => askConcede();
  function updateOut() {
    const out = ctx.isOut() && !gameOver;
    if (concedeLater && (out || gameOver || ended)) dropConcede();
    root.classList.toggle('tw-out-me', out);
    $('.tw-b-concede').disabled = out || gameOver || !ctx.state || !!concedeLater;
    $('.tw-outbar').hidden = true;
    if (!out || outShown) return;
    outShown = true;
    noteOutTurn(ctx.state?.turn);
    ctx.decision = null; dialogs.close(); arrows.stopAim();
  }
  function askConcede() {
    if (gameOver || ctx.isOut() || !ctx.state || concedeLater) return;
    const box = $('.tw-ask');
    box.innerHTML = `<div class="tw-ask-box" role="alertdialog" aria-label="Concede this game?"><h3>${icon('flag')} Concede this game?</h3>
      <p class="tw-dim">You lose this game. ${(ctx.state.players.filter(p => !p.eliminated).length > 2) ? 'The others keep playing and you can watch.' : ''}</p>
      <div class="tw-ask-btns"><button class="tw-btn tw-ask-no">Keep playing <kbd>Esc</kbd></button><button class="tw-btn tw-ask-yes tw-danger-btn">${icon('flag')} Concede</button></div></div>`;
    box.hidden = false;
    const close = () => { box.hidden = true; box.innerHTML = ''; refocus(); };
    box.querySelector('.tw-ask-no').onclick = close;
    box.onclick = e => { if (e.target === box) close(); };
    box.querySelector('.tw-ask-yes').onclick = () => {
      close();
      pace.release();   // R19 pause: a held game goes on, or the concession would wait for Play
      const d = ctx.decision;
      if (!online()) {   // 0.3.3 (hunt): kept until the connection is back (lateConcede)
        concedeLater = { token: seatToken, at: gameAt, seq: lastSeq, turn: ctx.state?.turn || 0, hand: handKey(ctx.state) };
        const w = el('div', 'tw-conceding', 'Conceding when the connection is back…');
        w.setAttribute('role', 'status'); root.append(w);
        ctx.decision = null;
        dialogs.close(); arrows.stopAim(); decide.render(); updateOut();
        return;
      }
      // 2026-12-18 final QA (w10): with the turn shown here, so the game-over list and the log name this turn even when the
      // bridge reads the concession later (no decision open now); bridges that do not know "turn" ignore it
      send(d ? { seq: d.seq, concede: true, turn: ctx.state?.turn } : { concede: true, turn: ctx.state?.turn });
      noteOutTurn(ctx.state?.turn);
      conceded = 'sent'; ctx.decision = null;
      dialogs.close(); arrows.stopAim(); decide.render(); updateOut();
    };
    setTimeout(() => box.querySelector('.tw-ask-no')?.focus(), 30);
  }

  // ---------------------------------------------------------------- what happened (QA #27, R2-2)
  // A compact feed of what matters to you, computed by diffing states: permanents you lost (and where they
  // went), life changes, spells opponents cast, players knocked out, and the server's "notice" lines (a
  // targeted spell you could not answer). "While you were away" sums it up when you get control back after
  // End turn or a long AI turn (more than 6 s since your last answer).
  const feed = [];                       // {n, turn, text, kind: 'bad'|'good'|'info'|'cast', at}
  let feedN = 0;                         // running number of feed items (survives trimming the list)
  let feedUnread = 0;
  // QA3 N8: the snapshot "While you were away" compares against: taken at your last own answer (never at an
  // answer the table gave for you, e.g. auto-pay or a remembered answer: those reset it before and hid a Fumigate)
  const veiled = new Set();              // 0.3.3: card numbers seen face down or hidden since awayBase was taken: the notes don't name them (sameCard)
  let awayBase = null;                   // {at, fromN, life, bf: [{id,name,token}], hand, turn}
  let endTurnRun = null;
  const hits = [];                       // damage dealt to you: {n, at, source, amount}
  ctx.onEndTurnStart = () => { endTurnRun = { at: Date.now(), turn: ctx.state?.turn || 0 }; };
  ctx.onEndTurnStop = () => { endTurnRun = null; };   // 0.3.3: "Stop passing"
  ctx.endTurnRun = () => endTurnRun;
  ctx.onReply = (d, msg, user) => {
    if (!ctx.state || user === false) return;
    const me = ctx.player(ctx.me);
    veiled.clear(); diedIds.clear();   // (one that died, came back and is exiled now was "destroyed / died")
    awayBase = { at: Date.now(), fromN: feedN, life: lifeMap(ctx.state), turn: ctx.state.turn || 0,
      bf: (me?.battlefield || []).map(c => ({ id: c.id, name: c.name, token: !!c.token, faceDown: !!c.faceDown })), hand: me?.handSize ?? (me?.hand || []).length };
  };
  const lifeMap = s => Object.fromEntries((s.players || []).map(p => [p.name, p.life]));
  let lifeTurn;   // 2026-12-18 (QA F12): set by applyState while trackLosses runs
  function pushFeed(text, kind = 'info', extra = {}) {
    // N19: one line per turn for your life changes in the same direction ("+5 life (26 → 31)", not 5 lines of +1)
    const last = feed[feed.length - 1];
    if (extra.life && last && last.life && last.turn === (extra.turn || ctx.state?.turn || 0) && Math.sign(last.life) === Math.sign(extra.life) && Date.now() - last.at < 8000) {
      last.life += extra.life; last.to = extra.to; last.at = Date.now();
      last.text = `You ${last.life < 0 ? 'lost' : 'gained'} ${Math.abs(last.life)} life (${last.from} → ${last.to})`;
      renderFeed();
      return;
    }
    feed.push(Object.assign({ n: feedN++, turn: ctx.state?.turn || 0, text, kind, at: Date.now() }, extra));
    if (feed.length > 160) feed.splice(0, feed.length - 160);
    if ($('.tw-log').hidden) feedUnread++;
    renderFeed();
  }
  // R9: "What happened" lives in the Log drawer as its "About you" tab (one Log button, L / W)
  const feedShown = () => !$('.tw-log').hidden && logMode === 'me';
  function renderFeed() {
    const n = $('.tw-feed-n');
    n.hidden = !feedUnread; n.textContent = feedUnread > 9 ? '9+' : String(feedUnread);
    if (!feedShown()) return;
    const list = el('ol', 'tw-feed-list');
    list.innerHTML = feed.length ? '' : '<li class="tw-dim">Nothing yet.</li>';
    let lastTurn = null;
    for (let i = feed.length - 1; i >= 0; i--) {
      const f = feed[i];
      if (f.turn !== lastTurn) { lastTurn = f.turn; list.append(el('li', 'tw-feed-turn', f.turn ? `Turn ${f.turn}` : 'Start')); }
      list.append(el('li', 'tw-feed-' + f.kind, esc(f.text)));
    }
    $('.tw-loglines').replaceChildren(list);
    hoverNames(list);
  }
  function toggleFeed(force) {
    const open = force != null ? force : !feedShown();
    if (open) openLog('me'); else if (feedShown()) closeLog();
  }
  function trackLosses() {
    const prev = ctx.prevState; if (!prev || !ctx.state) return;
    const before = prev.players.find(p => p.name === ctx.me)?.battlefield || [];
    const nowP = ctx.player(ctx.me); if (!nowP) return;
    const still = new Set((nowP.battlefield || []).map(c => c.id));
    for (const c of before) {
      if (still.has(c.id) || c.attachedTo != null && !still.has(c.attachedTo) && c.token) continue;
      const where = (nowP.graveyard || []).some(x => sameCard(c, x, veiled)) ? 'went to your graveyard'
        : (nowP.exile || []).some(x => sameCard(c, x, veiled)) ? 'was exiled'
        : (nowP.hand || []).some(x => sameCard(c, x, veiled)) ? 'returned to your hand'
        : (nowP.command || []).some(x => sameCard(c, x, veiled)) ? 'went to the command zone'
        : phasedOut(ctx.state, c.id, c) ? 'phased out' : c.token ? 'is gone' : 'left the battlefield';
      const ctrl = ctx.state.players.find(p => p.name !== ctx.me && (p.battlefield || []).some(x => sameCard(c, x, veiled))), name = nameOrBack(c);
      const text = capFirst(ctrl ? `${name} is now controlled by ${ctrl.name}` : `${name} ${where}`);
      // your own sacrifices and spells while you are acting are not news; while others act they are
      const yourMove = ctx.state.activePlayer === ctx.me && !endTurnRun && (Date.now() - (awayBase?.at || 0) < 1500) && /graveyard|command/.test(where) && !ctrl;
      if (yourMove && !c.token) { pushFeed(text, 'info'); continue; }
      pushFeed(text, 'bad', { lost: c.name });
      if (endTurnRun || ctx.state.activePlayer !== ctx.me) { addLog([{ text: `Lost: ${text}`, alert: true }], ctx.state); if (!endTurnRun) toast(text, 'bad'); }   // End turn: the away card sums it up
    }
    // life changes (yours in red/green; opponents' only for big swings)
    for (const p of ctx.state.players) {
      const o = prev.players.find(x => x.name === p.name);
      if (!o || o.life === p.life) continue;
      const d = p.life - o.life;
      const tt = lifeTurn ? { turn: lifeTurn } : {};
      if (p.name === ctx.me) pushFeed(`You ${d < 0 ? 'lost' : 'gained'} ${Math.abs(d)} life (${o.life} → ${p.life})`, d < 0 ? 'bad' : 'good', { life: d, from: o.life, to: p.life, ...tt });
      else if (Math.abs(d) >= 5) pushFeed(`${p.name} ${d < 0 ? 'lost' : 'gained'} ${Math.abs(d)} life (${p.life})`, 'info', tt);
    }
  }
  function feedEvent(u) {
    if (u.event === 'SpellAbilityCast' && u.spell && u.player && u.player !== ctx.me && u.name) pushFeed(`${u.player} cast ${u.name}`, 'cast', { cast: u.name, by: u.player });
    if (u.event === 'PlayerEliminated' && u.player && u.reason !== 'IntentionalDraw') pushFeed(`${u.player === ctx.me ? 'You are' : u.player + ' is'} out (${reasonText(u.reason) || 'eliminated'})`, u.player === ctx.me ? 'bad' : 'info', { out: true });
    // N19: who hit you (damage events name the source)
    if (u.event === 'DamageDealt' && u.target === ctx.me && u.amount > 0) {
      hits.push({ n: feedN, at: Date.now(), source: u.sourceName || 'Something', amount: u.amount, combat: !!u.combat });
      if (hits.length > 60) hits.splice(0, hits.length - 60);
    }
    // a creature of yours died (also tokens, which leave no trace in the graveyard)
    if (u.event === 'CreatureDied' && u.owner === ctx.me && u.name) diedIds.set(u.card, { n: feedN, name: u.name });
  }
  const diedIds = new Map();             // card id -> {n, name}: CreatureDied events for your creatures
  /**
   * Control is back after End turn or a long wait: one summary card, non-blocking (QA3 N8). Everything is
   * computed against the snapshot taken at your last own answer: each permanent of yours that is gone and where
   * it went (destroyed / died, exiled, bounced, sacrificed, stolen), your life with who hit you, your hand size,
   * what opponents cast, opponents' life and who is out. Your losses come first.
   */
  const listNames = (arr, max = 5) => {
    const counts = new Map(); for (const n of arr) counts.set(n, (counts.get(n) || 0) + 1);
    const parts = [...counts].map(([n, k]) => k > 1 ? `${n} ×${k}` : n);
    return esc(parts.slice(0, max).join(', ')) + (parts.length > max ? ` and ${parts.length - max} more` : '');
  };
  function awayReport() {
    const base = awayBase, et = endTurnRun;
    endTurnRun = null;
    if (!base || !ctx.state) return;
    { const old = $('.tw-away'); if (!old.hidden && old._turn !== ctx.state.turn) { old.hidden = true; clearTimeout(old._t); } }   // 0.3.3: last round's summary stayed for turns on Fast (its timer starts again after every combat)
    awayBase = null;
    const long = Date.now() - base.at > 6000;
    if (!et && !long) return;
    const items = feed.filter(f => f.n >= base.fromN);
    const casts = items.filter(f => f.cast);
    const outs = items.filter(f => f.out).map(f => f.text);
    const notices = items.filter(f => f.notice).map(f => f.text);
    const lifeNow = lifeMap(ctx.state);
    const myD = (lifeNow[ctx.me] ?? 0) - (base.life[ctx.me] ?? 0);
    const lines = [];
    // your permanents: snapshot vs now
    const me = ctx.player(ctx.me) || {};
    const still = new Set((me.battlefield || []).map(c => c.id));
    const groups = { died: [], exiled: [], hand: [], command: [], stolen: [], gone: [] }, phased = [];
    for (const c of base.bf) {
      if (still.has(c.id)) continue;
      const thief = ctx.state.players.find(p => p.name !== ctx.me && (p.battlefield || []).some(x => sameCard(c, x, veiled)));
      const name = nameOrBack(c), inZone = z => (me[z] || []).some(x => sameCard(c, x, veiled));
      if (phasedOut(ctx.state, c.id, c)) phased.push(name);   // 0.3.3: not lost: it comes back
      else if (thief) groups.stolen.push(`${name} (${thief.name})`);
      else if (inZone('graveyard') || diedIds.has(c.id) && !seenHidden(c, veiled)) groups.died.push(name);
      else if (inZone('exile')) groups.exiled.push(name);
      else if (inZone('hand')) groups.hand.push(name);
      else if (inZone('command')) groups.command.push(name);
      else groups.gone.push(name);
    }
    const lostN = Object.values(groups).reduce((a, g) => a + g.length, 0);
    if (lostN >= 3) lines.push(`<li class="tw-feed-bad"><b>You lost ${lostN} permanents</b></li>`);
    if (groups.died.length) lines.push(`<li class="tw-feed-bad">Destroyed / died: ${listNames(groups.died)}</li>`);
    if (groups.exiled.length) lines.push(`<li class="tw-feed-bad">Exiled: ${listNames(groups.exiled)}</li>`);
    if (groups.hand.length) lines.push(`<li class="tw-feed-bad">Returned to your hand: ${listNames(groups.hand)}</li>`);
    if (groups.stolen.length) lines.push(`<li class="tw-feed-bad">Now controlled by an opponent: ${listNames(groups.stolen)}</li>`);
    if (groups.command.length) lines.push(`<li class="tw-feed-bad">Back to the command zone: ${listNames(groups.command)}</li>`);
    if (phased.length) lines.push(`<li>Phased out: ${listNames(phased)}</li>`);
    if (groups.gone.length) lines.push(`<li class="tw-feed-bad">Gone: ${listNames(groups.gone)}</li>`);
    if (myD) {
      const by = new Map();
      for (const h of hits) if (h.n >= base.fromN && h.at >= base.at) by.set(h.source, (by.get(h.source) || 0) + h.amount);
      const src = [...by].sort((a, b) => b[1] - a[1]).slice(0, 4).map(([n, v]) => `${esc(n)} ${v}`).join(', ');
      lines.push(`<li class="${myD < 0 ? 'tw-feed-bad' : 'tw-feed-good'}">You ${myD < 0 ? '−' : '+'}${Math.abs(myD)} life <span class="tw-dim">(${base.life[ctx.me]} → ${lifeNow[ctx.me]})</span>${myD < 0 && src ? ` <span class="tw-dim">· damage from ${src}</span>` : ''}</li>`);
    }
    const handNow = me.handSize ?? (me.hand || []).length;
    if (typeof base.hand === 'number' && handNow !== base.hand) lines.push(`<li class="${handNow < base.hand ? 'tw-feed-bad' : 'tw-dim'}">Your hand: ${base.hand} → ${handNow} card${handNow === 1 ? '' : 's'}</li>`);
    for (const t of [...new Set(notices)].slice(0, 3)) lines.push(`<li class="tw-feed-bad">${esc(t)}</li>`);
    if (casts.length) {
      const by = new Map();
      for (const c of casts) { if (!by.has(c.by)) by.set(c.by, []); by.get(c.by).push(c.cast); }
      for (const [who, list] of by) lines.push(`<li class="tw-feed-cast"><b>${esc(who)}</b> cast ${esc(list.slice(0, 4).join(', '))}${list.length > 4 ? ` +${list.length - 4}` : ''}</li>`);
    }
    for (const p of ctx.state.players) {
      if (p.name === ctx.me) continue;
      const d = (lifeNow[p.name] ?? 0) - (base.life[p.name] ?? 0);
      if (d) lines.push(`<li class="tw-dim">${esc(p.name)} ${d < 0 ? '−' : '+'}${Math.abs(d)} life (${lifeNow[p.name]})</li>`);
    }
    for (const t of outs) lines.push(`<li class="tw-feed-info">${esc(t)}</li>`);
    if (!lines.length) return;
    const box = $('.tw-away');
    const turns = (ctx.state.turn || 0) > base.turn ? ` <span class="tw-dim">· since turn ${base.turn}</span>` : '';
    box.innerHTML = `<header><b>While you were away</b>${turns}<button class="tw-x" title="Close" aria-label="Close">${icon('close')}</button></header><ul>${lines.slice(0, 12).join('')}</ul><button class="tw-linkbtn tw-away-more">Open the log${root.classList.contains('tw-touch') ? '' : ' (W)'}</button>`;   // R23 table: no W key on a phone
    box.hidden = false;
    box.dataset.open = '';
    box._turn = ctx.state.turn;
    box.querySelector('.tw-x').onclick = e => { e.stopPropagation(); box.hidden = true; clearTimeout(box._t); refocus(); };
    box.querySelector('.tw-away-more').onclick = () => { box.hidden = true; toggleFeed(true); refocus(); };   // R9: the Log's "About you" tab
    box._ms = lines.length > 4 ? 22000 : 14000;
    clearTimeout(box._t);
    box.classList.remove('tw-chipped');
    updateDock();
    if (!box.classList.contains('tw-chipped')) box._t = setTimeout(() => { box.hidden = true; }, box._ms);
    say('While you were away: ' + box.querySelector('ul').textContent);
  }
  /** Server "notice": an opponent's spell targets you or your things and the table is not stopping (Dec 10). */
  function showNotice(m) {
    sfx.notice(m);   // R6 audio
    const text = m.text || 'Something targets you';
    toast(text, 'bad tw-notice', /^This looks like a loop/.test(text) ? 15000 : 5000);   // three lines to read, and how to end it
    addLog([{ text, alert: true, hidden: true }], ctx.state);
    pushFeed(text, 'bad', { notice: true });
    // pulse your permanent(s) the notice names
    const mine = ctx.player(ctx.me)?.battlefield || [];
    const hit = mine.filter(c => c.name && text.includes(c.name)).sort((a, b) => b.name.length - a.name.length);
    const shown = new Set();
    for (const c of hit) {
      const e = ctx.visibleEl(c.id);
      if (!e || shown.has(e)) continue;
      shown.add(e);
      e.classList.remove('tw-noticed'); void e.offsetWidth; e.classList.add('tw-noticed');
      setTimeout(() => e.classList.remove('tw-noticed'), 2600);
    }
    if (/\byou\b/i.test(text) && !hit.length) anim.shake(ctx.playerPanel(ctx.me), 1.2);
  }

  /**
   * QA4 A4: the away box and reveal panels are docked in the stack column (right of your battlefield), never over
   * your creatures or the block area. During combat, a declare-attackers / blockers question, or while something is
   * on the stack, they shrink to a one-line chip (click it to open it, x / Esc to dismiss); their timers wait.
   */
  function updateDock() {
    const s = ctx.state, d = ctx.decision;
    // R23 table2: on a phone the two boxes (a "While you were away" summary and an opponent's reveal) covered most of
    // your battlefield for 12-20 s at a time (3 opponents reveal often; on its side the summary was cut off): there they
    // always start as one-line chips (a tap opens one), and their timers keep running
    const port = root.classList.contains('tw-m');
    const busy = port || !!s && (/^COMBAT_/.test(s.phase || '') && s.phase !== 'COMBAT_END'
      || ['attack', 'block', 'assignDamage', 'target', 'payMana', 'convoke'].includes(d?.kind) || !!castingEl || (s.stack || []).length > 0);   // 0.3.3: it lay over the stack while you aimed or paid
    for (const box of [$('.tw-away'), $('.tw-reveal')]) {
      if (!box) continue;
      const chip = busy && box.dataset.open !== '1' && !box.hidden;
      if (box.classList.contains('tw-chipped') === chip) continue;
      box.classList.toggle('tw-chipped', chip);
      if (box.classList.contains('tw-reveal')) { revealHold(chip && !port); continue; }
      clearTimeout(box._t);
      if ((!chip || port) && !box.hidden) box._t = setTimeout(() => { box.hidden = true; }, Math.min(box._ms || 14000, 12000));
    }
  }
  ctx.updateDock = updateDock;
  for (const box of [$('.tw-away'), $('.tw-reveal')]) {
    box.addEventListener('click', e => {
      if (!box.classList.contains('tw-chipped') || e.target.closest('.tw-x')) return;
      e.stopPropagation();
      box.dataset.open = '1';
      updateDock();
    }, { signal });
  }

  /**
   * R3: {"type":"reveal","text","cards":[card],"source"?:card} = Forge shows you cards that need no answer
   * (an opponent reveals, you look at a library). A centred panel with the cards; it never blocks the table:
   * any click or Esc closes it, and it goes away by itself after ~6 s (paused while the pointer is on it, so the
   * cards can be inspected). Several reveals in a row are shown one after another. Also logged and in the feed.
   */
  const revealQueue = [];
  let revealTimer = 0;
  const REVEAL_MS = 6000;
  let revealArm = null;
  /** QA4 A4: a reveal shrunk to a chip keeps its place in the queue (the timer waits until it is opened again). */
  function revealHold(on) {
    const bar = $('.tw-reveal .tw-reveal-bar');
    if (on) { clearTimeout(revealTimer); revealTimer = 0; if (bar) bar.style.animationPlayState = 'paused'; }
    else if (revealArm && !$('.tw-reveal').hidden) revealArm(4000);
  }
  ctx.showRevealPanel = m => showReveal(m);
  function showReveal(m) {
    const list = (m.cards || []).filter(c => c && c.name);
    const src = m.source && m.source.name ? m.source : null;
    const text = cleanForge(m.text || '').trim() || (src ? `${src.name}: revealed cards` : 'Revealed cards');
    const names = list.map(c => c.name);
    const short = names.length ? `: ${names.slice(0, 6).join(', ')}${names.length > 6 ? ` +${names.length - 6} more` : ''}` : '';
    addLog([{ text: `${text}${names.length && !names.every(n => text.includes(n)) ? ': ' + names.join(', ') : ''}`, hidden: true }], ctx.state);
    pushFeed(`${text}${names.every(n => text.includes(n)) ? '' : short}`, 'info', { reveal: true });
    say(`${text}${short}`);
    revealQueue.push({ text, cards: list, source: src });
    if (revealQueue.length > 6) revealQueue.splice(0, revealQueue.length - 6);
    if ($('.tw-reveal').hidden) nextReveal();
  }
  function nextReveal() {
    const box = $('.tw-reveal');
    clearTimeout(revealTimer); revealTimer = 0;
    const r = revealQueue.shift();
    if (!r) { box.hidden = true; box.innerHTML = ''; box.classList.remove('tw-chipped'); revealArm = null; return; }
    const more = revealQueue.length;
    box.innerHTML = `<div class="tw-reveal-box" role="dialog" aria-modal="false" aria-label="Revealed cards">
      <header><div class="tw-reveal-src"></div><div class="tw-reveal-txt"><span class="tw-why">${icon('eye')} Revealed</span><p>${esc(r.text)}</p></div><button class="tw-x" title="Close (Esc)" aria-label="Close">${icon('close')}</button></header>
      <div class="tw-tiles tw-reveal-grid"></div>
      <footer class="tw-dim">${r.cards.length ? `${r.cards.length} card${r.cards.length === 1 ? '' : 's'} · ` : ''}${root.classList.contains('tw-touch') || device.touch ? 'Tap anywhere to close' : 'Click anywhere or press <kbd>Esc</kbd> to close'}${more ? ` · ${more} more` : ''}</footer>
      <i class="tw-reveal-bar"></i></div>`;
    if (r.source) { const t = el('div', 'tw-src-tile'); t.append(cards.copy(r.source)); box.querySelector('.tw-reveal-src').append(t); }
    const grid = box.querySelector('.tw-reveal-grid');
    for (const c of r.cards) { const t = el('div', 'tw-tile'); t.append(cards.copy(c)); grid.append(t); }
    if (!r.cards.length) grid.remove();
    box.hidden = false;
    const bar = box.querySelector('.tw-reveal-bar');
    const arm = ms => {
      clearTimeout(revealTimer);
      revealTimer = setTimeout(nextReveal, ms);
      bar.style.animation = 'none'; void bar.offsetWidth; bar.style.animation = `tw-reveal-bar ${ms}ms linear forwards`;
    };
    const panel = box.querySelector('.tw-reveal-box');
    panel.onmouseenter = () => { clearTimeout(revealTimer); revealTimer = 0; bar.style.animationPlayState = 'paused'; };
    panel.onmouseleave = () => { if (!box.classList.contains('tw-chipped')) arm(3000); };
    box.querySelector('.tw-x').onclick = () => { if (box.classList.contains('tw-chipped')) dismissReveal(); };   // open: the table's click already closed it
    revealArm = arm;
    box.dataset.open = '';
    box.classList.remove('tw-chipped');
    updateDock();
    if (!box.classList.contains('tw-chipped')) arm(REVEAL_MS);
  }
  /** Close the reveal panel (or show the next one). Returns true if one was open. */
  function dismissReveal() {
    if ($('.tw-reveal').hidden) return false;
    inspect.hide();
    nextReveal();
    return true;
  }

  /** Where a card that left the table went (graveyard/exile pile buttons, a hand, or nowhere visible). */
  function destinationOf(id) {
    for (const p of ctx.state.players) {
      for (const z of ['graveyard', 'exile']) if ((p[z] || []).some(c => c.id === id)) return { rect: zoneButton(p.name, z)?.getBoundingClientRect() };
      if (p.name !== ctx.me) {
        // bounced to a hidden hand or shuffled away: towards that player
        const prevP = ctx.prevState?.players.find(x => x.name === p.name);
        if (prevP && (p.handSize ?? 0) > (prevP.handSize ?? 0) && (prevP.battlefield || []).some(c => c.id === id)) return { rect: ctx.playerAnchor(p.name)?.getBoundingClientRect() };
      }
    }
    return {};
  }
  function zoneButton(name, zone) {
    if (name !== ctx.me) { const p = oppPanel(name); if (!p || p.hidden) return oppTab(name); }
    const scope = name === ctx.me ? $('.tw-me') : oppPanel(name);
    return scope?.querySelector(`[data-zone="${zone}"]`);
  }
  /** Start positions for cards that appear: drawn from the library, cast from a hidden hand, back from a graveyard. */
  function entryHints(old) {
    const hints = new Map();
    const prev = ctx.prevState;
    if (!prev) return hints;
    const prevZone = new Map();
    for (const p of prev.players) for (const z of ['hand', 'graveyard', 'exile', 'command', 'battlefield']) for (const c of p[z] || []) prevZone.set(c.id, [p.name, z]);
    for (const [id, e] of cards.cardEls) {
      if (old.has(id) || !e.isConnected || e._fresh || e.closest('.tw-stack-list')) continue;   // R19 finish (#4): + not into the stack
      const pz = prevZone.get(id);
      if (pz && (pz[1] === 'graveyard' || pz[1] === 'exile')) { const b = zoneButton(pz[0], pz[1]); if (b) hints.set(id, b.getBoundingClientRect()); continue; }
      const owner = ctx.controllerOf(id);
      if (owner === ctx.me && (ctx.player(ctx.me)?.hand || []).some(c => c.id === id)) { const b = zoneButton(ctx.me, 'library'); if (b) hints.set(id, b.getBoundingClientRect()); continue; }
      if (owner && owner !== ctx.me && !e._token) { const a = ctx.playerAnchor(owner); if (a) hints.set(id, a.getBoundingClientRect()); }
    }
    return hints;
  }

  const isPaying = () => (incoming || ctx.decision)?.kind === 'payMana';
  function render() {
    const s = ctx.state; if (!s) return;
    const payWas = root.classList.contains('tw-paying');
    root.classList.toggle('tw-paying', isPaying());
    renderTop(s);
    renderOpponents(s);
    renderMe(s);
    renderStack();
    // R23 table: on a phone the stack sheet covered the lands you tap to pay: it folds to its chip when paying starts
    if (!payWas && isPaying() && root.classList.contains('tw-m') && !root.classList.contains('tw-m-port')) $('.tw-stack').classList.add('tw-stack-min');
    if (!payWas && isPaying() && root.classList.contains('tw-m-port')) $('.tw-stack').classList.remove('tw-stack-open');   // R23 table2: upright, the bar has its own room; an opened sheet folds back to it (never to the chip)
    fitRows();
    combatMarks();
    variants.render(s);   // R10 formats: plane / schemes / teams strip, ally badges
    if (boardView) renderBoard();   // R23 table2: the board overview follows the game
    phone.after();   // R28 phone
  }

  // ---------------------------------------------------------------- top bar and phase rail
  // 0.3.3: twelve step names in a 1024 px window ran over each other; the current one is written out, the rest are three letters
  const TINY = { UNTAP: 'Unt', UPKEEP: 'Upk', DRAW: 'Drw', MAIN1: 'M1', COMBAT_BEGIN: 'Cbt', COMBAT_DECLARE_ATTACKERS: 'Atk', COMBAT_DECLARE_BLOCKERS: 'Blk', COMBAT_DAMAGE: 'Dmg', COMBAT_END: 'EoC', MAIN2: 'M2', END_OF_TURN: 'End', CLEANUP: 'Cln' };
  function renderTop(s) {
    const active = s.activePlayer, mine = active === ctx.me;
    $('.tw-turn-who').textContent = !active ? 'Game starting…' : mine && !ctx.watching ? 'Your turn' : `${active}'s turn`;   // R18 watch: "Your AI's turn"
    $('.tw-turn-num').textContent = s.turn ? `Turn ${s.turn}` : '';
    const av = $('.tw-turn-av'); { const w = active ? (mine ? 'You' : active) : ''; if (av._who !== w) { av._who = w; av.innerHTML = w && (mine ? esc(initials(w)) : faceOf(w)); } } av.classList.toggle('tw-me-av', mine);
    root.classList.toggle('tw-myturn', mine);
    setMarks($('.tw-daynight'), dayNightHtml(s));   // R10: day / night (game-wide)
    const rail = $('.tw-rail');
    if (!rail.children.length) {
      for (const [key, label, short] of PHASES) {
        const li = el('li', '', `<span class="tw-rail-l" data-tiny="${TINY[key] || short}" data-short="${short}" data-full="${label}">${label}</span><span class="tw-stops"><button class="tw-stopm tw-stop-me" data-which="myStops" data-step="${key}" title="Stop here on your turn" aria-label="Stop in ${label} on your turn"></button><button class="tw-stopm tw-stop-them" data-which="theirStops" data-step="${key}" title="Stop here on opponents' turns" aria-label="Stop in ${label} on opponents' turns"></button></span>`);
        li.dataset.step = key;
        li.title = `${label} — click to add or remove a stop here (upper mark: your turn, lower: opponents')`;   // R2-19
        rail.append(li);
      }
      rail.addEventListener('click', e => {
        const b = e.target.closest('.tw-stopm');
        let li = e.target.closest('li');
        // a finger above or below the names still means the step there (the rail is as high as the bar)
        if (!li && root.classList.contains('tw-touch')) li = [...rail.children].find(x => { const r = x.getBoundingClientRect(); return e.clientX >= r.left - 1 && e.clientX <= r.right + 1; });
        if (!li) return;
        if (root.classList.contains('tw-touch')) { openStopMenu(li.dataset.step); return; }
        const which = b ? b.dataset.which : (root.classList.contains('tw-myturn') ? 'myStops' : 'theirStops');
        toggleStop(which, li.dataset.step);
      }, { signal });
    }
    const idx = phaseIndex(s.phase);
    [...rail.children].forEach((li, i) => {
      const key = li.dataset.step;
      li.classList.toggle('tw-now', i === idx);
      li.classList.toggle('tw-past', i < idx);
      li.querySelector('.tw-stop-me').classList.toggle('tw-on', ctx.settings.stops.myStops.includes(key));
      li.querySelector('.tw-stop-them').classList.toggle('tw-on', ctx.settings.stops.theirStops.includes(key));
    });
  }
  /** 0.3.3 (D-193): the two marks under a step are 14 px wide, too small for a finger: a tap on the step opens both as big rows,
   *  with the step before and after beside its name (a tap that lands one step off is put right there). */
  let stopMenu = null;
  function closeStopMenu() { stopMenu?.remove(); stopMenu = null; }
  function openStopMenu(key) {
    const old = stopMenu; closeStopMenu();
    if (old && old.dataset.step === key) return;   // the same step again closes it
    const at = PHASES.findIndex(p => p[0] === key), li = $(`.tw-rail li[data-step="${key}"]`);
    if (at < 0 || !li) return;
    const m = stopMenu = el('div', 'tw-stopmenu'); m.dataset.step = key; m.setAttribute('role', 'dialog'); m.setAttribute('aria-label', `Stops in ${PHASES[at][1]}`);
    const draw = () => {
      const row = (which, t) => { const on = ctx.settings.stops[which].includes(key); return `<button data-which="${which}" class="${on ? 'tw-on' : ''}" aria-pressed="${on}"><i>${on ? icon('check') : ''}</i>${t}</button>`; };
      m.innerHTML = `<header><button data-go="-1" aria-label="The step before"${at ? '' : ' disabled'}>\u2039</button><b>${esc(PHASES[at][1])}</b><button data-go="1" aria-label="The next step"${at < PHASES.length - 1 ? '' : ' disabled'}>\u203a</button></header>`
        + row('myStops', 'Stop on your turn') + row('theirStops', "Stop on opponents' turns");
    };
    draw();
    m.addEventListener('click', e => {
      e.stopPropagation();
      const b = e.target.closest('button'); if (!b) return;
      if (b.dataset.go) openStopMenu(PHASES[at + Number(b.dataset.go)][0]);
      else { toggleStop(b.dataset.which, key, true); draw(); }
    });
    root.append(m);
    const R = root.getBoundingClientRect(), r = li.getBoundingClientRect();
    m.style.left = Math.max(8, Math.min(R.width - m.offsetWidth - 8, r.left - R.left + r.width / 2 - m.offsetWidth / 2)) + 'px';
    m.style.top = $('.tw-top').getBoundingClientRect().bottom - R.top + 4 + 'px';
  }
  root.addEventListener('pointerdown', e => { if (stopMenu && !e.target.closest?.('.tw-stopmenu, .tw-rail')) closeStopMenu(); }, { capture: true, signal });
  addEventListener('keydown', e => { if (e.key === 'Escape' && stopMenu) { e.preventDefault(); e.stopImmediatePropagation(); closeStopMenu(); } }, { capture: true, signal });
  function toggleStop(which, key, quiet) {
    const list = ctx.settings.stops[which];
    const i = list.indexOf(key);
    if (i >= 0) list.splice(i, 1); else list.push(key);
    ctx.saveSettings();
    const label = PHASES.find(p => p[0] === key)?.[1] || key;
    if (!(i < 0 && decide.stopsOff('the steps you tick do nothing')) && !quiet) toast(`${i >= 0 ? 'No longer stopping' : 'Will stop'} at ${label} on ${which === 'myStops' ? 'your' : "opponents'"} turns`);
    if (ctx.state) renderTop(ctx.state);
    if (!$('.tw-settings').hidden) renderSettings();
  }

  // ---------------------------------------------------------------- opponents
  /** Seat order starting after me. Seats never move: an eliminated player stays where they sat, dimmed (QA #24). */
  function opponentsInOrder(s) {
    const all = s.players.map(p => p.name);
    const i = all.indexOf(ctx.me);
    const rotated = i >= 0 ? [...all.slice(i + 1), ...all.slice(0, i)] : all;
    return rotated.map(n => s.players.find(p => p.name === n)).filter(Boolean);
  }

  // ---------------------------------------------------------------- opponents view (Round 6)
  // Focus: one opponent's board large (like a 1v1) with a tab per opponent; Split: two boards side by side;
  // All: every opponent at once. The board shown follows the game unless a tab is pinned (see pickFocus).
  let pinned = null, lastViewed = null, attackFocus = null;
  // R29 phone: a board shown for a moment (a chip tapped or long-pressed, a swipe), never a pin: {name, q: the question it was
  // shown during, turn}. It ends with its question (or, shown outside one, at the next question), and at a new turn.
  let peek = null;
  function peekEnds(m) {
    if (!peek) return;
    const q = m && m.kind !== 'priority' ? questionKey(m) : '', turn = (m?.state || ctx.state)?.turn;
    if (turn !== peek.turn || peek.q !== q) peek = null;
  }
  const peekAt = name => { const d = ctx.decision; peek = { name, q: d && d.kind !== 'priority' ? questionKey(d) : '', turn: ctx.state?.turn }; };
  ctx.peeking = () => !!peek;
  /** R29 phone: show this opponent's board for now (phone.js: a chip that is not a target; a swipe). */
  ctx.peekBoard = name => {
    if (!ctx.player(name) || ctx.player(name).eliminated) return;
    const d = ctx.decision;
    peekAt(name);
    if (d?.kind === 'target') tgtTabSeq = d.seq;
    const live = n => !!ctx.player(n) && !ctx.player(n).eliminated;
    const atk = ctx.state ? attackerOnMe(ctx.state, live) : null;
    if (atk) combatTab = `${ctx.state.turn}|${atk}`;
    render(); decide.render(); arrows.follow(450);
  };
  let combatTab = null;                  // R16 arrows: "turn|attacker" of the combat in which a tab was clicked (see pickFocus)
  const mru = [];                        // opponents shown recently, newest first (Split's second board)
  const savedView = () => { try { const v = localStorage.getItem(VIEW_KEY); return ['focus', 'split', 'all'].includes(v) ? v : null; } catch { return null; } };
  function viewMode(liveN) {
    if (root.classList.contains('tw-m')) return 'focus';   // R21 mtable: one opponent's board at a time on a phone / tablet
    return savedView() || (liveN >= 3 ? 'focus' : liveN === 2 ? 'split' : 'all');
  }
  function setView(v) {
    try { if (v) localStorage.setItem(VIEW_KEY, v); else localStorage.removeItem(VIEW_KEY); } catch { /* private mode */ }
    if (ctx.state) { render(); decide.render(); arrows.follow(450); }
    if (!$('.tw-settings').hidden) renderSettings();
  }
  ctx.setOppView = setView;
  const VIEWS = [['focus', 'Focus', 'Focus: one opponent large, a tab for each of the others'], ['split', 'Split', 'Split: two opponents side by side'], ['all', 'All', 'All: every opponent at once']];
  function viewControl() {
    let vs = $('.tw-viewsel');
    if (vs) return vs;
    vs = el('div', 'tw-viewsel', VIEWS.map(([v, l, t]) => `<button data-view="${v}" title="${t}">${l}</button>`).join(''));
    vs.setAttribute('role', 'group'); vs.setAttribute('aria-label', 'Opponents view');
    vs.addEventListener('click', e => { const b = e.target.closest('[data-view]'); if (b) { e.stopPropagation(); setView(b.dataset.view); } }, { signal });
    $('.tw-topbtns').prepend(vs);
    return vs;
  }
  /**
   * Which opponent the top area follows: a pinned tab; else the opponent whose cards you are choosing a target
   * among; else someone who attacks or targets you; else the defender you picked while attacking; else the active
   * player on their turn; on your turn whoever you attack or target; else the last one shown.
   */
  /** R16 arrows: the opponent attacking you or your planeswalkers / battles right now (combat in the state), or null. */
  function attackerOnMe(s, ok) {
    const mine = new Set((ctx.player(ctx.me)?.battlefield || []).map(c => c.id));
    for (const c of s?.combat || []) {
      if (c.attacking === ctx.me || (c.defendingPlayer ? c.defendingPlayer === ctx.me : c.attackingId != null && mine.has(c.attackingId))) { const a = ctx.controllerOf(c.id); if (a !== ctx.me && ok(a)) return a; }
    }
    return null;
  }
  /**
   * R26 targeting: how many legal targets of a target question lie on each opponent's battlefield (cards only: every
   * player is a legal target of "any target", so counting players would light every tab). Name -> count, no zeros.
   */
  function targetsOnBoards(d, s = ctx.state) {
    const n = new Map();
    if (d?.kind !== 'target' || !s) return n;
    const where = new Map();
    for (const p of s.players || []) if (p.name !== ctx.me && !p.eliminated) for (const c of p.battlefield || []) where.set(c.id, p.name);
    for (const o of d.options || []) if (o.card && !o.button && o.stackId == null) { const w = where.get(o.card.id); if (w != null) n.set(w, (n.get(w) || 0) + 1); }
    return n;
  }
  const choosesFor = d => d?.attacksFor || d?.blocksFor || null;   // Master Warcraft, Odric: whose creatures you declare
  let tgtTabSeq = null;                  // R26 targeting: the target question (seq) during which a tab / swipe chose the board
  function pickFocus(s, live) {
    const names = new Set(live.map(p => p.name));
    const ok = n => n != null && names.has(n);
    // R16 arrows (owner: the attack line came from Brannoc's portrait while Corvina's board was shown): while an
    // opponent attacks you (declare attackers through combat damage) their board is shown, so every attack line starts
    // at its creature, even over a pinned tab. A tab you click during that combat wins (combatTab); the pin comes back
    // by itself once the combat is over.
    const atk = attackerOnMe(s, ok);
    const cKey = atk ? `${s.turn}|${atk}` : null;
    if (combatTab && combatTab !== cKey) combatTab = null;
    const d = incoming || ctx.decision;
    if (peek && ok(peek.name)) return peek.name;   // R29 phone
    // 0.3.3 (D-31): the creatures you choose for, over a pinned board too; a board you open during the question wins
    if (ok(choosesFor(d)) && !(ok(pinned) && tgtTabSeq === d.seq)) return choosesFor(d);
    if (ok(pinned) && (!atk || combatTab)) {
      // R26 targeting: a pinned board with nothing to target gives way, for this question only, when exactly one other
      // opponent's board holds the legal targets (the pin stays and comes back after it). Never after you chose a board
      // yourself during the question (tab / swipe), so the board never jumps away from you.
      if (d?.kind === 'target' && tgtTabSeq !== d.seq) {
        const tb = targetsOnBoards(d, s);
        const only = tb.size === 1 ? [...tb.keys()][0] : null;
        if (only && ok(only) && !tb.has(pinned)) return only;
      }
      return pinned;
    }
    const me = ctx.me;
    const ctrl = id => ctx.controllerOf(id);
    if (d?.kind === 'target') {
      const count = new Map();
      for (const o of d.options || []) if (o.card) { const w = ctrl(o.card.id); if (ok(w)) count.set(w, (count.get(w) || 0) + 1); }
      if (count.has(lastViewed)) return lastViewed;
      if (count.size) return [...count].sort((a, b) => b[1] - a[1])[0][0];
    }
    if (atk) return atk;   // R16 arrows: before a third player's spell at you, which needs no board (its arrow starts on the stack)
    const mine = new Set((ctx.player(me)?.battlefield || []).map(c => c.id));
    for (const it of s.stack || []) {
      if (it.controller === me || !ok(it.controller)) continue;
      if ((it.targetPlayers || []).includes(me) || (it.targetCards || []).some(id => mine.has(id))) return it.controller;
    }
    for (const c of s.combat || []) {
      if (c.attacking === me || (c.defendingPlayer ? c.defendingPlayer === me : c.attackingId != null && mine.has(c.attackingId))) { const a = ctrl(c.id); if (ok(a)) return a; }
    }
    if (d?.kind === 'attack' && ok(attackFocus)) return attackFocus;
    if (ok(s.activePlayer)) return s.activePlayer;
    for (const c of s.combat || []) {
      if (ctrl(c.id) !== me) continue;
      const def = ok(c.attacking) ? c.attacking : c.attackingId != null ? ctrl(c.attackingId) : null;
      if (ok(def)) return def;
    }
    for (const it of s.stack || []) {
      if (it.controller !== me) continue;
      const tp = (it.targetPlayers || []).find(ok); if (tp) return tp;
      for (const id of it.targetCards || []) { const w = ctrl(id); if (ok(w)) return w; }
    }
    if (ok(lastViewed)) return lastViewed;
    return live[0]?.name ?? null;
  }
  function noteShown(name) {
    if (name == null) return;
    lastViewed = name;
    const i = mru.indexOf(name); if (i >= 0) mru.splice(i, 1);
    mru.unshift(name); if (mru.length > 8) mru.length = 8;
  }
  /**
   * A tab pins (or unpins) that opponent's board. During an attack or target question its avatar stands for the
   * player (choose them as the defender / the target); the rest of the tab still just shows their board.
   */
  ctx.aimAt = name => { attackFocus = name; decide.onPlayerClick(name); render(); decide.render(); arrows.follow(450); };   // fb-0179: also the button of decide.js renderAim
  function onTab(name, onAvatar, pinOnly) {
    const d = ctx.decision, t = oppTab(name);
    peek = null;   // R29 phone: a pin (the sheet's Pin this board) replaces a board shown for the moment
    // R15 table-polish (N1 review): the pin badge always pins / unpins, so a board can still be pinned during a target question
    if (!pinOnly && onAvatar && d?.kind === 'attack' && (t?.matches('.tw-targetable, .tw-defender') || oppPanel(name)?.matches('.tw-targetable, .tw-defender'))) {   // R15 live-modes: the shown opponent's own tab avatar picks them too (its panel carries the mark), instead of unpinning
      ctx.aimAt(name); return;
    }
    // R26 targeting (play-test: "any target" with the arrow out, a click on another opponent's tab bolted that player
    // instead of opening their board): during a target question a tab only ever shows that board, and the question and its
    // arrow stay open. The player is targeted on their own board (avatar, name or life), which is marked as a target.
    // A click on the tab of the board already shown keeps it (no unpin mid-question; Auto or the pin badge still do).
    if (!pinOnly && d?.kind === 'target') {
      tgtTabSeq = d.seq;
      const live = n => !!ctx.player(n) && !ctx.player(n).eliminated;
      const atk = ctx.state ? attackerOnMe(ctx.state, live) : null;
      if (atk) combatTab = `${ctx.state.turn}|${atk}`;
      const was = pinned;
      pinned = name; attackFocus = null;
      render(); decide.render(); arrows.follow(450);
      if (was !== name) {
        const n = targetsOnBoards(d).get(name) || 0, them = (d.options || []).some(o => o.player === name);
        toast(`Showing ${name}: ${n ? `${n} legal target${n === 1 ? '' : 's'} on this board` : 'nothing to target on this board'}${them ? `. To target ${name}, ${ctx.phone?.active ? 'click their chip again' : 'click their life total'}` : ''}`);   // R28 phone: the chip is their life total
      }
      return;
    }
    // R16 arrows: while an opponent attacks you their board replaces a pinned one (pickFocus); a tab clicked then shows
    // that board for the rest of the combat (clicking the pinned-but-hidden tab shows it again instead of unpinning)
    const live = n => !!ctx.player(n) && !ctx.player(n).eliminated;
    const atk = ctx.state ? attackerOnMe(ctx.state, live) : null;
    const forced = choosesFor(d) && tgtTabSeq !== d.seq;
    const over = (atk && !combatTab && pinned && pinned !== atk || forced && pinned) && live(pinned);
    if (choosesFor(d)) tgtTabSeq = d.seq;
    pinned = over ? name : pinned === name ? null : name;
    if (atk) combatTab = `${ctx.state.turn}|${atk}`;
    attackFocus = null;
    toast(pinned ? `Showing ${name} until you unpin (click the tab again or Auto)` : 'Following the game again');
    render(); decide.render(); arrows.follow(450);
  }
  /**
   * R21 mtable: a swipe across the opponent's board (phone / tablet) shows the next (right to left) or previous opponent,
   * like tapping their tab: it stays until Auto (or their tab again), and an opponent who attacks you still takes over.
   */
  function swipeOpp(dir) {
    const s = ctx.state; if (!s) return;
    const live = opponentsInOrder(s).filter(p => p.name !== ctx.me && !p.eliminated);
    if (live.length < 2) return;
    const cur = $('.tw-opps > .tw-opp:not([hidden])')?.dataset.name;
    const i = live.findIndex(p => p.name === cur);
    const next = live[((i < 0 ? 0 : i) + dir + live.length) % live.length].name;
    const atk = attackerOnMe(s, n => live.some(p => p.name === n));
    if (atk) combatTab = `${s.turn}|${atk}`;
    if (ctx.decision?.kind === 'target' || choosesFor(ctx.decision)) tgtTabSeq = ctx.decision.seq;   // R26 targeting: a board you swiped to stays
    if (ctx.phone?.active) peekAt(next);   // R29 phone: shown for now, never pinned
    else pinned = next;
    attackFocus = null;
    render(); decide.render(); arrows.follow(450);
    const p = oppPanel(next);
    if (p) { p.classList.remove('tw-swipe-in', 'tw-swipe-back'); void p.offsetWidth; p.classList.add('tw-swipe-in'); p.classList.toggle('tw-swipe-back', dir < 0); }
    oppTab(next)?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
  }
  {
    let sw = null;
    $('.tw-opps').addEventListener('pointerdown', e => {
      sw = root.classList.contains('tw-m') && e.pointerType !== 'mouse' && !e.target.closest('.tw-opptabs, button') ? { x: e.clientX, y: e.clientY, id: e.pointerId, t: Date.now() } : null;
    }, { signal });
    addEventListener('pointerup', e => {
      if (!sw || e.pointerId !== sw.id) return;
      const dx = e.clientX - sw.x, dy = e.clientY - sw.y, quick = Date.now() - sw.t < 900;
      sw = null;
      if (quick && Math.abs(dx) >= 56 && Math.abs(dx) > Math.abs(dy) * 1.6 && !ctx.dragging && !arrows.panning) swipeOpp(dx < 0 ? 1 : -1);
    }, { capture: true, signal });
    addEventListener('pointercancel', e => { if (sw && e.pointerId === sw.id) sw = null; }, { capture: true, signal });
  }
  const threatOf = p => {
    const cre = (p.battlefield || []).filter(c => isCreature(c));
    return { power: cre.reduce((a, c) => a + Math.max(0, Number(c.power) || 0), 0), n: cre.length };
  };
  function renderTabs(strip, opps, shownSet, s) {
    if (!strip.firstChild) {
      strip.innerHTML = `<div class="tw-otabs-list" role="tablist" aria-label="Opponents"></div><button class="tw-otab-auto" title="Follow the game: the active player on their turn, whoever attacks or targets you, whoever you attack">Auto</button>`;
      strip.querySelector('.tw-otab-auto').addEventListener('click', ev => {
        ev.stopPropagation(); pinned = null; attackFocus = null; peek = null;
        render(); decide.render(); arrows.follow(450);
      }, { signal });
    }
    const auto = strip.querySelector('.tw-otab-auto');
    auto.classList.toggle('tw-on', !pinned);
    auto.title = pinned ? `Pinned to ${pinned}: click to follow the game again` : 'Following the game: the active player on their turn, whoever attacks or targets you, whoever you attack';
    const list = strip.querySelector('.tw-otabs-list');
    const myLife = ctx.player(ctx.me)?.life ?? 40;
    const els = opps.map(p => {
      let t = list.querySelector(`.tw-otab[data-name="${CSS.escape(p.name)}"]`);
      if (!t) {
        t = el('div', 'tw-otab');
        t.dataset.name = p.name;
        t.setAttribute('role', 'tab'); t.tabIndex = 0;
        t.innerHTML = `<span class="tw-av tw-otab-av" data-anchor="${esc(p.name)}"><span>${faceOf(p.name)}</span></span>`
          + `<span class="tw-otab-cmd"></span>`
          + `<span class="tw-otab-id"><b>${esc(p.name)}</b><small class="tw-otab-sub"></small></span>`
          + `<span class="tw-marks tw-marks-sm tw-otab-marks" hidden></span>`
          + `<span class="tw-otab-nums"><span class="tw-otab-life"></span><span class="tw-otab-hand"></span><span class="tw-otab-threat"></span><span class="tw-otab-cdmg" hidden></span></span>`
          + `<span class="tw-otab-pin" title="Pinned: click the tab again or Auto to follow the game">${PIN_SVG}</span>`;
        t.addEventListener('click', ev => { ev.stopPropagation(); onTab(p.name, !!ev.target.closest?.('[data-anchor]'), !!ev.target.closest?.('.tw-otab-pin')); }, { signal });
        t.addEventListener('keydown', ev => { if (ev.key === 'Enter') { ev.preventDefault(); ev.stopPropagation(); onTab(p.name); } }, { signal });
      }
      // 2026-12-18 (QA F14): the commander damage your commander(s) dealt this player, on the tab too (as on their panel)
      { const out = (p.commanderDamage || []).filter(d => d.owner === ctx.me && d.damage && !p.eliminated), cd = t.querySelector('.tw-otab-cdmg');
        const csg = JSON.stringify(out);
        if (cd && cd._sig !== csg) {
          cd._sig = csg; cd.hidden = !out.length;
          const top = out.reduce((a, d) => (!a || d.damage > a.damage ? d : a), null);
          cd.classList.toggle('tw-stat-bad', !!top && top.damage >= 15);
          cd.innerHTML = top ? `${icon('sword')}${top.damage}` : '';
          if (top) cd.dataset.tip = out.map(d => `Your commander ${d.commander} has dealt ${p.name} ${d.damage} commander damage.`).join(' ') + ' 21 from one commander and they lose.'; else delete cd.dataset.tip;
        } }
      const cms = p.commanders || [];
      const th = threatOf(p);
      const reason = reasonText(p.lostBecause) || 'eliminated';
      const sub = p.eliminated ? `Out: ${reason}` : cms.length ? cms.map(c => c.name).join(' & ') : (s.activePlayer === p.name ? 'Active turn' : '');
      const sig = [p.life, p.handSize, th.power, th.n, sub, p.eliminated, myLife].join('|');
      if (t._sig !== sig) {
        t._sig = sig;
        t.querySelector('.tw-otab-sub').textContent = sub;
        t.querySelector('.tw-otab-life').textContent = fmtNum(p.life);   // R14 table: 1.2M, not 1234567
        t.querySelector('.tw-otab-hand').innerHTML = `${icon('hand')}${p.handSize ?? 0}`;
        // 2026-12-18 (QA): the tab's counters label themselves at once on hover ([data-tip]), like the panel's counters
        t.querySelector('.tw-otab-life').dataset.tip = `${p.name}'s life: ${p.life}`;
        t.querySelector('.tw-otab-hand').dataset.tip = `Cards in ${p.name}'s hand: ${p.handSize ?? 0}`;
        const thr = t.querySelector('.tw-otab-threat');
        // R19 table: board power has its own claw-mark icon; the sword next to a life total read as commander damage
        // (the sword means commander damage in the seat stats and "attacking" on cards)
        thr.innerHTML = p.eliminated ? '' : `<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M8.5 3.5c-1.4 5.2-2.6 10.6-3 17M13.7 3.5c-1.4 5.2-2.6 10.6-3 17M18.9 3.5c-1.4 5.2-2.6 10.6-3 17"/></svg>${fmtNum(th.power)}`;
        if (p.eliminated) delete thr.dataset.tip; else thr.dataset.tip = `Creature power on ${p.name}'s battlefield: ${th.power} (${th.n} creature${th.n === 1 ? '' : 's'})`;
        thr.classList.toggle('tw-hot', th.power >= Math.max(10, myLife / 2));
        t.title = p.eliminated ? `${p.name}: out (${reason})` : `${p.name}: ${p.life} life, ${p.handSize ?? 0} cards in hand. Click to pin this board`;
      }
      setMarks(t.querySelector('.tw-otab-marks'), p.eliminated ? '' : marksHtml(p));   // R10: monarch, initiative, ring, speed...
      // the commander's thumbnail (hover to read it)
      const cm = cms[0];
      const cc = cm ? (ctx.findCard(cm.id) || { id: cm.id, name: cm.name }) : null;
      const box = t.querySelector('.tw-otab-cmd');
      const csig = cc ? cc.id + '|' + cc.name + '|' + (cc.set || '') : '';
      if (box._sig !== csig) { box._sig = csig; box.replaceChildren(...(cc ? [cards.copy({ ...cc, tapped: false })] : [])); }
      t.classList.toggle('tw-on', shownSet.has(p.name));
      t.setAttribute('aria-selected', shownSet.has(p.name) ? 'true' : 'false');
      t.classList.toggle('tw-pinned', pinned === p.name);
      { const pin = t.querySelector('.tw-otab-pin'); const pt = pinned === p.name ? 'Pinned: click here, the tab or Auto to follow the game' : 'Pin this board'; if (pin && pin.title !== pt) pin.title = pt; }   // R15 table-polish (N1 review)
      t.classList.toggle('tw-active', s.activePlayer === p.name);
      t.classList.toggle('tw-prio', s.priorityPlayer === p.name && !ctx.decision);
      t.classList.toggle('tw-out', !!p.eliminated);
      return t;
    });
    replaceIfChanged(list, els);
    markTargetTabs(incoming || ctx.decision);
    // R23 table: on a phone the tab row scrolls; the board shown (Auto may switch it) keeps its tab in view (it hid under Auto)
    if (root.classList.contains('tw-m')) {
      const on = list.querySelector('.tw-otab.tw-on');
      if (on && list._onName !== on.dataset.name) {
        const l = list.getBoundingClientRect(), r = on.getBoundingClientRect();
        if (l.width) list._onName = on.dataset.name;   // measured once laid out
        if (l.width && (r.left < l.left || r.right > l.right + 1)) list.scrollTo({ left: list.scrollLeft + (r.left - l.left) - (l.width - r.width) / 2, behavior: 'smooth' });
      }
    }
    placeOppTabs(strip);
  }
  /**
   * R26 targeting: during a target question each tab whose board holds legal targets glows, with their count in a badge
   * (top left, mirroring the pin badge top right: the tab never changes size), so you can see where the choices are.
   * tw-tgtnav says a click on the tab opens that board (it never targets the player). Called on every table render and,
   * through ctx.markTargetTabs, on every decision render (decide.js), so it also clears when the question is answered.
   */
  function markTargetTabs(d = ctx.decision) {
    const tb = d?.kind === 'target' ? targetsOnBoards(d) : null;
    // a question for players only ("target opponent"): the tabs of the players who can be chosen glow (1 each), so the
    // ones whose board is not shown are found the same way (their tab shows the board, their life total targets them)
    const who = tb && !tb.size ? new Set((d.options || []).filter(o => o.player && !o.button).map(o => o.player)) : null;
    // R29 phone: the chip of every player you may pick is lit (phone.js), so the count is only for "targets here": the
    // cards on that board plus the player, and only when some board holds card targets (no "1" on every chip)
    const p2 = !!ctx.phone?.active, players = p2 && tb ? new Set((d.options || []).filter(o => o.player && !o.button).map(o => o.player)) : null;
    if (players) for (const n of ctx.pickedTargets?.() || []) players.delete(n);   // (already chosen for this spell: not counted again)
    for (const t of root.querySelectorAll('.tw-otabs-list > .tw-otab[data-name]')) {
      const name = t.dataset.name, n = p2 ? (tb?.size && !ctx.player(name)?.eliminated ? (tb.get(name) || 0) : 0)   // R30 (B2): the badge counts the cards on that board only; the ring says the player can be picked
        : tb?.get(name) || (who?.has(name) && !ctx.player(name)?.eliminated ? 1 : 0);
      t.classList.toggle('tw-tgtnav', !!tb);
      t.classList.toggle('tw-hastgt', n > 0);
      let b = t.querySelector(':scope > .tw-otab-tgtn');
      if (!n) {
        b?.remove();
        if (t.dataset.tgtTip != null) { delete t.dataset.tgtTip; t.removeAttribute('aria-label'); }
        continue;
      }
      if (!b) { b = el('span', 'tw-otab-tgtn'); b.setAttribute('aria-hidden', 'true'); t.append(b); }
      if (b.textContent !== String(n)) b.textContent = String(n);
      const tip = who ? `${name} can be targeted: click to show their board, then click their life total` : `${n} legal target${n === 1 ? '' : 's'} on ${name}'s board: click to show it`;
      if (t.dataset.tgtTip !== tip) { t.dataset.tgtTip = tip; b.title = tip; t.setAttribute('aria-label', `${name}: ${tip}`); }
    }
  }
  ctx.markTargetTabs = markTargetTabs;
  // R23 table: on a phone on its side the tabs sit in the shown opponent's header line (table.css), between the name /
  // life and the counts, whose widths vary (poison, commander damage, marks): measured so they never overlap (also after
  // a resize or rotation: fitRows)
  function placeOppTabs(strip = $('.tw-opptabs')) {
    if (!strip) return;
    const land = root.classList.contains('tw-m-land');
    const head = land && [...root.querySelectorAll('.tw-opp:not(.tw-out) .tw-opp-head')].find(h => h.offsetWidth);
    if (head) {
      const o = strip.parentElement.getBoundingClientRect(), st = head.querySelector('.tw-opp-stats')?.getBoundingClientRect();
      const lf = [...head.children].filter(c => c.offsetWidth && !c.classList.contains('tw-opp-stats')).reduce((m, c) => Math.max(m, c.getBoundingClientRect().right), o.left);
      const L = Math.round(Math.max(150, lf - o.left + 10)) + 'px', R = Math.round(Math.max(120, st && st.width ? o.right - st.left + 8 : 132)) + 'px';
      if (strip.style.left !== L) strip.style.left = L;
      if (strip.style.right !== R) strip.style.right = R;
    } else if (strip.style.left) { strip.style.left = ''; strip.style.right = ''; }
  }

  function renderOpponents(s) {
    const box = $('.tw-opps');
    const opps = opponentsInOrder(s).filter(p => p.name !== ctx.me);
    const live = opps.filter(p => !p.eliminated);
    const mode = viewMode(live.length);
    // which boards are shown (Round 6)
    let shown = opps;
    if (mode !== 'all' && live.length) {
      const k = mode === 'focus' ? 1 : 2;
      if (live.length <= k) { shown = live; if (live.length === 1) noteShown(live[0].name); }
      else {
        const f = pickFocus(s, live);
        const pick = [f];
        for (const n of [...mru, ...live.map(p => p.name)]) if (pick.length < k && !pick.includes(n) && live.some(p => p.name === n)) pick.push(n);
        noteShown(f);
        shown = opps.filter(p => pick.includes(p.name));
      }
    }
    const shownSet = new Set(shown.map(p => p.name));
    const tabsOn = mode !== 'all' && opps.length >= 2 && (mode === 'focus' || shown.length < opps.length);
    const vs = viewControl();
    vs.hidden = opps.length < 2;
    vs.querySelectorAll('[data-view]').forEach(b => { b.classList.toggle('tw-on', b.dataset.view === mode); b.setAttribute('aria-pressed', b.dataset.view === mode ? 'true' : 'false'); });
    let strip = box.querySelector(':scope > .tw-opptabs');
    if (!strip) { strip = el('div', 'tw-opptabs'); box.prepend(strip); }
    strip.hidden = !tabsOn;
    if (tabsOn) renderTabs(strip, opps, shownSet, s);
    box.classList.toggle('tw-hastabs', tabsOn);
    box.dataset.view = mode;
    const myDmg = ctx.player(ctx.me)?.commanderDamage || [];
    const panels = opps.map(p => {
      let panel = oppPanel(p.name);
      if (!panel) {
        panel = el('div', 'tw-opp');
        panel.dataset.name = p.name;
        panel.dataset.player = p.name;
        panel.innerHTML = `<div class="tw-opp-head">
            <div class="tw-av tw-opp-av" data-anchor="${esc(p.name)}"><span>${faceOf(p.name)}</span></div>
            <div class="tw-opp-id"><b class="tw-opp-name">${esc(p.name)}</b><small class="tw-opp-status"></small></div>
            <div class="tw-life" title="Life"><span class="tw-life-n">${fmtNum(p.life)}</span></div>
            <div class="tw-marks tw-opp-marks" hidden></div>
            <div class="tw-opp-stats"></div>
          </div>
          <div class="tw-opp-body"><div class="tw-opp-cmd"></div><div class="tw-field tw-oppfield">${FIELD_ROWS}</div></div>`;
        panel.addEventListener('click', ev => {
          if (ev.target.closest('.tw-card, button, .tw-zone')) return;
          if (ctx.phone?.active) return;   // R29 (B4): on a phone the board is not the player: their chip is (a tap on a creature or empty board never targets them)
          decide.onPlayerClick(p.name);
        }, { signal });
        panel.querySelector('.tw-life-n')._val = p.life;
      }
      panel.hidden = !shownSet.has(p.name);
      panel.classList.toggle('tw-active', s.activePlayer === p.name);
      panel.classList.toggle('tw-prio', s.priorityPlayer === p.name && !ctx.decision);
      panel.classList.toggle('tw-out', !!p.eliminated);
      panel.classList.toggle('tw-pinned', pinned === p.name);
      panel.querySelector('.tw-opp-status').textContent = p.eliminated ? `Out: ${reasonText(p.lostBecause) || 'eliminated'}`
        : gameOver ? '' : s.priorityPlayer === p.name ? 'Thinking…' : s.activePlayer === p.name ? 'Active turn' : '';   // R6 QA: nobody thinks after the end
      setLife(panel.querySelector('.tw-life-n'), p.life);
      setMarks(panel.querySelector('.tw-opp-marks'), p.eliminated ? '' : marksHtml(p));   // R10: status markers
      // stats: hand, library, graveyard, exile, poison, commander damage to you
      const dmgToMe = myDmg.filter(d => d.owner === p.name && d.damage);
      // 2026-12-17 (owner: "I hit this person with my commander and it didn't show any commander damage on them"):
      // the combat damage your commander(s) dealt this player, on their panel (it was only on the game log)
      const dmgFromMe = (p.commanderDamage || []).filter(d => d.owner === ctx.me && d.damage);
      const stats = panel.querySelector('.tw-opp-stats');
      const sig = [p.handSize, p.librarySize, p.graveyard?.length, p.exile?.length, p.poison, JSON.stringify(dmgToMe), JSON.stringify(dmgFromMe), JSON.stringify(p.counters || {}), Array.isArray(p.hand), p.topCard ? `${p.topCard.id}/${p.topCard.name}` : ''].join('|');
      if (stats._sig !== sig) {
        stats._sig = sig;
        // R15 table-polish (boards-c C-8): while you control this player's turn (Mindslaver) their hand is yours to see
        stats.innerHTML = (Array.isArray(p.hand) ? `<button class="tw-stat tw-zone" data-zone="hand" data-tip="${p.handRevealed ? 'Show all hands is on' : p.handSeen ? 'Revealed to you by a card' : 'You control this turn'}: click to see ${esc(p.name)}'s hand">${icon('hand')}${p.handSize ?? p.hand.length}</button>` : `<span class="tw-stat" data-tip="Cards in ${esc(p.name)}'s hand: ${p.handSize ?? 0}">${icon('hand')}${p.handSize ?? 0}</span>`)
          + `<span class="tw-stat" data-zone="library" data-tip="${esc(p.name)}'s library: ${nCards(p.librarySize ?? 0)} left to draw">${icon('library')}${p.librarySize ?? 0}</span>`
          // 0.3.3: the top card of their library, only while you may see it (the server sends it only then)
          + (p.topCard?.name ? `<span class="tw-stat tw-topcard" title="${esc(`The top card of ${p.name}'s library: ${p.topCard.name}`)}"><small>Top:</small> <b>${esc(p.topCard.name)}</b></span>` : '')
          + `<button class="tw-stat tw-zone" data-zone="graveyard" data-tip="${esc(p.name)}'s graveyard: ${nCards(p.graveyard?.length ?? 0)}. Click to see them.">${icon('grave')}${p.graveyard?.length ?? 0}</button>`
          + `<button class="tw-stat tw-zone ${p.exile?.length ? '' : 'tw-zero'}" data-zone="exile" data-tip="${esc(p.name)}'s exile: ${nCards(p.exile?.length ?? 0)}. Click to see them.">${icon('exile')}${p.exile?.length ?? 0}</button>`
          + (p.poison ? `<span class="tw-stat tw-stat-bad" data-tip="Poison counters on ${esc(p.name)}: ${p.poison}. ${ctx.poisonMax() === 15 ? 'Fifteen or more and their team loses.' : 'Ten or more and they lose.'}">${icon('poison')}${p.poison}</span>` : '')
          + Object.entries(p.counters || {}).filter(([k, v]) => v && !(p.status && MARKED_COUNTERS.test(k))).map(([k, v]) => `<span class="tw-stat" data-tip="${esc(k)} counters on ${esc(p.name)}: ${v}">${esc(k)} ${v}</span>`).join('')
          + dmgFromMe.map(d => `<span class="tw-stat tw-stat-cdmg tw-stat-cdmg-out ${d.damage >= 15 ? 'tw-stat-bad' : ''}" data-tip="Your commander ${esc(d.commander)} has dealt ${esc(p.name)} ${d.damage} commander damage. 21 from one commander and they lose.">${icon('sword')}${d.damage}<small>/21</small></span>`).join('')
          + dmgToMe.map(d => `<span class="tw-stat tw-stat-cdmg ${d.damage >= 15 ? 'tw-stat-bad' : ''}" data-tip="Commander damage: ${esc(d.commander)} (${esc(p.name)}'s commander) has dealt you ${d.damage}. 21 from one commander and you lose.">${icon('sword')}${d.damage}<small>/21</small></span>`).join('');
        { const tc = stats.querySelector('.tw-topcard'); if (tc) { tc._card = p.topCard; ctx.bindInspect(tc); } }
        stats.querySelectorAll('.tw-zone').forEach(b => b.onclick = ev => { ev.stopPropagation(); const pl = ctx.player(p.name); inspect.openZone(`${p.name}'s ${b.dataset.zone}`, pl?.[b.dataset.zone] || []); });
      }
      { const zc = zoomChip(panel, p.name); if (stats.lastChild !== zc) stats.append(zc); }   // R23 table2: board overview (phones, crowded boards)
      renderCommandZone(panel.querySelector('.tw-opp-cmd'), p);
      // hidden boards are kept up to date too: piles, targets and arrows need their cards
      placeBattlefield(panel.querySelector('.tw-oppfield'), p, false);
      return panel;
    });
    for (const panel of [...box.querySelectorAll(':scope > .tw-opp')]) if (!opps.some(p => p.name === panel.dataset.name)) panel.remove();
    // the tab strip first, then the boards in seat order; only what is out of place moves (R2-14)
    [strip, ...panels].forEach((x, i) => { if (box.children[i] !== x) box.insertBefore(x, box.children[i] || null); });
    // R2-1: eliminated seats (All view) keep their place but shrink to a slim strip; the players still in share the
    // width. With one board left the field switches to the big two-band (1v1) layout (data-n="1").
    const shownLive = shown.filter(p => !p.eliminated);
    box.dataset.n = Math.max(1, shownLive.length);
    box.dataset.live = live.length;
    box.dataset.out = opps.length - live.length;
    const cols = shown.length ? shown.map(p => p.eliminated ? 'var(--t-outw, 128px)' : 'minmax(0, 1fr)').join(' ') : '';
    if (box.style.gridTemplateColumns !== cols) box.style.gridTemplateColumns = cols;
  }

  /**
   * Round 6: the commander, readable. In the command zone it is the real card (click it to cast it);
   * anywhere else a dimmed copy says where it is. The caption gives the commander tax and how often it was cast.
   * Round 8 (owner): it lives in a small framed command box beside the player's stats, never next to the board.
   */
  const CMD_ZONE = { Battlefield: 'On the battlefield', Graveyard: 'In the graveyard', Exile: 'In exile', Hand: 'In hand', Library: 'In the library', Stack: 'Being cast', Command: 'In the command zone' };
  function cmdCaption(cm, where) {
    const cast = cm?.timesCast || 0;
    const cap = el('div', 'tw-cmdcap', (cm && cm.role ? `<span class="tw-cmdrole">${esc(cm.role)}</span>` : '')   // R10 formats: Oathbreaker / Signature spell
      + (where ? `<b class="tw-cmdwhere">${esc(where)}</b>` : '')
      + (cm ? `<span class="tw-tax">${taxTag(cm)}</span>${cast ? `<span class="tw-cmdcast">Cast ${cast}×</span>` : ''}` : ''));
    cap.title = cm ? `${cm.name}${where ? ': ' + where : ''}. Commander tax: ${taxNext(cm)} (cast ${cast}×)${cm.roleNote ? '. ' + cm.roleNote : ''}` : '';   // R10 formats: signature spell rule
    return cap;
  }
  // 0.3.3 (split C CO-8b): a companion waits in the same box and looked like a second commander
  const isCompanion = c => !!c && (c.companion === true || (!c.token && (c.keywords || []).some(k => /^companion\b/i.test(String(k)))) || /(?:^|\n)\s*Companion\s*[\u2014\u2013-]/.test(String(c.text || c.oracleText || '')));
  function renderCommandZone(box, p) {
    const cmdrs = p.commanders || [];
    const inZone = p.command || [];
    const away = p.eliminated ? [] : cmdrs.filter(cm => !(cm.id != null && inZone.some(c => c.id === cm.id)) && (cm.zoneLabel || CMD_ZONE[cm.zone]));
    const sig = JSON.stringify(cmdrs) + inZone.map(c => c.id).join(',') + (p.eliminated ? 'x' : '') + away.map(cm => ctx.findCard(cm.id)?.set || '').join(',');
    // the cached signature only counts while the very same card elements are still in the box (QA #3)
    if (box._sig === sig && inZone.every(c => { const e = cards.cardEls.get(c.id); return e && box.contains(e); })) { inZone.forEach(c => cards.get(c)); return; }
    box._sig = sig;
    box.innerHTML = '';
    for (const c of inZone) {
      const cm = c.id == null ? undefined : cmdrs.find(x => x.id === c.id);
      const wrap = el('div', 'tw-cmdslot');
      const cap = cmdCaption(cm, '');
      if (!cm && isCompanion(c)) { cap.innerHTML = '<span class="tw-cmdrole">Companion</span>'; cap.title = `${c.name} is a companion, not a commander: pay {3} once, as a sorcery, to put it into your hand`; }
      wrap.append(cards.get(c), cap);
      box.append(wrap);
    }
    // R2-7 / R3: the server's own words ("zoneLabel") win; nothing for a player who is out
    for (const cm of away) {
      const wrap = el('div', 'tw-cmdslot tw-cmd-away');
      wrap.append(cards.copy({ ...(ctx.findCard(cm.id) || { id: cm.id, name: cm.name }), tapped: false }), cmdCaption(cm, cm.zoneLabel || CMD_ZONE[cm.zone]));   // 2026-12-18 (QA F17): never drawn tapped here
      box.append(wrap);
    }
    box.classList.toggle('tw-cmd-two', box.children.length > 1);
    // R15 live-practice: an emblem (Chandra's -7) also lives in the command zone; it is not a commander, so the box is not
    // headed "Commanders" then (frame.css: "Command zone")
    box.classList.toggle('tw-cmd-zone', inZone.some(c => !cmdrs.some(x => x.id === c.id)));
    box.classList.toggle('tw-cmd-none', !box.children.length);
  }

  // ---------------------------------------------------------------- battlefields with piles and attachments
  /** Round 6: mana sources (lands, mana rocks) go to the back band with the lands; mana creatures stay creatures. */
  const isManaSource = c => !isCreature(c) && (isLand(c) || !!c.manaArtifact || (isType(c, 'Artifact') && (c.produces || []).length > 0));
  const isWalker = c => isType(c, 'Planeswalker') || isType(c, 'Battle');
  function rowOf(c) {
    if (isCreature(c)) return 'cre';
    if (isWalker(c)) return 'pw';
    // R14 table (owner: "my lands should stay in front of me, artifacts off to the left"): only lands sit in the centre
    // zone. Mana rocks (Round 6 put them with the lands) now sit at the right end of the left zone, next to the lands,
    // so a Sol Ring arriving no longer pushes the lands sideways either.
    if (isLand(c)) return 'land';
    return 'oth';
  }
  /** While paying by hand, land piles ignore tapping, so nothing regroups or moves between clicks (QA #21). */
  /** R18 attack: "a<defender>" / "b<attacker id>" for a card in the state's combat, else "" (one map per state). */
  let roles = { st: null, m: null };
  function combatRole(id) {
    const s = ctx.state;
    if (roles.st !== s) {
      const m = new Map();
      for (const a of s?.combat || []) { m.set(a.id, 'a' + (a.attackingId ?? a.attacking) + ((a.blockedBy || []).length || a.blocked ? '!' : ''));   // 0.3.3: a blocked token stands apart from the unblocked ones
        for (const b of a.blockedBy || []) m.set(b.id ?? b, 'b' + a.id); }
      roles = { st: s, m };
    }
    return roles.m.get(id) || '';
  }
  // 0.3.3: what a card shows on itself (its level, saddled, exerted, a chosen name or player) keeps it apart from the others
  const markSig = c => [c.classLevel || '', c.lockedDoors ? 'd' + c.lockedDoors.map(x => x?.name).join('/') : '', c.solved ? 's' : '', c.saddled ? 'm' : '', c.exerted ? 'x' : '', c.suspected ? 'u' : '', c.renowned ? 'r' : '', c.monstrous ? 'o' : '', c.preventNext ? 'p' + c.preventNext : '', c.chosen ? JSON.stringify(c.chosen) : ''].join('');
  const countersSig = c => JSON.stringify(Object.entries(c.counters || {}).filter(([, v]) => v).sort());   // (the same counters in another order are the same)
  const attSig = c => (c.attachments || []).map(a => a.name).sort().join('/');   // by name: a Soldier with a Sword never hides under one with a Pacifism
  // fb-0190: a token new this turn stands apart only while that makes a difference: it has a {T} ability, or it is its player's turn
  // and it could attack. The Squirrels made last turn and those made this turn are one pile on everybody else's turn
  const sickSig = (c, turn) => !!c.summoningSick && isCreature(c) && (/\{[TQ]\}/.test(c.text || '') || turn && !(c.keywords || []).some(k => /^defender$/i.test(k)));
  /** turn: it is this card's player's turn (their creatures may attack). */
  function pileKey(c, paying, mine, turn = true) {
    if (mine && ctx.settings.landsApart && isLand(c) && !isCreature(c)) return null;   // fb-0121: every land of mine on its own
    if (isLand(c) && !isCreature(c)) return `L|${c.name}|${paying ? '' : !!c.tapped}|${countersSig(c)}|${attSig(c)}|${markSig(c)}`;   // 0.3.3: two Caverns of Souls with different types chosen
    // R18 attack: goaded tokens and tokens in combat (attacking whom / blocking which attacker) stack apart from the others
    if (c.token) return `T|${c.name}|${!!c.tapped}|${c.power}/${c.toughness}|${countersSig(c)}|${attSig(c)}|${sickSig(c, turn)}|${c.damage || 0}|${(c.goadedBy || []).join(',')}|${combatRole(c.id)}|${markSig(c)}`;
    // Round 6: identical plain artifacts / enchantments (mana rocks too) pile up like lands
    if (!isCreature(c) && !isWalker(c) && !c.commander && c.attachedTo == null && !(c.attachments || []).length && !Object.values(c.counters || {}).some(v => v)) {
      return `P|${c.name}|${paying && isManaSource(c) ? '' : !!c.tapped}|${markSig(c)}`;
    }
    return null;
  }

  // R15 table-polish (live-practice): an Aura / Equipment on ANOTHER player's permanent (your Pacifism on their Serra Angel)
  // sits with its host like any attachment, its strip marked "Yours" / "Ann's"; it used to sit in its controller's own row
  // with only a small chip on the host. attachedTo -> the controller's name for those strips.
  const attOwner = new Map();
  /**
   * fb-0190 ("you can't really click the one Ashnod's Altar buried in the 100s of treasures"): the cards of the artifacts' row never
   * stand between piles of tokens. Mana rocks stay at the right end beside the lands (R14 table), the other cards at the left end,
   * the tokens in the middle; on a phone, where the row scrolls and starts at its left end, every card comes before the tokens.
   */
  function orderOthers(list, phone) {
    const rank = it => { const c = it.first || it, rock = isManaSource(c); return c.token ? (rock ? 3 : 2) : rock ? (phone ? 1 : 4) : 0; };
    return list.map((it, i) => [rank(it), i, it]).sort((a, b) => a[0] - b[0] || a[1] - b[1]).map(x => x[2]);
  }
  const SPREAD_MAX = 24;                 // fb-0190: more identical cards than this never lie side by side: nothing in the row could be clicked
  /** fb-0207: which opened piles really lie spread out: at most SPREAD_MAX cards in one row, all its opened piles together (the biggest stacks itself again first). */
  function spreadKeys(bf, keyOf) {
    const rows = new Map();                // row -> Map(pile key -> its size)
    if (expanded.size) for (const c of bf) {
      const k = keyOf(c);
      if (!k || !expanded.has(k)) continue;
      const r = rowOf(c), m = rows.get(r) || new Map();
      rows.set(r, m.set(k, (m.get(k) || 0) + 1));
    }
    const out = new Set();
    for (const m of rows.values()) {
      let total = 0;
      for (const [k, n] of [...m].sort((a, b) => a[1] - b[1])) if ((total += n) <= SPREAD_MAX) out.add(k);
    }
    return out;
  }
  function placeBattlefield(field, p, paying) {
    const bf = p.battlefield || [];
    const turn = !!ctx.state?.variant?.teams || ctx.state?.activePlayer === p.name;   // (teams attack together)
    const keyOf = c => pileKey(c, paying, p.name === ctx.me, turn);
    const spread = spreadKeys(bf, keyOf), isSpread = k => spread.has(k);
    const ids = new Set(bf.map(c => c.id));
    const tucked = new Map();              // host id -> attached cards
    const rows = { cre: [], pw: [], oth: [], land: [] };
    const groups = new Map();
    const elsewhere = new Set();           // ids of other players' permanents (a host there takes my attachment)
    for (const q of ctx.state?.players || []) {
      if (q === p || q.name === p.name) continue;
      for (const c of q.battlefield || []) {
        elsewhere.add(c.id);
        if (c.attachedTo != null && ids.has(c.attachedTo) && !isCreature(c) && !isLand(c)) {
          if (!tucked.has(c.attachedTo)) tucked.set(c.attachedTo, []);
          tucked.get(c.attachedTo).push(c);
          attOwner.set(c.id, q.name);
        }
      }
    }
    for (const c of bf) {
      if (c.attachedTo != null && ids.has(c.attachedTo) && !isCreature(c) && !isLand(c)) {
        if (!tucked.has(c.attachedTo)) tucked.set(c.attachedTo, []);
        tucked.get(c.attachedTo).push(c);
        attOwner.delete(c.id);
        continue;
      }
      if (c.attachedTo != null && elsewhere.has(c.attachedTo) && !isCreature(c) && !isLand(c)) continue;   // shown with its host
      const k = keyOf(c);
      if (k && !isSpread(k)) {
        const g = k + splitKey(c.id);
        if (groups.has(g)) { groups.get(g).push(c); continue; }
        groups.set(g, [c]);
      }
      rows[rowOf(c)].push(k && !isSpread(k) ? { pile: k, group: k + splitKey(c.id), first: c } : c);
    }
    rows.oth = orderOthers(rows.oth, !!ctx.phone?.active);
    const away = phasedCards(p);
    for (const [name, list] of Object.entries(rows)) {
      const row = field.querySelector(`[data-row="${name}"]`);
      const els = list.map(item => {
        if (item.pile) {
          const members = groups.get(item.group);
          const e = cards.get(members[0]);
          setPile(e, item.pile, members, paying);
          tuck(e, tucked.get(members[0].id));
          return e;
        }
        const e = cards.get(item);
        setPile(e, keyOf(item), [item], paying);
        tuck(e, tucked.get(item.id));
        return e;
      });
      replaceIfChanged(row, [...els, ...away[name] || []]);
    }
  }
  /**
   * 0.3.3: permanents that are phased out (the server's players[i].phasedOut; they are in no zone's list): dimmed copies with a
   * "Phased out" label at the end of their row, to read only. They are not the table's own cards (cards.cardEls), so nothing
   * can target, tap, attack or block with them, and they never join a living pile.
   */
  const phasedEls = new Map();   // card id -> its copy
  function phasedCards(p) {
    const out = {}, seen = new Map();   // equal ones are one card with a number (N1: 40 tokens pushed the living creatures off the screen)
    for (const c of p.phasedOut || []) {
      if (!c || c.id == null) continue;
      const key = c.name && c.name !== '(hidden)' ? [c.name, c.power, c.toughness, JSON.stringify(c.counters || {}), JSON.stringify(c.attachedTo ?? ''), (c.attachments || []).map(x => x.name).sort().join(','), c.attachedToPlayer || '',
        !!c.token, !!c.commander, !!c.faceDown, !!c.tapped, (c.goadedBy || []).join(','), markSig(c)].join('|') : '#' + c.id, same = seen.get(key);
      if (same) { same.n++; continue; }
      seen.set(key, { c, n: 1 });
    }
    for (const { c, n } of seen.values()) {
      let e = phasedEls.get(c.id);
      if (!e) {
        e = cards.copy(c);
        e.classList.add('tw-phased');
        e.append(el('span', 'tw-phasedlab', 'Phased out'));
        phasedEls.set(c.id, e);
      } else cards.update(e, c);
      let b = e.querySelector(':scope > .tw-countb');
      if (n < 2) b?.remove(); else { if (!b) { b = el('span', 'tw-countb'); e.append(b); } b.textContent = `×${fmtNum(n)}`; }
      e.setAttribute('aria-label', `${n > 1 ? n + ' ' : ''}${c.name && c.name !== '(hidden)' ? c.name : 'Face-down card'}, phased out`);
      const r = rowOf(c), row = r === 'land' ? 'oth' : r;   // (a phone counts the lands' row as one stack)
      (out[row] ||= []).push(e);
    }
    return out;
  }
  const phasedOut = (s, id, was) => (s?.players || []).some(p => (p.phasedOut || []).some(c => c && (was ? sameCard(was, c, veiled) : c.id === id)));
  function setPile(e, key, members, paying) {
    const rep = members[0].id;
    const old = pileMembers.get(rep) || [];
    for (const m of old) if (pileRep.get(m) === rep) pileRep.delete(m);
    const rest = members.slice(1).map(c => c.id);
    if (rest.length) pileMembers.set(rep, rest); else pileMembers.delete(rep);
    for (const m of rest) pileRep.set(m, rep);
    pileRep.delete(rep);
    e._pileKey = key;
    const n = members.length;
    let b = e.querySelector(':scope > .tw-countb');
    const canExpand = n > 1 || (key && expanded.has(key));
    if (!canExpand) { if (b) b.remove(); e.classList.remove('tw-pile', 'tw-pile2'); return; }
    if (!b) { b = el('button', 'tw-countb'); e.append(b); }
    const untapped = members.filter(c => !c.tapped).length;
    const sig = n > 1 ? (paying && untapped < n ? `${fmtNum(untapped)}/${fmtNum(n)}` : `×${fmtNum(n)}`) : '−';   // R14 table: ×12,345
    if (b.textContent !== sig) b.textContent = sig;
    b.title = n > 1 ? (paying ? `${untapped} of ${n} untapped` : n > SPREAD_MAX ? `${n} identical: too many to spread out` : `${n} identical: click to spread them out`) : 'Stack them again';
    b.setAttribute('aria-label', n > 1 ? `${n} identical ${members[0].name || 'cards'}${n > SPREAD_MAX ? '' : ': spread them out'}` : 'Stack them again');
    b.classList.toggle('tw-countb-open', n <= 1);
    e.classList.toggle('tw-pile', n > 1);
    e.classList.toggle('tw-pile2', n > 2);
  }
  /**
   * R9 (owner: "attached equipment can't be hovered"): attachments fan out ABOVE their host, each showing a strip
   * (its title bar plus a readable name tab) that hovers, inspects (right-click) and clicks / targets as the attachment
   * itself. The first attachment sits nearest the host; strips never cover each other (nearer ones paint on top).
   */
  function tuck(host, list) {
    const box = host.querySelector(':scope > .tw-tuck');
    const want = (list || []).map(c => cards.get(c));
    if (box.children.length !== want.length || want.some((x, i) => box.children[i] !== x)) box.replaceChildren(...want);
    const n = want.length;
    host.style.setProperty('--tucked', n);
    host.classList.toggle('tw-hosting', n > 0);
    box.classList.toggle('tw-tuck-many', n > 3);
    box.classList.toggle('tw-tuck-lots', n > 5);   // R14 table: 12 attachments fanned past the row into the next board
    const kinds = new Map((host._card?.attachments || []).map(a => [a.id, a.kind]));
    want.forEach((e, i) => {
      e.style.setProperty('--ti', i + 1);
      e.style.setProperty('--tz', n - i);          // used only inside .tw-tuck (table.css), so a card leaving it is unaffected
      const c = e._card || {};
      const kind = kinds.get(c.id) || ((c.subtypes || []).includes('Aura') ? 'Aura' : (c.subtypes || []).includes('Equipment') ? 'Equipment' : '');
      let lab = e.querySelector(':scope > .tw-attlab');
      if (!lab) { lab = el('span', 'tw-attlab'); lab.setAttribute('aria-hidden', 'true'); e.append(lab); }
      const who = attOwner.get(c.id), whose = who ? (who === ctx.me ? 'Yours' : `${who}’s`) : '';   // R15 table-polish
      e.classList.toggle('tw-att-foreign', !!who);
      const sig = c.name + '|' + kind + '|' + whose;
      if (lab._sig !== sig) {
        lab._sig = sig;
        lab.innerHTML = `${icon(kind === 'Aura' ? 'spark' : 'link')}<b>${esc(c.name || 'Attachment')}</b>${whose ? `<i class="tw-att-who">${esc(whose)}</i>` : ''}`;
        e.setAttribute('aria-label', `${c.name || 'Attachment'}${whose ? ` (${who === ctx.me ? 'yours' : who + '’s'})` : ''}, attached to ${host._card?.name || 'a card'}`);
      }
    });
  }
  /** R2-14: move only what has to move, so a card under the pointer is not detached (that loses its click). */
  function replaceIfChanged(parent, els) {
    const kids = parent.children;
    if (kids.length === els.length && els.every((x, i) => kids[i] === x)) return;
    const want = new Set(els);
    for (const k of [...kids]) if (!want.has(k)) k.remove();
    els.forEach((x, i) => { if (parent.children[i] !== x) parent.insertBefore(x, parent.children[i] || null); });
  }

  // ---------------------------------------------------------------- card sizes (QA #13, #22, Round 6)
  // Each battlefield is sized to the space it really has. The front band (creatures, and planeswalkers / battles
  // in their own area beside them) gets the big cards; the back band (other permanents and mana sources) shares
  // one smaller row. Card width is the largest that fits both the height and the width of the area (aim:
  // 100-130 px for your creatures at 1440x900) and shrinks smoothly as the board fills. Late game, a crowded
  // creature row wraps onto two lines when that keeps the cards bigger; only below a minimum do cards overlap.
  // Widths are computed, never read back from the DOM, so card width transitions cannot fool the maths.
  const CH = 1.396;                       // card height / width
  const SMALL = 0.64;                     // back band / front band
  const unitsOf = (row, paying) => {
    let u = 0;
    for (const k of row.children) u += (k.classList.contains('tw-tapped') && !(paying && (row.dataset.row === 'land' || row.dataset.row === 'oth'))) ? CH : 1;   // R14 table: rocks live in 'oth' now
    return u;
  };
  /**
   * R33 layout (owner, desktop: "my card sizes change from big to small", "boxes shifting", "all the artifacts have their
   * spots, all the enchantments, all the creatures, all the mana, all the planeswalkers"): the desktop board's geometry
   * depends on the board's own size only. Every card on a board has one width, set by the board's height (front band:
   * creatures + planeswalkers; back band: artifacts / enchantments left, lands centred, both at SMALL). Every zone is
   * always there, empty or not, at a fixed place and width: a planeswalker zone one card wide at the right end of the
   * creatures, the lands' column a fixed 46% of the back band, the other permanents left of it. A crowded row overlaps
   * its cards (fitRows' --ov) and never shrinks them, and the creatures never wrap onto a second line.
   */
  function fixedField(field, max, min, W, H, dims, z) {
    const { cre, pw, oth, land, back, uc, up, uo, ul, nc, np } = z;
    const nl = land.children.length, no = oth.children.length, pad = 12;
    let cw = Math.min(max, (H - 2 * pad - 6) / (CH * (1 + SMALL)));
    cw = Math.max(min, Math.floor(cw / 2) * 2);
    const cwB = Math.max(Math.round(min * 0.7), Math.floor(cw * SMALL / 2) * 2);
    for (const [k, on] of [['tw-nooth', false], ['tw-noland', false], ['tw-nopw', false], ['tw-nocre', !nc], ['tw-noback', false], ['tw-line1', false]]) {
      if (field.classList.contains(k) !== on) field.classList.toggle(k, on);
    }
    if (cre.classList.contains('tw-wrap2')) cre.classList.remove('tw-wrap2');
    const Wb = W - 2 * (dims?.padB || 0);
    const landW = Math.max(cwB * 3, Math.floor((Wb - pad) * 0.46));
    const side = Math.max(30, (Wb - pad - landW - 20) / 2);
    const cols = `minmax(0, 1fr) ${landW}px minmax(0, 1fr)`;
    if (back && back.style.gridTemplateColumns !== cols) back.style.gridTemplateColumns = cols;
    if (land.style.maxWidth) land.style.maxWidth = '';
    const set = (row, w) => { if (row._cw !== w) { row._cw = w; row.style.setProperty('--cw', w + 'px'); } };
    set(cre, cw); set(pw, cw); set(oth, cwB); set(land, cwB);
    let pwW = Math.max(1, up) * cw + 6 * Math.max(0, np - 1);   // one card's room kept even with no planeswalker
    // 0.3.3 (hunt): six creatures were squeezed into 100 px beside three full-size planeswalkers: when the creatures don't fit,
    // two or more planeswalkers overlap too (each still shows 45% of itself)
    const short = np > 1 ? uc * cw + 6 * Math.max(0, nc - 1) - (W - pad - 22 - pwW - 20) : 0;
    if (short > 0) pwW = Math.max(Math.round(cw * (1 + 0.45 * (np - 1))), Math.round(pwW - short));
    const pmw = (pwW + 20) + 'px';   // + the zone's own padding (14 left of the divider, 6 right): the same width empty or not
    if (pw.style.minWidth !== pmw) pw.style.minWidth = pmw;
    const creAvail = W - pad - 22 - pwW - 20;
    // 0.3.3 (hunt): artifacts and enchantments in 14 px slices with empty table left of them: a crowded zone also takes that room
    // (your board, where the row ends above your life box). It grows to the left only: the lands and the sizes stay put
    const more = dims?.padB && dims.clear && uo * cwB + 6 * Math.max(0, no - 1) > side - 12 ? Math.max(0, dims.padB - 14) : 0;
    const ml = more ? -more + 'px' : '';
    if (oth.style.marginLeft !== ml) oth.style.marginLeft = ml;
    return [[cre, uc * cw, nc, creAvail], [pw, up * cw, np, pwW], [oth, uo * cwB, no, side - 12 + more], [land, ul * cwB, nl, landW - 12]];
  }
  function sizeField(field, max, min, paying, dims) {
    const W = dims ? dims.W : field.clientWidth, H = dims ? dims.H : field.clientHeight;   // R14 table perf: measured up front by fitRows
    if (!W || !H) return [];
    const [cre, pw, oth, land] = ['cre', 'pw', 'oth', 'land'].map(n => field.querySelector(`[data-row="${n}"]`));
    const back = field.querySelector('.tw-band-back');
    const lst = !!ctx.phone?.landStack(field, land, paying);   // R28 phone: the lands as one stack ("Lands 7"): one card wide
    const uc = unitsOf(cre, paying), up = unitsOf(pw, paying), uo = unitsOf(oth, paying), ul = lst ? 1 : unitsOf(land, paying);
    const nc = cre.children.length, np = pw.children.length, nb = oth.children.length + (lst ? 1 : land.children.length);
    const nf = nc + np, uf = uc + up;
    const hasTop = nf > 0, hasBottom = nb > 0;
    const pad = 12;                        // row padding (vertical) and breathing room
    const split = np ? 22 : 0;             // the gap (and divider) before the planeswalkers (R14 table: also with no creatures)
    const OVERLAP_OK = ctx.phone?.active ? 1 : 0.78;
    // R33 layout (owner: "everything needs its own sizing and positions where it's going to stay at, no matter what"):
    // on a desktop a board's geometry follows the window only, never what is in play (fixedField)
    if (!root.classList.contains('tw-m')) return fixedField(field, max, min, W, H, dims, { cre, pw, oth, land, back, uc, up, uo, ul, nc, np });   // a crowded row may overlap ~22% before its cards get smaller (R31 M12: on the phone cards shrink first: overlap hid names)
    // R23 table (owner: the phone on its side is "cramped"): a 915x412 board is ~110 px high and 900 px wide, and the two
    // bands stacked made every card ~24-38 px wide. On a phone on its side the bands may sit side by side in ONE line
    // (creatures, then other permanents and lands: table.css .tw-line1), so the cards take the board's whole height;
    // a board so wide that one line would make its creatures smaller keeps the two bands.
    const fitCw = line1 => {
      const backU = line1 && hasBottom && hasTop ? (uo + ul) * SMALL : 0;   // the back band's share of the line, in creature widths
      const backG = backU ? 6 * Math.max(0, nb - 1) + (uo && ul ? 10 : 0) + 32 : 0;
      const weight = line1 ? 1 : (hasTop ? 1 : 0) + (hasBottom ? (hasTop ? SMALL : 1) : 0) || 1;
      const cwV = (H - pad * (line1 ? 1 : (hasTop ? 1 : 0) + (hasBottom ? 1 : 0)) - 4) / (CH * weight);
      let cw = Math.min(max, cwV);
      if (hasTop) cw = Math.min(cw, (W - pad - split - 6 * (nf - 1) - backG) / ((uf + backU) * OVERLAP_OK));
      let lines = 1;
      if (nc >= 7) {
        const cwV2 = (H - pad * (1 + (hasBottom && !line1 ? 1 : 0)) - 10) / (CH * (2 + (hasBottom && !line1 ? SMALL : 0)));
        const perLine = Math.ceil(nc / 2);
        const cw2 = Math.min(max, cwV2, (W - pad - split - 6 * (perLine + np - 1) - backG) / ((uc / 2 + up + backU) * OVERLAP_OK));
        if (cw2 > cw * 1.15) { cw = cw2; lines = 2; }
      }
      return [cw, lines];
    };
    let [cw, lines] = fitCw(false), line1 = false;
    // R29 (M4, prompts audit): on the phone table, while you pay by hand the lands get a band of their own (in one line with
    // the creatures they were 28 px wide and overlapped to 10 px strips)
    if (root.classList.contains('tw-m-land') && !(paying && ctx.phone?.active && hasTop && ul > 1)) {
      const [c1, n1] = fitCw(true);
      if (c1 >= cw * 0.95 || !hasTop || !hasBottom) { cw = c1; lines = n1; line1 = true; }
    }
    field.classList.toggle('tw-line1', line1);
    cw = Math.max(min, Math.floor(cw / 2) * 2);
    let cwB = hasTop ? cw * SMALL : Math.min(cw, max * 0.72);      // lands alone never get giant
    // R30 (B1): on the phone table, while you pay by hand, the mana sources are the big band (the creatures the small one):
    // the lands you must tap were 22 x 31
    const payBig = !!paying && !!ctx.phone?.active && hasTop && hasBottom;
    if (payBig) { cwB = Math.min(cw, max * 0.8); cw = Math.max(min, Math.floor(cw * SMALL / 2) * 2); }
    // R14 table (owner: "my lands shift left as soon as I put an artifact out"): the back band has fixed zones. Lands
    // (with mana rocks, Round 6) stay centred in front of the player; artifacts, equipment, enchantments and other
    // permanents have their own zone to the LEFT. The lands' size and place depend on the lands only, so a permanent
    // arriving in or leaving the other zone never moves or resizes them (it used to re-centre the band as one group).
    const nl = lst ? 1 : land.children.length, no = oth.children.length;   // R28 phone: lst
    // R19 layout: your back band keeps clear of your life / commander box and the decision panel sideways (fitRows
    // padB, placeBack), so it is sized for that narrower width
    let Wb = W - 2 * (dims?.padB || 0);
    // R23 table: in one line the back band gets what the creatures leave (at least a quarter of the line)
    const frontW = line1 && hasTop ? Math.min(W * 0.75, uf * cw + 6 * (nf - 1) + pad + split) : 0;
    if (line1 && hasTop) Wb = Math.max(W * 0.25, W - frontW - 8);
    if (ul) cwB = Math.min(cwB, (Wb - 2 * pad - 6 * Math.max(0, nl - 1)) / (ul * OVERLAP_OK));
    else if (uo) cwB = Math.min(cwB, ((Wb - pad) / 2 - 22 - 6 * Math.max(0, no - 1)) / (uo * OVERLAP_OK));
    // R23 table: on a phone the field is narrow (325-400 px): the back band's two zones (others left of the centred lands,
    // the same room kept on the right) are sized together so both fit the width; the desktop rule above sized the lands
    // alone, so one artifact next to two tapped lands spilled past the board's left edge and the lands piled up
    const mFit = root.classList.contains('tw-m'), fo = no > 1 ? OVERLAP_OK : 1, fl = nl > 1 ? OVERLAP_OK : 1;
    if (mFit && (ul || uo)) {
      const room = Wb - 2 * pad - (uo && ul ? 20 : 0) - 6 * Math.max(0, nl - 1) - (uo ? (line1 ? 1 : 2) * (12 + 6 * Math.max(0, no - 1)) : 0);
      cwB = Math.max(ctx.phone?.active ? min : min * 0.7, Math.min(cwB, Math.floor(room / (ul * fl + (ul && !line1 && !payBig ? 2 : 1) * uo * fo) / 2) * 2));   // R23 table: one line keeps no empty right zone
    }
    cwB = Math.max(ctx.phone?.active ? min : min * 0.7, Math.floor(cwB / 2) * 2);
    const othNat = uo * cwB + 6 * Math.max(0, no - 1) + 12;
    const landNat = ul * cwB + 6 * Math.max(0, nl - 1) + 12;
    // a crowded back band: the lands give up to half of the space the other zone needs (they overlap more, still centred)
    const landW = Math.min(landNat, uo ? Wb - pad - 20 - (line1 ? 1 : 2) * Math.min(othNat, (Wb - pad) * (line1 ? 0.5 : 0.25)) : Wb - pad);
    const side = line1 ? Math.max(30, Math.min(othNat, Wb - landW - 10)) : Math.max(30, (Wb - landW) / 2 - 12);   // R23 table: one line: [others | lands]
    let cwO = cwB;
    if (uo) cwO = Math.max(ctx.phone?.active ? min : min * 0.7, Math.min(cwB, Math.floor((side - 12 - 6 * Math.max(0, no - 1)) / (uo * (mFit ? fo : OVERLAP_OK)) / 2) * 2));   // R23 table: one card needs no overlap room
    field.classList.toggle('tw-nooth', !uo);
    field.classList.toggle('tw-noland', !ul);
    field.classList.toggle('tw-nopw', !np);
    field.classList.toggle('tw-nocre', !nc);
    field.classList.toggle('tw-noback', !hasBottom);
    cre.classList.toggle('tw-wrap2', lines === 2);
    if (back && back.style.gridTemplateColumns) back.style.gridTemplateColumns = '';   // R14 table: fixed zones (table.css)
    const lmax = Math.floor(landW) + 'px';
    if (land.style.maxWidth !== lmax) land.style.maxWidth = lmax;
    const set = (row, w) => { if (row._cw !== w) { row._cw = w; row.style.setProperty('--cw', w + 'px'); } };
    set(cre, cw); set(pw, cw); set(oth, cwO); set(land, cwB);
    if (lst || land.classList.contains('tw-p2-ltiny')) land.classList.toggle('tw-p2-ltiny', lst && cwB < 40);   // R30b: a pile too narrow for "Lands" shows its count
    // overlap only what still does not fit
    const out = [];
    const pwW = up * cw + 6 * Math.max(0, np - 1);
    // R19 layout (All view, bigboard: an opponent's 10 creatures wrapped onto a THIRD line and spilled over your board):
    // the rows wrap greedily, so with tapped (wider) cards one line can need more than half the width. Two lines are
    // sure to hold the row when each line has room for half of it plus its widest card.
    // (The same sum as the overlap loop in fitRows, then the greedy wrap played through; only if it needs a third line.)
    const creAvail = W - pad - split - (np ? pwW + 12 : 0) - (line1 && hasBottom ? Math.min(Wb, othNat + landNat + 10) + 8 : 0), perLine = Math.ceil(nc / lines);   // R23 table
    let creTotal = uc * cw / lines;
    if (lines === 2 && perLine > 1) {
      const ws = [...cre.children].map(k => k.classList.contains('tw-tapped') ? cw * CH : cw);
      const ovOf = tot => { const o = (tot + 6 * (perLine - 1) - creAvail) / (perLine - 1); return o > 0 ? Math.min(o + 6, tot / perLine * 0.82) : 0; };
      const lineCount = ov => { let n = 1, x = 0; ws.forEach((w, i) => { const add = (i ? w - ov : w) + (x ? 6 : 0); if (x && x + add > creAvail + 0.5) { n++; x = w - (i ? ov : 0); } else x += add; }); return n; };
      if (lineCount(ovOf(creTotal)) > 2) creTotal = (uc * cw + Math.max(...ws)) / 2;
    }
    out.push([cre, creTotal, perLine, creAvail]);
    out.push([pw, pwW, np, np ? Math.max(pwW, W * 0.42) : 0]);
    out.push([oth, uo * cwO, no, side - 12]);   // R14 table: the zone left of the centred lands
    out.push([land, ul * cwB, nl, landW - 12]);
    return out;
  }
  /**
   * QA3 #13 / N24: the opponents' strip and your battlefield share the board height by what they hold. A busy
   * opponent side next to a sparse own board gets up to ~46% of the height (bigger opponent cards), a busy own
   * board with quiet opponents gets more of the centre. Small changes are ignored, so nothing jitters.
   */
  let oppShare = 0;
  function splitBoard(n) {
    const s = ctx.state; if (!s) return;
    const unitsOf = p => (p?.battlefield || []).reduce((u, c) => u + (c.attachedTo != null && !isCreature(c) && !isLand(c) ? 0 : isCreature(c) || isType(c, 'Planeswalker') ? 1 : 0.35), 0);
    const box = $('.tw-opps');
    const shownNames = new Set([...box.querySelectorAll(':scope > .tw-opp:not([hidden])')].map(x => x.dataset.name));
    const live = s.players.filter(p => p.name !== ctx.me && !p.eliminated && (!shownNames.size || shownNames.has(p.name)));
    const oppU = Math.max(0, ...live.map(unitsOf));
    const myU = unitsOf(ctx.player(ctx.me));
    let f = n === 1 ? 33 : n === 2 ? 34 : 33;
    if (oppU > myU + 1.5) f += Math.min(12, (oppU - myU) * 1.4);
    else if (myU > oppU + 1.5) f -= Math.min(5, (myU - oppU) * 0.8);
    const tabs = box.classList.contains('tw-hastabs');
    if (tabs) f += myU < 6 ? 9 : 5;                            // Round 6: the tab strip takes ~50 px of it (R6 QA: and Focus shows one board big)
    f = Math.round(clamp(f, 28, tabs ? 50 : 46));              // your own board never shrinks below its old minimum
    // R33 layout: on a desktop the split follows the number of boards shown only, never what is on them
    if (!root.classList.contains('tw-m')) f = (n === 1 ? 34 : n === 2 ? 36 : 38) + (tabs ? 4 : 0);
    if (oppShare && Math.abs(f - oppShare) < 3) return;
    oppShare = f;
    $('.tw-stage').style.setProperty('--opp-h', f + '%');
  }
  /** Round 6: commander cards as big as their box allows (yours beside your life; opponents' beside their board). */
  function sizeCommand(n) {
    const me = $('.tw-me'), mc = $('.tw-me-cmd');
    if (me && mc) {
      const k = Math.max(1, mc.children.length);
      const capH = Math.max(0, ...[...mc.querySelectorAll('.tw-cmdcap')].map(c => c.offsetHeight)) || 20;
      // Round 8: a small framed window (label 15 px + padding 6 + border 2 + caption gap 4; captions up to --cw + 12 px wide)
      const h = me.clientHeight - 16 - capH - 27, w = k > 1 ? (me.clientWidth - 16 - 8 - 106 - 14) / k - 4 : me.clientWidth - 16 - 8 - 110 - 14 - 12;
      const cw = Math.round(clamp(Math.min(h / CH, w, k > 1 ? 64 : 88), 36, 88));
      if (mc._cw !== cw) { mc._cw = cw; mc.style.setProperty('--cw', cw + 'px'); }
    }
    // Round 8: opponents' commanders are thumbnails in their command box beside the stat strip (partners side by side)
    const cap = n === 1 ? 84 : n === 2 ? 72 : 54;
    for (const panel of root.querySelectorAll('.tw-opp:not(.tw-out):not([hidden])')) {
      const body = panel.querySelector('.tw-opp-body'), oc = panel.querySelector('.tw-opp-cmd');
      if (!body || !oc) continue;
      const k = Math.max(1, oc.children.length);
      const capH = Math.max(0, ...[...oc.querySelectorAll('.tw-cmdcap')].map(c => c.offsetHeight)) || 20;
      const per = Math.round(cap * (k > 1 ? 0.8 : 1) * (oc.querySelector('.tw-cmdslot:not(.tw-cmd-away)') ? 1 : 0.85));   // away: a smaller, dimmed reminder
      const h = body.clientHeight - capH - 33;
      const cw = Math.round(clamp(Math.min(h / CH, per, panel.clientWidth * (k > 1 ? 0.2 : 0.12) / k), 30, per));
      if (oc._cw !== cw) { oc._cw = cw; oc.style.setProperty('--cw', cw + 'px'); }
    }
  }
  function fitRows() {
    const paying = isPaying();
    const n = Number($('.tw-opps').dataset.n) || 1;
    placeOppTabs();   // R23 table
    splitBoard(n);
    sizeCommand(n);
    // R14 table (perf worker's measurement: 16-20 forced layouts per update on big boards): read every size first, in
    // one layout pass, then write. Each field used to read its size right after the previous field's style writes.
    const myF = $('.tw-myfield');
    const oppFs = [...root.querySelectorAll('.tw-opp:not(.tw-out):not([hidden]) .tw-oppfield')];
    const dims = new Map([myF, ...oppFs].filter(Boolean).map(f => [f, { W: f.clientWidth, H: f.clientHeight }]));
    // R19 layout (owner: the lands / artifacts row must never reach under your life / commander box or the decision
    // panel; "it narrows instead"): your back band sits between them, centred under your creatures (equal margins)
    if (myF && dims.get(myF).W && !root.classList.contains('tw-m-port') && !root.classList.contains('tw-m-land')) {   // R23 table: one line on a phone on its side   // R21 mtable: upright, your life row and the panel are below the board
      const fr = myF.getBoundingClientRect(), me = $('.tw-me'), act = $('.tw-actions');
      const l = me && me.offsetWidth ? me.getBoundingClientRect().right + 10 - fr.left : 0;
      const r = act && act.offsetWidth ? fr.right - (act.getBoundingClientRect().left - 10) : 0;
      // R33 layout: the side boxes grow with a long question (the decision panel); the band's margins only ever widen
      // while the window and board keep their size, so the lands never slide back and forth during a game
      const pb = Math.round(Math.max(0, Math.min(fr.width * 0.3, Math.max(l, r)))), pk = Math.round(fr.width) + 'x' + Math.round(fr.height);
      if (root._padBKey !== pk) { root._padBKey = pk; root._padB = 0; }
      root._padB = Math.max(root._padB, pb);
      dims.get(myF).padB = root._padB;
      const bb = myF.querySelector('.tw-band-back')?.getBoundingClientRect();
      dims.get(myF).clear = !!(bb && bb.height && me && me.offsetHeight && bb.bottom <= me.getBoundingClientRect().top - 4);
    }
    const mid = $('.tw-mid'), field = myF;
    const bottom = $('.tw-bottom');   // R6 QA: the detail panel ends above your hand and the decision dock
    const bottomH = bottom ? bottom.offsetHeight : 0;
    const toastTop = mid && field ? (mid.offsetTop + 46 + (root.classList.contains('tw-m-port') && !$('.tw-stack').classList.contains('tw-empty') ? 62 : 0)) + 'px' : '';   // R23 table2: below the stack bar
    const toastLeft = mid && field ? (field.offsetLeft + mid.offsetLeft + field.offsetWidth / 2) + 'px' : '';
    const handM = measureHand();
    const small = root.classList.contains('tw-m');   // R21 mtable: a phone's board may take smaller cards than a desktop's minimum
    const pmin = ctx.phone?.active ? 44 : null;   // R31 (3): on the phone no board card under 44 px wide (a row scrolls instead)
    const jobs = [...sizeField(myF, 130, pmin ?? (small ? 30 : 54), paying, dims.get(myF))];
    // #13 / R2-1: shown live opponents only (eliminated seats are slim strips or tabs); bigger cards when fewer show
    // R33 layout (owner: "look at my battlefield compared to the other people's: my cards are so super small"): on a desktop
    // an opponent's cards are never bigger than your own
    const myCw = !small && myF ? myF.querySelector('[data-row="cre"]')?._cw : 0;
    const oppMax = Math.min(n === 1 ? 150 : n === 2 ? 126 : 110, myCw || Infinity);
    const oppJobs = [];
    for (const f of oppFs) { const j = sizeField(f, oppMax, pmin ?? (small ? 26 : 40), false, dims.get(f)); if (j.length) oppJobs.push(j); }
    // consistent sizes: every opponent's front band (and back band) uses the same width, the smallest that fits
    if (oppJobs.length > 1) {
      const minOf = idx => Math.min(...oppJobs.flatMap(j => idx.map(k => j[k]?.[0]?._cw || Infinity)));
      const cwF = minOf([0, 1]), cwO = minOf([2]), cwL = minOf([3]);   // R14 table: lands and the other zone sized apart
      for (const j of oppJobs) {
        j.forEach(([row], i) => {
          const w = i < 2 ? cwF : i === 2 ? cwO : cwL;
          if (!Number.isFinite(w) || row._cw === w) return;
          j[i][1] = j[i][1] * w / row._cw;         // total width scales with the card width
          row._cw = w; row.style.setProperty('--cw', w + 'px');
        });
      }
    }
    for (const j of oppJobs) jobs.push(...j);
    // R2-21: toasts sit centre-top of the board area (under the opponents' panels, over your battlefield)
    if (bottom && root._bottomH !== bottomH) { root._bottomH = bottomH; root.style.setProperty('--tw-bottom-h', (bottomH + 6) + 'px'); }
    if (toastTop && root._toastPos !== toastTop + toastLeft) {   // below the stop banner
      root._toastPos = toastTop + toastLeft;
      root.style.setProperty('--toast-top', toastTop);
      root.style.setProperty('--toast-left', toastLeft);
    }
    for (const [r, total, count, avail] of jobs) {
      const gap = 6;
      // 2026-12-18 (QA: crowded opponents' rows spilled past their panel, over the next player's commander box): on a
      // desktop an opponent's row that does not fit even at the most overlap (82%, below) is "tight": every card shows
      // the same strip (a tapped card's extra width goes under the next card, table.css .tw-tight) and, only if that is
      // still too wide, its cards get smaller, in a row that keeps its height (nothing else moves). The row always
      // stays inside the panel. Your own board never shrinks (R33 layout); rows that fit are unchanged.
      if (!small && count > 1 && r._cw && r.closest('.tw-oppfield')) {
        const base = r._cw, g = 4;   // .tw-oppfield .tw-row gap
        const tight = total * (1 - 0.82 * (count - 1) / count) + g * (count - 1) > avail + 0.5;
        let key = '';
        if (tight) {
          const lastT = r.lastElementChild?.classList.contains('tw-tapped') ? CH - 1 : 0;
          const cwS = Math.min(base, Math.max(16, Math.floor((avail - g * (count - 1)) / (count + lastT - 0.88 * (count - 1)) / 2) * 2));
          const v = Math.min(cwS + g - 2, Math.max(0, (cwS * (count + lastT) + g * (count - 1) - avail) / (count - 1))).toFixed(1) + 'px';   // (at the smallest size a strip may get thinner, never under 2 px)
          key = cwS + '/' + base + '/' + v;
          if (r._cwK !== key) {
            r.style.setProperty('--cw', cwS + 'px');
            r.style.height = cwS < base ? Math.round(base * CH + 8) + 'px' : '';
            r._ov = v; r.style.setProperty('--ov', v);
          }
        } else if (r._cwK) { r.style.setProperty('--cw', base + 'px'); r.style.height = ''; }
        if (r.classList.contains('tw-tight') !== tight) r.classList.toggle('tw-tight', tight);
        r._cwK = key;
        if (tight) { if (!r.classList.contains('tw-squeezed')) r.classList.add('tw-squeezed'); continue; }
      }
      const over = count > 1 ? (total + gap * (count - 1) - avail) / (count - 1) : 0;
      // R31 (3): on the phone at least 44 px of each card shows; what still does not fit scrolls the row sideways
      const vmax = pmin && r._cw ? Math.max(0, r._cw - pmin) : Infinity;
      const v = (over > 0 ? Math.min(over + gap, total / count * 0.82, vmax) : 0).toFixed(1) + 'px';
      if (pmin) r.classList.toggle('tw-p2-rscroll', over > 0 && over + gap > vmax);
      if (r._ov !== v) { r._ov = v; r.style.setProperty('--ov', v); }   // R14 table perf: write only what changed
      r.classList.toggle('tw-squeezed', over > 0);
    }
    // R23 table2: on a phone, a board whose cards are hard to read offers its overview (the magnifier chip, table.css)
    if (small) for (const f of [myF, ...oppFs]) {
      if (!f) continue;
      const crowded = [...f.querySelectorAll(':scope > .tw-band > [data-row]')].some(r => r.children.length && (r._cw || 99) < (r.dataset.row === 'cre' || r.dataset.row === 'pw' ? 46 : 36));
      const host = f === myF ? $('.tw-mid') : f.closest('.tw-opp');
      if (host && host.classList.contains('tw-crowded') !== crowded) host.classList.toggle('tw-crowded', crowded);
    }
    layoutHand(handM);
    placeBack(myF, myF && dims.get(myF).padB);
    if (ctx.state?.stack?.length) fitStackText();   // R19 layout: the stack's room changes with the window
  }

  /**
   * R19 layout (owner: "the lands / artifacts row sits right under the creatures, almost touching, then a big empty
   * gap down to the hand"): your battlefield spreads its two bands evenly between the top of your board and the top
   * of your hand's arc (which sits lower than the board's own box): the same gap above the creatures, between the
   * creatures and the lands / artifacts row, and between that row and the hand (table.css: auto margins and a spacer
   * whose bottom margin is --hand-dy). Sideways the row stays between your life / commander box and the decision
   * panel (padB from fitRows: equal margins, so the lands stay centred under the creatures; sizeField squeezes the
   * row to that width). Should its cards still reach beside one of those boxes (the "Playable now" tray), the bottom
   * point is raised just enough that the row ends above it (gaps stay equal). One layout read after the writes above.
   */
  function placeBack(f, padB = 0) {
    if (!f) return;
    const hand = $('.tw-hand'), back = f.querySelector('.tw-band-back'), front = f.querySelector('.tw-band-front');
    const mx = (padB || 0) + 'px';   // sideways: between your life / commander box and the decision panel (fitRows)
    if (back && back._mx !== mx) { back._mx = mx; back.style.marginLeft = back.style.marginRight = mx; }
    // R21 mtable: upright on a phone / tablet the decision panel, your life row and the hand are all below the board
    if (root.classList.contains('tw-m-port') || root.classList.contains('tw-m-land')) { if (f._handDy !== '0px') { f._handDy = '0px'; f.style.setProperty('--hand-dy', '0px'); } return; }
    const fr = f.getBoundingClientRect();
    if (!fr.height || !back || !front) return;
    // the boxes beside the hand that the row's cards would reach down beside (only those the cards overlap sideways)
    let bl = Infinity, br = -Infinity;
    // R33 layout: on a desktop the band's own box (fixed zones) decides, not where its cards happen to reach this turn
    if (!root.classList.contains('tw-m')) { const q = back.getBoundingClientRect(); if (q.width) { bl = q.left; br = q.right; } }
    else for (const c of back.querySelectorAll(':scope > .tw-row > .tw-card')) { const q = c.getBoundingClientRect(); if (q.width) { bl = Math.min(bl, q.left); br = Math.max(br, q.right); } }
    const side = [$('.tw-me'), $('.tw-actions'), $('.tw-playzone:not([hidden])')].filter(e => e && e.offsetHeight).map(e => e.getBoundingClientRect())
      .filter(r => r.right > bl - 10 && r.left < br + 10);
    const sideTop = side.length ? Math.min(...side.map(r => r.top)) : Infinity;
    // the top of the arc at rest: the hand's cards sit on its bottom edge, the middle one highest (layoutHand: --fan-y)
    let handTop = Infinity;
    // R33 layout: on a desktop a fixed line a quarter down the hand's area (the arc's top moved with every card drawn)
    if (hand && hand.offsetHeight && !root.classList.contains('tw-m')) { const hr = hand.getBoundingClientRect(); handTop = hr.top + hr.height * 0.25; }
    else if (hand && hand.offsetHeight) {
      const hr = hand.getBoundingClientRect();
      for (const k of hand.children) {
        if (!k.offsetHeight) continue;
        handTop = Math.min(handTop, hr.top + k.offsetTop + k.offsetHeight * 0.03 + (parseFloat(k.style.getPropertyValue('--fan-y')) || 0));
      }
    }
    if (!Number.isFinite(handTop)) handTop = Number.isFinite(sideTop) ? sideTop : fr.bottom;
    const cs = getComputedStyle(f), top0 = fr.top + parseFloat(cs.paddingTop), fh = front.offsetHeight, bh = back.offsetHeight;
    let floor = Math.max(handTop - 2, fr.bottom - parseFloat(cs.paddingBottom));
    // the row would end beside the side boxes: lift the bottom point so it ends 8 px above them (the gaps stay equal)
    const S = sideTop - 8;
    if (bh && floor - (floor - top0 - fh - bh) / 3 > S) floor = Math.max(fr.bottom - parseFloat(cs.paddingBottom), (3 * S - top0 - fh - bh) / 2);
    let dy = Math.round(floor - (fr.bottom - parseFloat(cs.paddingBottom))) + 'px';
    // R33 layout: the drop only ever goes up while the window and board keep their size (the hand's fan and the cards
    // beside the side boxes changed it card by card, so the back band bobbed up and down during a game)
    const dk = Math.round(fr.width) + 'x' + Math.round(fr.height);
    if (f._dyKey !== dk) { f._dyKey = dk; f._dyMin = Infinity; }
    f._dyMin = Math.min(f._dyMin, parseFloat(dy));
    dy = f._dyMin + 'px';
    if (f._handDy !== dy) { f._handDy = dy; f.style.setProperty('--hand-dy', dy); }
  }

  function handScale() {
    try { return { sm: 0.85, md: 1, lg: 1.2 }[JSON.parse(localStorage.getItem('app.settings') || '{}').cardSize] || 1; } catch { return 1; }
  }
  // ---------------------------------------------------------------- R11: "Playable now" (play from other zones)
  // Cards Forge lets you play right now from exile, a graveyard or the top of a library (Jeska's Will, flashback,
  // Future Sight, Gonti...): the priority options that carry "playFrom". They sit in a small tray in the left part of
  // the hand's area (the hand fans in the rest), as real table cards: the usual glow, click to play, hover preview,
  // right-click to inspect. The tray keeps its cards through the casting questions (targets, modes, payment) and
  // empties at the next priority without such cards, or when the turn changes.
  function pzTag(f) {
    const other = f.mine === false && f.owner;
    const zone = f.zone === 'Library' ? (other ? `Top of ${f.owner}'s library` : 'Top of library')
      : other ? `${f.owner}'s ${String(f.zone).toLowerCase()}` : f.zone;
    const how = f.how && f.how !== 'May play' ? f.how : '';
    const until = f.until ? f.until.charAt(0).toLowerCase() + f.until.slice(1) : '';
    return [zone, how, until].filter(Boolean).join(' · ');
  }
  /**
   * R15 table-visual (engine.md "the tray goes stale between priority questions"): with no question open, the tray
   * keeps only the cards still where Forge offered them: in that exile or graveyard, or (top of a library) not seen in
   * any other zone yet. A card you cast, or one an opponent exiled from a graveyard, goes at once instead of at your
   * next priority. Casting questions (targets, modes, payment) keep the tray as it is, as before.
   */
  function pzStill(list) {
    const s = ctx.state; if (!s) return [...list.children].map(w => w._o).filter(Boolean);
    const inZone = (z, id) => (s.players || []).some(p => (p[z] || []).some(c => c.id === id));
    const elsewhere = id => ['hand', 'battlefield', 'graveyard', 'exile', 'command'].some(z => inZone(z, id)) || (s.stack || []).some(it => it.source?.id === id);
    return [...list.children].map(w => w._o).filter(o => {
      if (!o || !o.card) return false;
      const z = String(o.playFrom?.zone || '').toLowerCase();
      if (z === 'exile' || z === 'graveyard') return inZone(z, o.card.id);
      if (z === 'library') return !elsewhere(o.card.id);
      return true;                       // a zone the state does not list: keep it until the next priority question
    });
  }
  /**
   * R15 final-table: why a tray card can't be played right now ('' = it can, or the table can't tell). An option of the
   * open priority question: only when Forge thinks you can't pay for it. A card listed by permission only (not offered now):
   * the timing (land, sorcery speed), else "no legal target or a condition". Between questions nothing is guessed.
   */
  function pzWhy(o, d) {
    const st = ctx.state; if (!st) return '';
    const pri = d && d.kind === 'priority';
    if (!o.perm) {
      const real = pri ? d.options.filter(x => x.card?.id === o.card.id && !x.mana && x.kindOf !== 'mana') : [o];
      return real.length && real.every(x => x.affordable === false) ? "Can't afford it now" : '';
    }
    const c = ctx.findCard(o.card.id) || o.card;
    const mine = st.activePlayer === ctx.me, main = /^MAIN/.test(st.phase || ''), empty = !(st.stack || []).length;
    if (isLand(c) && !isCreature(c)) {
      if (!mine) return 'Lands only on your turn';
      if (!main || !empty) return 'Lands only in your main phase, with an empty stack';
      return pri ? 'You already played a land this turn' : '';
    }
    const flash = o.perm.flash || (c.keywords || []).some(k => /^flash$/i.test(String(k)));
    if (!isType(c, 'Instant') && !flash && !(mine && main && empty)) return 'Only at sorcery speed (your main phase, empty stack)';
    return pri ? "Can't be cast right now (no legal target, or a condition isn't met)" : '';
  }
  // 0.3.3 (hunt): in a tray that scrolls, the reason of the card under the mouse stands in the heading (its bubble was cut off)
  $('.tw-pz-cards').addEventListener('pointerover', e => { $('.tw-pz-head').dataset.why = e.target.closest?.('.tw-pz-item')?.dataset.why || ''; });
  $('.tw-pz-cards').addEventListener('pointerleave', () => { $('.tw-pz-head').dataset.why = ''; });
  ctx.trayWhy = id => { const w = pzWraps.get(id); return w && w.isConnected && w._o?.perm ? w.dataset.why || '' : ''; };   // R15 final-table: decide.whyNot
  ctx.renderPlayZone = d => {
    const box = $('.tw-playzone'), list = box.querySelector('.tw-pz-cards'), hand = $('.tw-hand');
    const turn = ctx.state?.turn;
    let items = null;
    if (d && d.kind === 'priority') {
      const by = new Map();
      for (const o of d.options) if (o.playFrom && o.card && !o.mana && o.kindOf !== 'mana' && !by.has(o.card.id)) by.set(o.card.id, o);
      items = [...by.values()];
      pzTurn = turn;
    } else if (turn !== pzTurn || (ctx.isOut && ctx.isOut())) items = [];
    else if (!d) items = pzStill(list);   // R15 table-visual: between questions, a card that left its zone leaves the tray
    // R15 final-table (acceptance F4: a Counterspell exiled by Light Up the Stage never showed): plus every card you may play
    // by an effect's permission (state "mayPlay"), castable right now or not, until the permission ends; a "May play" card
    // that is no longer in that list leaves (its permission ended). Not castable now: dimmed, the reason on hover.
    const perm = ctx.player(ctx.me)?.mayPlay;   // absent from an older server: the tray works as before
    if (items && Array.isArray(perm) && !(ctx.isOut && ctx.isOut())) {
      const ids = new Set(perm.map(e => e.card?.id));
      items = items.filter(o => !o.perm && !(o.playFrom?.how === 'May play' && o.playFrom?.zone !== 'Hand' && !ids.has(o.card.id)));
      const have = new Set(items.map(o => o.card.id));
      for (const e of perm) if (e.card && e.playFrom && !have.has(e.card.id)) { have.add(e.card.id); items.push({ card: e.card, playFrom: e.playFrom, perm: e }); }
    }
    // R31 (8): on the phone "Playable now" lists only what can be played now (a dimmed card you can't afford read as playable)
    if (items && ctx.phone?.active) items = items.filter(o => !pzWhy(o, d));
    if (items) {
      const els = items.map(o => {
        let w = pzWraps.get(o.card.id);
        if (!w) { w = el('div', 'tw-pz-item'); w.append(el('span', 'tw-pz-tag')); pzWraps.set(o.card.id, w); }
        w._o = o;   // R15 table-visual: what it was offered as (zone, owner), for pzStill
        const ce = cards.get(ctx.findCard(o.card.id) || o.card);
        if (ce.parentNode !== w) w.prepend(ce);
        const tag = pzTag(o.playFrom);
        const t = w.querySelector('.tw-pz-tag');
        if (t.textContent !== tag) { t.textContent = tag; t.title = tag; }
        const why = pzWhy(o, d);   // R15 final-table
        w.classList.toggle('tw-pz-dim', !!why);
        if ((w.dataset.why || '') !== why) { if (why) w.dataset.why = why; else delete w.dataset.why; }
        return w;
      });
      replaceIfChanged(list, els);
      for (const [id, w] of pzWraps) if (!w.isConnected) pzWraps.delete(id);
    }
    const n = list.children.length, on = n > 0;
    if (on) {   // cards as big as the tray's share of the hand area allows (at most ~40% of it)
      const avail = Math.max(120, hand.clientWidth * 0.4) - 14 - (n - 1) * 6;
      box.style.setProperty('--cw', clamp(avail / n, 40, Math.min(84, (hand.clientHeight - 44) / 1.396)).toFixed(1) + 'px');
    }
    const was = !box.hidden;
    box.hidden = !on;
    // 0.3.3 (hunt): what still does not fit scrolls inside the tray (table.css .tw-pz-scroll; the wheel handler below)
    // (measured without it, a scrolling row's cards don't shrink the last pixel; and by the last card, not its glow, against the tray's padding)
    const left = list.scrollLeft;
    list.classList.remove('tw-pz-scroll');
    if (on && !ctx.phone?.active && list.lastElementChild.getBoundingClientRect().right > list.getBoundingClientRect().right + 6) { list.classList.add('tw-pz-scroll'); list.scrollLeft = left; }
    hand.classList.toggle('tw-has-pz', on);
    const w = on ? box.offsetWidth : 0;
    if (was !== on || hand._pzw !== w) { hand._pzw = w; hand.style.setProperty('--pz-w', w + 'px'); layoutHand(); }
  };

  /** The hand fans out inside its own area: big hands overlap more and, past a point, get smaller (QA #22). */
  /** R14 table perf: the hand's sizes, read together with the other reads of fitRows. */
  function measureHand() {
    const hand = $('.tw-hand'), cs = getComputedStyle(hand);
    return { pad: parseFloat(cs.paddingLeft) + parseFloat(cs.paddingRight), padY: parseFloat(cs.paddingTop) + parseFloat(cs.paddingBottom), cw: hand.clientWidth, ch: hand.clientHeight, rw: root.clientWidth };
  }
  function layoutHand(m) {
    const hand = $('.tw-hand');
    const kids = [...hand.children];
    const n = kids.length, mid = (n - 1) / 2;
    m = m || measureHand();
    if (root.classList.contains('tw-m')) {
      // R21 mtable: on a phone / tablet the hand is one flat row of big cards (as tall as the hand area allows); a crowded
      // hand overlaps until 44 px (or half) of each card shows, then scrolls sideways (a swipe; touch-action pan-x)
      const W = m.cw - m.pad - (ctx.phone?.active ? 10 : 2);   // R29 (M10): on the phone table the last card's ring / glow stays inside too
      // R30 (M3): upright, the phone table's hand takes the board height it needs: one row of up to 5 cards, else two (three
      // past 12) rows of whole, side-by-side cards as wide as the screen allows (they were 93 x 130, half covered, under
      // 600 px of empty board)
      const port = !!ctx.phone?.active && root.classList.contains('tw-m-port');
      // (rows only while the boards are light: they keep the room their cards need)
      const shownOpp = $('.tw-opps > .tw-opp:not([hidden])')?.dataset.name;
      const busy = [ctx.me, shownOpp].reduce((k, nm) => k + (ctx.player(nm)?.battlefield || []).filter(c => !isLand(c)).length, 0);
      const maxRows = busy <= 2 ? 3 : busy <= 5 ? 2 : 1;
      const rows = !port ? 1 : Math.min(maxRows, n <= 5 ? 1 : n <= 12 ? 2 : 3);
      hand.classList.toggle('tw-p2-hrows', port && rows > 1);
      if (port && rows === 1 && n > 5) root.style.removeProperty('--p2-hand-h');
      if (port && (rows > 1 || n <= 5)) {
        const per = Math.max(1, Math.ceil(n / rows));
        const perRowH = innerHeight * (rows === 1 ? 0.2 : rows === 2 ? 0.165 : 0.13);
        const cwP = Math.max(52, Math.floor(Math.min((W - 4 * (per - 1)) / per, perRowH / CH, 150 * Math.min(handScale(), 1.1))));
        const hh = Math.ceil(rows * cwP * CH + (rows - 1) * 6 + (m.padY || 0) + 8) + 'px';
        if (root.style.getPropertyValue('--p2-hand-h') !== hh) root.style.setProperty('--p2-hand-h', hh);
        hand.classList.remove('tw-hand-scroll', 'tw-squeezed');
        hand.style.setProperty('--cw', cwP + 'px');
        hand.style.setProperty('--ov', rows > 1 ? '0px' : (n > 1 ? Math.max(-4, (n * cwP - W) / (n - 1)) : 0).toFixed(1) + 'px');
        kids.forEach((k, i) => { k.style.setProperty('--fan-r', '0deg'); k.style.setProperty('--fan-y', '0px'); k.style.zIndex = i + 1; });
        return;
      }
      if (root.style.getPropertyValue('--p2-hand-h')) root.style.removeProperty('--p2-hand-h');
      // R30b (M3): on its side the phone table's hand takes the height the boards leave free: what the two boards shown
      // need (a creature band about 64 px wide cards, a lands / others band smaller) is measured from what is on them, the
      // rest goes to the hand, as one row of bigger cards or two rows of whole cards (no overlap), whichever shows more
      if (ctx.phone?.active && root.classList.contains('tw-m-land')) {
        const stage = $('.tw-stage'), scs = getComputedStyle(stage);
        const stageH = stage.clientHeight - parseFloat(scs.paddingTop) - parseFloat(scs.paddingBottom) - 44 - 3 * 2;
        const need = f => {
          if (!f) return 0;
          // one band per board: its cards at up to 64 px (58 while four or fewer; lands as one pile), smaller when many share the width, and a
          // second line's worth once even 46 px cards no longer fit side by side
          const k = r => f.querySelector(`[data-row="${r}"]`)?.children.length || 0;
          const items = k('cre') + k('pw') + k('oth') + (k('land') ? 1 : 0);
          if (!items) return 0;
          const each = (f.clientWidth || 400) / items - 8;
          return Math.max(46, Math.min(items <= 4 ? 58 : 64, each)) * CH * (each < 46 ? 1.6 : 1) + 24;
        };
        const oppF = $('.tw-opps > .tw-opp:not([hidden]) .tw-oppfield'), myF = $('.tw-myfield');
        const base = Math.min(128, Math.max(84, (stageH + 50) * 0.31));
        const free = Math.max(base, Math.min(stageH * 0.62, stageH - Math.max(70, need(oppF)) - Math.max(60, need(myF))));
        const padY = (m.padY || 0) + 6, sc = Math.min(handScale(), 1.1), maxCw = 132 * sc;
        // (one row never so big that its cards must scroll sideways: at least half of each card shows)
        const cw1 = Math.max(52, Math.min(maxCw, (free - padY) / CH, n > 1 ? W / (1 + (n - 1) * 0.58) : maxCw));
        const vis1 = n > 1 ? Math.min(cw1, (W - cw1) / (n - 1)) : cw1;           // what of each card shows in one row
        const per = Math.ceil(n / 2);
        const cw2 = n >= 6 ? Math.max(52, Math.min(maxCw, (W - 4 * (per - 1)) / per, (free - padY - 6) / (2 * CH))) : 0;
        const two = cw2 > 0 && (W - 4 * (per - 1)) / per >= cw2 && cw2 >= Math.min(cw1, vis1 * 1.6) * 0.95;   // (two rows, never three)
        const useH = Math.ceil(Math.max(base, two ? 2 * cw2 * CH + 6 + padY + 2 : cw1 * CH + padY + 2));
        const hv = useH + 'px';
        hand.classList.toggle('tw-p2-hrows', two);
        if (root.style.getPropertyValue('--p2-hand') !== hv) { root.style.setProperty('--p2-hand', hv); requestAnimationFrame(() => fitRows()); }
        if (two) {
          hand.classList.remove('tw-hand-scroll', 'tw-squeezed');
          hand.style.setProperty('--cw', Math.floor(cw2) + 'px'); hand.style.setProperty('--ov', '0px');
          kids.forEach((k, i) => { k.style.setProperty('--fan-r', '0deg'); k.style.setProperty('--fan-y', '0px'); k.style.zIndex = i + 1; });
          return;
        }
        m = { ...m, ch: useH };
      } else if (root.style.getPropertyValue('--p2-hand')) { root.style.removeProperty('--p2-hand'); hand.classList.remove('tw-p2-hrows'); }
      // R27 layout: the room under the hand's top padding (mlayout.css: headroom for the playable lift), and never taller
      // than that room (Large card size made the row's cards taller than the row: their tops were cut off)
      const room = (m.ch - (m.padY || 0) - 4) / CH;
      const cw = Math.min(clamp(room, 52, 140) * Math.min(handScale(), 1.1), Math.max(52, room));
      const strip = Math.max(44, cw * 0.5);
      let ov = n > 1 ? Math.max(-4, (n * cw - W) / (n - 1)) : 0;
      const scroll = n > 1 && cw - ov < strip;
      if (scroll) ov = cw - strip;
      hand.classList.toggle('tw-hand-scroll', scroll);
      hand.style.setProperty('--cw', cw.toFixed(1) + 'px');
      hand.style.setProperty('--ov', ov.toFixed(1) + 'px');
      hand.classList.toggle('tw-squeezed', ov > 0.5);
      kids.forEach((k, i) => { k.style.setProperty('--fan-r', '0deg'); k.style.setProperty('--fan-y', '0px'); k.style.zIndex = i + 1; });
      return;
    }
    // clientWidth includes the side padding (30 px each side; more on the left while the "Playable now" tray is shown)
    const pad = m.pad;
    const W = m.cw - (pad || 60) - 4, H = m.ch;
    // R6 QA (audit gap 5): Settings → Card size (app.settings cardSize) scales your hand: Small .85, Medium 1, Large 1.2
    const k = handScale();
    let cw = Math.max(70 * k, Math.min(136 * k, m.rw * 0.074 * k, (H - 6) / CH * 1.02 * k));
    const step = n > 1 ? Math.min(5, 28 / n) : 0;
    const maxAng = step * mid * Math.PI / 180;
    // the outer cards swing out around a point below the hand: keep that swing inside too
    const swing = cw * CH * 1.3 * Math.sin(maxAng) + cw * (1 - Math.cos(maxAng)) / 2;
    const usable = Math.max(cw, W - 2 * swing);
    let ov = n > 1 ? Math.max(cw * 0.14, (n * cw - usable) / (n - 1)) : 0;
    // 0.3.3 (fb-0051): a hand past ten cards shrank to 56 px cards with 22 px slivers, unreadable. It keeps its card size and
    // shows at least 46 px of each card (the name's start, the cost of the next); what does not fit is scrolled to, with a
    // button and a count at each end
    const big = n > 10, STRIP = big ? Math.round(46 * k) : 22;
    if (!big && n > 1 && ov > cw * 0.62) {               // too crowded: shrink the cards so at least 38% of each shows
      cw = Math.max(56, usable / (n * 0.38 + 0.62));
      ov = Math.max(cw * 0.14, (n * cw - usable) / (n - 1));
    }
    // R14 final: a huge hand (60 cards) used to overlap down to 9.5 px strips. Each card now keeps a 22 px strip;
    // the hand lies flat (no fan) and scrolls sideways instead (the wheel scrolls it too)
    const scroll = n > 1 && cw - ov < STRIP;
    if (scroll) ov = cw - STRIP;
    hand.classList.toggle('tw-hand-scroll', scroll);
    hand.style.setProperty('--cw', cw.toFixed(1) + 'px');
    hand.style.setProperty('--ov', ov.toFixed(1) + 'px');
    hand.classList.toggle('tw-squeezed', n > 1 && ov > cw * 0.14 + 0.5);
    kids.forEach((k, i) => {
      const d = i - mid;
      k.style.setProperty('--fan-r', (scroll ? 0 : d * step).toFixed(2) + 'deg');
      k.style.setProperty('--fan-y', (scroll ? 0 : Math.abs(d) * Math.abs(d) * step * 0.55).toFixed(1) + 'px');
      k.style.zIndex = i + 1;
    });
    hand._row = { step: cw - ov, wide: n * (cw - ov) + ov + pad };
    handNav();
  }
  /** 0.3.3 (fb-0051): how many cards lie past each end of a hand that scrolls; a click goes there. */
  let handBtns = null, handRaf = 0;
  function handNav() {
    const hand = $('.tw-hand'), on = hand.classList.contains('tw-hand-scroll') && !root.classList.contains('tw-m');
    if (!handBtns) {
      if (!on) return;
      handBtns = [-1, 1].map(dir => {
        const b = el('button', `tw-handnav ${dir < 0 ? 'tw-handnav-l' : 'tw-handnav-r'}`);
        b.onclick = e => { e.stopPropagation(); hand.scrollBy({ left: dir * hand.clientWidth * 0.7, behavior: 'smooth' }); };
        hand.after(b);
        return b;
      });
      hand.addEventListener('scroll', () => { if (!handRaf) handRaf = requestAnimationFrame(() => { handRaf = 0; handNav(); }); }, { passive: true, signal });
    }
    if (!on) { for (const b of handBtns) b.hidden = true; return; }
    // (from the sizes just set, not measured: the cards are still gliding to their places)
    const { step, wide } = hand._row || { step: 46, wide: hand.scrollWidth };
    const max = wide - hand.clientWidth, x = hand.scrollLeft;
    const left = x < 4 ? 0 : Math.max(1, Math.round(x / step)), right = max - x < 4 ? 0 : Math.max(1, Math.round((max - x) / step));
    [left, right].forEach((c, i) => {
      const b = handBtns[i];
      b.hidden = !c;
      const t = i ? `${c} ›` : `‹ ${c}`;
      if (b.textContent !== t) { b.textContent = t; b.title = `${c} more card${c > 1 ? 's' : ''} in your hand this way (the mouse wheel scrolls too)`; b.setAttribute('aria-label', `${c} more card${c > 1 ? 's' : ''} to the ${i ? 'right' : 'left'}`); }
    });
  }

  // ---------------------------------------------------------------- me
  function renderMe(s) {
    const p = ctx.player(ctx.me); if (!p) return;
    placeBattlefield($('.tw-myfield'), p, isPaying());
    // QA #6a: cards chosen for the bottom leave the hand at once (Forge's state lags a step behind)
    const hand = ctx.bottomed && !s.turn ? (p.hand || []).filter(c => !ctx.bottomed.has(c.id)) : (p.hand || []);
    if (s.turn && ctx.bottomed) ctx.bottomed = null;
    replaceIfChanged($('.tw-hand'), hand.map(c => cards.get(c)));
    ctx.holdUp.mark();   // R26 mana: the "mana kept open" badge
    touch.refresh();   // R27 touch: a lifted card that left your hand goes back
    const box = $('.tw-me');
    if (!box.firstChild) {
      box.innerHTML = `<div class="tw-me-main"><div class="tw-me-chip" data-player="${esc(p.name)}">
          <div class="tw-av tw-me-av" data-anchor="${esc(p.name)}"><span>${esc(initials('You'))}</span></div>
          <div class="tw-life tw-life-big" title="Your life"><span class="tw-life-n">${fmtNum(p.life)}</span></div>
          <div class="tw-marks tw-me-marks" hidden></div>
          <div class="tw-me-stats"></div>
        </div>
        <div class="tw-pool" title="Floating mana"></div></div>
        <div class="tw-me-cmd" aria-label="Your command zone"></div>`;
      box.querySelector('.tw-life-n')._val = p.life;
      box.querySelector('.tw-me-chip').addEventListener('click', ev => { if (!ev.target.closest('button')) decide.onPlayerClick(ctx.me); }, { signal });
    }
    box.querySelector('.tw-me-chip').classList.toggle('tw-active', s.activePlayer === ctx.me);
    setLife(box.querySelector('.tw-life-n'), p.life);
    setMarks(box.querySelector('.tw-me-marks'), p.eliminated ? '' : marksHtml(p));   // R10: status markers
    const st = box.querySelector('.tw-me-stats');
    const cd = (p.commanderDamage || []).filter(d => d.damage);
    const sig = [p.librarySize, p.graveyard?.length, p.exile?.length, p.poison, JSON.stringify(cd), JSON.stringify(p.counters || {}), p.nextDraw?.id ?? ''].join('|');
    if (st._sig !== sig) {
      st._sig = sig;
      st.innerHTML = `<span class="tw-stat" data-zone="library" data-tip="Library: ${nCards(p.librarySize ?? 0)} left to draw">${icon('library')}${p.librarySize ?? 0}</span>`
        // R19 rules (#11): the top card of your library while you know it (a tutor put it there); only your own view has it
        + (p.nextDraw?.name ? `<span class="tw-stat tw-nextdraw" title="Only you can see this: the top card of your library, the next card you'll draw"><small>Next draw:</small> <b>${esc(p.nextDraw.name)}</b></span>` : '')
        + `<button class="tw-stat tw-zone" data-zone="graveyard" data-tip="Your graveyard: ${nCards(p.graveyard?.length ?? 0)}. Click to see them.">${icon('grave')}${p.graveyard?.length ?? 0}</button>`
        + `<button class="tw-stat tw-zone ${p.exile?.length ? '' : 'tw-zero'}" data-zone="exile" data-tip="Your exile: ${nCards(p.exile?.length ?? 0)}. Click to see them.">${icon('exile')}${p.exile?.length ?? 0}</button>`
        + (p.poison ? `<span class="tw-stat tw-stat-bad" data-tip="Poison counters on you: ${p.poison}. ${ctx.poisonMax() === 15 ? 'Fifteen or more and your team loses.' : 'Ten or more and you lose.'}">${icon('poison')}${p.poison}</span>` : '')
        + Object.entries(p.counters || {}).filter(([k, v]) => v && !(p.status && MARKED_COUNTERS.test(k))).map(([k, v]) => `<span class="tw-stat" data-tip="${esc(k)} counters on you: ${v}">${esc(k)} ${v}</span>`).join('')
        + cd.map(d => `<span class="tw-stat tw-stat-cdmg ${d.damage >= 15 ? 'tw-stat-bad' : ''}" data-tip="Commander damage: ${esc(d.commander)} (${esc(d.owner)}) has dealt you ${d.damage}. 21 from one commander and you lose.">${icon('sword')}${d.damage}<small>/21</small></span>`).join('');
      st.querySelectorAll('.tw-zone').forEach(b => b.onclick = ev => { ev.stopPropagation(); inspect.openZone(`Your ${b.dataset.zone}`, ctx.player(ctx.me)?.[b.dataset.zone] || []); });
      const nd = st.querySelector('.tw-nextdraw');   // R19 rules: hover / right-click shows the card
      if (nd) { nd._card = seenCards.get(p.nextDraw.name) || { name: p.nextDraw.name, id: p.nextDraw.id }; ctx.bindInspect(nd); }
    }
    { const mid = $('.tw-mid'), zc = zoomChip(mid, ctx.me); if (!zc.parentNode) { zc.classList.add('tw-bzoom-me'); mid.append(zc); } }   // R23 table2: board overview (phones, crowded boards): in your battlefield's corner (your life row is full)
    const pool = Object.entries(p.manaPool || {}).flatMap(([k, v]) => Array(v).fill(k));
    const poolEl = box.querySelector('.tw-pool');
    const psig = pool.join('');
    if (poolEl._sig !== psig) {
      poolEl._sig = psig;
      const pip = k => `<i class="tw-pip tw-pip-${/^[WUBRGC]$/.test(k) ? k : 'N'} tw-pip-pop">${esc(k)}</i>`;
      // 0.3.3 (hunt): fourteen red ran out of the panel: from five of a colour (or a dozen in all) one symbol and its count
      poolEl.innerHTML = pool.length ? Object.entries(p.manaPool).filter(([, v]) => v > 0).map(([k, v]) => v >= 5 || (v > 1 && pool.length > 12) ? `<span class="tw-poolx" title="${v} floating">${pip(k)}<b>\u00d7${v}</b></span>` : pip(k).repeat(v)).join('') : '<span class="tw-dim">No floating mana</span>';
    }
    renderCommandZone(box.querySelector('.tw-me-cmd'), p);
  }

  function setLife(node, v) {
    if (node._val === undefined) { node._val = v; node.textContent = fmtNum(v); return; }
    node.parentElement && (node.parentElement.title = Math.abs(v) >= 1e6 ? `Life: ${v.toLocaleString('en-US')}` : node.parentElement.title);   // R14 table: the exact number
    if (node._val !== v) { anim.ticker(node, node._val, v); node._val = v; }
  }

  // ---------------------------------------------------------------- stack
  let stackSeenN = 0;   // R21 mtable
  // R21 mtable: on a phone, choosing a target on the board folds the stack sheet out of the way (the casting card stays as
  // the chip the arrow starts from); a question that targets a stack item keeps it open
  { const sa = arrows.startAim; arrows.startAim = (src, spec) => { const r = sa(src, spec); if (root.classList.contains('tw-m') && !root.classList.contains('tw-m-port') && !arrows.aimState?.focusList?.().some(x => x?.closest?.('.tw-stack'))) $('.tw-stack').classList.add('tw-stack-min'); stackAimOpen(); return r; }; }
  { const so = arrows.stopAim; arrows.stopAim = () => { so(); const st = $('.tw-stack'); if (st.dataset.auto) { delete st.dataset.auto; st.classList.remove('tw-stack-open'); } }; }   // R23 table2
  $('.tw-stack h4').addEventListener('click', () => { if (root.classList.contains('tw-m')) { stackToggle(); arrows.follow(300); } }, { signal });
  // R23 table2: on an upright phone the stack is a one-line bar across the top of your battlefield, which gives it that
  // room (table.css): the sheet covered the right two thirds of your board, and the card an opponent's spell targeted,
  // while the spell waited. A tap on the bar opens the full sheet (tw-stack-open), a tap on its title folds it back; a
  // question that targets a stack item opens it (only the top item is in the bar) and folds it again once answered.
  function stackPort() { return root.classList.contains('tw-m-port'); }
  function stackToggle() {
    const st = $('.tw-stack');
    if (stackPort()) { st.classList.remove('tw-stack-min'); delete st.dataset.auto; st.classList.toggle('tw-stack-open'); }
    else st.classList.toggle('tw-stack-min');
  }
  function stackAimOpen() {
    const st = $('.tw-stack');
    if (!stackPort() || st.classList.contains('tw-stack-open') || !arrows.aimState?.focusList?.().some(x => x?.closest?.('.tw-stack'))) return;
    st.classList.add('tw-stack-open'); st.dataset.auto = '1';
  }
  $('.tw-stack').addEventListener('click', e => {
    const st = $('.tw-stack');
    if (!stackPort() || st.classList.contains('tw-stack-open') || e.target.closest('h4, button, .tw-card')) return;
    stackToggle(); arrows.follow(300);
  }, { signal });

  // ---------------------------------------------------------------- R23 table2: board overview (phones)
  // A board with many permanents makes its cards 20-40 px wide on a phone, in either orientation: too small to read or
  // to hit. On a phone, a board whose cards are that small shows a magnifier chip with its permanent count beside its
  // counts (opponents: in their header; yours: in your battlefield's bottom-right corner). It opens the board as a page of big cards: creatures,
  // planeswalkers / battles, other permanents, lands, identical ones grouped (×N). Cards keep the marks they have on the
  // board, and one you may choose right now (a target, an attacker or blocker, a mana source, an ability) is chosen by
  // tapping it here, exactly like on the board; any other card opens its details (long-press previews, as everywhere).
  // The page follows the game while it is open; × / Back closes it (it is the table's card viewer).
  const ZOOM_SVG = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.5" cy="10.5" r="6.5"/><path d="M15.5 15.5L21 21M7.5 10.5h6M10.5 7.5v6"/></svg>';
  const BO_ACT = ['tw-choosable', 'tw-targetable', 'tw-playable'];
  const BO_MARKS = [...BO_ACT, 'tw-selected', 'tw-attacking', 'tw-blocking', 'tw-defender', 'tw-focus', 'tw-mustatk', 'tw-mustblk', 'tw-willtap', 'tw-paidsrc'];
  function zoomChip(host, name) {
    let b = host._zoom;
    if (!b) {
      b = host._zoom = el('button', 'tw-stat tw-bzoom');
      b.onclick = ev => { ev.stopPropagation(); openBoard(name); };
      b.setAttribute('aria-label', name === ctx.me ? 'See your battlefield with big cards' : `See ${name}’s battlefield with big cards`);
      b.title = 'See this battlefield with big cards';
    }
    const html = ZOOM_SVG + (ctx.player(name)?.battlefield || []).length;
    if (b._h !== html) { b._h = html; b.innerHTML = html; }
    return b;
  }
  function openBoard(name) { boardView = name; renderBoard(true); }
  function closeBoard() { boardView = null; inspect.closeZone(); }
  function renderBoard(first = false) {
    const v = $('.tw-viewer');
    if (!boardView) return;
    if (!first && (v.hidden || !v.querySelector('.tw-boardov'))) { boardView = null; return; }   // closed, or another viewer took it
    const p = ctx.player(boardView);
    if (!p) { closeBoard(); return; }
    const bf = p.battlefield || [];
    const groups = [['Creatures', []], ['Planeswalkers and battles', []], ['Other permanents', []], ['Lands', []]];
    for (const c of bf) groups[isCreature(c) ? 0 : isType(c, 'Planeswalker') || isType(c, 'Battle') ? 1 : isLand(c) ? 3 : 2][1].push(c);
    const oldBody = v.querySelector('.tw-boardov .tw-bo-body');
    const body = el('div', 'tw-bo-body');
    let canPick = false;
    groups.forEach(([title, list], gi) => {
      if (!list.length) return;
      const same = new Map();
      for (const c of list) {
        const real = ctx.visibleEl(c.id);
        const marks = BO_MARKS.filter(m => real?.classList.contains(m));
        const key = [c.name, !!c.tapped, c.power, c.toughness, c.damage, c.loyalty, JSON.stringify(c.counters || {}), c.token ? 1 : 0, (c.attachments || []).length, marks.join(' ')].join('|');
        const g = same.get(key);
        if (g) g.n++; else same.set(key, { c, n: 1, marks });
      }
      body.append(el('h4', 'tw-bo-h', `${esc(title)} <span>${list.length}</span>`));
      const grid = el('div', 'tw-grid' + (gi >= 2 ? ' tw-bo-small' : ''));
      for (const { c, n, marks } of same.values()) {
        const e = cards.copy(c);
        e._boId = c.id;
        for (const m of marks) e.classList.add(m);
        if (marks.some(m => BO_ACT.includes(m))) canPick = true;
        if (n > 1) e.append(el('b', 'tw-bo-n', '×' + n));
        if (c.tapped) e.append(el('span', 'tw-tapbadge', 'Tapped'));
        grid.append(e);
      }
      body.append(grid);
    });
    if (!bf.length) body.append(el('p', 'tw-dim tw-bo-empty', 'No permanents.'));
    const who = boardView === ctx.me ? 'Your battlefield' : `${esc(boardView)}’s battlefield`;
    v.innerHTML = `<div class="tw-viewer-box tw-boardov"><header><h3>${who}</h3><span class="tw-dim">${bf.length} permanent${bf.length === 1 ? '' : 's'}${canPick ? ' · tap a glowing card to choose it' : ''}</span><button class="tw-x" title="Close (Esc)" aria-label="Close">${icon('close')}</button></header></div>`;
    v.firstChild.append(body);
    // a footer within thumb reach: back to the table, and the question's main button (Attack (3), Blocks...) when it has one
    const foot = el('footer', 'tw-bo-foot', `<button class="tw-btn tw-bo-back">Back to the table</button>`);
    const prim = root.querySelector('.tw-actions .tw-primary-btn');
    if (prim && !prim.disabled && prim.offsetParent && ['attack', 'block'].includes(ctx.decision?.kind)) {
      const pb = el('button', 'tw-btn ' + prim.className, esc(prim.textContent.trim()));
      pb.onclick = () => { closeBoard(); prim.click(); };
      foot.append(pb);
    }
    foot.querySelector('.tw-bo-back').onclick = closeBoard;
    v.firstChild.append(foot);
    if (oldBody) body.scrollTop = oldBody.scrollTop;
    v.querySelector('.tw-x').onclick = closeBoard;
    v.onclick = e => { if (e.target === v) closeBoard(); };
    body.addEventListener('click', e => {
      const k = e.target.closest('.tw-card'); if (!k || k._boId == null) return;
      e.stopPropagation();
      const real = ctx.visibleEl(k._boId);
      if (real && BO_ACT.some(m => real.classList.contains(m))) {
        // chosen here as on the board; a pick that ends the question (a target) closes the page, attackers / blockers keep it
        const keep = ['attack', 'block'].includes(ctx.decision?.kind) && !root.classList.contains('tw-aiming');
        if (!keep) closeBoard();
        real.click();
        if (keep) setTimeout(() => { if (boardView) renderBoard(); }, 60);
      } else inspect.openPin(ctx.findCard(k._boId) || k._card);
    });
    v.hidden = false;
  }
  function renderStack() {
    const s = ctx.state; if (!s) return;
    const list = $('.tw-stack-list');
    const items = ctx.gameIsOver ? [] : (s.stack || []);   // R15 table-polish (LO-18): nothing resolves after the game is over
    $('.tw-stack').classList.toggle('tw-empty', !items.length);
    $('.tw-stack-n').textContent = items.length ? items.length : '';
    const seen = new Set();
    const els = items.map((it, i) => {
      seen.add(it.id);
      let w = stackEls.get(it.id);
      const src = it.source || {};
      if (!w) {
        w = el('div', 'tw-sitem');
        w.dataset.sid = it.id;
        w.addEventListener('contextmenu', ev => { if (ev.target.closest('.tw-card')) return; ev.preventDefault(); const c = ctx.findCard(src.id) || src; inspect.togglePin(c); }, { signal });
        stackEls.set(it.id, w);
      }
      const cardE = it.spell && src.id != null ? cards.get(Object.assign({}, src)) : (w._copy && w._copyName === src.name ? w._copy : (w._copy = cards.copy(src), w._copyName = src.name, w._copy));
      const sig = [it.text, it.controller, i === 0, ctx.settings.stops.yieldTo.includes(src.name), ctx.isOut()].join('|');
      if (w._sig !== sig || w.firstChild !== cardE) {
        w._sig = sig;
        w.classList.toggle('tw-top-item', i === 0);
        w.classList.toggle('tw-mine', it.controller === ctx.me);
        w.classList.toggle('tw-ability', !it.spell);         // N20: the source's P/T is not the ability's
        const yielded = ctx.settings.stops.yieldTo.includes(src.name);
        const txt = el('div', 'tw-sitem-txt', `<b>${esc(it.spell ? (it.controller === ctx.me && !ctx.watching ? 'You' : it.controller) : (it.controller === ctx.me && !ctx.watching ? 'Your' : it.controller + '’s'))}</b>${it.spell ? ' <span class="tw-chip">Spell</span>' : ' <span class="tw-chip">Ability</span>'}<p>${esc(cleanStackText(it.text, src.name).replace(/\s*\[Added once:[^\]]*\]/gi, ''))}</p>`);   // R19 table: every item names its kind (Spell / Ability / Casting); no Forge "[Added once: The Eldest Reborn]" tag
        if (it.controller !== ctx.me && src.name && !ctx.isOut()) {      // N21: no stop buttons while watching
          // R19 table: one short label (720p cut the card's name to "Always let Austere C…"); the tooltip names the card
          const y = el('button', 'tw-yieldbtn' + (yielded ? ' tw-on' : ''), yielded ? `${icon('check')} Always resolves` : 'Always resolve');
          y.title = yielded ? `${src.name} always resolves. Click to stop for it again` : `Always let ${src.name} resolve: it resolves now and doesn't stop you again in this game (unless it targets you). Undo in settings.`;
          y.setAttribute('aria-label', yielded ? `${src.name} always resolves. Click to stop for it again` : `Always let ${src.name} resolve`);
          y.onclick = ev => { ev.stopPropagation(); ctx.setYield(src.name, !yielded); };
          txt.append(y);
        }
        w.replaceChildren(cardE, txt);
      }
      return w;
    });
    for (const [sid] of stackEls) if (!seen.has(sid)) stackEls.delete(sid);
    if (castingEl) els.unshift(castingEl);
    replaceIfChanged(list, els);
    // R12: a new item on top scrolls the list back up, so the one that resolves next (and its arrows' origin) is in view
    const topId = items[0]?.id ?? null;
    if (topId !== stackTopId) { stackTopId = topId; if (list.scrollTop) list.scrollTop = 0; }
    // R21 mtable: on a phone the stack is a sheet in the board's corner; a tap on its title folds it to a chip (the top
    // item's card, which its arrows still start from); a new item opens it again
    if (items.length > stackSeenN) $('.tw-stack').classList.remove('tw-stack-min');
    stackSeenN = items.length;
    { const st = $('.tw-stack');   // R23 table2: upright, the bar never folds to the chip; a sheet opened for a stack target folds back once answered
      if (stackPort()) { st.classList.remove('tw-stack-min'); if (st.dataset.auto && !root.classList.contains('tw-aiming')) { delete st.dataset.auto; st.classList.remove('tw-stack-open'); } }
      if (!items.length) { st.classList.remove('tw-stack-open'); delete st.dataset.auto; } }
    fitStackText();
  }
  /**
   * R19 layout (owner: text cut with "…" while the panel has room; "applies to every prompt"): a stack item's text was
   * always clamped (2 lines below 820 px of height, 4 above), even with one item in an empty panel. Now the items show
   * their whole text when the list has room for it, else up to 6 lines, 4, then the CSS clamp (the list scrolls). A
   * text still clamped has its full text as the tooltip.
   */
  function fitStackText() {
    const list = $('.tw-stack-list');
    const ps = list && list.clientHeight ? [...list.querySelectorAll('.tw-sitem-txt > p')] : [];
    if (!ps.length) return;
    // the item that resolves next keeps its whole text longest (the list scrolls; the first item is in view)
    const top = list.querySelector('.tw-sitem.tw-top-item > .tw-sitem-txt > p');
    const fits = () => list.scrollHeight <= list.clientHeight + 1;
    const set = (t, o) => { for (const p of ps) p.style.webkitLineClamp = p === top ? t : o; };
    set('none', 'none');
    if (!fits()) { set('none', '4'); if (!fits()) set('none', ''); }
    // a list that scrolls anyway: the top item still shows its whole text if it takes under half of the panel, else up
    // to 4 lines, so the next item stays in view (R14 final: short windows showed one item at a time)
    if (!fits() && top) {
      const item = top.closest('.tw-sitem');
      for (const n of ['8', '6', '5', '4']) { if (item.offsetHeight <= list.clientHeight * 0.48) break; set(n, ''); }
    }
    for (const p of ps) { if (p.scrollHeight > p.clientHeight + 1) p.title = p.textContent; else p.removeAttribute('title'); }
  }

  // ---------------------------------------------------------------- arrows
  // R12: stack arrows stay readable. Only the item that resolves next (and the one the open question is about) draws
  // its arrows; any other item shows them while it is hovered, in the stack panel or as its source card on the board.
  // At most STACK_ARROWS lines at once ("+N" on the last one); while the player aims, they step back (dimmed).
  const STACK_ARROWS = 3;
  let hoverSids = [];
  root.addEventListener('pointerover', e => {
    const t = e.target.closest?.('.tw-sitem, .tw-card');
    const si = t?.closest('.tw-sitem');
    let sids = [];
    if (si) { if (si.dataset.sid != null) sids = [String(si.dataset.sid)]; }
    else if (t?.dataset.cid) sids = (ctx.state?.stack || []).filter(x => String(x.source?.id) === t.dataset.cid).map(x => String(x.id));
    const ch = combatHoverKey(e.target);   // R14 final: a hovered attacker / blocker / defender shows its own combat lines
    if (sids.join() !== hoverSids.join() || ch !== combatHover) { hoverSids = sids; combatHover = ch; arrows.redraw(); }
  }, { signal });
  // 2026-12-17 (owner: "hover over this and it tell me what those icons mean"): the counters in the player corners
  // (library, graveyard, exile, poison, commander damage...) explain themselves at once on hover. One floating label
  // for every [data-tip]; the browser's own title tooltip waited about a second and only said "Library".
  const nCards = n => n === 1 ? '1 card' : `${n} cards`;   // 2026-12-18 (QA F13): "1 card", not "1 cards"
  const statTip = el('div', 'tw-stat-tip');
  statTip.setAttribute('role', 'tooltip');
  root.append(statTip);
  let tipFor = null;
  const hideTip = () => { tipFor = null; statTip.classList.remove('tw-on'); };
  root.addEventListener('pointerover', e => {
    const s = e.target.closest?.('[data-tip]');
    if (s === tipFor) return;
    if (!s || e.pointerType === 'touch') { hideTip(); return; }
    tipFor = s;
    statTip.textContent = s.dataset.tip;
    statTip.classList.add('tw-on');
    const r = s.getBoundingClientRect(), w = statTip.offsetWidth, h = statTip.offsetHeight;
    const x = Math.max(6, Math.min(r.left + r.width / 2 - w / 2, innerWidth - w - 6));
    // 2026-12-18 (QA F13): a counter in the top half shows its label below it (above, it covered the top bar's buttons)
    const below = r.bottom + 8 + h <= innerHeight - 6, above = r.top - h - 8 >= 6;
    const y = (r.top < innerHeight / 2 ? (below || !above) : !above) ? r.bottom + 8 : r.top - h - 8;
    statTip.style.left = x + 'px'; statTip.style.top = y + 'px';
  }, { signal });
  root.addEventListener('pointerdown', hideTip, { signal });
  root.addEventListener('pointerleave', hideTip, { signal });
  // R14 final: the wheel scrolls a huge hand sideways (tw-hand-scroll, see layoutHand)
  root.addEventListener('wheel', e => {
    const hd = e.target.closest?.('.tw-hand.tw-hand-scroll, .tw-pz-scroll');   // 0.3.3 (hunt): + "Playable now"
    if (hd && Math.abs(e.deltaY) > Math.abs(e.deltaX)) { hd.scrollLeft += e.deltaY; e.preventDefault(); }
  }, { signal, passive: false });
  root.addEventListener('pointerleave', () => { if (hoverSids.length || combatHover) { hoverSids = []; combatHover = ''; arrows.redraw(); } }, { signal });
  // R14 final (owner: combat was "clunky"): the attacker's badge already names its defender, so combat draws no line per
  // attacker by default: one calm bundled arrow per defender ("5 attacking"). Hovering an attacker, a blocker or a
  // defender (avatar, tab, planeswalker) draws that one's lines. Nothing points at a player who is out of the game.
  // R16 arrows: superseded by thin converging lines, one per attacker (see combatArrows); hovering still leads one.
  let combatHover = '';
  // R16 arrows: separate attack lines per defender; more attackers share one "+N" line. R19 finish (#10): 8, not 12 (12+
  // lines into one portrait made a dense fan; 8 lines plus the "+N" line read cleanly, every attacker keeps its own badge)
  const COMBAT_LINES = 8;
  function combatHoverKey(t) {
    const cs = ctx.state?.combat;
    if (!cs?.length || !t?.closest) return '';
    const card = t.closest('.tw-card');
    const cid = card?.dataset.cid != null ? Number(card.dataset.cid) : null;
    if (cid != null) {
      if (cs.some(c => c.id === cid)) return 'a:' + cid;
      if (cs.some(c => (c.blockedBy || []).some(b => (b.id ?? b) === cid))) return 'b:' + cid;
      if (cs.some(c => c.attackingId === cid)) return 'c:' + cid;
      return '';
    }
    const av = t.closest('[data-anchor], .tw-otab');
    const name = av ? (av.dataset.anchor || av.dataset.name) : null;
    return name ? 'p:' + name : '';
  }
  const defOut = c => { const d = c.attackingId != null ? ctx.controllerOf(c.attackingId) : c.attacking; return !!(d && ctx.player(d)?.eliminated); };
  // R19 combat (owner #13: "the arrow must disappear as soon as the damage is done"): once this combat's damage has
  // landed (the hit of the combat-damage beat, see combatHit), its lines go; the sword / shield badges stay until it ends.
  let combatDone = '';
  const combatKey = s => `${s?.turn}|${s?.activePlayer}`;
  function combatArrows(s, out) {
    if (combatDone && combatDone === combatKey(s)) return;
    const live = (s.combat || []).filter(c => !defOut(c) && !(c.attackingId != null && !ctx.visibleEl(c.attackingId) && !ctx.findCard(c.attackingId)));
    if (!live.length) return;
    const defKey = c => c.attackingId != null ? '#' + c.attackingId : (c.attacking === 'You' ? ctx.me : c.attacking);
    const defEl = c => c.attackingId != null ? ctx.visibleEl(c.attackingId) : (ctx.playerAnchor(c.attacking === 'You' ? ctx.me : c.attacking) || cardByName(c.attacking));
    const [k, v] = combatHover ? [combatHover.slice(0, 1), combatHover.slice(2)] : ['', ''];
    const hit = c => k === 'a' ? String(c.id) === v : k === 'b' ? (c.blockedBy || []).some(b => String(b.id ?? b) === v)
      : k === 'c' ? String(c.attackingId) === v : k === 'p' ? c.attackingId == null && defKey(c) === v : false;
    // R16 arrows (owner: "separate lines going from each creature that is attacking, converging on the arrow to the
    // person"): one thin calm line per attacker (per pile when identical tokens are stacked), all ending on the
    // defender under ONE head, with the "N attacking" pill near it. Past COMBAT_LINES origins the rest share one line
    // from their middle ("+N"), and many lines draw lighter (tw-amany). Attackers on a board that is not shown get one
    // line from their controller's tab / portrait naming them (pickFocus shows the attacker's board while they attack you).
    const hovering = live.some(hit);
    const shown = e => !!e && e.getClientRects().length > 0;
    const nm = c => c.name || ctx.findCard(c.id)?.name || 'a creature';
    const groups = new Map();
    for (const c of live) { const g = defKey(c); if (!groups.has(g)) groups.set(g, []); groups.get(g).push(c); }
    for (const [g, cs] of groups) {
      const to = defEl(cs[0]);
      const byEl = new Map(), away = new Map();
      for (const c of cs) {
        const e = ctx.visibleEl(c.id);
        if (shown(e)) { if (!byEl.has(e)) byEl.set(e, []); byEl.get(e).push(c); }
        else { const w = ctx.controllerOf(c.id) || '?'; if (!away.has(w)) away.set(w, []); away.get(w).push(c); }
      }
      const cx = e => { const r = e.getBoundingClientRect(); return r.left + r.width / 2; };
      let lines = [...byEl].map(([e, ac]) => ({ e, ac, x: cx(e), lead: ac.some(hit) })).sort((p, q) => p.x - q.x);
      let extra = [];
      if (lines.length > COMBAT_LINES) {   // keep the hovered one and an even spread across the attackers; the rest share "+N"
        const keep = new Set(lines.filter(l => l.lead));
        for (let i = 0; keep.size < COMBAT_LINES && i < COMBAT_LINES; i++) keep.add(lines[Math.round(i * (lines.length - 1) / (COMBAT_LINES - 1))]);
        extra = lines.filter(l => !keep.has(l)); lines = lines.filter(l => keep.has(l));
      }
      const many = lines.length + (extra.length ? 1 : 0) > 5;
      const clsOf = lead => (hovering ? (lead ? 'tw-alead' : 'tw-asec') : 'tw-aconv') + (many && !lead ? ' tw-amany' : '');
      // R19 combat (owner #2): every line has its own head, arriving spread a little along the defender in nested lanes
      // (arrows.js lanes()). The floating "N attacking" pill is gone: it sat mid-air on the bundle; the caption says who
      // attacks whom with how many, a stack shows its ×N, and the sword's tooltip names the defender.
      const line = l => ({ from: l.e, to, kind: 'attack', calm: true, key: `ca:${g}:${l.ac[0].id}`, cls: clsOf(l.lead) });
      lines.forEach(l => { if (!l.lead) out.push(line(l)); });
      if (extra.length) {
        const n = extra.reduce((a, l) => a + l.ac.length, 0);
        out.push({ from: extra.map(l => l.e), to, kind: 'attack', calm: true, key: `ca:${g}:more`, cls: clsOf(false), more: n });
      }
      lines.forEach(l => { if (l.lead) out.push(line(l)); });   // the hovered line is drawn last, on top
      for (const [w, ac] of away) {
        const names = ac.map(nm), label = names.length > 2 ? `${names.slice(0, 2).join(', ')} +${names.length - 2}` : names.join(', ');
        out.push({ from: ctx.playerAnchor(w), to, kind: 'attack', calm: true, key: `ca:${g}:@${w}`, cls: clsOf(ac.some(hit)) + ' tw-aaway', count: label, countAt: .42, countMin: 220 });
      }
      for (const c of cs) if (hit(c)) {
        const a = ctx.visibleEl(c.id);
        for (const b of c.blockedBy || []) out.push({ from: ctx.visibleEl(b.id ?? b), to: a, kind: 'block', calm: true, cls: 'tw-alead' });
      }
    }
  }
  function zoneOf(id) {
    for (const p of ctx.state?.players || []) for (const z of ['battlefield', 'graveyard', 'exile', 'hand', 'command', 'library']) if ((p[z] || []).some(c => c.id === id)) return { player: p.name, zone: z };
    return null;
  }
  const ZONE_TAG = { graveyard: 'in graveyard', exile: 'in exile', hand: 'in hand', library: 'in library', command: 'in command zone', battlefield: 'off-screen' };
  /** The arrows one stack item draws: {to, alt, altLabel, hostile, bend}. A target out of sight falls back to its pile / tab. */
  function stackTargets(it, s, from) {
    const out = [], done = new Set([from]);
    // R3: stack -> stack (Counterspell): "targetStack" = ids of the items it targets
    for (const sid of it.targetStack || []) {
      const t = s.stack.find(x => x.id === sid);
      const to = ctx.stackEl(sid);
      if (!to || done.has(to)) continue;
      done.add(to);
      if (t?.source?.id != null) done.add(ctx.visibleEl(t.source.id));   // the same spell may also be in targetCards
      out.push({ to, hostile: !t || t.controller !== it.controller, bend: .5 });
    }
    for (const id of it.targetCards || []) {
      let to = ctx.visibleEl(id);
      if (!to) { const onStack = s.stack.find(x => x.source?.id === id && x !== it); if (onStack) to = ctx.stackEl(onStack.id); }
      if (to && done.has(to)) continue;
      if (to) done.add(to);
      const z = zoneOf(id);
      out.push({ to, alt: z ? zoneButton(z.player, z.zone) || ctx.playerAnchor(z.player) : null, altLabel: z ? (z.player && z.player !== ctx.me && z.zone !== 'battlefield' ? ZONE_TAG[z.zone].replace(/^in /, `in ${z.player}’s `) : ZONE_TAG[z.zone]) : null, hostile: (ctx.controllerOf(id) ?? z?.player) !== it.controller });
    }
    for (const n of it.targetPlayers || []) out.push({ to: ctx.playerAnchor(n), hostile: n !== it.controller });
    return out;
  }
  arrows.setProvider(() => {
    const s = ctx.state; if (!s || gameOver) return [];
    const out = [];
    const items = s.stack || [];
    const d = ctx.decision;
    const about = d?.source?.id != null ? items.find(x => x.source?.id === d.source.id) : null;
    const hov = items.filter(x => hoverSids.includes(String(x.id)));
    const primary = [...new Set([about, items[0]].filter(Boolean))];
    let budget = STACK_ARROWS;
    for (const it of [...hov, ...primary.filter(x => !hov.includes(x))]) {
      if (budget <= 0) break;
      const from = stackEls.get(it.id)?.querySelector('.tw-card');
      if (!from) continue;
      const lead = (hov.length ? hov.includes(it) : true) && !arrows.aiming;
      const ts = stackTargets(it, s, from), take = ts.slice(0, budget);
      budget -= take.length;
      take.forEach((t, i) => out.push({ ...t, from, kind: 'stack', key: `s${it.id}:${i}`, cls: lead ? 'tw-alead' : 'tw-asec', more: i === take.length - 1 ? ts.length - take.length : 0 }));
    }
    combatArrows(s, out);   // R16 arrows: one thin line per attacker, converging per defender (see combatArrows)
    // Round 6: a card or player whose board is not shown (Focus / Split view) is reached through their tab
    return out.concat(decide.pendingArrows()).map(a => {
      const to = onBoard(a.to);
      // R12: a stack target on a board that is not shown points at that player's tab, saying so
      const from = Array.isArray(a.from) ? [...new Set(a.from.map(onBoard))] : onBoard(a.from);   // R14 final: bundles
      return { ...a, from, to, alt: a.alt && onBoard(a.alt), tag: a.kind === 'stack' && to !== a.to ? boardTag(a.to) : a.tag };
    }).filter(a => !a.from || a.from !== a.to);
  });
  const boardTag = e => { const n = e?.closest?.('.tw-opp')?.dataset.name; return n ? `on ${n}’s board` : 'on battlefield'; };   // 0.3.3: whose
  function onBoard(e) {
    if (!e || !e.isConnected || e.getClientRects().length) return e;
    const opp = e.closest?.('.tw-opp');
    return (opp && oppTab(opp.dataset.name)?.querySelector('[data-anchor]')) || e;
  }
  function cardByName(name) {
    for (const p of ctx.state?.players || []) { const c = (p.battlefield || []).find(x => x.name === name); if (c) return ctx.visibleEl(c.id); }
    return null;
  }
  // combat badges from the state (not pending choices)
  function combatMarks() {
    root.querySelectorAll('.tw-card.tw-incombat-a, .tw-card.tw-incombat-b').forEach(x => x.classList.remove('tw-incombat-a', 'tw-incombat-b', 'tw-def-out'));
    root.querySelectorAll('.tw-cblk').forEach(x => x.remove());
    // R19 combat (owner #7: the defender's letter on the sword "looks a little bit ridiculous"): the sword stands alone;
    // its tooltip says "Attacking Ashling" (a stacked pile: "3 attacking Ashling"). Blocks the same way: a shield chip
    // on the attacker (with ×N for several blockers), "Blocked by …" in its tooltip; the blocker's shield says whom it
    // blocks. One badge per card, however many stacked tokens it stands for.
    const atk = new Map(), blk = new Map(), by = new Map(), mates = new Map();   // mates: 0.3.3 (A-51): the others in its band
    const add = (m, e, k) => { if (!m.has(e)) m.set(e, new Map()); const x = m.get(e); x.set(k, (x.get(k) || 0) + 1); };
    for (const c of ctx.state?.combat || []) {
      const a = ctx.visibleEl(c.id);
      const def = c.attackingId != null ? (ctx.findCard(c.attackingId)?.name || 'a permanent') : (c.attacking === ctx.me ? 'You' : c.attacking);
      const aName = c.name || ctx.findCard(c.id)?.name || 'an attacker';
      if (a) {
        a.classList.add('tw-incombat-a');
        a.classList.toggle('tw-def-out', defOut(c));   // R14 final: its defender left the game: the badge fades, no arrow
        add(atk, a, defOut(c) ? `${def} (out of the game)` : def);
        for (const id of c.band || []) add(mates, a, ctx.findCard(id)?.name || 'another creature');
        // R14 final: blocks pair up on the attacker itself ("blocked by X"), not as long lines across the boards
        for (const b of c.blockedBy || []) { const n = ctx.findCard(b.id ?? b)?.name || b.name; if (n) add(by, a, n); }
      }
      for (const b of c.blockedBy || []) { const be = ctx.visibleEl(b.id ?? b); if (be) { be.classList.add('tw-incombat-b'); add(blk, be, aName); } }
    }
    const says = (m, one) => [...m].map(([k, n]) => n > 1 ? `${n}× ${k}` : k).join(', ') || one;
    for (const [a, m] of atk) {
      const sw = a.querySelector(':scope > .tw-ov .tw-b-sword'); if (!sw) continue;
      const em = sw.querySelector('em'); if (em) em.textContent = '';
      const n = [...m.values()].reduce((x, y) => x + y, 0), out = a.classList.contains('tw-def-out');
      sw.title = m.size === 1 ? `${n > 1 ? `${n} attacking` : out ? 'Was attacking' : 'Attacking'} ${[...m.keys()][0]}` : `Attacking ${says(m)}`;
      if (mates.has(a)) sw.title += `, in a band with ${says(mates.get(a))}`;
    }
    for (const [a, m] of by) {
      const ov = a.querySelector(':scope > .tw-ov'); if (!ov) continue;
      const n = [...m.values()].reduce((x, y) => x + y, 0);
      const chip = el('span', 'tw-cblk', `${icon('shield')}${n > 1 ? `<em>×${n}</em>` : ''}`);
      chip.title = `Blocked by ${says(m)}`;
      ov.append(chip);
    }
    for (const [b, m] of blk) { const sh = b.querySelector(':scope > .tw-ov .tw-b-shield'); if (sh) sh.title = `Blocking ${says(m)}`; }
  }

  // ---------------------------------------------------------------- life and event animations
  function lifeChanges() {
    const prev = ctx.prevState; if (!prev) return;
    for (const p of ctx.state.players) {
      const o = prev.players.find(x => x.name === p.name);
      if (!o || o.life === p.life) continue;
      const d = p.life - o.life;
      const anchor = ctx.playerAnchor(p.name);
      anim.enqueue(() => anim.floatText(anchor, (d > 0 ? '+' : '−') + Math.abs(d), d > 0 ? 'heal' : 'dmg'));
      if (p.name === ctx.me && d <= -5) anim.addTrauma(Math.min(1, -d / 10));
    }
  }

  // R19 combat (owner: "a stack of 16 Slugs hops 16 times in a row ... and keeps gyrating after the attack is done"):
  // combat damage plays as ONE beat per damage step. Each card that deals damage lunges once toward what it hits (a
  // stacked pile of tokens is one card, so one lunge), all at the same moment; then each thing hit shakes once, with
  // the total. Before, every DamageDealt event queued its own lunge + shake one after another (16 tokens = 16 hops, a
  // big attack overflowed the queue into "21 things happened" and kept the table moving after combat had ended).
  let beat = null;
  const lungedIn = new WeakMap();   // card element -> damage step it already lunged in
  function combatHit(u) {
    const s = ctx.state;
    const step = `${combatKey(s)}|${s?.phase}`;
    // the server sends a step's damage in one or two bursts a frame apart: hits that arrive before this beat's hit lands
    // join it (a late attacker lunges at once, ~1 frame behind the others); after that a new beat starts
    if (!beat || beat.step !== step || beat.landed) {
      const b = beat = { step, src: new Map(), hit: new Map(), played: false, landed: false, final: s?.phase !== 'COMBAT_FIRST_STRIKE_DAMAGE', key: combatKey(s) };
      queueMicrotask(() => playBeat(b));   // the rest of this burst's damage events join the beat first
    }
    const src = u.source != null ? ctx.visibleEl(u.source) : null;
    const to = u.targetId != null ? ctx.visibleEl(u.targetId) : ctx.playerAnchor(u.target);
    const hitEl = u.targetId != null ? to : ctx.playerPanel(u.target);
    if (src && to && !beat.src.has(src) && lungedIn.get(src) !== step) {
      beat.src.set(src, to); lungedIn.set(src, step);
      if (beat.played && src.isConnected) anim.lunge(src, to);
    }
    if (hitEl) { const h = beat.hit.get(hitEl) || { n: 0, card: u.targetId != null }; h.n += u.amount || 0; beat.hit.set(hitEl, h); }
  }
  function playBeat(b) {
    anim.enqueue(() => {
      b.played = true;
      let t = 0;
      for (const [e, to] of b.src) if (e.isConnected) t = Math.max(t, anim.lunge(e, to));
      setTimeout(() => {
        b.landed = true;
        for (const [e, h] of b.hit) {
          if (!e.isConnected) continue;
          if (h.card) { anim.shake(e, Math.min(2, h.n / 3)); if (h.n > 0) anim.floatText(e, '−' + h.n, 'dmg'); }
          else anim.shake(e, Math.min(2, h.n / 4));
        }
        if (b.final && combatDone !== b.key) { combatDone = b.key; arrows.redraw(); }   // the hit landed: its lines go
      }, t);
      return t + 120;
    });
  }

  function animateEvent(u) {
    switch (u.event) {
      case 'TurnBegan': {
        if (ctx.midCaption) break;   // fb-0177: the line in the middle says it, in the same place
        const mine = ctx.state.activePlayer === ctx.me && !ctx.watching;   // R23 table: Watch the AI said "Your turn" (the top bar says "Your AI's turn")
        anim.enqueue(() => anim.banner(mine ? 'Your turn' : `${esc(ctx.state.activePlayer)}'s turn`, `Turn ${ctx.state.turn}`, mine ? 'tw-mine' : ''));
        say(mine ? 'Your turn' : `${ctx.state.activePlayer}'s turn`);
        break;
      }
      case 'DamageDealt': {
        if (u.combat) { combatHit(u); break; }   // R19 combat: one beat per combat damage step
        const tgt = u.targetId != null ? ctx.visibleEl(u.targetId) : ctx.playerAnchor(u.target);
        anim.enqueue(() => {
          if (u.targetId != null) { anim.shake(tgt, u.amount / 3); anim.floatText(tgt, '−' + u.amount, 'dmg'); }
          else anim.shake(ctx.playerPanel(u.target), u.amount / 4);
          return 120;
        });
        break;
      }
      case 'AttackersDeclared':
        combatDone = '';   // R19 combat: a new combat (an extra combat phase too) draws its lines again
        break;
      case 'SpellAbilityCast':
        if (!u.spell && u.card != null) anim.enqueue(() => { anim.flash(ctx.visibleEl(u.card), 'tw-activated'); return 120; });
        if (u.player && u.player !== ctx.me && !ctx.midCaption) say(`${u.player} ${u.spell ? 'casts' : 'activates'} ${u.name}`);
        break;
      case 'PlayerEliminated':
        if (u.reason === 'IntentionalDraw') break;   // 0.3.3: a draw for the whole table: nobody was knocked out
        anim.enqueue(() => anim.banner(`${esc(u.player === ctx.me ? 'You are' : u.player + ' is')} out`, esc(reasonText(u.reason)), 'tw-bad'));
        break;
      case 'CreatureDied':
        if (!ctx.midCaption) say(`${u.name} died`);
        break;
    }
  }

  // ---------------------------------------------------------------- R9: what the opponent is doing (caption)
  // One line at the top centre of the board while opponents act: "Brannoc casts Lightning Helix → You", "Ashling
  // attacks You with 3 creatures", "Lightning Helix resolves — Grizzly Bears dies". Built from what the table already
  // gets (the event, the stack, combat, the board diff). It stays until the next action replaces it and fades when
  // the game hands control back to you. The spell being cast / the permanent whose ability it is glows meanwhile.
  let capGlow = [], capFadeT = 0, capHideT = 0, capSafeT = 0;
  const capStack = new Map();            // stack item id -> {id, name, controller, pos}: what is on the stack
  let capLeft = [];                      // items that left the stack recently, newest first (for "X resolves")
  const capP = n => `<b class="tw-tk-p${n === ctx.me || n === 'You' ? ' tw-tk-me' : ''}">${esc(n === ctx.me && !ctx.watching ? 'You' : n)}</b>`;   // R18 watch: its name
  const capC = n => `<b class="tw-tk-c">${esc(n)}</b>`;
  const capList = (names, noun = 'creatures') => names.length > 3 ? `${names.length} ${noun}` : names.map(capC).join(names.length === 2 ? ' and ' : ', ');
  function capGone(prev, s) {
    // permanents that left the battlefield in this update, with where they went
    const out = [];
    if (!prev) return out;
    for (const p of prev.players || []) for (const c of p.battlefield || []) {
      if ((s.players || []).some(q => (q.battlefield || []).some(x => x.id === c.id))) continue;
      if (c.attachedTo != null && !isCreature(c)) continue;          // its host's fate says it
      const owner = (s.players || []).find(q => ['graveyard', 'exile', 'hand', 'library', 'command'].some(z => (q[z] || []).some(x => x.id === c.id)));
      const z = owner ? ['graveyard', 'exile', 'hand', 'command'].find(z => (owner[z] || []).some(x => x.id === c.id)) : null;
      const verb = z === 'graveyard' ? (isCreature(c) ? 'dies' : 'is destroyed') : z === 'exile' ? 'is exiled' : z === 'hand' ? 'returns to hand' : z === 'command' ? 'goes to the command zone' : phasedOut(s, c.id) ? 'phases out' : c.token ? 'is gone' : 'leaves the battlefield';
      out.push({ name: c.name, verb });
    }
    return out;
  }
  function capConsequence(u, s) {
    const gone = capGone(ctx.prevState, s);
    if (gone.length === 1) return `${capC(gone[0].name)} ${gone[0].verb}`;
    if (gone.length > 1) {
      const same = gone.every(g => g.verb === gone[0].verb);
      return same ? `${capList(gone.map(g => g.name), 'permanents')} ${gone[0].verb.replace(/^is /, 'are ').replace(/^dies$/, 'die').replace(/^returns/, 'return').replace(/^goes/, 'go').replace(/^leaves/, 'leave').replace(/^phases/, 'phase')}` : `${gone.length} permanents leave the battlefield`;
    }
    const dmg = (u.log || []).map(l => /^Damage:\s*(.+?) deals (\d+) (?:non-combat |combat )?damage to (.+?)\.?$/.exec(cleanForge(l))).find(Boolean);   // cleanForge drops the "(id)"s
    if (dmg) return `${dmg[2]} damage to ${(s.players || []).some(p => p.name === dmg[3]) || dmg[3] === 'You' ? capP(dmg[3]) : capC(dmg[3])}`;
    for (const p of s.players || []) {
      const o = ctx.prevState?.players?.find(x => x.name === p.name);
      if (o && o.life !== p.life) return `${capP(p.name)} ${p.life < o.life ? (p.name === ctx.me ? 'lose' : 'loses') : (p.name === ctx.me ? 'gain' : 'gains')} ${Math.abs(p.life - o.life)} life`;
    }
    return '';
  }
  function caption(u) {
    const s = ctx.state;
    if (!s || gameOver || !u) return;
    const box = $('.tw-ticker');
    const showing = !box.hidden && !box.classList.contains('tw-tk-out');
    const oppTurn = s.activePlayer && s.activePlayer !== ctx.me;
    const byOpp = p => p && (ctx.watching || (p !== ctx.me && p !== 'You'));   // R18 watch: the watched AI's actions too
    // what left the stack since the last update (top item first); a resolve may be announced an update later
    const onStack = new Set((s.stack || []).map(it => it.id));
    const leavers = [...capStack.values()].filter(x => !onStack.has(x.id)).sort((a, b) => a.pos - b.pos);
    for (const x of leavers) capStack.delete(x.id);
    if (leavers.some(x => !x.done)) capLeft = leavers.filter(x => !x.done).concat(capLeft).slice(0, 6);
    (s.stack || []).forEach((it, i) => { if (it.source?.name) capStack.set(it.id, { id: it.id, name: it.source.name, controller: it.controller, pos: i, done: capStack.get(it.id)?.done }); });
    switch (u.event) {
      case 'TurnBegan':
        if (oppTurn || ctx.watching) showCap(`Turn ${s.turn} — ${capP(s.activePlayer)}`, [], true); else fadeCap(0);
        return;
      case 'PlanarDie': case 'Planeswalk': case 'SchemeSetInMotion':   // R10 formats: chaos / planeswalk / scheme captions
        showCap(variants.captionHtml(u, capP, capC), []);
        return;
      case 'SpellAbilityCast': {
        if (!byOpp(u.player)) return;
        const it = (s.stack || []).find(x => x.source?.id === u.card) || (s.stack || [])[0];
        const tn = it ? targetNames(it, s) : [];
        const glow = [];
        if (u.spell) { const e = it && ctx.stackEl(it.id); if (e) glow.push(e); }
        else { const e = ctx.visibleEl(u.card) || (it && ctx.stackEl(it.id)); if (e) glow.push(e); if (it && ctx.stackEl(it.id)) glow.push(ctx.stackEl(it.id)); }
        const nm = capC(u.name || it?.source?.name || 'a spell');
        const trig = !u.spell && (u.log || []).some(l => /\btriggered\b/.test(l));     // a triggered ability, not an activation
        const what = u.spell ? `${capP(u.player)} casts ${nm}` : trig ? `${capP(u.player)}’s ${nm} triggers` : `${capP(u.player)} activates ${nm}`;
        // R14 final: the same trigger again and again (8 Zurgo Stormrender triggers) reads "triggers ×8", not 8 captions
        showCap(`${what}{N}${tn.length ? ` <i class="tw-tk-arrow">→</i> ${tn.map(n => (s.players || []).some(p => p.name === n) || n === 'You' ? capP(n) : capC(n)).join(', ')}` : ''}`, glow, false, trig ? `t|${u.player}|${nm}|${tn.join()}` : '');
        return;
      }
      case 'SpellResolved': {
        // which item resolved: the engine's "Resolved: <card> - …" line names it; else the top item if the event's state
        // still shows it (the live server sends the event before the item leaves), else what last left the stack's top
        const line = (u.log || []).map(l => /^(?:Resolve Stack|Resolved):\s*(.+?)(?:\s+-\s|$)/.exec(cleanForge(l))).find(Boolean);
        const known = n => n && (seenCards.has(n) || capLeft.some(x => x.name === n) || [...capStack.values()].some(x => x.name === n));
        let it = null;
        if (line && known(line[1])) {
          const i = capLeft.findIndex(x => x.name === line[1]);
          it = i >= 0 ? capLeft.splice(i, 1)[0] : ([...capStack.values()].sort((a, b) => a.pos - b.pos).find(x => x.name === line[1] && !x.done) || { name: line[1], controller: null });
        } else if (s.stack?.[0] && ctx.prevState?.stack?.[0]?.id === s.stack[0].id) it = capStack.get(s.stack[0].id) || null;
        else it = capLeft.shift() || null;
        if (it && capStack.get(it.id) === it) it.done = true;     // still on the stack: not announced again when it leaves
        const name = it?.name || null;
        if (!name || !(byOpp(it?.controller) || (showing && oppTurn))) return;
        const then = capConsequence(u, s);
        showCap(`${capC(name)} resolves{N}${then ? ` <i class="tw-tk-sep">—</i> ${then}` : ''}`, [], false, `r|${name}|${then}`);   // R14 final: ×N
        return;
      }
      case 'AttackersDeclared': {
        const att = s.activePlayer;
        const combat = s.combat || [];
        if (!byOpp(att) || !combat.length) return;
        const by = new Map();
        // R16 arrows: a planeswalker / battle defender reads by its name ("Chandra, Torch of Defiance"), not "Name (15)"
        for (const c of combat) { const d = (c.attackingId != null && ctx.findCard(c.attackingId)?.name) || c.attacking || '?'; if (!by.has(d)) by.set(d, []); by.get(d).push(c.name || ctx.findCard(c.id)?.name || 'a creature'); }
        // attackers already wear the attack ring and arrows: no glow
        if (by.size === 1) { const [[d, names]] = [...by]; showCap(`${capP(att)} attacks ${capP(d)} with ${capList(names)}`, []); }
        else {   // R14 final: one sentence: "Brannoc attacks You with 5 and Ashling with 2"
          const parts = [...by].map(([d, n]) => `${capP(d)} with ${n.length}`);
          showCap(`${capP(att)} attacks ${parts.length > 2 ? parts.slice(0, -1).join(', ') + ' and ' + parts[parts.length - 1] : parts.join(' and ')}`, []);
        }
        return;
      }
      case 'BlockersDeclared': {
        const blocks = [];
        for (const c of s.combat || []) for (const b of c.blockedBy || []) {
          const id = b.id ?? b; const bc = ctx.findCard(id);
          const who = ctx.controllerOf(id);
          if (byOpp(who)) blocks.push({ who, b: bc?.name || b.name || 'a creature', a: c.name || ctx.findCard(c.id)?.name || 'an attacker' });
        }
        if (!blocks.length) return;
        if (blocks.length === 1) showCap(`${capP(blocks[0].who)} blocks ${capC(blocks[0].a)} with ${capC(blocks[0].b)}`, []);
        else showCap(`${capP(blocks[0].who)} blocks with ${blocks.length} creatures`, []);
        return;
      }
      case 'DamageDealt': {
        const srcOwner = u.source != null ? ctx.controllerOf(u.source) : null;
        if (!(byOpp(srcOwner) || (!srcOwner && showing && oppTurn)) || !(u.amount > 0)) return;
        // R19 combat: 16 Slugs hitting you read "Slug deals 1 combat damage to You ×16" (one caption counting up), not 16 flashes
        const tn = u.targetId != null ? capC(u.target || ctx.findCard(u.targetId)?.name || u.targetName || 'a creature') : capP(u.target);
        showCap(`${capC(u.sourceName || 'Something')} deals ${u.amount}${u.combat ? ' combat' : ''} damage to ${tn}${u.combat ? '{N}' : ''}`, [], false, u.combat ? `d|${u.sourceName}|${u.amount}|${tn}` : '');
        return;
      }
      case 'CreatureDied':
        if (showing || oppTurn) showCap(`${capC(u.name)} dies`, []);
        return;
      case 'LandPlayed':
        if (byOpp(u.player)) showCap(`${capP(u.player)} plays ${capC(u.name)}`, []);
        return;
      case 'TokenCreated':
        if (byOpp(u.controller)) showCap(`${capP(u.controller)} creates ${capC(u.name)}`, []);
        return;
    }
  }
  function capUnglow() { for (const e of capGlow) e.classList.remove('tw-cap-glow'); capGlow = []; }
  let capRep = { key: '', n: 0 };
  function showCap(html, glow, quiet = false, key = '') {
    const box = $('.tw-ticker');
    // R14 final: a caption repeating the one on screen (same key) counts up instead of flashing again
    const n = key && capRep.key === key && !box.hidden && !box.classList.contains('tw-tk-out') ? capRep.n + 1 : 1;
    const again = n > 1;
    capRep = { key, n };
    html = html.replace('{N}', again ? ` <i class="tw-tk-x">×${n}</i>` : '');
    clearTimeout(capFadeT); clearTimeout(capHideT); clearTimeout(capSafeT);
    capUnglow();
    box.innerHTML = `<span class="tw-tk-in">${html}</span>`;
    box.hidden = !!ctx.midCaption;            // fb-0177: said in the middle of the table then, once is enough
    root.classList.toggle('tw-tk-on', !box.hidden);                     // the caption takes the step rail's place in the top bar
    box.classList.remove('tw-tk-out');
    box.classList.toggle('tw-tk-quiet', quiet);
    if (!again) { box.classList.remove('tw-tk-new'); void box.offsetWidth; box.classList.add('tw-tk-new'); }   // R14 final: a count-up does not flash
    for (const e of glow) { e.classList.add('tw-cap-glow'); capGlow.push(e); }
    capSafeT = setTimeout(() => fadeCap(0), 20000);     // never left behind if nothing else happens for a long while
  }
  function fadeCap(delay = 1400) {
    const box = $('.tw-ticker');
    clearTimeout(capFadeT);
    if (box.hidden) { capUnglow(); root.classList.remove('tw-tk-on'); return; }
    capFadeT = setTimeout(() => {
      box.classList.add('tw-tk-out'); capUnglow();
      clearTimeout(capHideT);
      capHideT = setTimeout(() => { if (box.classList.contains('tw-tk-out')) { box.hidden = true; root.classList.remove('tw-tk-on'); } }, 450);
    }, delay);
  }
  /** Control is back with you: the caption fades, unless it describes an opponent's spell you are answering now. */
  function captionOnDecision() {
    const top = ctx.state?.stack?.[0];
    if (top && top.controller !== ctx.me) return;
    fadeCap(1600);
  }
  ctx.fadeCaption = () => fadeCap(0);
  // fb-0177: every action as one short line between the boards (captions.js). It has a strip of its own there (table.css), so it
  // lies over no card, and clicks go through it. A screen reader reads it (role=status) instead of the caption in the top bar.
  const midCap = createCaptions({
    show: text => { const b = $('.tw-midcap'); b.classList.toggle('tw-still', reducedMotion()); b.firstChild.textContent = text; b.classList.add('tw-on'); },
    hide: () => { const b = $('.tw-midcap'); b.classList.remove('tw-on'); b.firstChild.textContent = ''; },
  });
  const midCapOn = () => {
    const on = !!ctx.settings.midCaptions;
    ctx.midCaption = on ? midCaption : null;
    if (on) { $('.tw-ticker').hidden = true; root.classList.remove('tw-tk-on'); } else midCap.clear();
    root.classList.toggle('tw-midcaps', on);
  };
  midCapOn();
  function midCaption(line) {
    const turn = TURN_LINE.exec(line);
    midCap.add(turn ? { k: 'turn', t: `Turn ${turn[1]}: ${turn[2] === 'You' || turn[2] === ctx.me ? 'your' : `${turn[2]}'s`} turn` } : plainLog(line));
  }

  // ---------------------------------------------------------------- log, toasts, metrics, settings
  // ---------------------------------------------------------------- game log (QA #23)
  // Kept as data ({t: turn, a: active player, x: text, al: alert}) and saved per game in sessionStorage,
  // so a reload or rejoin shows the whole history. Shown newest first, grouped under turn headers, with
  // player names in their seat colour and card names highlighted (hover them to inspect). Step lines
  // ("Phase: ...") are hidden unless "steps" is ticked.
  const logKey = 'tw.log2.' + wsUrl;   // 0.3.3: a log kept from before the fd marks (addLog) is not read
  let logData = { sig: '', turn: 0, entries: [] }, logDirty = true, logSaveTimer = 0, logSoon = false;
  const logSig = s => (s?.players || []).map(p => p.name).join('|') + '#' + (s?.you || '') + '#' + (seatToken || '');   // 0.3.3: the game's token too: two games with the same players shared one log
  function restoreLog(s) {
    recap.restore(s, seatToken);   // R10: the life history of this game survives a reload too
    if (logData.entries.length) return;
    try {
      const saved = JSON.parse(sessionStorage.getItem(logKey) || 'null');
      if (saved && saved.sig === logSig(s) && (s.turn || 0) >= (saved.turn || 0) && Array.isArray(saved.entries)) { logData = saved; logDirty = true; }
    } catch { /* corrupt: start over */ }
  }
  /**
   * 0.3.3 (hunt: "the log has gaps, or another game's lines, after leaving and coming back"): the table only hears what happens
   * while it is open. When it (re)joins a game that is under way, the server says which game it is (a saved log of another one
   * goes) and gives its whole log; the missing lines are put in turn by turn, the life chart's too. A friend's table has no such
   * server on this computer: it keeps what it saw.
   */
  let logAsk = 0, logWhole = false;   // logWhole: the whole log is still wanted (a check of single lines must not take its place)
  const claimed = claimWatch(keys => completeLog(keys));
  /**
   * 0.3.3 (J-15): the whole log could not be read while coming back: asked again after 2, 5 and 15 seconds, then once every
   * turn until it works (logQuestion). Before, nobody asked again and the hole stayed.
   */
  let logTries = 0, logTurn = 0, logWaits = null;
  async function completeLog(only = null, again = false) {
    const s = sock, r = await readLog(only);
    if (r !== false || !logWhole || !again && logWaits === s) return r;   // (also when a check of single lines had taken the whole log's place)
    if (!again) logTries = 0;
    logWaits = s;
    const wait = [2000, 5000, 15000][logTries++];
    if (wait) setTimeout(() => { if (logWaits === s) logWaits = null; if (s === sock && logWhole && !signal.aborted) completeLog(null, true); }, wait);
    else { logWaits = null; logTurn = ctx.state?.turn || 0; }
    return r;
  }
  /** The log lines of a question. 0.3.3 (J-13): the server repeats an open question with its lines (you came back): not again. */
  function logQuestion(m) {
    if (logTurn && (m.state?.turn || 0) > logTurn) { logTurn = 0; completeLog(null, true); }
    if (!m.log) return;
    const q = m.seq == null ? null : [m.seq, m.log.length, m.log[m.log.length - 1]].join('|');
    if (q && q === logData.q) return;
    addLog(m.log, m.state, m.state?.turn);   // (the turn: one that began while you were away)
    logData.q = q;   // (kept with the log: a reload gets the question again too)
  }
  /** only: put in nothing but these lines (claimWatch). false = the server could not be asked. */
  async function readLog(only = null) {
    if (only && logWhole) only = null; else if (!only) logWhole = true;
    if (isRemote || typeof ws !== 'string' || !location.protocol.startsWith('http')) return;
    const mine = ++logAsk, s = sock, token = seatToken;
    const stale = () => signal.aborted || mine !== logAsk || s !== sock || token !== seatToken || !ctx.state;
    try {
      const v = await readGameAt();
      if (stale()) return only ? false : undefined;   // (another check took its place: these lines are asked again)
      if (!v) return false;
      if (logData.at && logData.at !== v) clearLog();
      logData.at = v;
      recap.setGame(v, ctx.state);
      const r = await fetch('/api/game/log', { cache: 'no-store' });
      if (!r.ok) return false;
      const lines = parseGameLog(await r.text());
      if (stale()) return only ? false : undefined;
      if (!lines || !lines.length) return;
      logData.entries = mergeGameLog(logData.entries, lines, only).slice(-900);
      if (only) { recap.fill(lines, ctx.state); logDirty = true; addLog([], ctx.state); return; }
      logWhole = false;
      const last = lines[lines.length - 1];
      if (last.t && !(logData.lt >= last.t)) { logData.lt = last.t; logData.la = last.a; }
      recap.fill(lines, ctx.state);
      logDirty = true; addLog([], ctx.state);
    } catch { return false; /* the server is away: the log stays as it is */ }
  }
  function clearLog() {
    logData = { sig: '', turn: 0, entries: [] }; logDirty = true;   // R15 final-table: lt / la (the engine log's turn) go too
    try { sessionStorage.removeItem(logKey); } catch { /* ignore */ }
    $('.tw-loglines').innerHTML = '';
  }
  /**
   * R15 final-table (acceptance F3: "the log files the end of your turn under the next player's turn"): each line goes
   * under the turn it happened in, not the turn of the state it came with (one state per batch: a batch's state can
   * already be the next turn's). The engine's own "Turn: Turn 10 (Ashling)" line marks where a turn begins in its log:
   * engine lines before it belong to the turn before. turn = the turn the server says the message happened in (updates
   * and autoPassed carry it); it also covers a marker the table never saw (a reload without the saved log). Lines the
   * table writes itself use turn, else the engine log's current turn.
   */
  const TURN_LINE = /^Turn: Turn (\d+) \((.+)\)\s*$/;
  /**
   * 0.3.3: the names of the cards that lie face down (or did a moment ago) and that you can read, unless st shows the card face up.
   * A log line with one of them is marked fd: a bug report can be read by everybody, so it leaves the name out, also once the
   * card is another player's and has no name here any more. Nothing else reads the mark.
   */
  const downNames = st => {
    const down = new Map(), open = new Set();
    for (const s of new Set([ctx.prevState, ctx.state, st])) for (const c of [...(s?.players || []).flatMap(p => [p.battlefield, p.phasedOut, p.exile, p.command, p.graveyard].flatMap(z => z || [])), ...(s?.stack || []).map(it => it?.source)]) {
      if (c?.faceDown) { if (c.name && !c.name.startsWith('(hidden')) down.set(c.id, c.name); } else if (c && s === st) open.add(c.id);
    }
    return [...new Set([...down].filter(([id]) => !open.has(id)).flatMap(([, n]) => [n, ...(n.includes(' // ') ? n.split(' // ') : [])]))];
  };
  function addLog(lines, s, turn) {
    const st = s || ctx.state;
    // R31 (polish): on the phone no "[Sandbox]" prefix and no name said twice ("Electrolyze - Electrolyze deals ...")
    if (ctx.phone?.active) lines = lines.map(l => { const f = t => String(t).replace(/^\[Sandbox\]\s*/, '').replace(/^(.{3,60}?) - /, '$1'); return typeof l === 'string' ? f(l) : l && typeof l.text === 'string' ? { ...l, text: f(l.text) } : l; });
    if (st) { logData.sig = logSig(st); logData.turn = Math.max(logData.turn || 0, st.turn || 0); }
    const hint = typeof turn === 'number' && turn > 0 ? turn : null;
    const firstMark = lines.find(l => typeof l === 'string' && TURN_LINE.test(l)), marked = !!firstMark;
    // no engine turn seen yet: the lines before this batch's first turn line belong to the turn before it ("Turn 1": the
    // mulligans, "Before the game"), not to the state's turn
    // (0.3.3, J-16: nor to an older turn, when turns were missed while you were away)
    if (marked && !(logData.lt >= Number(TURN_LINE.exec(firstMark)[1]) - 1)) { logData.lt = Number(TURN_LINE.exec(firstMark)[1]) - 1; logData.la = ''; }
    if (hint && !marked && !(logData.lt >= hint)) { logData.lt = hint; logData.la = st && st.turn === hint ? st.activePlayer || '' : ''; }
    const fd = lines.length ? downNames(st) : [];
    for (const l of lines) {
      const x = typeof l === 'string' ? l : (l.text || JSON.stringify(l));
      const tm = typeof l === 'string' ? TURN_LINE.exec(l) : null;
      if (tm) { logData.lt = Number(tm[1]); logData.la = tm[2]; }
      let t = logData.lt, a = logData.la || '';
      if (typeof l !== 'string' && hint) { t = hint; if (hint !== logData.lt) a = st && st.turn === hint ? st.activePlayer || '' : ''; }
      if (t == null) { t = st?.turn || 0; a = st?.activePlayer || ''; }   // no engine turn seen yet (a reload without the saved log)
      if (typeof l === 'string' && claimed(logData.entries, t, x)) continue;   // 0.3.3: completeLog already had it (and looks again)
      logData.entries.push({ t, a, x, ...(l && l.alert ? { al: 1 } : {}), ...(l && l.quiet ? { q: 1 } : {}), ...(l && l.hidden ? { h: 1 } : {}) });
      if (typeof l === 'string' && lines.length < 40) ctx.midCaption?.(l);   // (not the whole game at once, after coming back)
      const own = fd.filter(n => x.includes(n)); if (own.length) logData.entries[logData.entries.length - 1].fd = own;
    }
    if (logData.entries.length > 900) logData.entries.splice(0, logData.entries.length - 900);
    logDirty = true;
    // 2026-12-18 perf: the lines of one message burst (several addLog calls in one task) are drawn once, before the frame
    if (!$('.tw-log').hidden && logMode === 'turns' && !logSoon) { logSoon = true; queueMicrotask(() => { logSoon = false; if (!$('.tw-log').hidden) renderLog(); }); }
    if (!logSaveTimer) logSaveTimer = setTimeout(() => { logSaveTimer = 0; try { sessionStorage.setItem(logKey, JSON.stringify(logData)); } catch { /* full */ } }, 800);
  }
  /** R9: a cast line names its targets ("… targeting Grizzly Bears") when the engine's line does not. */
  function withTargets(lines, u) {
    const it = (u.state?.stack || []).find(x => x.source?.id === u.card) || null;
    const names = it ? targetNames(it, u.state) : [];
    if (!names.length) return lines;
    return lines.map(l => typeof l === 'string' && /^(Add To Stack|Stack):.*\b(cast|activated)\b/.test(l) && !/\btargeting\b/i.test(l) ? `${l.replace(/\.\s*$/, '')} targeting ${names.join(', ')}` : l);
  }
  function targetNames(it, st = ctx.state) {
    const find = id => { for (const p of st?.players || []) for (const z of ['battlefield', 'graveyard', 'exile', 'hand', 'command']) { const c = (p[z] || []).find(x => x.id === id); if (c) return c.faceDown && p.name !== ctx.me ? 'a face-down card' : c.name; } const s = (st?.stack || []).find(x => x.id === id || x.source?.id === id); return s?.source?.faceDown && s.controller !== ctx.me ? 'a face-down card' : s?.source?.name || null; };
    return [...(it.targetPlayers || []).map(n => n === ctx.me ? 'You' : n), ...(it.targetCards || []).map(find), ...(it.targetStack || []).map(find)].filter(Boolean);
  }
  // "Mana Swamp - {T}: Add {B}." / "Mana: ... Add {G}" lines (shown again with "Details")
  const isManaLine = x => /^Mana\b/i.test(x) || /^[^:]{1,60}-\s*\{T\}:\s*Add\s/.test(x);
  const seenCards = new Map();          // name -> latest card json seen in any state (for hover in the log)
  function rememberCards(st) {
    for (const p of st?.players || []) for (const z of ['battlefield', 'graveyard', 'exile', 'hand', 'command']) for (const c of p[z] || []) if (c.name && c.name.length > 2) seenCards.set(c.name, c);
    for (const it of st?.stack || []) if (it.source?.name && it.source.name.length > 2 && !seenCards.has(it.source.name)) seenCards.set(it.source.name, it.source);   // R9: spells seen only on the stack stay hoverable in the log
    if (seenCards.size > 1500) seenCards.delete(seenCards.keys().next().value);
  }
  /**
   * R9 (owner: "a quick log I could click to see what happened in that round"): one engine line in plain English.
   * Returns {k: kind, t: text, d: detail} or {k, skip: true} for noise (steps, mana, draws, spells moving to the
   * graveyard after resolving), which "Details" shows again as the engine wrote it.
   */
  function plainLog(raw) {
    let t = cleanForge(raw).replace(/\s*\(\d+\)/g, '').replace(/^([A-Za-z][\w ]{0,24}):\s+\1:\s*/, '$1: ');
    const m = /^([A-Z][A-Za-z ]{1,22}):\s+/.exec(t);
    const tag = m ? m[1] : '';
    if (m) t = t.slice(m[0].length);
    t = t.trim().replace(/\.$/, '').replace(/\s*\(targeting ([^)]+)\)/, ' targeting $1');
    const you = p => p === 'You' || p === ctx.me;
    const v = (p, a, b) => you(p) ? a : b;
    let x;
    // tags as the bridge server sends them (Decider.cleanLog: Stack, Resolved, Moved, Replaced) or as Forge wrote them
    if (/^(Phase|Turn)$/.test(tag) || tag === 'Mana' || isManaLine(raw) || /\b(picked|made) \{/.test(t)) return { k: 'step', skip: true, t };
    if (tag === 'Replaced' || tag === 'Replacement Effect') return { k: 'step', skip: true, t: `${tag}: ${t}` };
    if (tag === 'Add To Stack' || tag === 'Stack') {
      if ((x = /^(.+?) cast (.+)$/.exec(t))) return { k: 'cast', t: `${x[1]} ${v(x[1], 'cast', 'casts')} ${x[2]}` };
      if ((x = /^(.+?) activated (.+)$/.exec(t))) return { k: 'cast', t: `${x[1]} ${v(x[1], 'activate', 'activates')} ${x[2]}` };
      if ((x = /^(.+?) triggered (.+?)(?: targeting (.+))?$/.exec(t))) return { k: 'trigger', t: `${x[2]} triggers${x[3] ? `, targeting ${x[3]}` : ''}` };
      return { k: 'cast', t };
    }
    if (tag === 'Resolve Stack' || tag === 'Resolved') {
      if ((x = /^(.{2,60}?) - (.+)$/.exec(t)) && !/^[IVX, ]+$/.test(x[1])) return { k: 'resolve', t: `${x[1]} resolves`, d: x[2] };
      if (/^[^.]{2,60}$/.test(t) && seenCards.has(t)) return { k: 'resolve', t: `${t} resolves` };
      return { k: 'resolve', t };
    }
    if (tag === 'Discard' && (x = /^(.+?) discards? (.+)$/.exec(t))) return { k: 'gone', t: `${x[1]} ${v(x[1], 'discard', 'discards')} ${x[2]}` };
    // R15 table-polish (N9): Forge's "Send countered spell to Graveyard" read "MovedSend countered spell to Graveyard"
    if ((x = /^Send countered spell to (?:the )?(\w+)$/i.exec(t))) return { k: 'gone', t: `The countered spell goes to the ${x[1].toLowerCase()}` };
    let zm = null;
    if ((tag === 'Zone Change' || tag === 'Moved') && (x = /^(.+?) was put into (\w+) from (\w+)$/i.exec(t))) zm = [x[1], x[2], x[3]];
    else if (tag === 'Moved' && (x = /^(.+?) went from the (.+?) to the (.+)$/i.exec(t))) zm = [x[1], x[3].replace(/ zone$/i, ''), x[2].replace(/ zone$/i, '')];
    if (zm) {
      const [n, to, from] = zm, T = to.toLowerCase(), F = from.toLowerCase();
      const card = seenCards.get(n);
      const creature = card ? isCreature(card) : true;
      if (T === 'graveyard') {
        if (F === 'battlefield') return { k: 'gone', t: creature ? `${n} dies` : `${n} is put into the graveyard` };
        if (F === 'hand') return { k: 'gone', t: `${n} is discarded` };
        if (F === 'library') return { k: 'other', t: `${n} is milled` };
        return { k: 'step', skip: true, t };                    // a spell after resolving
      }
      if (T === 'exile') return { k: 'gone', t: `${n} is exiled${F === 'battlefield' ? '' : ` from the ${F}`}` };
      if (T === 'hand') {
        if (F === 'library') return { k: 'step', skip: true, t };   // a draw
        return { k: 'gone', t: F === 'battlefield' ? `${n} returns to its owner's hand` : `${n} returns to hand from the ${F}` };
      }
      if (T === 'battlefield') return F === 'stack' ? { k: 'step', skip: true, t } : { k: 'other', t: `${n} enters the battlefield${F === 'graveyard' ? ' from the graveyard' : ''}` };
      if (T === 'library') return { k: 'gone', t: `${n} is put into the library` };
      if (T === 'command') return { k: 'other', t: `${n} goes to the command zone` };
      if (T === 'stack') return { k: 'step', skip: true, t };
      return { k: 'other', t: `${n} moves from the ${F} to the ${T}` };
    }
    if (tag === 'Life' && (x = /^(.+?) (-?\d+) > (-?\d+)$/.exec(t))) {
      const d = Number(x[3]) - Number(x[2]);
      return { k: d < 0 ? 'lifedown' : 'lifeup', t: `${x[1]} ${d < 0 ? v(x[1], 'lose', 'loses') : v(x[1], 'gain', 'gains')} ${Math.abs(d)} life (${x[2]} → ${x[3]})` };
    }
    if (tag === 'Damage') return { k: 'damage', t };
    if (tag === 'Combat' || /\bassigned .+ to (attack|block)\b/.test(t)) {
      if ((x = /^(.+?) assigned (.+?) to attack (.+)$/.exec(t))) return { k: 'attack', who: x[1], card: x[2], def: x[3], t };
      if ((x = /^(.+?) assigned (.+?) to block (.+)$/.exec(t))) return { k: 'block', t: `${x[1]} ${v(x[1], 'block', 'blocks')} ${x[3]} with ${x[2]}` };
      if ((x = /^(.+?) didn't block (.+)$/.exec(t))) return { k: 'other', t: `${x[1]} ${v(x[1], "don't", "doesn't")} block ${x[2]}` };
      return { k: 'other', t };
    }
    if (tag === 'Land') {
      if ((x = /^(.+?) played (.+)$/.exec(t))) return { k: 'land', t: `${x[1]} ${v(x[1], 'play', 'plays')} ${x[2]}` };
      return { k: 'step', skip: true, t };                       // "picked {U}"
    }
    return { k: 'other', t, tag };
  }
  let logMode = 'turns';
  function openLog(mode = logMode) {
    logMode = mode === 'me' ? 'me' : 'turns';
    const l = $('.tw-log');
    l.hidden = false;
    l.dataset.mode = logMode;
    l.querySelectorAll('.tw-logtabs button').forEach(b => { const on = b.dataset.mode === logMode; b.classList.toggle('tw-on', on); b.setAttribute('aria-selected', String(on)); });
    feedUnread = 0;                                     // the badge counts what you have not looked at in either tab
    if (logMode === 'me') { $('.tw-away').hidden = true; renderFeed(); }
    else { logDirty = true; renderLog(); renderFeed(); }
    $('.tw-loglines').scrollTop = 0;
  }
  function closeLog() { $('.tw-log').hidden = true; renderFeed(); }
  function toggleLog(mode) {
    const open = !$('.tw-log').hidden;
    if (open && (mode == null || mode === logMode)) closeLog(); else openLog(mode ?? 'turns');
  }
  let markRe = { src: null, re: null };
  /** Player names coloured by seat, card names hoverable (preview + right-click details), longest names first. */
  function nameMarker() {
    const s = ctx.state;
    const players = new Map();
    (s?.players || []).forEach((p, i) => { players.set(esc(p.name), p.name === ctx.me ? 'me' : String(i % 4)); });
    if (s?.you || ctx.me) players.set('You', 'me');
    const cardsByName = new Map();
    for (const p of s?.players || []) for (const z of ['battlefield', 'graveyard', 'exile', 'hand', 'command']) for (const c of p[z] || []) if (c.name && c.name.length > 2) cardsByName.set(esc(c.name), c);
    for (const [n, c] of seenCards) if (!cardsByName.has(esc(n))) cardsByName.set(esc(n), c);   // #23: cards that left play too
    for (const it of s?.stack || []) if (it.source?.name) cardsByName.set(esc(it.source.name), it.source);
    const words = [...players.keys(), ...cardsByName.keys()].sort((a, b) => b.length - a.length).map(w => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
    // 2026-12-18 perf: the (big) pattern is built again only when the names change
    const src = words.join('|');
    if (src !== markRe.src) markRe = { src, re: words.length ? new RegExp(`(?<![\\w&])(${src})(?![\\w])`, 'g') : null };
    const re = markRe.re;
    const mark = h => re ? h.replace(re, w => players.has(w) ? `<b class="tw-lp tw-lp${players.get(w)}">${w}</b>` : `<span class="tw-logcard" data-name="${w}">${w}</span>`) : h;
    return { mark, cardsByName };
  }
  function hoverNames(box, cardsByName) {
    let byName = cardsByName;
    if (!byName) {
      const nm = nameMarker(); byName = nm.cardsByName;
      for (const li of box.querySelectorAll('li:not(.tw-feed-turn)')) li.innerHTML = nm.mark(li.innerHTML);
    }
    for (const sp of box.querySelectorAll('.tw-logcard')) {
      sp._card = byName.get(sp.dataset.name) || seenCards.get(sp.textContent) || { name: sp.textContent };
      ctx.bindInspect(sp);
    }
  }
  function renderLog() {
    if (!logDirty || logMode !== 'turns') return;
    logDirty = false;
    const box = $('.tw-loglines');
    const details = !!ctx.settings.logPhases;
    const { mark, cardsByName } = nameMarker();
    // turns in play order, lines chronological inside a turn; consecutive attack lines merge into one sentence
    const turns = [];
    for (const en of logData.entries) {
      let cur = turns[turns.length - 1];
      if (!cur || cur.t !== en.t) { cur = { t: en.t, a: en.a, lines: [], quiet: new Set() }; turns.push(cur); }
      if (!cur.a && en.a) cur.a = en.a;
      // R6 QA / R9: "Auto-passed: …" once per reason in a turn (the server sends one per step)
      if (en.q && !details) { if (cur.quiet.has(en.x)) continue; cur.quiet.add(en.x); }
      const p = en.q || en.al ? { k: en.al ? 'alert' : 'quiet', t: cleanForge(en.x) } : plainLog(en.x);
      if (p.skip && !details) continue;
      if (p.skip) { cur.lines.push({ k: 'step', t: cleanForge(en.x).replace(/\s*\(\d+\)/g, '') }); continue; }
      const prev = cur.lines[cur.lines.length - 1];
      if (p.k === 'attack' && prev && prev.k === 'attack' && prev.who === p.who && prev.def === p.def) { prev.cards.push(p.card); continue; }
      // R14 final: the same line again (8 identical triggers or resolutions) is one line with "×8"
      if (p.k !== 'attack' && prev && prev.k === p.k && prev.t === p.t && (prev.d || '') === (p.d || '') && prev.tag === p.tag) { prev.n = (prev.n || 1) + 1; continue; }
      cur.lines.push(p.k === 'attack' ? { ...p, cards: [p.card] } : { ...p });
    }
    // 2026-12-18 perf: each turn's block is described as [class, html] rows (exactly what was drawn before) and only
    // the blocks that differ from what is on screen are built; the others keep their nodes (a new line used to rebuild
    // and re-bind up to 900 lines). Newest turn first, as before.
    const want = [];   // oldest first: {sig, rows}
    for (const g of turns) {
      if (!g.lines.length) continue;
      const who = g.a ? (g.a === ctx.me ? 'You' : g.a) : '';
      const rows = [['tw-logturn' + (g.a === ctx.me ? ' tw-logturn-me' : ''), g.t ? `Turn ${g.t}${who ? ` — ${mark(esc(who))}` : ''}` : 'Before the game']];
      for (const l of g.lines) {
        let text = l.t;
        if (l.k === 'attack') {
          const you = l.who === 'You' || l.who === ctx.me;
          text = `${l.who} ${you ? 'attack' : 'attacks'} ${l.def} with ${l.cards.length > 4 ? `${l.cards.length} creatures (${l.cards.slice(0, 3).join(', ')}…)` : l.cards.join(', ')}`;
        }
        const tagH = l.tag ? `<i class="tw-logtag">${esc(l.tag)}</i>` : '';
        const det = l.d ? ` <span class="tw-logdet">— ${mark(esc(l.d.length > 120 && !(ctx.phone?.active || ctx.touchText?.('click') === 'tap') ? l.d.slice(0, 117) + '…' : l.d))}</span>` : '';
        rows.push([`tw-logline tw-lk-${l.k}`, tagH + mark(esc(text)) + (l.n > 1 ? ` <i class="tw-logx">×${l.n}</i>` : '') + det]);
      }
      want.push({ sig: rows.map(r => r[0] + '\u0001' + r[1]).join('\u0002'), rows });
    }
    if (!want.length) {
      box.replaceChildren(el('div', 'tw-dim tw-logempty', 'Nothing has happened yet.'));
      logBlocks = [];
      hoverNames(box, cardsByName);
      return;
    }
    // blocks still on screen (the "About you" tab and clearLog empty the same box), by drawing
    const old = new Map();
    for (const b of logBlocks) if (b.nodes[0]?.parentNode === box) { if (!old.has(b.sig)) old.set(b.sig, []); old.get(b.sig).push(b); }
    const fresh = [];
    const blocks = want.map(w => {
      const b = old.get(w.sig)?.shift();
      if (b) return b;
      const nb = { sig: w.sig, nodes: w.rows.map(([cls, html]) => el('div', cls, html)) };
      fresh.push(nb);
      return nb;
    });
    const nodes = [];
    for (let i = blocks.length - 1; i >= 0; i--) nodes.push(...blocks[i].nodes);
    const keep = new Set(nodes);
    for (const c of [...box.childNodes]) if (!keep.has(c)) c.remove();
    let ref = box.firstChild;
    for (const n of nodes) { if (n === ref) ref = ref.nextSibling; else box.insertBefore(n, ref); }
    logBlocks = blocks;
    // card names: the newest card json on every name (as when all was drawn again); listeners on the new lines only
    for (const sp of box.querySelectorAll('.tw-logcard')) sp._card = cardsByName.get(sp.dataset.name) || seenCards.get(sp.textContent) || { name: sp.textContent };
    for (const b of fresh) for (const n of b.nodes) for (const sp of n.querySelectorAll('.tw-logcard')) ctx.bindInspect(sp);
  }
  let logBlocks = [];   // what renderLog drew, oldest turn first: {sig, nodes}
  let saidAt = 0, said = '';
  function say(text) { said = text; saidAt = Date.now(); $('.tw-sr').textContent = text; }
  /** 0.3.3: a screen reader hears the question when one opens (with "Your turn" or the cast that came a moment before). */
  function sayQuestion(d) {
    const open = dialogs.current === d && $('.tw-modal .tw-dlg h3, .tw-dlg h3, .tw-dlg h2')?.textContent;
    const p = [...root.querySelectorAll('.tw-actions .tw-prompt > *')].map(x => x.textContent.trim()).filter(Boolean).map(t => t.replace(/[.:]?$/, '.')).join(' ');
    const t = (open ? `${open}. ${cleanForge(d.prompt || '')}` : p).replace(/\s+/g, ' ').trim();
    if (t) $('.tw-sr').textContent = (Date.now() - saidAt < 1500 && said ? said.replace(/[.]?$/, '. ') : '') + t.slice(0, 400);
  }
  /** News in plain words: five seconds on the table, and in the log to read again. */
  ctx.tell = text => { addLog([{ text, hidden: true }], ctx.state); toast(text, '', 5000); pushFeed(text); };
  function toast(text, cls = '', ms = 2600) {
    const box = $('.tw-toasts');
    text = ctx.touchText ? ctx.touchText(text) : text;   // R21 mtable
    const t = el('div', 'tw-toast ' + cls, esc(text));
    if (cls === 'warn') [...box.children].find(x => x.textContent === t.textContent)?.remove();   // 0.3.3: pressed again while it is up: shown anew, not twice
    box.append(t);
    setTimeout(() => t.classList.add('tw-out'), ms);
    setTimeout(() => t.remove(), ms + 400);
    // 0.3.3 (hunt): two at most over your creatures; a red or yellow one is never dropped for a plain one
    const live = [...box.children].filter(x => !x.classList.contains('tw-out'));
    while (live.length > 2) { const i = Math.max(0, live.findIndex(x => !/\b(?:bad|warn|tw-notice)\b/.test(x.className))); live.splice(i, 1)[0].remove(); }
  }
  /** R2-6: after a click on a control (checkbox, select, button) the keyboard belongs to the table again. */
  function refocus() {
    const a = document.activeElement;
    if (a && a !== document.body && root.contains(a) && isTextInput(a)) return;
    try { root.focus({ preventScroll: true }); } catch { /* fine */ }
  }
  function renderMetrics() {
    const m = ctx.metrics;
    $('.tw-metrics').innerHTML = `<b>${m.actions}</b> decisions · <b>${m.clicks}</b> clicks<br><b>${m.autoAnswered}</b> routine answers given for you<br><b>${m.autoPassed}</b> unimportant passes skipped`;
  }

  function renderSettings() {
    const s = ctx.settings.stops, panel = $('.tw-settings');
    if (s.autoEndTurn === undefined) s.autoEndTurn = true;   // R14 engine: server default is on
    const chk = (key, label, note, obj = 'stops') => {
      const v = obj === 'stops' ? s[key] : ctx.settings[key];
      return `<label class="tw-check"><input type="checkbox" data-key="${key}" data-obj="${obj}" ${v ? 'checked' : ''}><span>${label}${note ? `<small>${note}</small>` : ''}</span></label>`;
    };
    const remembered = Object.keys(ctx.settings.remembered).length + Object.keys(ctx.settings.rememberedOrders).length;
    const targets = Object.entries(ctx.settings.rememberedTargets || {});
    panel.innerHTML = `<header><h3>When should the game stop for you?</h3><button class="tw-x" title="Close (Esc)" aria-label="Close">${icon('close')}</button></header>
      <div class="tw-drawer-body">
      <p class="tw-dim">The table stops only when something matters to you, and then shows everything you could do — even things it is not sure you can afford.</p>
      ${chk('stopWhenTargeted', 'Something targets me or my things')}
      ${chk('stopWhenAttacked', 'I am attacked')}
      ${chk('stopOnMassEffects', 'An opponent casts something that hits everyone', 'Board wipes, "each player sacrifices"…')}
      ${chk('stopBeforeMyTurn', 'End step of the player before me', 'The usual moment for instant-speed plays')}
      ${chk('stopOnEveryOpponentSpell', 'Every opponent spell', 'Full control: many more stops')}
      ${chk('endTurnInterrupts', '"End turn" still stops if I am targeted or attacked, or for a spell that hits everyone')}
      ${chk('autoEndTurn', 'End my turn automatically when I have nothing to play', 'No land drop, nothing affordable, no attackers: the turn passes with a short note')}
      <label class="tw-field-l" title="How long each opponent action (attack, target, spell resolving) stays on screen. The AI still thinks at full speed. The top bar's Slow / Normal / Fast sets this with the animation speed.">Opponent pace <select class="tw-pace">${[['fast', 'Fast'], ['normal', 'Normal'], ['relaxed', 'Relaxed']].map(([v, l]) => `<option value="${v}" ${(s.oppPace || 'normal') === v ? 'selected' : ''}>${l}</option>`).join('')}</select></label>
      <h4>Extra stops</h4>
      <p class="tw-dim">Or click the small markers under the step names in the top bar (upper = your turn, lower = opponents').</p>
      <div class="tw-stopgrid"><b>Step</b><b>Mine</b><b>Theirs</b>
      ${PHASES.filter(p => !['UNTAP', 'CLEANUP'].includes(p[0])).map(([k, l]) => `<span>${l}</span><input type="checkbox" aria-label="Stop in ${esc(l)}, mine" data-step="${k}" data-which="myStops" ${s.myStops.includes(k) ? 'checked' : ''}><input type="checkbox" aria-label="Stop in ${esc(l)}, theirs" data-step="${k}" data-which="theirStops" ${s.theirStops.includes(k) ? 'checked' : ''}>`).join('')}
      </div>
      <h4>Let these resolve for the rest of this game</h4>
      <div class="tw-yieldlist">${s.yieldTo.length ? s.yieldTo.map(n => `<span class="tw-chip">${esc(n)} <button data-unyield="${esc(n)}" title="Stop for it again">${icon('close')}</button></span>`).join('') : '<span class="tw-dim">None. Use "Always let … resolve" on a stack item or in the card details.</span>'}</div>
      ${s.yieldTo.length ? '<button class="tw-btn tw-clearyield">Clear the list</button>' : ''}
      <h4>Answer for me</h4>
      <label class="tw-field-l" title="Smart: auto-pay leaves untapped the lands your instants and flash cards in hand need (and any card you pin: right-click it, Keep mana open), and says what it keeps open. Forge's plan: Forge's own choice. Let me pick: every payment waits for you to tap lands or press Auto-pay.">Auto-pay <select class="tw-paymode">${[['smart', 'Smart: keep mana for my instants'], ['forge', "Forge's plan"], ['pick', 'Let me pick each time']].map(([v, l]) => `<option value="${v}" ${(!ctx.settings.autoPay ? 'pick' : s.payMode === 'forge' ? 'forge' : 'smart') === v ? 'selected' : ''}>${l}</option>`).join('')}</select></label>${/* R26 mana: one select (was the "Pay mana automatically" checkbox) */ ''}
      ${chk('autoPayPreview', 'Show which lands auto-pay will tap first', 'The sources light up and Space accepts (a plan that says "could" or "may pay life" needs a click); click sources to pay your own way. Off: auto-pay at once', 'root')}
      ${chk('commanderHome', 'Send my commander to the command zone when it would die or be exiled', '', 'root')}
      ${chk('midCaptions', 'Show each action in the middle of the table', 'One short line at a time between the boards, for everybody at the table: "Ashling casts Sol Ring". Good while you learn the game', 'root')}
      ${chk('landsApart', 'Show each of my lands on its own', 'Off: identical lands share a pile with a number; click the number to spread them out', 'root')}
      ${chk('autoPickSingle', 'Auto-pick a single legal target', 'When only one target is possible, it is picked after a short highlight (Esc cancels)', 'root')}
      ${chk('autoOrderTriggers', 'Auto-order identical triggers', "When the order can't matter: identical text, only life/draw triggers, or cards going to exile (a toast says so)", 'root')}
      ${chk('autoOrderMine', 'Auto-order my triggers without choices', "When all the triggers are yours and none targets or chooses anything (careful: the order of your own triggers can still matter, e.g. battle cry before tokens)", 'root')}
      ${chk('pauseOnReveals', 'Pause on opponent reveals', 'Off: an opponent showing you cards ("Looking at cards in X\'s hand") is shown in a side panel and acknowledged for you', 'root')}
      <p class="tw-dim">${remembered} remembered answer${remembered === 1 ? '' : 's'}. <button class="tw-btn tw-forget">Forget them</button></p>
      <p class="tw-dim">Something wrong in this game? <button class="tw-btn tw-bugreport">Report a bug</button></p>
      <h4>Always target</h4>
      <div class="tw-yieldlist tw-rtlist">${targets.length ? targets.map(([src, r]) => `<span class="tw-chip">${esc(src)} → ${esc(r.player ? (r.player === ctx.me ? 'you' : r.player) : r.card)} <button data-untarget="${esc(src)}" title="Ask again for this card">${icon('close')}</button></span>`).join('') : '<span class="tw-dim">None. When a card targets the same player or card again, its target prompt offers "Always target …".</span>'}</div>
      ${targets.length ? '<button class="tw-btn tw-cleartargets">Clear remembered targets</button>' : ''}
      <h4>Animation</h4>
      ${/* R19 finish (#1): one speed control, the top bar's Slow / Normal / Fast; only "Instant" is here */ ''}<label class="tw-check"><input type="checkbox" class="tw-instant" ${anim.speed === 0 ? 'checked' : ''}><span>Instant animations<small>No card movement, and opponents' actions don't pause. The game's speed is the top bar's Slow / Normal / Fast</small></span></label>
      <h4>Opponents</h4>
      <label class="tw-field-l">Opponents view <select class="tw-oppview">${[['', 'Automatic (Focus for 3+, Split for 2)'], ['focus', 'Focus: one board large, tabs for the rest'], ['split', 'Split: two boards side by side'], ['all', 'All: every board at once']].map(([v, l]) => `<option value="${v}" ${(savedView() || '') === v ? 'selected' : ''}>${l}</option>`).join('')}</select></label>
      <p class="tw-dim">Focus follows the game: the active player on their turn, whoever attacks or targets you, whoever you attack. Click a tab to pin a board; click it again or Auto to follow the game.</p>
      <h4>Keys</h4>
      <p class="tw-keys"><kbd>Space</kbd> pass / next · hold over a card to inspect<br><kbd>E</kbd> end turn · <kbd>H</kbd> hold · <kbd>R</kbd> resolve all · <kbd>Z</kbd> undo<br><kbd>Tab</kbd> next target · <kbd>Enter</kbd> confirm · <kbd>Esc</kbd> cancel / close<br><kbd>L</kbd> log (by turn) · <kbd>W</kbd> log (about you) · <kbd>S</kbd> settings · <kbd>M</kbd> click counter · <kbd>V</kbd> shrink a question<br><kbd>P</kbd> pause / play (top bar: Pause and Slow / Normal / Fast)<br><kbd>?</kbd> how to play: turn steps, buttons, every key<br>Drag a hand card onto the battlefield to play it · right-click a card for details</p>
      </div>`;
    // R29 (m4): on a touch screen the settings say "tap", without keys ("click sources... Space accepts"); the Keys part goes
    if (root.classList.contains('tw-touch')) {
      const w = document.createTreeWalker(panel, NodeFilter.SHOW_TEXT);
      for (let n = w.nextNode(); n; n = w.nextNode()) { const t = ctx.touchText(n.nodeValue); if (t !== n.nodeValue) n.nodeValue = t; }
      for (const e of panel.querySelectorAll('[title]')) e.title = ctx.touchText(e.title);
      const keys = panel.querySelector('.tw-keys'); if (keys) { keys.previousElementSibling?.matches('h4') && keys.previousElementSibling.remove(); keys.remove(); }
    }
    panel.querySelector('.tw-x').onclick = () => { panel.hidden = true; };
    panel.querySelectorAll('input[data-key]').forEach(i => i.onchange = () => { (i.dataset.obj === 'stops' ? s : ctx.settings)[i.dataset.key] = i.checked; ctx.saveSettings(); if (i.dataset.key === 'midCaptions') midCapOn(); if (i.dataset.key === 'landsApart' || i.dataset.key === 'midCaptions') { render(); decide.render(); } });
    panel.querySelectorAll('input[data-step]').forEach(i => i.onchange = () => toggleStop(i.dataset.which, i.dataset.step));
    panel.querySelector('.tw-pace').onchange = e => { s.oppPace = e.target.value; ctx.saveSettings(); pace.draw(); };   // R8: sent in smartStops; R19 pause: the top bar's speed follows
    panel.querySelector('.tw-instant').onchange = e => { anim.setSpeed(e.target.checked ? 0 : pace.animSpeed()); };   // R19 finish (#1)
    panel.querySelector('.tw-oppview').onchange = e => setView(e.target.value || null);
    panel.querySelector('.tw-paymode').onchange = e => {   // R26 mana: "pick" = never auto-accept (autoPay off); the plan stays
      const v = e.target.value;
      ctx.settings.autoPay = v !== 'pick';
      if (v !== 'pick') s.payMode = v;
      ctx.saveSettings();
    };
    // 0.3.3 (owner): the game's state, the open question and the last log lines, with names replaced (common/bugreport.js)
    panel.querySelector('.tw-bugreport').onclick = () => import('../common/bugreport.js')
      .then(m => m.reportBug({ state: ctx.state, decision: ctx.decision, log: logData.entries, me: ctx.me }))
      .catch(() => toast('Could not build the report.', 'bad'));
    panel.querySelector('.tw-forget').onclick = () => { ctx.settings.remembered = {}; ctx.settings.rememberedOrders = {}; ctx.saveSettings(); renderSettings(); };
    panel.querySelectorAll('[data-unyield]').forEach(b => b.onclick = () => { ctx.setYield(b.dataset.unyield, false); renderSettings(); });
    panel.querySelectorAll('[data-untarget]').forEach(b => b.onclick = () => { delete ctx.settings.rememberedTargets[b.dataset.untarget]; ctx.saveSettings(); toast(`${b.dataset.untarget} will ask for its target again`); renderSettings(); });
    const ct = panel.querySelector('.tw-cleartargets'); if (ct) ct.onclick = () => { ctx.settings.rememberedTargets = {}; ctx.saveSettings(); toast('Remembered targets cleared'); renderSettings(); };
    const cy = panel.querySelector('.tw-clearyield'); if (cy) cy.onclick = () => { s.yieldTo.length = 0; ctx.saveSettings(); renderSettings(); renderStack(); };
    cmdFx.settings(panel);   // R19 commander: "Commander entrance" under Animation
    sfx.settings(panel);   // R6 audio: "Sound" section
  }

  // ---------------------------------------------------------------- game over
  function showGameOver(m) {
    gameOver = true; ctx.gameIsOver = true; dropConcede();
    pace.gameOver(true);   // R19 pause: nothing to pause any more
    midCap.clear();   // fb-0177
    ctx.neverPay?.clear();   // R15 table-polish: "don't pay for <card>" rules end with the game
    ctx.holdUp.clear();   // R26 mana: so do "keep mana open" pins
    sfx.gameOver(m);   // R6 audio: victory / defeat stinger
    if (m.state) { ctx.prevState = ctx.state; ctx.state = m.state; ctx.me = m.state.you || ctx.me; render(); }
    ctx.decision = null; decide.render(); dialogs.close(); arrows.stopAim();
    arrows.redraw();
    root.classList.add('tw-gameover'); root.classList.remove('tw-myturn', 'tw-out-me');
    $('.tw-outbar').hidden = true; $('.tw-ask').hidden = true;
    $('.tw-turn-who').textContent = 'Game over';
    $('.tw-turn-av').textContent = $('.tw-turn-av')._who = ''; $('.tw-turn-av').classList.remove('tw-me-av');
    $('.tw-b-concede').disabled = true;
    const over = $('.tw-over');
    { const aw = $('.tw-away'); aw.hidden = true; clearTimeout(aw._t); }   // 0.3.3 (hunt): it lay over the finished game (View board)
    over.classList.remove('tw-peek');            // a second game over at the same table shows its card again (QA #8)
    const won = m.winner === ctx.me || (Array.isArray(m.winners) && m.winners.includes(ctx.me));   // R10 formats: a team wins together
    if (Array.isArray(m.winners) && m.winners.length > 1 && !won) m = { ...m, winner: 'Team ' + m.winners.join(' & ') };   // "Team Brannoc & Corvina wins"
    const mt = ctx.metrics;
    // R3: the server keeps the game's counters ("durationMs", "playerStats"); they survive a reload or rejoin,
    // so they win over this window's own counts (clicks and routine answers exist only here)
    const ps = (m.playerStats && m.playerStats[ctx.me]) || {};
    const ms = typeof m.durationMs === 'number' && m.durationMs > 0 ? m.durationMs : Date.now() - mt.started;
    const timeStat = ms < 60000 ? [Math.max(1, Math.round(ms / 1000)), 'Sec played'] : [Math.round(ms / 60000), 'Min played'];
    const decisions = typeof ps.decisions === 'number' ? ps.decisions : mt.actions;
    const autoPassed = typeof ps.autoPassed === 'number' ? ps.autoPassed : mt.autoPassed;
    const myTurns = typeof ps.turns === 'number' ? ps.turns : null;
    let seatStats = m.playerStats ? Object.entries(m.playerStats).filter(([, v]) => v && typeof v.turns === 'number') : [];
    // R15 live-modes: Two-Headed Giant teams take their turns together (Forge counts them for one seat: "Ashling 0"), so
    // the line reads per team: "You + Ashling 8 · Brannoc + Corvina 8"
    if (m.teams && typeof m.teams === 'object' && /\+team$/.test(m.format || '')) {
      const g = new Map();
      for (const [n, v] of seatStats) { const k = m.teams[n]; const e = g.get(k) || { names: [], turns: 0 }; e.names.push(n === ctx.me ? 'You' : n); e.turns = Math.max(e.turns, v.turns); g.set(k, e); }
      seatStats = [...g.values()].map(e => [e.names.join(' + '), { turns: e.turns }]);
    }
    if (m.state) recap.record(m.state);   // R10: the final life totals end the chart
    // 0.3.3 (E-1): you conceded and the others' game was stopped without a winner: that is no draw for you
    const quit = !!m.draw && (m.eliminated || []).some(e => e.player === ctx.me && e.how === 'conceded');
    over.innerHTML = `<div class="tw-over-box ${won ? 'tw-won' : m.draw ? '' : 'tw-lost'}">
      <div class="tw-over-icon">${icon(won ? 'crown' : m.draw ? 'shield' : 'sword')}</div>
      <h2>${quit ? 'You conceded' : m.stuck ? 'The game was stopped' : m.draw ? (m.turnCapReached ? 'Turn limit reached' : 'Draw') : won ? 'Victory' : `${esc(m.winner)} ${(m.winners || []).length > 1 ? 'win' : 'wins'}`}</h2>
      <p class="tw-dim">${quit ? `For the others the game ended without a winner. ${m.drawReason ? esc(m.drawReason) : ''}` : m.draw ? esc(drawText(m)) : won ? (Array.isArray(m.winners) && m.winners.length > 1 ? `Your team wins: ${m.winners.map(n => n === ctx.me ? 'you' : esc(n)).join(' and ')}.` : m.wonBy ? `You won the game with ${esc(m.wonBy)}.` : 'You are the last one standing.') : `${m.wonBy ? `${esc(m.winner)} won the game with ${esc(m.wonBy)}. ` : ''}Better luck next game.`}</p><!-- R15 live-modes: a team win is not "the last one standing" -->
      <div class="tw-over-stats">
        <div title="${myTurns != null ? `Turns of the game; ${myTurns} of them were yours` : 'Turns of the game'}"><b>${m.turns ?? ctx.state?.turn ?? '?'}</b><span>Turns${myTurns != null && seatStats.length <= 1 ? ` · ${myTurns} yours` : ''}</span></div><!-- R17 mana: "8 yours" only when the "Turns taken" line below doesn't say it -->
        <div><b>${timeStat[0]}</b><span>${timeStat[1]}</span></div>
        <div title="Questions the game asked you"><b>${decisions}</b><span>Decisions</span></div>
        <div title="${root.classList.contains('tw-touch') || device.touch ? 'Taps' : 'Clicks'} in this window"><b>${mt.clicks}</b><span>${root.classList.contains('tw-touch') || device.touch ? 'Taps' : 'Clicks'}</span></div>
        <div title="Priorities passed for you without asking"><b>${autoPassed}</b><span>Auto-passes</span></div>
        <div title="Routine questions this window answered for you"><b>${mt.autoAnswered}</b><span>Auto-answers</span></div>
      </div>
      ${seatStats.length > 1 ? `<p class="tw-dim tw-over-seats">Turns taken: ${seatStats.map(([n, v]) => `<b>${esc(n === ctx.me ? 'You' : n)}</b> ${v.turns}`).join(' · ')}</p>` : ''}
      ${sandbox.overHtml(m)}
      ${recap.html(m.state || ctx.state, ctx.me)}
      ${supportNote(m, ctx.me)}
      ${(m.eliminated || []).length ? `<h4 class="tw-over-elim-h">Out of the game, in order</h4><ul class="tw-over-elim">${m.eliminated.map(e => `<li><b>${esc(e.player === ctx.me ? 'You' : e.player)}</b> — ${esc(outHow(e, ctx.me))}${e.turn ? `, turn ${e.turn}` : ''}</li>`).join('')}</ul>` : ''}
      <p class="tw-dim tw-over-note"></p>
      <div class="tw-over-btns"><button class="tw-btn tw-over-board">${icon('eye')} View board</button><button class="tw-btn tw-over-exit">${icon('exit')} Exit</button>${canSaveLog ? `<button class="tw-btn tw-over-log" title="Save the whole game as a text file (to read later or give to an AI)">${icon('download')} Save log</button>` : ''}<button class="tw-primary-btn tw-ready tw-over-again">Rematch</button></div>
    </div>`;
    over.hidden = false;
    bindSupportNote(over);   // R10: the occasional support line after a win (supportnote.js)
    over.querySelector('.tw-over-again').onclick = () => { send({ type: 'newGame' }); over.querySelector('.tw-over-note').textContent = ''; over.querySelector('.tw-over-again').textContent = 'Starting…'; over.querySelector('.tw-over-again').disabled = true; };
    showWaiting(null);
    if (isRemote) {   // R10 online: only the host starts the next game (it starts for everyone)
      const again = over.querySelector('.tw-over-again');
      again.disabled = true; again.textContent = 'Waiting for the host'; again.title = 'The host starts the next game for everyone';
    }
    over.querySelector('.tw-over-exit').onclick = () => exit();
    const saveLog = over.querySelector('.tw-over-log');
    if (saveLog) saveLog.onclick = () => downloadGameLog();
    focusOver();
    over.querySelector('.tw-over-board').onclick = () => {
      const peek = over.classList.toggle('tw-peek');
      over.querySelector('.tw-over-board').innerHTML = peek ? `${icon('eye')} Show result` : `${icon('eye')} View board`;
    };
  }
  /** 0.3.3: the result takes the keyboard (Tab started behind it): the box itself has the focus, so Tab goes to its buttons, and a
   *  Space still meant for the game never starts the next one (seen in a real game when Rematch had the focus). Esc leaves. */
  let overAt = 0;   // when the result came up: an Esc meant for the game must not close it unseen
  function focusOver() {
    overAt = Date.now();
    $('.tw-ask').hidden = true; decide.closeMenu(); closeMore(); closeStopMenu();   // these would lie over the result (or, asked about a finished game, make no sense)
    phone.closeSheet();
    // on a phone the log, the settings, help and a card's details fill the screen, above the result: Back left the table and the result was never seen
    if (root.classList.contains('tw-m')) { inspect.hide(); inspect.closePin(); inspect.closeZone(); sandbox.escape(); for (const s of ['.tw-settings', '.tw-log', '.tw-help', '.tw-metrics']) { const w = $(s); if (w) w.hidden = true; } }
    setTimeout(() => { const o = $('.tw-over'), b = o.firstElementChild; if ((gameOver || ended) && b && !o.hidden && !o.contains(document.activeElement)) { b.tabIndex = -1; b.style.outline = 'none'; b.focus(); } }, 30);
  }
  // 2026-12-18 (QA): a watched game's results (watch.js) offer Save log too, like a played game's (the same file)
  function addWatchSaveLog() {
    const btns = $('.tw-over .tw-wover .tw-over-btns');
    if (!canSaveLog || !btns || btns.querySelector('.tw-over-log')) return;
    const b = el('button', 'tw-btn tw-over-log');
    b.title = 'Save the whole game as a text file (to read later or give to an AI)';
    b.innerHTML = `${icon('download')} Save log`;
    b.onclick = () => downloadGameLog();
    btns.insertBefore(b, btns.querySelector('.tw-wagain'));
  }
  function exit() { if (onExit) onExit(); else toast('No exit handler'); }

  // 2026-12-17 (owner: "a non-intrusive way to download a log" to read the play-by-play or give it to an AI): the whole
  // game as a text file from this computer's server (GET /api/game/log). Not for a friend's table (their server has
  // the game) nor in the phone app (no download folder there).
  async function downloadGameLog() {
    try {
      const r = await fetch('/api/game/log?times=1', { cache: 'no-store' });   // fb-0069: the clock time on each line
      if (!r.ok) { toast(r.status === 404 ? 'There is no game to save yet.' : 'Could not save the game log.', 'bad'); return; }
      const blob = await r.blob();
      const name = (/filename="([^"]+)"/.exec(r.headers.get('Content-Disposition') || '') || [])[1] || 'Proliferate game.txt';
      const a = Object.assign(document.createElement('a'), { href: URL.createObjectURL(blob), download: name });
      document.body.append(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(a.href), 10000);
      toast('Game log saved to your Downloads folder');
    } catch { toast('Could not save the game log.', 'bad'); }
  }

  // ---------------------------------------------------------------- buttons and keys
  $('.tw-endturn').onclick = () => decide.endTurn();
  if (canSaveLog) $('.tw-logdl').onclick = () => downloadGameLog(); else $('.tw-logdl').remove();
  $('.tw-resolveall').onclick = () => decide.resolveAll();
  $('.tw-hold').onclick = () => decide.toggleHold();
  $('.tw-undo').onclick = () => decide.undo();   // R10
  // R9: one Log button (label + unread badge): "By turn" (L) and "About you" (W, the former "What happened" panel)
  $('.tw-b-log').onclick = () => toggleLog(!$('.tw-log').hidden ? null : 'turns');
  $('.tw-log .tw-logtabs').onclick = e => { const b = e.target.closest('button[data-mode]'); if (b) openLog(b.dataset.mode); };
  { const ph = $('.tw-logphases input'); ph.checked = !!ctx.settings.logPhases; ph.onchange = () => { ctx.settings.logPhases = ph.checked; ctx.saveSettings(); logDirty = true; renderLog(); }; }
  // closes on a click anywhere outside it (the click still does what it does)
  root.addEventListener('pointerdown', e => {
    if ($('.tw-log').hidden || e.target.closest?.('.tw-log, .tw-b-log, .tw-away, .tw-preview')) return;
    closeLog();
  }, { capture: true, signal });
  $('.tw-b-concede').onclick = () => askConcede();
  $('.tw-b-concede').disabled = true;
  $('.tw-log header .tw-x:not(.tw-logdl)').onclick = () => closeLog();   // 2026-12-18 (QA F10): the first .tw-x is now Save log
  $('.tw-b-settings').onclick = () => { const p = $('.tw-settings'); if (p.hidden) renderSettings(); p.hidden = !p.hidden; };
  $('.tw-b-metrics').onclick = () => { renderMetrics(); $('.tw-metrics').hidden = !$('.tw-metrics').hidden; };
  // Leave: a second click within 3 s leaves; the armed look goes away with the 3 s (QA #31)
  let exitArmed = 0, exitTimer = 0;
  $('.tw-b-exit').onclick = () => {
    const b = $('.tw-b-exit');
    const armMs = root.classList.contains('tw-touch') ? 12000 : 3000;   // R31 (polish): 12 s on a phone (a slow second tap only re-armed it)   // R29 (m13): a finger gets time to read the toast
    if (exitArmed && Date.now() - exitArmed < 500 && !gameOver && ctx.state && !ctx.isOut()) return;   // 0.3.3 (split B #43): a double-click is not "click again"
    if (gameOver || !ctx.state || ctx.isOut() || Date.now() - exitArmed < armMs) { clearTimeout(exitTimer); b.classList.remove('tw-armed'); return exit(); }
    exitArmed = Date.now();
    b.classList.add('tw-armed');
    clearTimeout(exitTimer);
    exitTimer = setTimeout(() => { exitArmed = 0; b.classList.remove('tw-armed'); b.blur(); }, armMs);
    // 0.3.3: alone against the AI the game waits as long as you like; only a game with friends has a limit (OnlineHost.GRACE_SECONDS)
    toast(`Click again to leave. The game waits for you until you rejoin${isRemote || withFriends ? ' (up to 3 minutes, then you concede)' : ''}. To give up, use Concede.`, '', root.classList.contains('tw-touch') ? 6000 : undefined);
  };

  root.addEventListener('click', e => {
    if (e.target.closest('button, .tw-card, .tw-opp, .tw-me-chip, .tw-rail li, .tw-tile, .tw-opt')) ctx.metrics.clicks++;
    if (!e.target.closest('.tw-menu')) decide.closeMenu();
    if (!e.target.closest('.tw-preview')) inspect.hide();
    // R3: a reveal never blocks: any click closes it (and goes on). QA4 A4: a reveal shrunk to a chip stays (a click on it opens it)
    if (!$('.tw-reveal').hidden && !$('.tw-reveal').classList.contains('tw-chipped')) dismissReveal();
    anim.finishAll();
  }, { capture: true, signal });
  root.addEventListener('contextmenu', e => { if (!e.target.closest('input, textarea')) e.preventDefault(); }, { signal });

  let spaceTimer = 0, spacePinned = false, spaceDown = false;
  let clicked = null;   // 0.3.3 (hunt): the button last pressed with the mouse or a finger (until Tab)
  root.addEventListener('pointerdown', e => { clicked = e.target.closest?.('button, a[href]') || null; }, { capture: true, signal });
  // R2-6: only real text fields keep the keys; checkboxes, buttons and selects in drawers do not
  const typing = e => isTextInput(e.target);
  root.addEventListener('click', e => { if (!isTextInput(e.target) && !e.target.closest('select')) setTimeout(refocus, 0); }, { signal });
  root.addEventListener('change', e => { if (!isTextInput(e.target)) setTimeout(refocus, 0); }, { signal });
  addEventListener('keydown', e => {
    if (!root.isConnected || appDialogOpen()) return;
    if (typing(e)) {
      // Esc leaves a text field (and then closes what it belongs to, e.g. the settings drawer)
      if (e.key === 'Escape' && root.contains(e.target)) { e.target.blur(); refocus(); }
      else return;
    }
    const k = e.key;
    // overlays that own the keyboard: Enter presses the focused button, Esc closes the question
    if (!$('.tw-replaced').hidden) return;
    // 0.3.3 (D-143): Tab stays in an open window, Space and Enter press what has the focus in it, and no key reaches the game
    // behind it (Space passed, or sent the attack, while you were reading a card)
    const { name: win, el: top } = topWindow() || {};
    if (win === 'tw-ask' && k === 'Escape') { e.preventDefault(); top.hidden = true; return; }
    if (win && !((e.ctrlKey || e.metaKey || e.altKey) && k !== ' ' && k.length === 1)) {
      const act = windowKey(win, k, top.contains(e.target), !!inspect.hovered && top.contains(inspect.hovered));
      if (act === 'stay') { clicked = null; trapTab(e, top); if (!top.contains(document.activeElement)) e.preventDefault(); return; }
      if (act === 'press') { if (e.repeat) e.preventDefault(); return; }
      if (act === 'hold') { e.preventDefault(); if (!e.repeat && !spaceDown) { spaceDown = true; holdCard(); } return; }   // (a short tap: pressPrimary does nothing behind a window)
      if (act === 'none') { e.preventDefault(); return; }
    }
    if (win === 'tw-ask') return;
    // 0.3.3: the result screen: Esc leaves the table (a graveyard or the log still open lies behind the result)
    if (win === 'tw-over' && k === 'Escape') { e.preventDefault(); if (e.repeat || Date.now() - overAt < 900) return; ($('.tw-over .tw-wback') || $('.tw-over .tw-over-exit'))?.click(); return; }
    // 0.3.3 (hunt): a button reached with Tab gets its own Enter / Space (they pressed the big gold button instead). One
    // that was clicked does not (the browser shows its focus ring from the next key on): the gold button, as before.
    // Question windows: confirmDefault
    if (k === 'Tab') clicked = null;
    if ((k === ' ' || k === 'Enter') && e.target !== clicked && !(dialogs.current && !dialogs.minimized) && root.contains(e.target) && e.target.matches?.('button:focus-visible, a[href]:focus-visible')) {
      if (e.repeat) e.preventDefault();   // (holding Enter would press it again and again)
      return;
    }
    if (k === ' ' || e.code === 'Space') {
      e.preventDefault();
      if (e.repeat || spaceDown) return;
      spaceDown = true;
      if (inspect.hovered) { holdCard(); return; }
      pressPrimary();
      return;
    }
    if (k === 'Escape') { e.preventDefault(); escape(); return; }
    // R8: Tab brings a put-away arrow back; a question window that is open owns Tab / Enter first
    const dlgOpen = dialogs.current && !dialogs.minimized;
    if (k === 'Tab') { if (!dlgOpen && (arrows.aiming || decide.resumeAim())) { e.preventDefault(); refocus(); arrows.cycle(e.shiftKey ? -1 : 1); } return; }
    if (k === 'Enter') {
      e.preventDefault();
      if (e.repeat) return;   // 0.3.3 (table audit): holding Enter kept passing priority (Space already ignores key repeat)
      if (dlgOpen && dialogs.confirmDefault()) return;
      if (arrows.aiming && arrows.confirmSnap()) return;
      pressPrimary();
      return;
    }
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    if (e.repeat) return;   // 0.3.3 (split B #45): holding H flipped Hold on and off, and E, R, L, S, V the same
    if (dialogs.current && !dialogs.minimized && dialogs.pressKey(k.toLowerCase())) { e.preventDefault(); return; }
    switch (k.toLowerCase()) {
      case 'e': decide.endTurn(); break;
      case 'h': if (!gameOver && !ended) decide.toggleHold(); break;
      case 'r': decide.resolveAll(); break;
      case 'l': toggleLog(); break;
      case 's': $('.tw-b-settings').click(); break;
      case 'm': $('.tw-b-metrics').click(); break;
      case 'w': toggleFeed(); break;
      case 'z': if (!e.repeat) decide.undo(); break;   // R10: Undo for misclicks (same as the Undo button); 0.3.3 (undo audit #6): holding Z undid several steps
      case 'v': dialogs.toggleMin(); break;
    }
  }, { signal });
  function holdCard() { spaceTimer = setTimeout(() => { spacePinned = true; inspect.openPin(inspect.hovered?._card); }, 260); }
  addEventListener('keyup', e => {
    if (e.key !== ' ' && e.code !== 'Space') return;
    spaceDown = false;
    if (spaceTimer) {
      clearTimeout(spaceTimer); spaceTimer = 0;
      if (spacePinned) { spacePinned = false; inspect.closePin(); } else if (!typing(e)) pressPrimary();
    }
  }, { signal });
  function trapTab(e, box) {
    const f = [...box.querySelectorAll('button, a[href], input, select, textarea')].filter(x => !x.disabled && x.getClientRects().length);
    if (!f.length) return;
    const i = f.indexOf(document.activeElement);
    if (i < 0) { e.preventDefault(); f[e.shiftKey ? f.length - 1 : 0].focus(); }
    else if (e.shiftKey ? i === 0 : i === f.length - 1) { e.preventDefault(); f[e.shiftKey ? f.length - 1 : 0].focus(); }
  }
  /** The window on top of the table, {name, el} (table/util.js WINDOWS; windowKey says what a key does then), or null. */
  const topWindow = () => findTop(c => $('.' + c));
  const windowOpen = () => !!topWindow();
  ctx.windowOpen = windowOpen; ctx.topWindow = topWindow;
  function pressPrimary() {
    if (windowOpen()) return;   // 0.3.3 (hunt): reading a graveyard or exile: Space / Enter passed priority behind it
    // R8 (owner: "Space doing nothing"): Space presses a question window's main button, like Enter
    if (dialogs.current && !dialogs.minimized) { if (dialogs.confirmDefault()) ctx.metrics.clicks++; return; }
    if (ctx.isOut() || gameOver || ended) return;
    if (arrows.aiming && decide.pickSnapped()) { ctx.metrics.clicks++; return; }   // R8: Space picks the snapped target
    const b = $('.tw-primary-btn');
    if (!b.disabled && b.onclick && decide.clickHint()) toast(decide.clickHint());   // 0.3.3: a risky Auto-pay needs a click
    else if (!b.disabled && b.onclick) { ctx.metrics.clicks++; b.click(); }
    else if (!ctx.decision) decide.queuePrimary();     // R2-14: Space in the gap after your own answer
    else if (decide.payHint()) toast(decide.payHint());
    else if (ctx.decision.kind === 'target') toast('Click a highlighted target (Tab moves the arrow, Space picks it) · Esc cancels');
  }
  function escape() {
    // R15 live-practice: an open question's footer promises "Esc Don't cast" / "Esc Cancel": a reveal panel left open beside
    // the stack (Chandra's exiled card) used to take the first Esc, so the question needed two
    // R22 mobileux: a phone's long-press preview covers the whole screen: Back / Esc closes it first (it used to cancel the question under it)
    if (root.querySelector('.tw-preview.tw-prev-touch:not([hidden])')) { inspect.hide(); return; }
    if (!(dialogs.current && !dialogs.minimized) && dismissReveal()) return;
    if (!$('.tw-menu').hidden) { decide.closeMenu(); return; }
    if (inspect.pinned) { inspect.closePin(); return; }
    if (inspect.viewing) { inspect.closeZone(); return; }
    if (!$('.tw-settings').hidden) { $('.tw-settings').hidden = true; return; }
    { const sum = $('.tw-sbx-modal'); if (sum && !sum.hidden) { sum.hidden = true; return; } }
    if (!$('.tw-metrics').hidden) { $('.tw-metrics').hidden = true; return; }   // 0.3.3: the statistics stayed open
    if (dialogs.current && !dialogs.minimized && dialogs.cancelDefault()) return;   // 0.3.3: the question on the screen before a summary or the log beside it
    if (!(dialogs.current && !dialogs.minimized) && decide.escape()) return;
    if (!$('.tw-away').hidden) { $('.tw-away').hidden = true; return; }
    if (!$('.tw-log').hidden) { closeLog(); return; }
    if (sandbox.escape()) return;
    if (dialogs.current && !dialogs.minimized && decide.escape()) return;
    if (decide.stopPassing()) return;   // 0.3.3: Esc also stops a running End turn
    if (dialogs.current && dialogs.minimized) { dialogs.toggleMin(); return; }
    inspect.hide();
  }

  // R30b (F1 / F2, desktop): the dock's row grows while what the dock holds does not fit (a loop offer, a hold-up warning
  // plus the auto-pay plan): nothing in it scrolls or is cut. Only then: the row is otherwise as before.
  {
    const acts = $('.tw-actions'), stage = $('.tw-stage');
    let raf = 0;
    const fitDock = () => {
      raf = 0;
      const grown = root.classList.contains('tw-dock-grow');
      if (root.classList.contains('tw-m') || !acts.getClientRects().length) {
        if (grown) { root.classList.remove('tw-dock-grow'); root.style.removeProperty('--dock-row'); }
        return;
      }
      const cs = getComputedStyle(acts);
      const kids = [...acts.children].filter(k => k.getClientRects().length && getComputedStyle(k).position !== 'absolute');
      let h = parseFloat(cs.paddingTop) + parseFloat(cs.paddingBottom) + parseFloat(cs.borderTopWidth) + parseFloat(cs.borderBottomWidth)
        + (parseFloat(cs.rowGap) || 0) * Math.max(0, kids.length - 1);
      for (const k of kids) {
        const ks = getComputedStyle(k);
        // (margins left out: the button row's auto top margin is the free space itself)
        h += Math.max(k.getBoundingClientRect().height, k.scrollHeight + parseFloat(ks.borderTopWidth) + parseFloat(ks.borderBottomWidth));
      }
      const sh = stage.clientHeight, small = innerHeight <= 760;
      // (not while the table is not laid out yet: before its stylesheet applies the stage is thousands of px tall, and a
      // row grown to 45% of that put the aim arrow's start far below the screen)
      if (!sh || sh > innerHeight + 2) { if (grown) { root.classList.remove('tw-dock-grow'); root.style.removeProperty('--dock-row'); } return; }
      const base = Math.min(Math.max(sh * (small ? 0.24 : 0.25), small ? 136 : 150), small ? 190 : 230);
      const want = Math.min(Math.ceil(h), Math.round(sh * 0.45));
      if (want > base + 1) {
        const v = want + 'px';
        if (root.style.getPropertyValue('--dock-row') !== v) root.style.setProperty('--dock-row', v);
        if (!grown) root.classList.add('tw-dock-grow');
        // 2026-12-18 (QA: the "While you were away" chip covered the grown dock's "Declare blockers" heading): the
        // notices column (.tw-dock) ends above the grown dock
        const mid = $('.tw-mid'), lift = mid ? Math.max(0, Math.round(mid.getBoundingClientRect().bottom - acts.getBoundingClientRect().top + 6)) + 'px' : '0px';
        if (root.style.getPropertyValue('--dock-lift') !== lift) root.style.setProperty('--dock-lift', lift);
      } else if (grown) { root.classList.remove('tw-dock-grow'); root.style.removeProperty('--dock-row'); }
      // 0.3.3 (hunt): in a small window the grown dock lay over your planeswalker: it steps aside while the dock is up, when
      // there is room between it and your creatures
      const pw = $('.tw-myfield [data-row="pw"]'), first = pw?.firstElementChild;
      if (pw) {
        const now = parseFloat(pw.style.translate) || 0, a = acts.getBoundingClientRect(), p = first && first.getBoundingClientRect(), q = pw.lastElementChild?.getBoundingClientRect();
        const lastCre = $('.tw-myfield [data-row="cre"]')?.lastElementChild?.getBoundingClientRect();
        let dx = 0;
        if (want > base + 1 && p && p.bottom > a.top + 4 && q.right - now > a.left) dx = Math.round(q.right - now - a.left + 8);
        if (dx && p.left - now - dx < (lastCre ? lastCre.right + 8 : 8)) dx = 0;
        const t = dx ? -dx + 'px' : '';
        if (pw.style.translate !== t) pw.style.translate = t;
      }
    };
    const go = () => { if (!raf) raf = requestAnimationFrame(fitDock); };
    const mo = new MutationObserver(go);
    mo.observe(acts, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['class', 'hidden'] });
    const dro = new ResizeObserver(go); dro.observe(stage);
    signal?.addEventListener?.('abort', () => { mo.disconnect(); dro.disconnect(); cancelAnimationFrame(raf); });
  }
  let resizeRaf = 0;
  const ro = new ResizeObserver(() => { cancelAnimationFrame(resizeRaf); resizeRaf = requestAnimationFrame(() => { mobileMode(); if (ctx.state) ctx.renderPlayZone?.(ctx.decision); variants.refit(); fitRows(); arrows.follow(60); rowGuide.fitted(); }); });   // R15 table-visual: tray width, variants strip
  ro.observe(root);
  // R15 live-owner: also the battlefield itself. After a reload mid-game the first fit sometimes measured my field before
  // the hand area had its height (field ~330 px instead of 226): creatures at the 130 px maximum overlapped the lands
  // until the next update, which never comes while the table waits for my answer. The root's size does not change then.
  { const mf = $('.tw-myfield'); if (mf) ro.observe(mf); }
  // R31 (M3 / M4): on the phone the layout follows every container that changes size by itself (the hand when the corner
  // takes or gives back room, the opponents' boards, the corner), not only the window: the hand was laid out for a wider
  // row and ran past both ends
  {
    let raf = 0, last = new Map();
    const pro = new ResizeObserver(ents => {
      if (!ctx.phone?.active) return;
      let changed = false;
      for (const en of ents) { const w = Math.round(en.contentRect.width), h = Math.round(en.contentRect.height), k = last.get(en.target); if (!k || k[0] !== w || k[1] !== h) { last.set(en.target, [w, h]); changed = true; } }
      if (!changed || raf) return;
      raf = requestAnimationFrame(() => { raf = 0; fitRows(); rowGuide.fitted(); });
    });
    for (const sel of ['.tw-hand', '.tw-opps', '.tw-actions', '.tw-top']) { const x = $(sel); if (x) pro.observe(x); }
    signal?.addEventListener?.('abort', () => pro.disconnect());
  }
  // the table never scrolls: focusing something near an edge must not shift the whole layout (QA #14)
  const FIXED = '.tw-table, .tw-stage, .tw-mid, .tw-opps, .tw-bottom, .tw-field, .tw-row, .tw-hand, .tw-opp, .tw-me, .tw-actions';
  root.addEventListener('scroll', e => {
    const t = e.target;
    if (t && t.matches && t.matches(FIXED) && (t.scrollTop || t.scrollLeft)) {
      // R21 mtable: a hand that scrolls sideways (huge hand; a phone's hand) and a phone's decision panel scroll for real
      if (t.matches('.tw-row.tw-p2-rscroll')) { if (t.scrollTop) t.scrollTop = 0; return; }   // 0.3.3 (hunt): a phone's row scrolls sideways
      if (t.matches('.tw-hand.tw-hand-scroll') || (t.matches('.tw-actions') && root.classList.contains('tw-m'))) return;
      t.scrollTop = 0; t.scrollLeft = 0;
    }
  }, { capture: true, signal });

  // testing hooks (fixtures and the standalone page use them)
  const api = {
    unmount() {
      abort.abort();
      ro.disconnect();
      clearTimeout(reconnectTimer); clearTimeout(exitTimer); clearTimeout(logSaveTimer);
      try { if (typeof ws === 'string' && sock) { sock.onclose = null; sock.close(); } } catch { /* ignore */ }
      root.remove();
      if (ownLink && !document.querySelector('.tw-table')) ownLink.remove();
    },
    get state() { return ctx.state; }, get decision() { return ctx.decision; }, metrics: ctx.metrics, settings: ctx.settings,
    feed: onMessage, send,
  };
  root._table = api;
  connect();
  return api;
}

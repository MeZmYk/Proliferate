// Proliferate table: the "?" help panel and the first-game beginner tips (R15 newcomer). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//
// Help: a "?" button in the top bar (and the ? key) opens a drawer with "How a turn works", the buttons, and every key
// and mouse action (the same text as About & Help, from common/howto.js). It never pauses the game.
// Tips: a handful of calm one-line hints, each shown once at the right moment of YOUR first game (first chance to play
// a card, first payment, first target, first attack, first block, first time something waits on the stack, the first
// turn that ended by itself). Shown only while the game waits for you (never during an opponent's action, never over a
// question window), never blocking: the line sits above the action panel and the game goes on whatever you do. Each one
// can be dismissed; "No more tips" (or Settings › "Show beginner tips", or the box in the help panel) turns them off.
// After the first game ends no tip is shown again. Fixture pages (standalone.html) never show tips.
import { TURN_HTML, BUTTONS_HTML, TABLE_KEYS_HTML } from '../common/howto.js';
import { el, esc, icon, appDialogOpen } from './util.js';

const KEY = 'tw.beginnerTips';   // {off: bool, done: bool, seen: {id: 1}}; tw.* keys are mirrored to the server (prefsync.js)

export function tipsState() {
  try { const v = JSON.parse(localStorage.getItem(KEY) || '{}'); return { off: !!v.off, done: !!v.done, seen: v.seen && typeof v.seen === 'object' ? v.seen : {} }; }
  catch { return { off: false, done: false, seen: {} }; }
}
function saveState(s) { try { localStorage.setItem(KEY, JSON.stringify(s)); } catch { /* private mode: tips just show again */ } }
/** Settings switch: on = show tips again (and forget which were seen), off = never. */
export function setBeginnerTips(on) {
  saveState(on ? { off: false, done: false, seen: {} } : { ...tipsState(), off: true });
}
export const beginnerTipsOn = () => { const s = tipsState(); return !s.off && !s.done; };

const TIPS = {
  play: 'Gold-edged cards can be played now: click one, or drag it onto the battlefield. Hover a card to read it, right-click for details. The big button moves the game on.',
  pay: 'Auto-pay (Space) taps lands for you. To choose the lands yourself, click them; click one again to untap it. Cancel takes the spell back.',   // R17 mana
  target: "Click a glowing card, or a player's round portrait, to choose the target. Esc cancels.",
  attack: "Click your creatures to attack the player outlined in red; to attack someone else too, click \"Attack here\" on them, then more creatures. Then press Attack.",
  block: 'Click an attacker, then the creature that should block it. Unblocked attackers hit you; No blocks is fine too.',
  stack: 'Something is waiting on the stack (right). Let it resolve, or answer it first with an instant. The top item always resolves first.',
  hold: 'To use an ability at another moment of your turn (when combat starts, or while your own trigger waits), press Hold (H) before you pass or attack. The game then stops once, at your next chance to act.',   // 0.3.3 (owner)
  idle: 'Your last turn ended by itself because nothing in your hand could be played. Settings (S) › "End my turn automatically" turns that off.',
};
// R23 table: the same tips said for a finger (a phone / tablet has no mouse, no hover, no keys; the stack is a sheet
// in the board's corner and Settings / Help are in the game menu on a phone)
const TOUCH_TIPS = {
  play: 'Gold-edged cards can be played now: tap one, or drag it up onto the battlefield. Long-press any card to read it. The big button moves the game on.',
  pay: 'Auto-pay taps lands for you. To choose the lands yourself, tap them; tap one again to untap it. Cancel takes the spell back.',
  target: "Tap a glowing card, or a player's round portrait, to choose the target. Tap an empty spot to cancel.",
  attack: "Tap your creatures to attack the player outlined in red; to attack someone else too, tap them, then more creatures. Then press Attack.",
  block: 'Tap an attacker, then the creature that should block it. Unblocked attackers hit you; No blocks is fine too.',
  stack: 'Something is waiting on the stack (shown on your board: tap it to read all of it). Let it resolve, or answer it first with an instant. The top item always resolves first.',   // R23 table2: a bar / column now, not a corner sheet
  hold: 'To use an ability at another moment of your turn (when combat starts, or while your own trigger waits), tap Hold before you pass or attack. The game then stops once, at your next chance to act.',
  idle: 'Your last turn ended by itself because nothing in your hand could be played. Settings (in the ⋯ game menu) › "End my turn automatically" turns that off.',
};

// R29 (m5): the phone table's tips are one short line in the corner of YOUR board (the three-line panels covered the
// opponent's board); the chips are at the top, and "portrait" means nothing to a player on his side
const PHONE_TIPS = {
  play: 'Glowing cards can be played: tap one. Long-press any card to read it.',
  pay: 'Auto-pay taps your lands. To pick them yourself, tap them.',
  target: 'Tap a glowing card, or a lit player chip at the top.',
  attack: 'Tap creatures to attack. A lit chip at the top aims them at that player.',
  block: 'Tap an attacker, then the creature that blocks it.',
  stack: 'Something is on the stack (top right): let it resolve, or answer it.',
  idle: 'Your turn ended by itself: nothing to play. Settings (More menu) can turn that off.',
};

// R23 table: the help's "Keys and mouse" part, for a finger (a phone / tablet has no keys, no hover, no right-click)
const TOUCH_HELP_HTML = `
<div class="howto-keys">
  <span>Tap</span><span>Play a glowing card, pick a target, choose an attacker or blocker; tap an empty spot to cancel a target</span>
  <span>Drag up</span><span>Drag a card from your hand onto the battlefield to play it; sideways scrolls the hand</span>
  <span>Long-press</span><span>Shows the card large with its rules text; Details opens everything about it</span>
  <span>Swipe</span><span>Across an opponent's board: the next or previous opponent (or tap their tab)</span>
  <span>Magnifier</span><span>On a crowded board (the magnifier and a number by its counts): every permanent big; tap a glowing one to choose it</span>
  <span>Portraits</span><span>Tap a player's round portrait to target them or aim your attackers at them</span>
  <span>⋯ menu</span><span>Log, Help, Stops and settings, Concede, Leave the table</span>
  <span>Back</span><span>Closes the card view, menu or page on top first</span>
</div>`;

const CSS = `
.tw-tip { position: fixed; z-index: 66; max-width: 360px; display: flex; gap: 10px; align-items: flex-start; padding: 9px 10px 9px 12px;
  border-radius: 10px; border: 1px solid var(--t-line); border-left: 3px solid var(--t-accent); box-shadow: var(--t-shadow);
  background: linear-gradient(var(--t-panel), var(--t-panel)), var(--t-bg1); color: var(--t-ink); font-size: 12.5px; line-height: 1.45;
  animation: tw-tip-in var(--t-med) var(--t-ease); }
.tw-tip[hidden] { display: none; }
.tw-tip-txt { flex: 1; }
.tw-tip-txt b { color: var(--t-accent); font-size: 10.5px; letter-spacing: .08em; text-transform: uppercase; margin-right: 6px; }
.tw-tip-off { display: block; margin-top: 3px; padding: 0; border: 0; background: none; color: var(--t-dim); font-size: 11px; cursor: pointer; text-decoration: underline; text-underline-offset: 2px; }
.tw-tip-off:hover, .tw-tip-x:hover { color: var(--t-ink); }
.tw-tip-x { flex: none; width: 22px; height: 22px; display: grid; place-items: center; border-radius: 6px; border: 1px solid var(--t-line); background: var(--t-bg1); color: var(--t-dim); cursor: pointer; padding: 0; }
.tw-tip-x .tw-ic { width: 12px; height: 12px; }
@keyframes tw-tip-in { from { opacity: 0; translate: 0 6px; } to { opacity: 1; translate: 0 0; } }
.tw-b-help { font-weight: 700; min-width: 30px; }
.tw-help .tw-drawer-body { font-size: 12.5px; line-height: 1.5; }
.tw-help p { margin: 4px 0; color: var(--t-dim); }
.tw-help p b, .tw-help dt { color: var(--t-ink); }
.tw-help .howto-steps { margin: 0; padding: 0; list-style: none; display: grid; gap: 3px; color: var(--t-dim); }
.tw-help .howto-steps li { display: grid; grid-template-columns: 76px 1fr; gap: 8px; }
.tw-help .howto-steps b { color: var(--t-ink); }
.tw-help .howto-dl { margin: 0; display: grid; gap: 2px; }
.tw-help .howto-dl dt { font-weight: 600; margin-top: 4px; }
.tw-help .howto-dl dd { margin: 0; color: var(--t-dim); }
.tw-help .howto-keys { display: grid; grid-template-columns: max-content 1fr; gap: 4px 12px; align-items: baseline; color: var(--t-dim); margin-bottom: 8px; }
.tw-help .howto-keys > span:nth-child(odd) { color: var(--t-ink); white-space: nowrap; }
.tw-help .tw-check { margin: 2px 0 4px; }
.tw-ins-kw { margin-top: 6px; display: grid; gap: 3px; font-size: 12px; line-height: 1.4; color: var(--t-dim); }
.tw-ins-kw b { color: var(--t-ink); font-weight: 600; margin-right: 4px; }
@media (prefers-reduced-motion: reduce) { .tw-tip { animation: none; } }
/* R23 table: on a phone the tip is a full-width card above the decision panel, 13.5 px, finger-sized buttons */
.tw-table.tw-m .tw-tip { left: 8px; right: 8px !important; max-width: none; font-size: 13.5px; padding: 10px 6px 8px 12px; border-radius: 12px; }
.tw-table.tw-m .tw-tip-txt b { font-size: 12px; }
.tw-table.tw-m .tw-tip-off { font-size: 13px; padding: 9px 0 4px; }
.tw-table.tw-m .tw-tip-x { width: 40px; height: 40px; border: 0; background: transparent; margin: -6px 0 0; }
.tw-table.tw-m .tw-tip-x .tw-ic { width: 18px; height: 18px; }
/* R29 (m5): the phone table: one compact line (and its two buttons) over the bottom of your own board */
.tw-table.tw-p2 .tw-tip { max-width: 520px; font-size: 12px; line-height: 1.3; padding: 2px 2px 2px 10px; align-items: center; border-radius: 10px; }
.tw-table.tw-p2 .tw-tip-txt { display: flex; flex-wrap: wrap; align-items: center; column-gap: 8px; }
.tw-table.tw-p2 .tw-tip-txt b { font-size: 10.5px; }
.tw-table.tw-p2 .tw-tip-off { display: inline-flex; align-items: center; min-height: 36px; padding: 0 4px; margin: 0; font-size: 12px; }
.tw-table.tw-p2 .tw-tip-x { width: 40px; height: 40px; margin: 0; }
`;

export function createTips(ctx, { signal } = {}) {
  const { root } = ctx;
  const $ = s => root.querySelector(s);
  const fixture = /standalone\.html$/.test(location.pathname);
  if (!document.getElementById('tw-tips-css')) document.head.append(Object.assign(document.createElement('style'), { id: 'tw-tips-css', textContent: CSS }));

  // ---------------------------------------------------------------- the "?" button and the help drawer
  const bar = $('.tw-topbtns');
  const btn = el('button', 'tw-ibtn tw-b-help', '?');
  btn.title = 'How to play: the turn steps, the buttons, every key (?)';
  btn.setAttribute('aria-label', 'Help: how to play');
  bar?.insertBefore(btn, $('.tw-b-settings') || null);
  const panel = el('aside', 'tw-drawer tw-help');
  panel.hidden = true;
  panel.setAttribute('aria-label', 'How to play');
  root.append(panel);
  function renderHelp() {
    panel.innerHTML = `<header><h3>How to play</h3><button class="tw-x" title="Close (Esc)" aria-label="Close">${icon('close')}</button></header>
      <div class="tw-drawer-body">
      <label class="tw-check"><input type="checkbox" class="tw-tips-on" ${tipsState().off ? '' : 'checked'}><span>Show beginner tips<small>A few one-line hints during your first game, each shown once</small></span></label>
      <h4>How a turn works</h4>${TURN_HTML}
      <h4>The buttons</h4>${BUTTONS_HTML}
      ${root.classList.contains('tw-touch') ? `<h4>Touch</h4>${TOUCH_HELP_HTML}` : `<h4>Keys and mouse</h4>${TABLE_KEYS_HTML}`}
      <p>More in About &amp; Help (from the menu, after the game).</p>
      </div>`;
    // R23 table: on a phone the stack is a sheet in the corner of your board, not a panel on the right
    if (root.classList.contains('tw-m')) for (const b of panel.querySelectorAll('p, dd')) b.innerHTML = b.innerHTML.replace('(the panel on the right)', '(on your board: a bar along its top; on a phone on its side, a column at its right)')
      .replace('Top right: the flag gives up this game; the door leaves the table', 'In the ⋯ game menu: Concede gives up this game; Leave the table leaves it')
      .replace('until you press Play (P). The speed sets', 'until you press Play. On a phone, Opponent pace in Stops and settings sets');
    panel.querySelector('.tw-x').onclick = () => toggleHelp(false);
    panel.querySelector('.tw-tips-on').onchange = e => { setBeginnerTips(e.target.checked); if (!e.target.checked) hideTip(); else check(); };
  }
  // R15 final-table (acceptance F8): the Practice drawer closes when this one opens (sandbox.js), so it never opens under it
  function toggleHelp(open = panel.hidden) {
    if (open) { renderHelp(); const s = $('.tw-settings'); if (s) s.hidden = true; }
    panel.hidden = !open;
    if (!open) { try { root.focus({ preventScroll: true }); } catch { /* fine */ } }
  }
  btn.addEventListener('click', e => { e.stopPropagation(); toggleHelp(); }, { signal });
  const typing = t => t && (t.isContentEditable || t.tagName === 'TEXTAREA' || (t.tagName === 'INPUT' && /^(text|number|search|email|password|url|tel|)$/i.test(t.type || '')));
  // capture phase: runs before the table's own keys, so Esc closes this drawer first and "?" never reaches a dialog
  addEventListener('keydown', e => {
    if (!root.isConnected || appDialogOpen() || typing(e.target) || e.ctrlKey || e.metaKey || e.altKey) return;
    if (e.key === '?') { e.preventDefault(); e.stopImmediatePropagation(); if (!panel.hidden || !ctx.windowOpen?.()) toggleHelp(); return; }   // 0.3.3 (D-143): not behind another window
    if (e.key === 'Escape' && !panel.hidden && (!ctx.topWindow || ctx.topWindow()?.el === panel)) {   // (not while the result or a menu lies over it)
      e.preventDefault(); e.stopImmediatePropagation(); toggleHelp(false); }
  }, { capture: true, signal });
  root.addEventListener('pointerdown', e => {
    if (!panel.hidden && !e.target.closest('.tw-help, .tw-b-help')) toggleHelp(false);
  }, { capture: true, signal });

  // ---------------------------------------------------------------- beginner tips
  const tip = el('div', 'tw-tip');
  tip.hidden = true;
  tip.setAttribute('role', 'status');
  root.append(tip);
  let shown = null, shownFor = null, pending = null, timer = 0, idleNext = false;
  function hideTip() { clearTimeout(timer); tip.hidden = true; shown = null; shownFor = null; }
  function place() {
    const a = $('.tw-actions'); if (!a) return;
    // R23 table: on a phone the tip is full width and goes where it covers the least of what the moment is about (the
    // glowing targets, the lands you tap to pay, the stack): under the top bar or right above your life row
    if (root.classList.contains('tw-p2')) {   // R29 (m5): above your hand, left of the action corner: never the opponent's board
      const hand = $('.tw-hand')?.getBoundingClientRect(), R = root.getBoundingClientRect(), a = $('.tw-actions')?.getBoundingClientRect();
      const h = tip.offsetHeight || 40, land = root.classList.contains('tw-m-land');
      tip.style.left = '12px';
      tip.style.right = (land && a ? Math.max(12, Math.round(R.right - a.left + 8)) : 12) + 'px';
      tip.style.bottom = 'auto';
      tip.style.top = Math.round((hand && hand.height ? hand.top : innerHeight * 0.7) - R.top - h - (land ? 4 : 52)) + 'px';
      return;
    }
    if (root.classList.contains('tw-m')) {
      const tb = $('.tw-top')?.getBoundingClientRect(), me = $('.tw-me')?.getBoundingClientRect();
      const h = tip.offsetHeight || 110;
      const topY = Math.round((tb ? tb.bottom : 48) + 6), botY = Math.round((me && me.height ? me.top : innerHeight * 0.6) - 6 - h);
      const keep = [...root.querySelectorAll('.tw-choosable, .tw-playable, .tw-stack:not(.tw-empty)')];
      if (root.classList.contains('tw-paying')) keep.push(...root.querySelectorAll('.tw-myfield .tw-card'));
      const cost = y => keep.reduce((n, e) => { const q = e.getBoundingClientRect(); return n + Math.max(0, Math.min(q.bottom, y + h) - Math.max(q.top, y)) * q.width; }, 0);
      tip.style.right = ''; tip.style.bottom = 'auto'; tip.style.top = (botY > topY && cost(botY) < cost(topY) ? botY : topY) + 'px';
      return;
    }
    tip.style.top = '';
    const r = a.getBoundingClientRect();
    // the panel's frame and a long prompt can sit above its box: stay clear of all of it
    let top = r.top;
    for (const e of [a.parentElement, ...a.querySelectorAll('.tw-prompt, .tw-undo')]) { const t = e?.getBoundingClientRect?.().top; if (t != null && t > 0 && t < top && r.top - t < 80) top = t; }
    // R15 final-table (acceptance F8): above the action panel it covered the stack (1366x768, 1920x1080) or the panel's
    // header: when the stack column ends right above the panel, the tip sits to the left of the stack instead
    let right = innerWidth - r.right;
    const sk = $('.tw-stack'), s = sk && !sk.hidden ? sk.getBoundingClientRect() : null;
    if (s && s.width && s.left < r.right && s.right > r.left && s.bottom > top - 120) right = innerWidth - s.left + 10;
    tip.style.right = Math.max(8, right) + 'px';
    tip.style.bottom = Math.max(8, innerHeight - top + 10) + 'px';
  }
  function show(id, d) {
    const s = tipsState();
    s.seen[id] = 1; saveState(s);
    // R31 (M5): no floating tips on the phone table: they sat over the cards to tap; its banner already says what to do
    if (root.classList.contains('tw-p2')) return;
    const touch = root.classList.contains('tw-touch');   // R23 table
    tip.innerHTML = `<div class="tw-tip-txt"><b>Tip</b>${esc((root.classList.contains('tw-p2') && PHONE_TIPS[id]) || (touch && TOUCH_TIPS[id]) || TIPS[id])}<button class="tw-tip-off" type="button">No more tips</button></div><button class="tw-tip-x" type="button" title="Got it" aria-label="Dismiss this tip">${icon('close')}</button>`;
    tip.querySelector('.tw-tip-x').onclick = e => { e.stopPropagation(); hideTip(); };
    tip.querySelector('.tw-tip-off').onclick = e => { e.stopPropagation(); setBeginnerTips(false); hideTip(); ctx.toast(root.classList.contains('tw-m') ? 'Beginner tips are off. Turn them back on in Help or Settings (the ⋯ game menu).' : 'Beginner tips are off. Turn them back on with the ? button or in Settings.'); };   // R23 table: no ? button on a phone
    place();
    tip.hidden = false; shown = id; shownFor = d;
    if (root.classList.contains('tw-m')) place();   // R23 table: placed again with its real height
  }
  /** 0.3.3: a permanent of yours has an ability people save for combat (untap, pump, tap a creature), not only for mana. */
  const combatAbility = st => ((st.players || []).find(p => p.name === ctx.me)?.battlefield || []).some(c => /(?:^|\n)[^\n:"]*\{[^}\n]+\}[^\n:"]*: *(?:untap|tap target|target creature gets|[^\n.]{1,40} gets? \+)/i.test(String(c.text || c.oracleText || '')));
  /** Which first-time moment is this decision, if any. */
  function momentOf(d) {
    const st = ctx.state; if (!d || !st) return null;
    if (idleNext && d.kind === 'priority' && st.activePlayer === ctx.me) return 'idle';
    switch (d.kind) {
      case 'payMana': return 'pay';
      case 'target': return 'target';
      case 'attack': return 'attack';
      case 'block': return 'block';
      case 'priority': {
        const top = st.stack?.[0];
        if (top && top.controller !== ctx.me) return 'stack';
        if (!top && st.activePlayer === ctx.me && /^MAIN/.test(st.phase || '') && root.querySelector('.tw-hand .tw-playable') && !tipsState().seen.play) return 'play';
        if (!top && st.activePlayer === ctx.me && st.phase === 'MAIN1' && tipsState().seen.play && combatAbility(st)) return 'hold';
        if (!top && st.activePlayer === ctx.me && /^MAIN/.test(st.phase || '') && root.querySelector('.tw-hand .tw-playable')) return 'play';
        return null;
      }
    }
    return null;
  }
  function check() {
    const d = ctx.decision;
    if (shown && shownFor !== d) hideTip();                 // the moment has passed: the tip goes with it
    if (fixture || !beginnerTipsOn() || ctx.gameIsOver || (ctx.isOut && ctx.isOut())) { if (shown) hideTip(); return; }
    if (ctx.state?.practice) return;                         // Practice is a sandbox, not a first game
    if (!d || shown) return;
    if (ctx.dialogs?.current && !ctx.dialogs.minimized) return;   // never over a question window
    const id = momentOf(d);
    if (!id || tipsState().seen[id]) return;
    if (pending === d) return;
    pending = d;
    clearTimeout(timer);
    timer = setTimeout(() => {                               // a short calm delay; only if the same question is still open
      pending = null;
      if (ctx.decision !== d || !beginnerTipsOn() || (ctx.dialogs?.current && !ctx.dialogs.minimized)) return;
      if (id === 'idle') idleNext = false;
      show(id, d);
    }, 700);
  }
  // 0.3.3: a tip stays beside the panel when the window or the panel changes size (it covered "Declare blockers")
  const replace = () => { if (!tip.hidden) place(); };
  addEventListener('resize', replace, { signal });
  if (typeof ResizeObserver === 'function' && $('.tw-actions')) { const ro = new ResizeObserver(replace); ro.observe($('.tw-actions')); signal?.addEventListener?.('abort', () => ro.disconnect()); }
  let raf = 0;
  const soon = () => { if (!raf) raf = requestAnimationFrame(() => { raf = 0; check(); }); };
  const mo = new MutationObserver(soon);
  const act = $('.tw-actions'); if (act) mo.observe(act, { childList: true, subtree: true, characterData: true });
  const modal = $('.tw-modal'); if (modal) mo.observe(modal, { attributes: true, attributeFilter: ['hidden'] });
  // the first turn that passed by itself ("Nothing to play: turn passed"): explained at your next turn, not during theirs
  const toasts = $('.tw-toasts');
  if (toasts) new MutationObserver(recs => {
    for (const r of recs) for (const n of r.addedNodes) if (/^Nothing to play: turn passed/.test(n.textContent || '') && beginnerTipsOn() && !tipsState().seen.idle) idleNext = true;
  }).observe(toasts, { childList: true });
  // the first game is over: no tips after it
  const over = $('.tw-over');
  if (over) new MutationObserver(() => {
    if (!over.hidden && !fixture && !ctx.state?.practice) { const s = tipsState(); if (!s.done) { s.done = true; saveState(s); } hideTip(); }
  }).observe(over, { attributes: true, attributeFilter: ['hidden'] });
  addEventListener('resize', () => { if (!tip.hidden) place(); }, { signal });
  signal?.addEventListener('abort', () => { mo.disconnect(); clearTimeout(timer); });
  return { toggleHelp, check };
}

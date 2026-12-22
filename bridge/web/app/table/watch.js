// R18 watch: "Watch the AI" on the game table. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// A watch game is a normal game whose seat 1 is Forge's AI too (server: WatchMode). The table shows it from seat 1's
// point of view: that seat's hand face up, a caption of what the AI decides (with a short reason), and controls in place
// of the decision area: Show all hands, Leave. R19 pause: Pause / Play and the speed (Slow / Normal / Fast) moved to the
// top bar (pace.js, one group beside Focus / Split / All); this module still owns their values and sends them. The server never sends this
// seat a decision, so nothing on the table can change the game; hover and right-click previews still work.
// Turned on by the first state that carries "watch" (so a reload or Resume finds it again). Controls travel as
// {"type":"settings","smartStops":{"watch":{...}}} (docs/PROTOCOL.md, "Watch the AI").

import { el, esc, icon, outHow, drawText, appDialogOpen } from './util.js';

const PREFS = 'tw.watch';
const SPEEDS = [['slow', 'Slow'], ['normal', 'Normal'], ['fast', 'Fast']];
const BACK_KEY = 'stackwise.watchBack';

function loadPrefs() {
  try { const p = JSON.parse(localStorage.getItem(PREFS) || '{}'); return { speed: SPEEDS.some(s => s[0] === p.speed) ? p.speed : 'normal', showHands: !!p.showHands }; }
  catch { return { speed: 'normal', showHands: false }; }
}

export function createWatch(ctx, { root, signal, send, exit, addLog }) {
  const $ = s => root.querySelector(s);
  const prefs = loadPrefs();
  const cssHref = new URL('./watch.css', import.meta.url).href;   // its own sheet, once per document
  if (!document.querySelector('link[data-tw-watch]')) {
    const l = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: cssHref });
    l.setAttribute('data-tw-watch', '');
    document.head.append(l);
  }
  let on = false, paused = false, localUntil = 0, bar = null, capBox = null, left = false;
  let changed = () => {};   // R19 pause: the top bar's group (pace.js) redraws when Pause / speed change
  const caps = [];   // newest first: {html, why, kind}

  // ---------------------------------------------------------------- the panel (in the decision area, beside the hand)
  function build() {
    const actions = $('.tw-actions');
    capBox = el('div', 'tw-wcap');
    capBox.setAttribute('role', 'status'); capBox.setAttribute('aria-live', 'polite');
    bar = el('div', 'tw-watchbar');
    // R19 pause: Pause / Play and Slow / Normal / Fast are in the top bar now (pace.js)
    bar.innerHTML = `
      <div class="tw-wrow">
        <label class="tw-check tw-whands" title="Show every player's hand (normally only the watched seat's hand is face up)"><input type="checkbox"> Show all hands</label>
        <button class="tw-btn tw-wleave" title="Leave the table: the game goes on, and Resume watching on Home opens it again">${icon('exit')}<span>Leave</span></button>
      </div>`;
    actions.append(capBox, bar);
    if (typeof ResizeObserver === 'function') { capRO?.disconnect(); capRO = new ResizeObserver(() => fitCaps()); capRO.observe(capBox); }   // R18 finish
    const hands = bar.querySelector('.tw-whands input');
    hands.onchange = () => { prefs.showHands = hands.checked; savePrefs(); push(); drawBar(); if (!prefs.showHands) drawHands(ctx.state); };
    bar.querySelector('.tw-wleave').onclick = () => leave();
    drawCaps();
  }
  function savePrefs() { try { localStorage.setItem(PREFS, JSON.stringify(prefs)); } catch { /* storage blocked */ } }
  function push(extra = {}) {
    localUntil = Date.now() + 2500;   // the server's echo (state.watch) may still show the old value for a moment
    send({ type: 'settings', smartStops: { watch: { paused, speed: prefs.speed, showHands: prefs.showHands, ...extra } } });
  }
  // R19 pause: the top bar's "Paused" chip says it (pace.js); no toast on top of it
  function setPaused(p) {
    paused = p; push(); drawBar();
  }
  function setSpeed(v) {
    if (!SPEEDS.some(x => x[0] === v)) return;
    prefs.speed = v; savePrefs(); push(); drawBar();
  }
  function drawBar() {
    root.classList.toggle('tw-wpaused', paused);
    changed();
    if (!bar) return;
    bar.querySelector('.tw-whands input').checked = prefs.showHands;
  }

  // ---------------------------------------------------------------- captions: what the watched AI decided
  const KIND = { cast: 'Spell', ability: 'Ability', trigger: 'Trigger', land: 'Land', attack: 'Attack', block: 'Block', mulligan: 'Mulligan', keep: 'Opening hand' };
  function drawCaps() {
    if (!capBox) return;
    const who = esc(ctx.me || 'The AI');
    capBox.innerHTML = `<div class="tw-wcap-h">${icon('eye')}<span>Watching <b>${who}</b></span></div>`   // R19 pause: "Paused" is the table's chip
      + (caps.length ? caps.map((c, i) => `<div class="tw-wcap-line${i ? ' tw-wcap-old' : ''}" title="${esc(c.plain || '')}"><span class="tw-wcap-t"><span class="tw-chip">${esc(KIND[c.kind] || 'Does')}</span> ${c.html}</span>${c.why ? `<small>${esc(c.why)}</small>` : ''}</div>`).join('')
        : '<div class="tw-wcap-line tw-wcap-old"><span class="tw-wcap-t">Shuffling up… the AI decides on its opening hand first.</span></div>');
    fitCaps();
  }
  // R18 finish: when the panel is short (720p) the reason line was cut off: the older caption goes first, then the newest
  // caption's text is clamped (2 lines, then 1); the reason always shows (up to 2 lines). The full text is the tooltip.
  function fitCaps() {
    if (!capBox || !capBox.isConnected) return;
    const over = () => capBox.scrollHeight > capBox.clientHeight + 1;
    const old = [...capBox.querySelectorAll('.tw-wcap-old')];
    old.forEach(e => e.classList.remove('tw-wcap-off'));
    capBox.classList.remove('tw-wcap-t2', 'tw-wcap-t1');
    for (const e of old.reverse()) { if (!over()) break; e.classList.add('tw-wcap-off'); }
    if (over()) capBox.classList.add('tw-wcap-t2');
    if (over()) { capBox.classList.remove('tw-wcap-t2'); capBox.classList.add('tw-wcap-t1'); }
  }
  let capRO = null;
  function onMessage(m) {
    if (!m || m.type !== 'watch') return;
    const targets = Array.isArray(m.targets) && m.targets.length ? ` <i class="tw-tk-arrow">→</i> ${m.targets.map(t => `<b>${esc(t)}</b>`).join(', ')}` : '';
    // the game log gets the decision and its reason, under the turn it happened in
    const plain = `${m.player || ctx.me}: ${m.caption}${m.targets?.length ? ' → ' + m.targets.join(', ') : ''}${m.why ? ` (${m.why})` : ''}`;
    caps.unshift({ html: `${esc(m.caption || '')}${targets}`, why: m.why || '', kind: m.kind, plain });   // R18 finish: plain = the tooltip
    caps.length = Math.min(caps.length, 2);
    drawCaps();
    try { addLog([{ text: plain, quiet: m.kind === 'trigger' || m.kind === 'land' }], m.turn); } catch { /* log not ready */ }
    if (m.card != null) {   // the card it is about glows a moment
      const e = ctx.visibleEl?.(m.card);
      if (e) { e.classList.add('tw-wglow'); setTimeout(() => e.classList.remove('tw-wglow'), 2200); }
    }
  }

  // ---------------------------------------------------------------- Show all hands: each opponent's hand on its board
  function drawHands(s) {
    for (const panel of root.querySelectorAll('.tw-opp')) {
      const p = s && prefs.showHands ? (s.players || []).find(x => x.name === panel.dataset.name) : null;
      let strip = panel.querySelector(':scope > .tw-whand');
      if (!p || !Array.isArray(p.hand) || p.eliminated) { strip?.remove(); continue; }
      const sig = p.hand.map(c => c.id + ':' + c.name).join('|');
      placeHand(panel, strip);
      if (strip && strip._sig === sig) continue;
      // R18 finish: first in the panel, so the board's cards paint over it if a crowded board still reaches it (watch.css)
      if (!strip) { strip = el('div', 'tw-whand'); strip.title = `${p.name}'s hand (Show all hands)`; panel.prepend(strip); handRO?.observe(panel); }
      strip._sig = sig;
      strip.replaceChildren(...(p.hand.length ? p.hand.map(c => ctx.cards.copy(c)) : [el('span', 'tw-whand-none', 'No cards in hand')]));
      placeHand(panel, strip);
    }
  }
  // R18 finish: the strip sits at the bottom right of the rival's board, beside the commander box (the board's rows are
  // centred, so the corner is the part least often covered); kept in place when the panel changes size (Focus / Split / All)
  function placeHand(panel, strip) {
    if (!strip) return;
    const f = panel.querySelector('.tw-oppfield'), pr = panel.getBoundingClientRect(), fr = f?.getBoundingClientRect();
    strip.style.right = fr && fr.width ? Math.max(8, Math.round(pr.right - fr.right + 6)) + 'px' : '';
  }
  const handRO = typeof ResizeObserver === 'function' ? new ResizeObserver(es => es.forEach(e => placeHand(e.target, e.target.querySelector(':scope > .tw-whand')))) : null;
  signal?.addEventListener?.('abort', () => { handRO?.disconnect(); capRO?.disconnect(); });

  // ---------------------------------------------------------------- leaving
  async function stopGame() {
    if (left) return; left = true;
    send({ type: 'settings', smartStops: { watch: { leave: true } } });
    try { await fetch('/api/game/stop', { method: 'POST', body: '{}' }); } catch { /* no app server (fixtures) */ }
  }
  // 2026-12-18 (QA F18): Leave and the result's Back both go back to where the watch started (Deck Lab or Play), Home
  // when that is not known (Leave went Home, Back to Play)
  // 0.3.3 (owner): leaving keeps the game running, like the browser's Back; Resume watching opens it again. Back on the results
  // closes the finished game.
  async function leave() { goBack(); }
  async function back() { await stopGame(); goBack(); }
  function goBack() {
    let to = null;
    try { to = sessionStorage.getItem(BACK_KEY) || null; } catch { /* blocked */ }
    exit();
    if (to && location.hash !== to) location.hash = to;
  }

  // ---------------------------------------------------------------- results
  function gameOver(m, over) {
    if (!on || !over) return;
    const names = (m.state?.players || ctx.state?.players || []).map(p => p.name);
    const n = Math.max(1, names.length || 1);
    const turns = m.turns ?? ctx.state?.turn ?? 0;
    const round = turns ? Math.ceil(turns / n) : 0;
    const winner = m.winner || (Array.isArray(m.winners) && m.winners.length ? m.winners.join(' & ') : null);
    const mine = winner && (winner === ctx.me || (Array.isArray(m.winners) && m.winners.includes(ctx.me)));
    const title = left ? 'You left the game' : m.stuck ? 'The game was stopped' : m.draw ? (m.turnCapReached ? 'Turn limit reached' : 'Draw') : `${winner} wins`;
    const sub = left ? 'The game was stopped.' : m.draw ? drawText(m)
      : mine ? `The AI won with your deck${m.wonBy ? ` and ${m.wonBy}` : ''}${round ? ` in round ${round}` : ''}.` : `${winner} won${m.wonBy ? ` with ${m.wonBy}` : ''}${round ? ` in round ${round}` : ''}.`;
    over.innerHTML = `<div class="tw-over-box tw-wover ${mine ? 'tw-won' : ''}">
      <div class="tw-over-icon">${icon(mine ? 'crown' : m.draw || left ? 'shield' : 'sword')}</div>
      <h2>${esc(title)}</h2>
      <p class="tw-dim">${esc(sub)}</p>
      <div class="tw-over-stats">
        <div title="Rounds: every player took a turn"><b>${round || '?'}</b><span>Rounds</span></div>
        <div title="Turns of the game, all players"><b>${turns || '?'}</b><span>Turns</span></div>
        <div><b>${n}</b><span>Players</span></div>
      </div>
      ${(m.eliminated || []).length ? `<h4 class="tw-over-elim-h">Out of the game, in order</h4><ul class="tw-over-elim">${m.eliminated.map(e => `<li><b>${esc(e.player)}</b> — ${esc(outHow(e, ctx.me))}${e.turn ? `, turn ${e.turn}` : ''}</li>`).join('')}</ul>` : ''}
      <p class="tw-dim tw-over-note"></p>
      <div class="tw-over-btns"><button class="tw-btn tw-over-board">${icon('eye')} View board</button><button class="tw-btn tw-wback">${icon('exit')} Back</button><button class="tw-primary-btn tw-ready tw-wagain">Rematch</button></div>
    </div>`;
    over.hidden = false;
    over.querySelector('.tw-over-board').onclick = () => {
      const peek = over.classList.toggle('tw-peek');
      over.querySelector('.tw-over-board').innerHTML = peek ? `${icon('eye')} Show result` : `${icon('eye')} View board`;
    };
    over.querySelector('.tw-wback').onclick = () => back();
    const again = over.querySelector('.tw-wagain');
    if (left) { again.disabled = true; again.title = 'This game was stopped: start a new one from Play'; }
    again.onclick = () => { send({ type: 'newGame' }); over.querySelector('.tw-over-note').textContent = ''; again.textContent = 'Starting…'; again.disabled = true; caps.length = 0; drawCaps(); };
  }

  // ---------------------------------------------------------------- state
  function onState(s) {
    if (!s || !s.watch) return;
    if (!on) {
      on = true; ctx.watching = true;
      root.classList.add('tw-watching');
      paused = !!s.watch.paused;   // 0.3.3: a reload sent "not paused" before the server's word was read
      build();
      push();   // this window's speed and Show all hands apply to the game (also after a rematch or reload)
    }
    const w = s.watch;
    if (Date.now() > localUntil) {   // the server's word, unless this window just changed it
      paused = !!w.paused;
      if (SPEEDS.some(x => x[0] === w.speed)) prefs.speed = w.speed;
      prefs.showHands = !!w.showHands;
    }
    drawBar(); drawCaps();
    queueMicrotask(() => drawHands(s));   // after the table drew the opponents' panels for this state
  }

  // ---------------------------------------------------------------- input: nothing reaches the game
  addEventListener('keydown', e => {
    if (!on || !root.isConnected || appDialogOpen() || e.target.closest?.('input, textarea, select')) return;
    if (e.key === ' ' && $('.tw-over').hidden && !ctx.windowOpen?.()) { e.preventDefault(); e.stopPropagation(); setPaused(!paused); return; }
    if (/^[ehrzmc0-9]$/i.test(e.key) || e.key === 'Enter') { e.stopPropagation(); }   // the decision keys of a normal game
  }, { capture: true, signal });
  // the top bar's Leave: back to where the watching started; the game goes on
  root.addEventListener('click', e => {
    if (!on || !e.target.closest?.('.tw-b-exit')) return;
    e.stopPropagation(); e.preventDefault();
    leave();
  }, { capture: true, signal });

  return {
    onState, onMessage, gameOver, active: () => on,
    // R19 pause: the top bar's group (pace.js) reads and sets these
    isPaused: () => paused, setPaused, speed: () => prefs.speed, setSpeed,
    set onChange(f) { changed = typeof f === 'function' ? f : () => {}; },
  };
}

/** Play setup / Deck Lab: where "Back" on a watch game's results goes. */
export function setWatchBack(hash) { try { sessionStorage.setItem(BACK_KEY, hash); } catch { /* blocked */ } }

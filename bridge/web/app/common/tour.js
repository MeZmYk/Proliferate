// Proliferate: the first-run tour (R19 tutorial). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//
// On the first start of a profile the app asks once: "Would you like to take a quick tour of how Proliferate works?"
// Yes = ten short coach-mark steps over the real screens (Home, Deck Library, the Deck Lab tabs, Play setup, Play with
// friends, Settings); No = never asked again. Settings and About & Help have a "Take the tour" button to replay it.
//
// Rules it keeps:
//   - It is shown on the app shell only, never on the game table, never while a game is mounted, never over a dialog.
//   - Automation is never blocked: a --quiet test server (/api/status "quiet": true, also PROLIFERATE_QUIET=1) or a
//     WebDriver-controlled browser gets no question. "?tour=1" in the page address lifts that for checking the tour
//     itself on a quiet server (it still asks only once per profile); "?tour=0" never asks.
//   - The "seen" flag is localStorage "app.tourSeen", which common/prefsync.js mirrors into the profile's prefs.json
//     with every other app.* key, so it is remembered per profile (and existing users who never saw it get it once).
//   - It never creates, changes or deletes decks or settings. The Deck Lab steps need a list: with an empty Lab it
//     opens your first deck, or a precon when you have none, as the Lab's draft; the draft and the Play setup are put
//     back exactly as they were when the tour ends. It starts no game, test or price lookup: it only points at those
//     buttons, and while it runs <html data-tour> keeps Deck Lab insights offline (common/insights.js, laboptimize.js).
//   - The page under the dim layer cannot be clicked; Esc skips, the arrow keys go back and forward.
import { api, decks } from './api.js';
import { dialog, isDeckFile, deckTitle, esc } from './ui.js';
import { gameMounted } from './game.js';
import { device } from './device.js';   // R21 mscreens: phone wording and card placement
import { loadDraft, saveDraft, WALKTHROUGH_URL } from './store.js';
import { claimLaunchPrompt } from './welcome.js';   // 2026-12-20: one prompt per launch (this question, or the walkthrough one)

const SEEN_KEY = 'app.tourSeen';
// what visiting the Lab / Play / Test vs AI may write, and the shell's two-time "right-click to go back" tip (the tour
// would use it up): put back at the end
const SNAP_KEYS = ['stackwise.labDraft', 'stackwise.lobby', 'stackwise.testOpts', 'app.backHint'];
const $ = s => document.querySelector(s);
const sleep = ms => new Promise(r => setTimeout(r, ms));
const visible = el => { if (!el || !el.isConnected) return false; const r = el.getBoundingClientRect(); return r.width > 2 && r.height > 2; };
const route = () => (location.hash.replace(/^#\/?/, '').split(/[?/]/)[0] || 'home').toLowerCase();
const labPanel = () => $('.lab > section.panel:not(.left)');
let labNote = '';   // "Showing the precon X as an example." when the tour opened a deck in the Lab

/** A Lab tab step: opens the tab with the Lab's own tab button (no other side effect) and rings the analysis panel. */
function labTab(tab) {
  return {
    route: 'lab', hash: '#/lab', before: ensureLabDeck,
    prepare: () => { const b = $(`.lab [data-tab="${tab}"]`); if (b && b.getAttribute('aria-selected') !== 'true') b.click(); },
    ready: () => { const b = $(`.lab [data-tab="${tab}"]`); return !!b && b.getAttribute('aria-selected') === 'true'; },
    targets: () => [labPanel()],
    compact: () => [$(`.lab [data-tab="${tab}"]`)],   // a small window or large text: the tab itself (see makeRoom)
  };
}

// 2026-12-17: <html class="online-off"> = the public build (common/features.js): Play with friends is "Coming soon"
const onlineOff = () => document.documentElement.classList.contains('online-off');
const SOON = 'Coming soon: playing with friends online is being tested and will come in a free update. Until then, every seat but yours is Forge\'s AI.';
const STEPS = [
  { route: 'home', hash: '#/home', title: 'Home',
    text: 'Your starting point: start a game, run a test or open a deck in one click. The menu on the left reaches every screen.',
    phoneText: 'Your starting point: start a game, run a test or open a deck in one tap. The bar at the bottom reaches every screen (a deck opens in the Deck Lab; Settings and Help are under More).',
    landText: 'Your starting point: start a game, run a test or open a deck in one tap. The icons on the left reach every screen (Settings and Help are under More, the last icon).',   // R29 screens (m13): a phone on its side has the rail, not the bottom bar   // R21 mscreens; R22 mobileux: the Lab is no longer a tab on a phone
    // R21 mscreens: on a phone the six game modes fill the screen: ring the Play buttons and the tab bar instead
    targets: () => device.phone ? [$('.hero .cta'), $('.nav')] : [$('#modes'), $('.nav')] },
  { route: 'decks', hash: '#/decks', title: 'Bring in your decks',
    text: '<b>Import list</b> takes a deck pasted from Moxfield, Archidekt, Arena, MTGO or plain text and saves it in your My decks folder. Your decks show up here; click one to open it in the Deck Lab.',
    phoneText: '<b>Import list</b> takes a deck pasted from Moxfield, Archidekt, Arena, MTGO or plain text and saves it in your library. Your decks show up here; tap one to open it in the Deck Lab.',   // R23 shell2: no decks folder on a phone
    targets: () => { const a = $('#import'); return device.phone ? [a && a.closest('.actions')] : [a && a.closest('.actions'), a && $('#grid')]; } },   // R21 mscreens: phone = the buttons only (the grid fills the screen)
  { ...labTab('overview'), title: 'Deck Lab: Overview', exampleNote: true,
    text: 'Analyses the deck at a glance: curve, colours, card types and an estimated power bracket. The list on the left checks every card as you type.',
    phoneText: 'Analyses the deck at a glance: curve, colours, card types and an estimated power bracket. The deck list above checks every card as you type (Edit list opens it).' },   // R21 mscreens
  { ...labTab('curve'), title: 'Real curve',
    text: 'How your mana really behaves: the printed curve next to the effective one, what each card does, and how the deck did in test games.' },
  { ...labTab('optimize'), title: 'Optimize',
    text: 'Suggestions for cards to add and cut. Pick a style, a bracket or a budget; it shows what the new cards would cost, with Buy links.' },
  { ...labTab('hand'), title: 'Sample hand',
    text: 'Preview opening hands to see how the deck starts: take a new hand, mulligan, or draw the next cards.' },
  { ...labTab('test'), title: 'Test vs AI',
    text: 'Run many games against the AI for an honest win rate, or <b>Watch AI play it</b> to see Forge\'s AI pilot this deck from behind its seat.',
    ready: () => { const b = $('.lab [data-tab="test"]'); return !!b && b.getAttribute('aria-selected') === 'true' && !!$('#run'); },
    targets: () => { const r = $('#run') || $('#watchGame'); return [r && r.closest('.row')]; } },   // Run test + Watch AI play it
  { route: 'play', hash: '#/play', title: 'Play',
    text: 'Pick your deck (1) and one to three rivals (2), then <b>Start game</b>. <b>Watch AI play it</b> lets Forge\'s AI play your deck while you watch.',
    ready: () => { const s = $('#startBar'); return !!s && !s.hidden; },
    targets: () => [$('#startBar'), $('section[aria-labelledby="h-you"] .panel-title'), $('section[aria-labelledby="h-opp"] .panel-title')] },
  { route: null, title: 'Play with friends',
    // 2026-12-17: the public build (online off) has no Host / Join: the step says it is coming instead
    get text() { return onlineOff() ? SOON : 'Host a table and share a room code. Friends join from their own PC with their own decks, and empty seats get an AI.'; },
    get phoneText() { return onlineOff() ? SOON : 'Host a table and share a room code. Friends join from their own phone or PC with their own decks, and empty seats get an AI.'; },   // R23 shell
    targets: () => [$('.nav-item[data-route="online"]')] },
  { route: 'settings', hash: '#/settings', title: 'Settings',
    text: 'Stops, display, sound, card updates and more. You can take this tour again from here any time.',
    phoneText: 'Stops, display, sound and more. You can take this tour again from here any time.',   // R23 shell: no card updates in the phone app
    targets: () => [$('.main [data-tour-replay]'), $('.settings > nav')] },
];

// ------------------------------------------------------------------ the Lab's deck
/** The Lab shows the draft list. An empty Lab gets your first deck, else a precon, for the tour (put back at the end). */
async function ensureLabDeck() {
  const d = loadDraft();
  if (d && d.text && d.text.trim()) return;
  let data;
  try { data = await decks(); } catch { return; }
  if (!active) return;
  const mine = (data.mine || []).filter(isDeckFile);
  try {
    if (mine.length) {
      const r = await api.deckFile(mine[0]);
      if (!active || !r || r.error || !r.text) return;
      saveDraft({ name: r.name || deckTitle(mine[0]), file: mine[0], base: r.text, text: r.text, format: 'commander', commanders: [] });
      labNote = '';
    } else {
      const pre = data.precons || [];
      const p = pre.find(x => (x.colors || '').length === 2 && !/\b(oathbreaker|brawl|planechase|archenemy)\b/i.test(x.name)) || pre[0];
      if (!p) return;
      const r = await api.deckFile('precon:' + p.name);
      if (!active || !r || r.error || !r.text) return;
      saveDraft({ name: r.name || p.name, text: r.text, format: 'commander', commanders: [] });
      labNote = `Showing the precon “${r.name || p.name}” as an example; your own decks open here the same way.`;
    }
  } catch { /* the Lab then shows its "Start with a list" note */ }
}

// ------------------------------------------------------------------ state
let active = false, idx = 0, seq = 0, targets = [], context = [], waiting = false, raf = 0, lastSig = '', snap = null;
let opener = null;   // the "Take the tour" button pressed; null = the Welcome question
let layer = null, svg = null, holes = null, rings = null, pos = null, card = null;

function snapshot() { const o = {}; for (const k of SNAP_KEYS) { try { o[k] = localStorage.getItem(k); } catch { o[k] = null; } } return o; }
function putBack() {
  if (!snap) return;
  for (const k of SNAP_KEYS) {
    try { if (localStorage.getItem(k) !== snap[k]) { if (snap[k] == null) localStorage.removeItem(k); else localStorage.setItem(k, snap[k]); } } catch { /* storage blocked */ }
  }
}
function changed() { return !!snap && SNAP_KEYS.some(k => { try { return localStorage.getItem(k) !== snap[k]; } catch { return false; } }); }

export const tourActive = () => active;

/** Starts (or restarts) the tour at step 1. */
export function startTour() {
  if (active || gameMounted() || /^#\/?game/.test(location.hash)) return;
  active = true;
  labNote = '';
  snap = snapshot();
  document.documentElement.setAttribute('data-tour', '');
  build();
  window.addEventListener('keydown', onKey, true);
  window.addEventListener('resize', onResize);
  loop();
  show(0);
}

/** Ends the tour (finished, skipped, or a game opened). Puts the Lab draft and the Play setup back. */
export function endTour() {
  if (!active) return;
  active = false;
  seq++;
  cancelAnimationFrame(raf);
  window.removeEventListener('keydown', onKey, true);
  window.removeEventListener('resize', onResize);
  document.documentElement.removeAttribute('data-tour');
  if (layer) layer.remove();
  layer = svg = holes = rings = pos = card = null;
  targets = [];
  context = [];
  lastSig = '';
  if (changed()) {
    // the Lab / Play would keep showing (and saving) the tour's deck: leave them for Home before putting things back
    const r = route();
    if ((r === 'lab' || r === 'play') && !gameMounted()) location.hash = '#/home';
    putBack();
    setTimeout(() => { if (!active && route() !== 'lab' && route() !== 'play') putBack(); snap = active ? snap : null; }, 900);   // a debounced save of the old screen
  } else snap = null;
  const m = document.getElementById('main');
  if (m && !gameMounted()) try { m.focus({ preventScroll: true }); } catch { /* ignore */ }
  focusBack();
}
/** 0.3.3 (D-199): the focus goes back to the button that started the tour (or its like on this screen), else to the screen's heading. */
function focusBack(tries = 20) {
  const m = document.getElementById('main'), a = document.activeElement;
  if (active || !m || gameMounted() || document.querySelector('dialog[open]') || (a && a !== document.body && a !== m)) return;   // (you went on already)
  const to = m.firstElementChild?.dataset.route === route() && [opener?.isConnected ? opener : opener && $('.main [data-tour-replay]'), $('.main h1'), $('.main .btn.primary')].find(visible);
  if (!to) { if (tries) setTimeout(focusBack, 150, tries - 1); return; }   // the screen is still being drawn
  if (to.tagName === 'H1') to.tabIndex = -1;
  to.focus({ preventScroll: true });
}

// ------------------------------------------------------------------ drawing
function build() {
  layer = document.createElement('div');
  layer.className = 'tour-layer';
  layer.setAttribute('data-no-back', '');
  layer.innerHTML = `<svg class="tour-dim" aria-hidden="true"><defs><mask id="tourMask" maskUnits="userSpaceOnUse"><rect x="0" y="0" width="100%" height="100%" fill="#fff"/><g class="tour-holes"></g></mask></defs>
      <rect class="tour-shade" x="0" y="0" width="100%" height="100%" mask="url(#tourMask)"/></svg>
    <div class="tour-rings"></div>
    <div class="tour-pos"><div class="tour-card" role="dialog" aria-modal="true" aria-labelledby="tourTitle" aria-describedby="tourText">
      <div class="tour-count" id="tourCount"></div><h2 id="tourTitle"></h2><p id="tourText"></p><div class="tour-extra"></div>
      <div class="tour-foot"><button type="button" class="btn sm ghost" data-tour-skip>Skip tour</button><span class="sp"></span>
        <button type="button" class="btn sm" data-tour-back>Back</button><button type="button" class="btn sm primary" data-tour-next>Next</button></div>
    </div></div>`;
  svg = layer.querySelector('svg');
  holes = layer.querySelector('.tour-holes');
  rings = layer.querySelector('.tour-rings');
  pos = layer.querySelector('.tour-pos');
  card = layer.querySelector('.tour-card');
  card.querySelector('[data-tour-skip]').onclick = () => endTour();
  card.querySelector('[data-tour-back]').onclick = () => go(-1);
  card.querySelector('[data-tour-next]').onclick = () => go(1);
  // the page underneath is not clickable while the tour runs (and the shell's right-click / mouse-back = Back too)
  for (const t of ['mousedown', 'mouseup', 'click', 'contextmenu', 'auxclick', 'dblclick', 'wheel']) {
    layer.addEventListener(t, e => {
      e.stopPropagation();
      if (!card || !card.contains(e.target) || t === 'contextmenu' || e.button === 3 || e.button === 4) e.preventDefault();   // R22 mobileux: a finger's late mouse events after the last step (card already gone) threw
    }, { passive: false });
  }
  document.body.append(layer);
}

function drawCard(s, loading) {
  if (!card) return;
  card.querySelector('#tourCount').textContent = `${idx + 1} of ${STEPS.length}`;
  card.querySelector('#tourTitle').textContent = s.title;
  card.querySelector('#tourText').innerHTML = (device.phone && device.landscape && s.landText) || (device.phone && s.phoneText) || s.text;   // R21 mscreens; R29 screens: + on its side
  const extra = card.querySelector('.tour-extra');
  const note = s.exampleNote && labNote ? `<p class="tour-note">${esc(labNote)}</p>` : '';
  extra.innerHTML = note + (loading ? '<div class="tour-wait"><span class="spinner"></span>Opening the screen…</div>' : '');
  const back = card.querySelector('[data-tour-back]');
  back.disabled = idx === 0;
  card.querySelector('[data-tour-next]').textContent = idx === STEPS.length - 1 ? 'Done' : 'Next';
  card.classList.remove('in'); void card.offsetWidth; card.classList.add('in');
  lastSig = '';   // place again
}

function go(d) {
  const n = idx + d;
  if (n < 0) return;
  if (n >= STEPS.length) { endTour(); return; }
  show(n);
}

async function show(i) {
  const my = ++seq;
  idx = i;
  const s = STEPS[i];
  targets = [];
  context = [];
  waiting = true;
  drawCard(s, true);
  focusNext();
  if (s.before) { try { await s.before(); } catch { /* shown without */ } }
  if (my !== seq || !active) return;
  drawCard(s, true);   // the Lab note may be known now
  if (s.route && route() !== s.route) location.hash = s.hash;
  const t0 = performance.now();
  let found = [];
  while (my === seq && active) {
    if (gameMounted()) { endTour(); return; }
    if (!s.route || route() === s.route) {
      try { if (s.prepare) s.prepare(); } catch { /* try again */ }
      found = (s.targets() || []).filter(visible);
      if (found.length && (!s.ready || s.ready())) break;
    }
    if (performance.now() - t0 > 15000) { found = found.filter(visible); break; }   // never stuck: the card still explains it
    await sleep(120);
  }
  if (my !== seq || !active) return;
  await sleep(60);   // one more layout pass (the screen just drew)
  if (my !== seq || !active) return;
  found = (s.targets() || []).filter(visible);
  scrollToShow(found[0]);
  targets = found;
  waiting = false;
  drawCard(s, false);
  focusNext();
  await makeRoom(s, my);
}

const found0 = s => (s.targets() || []).filter(visible);
const frames = () => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)));
/** How much of the rings the card would cover at its best spot (0 = none). */
function coverNow() { const rs = rectsNow(); return rs.length ? placeCard(rs, pos.offsetWidth, pos.offsetHeight).over : 0; }
/**
 * The card must never cover what it describes. When it can't sit beside the rings (a big element in a small window,
 * a large text size), scroll the page so there is room above or below the element; when the element is taller than
 * that, ring the step's smaller part instead (a Lab tab instead of the whole analysis panel).
 */
async function makeRoom(s, my) {
  await frames();
  if (my !== seq || !active || !coverNow()) return;
  const main = document.getElementById('main');
  const el = targets[0];
  if (main && el && main.contains(el)) {
    const need = pos.offsetHeight + 16 + 16 + PAD;
    const a = el.getBoundingClientRect();
    if (a.height + PAD * 2 + need + 8 <= innerHeight) {
      for (const delta of [a.top - PAD - need, a.bottom + PAD - (innerHeight - need)]) {   // card above, then below
        const before = main.scrollTop;
        main.scrollTo({ top: before + delta, behavior: 'instant' });
        await frames();
        if (my !== seq || !active) return;
        if (!coverNow()) return;
        main.scrollTo({ top: before, behavior: 'instant' });
      }
    }
  }
  if (s.compact) {
    const small = (s.compact() || []).filter(visible);
    if (small.length) {
      small[0].scrollIntoView({ block: 'start', behavior: 'instant' });
      if (main && main.contains(small[0])) main.scrollTo({ top: Math.max(0, main.scrollTop - 12), behavior: 'instant' });
      context = found0(s);   // the whole element stays lit (no ring; the card may sit on it)
      targets = small;
      lastSig = '';
    }
  }
}

function focusNext() { const b = card && card.querySelector('[data-tour-next]'); if (b) try { b.focus({ preventScroll: true }); } catch { /* ignore */ } }

/** Brings the main element into view (inside the page's scrolling area; the nav never scrolls). */
function scrollToShow(el) {
  if (!el) return;
  const main = document.getElementById('main');
  if (!main || !main.contains(el)) return;
  const r = el.getBoundingClientRect();
  if (r.top >= 8 && (r.bottom <= innerHeight - 8 || r.top < innerHeight * 0.45)) return;   // in view, or its top part is
  const st = getComputedStyle(el).position;
  if (st === 'sticky' || st === 'fixed') return;
  el.scrollIntoView({ block: r.height > innerHeight * 0.75 ? 'start' : 'center', behavior: 'instant' });
}

// ------------------------------------------------------------------ placing the holes and the card
const PAD = 6;
function rectsNow(list = targets) {
  const W = innerWidth, H = innerHeight, out = [];
  for (const el of list) {
    if (!visible(el)) continue;
    const r = el.getBoundingClientRect();
    const x1 = Math.max(4, r.left - PAD), y1 = Math.max(4, r.top - PAD), x2 = Math.min(W - 4, r.right + PAD), y2 = Math.min(H - 4, r.bottom + PAD);
    if (x2 - x1 > 4 && y2 - y1 > 4) out.push({ left: x1, top: y1, right: x2, bottom: y2, width: x2 - x1, height: y2 - y1 });
  }
  return out;
}

function loop() {
  raf = requestAnimationFrame(loop);
  if (!active || !layer) return;
  const rs = waiting ? [] : rectsNow();
  const lit = waiting ? [] : rectsNow(context);
  const cw = pos.offsetWidth, ch = pos.offsetHeight;
  const sig = rs.concat(lit).map(r => [r.left, r.top, r.width, r.height].map(Math.round).join(',')).join('|') + `#${innerWidth}x${innerHeight}#${cw}x${ch}`;
  if (sig === lastSig) return;
  lastSig = sig;
  holes.innerHTML = rs.concat(lit).map(r => `<rect x="${r.left}" y="${r.top}" width="${r.width}" height="${r.height}" rx="12" ry="12" fill="#000"/>`).join('');
  rings.innerHTML = rs.map(r => `<div class="tour-ring" style="left:${r.left}px;top:${r.top}px;width:${r.width}px;height:${r.height}px"></div>`).join('');
  const p = placeCard(rs, cw, ch);
  pos.style.left = p.x + 'px';
  pos.style.top = p.y + 'px';
}
function onResize() { lastSig = ''; }

/** The spot for the card that covers none of the rings (or the least of them), as close to the first ring as it can. */
function placeCard(rs, cw, ch) {
  if (device.phone) return placeCardPhone(rs, cw, ch);   // R21 mscreens
  const W = innerWidth, H = innerHeight, m = 16, gap = 16;
  const clampX = x => Math.max(m, Math.min(W - cw - m, x)), clampY = y => Math.max(m, Math.min(H - ch - m, y));
  if (!rs.length) return { x: clampX((W - cw) / 2), y: clampY((H - ch) / 2), over: 0 };
  const a = rs[0];
  const cands = [];
  const cx = a.left + a.width / 2 - cw / 2, cy = a.top + a.height / 2 - ch / 2;
  for (const x of [cx, a.left, a.right - cw]) { cands.push([x, a.bottom + gap], [x, a.top - gap - ch]); }
  for (const y of [cy, a.top, a.bottom - ch]) { cands.push([a.right + gap, y], [a.left - gap - cw, y]); }
  for (const x of [m, (W - cw) / 2, W - cw - m]) for (const y of [m, (H - ch) / 2, H - ch - m]) cands.push([x, y]);
  let best = null;
  for (const [x0, y0] of cands) {
    const x = clampX(x0), y = clampY(y0);
    let over = 0;
    for (const r of rs) {
      const ox = Math.min(x + cw, r.right + 4) - Math.max(x, r.left - 4), oy = Math.min(y + ch, r.bottom + 4) - Math.max(y, r.top - 4);
      if (ox > 0 && oy > 0) over += ox * oy;
    }
    const dx = Math.max(a.left - (x + cw), 0, x - a.right), dy = Math.max(a.top - (y + ch), 0, y - a.bottom);
    const score = over * 1000 + Math.hypot(dx, dy) + (x0 !== x || y0 !== y ? 2 : 0);
    if (!best || score < best.score) best = { x, y, score, over };
  }
  return best;
}

/**
 * R21 mscreens: on a phone the card is as wide as the screen (tour.css), so it can only sit above or below the rings:
 * try the top edge, the bottom edge (above the tab bar when the tab bar is not what the step shows), and right above /
 * below the first ring; keep the spot that covers the least of the rings, then the nearest one.
 */
function placeCardPhone(rs, cw, ch) {
  const W = innerWidth, H = innerHeight, m = 8;
  const x = Math.max(m, Math.round((W - cw) / 2));
  const bar = document.querySelector('html.phone.portrait .nav');
  const barTop = bar ? bar.getBoundingClientRect().top : H;
  const clampY = y => Math.max(m, Math.min(H - ch - m, y));
  if (!rs.length) return { x, y: clampY((H - ch) / 2), over: 0 };
  const a = rs[0];
  const ys = [m, barTop - ch - m, H - ch - m, a.bottom + 12, a.top - 12 - ch];
  let best = null;
  for (const y0 of ys) {
    const y = clampY(y0);
    let over = 0;
    for (const r of rs) {
      const ox = Math.min(x + cw, r.right) - Math.max(x, r.left), oy = Math.min(y + ch, r.bottom + 4) - Math.max(y, r.top - 4);
      if (ox > 0 && oy > 0) over += ox * oy;
    }
    const dist = Math.max(a.top - (y + ch), 0, y - a.bottom);
    const score = over * 1000 + dist;
    if (!best || score < best.score) best = { x, y, score, over };
  }
  return best;
}

// ------------------------------------------------------------------ keyboard
function onKey(e) {
  if (!active) return;
  const inCard = card && card.contains(e.target);
  if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); endTour(); return; }
  if (e.key === 'ArrowRight' || e.key === 'PageDown' || (e.key === 'Enter' && !(inCard && e.target.tagName === 'BUTTON'))) { e.preventDefault(); e.stopPropagation(); go(1); return; }
  if (e.key === 'ArrowLeft' || e.key === 'PageUp') { e.preventDefault(); e.stopPropagation(); if (!e.altKey) go(-1); return; }
  if (e.key === 'Tab') {   // keep focus on the card's buttons
    e.stopPropagation();
    const bs = [...card.querySelectorAll('button:not(:disabled)')];
    if (!bs.length) return;
    const i = bs.indexOf(document.activeElement);
    e.preventDefault();
    bs[(i + (e.shiftKey ? -1 : 1) + bs.length) % bs.length].focus();
    return;
  }
  if ((e.key === 'Enter' || e.key === ' ') && inCard && e.target.tagName === 'BUTTON') { e.stopPropagation(); return; }   // the button's own press
  if (e.ctrlKey || e.metaKey || /^F\d+$/.test(e.key)) return;   // browser keys (reload, zoom, dev tools) still work
  e.stopPropagation();   // no shell shortcut (Alt+1..7, Backspace = Back, "/") while the tour runs
  if (!inCard || e.key === 'Backspace') e.preventDefault();
}

// ------------------------------------------------------------------ the first-run question
const seen = () => { try { return !!localStorage.getItem(SEEN_KEY); } catch { return true; } };
const markSeen = () => { try { localStorage.setItem(SEEN_KEY, String(Date.now())); } catch { /* storage blocked */ } };
const calm = () => !active && !gameMounted() && !/^#\/?game/.test(location.hash) && !document.querySelector('dialog[open]')
  && !document.documentElement.classList.contains('in-game') && document.visibilityState === 'visible';

async function maybeOffer() {
  const force = new URLSearchParams(location.search).get('tour');
  if (force === '0' || seen()) return;
  if (force !== '1') {
    if (navigator.webdriver) return;   // automated browsers
    let st = null;
    try { st = await api.status(); } catch { return; }   // no server: ask on a later start
    if (!st || st.quiet) return;        // --quiet test servers (PROLIFERATE_QUIET=1): never block automation
  }
  await sleep(900);   // let the first screen draw
  for (let i = 0; i < 1800 && !calm(); i++) await sleep(1000);
  if (!calm() || seen()) return;
  claimLaunchPrompt('tour');
  const r = await dialog({
    title: 'Welcome to Proliferate',
    body: '<p>Would you like to take a quick tour of how Proliferate works?</p><p class="small dim tour-sub">Ten short steps. You can also take it later from Settings.</p>'
      // 2026-12-20 owner: the video for people who would rather watch (a link: it opens only when clicked)
      + `<p class="small dim tour-video">Prefer a video? <a href="${WALKTHROUGH_URL}" target="_blank" rel="noopener" data-walkthrough>Watch the walkthrough on YouTube</a></p>`,
    buttons: [{ label: 'No thanks', value: false }, { label: 'Take the tour', value: true, kind: 'primary' }],
    onOpen: d => { d.classList.add('tour-ask'); const p = d.querySelector('[data-primary]'); if (p) p.focus(); },
  });
  markSeen();   // any answer (No thanks, Esc, Take the tour): asked once per profile
  opener = null;
  if (r && r.value) startTour(); else setTimeout(focusBack, 100);
}

/** Called once by the shell (shell.js): the stylesheet, the "Take the tour" buttons, the first-run question. */
export function initTour() {
  if (!document.getElementById('tour-css')) {
    const l = document.createElement('link');
    l.id = 'tour-css';
    l.rel = 'stylesheet';
    l.href = new URL('./tour.css', import.meta.url).href;
    document.head.append(l);
  }
  // any element with data-tour-replay (Settings, About & Help) starts the tour
  document.addEventListener('click', e => {
    const b = e.target instanceof Element && e.target.closest('[data-tour-replay]');
    if (b && !active) { e.preventDefault(); opener = b; startTour(); }
  });
  // a game opening (Resume, a reload during a game) ends the tour
  window.addEventListener('hashchange', () => { if (active && /^#\/?game/.test(location.hash)) endTour(); });
  maybeOffer().catch(e => console.warn('tour', e));
}

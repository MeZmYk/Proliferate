// Proliferate app shell: hash router, preferences applied to the page, server status, shortcuts. GPL-3.0-or-later.
import { api } from './common/api.js';
import { loadAppSettings, countSession } from './common/store.js';
import { installCardPreview, toast, esc, icon } from './common/ui.js';
import { gameMounted, unmountGame, gameState, mountGame, lastWs } from './common/game.js';
import { scene as musicScene } from './common/audio.js';   // R6 audio: menu music (starts after the first click/key)
import { startUpdateNotices } from './common/updates.js';   // quiet notices: new cards from Forge, new app versions

const ROUTES = {
  home: () => import('./views/home.js'),
  play: () => import('./views/play.js'),
  online: () => import('./views/online.js'),   // R10: Play with friends (docs/MULTIPLAYER.md); no Alt+number shortcut
  decks: () => import('./views/library.js'),
  lab: () => import('./views/lab.js'),
  settings: () => import('./views/settings.js'),
  support: () => import('./views/support.js'),
  about: () => import('./views/about.js'),
};
const ORDER = ['home', 'play', 'decks', 'lab', 'settings', 'support', 'about'];

// ------------------------------------------------------------------ preferences -> CSS
const SPEED_BASE = { fast: 120, med: 240, slow: 400 };
const CARD_W = { sm: 160, md: 200, lg: 250 };

export function applyAppSettings(s = loadAppSettings()) {
  const root = document.documentElement;
  const speed = Number(s.animSpeed);
  for (const [k, ms] of Object.entries(SPEED_BASE)) {
    root.style.setProperty('--' + k, speed === 0 ? '0ms' : Math.round(ms / speed) + 'ms');
  }
  root.classList.toggle('reduce-motion', s.reducedMotion === 'on' || speed === 0);
  root.classList.toggle('motion-ok', s.reducedMotion === 'off');
  root.dataset.palette = s.palette === 'cb' ? 'cb' : 'default';
  root.style.setProperty('--card-w', (CARD_W[s.cardSize] || 200) + 'px');
  root.dataset.sound = s.sound ? 'on' : 'off';
}

// ------------------------------------------------------------------ router
const main = document.getElementById('main');
let cleanup = null, current = null, navToken = 0;

function parseHash() {
  const raw = location.hash.replace(/^#\/?/, '');
  const [path, query = ''] = raw.split('?');
  const name = (path.split('/')[0] || 'home').toLowerCase();   // R15 screens-settings: a typed "#/Play" works too
  return { name: ROUTES[name] ? name : 'home', params: Object.fromEntries(new URLSearchParams(query)), raw, known: !!ROUTES[name] };
}

let reloadChecked = false;
async function route() {
  // QA #38: "#/game" = the table is open. Any other address while it is open closes the table (the game keeps
  // running on the server; Home/Play offer Rejoin). "#/game" without a table (a reload) shows Home.
  if (/^#\/?game(?![a-z])/.test(location.hash)) {
    if (gameMounted()) return;
    // R15 live-friends: a friend's page reloaded during a friend's game goes back through Play with friends (its lobby
    // rejoins the seat and opens the table again); before, it stopped at Home and the seat waited for the 3-minute grace
    let friendGame = false;
    try { friendGame = !!(JSON.parse(sessionStorage.getItem('online.guest') || 'null') || {}).url; } catch { /* none */ }
    history.replaceState(history.state, '', friendGame ? '#/online' : '#/home');   // R9: keeps the entry's app depth for Back
    // R6 QA: a reload (F5) during a game you are still in goes straight back to the table (it used to stop at Home)
    if (!reloadChecked) {
      reloadChecked = true;
      gameState().then(g => { if (g.kind === 'running' && !g.out && !gameMounted() && /^#\/?home/.test(location.hash)) mountGame(lastWs()); });
    }
  } else if (gameMounted()) {
    unmountGame();
  }
  const { name, params, known } = parseHash();
  // R15 screens-settings: an unknown address shows Home, and now says so in the address bar too (it kept "#/nope")
  if (!known) history.replaceState(history.state, '', '#/home');
  const token = ++navToken;
  if (typeof cleanup === 'function') { try { cleanup(); } catch (e) { console.warn(e); } }
  cleanup = null;
  document.querySelectorAll('.nav-item').forEach(a => {
    if (a.dataset.route === name) a.setAttribute('aria-current', 'page'); else a.removeAttribute('aria-current');
  });
  let mod;
  try {
    mod = await ROUTES[name]();
  } catch (e) {
    console.error(e);
    // R15 shell-polish: on a busy PC the module fetch can fail once; the browser keeps that failure for the same URL,
    // so retry once with a fresh URL, then offer a Reload button (a reload starts a new module map).
    try {
      await new Promise(r => setTimeout(r, 800));
      if (token !== navToken) return;
      mod = await import(`./views/${name === 'decks' ? 'library' : name}.js?retry=${Date.now()}`);
    } catch (e2) {
      console.error(e2);
      if (token !== navToken) return;
      main.innerHTML = `<div class="view"><div class="notice bad">${icon('warn')}<div>This screen failed to load: ${esc(e.message)}<div style="margin-top:10px"><button type="button" class="btn sm" data-reload>Reload</button></div></div></div></div>`;
      main.querySelector('[data-reload]').addEventListener('click', () => location.reload());
      return;
    }
  }
  if (token !== navToken) return;
  const fromNav = noteHistory();
  const view = document.createElement('div');
  view.className = 'view';
  main.replaceChildren(view);
  main.scrollTop = 0;
  current = name;
  const titles = { home: 'Home', play: 'Play', online: 'Play with friends', decks: 'Deck Library', lab: 'Deck Lab', settings: 'Settings', support: 'Support', about: 'About & Help' };
  document.title = `${titles[name]} · Proliferate`;
  try {
    cleanup = await mod.render(view, params) || null;
  } catch (e) {
    console.error(e);
    view.innerHTML = `<div class="notice bad">${icon('warn')}<div>Something went wrong on this screen: ${esc(e.message)}</div></div>`;
  }
  if (token !== navToken) { if (typeof cleanup === 'function') cleanup(); return; }
  // R9: a visible Back button on screens you drilled into (not on Home, not on screens opened from the left menu)
  if (name !== 'home' && (name === 'lab' || !fromNav)) addBackButton(view);
}

// ------------------------------------------------------------------ R9: back navigation
// Every in-app history entry carries its depth (history.state.appIdx), so Back knows whether there is an app screen
// to return to; with none (a fresh start, a reload at depth 0) it goes to the screen's parent instead.
const PARENT = { lab: '#/decks', play: '#/home', online: '#/home', decks: '#/home', settings: '#/home', support: '#/home', about: '#/home' };
let appIdx = 0, navClicked = null;
/** Records the entry's depth (and whether it was opened from the left menu); returns that menu flag. */
function noteHistory() {
  const st = history.state;
  const clicked = navClicked; navClicked = null;
  if (st && typeof st.appIdx === 'number') { appIdx = st.appIdx; return !!st.fromNav; }
  let started = false;
  try { started = !!sessionStorage.getItem('app.histStarted'); sessionStorage.setItem('app.histStarted', '1'); } catch { /* private mode */ }
  appIdx = started ? appIdx + 1 : 0;
  // the first screen of a session counts as a top-level screen (like one picked in the left menu)
  const fromNav = !started || (clicked !== null && location.hash.split('?')[0] === clicked.split('?')[0]);
  history.replaceState({ ...(st || {}), appIdx, fromNav }, '', location.href);
  return fromNav;
}
/** True when Back would do something from the current screen. */
export function canGoBack() { return appIdx > 0 || !!PARENT[current]; }
/** Back: the previous app screen, else the sensible parent (Lab -> Deck Library, Play -> Home). */
export function goBack() {
  if (gameMounted()) return false;
  if (appIdx > 0) { history.back(); return true; }
  const p = PARENT[current];
  // no app screen behind this one: swap it for its parent (no new history entry, so Back never loops)
  if (p) { history.replaceState({ appIdx, fromNav: true }, '', p); route(); return true; }
  return false;
}
function addBackButton(view) {
  const head = view.querySelector('.page-head');
  if (!head || head.querySelector('.back-btn')) return;
  const b = document.createElement('button');
  b.type = 'button';
  b.className = 'btn sm ghost back-btn';
  b.title = 'Back (right-click empty space, Alt+Left or Backspace)';
  b.innerHTML = '<span aria-hidden="true">←</span> Back';
  b.addEventListener('click', () => goBack());
  const first = head.firstElementChild;
  const wrap = document.createElement('div');
  wrap.className = 'head-back';
  head.insertBefore(wrap, first);
  wrap.append(b);
  if (first) wrap.append(first);
  backHint();
}
function backHint() {
  let n = 0;
  try { n = +localStorage.getItem('app.backHint') || 0; } catch { /* private mode */ }
  if (n >= 2 || document.querySelector('.back-hint')) return;
  try { localStorage.setItem('app.backHint', String(n + 1)); } catch { /* private mode */ }
  const el = document.createElement('div');
  el.className = 'back-hint';
  el.setAttribute('aria-hidden', 'true');
  el.textContent = 'Tip: right-click empty space to go back';
  document.body.append(el);
  setTimeout(() => el.classList.add('out'), 4200);
  setTimeout(() => el.remove(), 5000);
}
document.querySelector('.nav').addEventListener('click', e => { const a = e.target.closest('a[href^="#"]'); if (a) navClicked = a.getAttribute('href'); });

// Right-click on EMPTY background of a shell screen = Back. Never on controls, text, deck tiles, dialogs, or the table.
const NOT_EMPTY = 'input, textarea, select, option, button, a, label, summary, details, img, svg, canvas, video, dialog, [contenteditable=""], [contenteditable="true"], [role="button"], [role="tab"], [role="option"], [role="listbox"], [role="menu"], [role="slider"], .dtile, .cmd-tile, .deck-card, .card-img, .mode, .tile, .chip, .seg, .pip, .list-item, .hbar, .chart, .tbl, .dmenu, .preview, [data-no-back]';
function emptySpot(t) {
  if (!(t instanceof Element) || !main.contains(t)) return false;
  if (t.closest(NOT_EMPTY)) return false;
  if (t.isContentEditable) return false;
  // an element with its own text is content, not empty space (keeps the browser menu for copying)
  for (const n of t.childNodes) if (n.nodeType === 3 && n.textContent.trim()) return false;
  return true;
}
document.addEventListener('contextmenu', e => {
  if (e.defaultPrevented || gameMounted() || e.target.closest?.('#tableLayer')) return;
  if (document.querySelector('dialog[open]')) return;
  const sel = window.getSelection && window.getSelection();
  if (sel && !sel.isCollapsed && String(sel).trim()) return;
  if (!emptySpot(e.target) || !canGoBack()) return;
  if (goBack()) e.preventDefault();
});
// mouse "back" side button: handle it ourselves so "no history" still goes to the parent screen
const sideBack = e => e.button === 3 && !gameMounted() && !e.target.closest?.('#tableLayer') && !document.querySelector('dialog[open]');
document.addEventListener('mousedown', e => { if (sideBack(e)) e.preventDefault(); });
document.addEventListener('mouseup', e => { if (sideBack(e)) { e.preventDefault(); goBack(); } });

/** Navigate (hash route). */
export const go = hash => { if (location.hash === hash) route(); else location.hash = hash; };

// ------------------------------------------------------------------ server status (nav footer)
const dot = document.getElementById('serverDot');
let pollFails = 0;   // R15 screens-settings: one dropped request on a busy PC no longer flashes "Server offline"
async function pollServer() {
  try {
    const s = await api.status();
    pollFails = 0;
    if (s.ready) { dot.className = 'server-dot ok'; dot.textContent = s.status === 'running' ? `Testing ${s.done}/${s.total}` : 'Server ready'; }
    else { dot.className = 'server-dot loading'; dot.textContent = 'Loading cards…'; }
  } catch {
    if (++pollFails === 1) { setTimeout(pollServer, 1500); return; }   // look again soon before saying it is gone
    dot.className = 'server-dot down'; dot.textContent = 'Server offline';
  }
}

// ------------------------------------------------------------------ keyboard
// Alt+1..7 switch screens; "/" focuses the screen's search box; shortcuts never fire while typing.
function typing(e) {
  const t = e.target;
  return t && (t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName));
}
document.addEventListener('keydown', e => {
  if (gameMounted()) return;   // the table owns the keyboard during a game
  if (e.altKey && !e.ctrlKey && /^[1-7]$/.test(e.key)) {
    e.preventDefault();
    go('#/' + ORDER[+e.key - 1]);
    return;
  }
  // R9: Alt+Left, or Backspace when not typing, = Back (not while a dialog is open)
  if (((e.altKey && e.key === 'ArrowLeft' && !e.ctrlKey && !e.shiftKey) || (e.key === 'Backspace' && !e.altKey && !e.ctrlKey && !e.metaKey && !typing(e)))
      && !document.querySelector('dialog[open]')) {
    e.preventDefault();
    goBack();
    return;
  }
  if (e.key === '/' && !typing(e) && !e.ctrlKey && !e.metaKey) {
    const s = main.querySelector('input[type="search"]');
    if (s) { e.preventDefault(); s.focus(); }
  }
});

// ------------------------------------------------------------------ start
applyAppSettings();
countSession();
musicScene('menu');   // R6 audio: the table switches to battle music while it is open, and back
installCardPreview();
window.addEventListener('hashchange', route);
document.getElementById('skip').addEventListener('click', e => { e.preventDefault(); main.focus(); });
window.addEventListener('storage', e => { if (e.key === 'app.settings') applyAppSettings(); });
window.addEventListener('unhandledrejection', e => {
  const m = e.reason && e.reason.message;
  if (m) toast(m, 'bad');
});
if (!location.hash) history.replaceState(null, '', '#/home');
route();
pollServer();
setInterval(pollServer, 5000);
startUpdateNotices();
import('./common/tour.js').then(m => m.initTour()).catch(e => console.warn(e));   // R19 tutorial: the first-run tour question + "Take the tour" buttons (common/tour.js)

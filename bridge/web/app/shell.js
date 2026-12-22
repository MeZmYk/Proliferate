// Proliferate app shell: hash router, preferences applied to the page, server status, shortcuts. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api } from './common/api.js';
import { loadAppSettings, countSession } from './common/store.js';
import { installCardPreview, toast, esc, icon, dialog } from './common/ui.js';
import { startLeaveGuard, allowLeave } from './common/leaveguard.js';
import { gameMounted, unmountGame, gameState, mountGame, lastWs } from './common/game.js';
import { scene as musicScene } from './common/audio.js';   // R6 audio: menu music (starts after the first click/key)
import { startUpdateNotices, noticesRestart } from './common/updates.js';   // quiet notices: new cards from Forge, new app versions
import { markPlatform } from './common/platform.js';   // R21 android: <html class="android"> in the Android app
import { markFeatures } from './common/features.js';   // 2026-12-17: <html class="online-off"> in the public build (Coming soon)

const ROUTES = {
  home: () => import('./views/home.js'),
  play: () => import('./views/play.js'),
  online: () => import('./views/online.js'),   // R10: Play with friends (docs/MULTIPLAYER.md); no Alt+number shortcut
  decks: () => import('./views/library.js'),
  lab: () => import('./views/lab.js'),
  settings: () => import('./views/settings.js'),
  support: () => import('./views/support.js'),
  about: () => import('./views/about.js'),
  tournament: () => import('./views/tournament.js'),   // 0.3.2: AI tournaments; only from the quiet link under Test vs AI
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

// R24 final: a view module that failed to load (a busy or stalled loopback: "Failed to fetch dynamically imported
// module", e.g. play.js on a phone) stayed failed until a reload: the browser keeps a failed module's error for its URL.
// After the plain URL fails, up to 3 fresh URLs are tried (after 0.8 / 2 / 4 s); a module that came in through a fresh
// URL is kept for the next visits (its plain URL keeps failing). The plain import always goes first, so a normal
// navigation keeps its timing. Throws the last error (also when the user went elsewhere meanwhile).
const retriedViews = {};
async function loadView(name, token) {
  let last;
  try { return await ROUTES[name](); } catch (e) { console.warn(e); last = e; }
  if (retriedViews[name]) return retriedViews[name];
  if (await serverGone()) throw last;   // 2026-12-18 QA m2: no point waiting ~7 s for a server that has stopped
  for (const wait of [800, 2000, 4000]) {
    await new Promise(r => setTimeout(r, wait));
    if (token !== navToken) throw last;
    try { return (retriedViews[name] = await import(`./views/${name === 'decks' ? 'library' : name}.js?retry=${Date.now()}`)); } catch (e) { console.warn(e); last = e; }
  }
  throw last;
}

// 2026-12-18 QA m2: has the server stopped (not just busy)? A status call that fails without waiting for its 2.5 s
// limit (refused: nothing listens) means gone; a slow answer counts as busy. Not on the phone (its server is the app).
async function serverGone() {
  if (document.documentElement.classList.contains('android')) return false;
  const ctl = new AbortController();
  const timer = setTimeout(() => ctl.abort(), 2500);
  try {
    await fetch('/api/status', { cache: 'no-store', signal: ctl.signal });
    return false;
  } catch {
    if (ctl.signal.aborted) return false;
    dot.className = 'server-dot down'; dot.textContent = 'Server offline';
    return true;
  } finally { clearTimeout(timer); }
}

let reloadChecked = false;
async function route() {
  const from = appIdx;   // the depth of the screen we come from: tells Forward from Back below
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
    // 0.3.3 (hunt): so does the browser's Forward (it stayed on Home); Back from Home still goes on to the screen before
    const forward = !!history.state && history.state.appIdx > from;
    if (!reloadChecked || forward) {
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
    mod = await loadView(name, token);
  } catch (e) {
    console.error(e);
    if (token !== navToken) return;
    if (await serverGone()) {   // 2026-12-18 QA m2: "busy for a moment" and "Reload the app" were wrong: nothing answers any more
      if (token !== navToken) return;
      main.innerHTML = `<div class="view"><div class="notice bad" role="alert">${icon('warn')}<div><b>Proliferate's server has stopped.</b> Start Proliferate again: this window reconnects by itself.</div></div></div>`;
      return;
    }
    if (token !== navToken) return;
    // R24 final: a friendly state with Retry (the same screen again, fresh URLs) instead of a dead end until a reload
    main.innerHTML = `<div class="view"><div class="notice warn" role="alert">${icon('warn')}<div><b>Couldn't load this screen.</b> The app was busy for a moment; try again.<div class="row" style="margin-top:10px;gap:8px;flex-wrap:wrap"><button type="button" class="btn sm primary" id="viewRetry" data-retry>Retry</button><button type="button" class="btn sm" data-reload>Reload the app</button></div><div class="small dim" style="margin-top:8px">${esc(e && e.message || String(e))}</div></div></div></div>`;
    main.querySelector('[data-retry]').addEventListener('click', () => { if (token === navToken) route(); });
    main.querySelector('[data-reload]').addEventListener('click', () => { allowLeave(); location.reload(); });
    return;
  }
  if (token !== navToken) return;
  const fromNav = noteHistory();
  const view = document.createElement('div');
  view.className = 'view';
  view.dataset.route = name;   // R29 screens (m12): the phone's app bar names the screen that is shown (common/mobile.js)
  main.replaceChildren(view);
  main.scrollTop = 0;
  current = name;
  const titles = { home: 'Home', play: 'Play', online: 'Play with friends', decks: 'Deck Library', lab: 'Deck Lab', settings: 'Settings', support: 'Support', about: 'About & Help', tournament: 'Tournament' };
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
const PARENT = { lab: '#/decks', play: '#/home', online: '#/home', decks: '#/home', settings: '#/home', support: '#/home', about: '#/home', tournament: '#/lab?tab=test&pick=1' };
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
// R21 mscreens: the phone's "More" sheet (common/mobile.js) is part of the main menu too: its screens get no Back button
document.addEventListener('click', e => { const a = e.target instanceof Element && e.target.closest('.more-sheet a[href^="#"]'); if (a) navClicked = a.getAttribute('href'); }, true);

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
let wasOffline = false;   // 0.3.1: the server stopped while this window stayed open
async function pollServer() {
  try {
    const s = await api.status();
    pollFails = 0;
    // 0.3.1 (owner: a dead end saying "server has stopped"): it answers again (Proliferate was started again, or it
    // restarted): reload, so every screen reconnects to it
    if (wasOffline) { allowLeave(); noticesRestart(); location.reload(); return; }
    markPlatform(s.platform, s.os);   // R21 android: "android" hides the PC-only items (mobile.css)
    markFeatures(s);   // 2026-12-17: online play on / off (public build: Play with friends is "Coming soon")
    if (s.ready) { dot.className = 'server-dot ok'; dot.textContent = s.status === 'running' ? `Testing ${s.done}/${s.total}` : 'Server ready'; }
    else { dot.className = 'server-dot loading'; dot.textContent = 'Loading cards…'; }
  } catch {
    if (++pollFails === 1) { setTimeout(pollServer, 1500); return; }   // look again soon before saying it is gone
    dot.className = 'server-dot down'; dot.textContent = 'Server offline';
    wasOffline = true;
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
  // 2026-12-20 Mac app: Option+1 types "¡" on a Mac keyboard, so the digit comes from the key's code (Digit1..Digit7)
  const digit = /^[1-7]$/.test(e.key) ? e.key : (/^Digit([1-7])$/.exec(e.code || '') || [])[1];
  if (e.altKey && !e.ctrlKey && !e.metaKey && digit) {
    e.preventDefault();
    go('#/' + ORDER[+digit - 1]);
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

// 2026-12-18: the maker's mark. Seven quick clicks on the sidebar logo show who made Proliferate (NOTICE.md).
(() => {
  let clicks = 0, timer = 0, open = false;
  document.addEventListener('click', e => {
    if (!e.target.closest?.('.brand')) return;
    clicks++;
    clearTimeout(timer);
    timer = setTimeout(() => { clicks = 0; }, 2500);
    if (clicks < 7 || open) return;
    clicks = 0;
    open = true;
    dialog({
      title: 'Proliferate',
      body: `<p data-maker><b>Original Proliferate by Smiles.</b></p>
        <p class="dim">Grown from a single seed in December 2026, one counter at a time.</p>
        <p class="dim small">If you got this app from anywhere else, the original lives at github.com/cmiles7888/Proliferate.</p>`,
      buttons: [{ label: 'Nice', value: true, kind: 'primary' }],
    }).finally(() => { open = false; });
  });
})();
// 0.3.3 (lost data): the browser's storage is full or blocked (common/store.js): said, at most every five minutes
let saidFull = 0;
window.addEventListener('not-stored', e => {
  if (!/^stackwise\.(labDraft|lobby|recent)$/.test(e.detail) || Date.now() - saidFull < 300000) return;
  saidFull = Date.now();
  toast('The browser\'s storage is full, so lists you haven\'t saved are only kept until you close this window or Proliferate restarts. Save your deck to keep it.', 'bad', 15000);
});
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
// R33: tell the PC server the window is closing (not on the phone: its server is the app itself). It ends ~20 s later
// even with a game left open, so the files are free for an update; a reload calls /api/status again at once and cancels it.
window.addEventListener('pagehide', e => {
  if (e.persisted || document.documentElement.classList.contains('android')) return;
  try { navigator.sendBeacon('/api/app/closed', ''); } catch { /* the server may already be gone */ }
});
startUpdateNotices();
startLeaveGuard();
// 2026-12-18 QA m4: outside links (Ko-fi, GitHub, Scryfall, EDHREC, stores...) open in the default browser. They opened
// inside the app window's own browser profile, and a window left open that way also kept the server running after the
// app closed. The server opens only https links to the sites the app links to (TesterServer.outsideUrl); anything else,
// or a failure, falls back to the browser's own handling. Not on the phone (its own browser handles links).
export async function openExternal(url, target = '_blank', features = 'noopener') {
  let ok = false;
  if (!document.documentElement.classList.contains('android')) {
    try {
      const r = await fetch('/api/app/open-url', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ url }) });
      ok = !!(r.ok && (await r.json()).ok);
    } catch { /* fall back */ }
  }
  if (!ok) nativeOpen(url, target, features);
}
// window.open of an outside link (the Ko-fi / GitHub Sponsors buttons, views/home.js openDonate) goes the same way
const nativeOpen = window.open.bind(window);
window.open = (url, target, features) => {
  if (typeof url === 'string' && /^https:\/\//i.test(url) && !document.documentElement.classList.contains('android')) {
    openExternal(url, target || '_blank', features || 'noopener');
    return null;   // what window.open gives with "noopener" anyway
  }
  return nativeOpen(url, target, features);
};
document.addEventListener('click', e => {
  if (e.defaultPrevented || e.button !== 0 || e.ctrlKey || e.shiftKey || e.metaKey || e.altKey) return;
  if (document.documentElement.classList.contains('android')) return;
  const a = e.target instanceof Element ? e.target.closest('a[href]') : null;
  if (!a || a.hasAttribute('download') || !/^https:\/\//i.test(a.href)) return;
  e.preventDefault();
  openExternal(a.href, a.target || '_blank', 'noopener');
});
// R23 shell2: one failed fetch of these (a busy or stalled loopback) left a phone with no app bar, no "More" sheet and
// no tour for the whole session: try again a few times, each with a fresh URL (the browser keeps a failed module's error)
const lateModule = (path, run, n = 0) => import(n ? `${path}?retry=${n}` : path).then(
  m => { try { run(m); } catch (e) { console.warn(e); } },
  e => { console.warn(e); if (n < 4) setTimeout(() => lateModule(path, run, n + 1), 1500 * (n + 1)); });
lateModule('./common/tour.js', m => m.initTour());   // R19 tutorial: the first-run tour question + "Take the tour" buttons (common/tour.js)
lateModule('./common/whatsnew.js', m => m.initWhatsNew());   // 0.3.2: the one-time "What's new" after an update (common/whatsnew.js)
lateModule('./common/welcome.js', m => m.initWelcome());   // 2026-12-20: "New here? Watch a quick walkthrough" (common/welcome.js)
lateModule('./common/mobile.js', m => m.initMobile());   // R21 mscreens: phone tab bar "More" sheet, touch card previews (common/mobile.js)

/**
 * R21 android: the phone's Back button (MainActivity asks this first). Closes what is open (a dialog, the More sheet, a
 * table panel: the same as Esc), else goes back one screen (goBack). During a game Back never leaves the table (it has
 * its own Leave). False = nothing to do here: the app goes to the background.
 */
window.proliferateBack = () => {
  const esc = target => target.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', bubbles: true, cancelable: true }));
  // 0.3.3 (lost data): what Esc does, to the dialog on top: "cancel" first, so Import asks before a pasted list is thrown
  // away (it was closed at once), and a second Back answers that question. A key something else used (a card preview) stops there
  const dlg = [...document.querySelectorAll('dialog[open]')].pop();
  if (dlg) {
    if (esc(dlg) && dlg.open && dlg.dispatchEvent(new Event('cancel', { cancelable: true })) && dlg.open) dlg.close();
    return true;
  }
  const sheet = document.querySelector('.more-sheet.open, .m-sheet.open');
  if (sheet) { esc(document.activeElement || document.body); document.getElementById('navMore')?.click(); return true; }
  if (gameMounted()) { esc(document.activeElement || document.body); return true; }
  return goBack();
};

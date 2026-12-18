// Proliferate: phone / touch behaviour of the app shell (R21 mscreens). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Layout lives in mobile.css (scoped to html.mobile / .phone / .tablet / .touch from common/device.js); this module adds
// what CSS cannot do, and does nothing visible on a desktop with a mouse:
//   - the bottom tab bar's "More" button: a sheet with Settings, Support, About & Help and the server status;
//   - card previews by touch: a tap on a card name (or a long-press on anything with data-card) shows the card in the
//     middle of the screen, a tap anywhere closes it (the mouse hover preview in ui.js never fires for a finger);
//   - longPress(el, fn): a 500 ms press with a finger = the right-click / context-menu action (deck tiles use it).
import { device, onDeviceChange } from './device.js';
import { cardImage } from './images.js';

const $ = s => document.querySelector(s);

// ------------------------------------------------------------------ long-press
/**
 * Calls fn(event) when a finger rests ~500 ms on el without moving (the touch twin of a right-click). The click that
 * follows the lift is swallowed, so the element's normal tap action does not run as well. Returns an off() function.
 */
export function longPress(el, fn, ms = 500) {
  let timer = 0, x = 0, y = 0, fired = false;
  const clear = () => { clearTimeout(timer); timer = 0; };
  const down = e => {
    if (e.pointerType !== 'touch' && e.pointerType !== 'pen') return;
    fired = false; x = e.clientX; y = e.clientY;
    clear();
    timer = setTimeout(() => { timer = 0; fired = true; setTimeout(() => { fired = false; }, 3000); try { navigator.vibrate && navigator.vibrate(12); } catch { /* not allowed */ } fn(e); }, ms);
  };
  const move = e => { if (timer && Math.hypot(e.clientX - x, e.clientY - y) > 10) clear(); };
  const click = e => { if (fired) { fired = false; e.preventDefault(); e.stopPropagation(); } };
  // the browser's own long-press menu (copy image, select text) would open on top of ours
  const ctx = e => { if (fired || timer) e.preventDefault(); };
  el.addEventListener('pointerdown', down);
  el.addEventListener('pointermove', move, { passive: true });
  el.addEventListener('pointerup', clear);
  el.addEventListener('pointercancel', clear);
  el.addEventListener('click', click, true);
  el.addEventListener('contextmenu', ctx);
  return () => {
    clear();
    el.removeEventListener('pointerdown', down); el.removeEventListener('pointermove', move);
    el.removeEventListener('pointerup', clear); el.removeEventListener('pointercancel', clear);
    el.removeEventListener('click', click, true); el.removeEventListener('contextmenu', ctx);
  };
}

// ------------------------------------------------------------------ "More" sheet (phones: the bottom tab bar's last tab)
let sheet = null;
function buildSheet() {
  sheet = document.createElement('div');
  sheet.className = 'more-sheet';
  sheet.id = 'moreSheet';
  sheet.setAttribute('role', 'dialog');
  sheet.setAttribute('aria-modal', 'true');
  sheet.setAttribute('aria-label', 'More');
  sheet.setAttribute('data-no-back', '');
  sheet.innerHTML = '<div class="more-scrim" data-close></div><div class="more-panel"><div class="more-grip" aria-hidden="true"></div><nav class="more-links" aria-label="More screens"></nav><div class="more-foot"></div></div>';
  const links = sheet.querySelector('.more-links');
  for (const r of ['settings', 'support', 'about']) {
    const a = $(`.nav a.nav-item[data-route="${r}"]`);
    if (!a) continue;
    const c = a.cloneNode(true);
    c.classList.add('more-item');
    c.querySelector('.label-short')?.remove();
    links.append(c);
  }
  sheet.addEventListener('click', e => {
    if (e.target.closest('[data-close]') || e.target.closest('a[href^="#"]')) closeMore();
  });
  sheet.inert = true;   // closed: out of the tab order and hidden from screen readers
  document.body.append(sheet);
}
function syncSheet() {
  if (!sheet) return;
  const cur = (location.hash.replace(/^#\/?/, '').split(/[?/]/)[0] || 'home').toLowerCase();
  sheet.querySelectorAll('a.more-item').forEach(a => { if (a.dataset.route === cur) a.setAttribute('aria-current', 'page'); else a.removeAttribute('aria-current'); });
  const dot = $('#serverDot');
  sheet.querySelector('.more-foot').innerHTML = `<span class="${dot ? dot.className : 'server-dot'}">${dot ? dot.textContent : ''}</span><span class="tiny dim">Unofficial fan project</span>`;
}
export function openMore() {
  if (!sheet) buildSheet();
  syncSheet();
  sheet.classList.add('open');
  sheet.inert = false;
  document.documentElement.classList.add('more-open');
  $('#navMore')?.setAttribute('aria-expanded', 'true');
  const first = sheet.querySelector('a.more-item');
  if (first) try { first.focus({ preventScroll: true }); } catch { /* ignore */ }
}
export function closeMore() {
  if (!sheet || !sheet.classList.contains('open')) return;
  sheet.classList.remove('open');
  sheet.inert = true;
  document.documentElement.classList.remove('more-open');
  const b = $('#navMore');
  if (b) b.setAttribute('aria-expanded', 'false');
}
function moreCurrent() {   // the More tab looks selected while one of its screens is open
  const cur = (location.hash.replace(/^#\/?/, '').split(/[?/]/)[0] || 'home').toLowerCase();
  $('#navMore')?.classList.toggle('current', ['settings', 'support', 'about'].includes(cur));
}

// ------------------------------------------------------------------ card preview by touch
let pv = null;
function showCard(t) {
  const name = t.dataset.card;
  if (!name) return;
  hideCard();
  pv = document.createElement('div');
  pv.className = 'touch-preview';
  pv.setAttribute('role', 'dialog');
  pv.setAttribute('aria-label', name);
  pv.setAttribute('data-no-back', '');
  pv.append(cardImage({ name, set: t.dataset.set, art: t.dataset.art }, { width: 300, noPreview: true }));
  const hint = document.createElement('div');
  hint.className = 'touch-preview-hint';
  hint.textContent = 'Tap anywhere to close';
  pv.append(hint);
  document.body.append(pv);
  requestAnimationFrame(() => pv && pv.classList.add('on'));
}
function hideCard() { if (pv) { pv.remove(); pv = null; } }

function installTouchPreview() {
  let timer = 0, x0 = 0, y0 = 0, swallow = false;
  // a tap on a plain card name (not a button or a link): show the card
  document.addEventListener('click', e => {
    if (swallow) { swallow = false; e.preventDefault(); e.stopPropagation(); return; }   // the lift after a long-press
    if (pv) { e.preventDefault(); e.stopPropagation(); hideCard(); return; }
    if (!device.touch || !(e.target instanceof Element)) return;
    const t = e.target.closest('[data-card]');
    if (!t || t.dataset.nopreview != null || t.closest('#tableLayer')) return;
    const control = t.closest('button, a, input, select, textarea, label, [role="button"], [role="option"], [role="tab"]');
    // R29 screens: a control marked data-tap-preview (a Sample hand card while it is not being put on the bottom) has no
    // tap action of its own: a tap shows the card
    if (control && !control.classList.contains('card-name') && control.dataset.tapPreview == null) return;   // a control: its own tap action; long-press shows the card
    e.preventDefault();
    e.stopPropagation();
    showCard(t);
  }, true);
  // a long-press on any card (also card buttons, optimizer rows): show the card; the tap that ends it does nothing else
  const stop = () => { clearTimeout(timer); timer = 0; };
  document.addEventListener('pointerdown', e => {
    stop();
    swallow = false;   // a long-press the browser ended without a click
    if (e.pointerType !== 'touch' || !(e.target instanceof Element)) return;
    const t = e.target.closest('[data-card]');
    if (!t || t.dataset.nopreview != null || t.closest('#tableLayer') || t.closest('.dtile')) return;
    x0 = e.clientX; y0 = e.clientY; swallow = false;
    timer = setTimeout(() => { timer = 0; swallow = true; showCard(t); }, 450);
  }, true);
  document.addEventListener('pointermove', e => { if (timer && Math.hypot(e.clientX - x0, e.clientY - y0) > 10) stop(); }, { capture: true, passive: true });
  document.addEventListener('pointerup', stop, true);
  document.addEventListener('pointercancel', stop, true);
  document.addEventListener('contextmenu', e => { if (timer || swallow || pv) e.preventDefault(); }, true);
  window.addEventListener('hashchange', hideCard);
  window.addEventListener('keydown', e => { if (e.key === 'Escape' && pv) { e.preventDefault(); hideCard(); } }, true);
}

// ------------------------------------------------------------------ Deck Lab on a phone: the list folds away
// The Lab stacks the deck list above the analysis on a phone; a 100-line list would push Overview, Real curve, Optimize,
// Sample hand and Test vs AI a long way down. The list panel folds to its status line (card count, commander, problems
// stay visible) with an "Edit list" button; an empty Lab (a new deck) starts open. Desktop and tablet: unchanged.
function foldLab(root) {
  const left = root.querySelector('.lab > .panel.left');
  if (!left || left.dataset.fold) return;
  left.dataset.fold = '1';
  const title = left.querySelector('.panel-title');
  if (!title) return;
  const b = document.createElement('button');
  b.type = 'button';
  b.className = 'btn sm m-fold';
  title.append(b);
  const ta = left.querySelector('textarea');
  const set = open => {
    left.classList.toggle('m-folded', !open);
    b.textContent = open ? 'Done' : 'Edit list';
    b.setAttribute('aria-expanded', String(open));
  };
  set(!(ta && ta.value.trim()));
  b.addEventListener('click', () => {
    const open = left.classList.contains('m-folded');
    set(open);
    if (open && ta && ta.offsetParent) ta.focus({ preventScroll: true });   // R29 screens: the card rows open without the keyboard
    if (open) requestAnimationFrame(() => left.scrollIntoView({ block: 'start', behavior: 'smooth' }));   // R29 screens: the list, not the header, fills the screen
    else if (!open) { ta && ta.blur(); left.scrollIntoView({ block: 'start', behavior: 'smooth' }); }
  });
}
function watchLab() {
  const main = document.getElementById('main');
  if (!main) return;
  const look = () => { if (device.phone) { foldLab(main); dressFolds(main); } };
  new MutationObserver(look).observe(main, { childList: true, subtree: true });
  look();
}

// ------------------------------------------------------------------ R29 screens: folds on a phone
// A section marked data-m-fold (Settings panels, Test vs AI result tables, "How it works") folds to its heading on a
// phone: the heading becomes a button, a tap opens or closes the section. Nothing changes on other layouts.
function dressFolds(root) {
  root.querySelectorAll('[data-m-fold]:not([data-m-dressed])').forEach(sec => {
    const head = sec.firstElementChild;
    if (!head) return;
    sec.dataset.mDressed = '1';
    head.classList.add('m-fold-h');
    head.setAttribute('role', 'button');
    head.tabIndex = 0;
    head.setAttribute('aria-expanded', String(sec.classList.contains('m-open')));
  });
}
function foldClicks() {
  const toggle = (e, head) => {
    const sec = head.parentElement;
    const open = !sec.classList.contains('m-open');
    sec.classList.toggle('m-open', open);
    head.setAttribute('aria-expanded', String(open));
    if (open) requestAnimationFrame(() => { const r = head.getBoundingClientRect(); if (r.top < 60) head.scrollIntoView({ block: 'start', behavior: 'smooth' }); });
  };
  document.addEventListener('click', e => {
    if (!device.phone || !(e.target instanceof Element)) return;
    const head = e.target.closest('[data-m-fold] > .m-fold-h');
    if (!head) return;
    const ctl = e.target.closest('button, a, input, select, label, summary');
    if (ctl && ctl !== head && head.contains(ctl)) return;   // a control inside the heading keeps its own action
    toggle(e, head);
  });
  document.addEventListener('keydown', e => {
    if (!device.phone || (e.key !== 'Enter' && e.key !== ' ') || !(e.target instanceof Element) || !e.target.matches('[data-m-fold] > .m-fold-h')) return;
    e.preventDefault();
    toggle(e, e.target);
  });
}

// ------------------------------------------------------------------ hook for the phone app (R21 arch): a shared deck list
/**
 * The Android app calls this when a deck list is shared to Proliferate (share sheet, "open with" on a .txt/.dck file):
 * window.proliferateImportText(text, name?) opens the Deck Library's import dialog with the list filled in. Nothing is
 * saved until the player presses Save or Open in Deck Lab. Also usable from any WebView host.
 */
export function importText(text, name = '') {
  if (typeof text !== 'string' || !text.trim()) return false;
  try { sessionStorage.setItem('app.sharedImport', JSON.stringify({ text: text.slice(0, 200000), name: String(name || '') })); } catch { return false; }
  const to = '#/decks?new=1';
  if (location.hash === to) { location.hash = '#/home'; setTimeout(() => { location.hash = to; }, 0); } else location.hash = to;
  return true;
}

// ------------------------------------------------------------------ R22 mobileux: a native-style top app bar (phones, upright)
// One bar above every screen: Back (when the screen was drilled into: the shell's own Back button is used, so the
// history rules stay in shell.js), the screen's name, and a thin progress line while a screen loads. The page's own
// eyebrow / big heading / Back button are hidden on a phone (mobile.css), so nothing is said twice.
const TITLES = { home: '', play: 'Play', online: 'Play with friends', decks: 'Deck Library', lab: 'Deck Lab', settings: 'Settings', support: 'Support', about: 'About & Help' };
let bar = null, loadTimer = 0;
const routeName = () => (location.hash.replace(/^#\/?/, '').split(/[?/]/)[0] || 'home').toLowerCase();
function buildBar() {
  bar = document.createElement('header');
  bar.className = 'm-appbar';
  bar.innerHTML = '<button type="button" class="m-back" aria-label="Back" hidden><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M15 5l-7 7 7 7" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/></svg></button>'
    + '<div class="m-title" role="heading" aria-level="1"></div><div class="m-bar-acts"></div><div class="m-progress" aria-hidden="true"></div>';
  bar.querySelector('.m-back').addEventListener('click', () => {
    const b = document.querySelector('#main .back-btn');
    if (b) b.click(); else history.back();
  });
  const main = document.getElementById('main');
  main.parentNode.insertBefore(bar, main);
}
function syncBar() {
  if (!bar) return;
  // R29 screens (m12): the bar names the screen that is SHOWN (shell.js marks each view with its route); after a slow
  // reload a tap on another screen named that screen over the old one's content until the new one had loaded
  const shown = document.querySelector('#main > .view[data-route]');
  const cur = shown ? shown.dataset.route : routeName();
  const root = document.documentElement;
  root.dataset.route = TITLES[cur] !== undefined ? cur : 'home';
  const testOnly = cur === 'lab' && (shown ? shown.classList.contains('lab-testonly') : /[?&]pick=1/.test(location.hash));
  const t = bar.querySelector('.m-title');
  const back = bar.querySelector('.m-back'), hasBack = !!document.querySelector('#main .back-btn');
  if (back.hidden === hasBack) back.hidden = !hasBack;
  const key = root.dataset.route + (testOnly ? ':t' : '');
  if (t.dataset.key === key) return;
  t.dataset.key = key;
  if (root.dataset.route === 'home') t.innerHTML = '<img class="m-brand" src="assets/brand/proliferate-bloom-symbol-color.svg" alt=""><img class="m-word" src="assets/brand/proliferate-bloom-wordmark-gold.svg" alt="Proliferate">';
  else t.textContent = testOnly ? 'Test vs AI' : TITLES[cur];
}
function routeLoading(on) {
  clearTimeout(loadTimer);
  document.documentElement.classList.toggle('m-loading', on);
  if (on) loadTimer = setTimeout(() => routeLoading(false), 12000);   // never spins forever
}

// ------------------------------------------------------------------ R22 mobileux: dialogs on a phone
// Every dialog (common/ui.js) gets a close button in the same place (top right), like a native sheet. A dialog with a
// text box or a wide one (import a list, share) becomes a full-screen page; a short question stays a bottom sheet. The
// close button sends the same "cancel" as Esc, so a dialog that asks before throwing away a pasted list still asks.
function dressDialog(d) {
  if (!(d instanceof HTMLDialogElement) || !d.classList.contains('modal') || d.dataset.mdress) return;
  d.dataset.mdress = '1';
  if (device.phone && (d.classList.contains('wide') || d.querySelector('textarea'))) d.classList.add('m-full');
  const x = document.createElement('button');
  x.type = 'button';
  x.className = 'm-x';
  x.setAttribute('aria-label', 'Close');
  x.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"/></svg>';
  x.addEventListener('click', () => {
    const ev = new Event('cancel', { cancelable: true });
    if (d.dispatchEvent(ev)) d.close();
  });
  (d.querySelector('form') || d).prepend(x);
}

// ------------------------------------------------------------------ R22 mobileux: the keyboard never hides the field you type in
// The Android app resizes the page for the keyboard (adjustResize); the field that has the focus is then brought into
// view (a dialog's text box, the Lab's list, a search box low on the screen). --m-vvh follows the visible height, so a
// full-screen dialog ends right above the keyboard even where the page itself is not resized.
function keyboardAware() {
  const vv = window.visualViewport;
  const root = document.documentElement;
  const setH = () => root.style.setProperty('--m-vvh', Math.round(vv ? vv.height : innerHeight) + 'px');
  setH();
  // R23 shell: with adjustResize (and the edge-to-edge inset listener) Android shrinks the whole window for the keyboard,
  // so innerHeight shrinks with the visual viewport and "vv < 80% of innerHeight" never fired. Compare with the tallest
  // height seen at this width instead (a rotation changes the width and starts over).
  let fullW = innerWidth, fullH = innerHeight;
  const kbd = () => {
    if (innerWidth !== fullW) { fullW = innerWidth; fullH = 0; }
    const h = vv ? vv.height : innerHeight;
    const a = document.activeElement;
    const typing = !!(a && /^(INPUT|TEXTAREA|SELECT)$/.test(a.tagName) && !/^(checkbox|radio|range|button|submit|file|color)$/i.test(a.type || ''));
    if (!typing) fullH = Math.max(fullH, innerHeight, h);   // only a height without the keyboard counts as "full"
    else fullH = Math.max(fullH, Math.round(h * 1.05));
    root.classList.toggle('m-kbd', !!(device.touch && typing && h < fullH * 0.8));
  };
  window.addEventListener('resize', kbd, { passive: true });
  if (vv) vv.addEventListener('resize', () => {
    setH();
    kbd();
    const a = document.activeElement;
    if (device.phone && a && /^(INPUT|TEXTAREA)$/.test(a.tagName)) setTimeout(() => reveal(a), 60);
  });
  document.addEventListener('focusin', e => {
    const a = e.target;
    if (!device.phone || !device.touch || !(a instanceof Element) || !/^(INPUT|TEXTAREA)$/.test(a.tagName)) return;
    setTimeout(() => reveal(a), 350);   // after the keyboard has opened
  });
  document.addEventListener('focusout', () => setTimeout(() => {
    const a = document.activeElement;
    if (!a || !/^(INPUT|TEXTAREA|SELECT)$/.test(a.tagName)) root.classList.remove('m-kbd');
  }, 100));
}
function reveal(a) {
  if (!a.isConnected || document.activeElement !== a) return;
  const vv = window.visualViewport;
  const top = vv ? vv.offsetTop : 0, h = vv ? vv.height : innerHeight;
  const r = a.getBoundingClientRect();
  // a tall text box only needs its top part (where the caret starts) on screen
  const need = Math.min(r.height, h * 0.45);
  if (r.top < top + 56 || r.top + need > top + h - 8) a.scrollIntoView({ block: r.height > h * 0.5 ? 'start' : 'center', behavior: 'auto' });
}

// ------------------------------------------------------------------ R22 mobileux: Deck Lab tabs on a phone
// The tab strip scrolls sideways and sticks under the app bar: the chosen tab slides fully into view, and a tab picked
// while the strip is stuck opens its content at the top (not halfway down the new tab).
function labTabs() {
  document.addEventListener('click', e => {
    const b = device.phone && e.target instanceof Element && e.target.closest('.lab .tabs [role="tab"]');
    if (!b) return;
    const strip = b.parentElement, main = document.getElementById('main');
    const stuck = main && strip.getBoundingClientRect().top <= main.getBoundingClientRect().top + 1;
    requestAnimationFrame(() => {
      try { b.scrollIntoView({ block: 'nearest', inline: 'center', behavior: 'smooth' }); } catch { /* old engine */ }
      if (stuck && main) main.scrollTop += strip.getBoundingClientRect().top - main.getBoundingClientRect().top;
    });
  });
}

// ------------------------------------------------------------------ R23 shell: the server's state on a phone
// The desktop shows "Server offline" in the side menu's footer; on a phone that line is inside the More sheet, so a screen
// that could not load just said "Can't reach the Proliferate server" with nothing else to go on. The app bar now shows a
// small "Offline" chip while the server is gone (html.m-offline), and when it answers again a screen that is showing its
// "Try again" button loads again by itself.
function serverWatch() {
  const dot = document.getElementById('serverDot');
  if (!dot) return;
  let down = false;
  const chip = document.createElement('span');
  chip.className = 'm-offline-chip';
  chip.setAttribute('role', 'status');
  chip.textContent = 'Offline';
  bar?.querySelector('.m-bar-acts')?.append(chip);
  const look = () => {
    const now = dot.classList.contains('down');
    document.documentElement.classList.toggle('m-offline', now);
    if (down && !now && device.mobile) document.querySelector('#main #libRetry, #main #olRetry, #main #playRetry')?.click();
    down = now;
  };
  new MutationObserver(look).observe(dot, { attributes: true, attributeFilter: ['class'] });
  look();
}

// ------------------------------------------------------------------ start
export function initMobile() {
  labTabs();
  // R22 mobileux: app bar, route loading line, dialog dress-up, keyboard
  buildBar();
  syncBar();
  window.addEventListener('hashchange', () => { syncBar(); routeLoading(true); });
  const mainEl = document.getElementById('main');
  if (mainEl) new MutationObserver(() => { routeLoading(false); syncBar(); }).observe(mainEl, { childList: true });
  if (mainEl) new MutationObserver(() => syncBar()).observe(mainEl, { childList: true, subtree: true, attributes: false });
  new MutationObserver(ms => { for (const m of ms) for (const n of m.addedNodes) if (n instanceof HTMLDialogElement) dressDialog(n); }).observe(document.body, { childList: true });
  keyboardAware();
  const more = $('#navMore');
  if (more) more.addEventListener('click', () => { if (sheet && sheet.classList.contains('open')) closeMore(); else openMore(); });
  window.addEventListener('hashchange', () => { closeMore(); moreCurrent(); });
  window.addEventListener('keydown', e => { if (e.key === 'Escape' && sheet && sheet.classList.contains('open')) { e.preventDefault(); e.stopPropagation(); closeMore(); more?.focus(); } }, true);
  onDeviceChange(() => { if (!device.phone) closeMore(); });
  moreCurrent();
  serverWatch();
  installTouchPreview();
  watchLab();
  foldClicks();   // R29 screens
  window.proliferateImportText = importText;
}

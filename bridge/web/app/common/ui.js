// Proliferate: small UI helpers (DOM, icons, toasts, dialogs, pips, hover preview). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { cardImage } from './images.js';

export const $ = (sel, root = document) => root.querySelector(sel);
export const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];
export const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
/** Round 6: user-visible text starts with a capital (only the first letter changes; card names inside stay as they are). */
export const capFirst = s => { const t = String(s ?? ''); const i = t.search(/\S/); return i >= 0 && /[a-z]/.test(t[i]) ? t.slice(0, i) + t[i].toUpperCase() + t.slice(i + 1) : t; };

/** Build an element from an HTML string (first element). */
export function h(html) {
  const t = document.createElement('template');
  t.innerHTML = html.trim();
  return t.content.firstElementChild;
}

/** An icon from assets/icons.svg. */
export const icon = (name, cls = '') => `<svg class="ico ${cls}" aria-hidden="true"><use href="assets/icons.svg#${name}"></use></svg>`;
// R8: two small glyphs the sprite doesn't have (rename, tile menu); same 24-unit stroke style as assets/icons.svg
const INLINE = {
  pencil: '<path d="M4 20h4L19 9a2.8 2.8 0 0 0-4-4L4 16v4z"/><path d="M13.5 6.5l4 4"/>',
  cards: '<rect x="4" y="3" width="7" height="8" rx="1"/><rect x="13" y="3" width="7" height="8" rx="1"/><rect x="4" y="13" width="7" height="8" rx="1"/><rect x="13" y="13" width="7" height="8" rx="1"/>',
  more: '<circle cx="5" cy="12" r="1.7"/><circle cx="12" cy="12" r="1.7"/><circle cx="19" cy="12" r="1.7"/>',
};
export const glyph = (name, cls = '') =>
  `<svg class="ico ${cls}" viewBox="0 0 24 24" fill="${name === 'more' ? 'currentColor' : 'none'}" stroke="${name === 'more' ? 'none' : 'currentColor'}" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${INLINE[name]}</svg>`;

/** Run at most once per ms (first call at once, the last call always lands). */
export function throttle(fn, ms) {
  let last = 0, t = 0;
  return (...a) => {
    const wait = last + ms - Date.now();
    clearTimeout(t);
    if (wait <= 0) { last = Date.now(); fn(...a); } else t = setTimeout(() => { last = Date.now(); fn(...a); }, wait);
  };
}

export function debounce(fn, ms) {
  let t;
  return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); };
}

/** Mana pips for a color string ("WUB") or array (["W","U"]); empty = colorless. Always letter + color. */
export function pips(colors, size = '') {
  const list = (Array.isArray(colors) ? colors : String(colors || '').split('')).map(c => c.toUpperCase()).filter(c => 'WUBRGC'.includes(c));
  const names = { W: 'white', U: 'blue', B: 'black', R: 'red', G: 'green', C: 'colourless' };   // R14 final: British spelling, as across the app
  const use = list.length ? list : ['C'];
  return `<span class="pips" role="img" aria-label="${use.map(c => names[c]).join(', ')}">${use.map(c => `<span class="pip ${c} ${size}" aria-hidden="true">${c}</span>`).join('')}</span>`;
}

/** Two gradient colors for a color identity (deck card art fallback). */
export function identityGradient(colors) {
  const map = { W: '#cfc3a0', U: '#3f78b5', B: '#5b4b63', R: '#b9533f', G: '#3d8a5c', C: '#6d7488' };
  const list = String(colors || '').split('').filter(c => map[c]);
  if (!list.length) return '--c1:#2c3a6b;--c2:#16142e';
  const a = map[list[0]], b = map[list[1] || list[0]];
  return `--c1:${a};--c2:${b}`;
}

// ------------------------------------------------------------------ toasts + live region
export function announce(text) {
  const live = document.getElementById('live');
  if (live) { live.textContent = ''; setTimeout(() => { live.textContent = text; }, 30); }
}

/**
 * A short message bottom right. action = {label, run}: a button in the toast (R8: "Undo" after a delete); such a
 * toast stays longer (at least 15 s, paused while hovered or focused), is not hidden from screen readers and closes when its button is used.
 */
export function toast(text, kind = '', ms = 4200, action = null) {
  const box = document.getElementById('toasts');
  if (!box) return;
  const ic = kind === 'bad' ? 'warn' : kind === 'good' ? 'check' : 'info';
  // QA R2-16: announced once, through the #live region; the toast itself is not a second live region
  const t = h(`<div class="toast ${kind}" ${action ? 'role="group" aria-label="Notice"' : 'aria-hidden="true"'}>${icon(ic)}<span></span></div>`);
  text = capFirst(text);
  t.querySelector('span').textContent = text;
  const close = () => { if (!t.isConnected || t.classList.contains('out')) return; t.classList.add('out'); setTimeout(() => t.remove(), 300); };
  let timer = 0;
  if (action) {
    ms = Math.max(ms, 15000);
    const b = h(`<button type="button" class="btn sm toast-action"></button>`);
    b.textContent = action.label;
    b.onclick = async () => { b.disabled = true; close(); try { await action.run(); } catch (e) { toast(e.message, 'bad'); } };
    t.appendChild(b);
  }
  box.appendChild(t);
  announce(action ? `${text} (${action.label} button in the notice)` : text);
  timer = setTimeout(close, ms);
  if (action) {   // a toast with a button waits while the pointer or the keyboard is on it
    const hold = () => clearTimeout(timer);
    const resume = () => { clearTimeout(timer); timer = setTimeout(close, 5000); };
    t.addEventListener('pointerenter', hold);
    t.addEventListener('pointerleave', resume);
    t.addEventListener('focusin', hold);
    t.addEventListener('focusout', resume);
  }
  return { close };
}

// ------------------------------------------------------------------ dialogs (native <dialog>, focus handled by the browser)
/**
 * Open a dialog. body: HTML string. buttons: [{label, value, kind}] (kind: 'primary'|'danger'|'').
 * Resolves with the clicked value (or null on Esc). The first input, if any, is focused; Enter = primary.
 */
export function dialog({ title, body = '', buttons = [{ label: 'OK', value: true, kind: 'primary' }], wide = false, onOpen }) {
  return new Promise(resolve => {
    const d = h(`<dialog class="modal ${wide ? 'wide' : ''}" aria-labelledby="dlg-title">
      <form method="dialog">
        <div class="m-body"><h2 id="dlg-title"></h2><div class="m-content">${body}</div></div>
        <div class="m-foot">${buttons.map((b, i) => `<button class="btn ${b.kind || ''}" value="${i}" ${b.kind === 'primary' ? 'data-primary' : ''}>${esc(b.label)}</button>`).join('')}</div>
      </form></dialog>`);
    d.querySelector('#dlg-title').textContent = title;
    document.body.appendChild(d);
    let result = null;
    d.querySelector('form').addEventListener('submit', e => {
      const i = e.submitter ? +e.submitter.value : buttons.findIndex(b => b.kind === 'primary');
      result = i >= 0 ? { value: buttons[i].value, dialog: d } : null;
    });
    // Enter in a one-line field means the primary action (the browser's default would be the first button, Cancel)
    d.addEventListener('keydown', e => {
      if (e.key === 'Enter' && e.target.tagName === 'INPUT') {
        e.preventDefault();
        const p = d.querySelector('[data-primary]');
        if (p) p.click();
      }
    });
    d.addEventListener('close', () => { resolve(result); setTimeout(() => d.remove(), 50); });
    d.showModal();
    const inp = d.querySelector('input, textarea, select');
    // R21 mscreens: on a phone, focusing a field opens the keyboard over a paste box: not for dialogs with a big text box
    const touchPaste = document.documentElement.classList.contains('touch') && d.querySelector('textarea');
    if (inp && !touchPaste) { inp.focus(); if (inp.select) inp.select(); }
    else if (touchPaste) { d.tabIndex = -1; d.focus(); }   // showModal() itself focuses the first field
    onOpen && onOpen(d);
  });
}

export async function confirmDialog(title, text, okLabel = 'OK', kind = 'primary', noLabel = 'Cancel') {
  const r = await dialog({ title, body: `<p>${esc(text)}</p>`, buttons: [{ label: noLabel, value: false }, { label: okLabel, value: true, kind }] });
  return !!(r && r.value);
}

export async function promptDialog(title, label, value = '', okLabel = 'OK', hint = '') {
  const r = await dialog({
    title,
    body: `<label class="field">${esc(label)}<input type="text" name="v" value="${esc(value)}" autocomplete="off" spellcheck="false"></label>${hint ? `<p class="small dim" style="margin-top:10px">${esc(hint)}</p>` : ''}`,
    buttons: [{ label: 'Cancel', value: false }, { label: okLabel, value: true, kind: 'primary' }],
  });
  if (!r || !r.value) return null;
  return r.dialog.querySelector('input').value.trim();
}

// ------------------------------------------------------------------ card name hover preview
// Any element with data-card="<name>" (and optional data-set / data-art) shows a floating card on hover or focus.
let previewEl = null, previewFor = null, previewTimer = 0;

function placePreview(x, y) {
  const r = previewEl.getBoundingClientRect();
  const w = r.width || 250, hgt = r.height || 349, pad = 18;
  let left = x + pad, top = y - hgt / 2;
  if (left + w > innerWidth - 10) left = x - w - pad;
  top = Math.max(10, Math.min(innerHeight - hgt - 10, top));
  previewEl.style.left = left + 'px';
  previewEl.style.top = top + 'px';
}

function showPreview(target, x, y) {
  const name = target.dataset.card;
  if (!name) return;
  if (!previewEl) {
    previewEl = h('<div class="preview" aria-hidden="true"></div>');
    document.body.appendChild(previewEl);
  }
  if (previewFor !== target) {
    previewEl.innerHTML = '';
    previewEl.appendChild(cardImage({ name, set: target.dataset.set, art: target.dataset.art }, { width: 250 }));
    previewFor = target;
  }
  placePreview(x, y);
  previewEl.classList.add('on');
}
function hidePreview() {
  clearTimeout(previewTimer);
  if (previewEl) previewEl.classList.remove('on');
  previewFor = null;
}

export function installCardPreview() {
  // R21 mscreens: a finger gets the touch preview of common/mobile.js (tap a card name, long-press a card) instead
  let touchAt = 0;
  document.addEventListener('pointerdown', e => { if (e.pointerType === 'touch') touchAt = Date.now(); }, true);
  document.addEventListener('pointerover', e => {
    if (e.pointerType === 'touch') return;
    const t = e.target.closest && e.target.closest('[data-card]');
    if (!t || t.dataset.nopreview != null) return;
    clearTimeout(previewTimer);
    const { clientX, clientY } = e;
    previewTimer = setTimeout(() => showPreview(t, clientX, clientY), 180);
  });
  document.addEventListener('pointermove', e => {
    if (previewFor && previewEl && previewEl.classList.contains('on')) placePreview(e.clientX, e.clientY);
  }, { passive: true });
  document.addEventListener('pointerout', e => {
    const t = e.target.closest && e.target.closest('[data-card]');
    if (t && !t.contains(e.relatedTarget)) hidePreview();
  });
  document.addEventListener('focusin', e => {
    if (Date.now() - touchAt < 800) return;   // R21 mscreens: focus that a tap moved (not the keyboard)
    const t = e.target.closest && e.target.closest('[data-card]');
    if (t && t.dataset.nopreview == null) { const r = t.getBoundingClientRect(); showPreview(t, r.right, r.top + r.height / 2); }
  });
  document.addEventListener('focusout', hidePreview);
  window.addEventListener('scroll', hidePreview, true);
  window.addEventListener('hashchange', hidePreview);
}

/** A hoverable card name (focusable, shows the preview). */
export const cardName = (name, extra = '') =>
  `<span class="card-name" tabindex="0" data-card="${esc(name)}" ${extra}>${esc(name)}</span>`;

// ------------------------------------------------------------------ misc
export function timeAgo(ms) {
  const s = Math.round((Date.now() - ms) / 1000);
  if (s < 60) return 'just now';
  if (s < 3600) return `${Math.round(s / 60)} min ago`;
  if (s < 86400) return `${Math.round(s / 3600)} h ago`;
  return `${Math.round(s / 86400)} d ago`;
}

/** Deck display name from a file name ("firesong-v6b.txt" -> "firesong-v6b"). */
/** Deck files only (my-decks may also hold notes and tool output such as "x.txt.sf.json"). 0.3.3: by the ending alone: a
 *  deck called "x.json.y" saved but was hidden. */
export const isDeckFile = f => /\.(txt|dck|dec)$/i.test(f);

export const deckTitle = file => String(file || '').replace(/\.(txt|dck|dec)$/i, '');

/** Error to a notice box. */
export const errorNotice = (e, extra = '') =>
  `<div class="notice ${e && e.kind === 'missing' ? 'warn' : 'bad'}" role="alert">${icon('warn')}<div>${esc(capFirst(e && e.message || e))}${extra}</div></div>`;

// Proliferate: deck tiles (Round 8) shared by Home, the Deck Library and the Play deck picker. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// The tile's picture is the commander's FULL card (never an art crop): partner commanders are fanned, a deck without
// a commander shows its most-played card, and a deck we know nothing about yet gets a framed placeholder. Name and
// colour pips sit under the card. Deck files also get Rename / Delete: small icon buttons that appear on hover at the
// top of the tile, a "..." menu (also right-click, Shift+F10 or the context-menu key) for the keyboard, and the keys
// F2 (rename) and Delete on a focused tile.
import { h, esc, pips, identityGradient, deckTitle, icon, glyph, toast } from './ui.js';
import { textWithCommanders, pickLost } from './deckeditor.js';
import { deckMeta, renameDeckFlow, deleteDeckFlow, saveDeckFlow, belongsTo } from './decksave.js';
import { removeRecent, recentSaved, recentEditSaved, looseName } from './store.js';
import { cardImage } from './images.js';
import { get, decksSnapshot } from './api.js';
import { longPress } from './mobile.js';   // R21 mscreens: a long-press on a tile opens its menu (phones have no hover or right-click)

// pictures load when a tile comes near the screen (Library and Play can list a hundred decks)
const io = 'IntersectionObserver' in window ? new IntersectionObserver(entries => {
  for (const e of entries) if (e.isIntersecting) { io.unobserve(e.target); paint(e.target); }
}, { rootMargin: '300px' }) : null;

function paint(art) {
  if (art.dataset.painted) return;
  art.dataset.painted = '1';
  const names = JSON.parse(art.dataset.cards || '[]');
  if (!names.length) return;
  const imgs = names.slice(0, 2).map(name => {
    const img = cardImage({ name }, { noPreview: true });
    img.style.setProperty('--w', '100%');
    return img;
  });
  art.append(...imgs);
  // the placeholder steps back once the (first) picture is really there
  const first = imgs[0];
  const done = () => art.classList.add('loaded');
  const watch = new MutationObserver(() => { if (first.classList.contains('has-img')) { done(); watch.disconnect(); } });
  watch.observe(first, { attributes: true, attributeFilter: ['class'] });
}

// R15 shell-polish: a recent precon tile had no commander (the recent entry only knows the precon's name), so it showed
// a plain letter. Read the precon's commander once (GET /api/deckfile?name=precon:...) and paint its card.
const preconCmd = new Map();
function preconCommanders(name) {
  if (!preconCmd.has(name)) {
    preconCmd.set(name, get('/api/deckfile?name=' + encodeURIComponent('precon:' + name))
      .then(f => commandersOf(f && f.text)).catch(() => { preconCmd.delete(name); return []; }));
  }
  return preconCmd.get(name);
}
function commandersOf(text) {
  const out = [];
  let inCmd = false;
  for (const raw of String(text || '').split(/\r?\n/)) {
    const line = raw.trim();
    if (/^\[?commanders?\]?:?$/i.test(line)) { inCmd = true; continue; }
    if (!inCmd) continue;
    const m = /^(\d+)\s*x?\s+(.+?)(?:\s*[|[(].*)?$/i.exec(line);
    if (m) out.push(m[2].trim());
    else if (line && out.length) break;   // the next section ("Deck")
  }
  return out.slice(0, 2);
}

/** The deck's picture cards: commanders (up to 2), else the most-played card; [] = placeholder. */
export function tileCards(d) {
  // shown: a recent list's commanders as they were played (commanders = only the ones picked in the box)
  const cmd = (d.commanders && d.commanders.length ? d.commanders : d.shown && d.shown.length ? d.shown : d.commander ? [d.commander] : []).filter(Boolean);
  if (cmd.length) return { names: cmd.slice(0, 2), extra: Math.max(0, cmd.length - 2), kind: 'commander' };
  if (d.top) return { names: [d.top], extra: 0, kind: 'top' };
  return { names: [], extra: 0, kind: 'none' };
}

/** Everything we know about a deck: a recent-deck entry or a file name, merged with the saved metadata. */
export function deckInfo(d) {
  const o = typeof d === 'string' ? { file: d } : { ...d };
  if (o.file) {   // a file is always called by its file name, and fresh metadata wins over an old recent entry
    o.name = deckTitle(o.file);
    // 0.3.3 (channel: a .dck saved from the Deck Lab becomes a .txt copy beside it): two files with one name show their type
    try {
      const mine = (decksSnapshot() || {}).mine || [];
      const low = o.name.toLowerCase();
      if (mine.some(f => f !== o.file && deckTitle(f).toLowerCase() === low)) o.name += ` (.${String(o.file).split('.').pop().toLowerCase()})`;
    } catch { /* plain name */ }
    const m = deckMeta(o.file) || {};
    for (const k of ['commander', 'commanders', 'colors', 'cards', 'top', 'sixty']) if (m[k] !== undefined && m[k] !== null) o[k] = m[k];
  }
  return o;
}

/**
 * One deck tile. d: a file name or {file?, name, commander?, commanders?, colors?, cards?, top?, precon?}.
 * opts: onOpen(d) (main click), label (aria-label of the main button), option (Play: role=option + selection),
 * selected, manage (default: true for files) = Rename/Delete.
 */
export function deckTile(input, opts = {}) {
  const d = deckInfo(input);
  const name = d.name || 'Deck';
  const pic = tileCards(d);
  const manage = opts.manage ?? !!d.file;
  // R33 screens: a recent deck that is not a file (a precon or a pasted list you played) had no buttons at all, so some
  // Home tiles showed actions on hover and others did not: it gets its own (save a copy, remove from Recent decks)
  const recentOnly = !manage && !!opts.recent;
  // 2026-12-18 owner: a deck file known to have no commander says so plainly (it showed a bare letter and looked
  // broken); on Home and in the Library a click opens it in the Deck Lab, where the Commander box picks one
  // 0.3.3 (hunt): not on a 60-card Constructed list (several copies of its most-played card): it needs no commander
  const noCmd = !!d.file && pic.kind !== 'commander' && (d.cards > 0 || !!d.top) && !d.sixty;
  // 2026-12-18 final QA (6, P-4): such a tile shows the neutral letter placeholder (no card art: it was some random card,
  // e.g. a sorcery) and says "No commander set" once, in the placeholder (a second chip used to sit on top of it)
  // 2026-12-18 final QA (w10): ... and its line under the name shows the card count (it said "No commander set" again)
  const fixHint = opts.option ? '' : 'Open it in the Deck Lab to pick one';
  const sub = pic.kind === 'commander' ? pic.names.join(' + ') + (pic.extra ? ` +${pic.extra}` : '')
    : d.cards ? `${d.cards} card${d.cards === 1 ? '' : 's'}` : d.precon ? 'Precon' : d.file ? 'Deck file' : 'Pasted list';
  // R17 screens: the commander's name under its own card (data-cmd) is hidden once the card picture shows (app.css);
  // it was cut off ("Firesong and Su…") and the card and the tile's tooltip already name it
  const el = h(`<div class="dtile${opts.selected ? ' sel' : ''}" style="${identityGradient(d.colors)}">
      <button type="button" class="dtile-main" ${opts.option ? `role="option" aria-selected="${!!opts.selected}"` : ''}>
        <span class="dtile-art ${pic.names.length > 1 ? 'pair' : ''}" data-cards="${esc(JSON.stringify(noCmd ? [] : pic.names))}">
          <span class="dtile-ph"><span class="dtile-initial">${esc((name.trim()[0] || '?').toUpperCase())}</span>${d.colors != null ? pips(d.colors) : ''}
            ${noCmd ? `<span class="dtile-nocmd"><b>No commander set</b>${fixHint ? `<small>${esc(fixHint)}</small>` : ''}</span>` : pic.names.length ? `<span class="dtile-phname">${esc(pic.names[0])}</span>` : ''}</span>
          ${pic.names.length === 1 && pic.kind === 'commander' && pic.extra ? `<span class="dtile-chip">+${pic.extra}</span>` : ''}
          ${!noCmd && pic.kind === 'top' ? (document.documentElement.classList.contains('phone') ? '<span class="dtile-chip" title="The card this deck has the most copies of">Most copies</span>' : '<span class="dtile-chip" title="The card this deck plays most">Most played</span>') : ''}<!-- R31 screens: on a phone it says what it is (no games are counted) -->
          <span class="dtile-badges" data-badges></span>
        </span>
        <span class="dtile-name">${esc(name)}</span>
        <span class="dtile-sub">${d.colors != null ? pips(d.colors) : ''}<span class="t"${pic.kind === 'commander' ? ' data-cmd' : ''}>${esc(sub)}</span></span>
      </button>
      ${manage ? `<div class="dtile-acts">
        <button type="button" class="dtile-act" data-act="rename" tabindex="-1" title="Rename" aria-label="Rename ${esc(name)}">${glyph('pencil', 'sm')}</button>
        <button type="button" class="dtile-act danger" data-act="delete" tabindex="-1" title="Delete (moves it to the trash)" aria-label="Delete ${esc(name)}">${icon('trash', 'sm')}</button>
        <button type="button" class="dtile-act" data-act="menu" title="More" aria-label="Actions for ${esc(name)}" aria-haspopup="menu" aria-expanded="false">${glyph('more', 'sm')}</button>
      </div>` : recentOnly ? `<div class="dtile-acts">
        ${d.text ? `<button type="button" class="dtile-act" data-act="save" tabindex="-1" title="Save to my decks" aria-label="Save ${esc(name)} to my decks">${icon('save', 'sm')}</button>` : ''}
        <button type="button" class="dtile-act" data-act="forget" tabindex="-1" title="Remove from Recent decks (${d.text ? 'this list is not saved in your decks' : 'nothing is deleted'})" aria-label="Remove ${esc(name)} from Recent decks">${icon('close', 'sm')}</button>
        <button type="button" class="dtile-act" data-act="menu" title="More" aria-label="Actions for ${esc(name)}" aria-haspopup="menu" aria-expanded="false">${glyph('more', 'sm')}</button>
      </div>` : ''}
    </div>`);
  if (d.file) el.dataset.file = d.file;
  const key = d.file ? 'file:' + d.file : d.precon ? 'precon:' + d.precon : null;   // R10: bracket + win-loss badges
  if (key) { el.dataset.key = key; paintBadges(el); ensureExtras(); }
  el.dataset.sig = JSON.stringify([d.file, name, pic.names, d.colors, d.cards, !!opts.selected, d.file ? undefined : d.text]);
  const main = el.querySelector('.dtile-main');
  main.title = pic.kind === 'commander' ? `${name} · ${pic.names.join(' + ')}` : noCmd ? `${name} · No commander set${fixHint ? `: ${fixHint.toLowerCase()}` : ''}` : name;
  main.setAttribute('aria-label', opts.label ? opts.label(d) : `Open ${name} in the Deck Lab`);
  let opening = false;   // a double click opens once
  main.onclick = async () => {
    if (opening || !opts.onOpen) return;
    opening = true;
    try { await opts.onOpen(d, el); } finally { setTimeout(() => { opening = false; }, 400); }
  };
  const art = el.querySelector('.dtile-art');
  if (pic.names.length && !noCmd) { if (io) io.observe(art); else paint(art); }
  else if (d.precon) {   // R15 shell-polish: see preconCommanders()
    preconCommanders(d.precon).then(names => {
      if (!names.length || art.dataset.painted) return;
      art.dataset.cards = JSON.stringify(names);
      art.classList.toggle('pair', names.length > 1);
      const t = el.querySelector('.dtile-sub .t');
      if (t) { t.textContent = names.join(' + '); t.dataset.cmd = ''; }   // R17 screens: hidden once the card shows (app.css)
      main.title = `${name} · ${names.join(' + ')}`;
      if (io) io.observe(art); else paint(art);
    });
  }
  if (manage) wireActions(el, main, d);
  else if (recentOnly) wireRecent(el, d, opts);
  return el;
}

/** R33 screens: the buttons of a recent deck that is not a file. */
function wireRecent(el, d, opts) {
  const menuBtn = el.querySelector('[data-act="menu"]');
  const save = el.querySelector('[data-act="save"]');
  if (save) save.onclick = e => { e.stopPropagation(); recentRun(el, d, opts, 'save'); };
  el.querySelector('[data-act="forget"]').onclick = e => { e.stopPropagation(); recentRun(el, d, opts, 'forget'); };
  menuBtn.onclick = e => { e.stopPropagation(); openMenu(el, menuBtn, d, opts); };
  let lpAt = 0;
  const menuOpen = () => !!(openNow && openNow.btn === menuBtn);
  longPress(el, () => { lpAt = Date.now(); if (!menuOpen()) openMenu(el, menuBtn, d, opts); });
  el.addEventListener('contextmenu', e => { e.preventDefault(); if (Date.now() - lpAt < 1200 && menuOpen()) return; openMenu(el, menuBtn, d, opts); });
}

async function recentRun(el, d, opts, m) {
  if (m === 'save') {
    // 0.3.3 (hunt): the commander picked for this list was saved nowhere, so the new deck had none
    const c = await textWithCommanders(d.text, d.commanders);
    // 0.3.3: the deck's own name is offered only while its file is what these changes started from
    const file = await saveDeckFlow(c.text, d.from ? (await belongsTo(d.from, d.base, d.text, d.commanders) ? deckTitle(d.from) : looseName(deckTitle(d.from))) : d.name || 'My deck');
    if (file && !c.kept) toast(pickLost(d.commanders), 'bad', 9000);
    if (file) { if (d.from === file) recentEditSaved(file, deckTitle(file), { text: d.text, line: d.line }); else recentSaved(d, file); opts.onChange && opts.onChange(); }
  } else if (m === 'forget') {
    const back = removeRecent(d);
    el.remove();
    opts.onChange && opts.onChange();
    // 0.3.3 (lost data): a list that was never saved was gone at once, with no way back
    if (d.text) toast(`Removed “${d.name}” from Recent decks.`, '', 15000, { label: 'Undo', run: () => { back(); opts.onChange && opts.onChange(); } });
  }
}

function wireActions(el, main, d) {
  const menuBtn = el.querySelector('[data-act="menu"]');
  el.querySelector('[data-act="rename"]').onclick = e => { e.stopPropagation(); renameDeckFlow(d.file); };
  el.querySelector('[data-act="delete"]').onclick = e => { e.stopPropagation(); del(el, d); };
  menuBtn.onclick = e => { e.stopPropagation(); openMenu(el, menuBtn, d); };
  // R21 mscreens: a finger's long-press opens the menu. Android also sends a contextmenu for the same press: whichever
  // comes second must not toggle the menu shut again.
  let lpAt = 0;
  const menuOpen = () => !!(openNow && openNow.btn === menuBtn);
  longPress(el, () => { lpAt = Date.now(); if (!menuOpen()) openMenu(el, menuBtn, d); });
  el.addEventListener('contextmenu', e => { e.preventDefault(); if (Date.now() - lpAt < 1200 && menuOpen()) return; openMenu(el, menuBtn, d); });
  main.addEventListener('keydown', e => {
    if (e.key === 'F2') { e.preventDefault(); renameDeckFlow(d.file); }
    else if (e.key === 'Delete') { e.preventDefault(); del(el, d); }
    else if (e.key === 'ContextMenu' || (e.shiftKey && e.key === 'F10')) { e.preventDefault(); openMenu(el, menuBtn, d); }
  });
}

/** Delete, then put the keyboard focus on the tile that took the deleted one's place (not lost on the page). */
async function del(el, d) {
  const grid = el.parentElement;
  const at = grid ? [...grid.children].indexOf(el) : -1;
  if (!await deleteDeckFlow(d.file) || !grid) return;
  setTimeout(() => {
    if (document.activeElement && document.activeElement !== document.body) return;
    const tiles = [...grid.children].filter(c => c.classList.contains('dtile'));
    const t = tiles[Math.min(at, tiles.length - 1)];
    (t && (t.querySelector('.dtile-main') || t))?.focus();
  }, 600);
}

let openNow = null;
function closeMenu(focusBack = false) {
  if (!openNow) return;
  const { menu, btn, off } = openNow;
  openNow = null;
  off();
  menu.remove();
  btn.setAttribute('aria-expanded', 'false');
  btn.closest('.dtile')?.classList.remove('menu-open');
  if (focusBack && btn.isConnected) btn.focus();
}

function openMenu(el, btn, d, recent = null) {
  if (openNow && openNow.btn === btn) { closeMenu(true); return; }
  closeMenu();
  const name = d.name || deckTitle(d.file);
  const menu = h(recent ? `<div class="dmenu" role="menu" aria-label="Actions for ${esc(name)}">
      <button type="button" role="menuitem" data-m="open">${icon('lab', 'sm')} Open in Deck Lab</button>
      <button type="button" role="menuitem" data-m="cards">${glyph('cards', 'sm')} See the cards</button>
      ${d.text ? `<button type="button" role="menuitem" data-m="save">${icon('save', 'sm')} Save to my decks…</button>` : ''}
      <button type="button" role="menuitem" data-m="forget">${icon('close', 'sm')} Remove from Recent decks</button>
    </div>` : `<div class="dmenu" role="menu" aria-label="Actions for ${esc(name)}">
      <button type="button" role="menuitem" data-m="open">${icon('lab', 'sm')} Open in Deck Lab</button>
      <button type="button" role="menuitem" data-m="cards">${glyph('cards', 'sm')} See the cards</button>
      <button type="button" role="menuitem" data-m="paste">${icon('import', 'sm')} Paste a new list…</button>
      <button type="button" role="menuitem" data-m="share">${icon('external', 'sm')} Share deck</button>
      <button type="button" role="menuitem" data-m="rename">${glyph('pencil', 'sm')} Rename… <kbd>F2</kbd></button>
      <button type="button" role="menuitem" data-m="delete" class="danger">${icon('trash', 'sm')} Delete… <kbd>Del</kbd></button>
    </div>`);
  el.appendChild(menu);
  {   // R19 screens: on a narrow first tile the menu (right-aligned to "...") ran past the page's left edge, under the sidebar
    const box = (el.closest('main') || document.body).getBoundingClientRect();
    if (menu.getBoundingClientRect().left < box.left + 6) { menu.style.right = 'auto'; menu.style.left = '0'; }
  }
  el.classList.add('menu-open');
  btn.setAttribute('aria-expanded', 'true');
  const items = [...menu.querySelectorAll('[role="menuitem"]')];
  const run = m => {
    closeMenu(m === 'open' || m === 'cards' ? false : true);
    if (m === 'open' || m === 'cards') import('../views/home.js').then(x => x.openInLab(d, m === 'cards' ? 'cards' : ''));   // fb-0136: + the deck as pictures
    else if (recent) recentRun(el, d, recent, m);
    else if (m === 'paste') import('./pastelist.js').then(x => x.pasteNewList(d.file));   // fb-0045
    else if (m === 'share') import('./share.js').then(x => x.shareDeckFile(d.file, name));   // R21 connect
    else if (m === 'rename') renameDeckFlow(d.file);
    else del(el, d);
  };
  items.forEach(b => b.onclick = e => { e.stopPropagation(); run(b.dataset.m); });
  menu.addEventListener('keydown', e => {
    const i = items.indexOf(document.activeElement);
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); items[(i + (e.key === 'ArrowDown' ? 1 : items.length - 1)) % items.length].focus(); }
    else if (e.key === 'Home' || e.key === 'End') { e.preventDefault(); items[e.key === 'Home' ? 0 : items.length - 1].focus(); }
    else if (e.key === 'Escape' || e.key === 'Tab') { e.preventDefault(); e.stopPropagation(); closeMenu(true); }
  });
  const outside = e => {
    if (menu.contains(e.target) || e.target === btn || btn.contains(e.target)) return;
    closeMenu();
    // R21 mscreens: on a phone the menu is a sheet over a dimmed page: the tap that closes it must not also open the
    // deck underneath
    if (document.documentElement.classList.contains('phone')) {
      const eat = ev => { ev.preventDefault(); ev.stopPropagation(); };
      document.addEventListener('click', eat, { capture: true, once: true });
      setTimeout(() => document.removeEventListener('click', eat, { capture: true }), 600);
    }
  };
  const onHash = () => closeMenu();
  setTimeout(() => document.addEventListener('pointerdown', outside, true), 0);
  window.addEventListener('hashchange', onHash);
  openNow = { menu, btn, off: () => { document.removeEventListener('pointerdown', outside, true); window.removeEventListener('hashchange', onHash); } };
  items[0].focus();
}

/**
 * Redraw a grid without flashing: tiles whose deck looks the same (file, name, pictures, colours) are kept as they
 * are, pictures and all; only changed or new decks get a new tile. items: the decks; make(item) builds a tile.
 */
export function keepTiles(grid, items, make, extra = []) {
  const old = new Map();
  for (const c of grid.children) if (c.dataset && c.dataset.sig) old.set(c.dataset.sig, c);
  const next = items.map(it => {
    const fresh = make(it);
    const same = old.get(fresh.dataset.sig);
    if (same) { old.delete(fresh.dataset.sig); return same; }
    return fresh;
  });
  grid.replaceChildren(...next, ...extra);
}

/** The "new deck" tile, the same size as a deck tile. */
export function newDeckTile(label, sub, onClick, href) {
  const el = h(`<${href ? `a href="${href}"` : 'button type="button"'} class="dtile new">
      <span class="dtile-art">${icon('plus', 'lg')}<b>${esc(label)}</b>${sub ? `<span class="small">${esc(sub)}</span>` : ''}</span>
    </${href ? 'a' : 'button'}>`);
  if (onClick) el.addEventListener('click', e => { if (!href) e.preventDefault(); onClick(e); });
  return el;
}

// ------------------------------------------------------------------ R10 value pack: bracket and win-loss badges
// One shared answer per page for every tile: GET /api/bracket/decks (my decks' estimated brackets), /api/bracket/precons
// and /api/records/summary. Tiles show "B3" (the bracket, estimated) and "7–3" (wins–losses) at the bottom left of the
// picture; every tile on the page is repainted when the answers arrive (keepTiles keeps old tiles, so this updates them).
const extras = { brackets: null, precons: null, records: null };
let extrasAt = 0, extrasLoading = null, retries = 0;

/** Bracket of a tile key ("file:x.txt" / "precon:Name"), or null. */
export function tileBracket(key) {
  if (!key) return null;
  if (key.startsWith('file:')) return (extras.brackets || {})[key.slice(5)] || null;
  if (key.startsWith('precon:')) return (extras.precons || {})[key.slice(7)] || null;
  return null;
}
/** Win-loss tally of a tile key: {wins, losses, draws, games}, or null. */
export const tileRecord = key => (key && extras.records ? extras.records[key] : null) || null;

/** Load (or reload) the shared badge data; force = now (after a game, rename, delete). */
export function ensureExtras(force = false) {
  if (extrasLoading) return extrasLoading;
  if (!force && Date.now() - extrasAt < 5000) return Promise.resolve(extras);
  extrasAt = Date.now();
  extrasLoading = Promise.allSettled([get('/api/bracket/decks'), get('/api/records/summary'), get('/api/bracket/precons')]).then(([b, r, p]) => {
    let waiting = false;
    if (b.status === 'fulfilled' && b.value && b.value.ok) { if (b.value.ready) extras.brackets = b.value.decks || {}; else waiting = true; }
    if (r.status === 'fulfilled' && r.value && r.value.ok) extras.records = r.value.decks || {};
    if (p.status === 'fulfilled' && p.value && p.value.ok) { if (p.value.ready) extras.precons = p.value.precons || {}; else waiting = true; }
    for (const el of document.querySelectorAll('.dtile[data-key]')) paintBadges(el);
    // 0.3.3: an answer missed in the middle of that wait ended it, and the brackets never came
    if (retries && [b, r, p].some(x => x.status === 'rejected' && x.reason && x.reason.kind !== 'missing')) waiting = true;
    // the card database (or the one-time precon analysis) is still loading: look again in a few seconds
    if (waiting && retries++ < 20) setTimeout(() => { extrasAt = 0; ensureExtras(); }, 4000);
    return extras;
  }).finally(() => { extrasLoading = null; });
  return extrasLoading;
}

function paintBadges(el) {
  const box = el.querySelector('[data-badges]');
  if (!box) return;
  const key = el.dataset.key;
  const b = tileBracket(key), r = tileRecord(key);
  let html = '';
  if (b && b.banned) {   // 2026-12-17 review: a deck with banned cards has no bracket: it plays only with house rules
    html += `<span class="dbadge br bx" title="Not Commander-legal: ${b.banned} banned card${b.banned === 1 ? '' : 's'}. It plays only with House rules > Allow banned cards.">Banned</span>`;
  } else if (b && b.applies !== false && b.bracket) {
    // Brackets 2026-12: an answer without "rules" was worked out under the old brackets (names Core / Upgraded /
    // Optimized / cEDH): show the number only, never an old name (the server works it out again)
    const bname = b.rules ? (b.name || '') : '';
    html += `<span class="dbadge br b${b.bracket}" title="Bracket ${b.bracket}${bname ? ' · ' + esc(bname) : ''} (estimated)${b.gc ? ` · ${b.gc} Game Changer${b.gc === 1 ? '' : 's'}` : ''}${b.fast ? ` (${b.fast} fast mana)` : ''}">B${b.bracket}</span>`;
  }
  if (r && r.games) {
    const tip = `${r.wins} win${r.wins === 1 ? '' : 's'}, ${r.losses} loss${r.losses === 1 ? '' : 'es'}${r.draws ? `, ${r.draws} draw${r.draws === 1 ? '' : 's'}` : ''}`;
    html += `<span class="dbadge wl" title="${tip}">${r.wins}–${r.losses}${r.draws ? `–${r.draws}` : ''}</span>`;
  }
  if (box.innerHTML !== html) box.innerHTML = html;
  const main = el.querySelector('.dtile-main');
  if (main && !main.dataset.baseLabel) main.dataset.baseLabel = main.getAttribute('aria-label') || '';
  if (main) {
    const extra = [b && b.applies !== false && b.bracket ? `bracket ${b.bracket} (estimated)` : '', r && r.games ? `record ${r.wins} win${r.wins === 1 ? '' : 's'} ${r.losses} loss${r.losses === 1 ? '' : 'es'}` : ''].filter(Boolean).join(', ');
    main.setAttribute('aria-label', main.dataset.baseLabel + (extra ? `, ${extra}` : ''));
  }
}

window.addEventListener('decks-changed', () => setTimeout(() => ensureExtras(true), 300));
window.addEventListener('records-changed', () => ensureExtras(true));
// a game just closed (common/game.js takes "in-game" off <html>): its result may be on these tiles now
let wasInGame = document.documentElement.classList.contains('in-game');
new MutationObserver(() => {
  const now = document.documentElement.classList.contains('in-game');
  // R15 live-owner: the server files a conceded / left game in records.json only when that game has really ended (the AIs
  // play on, or the stop takes a moment), often after this first look: the tile kept the old "1–1". Look again later too.
  if (wasInGame && !now) for (const ms of [500, 4000, 12000, 30000]) setTimeout(() => ensureExtras(true), ms);
  wasInGame = now;
}).observe(document.documentElement, { attributes: true, attributeFilter: ['class'] });
window.addEventListener('hashchange', () => { if (document.querySelector('.dtile[data-key]')) ensureExtras(); });

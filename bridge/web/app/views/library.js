// Proliferate: Deck Library. Your deck files, new deck, import by pasting, open in the Deck Lab. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api, decks } from '../common/api.js';
import { saveDraft, loadDraft, keepList, dropKept, newLine } from '../common/store.js';
import { esc, icon, toast, deckTitle, isDeckFile, dialog, confirmDialog, errorNotice } from '../common/ui.js';   // R14 final: + confirmDialog
import { saveDeckFlow, deckMeta, fillDeckMeta, cleanDeckName } from '../common/decksave.js';   // R15 screens-firstrun: + cleanDeckName
import { onlyLink, LINK_HELP } from '../common/pastelist.js';
import { deckTile, newDeckTile, keepTiles, tileBracket, tileRecord, ensureExtras } from '../common/decktile.js';   // 0.3.2: + sort keys
import { openInLab, mayReplaceDraft } from './home.js';   // 2026-12-18 QA F19: + confirmReplaceDraft
/** 2026-12-18 final QA (P-8): what a screen says when nothing answers (the app shell says the same). */
const STOPPED = { message: "Proliferate's server has stopped. Close this window and start Proliferate again (or Try again if it was only restarting)." };

export async function render(view, params) {
  let alive = true;
  view.innerHTML = `
    <div class="page-head">
      <div><div class="eyebrow">Deck Library</div><h1>Your decks</h1><p id="folder">Deck files in your <b>My decks folder</b>. Open one to edit, analyse and test it.</p></div>
      <div class="actions">
        <button class="btn" id="openFolder" title="Show the My decks folder in your file manager">${icon('external', 'sm')} Open folder</button>
        <button class="btn" id="import">${icon('import', 'sm')} Import list</button>
        <button class="btn primary" id="new">${icon('plus', 'sm')} New deck</button>
      </div>
    </div>
    <div class="row" style="margin-bottom:18px">
      <div class="search" style="flex:1;max-width:420px">${icon('search', 'sm')}<input type="search" id="q" placeholder="Search decks…${document.documentElement.classList.contains('touch') ? '' : '  ( / )'}" aria-label="Search decks"></div><!-- R23 shell2: no "/" key hint on a touch screen -->
      <label class="small dim" style="display:flex;align-items:center;gap:6px">Sort<select id="sort" aria-label="Sort decks"><!-- 0.3.2 (Savon) -->
        <option value="name">Name</option><option value="colors">Colours</option><option value="bracket">Bracket</option><option value="winrate" title="From the games you played with the deck">Win rate (your games)</option></select></label>
      <span class="dim small" id="count"></span>
    </div>
    <div class="dgrid" id="grid">${'<div class="skeleton"></div>'.repeat(6)}</div>`;
  const $ = s => view.querySelector(s);

  $('#new').onclick = async () => {
    if (!await mayReplaceDraft()) return;   // 2026-12-18 QA F19: unsaved Deck Lab work is not thrown away without asking
    saveDraft({ name: 'New deck', text: '', format: 'commander', commanders: [] }); location.hash = '#/lab';
  };
  $('#import').onclick = () => importFlow();
  const box = takeShared('app.importBox');   // 0.3.3 (lost data): the page was loaded again with a list in the Import box
  if (box && box.kept) dropKept(box.kept);
  if (params.new || box) setTimeout(() => importFlow(box || takeShared()), 50);   // R21 mscreens: + a list shared from another app (common/mobile.js)
  // QA #35: never print the folder's full path (it contains the Windows user name); offer to open it instead
  $('#openFolder').onclick = async () => {
    try {
      const r = await api.openDeckFolder();
      if (r && r.ok === false) throw new Error(r.error || 'Could not open the folder.');
      toast('Opened your My decks folder.', 'good');
    } catch (e) { toast(e.message, 'bad'); }
  };

  let data;
  try {
    data = await decks(true, i => { $('#count').textContent = `Loading the card database… ${i}s`; });
  } catch (e) {
    // R17 screens: a Try again button, as on Play (it re-reads the deck folder)
    $('#grid').outerHTML = errorNotice(e && e.kind === 'offline' ? STOPPED : e, '<div style="margin-top:8px"><button type="button" class="btn sm" id="libRetry">Try again</button></div>');   // 2026-12-18 final QA (P-8)
    const retry = $('#libRetry');
    if (retry) retry.onclick = () => { if (alive && view.isConnected) { alive = false; render(view, params); } };
    return;
  }
  if (!alive || !view.isConnected) return;
  let files = (data.mine || []).filter(isDeckFile);

  // 2026-12-18 QA F7: accent-blind ("clavileno" finds "Clavileño"): both sides lose their accents and case
  const fold = s => String(s || '').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
  const matches = (f, q) => {
    if (!q) return true;
    const m = deckMeta(f) || {};
    return fold(f).includes(q) || [m.commander, ...(m.commanders || []), m.top].some(n => n && fold(n).includes(q));
  };
  function draw() {
    const q = fold($('#q').value.trim());
    const shown = files.filter(f => matches(f, q));
    $('#count').textContent = files.length ? `${shown.length} of ${files.length} deck${files.length === 1 ? '' : 's'}` : '';
    const grid = $('#grid');
    if (!files.length) {
      grid.innerHTML = `<div class="panel empty" style="grid-column:1/-1">${icon('decks', 'lg')}<h3>No decks yet</h3>
        <p>Import a list from Moxfield, Archidekt, Arena or MTGO — or start from scratch.</p></div>`;
      // R17 screens: no extra dashed "Import a list" tile under this panel (a second, smaller box saying the same;
      // Import list and New deck sit right above it)
      return;
    }
    if (!shown.length) {
      grid.innerHTML = `<div class="empty small dim" style="grid-column:1/-1;padding:18px 4px">No deck matches “${esc($('#q').value.trim())}”.</div>`;
      return;
    }
    keepTiles(grid, sorted(shown), tile, [newTile()]);
  }
  // 0.3.2 (Savon: sort the library by colours, bracket and win rate). Ties and unknowns keep name order.
  const SORT_KEY = 'stackwise.librarySort';
  const byName = (a, b) => deckTitle(a).localeCompare(deckTitle(b), undefined, { sensitivity: 'base' });
  const colorKey = f => { const c = (deckMeta(f) || {}).colors; return c == null ? 99 : c.length * 10 + ('WUBRG'.indexOf(c[0]) + 1); };
  const bracketKey = f => { const b = tileBracket('file:' + f); return b && b.bracket && !b.banned ? +b.bracket : 99; };
  const rateKey = f => { const r = tileRecord('file:' + f); return r && r.games ? -(r.wins / r.games) : 1; };
  function sorted(list) {
    const how = $('#sort').value, key = { colors: colorKey, bracket: bracketKey, winrate: rateKey }[how];
    return [...list].sort((a, b) => (key ? key(a) - key(b) : 0) || byName(a, b));
  }
  $('#sort').value = localStorage.getItem(SORT_KEY) || 'name';
  if (!$('#sort').value) $('#sort').value = 'name';
  $('#sort').onchange = () => {
    localStorage.setItem(SORT_KEY, $('#sort').value);
    if (/^(bracket|winrate)$/.test($('#sort').value)) ensureExtras().then(() => { if (alive && view.isConnected) draw(); });
    draw();
  };
  if (/^(bracket|winrate)$/.test($('#sort').value)) ensureExtras().then(() => { if (alive && view.isConnected) draw(); });
  const newTile = () => newDeckTile('Import a list', 'Paste any export', () => importFlow());
  const tile = f => deckTile(f, { onOpen: d => openInLab({ file: d.file, name: d.name }) });
  $('#q').oninput = draw;
  draw();

  // Fill in commander/colors for decks we haven't seen yet, one at a time in the background.
  let resort = 0;   // 0.3.2: sorted by colours, a deck whose colours just arrived moves to its place (once per burst)
  const fill = () => fillDeckMeta(files, f => {
    const old = [...$('#grid').children].find(c => c.dataset && c.dataset.file === f);
    if (old) old.replaceWith(tile(f));
    if ($('#sort').value === 'colors') { clearTimeout(resort); resort = setTimeout(() => { if (alive && view.isConnected) draw(); }, 400); }
  }, () => alive);
  fill();

  // R8: rename / delete / undo (here or on another screen): list the folder again, keep the search, redraw
  const onChange = async () => {
    try { files = ((await decks()).mine || []).filter(isDeckFile); } catch (e) { toast(e.message, 'bad'); return; }
    if (!alive || !view.isConnected) return;
    draw();
    fill();
  };
  window.addEventListener('decks-changed', onChange);
  return () => { alive = false; window.removeEventListener('decks-changed', onChange); };
}

/** R21 mscreens: a list handed over by the phone app (Android share sheet / "open with"), see proliferateImportText in common/mobile.js. */
function takeShared(key = 'app.sharedImport') {
  try {
    const v = JSON.parse(sessionStorage.getItem(key) || 'null');
    sessionStorage.removeItem(key);
    return v && typeof v.text === 'string' ? v : null;
  } catch { return null; }
}

/** Paste an export, check it, then open it in the Deck Lab or save it straight away. pre = {text, name} to fill in (R21). */
// 2026-12-18 final QA (w10): the list box is capped (34% of the window's height; the dialog is zoomed by the text size, and
// so is vh: hence / zoom) so the three buttons stay in a 720 / 768 px tall window at 130% text size
async function importFlow(pre = null) {
  // 0.3.3 (lost data): the window loads itself again when the server is back (shell.js): the list in the box comes back too
  let dlg = null;
  const val = n => dlg.querySelector(`[name=${n}]`).value;
  // ... and when the window was closed, it is in Recent decks at the next start (capture: before prefsync.js sends the last changes)
  const kept = 'import-' + newLine();
  const keep = () => {
    if (!dlg || !val('text').trim()) return;
    keepList({ text: val('text'), format: val('format') }, kept);
    try { sessionStorage.setItem('app.importBox', JSON.stringify({ text: val('text'), name: val('name'), format: val('format'), kept })); } catch { /* blocked */ }
  };
  window.addEventListener('pagehide', keep, true);
  try { await importSteps(pre, d => { dlg = d; }); } finally { window.removeEventListener('pagehide', keep, true); }
}
async function importSteps(pre, opened) {
  const r = await dialog({
    title: 'Import a deck list',
    wide: true,
    body: `${pre && pre.why ? errorNotice(pre.why) : ''}<p>Paste an export from Moxfield, Archidekt, Arena, MTGO, TappedOut or Deckstats, or a plain list with one card per line. Set codes, categories and foil markers are fine; anything unclear is pointed out in the Deck Lab.</p>
      <div class="row" style="margin:6px 0 12px">
        <label class="field" style="flex:1">Deck name<input type="text" name="name" value="" placeholder="Leave empty to name it after its commander" autocomplete="off"></label>
        <label class="field">Format<select name="format"><option value="commander">Commander</option><option value="constructed">Constructed</option></select></label>
      </div>
      <textarea name="text" rows="14" style="max-height: calc(34vh / var(--a11y-zoom, 1))" spellcheck="false" aria-label="Deck list" placeholder="1 Sol Ring\n1 Command Tower\n..."></textarea>
      <div class="m-only m-file-row"><label class="btn sm">${icon('import', 'sm')} Open a deck file…<input type="file" name="file" accept=".txt,.dck,.dec,text/plain" hidden></label><span class="small dim">or paste the list above</span></div>`,
    buttons: [{ label: 'Cancel', value: null }, { label: 'Save to library', value: 'save' }, { label: 'Open in Deck Lab', value: 'lab', kind: 'primary' }],
    // R14 final: Esc used to close the dialog and throw a pasted list away: with a list in the box, ask first
    onOpen: d => { opened(d); mobileImport(d, pre);
      const askDiscard = async e => {
        if (!d.querySelector('[name=text]').value.trim()) return;
        e.preventDefault();
        if (await confirmDialog('Discard the pasted list?', 'Your pasted list is not saved yet. Discard it?', 'Discard', 'danger')) d.close();
      };
      d.addEventListener('cancel', askDiscard);
      // 2026-12-18 QA F2: the Cancel button asks the same question as Esc (it used to throw the list away at once)
      const cancelBtn = d.querySelector('.m-foot button[value="0"]');
      if (cancelBtn) cancelBtn.addEventListener('click', askDiscard);
    },
  });
  if (!r || !r.value) return;
  const chosen = r.dialog.querySelector('[name=format]').value;
  if (!r.dialog.querySelector('[name=text]').value.trim()) { toast('Nothing pasted.', 'bad'); return; }   // 0.3.3 (hunt): before the question about the Lab's draft
  if (onlyLink(r.dialog.querySelector('[name=text]').value)) {   // fb-0045: a link was saved as a deck without cards
    opened(null);
    return importFlow({ text: '', name: r.dialog.querySelector('[name=name]').value, format: chosen, why: LINK_HELP });
  }
  const d = r.dialog, at = location.hash;
  const typed = d.querySelector('[name=name]').value.trim();
  const format = chosen;
  // 2026-12-18 final QA (minor 2): the Format chosen here opens the Deck Lab in it for this visit (the Lab opens on
  // Commander otherwise; only a link that names a format opens another)
  const labHash = format === 'commander' ? '#/lab' : '#/lab?format=' + encodeURIComponent(format);
  const text = d.querySelector('[name=text]').value;
  // R15 screens-firstrun: every import used to be called "Imported deck", so a second "Save to library" offered to
  // replace the first one. No name typed = the commander's name (or "Imported deck"), numbered if that file exists.
  // R21 connect: a list from "Share deck" on another device names itself ("// Proliferate deck: Name", common/share.js)
  const shared = (text.match(/^\s*\/\/\s*Proliferate deck:\s*(.+?)\s*$/m) || [])[1];
  const named = arenaName(text);   // 2026-12-18 QA F6: an Arena export's "About / Name ..." names the deck
  const name = typed || (shared && cleanDeckName(shared)) || (named && cleanDeckName(named)) || await autoName(text, format);
  // 0.3.3 (lost data): the answers above can take seconds, and a list typed in the Deck Lab meanwhile was replaced. Asked after
  // them; on another screen by then, the pasted list goes to Recent decks and nothing is opened
  const aside = () => { if (keepList({ text, format })) toast('Your pasted list is in Recent decks, on Home. It is not saved yet.', '', 7000); };
  if (location.hash !== at) { aside(); return; }
  if (!await mayReplaceDraft()) {   // 2026-12-18 QA F19: the import replaces the Deck Lab's draft
    // 0.3.3 (deck audit): Cancel there threw the pasted list away (the import dialog was already closed): open it again
    opened(null);   // 0.3.3 (hunt): this window is done; its list came back after a restart although the new one had been emptied
    return importFlow({ text, name: d.querySelector('[name=name]').value, format });
  }
  if (r.value === 'save') {
    const before = JSON.stringify(loadDraft());
    const file = await saveDeckFlow(text, name, null, { askName: false });   // R14 final: the name was typed above
    if (location.hash !== at || JSON.stringify(loadDraft()) !== before) { if (!file) aside(); return; }
    if (file) { saveDraft({ name: deckTitle(file), file, base: text, text, format, commanders: [] }); location.hash = labHash; return; }
    // R14 shell: not saved (cancelled or refused): never lose the pasted list; it opens in the Deck Lab unsaved
    saveDraft({ name, text, format, commanders: [] });
    toast('Not saved yet: your list is open in the Deck Lab. Save it from there.');
    location.hash = labHash;
    return;
  }
  saveDraft({ name, text, format, commanders: [] });
  location.hash = labHash;
}

/** R21 mscreens: phone extras of the import dialog: a shared list filled in, a deck file read from the phone's storage. */
function mobileImport(d, pre) {
  const ta = d.querySelector('[name=text]'), nm = d.querySelector('[name=name]');
  // R23 shell2: the half-width name box on a phone showed "Leave empty to name it after i"
  if (document.documentElement.classList.contains('phone')) nm.placeholder = document.documentElement.classList.contains('landscape') ? 'Deck name (optional)' : 'Optional';   // R30 screens (M5): on its side the label is hidden
  if (pre && pre.format) d.querySelector('[name=format]').value = pre.format;   // 0.3.3: the dialog opened again keeps the Format picked
  if (pre) { ta.value = pre.text || ''; if (pre.name) nm.value = cleanDeckName(String(pre.name).replace(/\.(txt|dck|dec)$/i, '')); }
  const file = d.querySelector('[name=file]');
  if (file) file.addEventListener('change', () => {
    const f = file.files && file.files[0];
    if (!f) return;
    if (f.size > 2e6) { toast('That file is too big for a deck list.', 'bad'); return; }
    const r = new FileReader();
    r.onload = () => { ta.value = String(r.result || ''); if (!nm.value.trim()) nm.value = cleanDeckName(f.name.replace(/\.(txt|dck|dec)$/i, '')); };
    r.onerror = () => toast('Could not read that file.', 'bad');
    r.readAsText(f);
  });
}

/**
 * 2026-12-18 QA F6: a commander's short name: "Thrasios, Triton Hero" -> "Thrasios", "Tymna the Weaver" -> "Tymna",
 * "Sakashima of a Thousand Faces" -> "Sakashima"; other names (backgrounds, "The Ur-Dragon") stay whole.
 */
export function shortCommander(name) {
  const n = String(name || '').split(' // ')[0].trim();
  if (n.includes(',')) return n.split(',')[0].trim();
  const m = /^([^\s]+) (?:the|of) \S/i.exec(n);
  return m && !/^(the|a|an)$/i.test(m[1]) ? m[1] : n;
}

/** 2026-12-18 QA F6: the deck name of an Arena export ("About" then "Name My Deck"), or null. */
export function arenaName(text) {
  const lines = String(text || '').split(/\r?\n/).map(l => l.trim());
  for (let i = 0; i < lines.length; i++) {
    const m = /^Name\s+(\S.*)$/.exec(lines[i]);
    if (!m) continue;
    const prev = lines.slice(0, i).filter(Boolean);
    // only the export's header: right under "About", or the very first line of the list
    if (prev.length === 0 || /^About$/i.test(prev[prev.length - 1])) return m[1].trim();
  }
  return null;
}

/** R15 screens-firstrun: a free deck name for a pasted list: its commander(s), else "Imported deck"; " 2", " 3"... if taken. */
async function autoName(text, format) {
  const within = p => Promise.race([p, new Promise(res => setTimeout(() => res(null), 4000))]);
  let base = 'Imported deck';
  try {
    const r = await within(api.check(text, format, []));
    // the short name ("Perrie, the Pulverizer" -> "Perrie") keeps the tile title readable, so " 2" is not cut off
    // 2026-12-18 QA F6: partners in the same style ("Thrasios + Tymna", not "Thrasios + Tymna the Weaver")
    if (r && r.commanders && r.commanders.length && format === 'commander') base = cleanDeckName(r.commanders.map(shortCommander).join(' + ')) || base;
  } catch { /* no check: the plain name */ }
  let taken = new Set();
  try { const all = await within(decks()); taken = new Set(((all && all.mine) || []).map(f => f.toLowerCase())); } catch { /* the save asks before replacing */ }
  for (let i = 1; i < 100; i++) {
    const n = i === 1 ? base : `${base} ${i}`;
    if (!taken.has((cleanDeckName(n) + '.txt').toLowerCase())) return n;
  }
  return base;
}

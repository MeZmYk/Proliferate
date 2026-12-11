// Proliferate: Deck Library. Your deck files, new deck, import by pasting, open in the Deck Lab. GPL-3.0-or-later.
import { api, decks } from '../common/api.js';
import { saveDraft } from '../common/store.js';
import { esc, icon, toast, deckTitle, isDeckFile, dialog, confirmDialog, errorNotice } from '../common/ui.js';   // R14 final: + confirmDialog
import { saveDeckFlow, deckMeta, fillDeckMeta, cleanDeckName } from '../common/decksave.js';   // R15 screens-firstrun: + cleanDeckName
import { deckTile, newDeckTile, keepTiles } from '../common/decktile.js';
import { openInLab } from './home.js';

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
      <div class="search" style="flex:1;max-width:420px">${icon('search', 'sm')}<input type="search" id="q" placeholder="Search decks…  ( / )" aria-label="Search decks"></div>
      <span class="dim small" id="count"></span>
    </div>
    <div class="dgrid" id="grid">${'<div class="skeleton"></div>'.repeat(6)}</div>`;
  const $ = s => view.querySelector(s);

  $('#new').onclick = () => { saveDraft({ name: 'New deck', text: '', format: 'commander', commanders: [] }); location.hash = '#/lab'; };
  $('#import').onclick = () => importFlow();
  if (params.new) setTimeout(() => importFlow(), 50);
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
    $('#grid').outerHTML = errorNotice(e, '<div style="margin-top:8px"><button type="button" class="btn sm" id="libRetry">Try again</button></div>');
    const retry = $('#libRetry');
    if (retry) retry.onclick = () => { if (alive && view.isConnected) { alive = false; render(view, params); } };
    return;
  }
  if (!alive || !view.isConnected) return;
  let files = (data.mine || []).filter(isDeckFile);

  const matches = (f, q) => {
    if (!q) return true;
    const m = deckMeta(f) || {};
    return f.toLowerCase().includes(q) || [m.commander, ...(m.commanders || []), m.top].some(n => n && n.toLowerCase().includes(q));
  };
  function draw() {
    const q = $('#q').value.trim().toLowerCase();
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
      grid.innerHTML = `<div class="empty small dim" style="grid-column:1/-1;padding:18px 4px">No deck matches “${esc(q)}”.</div>`;
      return;
    }
    keepTiles(grid, shown, tile, [newTile()]);
  }
  const newTile = () => newDeckTile('Import a list', 'Paste any export', () => importFlow());
  const tile = f => deckTile(f, { onOpen: d => openInLab({ file: d.file, name: d.name }) });
  $('#q').oninput = draw;
  draw();

  // Fill in commander/colors for decks we haven't seen yet, one at a time in the background.
  const fill = () => fillDeckMeta(files, f => {
    const old = [...$('#grid').children].find(c => c.dataset && c.dataset.file === f);
    if (old) old.replaceWith(tile(f));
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

/** Paste an export, check it, then open it in the Deck Lab or save it straight away. */
async function importFlow() {
  const r = await dialog({
    title: 'Import a deck list',
    wide: true,
    body: `<p>Paste an export from Moxfield, Archidekt, Arena, MTGO, TappedOut or Deckstats, or a plain list with one card per line. Set codes, categories and foil markers are fine; anything unclear is pointed out in the Deck Lab.</p>
      <div class="row" style="margin:6px 0 12px">
        <label class="field" style="flex:1">Deck name<input type="text" name="name" value="" placeholder="Leave empty to name it after its commander" autocomplete="off"></label>
        <label class="field">Format<select name="format"><option value="commander">Commander</option><option value="constructed">Constructed</option></select></label>
      </div>
      <textarea name="text" rows="14" spellcheck="false" aria-label="Deck list" placeholder="1 Sol Ring\n1 Command Tower\n..."></textarea>`,
    buttons: [{ label: 'Cancel', value: null }, { label: 'Save to library', value: 'save' }, { label: 'Open in Deck Lab', value: 'lab', kind: 'primary' }],
    // R14 final: Esc used to close the dialog and throw a pasted list away: with a list in the box, ask first
    onOpen: d => d.addEventListener('cancel', async e => {
      if (!d.querySelector('[name=text]').value.trim()) return;
      e.preventDefault();
      if (await confirmDialog('Discard the pasted list?', 'Your pasted list is not saved yet. Discard it?', 'Discard', 'danger')) d.close();
    }),
  });
  if (!r || !r.value) return;
  const d = r.dialog;
  const typed = d.querySelector('[name=name]').value.trim();
  const format = d.querySelector('[name=format]').value;
  const text = d.querySelector('[name=text]').value;
  if (!text.trim()) { toast('Nothing pasted.', 'bad'); return; }
  // R15 screens-firstrun: every import used to be called "Imported deck", so a second "Save to library" offered to
  // replace the first one. No name typed = the commander's name (or "Imported deck"), numbered if that file exists.
  const name = typed || await autoName(text, format);
  if (r.value === 'save') {
    const file = await saveDeckFlow(text, name, null, { askName: false });   // R14 final: the name was typed above
    if (file) { saveDraft({ name: deckTitle(file), file, text, format, commanders: [] }); location.hash = '#/lab'; return; }
    // R14 shell: not saved (cancelled or refused): never lose the pasted list; it opens in the Deck Lab unsaved
    saveDraft({ name, text, format, commanders: [] });
    toast('Not saved yet: your list is open in the Deck Lab. Save it from there.');
    location.hash = '#/lab';
    return;
  }
  saveDraft({ name, text, format, commanders: [] });
  location.hash = '#/lab';
}

/** R15 screens-firstrun: a free deck name for a pasted list: its commander(s), else "Imported deck"; " 2", " 3"... if taken. */
async function autoName(text, format) {
  const within = p => Promise.race([p, new Promise(res => setTimeout(() => res(null), 4000))]);
  let base = 'Imported deck';
  try {
    const r = await within(api.check(text, format, []));
    // the short name ("Perrie, the Pulverizer" -> "Perrie") keeps the tile title readable, so " 2" is not cut off
    if (r && r.commanders && r.commanders.length && format === 'commander') base = cleanDeckName(r.commanders.map(c => c.split(',')[0].trim()).join(' + ')) || base;
  } catch { /* no check: the plain name */ }
  let taken = new Set();
  try { const all = await within(decks()); taken = new Set(((all && all.mine) || []).map(f => f.toLowerCase())); } catch { /* the save asks before replacing */ }
  for (let i = 1; i < 100; i++) {
    const n = i === 1 ? base : `${base} ${i}`;
    if (!taken.has((cleanDeckName(n) + '.txt').toLowerCase())) return n;
  }
  return base;
}

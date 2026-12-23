// Proliferate: save a deck list to my-decks through /api/deck/save (asks for a name, offers overwrite).
// Also a small per-file metadata cache (commander, colors, card count) for nicer library tiles. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api, decks } from './api.js';
import { promptDialog, confirmDialog, toast, dialog, esc, deckTitle } from './ui.js';
import { readJson, writeJson, moveDeckRefs, dropDeckRefs, restoreDeckRefs, sameList, loadLobby, loadDraft, saveDraft, keepList } from './store.js';
export { sameList };
import { lookupCard } from './cards.js';
import { textWithCommanders } from './deckeditor.js';

// 2026-12-18 QA F5: the same rules as the server (cleanDeckName below = AppServer.cleanDeckName); this used to turn
// each character Windows can't have into "-" ("Faldorn- -Wolves- - -Exile-")
const safeName = n => {
  const raw = String(n || '').trim();
  const clean = cleanDeckName(raw);
  if (raw && !clean) toast('Give the deck a name with at least one letter or digit.', 'bad');
  return clean;
};

/**
 * 0.3.3 (hunt): why a deck file could not be saved, renamed or deleted, in plain words (it showed the server's own error
 * text) and what helps. what = 'Not saved'; answer = the server's answer, or the error thrown for it.
 */
function trouble(what, answer) {
  const said = String((answer && (answer.message || answer.error)) || '');
  if (answer && (answer.kind === 'offline' || answer.kind === 'missing')) return said;   // plain already
  const save = what === 'Not saved';
  if (/not enough space|no space left|disk full|quota/i.test(said)) return `${what}: your disk is full. Free some space, then try again.`;
  if (/denied|used by another|being used|read-only|not permitted/i.test(said))
    return `${what}: the deck's file can't be changed right now. It may be open in another program: close it there and try again${save ? ', or save under another name' : ''}.`;
  if (!said || (answer && answer.kind) || /exception|[\\/]/i.test(said)) return `${what}: something went wrong. Try again${save ? ', or save under another name' : ''}.`;
  return `${what}: ${said.replace(/[.!]+$/, '')}.`;
}

/**
 * Ask for a name and save. Returns the saved file name, or null if cancelled / failed.
 * suggested: default name; existingFile: the file this deck came from. Saving under it replaces it without a question only
 * while it still holds `base`, the text it held when this list was opened (0.3.3, lost data: an older list went over a newer save).
 */
export async function saveDeckFlow(text, suggested = 'My deck', existingFile = null, { askName = true, base } = {}) {
  if (!String(text || '').trim()) { toast('The list is empty — nothing to save.', 'bad'); return null; }
  // R14 final: askName false = the name was just typed elsewhere (Import's own name field): don't ask a second time
  const name = safeName(askName ? await promptDialog('Save deck', 'Deck name', suggested, 'Save', document.documentElement.classList.contains('android') ? 'Saved in your Deck Library.' : 'Saved as a .txt file in your My decks folder.') : suggested);   // R23 shell2: no decks folder in the phone app
  if (!name) return null;
  let overwrite = false;
  const asFile = /\.(txt|dck)$/i.test(name) ? name : name + '.txt';
  const own = !!existingFile && existingFile.toLowerCase() === asFile.toLowerCase();
  if (own) overwrite = await stillHolds(existingFile, base) || await fileHolds(existingFile, text);
  for (let attempt = 0; attempt < 2; attempt++) {
    let r;
    try {
      r = await api.saveDeck(name, text, overwrite);
    } catch (e) {
      toast(trouble('Not saved', e), 'bad', 9000);
      return null;
    }
    if (r && (r.ok || r.file) && r.ok !== false && !r.error) {
      // R15 screens-firstrun: saving "krenko" over "Krenko.txt" keeps the file's own case on Windows while the server
      // answers "krenko.txt": use the name as listed, so recent decks, the lobby and the Deck Lab point at the real file
      const file = await listedName(r.file || r.name || asFile, true);
      // 0.3.3 (channel): a deck opened from a .dck (or .dec) file is saved as a new .txt copy; the player's file is never
      // converted or deleted, and the message says so
      if (existingFile && /\.(dck|dec)$/i.test(existingFile) && String(file).toLowerCase() !== String(existingFile).toLowerCase())
        toast(`Saved as a new copy, ${file}. Your original ${existingFile} is unchanged.`, 'good', 7000);
      // 0.3.3 (hunt): a changed name makes a second deck; it said only "Saved"
      else if (existingFile && String(file).toLowerCase() !== String(existingFile).toLowerCase())
        toast(`Saved as a new deck, “${deckTitle(file)}”. “${deckTitle(existingFile)}” is kept.`, 'good', 7000);
      // 0.3.3 (hunt): the server had no such file any more, or it would have asked: renamed or deleted in another window
      else if (own && !overwrite) toast(`Saved as a new deck, “${deckTitle(file)}”. The deck you opened was renamed or deleted since.`, 'good', 9000);
      else toast(`Saved “${deckTitle(file)}”.`, 'good');   // R14 shell: the name the file really got (the server may tidy it)
      return file;
    }
    if (!overwrite && r && (r.exists || /exist/i.test(r.error || ''))) {
      const shown = deckTitle(await listedName(r.file || asFile, false));   // R15 screens-firstrun: the existing deck's own name
      if (own ? !await confirmDialog('Replace the newer list?', `The saved deck “${shown}” ${typeof base === 'string' ? 'has' : 'may have'} changed since this list was opened. Replace it with this list? To keep both, cancel and save under another name.`, 'Replace', 'danger')
        : !await confirmDialog('Replace the existing deck?', `A deck called “${shown}” already exists in your ${document.documentElement.classList.contains('android') ? 'Deck Library' : 'My decks folder'}. Replace it with this list?`, 'Replace', 'danger')) return null;   // R23 shell2
      overwrite = true;
      continue;
    }
    toast(trouble('Not saved', r), 'bad', 9000);
    return null;
  }
  return null;
}

/**
 * R15 screens-firstrun: a deck file name as the decks folder lists it (Windows names ignore case), or the name itself.
 * refresh = list the folder again (after a save). Never waits more than ~3 s (the card database may still be loading).
 */
async function listedName(file, refresh) {
  try {
    const d = await Promise.race([decks(refresh), new Promise(res => setTimeout(() => res(null), 3000))]);
    const low = String(file).toLowerCase();
    return ((d && d.mine) || []).find(f => f.toLowerCase() === low) || file;
  } catch { return file; }
}

// ------------------------------------------------------------------ R8: rename / delete / undo
// Every screen that lists decks listens for this event and redraws: detail = {kind:'rename'|'delete'|'restore', file, to?}
const changed = detail => { decks(true).catch(() => {}); window.dispatchEvent(new CustomEvent('decks-changed', { detail })); };
/** fb-0045: another list is in this deck's file now: its tile is worked out again, and a Deck Lab without changes of its own follows. */
export function deckReplaced(file, text) {
  const all = readJson(META_KEY, {});
  delete all[file];
  writeJson(META_KEY, all);
  const d = loadDraft();
  if (d && d.file === file && sameList(d.text, d.base)) saveDraft({ ...d, text, base: text, commanders: [] });
  changed({ kind: 'update', file });
}
const busy = new Set();   // one rename/delete at a time per file (double clicks)

/** The name rules of /api/deck/save and /api/deck/rename (AppServer.cleanDeckName), for a live preview. */
export function cleanDeckName(raw) {
  // R14 shell: accented letters stay, emoji go, Windows device names (CON, NUL...) get " deck" (as AppServer does)
  // 2026-12-18 QA F5: characters a file name can't have become spaces and runs of spaces / dashes / underscores collapse,
  // so `Faldorn: "Wolves" / <Exile>?*` reads "Faldorn Wolves Exile" (it was "Faldorn_ _Wolves_ _ _Exile___")
  let n = String(raw || '').replace(/\.(txt|dck|dec)$/i, '').replace(/[\p{So}\p{Sk}️‍]/gu, '')
    .replace(/[^\p{L}\p{N}\p{M} _.,()'&+\-]/gu, ' ').replace(/( *- *){2,}/g, ' - ').replace(/_{2,}/g, '_').replace(/ {2,}/g, ' ')
    .replace(/\.{2,}/g, '.').replace(/^[ ._-]+|[ ._-]+$/g, '').trim();
  if (n.length > 80) n = n.slice(0, 80).trim();
  if (/^(con|prn|aux|nul|com[0-9]|lpt[0-9])(\..*)?$/i.test(n)) n = n.replace(/^([^.]*)/, '$1 deck');
  return n;
}

/** Ask for a new name (checked as you type: empty, unchanged, taken) and rename the file. Returns the new file or null. */
export async function renameDeckFlow(file) {
  if (!file || busy.has(file)) return null;
  busy.add(file);
  try {
    const ext = (file.match(/\.[^.]+$/) || ['.txt'])[0];
    let taken = new Set();
    try { taken = new Set(((await decks()).mine || []).map(f => f.toLowerCase())); } catch { /* the server checks again */ }
    const r = await dialog({
      title: 'Rename deck',
      body: `<label class="field">New name<input type="text" name="v" value="${esc(deckTitle(file))}" autocomplete="off" spellcheck="false" maxlength="90"></label>
        <p class="small dim" data-hint style="margin:10px 0 0;min-height:1.3em"></p>`,
      buttons: [{ label: 'Cancel', value: false }, { label: 'Rename', value: true, kind: 'primary' }],
      onOpen: d => {
        const inp = d.querySelector('input'), hint = d.querySelector('[data-hint]'), ok = d.querySelector('[data-primary]');
        const check = () => {
          const n = cleanDeckName(inp.value), target = (n + ext).toLowerCase();
          let msg = '', bad = false;
          if (!n || n.toLowerCase() === 'readme') { msg = 'Type a name.'; bad = true; }
          else if (n + ext === file) bad = true;   // unchanged: nothing to say, nothing to do
          else if (taken.has(target) && target !== file.toLowerCase()) { msg = `A deck called “${n}” already exists. Pick another name.`; bad = true; }
          else if (n !== inp.value.trim().replace(/\.(txt|dck|dec)$/i, '')) msg = `Saved as “${n}${ext}” (some characters can't be used in file names).`;
          hint.textContent = msg;
          hint.style.color = bad ? 'var(--bad)' : '';
          ok.disabled = bad;
        };
        inp.addEventListener('input', check);
        check();
      },
    });
    if (!r || !r.value) return null;
    const to = r.dialog.querySelector('input').value;
    let res;
    try { res = await api.renameDeck(file, to); } catch (e) { toast(trouble('Not renamed', e), 'bad', 9000); return null; }
    if (!res || !res.file || res.ok === false) { toast(trouble('Not renamed', res), 'bad', 9000); return null; }
    moveDeckRefs(file, res.file, deckTitle(res.file));
    moveMeta(file, res.file);
    toast(`Renamed to “${deckTitle(res.file)}”.`, 'good');
    changed({ kind: 'rename', file, to: res.file });
    return res.file;
  } finally {
    busy.delete(file);
  }
}

/** Ask, then move the deck file to the decks folder's .trash (never deleted for good); the toast offers Undo. */
export async function deleteDeckFlow(file) {
  if (!file || busy.has(file)) return false;
  busy.add(file);
  try {
    const name = deckTitle(file);
    if (!await confirmDialog(`Delete “${name}”?`,
      document.documentElement.classList.contains('android') || document.documentElement.classList.contains('phone') ? 'Nothing is lost: you can undo right after this.'   // R23 shell: the phone app has no decks folder to look in (R29 screens: nor does a phone's browser)
        : 'The deck file moves to the .trash folder inside your decks folder, so nothing is lost: you can undo right after this, or bring it back from that folder later.',
      'Delete', 'danger')) return false;
    let res;
    try { res = await api.deleteDeck(file); } catch (e) { toast(trouble('Not deleted', e), 'bad', 9000); return false; }
    if (!res || res.ok === false) { toast(trouble('Not deleted', res), 'bad', 9000); return false; }
    const snapshot = dropDeckRefs(file);
    changed({ kind: 'delete', file });
    const undo = { label: 'Undo', run: async () => {
      const back = await api.restoreDeck(res.trashed);
      // 0.3.3 (D-127): a new deck took the name meanwhile: Undo stays, it works once that deck is renamed
      if (back && back.ok === false && back.exists) { toast(back.error || `Another deck is called “${name}” now. Rename it, then press Undo.`, 'bad', 30000, undo); return; }
      if (!back || back.ok === false) { toast((back && back.error) || 'Could not bring the deck back.', 'bad', 7000); return; }
      restoreDeckRefs(snapshot);
      toast(`“${name}” is back.`, 'good');
      changed({ kind: 'restore', file: back.file });
    } };
    toast(`Deleted “${name}”.`, '', 10000, undo);
    return true;
  } finally {
    busy.delete(file);
  }
}

function moveMeta(from, to) {
  const all = readJson(META_KEY, {});
  if (all[from]) { all[to] = all[from]; delete all[from]; writeJson(META_KEY, all); }
}

/**
 * 0.3.3 (lost data): before `next` takes the place of the list in Play setup's box: a list typed or changed there (textOwn is
 * false when the app put it there and nothing was changed) goes to Recent decks, unless a deck file or the Deck Lab holds it.
 */
export async function keepPlayBox(next) {
  const l = loadLobby() || {}, d = loadDraft() || {};
  if (l.textOwn === false || !String(l.text || '').trim() || sameList(l.text, next) || sameList(l.text, d.text)) return;
  const file = (l.textFrom && l.textFrom.file) || null;
  if (file && await fileHolds(file, l.text)) return;
  if (keepList({ text: l.text, commanders: l.textCommanders || [], shown: l.textShown || [], file, format: l.format }))
    toast('The list you had in Play setup is in Recent decks now, on Home.', '', 7000);
}

/** 0.3.3: true when the saved file holds this very list. */
export async function fileHolds(file, text) {
  try { const f = await api.deckFile(file); return !!f && !f.error && sameList(f.text, text); } catch { return false; }
}
/** 0.3.3: true while the file is as it was when changes to it were started. Not known (an older entry), gone or unreadable = false. */
export const stillHolds = async (file, base) => typeof base === 'string' && !!file && fileHolds(file, base);
/**
 * 0.3.3: does a list with changes still belong to its file? {base, same}: base = what the file held when the changes were
 * started, or what it holds now when that is this very list (saved meanwhile, same = true). null = the file is another deck
 * now, gone or unreadable. commanders = the picks beside the list (Save writes them into it).
 */
export async function belongsTo(file, base, text, commanders = [], format = 'commander') {
  if (!file) return null;
  let f = null;
  try { f = await api.deckFile(file); } catch { return null; }
  if (!f || f.error) return null;
  const picks = (commanders || []).filter(Boolean);
  if (sameList(f.text, picks.length ? (await textWithCommanders(text, picks, format)).text : text)) return { base: f.text, same: true };
  return typeof base === 'string' && sameList(f.text, base) ? { base, same: false } : sameList(f.text, text) ? { base: f.text, same: false } : null;
}

// ------------------------------------------------------------------ deck metadata cache (per file)
const META_KEY = 'stackwise.deckmeta.v1';
// 2026-12-17 speed: parsed once per change, not once per tile (a 120-deck library parsed the whole key ~250 times a draw)
let metaRaw, metaAll = {};
export const deckMeta = file => {
  let raw = null;
  try { raw = localStorage.getItem(META_KEY); } catch { /* blocked */ }
  if (raw !== metaRaw) { metaRaw = raw; try { metaAll = (raw && JSON.parse(raw)) || {}; } catch { metaAll = {}; } }
  return metaAll[file] || null;
};
export function setDeckMeta(file, meta) {
  if (!file) return;
  const all = readJson(META_KEY, {});
  all[file] = Object.assign({}, all[file], meta, { at: Date.now() });
  writeJson(META_KEY, all);
}

const BASICS = new Set(['plains', 'island', 'swamp', 'mountain', 'forest', 'wastes', 'snow-covered plains', 'snow-covered island',
  'snow-covered swamp', 'snow-covered mountain', 'snow-covered forest']);

/** 0.3.3: a Constructed list: 60 to 99 cards in the main deck with a card (not a basic land) in three or more copies. */
function constructed(r) {
  const n = new Map();
  for (const l of r.lines || []) if (l.ok && l.name && l.section !== 'sideboard' && !BASICS.has(l.name.toLowerCase())) n.set(l.name, (n.get(l.name) || 0) + (l.count || 1));
  return r.mainCards >= 60 && r.mainCards < 100 && [...n.values()].some(k => k >= 3);
}

/** R8: the most-played card of a list (basic lands left out) from /api/check's lines: the picture of a 60-card deck. */
function topCards(r) {
  const n = new Map();
  for (const l of r.lines || []) {
    if (!l.ok || !l.name || BASICS.has(l.name.toLowerCase())) continue;
    n.set(l.name, (n.get(l.name) || 0) + (l.count || 1));
  }
  return [...n].sort((a, b) => b[1] - a[1]).map(x => x[0]);
}

/**
 * Fill in commander(s) / colors / card count (and, R8, the most-played card of decks without a commander) for deck
 * files we haven't seen yet, one at a time in the background (Home, Deck Library, Play setup). onUpdate(file) after
 * each file; alive() false stops the loop. Metadata v3 = has commanders[] and top, read from the file itself (0.3.3:
 * v2 entries could carry a Deck Lab edit that was never saved, so every file is read once more).
 */
export async function fillDeckMeta(files, onUpdate, alive = () => true) {
  for (const f of files) {
    if (!alive()) return;
    const known = deckMeta(f);
    const complete = known && known.v >= 3;
    if (complete && (known.colors != null || !known.commander)) continue;
    try {
      let meta, commanders, top = [];
      if (complete) {   // seen before, but colors need /api/card: try again (the server may have it now)
        meta = { ...known };
        commanders = known.commanders || [known.commander];
      } else {
        const d = await api.deckFile(f);
        if (d.error || !d.text) { setDeckMeta(f, { cards: 0, v: 3 }); continue; }
        const r = await api.check(d.text, 'commander', []);
        commanders = r.commanders || [];
        top = commanders.length ? [] : topCards(r);
        // R15 screens-firstrun: the deck's own count (main deck + commanders), not its sideboard / companion as well
        const cards = typeof r.mainCards === 'number' ? r.mainCards + commanders.length : r.cards;
        meta = { cards, commander: commanders[0] || null, commanders, top: top[0] || null, sixty: !commanders.length && constructed(r), v: 3 };
      }
      // colour identity: the commanders' (Commander decks) or the most-played cards' colours (others)
      const from = meta.commander ? commanders : top.slice(0, 12);
      if (from.length) {
        try {
          const ids = new Set();
          for (const c of from) { const card = await lookupCard(c); (meta.commander ? (card.identity || card.colors || []) : (card.colors || [])).forEach(x => ids.add(x)); }
          meta.colors = 'WUBRG'.split('').filter(x => ids.has(x)).join('');
        } catch { /* no /api/card yet: art and name only */ }
      }
      setDeckMeta(f, meta);
      if (!alive()) return;
      onUpdate && onUpdate(f);
    } catch (e) {
      if (e.kind === 'offline') return;
    }
  }
}

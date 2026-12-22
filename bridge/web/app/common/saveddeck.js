// Proliferate: a saved deck picked for a seat (an AI rival in Play setup, Test vs AI): what the check says about its file, and
// the lines both screens use. The FILE is remembered and played, never a copy of its list: a deck edited later is played as
// it is then. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api } from './api.js';
import { esc, deckTitle } from './ui.js';
import { makeDeckEditor } from './deckeditor.js';

/** Picker rows for deck files; two files with one name (.txt and .dck) show their type. */
export function deckItems(files) {
  const n = new Map();
  for (const f of files) { const k = deckTitle(f).toLowerCase(); n.set(k, (n.get(k) || 0) + 1); }
  return files.map(f => ({ value: f, label: deckTitle(f) + (n.get(deckTitle(f).toLowerCase()) > 1 ? ` (.${f.split('.').pop().toLowerCase()})` : '') }));
}
/** A remembered deck is gone: its seat plays a random precon. */
export const goneLine = (title, seat = 'this seat') => `${title} is not here any more, so ${seat} plays a random precon.`;
/** The cards of a precon Forge's AI never casts (AI:RemoveDeck:All), or '' for none. */
export const skipsLine = (who, list) => !Array.isArray(list) || !list.length ? ''
  : `${who}'s AI never casts ${list.length === 1 ? 'this card' : `these ${list.length} cards`} of the precon: ${list.join(', ')}. Strong AI (slower) may still use ${list.length === 1 ? 'it' : 'them'}.`;
/** The server's answer for a deck file that is not there (renamed or deleted). */
export const isGone = f => !!f && /^no such deck file/i.test(String(f.error || ''));

/**
 * What a saved deck's file says when it is checked for a format: the same lines as under a pasted list, but nothing to edit
 * (the Deck Lab does that). notesOnly = only the notes about cards that are not in the deck.
 * Returns {show(file), recheck(), read()}; read() reads the file again: {gone} | {error} | {result, text}.
 */
export function savedDeckView(root, { format, notesOnly = false, onGone } = {}) {
  let file = null, seq = 0;
  const ed = makeDeckEditor(root, { format, view: notesOnly ? 'notes' : 'all', live: false });
  root.hidden = true;
  root.addEventListener('click', e => {
    if (e.target.closest('[data-openlab]') && file) import('../views/home.js').then(m => m.openInLab({ file }));
  });
  async function read() {
    const my = ++seq, want = file;
    if (!want) return { gone: true };
    let f;
    try { f = await api.deckFile(want); } catch (e) { f = { error: e.message }; }
    if (my !== seq) return { stale: true };
    if (!f || f.error) {
      root.hidden = notesOnly;
      ed.setText('');
      root.querySelector('.status').innerHTML = isGone(f) ? '' : `<span class="chip bad">${esc((f && f.error) || 'Could not read that deck.')}</span>`;
      if (isGone(f)) { root.hidden = true; onGone && onGone(want); return { gone: true }; }
      return { error: (f && f.error) || 'Could not read that deck.' };
    }
    if (!notesOnly) root.hidden = false;
    ed.setText(f.text || '');
    const result = await ed.check();
    if (my !== seq) return { stale: true };
    if (notesOnly) root.hidden = !!ed.error || !((result && result.notes) || []).length;   // nothing to say: no empty space either
    return ed.error ? { error: ed.error.message } : { result, text: f.text || '' };
  }
  return {
    show(f) { if (notesOnly || f !== file) root.hidden = true; file = f || null; seq++; if (!file) { root.hidden = true; ed.setText(''); return Promise.resolve(null); } return read(); },
    recheck: () => (file ? read() : Promise.resolve(null)),
    read,
  };
}

/** For a screen with many decks (the tournament): what there is to say about one saved deck, in one line, '' = nothing, null = it could not be read. */
export async function savedDeckLine(file) {
  try {
    const f = await api.deckFile(file);
    if (!f || f.error) return null;
    const r = await api.check(f.text || '', 'commander', []);
    if (!r || r.error) return null;
    return [...(r.notes || []), ...(r.issues || []).filter(i => i.kind === 'size').map(i => i.text)].filter(Boolean).join(' ');
  } catch { return null; }
}

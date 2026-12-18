// Proliferate: "Share deck" (R21 connect). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later. The deck list leaves as plain text: in the phone app
// through Android's share sheet (window.ProliferateHost.share, MainActivity), on a PC onto the clipboard. The other
// device takes it in with Deck Library > Import list (paste), or the phone app's own "share to Proliferate".
import { esc, toast, dialog } from './ui.js';
import { api } from './api.js';

/** The text that is shared: a "// Proliferate deck: Name" line (a comment to every importer; Import list takes the name
 *  from it), then the list as written. */
export function shareText(name, text) {
  const body = String(text || '').replace(/\r\n?/g, '\n').trim();
  const n = String(name || '').replace(/[\r\n]/g, ' ').trim();
  return (n ? `// Proliferate deck: ${n}\n` : '') + body + '\n';
}

/** Share a deck list (name, text). */
export async function shareDeck(name, text) {
  if (!String(text || '').trim()) { toast('This deck has no cards to share yet.', 'bad'); return false; }
  const out = shareText(name, text);
  const host = window.ProliferateHost;
  if (host && typeof host.share === 'function') {   // the phone app: Android's share sheet
    try { host.share(name || 'Deck', out); return true; } catch { /* fall back to the clipboard */ }
  }
  // R29 screens (p3): a phone's browser has its own share sheet (the desktop keeps the clipboard)
  if (document.documentElement.classList.contains('phone') && typeof navigator.share === 'function') {
    try { await navigator.share({ title: name || 'Deck', text: out }); return true; } catch (e) { if (e && e.name === 'AbortError') return false; /* else the clipboard */ }
  }
  try {
    await navigator.clipboard.writeText(out);
    toast('Deck list copied. On your other device: Deck Library › Import list, then paste.', 'good', 6000);
    return true;
  } catch {
    // no clipboard (permission or an old browser): show the list to copy by hand
    await dialog({ title: 'Share deck', wide: true,
      body: `<p>Copy this list, then on your other device open <b>Deck Library › Import list</b> and paste it.</p>
        <textarea rows="14" readonly spellcheck="false" aria-label="Deck list" style="width:100%">${esc(out)}</textarea>`,
      buttons: [{ label: 'Done', value: true, kind: 'primary' }] });
    return false;
  }
}

/** Share one of your deck files (as the Deck Library menu sees it). */
export async function shareDeckFile(file, name) {
  try {
    const r = await api.deckFile(file);
    if (!r || r.error) throw new Error((r && r.error) || 'Could not read the deck.');
    return shareDeck(name || r.name, r.text);
  } catch (e) { toast(e.message, 'bad'); return false; }
}

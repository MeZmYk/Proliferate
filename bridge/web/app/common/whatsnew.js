// Proliferate: the one-time "What's new" panel after an update (0.3.2). Copyright (C) 2026 Smiles; see NOTICE.md.
// GPL-3.0-or-later.
//
// Owner (2026-12-21): "once it's been updated, just let them know that it's with their next use. Show like this version
// happened and then release notes, and then they can just click out of that and it won't be shown again."
//   - Shown once, on the first start of a version this person has not seen yet (the Store's silent updates included).
//   - Never on a fresh install: someone new gets the first-run tour; the version is only recorded.
//   - Never during a game or on top of another dialog or the tour: it waits for a calm moment.
//   - The seen version is localStorage "app.whatsNewSeen" (common/prefsync.js mirrors app.* keys into prefs.json, so the
//     app's own window profile keeps it).
import { get } from './api.js';
import { dialog, esc } from './ui.js';
import { notesHtml } from './updates.js';
import { sessionCount } from './store.js';
import { gameMounted } from './game.js';

export const SEEN_KEY = 'app.whatsNewSeen';

const store = {
  get: k => { try { return localStorage.getItem(k); } catch { return null; } },
  set: (k, v) => { try { localStorage.setItem(k, v); } catch { /* storage blocked */ } },
};

/**
 * The parts of a version's release notes that matter after updating: what's new and what's fixed. The download and
 * install instructions (and the title, which the panel shows itself) are for people who have not updated yet.
 */
export function afterUpdateNotes(md) {
  const lines = String(md || '').replace(/\r/g, '').split('\n');
  if (lines.length && /^#{1,3}\s/.test(lines[0])) lines.shift();
  const paras = lines.join('\n').split(/\n\s*\n/).map(p => p.trim()).filter(Boolean);
  const first = paras.findIndex(p => /^(New|Fixed|Changed|Improved)\b[^\n]*:\s*(\n|$)/.test(p));
  const kept = (first >= 0 ? paras.slice(first) : paras)
    .filter(p => !/^\*\*To install:\*\*/.test(p) && !/^Something not working\?/.test(p));
  return kept.join('\n\n');
}

/**
 * Whether this start should show the panel: "show", "record" (a fresh install or no notes: remember the version
 * quietly) or "none" (seen already). Pure, for tests.
 */
export function decide({ version, seen, returning, notes }) {
  if (!version || /dev/.test(version)) return 'none';
  if (seen === version) return 'none';
  if (seen == null && !returning) return 'record';
  if (!afterUpdateNotes(notes).trim()) return 'record';
  return 'show';
}

function calm() {
  if (gameMounted()) return false;
  if (document.querySelector('dialog[open]')) return false;
  if (document.querySelector('.tour-layer')) return false;   // the first-run tour (common/tour.js)
  return true;
}

async function check(tries = 0) {
  let info;
  try { info = await get('/api/whatsnew'); } catch { if (tries < 5) setTimeout(() => check(tries + 1), 5000); return; }
  const version = info && info.version, notes = info && info.notes;
  const seen = store.get(SEEN_KEY);
  const returning = !!store.get('app.tourSeen') || sessionCount() > 1;
  const what = decide({ version, seen, returning, notes });
  if (what === 'none') return;
  if (what === 'record') { store.set(SEEN_KEY, version); return; }
  if (!calm()) { if (tries < 60) setTimeout(() => check(tries + 1), 15000); return; }
  // seen as soon as it is on screen: once means once, also when the app is quit with the panel open (and no reliance on
  // the dialog's close event, which a browser may hold back for a background tab)
  store.set(SEEN_KEY, version);
  await dialog({
    title: `What's new in Proliferate ${version}`, wide: true,
    body: `<p style="margin-top:0">You're now on <b>Proliferate ${esc(version)}</b>. Here's what changed:</p>${notesHtml(afterUpdateNotes(notes))}
      <p class="small dim" style="margin-bottom:0">This shows once after each update.</p>`,
    buttons: [{ label: 'Got it', value: true, kind: 'primary' }],
  });
}

export function initWhatsNew() {
  if (document.documentElement.classList.contains('android')) return;   // the phone app updates through its own store page
  setTimeout(() => check(), 2500);   // after the first screen has settled (and the tour has had its chance to open)
}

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
// 0.3.3 (owner): only the big points, grouped by idea. A release's notes start with a section "## In short"; the panel shows
//   that section and a link to the full notes. Notes without it (0.3.2 and older) are shown as before.
import { get } from './api.js';
import { dialog, esc } from './ui.js';
import { notesHtml } from './updates.js';
import { sessionCount } from './store.js';
import { gameMounted, gameState } from './game.js';

export const SEEN_KEY = 'app.whatsNewSeen';

const store = {
  get: k => { try { return localStorage.getItem(k); } catch { return null; } },
  set: (k, v) => { try { localStorage.setItem(k, v); } catch { /* storage blocked */ } },
};

/** The full notes of a version: its release page (the release exists before anybody can have the version). */
export const fullNotesUrl = version => `https://github.com/cmiles7888/Proliferate/releases/tag/v${encodeURIComponent(version)}`;

/** The section under "## In short" (up to the next heading), or "" when the notes have none. */
export function inShort(md) {
  const lines = String(md || '').replace(/<!--[\s\S]*?-->/g, '').replace(/\r/g, '').split('\n');
  const from = lines.findIndex(l => /^#{2,3}\s+In short\s*$/i.test(l));
  if (from < 0) return '';
  const to = lines.findIndex((l, i) => i > from && /^#{1,3}\s/.test(l));
  return lines.slice(from + 1, to < 0 ? undefined : to).map(l => l.trimEnd()).join('\n').trim();
}

/**
 * The parts of a version's release notes that matter after updating: what's new and what's fixed. The download and
 * install instructions (and the title, which the panel shows itself) are for people who have not updated yet.
 */
export function afterUpdateNotes(md) {
  const short = inShort(md);
  if (short) return short;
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
  if (gameMounted() || /^#\/?game/.test(location.hash)) return false;   // also while the table is still loading
  // Play was pressed: a game is starting (Play setup, Home's quick start; the Deck Lab's "Watch a game" shows no spinner).
  // Not ":disabled" for the first three: Play setup's summary() can enable them again while the start goes on
  if (document.querySelector(':is(#start, #watchAi, [data-quick]) .spinner, #watchGame:disabled')) return false;
  if (document.querySelector('dialog[open]')) return false;
  if (document.querySelector('.tour-layer')) return false;   // the first-run tour (common/tour.js)
  return true;
}

/** Calm, and the server has no game going either (Home may be about to bring its table back). */
async function quiet() { return calm() && (await gameState()).kind !== 'running' && calm(); }

let returning = false;   // read at the start, before the tour's question can be answered (that sets app.tourSeen)

// 0.3.3: it waits as long as it takes (it stopped after 15 minutes: a longer game, and the panel came one start later).
// One chain: every check ends it or sets the one next check. missed: answers missed in a row; they end it only at the start
async function check(tries = 0, missed = 0) {
  let info;
  try { info = await get('/api/whatsnew'); } catch { if (tries || missed < 5) setTimeout(() => check(tries, missed + 1), tries ? 30000 : 5000); return; }
  const version = info && info.version, notes = info && info.notes;
  const seen = store.get(SEEN_KEY);
  const what = decide({ version, seen, returning, notes });
  if (what === 'none') return;
  if (what === 'record') { store.set(SEEN_KEY, version); return; }
  if (!(await quiet())) { setTimeout(() => check(tries + 1), tries < 60 ? 15000 : 30000); return; }
  // seen as soon as it is on screen: once means once, also when the app is quit with the panel open (and no reliance on
  // the dialog's close event, which a browser may hold back for a background tab)
  store.set(SEEN_KEY, version);
  await dialog({
    title: `What's new in Proliferate ${version}`, wide: true,
    body: `<p style="margin-top:0">You're now on <b>Proliferate ${esc(version)}</b>. Here's what changed:</p>${notesHtml(afterUpdateNotes(notes))}
      <p style="margin-bottom:0"><a href="${esc(fullNotesUrl(version))}" target="_blank" rel="noopener">Read the full notes</a> <span class="small dim">This shows once after each update.</span></p>`,
    buttons: [{ label: 'Got it', value: true, kind: 'primary' }],
    onOpen: d => {
      d.querySelector('[data-primary]').focus({ preventScroll: true });   // not the link: Enter closes, and the list starts at its top
      // a click beside the panel closes it too: one that began there (not a drag out of the text), and not one meant for
      // the screen under it just as the panel came up
      const opened = Date.now(); let beside = false;
      d.addEventListener('pointerdown', e => { beside = e.target === d && Date.now() - opened > 700; });
      d.addEventListener('click', e => { if (beside && e.target === d) d.close(); });
    },
  });
}

export function initWhatsNew() {
  if (document.documentElement.classList.contains('android')) return;   // the phone app updates through its own store page
  returning = !!store.get('app.tourSeen') || sessionCount() > 1;   // shell.js has counted this start already
  setTimeout(() => check(), 2500);   // after the first screen has settled (and the tour has had its chance to open)
}

// Proliferate: server API helper. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Same-origin by default. For development from another port, open the app with ?api=http://127.0.0.1:7778
// (the tester server sends no CORS headers, so a same-origin proxy is the reliable way to develop).

const param = new URLSearchParams(location.search).get('api');
export const API_BASE = (param || '').replace(/\/+$/, '');

export class ApiError extends Error {
  constructor(message, kind, status) { super(message); this.kind = kind; this.status = status; }
}

/** Absolute URL for a server path ("/api/x" -> base + "/api/x"). */
export const url = path => API_BASE + path;

/** 0.3.3 (hunt): when to ask again after `missed` answers in a row did not come: 2 s, 4 s, 8 s, then every 15 s. A screen that
 *  follows a job must always set its next look, also after a miss: one lost answer froze it for good. */
export const askAgainIn = missed => Math.min(15000, 2000 * 2 ** Math.min(missed, 3));

const FRIENDLY = {
  '/api/deck/save': 'Saving decks needs a newer server (route /api/deck/save is not available yet).',
  '/api/card': 'Card details need a newer server (route /api/card is not available yet).',
  '/api/game/start': 'Live games need a newer server (route /api/game/start is not available yet). Deck testing still works.',
  '/api/game/status': 'Game status needs a newer server (route /api/game/status is not available yet).',
  '/api/game/stop': 'Stopping games needs a newer server (route /api/game/stop is not available yet).',
  '/api/deck/open-folder': 'Opening the folder needs a newer server (restart Proliferate).',
  '/api/run/cancel': 'Cancelling a test needs a newer server (restart Proliferate).',
  '/api/deck/rename': 'Renaming decks needs a newer server (restart Proliferate).',
  '/api/deck/delete': 'Deleting decks needs a newer server (restart Proliferate).',
  '/api/deck/restore': 'Restoring decks needs a newer server (restart Proliferate).',
};

async function request(path, opts = {}) {
  let res;
  try {
    res = await fetch(url(path), opts);
  } catch (e) {
    throw new ApiError(`Can't reach the Proliferate server${API_BASE ? ' at ' + API_BASE : ''}. Is it running?`, 'offline');
  }
  if (res.status === 404) {
    const key = path.split('?')[0];
    throw new ApiError(FRIENDLY[key] || `The server doesn't know ${key} (404).`, 'missing', 404);
  }
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    throw new ApiError(`Server error ${res.status}${text ? ': ' + text.slice(0, 200) : ''}`, 'server', res.status);
  }
  const type = res.headers.get('content-type') || '';
  if (!type.includes('json')) {
    const text = await res.text();
    try { return JSON.parse(text); } catch { throw new ApiError(`Unexpected reply from ${path}`, 'server', res.status); }
  }
  const json = await res.json();
  for (const f of answered) { try { f(path, json); } catch { /* only listening */ } }
  return json;
}
/** 0.3.3: hears every answer of the server: f(path, json) (common/leaveguard.js follows running tests that way). */
const answered = new Set();
export const onAnswer = f => { answered.add(f); };

export const get = path => request(path);
// No Content-Type header: a "simple" request, exactly like the old tester page (the server reads the raw body).
export const post = (path, body) => request(path, { method: 'POST', body: JSON.stringify(body ?? {}) });

// ------------------------------------------------------------------ typed helpers
const unexpected = () => new ApiError('Unexpected reply from /api/check', 'server');
/** 0.3.3: something that says nothing about the list is no answer: it never counts as "the list has problems". */
const checked = r => { if (r && Array.isArray(r.lines)) return r; throw r && r.error ? new ApiError(String(r.error), 'server') : unexpected(); };
export const api = {
  decks: () => get('/api/decks'),
  deckFile: name => get('/api/deckfile?name=' + encodeURIComponent(name)),
  check: (text, format, commanders = [], name, extra = {}) => post('/api/check', { text, format, commanders, name, ...extra }).then(checked, e => { throw e instanceof SyntaxError ? unexpected() : e; }),   // 2026-12-17: extra = {houseRules}
  run: body => post('/api/run', body),
  status: () => get('/api/status'),
  saveDeck: (name, text, overwrite = false) => post('/api/deck/save', { name, text, overwrite }),
  card: name => get('/api/card?name=' + encodeURIComponent(name)),
  gameStart: body => post('/api/game/start', body),
  gameStatus: () => get('/api/game/status'),
  gameStop: () => post('/api/game/stop', {}),
  openDeckFolder: () => post('/api/deck/open-folder', {}),
  cancelRun: () => post('/api/run/cancel', {}),
  testHistory: id => get('/api/test-history' + (id ? '?id=' + encodeURIComponent(id) : '')),   // 0.3.2: Past runs
  // R8: rename never overwrites; delete moves the file to the decks folder's .trash; restore brings it back
  renameDeck: (from, to) => post('/api/deck/rename', { from, to }),
  deleteDeck: file => post('/api/deck/delete', { file }),
  restoreDeck: trashed => post('/api/deck/restore', { trashed }),
};

/** /api/decks, waiting while Forge loads its card database (ready:false). onWait(seconds) is called while waiting. */
export async function decksWhenReady(onWait, maxSeconds = 180) {
  for (let i = 0, missed = 0; ; i++) {
    let r;
    // 0.3.3 (hunt): one missed answer in the middle of the wait ended it, and the screen kept its error
    try { r = await api.decks(); missed = 0; } catch (e) {
      if (!i || e.kind === 'missing' || ++missed > 4) throw e;
      await new Promise(res => setTimeout(res, askAgainIn(missed - 1)));
      continue;
    }
    if (r.ready) return r;
    if (i >= maxSeconds) throw new ApiError('The card database is taking unusually long to load.', 'server');
    onWait && onWait(i);
    await new Promise(res => setTimeout(res, 1000));
  }
}

let decksCache = null;
// R9c: the last deck list, so Home can draw your decks at once while Forge is still loading its cards (8-10 s).
const SNAP_KEY = 'stackwise.homeDecks';
function saveSnapshot(r) {
  try { localStorage.setItem(SNAP_KEY, JSON.stringify({ mine: r.mine || [], preconCount: (r.precons || []).length })); } catch { /* full */ }
}
/** The deck list from the last time the server answered ({mine, precons (length only)}), or null. */
export function decksSnapshot() {
  try {
    const s = JSON.parse(localStorage.getItem(SNAP_KEY) || 'null');
    return s && Array.isArray(s.mine) ? { mine: s.mine, precons: new Array(s.preconCount || 0), snapshot: true } : null;
  } catch { return null; }
}
/**
 * R14 final: a deck file edited outside the app (Notepad) after its tile metadata was worked out drops that metadata,
 * so the tile shows the new commander / colours. mtimes = {file: last modified ms} from /api/decks. The key is
 * decksave.js's META_KEY (not imported: decksave imports this module).
 */
function pruneDeckMeta(mtimes) {
  if (!mtimes) return;
  try {
    const all = JSON.parse(localStorage.getItem('stackwise.deckmeta.v1') || '{}');
    let changed = false;
    for (const [f, m] of Object.entries(all)) if (mtimes[f] && m && m.at && mtimes[f] > m.at + 2000) { delete all[f]; changed = true; }
    if (changed) localStorage.setItem('stackwise.deckmeta.v1', JSON.stringify(all));
  } catch { /* storage unavailable */ }
}
/** Shared /api/decks answer (my decks + precons); force = list the folder again (after a save). */
export function decks(force = false, onWait) {
  if (force || !decksCache) {
    decksCache = decksWhenReady(onWait).then(r => { saveSnapshot(r); pruneDeckMeta(r.mtimes); return r; }).catch(e => { decksCache = null; throw e; });
  }
  return decksCache;
}

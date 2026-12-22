// Proliferate: settings and small persistent state (localStorage). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//   "app.settings"   shell preferences (donation links, display, accessibility)
//   "play.settings"  table preferences, same shape as bridge/web/play/play.js DEFAULTS (the table reads it)
//   "stackwise.*"    small state (recent decks, drafts, lobby, ...). The app was called Stackwise before 0.2.0;
//                    these storage keys (and the "stackwise-audio" event) keep the old prefix ON PURPOSE so existing
//                    users keep their state. Do not rename them.

const read = (key, fallback) => {
  try { const v = localStorage.getItem(key); return v == null ? fallback : JSON.parse(v); } catch { return fallback; }
};
const write = (key, value) => { try { localStorage.setItem(key, JSON.stringify(value)); } catch { /* storage full or blocked */ } };

// ------------------------------------------------------------------ table preferences (play.settings)
export const PLAY_DEFAULTS = {
  stops: { enabled: true, myStops: ['MAIN1', 'MAIN2'], theirStops: [], stopWhenTargeted: true, stopWhenAttacked: true,
           stopOnMassEffects: true, stopBeforeMyTurn: true, stopOnEveryOpponentSpell: false, endTurnInterrupts: true, aiPaceMs: 600, oppPace: 'normal' },
  autoPay: true,
  commanderHome: true,
  remembered: {},
  rememberedOrders: {},
};

export function loadPlaySettings() {
  const s = Object.assign(structuredClone(PLAY_DEFAULTS), read('play.settings', {}));
  s.stops = Object.assign(structuredClone(PLAY_DEFAULTS.stops), s.stops || {});
  return s;
}
export function savePlaySettings(s) { write('play.settings', s); }

// ------------------------------------------------------------------ shell preferences (app.settings)
// 2026-12-20 owner: the way back to the Proliferate YouTube channel (Home, About & Help, Support, What's new and the
// walkthrough prompt, common/welcome.js). Plain links that open only when clicked; no embeds, nothing is counted.
export const YOUTUBE_CHANNEL_URL = 'https://www.youtube.com/@ProliferateMTG';
// The 3-minute how-to video (unlisted on the Proliferate channel).
export const WALKTHROUGH_URL = 'https://youtu.be/RpMZd9-9kKg';

export const KOFI_PLACEHOLDER = 'https://ko-fi.com/';
export const SPONSORS_PLACEHOLDER = 'https://github.com/sponsors/';

export const APP_DEFAULTS = {
  donateUrl: 'https://ko-fi.com/smiles7888',   // the owner's Ko-fi page (primary; 2026-12-10)
  sponsorsUrl: SPONSORS_PLACEHOLDER, // GitHub Sponsors (backup)
  showSupportBanner: true,
  animSpeed: 1,                      // 0.5 | 1 | 2 | 0 (instant)
  cmdEntrance: 'full',               // R19 commander: 'full' | 'short' | 'off' (table/commander-fx.js)
  reducedMotion: 'system',           // 'system' | 'on' | 'off'
  cardSize: 'md',                    // 'sm' | 'md' | 'lg'
  palette: 'default',                // 'default' | 'cb'
  textSize: '100',                   // R10: '100' | '115' | '130' (common/a11y.css, <html data-text-size>)
  highContrast: false,               // R10: <html class="high-contrast"> (common/a11y.css)
  onlineInsights: null,              // R13: Deck Lab "Online deck insights" (common/insights.js): null = not asked yet, true/false
  sound: false,
};

export function loadAppSettings() { return Object.assign({}, APP_DEFAULTS, read('app.settings', {})); }
export function saveAppSettings(s) { write('app.settings', s); applyA11y(s); }

/**
 * R10 value pack: Settings › Display "Text size" and "High contrast" as attributes on <html>, read by common/a11y.css
 * (shell and game table): data-text-size="115|130" (none at 100%) and the class "high-contrast". Runs when this module
 * loads (the shell imports it first) and on every settings save, so it needs nothing from the shell.
 */
export function applyA11y(s = loadAppSettings()) {
  const root = document.documentElement;
  const size = String(s.textSize || '100');
  if (size === '115' || size === '130') root.dataset.textSize = size; else delete root.dataset.textSize;
  root.classList.toggle('high-contrast', !!s.highContrast);
}
try { applyA11y(); } catch { /* no document (tests) */ }

/** A donation link counts as "set" when it has an account name after the site (not the bare placeholder). */
export function linkIsSet(url, placeholder) {
  try {
    const u = new URL(url);
    if (u.protocol !== 'https:') return false;
    const ph = new URL(placeholder);
    if (u.host !== ph.host) return true;   // some other https page the owner chose
    return u.pathname.replace(/\/+$/, '').length > ph.pathname.replace(/\/+$/, '').length;
  } catch { return false; }
}

// ------------------------------------------------------------------ sessions + support banner
/** Counts app launches (once per browser-tab session). */
export function countSession() {
  if (sessionStorage.getItem('stackwise.sessionCounted')) return read('stackwise.sessions', 0);
  sessionStorage.setItem('stackwise.sessionCounted', '1');
  const n = read('stackwise.sessions', 0) + 1;
  write('stackwise.sessions', n);
  return n;
}
export const sessionCount = () => read('stackwise.sessions', 0);
export const bannerDismissed = () => read('stackwise.bannerDismissed', false);
export const dismissBanner = () => write('stackwise.bannerDismissed', true);
export const resetBanner = () => { write('stackwise.bannerDismissed', false); };

// ------------------------------------------------------------------ recent decks + deck lab draft
/** Recent decks: [{file?, name, text?, at}] newest first. */
export function recentDecks() { return read('stackwise.recent', []); }
export function pushRecent(entry) {
  // 0.3.3 (hunt): a saved deck played with unsaved changes (entry.from = its file) is one tile, not two: it takes the place of
  // the deck's own tile. The other way round both stay: the edited list may exist nowhere else
  const list = recentDecks().filter(d => (entry.file ? d.file !== entry.file
    : entry.from ? d.from !== entry.from && d.file !== entry.from && d.name !== entry.name : d.name !== entry.name));
  list.unshift(Object.assign({}, entry, { at: Date.now() }));   // R15 table-polish (LO-19): "Play my last deck" passes the old entry: its time is now
  write('stackwise.recent', list.slice(0, 12));
}

/** The deck open in the Deck Lab: {name, file?, text, format, commanders}. */
export function loadDraft() { return read('stackwise.labDraft', null); }
export function saveDraft(d) { write('stackwise.labDraft', d); }

/** Last play setup (so the lobby remembers your choices). */
export function loadLobby() { return read('stackwise.lobby', null); }
export function saveLobby(l) { write('stackwise.lobby', l); }

// ------------------------------------------------------------------ R8: keep references in step with deck files
/** A deck file was renamed: recent decks, the Play lobby's deck and the Deck Lab draft follow it. */
export function moveDeckRefs(from, to, name) {
  write('stackwise.recent', recentDecks().map(d => (d.file === from ? { ...d, file: to, name } : d.from === from ? { ...d, from: to, name: editedName(name) } : d)));
  const lobby = loadLobby();
  if (lobby && (lobby.file === from || (lobby.textFrom && lobby.textFrom.file === from)))
    saveLobby({ ...lobby, ...(lobby.file === from ? { file: to } : {}), ...(lobby.textFrom && lobby.textFrom.file === from ? { textFrom: { ...lobby.textFrom, file: to } } : {}) });
  const draft = loadDraft();
  if (draft && draft.file === from) saveDraft({ ...draft, file: to, name });
  // 0.3.3 (hunt): a planned tournament, the Deck Lab's test rivals and the deck for a game with friends follow it too
  const tour = read('stackwise.tournamentOpts', null);
  if (tour && Array.isArray(tour.decks) && tour.decks.includes(from)) write('stackwise.tournamentOpts', { ...tour, decks: tour.decks.map(x => (x === from ? to : x)) });
  const test = read('stackwise.testOpts', null);
  if (test && Array.isArray(test.opps) && test.opps.includes(from)) write('stackwise.testOpts', { ...test, opps: test.opps.map(x => (x === from ? to : x)) });
  const online = read('app.online', null);
  if (online && [online.deck, online.guestDeck].includes('file:' + from))
    write('app.online', { ...online, ...(online.deck === 'file:' + from ? { deck: 'file:' + to } : {}), ...(online.guestDeck === 'file:' + from ? { guestDeck: 'file:' + to } : {}) });
}

/** A deck file was moved to the trash: forget it in recent decks, the lobby and the draft. Returns what to undo. */
export function dropDeckRefs(file) {
  const snapshot = { file, recent: recentDecks(), lobbyFile: (loadLobby() || {}).file, draftFile: (loadDraft() || {}).file };
  write('stackwise.recent', snapshot.recent.filter(d => d.file !== file));
  const lobby = loadLobby();
  if (lobby && lobby.file === file) saveLobby({ ...lobby, file: null });
  const draft = loadDraft();   // the Deck Lab keeps the list itself (unsaved), just not the link to the deleted file
  if (draft && draft.file === file) saveDraft({ ...draft, file: null });
  return snapshot;
}

/** Undo of dropDeckRefs (the file came back from the trash). */
export function restoreDeckRefs(s) {
  if (!s) return;
  const now = recentDecks();
  const back = s.recent.find(d => d.file === s.file);
  if (back && !now.some(d => d.file === s.file)) {
    const i = s.recent.indexOf(back);
    now.splice(Math.min(i, now.length), 0, back);
    write('stackwise.recent', now.slice(0, 12));
  }
  const lobby = loadLobby();
  if (lobby && s.lobbyFile === s.file && !lobby.file) saveLobby({ ...lobby, file: s.file });
  const draft = loadDraft();
  if (draft && s.draftFile === s.file && !draft.file) saveDraft({ ...draft, file: s.file });
}

/** Recent decks whose file is gone (deleted outside the app) are dropped; mine = the files that exist. */
/** R33 screens: take one unsaved deck (a precon or a pasted list you played) off Home's Recent decks; nothing is deleted. */
export function removeRecent(entry) {
  const same = d => !d.file && (d.precon || null) === (entry.precon || null) && d.name === entry.name;
  write('stackwise.recent', recentDecks().filter(d => !same(d)));
}

/** 0.3.3: a saved deck's name while its list has changes not saved yet (Play setup, Recent decks). */
export const editedName = title => `${title}, with unsaved changes`;
/** ... and those changes were saved: its Recent tile is the deck's own again. */
export function recentEditSaved(file, name) {
  const list = recentDecks(), i = list.findIndex(d => d.from === file);
  if (i < 0) return;
  const rest = list.filter(d => d.from !== file && d.file !== file);
  rest.splice(Math.min(i, rest.length), 0, { ...list[i], file, name, text: undefined, from: undefined });
  write('stackwise.recent', rest);
}

/** R33 screens: a recent unsaved deck was just saved as a file: the entry points at the file from now on. */
export function recentSaved(entry, file) {
  write('stackwise.recent', recentDecks().map(d => (!d.file && d.name === entry.name && (d.precon || null) === (entry.precon || null) ? Object.assign({}, d, { file, text: undefined }) : d)));
}

export function pruneRecent(mine) {
  const have = new Set(mine);
  const list = recentDecks();
  const kept = list.filter(d => !d.file || have.has(d.file));
  if (kept.length !== list.length) write('stackwise.recent', kept);
  return kept;
}

export { read as readJson, write as writeJson };

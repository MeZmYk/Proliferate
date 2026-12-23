// Proliferate: settings and small persistent state (localStorage). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//   "app.settings"   shell preferences (donation links, display, accessibility)
//   "play.settings"  table preferences, same shape as bridge/web/play/play.js DEFAULTS (the table reads it)
//   "stackwise.*"    small state (recent decks, drafts, lobby, ...). The app was called Stackwise before 0.2.0;
//                    these storage keys (and the "stackwise-audio" event) keep the old prefix ON PURPOSE so existing
//                    users keep their state. Do not rename them.

// 0.3.3 (lost data): with the browser's storage full or blocked, a new value was dropped without a word: the Deck Lab went on
// with the deck before, and Save put another list over it. Now the caches (card data and picture addresses, looked up again
// when needed) make room first; if that is not enough, the value is held in this window and the shell says so ("not-stored").
const held = new Map();   // key -> [value, what the storage has instead]; once that changes (another window), it counts again
const stored = key => { try { return localStorage.getItem(key); } catch { return null; } };
const current = key => {
  const v = stored(key), h = held.get(key);
  if (h && h[1] === v) return h[0];
  held.delete(key);
  return v;
};
const read = (key, fallback) => {
  try { const v = current(key); return v == null ? fallback : JSON.parse(v); } catch { return fallback; }
};
const write = (key, value) => {
  const text = JSON.stringify(value);
  for (const last of [false, true]) {
    try { localStorage.setItem(key, text); held.delete(key); return; } catch { /* full or blocked */ }
    if (!last) try { for (const k of Object.keys(localStorage)) if (/^stackwise\.(cards|img)\./.test(k)) localStorage.removeItem(k); } catch { /* blocked */ }
  }
  held.set(key, [text, stored(key)]);
  if (typeof window !== 'undefined' && window.dispatchEvent) window.dispatchEvent(new CustomEvent('not-stored', { detail: key }));
};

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
// ------------------------------------------------------------------ the AI opponents' names (fb-0148 "Are we able to rename the bots?")
export const AI_NAMES = ['Ashling', 'Brannoc', 'Corvina'];
const allDiffer = names => new Set(['you', 'your ai', ...names.map(n => n.toLowerCase())]).size === names.length + 2;
/** The three names, each the player's own when there is one. */
export function rivalNames() {
  const own = read('stackwise.aiNames', []), names = AI_NAMES.map((name, i) => cleanRival(Array.isArray(own) ? own[i] : '') || name);
  return allDiffer(names) ? names : [...AI_NAMES];
}
/** Letters, digits, spaces and ' . - only (the game log is read by these names), 18 at most. */
export const cleanRival = n => typeof n !== 'string' ? '' : n.replace(/[’‘]/g, "'").replace(/[^\p{L}\p{M}\p{N} '.-]/gu, '').replace(/\s+/g, ' ').trim().slice(0, 18).trim();
/** Saves seat i's name ('' = its own again). Returns '' or why not. */
export function renameRival(i, raw) {
  const n = cleanRival(raw), names = rivalNames();
  if (String(raw || '').trim() && !/[\p{L}\p{N}]/u.test(n)) return 'Use letters or numbers.';
  names[i] = n || AI_NAMES[i];
  if (!allDiffer(names)) return `${names[i]} is already at the table.`;
  write('stackwise.aiNames', names.map((v, j) => v === AI_NAMES[j] ? '' : v));
  return '';
}

/** fb-0153: their pictures (common/rivalpics.js), one per seat. */
export const savedPics = () => { const v = read('stackwise.aiPics', []); return Array.isArray(v) ? v : []; };
export const savePics = v => write('stackwise.aiPics', v);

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
  // (lost data) ... and an edited list of that deck this one was not developed from (started from the saved deck again, or not
  // known), or with another commander, is not an older version of it: it goes on as a list of its own
  const { over, ...own } = entry; entry = own;
  const all = entry.from ? keepOthers(recentDecks(), entry.from, { text: entry.text, line: entry.line, over, led: ledBy(entry) }) : recentDecks();
  const list = all.filter(d => (entry.file ? d.file !== entry.file
    : entry.from ? d.from !== entry.from && d.file !== entry.from && (d.file || d.from || !d.text || d.name !== entry.name || another(d, entry, over)) : d.from || d.name !== entry.name || another(d, entry, over)))   // (Krenko.dck and Krenko.txt: two decks, one name)
    .map(d => (entry.text && !d.file && !d.from && !entry.file && d.name === entry.name && another(d, entry, over) ? { ...d, name: freeName(d.name, [...all, entry]) } : d));
  list.unshift(Object.assign({}, entry, { at: Date.now() }));   // R15 table-polish (LO-19): "Play my last deck" passes the old entry: its time is now
  write('stackwise.recent', trim(list));
}

/**
 * 0.3.3 (lost data): is this pasted list another one than the list played now under the same name (its commander's)? Only a
 * list the new one was developed from (its mark, see goOn) is an older version; when that is not known, both stay.
 */
function another(d, entry, over) {
  if (!d.text) return false;
  if (!entry.text) return true;   // a precon of the same name: the changed list stays
  if (sameList(d.text, entry.text)) return !samePick(d, ledBy(entry));
  return !!d.kept || !olderLine(d, { line: entry.line, over, led: ledBy(entry) });
}
/** The same text with another commander picked beside it is another list. (Nobody known for the older one: nothing is lost.) */
const samePick = (d, led) => led == null || !ledBy(d) || ledBy(d) === led;
/** Is d an older version of the list with these marks? */
const olderLine = (d, now) => !!d.line && ledBy(d) === now.led && (d.line === now.line || (now.over || []).some(([l, t]) => l === d.line && d.at <= t));
/** A box's text is about to be replaced as a whole ("beforeinput", all of it selected or nothing there): the start of another list. */
export const startsOver = e => !/^(delete|history)/.test(e.inputType || '') && !e.target.selectionStart && e.target.selectionEnd === e.target.value.length;

/** Who leads a recent list, as one word to compare ('' = nobody, or not known). */
const ledBy = d => ((d.shown && d.shown.length ? d.shown : [d.commander]).filter(Boolean).map(n => String(n).toLowerCase()).sort().join('|'));
/** A mark for one line of changes, from opening a saved deck on: a list with the same mark is a newer version of it. */
const PAGE = Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
export const newLine = () => `${PAGE}-${Math.random().toString(36).slice(2, 9)}`;
/**
 * The mark {line, over} for going on with a list kept in {line, over}. A mark of another window (or from before a restart) is
 * not used on: that window may go on with it too. over = [mark, until when]: what was kept under those marks until then is
 * an older version of this list, and nothing later.
 */
export function goOn({ line, over } = {}, fresh = false) {
  if (line && !fresh && line.startsWith(PAGE + '-')) return { line, over };
  return { line: newLine(), over: line ? [...(over || []), [line, Date.now()]].slice(-8) : undefined };
}
/** 0.3.3: the same list (line ends and spaces at the end of a line aside). */
export function sameList(a, b) {
  const norm = t => String(t || '').replace(/\r/g, '').split('\n').map(l => l.trimEnd()).join('\n').trim();
  return norm(a) === norm(b);
}
/**
 * The recent decks before a list of `file` is played or saved: other unsaved lists of that file stay, under a name of their
 * own and no longer tied to the file. now = {text, line, over: its marks (goOn), led: its commanders (null = not known: the others stay)}.
 */
function keepOthers(list, file, now) {
  const older = d => (sameList(d.text, now.text) ? samePick(d, now.led) : olderLine(d, now));
  const stay = new Set(list.filter(d => d.from === file && d.text && !older(d)));
  if (!stay.size) return list;
  const title = f => f.replace(/\.(txt|dck|dec)$/i, '');
  // an older version of one that stays, put aside before: the newer one takes its place
  const rest = list.filter(d => d.file || d.from || !d.line || ![...stay].some(s => s.line === d.line && ledBy(s) === ledBy(d) && d.at <= s.at));
  const taken = new Set(rest.filter(d => !stay.has(d)).map(d => (d.file ? title(d.file) : String(d.name)).toLowerCase()));
  return rest.map(d => {
    if (!stay.has(d)) return d;
    const who = (d.shown && d.shown.length ? d.shown : [d.commander]).filter(Boolean).join(' + ');
    const base = looseName(title(file) + (who ? ` with ${who}` : ''));
    let name = base;
    for (let n = 2; taken.has(name.toLowerCase()); n++) name = `${base} ${n}`;
    taken.add(name.toLowerCase());
    return { ...d, name, from: undefined, base: undefined, of: file };   // of = the deck it was, for what goes when Recent is full (trim)
  });
}

/** The deck open in the Deck Lab: {name, file?, base?, line?, text, format, commanders}. base = what the file held when it was opened or last saved. */
export function loadDraft() { return read('stackwise.labDraft', null); }
export function saveDraft(d) { write('stackwise.labDraft', d); }

/** Last play setup (so the lobby remembers your choices). */
export function loadLobby() { return read('stackwise.lobby', null); }
export function saveLobby(l) { write('stackwise.lobby', l); }
/** fb-0024: the rules a Constructed deck is checked for ('modern'...; '' = any cards): common/legalin.js. */
export function loadLegalIn() { return read('stackwise.legalIn', ''); }
export function saveLegalIn(v) { write('stackwise.legalIn', v); }

// ------------------------------------------------------------------ R8: keep references in step with deck files
/** A deck file was renamed: recent decks, the Play lobby's deck and the Deck Lab draft follow it. */
export function moveDeckRefs(from, to, name) {
  write('stackwise.recent', recentDecks().map(d => (d.file === from ? { ...d, file: to, name } : d.from === from ? { ...d, from: to, name: editedName(name) } : d.of === from ? { ...d, of: to } : d)));
  const lobby = loadLobby();
  if (lobby && (lobby.file === from || (lobby.textFrom && lobby.textFrom.file === from)))
    saveLobby({ ...lobby, ...(lobby.file === from ? { file: to } : {}), ...(lobby.textFrom && lobby.textFrom.file === from ? { textFrom: { ...lobby.textFrom, file: to } } : {}) });
  const seats = loadLobby();   // 0.3.3: a rival's deck too
  if (seats && Array.isArray(seats.opps) && seats.opps.some(o => o && (o.file === from || o.lost === from)))
    saveLobby({ ...seats, opps: seats.opps.map(o => (!o ? o : { ...o, ...(o.file === from ? { file: to } : {}), ...(o.lost === from ? { lost: to } : {}) })) });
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
    write('stackwise.recent', trim(now));
  }
  const lobby = loadLobby();
  if (lobby && s.lobbyFile === s.file && !lobby.file) saveLobby({ ...lobby, file: s.file });
  const draft = loadDraft();
  if (draft && s.draftFile === s.file && !draft.file) saveDraft({ ...draft, file: s.file });
}

/** Recent decks whose file is gone (deleted outside the app) are dropped; mine = the files that exist. */
/** R33 screens: take one unsaved deck (a precon or a list never saved) off Home's Recent decks. Returns the way back (0.3.3: a list may exist nowhere else). */
export function removeRecent(entry) {
  const list = recentDecks();
  write('stackwise.recent', list.filter(d => !thisOne(d, entry)));
  return () => {
    const now = recentDecks();
    let back;
    list.forEach((d, i) => {
      if (!thisOne(d, entry) || now.some(x => thisOne(x, d))) return;
      back = d.text && !d.from ? { ...d, name: freeName(d.name, now) } : d;
      now.splice(Math.min(i, now.length), 0, back);
    });
    write('stackwise.recent', trim(now, back));
  };
}
/** Is d the recent entry this tile shows? Not by its name alone: another window may have put another list there under the same name. */
const thisOne = (d, e) => !d.file && (d.precon || null) === (e.precon || null) && d.name === e.name
  && (d.from || null) === (e.from || null) && (!e.text || (sameList(d.text, e.text) && ledBy(d) === ledBy(e)));
/**
 * 0.3.3 (lost data): a list about to lose its place (another one takes the Play box, another window's draft takes the Deck
 * Lab's) goes to the top of Recent decks as an unsaved list of its own. Blank, or there already: nothing. mark = one place
 * in one window: a newer version from there takes the older one's place. Returns true when a new tile was made.
 */
export function keepList({ text, commanders = [], shown = [], file = null, format = 'commander' }, mark = 'kept') {
  const picks = d => (d.commanders || []).filter(Boolean).map(n => String(n).toLowerCase()).sort().join('|'), own = { commanders };
  if (!String(text || '').trim()) return false;
  const all = recentDecks();
  if (all.some(d => d.text && sameList(d.text, text) && picks(d) === picks(own))) return false;
  const older = mark !== 'kept' && all.some(d => d.kept === mark && d.text);
  const list = older ? all.filter(d => d.kept !== mark || !d.text) : all;   // (one saved as a deck since stays)
  const who = (shown.length ? shown : commanders).filter(Boolean);
  const name = freeName(file ? looseName(file.replace(/\.(txt|dck|dec)$/i, '')) : who.join(' + ') || 'Pasted list', list);
  list.unshift({ text, name, format, commanders: commanders.filter(Boolean), commander: who[0], shown: who, kept: mark, of: file || undefined, at: Date.now() });
  write('stackwise.recent', trim(list));
  return !older;
}
/** The list kept under this mark is back in its own place. */
export function dropKept(mark) { write('stackwise.recent', recentDecks().filter(d => d.kept !== mark || !d.text)); }
/** A name no other recent list has: "Name", "Name 2", ... */
const freeName = (base, list) => {
  const taken = new Set(list.map(d => String(d.name).toLowerCase()));
  let name = base;
  for (let n = 2; taken.has(name.toLowerCase()); n++) name = `${base} ${n}`;
  return name;
};
/**
 * 0.3.3 (lost data): Recent decks keeps the last 12, and of the older ones the lists never saved (they may exist nowhere else),
 * up to 40. What goes when even that is full: the oldest tile of a saved deck or a precon; then the oldest tile of the deck with
 * the most unsaved lists; another deck's only unsaved list last. Never `keep` (what was just played or put there).
 */
const ROOM = 40;
function trim(list, keep = list[0]) {
  const all = list.filter((d, i) => i < 12 || (d.text && !d.file) || d === keep), deck = d => d.from || d.of || ledBy(d) || String(d.name).toLowerCase();
  const oldest = ok => { for (let i = all.length - 1; i >= 0; i--) if (all[i] !== keep && ok(all[i])) return i; return -1; };
  while (all.length > ROOM) {
    let i = oldest(d => !d.text || d.file);
    if (i < 0) {
      const n = new Map();
      for (const d of all) n.set(deck(d), (n.get(deck(d)) || 0) + 1);
      const most = Math.max(...all.filter(d => d !== keep).map(d => n.get(deck(d))));
      i = oldest(d => n.get(deck(d)) === most);
    }
    all.splice(i, 1);
  }
  return all;
}

/** 0.3.3: a saved deck's name while its list has changes not saved yet (Play setup, Recent decks). */
export const editedName = title => `${title}, with unsaved changes`;
/** ... and once the saved deck itself has changed (or is gone), its older list goes on under a name of its own. */
export const looseName = title => `${title} (edited)`;
/** A recent list with no tie to a deck (pasted, or from before 0.3.3) that is exactly this list: once saved, it is that deck. */
const copyOf = (d, text) => !d.file && !d.from && !!d.text && !!text && !(d.commanders || []).some(Boolean) && sameList(d.text, text);
/** ... and those changes were saved: its Recent tile is the deck's own again. */
export function recentEditSaved(file, name, { text, line, over, commanders = null } = {}) {
  // a list of that deck that is not an older version of the saved one was not saved with it: it stays
  const list = keepOthers(recentDecks(), file, { text, line, over, led: commanders && ledBy({ shown: commanders }) }), i = list.findIndex(d => d.from === file || copyOf(d, text));
  if (i < 0) { write('stackwise.recent', list); return; }
  const rest = list.filter(d => d.from !== file && d.file !== file && !copyOf(d, text));
  rest.splice(Math.min(i, rest.length), 0, { ...list[i], file, name, text: undefined, from: undefined, base: undefined, line: undefined });
  write('stackwise.recent', rest);
}

/** A list was saved as a deck it does not come from: its own Recent tile, if it has one, is that deck now. */
export function recentCopySaved(file, name, texts, commanders = null) {
  // 0.3.3 (hunt): also when it was an edited list of another deck, or had its commander picked beside it: the text before and after the pick
  const now = d => !d.file && !!d.text && texts.some(t => t && sameList(d.text, t)) && (!(d.commanders || []).some(Boolean) || (!!commanders && ledBy(d) === ledBy({ shown: commanders })));
  const list = recentDecks(), i = list.findIndex(now);
  if (i < 0) return;
  const rest = list.filter(d => d.file !== file && !now(d));
  rest.splice(Math.min(i, rest.length), 0, { ...list[i], file, name, text: undefined, from: undefined, base: undefined, line: undefined, kept: undefined });
  write('stackwise.recent', rest);
}

/** R33 screens: a recent unsaved deck was just saved as a file: the entry points at the file from now on. */
export function recentSaved(entry, file) {
  write('stackwise.recent', recentDecks().map(d => (thisOne(d, entry) ? Object.assign({}, d, { file, name: file.replace(/\.(txt|dck|dec)$/i, ''), text: undefined, from: undefined, base: undefined, line: undefined }) : d)));   // 0.3.3: a deck of its own now
}

export function pruneRecent(mine) {
  const have = new Set(mine);
  const list = recentDecks();
  const kept = list.filter(d => !d.file || have.has(d.file));
  if (kept.length !== list.length) write('stackwise.recent', kept);
  return kept;
}

export { read as readJson, write as writeJson };

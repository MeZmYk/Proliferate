// A seat's messages, as the server sent them, read by the table page's own code (cut out of table.js): its log, its "About you" notes,
// the away card, and the bug report exactly as the "Report a bug" button hands it over.  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//   node bridge/test/web/replay.mjs messages.json out.json     (the live tests of HiddenInfoTests.java start it this way)
// messages.json: {remote, away, messages: [...]}; {type: "serverLog", text} among them = "Save log" asked at that moment (only this computer's own page may).
// away: only the first and the last question are answered by hand (the page answers the others, as after End turn); "lost" = and nothing between them was heard.
// {type: "reload"} = the page is loaded again, with what it had put away in the browser; {type: "reload", empty: true} = with nothing.
// out.json: {reports: [{at, after, text}], feed: [...], log: [...], away: [...]}: a report at every question, and one after the game.
import fs from 'node:fs'; import os from 'node:os'; import path from 'node:path'; import { fileURLToPath, pathToFileURL } from 'node:url';

export async function replay(page, root, messages, { remote = false, away = false } = {}) {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r/g, '');
  const cut = (a, b, must = true) => { const i = src.indexOf(a), j = i < 0 ? -1 : src.indexOf(b, i); if (j < 0) { if (must) throw new Error(`table.js no longer has: ${i < 0 ? a : b}`); return ''; } return src.slice(i, j); };
  const line = a => cut(a, '\n'), within = (at, re) => { const m = re.exec(src.slice(src.indexOf(at))); if (!m || src.indexOf(at) < 0) throw new Error('table.js no longer has: ' + at); return m[0]; };
  // (an older page reads the address and the browser's store while it loads)
  const store = { getItem: () => null, setItem() {}, removeItem() {} }, was = Object.fromEntries(['fetch', 'innerWidth', 'innerHeight', 'location', 'navigator', 'localStorage', 'sessionStorage'].map(k => [k, Object.getOwnPropertyDescriptor(globalThis, k)]));
  const put = (k, value) => Object.defineProperty(globalThis, k, { value, configurable: true, writable: true });
  put('fetch', async u => ({ ok: true, status: 200, headers: { get: () => 'application/json' }, json: async () => ({ version: '0.0.0', os: 'Test' }), text: async () => '{}' })); put('innerWidth', 1); put('innerHeight', 1);
  if (!was.location) put('location', { hash: remote ? '#/r/ABCDEF' : '#/table', search: '', protocol: 'http:', host: 'localhost', origin: 'http://localhost', pathname: '/app/' }); if (!was.navigator) put('navigator', { platform: 'Test' });
  for (const k of ['localStorage', 'sessionStorage']) if (!was[k]) put(k, store);
  try { return await play(); } finally { for (const [k, d] of Object.entries(was)) if (d) Object.defineProperty(globalThis, k, d); else delete globalThis[k]; }
  async function play() {
  const U = await page('table/util.js'), { capFirst } = await page('table/decide.js'), L = await page('table/gamelog.js').catch(() => ({})), R = await page('common/bugreport.js');
  const box = { hidden: true, dataset: {}, style: {}, classList: { add() {}, remove() {}, contains: () => false }, querySelector: () => ({}) }, LOG = /addLog\(\[.*?\], ctx\.state\);/;
  const lib = { capFirst, esc: U.esc, cleanForge: U.cleanForge, reasonText: U.reasonText || (r => r), sameCard: U.sameCard, nameOrBack: U.nameOrBack || (c => c.name), seenHidden: U.seenHidden || (() => false), veil: U.veil || (() => {}),
    el: () => ({ classList: { contains: () => false } }), icon: () => '', sfx: {}, setTimeout: () => 0, clearTimeout: () => {}, sessionStorage: { setItem() {} }, root: { classList: { contains: () => false } }, box, logKey: '' };
  const button = /m\.reportBug\((\{.*?\})\)\)/.exec(src); if (!button) throw new Error('table.js no longer has the "Report a bug" button');
  const has = a => src.includes(a);
  const T = new Function(...Object.keys(lib), `
    const ctx = { state: null, prevState: null, decision: null, me: '', player: n => ctx.state?.players.find(p => p.name === n) }, logMode = 'me', feed = [], hits = [], said = [], $ = () => box;
    let logData = { sig: '', turn: 0, entries: [] }, logDirty = false, logSaveTimer = 1, logSoon = false, feedN = 0, feedUnread = 0, endTurnRun = null, lifeTurn, gameOver = false;
    const claimed = () => false, logSig = () => '', renderFeed = () => {}, toast = () => {}, say = t => said.push(t), refocus = () => {}, toggleFeed = () => {}, updateDock = () => {};
    ${has('const veiled = new Set()') ? 'const veiled = new Set();' : ''} let awayBase = null;
    ${has('const phasedOut =') ? line('const phasedOut =') : ''}
    ${has('const downNames =') ? cut('const downNames =', '\n  function addLog') : ''}
    ${line('const TURN_LINE =')}
    ${cut('function addLog(lines, s, turn) {', '\n  /** R9: a cast line')}
    ${cut('function withTargets(lines, u) {', '\n  // "Mana Swamp')}
    ${line('function logOf(u)')}
    ${cut('ctx.onReply = (d, msg, user) => {', '\n  };')} };
    ${line('const lifeMap =')}
    ${cut('function pushFeed(', '\n  // R9: "What happened"')}
    ${cut('function trackLosses() {', '\n  function feedEvent')}
    ${cut('function feedEvent(u) {', '\n  /**')}
    ${cut('const listNames =', '\n  function awayReport')}
    ${cut('function awayReport() {', '\n  }\n')} }
    const chat = m => { if (m.text) ${within("case 'chat'", LOG)} }, info = m => { if (m.text) { ${within("case 'info'", LOG)} pushFeed(m.text); } }, message = m => { if (m.text) { ${within("case 'message'", LOG)} pushFeed(m.text); } };
    const notice = m => { const text = m.text || 'Something targets you'; ${within('function showNotice(m)', LOG)} pushFeed(text, 'bad', { notice: true }); };
    const reveal = m => { ${cut('const list = (m.cards || [])', '\n    say(')} };
    const watch = m => { ${cut('const plain = `', '\n', false) || ''} };
    function state(s) { ${line('ctx.prevState = ctx.state; ctx.state = s;')}
      ${has('b.faceDown = true') ? line('if (awayBase) for (const c of') : ''} }
    return { ctx, feed, box, said, entries: () => logData.entries, set: e => { logData.entries = e; }, over: s => { gameOver = true; if (s) { ctx.prevState = ctx.state; ctx.state = s; ctx.me = s.you || ctx.me; } ctx.decision = null; },
      on: { chat, info, message, notice, reveal },
      update(u) { logOf(u); if (u.state) { state(u.state); trackLosses(); } if (ctx.state && !gameOver) feedEvent(u); },
      ask(d) { if (d.log) addLog(d.log, d.state, d.state?.turn); if (d.state) { state(d.state); trackLosses(); } ctx.decision = d; if (awayBase) awayBase.at -= 60000; box.innerHTML = ''; box.hidden = true; awayReport(); },
      auto(d) { if (d.log) addLog(d.log, d.state, d.state?.turn); if (d.state) { state(d.state); trackLosses(); } ctx.decision = null; },
      reload(empty) { const kept = JSON.parse(JSON.stringify(logData)); logData = empty ? { sig: '', turn: 0, entries: [] } : kept; feed.length = 0; hits.length = 0; diedIds.clear(); awayBase = null; ctx.state = ctx.prevState = ctx.decision = null; },
      answered() { ctx.onReply(ctx.decision, null, true); ctx.decision = null; },
      line: (t, o, turn) => addLog([{ text: t, ...o }], ctx.state, turn), game: () => (${button[1]}) };`)(...Object.values(lib));
  const out = { reports: [], feed: [], log: [], away: [] };
  const report = async (at, after) => out.reports.push({ at, after, turn: T.ctx.state?.turn, text: await R.buildReport(T.game()) });
  const asks = messages.flatMap((m, i) => m.type === 'decision' ? [i] : []), first = asks[0], last = asks.at(-1);
  let open = false;
  for (let i = 0; i < messages.length; i++) {
    if (away === 'lost' && i > first && i < last) continue;
    const m = structuredClone(messages[i]);
    if (m.type === 'reload') { T.reload(m.empty); open = false; continue; }
    if (away && m.type === 'decision' && i !== first && i !== last) { T.auto(m); await report(i, false); continue; }
    if (m.type === 'serverLog') { if (!remote && L.mergeGameLog) { const lines = L.parseGameLog(m.text); if (!lines) throw new Error('not a saved log'); T.set(L.mergeGameLog(T.entries(), lines)); if (T.ctx.state) await report(i, m.after === true); } continue; }
    if (m.type === 'decision') { if (open) T.answered(); T.ask(m); if (T.box.innerHTML) out.away.push(T.box.innerHTML); open = true; await report(i, false); continue; }
    if (open && (m.type === 'update' || m.type === 'gameOver')) { T.answered(); open = false; }
    if (m.type === 'update') T.update(m);
    else if (m.type === 'gameOver') { T.over(m.state); await report(i, true); }
    else if (m.type === 'watch') { const M = m; T.line(`${M.player || T.ctx.me}: ${M.caption}${M.targets?.length ? ' → ' + M.targets.join(', ') : ''}${M.why ? ` (${M.why})` : ''}`, { quiet: M.kind === 'trigger' || M.kind === 'land' }, M.turn); }
    else if (T.on[m.type]) { T.on[m.type](m); if (m.type === 'chat' && T.ctx.state) await report(i, false); }
  }
  out.feed = T.feed.map(f => f.text); out.log = T.entries().map(e => e.x); out.entries = T.entries();
  return out;
  }
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../..'), tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'web-replay-'));
  try {
    for (const d of ['table', 'common']) { fs.mkdirSync(path.join(tmp, d)); for (const f of fs.readdirSync(path.join(root, 'bridge/web/app', d))) if (f.endsWith('.js')) fs.copyFileSync(path.join(root, 'bridge/web/app', d, f), path.join(tmp, d, f)); }
    fs.writeFileSync(path.join(tmp, 'package.json'), '{"type":"module"}');
    const given = JSON.parse(fs.readFileSync(process.argv[2], 'utf8'));
    const r = await replay(f => import(pathToFileURL(path.join(tmp, f)).href), root, given.messages, given);
    fs.writeFileSync(process.argv[3], JSON.stringify(r));
    console.log(`replay: ${given.messages.length} messages, ${r.reports.length} reports, ${r.log.length} log lines`);
  } finally { fs.rmSync(tmp, { recursive: true, force: true }); }
}

// a connection that never opens, or opens and stays silent, is tried again (table.js connect, cut out of it, and openwatch.js)
import fs from 'node:fs';
import path from 'node:path';
import { webcrypto } from 'node:crypto';
globalThis.crypto ??= webcrypto;   // (Node 18)
export default async ({ eq, page, root }) => {
  let createOpenWatch, longWait, createJoinKey; try { ({ createOpenWatch, longWait, createJoinKey } = await page('table/openwatch.js')); } catch { /* an older page */ }
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r\n/g, '\n');
  const cut = src.slice(src.indexOf('  function connect() {'), src.indexOf('  let failedTries = 0'));
  const made = /(?:  const mayRejoin = [^\n]*\n)?  const opening = createOpenWatch\([\s\S]*?\);[^\n]*\n/.exec(src)?.[0] || '';
  const mark = src.indexOf('  // 0.3.3 (J-38): the first connection'), setup = mark < 0 ? made : src.slice(mark, src.indexOf('  function connect() {'));
  const taken = src.slice(src.indexOf("      case 'replaced':"), src.indexOf("      case 'update':")) + src.slice(src.indexOf("      case 'error':"), src.indexOf("      case 'autoDecided':"));
  // how = what each new socket does: {open: ms, answer: ms after that, close: ms}; time is made up
  const table = (how, { token = null, remote = false, srv = null } = {}) => {
    const w = { now: 0, jobs: [], socks: [], sent: [], again: 0, ended: 0, got: 0, thrown: 0, store: { t: token }, abort: null };
    const later = (f, ms) => { const j = { at: w.now + ms, f }; w.jobs.push(j); return j; }, cancel = j => { w.jobs = w.jobs.filter(x => x !== j); };
    class WS { constructor() { this.readyState = 0; this.n = w.socks.length; w.socks.push(this); const h = how[Math.min(this.n, how.length - 1)];
      if (h.open != null) later(() => { if (this.readyState) return; this.readyState = 1; this.onopen?.({}); if (h.taken != null) later(() => h.by === 'close' ? this.onclose?.({ code: 4000 }) : this.onmessage?.({ data: '{"type":"replaced"}' }), h.taken); if (h.answer != null) later(() => this.onmessage?.({ data: '{"type":"welcome","name":"You"}' }), h.answer); }, h.open);
      if (h.close != null) later(() => { this.readyState = 3; this.onclose?.({ code: 1006 }); }, h.close); }
      close() { this.readyState = 3; } }
    const env = { WebSocket: WS, localStorage: { getItem: () => w.store.t, removeItem: () => { w.store.t = null; } }, later, cancel, w, srv, createOpenWatch, createJoinKey, signal: { aborted: false, addEventListener: (n, f) => { w.abort = f; } } };
    w.t = new Function('env', `const { WebSocket, localStorage, later, w, signal, createJoinKey, srv } = env, ctx = { me: '' }, resendSilentUntil = 0, toast = () => {}, $ = () => ({}), esc = x => x, capFirst = esc, wsUrl = 'x', Date = { now: () => 1e6 + w.now }, checkStopped = () => {}, isRemote = ${remote}, tokenKey = 't', ws = 'ws://x', setTimeout = env.later, clearTimeout = env.cancel;
      const createOpenWatch = o => env.createOpenWatch({ ...o, later: env.later, cancel: env.cancel });
      let sock = null, retry = 0, joinedWithToken = false, gameOver = false, reconnectTimer = 0, replaced = false, welcomedAt = 0, ended = false;
      const send = m => { w.sent.push(m); const a = srv?.(m, w.sent.length), to = sock; if (a) later(() => to.onmessage?.({ data: JSON.stringify(a) }), 10); }, onMessage = m => { w.got++; switch (m.type) {\n${taken}\n} }, overLost = () => {}, showEnded = () => { ended = true; w.ended++; }, showReplaced = () => { replaced = true; w.thrown++; };
      const scheduleReconnect = () => { w.again++; reconnectTimer = later(() => connect(), 350); };\n${setup}${cut}\nconnect(); return { leave() { signal.aborted = true; }, end() { ended = true; } };`)(env);
    w.run = until => { for (;;) { const j = w.jobs.filter(x => x.at <= until).sort((a, b) => a.at - b.at)[0]; if (!j) break; cancel(j); w.now = j.at; j.f(); } w.now = until; return w; };
    return w;
  };
  const look = w => [w.socks.length, w.sent.length, w.got];   // sockets, joins, answers
  eq('never opens: 7.9 s nothing, then a new try', [look(table([{}]).run(7900)), look(table([{}, { open: 10, answer: 10 }]).run(9000))], [[1, 0, 0], [2, 1, 1]]);
  eq('... tries of 8, 8, 8, 16, 30 s', look(table([{}]).run(72000)), [6, 0, 0]);
  eq('stuck, stuck, fine: seated after 17 s', look(table([{}, {}, { open: 10, answer: 10 }]).run(17500)), [3, 1, 1]);
  eq('silent, stuck, fine, with a token', look(table([{ open: 10 }, {}, { open: 10, answer: 10 }], { token: 'k' }).run(19500)), [3, 2, 1]);
  eq('the old one is closed before the next one is made', (() => { const w = table([{}, { open: 10 }, {}], { token: 'k' }); let two = 0; for (let t = 0; t < 60000; t += 50) { w.run(t); if (w.socks.filter(s => s.readyState < 2).length > 1) two++; } return [w.socks.length > 3, two]; })(), [true, 0]);
  eq('... and nothing of the dropped one is heard any more', look(table([{ open: 9000, answer: 10 }, {}]).run(9500)), [2, 0, 0]);
  eq('a friend over the internet gets 15 s', [look(table([{}], { remote: true }).run(14900)), look(table([{}], { remote: true }).run(15400))], [[1, 0, 0], [2, 0, 0]]);
  eq('silent, joined with a token: a new try after 10 s', look(table([{ open: 10 }, { open: 10, answer: 10 }], { token: 'k' }).run(11000)), [2, 2, 1]);
  eq('silent, joined without one, over the internet: never again (the seat may be taken, by us)', look(table([{ open: 10 }], { remote: true }).run(300000)), [1, 1, 0]);
  { const w = table([{ open: 10 }, {}, { open: 10, answer: 10 }]).run(30000), keys = w.sent.map(m => m.key);
    eq('silent, no token: again with the same key', [look(w), keys.length, keys[0] === keys[1], /^[0-9a-f]{32}$/.test(keys[0] || ''), w.sent.some(m => 'token' in m)], [[3, 2, 1], 2, true, true, false]); }
  { // the token of the last game: refused, then a first join by key whose welcome is lost; the server knows the key the next time
    let seat = null; const srv = m => m.token ? { type: 'error', error: 'unknown token' } : !seat ? (seat = m.key || 'none', null) : m.key === seat ? { type: 'welcome' } : { type: 'error', error: 'that seat is not available' };
    const w = table([{ open: 10 }], { token: 'old', srv }).run(60000);
    eq('an old token, then the welcome is lost: seated with the same key', [w.sent.map(m => m.token ? 'token' : m.key ? 'key' : 'nothing'), w.sent[1]?.key === w.sent[2]?.key, w.socks.length], [['token', 'key', 'key'], true, 2]); }
  { const kept = new Map(), store = { getItem: k => kept.get(k) ?? null, setItem: (k, v) => kept.set(k, v), removeItem: k => kept.delete(k) };
    const a = createJoinKey?.('g', store), first = a?.get();
    eq('the key survives a reload before the welcome, and the next game has a new one', [createJoinKey?.('g', store).get() === first, a?.get() === first, (a?.done(), kept.size), a?.get() !== first], [true, true, 0, true]);
    const no = () => { throw new Error('blocked'); }, b = createJoinKey?.('g', { getItem: no, setItem: no, removeItem: no });
    eq('sessionStorage blocked: only in memory', [b?.get().length, b?.get() === b?.get(), b?.done()], [32, true, undefined]);
    eq('the welcome and the end of a game throw it away; it goes nowhere but into the join', [/localStorage\.setItem\(tokenKey, m\.token\); joinKey\.done\(\)/.test(src), /ended = true; dropConcede\(\); joinKey\.done\(\)/.test(src), (src.match(/joinKey\.get\(\)/g) || []).length, (src.match(/joinMsg\(/g) || []).length], [true, true, 1, 3]); }
  for (const by of ['message', 'close']) {
    const w = table([{ open: 10 }, { open: 10, answer: 10, taken: 500, by }, { open: 10, answer: 10 }], { token: 'k', remote: true }).run(20000);
    eq(`a friend's page, its own dropped try takes the seat late (${by}): back in, no other window named`, [w.socks.length, w.thrown], [3, 0]);
    const x = table([{ open: 10 }, { open: 10, answer: 10, taken: 500, by }, { open: 10, answer: 10, taken: 500, by }], { token: 'k', remote: true }).run(40000);
    eq(`... a second time (${by}): it is another window`, [x.socks.length, x.thrown], [3, 1]);
    const late = { open: 10, answer: 10, taken: 500, by }, p = table([{ open: 10 }, { open: 10 }, late, late, { open: 10, answer: 10 }], { token: 'k', remote: true }).run(60000);
    eq(`... two dropped tries (${by}): back in both times`, [p.socks.length, p.thrown], [5, 0]);
    const q = table([{}, late], { token: 'k', remote: true }).run(40000);
    eq(`... a try that never opened can't take the seat (${by}): it is another window`, [q.socks.length, q.thrown], [2, 1]);
    const l = table([{ open: 10 }, late, { open: 10, answer: 10 }], { token: 'k' }).run(60000);
    eq(`a game on this computer, after a dropped try (${by}): another window, never taken back`, [l.socks.length, l.thrown], [2, 1]);
    const y = table([{ open: 10, answer: 10, taken: 500, by }], { token: 'k' }).run(40000);
    const z = table([{ open: 10, answer: 10, taken: 500, by }]).run(40000);
    eq(`another window, or a copy of this one with the same key (${by}): this one stays quiet`, [y.socks.length, y.thrown, z.socks.length, z.thrown], [1, 1, 1, 1]);
  }
  { let f = null, n = 0; const o = createOpenWatch?.({ mayRejoin: () => true, later: g => { f = g; return 1; }, cancel: () => { f = null; } });
    o?.opened({ readyState: 1 }, () => { n++; }); o?.heard(); const quiet = f; o?.again?.(); f?.();
    eq('the token was no good, joined again on the same connection: watched again', [quiet, n], [null, 1]); }
  eq('silent, and the token was no good and is gone', (() => { const w = table([{ open: 10 }], { token: 'k' }); w.run(500); w.store.t = null; return look(w.run(300000)); })(), [1, 1, 0]);
  eq('welcome after 5 s: nothing happens, however long the game is quiet', look(table([{ open: 10, answer: 5000 }], { token: 'k' }).run(300000)), [1, 1, 1]);
  eq('opens after 7 s, welcome 9 s later', look(table([{ open: 7000, answer: 9000 }], { token: 'k' }).run(300000)), [1, 1, 1]);
  eq('the server is still starting: the quick tries are as before', (() => { const w = table([{ close: 5 }]); w.run(3550); return [w.socks.length, w.again]; })(), [11, 10]);
  eq('left the page, or the game ended: no new try', (() => { const a = table([{}]), b = table([{}]); a.t.leave(); b.t.end(); return [look(a.run(60000)), look(b.run(60000))]; })(), [[1, 0, 0], [1, 0, 0]]);
  // the watchdog after the welcome (table.js, every 2 s): board = there is one; answers = the server answers a resend
  const dog = src.slice(src.indexOf('  const watchdog = setInterval(() => {'), src.indexOf("  signal.addEventListener('abort', () => clearInterval(watchdog))")), ask = src.slice(src.indexOf('  const quietFor = '), src.indexOf('  ctx.resync = resync;'));
  const quiet = (seconds, { board, answers, paused = false, sleep = 0 }) => {
    const w = { now: 1e6, asked: [], joined: [], tick: null };
    w.set = new Function('env', `const { w } = env, Date = { now: () => w.now }, ws = 'ws://x', isRemote = false, setInterval = f => { w.tick = f; }, decide = { render() {} }, dialogs = {}, toast = () => {}, prompt = {}, $ = () => prompt, mayRejoin = () => true, longWait = () => '', pageAt = 0, openAt = 0;
      let sock = { readyState: 1 }, gameOver = false, ended = false, replaced = false, lastMsgAt = w.now, lastResendAt = 0, resendSilentUntil = 0, stalledShown = false, lastAnswerAt = w.now, waitsSince = 0;
      const ctx = { me: 'You', state: ${board} ? { players: [] } : null, paused: ${paused}, isOut: () => false }, secs = () => Math.round((w.now - 1e6) / 1000);
      const send = m => { w.asked.push(secs()); if (${answers}) lastMsgAt = w.now; }, connect = () => { w.joined.push(secs()); };\n${ask}\n${dog}`);
    w.set({ w });
    for (let i = 0; i < seconds / 2; i++) { w.now += 2005; if (i === 3) w.now += sleep * 1000; w.tick(); }
    if (sleep) return [w.asked.length, w.joined.length];
    return [w.asked.length > 0 ? w.asked[0] : 0, w.joined.slice(0, 1)];
  };
  eq('welcome, no board, not a word: asks after 15 s, joins again after 45 s', quiet(60, { board: false, answers: false }), [16, [46]]);
  eq('welcome, no board, but the server answers (a big game is starting): only asks', quiet(240, { board: false, answers: true }), [16, []]);
  eq('... paused: nothing', quiet(240, { board: false, answers: false, paused: true }), [0, []]);
  eq('a board, then a dead line: joins again after 45 s', quiet(60, { board: true, answers: false })[1], [46]);
  eq('ten minutes of sleep on a healthy board: one question, no new connection', quiet(16, { board: true, answers: true, sleep: 600 }), [1, 0]);
  eq('... before the first board', quiet(16, { board: false, answers: true, sleep: 600 }), [1, 0]);
  eq('... and the line is really dead: a new one soon', quiet(16, { board: true, answers: false, sleep: 600 })[1], 1);
  { // the sentence on the page: its clocks
    const say = (page, opened) => { const p = { textContent: '', set innerHTML(h) { this.textContent = h.replace(/<[^>]*>/g, ''); } }, w = {};
      new Function('env', `const { w, p, longWait } = env, Date = { now: () => 1e6 }, ws = 'ws://x', setInterval = f => { w.tick = f; }, decide = {}, dialogs = {}, esc = s => s, mayRejoin = () => false, pageAt = 1e6 - ${page * 1000}, openAt = 1e6 - ${opened * 1000}, $ = c => c === '.tw-prompt' ? p : { textContent: 'Connecting…' };
        let sock = { readyState: 1 }, gameOver = false, ended = false, replaced = false, lastMsgAt = 1e6, lastResendAt = 0, resendSilentUntil = 0, stalledShown = false, lastAnswerAt = 1e6, waitsSince = 0;
        const ctx = { me: '', state: null, isOut: () => false }, connect = () => {}, send = connect;\n${ask}\n${dog}`)({ w, p, longWait }); w.tick(); return p.textContent; };
    eq('opened a moment ago after a long wait: still trying', say(40, 2), 'This is taking longer than usual. Still trying…');
    eq('open and silent for 12 s', say(40, 12), "The game doesn't answer. If this stays, leave and start it again.");
    eq('another game starts: the clock starts again', /function newGameReset\(\) \{\s*pageAt = Date\.now\(\)/.test(src), true); }
  { // the same with the whole connection: the line dies on the board, the next one is stuck, one is silent, the fourth is fine
    const w = { now: 1e6, jobs: [], socks: [], joins: [], boards: 0 };
    const later = (f, ms) => { const j = { at: w.now + ms, f }; w.jobs.push(j); return j; }, cancel = j => { w.jobs = w.jobs.filter(x => x !== j); }, how = ['board', 'stuck', 'silent', 'board'];
    class WS { constructor() { this.readyState = 0; const h = how[w.socks.length] || 'board'; w.socks.push([Math.round((w.now - 1e6) / 1000), h]); if (h !== 'stuck') later(() => { if (this.readyState) return; this.readyState = 1; this.onopen?.({}); if (h === 'board') later(() => this.onmessage?.({ data: '{"type":"welcome"}' }), 50); }, 50); } close() { this.readyState = 3; } }
    const whole = src.slice(src.indexOf('  function connect() {'), src.indexOf('  async function checkStopped() {'));
    new Function('env', `const { w, WebSocket, later, createOpenWatch } = env, Date = { now: () => w.now }, setTimeout = later, clearTimeout = env.cancel, setInterval = (f, ms) => { const again = () => { f(); later(again, ms + 3); }; later(again, ms); }, isRemote = false, ws = 'ws://x', tokenKey = 't', localStorage = { getItem: () => 'k' }, signal = { aborted: false, addEventListener() {} }, el = { classList: { add() {} } }, $ = () => el, root = el, decide = { render() {} }, dialogs = {}, toast = () => {}, checkStopped = () => {}, longWait = () => '', pageAt = 0, ownGhost = () => false, joinMsg = token => ({ type: 'join', token });
      let openAt = 0, ghosts = [], sock = null, retry = 0, joinedWithToken = false, gameOver = false, reconnectTimer = 0, replaced = false, welcomedAt = 0, ended = false, outage = false, lastMsgAt = w.now, lastResendAt = 0, resendSilentUntil = 0, stalledShown = false, lastAnswerAt = w.now, waitsSince = 0;
      const ctx = { me: 'You', state: null, isOut: () => false }, mayRejoin = () => true, opening = createOpenWatch({ mayRejoin, later, cancel: env.cancel });
      const send = m => { if (m.type === 'join') w.joins.push(m.token); }, onMessage = () => { lastMsgAt = welcomedAt = Date.now(); failedTries = 0; everWelcomed = true; ctx.state = { players: [] }; w.boards++; }, showEnded = () => {}, showReplaced = showEnded, overLost = showEnded;\n${whole}\n${ask}\n${dog}\nconnect();`)({ w, WebSocket: WS, later, cancel, createOpenWatch });
    while (w.now < 1e6 + 90000) { const j = w.jobs.sort((a, b) => a.at - b.at)[0]; cancel(j); w.now = j.at; j.f(); }
    eq('a dead line on the board, then stuck, silent, fine', [w.socks.map(x => x[1]), w.boards, w.socks[3]?.[0] < 75], [how, 2, true]);
  }
  eq('what the page says while it waits', [5, 21, 31].map(s => longWait?.({ ms: s * 1000, seated: false, open: false, mayRejoin: false }) ?? null), ['', 'This is taking longer than usual. Still trying…', 'This is taking longer than usual. Still trying…']);
  eq('... and when no second try is safe', [21, 31].map(s => longWait?.({ ms: s * 1000, seated: false, open: true, mayRejoin: false }) ?? null), ['', "The game doesn't answer. If this stays, leave and start it again."]);
  eq('a board, and the server answers (a long think of the AI): never', quiet(240, { board: true, answers: true })[1], []);
};

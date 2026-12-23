// the saved play-by-play put back into the page's log after a reload (table/gamelog.js)
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, page, root }) => {
  const { parseGameLog, mergeGameLog, claimLine, lifeFromLog, damageFromLog } = await page('table/gamelog.js');
  const txt=`Proliferate\nPLAY-BY-PLAY (the rules...)\r\nMulligan: You have kept a hand of 7 cards\n\n--- Turn 1 (You) ---\nLand: You played Forest\nAdd To Stack: You cast Bolt\nLife: Ann 40 > 37\nDamage: Bolt (5) deals 3 non-combat damage to Ann.\n\n--- Turn 2 (Ann) ---\n-- Combat --\nCombat: Ann assigned Bear to attack You\nDamage: Bear (9) deals 2 combat damage to You.\nLife: You 40 > 38\n\n--- Turn 3 (You) ---\nLand: You played Forest\nLand: You played Island`;
  const S = parseGameLog(txt), L = (t, a, x, al) => ({ t, a, x, ...(al ? { al } : {}) });
  const own = [L(0, '', 'Mulligan: You have kept a hand of 7 cards'), L(1, 'You', 'Turn: Turn 1 (You)'), L(1, 'You', 'Phase: Main'), L(1, 'You', 'Add To Stack: You cast Bolt targeting Ann'), L(1, 'You', 'hello', 1), L(3, 'You', 'Turn: Turn 3 (You)'), L(3, 'You', 'Land: You played Forest.')];
  const M = mergeGameLog(own, S);
  eq('merged', M.map(e => `${e.t} ${e.x}`), ['0 Mulligan: You have kept a hand of 7 cards', '1 Turn: Turn 1 (You)', '1 Phase: Main', '1 Land: You played Forest', '1 Add To Stack: You cast Bolt targeting Ann', '1 hello',
    '1 Life: Ann 40 > 37', '1 Damage: Bolt (5) deals 3 non-combat damage to Ann.', '2 Turn: Turn 2 (Ann)', '2 Combat: Ann assigned Bear to attack You', '2 Damage: Bear (9) deals 2 combat damage to You.', '2 Life: You 40 > 38',
    '3 Turn: Turn 3 (You)', '3 Land: You played Forest.', '3 Land: You played Island']);
  eq('a line is claimed once', [!!claimLine(M, 3, 'Land: You played Island'), !!claimLine(M, 3, 'Land: You played Island')], [true, false]);
  eq('merging again adds nothing', mergeGameLog(M, S).length, M.length);
  eq('life at the end', lifeFromLog(S, { You: 38, Ann: 37 }).at(-1), { t: 3, l: { You: 38, Ann: 37 } });
  eq('life that does not add up', lifeFromLog(S, { You: 30, Ann: 37 }), null);
  eq('damage', damageFromLog(S).map(d => [d.src, d.n, d.c, d.to]), [['Bolt', 3, false, 'Ann'], ['Bear', 2, true, 'You']]);
  // N5: after coming back, a new line that reads like one already fetched is neither lost nor written twice
  const { claimWatch } = await page('table/gamelog.js'), ping = 'Damage: Prodigal Sorcerer (7) deals 1 non-combat damage to Ann.';
  for (const [name, serverHad, sent] of [['a new equal line', 1, 1], ['the fetched line itself, late', 1, 0], ['late one, then a new one', 1, 2], ['two new ones', 1, 2], ['three fetched, one new', 3, 1]]) {
    const all = n => [L(4, 'You', 'Turn: Turn 4 (You)'), ...Array.from({ length: n }, () => L(4, 'You', ping))];
    let entries = mergeGameLog([L(4, 'You', 'Turn: Turn 4 (You)')], all(serverHad)), jobs = [];
    const total = serverHad + (name.startsWith('late') ? 1 : sent), watch = claimWatch(() => { entries = mergeGameLog(entries, all(total)); }, f => jobs.push(f));
    for (let i = 0; i < Math.max(1, sent); i++) if (!watch(entries, 4, ping)) entries.push(L(4, 'You', ping));
    while (jobs.length) { jobs.shift()(); await 0; await 0; await 0; }
    eq(name, entries.filter(e => e.x === ping).length, total);
  }
  eq('the same lines in another order', mergeGameLog([L(4, 'You', 'a'), L(4, 'You', 'b')], [L(4, 'You', 'b'), L(4, 'You', 'a'), L(4, 'You', 'b')]).map(e => e.x).sort(), ['a', 'b', 'b']);

  // H-5, second part. An attack on two players is one entry of the table and two lines of the server's file
  const two = 'Combat: Ann assigned Bear (9) to attack You.\nAnn assigned Elf (10) to attack Bob.', wrapped = 'Combat: You assigned Wall to block\nBear (9) and Elf (10).';
  const file = [L(4, 'Ann', 'Turn: Turn 4 (Ann)'), L(4, 'Ann', 'Combat: Ann assigned Bear (9) to attack You.'), L(4, 'Ann', 'Ann assigned Elf (10) to attack Bob.'), L(4, 'Ann', 'Combat: You assigned Wall to block Bear (9) and Elf (10).')];
  const mineNow = [L(4, 'Ann', 'Turn: Turn 4 (Ann)'), L(4, 'Ann', two), L(4, 'Ann', wrapped)];
  eq('an entry of two lines is not added again', mergeGameLog(mineNow, file), mineNow);
  const late = mergeGameLog([L(4, 'Ann', 'Turn: Turn 4 (Ann)')], file);
  eq('an entry of two lines is claimed', [!!claimLine(late, 4, two), !!claimLine(late, 4, two), late.length], [true, false, 4]);
  // the server writes "Concession" at the end of every file: it is always in its newest turn
  const quit = 'Concession: Bob conceded', gone = [L(4, 'Ann', 'Turn: Turn 4 (Ann)'), L(4, 'Ann', quit)];
  eq('a concession is not added again in a later turn', mergeGameLog([...gone, L(5, 'You', 'Turn: Turn 5 (You)')], [gone[0], L(5, 'You', 'Turn: Turn 5 (You)'), L(5, 'You', quit + ' (the game goes on without them)')]).length, 3);
  eq('two players conceded', mergeGameLog(gone, [gone[0], L(4, 'Ann', quit), L(4, 'Ann', 'Concession: Cal conceded')]).length, 3);
  // the server is a turn ahead when the table merges: its lines of the old turn come after the merge moved the log on
  const T5 = [L(5, 'You', 'Turn: Turn 5 (You)'), L(5, 'You', 'Draw: You drew a card')], ahead = mergeGameLog([L(4, 'Ann', 'Turn: Turn 4 (Ann)')], [L(4, 'Ann', 'Turn: Turn 4 (Ann)'), L(4, 'Ann', ping), ...T5]);
  eq('a late line of the turn before', [[5, ping], [5, T5[0].x], [5, T5[1].x], [5, T5[1].x]].map(([t, x]) => !!claimLine(ahead, t, x)), [true, true, true, false]);
  // one check that fails is made once more; its lines are not forgotten
  for (const [name, fails, want] of [['the first check fails', 1, 2], ['both fail, the next claim looks again', 2, 3]]) {
    let entries = mergeGameLog([], [L(4, 'Ann', ping)]), jobs = [], asked = 0; const run = async () => { while (jobs.length) { jobs.shift()(); await 0; await 0; await 0; } };
    const watch = claimWatch(keys => { if (asked++ < fails) return false; entries = mergeGameLog(entries, Array.from({ length: want }, () => L(4, 'Ann', ping)), keys); }, f => jobs.push(f));
    if (!watch(entries, 4, ping)) entries.push(L(4, 'Ann', ping)); if (want === 3) { delete entries[0].s; entries[0].s = 1; } await run();
    if (want === 3 && !watch(entries, 4, ping)) entries.push(L(4, 'Ann', ping)); await run();
    eq(name, [entries.length, asked], [want, fails + 1]);
  }
  // the hunt's two order cases on 799733f
  const A1 = 'Combat: Ann assigned Bear (9) to attack You.', FO = 'Untap: Forest untaps';
  eq('a check of one line brings what stands before it', mergeGameLog([file[0], L(4, 'Ann', A1)], [file[0], L(4, 'Ann', A1), L(4, 'Ann', FO), L(4, 'Ann', A1)], new Set(['combat: ann assigned bear (9) to attack you'])).map(e => e.x), [file[0].x, A1, FO, A1]);
  const LA = 'Land: Ann played Swamp.';
  eq('an entry of two lines does not take an earlier equal line', mergeGameLog([file[0], L(4, 'Ann', two)], [file[0], L(4, 'Ann', A1), L(4, 'Ann', LA), ...file.slice(1, 3)]).map(e => e.x), [file[0].x, A1, LA, two]);
  // whole games: the server ahead of the table, breaks in which the table hears nothing, merges and checks at any moment
  const raw = ['Add To Stack: You cast Bolt', ping, ping, two, wrapped, 'Life: Ann 40 > 39', 'Land: Ann played Forest.', 'Damage: Bear (9) deals 2 combat damage to You.'];
  let bad = [], turnBad = [], orderBad = [];
  for (let g = 0; g < Number(process.env.LOG_GAMES || 200); g++) {
    let r = g * 7919 + 1; const rnd = n => Math.floor((r = r * 48271 % 2147483647) / 1000) % n;
    const all = []; for (let t = 1; t <= 6; t++) { all.push(`Turn: Turn ${t} (${t % 2 ? 'You' : 'Ann'})`); for (let i = rnd(9); i > 0; i--) all.push(raw[rnd(raw.length)]); }
    const cut = g % 3 ? all.length : rnd(all.length);   // two games of three: somebody has conceded
    const save = n => { const o = ['PLAY-BY-PLAY (x)']; for (const x of all.slice(0, n)) { const m = /^Turn: Turn (\d+) \((.+)\)$/.exec(x); if (m) o.push(`--- Turn ${m[1]} (${m[2]}) ---`); else if (x === wrapped) o.push(x.replace('\n', ' ')); else o.push(...x.split('\n')); } if (n > cut) o.push(quit); return parseGameLog(o.join('\n')); };
    let entries = [], lt = 0, srv = 0, me = 0, jobs = [], failed = false;
    const merge = only => { const l = save(srv); if (!l.length) return; entries = mergeGameLog(entries, l, only); if (!only) lt = Math.max(lt, l.at(-1).t); };
    const watch = claimWatch(keys => { if (!failed && !rnd(6)) { failed = true; return false; } failed = false; merge(keys); }, f => jobs.push(f));
    const hear = x => { const m = /^Turn: Turn (\d+)/.exec(x); if (m) lt = Number(m[1]); if (!watch(entries, lt, x)) entries.push(L(lt, '', x)); };
    while (srv < all.length || me < srv) {
      const k = rnd(12);
      if (k < 5) srv = Math.min(all.length, srv + 1 + rnd(3));
      else if (k < 10) { if (me < srv && srv - me <= 6) hear(all[me++]); else if (me < srv) { me = srv - rnd(3); merge(); } }   // (too far behind: it was away, comes back)
      else if (k === 10) merge();
      else if (jobs.length) { jobs.shift()(); await 0; await 0; await 0; }
    }
    while (jobs.length) { jobs.shift()(); await 0; await 0; await 0; }
    const talk = () => entries.filter(e => !e.x.startsWith(quit)).length, once = talk(); merge();   // (nothing was missing or double before this last look at the whole file either)
    const flat = l => l.flatMap(x => x === wrapped ? [x.replace('\n', ' ')] : x.split('\n')).sort().join('\n'), got = flat(entries.map(e => e.x)), want = flat([...all, ...(all.length > cut ? [quit] : [])]);
    if (got !== want || once !== talk()) bad.push([g, entries.length]);
    // ... and in the turn and the order the server has them (somebody's concession is always in its newest turn: not compared)
    const rows = l => l.filter(e => !e.x.startsWith('Concession')).flatMap(e => (e.x === wrapped ? [e.x.replace('\n', ' ')] : e.x.split('\n')).map(x => e.t + ' ' + x)), mineR = rows(entries), srvR = rows(save(all.length));
    if (mineR.slice().sort().join('\n') !== srvR.slice().sort().join('\n')) turnBad.push(g);
    // (a line that comes twice in a turn can't be told from its double: around those the place may be off by a few lines)
    const clear = l => { const T = new Map(); for (const r of l) { const t = r.slice(0, r.indexOf(' ')); T.set(t, [...(T.get(t) || []), r]); } return [...T.values()].filter(v => new Set(v).size === v.length).flat().join('\n'); };
    if (clear(mineR) !== clear(srvR)) orderBad.push(g);
  }
  eq('200 games: every line once', bad, []);
  eq('200 games: every line in its turn', turnBad, []);
  eq('200 games: every line in its place, in turns without equal lines', orderBad, []);

  // the table's own part (cut out of table.js), with a made-up clock and server: J-13 to J-16
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r\n/g, '\n'), GL = await page('table/gamelog.js'), { createRecap } = await page('table/recap.js');
  // fb-0069: the Save log button's file has clock times; the one the table reads back into its own log stays as it was
  eq('clock times only in the saved file', [...src.matchAll(/fetch\('(\/api\/game\/log[^']*)'/g)].map(m => m[1]), ['/api/game/log', '/api/game/log?times=1']);
  const from = src.indexOf("  let logData = { sig: ''"), to = src.indexOf('  /** R9: a cast line names its targets', from), stateHas = (turn, ann = 40) => ({ you: 'You', turn, activePlayer: '', players: [{ name: 'You', life: 40 }, { name: 'Ann', life: ann }] });
  const make = new Function('G', 'env', `const { parseGameLog, mergeGameLog } = G, claimWatch = f => G.claimWatch(f, env.setTimeout), { ctx, recap, $, fetch, sessionStorage, location, signal, readGameAt, setTimeout, queueMicrotask } = env; const isRemote = false, ws = 'ws://x', logKey = 'log', logMode = 'x', sock = {}, seatToken = 't', renderLog = () => {};\n${src.slice(from, to)}\nreturn { addLog, completeLog, logQuestion, get log() { return logData; } };`);
  const table = () => {
    const w = { file: [], fails: 0, asked: 0, jobs: [] }, store = {}, ss = { getItem: k => store[k] ?? null, setItem: (k, v) => { store[k] = v; }, removeItem: k => { delete store[k]; } };
    w.ctx = { state: stateHas(2), me: 'You' }; globalThis.sessionStorage = ss; w.recap = createRecap('r');
    w.t = make(GL, { ctx: w.ctx, recap: w.recap, $: () => ({ hidden: true, innerHTML: '' }), sessionStorage: ss, location: { protocol: 'http:' }, signal: { aborted: false }, queueMicrotask() {}, setTimeout: (f, ms) => { w.jobs.push([ms || 0, f]); return 1; }, readGameAt: async () => 5,
      fetch: async () => { w.asked++; if (w.fails-- > 0) throw Error('away'); return { ok: true, text: async () => ['PLAY-BY-PLAY (x)', ...w.file].join('\n') }; } });
    w.rest = async () => { for (let i = 0; i < 20; i++) await 0; };
    w.waits = async () => { await w.rest(); const l = []; while (w.jobs.some(j => j[0] >= 1000)) { const i = w.jobs.findIndex(j => j[0] >= 1000), [ms, f] = w.jobs.splice(i, 1)[0]; l.push(ms); f(); await w.rest(); } return l; };
    w.count = x => w.t.log.entries.filter(e => e.x === x).length; return w;
  };
  { // J-13: the open question comes again with its log lines
    const w = table(), q = { seq: 7, log: ['Turn: Turn 2 (Ann)', 'Draw: You drew a card'], state: w.ctx.state };
    w.t.logQuestion(q); w.t.logQuestion(q); eq('the same question again: its lines once', w.count(q.log[1]), 1);
    w.t.logQuestion({ ...q, seq: 8 }); eq('the next question with an equal line', w.count(q.log[1]), 2);
  }
  { // J-15: the log can't be read while coming back
    const w = table(); w.file = ['--- Turn 2 (Ann) ---', 'Land: Ann played Swamp.']; w.fails = 2; w.t.completeLog(); eq('asked again after 2 and 5 s', [await w.waits(), w.count('Land: Ann played Swamp.')], [[2000, 5000], 1]);
    const v = table(); v.file = w.file; v.fails = 4; v.t.completeLog(); eq('2, 5 and 15 s, then not', [await v.waits(), v.asked, v.count('Land: Ann played Swamp.')], [[2000, 5000, 15000], 4, 0]);
    v.t.logQuestion({ seq: 1, state: stateHas(2) }); await v.rest(); const before = v.asked; v.t.logQuestion({ seq: 2, state: stateHas(3) }); await v.rest(); eq('once more at the next turn', [before, v.asked, v.count('Land: Ann played Swamp.')], [4, 5, 1]);
  }
  { // J-14: a hit the log already had when it filled the list
    const w = table(), hit = { amount: 3, sourceName: 'Bear', target: 'Ann', turn: 2, combat: true }; w.recap.fill(GL.parseGameLog('PLAY-BY-PLAY (x)\n--- Turn 2 (You) ---\nDamage: Bear (9) deals 3 combat damage to Ann.'), stateHas(2, 37));
    w.recap.damage(hit, stateHas(2, 37)); const once = w.recap.data.hits.length; w.recap.damage(hit, stateHas(2, 34)); eq('a hit is counted once, the next equal one too', [once, w.recap.data.hits.length], [1, 2]);
  }
  { // a hit with a note in it is read; one the log words in a way we don't read stays in the lists
    const dead = 'PLAY-BY-PLAY (x)\n--- Turn 2 (You) ---\nDamage: Asp (9) deals 1 damage (Deathtouch) to Elf (5).\nDamage: Bear (8) deals 2 combat damage to Ann.\nDamage: Bear (8) deals 2 combat damage to Ann.', w = table();
    eq('"deals 1 damage (Deathtouch) to Elf"', GL.damageFromLog(GL.parseGameLog(dead)).map(d => [d.src, d.n, d.to]), [['Asp', 1, 'Elf'], ['Bear', 2, 'Ann'], ['Bear', 2, 'Ann']]);
    w.recap.damage({ amount: 7, sourceName: 'Odd One', target: 'Ann', turn: 2 }, stateHas(2)); w.recap.damage({ amount: 2, sourceName: 'Bear', target: 'Ann', turn: 2, combat: true }, stateHas(2)); w.recap.fill(GL.parseGameLog(dead), stateHas(2)); w.recap.fill(GL.parseGameLog(dead), stateHas(2));
    { const r = table().recap; r.data.hits = [{ t: 2, src: 'Face-down card (H12)', to: 'Ann', n: 2, f: 1 }]; r.damage({ amount: 2, target: 'Ann', turn: 2 }, stateHas(2)); eq('a hit without a name is the one the list has already', r.data.hits.length, 1); }
    eq('filling the lists keeps every hit, twice in a row', w.recap.data.hits.map(h => h.src + h.n).sort(), ['Asp1', 'Bear2', 'Bear2', 'Odd One7']);
  }
  { // a face-down creature's hit has another name in the log: still one hit
    const w = table(); w.recap.damage({ amount: 2, target: 'Ann', turn: 2, combat: true }, stateHas(2)); w.recap.damage({ amount: 2, sourceName: 'Bear', target: 'Ann', turn: 2, combat: true }, stateHas(2));
    w.recap.fill(GL.parseGameLog('PLAY-BY-PLAY (x)\n--- Turn 2 (You) ---\nDamage: Face-down card (H12) deals 2 combat damage to Ann.\nDamage: Bear (8) deals 2 combat damage to Ann.'), stateHas(2)); eq('a face-down creature is listed once', w.recap.data.hits.map(h => h.src), ['Something', 'Bear']);
  }
  { // J-15: a check of single lines that takes the whole log's place and fails starts the same series
    const w = table(); w.file = ['--- Turn 2 (Ann) ---', 'Land: Ann played Swamp.']; w.fails = 2; w.t.completeLog(); w.t.completeLog(new Set(['x'])); eq('2 and 5 s here too', [await w.waits(), w.count('Land: Ann played Swamp.')], [[2000, 5000], 1]);
  }
  { // a turn began while you were away: the open question's line goes under it
    const w = table(); w.t.addLog(['Turn: Turn 2 (Ann)'], w.ctx.state, 2); w.ctx.state = stateHas(3); w.t.logQuestion({ seq: 4, log: ['Draw: You drew a card'], state: w.ctx.state }); w.file = ['--- Turn 2 (Ann) ---', '--- Turn 3 (You) ---', 'Draw: You drew a card']; w.t.completeLog(); await w.rest(); eq('once, in turn 3', w.t.log.entries.filter(e => /^Draw/.test(e.x)).map(e => e.t), [3]);
  }
  { // J-16: two turns missed; one message has the end of a turn and the start of the next
    const w = table(); w.t.addLog(['Turn: Turn 2 (Ann)'], w.ctx.state, 2); w.ctx.state = stateHas(5); w.t.addLog(['Mana: Ann made {B}', 'Turn: Turn 5 (You)'], w.ctx.state, 5);
    w.file = ['--- Turn 2 (Ann) ---', '--- Turn 3 (You) ---', '--- Turn 4 (Ann) ---', 'Mana: Ann made {B}', '--- Turn 5 (You) ---']; w.t.completeLog(); await w.rest(); eq('a line of the turn before the message', [w.count('Mana: Ann made {B}'), w.t.log.entries.find(e => e.x.startsWith('Mana')).t], [1, 4]);
  }
  delete globalThis.sessionStorage;
};

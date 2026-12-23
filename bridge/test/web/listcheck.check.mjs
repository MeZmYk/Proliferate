// A deck box's check(): whoever waits for it gets the answer for the list as it is now (common/deckeditor.js)
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, root, page }) => {
  const read = f => fs.readFileSync(path.join(root, 'bridge/web/app/common', f), 'utf8').replace(/\r/g, ''), src = read('deckeditor.js'), ui = read('ui.js');
  const from = src.indexOf('  const ed = { result: null'), to = src.indexOf('  function renderStatus() {', from), d0 = ui.indexOf('export function debounce'), debounce = ui.slice(d0, ui.indexOf('\n}\n', d0) + 3).replace('export ', '');
  eq('the check is found', from > 0 && to > from && d0 > 0, true);
  const settle = async () => { for (let i = 0; i < 5; i++) await new Promise(r => setImmediate(r)); };
  /** One deck box with a server that answers when told to: box.asked[i].ok() / .fail(). */
  const box = (value, opts = {}) => {
    const on = {}, timers = new Map(), asked = []; let id = 0;
    const b = { ta: { value, focus() {}, addEventListener: (t, f) => { on[t] = f; } }, format: 'commander', asked,
      type(text) { b.ta.value = text; on.input(); }, async pause() { const all = [...timers.values()]; timers.clear(); all.forEach(f => f()); await settle(); }, broken: false };
    const api = opts.api || { check: (text, format) => new Promise((yes, no) => asked.push({ text, format, ok: async () => { yes({ ok: !/bad/.test(text), text, format }); await settle(); }, fail: async () => { no(new Error('lost')); await settle(); } })) };
    b.ed = new Function('env', `const { ta, api, opts, setTimeout, clearTimeout, b } = env, format = () => b.format, legalInFor = () => b.rules || '', legalInBody = () => b.rules ? { legalIn: b.rules } : {}, render = () => { if (b.broken) throw new Error('drawing'); }, renderStatus = () => {};\n${src.match(/  const rules = .*\n/)[0]}${debounce}\n${src.slice(from, to)}\nreturn ed;`)
      ({ ta: b.ta, api, opts, b, setTimeout: f => { timers.set(++id, f); return id; }, clearTimeout: t => timers.delete(t) });
    return b;
  };
  /** Somebody waits: got stays 'waiting' until the answer is there. */
  const wait = b => { const w = { got: 'waiting' }; b.ed.check().then(r => { w.got = r && (r.ok ? 'good: ' : 'bad: ') + r.text; }, e => { w.got = 'error: ' + e.message; }); return w; };

  // fb-0024: other Deck rules make the answer an old one
  { const c = box('1 Island'); c.format = 'constructed'; const v = wait(c); await c.asked[0].ok(); eq('checked for any cards', [v.got, c.ed.fresh()], ['good: 1 Island', true]); c.rules = 'modern'; eq('other Deck rules: not the answer any more', [c.ed.fresh(), c.ed.ok()], [false, false]); }
  // one click within 0.65 s after an edit: the box's own check overtakes it
  let b = box(''), w; b.type('1 Island'); w = wait(b); await b.pause();
  await b.asked[0].ok(); eq('overtaken: it waits for the newer check', w.got, 'waiting');
  await b.asked[1].ok(); eq('overtaken: a good list is good', w.got, 'good: 1 Island');
  b = box(''); b.type('1 Island'); w = wait(b); await b.pause(); await b.asked[1].ok();
  eq('the older request never answers: the newer one is enough', w.got, 'good: 1 Island');
  b = box(''); b.type('1 Island'); w = wait(b); await b.pause(); await b.asked[0].fail(); await b.asked[1].ok();
  eq('the older request fails: the newer one counts', [w.got, b.ed.error], ['good: 1 Island', null]);
  b = box(''); b.type('1 Island'); w = wait(b); await b.pause(); await b.asked[1].fail(); eq('the newest fails: no answer, and the box knows why', [w.got, b.ed.error.message, b.ed.checking], [null, 'lost', false]);
  w = wait(b); await b.asked[2].ok(); eq('after that the next click works', [w.got, b.ed.error], ['good: 1 Island', null]);
  // an answer for the old text never counts for the new one
  b = box('1 Island'); w = wait(b); b.type('1 bad card'); await b.asked[0].ok(); eq('typed on: the old answer does not count', [w.got, b.asked.length], ['waiting', 1]);
  b.type('2 bad cards'); await b.pause(); await b.asked[1].ok(); eq('typed on: the list as it is now', w.got, 'bad: 2 bad cards');
  b = box('1 Island'); w = wait(b); b.ed.setText('1 bad card'); await b.asked[0].ok(); eq('another deck in the same box: it is asked about', [w.got, b.asked.length], ['waiting', 2]);
  await (b.asked[1] || b.asked[0]).ok(); eq('another deck in the same box: its own answer', w.got, 'bad: 1 bad card');
  b = box('1 Island', { live: false }); w = wait(b); b.type('1 bad card'); await b.asked[0].ok(); await (b.asked[1] || b.asked[0]).ok(); eq('a box that never checks by itself', w.got, 'bad: 1 bad card');
  b = box('1 Island'); w = wait(b); b.format = 'brawl'; await b.asked[0].ok(); eq('another format', [w.got, (b.asked[1] || {}).format], ['waiting', 'brawl']);
  b = box('1 Island'); w = wait(b); b.ta.value = ''; b.ed.check(); await settle(); eq('emptied: nobody waits, no "Checking"', [w.got, b.ed.checking], [null, false]);
  // two boxes, several who wait, an error while drawing
  const one = box('1 Island'), two = box('1 bad card'), w1 = wait(one), w2 = wait(two); await two.asked[0].ok(); eq('two boxes: the other one is not touched', [w1.got, w2.got], ['waiting', 'bad: 1 bad card']);
  await one.asked[0].ok(); eq('two boxes: each its own answer', w1.got, 'good: 1 Island');
  b = box('1 Island'); w = wait(b); const also = wait(b); await b.asked[1].ok(); eq('everybody who waits is told', [w.got, also.got], ['good: 1 Island', 'good: 1 Island']);
  b = box('1 Island'); w = wait(b); b.broken = true; await b.asked[0].ok(); eq('an error while drawing is passed on', w.got, 'error: drawing');

  // no answer: every place says the box's own reason and never blames the list; a real problem keeps its sentence
  const view = (f, a, z, after = '') => { const t = fs.readFileSync(path.join(root, 'bridge/web/app/views', f), 'utf8').replace(/\r/g, ''), i = t.indexOf(a, after ? t.indexOf(after) : 0), j = t.indexOf(z, i); eq(`${f}: found "${a.trim()}"`, i > 0 && j > i, true); return t.slice(i, j); };
  const lab = `format: () => 'commander', name: () => 'x'`, setup = `const noCommanderText = () => null, lacksCommander = () => false, AI_NAMES = ['Ashling'], ctx = { editor: ed, ${lab} }, toast = m => { throw new Error(m); };`;
  const place = (cut, body) => new Function('ed', `${setup}\n${body(cut)}`);
  const places = {
    'Play setup, your list': place(view('play.js', '    const r0 = youEd.ok()', '    // 2026-12-17: the editor'), c => `const youEd = ed; ed.showProblems = () => {}; return (async () => {\n${c}\nreturn 'goes on'; })();`),
    'Play setup, a rival\'s list': place(view('play.js', '    const ed = oppEds[i];', '    // 0.3.3 (formats audit): a 7-card'), c => `const oppEds = [ed], i = 0; return (async () => {\n${c}\nreturn 'goes on'; })();`),
    'Real curve': place(view('labcurve.js', '    const r = ed.ok()', '    btn.disabled = true;', 'async function runQuick'), c => `return (async () => {\n${c}\nreturn 'goes on'; })();`),
    'Optimize, Save': place(view('laboptimize.js', '    const r0 = ed.ok()', '    const g = p.goal', 'async function save()'), c => `return (async () => {\n${c}\nreturn 'goes on'; })();`),
    'Optimize, Test it': place(view('laboptimize.js', '    const r0 = ed.ok()', '    try { const s', 'async function runTest()'), c => `return (async () => {\n${c}\nreturn 'goes on'; })();`),
    'Run test': place(view('labtest.js', '      const r = ed.ok()', '\n    }\n', 'async function runTest()'), c => `const alive = true, err = { set textContent(m) { throw new Error(m); } }; return (async () => {\n${c}\nreturn 'goes on'; })();`),
    'Watch AI play it': place(view('labwatch.js', '      const r = ed.ok()', '\n    }\n'), c => `const err = { set textContent(m) { throw new Error(m); } }; return (async () => {\n${c}\nreturn 'goes on'; })();`),
  };
  // the page's own api.check, with a server that is away, breaks, or sends something else
  const had = ['location', 'fetch'].map(n => [n, Object.getOwnPropertyDescriptor(globalThis, n)]), put = (n, value) => Object.defineProperty(globalThis, n, { value, configurable: true, writable: true });
  try {
    if (!globalThis.location) put('location', { search: '', hash: '', href: 'http://127.0.0.1/' });
    const { api } = await page('common/api.js'), reply = (status, type, text) => async () => ({ ok: status < 400, status, headers: { get: () => type }, text: async () => text, json: async () => JSON.parse(text) });
    const good = reply(200, 'application/json', '{"ok":true,"lines":[]}'), bad = reply(200, 'application/json', '{"ok":false,"lines":[]}');
    const away = { 'no server': [async () => { throw new TypeError('Failed to fetch'); }, "Can't reach the Proliferate server. Is it running?"], 'error 500': [reply(500, 'text/plain', 'java.lang.Error'), 'Server error 500: java.lang.Error'],
      'a web page': [reply(200, 'text/html', '<html>'), 'Unexpected reply from /api/check'], 'half an answer': [reply(200, 'application/json', '{"ok":tr'), 'Unexpected reply from /api/check'], 'an answer without the list': [reply(200, 'application/json', '{"error":"busy"}'), 'busy'] };
    for (const [name, go] of Object.entries(places)) {
      const said = async b => { try { return await go(b.ed); } catch (e) { return e.message; } };
      for (const [what, [server, why]] of Object.entries(away)) {
        const b = box('1 Island', { api }); put('fetch', server); const first = await said(b), shown = b.ed.error && b.ed.error.message;
        put('fetch', good); eq(`${name}, ${what}: the box's reason, and the next click works`, [first, shown, await said(b)], [why, why, 'goes on']);
      }
      const b = box('1 bad card', { api }); put('fetch', bad); eq(`${name}: a real problem keeps its sentence`, /^Fix the problems in the list first|^Your pasted list has problems|^Ashling's list has problems/.test(await said(b)), true);
    }
  } finally { for (const [n, d] of had) if (d) Object.defineProperty(globalThis, n, d); else delete globalThis[n]; }
};

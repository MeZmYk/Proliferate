// the one-time "What's new" panel and this version's release notes (common/whatsnew.js, docs/release-notes)
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, page, root }) => {
  // the page's modules look for these as they load; nothing here opens a window
  const had = {};
  for (const [k, v] of Object.entries({ localStorage: mem(), sessionStorage: mem(), location: { hash: '', search: '', href: 'http://127.0.0.1/' }, matchMedia: () => ({ matches: false, addEventListener() {} }),
    addEventListener() {}, document: fakeDocument(), window: globalThis })) if (!(k in globalThis)) { globalThis[k] = v; had[k] = 1; }
  try {
    const { inShort, afterUpdateNotes, decide, fullNotesUrl, initWhatsNew } = await page('common/whatsnew.js');
    const md = '## Proliferate 9.9\r\n\r\nBefore you update\r\n\r\n## In short\r\n\r\n- One <!-- x -->\r\n- Two\r\n\r\n## New\r\n\r\n- Long';
    eq('only the short list', inShort(md), '- One\n- Two');
    eq('the panel takes the short list', afterUpdateNotes(md), '- One\n- Two');
    eq('no short list', inShort('## A\n\nNew:\n- x'), '');
    eq('older notes as before', afterUpdateNotes('## A\n\nIntro\n\nNew:\n- x\n\nSomething not working? Tell us'), 'New:\n- x');
    eq('the link', fullNotesUrl('0.3.3'), 'https://github.com/cmiles7888/Proliferate/releases/tag/v0.3.3');
    const say = o => decide({ version: '0.3.3', seen: '0.3.2', returning: true, notes: md, ...o });
    eq('shown after an update', say({}), 'show');
    eq('coming from before the panel existed', say({ seen: null }), 'show');
    eq('once per version', say({ seen: '0.3.3' }), 'none');
    eq('not on a fresh install', say({ seen: null, returning: false }), 'record');
    eq('not without notes', say({ notes: '' }), 'record');
    await panel(eq, initWhatsNew, md);
    // the start buttons calm() looks for are really there, and look like that while a game starts
    const src = f => fs.readFileSync(path.join(root, 'bridge/web/app', f), 'utf8'), play = src('views/play.js'), home = src('views/home.js'), shell = src('shell.js');
    eq('Play setup: Start and Watch show the spinner', [/id="start"/.test(play), /id="watchAi"/.test(play), /const btn = watchRun \? \$\('#watchAi'\) : \$\('#start'\)/.test(play), /btn\.innerHTML = `<span class="spinner">/.test(play)], [true, true, true, true]);
    eq('Home: quick start shows the spinner', [/<button[^>]* data-quick /.test(home), /quick\.innerHTML = `<span class="spinner">/.test(home)], [true, true]);
    eq('Deck Lab: Watch a game is off while it starts', [/bindWatchButton\(\$\('#watchGame'\)/.test(src('views/labtest.js')), /btn\.disabled = true;/.test(src('views/labwatch.js'))], [true, true]);
    eq('this start is counted before the panel looks', shell.indexOf('\ncountSession();') > 0 && shell.indexOf('\ncountSession();') < shell.indexOf('initWhatsNew()'), true);
    // the notes themselves
    const notes = fs.readFileSync(path.join(root, 'docs/release-notes/0.3.3.md'), 'utf8'), points = inShort(notes).split('\n').filter(Boolean);
    eq('0.3.3: 6 to 8 points', [points.length >= 6 && points.length <= 8, points.every(p => p.startsWith('- '))], [true, true]);
    eq('0.3.3: short points', points.filter(p => p.length > 190), []);
    eq('0.3.3: saved decks for AI rivals is there', /AI rivals your own saved decks/.test(points.join()), true);
    if (fs.readFileSync(path.join(root, 'version.txt'), 'utf8').trim() === '0.3.3') eq('0.3.3: every point is proven and the marks are gone', notes.match(/<!--.{0,60}/g) || [], []);
    // every version's notes need "In short": without it the panel shows the download and install lines to people who just updated
    const now = fs.readFileSync(path.join(root, 'version.txt'), 'utf8').trim(), list = inShort(fs.readFileSync(path.join(root, `docs/release-notes/${now}.md`), 'utf8')).split('\n').filter(Boolean);
    eq('this version: "In short" has 3 to 8 short points', [list.length >= 3 && list.length <= 8, list.filter(p => !p.startsWith('- ') || p.length > 190)], [true, []]);
  } finally { for (const k in had) delete globalThis[k]; }
};
/** The whole way from the start of the app to the panel, with a made-up page, server and clock. */
async function panel(eq, initWhatsNew, notes) {
  const names = ['document', 'localStorage', 'sessionStorage', 'location', 'fetch', 'setTimeout'], had = names.map(n => Object.getOwnPropertyDescriptor(globalThis, n)), now = Date.now;
  let clock = 1e6, timers, buttons, shown, down;
  const flush = async () => { for (let i = 0; i < 20; i++) await new Promise(r => setImmediate(r)); };
  /** Does a button on the page match? "a, b" outside brackets = either; ".spinner" and ":disabled" are asked of the button. */
  const finds = sel => sel.split(/,(?![^(]*\))/).some(s => buttons.some(b => s.includes(b.is) && (!s.includes('.spinner') || b.spinner) && (!s.includes(':disabled') || b.disabled)));
  const makeDialog = () => {
    const on = {}, part = { textContent: '', focus() {}, addEventListener() {} };
    const d = { open: false, on, classList: { add() {}, contains: () => false }, querySelector: s => /input/.test(s) ? null : part, addEventListener: (t, f) => { (on[t] ||= []).push(f); },
      showModal() { d.open = true; shown.push(d); }, close() { d.open = false; (on.close || []).forEach(f => f()); }, remove() {} };
    d.fire = (type, target) => (on[type] || []).forEach(f => f({ target }));
    return d;
  };
  const start = async ({ keys = {}, page = [], offline = false } = {}) => {
    timers = []; shown = []; buttons = page; down = offline;
    const set = (n, value) => Object.defineProperty(globalThis, n, { value, configurable: true, writable: true });
    const doc = fakeDocument();
    set('document', { ...doc, querySelector: s => finds(s) ? {} : null, getElementById: () => null,
      createElement: t => t === 'template' ? { content: { firstElementChild: makeDialog() }, innerHTML: '' } : doc.createElement(t) });
    set('localStorage', mem()); set('sessionStorage', mem()); set('location', { hash: '#/home', search: '', href: 'http://127.0.0.1/' });
    set('setTimeout', (f, ms) => { timers.push({ f, ms }); return timers.length; });
    set('fetch', async u => { if (down) throw new Error('no answer'); const o = /whatsnew/.test(u) ? { version: '9.9', notes } : { status: 'none', running: false }; return { ok: true, status: 200, headers: { get: () => 'application/json' }, json: async () => o }; });
    for (const [k, v] of Object.entries(keys)) localStorage.setItem(k, v);
    initWhatsNew();
  };
  const tick = async () => { const t = timers.shift(); if (t) t.f(); await flush(); };
  const old = { 'app.whatsNewSeen': '9.8', 'app.tourSeen': '1', 'stackwise.sessions': '7' };
  try {
    Date.now = () => clock;
    await start({ keys: old }); await tick();
    eq('after an update the panel comes', [shown.length, localStorage.getItem('app.whatsNewSeen')], [1, '9.9']);
    // 1. a game is starting
    for (const [name, b] of [['Start', { is: '#start', spinner: true, disabled: true }], ['Start, enabled again meanwhile', { is: '#start', spinner: true, disabled: false }],
      ['Watch', { is: '#watchAi', spinner: true, disabled: true }], ['quick start', { is: '[data-quick]', spinner: true, disabled: true }], ['the Deck Lab\'s Watch a game', { is: '#watchGame', spinner: false, disabled: true }]]) {
      await start({ keys: old, page: [b] }); await tick();
      eq(`not while a game starts: ${name}`, [shown.length, localStorage.getItem('app.whatsNewSeen')], [0, '9.8']);
      buttons = []; await tick();
      eq(`it comes later: ${name}`, shown.length, 1);
    }
    await start({ keys: old, page: [{ is: '#start', spinner: false, disabled: true }, { is: '[data-quick]', spinner: false, disabled: true }] }); await tick();
    eq('a button that is only off (no deck yet) does not hold it back', shown.length, 1);
    // a long game: it keeps asking, one check at a time, and stops once it was shown
    const game = [{ is: '#start', spinner: true, disabled: true }], waits = [], pending = new Set();
    await start({ keys: old, page: game }); await tick();
    for (let i = 0; i < 200; i++) { pending.add(timers.length); waits.push((timers[0] || {}).ms); await tick(); }
    eq('a long game: one next check, always', [...pending], [1]);
    eq('a long game: every 15 s, after 15 minutes every 30 s', [waits[0], waits[59], waits[60], waits[199]], [15000, 15000, 30000, 30000]);
    eq('a long game: still not seen', [shown.length, localStorage.getItem('app.whatsNewSeen')], [0, '9.8']);
    down = true; for (let i = 0; i < 8; i++) await tick();
    eq('missed answers meanwhile do not end it', [shown.length, timers.length], [0, 1]);
    down = false; buttons = []; await tick();
    eq('after a long game the panel comes', [shown.length, localStorage.getItem('app.whatsNewSeen'), timers.length], [1, '9.9', 0]);
    shown[0].close(); await flush(); await tick();   // one tick: the dialog's own clean-up
    eq('closed: nothing asks again', [shown.length, timers.length], [1, 0]);
    await start({ keys: old, page: game }); await tick(); localStorage.setItem('app.whatsNewSeen', '9.9'); buttons = []; await tick();
    eq('shown in another window meanwhile: not here too', [shown.length, timers.length], [0, 0]);
    await start({ keys: old, offline: true }); for (let i = 0; i < 9; i++) await tick();
    eq('no server at the start: it gives up after a few tries', [shown.length, timers.length], [0, 0]);
    // 2. clicks
    const click = async (wait, from, to) => { await start({ keys: old }); await tick(); const d = shown[0], at = x => x === 'beside' ? d : {}; clock += wait; d.fire('pointerdown', at(from)); d.fire('click', at(to)); return d.open; };
    eq('a click meant for the screen under it leaves it open', await click(300, 'beside', 'beside'), true);
    eq('a drag out of the text leaves it open', await click(5000, 'text', 'beside'), true);
    eq('a click beside it closes it', await click(5000, 'beside', 'beside'), false);
    eq('a click in it leaves it open', await click(5000, 'text', 'text'), true);
    // 3. somebody new who answers the tour's question at once
    await start({ keys: { 'stackwise.sessions': '1' } }); localStorage.setItem('app.tourSeen', '1'); await tick();
    eq('somebody new does not get it after "No thanks"', [shown.length, localStorage.getItem('app.whatsNewSeen')], [0, '9.9']);
    await start({ keys: { 'stackwise.sessions': '1' }, offline: true }); await tick(); localStorage.setItem('app.tourSeen', '1'); down = false; await tick();
    eq('nor when the first question to the server failed', [shown.length, localStorage.getItem('app.whatsNewSeen')], [0, '9.9']);
    await start({ keys: { 'stackwise.sessions': '2' } }); await tick();
    eq('a second start from before the panel existed gets it', shown.length, 1);
  } finally {
    Date.now = now;
    names.forEach((n, i) => { if (had[i]) Object.defineProperty(globalThis, n, had[i]); else delete globalThis[n]; });
  }
}
function mem() { const m = {}; return { getItem: k => k in m ? m[k] : null, setItem: (k, v) => { m[k] = String(v); }, removeItem: k => { delete m[k]; } }; }
function fakeDocument() {
  const el = () => ({ classList: { contains: () => false, add() {}, remove() {}, toggle() {} }, style: { setProperty() {} }, dataset: {}, setAttribute() {}, appendChild() {}, append() {}, addEventListener() {}, querySelector: () => null, querySelectorAll: () => [] });
  return { ...el(), documentElement: el(), body: el(), head: el(), createElement: el, hidden: false };
}

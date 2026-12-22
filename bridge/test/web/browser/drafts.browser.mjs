// A deck list the player typed or pasted never disappears without a question or a way back: the ways the hunt found, played
// on the real page files (browser/fake.mjs: made-up server).  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//   node bridge/test/web/browser/drafts.browser.mjs [case ...]      WEB=<another copy's bridge/web> runs it on that copy
// exit code 0 = every case passed. Not part of run.mjs: it needs Playwright and an Edge or Chrome.
import fs from 'node:fs'; import path from 'node:path';
import { browser, fakeServer, sleep, read, go, dialogs, press, toasts, places, root, ORIGIN } from './fake.mjs';

const WEB = process.env.WEB || path.join(root, 'bridge/web'), only = process.argv.slice(2);
const KRENKO = 'Commander\n1 Krenko, Mob Boss\nDeck\n99 Mountain', ATRAXA = 'Commander\n1 Atraxa, Grand Unifier\nDeck\n99 Plains', ALPHA = 'Commander\n1 Alpha, the First\nDeck\n99 Forest', BETA = 'Commander\n1 Beta, the Second\nDeck\n99 Swamp';
const DECKS = { 'Alpha.txt': ALPHA, 'Beta.txt': BETA };
const cases = {};
const type = async (p, sel, text) => { await p.locator(sel).fill(text); };
const LAB = '#editor textarea.list', BOX = '[data-pane="paste"] textarea.list';

// ---- 3: the phone's Back with a pasted list in Import
cases['back-import'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, phone: true, hash: '#/decks' });
  await p.evaluate(() => document.querySelector('#import').click()); await sleep(400);
  await type(p, 'dialog[open] [name=text]', KRENKO);
  await p.evaluate(() => window.proliferateBack()); await sleep(400);
  eq('Back asks', await dialogs(p), ['Import a deck list', 'Discard the pasted list?']);
  await p.evaluate(() => window.proliferateBack()); await sleep(400);
  eq('Back on the question keeps the list', [await dialogs(p), await p.evaluate(() => (document.querySelector('dialog[open] [name=text]') || {}).value)], [['Import a deck list'], KRENKO]);
  if ((await dialogs(p)).length) await type(p, 'dialog[open] [name=text]', '');
  await p.evaluate(() => window.proliferateBack()); await sleep(400);
  eq('nothing pasted: it closes at once', await dialogs(p), []);
  await close();
};

// ---- 8: the server is started again while a list is in the Import box: the window loads itself again (shell.js pollServer)
cases['restart-import'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, hash: '#/decks' });
  await p.locator('#import').click(); await sleep(400);
  await type(p, 'dialog[open] [name=text]', KRENKO); await type(p, 'dialog[open] [name=name]', 'My Goblins'); await p.locator('dialog[open] [name=format]').selectOption('constructed');
  s.up = false;
  await p.locator('#serverDot.down').waitFor({ timeout: 15000 });
  const again = p.waitForEvent('load', { timeout: 20000 });
  s.up = true; await again; await sleep(1500);
  eq('the box is back', await dialogs(p), ['Import a deck list']);
  if ((await dialogs(p)).length) eq('with the list, its name and format', await p.evaluate(() => ['text', 'name', 'format'].map(n => document.querySelector(`dialog[open] [name=${n}]`).value)), [KRENKO, 'My Goblins', 'constructed']);
  if ((await dialogs(p)).length) { await type(p, 'dialog[open] [name=text]', ''); await press(p, 'Cancel'); }
  await p.reload(); await sleep(1200);
  eq('once only', await dialogs(p), []);
  await close();
};

const draft = (text, more = {}) => ({ 'stackwise.labDraft': JSON.stringify({ name: 'New deck', text, format: 'commander', commanders: [], ...more }) });
const recent = (...list) => ({ 'stackwise.recent': JSON.stringify(list.map((d, i) => ({ at: Date.now() - i * 60000, format: 'commander', ...d }))) });
const paste = async (p, text) => { await go(p, '#/play', 1200); await p.locator('[data-you="paste"]').click(); await type(p, BOX, text); await sleep(900); };
const labPlay = async p => { await go(p, '#/lab', 900); await p.locator('#play').click(); await sleep(1500); };
const edit = async (p, text) => { await go(p, '#/lab', 900); await type(p, LAB, text); await sleep(600); };

// ---- 1: a list typed in Play setup, then another one takes its place there
cases['play-box-lab'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, state: draft(ATRAXA) });
  await paste(p, KRENKO); await labPlay(p);
  let at = await places(p, s);
  eq('the Lab\'s list is in the box, the typed one in Recent decks', [at.play, at.recent], [ATRAXA, [KRENKO]]);
  eq('and it is said', (await toasts(p)).some(t => /Recent decks/.test(t)), true);
  await go(p, '#/home', 1200);
  await p.locator('.dtile', { hasText: 'Krenko, Mob Boss' }).first().locator('.dtile-main').click(); await sleep(900);
  if ((await dialogs(p)).length) await press(p, 'Discard'); await sleep(700);
  eq('its tile opens it', (await places(p, s)).lab, KRENKO);
  await close();
};
cases['play-box-problem'] = async (b, eq) => {
  const s = fakeServer({ decks: { ...DECKS, 'Broken.txt': '1 Broken, the Third\n99 Island' } }), { page: p, close } = await b.open(s, { web: WEB });
  await paste(p, KRENKO);
  await p.locator('[data-you="mine"]').click(); await p.locator('.dtile', { hasText: 'Broken' }).first().locator('.dtile-main').click(); await sleep(300);
  await p.locator('#start').click(); await sleep(1800);
  const at = await places(p, s);
  eq('the deck to fix is in the box, the typed list in Recent decks', [at.play, at.recent], ['1 Broken, the Third\n99 Island', [KRENKO]]);
  await close();
};
cases['play-box-quiet'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, state: draft(ATRAXA) });
  await labPlay(p); await edit(p, ATRAXA + '\n1 Sol Ring'); await labPlay(p); await edit(p, ATRAXA + '\n1 Opt'); await labPlay(p);
  eq('only edited in the Lab: nothing is put aside', [(await places(p, s)).recent, (await toasts(p)).filter(t => /Recent decks/.test(t))], [[], []]);
  await paste(p, KRENKO); await p.locator('#start').click(); await sleep(2500); await go(p, '#/home', 900);
  eq('played', (await places(p, s)).recent, [KRENKO]);
  await labPlay(p);
  eq('played and in Recent decks already: not twice', (await places(p, s)).recent, [KRENKO]);
  await paste(p, ALPHA); await labPlay(p);
  eq('another one', (await places(p, s)).recent, [ALPHA, KRENKO]);
  await close();
};

// ---- 2: "Remove from Recent decks" on a list that was never saved
cases['recent-remove'] = async (b, eq) => {
  const one = { name: 'Krenko, Mob Boss', text: KRENKO, commanders: [], shown: ['Krenko, Mob Boss'] };
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, state: recent({ name: 'Atraxa', text: ATRAXA }, one, { name: 'Mutant Menace', precon: 'Mutant Menace' }) });
  const tile = n => p.locator('.dtile', { hasText: n }).first(), names = async () => (await read(p, 'stackwise.recent')).map(d => d.name);
  eq('the button does not say "nothing is deleted" on it', [await tile('Krenko').locator('[data-act=forget]').getAttribute('title'), await tile('Mutant').locator('[data-act=forget]').getAttribute('title')].map(t => /nothing is deleted/.test(t)), [false, true]);
  await tile('Krenko').hover(); await tile('Krenko').locator('[data-act=forget]').click(); await sleep(700);
  eq('it is gone', await names(), ['Atraxa', 'Mutant Menace']);
  const undo = p.locator('.toast button', { hasText: 'Undo' });
  eq('with Undo', await undo.count(), 1);
  if (await undo.count()) { await undo.click(); await sleep(700); }
  eq('Undo brings it back to its place', [await names(), (await places(p, s)).recent, await tile('Krenko').count()], [['Atraxa', 'Krenko, Mob Boss', 'Mutant Menace'], [ATRAXA, KRENKO], 1]);
  await tile('Mutant').hover(); await tile('Mutant').locator('[data-act=forget]').click(); await sleep(500);
  eq('a precon: no Undo needed', [await names(), await undo.count()], [['Atraxa', 'Krenko, Mob Boss'], 0]);
  await close();
};

// ---- 6: a Lab list changed in Play setup, then the Lab saves its own
cases['lab-play-lab'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, state: draft(ALPHA + '\n1 Sol Ring', { name: 'Alpha', file: 'Alpha.txt', base: ALPHA }) });
  await labPlay(p);
  await type(p, BOX, ALPHA + '\n1 Sol Ring\n1 Opt'); await sleep(900);
  await go(p, '#/lab', 900); await p.locator('#save').click(); await sleep(400); await press(p, 'Save'); await sleep(900);
  eq('saved', s.decks['Alpha.txt'], ALPHA + '\n1 Sol Ring');
  await edit(p, ALPHA + '\n1 Sol Ring\n1 Ponder'); await labPlay(p);
  const at = await places(p, s);
  eq('the change made in Play setup is in Recent decks', [at.play, at.recent], [ALPHA + '\n1 Sol Ring\n1 Ponder', [ALPHA + '\n1 Sol Ring\n1 Opt']]);
  await close();
};

// ---- 7: a deck tile whose answer comes late
cases['late-tile'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB });
  s.slow['/api/deckfile'] = q => (q.get('name') === 'Alpha.txt' ? 2500 : 0);
  await p.locator('.dtile', { hasText: 'Alpha' }).first().locator('.dtile-main').click(); await sleep(300);
  await edit(p, KRENKO); await sleep(3000);
  eq('what was typed meanwhile stays', [(await places(p, s)).lab, await p.locator(LAB).inputValue()], [KRENKO, KRENKO]);
  await go(p, '#/home', 900); await p.locator('.dtile', { hasText: 'Alpha' }).first().locator('.dtile-main').click(); await sleep(2900);
  eq('and the tile asks', await dialogs(p), ['Discard changes to “New deck”?']);
  if ((await dialogs(p)).length) await press(p, 'Discard'); await sleep(2900);
  { const at = await places(p, s); eq('then it opens, and the discarded list is not kept', [at.lab, at.recent], [ALPHA, []]); }
  await close();
};

// ---- 4: two windows
cases['two-windows-lab'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, add, close } = await b.open(s, { web: WEB, hash: '#/lab', state: draft('') }), q = await add();
  await type(q, LAB, KRENKO); await sleep(700);
  await type(p, LAB, 'x'); await sleep(700);
  await go(q, '#/decks', 900);
  let at = await places(q, s);
  eq('the other window\'s letter is the draft, the list is in Recent decks', [at.lab, at.recent], ['x', [KRENKO]]);
  await go(q, '#/lab', 900); await type(q, LAB, ATRAXA); await sleep(700); await type(p, LAB, 'xy'); await sleep(700);
  await q.goto('about:blank'); await sleep(300);
  at = await places(p, s);
  eq('closing the window: the same', [at.lab, at.recent], ['xy', [ATRAXA, KRENKO]]);
  await go(p, '#/decks', 900); await go(p, '#/lab', 900); await go(p, '#/decks', 900);
  eq('the window whose draft it is keeps nothing twice', (await places(p, s)).recent, [ATRAXA, KRENKO]);
  await close();
};
cases['two-windows-play'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, add, close } = await b.open(s, { web: WEB }), q = await add('#/play');
  await go(p, '#/play', 1200); await paste(q, KRENKO);
  await p.locator('button[data-count="1"]').first().click(); await sleep(400);
  await go(q, '#/home', 900);
  const at = await places(q, s);
  eq('the list typed in the other window is in Recent decks', [at.play, at.recent], ['', [KRENKO]]);
  await close();
};

// ---- 8: the window closed right after typing
cases['close-at-once'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, hash: '#/lab', state: draft('') });
  await type(p, LAB, KRENKO); await p.goto(ORIGIN + '/blank.html');
  eq('the Lab', (await places(p, s)).lab, KRENKO);
  await p.goto(ORIGIN + '/app/#/decks'); await p.waitForSelector('#import'); await sleep(700);
  await p.locator('#import').click(); await sleep(400); await type(p, 'dialog[open] [name=text]', ATRAXA);
  await p.goto(ORIGIN + '/blank.html'); await p.evaluate(() => sessionStorage.clear());
  eq('the Import box', (await places(p, s)).recent, [ATRAXA]);
  await close();
};

// ---- J-6: the browser's storage is full
const fill = p => p.evaluate(() => { let n = 1 << 20, i = 0; while (n) { try { localStorage.setItem('junk' + i++, 'x'.repeat(n)); } catch { n >>= 1; } }
  const set = Storage.prototype.setItem; Storage.prototype.setItem = function (k, v) { if (this === localStorage && /^(app|play|stackwise)\./.test(k)) throw new DOMException('full', 'QuotaExceededError'); set.call(this, k, v); }; });
cases['full-new-deck'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, hash: '#/decks', state: draft(ALPHA, { name: 'Alpha', file: 'Alpha.txt', base: ALPHA }) });
  await fill(p);
  await p.locator('#new').click(); await sleep(900);
  eq('New deck is empty', [await p.locator(LAB).inputValue(), await p.locator('#deckName').inputValue()], ['', 'New deck']);
  await type(p, LAB, KRENKO); await sleep(700); await p.locator('#save').click(); await sleep(500);
  if ((await dialogs(p)).length) await press(p, 'Save'); await sleep(900);
  eq('the old deck\'s file is as it was', s.decks['Alpha.txt'], ALPHA);
  await type(p, LAB, ATRAXA); await sleep(700);
  eq('it is said', (await toasts(p)).some(t => /storage is full/i.test(t)), true);
  await go(p, '#/decks', 900); await go(p, '#/lab', 900);
  eq('left and back: the list is still there', await p.locator(LAB).inputValue(), ATRAXA);
  await p.locator('#play').click(); await sleep(1500);
  eq('Play this deck takes it along', await p.locator(BOX).inputValue(), ATRAXA);
  await close();
};

// ---- J-7: a deck that could not be saved
cases['save-fails'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, hash: '#/lab', state: draft(KRENKO, { name: 'Goblins' }) });
  const save = async fail => { s.saveFails = fail; await p.evaluate(() => { document.querySelectorAll('.toast').forEach(t => t.remove()); }); await p.locator('#save').click(); await sleep(400); await press(p, 'Save'); await sleep(700); return (await toasts(p)).join(' | '); };
  for (const [name, fail, want] of [
    ['disk full', { status: 500, body: 'java.nio.file.FileSystemException: C:\\Users\\x\\my-decks\\Goblins.txt.tmp: There is not enough space on the disk' }, /full.*free/i],
    ['not allowed', { status: 500, body: 'java.nio.file.AccessDeniedException: C:\\Users\\x\\my-decks\\Goblins.txt' }, /another name/i],
    ['another error', { status: 500, body: 'java.lang.IllegalStateException: boom' }, /not saved/i],
    ['no answer inside', { status: 200, contentType: 'application/json', body: 'null' }, /not saved/i],
    ['an empty answer', { status: 200, contentType: 'application/json', body: '{}' }, /not saved/i],
    ['not an answer', { status: 200, contentType: 'text/html', body: '<html>' }, /not saved/i]]) {
    const t = await save(fail);
    eq(`${name}: plain words`, [want.test(t), /java|exception|[\\/]|error \d/i.test(t), t], [true, false, t]);
  }
  eq('the list stays', (await places(p, s)).lab, KRENKO);
  eq('and saves later', [await save(null), s.decks['Goblins.txt']], ['Saved “Goblins”.', KRENKO]);
  await close();
};

// ---- two different pasted lists with one commander, both played: only a list that was really developed from the other replaces it
cases['two-lists-one-commander'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB });
  const cards = n => Array.from({ length: n }, (_, i) => `1 Goblin ${i}`).join('\n');   // the two lists share about 70 % of their lines
  const first = `Commander\n1 Krenko, Mob Boss\nDeck\n30 Mountain\n${cards(20)}\n1 Shock\n1 Opt`, other = `Commander\n1 Krenko, Mob Boss\nDeck\n43 Mountain\n${cards(20)}\n1 Sol Ring\n1 Ponder\n1 Duress\n1 Disenchant\n1 Regrowth\n1 Shatter`;
  const start = async () => { await sleep(900); await p.locator('#start').click(); await sleep(2500); await go(p, '#/home', 900); };
  const add = async (sel, text) => { await p.locator(sel).focus(); await p.keyboard.press('Control+End'); await p.keyboard.insertText(text); };
  const box = async () => { await go(p, '#/play', 1200); await p.locator('[data-you="paste"]').click(); };
  const now = async () => (await places(p, s)).recent;
  await paste(p, first); await start(); await box(); await add(BOX, '\n1 Duress'); await start();
  const second = first + '\n1 Duress';
  eq('typed on in the box: the newer version takes the older one\'s place', await now(), [second]);
  await paste(p, other); await start();
  eq('another list pasted over it: both stay', await now(), [other, second]);
  eq('each has its own name', new Set((await read(p, 'stackwise.recent')).map(d => d.name)).size, 2);
  await p.locator('.dtile', { hasText: 'Krenko, Mob Boss' }).first().locator('.dtile-main').click(); await sleep(1200);
  await add(LAB, '\n1 Opt'); await sleep(700); await labPlay(p); await start();
  eq('opened in the Lab, typed on and played: the newer version', await now(), [other + '\n1 Opt', second]);
  await edit(p, first); await labPlay(p); await start();
  eq('another list in the Lab: all stay', await now(), [first, other + '\n1 Opt', second]);
  await close();
};

// ---- an edited list of a saved deck, opened from its Recent tile and saved under another name
cases['recent-saved-as-new'] = async (b, eq) => {
  const T = ALPHA + '\n1 Opt', s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, state: recent({ name: 'Alpha, with unsaved changes', from: 'Alpha.txt', base: ALPHA, text: T, shown: ['Alpha, the First'] }) });
  await p.locator('.dtile', { hasText: 'with unsaved changes' }).first().locator('.dtile-main').click(); await sleep(1200);
  await p.locator('#deckName').fill('Two'); await p.locator('#save').click(); await sleep(400); await press(p, 'Save'); await sleep(900);
  eq('saved as Two, Alpha as it was', [s.decks['Two.txt'], s.decks['Alpha.txt']], [T, ALPHA]);
  eq('its Recent tile is Two', (await read(p, 'stackwise.recent')).map(d => [d.name, d.file, d.from || null, d.text || null]), [['Two', 'Two.txt', null, null]]);
  await close();
};

// ---- F1: a wholly different list pasted over a saved deck's changed list, in the Lab and in Play setup, then Play or Save
cases['pasted-over-saved'] = async (b, eq) => {
  const A = ALPHA + '\n1 Opt', B = 'Commander\n1 Alpha, the First\nDeck\n99 Forest\n1 Shock\n1 Duress';   // half of the lines or more are shared: still "Alpha, with unsaved changes"
  const start = async p => { await sleep(900); await p.locator('#start').click(); await sleep(2500); };
  const open = () => { const s = fakeServer({ decks: DECKS }); return b.open(s, { web: WEB, state: draft(ALPHA, { name: 'Alpha', file: 'Alpha.txt', base: ALPHA }) }).then(w => ({ s, ...w })); };
  for (const how of ['Play', 'Save']) {
    const { s, page: p, close } = await open();
    await edit(p, ALPHA); await p.locator(LAB).focus(); await p.keyboard.press('Control+End'); await p.keyboard.insertText('\n1 Opt'); await sleep(700); await labPlay(p); await start(p);
    eq(`${how}: the changed list is in Recent decks`, (await places(p, s)).recent, [A]);
    await edit(p, B);
    if (how === 'Play') { await labPlay(p); await start(p); } else { await p.locator('#save').click(); await sleep(500); await press(p, 'Save'); await sleep(1200); }
    const all = await read(p, 'stackwise.recent');
    eq(`Lab, ${how}: the list before stays, under a name of its own`, [all.some(d => d.text === A), new Set(all.map(d => d.name)).size === all.length, how === 'Play' ? all[0].text === B : s.decks['Alpha.txt'] === B], [true, true, true]);
    await close();
  }
  const { s, page: p, close } = await open();
  await edit(p, A); await labPlay(p); await start(p);
  await go(p, '#/play', 1200); await p.locator('[data-you="paste"]').click(); await type(p, BOX, B); await start(p);
  eq('Play setup: both stay', (await places(p, s)).recent.filter(t => t === A || t === B), [B, A]);
  await close();
};

// ---- F3: two windows: the second list put aside is another list than the first
cases['two-windows-second'] = async (b, eq) => {
  const add = async (p, sel, text) => { await p.locator(sel).focus(); await p.keyboard.press('Control+End'); await p.keyboard.insertText(text); await sleep(700); };
  for (const [name, state] of [['a pasted list', draft('')], ['a saved deck', draft(ALPHA, { name: 'Alpha', file: 'Alpha.txt', base: ALPHA })]]) {
    const s = fakeServer({ decks: DECKS }), { page: p, add: more, close } = await b.open(s, { web: WEB, hash: '#/lab', state }), q = await more();
    await type(q, LAB, KRENKO); await sleep(700); await type(p, LAB, 'x'); await sleep(700);
    await add(q, LAB, '\n1 Opt'); await type(p, LAB, 'xy'); await sleep(700);
    eq(`Lab, ${name}: typed on, one tile`, (await places(p, s)).recent.filter(t => /Krenko/.test(t)), [KRENKO + '\n1 Opt']);
    await type(q, LAB, ATRAXA); await sleep(700); await type(p, LAB, 'xyz'); await sleep(700);
    eq(`Lab, ${name}: another list: both stay`, (await places(p, s)).recent.filter(t => /Krenko|Atraxa/.test(t)), [ATRAXA, KRENKO + '\n1 Opt']);
    await close();
  }
  const RIVAL = '.opp:first-child [data-o="paste"] textarea.list';
  for (const [name, sel] of [['your list', BOX], ['a rival\'s list', RIVAL]]) {
    const s = fakeServer({ decks: DECKS }), { page: p, add: more, close } = await b.open(s, { web: WEB }), q = await more('#/play');
    await go(p, '#/play', 1200); await go(q, '#/play', 1200);
    if (sel === BOX) await q.locator('[data-you="paste"]').click(); else await q.locator('[data-m="paste"]').first().click();
    let n = 1; const click = async () => { await p.locator(`button[data-count="${n = n === 1 ? 2 : 1}"]`).first().click(); await sleep(700); };
    await type(q, sel, KRENKO); await sleep(900); await click();
    await type(q, sel, ATRAXA); await sleep(900); await click();
    eq(`Play setup, ${name}: both stay`, (await places(p, s)).recent, [ATRAXA, KRENKO]);
    await close();
  }
};

// ---- J-25: Recent decks is full. Rounds of "open Alpha, change it, play, do not save", in two windows in turn (their own store.js)
cases['recent-full'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, add, close } = await b.open(s, { web: WEB, state: recent({ name: 'Krenko, Mob Boss', text: KRENKO, shown: ['Krenko, Mob Boss'] }, { name: 'Beta', file: 'Beta.txt' }) }), q = await add();
  const round = (w, n) => w.evaluate(async ([text, base]) => { const m = await import('/app/common/store.js'); m.pushRecent({ name: 'Alpha, with unsaved changes', from: 'Alpha.txt', base, text, shown: ['Alpha, the First'], ...m.goOn() }); }, [`${ALPHA}\n1 Card ${n}`, ALPHA]);
  for (let n = 1; n <= 42; n++) { await round(n % 2 ? p : q, n); await sleep(30); }
  const now = (await places(p, s)).recent;
  eq('42 rounds: the other deck\'s unsaved list is still there', [now.length, now.includes(KRENKO)], [40, true]);
  eq('the last rounds of both windows too', now.slice(0, 2), [`${ALPHA}\n1 Card 42`, `${ALPHA}\n1 Card 41`]);
  await go(p, '#/play', 900); await go(p, '#/home', 1500);
  eq('and it has its tile on Home', await p.locator('.dtile', { hasText: 'Krenko, Mob Boss' }).count(), 1);
  await close();
};

// ---- 40 lists of 100 cards: kept, all reachable on Home, and with the storage full it is said. SHOTS=<folder> = pictures
cases['recent-forty'] = async (b, eq) => {
  const big = n => `Commander\n1 Leader Number ${n}, of the Long Name\nDeck\n` + Array.from({ length: 99 }, (_, i) => `1 A Card With Quite a Long Name ${n}-${i} (ABC) ${i}`).join('\n');
  for (const [size, phone] of [[1280], [360, true]]) {
    const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, phone }); await p.setViewportSize({ width: size, height: size === 360 ? 740 : 800 });
    for (let n = 1; n <= 40; n++) await p.evaluate(async ([n, text]) => { const m = await import('/app/common/store.js'); m.pushRecent({ name: `Leader Number ${n}, of the Long Name`, text, shown: [`Leader Number ${n}, of the Long Name`], ...m.goOn() }); }, [n, big(n)]);
    await sleep(3500); await p.goto(ORIGIN + '/blank.html'); await p.goto(ORIGIN + '/app/#/home'); await p.waitForSelector('#recent .dtile'); await sleep(1500);
    const all = Array.from({ length: 40 }, (_, i) => big(40 - i));
    eq(`${size}: the browser and the server's copy hold every list, whole`, [JSON.stringify((await places(p, s)).recent) === JSON.stringify(all), JSON.stringify(JSON.parse(s.prefs.keys['stackwise.recent']).map(d => d.text)) === JSON.stringify(all)], [true, true]);
    const seen = () => p.evaluate(() => [[...document.querySelectorAll('#recent .dtile:not(.new)')].filter(t => t.offsetParent).length, document.documentElement.scrollWidth <= innerWidth]);
    const few = await seen(), btn = p.locator('#recentAll'); eq(`${size}: a row, and a button for the rest`, [few[0] < 40, few[1], await btn.isVisible() && await btn.textContent()], [true, true, 'Show all 40']);
    if (process.env.SHOTS) await p.screenshot({ path: `${process.env.SHOTS}/recent-${size}-few.png`, fullPage: true });
    if (await btn.count()) await btn.click(); await sleep(900);
    eq(`${size}: every list has its tile, nothing sticks out`, await seen(), [40, true]);
    const y = l => l.evaluate(e => { const r = e.getBoundingClientRect(); return (r.top + r.bottom) / 2; });
    eq(`${size}: the button and "Open library" on one line`, Math.abs(await y(btn) - await y(p.locator('.section-title', { has: btn }).locator('a'))) < 12, true);
    if (process.env.SHOTS) { await p.screenshot({ path: `${process.env.SHOTS}/recent-${size}-all.png` }); await p.locator('#recent .dtile.new').scrollIntoViewIfNeeded(); await sleep(300); await p.screenshot({ path: `${process.env.SHOTS}/recent-${size}-end.png` }); }
    if (await btn.count()) await btn.click(); await sleep(300); eq(`${size}: Show fewer`, await seen(), few);
    await fill(p); await p.evaluate(async text => { const m = await import('/app/common/store.js'); m.pushRecent({ name: 'One more', text, shown: ['One more'] }); }, big(99)); await sleep(500);
    eq(`${size}: storage full: it is said, and this window still has the list`, [(await toasts(p)).some(t => /storage is full/i.test(t)), await p.evaluate(async () => (await import('/app/common/store.js')).recentDecks()[0].name)], [true, 'One more']);
    await close();
  }
};

// ---- J-26: Import, Open in Deck Lab, Cancel at the question: the box opened again, emptied by hand, then a restart
cases['import-emptied'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS }), { page: p, close } = await b.open(s, { web: WEB, hash: '#/decks', state: draft(ATRAXA) }), TEXT = 'dialog[open] [name=text]';
  await p.locator('#import').click(); await sleep(400); await type(p, TEXT, KRENKO);
  await press(p, 'Open in Deck Lab'); await sleep(900); await press(p, 'Cancel'); await sleep(600);
  eq('Cancel: the list is in the box again', [await dialogs(p), await p.locator(TEXT).inputValue()], [['Import a deck list'], KRENKO]);
  await type(p, TEXT, ''); await p.reload(); await sleep(2000);
  eq('emptied, then a restart: no box, and no tile either', [await dialogs(p), (await places(p, s)).recent], [[], []]);
  await close();
};

// ---- J-11: the open deck was renamed in another window, then saved here
cases['renamed-elsewhere'] = async (b, eq) => {
  const s = fakeServer({ decks: { ...DECKS } }), { page: p, close } = await b.open(s, { web: WEB, hash: '#/lab', state: draft(ALPHA, { name: 'Alpha', file: 'Alpha.txt', base: ALPHA }) });
  await type(p, LAB, ALPHA + '\n1 Opt'); await sleep(700);
  s.decks['Zeta.txt'] = s.decks['Alpha.txt']; delete s.decks['Alpha.txt'];
  await p.locator('#save').click(); await sleep(400); await press(p, 'Save'); await sleep(900);
  eq('both are there', [s.decks['Zeta.txt'], s.decks['Alpha.txt']], [ALPHA, ALPHA + '\n1 Opt']);
  eq('it says that this is a new deck, and why', (await toasts(p)).some(t => /new deck.*renamed/.test(t)), true);
  await close();
};

// ---- stored data of 0.3.2 (test/web/v0.3.2/data.json, written by its own pages), and 0.3.2 on what this version wrote.
//      The second needs 0.3.2's page files: OLD=<bridge/web of v0.3.2>
const seenIn = async (p, s) => {
  await go(p, '#/home', 1500);
  const tiles = await p.evaluate(() => [...document.querySelectorAll('.dtile .dtile-name')].map(x => x.textContent));
  await go(p, '#/lab', 1000); const lab = [await p.locator('#deckName').inputValue(), await p.locator(LAB).inputValue()];
  await go(p, '#/play', 1500); await p.locator('[data-you="paste"]').click(); const play = await p.locator(BOX).inputValue();
  await go(p, '#/home', 1000);
  return { tiles, lab, play, recent: (await places(p, s)).recent };
};
cases['data-0.3.2'] = async (b, eq) => {
  const old = JSON.parse(fs.readFileSync(new URL('../v0.3.2/data.json', import.meta.url), 'utf8')), recents = JSON.parse(old.profile['stackwise.recent']);
  for (const [name, state] of [['same profile', old.profile], ['empty profile', {}]]) {
    const s = fakeServer({ decks: DECKS, prefs: structuredClone(old.prefs) }), { page: p, close } = await b.open(s, { web: WEB, state });
    const got = await seenIn(p, s);
    eq(`${name}: recent lists, the Lab's deck and the Play box are there`, [recents.every(d => got.tiles.includes(d.name)), got.lab, got.play, got.recent],
      [true, ['Alpha', JSON.parse(old.profile['stackwise.labDraft']).text], JSON.parse(old.profile['stackwise.lobby']).text, recents.map(d => d.text)]);
    await close();
  }
};
if (process.env.OLD) cases['back-to-0.3.2'] = async (b, eq) => {
  const s = fakeServer({ decks: DECKS, prefs: null }); let w = await b.open(s, { web: WEB, state: draft(ATRAXA) }), p = w.page;
  await paste(p, KRENKO); await labPlay(p);   // Krenko put aside
  await type(p, BOX, ALPHA + '\n1 Opt'); await sleep(900); await edit(p, ATRAXA + '\n1 Opt'); await sleep(3500);
  const mine = await seenIn(p, s); await sleep(3500);
  const state = await p.evaluate(() => ({ ...localStorage }));
  await w.close();
  for (const [name, st] of [['same profile', state], ['empty profile', {}]]) {
    w = await b.open(s, { web: process.env.OLD, state: st }); p = w.page;
    const old = await seenIn(p, s);
    eq(`0.3.2, ${name}: nothing is missing`, old, mine);
    await w.close();
  }
  eq('(there was something to miss)', [mine.recent, mine.lab[1], mine.play], [[KRENKO], ATRAXA + '\n1 Opt', ALPHA + '\n1 Opt']);
};

// ---- a deck file the server cannot read: said long enough to read, whole, and not called a deck without a commander
cases['unreadable'] = async (b, eq) => {
  const why = "Bare.dck: this .dck file has no [metadata] section, so Forge can't read it. Put the lines [metadata] and Name=My deck at its top, or change its ending to .txt";
  const s = fakeServer({ decks: { 'Alpha.txt': ALPHA, 'Bare.dck': 'x', 'Leaderless.txt': '1 Krenko, Mob Boss\n99 Mountain', 'Empty.txt': '' } }), real = s.answer;
  s.answer = r => { const u = new URL(r.request().url()); return u.pathname === '/api/deckfile' && /^(Bare\.dck|Empty\.txt)$/.test(u.searchParams.get('name')) ? r.fulfill({ status: 200, json: u.searchParams.get('name') === 'Bare.dck' ? { error: why } : { name: 'Empty', text: '' } }) : real(r); };
  const { page: p, close } = await b.open(s, { web: WEB }); await p.setViewportSize({ width: 1366, height: 768 });
  await go(p, '#/decks', 1500); await p.locator('.dtile[data-file="Bare.dck"] .dtile-main').first().click(); await sleep(8000);
  eq('Deck Library: 8 seconds later the notice is still there, no editor opened', [await toasts(p), await p.evaluate(() => location.hash), await read(p, 'stackwise.labDraft')], [[why], '#/decks', null]);
  await go(p, '#/play', 1500); await p.locator('[data-you="mine"]').click();
  const pick = async f => { await p.locator(`[data-pane="mine"] .dtile[data-file="${f}"] .dtile-main`).first().click(); await sleep(500); return p.locator('.sb-nocmd').allTextContents(); };
  eq('a list without a commander: the bar says so', await pick('Leaderless.txt'), ['Leaderless has no commander.']);
  eq('a deck with one: nothing', await pick('Alpha.txt'), []);
  eq('a file nobody could read: nothing about a commander', await pick('Bare.dck'), []);
  const top = () => p.evaluate(() => Math.round(document.querySelector('#start').getBoundingClientRect().top)), y = await top();   // (under the mouse it lifts by 1 px)
  await p.locator('#start').click(); await sleep(1200);
  const e = await p.evaluate(() => { const x = document.querySelector('#startErr'); return [x.textContent, x.scrollHeight <= x.clientHeight + 1]; });
  eq('Start says why, whole, starts nothing and stays where it is', [...e, s.started || null, Math.abs(await top() - y) <= 2], [why, true, null, true]);
  eq('a readable empty list: nothing until Start ...', await pick('Empty.txt'), []);
  await p.locator('#start').click(); await sleep(1200);
  eq('... then what is true: it has no commander', [await p.locator('#startErr').textContent(), s.started || null], ['Empty has no commander. Pick it in the Commander box under the list, then start again.', null]);
  await close();
};

//CASES
let passed = 0, failed = 0;
const b = await browser();
for (const [name, run] of Object.entries(cases)) {
  if (only.length && !only.includes(name)) continue;
  const p0 = passed, f0 = failed;
  const eq = (what, got, want) => { if (JSON.stringify(got) === JSON.stringify(want)) { passed++; return; } failed++; console.log(`FAIL ${name}: ${what}\n     got:  ${JSON.stringify(got)}\n     want: ${JSON.stringify(want)}`); };
  let timer;
  try { await Promise.race([run(b, eq), new Promise((_, no) => { timer = setTimeout(() => no(new Error('90 s passed')), 90000); })]); } catch (e) { failed++; console.log(`FAIL ${name} stopped: ${String(e && e.stack || e).slice(0, 700)}`); }
  clearTimeout(timer);
  console.log(`${name.padEnd(16)} ${passed - p0} passed, ${failed - f0} failed`);
}
if (b.errors.length) { failed++; console.log('FAIL errors on the page:\n' + b.errors.join('\n')); }
await b.close();
console.log(failed ? `${failed} BROWSER CHECKS FAILED` : `ALL ${passed} BROWSER CHECKS PASSED`);
process.exit(failed || !passed ? 1 : 0);

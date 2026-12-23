// Play setup starts one game, however often Start and Watch are clicked (views/play.js)
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, root }) => {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/views/play.js'), 'utf8').replace(/\r/g, '');
  const from = src.indexOf('  let watchRun = false;'), to = src.indexOf('  // R10 formats: Planechase', from);
  eq('the two buttons are found', from > 0 && to > from, true);
  const make = new Function('env', `const { $, view, sessionStorage, st, practice, validateYou, startGame, summary } = env;
    let errSig = null, houseRules = false, alive = false; const AI_NAMES = [], generatesDecks = () => false, fullLabel = f => f, validateOpp = async () => ({}), variantBody = () => ({}), startingLife = () => 40,
      gameState = async () => ({}), showGame = () => {}, persist = () => {}, pushRecent = () => {}, setupSig = () => '';
    ${src.slice(from, to)}`);
  /** clicks: what is pressed while the deck is still being checked; the button is enabled again before each, as summary() does. */
  const play = async (first, ...clicks) => {
    const button = text => ({ innerHTML: text, disabled: false, focus() {} }), on = { '#start': button('Start game'), '#watchAi': button('Watch'), '#startErr': { textContent: '' } };
    const sent = [], stored = [], checks = [];
    const enable = () => { on['#start'].disabled = on['#watchAi'].disabled = false; };
    // a disabled button hears no click (mouse, Enter or Space)
    const press = id => { if (!on[id].disabled) on[id].onclick(); };
    make({ $: s => on[s], view: { querySelector: s => ['#start', '#watchAi'].some(id => s.includes(id) && /spinner/.test(on[id].innerHTML)) ? {} : null }, sessionStorage: { setItem: (k, v) => stored.push(k) },
      st: { format: 'commander', oppCount: 0, opps: [], styles: [] }, practice: { on: () => false, apply() {} }, summary: enable,
      validateYou: () => new Promise(ok => checks.push(() => ok({ deck: { file: 'a.txt' } }))), startGame: async b => { sent.push(b.watch ? 'watch' : 'play'); return {}; } });
    const settle = async () => { for (let i = 0; i < 5; i++) await new Promise(r => setImmediate(r)); };
    press(first); await settle();
    for (const c of clicks) { enable(); press(c); await settle(); }
    checks.splice(0).forEach(f => f()); await settle();
    const once = { sent: [...sent], labels: [on['#start'].innerHTML, on['#watchAi'].innerHTML], watchBack: stored.length };
    press(first); await settle(); checks.splice(0).forEach(f => f()); await settle();
    return { ...once, again: sent.length - once.sent.length };
  };
  const labels = ['Start game', 'Watch'];
  eq('Start once', await play('#start'), { sent: ['play'], labels, watchBack: 0, again: 1 });
  eq('Watch once', await play('#watchAi'), { sent: ['watch'], labels, watchBack: 1, again: 1 });
  eq('Start twice', await play('#start', '#start'), { sent: ['play'], labels, watchBack: 0, again: 1 });
  eq('Watch, then Start', await play('#watchAi', '#start'), { sent: ['watch'], labels, watchBack: 1, again: 1 });
  eq('Start, then Watch', await play('#start', '#watchAi'), { sent: ['play'], labels, watchBack: 0, again: 1 });
  eq('Watch twice', await play('#watchAi', '#watchAi'), { sent: ['watch'], labels, watchBack: 1, again: 1 });
  // Deck Lab, "Watch a game": the list is checked before the button goes off
  const lab = fs.readFileSync(path.join(root, 'bridge/web/app/views/labwatch.js'), 'utf8').replace(/\r/g, ''), cut = lab.indexOf('export function bindWatchButton');
  eq('the Deck Lab button is found', cut > 0, true);
  const bind = new Function('startGame', 'location', 'sessionStorage', `const rivalNames = () => ['A', 'B', 'C'], noCommanderText = () => null; ${lab.slice(cut).replace('export ', '')}\nreturn bindWatchButton;`);
  const settle = async () => { for (let i = 0; i < 5; i++) await new Promise(r => setImmediate(r)); };
  /** Two quick clicks; answers: what each check of the list says, in turn. together = both answers at once, else the second once the first start is through. */
  const labPlay = async (answers, together) => {
    const btn = { innerHTML: 'Watch a game', disabled: false }, err = { textContent: '' }, checks = [], sent = [];
    const ed = { text: () => '1 Island', ok: () => false, focus() {}, payload: name => ({ name }), check: () => new Promise((ok, no) => checks.push(() => { const a = answers.shift(); a === 'lost' ? no(new Error('lost')) : ok({ ok: a }); })) };
    bind(async b => { sent.push(b); return {}; }, { hash: '#/lab' }, { setItem() {} })(btn, { editor: ed, name: () => 'x', format: () => 'commander' }, () => ({}), err);
    const click = () => { if (!btn.disabled) Promise.resolve(btn.onclick()).catch(() => {}); };
    click(); click(); await settle();
    if (together) { checks.splice(0).forEach(f => f()); await settle(); }
    while (checks.length) { checks.shift()(); await settle(); }
    const starts = sent.length;
    click(); await settle(); while (checks.length) { checks.shift()(); await settle(); }
    return { starts, again: sent.length - starts, label: btn.innerHTML, off: btn.disabled };
  };
  const fine = { label: 'Watch a game', off: false };
  eq('Deck Lab: two quick clicks, both lists checked at once', await labPlay([true, true, true], true), { starts: 1, again: 1, ...fine });
  eq('Deck Lab: the second list comes back when the first start is through', await labPlay([true, true, true], false), { starts: 1, again: 1, ...fine });
  eq('Deck Lab: a list with a problem, then a good one', await labPlay([false, true], false), { starts: 0, again: 1, ...fine });
  eq('Deck Lab: the check got no answer, then a good one', await labPlay(['lost', true], false), { starts: 0, again: 1, ...fine });
  // Deck Lab, "Run test" and "Watch a game" together, with the editor's own check() (a newer check makes the older one give up)
  const cutOut = (f, a, b) => { const t = fs.readFileSync(path.join(root, 'bridge/web/app', f), 'utf8').replace(/\r/g, ''), i = t.indexOf(a), j = t.indexOf(b, i); eq(`found in ${f}`, i > 0 && j > i, true); return t.slice(i, j); };
  const own = cutOut('common/deckeditor.js', '  const ed = { result: null', '  function renderStatus() {'), both = cutOut('views/labtest.js', '  checkCaps();\n\n', '  async function poll(');
  /** before: the list was good before the last edit (an older answer is still there). what: the buttons clicked one after the other; each check is answered in turn, and everything else runs in between. */
  let leave = '';   // the tab is left while 'check' (the list), 'run' or 'status' is being asked: its parts are gone
  const testTab = async (before, ...what) => {
    const btn = text => ({ innerHTML: text, disabled: false }), on = { '#run': btn('Run test'), '#watchGame': btn('Watch a game'), '#runErr': { textContent: '' }, '#results': {}, '#capWarn': {}, '#form': { hidden: false } };
    const checks = [], sent = [], errors = [], env = { alive: true }; let running = false;
    const left = at => { if (leave !== at) return; env.alive = false; for (const k of Object.keys(on)) delete on[k]; };
    const editor = new Function('api', 'before', `const ta = { value: '1 Island', focus() {}, addEventListener() {} }, opts = {}, debounce = f => f, format = () => 'commander', rules = () => 'commander|', legalInBody = () => ({}), render = () => {}, renderStatus = () => {};\n${own}\ned.result = before ? { ok: true } : null; return ed;`)
      ({ check: () => new Promise(ok => checks.push(() => { left('check'); ok({ ok: true }); })) }, before);
    // the server: one test at a time (TesterServer.run)
    const api = { run: async () => { if (running) return { error: 'a test is already running' }; running = true; sent.push('test'); left('run'); return { started: true }; } };
    const bindWatch = bind(async () => { sent.push('watch'); return {}; }, { hash: '#/lab' }, { setItem() {} });
    new Function('env', 'life', `with (life) { const { $, ctx, api, bindWatchButton, poll } = env, o = { opps: [], oppCount: 3, games: 1, maxRounds: 60 }, checkCaps = () => { $('#capWarn').hidden = true; return { rounds: 60, minutes: 9 }; }, body = {}, noCommanderText = () => null, save = () => {}, toast = () => {};\n${both}\n}`)
      ({ $: s => on[s] || null, ctx: { editor, format: () => 'commander', name: () => 'x' }, api, bindWatchButton: bindWatch, poll: async () => { await 0; left('status'); if (env.alive) on['#form'].hidden = running; } }, env);
    for (const w of what) if (!on[w].disabled && !on['#form'].hidden) Promise.resolve(on[w].onclick()).catch(e => errors.push(e.message));
    await settle(); while (checks.length) { checks.shift()(); await settle(); }
    if (leave) return { sent, errors };
    return { sent, says: on['#runErr'].textContent, labels: [on['#run'].innerHTML, on['#watchGame'].innerHTML], off: on['#run'].disabled || on['#watchGame'].disabled };
  };
  const quiet = { says: '', labels: ['Run test', 'Watch a game'], off: false };
  for (const before of [false, true]) {
    const list = before ? 'edited list' : 'new list';
    eq(`${list}: Run test once`, await testTab(before, '#run'), { sent: ['test'], ...quiet });
    eq(`${list}: Run test twice`, await testTab(before, '#run', '#run'), { sent: ['test'], ...quiet });
    eq(`${list}: Run test, then Watch`, await testTab(before, '#run', '#watchGame'), { sent: ['test'], ...quiet });
    eq(`${list}: Watch, then Run test`, await testTab(before, '#watchGame', '#run'), { sent: ['watch'], ...quiet });
  }
  for (const [at, sent] of [['check', []], ['run', ['test']], ['status', ['test']]]) { leave = at; eq(`Run test, then another tab during "${at}": no page error`, await testTab(false, '#run'), { sent, errors: [] }); }
  // Home's quick start switches its button off, and redrawing leaves it alone while it starts
  const home = fs.readFileSync(path.join(root, 'bridge/web/app/views/home.js'), 'utf8');
  eq('Home: quick start stays off while it starts', [/quick\.disabled = true;\s+quick\.innerHTML = `<span class="spinner">/.test(home), /if \(q && !q\.querySelector\('\.spinner'\)\) \{ q\.disabled = !last;/.test(home)], [true, true]);
};

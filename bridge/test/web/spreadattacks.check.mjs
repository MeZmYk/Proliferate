// 0.3.4 (fb-0119, fb-0186): Play setup, "AI attacks: Strongest player / Spread around" (views/play.js, views/home.js)
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, root }) => {
  const read = f => fs.readFileSync(path.join(root, 'bridge/web/app/views', f), 'utf8').replace(/\r/g, '');
  const src = read('play.js'), home = read('home.js');
  const cut = (s, a, b) => { const i = s.indexOf(a), j = s.indexOf(b, i); eq(`found: ${a.trim()}`, i > 0 && j > i, true); return s.slice(i, j); };
  const saved = cut(src, '    spreadAttacks: saved.', '\n'), pick = cut(src, '  const canSpread = ', "  $('#tableBracket').value"), start = cut(src, "  $('#start').onclick = async () => {", '  // R10 formats: Planechase');
  /** lobby: what an earlier visit saved; click: '0' or '1' is pressed; now: the table (rivals, variant, practice). Then Start. */
  const visit = async (lobby, click = null, now = {}) => {
    const { practising = false, ...table } = now;
    const st = { format: 'commander', variant: '', archenemySeat: 0, oppCount: 3, opps: [{}, {}, {}], styles: [], seed: '', ...new Function('saved', `return {${saved}\n};`)(lobby), ...table };
    const on = { '#spreadLine': {}, '#spreadNote': {}, '#start': { innerHTML: 'Start game', focus() {} }, '#startErr': {} }, sent = []; let kept = lobby;
    const buttons = ['0', '1'].map(spread => ({ dataset: { spread }, setAttribute(k, v) { this[k] = v; } }));
    const env = { $: s => on[s], st, practice: { on: () => practising, apply: b => { if (practising) b.opponents = []; } }, view: { querySelector: () => null, querySelectorAll: () => buttons },
      persist: () => { kept = JSON.parse(JSON.stringify(st)); }, startGame: async b => { sent.push(JSON.parse(JSON.stringify(b))); return {}; } };
    const draw = new Function('env', `const { $, st, practice, view, persist, startGame } = env; let watchRun = false, errSig = null, houseRules = false, alive = false;
      const AI_NAMES = ['A', 'B', 'C'], generatesDecks = () => false, fullLabel = f => f, validateYou = async () => ({ deck: {} }), validateOpp = async () => ({ random: true }), variantBody = () => ({}), startingLife = () => 0,
        gameState = async () => ({}), showGame = () => {}, pushRecent = () => {}, setupSig = () => '', summary = () => {};\n${pick}\n${start}\nreturn drawSpread;`)(env);
    draw();
    if (click != null) buttons[click].onclick();
    await on['#start'].onclick();
    eq('no error', on['#startErr'].textContent, '');
    return { shown: !on['#spreadLine'].hidden, help: !on['#spreadNote'].hidden, pressed: buttons.findIndex(b => b['aria-pressed'] === 'true'), sent: sent.map(b => ('spreadAttacks' in b ? b.spreadAttacks : 'not sent')), kept };
  };
  const { kept: none, ...first } = await visit({});
  eq('nothing chosen: shown, off, not sent', first, { shown: true, help: false, pressed: 0, sent: ['not sent'] });
  const { kept, ...chosen } = await visit({}, 1);
  eq('Spread around: sent', chosen, { shown: true, help: true, pressed: 1, sent: [true] });
  eq('... and remembered', [kept.spreadAttacks, none.spreadAttacks], [true, false]);
  const { kept: later, ...next } = await visit(kept);
  eq('the next visit', next, { shown: true, help: true, pressed: 1, sent: [true] });
  eq('back to Strongest player', await visit(later, 0).then(v => [v.pressed, v.sent, v.kept.spreadAttacks]), [0, ['not sent'], false]);
  for (const [what, now, there] of [['one rival', { oppCount: 1 }, false], ['two rivals', { oppCount: 2 }, true], ['Practice', { practising: true }, false], ['Team battle', { variant: 'team' }, true],
    ['you are the Archenemy', { variant: 'archenemy' }, false], ['an AI is the Archenemy', { variant: 'archenemy', archenemySeat: 2 }, true]])
    eq(what, await visit(kept, null, now).then(v => [v.shown, v.help, v.sent, v.kept.spreadAttacks]), [there, there, [there ? true : 'not sent'], true]);
  // Home's quick start (three rivals) uses the remembered choice
  const quick = new Function('lobby', `return { ${cut(home, '...(lobby.spreadAttacks', ',   //')} };`);
  eq('Home', [quick({ spreadAttacks: true }), quick({}), quick({ spreadAttacks: false })], [{ spreadAttacks: true }, {}, {}]);
};

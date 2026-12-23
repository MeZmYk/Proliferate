// 0.3.4 (fb-0124): Play setup, one bracket for the random AI decks of the whole table (views/play.js)
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, root }) => {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/views/play.js'), 'utf8').replace(/\r/g, '');
  const cut = (a, b) => { const i = src.indexOf(a), j = src.indexOf(b, i); eq(`found: ${a.trim()}`, i > 0 && j > i, true); return src.slice(i, j); };
  const pick = cut("  $('#tableBracket').value", '  drawLife();'), note = cut('  const rivalBracket = async', '  // ---------------------------------------------------------------- summary + start');
  const deck = cut('  async function validateOpp(i) {', "    if (o.mode === 'precon') {") + '  }';
  /** saved: what an earlier visit left; choose: what is picked now (null = nothing); mine: the player's own deck's bracket. */
  const table = async (saved, choose, mine = 4, format = 'commander') => {
    const st = { format, matchBracket: false, tableBracket: 0, opps: [{ mode: 'random' }, { mode: 'random' }, { mode: 'random' }], ...saved };
    const on = { '#tableBracket': {}, '#matchNote': {}, '#matchWrap': {} }, rand = {};
    const f = new Function('$', 'st', 'view', 'yourBracket', `const persist = () => {}, summary = () => {}, precons = { length: 184 }, generatesDecks = () => false, fullLabel = x => x;\n${note}\n${pick}\n${deck}\nreturn { validateOpp, drawMatchNote };`)
      (s => on[s], st, { isConnected: true, querySelectorAll: () => [rand] }, async () => mine);
    const shown = on['#tableBracket'].value;
    if (choose != null) on['#tableBracket'].onchange({ target: { value: choose } });
    await f.drawMatchNote();
    const decks = []; for (let i = 0; i < 3; i++) decks.push(await f.validateOpp(i));
    return { shown, decks, note: on['#matchNote'].hidden ? '' : on['#matchNote'].textContent, rival: rand.textContent, saved: [st.matchBracket, st.tableBracket] };
  };
  const all = d => [d, d, d], any = 'A random precon (of 184), picked at the start.';
  eq('nothing chosen: as before', await table({}, null), { shown: '', decks: all({ random: true }), note: '', rival: any, saved: [false, 0] });
  eq('Bracket 3 for the table', await table({}, '3'), { shown: '', decks: all({ random: true, bracket: 3 }), note: 'Random rivals get precons of Bracket 3 (estimated). Your deck reads as Bracket 4.', rival: 'A random precon of Bracket 3, picked at the start.', saved: [false, 3] });
  eq('... and your deck is one too', (await table({}, '3', 3)).note, 'Random rivals get precons of Bracket 3 (estimated).');
  eq('the switch of 0.3.3, saved on', await table({ matchBracket: true }, null), { shown: 'mine', decks: all({ random: true, bracket: 4 }), note: 'Your deck: Bracket 4 (estimated). Random rivals get precons as close to it as there are.', rival: 'A random precon close to Bracket 4.', saved: [true, 0] });
  eq('from "Same as my deck" to Bracket 2', (await table({ matchBracket: true }, '2')).saved, [false, 2]);
  eq('back to Any', await table({ tableBracket: 2 }, ''), { shown: '2', decks: all({ random: true }), note: '', rival: any, saved: [false, 0] });
  eq('no brackets outside Commander', (await table({ tableBracket: 3 }, null, 4, 'brawl')).decks, all({ random: true }));
};

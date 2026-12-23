// fb-0198 (Signal the Clans with one creature chosen: no card at all): a search that gets nothing with too few cards says so beside OK
import { withDialogs } from './dialogstand.mjs';
export default ({ eq, page }) => withDialogs(page, ({ open, ask }) => {
  // three creatures at once, or nothing
  const lib = ['Bear', 'Giant', 'Wurm', 'Bear'].map((name, i) => ({ id: 20 + i, name, types: ['Creature'] })), PROMPT = 'Signal the Clans - Search your library for three creature cards. Select up to 3 cards from your library (choose 0 to 3)';
  const clans = extra => { const w = open(ask(PROMPT, lib, { min: 0, max: 3, ...extra })), say = []; for (const i of [null, 0, 3, 2]) { if (i != null) w.tiles[i].onclick(); say.push(w.few()); } w.tiles[3].onclick(); w.tiles[1].onclick(); say.push(w.few()); return [w, say]; };
  const [w, say] = clans({ allOrNothing: { need: 3, differentNames: true } }), less = 'With fewer than 3 nothing happens';
  eq('all or nothing: how to choose', w.guide.startsWith('Choose 3 at once, with different names'), true);
  eq('all or nothing: beside OK until three different names are chosen', say, [less, less, less, 'Without 3 different names nothing happens', '']);
  { const x = open(ask(PROMPT, lib, { min: 0, max: 3, allOrNothing: { need: 3 } })); x.tiles[0].ondblclick(); const one = x.ctx.sent.length; x.ok().onclick(); eq('all or nothing: a double-click never sends one card alone; OK still does', [one, x.ctx.sent], [0, [[0]]]); }
  const [g, none] = clans({});   // "up to": fewer is a real choice
  eq('up to three: at once, and no warning', [g.guide.startsWith('Choose up to 3, all at once'), none.join('')], [true, '']);
  const o = open(ask('Select a card from your library (1 / 2)', lib, { min: 0, allOrNothing: { need: 2, differentNames: true, oneByOne: true } }));
  eq('exactly two, one after another', [o.guide, o.few()], ['You need all 2, one after another', 'If you stop before you have 2, nothing happens']);
});

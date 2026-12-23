// which cards share one pile (table.js pileKey, cut out of it)
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, root }) => {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r\n/g, '\n');
  const from = src.indexOf('  const markSig = c =>'), to = src.indexOf('\n  }\n', src.indexOf('  function pileKey(c, paying', from)) + 4;
  const is = t => c => (c.types || []).includes(t);
  const ctx = { settings: {} };
  const pileKey = new Function('isLand', 'isCreature', 'isType', 'combatRole', 'ctx', 'isWalker', `${src.slice(from, to)}\nreturn pileKey;`)(is('Land'), is('Creature'), (c, t) => is(t)(c), () => '', ctx, () => false);
  const cavern = (type, x = {}) => ({ id: 1, name: 'Cavern of Souls', types: ['Land'], tapped: false, ...(type ? { chosen: { type } } : {}), ...x });
  eq('two Caverns of Souls with different types', pileKey(cavern('Elf')) === pileKey(cavern('Goblin')), false);
  eq('... while paying too', pileKey(cavern('Elf'), true) === pileKey(cavern('Goblin'), true), false);
  eq('the same type: one pile', pileKey(cavern('Elf')), pileKey(cavern('Elf', { id: 2 })));
  eq('two Forests: one pile; tapped apart, but not while paying', [[false, false], [false, true]].map(([a, b]) => [0, 1].map(pay => pileKey(cavern('', { tapped: a }), !!pay) === pileKey(cavern('', { tapped: b }), !!pay))), [[true, true], [false, true]]);
  // fb-0121: "Show each of my lands on its own": only mine, and only lands
  ctx.settings.landsApart = true;
  eq('lands apart: mine have no pile, a rival\'s do', [pileKey(cavern('Elf'), false, true), pileKey(cavern('Elf'), true, true), pileKey(cavern('Elf'), false, false) === pileKey(cavern('Elf', { id: 2 }), false, false)], [null, null, true]);
  eq('lands apart: mana rocks still share one', typeof pileKey({ id: 3, name: 'Sol Ring', types: ['Artifact'] }, false, true), 'string');
  // the phone folds a whole land row into one stack ("Lands 14"): not mine with that setting on
  const ph = fs.readFileSync(path.join(root, 'bridge/web/app/table/phone.js'), 'utf8').replace(/\r\n/g, '\n'), at = ph.indexOf('  function landStack(');
  const landStack = new Function('on', 'openLands', 'landsNeeded', 'ctx', `${ph.slice(at, ph.indexOf('\n  }\n', at) + 4)}\nreturn landStack;`)(() => true, new Set(), () => false, { ...ctx, pileMembers: () => [] });
  const names = (...n) => { const s = new Set(n); return { contains: x => s.has(x), toggle: (x, v) => v ? s.add(x) : s.delete(x) }; };
  const row = () => ({ children: [1, 2, 3].map(cid => ({ dataset: { cid }, classList: names() })), dataset: {}, classList: names() });
  const folds = () => [landStack({ classList: names() }, row(), false), landStack({ classList: names('tw-oppfield') }, row(), false)];
  eq('a phone: lands apart keeps my row open, a rival\'s stays one stack', folds(), [false, true]);
  ctx.settings.landsApart = false;
  eq('a phone: off, both are one stack', folds(), [true, true]);
  // fb-0190: a board that went infinite (table-ygra-piles.state; the fields are the server's own)
  const token = (name, types, x = {}) => ({ id: 1, name, types, token: true, tapped: false, ...x });
  const treasure = x => token('Treasure Token', ['Artifact'], { text: '{T}, Sacrifice this token: Add one mana of any color.', manaArtifact: true, produces: ['W', 'U', 'B', 'R', 'G'], ...x });
  const squirrel = x => token('Squirrel Token', ['Creature'], { power: 1, toughness: 1, text: '', ...x }), sick = { summoningSick: true };
  const same = (a, b, turn) => pileKey(a, false, true, turn) === pileKey(b, false, true, turn);
  eq('Treasures: two piles, untapped and tapped, whatever set they come from', [same(treasure(), treasure({ id: 2, tokenSet: 'FDN' })), same(treasure(), treasure({ tapped: true }))], [true, false]);
  eq('new creature tokens: apart on their player\'s turn (they can\'t attack), one pile on the others\' turns', [same(squirrel(), squirrel(sick), true), same(squirrel(), squirrel(sick), false)], [false, true]);
  const food = { types: ['Creature', 'Artifact'], text: '{2}, {T}, Sacrifice this permanent: You gain 3 life.' };   // under Ygra
  eq('... but apart with a {T} ability, which a new one can\'t use', same(squirrel(food), squirrel({ ...food, ...sick }), false), false);
  eq('new defenders without a {T} ability: one pile', same(squirrel({ keywords: ['Defender'] }), squirrel({ keywords: ['Defender'], ...sick }), true), true);
  eq('counters: their order doesn\'t matter, their number does', [same(squirrel({ counters: { a: 1, b: 2 } }), squirrel({ counters: { b: 2, a: 1 } })), same(squirrel({ counters: { a: 1 } }), squirrel({ counters: { a: 2 } }))], [true, false]);
  eq('one Aura each, but not the same one: apart', same(squirrel({ attachments: [{ id: 5, name: 'Pacifism' }] }), squirrel({ attachments: [{ id: 6, name: 'Rancor' }] })), false);
  // the row itself: placeBattlefield, with stand-ins for the page's elements
  const cut = (a, b) => { const i = src.indexOf(a); return src.slice(i, src.indexOf(b, i) + b.length); };
  const board = (bf, { open = [], phone = false, row = 'oth', turn = 'You' } = {}) => {
    const kids = {}, expanded = new Set(open), c2 = { ...ctx, me: 'You', phone: { active: phone }, state: { activePlayer: turn, players: [] } };
    const place = new Function('isLand', 'isCreature', 'isType', 'combatRole', 'ctx', 'isWalker', 'expanded', 'splitKey', 'phasedCards', 'cards', 'setPile', 'tuck', 'replaceIfChanged',
      `${cut('  const isManaSource = c =>', '\n')}${cut('  function rowOf(c)', '\n  }\n')}${src.slice(from, to)}${cut('  const attOwner = new Map();', '\n')}${cut('  const attOwner = new Map();', '\n    }\n  }\n').replace('  const attOwner = new Map();', '')}\nreturn placeBattlefield;`)(
      is('Land'), is('Creature'), (c, t) => is(t)(c), () => '', c2, () => false, expanded, () => '', () => ({}), { get: c => ({ c }) }, (e, k, m) => { e.n = m.length; }, () => {}, (row, els) => { kids[row] = els.map(e => e.c.name.replace(' Token', '') + (e.n > 1 ? ' x' + e.n : '') + (e.c.summoningSick ? ' sick' : '')); });
    place({ querySelector: q => /data-row="(\w+)"/.exec(q)[1] }, { name: 'You', battlefield: bf }, false);
    return kids[row];
  };
  const many = (n, f, x) => Array.from({ length: n }, (_, i) => f({ ...x, id: Math.random() })), foodTok = x => token('Food Token', ['Artifact'], x), art = (name, x) => ({ id: name, name, types: ['Artifact'], tapped: false, ...x }), rock = { manaArtifact: true, produces: ['C'] };
  const infinite = [...many(30, foodTok), art("Ashnod's Altar", rock), ...many(30, treasure), ...many(10, treasure, { tapped: true }), art("Witch's Oven"), ...many(30, treasure), art('Sol Ring', rock)];
  eq("Ashnod's Altar never stands between piles of tokens: cards at both ends, rocks beside the lands", board(infinite), ["Witch's Oven", 'Food x30', 'Treasure x60', 'Treasure x10', "Ashnod's Altar", 'Sol Ring']);
  eq('a phone (the row starts at its left end): every card first', board(infinite, { phone: true }), ["Witch's Oven", "Ashnod's Altar", 'Sol Ring', 'Food x30', 'Treasure x60', 'Treasure x10']);
  // fb-0207: Scute Swarm, three copies from the turn before and four new ones (LiveTests scuteSwarm: the server marks only the new ones)
  const scute = x => ({ id: Math.random(), name: 'Scute Swarm', types: ['Creature'], power: 1, toughness: 1, tapped: false, ...x }), swarm = [scute(), ...many(3, scute, { token: true }), ...many(4, scute, { token: true, ...sick })];
  eq('Scute Swarm on your turn: the new copies are a pile of their own, the others are not marked', board(swarm, { row: 'cre' }), ['Scute Swarm', 'Scute Swarm x3', 'Scute Swarm x4 sick']);
  eq('... on another turn: one pile, not marked', board(swarm, { row: 'cre', turn: 'Bob' }), ['Scute Swarm', 'Scute Swarm x7']);
  // fb-0207, second look: hundreds of them, and both piles spread out by a click on their numbers (they ran off both ends of the screen)
  const swarms = (older, newer) => [scute(), ...many(older, scute, { token: true }), ...many(newer, scute, { token: true, ...sick })], keys = [scute({ token: true }), scute({ token: true, ...sick })].map(c => pileKey(c, false, true, true));
  eq('300 older and 300 new ones: two piles, whatever was spread out before', [[], keys].map(open => board(swarms(300, 300), { row: 'cre', open })), Array(2).fill(['Scute Swarm', 'Scute Swarm x300', 'Scute Swarm x300 sick']));
  eq('20 older and 24 new ones, both opened: the new ones are a pile again', board(swarms(20, 24), { row: 'cre', open: keys }), [...Array(21).fill('Scute Swarm'), 'Scute Swarm x24 sick']);
  eq('10 and 10: both', board(swarms(10, 10), { row: 'cre', open: keys }).length, 21);
  const key = pileKey(treasure(), false, true, true);
  const click = (...sizes) => { const open = new Set(), said = []; const row = { children: sizes.map((n, i) => ({ _pileKey: key, dataset: { cid: i }, n })) }; row.children.forEach(e => { e.parentElement = row; });
    new Function('ctx', 'expanded', 'SPREAD_MAX', 'toast', 'render', 'decide', `${cut('  function togglePile(e)', '\n  }\n')}\nreturn togglePile;`)({ pileMembers: i => Array(sizes[i] - 1) }, open, 24, t => said.push(t), () => {}, { render() {} })(row.children[0]); return [open.size, said.length]; };
  eq('a click on the number: spreads five, says why not for a hundred, also when they stand as two piles', [click(5), click(100), click(20, 80)], [[1, 0], [0, 1], [0, 1]]);
  const open2 = (n, m) => { const open = new Set(['old']), row = { children: [...Array.from({ length: n }, (_, i) => ({ _pileKey: 'old', dataset: { cid: i } })), { _pileKey: 'new', dataset: { cid: n } }] }; row.children.forEach(e => { e.parentElement = row; });
    const toggle = new Function('ctx', 'expanded', 'SPREAD_MAX', 'toast', 'render', 'decide', `${cut('  function togglePile(e)', '\n  }\n')}\nreturn togglePile;`)({ pileMembers: i => i === n ? Array(m - 1) : [] }, open, 24, () => {}, () => {}, { render() {} }); toggle(row.children[n]); return [...open]; };
  eq('a click on the new pile: the opened older one stacks itself when both together are too many', [open2(20, 20), open2(5, 5)], [['new'], ['old', 'new']]);
  eq('spread out by a click: a few lie side by side; a pile that grew past 24 stacks itself again', [board(many(5, treasure), { open: [key] }).length, board(infinite, { open: [key] }).includes('Treasure x60')], [5, true]);
};

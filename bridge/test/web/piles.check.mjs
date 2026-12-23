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
};

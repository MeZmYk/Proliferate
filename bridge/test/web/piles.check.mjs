// which cards share one pile (table.js pileKey, cut out of it)
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, root }) => {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r\n/g, '\n');
  const from = src.indexOf('  const markSig = c =>'), to = src.indexOf('\n  }\n', src.indexOf('  function pileKey(c, paying) {', from)) + 4;
  const is = t => c => (c.types || []).includes(t);
  const pileKey = new Function('isLand', 'isCreature', 'isType', 'combatRole', 'ctx', `${src.slice(from, to)}\nreturn pileKey;`)(is('Land'), is('Creature'), (c, t) => is(t)(c), () => '', {});
  const cavern = (type, x = {}) => ({ id: 1, name: 'Cavern of Souls', types: ['Land'], tapped: false, ...(type ? { chosen: { type } } : {}), ...x });
  eq('two Caverns of Souls with different types', pileKey(cavern('Elf')) === pileKey(cavern('Goblin')), false);
  eq('... while paying too', pileKey(cavern('Elf'), true) === pileKey(cavern('Goblin'), true), false);
  eq('the same type: one pile', pileKey(cavern('Elf')), pileKey(cavern('Elf', { id: 2 })));
  eq('two Forests: one pile; tapped apart, but not while paying', [[false, false], [false, true]].map(([a, b]) => [0, 1].map(pay => pileKey(cavern('', { tapped: a }), !!pay) === pileKey(cavern('', { tapped: b }), !!pay))), [[true, true], [false, true]]);
};

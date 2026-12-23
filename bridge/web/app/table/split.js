// Splitting a stack of identical creatures between the players they attack, by number (fb-0152, fb-0161: "I made a bunch of
// tokens and had to select them all separately"). Plain functions, no page: decide.js draws the row.

/** How many of this stack attack each defender: Map defender -> count. */
export function splitOf(atk, members, options) {
  const by = new Map(), all = new Map(options.map(o => [o.id, o]));
  for (const id of members) { const o = atk.has(id) && all.get(atk.get(id)); if (o) by.set(o.defender, (by.get(o.defender) || 0) + 1); }
  return by;
}

/**
 * Exactly n of the stack attack x (fewer when fewer can). More: the ones at home go first, then the ones aimed at the player who
 * has the most. Fewer: they stay home, a creature that must attack last. must = ids that must attack. Changes atk; returns the count.
 */
export function setSplit(atk, members, options, x, n, must = new Set()) {
  const all = new Map(), toX = new Map();   // looked up once: a stack can be hundreds of tokens
  for (const o of options) { all.set(o.id, o); if (o.defender === x && (!o.mustAttack || o.mustBest !== false) && !toX.has(o.card.id)) toX.set(o.card.id, o.id); }
  const aimed = id => atk.has(id) ? all.get(atk.get(id))?.defender : null;
  n = Math.max(0, Math.min(members.length, Math.floor(Number(n) || 0)));
  const here = members.filter(id => aimed(id) === x);
  if (n < here.length) {
    const back = [...here].reverse().sort((a, b) => must.has(a) - must.has(b));
    for (const id of back.slice(0, here.length - n)) atk.delete(id);
    return n;
  }
  let need = n - here.length;
  for (const id of members) { if (!need) break; if (!atk.has(id) && toX.has(id)) { atk.set(id, toX.get(id)); need--; } }
  const count = splitOf(atk, members, options), movable = new Map();
  for (const id of members) { const from = aimed(id); if (from != null && from !== x && toX.has(id)) { if (!movable.has(from)) movable.set(from, []); movable.get(from).push(id); } }
  while (need && movable.size) {
    const from = [...movable.keys()].sort((a, b) => count.get(b) - count.get(a))[0], ids = movable.get(from);
    const id = ids.shift();
    atk.set(id, toX.get(id)); need--;
    count.set(from, count.get(from) - 1);
    if (!ids.length) movable.delete(from);
  }
  return n - need;
}

/** May any of the stack attack x? A creature that must attack goes where that is satisfied (goaded: another player). */
export const canAttack = (options, members, x) => options.some(o => o.defender === x && members.includes(o.card.id) && (!o.mustAttack || o.mustBest !== false));

/** fb-0179: the words on the button each opponent wears while you attack with two or more of them at the table. */
export const aimLabel = (aimed, n, any) => n ? `${n} attacking here${aimed ? '' : ' \u00b7 add more'}` : aimed ? 'Attacking here' : any ? 'Attack here too' : 'Attack here';

/** The whole stack, spread as evenly as it goes over these defenders. */
export function splitEven(atk, members, options, defs, must = new Set()) {
  for (const id of members) atk.delete(id);
  const n = members.length, k = defs.length;
  defs.forEach((x, i) => setSplit(atk, members, options, x, Math.floor(n / k) + (i < n % k ? 1 : 0), must));
  // a creature that can't go where its share was goes wherever it can
  const left = members.filter(id => !atk.has(id));
  for (const id of left) { const o = options.find(x => x.card.id === id && defs.includes(x.defender) && (!x.mustAttack || x.mustBest !== false)); if (o) atk.set(id, o.id); }
}

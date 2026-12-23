// Splitting a stack of identical creatures between the players they attack, by number (fb-0152, fb-0161: "I made a bunch of
// tokens and had to select them all separately"). Plain functions, no page: decide.js draws the row.

/** How many of this stack attack each defender: Map defender -> count. */
export function splitOf(atk, members, options) {
  const by = new Map();
  for (const id of members) { const o = atk.has(id) && options.find(x => x.id === atk.get(id)); if (o) by.set(o.defender, (by.get(o.defender) || 0) + 1); }
  return by;
}

/**
 * Exactly n of the stack attack x (fewer when fewer can). More: the ones at home go first, then the ones aimed at the player who
 * has the most. Fewer: they stay home, a creature that must attack last. must = ids that must attack. Changes atk; returns the count.
 */
export function setSplit(atk, members, options, x, n, must = new Set()) {
  const optTo = id => options.find(o => o.card.id === id && o.defender === x && (!o.mustAttack || o.mustBest !== false));
  const aimed = id => atk.has(id) ? options.find(o => o.id === atk.get(id))?.defender : null;
  n = Math.max(0, Math.min(members.length, Math.floor(Number(n) || 0)));
  const here = members.filter(id => aimed(id) === x);
  if (n < here.length) {
    const back = [...here].reverse().sort((a, b) => must.has(a) - must.has(b));
    for (const id of back.slice(0, here.length - n)) atk.delete(id);
    return n;
  }
  let need = n - here.length;
  for (const id of members) { if (!need) break; const o = !atk.has(id) && optTo(id); if (o) { atk.set(id, o.id); need--; } }
  while (need) {
    const by = splitOf(atk, members, options); by.delete(x);
    const most = [...by].sort((a, b) => b[1] - a[1]).map(e => e[0]);
    let moved = false;
    for (const from of most) { const id = members.find(m => aimed(m) === from && optTo(m)); if (id != null) { atk.set(id, optTo(id).id); need--; moved = true; break; } }
    if (!moved) break;
  }
  return n - need;
}

/** The whole stack, spread as evenly as it goes over these defenders. */
export function splitEven(atk, members, options, defs, must = new Set()) {
  for (const id of members) atk.delete(id);
  const n = members.length, k = defs.length;
  defs.forEach((x, i) => setSplit(atk, members, options, x, Math.floor(n / k) + (i < n % k ? 1 : 0), must));
}

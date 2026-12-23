// splitting a token stack between attack targets by number (fb-0152)
export default async ({ eq, page }) => {
  const { splitOf, setSplit, splitEven, canAttack } = await page('table/split.js');
  const members = Array.from({ length: 80 }, (_, i) => 100 + i), foes = ['Ann', 'Bob', 'Cas'];
  const options = members.flatMap((id, i) => foes.map((x, j) => ({ id: i * 3 + j, card: { id }, defender: x })));
  const atk = new Map(), now = () => Object.fromEntries([...splitOf(atk, members, options)].sort());
  eq('split 1', setSplit(atk, members, options, 'Ann', 43), 43); eq('split 2', now(), { Ann: 43 });
  setSplit(atk, members, options, 'Bob', 20); eq('split 3', now(), { Ann: 43, Bob: 20 });
  setSplit(atk, members, options, 'Cas', 30); eq('split 4', now(), { Ann: 30, Bob: 20, Cas: 30 }); // 17 at home, then 13 from the biggest group;
  setSplit(atk, members, options, 'Ann', 5); eq('split 5', now(), { Ann: 5, Bob: 20, Cas: 30 });
  eq('split 6', setSplit(atk, members, options, 'Ann', 500), 80); eq('split 7', now(), { Ann: 80 });
  setSplit(atk, members, options, 'Ann', 'x'); eq('split 8', now(), {});
  splitEven(atk, members, options, foes); eq('split 9', now(), { Ann: 27, Bob: 27, Cas: 26 });
  eq('split 10', new Set(atk.values()).size, 80);
  // goaded by Ann: those can't go to her, and they are the last to stay home
  const goaded = new Set([100, 101]), opts = options.filter(o => !(goaded.has(o.card.id) && o.defender === 'Ann')).map(o => goaded.has(o.card.id) ? { ...o, mustAttack: true } : o);
  atk.clear();
  eq('split 11', setSplit(atk, members, opts, 'Ann', 80, goaded), 78);
  atk.clear(); setSplit(atk, members, opts, 'Bob', 10, goaded); setSplit(atk, members, opts, 'Bob', 2, goaded); eq('split 12', [...atk.keys()].sort(), [100, 101]);
  // the whole stack goaded by Ann: she is no target, and nobody stays home
  const all = options.map(o => ({ ...o, mustAttack: true, mustBest: o.defender !== 'Ann' })), may = foes.filter(x => canAttack(all, members, x));
  eq('split 13', may, ['Bob', 'Cas']); splitEven(atk, members, all, may, new Set(members)); eq('split 14', now(), { Bob: 40, Cas: 40 });
  // most of it goaded: Ann gets the few that may attack her, the rest still all attack
  const most = options.map(o => o.card.id < 170 ? { ...o, mustAttack: true, mustBest: o.defender !== 'Ann' } : o);
  splitEven(atk, members, most, foes, new Set(members.slice(0, 70))); eq('split 15', atk.size, 80); eq('split 16', now().Ann, 10);
};

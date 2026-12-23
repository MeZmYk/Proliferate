// The Deck Lab's Cards tab (common/cardgroups.js; fb-0136): which group each card of a list lands in
export default async ({ eq, page }) => {
  const { groupCards } = await page('common/cardgroups.js');
  const card = (types, manaValue) => ({ found: true, types, manaValue });
  const known = { Boss: card(['Creature'], 4), Bear: card(['Creature'], 2), Ape: card(['Creature'], 2), Bolt: card(['Instant'], 1), Forest: card(['Land'], 0),
    Golem: card(['Artifact', 'Creature'], 5), Plot: card(['Kindred'], 1), Pal: card(['Creature'], 3) };
  const line = (name, count = 1, section = 'main') => ({ ok: true, name, count, section });
  const show = g => g.map(x => `${x.title} ${x.count}: ${x.cards.map(c => c.count > 1 ? c.name + '*' + c.count : c.name).join(',')}`);
  const lines = [line('Boss', 1, 'commander'), line('Golem'), line('Bear'), line('Forest', 7), line('Bolt'), { ok: false, text: 'Bloop' }, line('Ape'), line('Forest', 3),
    line('Plot'), line('Pal', 1, 'sideboard'), line('Bear', 2, 'sideboard'), line('Mystery')];
  eq('groups in order, cheapest first, same cards together', show(groupCards(lines, ['Boss'], n => known[n])),
    ['Commander 1: Boss', 'Creatures 3: Ape,Bear,Golem', 'Instants 1: Bolt', 'Lands 10: Forest*10', 'Other cards 2: Mystery,Plot', 'Sideboard and companion 3: Bear*2,Pal']);
  eq('every readable card is shown once', groupCards(lines, ['Boss'], n => known[n]).reduce((n, g) => n + g.count, 0), 20);
  eq('two commanders', show(groupCards([line('Boss'), line('Pal')], ['Boss', 'Pal'], n => known[n])), ['Commanders 2: Pal,Boss']);
  eq('no details yet: still all there', show(groupCards(lines.slice(0, 3), ['Boss'], () => undefined)), ['Commander 1: Boss', 'Other cards 2: Bear,Golem']);
  eq('nothing', groupCards(undefined, undefined, () => null), []);
};

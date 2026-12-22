// when the table must not press Auto by itself (table/decide.js)
export default async ({ eq, page, root }) => {
  const { paidWithoutPlan } = await page('table/decide.js');
  const land = [{ id: 1, name: 'Taiga' }];
  eq('paid by hand, no plan shown', paidWithoutPlan({ paidWith: land }), true);
  eq('paid by hand, an empty plan', paidWithoutPlan({ paidWith: land, plannedTaps: [] }), true);
  eq('paid by hand, a plan shown', paidWithoutPlan({ paidWith: land, plannedTaps: [{ id: 2, name: 'Forest' }] }), false);
  eq('nothing paid by hand', [{}, { paidWith: [] }, { paidWith: [], plannedTaps: land }].map(paidWithoutPlan), [false, false, false]);
  // the one place that presses Auto for the player asks it
  const { createDecider } = await page('table/decide.js');
  const own = String(createDecider).split('\n').filter(l => l.includes('autoAnswered++') && l.includes('choose(auto.id'));
  eq('autoAnswer asks it', own.map(l => l.includes('!paidWithoutPlan(d)')), [true]);
};

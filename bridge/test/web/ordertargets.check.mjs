// fb-0097: the "order your triggers" window says when the targets are chosen, and tells rows that read the same apart
import { withDialogs } from './dialogstand.mjs';
export default async ({ eq, page }) => {
  const { targetsNext, sameRows, createDialogs } = await page('table/dialogs.js');
  const LAST = 'You choose the targets next, one trigger at a time, starting with the one that resolves last.', ONE = 'One of these needs a target: you choose it next, after the order.';
  eq('none, one, two with a target', [[{}, {}], [{ asksTarget: true }, {}], [{ asksTarget: true }, { asksTarget: true }, {}]].map(targetsNext), ['', ONE, LAST]);
  eq('same rows are counted', sameRows(['a', 'b', 'a', 'a']), ['1 of 3', '', '2 of 3', '3 of 3']);
  await withDialogs(page, ({ seat }) => {
    const guardian = (id, more) => ({ id, name: 'Felidar Guardian', types: ['Creature'], set: 'AER', collectorNumber: '19', power: 1, toughness: 4, tapped: false, controller: 'You', ...more });
    const row = (id, card, effect, asks) => ({ id, label: `${card.name} (${card.id}): ${effect}`, card, effect, itemKind: 'trigger', ...asks ? { asksTarget: true } : {} });
    const blink = 'When Felidar Guardian enters, you may exile another target permanent you control.', gain = 'You gain 1 life.', warden = { id: 9, name: 'Soul Warden', types: ['Creature'], tapped: false, controller: 'You' };
    const show = options => {
      const ctx = seat(); createDialogs(ctx).open({ type: 'decision', kind: 'order', seq: 1, min: options.length, max: options.length, ordered: true, prompt: 'Order your simultaneous triggers (the first one resolves first)', options });
      const body = ctx.root.at['.tw-modal'].at['.tw-dlg-body'];
      return { line: body.kids.filter(k => k.cls.has('tw-otargets')).map(k => k.textContent), rows: body.kids.find(k => k.cls.has('tw-olist')).kids.map(r => (/<b>(.*?)<\/b>/.exec(r.kids.find(k => k.cls?.has('tw-otext')).innerHTML) || [])[1].replace(/<[^>]*>/g, '')) };
    };
    eq('one Felidar Guardian twice', show([row(0, guardian(1), blink, true), row(1, guardian(1), blink, true), row(2, warden, gain)]), { line: [LAST], rows: ['Felidar Guardian 1 of 2', 'Felidar Guardian 2 of 2', 'Soul Warden'] });
    eq('two of them, one a token', show([row(0, guardian(1), blink, true), row(1, guardian(2, { token: true }), blink, true)]).rows, ['Felidar Guardian 1 of 2 \u00b7 The card, not a token', 'Felidar Guardian 2 of 2 \u00b7 Token']);
    eq('no targets: no line', show([row(0, warden, gain), row(1, { ...warden, id: 10, name: 'Essence Warden' }, gain)]), { line: [], rows: ['Soul Warden', 'Essence Warden'] });
  });
};

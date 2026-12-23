// fb-0160: what a card says to a screen reader (table/spoken.js), and that hidden cards say nothing about themselves
import { withDialogs } from './dialogstand.mjs';
export default async ({ eq, page }) => {
  const { cardWords, symbolWords, textWords } = await page('table/spoken.js');
  eq('a cost', ['{2}{G}{G}', '{X}{W/U}', '{G/P}{C}', '{0}', '{10}'].map(symbolWords), ['2 generic, 2 green', 'X, white or blue', 'green or 2 life, 1 colorless', '0 generic', '10 generic']);
  eq('symbols in a text', textWords('{T}: Add {G}.\n{1}{B}, {T}: Draw a card.\n{E}{E}: {CHAOS} or {Q}'), 'tap: Add 1 green mana. 1 generic, 1 black mana, tap: Draw a card. 2 energy: chaos or untap');
  const guardian = { id: 1, name: 'Felidar Guardian', set: 'AER', collectorNumber: '19', types: ['Creature'], subtypes: ['Cat', 'Beast'], manaCost: '{3}{W}', text: 'When Felidar Guardian enters, you may exile another target permanent.' };
  eq('in hand', cardWords({ ...guardian, pt: '1/4' }), 'Creature, Cat Beast. Power 1, toughness 4. Costs 3 generic, 1 white. When Felidar Guardian enters, you may exile another target permanent.');
  const inPlay = { ...guardian, power: 3, toughness: 6, tapped: true, summoningSick: true, damage: 2, counters: { P1P1: 2, LOYALTY: 1 }, attachments: [{ id: 9, name: 'Swiftfoot Boots' }], commander: true };
  eq('in play', cardWords(inPlay, [{ full: 'Goaded by Bob' }]).startsWith('Creature, Cat Beast. Commander. Power 3, toughness 6. Tapped. Summoning sick. 2 damage marked. 2 +1/+1 counters. 1 loyalty counter. Attached to it: Swiftfoot Boots. Goaded by Bob. Costs'), true);
  // hidden cards: even if the server ever sent more than it does, nothing of it is said
  const secret = { ...guardian, commander: true, manaCost: '{B}{B}', otherFace: { name: 'Secret Back', text: 'secret' }, pt: '1/4' };
  eq("a card of an opponent's hand", [cardWords({ ...secret, name: '(hidden)' }), cardWords({ id: 5, name: '(hidden)' }), cardWords({ id: 5 })], ['', '', '']);
  eq('a face-down card', cardWords({ ...secret, faceDown: true, power: 2, toughness: 2, tapped: true }, [{ full: 'Face down: Felidar Guardian' }]), 'Face down. Power 2, toughness 2. Tapped.');
  eq('a face-down card in exile', cardWords({ id: 5, name: '(hidden)', faceDown: true }), 'Face down.');

  // on the real card elements: kept when nothing changed, taken away when the card is hidden
  await withDialogs(page, ({ seat }) => {
    const ctx = seat(), at = {}; let writes = 0;
    const c = { ...inPlay }, e = ctx.cards.get(c);
    e.setAttribute = (k, v) => { at[k] = v; writes++; }; e.removeAttribute = k => { delete at[k]; };
    e._said = null; ctx.cards.get({ ...c });
    eq('the element says it', [at['aria-description'].includes('Power 3, toughness 6. Tapped.'), at['aria-label']], [true, undefined]);
    writes = 0; for (let i = 0; i < 50; i++) ctx.cards.get(JSON.parse(JSON.stringify(c)));
    eq('nothing changed: nothing written', writes, 0);
    ctx.cards.get({ ...c, tapped: false }); eq('untapped', [writes, at['aria-description'].includes('Tapped')], [1, false]);
    ctx.cards.get({ ...c, text: 'Flying' }); eq('only its text changed', at['aria-description'].endsWith('Flying.'), true);
    ctx.cards.get({ id: 1, name: '(hidden)' }); eq('hidden now: no description', 'aria-description' in at, false);
    // 300 different tokens, 100 updates each: far below a frame per update of the whole table
    const many = Array.from({ length: 300 }, (_, i) => ({ ...c, id: 100 + i })); many.forEach(x => ctx.cards.get(x));
    const t = performance.now(); for (let k = 0; k < 100; k++) many.forEach(x => ctx.cards.get(x));
    const ms = (performance.now() - t) / 100; console.log(`     (300 cards, nothing changed: ${ms.toFixed(2)} ms per update)`);
    eq('300 cards are quick', ms < 16, true);
  });
};

// fb-0191: which of two cards is the token (the mark on the picture, the words under it), and what the legend rule asks
import fs from 'node:fs';
import path from 'node:path';
import { withDialogs } from './dialogstand.mjs';
export default async ({ eq, page, root }) => {
  await withDialogs(page, ({ seat, chip, open, ask }) => {
    const legend = (id, more) => ({ id, name: 'Uugguu, the Omniplasm', types: ['Creature'], set: 'MBC', collectorNumber: '54', power: 2, toughness: 2, tapped: false, ...more });
    const copy = { token: true, imageKey: 'c:Uugguu, the Omniplasm|MBC|1' }, soldier = { id: 7, name: 'Soldier Token', types: ['Creature'], token: true, tokenSet: 'M11', imageKey: 't:w_1_1_soldier|M11|1', power: 1, toughness: 1, tapped: false };
    // the board: a token that is a copy of a card is marked, a Soldier token and the card itself are not
    { const c = seat(); eq('the battlefield marks the token copy only', [legend(1), legend(2, copy), soldier].map(x => chip(c, c.cards.get(x))), [false, true, false]); }
    // the legend rule
    const RULE = 'Legend rule: choose the one you keep. The rest go to the graveyard, because you control more than one legendary permanent named Uugguu, the Omniplasm. (choose 1)';
    const l = open(ask(RULE, [legend(1, { tapped: true, attachments: [{ id: 9, name: 'Swiftfoot Boots' }] }), legend(2, copy)]));
    eq('legend rule: the token is marked', l.chips, [false, true]);
    eq('legend rule: what sets them apart', l.words, ['The card, not a token \u00b7 With Swiftfoot Boots', 'Token']);
    eq('legend rule: which one you keep', [/Which one do you keep\?/.test(l.head), /The rest go to the graveyard/.test(l.head), l.guide.startsWith('Choose the one that stays')], [true, true, true]);
    l.tiles[0].onclick(); eq('legend rule: the button keeps', l.ok().textContent, 'Keep: Uugguu, the Omniplasm');
    eq('legend rule: Forge\'s own words (an older host)', /Which one do you keep\?/.test(open(ask('You have multiple legendary permanents named "Uugguu, the Omniplasm" in play.\n\nChoose the one to stay on battlefield (the rest will be moved to graveyard)', [legend(1), legend(2)])).head), true);
    // a sacrifice: plain tokens are marked too, and nothing is said where nothing differs
    const s = open(ask('Select a creature to sacrifice', [{ ...soldier, id: 5 }, soldier, legend(1)]));
    eq('sacrifice: tokens are marked, no words', [s.chips, s.words, s.ok().textContent], [[true, true, false], ['', '', ''], 'OK']);
    eq('cards that are not in play say nothing', open(ask('Discard a card', [{ id: 1, name: 'Opt', types: ['Instant'] }, { id: 2, name: 'Opt', types: ['Instant'] }])).words, ['', '']);
  });
  // (a phone's board shows two marks at most on a card, so the word is only in its questions and in the card's details there)
  const css = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.css'), 'utf8');
  eq('the mark is the same size in every question', /\.tw-tile \.tw-st-token \{ font-size: 12px; \}/.test(css), true);
};

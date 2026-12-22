// what the page makes of the marks the server puts on options and questions
export default async ({ eq, page }) => {
  // the price on a lifted commander (table/touch.js priceOf): the server's full price is never added to again
  const { priceOf } = await page('table/touch.js');
  const spell = x => ({ kindOf: 'spell', ...x }), edgar = { manaCost: '{3}{R}{W}{B}' };
  for (const [name, o, tax, cost, note] of [
    ['tax in the price already', { cost: '{5}{R}{W}{B}', commanderTax: 2 }, 2, '{5}{R}{W}{B}', 'with commander tax +2'],
    ['a reducer takes exactly the tax off', { cost: '{3}{R}{W}{B}', commanderTax: 2 }, 2, '{3}{R}{W}{B}', 'with commander tax +2'],
    ['Dash with tax', { cost: '{4}{R}', altCost: 'Dash', commanderTax: 2 }, 2, '{4}{R}', 'with commander tax +2'],
    ['tax paid in life', { cost: '{3}{R}{W}{B}, Pay 4 life', commanderTaxLife: 4 }, 4, '{3}{R}{W}{B}, Pay 4 life', 'plus 4 life (commander tax)'],
    ['first cast', { cost: '{3}{R}{W}{B}' }, 0, '{3}{R}{W}{B}', ''],
    ['older server: printed cost', { cost: '{3}{R}{W}{B}' }, 2, '{5}{R}{W}{B}', 'with commander tax +2'],
    ['older server: price differs already', { cost: '{5}{R}{W}{B}' }, 2, '{5}{R}{W}{B}', ''],
    ['older server: an ability', { cost: '{1}', kindOf: 'ability' }, 2, '{1}', ''],
  ]) eq(`price: ${name}`, priceOf(spell(o), edgar, tax), { cost, note });

  // what it costs now (costNow, table/util.js): first, with the usual mana crossed out
  const { priceHtml, manaPips } = await page('table/util.js');
  const pips = h => [...h.replace(/<s [\s\S]*?<\/s>/, '').matchAll(/title="(\{[^"]*\})"/g)].map(m => m[1]).join(''), was = h => [.../<s [\s\S]*?<\/s>/.exec(h)?.[0].matchAll(/title="(\{[^"]*\})"/g) || []].map(m => m[1]).join('');
  const shows = o => { const h = priceHtml(o); return [pips(h), was(h)]; };
  eq('costNow: cheaper', shows({ cost: '{3}{U}', costNow: '{3}' }), ['{3}', '{3}{U}']);
  eq('costNow: dearer', shows({ cost: '{1}{R}', costNow: '{3}{R}' }), ['{3}{R}', '{1}{R}']);
  eq('costNow: nothing', shows({ cost: '{2}', costNow: '{0}' }), ['{0}', '{2}']);
  eq('costNow: the tap symbol stays', shows({ cost: '{2}, {T}', costNow: '{1}' }), ['{1}{T}', '{2}']);
  eq('costNow: not sent', [priceHtml({ cost: '{2}{G}' }), priceHtml({ cost: 'no cost' }), priceHtml({})], [manaPips('{2}{G}'), '', '']);
  // CA-N2: what a spell costs besides its mana, in words behind the pips
  const { extraWords } = await page('table/util.js'), also = o => (extraWords || (() => undefined))({ kindOf: 'spell', ...o });
  for (const [name, o, words] of [
    ['a discard', { cost: '{2}{R}{R}, Discard a card' }, 'also: discard a card'],
    ['two costs', { cost: '{1}{B}, Pay 2 life, Sacrifice a creature' }, 'also: pay 2 life, sacrifice a creature'],
    ['with the price now', { cost: '{2}{R}, Discard a land card', costNow: '{R}' }, 'also: discard a land card'],
    ['mana free, the discard not', { cost: 'Discard a card', costNow: '{0}' }, 'also: discard a card'],
    ['only mana', { cost: '{2}{R}{R}' }, ''], ['nothing', {}, ''], ['no cost', { cost: 'no cost' }, ''],
    ['no mana at all', { cost: 'Exile a red card from your hand' }, 'also: exile a red card from your hand'],
    ['"instead pay" says it', { cost: '{1}, Pay 1 life', altCostText: '{1}, Pay 1 life' }, ''],
    ['an ability says it', { cost: '{1}, Discard a card', kindOf: 'ability' }, ''],
    ['energy is a pip', { cost: '{R}, Pay {E}{E}' }, ''],
    ['the tax in life is said once', { cost: '{3}{R}, Pay 4 life', commanderTaxLife: 4 }, ''],
    ['its own life, then the tax', { cost: '{3}{R}, Pay 4 life, Pay 4 life', commanderTaxLife: 4 }, 'also: pay 4 life'],
    ['two types (Draconic Intervention)', { cost: '{2}{R}{R}, Exile an Instant;Sorcery card from your graveyard' }, 'also: exile an instant or sorcery card from your graveyard'],
    ['not a land (Rottenmouth Viper)', { cost: '{5}{B}, Sacrifice any number of permanent.nonlands' }, 'also: sacrifice any number of nonland permanents'],
    ['not a land, one', { cost: '{5}{B}, Sacrifice a Permanent.nonLand' }, 'also: sacrifice a nonland permanent'],
    ['Forge codes in words', { cost: '{U}, Exile a Card.Blue+Other card from your hand' }, 'also: exile another blue card from your hand'],
  ]) eq(`besides the mana: ${name}`, also(o), words);
  const { optDetail = () => '' } = await page('table/touch.js'), row = x => optDetail({ kindOf: 'spell', zone: 'Hand', ...x }, true);
  eq('phone: Omniscience, paid and free', [row({ cost: '{R}' }), row({ cost: '{0}' }), row({ cost: '{0}, Discard a card' })], ['normal cost', 'no mana', 'no mana \u00b7 also: discard a card']);
  // the server leaves out a "{0}" beside other costs: the page shows the same with and without it
  const free = c => { const x = { kindOf: 'spell', zone: 'Hand', cost: c }; return [priceHtml(x), row(x), also(x)]; };
  eq('free with a discard, "{0}" sent or not', [free('Discard a card'), pips(free('Discard a card')[0])], [free('{0}, Discard a card'), '{0}']);
  eq('free with a discard, a tax on it', [shows({ kindOf: 'spell', cost: 'Discard a card', costNow: '{2}' })[0], row({ cost: 'Discard a card', costNow: '{2}' })], ['{2}', 'normal cost \u00b7 also: discard a card']);
  eq('phone: no price sent, energy is no mana', [row({}), row({ cost: 'no cost' }), row({ cost: '{E}{E}' })], ['normal cost', 'normal cost', 'no mana']);
  eq('an ability without mana stays written out', [priceHtml({ kindOf: 'ability', cost: 'Discard a card' }), pips(priceHtml({ kindOf: 'ability', cost: '{T}' }))], [manaPips('Discard a card'), '{T}']);
  eq('phone: "instead pay" without codes', row({ cost: '{1}, Pay 1 life', altCostText: 'Pay 1 life, Exile a Card.Blue+Other card from your hand' }), 'instead pay 1 life, exile another blue card from your hand');
  const both = { kindOf: 'spell', cost: '{1}{B}, Pay 2 life, Discard a card' }, text = 'As an additional cost to cast this spell, discard a card.\nDraw two cards.';
  eq('besides the mana: the text beside it says it already', [extraWords?.({ ...both, cost: '{1}{R}, Discard a card' }, text), extraWords?.(both, text)], ['', 'also: pay 2 life']);
  eq('costNow: the tax is never added', priceOf(spell({ cost: '{3}{R}{W}{B}', costNow: '{4}{R}{W}{B}' }), edgar, 2), { cost: '{3}{R}{W}{B}', note: '' });

  // the questions asked while casting (table/casting.js): a total to reach, the whole cost, who allows it, assist
  const { goalOf, costWords, grantWords, assistOf } = await page('table/casting.js');
  const goal = (d, ...chosen) => { const g = goalOf(d, chosen); return g && [g.met, g.text]; };
  const v = (...n) => n.map(value => ({ value }));
  eq('goal: none sent', goalOf({}, v(3)), null);
  eq('goal: not reached', goal({ goalKind: 'manaValue', goal: 8 }, ...v(3, 2)), [false, 'Total mana value: 5 of 8 or more']);
  eq('goal: more is fine', goal({ goalKind: 'manaValue', goal: 8 }, ...v(3, 6)), [true, 'Total mana value: 9 of 8 or more']);
  eq('goal: exactly, too much', goal({ goalKind: 'manaValue', goal: 4, goalExact: true }, ...v(3, 2)), [false, 'Total mana value: 5 of exactly 4']);
  eq('goal: exactly, reached', goal({ goalKind: 'manaValue', goal: 4, goalExact: true }, ...v(3, 1)), [true, 'Total mana value: 4 of exactly 4']);
  // the OK button: off until the total is reached, with nothing chosen too (crew, collect evidence)
  const { okWaits, whyCant, cardWhy = () => null, rowWhy = () => null, onlyNote, targetText, askSingle, keepButton } = await page('table/casting.js');
  const crew = { min: 0, max: 5, goalKind: 'power', goal: 3 }, wait = (d, ...c) => okWaits(d, c.length, goalOf(d, c));
  eq('OK: nothing, too little, enough', [wait(crew), wait(crew, ...v(2)), wait(crew, ...v(2, 1))], [true, true, false]);
  eq('OK: no total asked for', [wait({ min: 0, max: 2 }), wait({ min: 1, max: 2 }), wait({ min: 1, max: 2 }, ...v(1)), wait({ min: 0, max: 1 }, ...v(1, 1))], [false, true, false, true]);
  // why a way can't be paid for: the server's reason fits only the first one (Cyclonic Rift with one Island)
  const rift = { affordable: false, maybe: false, reason: 'Not enough mana (needs 1 more)' }, over = { ...rift, altCost: 'Overload' }, may = { affordable: false, maybe: true, reason: 'Might not be enough mana' };
  eq('why: one way', [whyCant(rift, [rift]), whyCant(may, [may, { affordable: true }]), whyCant({ affordable: false }, [])], ['Not enough mana (needs 1 more)', 'Might not be enough mana', 'May not be affordable']);
  const x0 = { affordable: false, maybe: true, reason: 'X can only be 0 right now' };
  eq('why: X can only be 0', [whyCant(x0, [x0]), whyCant(x0, [x0, rift]), whyCant(rift, [x0, rift])], ['X can only be 0 right now', 'X can only be 0 right now', 'Not enough mana now']);
  eq('why: two ways', [whyCant(rift, [rift, over]), whyCant(over, [rift, over]), whyCant(may, [rift, may])], ['Not enough mana now', 'Not enough mana now', 'May not be affordable']);
  // the server's other reasons are about the card, not about this way: with several ways each says it in general words
  const legend = { affordable: false, maybe: false, reason: 'Legendary sorcery: you need a legendary creature or planeswalker' };
  eq('why: a reason about the card, two ways', [whyCant(legend, [legend]), whyCant(legend, [legend, rift])], [legend.reason, 'Not enough mana now']);
  // the card's own line and the rows below it (the lifted card, the first click's words)
  const none = { affordable: false, maybe: false };
  eq('card line: one reason, two different ones, none', [cardWhy([rift, over]), cardWhy([x0, rift]), cardWhy([rift, x0]), cardWhy([rift, legend]), cardWhy([x0]), cardWhy([x0, none]), cardWhy([rift, none]), cardWhy([none])],
    [rift.reason, 'Might not be enough mana', 'Might not be enough mana', 'Not enough mana', x0.reason, 'Might not be enough mana', rift.reason, '']);
  eq('rows below it: only when the ways differ', [rowWhy(x0, [x0, rift], 'y'), rowWhy(rift, [x0, rift], 'y'), rowWhy(rift, [rift, over], 'y'), rowWhy(x0, [x0], 'y'), rowWhy(rift, [rift], '')],
    [x0.reason, 'Not enough mana now', '', '', rift.reason]);
  eq('phone: a note only when it surely fails', [onlyNote(rift, true), onlyNote(may, true), onlyNote(rift, false), onlyNote({ affordable: true }, true)], [true, false, false, false]);
  // a Flagbearer that must be chosen: said once, and not picked for you
  const must = { prompt: 'Shock\n\nSelect any target\nCoalition Honor Guard must be chosen as a target if able.', mustTarget: 'Coalition Honor Guard must be chosen as a target if able.' };
  eq('must target: its line leaves the question', [targetText(must), targetText({ prompt: 'Select any target' })], ['Shock\n\nSelect any target', 'Select any target']);
  eq('must target: the only one is still yours to choose', [askSingle(must), askSingle({ retarget: true }), askSingle({})], [true, true, false]);
  eq('keep the rest: like a keep button', [keepButton({ keepRest: true })?.cls, keepButton({ label: 'Done' })], ['tw-btn-skip tw-btn-keep', null]);
  eq('goal: colour symbols', goal({ goalKind: 'manaSymbols', goal: 5, goalColor: 'blue' }, ...v(2, 3)), [true, 'Blue mana symbols: 5 of 5 or more']);
  eq('goal: every type once', goal({ goalKind: 'types', goal: 4 }, { types: ['Artifact', 'Creature'] }, { types: ['Creature'] }, { types: ['Land'] }), [false, 'Different card types: 3 of 4 or more']);
  eq('cost in words', [costWords({ costText: '{2}{B}, Pay 8 life' }), costWords({ cost: '{2}' }), costWords(null)], ['{2}{B}, pay 8 life', '', '']);
  eq('granted by', [grantWords({ grantedBy: 'Fist of Suns' }), grantWords({})], ['allowed by Fist of Suns', '']);
  // Cancel at a payment (E-8): the whole cast, or only a mana source's own cost
  const { cancelWords } = await page('table/casting.js'), pay = (d, inPlay) => { const w = cancelWords(d, inPlay); return [w.undo, w.chip.split(';')[0]]; };
  const CAST = ['cancel this cast', 'Cancel still takes the spell back'], PART = ['cancel this payment', 'Cancel takes back only this payment'];
  eq('cancel: a spell from your hand', pay({ source: { id: 1 } }, false), CAST);
  eq('cancel: the server says all of it', pay({ source: { id: 1 }, cancelTakesAllBack: true }, true), CAST);
  eq('cancel: the own cost of a source in play', pay({ source: { id: 2 } }, true), PART);
  eq('cancel: not known', pay({}, false), PART);
  eq('assist', [assistOf({ assist: true, prompt: 'Pay {3} to help Bob cast Huddle Up?' }), assistOf({ prompt: 'Pay {3} to help Bob cast Huddle Up?' })], [{ caster: 'Bob', spell: 'Huddle Up' }, null]);

  // the box under a commander (table/util.js): a tax paid in life (taxLife) says so; without it as before
  const { taxTag, taxNext } = await page('table/util.js');
  eq('tax box', [{ tax: 2 }, { tax: 2, taxLife: 4 }, { tax: 0, taxLife: 0 }, null].map(c => [taxTag(c), taxNext(c)]),
    [['Tax +2', 'the next cast costs {2} more'], ['Tax 4 life', 'the next cast costs 4 life more'], ['Tax +0', 'none yet'], ['Tax +0', 'none yet']]);

  // a big stack sent in short (A-143, table/util.js): the same as the full one, field by field
  const { unpackStack } = await page('table/util.js');
  const item = (id, n, more = {}) => ({ id, text: `${n} trigger`, source: { id: 7, name: n, types: ['Creature'] }, controller: 'Bob', targetPlayers: ['You'], ...more });
  const fullStack = [item(1, 'Zulaport Cutthroat'), item(2, 'Zulaport Cutthroat'), item(3, 'Blood Artist', { spell: true }), item(4, 'Zulaport Cutthroat'), item(5, 'Blood Artist', { spell: true })];
  const short = () => ({ turn: 3, stack: [structuredClone(fullStack[0]), { id: 2, same: 1 }, structuredClone(fullStack[2]), { id: 4, same: 1 }, { id: 5, same: 3 }] });
  eq('stack: short and full are the same', JSON.stringify(unpackStack(short())), JSON.stringify({ turn: 3, stack: fullStack }));
  const st = unpackStack(short()); st.stack[1].source.name = 'x';
  eq('stack: no two items share a part', [st.stack[0].source.name, st.stack[3].source.name], ['Zulaport Cutthroat', 'Zulaport Cutthroat']);
  const plain = { stack: fullStack }; eq('stack: a full one is left alone', [unpackStack(plain).stack === fullStack, unpackStack({ stack: [] }), unpackStack(null), unpackStack(undefined)], [true, { stack: [] }, null, undefined]);
  const again = unpackStack(short()); eq('stack: twice changes nothing', JSON.stringify(unpackStack(again)), JSON.stringify({ turn: 3, stack: fullStack }));

  // "Always let X resolve" is for one game (A-72, table/util.js): which welcome keeps the list
  const { sameGame } = await page('table/util.js');
  const wel = (more, tok = 'a') => sameGame({ token: 'a', rejoined: true, state: { turn: 4 }, ...more }, tok);
  eq('yields: a reload in the same game keeps them', wel({}), true);
  eq('yields: a first join, another seat, mulligans, no state, nothing kept', [wel({ rejoined: undefined }), wel({ token: 'b' }), wel({ state: { turn: 0 } }), wel({ state: undefined }), wel({}, null)], [false, false, false, false, false]);
};

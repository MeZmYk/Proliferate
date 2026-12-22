// which trigger orders the table answers by itself (table/decide.js orderDoesNotMatter): only when nothing can come of it
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, page, root }) => {
  const { cleanForge, movesCard, aboutCards, saveOrder, applySavedOrder, gainLifeFirst, orderSaid } = await page('table/util.js');
  const s = fs.readFileSync(path.join(root, 'bridge/web/app/table/decide.js'), 'utf8').replace(/\r/g, '');
  const grab = n => { const i = s.indexOf(`  function ${n}(`); return s.slice(i, s.indexOf('\n  }\n', i) + 4); };
  const names = ['Flickerwisp', 'Soul Warden', 'Wood Elves', 'Kazuul, Tyrant of the Cliffs', 'Grizzly Bears', 'Hill Giant', 'Serra Angel', 'Craw Wurm', 'Shivan Dragon', 'Goblin Token'];
  const ctx = { me: 'You', state: { players: [{ name: 'You', battlefield: names.map(name => ({ name })), graveyard: [], exile: [], command: [] }] } };
  const why = new Function('cleanForge', 'movesCard', 'aboutCards', 'ctx', grab('orderDoesNotMatter') + '\n' + grab('sameButForACard') + '\nreturn orderDoesNotMatter;')(cleanForge, movesCard, aboutCards, ctx);
  const q = list => ({ prompt: 'Order your simultaneous triggers (the first one resolves first)', options: list.map(([name, cid, text], id) => ({ id, label: `${name} (${cid}): ${text}`, card: { id: cid, name }, effect: text, itemKind: 'trigger' })) });
  const back = c => `Return exiled permanent to the battlefield. ([${c}])`;
  // H-10
  eq('two Flickerwisps, two different cards: you choose', why(q([['Flickerwisp', 10, back('Soul Warden')], ['Flickerwisp', 11, back('Wood Elves')]])), null);
  eq('two Flickerwisps, two of the same card', why(q([['Flickerwisp', 10, back('Soul Warden')], ['Flickerwisp', 11, back('Soul Warden')]])), 'Ordered 2 identical triggers for you');
  eq('the same with card numbers', why(q([['Flickerwisp', 10, back('Soul Warden (71)')], ['Flickerwisp', 11, back('Soul Warden (72)')]])), 'Ordered 2 identical triggers for you');
  eq('one card, two different cards: you choose', why(q([['Flickerwisp', 10, back('Soul Warden')], ['Flickerwisp', 10, back('Wood Elves')]])), null);
  for (const t of ['Exile that card.', 'Sacrifice that creature.', 'Destroy that creature.', 'Put that card into your hand.']) eq('one card: ' + t, why(q([['Flickerwisp', 10, `${t} ([Soul Warden])`], ['Flickerwisp', 10, `${t} ([Wood Elves])`]])), null);
  eq('twelve identical tokens', why(q(Array.from({ length: 12 }, (_, i) => ['Goblin Token', 100 + i, `Sacrifice Goblin Token (${100 + i}). ([Goblin Token (${100 + i})])`]))), 'Ordered 12 identical triggers for you');
  eq('five of Kazuul', why(q(['Grizzly Bears', 'Hill Giant', 'Serra Angel', 'Craw Wurm', 'Shivan Dragon'].map(n => ['Kazuul, Tyrant of the Cliffs', 20, `Whenever a creature an opponent controls attacks, if you're the defending player, create a 3/3 red Ogre creature token unless that creature's controller pays {3}. [Attacker: ${n}]`]))), 'Ordered 5 triggers of Kazuul, Tyrant of the Cliffs for you (they differ only in what set them off)');
  eq('two different texts', why(q([['Flickerwisp', 10, 'Create a token.'], ['Flickerwisp', 11, 'Destroy target creature.']])), null);
  // H-12: life and cards, but one of them counts what the others change
  const pair = (a, b) => why(q([[a[0], 30, a[1]], [b[0], 31, b[1]]]));
  const arena = ['Phyrexian Arena', 'At the beginning of your upkeep, you draw a card and you lose 1 life.'];
  for (const c of [['Vislor Turlough', 'At the beginning of your end step, draw a card, then you lose life equal to the number of cards in your hand.'], ['Damia, Sage of Stone', 'At the beginning of your upkeep, if you have fewer than seven cards in hand, draw cards equal to the difference.'],
    ['Asylum Visitor', "At the beginning of each player's upkeep, if that player has no cards in hand, you draw a card and you lose 1 life."], ["Venser's Journal", 'At the beginning of your upkeep, you gain 1 life for each card in your hand.'],
    ['Ivory Tower', 'At the beginning of your upkeep, you gain X life, where X is the number of cards in your hand minus 4.'], ['Half', 'You lose half your life, rounded up.'], ['Total', 'You gain life equal to your life total.'], ['Turn', 'If you gained life this turn, draw a card.'], ['Low', 'If you have 5 or less life, draw a card.']])
    eq('counts: ' + c[0], pair(c, arena), null);
  const auto = (n, s) => `Ordered ${n} ${s}for you (order can't matter)`;
  eq('Irulan, Queza, Crawler, Font', why(q([['Princess Irulan', 30, 'Whenever an opponent draws their second card each turn, you draw a card.'], ['Queza, Augur of Agonies', 31, 'Whenever you draw a card, target opponent loses 1 life and you gain 1 life.'.replace('target', 'each')], ['Psychosis Crawler', 32, 'Whenever you draw a card, each opponent loses 1 life.'], ['Font of Mythos', 33, "At the beginning of each player's draw step, that player draws two additional cards."]])), auto(4, 'life/draw triggers '));
  eq('Arena and Fountain of Renewal', pair(arena, ['Fountain of Renewal', 'At the beginning of your upkeep, you gain 1 life.']), auto(2, 'life/draw triggers '));
  // J-24: the number may depend on what the other one does
  const up = 'At the beginning of your upkeep, ';
  for (const [n, t] of [['Ghirapur Orrery', "At the beginning of each player's upkeep, if that player has no cards in hand, that player draws three cards."], ['The Ten Rings', 'At the beginning of your end step, if you have fewer than ten cards in hand, draw cards equal to the difference.'],
    ['Cosmos Elixir', 'At the beginning of your end step, draw a card if your life total is greater than your starting life total. Otherwise, you gain 2 life.'], ['Exact', up + 'if you have exactly 1 life, draw a card.'], ['Dead end', 'When there are no cards in your graveyard, you lose the game.']]) eq('counts: ' + n, pair([n, t], arena), null);
  const honden = ['Honden of Seeing Winds', up + 'draw a card for each Shrine you control.'], fire = ['Honden of Cleansing Fire', up + 'you gain 2 life for each Shrine you control.'], power = ['Power', up + 'you gain life equal to the greatest power among creatures you control.'];
  const withCard = (text, f) => { const b = ctx.state.players[0].battlefield; b.push({ name: 'Extra', text }); try { return f(); } finally { b.pop(); } };
  eq('power, and nothing in play changes it', pair(power, honden), auto(2, 'life/draw triggers '));
  eq('power, and a creature as big as your hand', withCard("Psychosis Crawler's power and toughness are each equal to the number of cards in your hand.", () => pair(power, honden)), null);
  eq('for each creature, and a token for each card you draw', withCard('Whenever you draw a card, create a 1/1 white Bird creature token.', () => pair(['Each', up + 'you gain 1 life for each creature you control.'], honden)), null);
  eq('the same card, but fixed numbers', withCard('Whenever you draw a card, create a 1/1 white Bird creature token.', () => pair(['Fountain of Renewal', up + 'you gain 1 life.'], arena)), auto(2, 'life/draw triggers '));
  const mate = "Whenever you gain life, put a +1/+1 counter on Ajani's Pridemate.", crawler = "Psychosis Crawler's power and toughness are each equal to the number of cards in your hand.";
  for (const [n, t] of [["Ajani's Pridemate", mate], ['Psychosis Crawler', crawler]]) {
    eq(`${n} in play, Arena and Honden: still by itself`, withCard(t, () => pair(arena, fire)), auto(2, 'life/draw triggers '));
    eq(`${n} in play, Elemental Bond and Soul Warden`, withCard(t, () => pair(['Elemental Bond', 'Whenever a creature you control with power 3 or greater enters, draw a card.'], ['Soul Warden', 'Whenever another creature enters, you gain 1 life.'])), auto(2, 'life/draw triggers '));
    eq(`${n} in play, power counted`, withCard(t, () => pair(power, fire)), null);
    eq(`${n} in play, creatures counted: it makes none`, withCard(t, () => pair(['Each', up + 'you gain 1 life for each creature you control.'], arena)), auto(2, 'life/draw triggers '));
  }
  eq('Serra Ascendant: big from 30 life on', withCard('As long as you have 30 or more life, Serra Ascendant gets +5/+5 and has flying.', () => pair(power, fire)), null);
  eq('Transcendence: a gain can kill you', withCard('When you have 20 or more life, you lose the game.', () => pair(arena, fire)), null);
  const okaun = ['Okaun, Eye of Chaos', "Whenever a player wins a coin flip, double Okaun's power and toughness until end of turn."];
  eq('Okaun and a gain by power', pair(okaun, power), null);
  eq('Okaun and a fixed gain', pair(okaun, ['Fountain of Renewal', up + 'you gain 1 life.']), auto(2, 'triggers '));
  eq('The Speed Demon is asked', pair(['The Speed Demon', 'At the beginning of your end step, you draw X cards and lose X life, where X is your speed.'], arena), null);
  for (const [n, t] of [['Tainted Remedy', 'If an opponent would gain life, that player loses that much life instead.'], ['Rain of Gore', 'If a spell or ability would cause its controller to gain life, that player loses that much life instead.']]) {
    eq(`${n}: gain is loss`, withCard(t, () => pair(arena, fire)), null);
    eq(`${n}, and nobody gains life`, withCard(t, () => pair(arena, honden)), auto(2, 'life/draw triggers '));
  }
  // J-22: your own life gain first, also ahead of a draw
  const first = (...list) => { const d = q(list.map((c, i) => [c[0], 30 + i, c[1]])); return gainLifeFirst(d.options).map(i => list[i][0]).join(' > '); }, fountain = ['Fountain of Renewal', up + 'you gain 1 life.'];
  eq('two Hondens: still by itself', pair(honden, fire), auto(2, 'life/draw triggers '));
  eq('two Hondens: life first', first(honden, fire), 'Honden of Cleansing Fire > Honden of Seeing Winds');
  eq('Honden and Fountain', first(honden, fountain), 'Fountain of Renewal > Honden of Seeing Winds');
  eq('Arena and Fountain', first(arena, fountain), 'Fountain of Renewal > Phyrexian Arena');
  eq('only a gain ahead of a gain with a draw', first(['Both', up + 'you gain 1 life and draw a card.'], honden, fountain), 'Fountain of Renewal > Both > Honden of Seeing Winds');
  eq('"gain" after "you draw"', first(honden, ['Both', up + 'you draw a card and gain 1 life.']), 'Both > Honden of Seeing Winds');
  eq('another player gains: not moved', first(honden, ['Theirs', up + 'each opponent gains 1 life.'], ['Theirs too', up + 'your opponents gain 1 life.']), 'Honden of Seeing Winds > Theirs > Theirs too');
  eq('"whenever you gain life, draw" is a draw', first(['Dawn', 'Whenever you gain life, draw a card.'], fountain), 'Fountain of Renewal > Dawn');
  const drain = ['Drain', up + 'each opponent loses 1 life.'];
  eq('an opponent loses life before you do', first(arena, drain), 'Drain > Phyrexian Arena');
  eq('and before you draw', first(honden, drain, fountain), 'Fountain of Renewal > Drain > Honden of Seeing Winds');
  const said = (...list) => orderSaid(auto(list.length, 'triggers '), q(list.map((c, i) => [c[0], 30 + i, c[1]])).options).match(/\(.*\)/)[0];
  eq('said: the gain goes first', [said(arena, fountain), said(fountain, honden)], ['(life gain first)', '(life gain first)']);
  eq('said: an opponent loses first', said(arena, drain), '(opponents lose life first)');
  eq('said: two draws', said(honden, ['Font', 'You draw a card.']), "(order can't matter)");
  eq('a token in between: as listed', first(['Token', up + 'create a 1/1 token.'], ['Each', up + 'you gain 1 life for each creature you control.'], honden), 'Token > Each > Honden of Seeing Winds');
  eq('Zndrsplt and Okaun', pair(['Zndrsplt, Eye of Wisdom', 'Whenever a player wins a coin flip, draw a card.'], ['Okaun, Eye of Chaos', "Whenever a player wins a coin flip, double Okaun's power and toughness until end of turn."]), auto(2, 'triggers '));
  // the hunt's pairs (H-12), with the triggers' own texts: 14 where the order matters, 12 everyday ones
  const TX = {
    "Phyrexian Arena": "At the beginning of your upkeep, you draw a card and you lose 1 life.",
    "Damia, Sage of Stone": "At the beginning of your upkeep, if you have fewer than seven cards in hand, draw cards equal to the difference.",
    "Asylum Visitor": "At the beginning of each player's upkeep, if that player has no cards in hand, you draw a card and you lose 1 life.",
    "Sigarda's Splendor": "At the beginning of your upkeep, draw a card if your life total is greater than or equal to the last noted life total for Sigarda's Splendor. Then note your life total.",
    "Ivory Tower": "At the beginning of your upkeep, you gain X life, where X is the number of cards in your hand minus 4.",
    "Venser's Journal": "At the beginning of your upkeep, you gain 1 life for each card in your hand.",
    "The Ten Rings": "At the beginning of your end step, if you have fewer than ten cards in hand, draw cards equal to the difference.",
    "Vislor Turlough": "At the beginning of your end step, draw a card, then you lose life equal to the number of cards in your hand.",
    "Defiling Daemogoth": "At the beginning of your end step, each opponent loses X life, where X is the amount of life you gained this turn.",
    "Cosmos Elixir": "At the beginning of your end step, draw a card if your life total is greater than your starting life total. Otherwise, you gain 2 life.",
    "Havoc Festival": "At the beginning of each player's upkeep, that player loses half their life, rounded up.",
    "Convalescent Care": "At the beginning of your upkeep, if you have 5 life or less, you gain 3 life and draw a card.",
    "Fountain of Renewal": "At the beginning of your upkeep, you gain 1 life.",
    "Indulging Patrician": "At the beginning of your end step, if you gained 3 or more life this turn, each opponent loses 3 life.",
    "Haliya, Guided by Light": "At the beginning of your end step, draw a card if you've gained 3 or more life this turn.",
    "The Gaffer": "At the beginning of each end step, if you gained 3 or more life this turn, draw a card.",
    "Wild Dogs": "At the beginning of your upkeep, if a player has more life than each other player, the player with the most life gains control of Wild Dogs.",
    "The Speed Demon": "At the beginning of your end step, you draw X cards and lose X life, where X is your speed.",
    "Eriette of the Charmed Apple": "At the beginning of your end step, each opponent loses X life and you gain X life, where X is the number of Auras you control.",
    "Subversion": "At the beginning of your upkeep, each opponent loses 1 life. You gain life equal to the life lost this way.",
    "Colossal Majesty": "At the beginning of your upkeep, if you control a creature with power 4 or greater, draw a card.",
    "Soul Warden": "Whenever another creature enters, you gain 1 life.",
    "Ajani's Welcome": "Whenever a creature you control enters, you gain 1 life.",
    "Blood Artist": "Whenever Blood Artist or another creature dies, target player loses 1 life and you gain 1 life.",
    "Zulaport Cutthroat": "Whenever Zulaport Cutthroat or another creature you control dies, each opponent loses 1 life and you gain 1 life.",
    "Elemental Bond": "Whenever a creature you control with power 3 or greater enters, draw a card.",
    "Garruk's Uprising": "When Garruk's Uprising enters, if you control a creature with power 4 or greater, draw a card.",
    "Honden of Cleansing Fire": "At the beginning of your upkeep, you gain 2 life for each Shrine you control.",
    "Honden of Seeing Winds": "At the beginning of your upkeep, draw a card for each Shrine you control.",
    "Beast Whisperer": "Whenever you cast a creature spell, draw a card.",
    "Guardian Project": "Whenever a nontoken creature you control enters, if it doesn't have the same name as another creature you control or a creature card in your graveyard, draw a card.",
    "Gray Merchant of Asphodel": "When Gray Merchant of Asphodel enters, each opponent loses X life, where X is your devotion to black. You gain life equal to the life lost this way.",
    "Bloodgift Demon": "At the beginning of your upkeep, target player draws a card and loses 1 life.",
  };
  const hunt = (a, b) => why(q([[a.split('|')[0], 30, TX[a]], [b.split('|')[0], 31, TX[b]]]));
  for (const [a, b] of [["Phyrexian Arena", "Damia, Sage of Stone"], ["Phyrexian Arena", "Asylum Visitor"], ["Phyrexian Arena", "Sigarda's Splendor"], ["Phyrexian Arena", "Ivory Tower"], ["Phyrexian Arena", "Venser's Journal"], ["The Ten Rings", "Vislor Turlough"], ["Defiling Daemogoth", "Cosmos Elixir"], ["Havoc Festival", "Venser's Journal"], ["Convalescent Care", "Fountain of Renewal"], ["Vislor Turlough", "Indulging Patrician"], ["Haliya, Guided by Light", "Cosmos Elixir"], ["The Gaffer", "Cosmos Elixir"], ["Phyrexian Arena", "Wild Dogs"], ["The Speed Demon", "Eriette of the Charmed Apple"]]) for (const [x, y] of [[a, b], [b, a]]) eq(`order matters: ${x} + ${y}`, hunt(x, y), null);
  for (const [a, b] of [["Phyrexian Arena", "Fountain of Renewal"], ["Phyrexian Arena", "Subversion"], ["Phyrexian Arena", "Colossal Majesty"], ["Soul Warden", "Ajani's Welcome"], ["Blood Artist", "Zulaport Cutthroat"], ["Elemental Bond", "Soul Warden"], ["Garruk's Uprising", "Soul Warden"], ["Phyrexian Arena", "Honden of Cleansing Fire"], ["Phyrexian Arena", "Honden of Seeing Winds"], ["Beast Whisperer", "Guardian Project"], ["Gray Merchant of Asphodel", "Soul Warden"], ["Phyrexian Arena", "Bloodgift Demon"]]) for (const [x, y] of [[a, b], [b, a]]) eq(`everyday: ${x} + ${y}`, !!hunt(x, y), true);
  // H-11: the text doesn't say which card, "about" does
  const about = (t, ...cards) => { const d = q(cards.map((c, i) => ['Luminous Broodmoth', 40, t])); d.options.forEach((o, i) => { if (cards[i]) o.about = [].concat(cards[i]).map((name, k) => ({ id: 900 + 10 * i + k, name })); }); return why(d); };
  const moth = "Whenever a creature you control without flying dies, return it to the battlefield under its owner's control with a flying counter on it.";
  eq('about: two different cards come back', about(moth, 'Soul Warden', 'Wood Elves'), null);
  eq('about: the same name twice', about(moth, 'Soul Warden', 'Soul Warden'), 'Ordered 2 identical triggers for you');
  eq('about: not sent', about(moth, null, null), 'Ordered 2 identical triggers for you');
  eq('about: two lists', about('Return those cards to the battlefield.', ['Soul Warden', 'Wood Elves'], ['Wood Elves', 'Soul Warden']), 'Ordered 2 identical triggers for you');
  eq('about: nothing moves', about('Whenever a creature dies, you gain 1 life.', 'Soul Warden', 'Wood Elves'), 'Ordered 2 identical triggers for you');
  eq('about: put into your hand', about('When this creature dies, put it into your hand.', 'Soul Warden', 'Wood Elves'), null);
  // "under": whose it comes back under; one without "about" is not compared
  const under = (...l) => { const d = q(l.map(() => ['Luminous Broodmoth', 40, moth])); d.options.forEach((o, i) => { if (l[i]) o.about = [{ id: 900 + i, name: l[i][0], under: l[i][1] }]; }); return d; };
  eq('about: yours and theirs, one name', why(under(['Soul Warden', 'You'], ['Soul Warden', 'Bob'])), null);
  eq('about: two of your own', why(under(['Soul Warden', 'You'], ['Soul Warden', 'You'])), 'Ordered 2 identical triggers for you');
  eq('about: one Wood Elves, eleven dead tokens', why(under(['Wood Elves', 'You'], ...Array(11).fill(null))), 'Ordered 12 identical triggers for you');
  eq('about: two different ones among dead tokens', why(under(['Wood Elves', 'You'], null, null, ['Soul Warden', 'You'])), null);
  const T = { rememberedOrders: {} }; saveOrder(T, under(['Wood Elves', 'You'], null), [1, 0]);
  eq('saved: yours and theirs, one name', applySavedOrder(T, under(['Soul Warden', 'You'], ['Soul Warden', 'Bob'])), null);
  eq('saved: one Wood Elves and a dead token', applySavedOrder(T, under(['Wood Elves', 'You'], null)), [0, 1]);
  // "Auto-order my triggers without choices"
  const mine = new Function('cleanForge', 'ctx', grab('noChoiceOrder') + '\nreturn noChoiceOrder;')(cleanForge, ctx);
  const two = t => { const d = q([['A', 50, t], ['B', 51, 'Draw a card.']]); for (const o of d.options) o.card.controller = 'You'; return mine(d); };
  eq('mine: plain', two('Create a token.'), 'Ordered 2 of your triggers for you (none targets or chooses)');
  eq('mine: Transcendence', withCard('When you have 20 or more life, you lose the game.', () => two('You gain 4 life.')), null);
  eq('mine: sacrifice', two('Sacrifice a creature.'), null);
  eq('mine: discard', two('Discard a card.'), null);
  // a card put onto the battlefield with a counter moves; a counter put on it does not
  const put = 'Put it onto the battlefield with a +1/+1 counter on it.';
  eq('about: put onto the battlefield with a counter', about(put, 'Soul Warden', 'Wood Elves'), null);
  eq('one card: put onto the battlefield with a counter', why(q([['X', 10, `${put} ([Soul Warden])`], ['X', 10, `${put} ([Wood Elves])`]])), null);
  eq('about: a +1/+1 counter', about('Put a +1/+1 counter on it.', 'Soul Warden', 'Wood Elves'), 'Ordered 2 identical triggers for you');
  eq('one card: a +1/+1 counter', why(q([['X', 10, 'Put a +1/+1 counter on it. ([Soul Warden])'], ['X', 10, 'Put a +1/+1 counter on it. ([Wood Elves])']])), 'Ordered 2 triggers of X for you (they differ only in what set them off)');
  for (const t of ['put it into its owner\'s hand', 'puts that card on top of their library', 'put those cards on the bottom of your library', 'put it into your graveyard']) eq('moves: ' + t, movesCard(t), true);
  // saved orders
  const wisps = (a, b) => q([['Flickerwisp', 10, back(a)], ['Flickerwisp', 11, back(b)]]), S = { rememberedOrders: {} };
  saveOrder(S, wisps('Serra Angel', 'Hill Giant'), [1, 0]);
  eq('saved: two Flickerwisps, other cards', applySavedOrder(S, wisps('Soul Warden', 'Wood Elves')), null);
  eq('saved: two Flickerwisps, cards of one name', applySavedOrder(S, wisps('Soul Warden', 'Soul Warden')), [0, 1]);
  eq('saved: the very same two cards', applySavedOrder(S, wisps('Hill Giant', 'Serra Angel')), [0, 1]);
  const moths = (a, b) => { const d = q([['Luminous Broodmoth', 40, moth], ['Luminous Broodmoth', 40, moth]]); d.options[0].about = [{ id: 1, name: a }]; d.options[1].about = [{ id: 2, name: b }]; return d; };
  saveOrder(S, moths('Soul Warden', 'Wood Elves'), [1, 0]);
  eq('saved: Broodmoth, different cards', applySavedOrder(S, moths('Soul Warden', 'Wood Elves')), null);
  const mixed = q([['Soul Warden', 60, 'Whenever another creature enters, you gain 1 life.'], ['Phyrexian Arena', 61, arena[1]]]);
  saveOrder(S, mixed, [1, 0]);
  eq('saved: Soul Warden and Phyrexian Arena', applySavedOrder(S, mixed), [1, 0]);
};

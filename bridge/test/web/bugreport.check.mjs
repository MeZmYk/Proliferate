// "Report a bug" can end up on a public page: it names no card from somebody's library, hand or face-down pile, and leaves
// nothing out on an ordinary board (common/bugreport.js).  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, page, root }) => {
  globalThis.location ??= { protocol: 'http:', host: 'localhost', hostname: 'localhost', search: '', hash: '', pathname: '/', origin: 'http://localhost', href: 'http://localhost/' };   // common/api.js reads it as it loads
  const { gameSection, buildReport } = await page('common/bugreport.js'), { mergeGameLog } = await page('table/gamelog.js');
  const C = (id, name, more) => ({ id, name, ...more }), down = { faceDown: true };
  const state = (you = {}, bob = {}, more = {}) => ({ you: 'Smiley', turn: 7, phase: 'MAIN1', activePlayer: 'Smiley', stack: [], ...more, players: [
    { name: 'Smiley', life: 40, handSize: 2, librarySize: 80, hand: [C(1, 'Counterspell'), C(2, 'Island')], battlefield: [C(3, 'Island', { tapped: true }), C(4, 'Sol Ring')], command: [C(5, 'Talrand, Sky Summoner')], graveyard: [C(6, 'Opt')], exile: [], ...you },
    { name: 'Bob', life: 31, handSize: 4, librarySize: 70, battlefield: [C(20, 'Forest'), C(21, 'Grizzly Bears', { counters: { P1P1: 2 } })], command: [C(22, 'Ezuri, Renegade Leader')], graveyard: [C(23, 'Giant Growth')], exile: [C(24, 'Llanowar Elves')], ...bob }] });
  const rep = (s, decision, log = []) => gameSection({ state: s, decision, log, me: 'Smiley' });
  const line = (t, start) => (t.split('\n').find(l => l.trim().startsWith(start)) || '').trim();
  const has = (t, names) => names.filter(n => t.includes(n));
  const GONE = '(a card not on the table)', opt = (id, card, label, more) => ({ id, label: label ?? `${card.name}`, card, ...more });

  // 1. an open Bribery: Bob's library. A second Forest and Bears there are his library too, though both also lie on the table
  const bribery = { kind: 'choose', prompt: "Select a card from Bob's library", source: C(9, 'Bribery'),
    options: [C(30, 'Craterhoof Behemoth'), C(31, 'Avenger of Zendikar'), C(32, 'Forest'), C(33, 'Grizzly Bears')].map((c, i) => opt(i, c)).concat({ id: 4, label: 'None' }) };
  const b = rep(state({}, {}, { stack: [{ id: 1, text: 'Bribery targeting Bob', controller: 'Smiley', source: C(9, 'Bribery') }] }), bribery);
  eq('Bribery: no card of the library', has(b, ['Craterhoof', 'Avenger']), []);
  eq('Bribery: the options', line(b, 'options:'), `options: ${GONE} | ${GONE} | ${GONE} | ${GONE} | None`);
  eq('Bribery: the question and the stack stay', [line(b, 'Open question'), line(b, '- Bribery')], ["Open question (choose): Select a card from Opponent 1's library", '- Bribery targeting Opponent 1']);

  // questions that name the card in their text, with and without the card beside it
  const ask = (prompt, more = {}, you, bob) => line(rep(state(you, bob), { kind: 'confirm', prompt, options: [{ id: 0, label: 'Yes' }, { id: 1, label: 'No' }], source: C(9, 'Bribery'), ...more }), 'Open question').replace(/^.*?\): /, '');
  const hoof = C(30, 'Craterhoof Behemoth');
  eq('the card is sent with the question', ask('Craterhoof Behemoth: do it?', { card: hoof }), `${GONE}: do it?`);
  eq('the question is about its own source', ask('Pay 2 life for Craterhoof Behemoth?', { card: hoof, source: hoof }), `Pay 2 life for ${GONE}?`);
  eq('a copy of it lies on the table', ask('Do you want to cast Forest?', { card: C(32, 'Forest') }), `Do you want to cast ${GONE}?`);
  for (const [p, want] of [['Do you want to move Path to Exile from Library to Exile?', `Do you want to move ${GONE}`], ['Do you want to play Craterhoof Behemoth?', `Do you want to play ${GONE}`],
    ['Do you want to move Forest from Library to Battlefield?', `Do you want to move ${GONE}`], ['Put Craterhoof Behemoth on the top or bottom of your library?', `Put ${GONE}`], ['Select a card to attach Rancor to', `Select a card to attach ${GONE}`], ...['Move', 'Play', 'Cast', 'Copy', 'Attach'].map(w => [`${w} Craterhoof Behemoth?`, `${w} ${GONE}`]), ['Choose one\nCurrent card: Craterhoof Behemoth', `Choose one\nCurrent card: ${GONE}`]])
    eq(`only the text names it: ${p}`, rep(state(), { kind: 'confirm', prompt: p, source: C(9, 'Bribery') }).split('): ').at(-1).replace(/\n  source: Bribery$/, '').replace(/\?$/, ''), want);
  const which = rep(state(), { kind: 'chooseAbility', prompt: 'Which ability of Fire // Ice?', source: C(34, 'Fire // Ice'), options: [{ id: 0, label: 'Fire: 2 damage' }, { id: 1, label: 'Ice: tap target permanent' }, { id: 2, label: 'Cancel' }] });
  eq('which ability of a library card', [has(which, ['Fire', 'Ice']), line(which, 'options:')], [[], `options: ${GONE}: 2 damage | ${GONE}: tap target permanent | Cancel`]);
  const piles = rep(state(), { kind: 'choose', prompt: 'Choose a pile', options: [{ id: 0, label: 'Pile 1 (1 card): Craterhoof Behemoth', pile: 1, cards: [hoof] }, { id: 1, label: 'Pile 2 (0 cards): empty', pile: 2, cards: [] }] });
  eq('piles', line(piles, 'options:'), `options: Pile 1 (1 card): ${GONE} | Pile 2 (0 cards): empty`);
  const seen = rep(state({}, { hand: [hoof], handSeen: true }), { kind: 'choose', prompt: 'Craterhoof Behemoth or not', options: [opt(0, hoof)] });
  eq('a hand laid open to this player', has(seen, ['Craterhoof']), []);

  // 2. cards only this player was shown: the line the table writes, kept through a reload and the server's log
  const table = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8');
  const reveal = /addLog\(\[(\{ text: `\$\{text\}\$\{names\.length.*?)\], ctx\.state\);/.exec(table), push = /logData\.entries\.push\((\{ t, a, x,.*\})\);/.exec(table);
  const text = 'Bob reveals', names = ['Craterhoof Behemoth', 'Rancor'];
  const l = new Function('text', 'names', `return ${reveal[1]}`)(text, names), kept = new Function('l', 't', 'a', 'x', `return ${push[1]}`)(l, 7, 'Smiley', l.text);
  eq("the player's own log is as before", kept.x, 'Bob reveals: Craterhoof Behemoth, Rancor');
  const T = (t, x) => ({ t, a: 'Smiley', x }), server = [T(7, 'Turn: Turn 7 (Smiley)'), T(7, 'Land: Smiley played Island'), T(7, 'Add To Stack: Smiley cast Opt')];
  const merged = mergeGameLog(JSON.parse(JSON.stringify([server[0], { t: 7, x: kept.x, ...(kept.h ? { h: kept.h } : {}) }, server[2]])), server);
  const r = rep(state(), null, merged);
  eq('shown cards are left out, after a merge too', [has(r, names), merged.length, r.includes('[T7] (a note only this player saw: left out)')], [[], 4, true]);
  eq('the lines around them stay', has(r, ['Land: You played Island', 'Add To Stack: You cast Opt']).length, 2);
  eq('a line without the mark', has(rep(state(), null, [T(7, "Looking at cards in Bob's library: Craterhoof Behemoth")]), ['Craterhoof']), []);

  eq('the card this player knows on top', has(rep(state(), null, [T(7, "Timely Ward is on top of your library: you'll draw it next turn")]), ['Timely']), []);

  // what else only this player saw: chat, a note, Forge's own message, a notice, as table.js writes them
  const made = [["case 'chat'", /addLog\(\[(\{.*?\})\], ctx\.state\)/], ["case 'info'", /addLog\(\[(\{.*?\})\], ctx\.state\)/], ["case 'message'", /addLog\(\[(\{.*?\})\], ctx\.state\)/], ['function showNotice', /addLog\(\[(\{.*?\})\], ctx\.state\)/]]
    .map(([at, re]) => new Function('m', 'text', `return ${re.exec(table.slice(table.indexOf(at)))[1]}`)({ from: 'Bob', text: 'I hold Rancor' }, 'I hold Rancor'))
    .map(l => new Function('l', 't', 'a', 'x', `return ${push[1]}`)(l, 7, 'Smiley', l.text));
  eq('chat, notes, messages and notices: still in the own log', made.map(e => e.x), ['Bob: I hold Rancor', 'I hold Rancor', 'I hold Rancor', 'I hold Rancor']);
  const notes = rep(state(), null, [...made, T(7, 'Undo: Opt was taken back'), T(7, 'Lost: Sol Ring'), T(7, 'Sol Ring: repeated 3\u00d7 (done)')]);
  eq('and not in the report', [has(notes, ['Rancor']), notes.split('(a note only this player saw: left out)').length - 1, has(notes, ['Undo: Opt was taken back', 'Lost: Sol Ring', 'repeated 3']).length], [[], 4, 3]);

  // odd data: only the doubtful part is left out, and the report still opens
  const LEFT = '(left out: could not be checked)';
  const nul = rep(state({}, { battlefield: [null, C(20, 'Forest')], exile: [C(40, 'Exalted Angel', down), null] }), { kind: 'choose', prompt: 'Choose', options: [null, opt(1, C(4, 'Sol Ring')), opt(2, hoof)] }, [null, T(7, 'Land: Smiley played Island')]);
  eq('a null card, option and log line', [nul.includes('battlefield: Island (tapped), Sol Ring'), nul.includes(`battlefield: ${LEFT}, Forest`), line(nul, 'options:'), nul.includes('You played Island'), has(nul, ['Exalted'])], [true, true, `options: ${LEFT} | Sol Ring | ${GONE}`, true, []]);
  const odd = rep(state({ mayPlay: {} }, { battlefield: 7 }, { stack: [{ id: 1, text: 'Rancor' }] }), { kind: 'choose', prompt: 'Craterhoof Behemoth?', options: [opt(0, C(30, 'x'), 'Craterhoof Behemoth')] }, [T(7, 'Rancor')]);
  eq('a state that cannot be checked: your board stays, the texts go', [has(odd, ['Craterhoof', 'Rancor']), odd.includes('battlefield: Island (tapped), Sol Ring'), line(odd, '- Opponent 1'), line(odd, 'Open question'), odd.split(LEFT).length - 1], [[], true, `- Opponent 1: ${LEFT}`, `Open question (choose): ${LEFT}`, 6]);
  const was = Object.fromEntries(['fetch', 'innerWidth', 'innerHeight'].map(k => [k, Object.getOwnPropertyDescriptor(globalThis, k)]));
  const put = (k, value) => Object.defineProperty(globalThis, k, { value, configurable: true, writable: true });
  put('fetch', async () => ({ ok: true, status: 200, headers: { get: () => 'application/json' }, json: async () => ({ version: '0.3.3', os: 'Windows' }), text: async () => '{"version":"0.3.3","os":"Windows"}' })); put('innerWidth', 1); put('innerHeight', 1);
  const whole = [await buildReport({ state: state({}, { exile: [null] }), log: [], me: 'Smiley' }), await buildReport({ get state() { throw new Error('odd'); } })];
  for (const [k, d] of Object.entries(was)) if (d) Object.defineProperty(globalThis, k, d); else delete globalThis[k];
  eq('the whole report opens', [whole[0].includes('Proliferate 0.3.3'), whole[0].includes('battlefield: Forest, Grizzly Bears'), whole[1].includes('Proliferate 0.3.3'), whole[1].includes('Game: could not be read')], [true, true, true, true]);

  // 3. Bob's face-down cards this player may look at
  const angel = C(40, 'Exalted Angel', down), bolt = C(41, 'Mind Rot', down);
  const fd = rep(state({}, { battlefield: [C(20, 'Forest'), angel], exile: [bolt] }, { stack: [{ id: 2, text: 'Terminate targeting Exalted Angel', controller: 'Smiley', source: C(8, 'Terminate') }, { id: 3, text: 'Willbender', controller: 'Bob', source: C(42, 'Willbender', down) }] }),
    { kind: 'target', prompt: 'Destroy Exalted Angel?', options: [opt(0, angel, 'Exalted Angel (face down) (Bob, #40)'), opt(1, bolt, 'Mind Rot (face down) (Bob, #41)'), opt(2, C(20, 'Forest'), 'Forest (Bob, #20)')] }, [T(6, 'Combat: Bob assigned Exalted Angel to attack Smiley')]);
  eq('face-down cards have no name anywhere', has(fd, ['Exalted', 'Angel', 'Mind Rot', 'Willbender']), []);
  eq('they are still there', [fd.includes('battlefield: Forest, face-down card'), line(fd, 'exile:'), line(fd, 'options:')],
    [true, 'exile: face-down card', 'options: face-down card (Opponent 1, #40) | face-down card (Opponent 1, #41) | Forest (Opponent 1, #20)']);
  const twin = rep(state({ battlefield: [C(43, 'Exalted Angel')] }, { battlefield: [angel] }), { kind: 'target', prompt: 'Choose', options: [opt(0, angel, 'Exalted Angel (face down) (Bob, #40)'), opt(1, C(43, 'Exalted Angel'), 'Exalted Angel (Smiley, #43)')] });
  eq('a face-up copy of your own', line(twin, 'options:'), 'options: face-down card (Opponent 1, #40) | Exalted Angel (You, #43)');
  eq('a card face down on your side (it can be a rival\'s)', line(rep(state({ battlefield: [C(44, 'Willbender', down)] })), 'battlefield:'), 'battlefield: face-down card');
  const mine = rep(state({ battlefield: [C(45, 'Craterhoof Behemoth', down)] }, {}, { stack: [{ id: 4, text: 'Terminate targeting Craterhoof Behemoth', controller: 'Bob', source: C(8, 'Terminate') }, { id: 5, text: 'Rancor', controller: 'Smiley', source: C(46, 'Rancor', down) }] }), { kind: 'target', prompt: 'Turn Craterhoof Behemoth up?', options: [opt(0, C(45, 'Craterhoof Behemoth', down))] }, [T(7, 'Smiley manifested Craterhoof Behemoth')]);
  eq('nor in the stack, the question and the log', has(mine, ['Craterhoof', 'Rancor']), []);
  // the table's own log says no rival's face-down name either: the card may be gone from the state when the report is made
  const tn = /function targetNames\(it, st = ctx\.state\) \{[\s\S]*?\n  \}/.exec(table)[0], targets = (st, it) => new Function('ctx', `${tn}; return targetNames`)({ me: 'Smiley', state: st })(it);
  eq('a cast line in the log', targets(state({ battlefield: [C(3, 'Island'), C(44, 'Willbender', down)] }, { battlefield: [angel] }, { stack: [{ id: 47, controller: 'Bob', source: C(42, 'Mind Rot', down) }] }), { targetCards: [40, 44, 3], targetStack: [47] }), ['a face-down card', 'Willbender', 'Island', 'a face-down card']);

  // 4. an ordinary board: nothing is missing
  const own = state({}, {}, { stack: [{ id: 5, text: 'Giant Growth targeting Grizzly Bears', controller: 'Bob', source: C(25, 'Giant Growth') }] });
  const o = rep(own, { kind: 'priority', prompt: 'Giant Growth is on the stack. Do you want to cast Counterspell?', options: [opt(0, C(1, 'Counterspell'), 'Cast Counterspell'), opt(1, C(4, 'Sol Ring'), 'Sol Ring: Add {C}{C}'), opt(2, C(6, 'Opt'), 'Cast Opt from your graveyard'), opt(3, C(5, 'Talrand, Sky Summoner'), 'Cast Talrand, Sky Summoner'), opt(4, C(24, 'Llanowar Elves'), 'Cast Llanowar Elves from exile'), { id: 5, label: 'Pass' }] },
    [T(6, 'Damage: Grizzly Bears deals 2 combat damage to Smiley.'), T(7, 'Rancor went to the graveyard')]);
  eq('an ordinary board', o.split('\n'), ['Game: 2 players, command zone in use, turn 7, MAIN1, active: You', '- You: life 40, hand 2, library 80', '    hand: Counterspell, Island', '    battlefield: Island (tapped), Sol Ring', '    command zone: Talrand, Sky Summoner', '    graveyard: Opt',
    '- Opponent 1: life 31, hand 4, library 70', '    battlefield: Forest, Grizzly Bears [2 P1P1]', '    command zone: Ezuri, Renegade Leader', '    graveyard: Giant Growth', '    exile: Llanowar Elves', 'Stack (top first):', '- Giant Growth targeting Grizzly Bears',
    'Open question (priority): Giant Growth is on the stack. Do you want to cast Counterspell?', '  options: Cast Counterspell | Sol Ring: Add {C}{C} | Cast Opt from your graveyard | Cast Talrand, Sky Summoner | Cast Llanowar Elves from exile | Pass', 'Last log lines:', '  [T6] Damage: Grizzly Bears deals 2 combat damage to You.', '  [T7] Rancor went to the graveyard']);
  // your spell while it is being cast: no longer in your hand, not on the stack yet
  const cast = rep(state({ hand: [] }), { kind: 'choose', prompt: 'Cryptic Command - Choose a mode', source: C(7, 'Cryptic Command'), options: [{ id: 0, label: 'Cryptic Command: Counter target spell.' }, { id: 1, label: 'Cancel' }] });
  eq('the spell you are casting', [line(cast, 'Open question'), line(cast, 'options:')], ['Open question (choose): Cryptic Command - Choose a mode', 'options: Cryptic Command: Counter target spell. | Cancel']);
  eq('the source of the question', [line(b, 'source:'), line(cast, 'source:'), line(which, 'source:'), line(rep(state(), { kind: 'confirm', prompt: 'Now?', source: hoof, card: hoof }), 'source:'), line(rep(state(), { kind: 'confirm', prompt: 'Now?', source: angel }), 'source:')], ['source: Bribery', 'source: Cryptic Command', '', '', '']);
  eq('moving a card on the table', ask('Do you want to move Grizzly Bears from Battlefield to Exile?'), 'Do you want to move Grizzly Bears from Battlefield to Exile?');
};

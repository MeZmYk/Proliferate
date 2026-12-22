// What a seat knows and nobody else does: its notes name no face-down card of others (HID-1), and "Report a bug" (L-6) no hidden
// card and no chat. The page's own code reads messages in the server's form (replay.mjs); live boards: HiddenInfoTests.java.
import { replay } from './replay.mjs';
export const C = (id, name, o = {}) => ({ id, name, types: ['Creature'], power: 2, toughness: 2, ...o }), down = (id, name = '') => C(id, name, { faceDown: true });
export const P = (name, z = {}) => ({ name, life: 40, handSize: 1, librarySize: 9, battlefield: [], graveyard: [], exile: [], command: [], ...z });
/** you: whose page it is; active: whose turn; zones: {Ann: {battlefield: [...]}, ...}, stack. */
export const S = (you, turn, active, zones = {}, stack = []) => ({ you, turn, phase: 'MAIN1', activePlayer: active, stack, players: ['Ann', 'Bob', 'Cora'].map(n => P(n, zones[n])) });
let seq = 0;
export const ask = (state, o = {}) => ({ type: 'decision', kind: 'priority', seq: ++seq, prompt: 'Your move', options: [{ id: 0, label: 'Pass', button: 'pass' }], state, ...o });
export const up = (event, state, log = [], o = {}) => ({ type: 'update', event, turn: state.turn, log, state, ...o });
export const cast = (who, id, name, state, targets = [], o = {}) => up('SpellAbilityCast', { ...state, stack: [{ id: 900 + id, spell: true, text: name, controller: who, source: C(id, name), targetCards: targets }] }, [`Stack: ${who} cast ${name}`], { card: id, spell: true, player: who, name, ...o });
export const named = (text, names) => names.filter(n => String(text).includes(n));
export const all = r => r.reports.map(x => x.text).join('\n');

export default async function ({ eq, page, root }) {
  const run = (messages, o) => replay(page, root, messages, o), says = (r, t) => [...r.feed, ...r.log, ...r.away].filter(l => l.includes(t));

  // ---- HID-1: your Grizzly Bears went on top of your library and Bob manifests them (Griptide, Thieving Amalgam): the number is the same
  const bears = C(7, 'Grizzly Bears'), at = (you, mine, bobs, turn = 1, o = {}) => S(you, turn, turn === 1 ? 'Bob' : 'Ann', { Ann: { battlefield: mine, ...o }, Bob: { battlefield: bobs } });
  const taken = 'is now controlled by', manifested = you => { const x = you === 'Bob' ? down(7, 'Grizzly Bears') : down(7);
    return [ask(at(you, [bears], [])), cast('Bob', 60, 'Griptide', at(you, [bears], []), [7]), up('SpellResolved', at(you, [], [])), up('SpellResolved', at(you, [], [x], 3)), ask(at(you, [], [x], 3))]; };
  for (const away of [false, true, 'lost']) {
    const r = await run(manifested('Ann'), { away });
    eq(`manifested by Bob, your notes (${away}): not named as his`, [says(r, taken), says(r, 'controlled by an opponent').length, r.feed.includes('Grizzly Bears left the battlefield')], [[], 0, true]);
    if (away) eq(`... and the away card (${away})`, r.away.map(h => (/Gone: [^<]*/.exec(h) || [])[0]), ['Gone: Grizzly Bears']);
  }
  for (const you of ['Bob', 'Cora']) { const r = await run(manifested(you), { away: 'lost' }); eq(`... as ${you} sees it`, says(r, taken), []); }
  // your face-down creature is taken: you know it, a watcher is told nothing, and Bob's notes come when it goes back
  const morph = you => { const mine = you === 'Ann' ? down(8, 'Ainok Tracker') : down(8), his = you === 'Bob' ? down(8, 'Ainok Tracker') : down(8);
    return [ask(at(you, [mine], [])), up('SpellResolved', at(you, [], [his])), ask(at(you, [], [his])), up('TurnBegan', at(you, [mine], [], 2), ['Turn: Turn 2 (Ann)']), ask(at(you, [mine], [], 2))]; };
  const notes = async you => { const r = await run(morph(you)); return says(r, 'control').map(l => l.replace(/<[^>]*>/g, ' ').replace(/.*(Now controlled by an opponent: [^)]*\)).*/, '$1')); };
  eq('your face-down creature taken: you know what it was', [...new Set(await notes('Ann'))], ['Ainok Tracker is now controlled by Bob', 'Lost: Ainok Tracker is now controlled by Bob', 'Now controlled by an opponent: Ainok Tracker (Bob)']);
  eq('... Bob had it, so he may read it when it goes back', (await notes('Bob'))[0], 'Ainok Tracker is now controlled by Ann');
  eq('... a watcher reads nothing about it', await notes('Cora'), []);
  // one you may not look at yourself (Cyber Conversion the other way round: it was given to you face down)
  { const r = await run([ask(at('Ann', [down(9)], [])), up('SpellResolved', at('Ann', [], [down(9)])), ask(at('Ann', [], [down(9)]))]); eq('one you could not look at', r.feed, ['A face-down card is now controlled by Bob']); }
  // a face-down card goes away: exiled face down (you may not look any more), or into the graveyard, where everybody sees it
  { const r = await run([ask(at('Ann', [bears], [])), up('SpellResolved', at('Ann', [], [], 1, { exile: [down(7, '(hidden)')] })), ask(at('Ann', [], [], 1, { exile: [down(7, '(hidden)')] }))]);
    eq('exiled face down: where it went is not said by name', [r.feed, says(r, 'Exiled')], [['Grizzly Bears left the battlefield'], []]); }
  { const gone = (you, x) => [ask(at(you, [], [x])), up('SpellResolved', at(you, [], [])), ask(at(you, [], []))];
    for (const you of ['Ann', 'Cora']) { const r = await run(gone(you, down(9))); eq(`Bob's face-down card goes away, seen by ${you}`, [r.feed, r.away], [[], []]); } }

  // ---- L-6: the whole report, at every question and after the game; as the host, as a friend in a room, and after a reload
  const HIS = ['Craterhoof Behemoth', 'Rancor', 'Icefeather Aven', 'Saw It Coming', 'Air Elemental', 'Serra Angel'], CHAT = ['zxqv', 'hello there'];
  const board = (turn, o = {}) => S('Ann', turn, 'Ann', { Ann: { hand: [C(1, 'Colossal Dreadmaw')], battlefield: [C(2, 'Glasses of Urza'), down(8, 'Ainok Tracker')], exile: [down(10, 'Behold the Multiverse')], ...o.ann },
    Bob: { battlefield: [C(3, 'Mountain'), down(4)], exile: [down(5, '(hidden)')], graveyard: [C(6, 'Shock')], ...o.bob } });
  const game = o => [ask(board(1, o)), { type: 'chat', from: 'Bob', text: 'zxqv, I keep Rancor' }, cast('Ann', 2, 'Glasses of Urza', board(1, o), [], { spell: false }),
    { type: 'reveal', text: "Looking at cards in Bob's hand", cards: [C(20, 'Craterhoof Behemoth'), C(21, 'Rancor')] },
    ask(board(1, o), { kind: 'choose', prompt: 'Peek: look at Air Elemental and Serra Angel', source: C(2, 'Glasses of Urza'), options: [{ id: 0, label: 'Air Elemental', card: C(30, 'Air Elemental') }, { id: 1, label: 'Serra Angel', card: C(31, 'Serra Angel') }] }),
    { type: 'message', text: 'You looked at Serra Angel' }, { type: 'notice', text: 'Bob holds Rancor' }, { type: 'info', text: 'Rancor' }, { type: 'chat', from: 'Ann', text: 'hello there' }, ask(board(1, o)),
    { type: 'gameOver', winner: 'Ann', state: board(2, o) }];
  const text = 'PROLIFERATE GAME LOG\r\n\r\nPLAY-BY-PLAY (x)\r\n\r\n--- Turn 1 (Ann) ---\r\nLand: Ann played Forest\r\nStack: Ann activated Glasses of Urza\r\n';
  const whole = game(), mid = whole.length - 2, ways = { host: [[...whole.slice(0, mid), { type: 'serverLog', text }, ...whole.slice(mid), { type: 'serverLog', text, after: true }], {}], friend: [whole, { remote: true }],
    'after a reload': [[...whole.slice(0, mid), { type: 'reload' }, ...whole.slice(mid)], {}], 'after a reload with nothing kept': [[...whole.slice(0, mid), { type: 'reload', empty: true }, ...whole.slice(mid, mid + 1), { type: 'serverLog', text }, ...whole.slice(mid + 1)], {}] };
  for (const [who, [messages, o]] of Object.entries(ways)) {
    const r = await run(messages, o), t = all(r);
    eq(`${who}: no hidden card, no chat, in any of the reports`, named(t, [...HIS, ...CHAT]), []);
    eq(`${who}: nor what lies face down on your side`, named(t, ['Ainok Tracker', 'Behold the Multiverse']), []);
    eq(`${who}: there is a report after the game too, with the open cards`, [r.reports.some(x => x.after), named(r.reports.at(-1).text, ['Shock', 'Mountain', 'Glasses of Urza', 'hand: Colossal Dreadmaw', 'battlefield: Mountain, face-down card'])].flat().length, 6);
  }
  { const { reportIntro } = await page('common/bugreport.js'), t = (await run(whole)).reports[0].text, own = 'It includes your own hand.', none = await run([ask(board(1, { ann: { hand: [] } }))]);
    eq('the dialog says that your own hand is in it, only when it is', [t, t.replace('Colossal Dreadmaw', '-'), none.reports[0].text, 'no game'].map(x => reportIntro(x).includes(own)), [true, false, false, false]);
    eq('... and not of a hand you only watch', reportIntro(t, true).includes(own), false); }
  { const r = await run(whole); eq('your own log still has all of it', named(r.log.join('\n'), ['Craterhoof Behemoth', 'zxqv', 'Bob holds Rancor', 'hello there']).length, 4); }
  // a hand laid open to you, and the next card you draw; the revealed top card of a library is known from its own field
  { const t = all(await run(game({ bob: { hand: [C(20, 'Craterhoof Behemoth'), C(21, 'Rancor')] }, ann: { nextDraw: C(40, 'Timely Ward') } }))); eq('a hand laid open to you, your next draw', named(t, [...HIS, 'Timely Ward']), []); }
  // a watched game with "Show all hands", its captions in the log
  { const w = whole.map(m => m.state ? { ...m, state: { ...m.state, watch: { seat: 'Ann' }, players: m.state.players.map(p => p.name === 'Bob' ? { ...p, hand: [C(20, 'Craterhoof Behemoth'), C(21, 'Rancor')] } : p) } } : m);
    const r = await run([w[0], { type: 'watch', player: 'Ann', kind: 'cast', caption: 'Casts Opt', turn: 1 }, ...w.slice(1)]), t = all(r);
    eq('watching, all hands shown', [named(t, [...HIS, ...CHAT]), t.includes('Casts Opt')], [[], true]); }
}

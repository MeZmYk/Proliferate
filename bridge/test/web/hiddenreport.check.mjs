// "Report a bug" and a card that lay face down while you could read it (yours, or one you borrowed): your own log names it, the
// report never does, also once the card is somebody else's and has no name for you any more. See hidden.check.mjs.
import { replay } from './replay.mjs';
import { C, down, S, ask, up, cast, named, all } from './hidden.check.mjs';

export default async function ({ eq, page, root }) {
  const run = (messages, o) => replay(page, root, messages, o), N = 'Ainok Tracker', FD = 'face-down card';
  // a table of three: whose = who has the card at that moment; you can read it only while you have it
  const at = (you, whose, turn = 1, o = {}) => S(you, turn, turn % 2 ? 'Bob' : 'Ann', { ...(whose ? { [whose]: { battlefield: [down(8, you === whose ? N : '')], ...o[whose] } } : {}), ...Object.fromEntries(Object.entries(o).filter(([k]) => k !== whose)) }, o.stack);
  const moves = (you, ...whose) => whose.flatMap((w, i) => { const s = at(you, w, i + 1), next = whose[i + 1];
    return [ask(s), cast('Ann', 100 + i, 'Giant Growth', s, [8]), up('SpellResolved', s), ...(next ? [cast('Bob', 200 + i, 'Act of Treason', s, [8]), up('SpellResolved', at(you, next, i + 1))] : [])]; });
  const PATHS = { 'yours, taken by Bob': ['Ann', 'Bob'], "Bob's, borrowed, targeted and given back": ['Bob', 'Ann', 'Bob'], 'it changes sides twice': ['Ann', 'Bob', 'Ann', 'Bob'] };
  const SERVER = 'x\r\nPLAY-BY-PLAY (x)\r\n\r\n--- Turn 1 (Bob) ---\r\nStack: Ann cast Giant Growth\r\nStack: Bob cast Act of Treason\r\n';
  for (const [what, path] of Object.entries(PATHS)) for (const you of ['Ann', 'Bob', 'Cora']) {
    const m = moves(you, ...path), cut = m.length - 3, end = { type: 'gameOver', winner: 'Bob', state: at(you, path.at(-1), 9) };
    const ways = { host: [[...m, { type: 'serverLog', text: SERVER }, end, { type: 'serverLog', text: SERVER, after: true }]], friend: [[...m, end], { remote: true }], reloaded: [[...m.slice(0, cut), { type: 'reload' }, ...m.slice(cut), end]],
      'reloaded, nothing kept': [[...m.slice(0, cut), { type: 'reload', empty: true }, m[cut], { type: 'serverLog', text: SERVER }, ...m.slice(cut + 1), end]], 'End turn': [m, { away: true }] };
    const got = {}; let own = null;
    for (const [way, [messages, o]] of Object.entries(ways)) { const r = await run(messages, o); if (named(all(r), [N]).length) got[way] = r.reports.find(x => x.text.includes(N)).text.split('\n').filter(l => l.includes(N)); own ||= r; }
    eq(`${what}, ${you}'s report`, got, {});
    // the player's own log is as it was: the name is there for whoever could read it, and the mark is not in a line
    eq(`${what}, ${you}'s own log`, [own.log.some(l => l.includes(N)), own.log.some(l => /undefined|\[object|fd/.test(l)), all(own).includes('"fd"')], [path.includes(you), false, false]);
  }

  // it leaves the battlefield after you could read it
  const mine = at('Ann', 'Ann'), after = async (z, o) => { const s = at('Ann', null, 1, z); return all(await run([ask(mine), cast('Bob', 60, 'Mystery', mine, [8]), up('SpellResolved', s), ask(s, o)])); };
  eq('exiled face down, and you may not look', named(await after({ Ann: { exile: [down(8, '(hidden)')] } }), [N]), []);
  eq('exiled face down, and you may', named(await after({ Ann: { exile: [down(8, N)] } }), [N]), []);
  eq("into Bob's hand or library: nowhere to be seen", named(await after({}), [N]), []);
  eq('on Bob\'s side while the same card lies open elsewhere', named((await after({ Bob: { battlefield: [down(8)] }, Cora: { graveyard: [C(70, N)] } })).split('\n').filter(l => /T\d\]/.test(l)).join('\n'), [N]), []);
  { const t = await after({ Ann: { graveyard: [C(8, N)] } }); eq('it died: everybody saw it, the graveyard names it', t.includes(`graveyard: ${N}`), true); }
  eq('the question and its options', named(await after({ Bob: { battlefield: [down(8)] } }, { kind: 'choose', prompt: `Choose a target for ${N}`, options: [{ id: 0, label: `${N} (Bob, #8)` }] }), [N]), []);
  { const s = at('Ann', 'Bob', 1, { stack: [{ id: 1, spell: true, text: `Shock targeting ${N}`, controller: 'Bob', source: C(90, 'Shock') }] }); eq('the stack', named(all(await run([ask(mine), cast('Bob', 60, 'Mystery', mine, [8]), up('SpellResolved', s), ask(s)])), [N]), []); }

  // turned face up: public from then on, never before
  { const upS = S('Ann', 2, 'Ann', { Ann: { battlefield: [C(8, N)] } }), r = await run([ask(mine), cast('Bob', 60, 'Mystery', mine, [8]), ask(mine), up('CardStateChanged', upS, [`Ann turned ${N} face up`]), ask(upS)]);
    eq('turned face up later', [r.reports.slice(0, 2).some(x => x.text.includes(N)), r.reports[2].text.includes(`battlefield: ${N}`), r.reports[2].text.includes(`turned ${N} face up`)], [false, true, true]); }

  // foretold, hidden away, manifested and cloaked cards you may read, named as a target in a line of yours, then out of sight
  for (const [what, z, name] of [['foretold', 'exile', 'Behold the Multiverse'], ['hideaway, Gonti', 'exile', 'Craterhoof Behemoth'], ['manifested or cloaked', 'battlefield', 'Primeval Titan'], ['phased out', 'phasedOut', 'Hooded Hydra']]) {
    const s = S('Ann', 1, 'Ann', { Ann: { [z]: [down(11, name)] } }), gone = S('Ann', 2, 'Bob');
    const t = all(await run([ask(s), up('SpellAbilityCast', s, [`Stack: Ann activated ${name}`]), { type: 'loop', source: name }, ask(s), up('SpellResolved', gone), ask(gone)]));
    eq(`${what}: also after it is out of sight`, [named(t, [name]), t.includes(FD)], [[], true]);
  }
  // a face-down spell on the stack, countered and exiled face down
  { const s = S('Ann', 1, 'Ann', {}, [{ id: 5, spell: true, text: 'Morph', controller: 'Ann', source: down(12, 'Hooded Hydra') }]), e = S('Ann', 1, 'Ann');
    eq('a face-down spell', named(all(await run([ask(s), up('SpellAbilityCast', s, ['Stack: Ann cast Hooded Hydra']), up('SpellFizzled', e), ask(e)])), ['Hooded Hydra']), []); }
  // what everybody was shown stays: the server's own log line
  { const s = S('Ann', 1, 'Ann'), t = all(await run([ask(s), up('SpellResolved', s, ['Bob reveals Lightning Bolt from the top of their library']), ask(s)])); eq('a revealed card is public', t.includes('Opponent 1 reveals Lightning Bolt'), true); }
}

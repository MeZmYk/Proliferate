// phone: a board you swipe to stays for that question and goes with it (table.js peekEnds, cut out of it)
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, page, root }) => {
  const { questionKey } = await page('table/util.js');
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r\n/g, '\n'), a = src.indexOf('  let peek = null;');
  const cut = src.slice(a, src.indexOf('  let combatTab', a));
  const b = src.indexOf('  function swipeOpp(dir) {'), finger = src.slice(b, src.indexOf('\n  }\n', b) + 4);
  const make = new Function('questionKey', `let tgtTabSeq, combatTab, pinned = null, attackFocus; const seats = ['You', 'Player 2', 'Player 3'].map(name => ({ name })), opponentsInOrder = () => seats, $ = () => ({ dataset: { name: 'Player 2' } }), oppPanel = () => null, oppTab = oppPanel, choosesFor = oppPanel;
    const attackerOnMe = () => null, render = () => {}, decide = { render }, arrows = { follow: render };
    const ctx = { state: { turn: 3 }, me: 'You', phone: { active: true }, player: () => ({}) };\n${cut}\n${finger}\nreturn { chip(d) { ctx.decision = d; ctx.peekBoard('Player 3'); }, swipe(d) { ctx.decision = d; swipeOpp(1); if (peek?.name !== 'Player 3' || pinned) throw new Error('the swipe did not show Player 3'); }, next(d) { peekEnds(d); ctx.decision = d; return ctx.peeking(); } };`);
  const go = (how, first, next) => { const t = make(questionKey); t[how](first); return next.map(d => t.next(d)); };
  // a chip held and a swipe do the same
  const same = [], after = (first, ...next) => { const x = go('swipe', first, next); same.push(JSON.stringify(go('chip', first, next)) === JSON.stringify(x)); return x; };
  const atk = (who, x) => ({ kind: 'attack', attacksFor: who, prompt: 'Declare attackers', ...x }), bolt = { source: { id: 7, name: 'Lightning Bolt' } }, main = { kind: 'priority' };
  eq('"You attack for Player 2", then "for Player 4": the board follows the game again', after(atk('Player 2'), atk('Player 4')), [false]);
  eq('your own attack, then "for Player 4"', after(atk(), atk('Player 4')), [false]);
  eq('the same attack asked again (refused)', after(atk('Player 2'), atk('Player 2', { prompt: 'Last try was invalid: no' })), [true]);
  eq('one spell: its next target, then its lands', after({ kind: 'target', ...bolt }, { kind: 'target', ...bolt }, { kind: 'payMana', ...bolt }, { kind: 'payMana', ...bolt }), [true, true, true]);
  eq("another spell's target", after({ kind: 'target', ...bolt }, { kind: 'target', source: { id: 8 } }), [false]);
  eq('one choice without a card, counting down', after({ kind: 'select', prompt: 'Select 2 cards' }, { kind: 'select', prompt: 'Select 1 cards' }), [true]);
  eq('then something else', after({ kind: 'select', prompt: 'Select 2 cards' }, { kind: 'select', prompt: 'Choose a player' }), [false]);
  eq('swiped in your main phase: stays there, goes with the next question', after(main, main, atk()), [true, false]);
  eq('swiped during a question: goes when it is over', after(atk('Player 2'), main), [false]);
  eq('a new turn', after(main, { ...main, state: { turn: 4 } }), [false]);
  eq('a chip held does the same as a swipe, every time', [same.length, same.every(Boolean)], [10, true]);
};

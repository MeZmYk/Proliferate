// SG-1: a concession belongs to the game it was pressed in: a subgame (Shahrazad) or the main one (cut out of table.js).  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, root, page: load }) => {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r\n/g, '\n');
  const cut = (from, to) => { const a = src.indexOf(from), b = src.indexOf(to, a); if (a < 0 || b < 0) throw new Error('not found in table.js: ' + from); return src.slice(a, b + to.length); };
  const fn = name => cut(`  function ${name}(`, '\n  }\n');
  const over = cut("      case 'subgameOver': {", '\n      }\n');
  const board = cut('    ctx.prevState = ctx.state; ctx.state = s;', '\n    // turned face down on your side').split('\n').slice(0, -1).join('\n') + '\n';
  const page = (o = {}) => new Function('o', `
    const sent = [], said = [], ctx = { state: { turn: 5, subgame: o.sub }, me: 'You' }, root = { querySelector: () => null }, sessionStorage = { removeItem() {} };
    let conceded = o.conceded || false, outShown = !!conceded, outTurn = conceded ? 3 : 0, awayBase = null, seatToken = 't', veiled;
    let concedeLater = o.later ? { token: 't', at: 0, seq: 7, turn: 5, hand: '' } : null;
    const toast = t => said.push(t), send = m => sent.push(m), updateOut = () => {}, veil = () => {}, outKey = () => 'k', handKey = () => '', addLog = () => {}, pushFeed = () => {}, checkGame = () => {};
    ${fn('inAgain')} ${fn('dropConcede')} ${fn('lateConcede')}
    return { sent, said, get out() { return !!conceded; }, get waits() { return !!concedeLater; },
      message(m) { switch (m.type) { ${over} } },
      question(m) { const s = m.state; ${board} return !!concedeLater && lateConcede(m); } };`)(o);
  const q = (sub, seq = 9) => ({ seq, state: { turn: 6, subgame: sub } });
  { const p = page({ sub: 12, later: true }); eq('conceded offline in the subgame, it ended meanwhile, no message: the main game is not conceded', [p.question(q()), p.sent.length, p.waits, p.said.length], [false, 0, false, 1]); }
  { const p = page({ sub: 12, later: true }); p.message({ type: 'subgameOver', text: 'over' }); eq('... with the message: neither', [p.waits, p.question(q()), p.sent.length], [false, false, 0]); }
  { const p = page({ sub: 12, later: true }); p.question(q(12)); eq('back while the subgame goes on: it counts there', [p.sent.length, p.sent[0]?.concede], [1, true]); }
  { const p = page({ later: true }); p.question(q()); eq('the main game, no subgame: as before', [p.sent.length, p.sent[0]?.concede], [1, true]); }
  { const p = page({ later: true }); p.question(q(12)); eq('conceded offline in the main game, a subgame began: nothing is conceded', [p.sent.length, p.waits], [0, false]); }
  { const p = page({ sub: 12, later: true }); p.question(q(13)); eq('another subgame: nothing is conceded', [p.sent.length, p.waits], [0, false]); }
  { const p = page({ sub: 12, conceded: true }); p.question(q()); eq('out of the subgame, the message was missed: in again', p.out, false); }
  { const p = page({ conceded: true }); p.question(q()); eq('out of the main game: stays out', p.out, true); }

  // "While you were away" and the notes about you: one game's board is never compared with the other's
  const U = await load('table/util.js'), part = (from, to) => cut(from, to).slice(0, -to.length);
  const notes = first => {
    const box = { hidden: true, dataset: {}, classList: { add() {}, remove() {}, contains: () => false }, querySelector: () => ({}) };
    const T = new Function('U', 'box', 'first', `
      const { esc, sameCard, seenHidden, veil, nameOrBack } = U, ctx = { state: first, prevState: null, me: 'You', player: n => ctx.state.players.find(p => p.name === n) }, feed = [], hits = [], $ = () => box, icon = () => '';
      const capFirst = t => t[0].toUpperCase() + t.slice(1), root = box, phasedOut = () => false, reasonText = r => r, inAgain = () => {}, addLog = () => {}, toast = () => {}, renderFeed = () => {}, updateDock = () => {}, say = () => {}, refocus = () => {}, toggleFeed = () => {}, setTimeout = () => 0, clearTimeout = () => {};
      let feedN = 0, feedUnread = 0, endTurnRun = null, lifeTurn, awayBase = null; const veiled = new Set();
      ${part('  ctx.onReply = (d, msg, user) => {', '\n  let lifeTurn')}
      ${part('  function pushFeed(', '\n  // R9: "What happened"')}
      ${part('  function trackLosses() {', '\n  /**')}
      ${part('  const listNames =', '\n  function awayReport')}
      ${part('  function awayReport() {', '\n  /** Server "notice"')}
      return { feed, box, answer() { ctx.onReply({}, null, true); if (awayBase) awayBase.at -= 60000; }, board(s) { ${board} trackLosses(); }, report: awayReport };`)(U, box, first);
    return { answer: T.answer, board: T.board, ask(s) { T.board(s); box.innerHTML = ''; T.report(); return box.innerHTML.replace(/<[^>]+>/g, ' '); }, get feed() { return T.feed.map(f => f.text); } };
  };
  const card = (id, name) => ({ id, name }), at = (turn, sub, life, hand, ...bf) => ({ turn, subgame: sub, activePlayer: 'Rival', players: [{ name: 'You', life, handSize: hand, battlefield: bf }, { name: 'Rival', life, handSize: 7, battlefield: [] }] });
  const main = () => at(5, undefined, 40, 2, card(1, 'Plains'), card(2, 'Plains'), card(3, 'Grizzly Bears')), sub = n => at(1, n, n === 13 ? 10 : 20, 7);
  { const n = notes(main()); n.answer(); eq('a subgame begins: nothing is lost', [n.ask(sub(12)), n.feed], ['', []]); }
  { const n = notes(sub(12)); n.answer(); eq('it ends: nothing is gained or lost', [n.ask(main()), n.feed], ['', []]); }
  { const n = notes(sub(12)); n.answer(); eq('a subgame in the subgame', [n.ask(sub(13)), n.feed], ['', []]); }
  { const n = notes(main()); n.answer(); n.board(sub(12)); n.board(main()); eq('begun and over while others played', [n.ask(main()), n.feed], ['', []]); }
  { const n = notes(sub(12)); n.answer(); n.board(main()); eq('back with the board first, then the question (a reconnect)', [n.ask(main()), n.feed], ['', []]); }
  for (const g of [undefined, 12]) {
    const n = notes(at(5, g, 40, 2, card(1, 'Plains'), card(2, 'Plains'), card(3, 'Grizzly Bears'))); n.answer();
    const t = n.ask(at(6, g, 33, 2));
    eq(`inside one game (${g ? 'a subgame' : 'the main one'}) you are still told`, [/While you were away/.test(t), /You lost 3 permanents/.test(t), /40 → 33/.test(t), n.feed.length], [true, true, true, 5]);   // three permanents, your life, the rival's life
  }
  { const n = notes(sub(12)); n.answer(); n.ask(main()); n.answer(); const t = n.ask(at(6, undefined, 40, 2, card(1, 'Plains'))); eq('and in the main game again after it', [/Gone: .*Bears/.test(t), n.feed.length], [true, 2]); }
};

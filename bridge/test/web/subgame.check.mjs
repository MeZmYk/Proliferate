// SG-1: a concession belongs to the game it was pressed in: a subgame (Shahrazad) or the main one (cut out of table.js).  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, root }) => {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r\n/g, '\n');
  const cut = (from, to) => { const a = src.indexOf(from), b = src.indexOf(to, a); if (a < 0 || b < 0) throw new Error('not found in table.js: ' + from); return src.slice(a, b + to.length); };
  const fn = name => cut(`  function ${name}(`, '\n  }\n');
  const over = cut("      case 'subgameOver': {", '\n      }\n');
  const board = cut('    ctx.prevState = ctx.state; ctx.state = s;', 'inAgain();');
  const page = (o = {}) => new Function('o', `
    const sent = [], said = [], ctx = { state: { turn: 5, subgame: o.sub }, me: 'You' }, root = { querySelector: () => null }, sessionStorage = { removeItem() {} };
    let conceded = o.conceded || false, outShown = !!conceded, outTurn = conceded ? 3 : 0, seatToken = 't', veiled;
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
};

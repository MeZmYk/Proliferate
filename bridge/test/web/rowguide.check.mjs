// phone: the card a question asks for lies out of sight in a long row (table/rowguide.js)
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, page, root }) => {
  const { sideOf, createRowGuide } = await page('table/rowguide.js');
  const box = { left: 0, right: 390 };
  eq('in sight, half behind the arrow, gone', [{ left: 60, right: 120 }, { left: 350, right: 410 }, { left: 420, right: 480 }, { left: -70, right: -10 }].map(c => sideOf(c, box)), [0, 0, 1, -1]);
  // a row of ten cards, 50 px apart, in a window of 390; lit = which of them can be chosen
  const table = (lit, o = {}) => {
    const w = { timers: [], stuck: 0, moves: 0, d: null, cls: new Set() };
    const row = { scrollLeft: 0, clientWidth: 390, scrollWidth: 520, matches: () => true, getBoundingClientRect: () => ({ left: 0, right: 390, width: 390 }), scrollTo(x) { if (x.behavior === 'instant') { w.stopped = (w.stopped || 0) + 1; return; } w.moves++; w.how = x.behavior; if (w.stuck > 0) { w.stuck--; this.scrollLeft += 7; return; } this.scrollLeft = Math.min(130, x.left); },
      classList: { toggle: (c, on) => { w.cls[on ? 'add' : 'delete'](c); } } };
    const card = i => ({ classList: { contains: c => c === 'tw-choosable' }, closest: () => row, getBoundingClientRect: () => { const left = 10 + i * 50 - row.scrollLeft; return { left, right: left + 60, width: 60 }; } });
    const chip = { classList: { contains: c => c === 'tw-targetable' }, closest: () => null, getBoundingClientRect: () => ({ left: 0, right: 40, width: 40 }) }, hidden = { closest: () => row, getBoundingClientRect: () => ({ left: 0, right: 0, width: 0 }) };
    w.lit = lit;
    const root = { addEventListener: (n, f) => { w[n] = () => f({ target: { ...row, closest: () => row } }); if (n === 'scroll') w.scrolled = () => f({ target: row }); }, querySelectorAll: s => /rscroll/.test(s) ? [row] : [...w.lit.map(card), ...(o.chip ? [chip] : []), ...(o.hidden ? [hidden] : [])] };
    const g = createRowGuide(root, { active: () => !o.desktop, decision: () => w.d, later: f => f(), wait: f => { w.timers.push(f); }, calm: () => true });
    let seq = 1; w.ask = (d = {}) => { w.d = { kind: 'payMana', seq: seq++, ...d }; g.asked(w.d); }; w.again = () => { g.asked(w.d); g.draw(); }; w.fitted = () => g.fitted?.(); w.row = row; w.time = () => { for (let i = 0; i < 40 && w.timers.length; i++) w.timers.shift()(); }; w.shown = () => [...w.cls].sort().join(); return w;
  };
  { const w = table([9]); w.ask(); eq('the only card that pays is last: scrolled to it once', [w.moves, w.row.scrollLeft > 100, w.shown()], [1, true, '']);
    w.row.scrollLeft = 0; w.scrolled(); w.again(); w.again(); eq('you scroll back, the board is drawn again: it stays, the arrow glows', [w.moves, w.row.scrollLeft, w.shown()], [1, 0, 'tw-lit-r']);
    w.ask(); eq('the next question looks again', w.moves, 2); }
  { const w = table([2, 9]); w.ask(); eq('one is in sight: nothing moves, the arrow glows for the other', [w.moves, w.shown()], [0, 'tw-lit-r']); }
  { const w = table([0]); w.row.scrollLeft = 130; w.ask(); eq('the same on the left', [w.moves, w.row.scrollLeft], [1, 0]); }
  { const w = table([0, 9]); w.row.scrollLeft = 65; w.ask(); eq('one behind each end: the first', [w.moves, w.row.scrollLeft, w.shown()], [1, 0, 'tw-lit-r']); }
  { const w = table([9], { chip: true }); w.ask(); eq('a player can be chosen and is in sight: nothing moves', w.moves, 0); }
  for (const kind of ['block', 'attack']) { const w = table([9], { chip: true }); w.ask({ kind }); eq(`${kind}: an attacker or a player in sight, your only creature is not: scrolled to it`, w.moves, 1); }
  { const o = { desktop: true }, w = table([9], o); w.ask(); w.fitted(); const before = w.moves; o.desktop = false; w.fitted(); w.fitted(); eq('loaded in the middle of a payment, the phone view comes after the question: scrolled once', [before, w.moves], [0, 1]);
    w.row.scrollLeft = 0; w.scrolled(); w.fitted(); eq('... and you scroll back: it stays', [w.moves, w.shown()], [1, 'tw-lit-r']); }
  { const w = table([2]); w.ask(); w.lit = [9]; w.fitted(); eq('the rows get their size after the question, and nothing is in sight any more: scrolled', w.moves, 1); }
  { const o = { desktop: true }, w = table([9], o); w.ask(); o.desktop = false; w.touchmove?.(); w.fitted(); eq('you moved a row yourself before that: it stays', w.moves, 0); }
  { const w = table([9]); w.ask(); w.fitted(); w.fitted(); eq('laid out again without a change: nothing', w.moves, 1);
    w.row.scrollLeft = 0; w.row.clientWidth = 700; w.fitted(); w.fitted(); eq('the phone is turned, the card is out of sight again: scrolled again, once', [w.moves, w.row.scrollLeft > 100], [2, true]);
    w.row.clientWidth = 390; w.fitted(); eq('turned back, still in sight: nothing', w.moves, 2);
    w.touchmove(); w.row.scrollLeft = 0; w.row.clientWidth = 700; w.fitted(); eq('you swiped, then turned: left alone', [w.moves, w.row.scrollLeft], [2, 0]);
    w.ask(); eq('... until the next question', w.moves, 3); }
  { const w = table([9]); w.ask(); w.pointerdown?.(); w.pointerdown?.(); eq('a finger on the row stops our own scroll, once', w.stopped, 1); }
  { const w = table([9]); w.stuck = 1; w.ask(); w.fitted(); const before = w.row.scrollLeft; w.time(); eq('our scroll is cut off without a word, the rows look the same: ordered again, once', [before, w.moves, w.row.scrollLeft > 100, w.timers.length], [7, 2, true, 0]); }
  { const w = table([9]); w.stuck = 1; w.ask(); w.row.clientWidth = 391; w.fitted(); w.time(); eq('... laid out anew while it is on its way: the same', [w.moves, w.row.scrollLeft > 100], [2, true]); }
  { const w = table([9]); w.stuck = 99; w.ask(); w.time(); eq('... again and again: three tries, the last without gliding, then it stays', [w.moves, w.how, w.timers.length], [3, 'auto', 0]); }
  { const w = table([9]); w.stuck = 1; w.ask(); w.touchmove?.(); w.time(); eq('... and a finger moves the row meanwhile: the finger wins', w.moves, 1); }
  { const w = table([9]); w.stuck = 1; w.ask(); w.pointerdown?.(); w.time(); eq('... or rests on it', w.moves, 1); }
  { const w = table([9]); w.ask(); w.time(); w.time(); eq('it arrived: nothing more', [w.moves, w.timers.length], [1, 0]); }
  { const w = table([2]); w.ask(); w.pointerdown?.(); eq('... and nothing when we did not scroll', w.stopped, undefined); }
  { const w = table([], { hidden: true }); w.ask(); eq('only on a board that is not shown: nothing moves', [w.moves, w.shown()], [0, '']); }
  { const w = table([9]); w.ask({ kind: 'priority' }); eq('your main phase asks for no card', w.moves, 0); }
  { const w = table([9], { desktop: true }); w.ask(); eq('not on a computer', w.moves, 0); }
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8');
  eq('table.js asks it at every question and every board', [/decide\.render\(\);[^\n]*rowGuide\.asked\(m\)/.test(src), /rowGuide\.draw\(\)/.test(src), (src.match(/rowGuide\.fitted\(\)/g) || []).length], [true, true, 4]);
};

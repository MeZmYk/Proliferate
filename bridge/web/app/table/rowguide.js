// Phone: a row of cards that scrolls sideways (table.js layout: class tw-p2-rscroll), and the cards a question lets you
// choose.  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// 0.3.3 (J-36): the only card that could pay lay at the end of a long row, out of sight: "Tap what pays for it", and nothing
// on the screen glowed.

const ROW = '.tw-row.tw-p2-rscroll', PICK = '.tw-choosable, .tw-targetable';
const EDGE = 18;    // the arrow at a row's end
const STRIP = 44;   // what shows of a card under the next one (table.js layout)

/** Where a card is in its row's window: 0 = in sight, -1 = behind the left end, 1 = behind the right end. c, row = {left, right}. */
export function sideOf(c, row) {
  const strip = Math.min(STRIP, c.right - c.left), a = row.left + EDGE, b = row.right - EDGE;
  if (Math.min(c.left + strip, b) - Math.max(c.left, a) >= strip / 2) return 0;
  return c.left + strip / 2 < (a + b) / 2 ? -1 : 1;
}

/** asked(d): a question came up; draw(): the board was drawn again; fitted(): the rows were laid out anew. later = runs something once the page is laid out, wait = a timer. */
export function createRowGuide(root, { active, decision, onMove = () => {}, signal, later = f => requestAnimationFrame(f), wait = (f, ms) => setTimeout(f, ms), calm = () => false }) {
  /** The cards and players the question lets you choose: {e, row, side}; what is not drawn (another player's board) is left out. */
  const picks = () => [...root.querySelectorAll(PICK)].flatMap(e => {
    const r = e.getBoundingClientRect();
    if (!(r.width > 0)) return [];
    const row = e.closest(ROW);
    return [{ e, r, row, side: row ? sideOf(r, row.getBoundingClientRect()) : 0 }];
  });
  let queued = false;
  function mark() {
    const rows = [...root.querySelectorAll(ROW)];
    if (!rows.length) return;
    const p = picks();
    for (const row of rows) {
      row.classList.toggle('tw-lit-l', p.some(x => x.row === row && x.side < 0));
      row.classList.toggle('tw-lit-r', p.some(x => x.row === row && x.side > 0));
    }
  }
  function draw() {
    if (queued || !active()) return;
    queued = true;
    later(() => { queued = false; if (active()) mark(); });
  }
  // the question a row was scrolled for, and who did it last. The player: it stays as it is. We: again only when the rows were laid
  // out anew (the phone was turned) and nothing you can choose is in sight any more
  let done = null, mine = null, fit = '', running = null;
  const layout = () => [...root.querySelectorAll(ROW)].map(r => r.clientWidth + '/' + r.scrollWidth).join();
  // the first card you can choose, when none is in sight: {row, left}. An attack or a block starts with your creature: a player or
  // an attacker in sight is not enough
  function away(d) {
    const p = picks().filter(x => !/^(attack|block)$/.test(d.kind) || x.e.classList.contains('tw-choosable'));
    if (!p.length || p.some(x => !x.side)) return null;
    const { row, r } = p[0], w = row.getBoundingClientRect();
    return { row, left: Math.max(0, row.scrollLeft + r.left - w.left - (w.right - w.left - Math.min(STRIP, r.width)) / 2) };
  }
  let turn = 0;   // the newest scroll of ours: only that one is followed
  function move(d, to, tries) {
    done = d.seq; mine = true; running = to;
    to.row.scrollTo({ left: to.left, behavior: calm() || tries > 1 ? 'auto' : 'smooth' });
    onMove();
    // where it really ends: a browser gives up a smooth scroll without a word when the row is laid out again under it
    const my = ++turn; let last = null;
    const look = () => {
      if (my !== turn || decision() !== d || !mine || !active()) return;
      if (to.row.scrollLeft !== last) { last = to.row.scrollLeft; wait(look, 120); return; }   // still on its way
      running = null;
      const again = tries < 2 && away(d);
      if (again) move(d, again, tries + 1); else mark();
    };
    wait(look, 120);
  }
  function asked(d) {
    if (!active() || !d || d.kind === 'priority') return;
    later(() => {
      if (decision() !== d || !active()) return;
      const now = layout();
      if (done === d.seq && (!mine || now === fit)) return;
      fit = now;
      const to = away(d);
      if (to) move(d, to, 0);
      mark();
    });
  }
  // a page loaded in the middle of a question: it came before the phone view, or before the rows had their size
  const fitted = () => { if (active()) { asked(decision()); draw(); } };
  const on = (n, f) => root.addEventListener(n, e => { const row = active() && e.target.closest?.(ROW); if (row) f(row); }, { capture: true, passive: true, signal });
  for (const n of ['touchmove', 'wheel']) on(n, () => { const d = decision(); if (d) { done = d.seq; mine = false; turn++; } });
  on('pointerdown', row => { if (running?.row === row) row.scrollTo({ left: row.scrollLeft, behavior: 'instant' }); running = null; turn++; });   // our scroll never runs against the finger
  root.addEventListener('scroll', e => { if (e.target.matches?.(ROW)) draw(); }, { capture: true, passive: true, signal });
  return { asked, draw, fitted };
}

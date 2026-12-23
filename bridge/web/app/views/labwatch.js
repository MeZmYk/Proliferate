// Proliferate: Deck Lab "Test vs AI": the small "Watch a game" button (R18 watch). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Starts ONE live game in which Forge's AI plays the deck being tested against the same opponents as the test (1-3,
// chosen precons or random ones), and opens the table to watch it from behind the AI's seat (table/watch.js). The test
// form itself (views/labtest.js) is untouched: this only reads its deck and opponent choices.
import { startGame } from '../common/game.js';
import { rivalNames } from '../common/store.js';   // the same rival names as Play setup


/** 2026-12-18 owner: what to say when the list has no commander in a Commander-style format (null otherwise). */
export function noCommanderText(r, format) {
  if (format === 'constructed' || !r || !(r.problems || []).some(p => /^no commander/i.test(String(p)))) return null;
  return 'No commander chosen: a Commander game needs one. Pick it in the Commander box under the list (or mark it *CMDR*), then try again.';
}

/**
 * btn = the button; ctx = renderTest's ctx ({editor, name(), format(), deck?}); opts = () => {oppCount, opps[], strongAi}.
 * err = where a problem is written.
 */
export function bindWatchButton(btn, ctx, opts, err, going = { on: false }) {
  if (!btn) return;
  // going.on: from the click to the end (the button itself goes off only once the list is checked); shared with "Run test"
  btn.onclick = async () => {
    if (going.on || btn.disabled) return;
    going.on = true;
    try { await watch(); } finally { going.on = false; }
  };
  async function watch() {
    err.textContent = '';
    const ed = ctx.editor;
    const picked = ctx.deck && ctx.deck.spec !== 'lab' ? ctx.deck.spec : null;
    if (!picked) {
      if (!ed || !ed.text().trim()) { err.textContent = 'Paste a deck list first.'; return; }
      const r = ed.ok() ? ed.result : await ed.check();
      if (!r || !r.ok) { err.textContent = ed.whyNot(noCommanderText(r, ctx.format()) || 'Fix the problems in the list first (left side).'); if (r) ed.focus(); return; }
    }
    const o = opts();
    const n = Math.min(3, o.oppCount || (ctx.format() === 'commander' ? 3 : 1));
    const body = {
      format: ctx.format(), watch: true, strongAi: !!o.strongAi,
      you: { name: 'Your AI', deck: picked || ed.payload(ctx.name()) },
      opponents: Array.from({ length: n }, (_, i) => ({ name: rivalNames()[i], deck: (o.opps || [])[i] || 'random' })),
    };
    if (o.houseRules) body.houseRules = true;   // 2026-12-17: Test vs AI's "House rules: allow banned cards" switch
    const label = btn.innerHTML;
    btn.disabled = true;
    btn.textContent = 'Starting…';
    try {
      // 2026-12-18 final QA (minor 3): the Lab's address is plain #/lab on every tab, so Back opened Overview: name Test vs AI
      const back = location.hash && location.hash !== '#/lab' ? location.hash : '#/lab?tab=test';
      try { sessionStorage.setItem('stackwise.watchBack', back); } catch { /* blocked */ }
      await startGame(body);
    } catch (e) {
      err.textContent = e.message;
    } finally {
      btn.disabled = false;
      btn.innerHTML = label;
    }
  }
}

// Proliferate: Deck Lab "Test vs AI": the small "Watch a game" button (R18 watch). GPL-3.0-or-later.
// Starts ONE live game in which Forge's AI plays the deck being tested against the same opponents as the test (1-3,
// chosen precons or random ones), and opens the table to watch it from behind the AI's seat (table/watch.js). The test
// form itself (views/labtest.js) is untouched: this only reads its deck and opponent choices.
import { startGame } from '../common/game.js';

const AI_NAMES = ['Ashling', 'Brannoc', 'Corvina'];   // the same rival names as Play setup

/**
 * btn = the button; ctx = renderTest's ctx ({editor, name(), format(), deck?}); opts = () => {oppCount, opps[], strongAi}.
 * err = where a problem is written.
 */
export function bindWatchButton(btn, ctx, opts, err) {
  if (!btn) return;
  btn.onclick = async () => {
    if (btn.disabled) return;
    err.textContent = '';
    const ed = ctx.editor;
    const picked = ctx.deck && ctx.deck.spec !== 'lab' ? ctx.deck.spec : null;
    if (!picked) {
      if (!ed || !ed.text().trim()) { err.textContent = 'Paste a deck list first.'; return; }
      const r = ed.ok() ? ed.result : await ed.check();
      if (!r || !r.ok) { err.textContent = 'Fix the problems in the list first (left side).'; ed.focus(); return; }
    }
    const o = opts();
    const n = Math.min(3, o.oppCount || (ctx.format() === 'commander' ? 3 : 1));
    const body = {
      format: ctx.format(), watch: true, strongAi: !!o.strongAi,
      you: { name: 'Your AI', deck: picked || ed.payload(ctx.name()) },
      opponents: Array.from({ length: n }, (_, i) => ({ name: AI_NAMES[i], deck: (o.opps || [])[i] || 'random' })),
    };
    const label = btn.innerHTML;
    btn.disabled = true;
    btn.textContent = 'Starting…';
    try {
      try { sessionStorage.setItem('stackwise.watchBack', location.hash || '#/lab'); } catch { /* blocked */ }
      await startGame(body);
    } catch (e) {
      err.textContent = e.message;
    } finally {
      btn.disabled = false;
      btn.innerHTML = label;
    }
  };
}

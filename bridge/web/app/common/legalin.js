// Proliferate: "Deck rules" for Constructed decks (fb-0024): any cards, or a check for Standard, Pioneer, Modern, Pauper or
// Legacy (server: LegalIn.java). One choice for Play setup and the Deck Lab. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { loadLegalIn, saveLegalIn } from './store.js';

const RULES = [['', 'Any cards'], ['standard', 'Standard'], ['pioneer', 'Pioneer'], ['modern', 'Modern'], ['pauper', 'Pauper'], ['legacy', 'Legacy']];

/** The rules a deck is checked for: 'modern'..., '' = any cards, and always '' outside Constructed. */
export const legalInFor = format => { const v = format === 'constructed' ? loadLegalIn() : ''; return RULES.some(([id]) => id === v) ? v : ''; };
export const legalInName = format => { const v = legalInFor(format); return v && RULES.find(([id]) => id === v)[1]; };
/** The extra field of /api/check. */
export const legalInBody = format => { const v = legalInFor(format); return v ? { legalIn: v } : {}; };

/** The choice, shown for Constructed only. onChange() after a pick; returns draw(), to call when the format changes. */
export function mountLegalIn(box, format, onChange) {
  box.className = 'legal-in';
  box.innerHTML = `<label class="opt-label">Deck rules <select>${RULES.map(([id, name]) => `<option value="${id}">${name}</option>`).join('')}</select></label>
    <span class="small dim"></span>`;
  const sel = box.querySelector('select');
  const draw = () => {
    box.hidden = format() !== 'constructed';
    sel.value = legalInFor('constructed');
    box.querySelector('span').textContent = sel.value ? `Checks the cards, banned list, copies, deck size and sideboard for ${legalInName('constructed')}.` : '';
  };
  sel.onchange = () => { saveLegalIn(sel.value); draw(); onChange(); };
  draw();
  return draw;
}

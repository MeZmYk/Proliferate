// The groups of the Lab's Cards tab (views/labcards.js; fb-0136), apart from the page so they can be tested.
import { primaryType } from './cards.js';

const ORDER = ['Creature', 'Planeswalker', 'Battle', 'Instant', 'Sorcery', 'Artifact', 'Enchantment', 'Land', 'Other'];
const NAMES = { Sorcery: 'Sorceries', Other: 'Other cards' };

/**
 * The deck's cards in groups: [{ title, count, cards: [{ name, count, card }] }]. lines, commanders: from /api/check;
 * find(name): the card's details, or nothing while they are unknown. Every readable line is in exactly one group.
 */
export function groupCards(lines, commanders, find) {
  const lead = new Set(commanders || []), groups = new Map();
  for (const l of lines || []) {
    if (!l.ok || !l.name) continue;
    const c = find(l.name), card = c && c.found ? c : null;
    const type = card ? primaryType(card) : 'Other';
    const at = l.section === 'sideboard' ? 'side' : lead.has(l.name) ? 'lead' : ORDER.includes(type) ? type : 'Other';
    if (!groups.has(at)) groups.set(at, new Map());
    const g = groups.get(at), old = g.get(l.name);
    if (old) old.count += l.count || 1; else g.set(l.name, { name: l.name, count: l.count || 1, card });
  }
  const title = at => at === 'lead' ? (groups.get(at).size > 1 ? 'Commanders' : 'Commander') : at === 'side' ? 'Sideboard and companion' : NAMES[at] || at + 's';
  return ['lead', ...ORDER, 'side'].filter(at => groups.has(at)).map(at => {
    const cards = [...groups.get(at).values()].sort((a, b) => ((a.card && a.card.manaValue) || 0) - ((b.card && b.card.manaValue) || 0) || a.name.localeCompare(b.name));
    return { title: title(at), count: cards.reduce((n, c) => n + c.count, 0), cards };
  });
}

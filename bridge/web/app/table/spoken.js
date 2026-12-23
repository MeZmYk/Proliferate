// fb-0160: what a card says to a screen reader. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// The cards are pictures: the name is the element's aria-label, everything else a sighted player reads off the card is this text
// (aria-description). Only what the server sent about this very card is used, never anything looked up by name.

const COLOURS = { W: 'white', U: 'blue', B: 'black', R: 'red', G: 'green', C: 'colorless' };
const OTHER = { T: 'tap', Q: 'untap', E: 'energy', CHAOS: 'chaos', PW: 'planeswalker symbol', TK: 'ticket' };

/** One mana symbol without its brackets: "G" green, "2" 2 generic, "W/U" white or blue, "G/P" green or 2 life; null = not mana. */
function manaWord(s) {
  if (COLOURS[s]) return COLOURS[s];
  if (/^\d+$/.test(s)) return `${s} generic`;
  if (/^[XYZ]$/.test(s)) return s;
  if (s === 'S') return 'snow';
  if (s.includes('/')) return s.split('/').map(p => p === 'P' ? '2 life' : manaWord(p) || p).join(' or ');
  return null;
}

const COLOUR_WORDS = new Set(Object.values(COLOURS));
function symbols(row) {
  const out = [];
  for (const raw of String(row || '').toUpperCase().match(/\{[^}]+\}/g) || []) {
    const s = raw.slice(1, -1), mana = manaWord(s), w = mana ?? OTHER[s] ?? s.toLowerCase(), last = out[out.length - 1];
    if (last && last.w === w && !/^\d+$/.test(s)) last.n++;
    else out.push({ w, n: 1, mana: mana != null });
  }
  return out;
}
const said = list => list.map(x => x.n > 1 || COLOUR_WORDS.has(x.w) ? `${x.n} ${x.w}` : x.w).join(', ');
/** A row of symbols in words: "{2}{G}{G}" is "2 generic, 2 green", "{T}" is "tap". */
export const symbolWords = row => said(symbols(row));

/** Rules text with its symbols in words. */
export const textWords = t => String(t || '').replace(/(?:\{[^}]+\})+/g, m => { const l = symbols(m); return said(l) + (l[l.length - 1].mana ? ' mana' : ''); }).replace(/\s*\n+\s*/g, ' ').trim();

const counterName = k => k.replace(/^P1P1$/, '+1/+1').replace(/^M1M1$/, '-1/-1').toLowerCase();
const sentence = s => /[.!?]$/.test(s) ? s : s + '.';

/**
 * The whole text. lines = the marks on the card in words (cards.js chosenLines). A card the player can't see says nothing but
 * that; a face-down one only what everybody sees on the table, even when its owner may look at it.
 */
export function cardWords(c, lines = []) {
  if (!c || !c.name && !c.faceDown || /^\(hidden( card)?\)$/i.test(c.name || '') && !c.faceDown) return '';
  const down = !!c.faceDown, out = [], creature = (c.types || []).includes('Creature');
  if (down) out.push('Face down');
  else {
    const type = [...(c.supertypes || []), ...(c.types || [])].join(' ') + (c.subtypes?.length ? ', ' + c.subtypes.join(' ') : '');
    if (type.trim()) out.push((c.token ? 'Token, ' : '') + type);
  }
  if (c.commander && !down) out.push('Commander');
  const pt = c.power != null && creature ? [c.power, c.toughness] : !down && c.pt ? String(c.pt).split('/') : null;
  if (pt) out.push(`Power ${pt[0]}, toughness ${pt[1]}`);
  if (c.loyalty != null) out.push(`Loyalty ${c.loyalty}`);
  if (c.tapped) out.push('Tapped');
  if (c.summoningSick && creature) out.push('Summoning sick');
  if (c.damage) out.push(`${c.damage} damage marked`);
  for (const [k, v] of Object.entries(c.counters || {})) if (v && !(c.loyalty != null && /^loyalty$/i.test(k))) out.push(`${v} ${counterName(k)} counter${v === 1 ? '' : 's'}`);
  if (c.attachments?.length) out.push(`Attached to it: ${c.attachments.map(a => a.name).join(', ')}`);
  if (!down) {
    out.push(...lines.map(l => l.full));
    if (c.manaCost) out.push(`Costs ${symbolWords(c.manaCost) || c.manaCost}`);
    if (c.text) out.push(textWords(c.text));
    if (c.lostAbilities) out.push('It lost its printed abilities');
    const o = c.otherFace;
    if (o?.name) out.push(`Other side: ${o.name}${o.type ? `, ${o.type}` : ''}${o.power != null ? `, power ${o.power}, toughness ${o.toughness}` : ''}`, ...o.text ? [textWords(o.text)] : []);
  }
  return out.map(sentence).join(' ');
}

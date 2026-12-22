// Proliferate R10 formats: format list and the variant options (Planechase, Archenemy, Team battle) for Play setup and
// the Deck Lab. The server's GET /api/formats (bridge Formats.java) lists what this Forge offers. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { get } from '../common/api.js';
import { esc } from '../common/ui.js';

/** Deck formats: id, button label, starting life (1v1 / multiplayer), cards per deck (with the commander). */
export const FORMATS = [
  { id: 'commander', label: 'Commander', life: [40, 40], cards: 100 },
  { id: 'constructed', label: 'Constructed', life: [20, 20], cards: 60 },
  { id: 'brawl', label: 'Brawl', long: 'Standard Brawl', life: [25, 30], cards: 60 },
  { id: 'brawl100', label: 'Brawl 100', long: 'Brawl (100 cards)', life: [25, 30], cards: 100 },
  { id: 'oathbreaker', label: 'Oathbreaker', life: [20, 20], cards: 60 },
];
export const FORMAT_IDS = FORMATS.map(f => f.id);
export const VARIANTS = [
  { id: '', label: 'None' },
  { id: 'planechase', label: 'Planechase' },
  { id: 'archenemy', label: 'Archenemy' },
  { id: 'team', label: 'Team battle' },
];

export const formatOf = id => FORMATS.find(f => f.id === id) || FORMATS[0];
export const formatName = id => formatOf(id).long || formatOf(id).label;
/** Decks with a commander section (Commander, Brawl, Oathbreaker). */
export const hasCommander = id => id !== 'constructed';
/**
 * 2026-12-18 final QA (P-1): a deck checked as Commander (/api/check) that is plainly another format's deck: about 60
 * cards with a commander. 'oathbreaker' when its two "commanders" are no legal pair (a planeswalker and its signature
 * spell: "has an illegal commander"), else 'brawl'. null for anything else (a normal 100-card Commander deck).
 */
export function likelyFormat(r) {
  if (!r || !r.ok) return null;
  const cmds = (r.commanders || []).filter(Boolean);
  if (!cmds.length) return null;
  const size = typeof r.mainCards === 'number' ? r.mainCards + cmds.length : r.cards;
  if (!(size >= 55 && size <= 64)) return null;   // 0.3.3 (formats audit #5): a 7-card Commander deck is unfinished, not Brawl
  const illegal = /illegal commander/i.test(String(r.legality || '')) || (r.issues || []).some(i => /illegal commander/i.test(String(i && i.text || '')));
  return illegal && cmds.length === 2 ? 'oathbreaker' : 'brawl';
}
/** Random AI decks: Forge generates them (no precons exist for these formats). */
export const generatesDecks = id => id === 'brawl' || id === 'brawl100' || id === 'oathbreaker';

/** "Standard Brawl · Planechase" */
export function fullLabel(format, variant) {
  const v = VARIANTS.find(x => x.id === (variant || ''));
  return formatName(format) + (v && v.id ? ' · ' + (v.id === 'team' ? 'Team battle' : v.label) : '');
}

/** Starting life the format gives (the setup's custom life aside). */
export function formatLife(format, variant, players) {
  if (variant === 'team') return format === 'commander' ? 60 : 30;
  const f = formatOf(format);
  return players > 2 ? f.life[1] : f.life[0];
}

/** 0.3.3: the Archenemy's own starting life: 40 instead of 20, plus what the format adds (Commander 20, Brawl 5 or 10), as Forge deals it. */
export const archenemyLife = (format, players) => 20 + formatLife(format, '', players);

let catalog = null;
export async function loadCatalog() {
  if (catalog) return catalog;
  try {
    const r = await get('/api/formats');
    if (r && r.ok) catalog = r;
  } catch { /* older server or still loading: the built-in lists */ }
  return catalog || { planarDecks: [{ id: 'random', name: 'Random planar deck' }], schemeDecks: [{ id: 'random', name: 'Random scheme deck' }] };
}

/**
 * The variant options (Play setup's Options panel). st holds variant, archenemySeat, planarDeck, schemeDeck; names() =
 * the seat names (you first). onChange() after every change (the page persists and redraws its summary).
 */
export async function mountVariantOptions(box, st, { names, onChange }) {
  const cat = await loadCatalog();
  if (!box.isConnected) return { redraw() {} };
  const opt = (list, cur) => list.map(x => `<option value="${esc(x.id)}" ${x.id === cur ? 'selected' : ''} title="${esc(x.about || '')}">${esc(x.name)}</option>`).join('');
  function draw() {
    const v = st.variant || '';
    const seats = names();
    box.innerHTML = `
      <div class="opt-line"><span class="opt-label" id="varLbl" title="Variants change the whole game: planes, an Archenemy, or teams. Forge runs their rules.">Variant</span>
        <div class="seg" role="group" aria-labelledby="varLbl">${VARIANTS.map(x => `<button type="button" data-variant="${x.id}" aria-pressed="${x.id === v}">${x.label}</button>`).join('')}</div></div>
      ${v === 'planechase' ? `<div class="opt-line"><label class="opt-label" for="planarSel">Planar deck</label>
        <select id="planarSel" style="max-width:260px">${opt(cat.planarDecks || [], st.planarDeck || 'random')}</select></div>
        <p class="small dim opt-help">Every player has a planar deck; the plane in play affects everyone. On your turn, roll the planar die from the plane box on the table (top or left edge): the first roll each turn is free, then {1}, {2}…</p>` : ''}
      ${v === 'archenemy' ? `<div class="opt-line"><label class="opt-label" for="aeSel">Archenemy</label>
        <select id="aeSel">${seats.map((n, i) => `<option value="${i}" ${i === (st.archenemySeat || 0) ? 'selected' : ''}>${esc(i === 0 ? 'You' : n)}</option>`).join('')}</select>
        <label class="opt-label" for="schemeSel">Schemes</label><select id="schemeSel" style="max-width:220px">${opt(cat.schemeDecks || [], st.schemeDeck || 'random')}</select></div>
        <p class="small dim opt-help">The Archenemy starts at ${archenemyLife(st.format, seats.length)} life, everyone else at ${formatLife(st.format, '', seats.length)} (a starting life you choose goes for all of them), and sets a scheme in motion at the start of each of their turns. Everyone else is one team.</p>` : ''}
      ${v === 'team' ? `<p class="small dim opt-help">Two-Headed Giant: you and <b>${esc(seats[1] || 'your ally')}</b> (AI) against <b>${esc(seats.slice(2).join(' and ') || 'two AI rivals')}</b>. Each team shares one life total (30, or 60 with Commander decks) and takes its turns together. Needs 3 AI seats; Commander or Constructed decks.</p>` : ''}`;
    box.querySelectorAll('[data-variant]').forEach(b => b.onclick = () => { st.variant = b.dataset.variant; draw(); onChange(); });
    const ps = box.querySelector('#planarSel'); if (ps) ps.onchange = () => { st.planarDeck = ps.value; onChange(); };
    const ae = box.querySelector('#aeSel'); if (ae) ae.onchange = () => { st.archenemySeat = Number(ae.value); onChange(); };
    const ss = box.querySelector('#schemeSel'); if (ss) ss.onchange = () => { st.schemeDeck = ss.value; onChange(); };
  }
  draw();
  return { redraw: draw };
}

/** The variant fields of POST /api/game/start. */
export function variantBody(st) {
  const v = st.variant || '';
  const b = { variant: v };
  if (v === 'planechase') b.planarDeck = st.planarDeck || 'random';
  if (v === 'archenemy') { b.archenemySeat = st.archenemySeat || 0; b.schemeDeck = st.schemeDeck || 'random'; }
  return b;
}

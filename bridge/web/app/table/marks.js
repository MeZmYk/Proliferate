// Round 10: player status markers (the monarch, the initiative, day / night, the Ring, the city's blessing, speed,
// player counters). Small original line icons as chips beside a player's name and life, shown only while they apply,
// each with a one-line tooltip that says the rule. Data: state.players[i].status and state.dayNight (PlayerStatus.java,
// docs/PROTOCOL.md). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.

import { esc } from './util.js';

// Original line art on a 24x24 grid (stroke = currentColor), drawn for Proliferate: no game symbols.
const SVG = {
  monarch: '<path d="M4 17h16l1.3-8.6-4.8 3.3L12 5.2l-4.5 6.5-4.8-3.3z"/><path d="M5 20.2h14"/><circle cx="12" cy="5" r=".6"/>',
  initiative: '<path d="M10.2 21h3.6l1.1-8.6H9.1z"/><path d="M12 2.8c2.3 2.3 3.4 4 3.4 5.6a3.4 3.4 0 0 1-6.8 0c0-1.6 1.1-3.3 3.4-5.6z"/><path d="M12 7.6c.8.8 1.1 1.4 1.1 2a1.1 1.1 0 0 1-2.2 0c0-.6.3-1.2 1.1-2z"/>',
  dungeon: '<path d="M6 21V9.5a6 6 0 0 1 12 0V21"/><path d="M3.5 21h17"/><path d="M12 3.5V21"/><circle cx="14.4" cy="14.2" r=".8"/><circle cx="9.6" cy="14.2" r=".8"/>',
  day: '<circle cx="12" cy="12" r="4.2"/><path d="M12 2.2v2.6M12 19.2v2.6M2.2 12h2.6M19.2 12h2.6M5.1 5.1l1.8 1.8M17.1 17.1l1.8 1.8M18.9 5.1l-1.8 1.8M6.9 17.1l-1.8 1.8"/>',
  night: '<path d="M19.8 14.6A8.2 8.2 0 1 1 9.4 4.2a6.6 6.6 0 0 0 10.4 10.4z"/><path d="M17 4.5v2.4M15.8 5.7h2.4"/>',
  ring: '<ellipse cx="12" cy="14" rx="7.2" ry="6.4"/><ellipse cx="12" cy="14" rx="4.4" ry="3.7"/><path d="M9.8 6.3 12 3.2l2.2 3.1"/>',
  blessing: '<path d="M2.8 21h18.4"/><path d="M4.8 21v-9.2l3.1-2.1 3.1 2.1V21"/><path d="M13 21V7.4l3.1-3 3.1 3V21"/><path d="M7.9 14.2v2.2M16.1 10.4v2M16.1 14.6v2"/>',
  speed: '<path d="M3.4 17.4a8.6 8.6 0 1 1 17.2 0"/><path d="M12 17.4l4.6-5.2"/><circle cx="12" cy="17.4" r="1.2"/><path d="M6.2 11.8l1 .8M12 8.4v1.2M17.8 11.8l-1 .8"/>',
  energy: '<rect x="2.8" y="7.6" width="15.6" height="8.8" rx="2"/><path d="M20.6 10.6v2.8"/><path d="M6 12h2.4M9.8 12h2.4M13.6 12h1.6"/>',
  experience: '<path d="M12 3.6l2.5 5.2 5.7.8-4.1 4 1 5.6L12 16.6l-5.1 2.6 1-5.6-4.1-4 5.7-.8z"/>',
  rad: '<circle cx="12" cy="12" r="1.7"/><path d="M10.5 9.4 7.6 4.5a8.4 8.4 0 0 0-4 6.8h5.7"/><path d="M14.7 11.3h5.7a8.4 8.4 0 0 0-4-6.8l-2.9 4.9"/><path d="M10.6 14.6l-2.9 4.9a8.4 8.4 0 0 0 8.6 0l-2.9-4.9"/>',
  tickets: '<path d="M3.5 7h17v3.2a1.8 1.8 0 0 0 0 3.6V17h-17v-3.2a1.8 1.8 0 0 0 0-3.6z"/><path d="M14.5 7.6v1.6M14.5 11.2v1.6M14.5 14.8v1.6"/>',
};
// 0.3.3 (split B #15): Storied's enduring story: an open book
SVG.story = '<path d="M12 6.6C10 5 7.2 4.4 3.6 4.6v13.2c3.6-.2 6.4.4 8.4 2 2-1.6 4.8-2.2 8.4-2V4.6C16.8 4.4 14 5 12 6.6z"/><path d="M12 6.6v13.2"/>';
// 0.3.3: a shield (damage prevented, protection) and a heart held in place (life can't change)
SVG.guard = '<path d="M12 3.2l7 2.6v5.4c0 4.4-2.8 7.6-7 9.6-4.2-2-7-5.2-7-9.6V5.8z"/>';
SVG.lifelock = '<path d="M12 20C6.4 15.8 3.6 12.8 3.6 9.3A4.3 4.3 0 0 1 12 7.8a4.3 4.3 0 0 1 8.4 1.5c0 3.5-2.8 6.5-8.4 10.7z"/><path d="M4 20.4 20 3.6"/>';
const svg = k => `<svg class="tw-ic tw-mark-ic" viewBox="0 0 24 24" aria-hidden="true">${SVG[k] || ''}</svg>`;

/** The Ring's abilities by level (one line each, shortened), for the tooltip. */
const RING = [
  'legendary, and creatures with greater power can\'t block it',
  'when it attacks, draw a card, then discard a card',
  'when it becomes blocked, the blocker\'s controller sacrifices that creature at end of combat',
  'when it deals combat damage to a player, each opponent loses 3 life',
];

const n = (v, one, many) => `${v} ${v === 1 ? one : many}`;

/**
 * Chips for one player: [{key, title, badge?, cls?}] in a fixed order. `you` = the player is the viewer (wording).
 * Only what applies right now is listed.
 */
export function marksOf(p) {
  const s = p?.status || {};
  const out = [];
  if (s.monarch) out.push({ key: 'monarch', title: 'The monarch: draws an extra card at the end of their turn. Deal combat damage to them to take the crown.' });
  if (s.initiative) {
    const room = s.dungeon && /undercity/i.test(s.dungeon.name || '') && s.dungeon.room ? ` Now in: ${s.dungeon.room}.` : '';
    out.push({ key: 'initiative', title: `Has the initiative: ventures into the Undercity when taking it and at each upkeep.${room} Deal combat damage to them to take it.` });
  }
  if (s.dungeon && !(s.initiative && /undercity/i.test(s.dungeon.name || ''))) {
    out.push({ key: 'dungeon', title: `In a dungeon: ${s.dungeon.name}${s.dungeon.room ? `, room: ${s.dungeon.room}` : ''}. Venturing moves to the next room.${s.dungeonsCompleted ? ` Completed ${n(s.dungeonsCompleted, 'dungeon', 'dungeons')}.` : ''}` });
  } else if (s.dungeonsCompleted && !s.dungeon) {
    out.push({ key: 'dungeon', badge: s.dungeonsCompleted, title: `Completed ${n(s.dungeonsCompleted, 'dungeon', 'dungeons')}.` });
  }
  if (s.ring) {
    const lvl = Math.max(1, Math.min(4, s.ring.level || 1));
    const bearer = s.ring.bearer?.name ? `Ring-bearer: ${s.ring.bearer.name}` : 'No ring-bearer right now';
    out.push({ key: 'ring', badge: lvl, title: `The Ring has tempted them ${n(s.ring.tempted || lvl, 'time', 'times')} (level ${lvl} of 4). ${bearer}: ${RING.slice(0, lvl).join('; ')}.` });
  }
  if (s.blessing) out.push({ key: 'blessing', title: "The city's blessing: they once controlled ten permanents; their Ascend cards are switched on for the rest of the game." });
  if (s.enduringStory) out.push({ key: 'story', title: 'An enduring story: they once controlled three or more artifacts, legendaries and Sagas; their Storied cards are switched on for the rest of the game.' });
  if (s.speed) {
    const max = s.maxSpeed || s.speed >= 4;
    out.push({ key: 'speed', badge: max ? 'MAX' : s.speed, cls: max ? 'tw-mark-max' : '', title: max ? 'Max speed (4): their "Max speed" abilities are on.' : `Speed ${s.speed} of 4: goes up by 1 (once per turn) when an opponent loses life during their turn. At 4, "Max speed" abilities turn on.` });
  }
  if (s.energy) out.push({ key: 'energy', badge: s.energy, title: `${n(s.energy, 'energy counter', 'energy counters')}: paid to use energy abilities.` });
  if (s.experience) out.push({ key: 'experience', badge: s.experience, title: `${n(s.experience, 'experience counter', 'experience counters')}: some cards grow stronger with them.` });
  if (s.rad) out.push({ key: 'rad', badge: s.rad, cls: 'tw-mark-bad', title: `${n(s.rad, 'rad counter', 'rad counters')}: at the start of their main phase they mill that many; each nonland milled costs 1 life and 1 rad counter.` });
  if (s.tickets) out.push({ key: 'tickets', badge: s.tickets, title: `${n(s.tickets, 'ticket counter', 'ticket counters')}: spent on Attractions and similar effects.` });
  // 0.3.3: prevention, protection and life that can't change (server fields on the player, absent on older servers)
  const kw = Array.isArray(p?.keywords) ? p.keywords.filter(k => typeof k === 'string' && k) : [];
  const guard = [...(p?.preventNext > 0 ? [`The next ${p.preventNext} damage to them is prevented`] : []), ...kw];
  if (guard.length) out.push({ key: 'guard', badge: p.preventNext > 0 ? p.preventNext : null, title: guard.join('. ') + '.' });
  const cant = Array.isArray(p?.lifeCant) ? ['lose', 'gain'].filter(x => p.lifeCant.includes(x)) : [];
  if (cant.length) out.push({ key: 'lifelock', title: `They can't ${cant.join(' or ')} life.` });
  return out;
}

/** The chips as HTML (empty string when nothing applies). */
export function marksHtml(p) {
  return marksOf(p).map(m => `<span class="tw-mark tw-mark-${m.key}${m.cls ? ' ' + m.cls : ''}" title="${esc(m.title)}" aria-label="${esc(m.title)}">${svg(m.key)}${m.badge != null ? `<b>${esc(String(m.badge))}</b>` : ''}</span>`).join('');
}

/** Player counters the chips show (kept out of the generic counter list, so nothing is shown twice). */
export const MARKED_COUNTERS = /^(energy|enrgy|experience|exp|rad|ticket|tickets|poison|poisn)$/i;

/** Day / night for the top bar ('' when the game is neither). */
export function dayNightHtml(state) {
  const v = state?.dayNight;
  if (v !== 'day' && v !== 'night') return '';
  const title = v === 'day'
    ? 'Day: if the active player casts no spells during their turn, it becomes night next turn.'
    : 'Night: if a player casts two or more spells during their turn, it becomes day next turn.';
  return `<span class="tw-mark tw-mark-${v}" title="${esc(title)}" aria-label="${esc(title)}">${svg(v)}<span class="tw-mark-word">${v === 'day' ? 'Day' : 'Night'}</span></span>`;
}

/** Update a container only when its chips changed (no flicker, hover tooltips stay). */
export function setMarks(box, html) {
  if (!box) return;
  if (box._marks === html) return;
  box._marks = html;
  box.innerHTML = html;
  box.hidden = !html;
}

// Card elements: one keyed element per card id for the whole game. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// The image is never altered; every highlight is drawn around or over it (ring, corner ticks, badges).

import { el, esc, icon, manaPips, isCreature, fmtNum } from './util.js';
import { imageUrl, cachedUrl, isScriptToken } from './images.js';
import { cardWords } from './spoken.js';

const BADGES = `<span class="tw-badge tw-b-spark" title="Playable">${icon('spark')}</span>`
  + `<span class="tw-badge tw-b-q" title="Playable, but maybe not affordable">?</span>`
  + `<span class="tw-badge tw-b-check" title="Selected">${icon('check')}</span>`
  + `<span class="tw-badge tw-b-sword" title="Attacking">${icon('sword')}<em></em></span>`
  + `<span class="tw-badge tw-b-shield" title="Blocking">${icon('shield')}</span>`
  + `<span class="tw-badge tw-b-pin" title="Remembered answer">${icon('dot')}</span>`;

const colorClass = c => {
  const cols = c.colors || [];
  if (cols.length > 1) return 'tw-col-M';
  if (cols.length === 1) return 'tw-col-' + cols[0];
  return (c.types || []).includes('Land') ? 'tw-col-L' : 'tw-col-C';
};

const COLOUR_NAMES = { W: 'White', U: 'Blue', B: 'Black', R: 'Red', G: 'Green', C: 'Colorless' };
/**
 * R15 table-prompts2 (boards-c C-5 / C-10 / C-7): what a permanent remembers, as short lines: the server's "chosen" (Pithing
 * Needle's name, Cavern of Souls' type, Painter's Servant's colour, a chosen player / number / mode), "merged" (the cards of
 * a mutated pile, top first) and a face-down card. [{short, full, cls}]; also used by the inspector.
 */
export function chosenLines(c) {
  const out = [];
  const ch = c && c.chosen && typeof c.chosen === 'object' ? c.chosen : null;
  if (ch) {
    const names = Array.isArray(ch.names) && ch.names.length ? ch.names : ch.name ? [ch.name] : [];
    if (names.length) out.push({ short: `Named: ${names.join(', ')}`, full: `Chosen card name${names.length > 1 ? 's' : ''}: ${names.join(', ')}` });
    if (ch.type) out.push({ short: ch.type2 ? `${ch.type} / ${ch.type2}` : ch.type, full: `Chosen type: ${ch.type}${ch.type2 ? ' and ' + ch.type2 : ''}` });
    if (Array.isArray(ch.colors) && ch.colors.length) { const n = ch.colors.map(x => COLOUR_NAMES[String(x).toUpperCase()] || (String(x).charAt(0).toUpperCase() + String(x).slice(1).toLowerCase())).join(', '); out.push({ short: n, full: `Chosen colour: ${n}` }); }
    // 0.3.3: a Siege's chosen player is the one who protects it
    if (ch.player && (c.types || []).includes('Battle')) out.push({ short: `Protector: ${ch.player}`, full: `${ch.player} protects this battle: the others may attack it` });
    else if (ch.player) out.push({ short: `Player: ${ch.player}`, full: `Chosen player: ${ch.player}` });
    if (ch.direction === 'left' || ch.direction === 'right') {   // 0.3.3 (F-11: Mystic Barrier); left = the next player in turn order
      const t = `Direction: ${ch.direction}${ch.nextPlayer ? ` (towards ${ch.nextPlayer})` : ''}`;
      out.push({ short: ch.direction === 'left' ? 'Left' : 'Right', full: t });   // (the whole line doesn't fit on a small card)
    }
    if (ch.number != null) out.push({ short: `Number: ${ch.number}`, full: `Chosen number: ${ch.number}` });
    if (ch.mode) out.push({ short: String(ch.mode), full: `Chosen: ${ch.mode}` });
  }
  if (Array.isArray(c && c.merged) && c.merged.length > 1) out.push({ short: `Mutated: ${c.merged.length} cards`, full: `Mutated pile (top first): ${c.merged.join(', ')}` });
  if (c && c.faceDown) out.push({ short: 'Face down', full: c.name ? `Face down (a 2/2 with no name for the others): ${c.name}` : 'A face-down card', cls: 'tw-st-fd' });
  // R15 table-polish: temporary states from the server ("shields", "goadedBy", "detained"), which were only in the log
  if (c && c.shields > 0) out.push({ short: c.shields > 1 ? `Regenerates ×${c.shields}` : 'Regenerates', full: `Regeneration shield${c.shields > 1 ? 's: ' + c.shields : ''}: the next time it would be destroyed this turn, it is tapped and removed from combat instead`, cls: 'tw-st-state' });
  if (c && Array.isArray(c.goadedBy) && c.goadedBy.length) out.push({ short: 'Goaded', full: `Goaded by ${c.goadedBy.join(', ')}: it attacks each combat if able, and a player other than ${c.goadedBy.join(' or ')} if able`, cls: 'tw-st-state' });
  if (c && c.detained) out.push({ short: 'Detained', full: "Detained: it can't attack or block, and its activated abilities can't be activated, until its detainer's next turn", cls: 'tw-st-state' });
  // 0.3.3: a Class's level, a solved Case, a saddled Mount, an exerted creature (server fields, absent on older servers)
  if (c && c.classLevel > 1)   // (a Class always starts at level 1)
    out.push({ short: `Level ${c.classLevel}`, full: `Class level ${c.classLevel}: it has the abilities up to this level`, cls: 'tw-st-state' });
  if (c && c.solved) out.push({ short: 'Solved', full: 'Solved: this Case has its "Solved" ability', cls: 'tw-st-state' });
  if (c && c.saddled) out.push({ short: 'Saddled', full: 'Saddled until the end of the turn', cls: 'tw-st-state' });
  if (c && c.exerted) out.push({ short: 'Exerted', full: "Exerted: it doesn't untap during its controller's next untap step", cls: 'tw-st-state' });
  if (c && c.suspected) out.push({ short: 'Suspected', full: "Suspected: it has menace and can't block", cls: 'tw-st-state' });
  if (c && c.renowned) out.push({ short: 'Renowned', full: 'Renowned: it already became renowned, so its renown doesn\'t happen again', cls: 'tw-st-state' });
  if (c && c.monstrous) out.push({ short: 'Monstrous', full: "Monstrous: it can't become monstrous again", cls: 'tw-st-state' });
  if (c && c.preventNext > 0) out.unshift({ short: `Prevents ${c.preventNext}`, full: `The next ${c.preventNext} damage to it is prevented`, cls: 'tw-st-state' });
  return out;
}

/**
 * fb-0191 ("I could not figure out which was the token"): the word "Token" on a card's picture. A token that copies a card has that
 * card's own picture, so it is marked everywhere; a plain token (Treasure, Soldier) shows what it is, and is marked only where you
 * choose between cards (always).
 */
export const tokenChip = (c, always) => c.token && (always || !isScriptToken(c)) ? '<span class="tw-st tw-st-token" title="A token, not a card">Token</span>' : '';

function typeLine(c) {
  const left = [...(c.supertypes || []), ...(c.types || [])].join(' ');
  return left + (c.subtypes?.length ? ' — ' + c.subtypes.join(' ') : '');
}

/** The styled text frame shown while (or instead of) the image loads. */
function frameHtml(c) {
  const text = c.text || c.oracleText || '';
  return `<div class="tw-fr-top"><b>${esc(c.name || 'Face-down card')}</b>${manaPips(c.manaCost)}</div>`
    + `<div class="tw-fr-art"></div>`
    + `<div class="tw-fr-type">${esc(typeLine(c))}</div>`
    + `<div class="tw-fr-text">${esc(text).slice(0, 220)}</div>`;
}

export function createCards(ctx) {
  const cardEls = new Map();      // id -> element (table cards only)

  function build(c, tracked) {
    const e = el('div', 'tw-card');
    if (c.id != null) e.dataset.cid = c.id; else delete e.dataset.cid;
    e.innerHTML = `<div class="tw-face"><div class="tw-frame"></div><img alt="" draggable="false" decoding="async"><i class="tw-ring"></i></div>`
      + `<div class="tw-tuck"></div><div class="tw-ov">${BADGES}<div class="tw-stats"></div></div>`;
    e._tracked = tracked;
    e.setAttribute('role', 'group');   // fb-0160: a name and a description need a role to be read out
    if (tracked) ctx.bindCard(e);
    return e;
  }

  function setImage(e, c) {
    const img = e.querySelector(':scope > .tw-face > img');
    img.alt = c.name || '';
    e.classList.remove('tw-has-img');
    img.removeAttribute('src');
    if (!c.name) return;
    const known = cachedUrl(c);
    const show = url => {
      if (!url || e._name !== c.name) return;
      img.onload = () => e.classList.add('tw-has-img');
      img.src = url;
      if (img.complete && img.naturalWidth) e.classList.add('tw-has-img');
    };
    if (known) show(known); else imageUrl(c).then(show);
  }

  // R6 QA (audit gap 3): card names the table has a remembered answer for (an "Always…" answer, a remembered target, or
  // "Always let … resolve"); rebuilt only when those settings change
  let remKey = '', remNames = new Map(), remAt = -1e9;
  function rememberedNames() {
    const now = performance.now();
    if (now - remAt < 120) return remNames;   // one check per burst of card updates
    remAt = now;
    const s = ctx.settings || {};
    const rem = s.remembered || {}, tg = s.rememberedTargets || {}, yl = (s.stops && s.stops.yieldTo) || [];
    const key = JSON.stringify([rem, tg, yl]);
    if (key === remKey) return remNames;
    remKey = key; remNames = new Map();
    const add = (n, why) => { if (n) remNames.set(n, [...(remNames.get(n) || []), why]); };
    for (const [k, v] of Object.entries(rem)) {
      const p = k.split(':');
      // "confirm:<card>:<prompt>", or a trigger question that names its card ("Triggered by: Kor Cartographer")
      const named = /Triggered by:\s*([^\n]+?)\s*$/m.exec(k) || /ability of ([^\n?]+)\?/.exec(k);
      const n = named ? named[1].trim() : p.length >= 3 ? p[1] : '';
      if (n) add(n, `Always answers "${v}"`);
    }
    for (const [n, r] of Object.entries(tg)) add(n, `Always targets ${r.player || r.card || 'the same'}`);
    for (const n of yl) add(n, 'Always resolves without a stop');
    return remNames;
  }

  /** Update everything that depends on the card's data (only touches the DOM when something changed). */
  function update(e, c) {
    e._card = c;
    // R19 commander (owner #10): a face-down permanent, or a card the viewer may not see, shows the Proliferate card back
    // (frame.css); its "Face down" chip and P/T stay on top, and hover / inspect still show the real card when allowed
    const back = !!c.faceDown || !c.name || c.name === '(hidden)';
    if (e._back !== back) { e._back = back; e.classList.toggle('tw-facedown', back); }
    const why = c.name ? rememberedNames().get(c.name) : null;
    const remSig = why ? why.join(' · ') : '';
    if (e._rem !== remSig) {
      e._rem = remSig;
      e.classList.toggle('tw-remembered', !!why);
      const pin = e.querySelector(':scope > .tw-ov > .tw-b-pin');
      if (pin) pin.title = why ? `Remembered: ${remSig}. Settings → Data or the table settings forget it` : 'Remembered answer';
    }
    if (e._name !== c.name || e._print !== c.set + c.collectorNumber) {
      e._name = c.name; e._print = c.set + c.collectorNumber;
      // :scope > ... : a card's own parts only, never those of a card tucked under it (attachments, QA #5)
      const fr = e.querySelector(':scope > .tw-face > .tw-frame');
      fr.className = 'tw-frame ' + colorClass(c);
      fr.innerHTML = frameHtml(c);
      e.classList.toggle('tw-token', !!c.token);
      e._token = !!c.token;
      e.setAttribute('aria-label', c.name || 'Face-down card');
      setImage(e, c);
    }
    const creature = isCreature(c);
    const sig = [c.tapped, c.power, c.toughness, c.basePower, c.baseToughness, c.damage, c.loyalty, JSON.stringify(c.counters || {}),
      c.summoningSick && creature, (c.attachments || []).length, c.commander, c.text ? 1 : 0,
      JSON.stringify(c.chosen || null), (c.merged || []).join('/'), !!c.faceDown,   // R15 table-prompts2
      c.shields || 0, (c.goadedBy || []).join('/'), !!c.detained,   // R15 table-polish
      c.classLevel || 0, (c.lockedDoors || []).map(x => x?.name).join('/'), !!c.solved, !!c.saddled, !!c.exerted, !!c.suspected, !!c.renowned, !!c.monstrous, c.preventNext || 0].join('|');   // 0.3.3
    // fb-0160: what is on the picture, for screen readers: built again only when something in it changed. (A pile of tokens is
    // one element here, so one text.)
    const said = [sig, c.name === '(hidden)', c.text, c.manaCost, c.pt, (c.types || []).join(), (c.subtypes || []).join(), (c.supertypes || []).join(), !!c.token, !!c.lostAbilities, c.otherFace?.name, (c.attachments || []).map(a => a.name).join()].join('|');
    if (e._said !== said) {
      e._said = said;
      const words = cardWords(c, chosenLines(c));
      if (words) e.setAttribute('aria-description', words); else e.removeAttribute('aria-description');
    }
    if (e._sig === sig) return e;
    e._sig = sig;
    e.classList.toggle('tw-tapped', !!c.tapped);
    e.classList.toggle('tw-sick', !!c.summoningSick && creature);
    e.classList.toggle('tw-cmdr', !!c.commander);
    let s = tokenChip(c, e._markTok);
    if (c.summoningSick && creature) s += `<span class="tw-st tw-st-sick" title="Summoning sick">${icon('sleep')}</span>`;
    if (c.counters) {
      // loyalty already has its own badge (QA #33)
      const list = Object.entries(c.counters).filter(([k, v]) => v && !(c.loyalty != null && /^loyalty$/i.test(k)));
      if (list.length) s += `<span class="tw-st tw-st-ctr">${list.map(([k, v]) => `<i title="${esc(k)} counters">${esc(k.replace('P1P1', '+1/+1').replace('M1M1', '-1/-1'))}${v > 1 ? ' ×' + v : ''}</i>`).join('')}</span>`;
    }
    if (c.attachments?.length) s += `<span class="tw-st tw-st-att" title="${esc(c.attachments.map(a => a.name).join(', '))}">${icon('link')}${c.attachments.length}</span>`;
    if (c.loyalty != null) s += `<span class="tw-st tw-st-loy" title="Loyalty">${c.loyalty}</span>`;
    if (c.damage) s += `<span class="tw-st tw-st-dmg" title="Damage marked">−${c.damage}</span>`;
    { const ls = chosenLines(c); if (ls.length) s += `<span class="tw-st tw-st-chosen" title="${esc(ls.map(l => l.full).join('\n'))}">${ls.map(l => `<i class="${l.cls || ''}">${esc(l.short)}</i>`).join('')}</span>`; }   // R15 table-prompts2
    if (c.power != null && creature) {
      const up = c.power > (c.basePower ?? c.power) || c.toughness > (c.baseToughness ?? c.toughness);
      const down = c.power < (c.basePower ?? c.power) || c.toughness < (c.baseToughness ?? c.toughness);
      s += `<span class="tw-st tw-st-pt ${up ? 'tw-pt-up' : down ? 'tw-pt-down' : ''}" title="Power / toughness${up ? ' (raised)' : down ? ' (lowered)' : ''}${Math.abs(c.power) >= 1e4 || Math.abs(c.toughness) >= 1e4 ? `: ${c.power}/${c.toughness}` : ''}">${fmtNum(c.power)}/${fmtNum(c.toughness)}</span>`;   // R14 table: 2.0M/2.0M
    }
    e.querySelector(':scope > .tw-ov > .tw-stats').innerHTML = s;
    return e;
  }

  /** The table's element for a card (created once, then reused). */
  function get(c) {
    let e = cardEls.get(c.id);
    if (!e) { e = build(c, true); cardEls.set(c.id, e); }
    return update(e, c);
  }

  /** An untracked copy for dialogs, viewers and the stack's ability items. */
  function copy(c, { inspect = true, markToken = false } = {}) {
    const e = build(c, false);
    e._markTok = markToken;
    update(e, c);
    if (inspect) ctx.bindInspect(e);
    return e;
  }

  return { cardEls, get, copy, update, typeLine };
}

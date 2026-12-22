// 0.3.3: the block question's arithmetic (who dies, what tramples over), apart from the page so Node can run it.
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//
// An option (one attacker, one blocker) may carry, when a doubler or prevention changes the number (server, 0.3.3):
//   hitBlocker  [assigned, shown, sure] = the attacker's whole combat damage dealt to that blocker, one damage step
//   hitAttacker [assigned, shown, sure] = the blocker's whole combat damage dealt to that attacker, one damage step
// "shown" is the plain number when it can't be told; "sure" is the least that arrives. Only "sure" may mark a creature as
// dying. Without the fields the plain power counts, as before.

const kwOf = c => (c?.keywords || []).map(k => String(k).toLowerCase());
const has = (c, k) => kwOf(c).includes(k);
export const toughLeft = c => Math.max(0, (c?.toughness ?? 0) - (c?.damage || 0));
const strikesFirst = c => has(c, 'first strike') || has(c, 'double strike');
const strikesRegular = c => !has(c, 'first strike') || has(c, 'double strike');
const powerOf = c => Math.max(0, c?.power ?? 0);
const row = r => Array.isArray(r) && r.length >= 3 ? r : null;

/**
 * Who dies in these blocks. blockersOf: Map(attacker id -> [blocker ids in damage order]); card(id) -> the card;
 * opt(blockerId, attackerId) -> the block option (its hit fields). First and double strike in two steps, for the whole combat at
 * once; damage in one step is simultaneous. A creature that blocks several attackers takes the damage of all of them (N5: Palace
 * Guard in front of a 3/3, a 2/2 and a 1/1), and shares its own among them so that the most of them die.
 */
export const whoDies = (blockersOf, card, opt) => fight(blockersOf, card, opt).dies;

/**
 * The same fight, with what the damage to you needs: {dies, first, gain}. first: who is dead after the first-strike damage, so
 * it deals none of the regular damage. gain: the life your lifelink blockers give you, [with the first-strike damage, with the
 * regular damage]. Both hold only what is certain. saves(id): the card survives its death in combat (a shield counter, umbra
 * armor; not regeneration, which takes it out of combat); others(attackerId): somebody else's creatures block it too;
 * yours(blockerId): its life is yours; doubt: a first-strike fight elsewhere in this combat may kill a creature.
 * The regular damage gives certain life only when no creature can die before it (a lord's death makes the others smaller).
 */
export function fight(blockersOf, card, opt = () => null, { saves = () => false, others = () => false, yours = () => true, doubt = false } = {}) {
  const gain = [0, 0], firstDead = new Set();
  const dies = new Set(), left = new Map(), blocks = new Map(), att = new Map();
  for (const [aid, bl] of blockersOf) {
    const a = card(aid); if (!a) continue;
    att.set(aid, { a, bl: bl.filter(bid => card(bid)), taken: 0, dt: false, sure: 0, sureDt: false });
    for (const bid of att.get(aid).bl) { left.set(bid, toughLeft(card(bid))); if (!blocks.has(bid)) blocks.set(bid, []); blocks.get(bid).push(aid); }
  }
  // the most the first-strike damage can do to a creature: hits = [its enemy, the server's row]
  const most = hits => hits.reduce((sum, [c, h]) => {
    const n = !strikesFirst(c) ? 0 : !h ? powerOf(c) : h[1] !== h[2] ? Infinity : h[1];
    return sum + (n > 0 && has(c, 'deathtouch') ? Infinity : n);
  }, 0);
  const lives = (c, hits) => has(c, 'indestructible') || most(hits) < toughLeft(c);
  const hitsOn = bid => blocks.get(bid).map(aid => [att.get(aid).a, row(opt(bid, aid)?.hitBlocker)]);
  const calm = !doubt && [...blocks.keys()].every(bid => lives(card(bid), hitsOn(bid)))
    && [...att].every(([aid, x]) => lives(x.a, x.bl.map(bid => [card(bid), row(opt(bid, aid)?.hitAttacker)])));
  /** Life for sure from this blocker's damage in this step: it and every creature it blocks are still there, and as big as now. */
  const lifelink = (bid, first) => {
    const b = card(bid), rows = blocks.get(bid).map(aid => [att.get(aid), aid, opt(bid, aid)]);
    if (!has(b, 'lifelink') || !yours(bid)) return 0;
    if (!first && !(calm && rows.every(([x, aid]) => !others(aid) && !(strikesFirst(x.a) && (has(x.a, 'infect') || has(x.a, 'wither')))))) return 0;
    const hs = rows.map(([, , o]) => row(o?.hitAttacker));
    return rows.length === 1 && hs[0] ? hs[0][2] : hs.some(Boolean) ? 0 : powerOf(b);
  };
  const step = first => {
    const now = c => first ? strikesFirst(c) : strikesRegular(c), before = new Set(dies), dealt = new Map(), deadly = new Set();
    const hit = (bid, n, dt) => { if (n > 0) { dealt.set(bid, (dealt.get(bid) || 0) + n); if (dt) deadly.add(bid); } };
    for (const [bid, aids] of blocks) {
      const b = card(bid); if (before.has(bid) || !now(b)) continue;
      gain[first ? 0 : 1] += lifelink(bid, first);
      const needs = aid => Math.max(0, toughLeft(att.get(aid).a) - att.get(aid).taken);
      const alive = aids.filter(aid => !before.has(aid)).sort((x, y) => needs(x) - needs(y)), dt = has(b, 'deathtouch');
      let rest = powerOf(b);
      for (const aid of alive) {
        const x = att.get(aid), h = row(opt(bid, aid)?.hitAttacker);
        let n = h ? h[2] : rest;
        if (alive.length > 1) {
          const part = Math.min(rest, dt ? 1 : needs(aid)); rest -= part;
          n = !h ? part : h[2] >= h[0] ? (part > 0 ? Math.max(part, Math.floor(h[2] * part / Math.max(1, h[0]))) : 0) : 0;   // (partly prevented: it can't be told)
        }
        x.taken += n; if (n > 0 && dt) x.dt = true;
        if (aids.length === 1) { x.sure += n; if (n > 0 && dt) x.sureDt = true; }   // (how a blocker of several shares its damage isn't certain)
      }
    }
    for (const [aid, x] of att) {
      if (before.has(aid) || !now(x.a)) continue;
      const aPow = powerOf(x.a), aDt = has(x.a, 'deathtouch'), alive = x.bl.filter(bid => !before.has(bid));
      if (alive.length === 1) {
        // one blocker takes the whole hit; a trampler may assign it only its lethal damage, so what prevention leaves of that
        // counts, not what it leaves of the whole
        const bid = alive[0], h = row(opt(bid, aid)?.hitBlocker), need = aDt ? 1 : left.get(bid);
        const full = h ? h[0] : aPow, over = has(x.a, 'trample') && full > need ? full - need : 0;
        hit(bid, h ? (h[2] < h[0] ? Math.max(0, h[2] - over) : h[2]) : aPow, aDt);
      } else {
        // several blockers share it: the plain numbers (the fields are for the whole amount), and no skull on a blocker whose
        // damage is partly or wholly prevented
        let rest = aPow;
        for (const bid of alive) {
          if (rest <= 0) break;
          if (has(card(bid), 'indestructible')) continue;
          const h = row(opt(bid, aid)?.hitBlocker), part = Math.min(rest, aDt ? 1 : left.get(bid));
          rest -= part;
          if (!(h && h[2] < h[0])) hit(bid, part, aDt);
        }
      }
    }
    for (const [bid, n] of dealt) {
      if ((n >= left.get(bid) || deadly.has(bid)) && !has(card(bid), 'indestructible')) dies.add(bid);
      left.set(bid, left.get(bid) - n);
    }
    for (const [aid, x] of att) if (!has(x.a, 'indestructible') && (x.taken > 0 && x.taken >= toughLeft(x.a) || x.dt)) dies.add(aid);
  };
  step(true);
  for (const [aid, x] of att) if (dies.has(aid) && !saves(aid) && (x.sureDt || x.sure >= toughLeft(x.a) && x.sure > 0)) firstDead.add(aid);
  for (const bid of blocks.keys()) if (dies.has(bid)) firstDead.add(bid);
  step(false);
  return { dies, first: firstDead, gain };
}

/** 0.3.3 (A-51): the attacking bands of a combat ("band": the ids of the others), each once: [[id, id, ...], ...]. */
export function bandsOf(combat) {
  const seen = new Set(), out = [];
  for (const c of combat || []) {
    if (!Array.isArray(c.band) || !c.band.length || seen.has(c.id)) continue;
    const b = [c.id, ...c.band]; b.forEach(id => seen.add(id)); out.push(b);
  }
  return out;
}

/** Who blocks whom once bands count: a creature that blocks one of a band blocks all of it. */
export function withBands(blockersOf, bands) {
  const out = new Map(blockersOf);
  for (const b of bands) {
    const bl = [...new Set(b.flatMap(id => blockersOf.get(id) || []))];
    if (bl.length) for (const id of b) out.set(id, bl);
  }
  return out;
}

/** In which damage step a creature hits: 0 = first strike, 1 = regular; double strike in both. */
export const hitSteps = c => has(c, 'double strike') ? [0, 1] : strikesFirst(c) ? [0] : [1];

/** What of the damage assigned to a blocker is dealt: h = the server's row for the attacker's whole hit; k = 1 shown, 2 sure. */
const dealtOf = (n, h, k) => !h || n <= 0 ? Math.max(0, n)
  : h[k] < h[0] ? Math.max(0, h[k] - (h[0] - n))   // prevention takes its part of what the blocker is assigned
    : n >= h[0] ? h[k] : Math.max(n, Math.floor(h[k] * n / h[0]));

/**
 * The damage blocked tramplers assign to the player: Map(attacker id -> {shown: [first strike, regular], sure: [..]}). One sum
 * for the whole combat: a blocker needs its lethal damage once, whoever deals it (Palace Guard in front of two 5/5: 6 of 10 come
 * through). Attackers without trample use it up first, then the tramplers, deathtouch first; each deals at most its power.
 * power(id) = its combat damage; dead = who is gone before the regular damage (fight's first); saves(id): a blocker that survives
 * its death stays, undamaged (umbra armor); yours(id): you divide this attacker's damage (Defensive Formation).
 */
export function trampleThrough(blockersOf, card, power, opt = () => null, dead = new Set(), saves = () => false, yours = () => false) {
  // while a blocker with banding is there, you divide the attacker's damage, so none of it has to come through
  const ids = [...blockersOf.keys()].filter(id => card(id)), tramples = id => has(card(id), 'trample'), dt = id => has(card(id), 'deathtouch');
  const shared = new Set(ids.filter(tramples).flatMap(id => blockersOf.get(id)));
  const order = [...ids].sort((x, y) => tramples(x) - tramples(y) || dt(y) - dt(x) || power(x) - power(y));
  const run = k => {
    const out = new Map(ids.filter(tramples).map(id => [id, [0, 0]])), marked = new Map(), gone = new Set();
    for (const s of [0, 1]) {
      const need = new Map(), add = new Map(), killed = new Set();
      const left = b => Math.max(0, toughLeft(card(b)) - (marked.get(b) || 0));
      for (const b of new Set(ids.flatMap(id => blockersOf.get(id)))) if (!gone.has(b)) need.set(b, left(b));
      for (const id of order) {
        if (!hitSteps(card(id)).includes(s) || s && dead.has(id)) continue;
        const bl = blockersOf.get(id).filter(b => need.has(b)).sort((x, y) => shared.has(y) - shared.has(x)), part = new Map();
        let rest = power(id);
        for (const b of bl) {
          const n = Math.min(rest, dt(id) ? Math.min(1, need.get(b)) : need.get(b));
          part.set(b, n); rest -= n;
          need.set(b, dt(id) && n > 0 ? 0 : need.get(b) - n);
        }
        if (tramples(id) && !(bl.length && (yours(id) || bl.some(b => has(card(b), 'banding'))))) out.get(id)[s] = rest; else if (bl.length) part.set(bl[0], part.get(bl[0]) + rest);
        for (const [b, n] of part) {
          const got = dealtOf(n, row(opt(b, id)?.hitBlocker), k);
          add.set(b, (add.get(b) || 0) + got);
          if (got > 0 && dt(id)) killed.add(b);
        }
      }
      for (const [b, n] of add) {
        marked.set(b, (marked.get(b) || 0) + n);
        if (!(n > 0 && (!left(b) || killed.has(b))) || has(card(b), 'indestructible')) continue;
        if (saves(b)) marked.set(b, 0); else gone.add(b);
      }
    }
    return out;
  };
  const shown = run(1), sure = run(2);
  return new Map([...shown].map(([id, s]) => [id, { shown: s, sure: sure.get(id) }]));
}

/** The same for one trampler, only the steps it hits in. */
export function trampleSteps(card, power, blockers, opts = []) {
  const bl = blockers.map((b, i) => i), r = trampleThrough(new Map([['a', bl]]), id => id === 'a' ? card : blockers[id], () => power, b => opts[b]).get('a');
  const steps = hitSteps(card);
  return { shown: steps.map(s => r.shown[s]), sure: steps.map(s => r.sure[s]) };
}

/** Does this card's text make other creatures bigger or smaller while it is there (a lord, not a spell-like "until end of turn")? */
export const sizesOthers = text => String(text || '').split(/[.\n]/).some(t => !/until end of turn/i.test(t)
  && (/\bget [+\u2212-]/i.test(t) || /\b(?:each|other)\b.*\bgets [+\u2212-]/i.test(t) || /\bcreatures\b.*\bhave base power\b/i.test(t)));

// LETHAL needs certainty, and only the cards' texts can tell what else happens in a combat, so in doubt it isn't said.
// MOVES: with a first striker about, this can change a size, a life total or who controls what before the regular damage.
const MOVES = /\b(?:as long as|equal to|for each|number of|where x|if|would|devotion)\b|\bwhen(?:ever)?\b[^.\n]*\b(?:dies?|dealt|deals?|damage|life|leaves?|counters?|graveyard|destroyed|control|sacrificed?)\b/i;
// SAVES: something else takes the damage of unblocked creatures (Veteran Bodyguard), or losing is replaced (Exquisite Archangel)
const SAVES = /\bunblocked creatures?\b|\b(?:would|don.t|can.t) lose the game\b/i;
// BLOCKS: this happens when blocks are declared, before any damage (Pride Guardian: "Whenever it blocks, you gain 3 life", bushido)
const BLOCKS = /\bwhen(?:ever)?\b[^.\n]*\bblock(?:s|ed)?\b|\bbushido\b|\bblocking or blocked by\b|\bas long as\b[^.\n]*\bblock(?:s|ed|ing)?\b|\bblocking creatures?\b[^.\n]*\b(?:gets?|ha(?:s|ve)|gains?)\b/i;   // Alms Beast gives your blockers lifelink; Rampaging Cyclops, Crescendo of War

// SAVES for a card that isn't yours: its "you" is somebody else (their Platinum Angel); "your opponents can't lose" is you
const SAVES_ALL = /\bunblocked creatures?\b|\b(?:players?|opponents?|teams?)\b[^.\n]*\b(?:would|don.t|can.t) lose the game\b/i;
// what is over once the card has entered (Temple Garden, Bojuka Bog), and mana abilities: nothing happens in combat
const settled = t => t.replace(/\b(?:as|when) [^.\n]*\benters\b[^.\n]*\.?(?: If you (?:do|don.t), [^.\n]*\.?)?|[^.\n]*\benters tapped\b[^\n]*/gi, '').replace(/^\(?\{[^:\n]*: Add [^\n]*/gim, '');

/** May a teammate who shares your life still block (an untapped creature, and none of theirs blocks yet)? */
export function mateMayBlock(state, myName) {
  const v = state?.variant, blocking = new Set((state?.combat || []).flatMap(c => (c.blockedBy || []).map(b => b.id ?? b)));
  return !!v?.sharedLife && (state.players || []).some(p => p.name !== myName && (v.allies || []).includes(p.name)
    && !(p.battlefield || []).some(c => blocking.has(c.id)) && (p.battlefield || []).some(c => (c.types || []).includes('Creature') && !c.tapped));
}

/**
 * What this combat does to you with these blocks. A creature's damage: double strike hits twice, infect is poison, toxic adds
 * poison, a commander's hit adds to its 21. The server's numbers count where it sends them (c.hits, the block options): what is
 * only likely is shown, what is certain (sure) may be called lethal.
 *   combat, me (your player), myName, blockersOf (as in fight), card(id), opt(blocker, attacker), mine(id): you control it,
 *   player(name), all (every card in play), poisonMax, mateBlocks: a teammate who shares your life may still
 *   declare blockers, watching: these aren't your blocks, so only who dies is told
 * -> {unblocked, trample (all that comes through blocks), past (the part of it "as though it weren't blocked"), poison, gain, cmd: {id, total}|null, planeswalkers: Map(card -> [shown, sure]), team, lethal, dies,
 *     maybeLethal: not lethal for sure, but the numbers reach it; moved: damage meant for your blockers that may be dealt to you; doubt: only the server knows why, drain: life you may lose once blocks are declared (afflict); grown: damage that may come on top (rampage); shaky: they don't, but a creature that sizes others dies with the
 *     first-strike damage}
 * lethal is said only when you die even if every doubt goes your way; never together with maybeLethal or shaky. Only maybeLethal with
 * me.lethalDoubt (the server: a spell from earlier changes what happens at blocks), and with me.lethalDoubtFirst (something may change
 * between the two hits) when a creature with first or double strike fights in these blocks; doubt tells it.
 */
export function damageToYou({ combat = [], me, myName, blockersOf, card, opt = () => null, mine, player = () => null, all = [], poisonMax = 10, watching = false, mateBlocks = false }) {
  const textOf = c => String(c?.text || c?.oracleText || '');
  // emblems count too (Puresteel Angel's); whose card it is decides whom its "you" means (with a team: anybody's may be yours)
  const mineToo = new Set([...(me?.command || []), ...(me?.battlefield || [])]);
  all = [...all, ...(me?.command || []).filter(x => (!x.commander || /command zone|eminence/i.test(textOf(x))) && !all.some(c => c === x || c.id != null && c.id === x.id))];
  const shared = mateBlocks || combat.some(c => c.hitsTeam) || me?.poisonToLose > 10, own = c => shared || c.id == null || mine(c.id) || mineToo.has(c);
  // a creature that survives its death in combat: a shield counter, umbra armor (regeneration takes it out of combat)
  const saves = id => {
    const c = card(id);
    return !!c && (Object.keys(c.counters || {}).some(k => /^shield$/i.test(k))
      || all.some(x => x.attachedTo === id && (x.keywords || []).some(k => /^(umbra|totem) armor/i.test(k))));
  };
  const gainOff = (me?.lifeCant || []).includes('gain') || all.some(c => /would gain life|can.t gain life/i.test(textOf(c)));   // Tainted Remedy: it might be a loss
  const theirs = c => (c.blockedBy || []).map(b => b.id ?? b).filter(id => !mine(id));   // another player's declared blockers
  // a blocked band is blocked as a whole; its player shares out the blockers' damage, so who of it dies isn't known
  const bands = bandsOf(combat), fought = withBands(blockersOf, bands);
  const at = new Map(combat.map(c => [c.id, c]));
  const { dies, first, gain } = fight(fought, card, opt, { saves,
    others: aid => !!at.get(aid) && theirs(at.get(aid)).length > 0,
    yours: bid => !gainOff && mine(bid),
    doubt: combat.some(c => { const t = theirs(c); return t.length > 0 && [c.id, ...t].some(id => strikesFirst(card(id))); }) });
  for (const id of bands.flat()) dies.delete(id);
  const out = { unblocked: 0, trample: 0, past: 0, poison: 0, gain, cmd: null, planeswalkers: new Map(), team: false, lethal: false, maybeLethal: false, moved: 0, drain: 0, grown: 0, dies, shaky: false };
  if (watching) return out;

  const full = new Map(fought);
  for (const c of combat) if (theirs(c).length) full.set(c.id, [...new Set([...(full.get(c.id) || []), ...theirs(c)])]);
  const power = id => Math.max(0, at.get(id)?.hitPower ?? card(id)?.power ?? at.get(id)?.power ?? 0);
  // Defensive Formation: you divide the damage of the creatures attacking you among their blockers
  const formation = all.some(c => mine(c.id) && /you assign the combat damage of each creature attacking you/i.test(textOf(c)));
  const divided = id => formation && at.get(id)?.attacking === myName || (full.get(id) || []).some(b => has(card(b), 'banding'));
  const through = trampleThrough(full, card, power, opt, first, saves, id => formation && at.get(id)?.attacking === myName);
  const hitOf = (c, n) => {
    if (n <= 0) return [0, 0];
    if (!c.hits) return [n, n];
    const r = c.hits.find(h => h[0] === n);
    return r ? [r[1], r[2]] : [n, Math.max(0, ...c.hits.filter(h => h[0] < n).slice(-1).map(h => h[2]))];
  };
  const pwOf = c => c.attacking !== myName && c.attackingId != null ? (me?.battlefield || []).find(x => x.id === c.attackingId && x.loyalty != null) : null;
  const atYou = c => c.attacking === myName || !!c.hitsTeam;
  const pairs = [...full].flatMap(([aid, bl]) => bl.map(bid => [aid, bid])), kwText = c => `${textOf(c)}\n${(c?.keywords || []).join('\n')}`;
  // a creature that isn't fighting: "whenever Wall of Frost blocks" doesn't happen
  const fighting = new Set([...at.keys(), ...pairs.map(p => p[1])]);
  const blockText = c => {
    if (fighting.has(c.id) || !has(c, 'defender') && c.power == null) return kwText(c);
    const names = ['this creature', c.name, String(c.name || '').split(',')[0]].filter(Boolean).map(n => n.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|');
    return textOf(c).replace(new RegExp(`\\bwhen(?:ever)? (?:${names}) (?:attacks or |becomes |blocks or )?(?:becomes )?block[^\\n]*`, 'gi'), '').replace(/^bushido\b[^\n]*/gim, '');
  };
  /** May the first-strike damage kill or shrink this creature? */
  const mayFall = (id, foes) => foes.filter(([f]) => strikesFirst(card(f))).reduce((n, [f, h]) => {
    const x = card(f), hit = !h ? powerOf(x) : h[1] !== h[2] ? Infinity : h[1];
    if (hit <= 0) return n;
    return has(x, 'infect') || has(x, 'wither') || !has(card(id), 'indestructible') && has(x, 'deathtouch') ? Infinity : n + (has(card(id), 'indestructible') ? 0 : hit);
  }, 0) >= Math.max(1, toughLeft(card(id)));
  const fallen = new Set([...new Set(pairs.map(p => p[1]))].filter(b => mayFall(b, pairs.filter(p => p[1] === b).map(([a]) => [a, row(opt(b, a)?.hitBlocker)])))), lost = fallen.size > 0;   // blockers
  const fell = lost || [...full].some(([aid, bl]) => mayFall(aid, bl.map(b => [b, row(opt(b, aid)?.hitAttacker)])));
  const anyFirst = [...at.keys(), ...pairs.map(p => p[1])].some(id => strikesFirst(card(id)));
  const loose = anyFirst && (fell || all.some(c => MOVES.test(settled(textOf(c)))));   // the regular damage isn't certain
  const early = mateBlocks || all.some(c => (own(c) ? SAVES : SAVES_ALL).test(textOf(c)) || (pairs.length || /isn.t blocked|unblocked/i.test(textOf(c))) && BLOCKS.test(blockText(c)));   // no damage is certain
  // the most life your side's lifelink blockers may gain; gain (above) is only what is certain
  const most = [0, 0], twisted = all.some(c => /would gain life/i.test(textOf(c)));   // (doubled, or a loss: it can't be told)
  if (!(me?.lifeCant || []).includes('gain')) for (const b of new Set(pairs.filter(([a, b]) => mine(b) || atYou(at.get(a) || {})).map(p => p[1]))) {
    if (!has(card(b), 'lifelink')) continue;
    const n = Math.max(powerOf(card(b)), ...pairs.filter(p => p[1] === b).map(([a]) => row(opt(b, a)?.hitAttacker)?.[1] ?? 0));
    for (const s of hitSteps(card(b))) most[s] += twisted ? Infinity : n;
  }
  const sum = () => ({ life: [0, 0], poison: 0, cmd: new Map() }), sureSum = sum(), shownSum = sum(), grown = [0, 0];   // grown: damage that may come on top
  for (const c of combat) {
    const pw = pwOf(c);
    if (!atYou(c) && !pw) continue;   // (D-211: an attack on a teammate who shares your life hits you too)
    const a = card(c.id), blocked = full.has(c.id);
    const ignores = !divided(c.id) && (c.asUnblocked ?? a?.asUnblocked ?? textOf(a).split('\n').some(l => /as though (?:it|s?he|they) (?:weren.t|wasn.t|were not) blocked/i.test(l) && !/this turn|:/i.test(l)));   // Thorn Elemental (its text: a server without the field); not when banding lets you divide the damage
    const hits = [[0, 0], [0, 0]];   // shown, sure
    for (const s of hitSteps(a)) {
      if (s && first.has(c.id)) continue;   // your first strikers killed it
      const t = through.get(c.id), n = !blocked || ignores ? [power(c.id), power(c.id)] : t ? [t.shown[s], t.sure[s]] : [0, 0];
      hits[s] = [hitOf(c, n[0])[0], early || s && loose ? 0 : hitOf(c, n[1])[1]];
    }
    const shown = hits[0][0] + hits[1][0], sure = hits[0][1] + hits[1][1];
    if (shown <= 0) continue;
    if (pw) { const h = out.planeswalkers.get(pw) || [0, 0]; out.planeswalkers.set(pw, [h[0] + shown, h[1] + sure]); if (has(a, 'trample over planeswalkers') && shown > pw.loyalty) grown[hits[0][0] > 0 ? 0 : 1] += shown - pw.loyalty; continue; }
    const infect = has(a, 'infect');
    if (infect) out.poison += shown; else if (blocked) { out.trample += shown; if (ignores) out.past += shown; } else out.unblocked += shown;
    const toxic = kwOf(a).reduce((n, k) => { const x = /^toxic\D*(\d+)/.exec(k); return x ? n + Number(x[1]) : n; }, 0);
    if (toxic) for (const h of hits) if (h[0] > 0) out.poison += toxic;   // each hit that damages you gives the poison
    for (const [k, S] of [[0, shownSum], [1, sureSum]]) {
      hits.forEach((h, s) => { if (infect) S.poison += h[k]; else S.life[s] += h[k]; if (toxic && h[k] > 0) S.poison += toxic; });
      const n = hits[0][k] + hits[1][k];
      if (a?.commander && n > 0) S.cmd.set(c.id, { n, to: c.hitsTeam ? player(c.attacking) : me });
    }
    if (c.hitsTeam) out.team = true;
  }
  // blocking has its price: afflict and its like take life at once, a trampler may grow (rampage, bushido). Never sure, only a warning
  for (const [aid, bl] of full) {
    const c = at.get(aid), a = card(aid), says = settled(textOf(a)), n = bl.length, kw = k => kwOf(a).reduce((x, w) => x + Number((w.startsWith(k) && /\d+/.exec(w) || [0])[0]), 0);
    if (!c || !n) continue;
    if (atYou(c) || pwOf(c)) out.drain += kw('afflict') || Number((/\bbecomes blocked\b[^.\n]*\bdefending player loses (\d+) life/i.exec(says) || [0, 0])[1]);
    out.drain += Number((/\bbecomes blocked by a creature\b[^.\n]*\bcontroller loses (\d+) life/i.exec(says) || [0, 0])[1]) * bl.filter(mine).length;
    if (!atYou(c) || !has(a, 'trample')) continue;
    const texts = [says, ...all.filter(x => x.id !== aid && !mine(x.id)).map(textOf).filter(x => /\bwhenever (?:an?|the|equipped|enchanted) [^.\n]*\bbecomes blocked\b/i.test(x))].join('\n');
    let more = 0, said = false;
    for (const m of texts.matchAll(/\bbecomes blocked\b([^.\n]*?)\bgets? \+(\d+|x)\/[^.\n]*/gi)) {
      said = true;
      more += (/^x$/i.test(m[2]) ? Infinity : Number(m[2])) * (/beyond the first/i.test(m[0]) ? n - 1 : /for each creature blocking|^ by a /i.test(m[0].slice(15)) ? n : 1) || 0;
    }
    if (!said) more = kw('bushido') + kw('rampage') * (n - 1);
    // what its blockers still soak up comes off first
    // (flanking makes them smaller; one that is only big while it isn't blocking may soak up nothing: The Muckslinger Gang)
    const flank = kwOf(a).filter(k => k.startsWith('flanking')).length, shrinks = all.some(x => /\b(?:isn.t|not|aren.t) (?:attacking or )?blocking\b|\bblocks?\b[^.\n]*\bgets? -\d|\bblocking creatures?\b[^.\n]*\bgets? -\d/i.test(textOf(x).replace(/\([^)]*\)/g, '')));
    const soaks = less => has(a, 'deathtouch') ? n : bl.reduce((x, b) => x + Math.max(0, toughLeft(card(b)) - (has(card(b), 'flanking') ? 0 : less)), 0), extra = Math.max(0, power(aid) + more - (shrinks ? 0 : soaks(flank))) - Math.max(0, power(aid) - soaks(0));
    if (extra > 0) for (const s of hitSteps(a)) if (has(a, 'infect')) shownSum.poison += extra; else grown[s] += extra;
  }
  // what else happens once blocks are declared: an unblocked creature grows or takes life (Murk Dwellers, Keeper of Tresserhorn),
  // a blocked one hits you (Assembled Alphas), blocking itself does (Heat of Battle). Never sure either
  const count = (n, l) => /^x$/i.test(n) || /\bfor each\b/i.test(l) ? Infinity : Number(n);
  for (const c of combat) {
    if (!atYou(c)) continue;
    const a = card(c.id), bl = full.get(c.id) || [], own = textOf(a).split('\n');
    const lines = [...own, ...all.filter(x => x.id !== c.id && !mine(x.id)).flatMap(x => textOf(x).split('\n')).filter(l => /\bwhenever (?:an?\b|[^.]*?\b(?:equipped|enchanted) creature\b)[^.]*\b(?:isn.t|becomes) blocked\b/i.test(l))];
    if (!bl.length) for (const l of lines) {
      const g = /\bisn.t blocked\b[^.]*\bgets? \+(\d+|x)\//i.exec(l), d = /\bisn.t blocked\b[^.]*\bdefending player loses (\d+|x) life/i.exec(l);
      if (g) { const n = count(g[1], l); for (const s of hitSteps(a)) if (has(a, 'infect')) shownSum.poison += n; else grown[s] += n; }
      if (d) out.drain += count(d[1], l);
      if (/\bisn.t blocked\b[^.]*\bdefending player gets a poison counter/i.test(l)) shownSum.poison += 1;
    } else for (const l of lines) {
      const d = /\bbecomes blocked\b[^.]*?\b(\d+) damage to (defending player|that creature.s controller)/i.exec(l);
      if (d) out.drain += Number(d[1]) * (/^def/i.test(d[2]) ? 1 : bl.filter(mine).length);
    }
  }
  const mineBlocking = new Set([...full.values()].flat().filter(mine)).size;
  if (mineBlocking) for (const x of all) {
    const d = /\bwhenever a creature\b[^,.]*\bblocks,[^.]*?(?:\b(\d+) damage to (?:that creature.s|its) controller|\bcontroller loses (\d+) life)/i.exec(textOf(x));
    if (d) out.drain += Number(d[1] || d[2]) * mineBlocking;
  }
  /** What looks safe may not be: damage meant for your blocker comes to you, or what keeps you alive goes first or has its price. */
  const mayStillDie = () => {
    const [a, b] = [out.drain + shownSum.life[0] + grown[0], shownSum.life[1] + grown[1]], infect = all.some(c => /\b0 or less life, all damage is dealt to you as though its source had infect/i.test(textOf(c)));
    // Sivvi's Valor: the server says the blocker takes less; when nothing on the blocker or in play explains it, it may be dealt to you
    const guarded = id => kwOf(card(id)).some(k => k.startsWith('protection')) || card(id)?.preventNext > 0 || Object.keys(card(id)?.counters || {}).some(k => /^shield$/i.test(k)) || all.some(c => /\bprevent/i.test(textOf(c)));
    for (const [aid, bid] of pairs) {
      const r = row(opt(bid, aid)?.hitBlocker), c = at.get(aid);
      if (r && r[1] < r[0] && !guarded(bid) && !(c.hits && hitOf(c, power(aid))[0] < power(aid))) out.moved += (r[0] - r[1]) * hitSteps(card(aid)).length;
    }
    const due = [a, b + out.moved];
    if (!me?.cantLoseLife) return out.moved > 0 && deadly(me, due, 0, poisonMax, gain);
    // Worship when your only creature dies first; a card you lose by at 0 life (Lich); Phyrexian Unlife: damage at 0 life is poison
    const price = all.some(c => /\bhaving 0 or less life\b[^]*\byou lose the game\b/i.test(textOf(c)));
    // what keeps you alive, and whether it may be gone after the first strike: it dies itself, or Worship has no creature left. Used
    // up by the first hit (The Golden Throne) counts too. Not known what it is: any blocker's death may be it
    const known = all.filter(c => own(c) && /\blife total (?:can.t|doesn.t)|\b(?:can.t|don.t) lose\b|\blose the game\b|\breduce your life total\b/i.test(textOf(c)));
    const gone = lost && (!known.length || known.some(k => fallen.has(k.id) || fallen.has(k.attachedTo) || /if you control/i.test(textOf(k))));
    const again = me.savedOnce && a >= me.life && due[1] > 0 && !all.some(c => own(c) && /equal to your starting life total/i.test(textOf(c)));   // (Exquisite Archangel: back at full life)
    // Worship only stops damage, not the life blocking costs
    const paid = out.drain > 0 && !(me.lifeCant || []).includes('lose') && all.some(c => /\bdamage that would reduce your life total\b/i.test(textOf(c)));
    const poison = !infect ? 0 : me.life <= 0 ? a - out.drain + due[1] : me.life <= a ? due[1] : 0;
    return paid && deadly({ ...me, cantLoseLife: false }, [out.drain], 0, poisonMax) || (gone || price || again) && deadly({ ...me, cantLoseLife: false }, due, 0, poisonMax, gain)
      || gone && (!!cmdOf(shownSum, true) || deadly({ ...me, poisonNotSure: false }, [0, 0], shownSum.poison, poisonMax)) || poison > 0 && deadly(me, [0, 0], shownSum.poison + poison, poisonMax);
  };
  const cmdOf = (S, unsure = false) => {   // unsure: something keeps you from losing by it, for now
    let kills = null;
    if (me?.commanderDamageKills || unsure && me?.commanderDamageNotSure) for (const [id, { n, to }] of S.cmd) {
      const total = ((to?.commanderDamage || []).find(x => x.id === id)?.damage || 0) + n;
      if (total >= 21) kills = { id, total };
    }
    return kills;
  };
  out.cmd = cmdOf(sureSum);
  const certain = deadly(me, sureSum.life, sureSum.poison, poisonMax, most, Math.ceil) || !!out.cmd;
  out.doubt = !!me?.lethalDoubt || !!me?.lethalDoubtFirst && [...combat.map(c => c.id), ...[...full.values()].flat()].some(id => strikesFirst(card(id)));
  out.lethal = certain && !out.doubt;
  // (life lost for blocking goes first, before any damage or gain)
  const likely = [out.drain, shownSum.life[0] + grown[0], shownSum.life[1] + grown[1]];
  out.maybeLethal = !out.lethal && (certain || deadly(me, likely, shownSum.poison, poisonMax, early ? [0, 0, 0] : [0, gain[0], loose ? 0 : gain[1]]) || !!cmdOf(shownSum));
  if (!out.lethal && !out.maybeLethal) out.maybeLethal = mayStillDie();
  out.grown = grown[0] + grown[1];
  out.shaky = !out.lethal && !out.maybeLethal && [...first].some(id => sizesOthers(textOf(card(id))));
  return out;
}

/**
 * 0.3.3: is this much sure damage and poison the end for you? The server knows what changes that: cantLoseLife (Worship),
 * lethalDamage (less than your life does it: Bloodletter of Aclazotz), poisonToLose (15 for a team), poisonNotSure (Melira).
 * life and gain: [with the first-strike damage, with the regular damage]; life gained later than the deadly hit doesn't help.
 * round: Math.ceil when it has to be sure (Bloodletter: at 10 life, 1 life gained outlives 5 damage).
 */
export function deadly(me, life, poison, poisonMax, gain = [0, 0], round = Math.floor) {
  if (!me) return false;
  const limit = me.lethalDamage ?? me.life, worth = me.life > 0 ? Math.min(1, limit / me.life) : 1;
  let hurt = 0, got = 0, dead = false;
  life.forEach((n, i) => { hurt += n; got += gain[i] || 0; if (n > 0 && hurt >= limit + round(got * worth)) dead = true; });
  return dead && !me.cantLoseLife
    || poison > 0 && !me.poisonNotSure && (me.poison || 0) + poison >= (me.poisonToLose ?? poisonMax);
}

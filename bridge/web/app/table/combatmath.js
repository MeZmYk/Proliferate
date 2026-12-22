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
 * opt(blockerId, attackerId) -> the block option (its hit fields). First and double strike in two steps; damage in one step is
 * simultaneous.
 */
export function whoDies(blockersOf, card, opt = () => null) {
  const dies = new Set();
  for (const [aid, bl] of blockersOf) {
    const a = card(aid); if (!a) continue;
    const aPow = powerOf(a), aDt = has(a, 'deathtouch'), aInd = has(a, 'indestructible'), tramples = has(a, 'trample');
    const bLeft = new Map(bl.map(bid => [bid, toughLeft(card(bid))]));
    let aTaken = 0, aDt2 = false, aDead = false;
    const step = first => {
      const deadBefore = new Set(dies);
      const aHits = !aDead && (first ? strikesFirst(a) : strikesRegular(a));
      const alive = bl.filter(bid => card(bid) && !deadBefore.has(bid));
      for (const bid of alive) {
        const b = card(bid);
        if (!(first ? strikesFirst(b) : strikesRegular(b))) continue;
        const h = row(opt(bid, aid)?.hitAttacker), n = h ? h[2] : powerOf(b);
        aTaken += n;
        if (n > 0 && has(b, 'deathtouch')) aDt2 = true;
      }
      if (aHits && alive.length === 1) {
        // one blocker takes the whole hit; a trampler may assign it only its lethal damage, so what prevention leaves of that
        // counts, not what it leaves of the whole
        const bid = alive[0], h = row(opt(bid, aid)?.hitBlocker), need = aDt ? 1 : bLeft.get(bid);
        const full = h ? h[0] : aPow, over = tramples && full > need ? full - need : 0;
        const n = h ? (h[2] < h[0] ? Math.max(0, h[2] - over) : h[2]) : aPow;
        if (full > 0 && n >= need && !has(card(bid), 'indestructible')) dies.add(bid);
        else bLeft.set(bid, bLeft.get(bid) - n);
      } else if (aHits) {
        // several blockers share it: the plain numbers (the fields are for the whole amount), and no skull on a blocker whose
        // damage is partly or wholly prevented
        let rest = aPow;
        for (const bid of alive) {
          if (rest <= 0) break;
          if (has(card(bid), 'indestructible')) continue;
          const h = row(opt(bid, aid)?.hitBlocker), less = h && h[2] < h[0];
          const need = aDt ? 1 : bLeft.get(bid);
          if (rest >= need) { if (!less) dies.add(bid); rest -= need; } else { if (!less) bLeft.set(bid, bLeft.get(bid) - rest); rest = 0; }
        }
      }
      if (!aInd && ((aTaken >= toughLeft(a) && aTaken > 0) || aDt2)) aDead = true;
    };
    if (strikesFirst(a) || bl.some(bid => strikesFirst(card(bid)))) step(true);
    step(false);
    if (aDead) dies.add(aid);
  }
  return dies;
}

/**
 * The damage a blocked trampler assigns to the player in each combat damage step: {shown: [..], sure: [..]}. The blockers must
 * be assigned lethal damage once in all, over both hits of a double striker (a 3/3 into a 0/5 deals 0 then 1, not 3); with one
 * blocker the server's number says whether the first hit already killed it (doubled: 0 then 3).
 */
export function trampleSteps(card, power, blockers, opts = []) {
  const deathtouch = has(card, 'deathtouch'), twice = has(card, 'double strike');
  const soak = blockers.reduce((sum, b) => sum + (deathtouch ? 1 : toughLeft(b)), 0);
  const first = Math.max(0, power - soak);
  if (!twice) return { shown: [first], sure: [first] };
  const h = blockers.length === 1 ? row(opts[0]?.hitBlocker) : null;
  if (!h) { const s = [first, Math.min(power, Math.max(0, 2 * power - soak))]; return { shown: s, sure: s }; }
  const second = n => {
    const done = n < h[0] ? Math.max(0, n - first) : n;   // what is left of the part assigned to the blocker
    if (deathtouch && done > 0) return power;
    return Math.max(0, power - Math.max(0, soak - done));
  };
  return { shown: [first, second(h[1])], sure: [first, second(h[2])] };
}

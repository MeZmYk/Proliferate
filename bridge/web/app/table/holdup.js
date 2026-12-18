// R26 mana: "Keep mana open for this card". Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Play-tester: "in U/B, auto-pay paid the generic with my Islands, so no Counterspell". The server's auto-pay (SmartPay)
// already keeps your instants and flash cards castable without asking; this pins any other card of your hand too (a
// sorcery-speed answer you want next turn, an activated ability's card...). One checkbox in the card's details (right-click
// a card in your hand), a small badge on the card while it is pinned. No question on any cast: the payment preview says
// what stays open ("Keeps open: Island ×2 for Counterspell"), or, when no way to pay keeps it, "This leaves you unable to
// cast Counterspell" before you accept (auto-pay then waits for you even when it would pay at once).
// Sent as {"type":"settings","smartStops":{"holdUp":[ids]}} (server: SmartStops.holdUp); one game only, never saved.

import { isLand } from './util.js';

const CSS_HREF =new URL('./holdup.css', import.meta.url).href;

export function createHoldUp(ctx) {
  if (!document.querySelector('link[data-tw-holdup]')) {   // its own sheet, once per document
    const l = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: CSS_HREF });
    l.setAttribute('data-tw-holdup', '');
    document.head.append(l);
  }
  const pinned = new Map();   // card id -> name

  const handOf = () => ctx.player?.(ctx.me)?.hand || [];
  const send = () => { if (ctx.me) ctx.send({ type: 'settings', smartStops: { holdUp: [...pinned.keys()] } }); };

  /** Cards in your hand that can be pinned: not lands (they make mana, they don't spend it). */
  function canPin(c) {
    if (!c || c.id == null) return false;
    const inHand = handOf().find(x => x.id === c.id);
    return !!inHand && (!isLand(inHand) || (inHand.types || []).length > 1);   // a land: only a modal / creature land
  }

  function set(c, on) {
    if (!c || c.id == null) return;
    if (on) pinned.set(c.id, c.name || 'this card'); else pinned.delete(c.id);
    send();
    mark();
    ctx.toast?.(on ? `Auto-pay keeps mana open for ${c.name}` : `${c.name}: no longer kept open`);
  }

  /** The pinned badge on your hand cards (after each hand render); cards that left your hand are dropped. */
  function mark() {
    const hand = handOf();
    if (!ctx.state) return;
    let gone = false;
    for (const id of [...pinned.keys()]) if (!hand.some(c => c.id === id)) { pinned.delete(id); gone = true; }
    if (gone) send();
    for (const c of hand) {
      const e = ctx.cards?.cardEls?.get(c.id);
      if (!e) continue;
      const on = pinned.has(c.id);
      e.classList.toggle('tw-holdup', on);
      if (on) e.dataset.holdup = `Mana kept open for ${c.name}`; else delete e.dataset.holdup;
    }
  }

  /** The details panel's checkbox (inspect.js), or '' for a card that can't be pinned. */
  function detailsHtml(c, esc) {
    if (!canPin(c)) return '';
    return `<h4>Mana</h4><label class="tw-check"><input type="checkbox" class="tw-holdup-pin" ${pinned.has(c.id) ? 'checked' : ''}> Keep mana open for ${esc(c.name)} <i class="tw-dim">(auto-pay leaves the lands it needs untapped)</i></label>`;
  }
  function bindDetails(box, c) {
    const i = box.querySelector('.tw-holdup-pin');
    if (i) i.onchange = () => set(c, i.checked);
  }

  /** The game is over: nothing pinned (the server's pins end with its game). */
  function clear() { pinned.clear(); }

  return { has: id => pinned.has(id), set, mark, clear, detailsHtml, bindDetails, ids: () => [...pinned.keys()] };
}

// R27 touch: the table's touch interaction model (phones, tablets, any finger). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// See docs/MOBILE-TOUCH.md. A mouse never reaches any of this: every entry point checks that the press was a finger,
// so the desktop (hover preview, click to play, right-click to inspect) is unchanged.
//
//   desktop                         touch
//   hover a card (preview)          tap a card: it "lifts": a big preview centred above your hand, with its actions
//   click a playable card           tap the lifted card again, tap its Play / Cast button, or drag it up onto the board
//   click a permanent's ability     tap the permanent: its abilities as big buttons under the preview
//   right-click (details panel)     long-press (inspect.js calls ctx.touchLongPress)
//   click a target / attacker /     one tap, as before: those are already a deliberate step, and the long-press
//   blocker / land while paying     still reads the card
// A lifted card never plays from a stray touch: a tap anywhere else only puts it back (the tap itself does nothing
// more, except on another card of your hand, which lifts that one instead).

import { el, esc, icon, manaPips, priceHtml, shortLabel, taxWords, extraWords, manaIn, cleanForge } from './util.js';
import { grantWords, whyCant, cardWhy, rowWhy, onlyNote } from './casting.js';
import { cachedUrl, imageUrl, largeUrl } from './images.js';

const CSS_HREF = new URL('./touch.css', import.meta.url).href;
const HINT_KEY = 'tw.touch.hints';   // the "tap again or drag up" line shows for the first few lifts only

/**
 * What a lifted card's button says about the price: the cost and the commander tax in it. 0.3.3: the server sends the full
 * price and marks the tax (commanderTax, commanderTaxLife): then nothing is added here (it was counted twice). Without a
 * mark (an older server sends the printed cost) the tax of a commander in the command zone is added, as before.
 */
export function priceOf(o, c, tax) {
  const cost = o.cost && o.cost !== 'no cost' ? String(o.cost) : '';
  if (o.commanderTax || o.commanderTaxLife || o.costNow) return { cost, note: taxWords(o) };
  if (!tax || o.kindOf !== 'spell' || o.altCost || o.altCostText || !cost) return { cost, note: '' };
  const norm = x => String(x || '').replace(/\s+/g, '').toUpperCase();
  if (c.manaCost && norm(c.manaCost) !== norm(cost)) return { cost, note: '' };   // the server already counts it
  const m = /^\{(\d+)\}/.exec(cost);
  return { cost: m ? `{${Number(m[1]) + tax}}${cost.slice(m[0].length)}` : `{${tax}}${cost}`, note: `with commander tax +${tax}` };
}

/** The words under a lifted card's button: which way to cast it this is, and what it costs besides the mana symbols. */
export function optDetail(o, twins) {
  if (o.kindOf === 'spell' || o.kindOf === 'land') {
    const alt = o.altCostText ? `instead pay ${cleanForge(String(o.altCostText).replace(/^\s*pay\s+/i, '')).replace(/,\s*([A-Z])/g, (m, c) => `, ${c.toLowerCase()}`)}` : o.altCost ? String(o.altCost).replace(/([a-z])([A-Z])/g, '$1 $2') : '';
    const from = o.zone && o.zone !== 'Hand' ? `from ${String(o.zone).toLowerCase() === 'command' ? 'the command zone' : String(o.zone).toLowerCase()}` : '';   // R29 (p5)
    return [alt || (twins && !o.face ? (o.cost && o.cost !== 'no cost' && manaIn(o.costNow || o.cost).every(x => x === '{0}') ? 'no mana' : 'normal cost') : ''), extraWords(o), from].filter(Boolean).join(' · ');
  }
  return String(o.ability || shortLabel(o.label)).replace(/^\s*(?:\{[^}]+\}\s*,?\s*)+:\s*/, '');   // R30 (p3): the pips already say the cost
}

export function createTouch(ctx, { root, signal }) {
  if (!document.querySelector('link[data-tw-touch]')) {   // its own sheet, once per document (like holdup.css)
    const l = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: CSS_HREF });
    l.setAttribute('data-tw-touch', '');
    document.head.append(l);
  }
  const sheet = el('div', 'tw-lift');
  sheet.hidden = true;
  sheet.setAttribute('role', 'dialog');
  sheet.setAttribute('aria-modal', 'false');
  root.append(sheet);

  let lifted = null;          // {id, e, seq}
  let lastTouchAt = 0;        // the last press by a finger (a click event without pointerType falls back to it)
  let swallowUntil = 0;       // the tap that put a lifted card back does nothing else
  let openedAt = 0;           // when the sheet opened (its buttons ignore a touch in the first 350 ms)

  const isFinger = t => t === 'touch' || t === 'pen';
  root.addEventListener('pointerdown', ev => { if (isFinger(ev.pointerType)) lastTouchAt = Date.now(); }, { capture: true, passive: true, signal });
  /** True when this event comes from a finger (never for a mouse). */
  function touchEv(ev) {
    if (!ev) return false;
    if (ev.pointerType) return isFinger(ev.pointerType);
    return Date.now() - lastTouchAt < 900;   // an older WebView's click (a MouseEvent) right after a finger's press
  }

  const zoneOf = e => e.closest('.tw-hand') ? 'hand' : e.closest('.tw-me-cmd') ? 'cmd' : e.closest('.tw-playzone') ? 'tray'
    : e.closest('.tw-stack') ? 'stack' : e.closest('.tw-field, .tw-opp, .tw-myfield') ? 'field' : 'other';
  const optsFor = (d, id) => !d || d.kind !== 'priority' ? [] : d.options.filter(o => o.card && (o.card.id === id || ctx.pileMembers(id).includes(o.card.id)));
  /** The options a lifted card offers (mana abilities only when auto-pay is off, as the desktop click). */
  const realOpts = (d, id) => { const o = optsFor(d, id); return ctx.decide.handMana(d) ? o : o.filter(x => x.outlet || !x.mana && x.kindOf !== 'mana'); };   // outlet: fb-0151 (decide.js)

  /**
   * table.js activate(): a tap on a table card. Returns true when the touch model took it (lifted the card, played the
   * lifted card); false = do what the desktop click does (targets, attackers, blockers, payment, tapping lands).
   */
  function intercept(e, ev) {
    if (!touchEv(ev)) return false;
    if (Date.now() < swallowUntil) return true;          // the release of the tap that put a card back (R2-14 fallback)
    if (ctx.arrows?.aiming || ctx.dragging) return false;
    const d = ctx.decision;
    if (d && d.kind !== 'priority') return false;         // a question that is answered by tapping cards: one tap acts
    if (ctx.isOut && ctx.isOut()) return false;
    const id = Number(e.dataset.cid);
    if (!Number.isFinite(id)) return false;
    if (lifted && lifted.id === id) { secondTap(); return true; }
    const zone = zoneOf(e);
    const all = optsFor(d, id), real = realOpts(d, id);
    if (zone === 'field' && d) {
      const c = ctx.findCard(id);
      // a mana source tapped by hand (auto-pay off) and its untap (Forge's undo of that tap): one tap, as on the desktop
      if (!real.some(o => !o.mana && o.kindOf !== 'mana') && all.some(o => o.mana || o.kindOf === 'mana') && ctx.decide.handMana(d)) return false;
      if (c?.tapped && d.undo?.can && d.undo.label === `Tap ${c.name} for mana`) return false;
    }
    open(e, id);
    return true;
  }

  /** The lifted card tapped again (or its big image): its one way to play, else the buttons say there's a choice. */
  function secondTap() {
    if (!lifted) return;
    const d = ctx.decision;
    if (!d) { const id = lifted.id; close(); ctx.decide.onCardClick(id, {}); return; }   // waiting: queued like a desktop click
    const real = realOpts(d, lifted.id);
    const ok = real.filter(o => o.affordable !== false);
    if (real.length === 1 && ok.length === 1 && !real[0].outlet) { play(real[0]); return; }
    if (!real.length) { close(); return; }                // just reading: a tap puts it back
    const acts = sheet.querySelector('.tw-lift-acts');    // several ways (or "not enough mana"): pick one of the buttons
    if (acts) { acts.classList.remove('tw-lift-nudge'); void acts.offsetWidth; acts.classList.add('tw-lift-nudge'); }
  }

  function play(o) {
    const id = lifted?.id;
    const seq = lifted?.seq;
    close();
    if (ctx.decision?.seq !== seq) { ctx.toast('The game moved on: tap the card again'); return; }
    ctx.pickOption(o.id, id);
  }

  const optWhat = o => o.outlet ? 'Use for mana' : o.mana || o.kindOf === 'mana' ? 'Tap for mana' : o.kindOf === 'spell' ? (o.face ? `Cast ${o.face}` : 'Cast')
    : o.kindOf === 'land' ? (o.face ? `Play ${o.face}` : 'Play land') : 'Activate';
  function open(e, id) {
    const c = ctx.findCard(id) || e._card;
    if (!c) return;
    ctx.inspect?.hide?.();
    ctx.inspect?.closePin?.();
    if (lifted?.e && lifted.e !== e) lifted.e.classList.remove('tw-lifted');
    lifted = { id, e, seq: ctx.decision?.seq };
    openedAt = performance.now();
    e.classList.add('tw-lifted');
    fill();
    sheet.hidden = false;
    sheet.classList.remove('tw-in'); void sheet.offsetWidth; sheet.classList.add('tw-in');
    place();
    try { navigator.vibrate?.(8); } catch { /* not allowed */ }
  }

  function fill() {
    if (!lifted) return;
    const d = ctx.decision, id = lifted.id;
    const c = ctx.findCard(id) || lifted.e._card;
    const real = realOpts(d, id);
    const zone = zoneOf(lifted.e);
    // why it can't be played now (decide.js data-why on hand / command zone cards, the tray's wrapper), or the server's reason
    const why = lifted.e.dataset.why || lifted.e.closest('.tw-pz-item')?.dataset.why
      || (real.length && real.every(o => o.affordable === false) ? (cardWhy(real) || 'Not enough mana') : '');
    const url = cachedUrl(c);
    if (!url && c.name) imageUrl(c).then(u => { if (u && lifted?.id === id) { fill(); place(); } });
    const text = ctx.inspect?.textFor ? ctx.inspect.textFor(c) : (c.text || '');
    const img = url ? `<img src="${esc(largeUrl(url))}" alt="${esc(c.name || '')}" draggable="false">`
      : `<div class="tw-lift-frame"><b>${esc(c.name || 'Face-down card')}</b>${manaPips(c.manaCost || '')}<i>${esc(ctx.cards.typeLine(c))}</i><p>${esc(text).slice(0, 400)}</p></div>`;
    const kinds = new Map();
    for (const o of real) kinds.set(o.kindOf, (kinds.get(o.kindOf) || 0) + 1);
    // R29 (M15): your commander's Cast shows what it really costs: its mana cost plus the commander tax (priceOf;
    // the box's tax caption is hidden on a phone)
    const cm = zone === 'cmd' ? (ctx.player(ctx.me)?.commanders || []).find(m => m.id === id) : null, tax = cm?.taxLife > 0 ? 0 : cm?.tax || 0;
    const costOf = o => priceOf(o, c, tax).cost;
    const btns = real.map((o, i) => {
      const un = o.affordable === false;
      const det0 = optDetail(o, kinds.get(o.kindOf) > 1);
      const det = [det0, grantWords(o), priceOf(o, c, tax).note, un ? rowWhy(o, real, why) : ''].filter(Boolean).join(' · ');
      // R31 (8): a spell you can't pay for is not offered on the phone (it went through targeting, then failed): it says why
      // 0.3.3: unless it may work after all (maybe): then it can be tried
      if (onlyNote(o, ctx.phone?.active)) return `<div class="tw-lift-act tw-unaff tw-lift-cant" role="note"><span class="tw-lift-cost">${priceHtml(o, costOf(o))}</span><b>${esc(optWhat(o))}: ${esc(whyCant(o, real))}</b></div>`;
      return `<button type="button" class="tw-lift-act ${un ? 'tw-unaff' : 'tw-lift-go'}" data-i="${i}">`
        + `<span class="tw-lift-cost">${priceHtml(o, costOf(o))}</span>`
        + `<b>${esc(un ? `${optWhat(o)} anyway` : optWhat(o))}</b>${det ? `<span class="tw-lift-det">${esc(det)}</span>` : ''}</button>`;
    }).join('');
    // R30 (m6): only a card you may cast at instant speed (an instant, or flash) can have mana kept for it
    const instantSpeed = (c.types || []).includes('Instant') || (c.keywords || []).some(k => /^flash$/i.test(String(k))) || /\bflash\b/i.test(c.text || '') && !(c.types || []).includes('Land');
    const canHold = zone === 'hand' && instantSpeed && ctx.holdUp && ctx.holdUp.detailsHtml(c, esc) !== '';
    const held = canHold && ctx.holdUp.has(id);
    let hints = 0; try { hints = Number(localStorage.getItem(HINT_KEY)) || 0; } catch { /* private mode */ }
    const playable = real.some(o => o.affordable !== false && (o.kindOf === 'spell' || o.kindOf === 'land')) && zone !== 'field';
    const hint = playable && hints < 4 ? '<div class="tw-lift-hint">Tap the card again or drag it up to play it</div>' : '';
    sheet.setAttribute('aria-label', c.name || 'Card');
    sheet.innerHTML = `<div class="tw-lift-img" role="button" tabindex="-1" aria-label="${esc(c.name || 'Card')}">${img}</div>`
      + `<div class="tw-lift-side">${why ? `<div class="tw-lift-why">${icon('warn')}<span>${esc(why)}</span></div>` : ''}${hint}`
      + `${btns ? `<div class="tw-lift-acts">${btns}</div>` : ''}`
      + `<div class="tw-lift-row">${canHold ? `<button type="button" class="tw-lift-hold${held ? ' tw-on' : ''}" aria-pressed="${held}">${icon(held ? 'check' : 'hold')}<span>${held ? 'Mana saved for it' : 'Save mana for it'}</span></button>` : ''}`
      + `<button type="button" class="tw-lift-more">${icon('eye')}<span>Details</span></button>`
      + `<button type="button" class="tw-lift-x" aria-label="Put it back">${icon('close')}<span>Back</span></button></div></div>`;
    // a quick second touch landing where a button has just appeared (a double tap meant for the card under it) does nothing
    const fresh = () => performance.now() - openedAt < 350;
    sheet.querySelectorAll('.tw-lift-act').forEach(b => b.onclick = ev => { ev.stopPropagation(); if (fresh()) return; const o = real[Number(b.dataset.i)]; if (o) play(o); });
    sheet.querySelector('.tw-lift-img').onclick = ev => { ev.stopPropagation(); if (!fresh()) secondTap(); };
    sheet.querySelector('.tw-lift-more').onclick = ev => { ev.stopPropagation(); const x = ctx.findCard(id) || c; close(); ctx.inspect.openPin(x); };
    sheet.querySelector('.tw-lift-x').onclick = ev => { ev.stopPropagation(); close(); };
    const h = sheet.querySelector('.tw-lift-hold');
    if (h) h.onclick = ev => { ev.stopPropagation(); ctx.holdUp.set(ctx.findCard(id) || c, !ctx.holdUp.has(id)); fill(); place(); };
    if (hint) { lifted.hinted = true; }
  }

  /**
   * One spot, like the desktop preview (owner: "one consistent spot, centred right above the hand"): centred, its bottom
   * edge on the hand's top edge, between the top bar and the hand; never off screen. On a short screen (a phone on its
   * side) the buttons go beside the card instead of under it.
   */
  function place() {
    if (sheet.hidden) return;
    const R = root.getBoundingClientRect();
    const topEl = root.querySelector('.tw-top'), hand = root.querySelector('.tw-hand');
    const top = (topEl ? topEl.getBoundingClientRect().bottom - R.top : 46) + 6;
    const hr = hand && hand.offsetHeight ? hand.getBoundingClientRect() : null;
    // a card of the hand: above the hand; anything else too (one spot), but never lower than the screen
    const bottom = Math.min(R.height - 6, hr ? hr.top - R.top - 6 : R.height - 6);
    const H = Math.max(160, bottom - top), W = R.width - 12;
    const side = W > H * 1.25;   // short and wide: buttons beside the card
    sheet.classList.toggle('tw-lift-row2', side);
    const sideEl = sheet.querySelector('.tw-lift-side');
    // the image: as big as the room left by the buttons allows, at most 300 px wide
    let iw;
    if (side) iw = Math.min(300, (H - 16) * 63 / 88, W * 0.45);
    else {
      sheet.style.setProperty('--lift-w', Math.min(W - 16, 340) + 'px');
      const sideH = sideEl ? sideEl.offsetHeight : 0;
      iw = Math.min(300, W * 0.72, (H - sideH - 26) * 63 / 88);
    }
    iw = Math.max(110, Math.floor(iw));
    sheet.style.setProperty('--lift-img', iw + 'px');
    sheet.style.setProperty('--lift-w', (side ? Math.min(W - 16, iw + 330) : Math.min(W - 16, Math.max(iw + 20, 300))) + 'px');
    sheet.style.maxHeight = H + 'px';
    let sh = sheet.offsetHeight, y = Math.max(top, bottom - sh);
    // a card on the board or your commander stays in sight (like the desktop preview, never drawn over the card it shows):
    // a smaller image below it, or the sheet under the top bar when the card is low; a hand card is below the sheet anyway
    const cr = lifted && !/^(hand|tray)$/.test(zoneOf(lifted.e)) ? lifted.e.getBoundingClientRect() : null;
    if (cr && cr.width) {
      const ct = cr.top - R.top, cb = cr.bottom - R.top;
      if (y < cb && bottom > ct) {
        const below = bottom - cb - 14, above = ct - 14 - top;
        // R29 (B2): beside the card the buttons need their own height too: a room smaller than them does not fit (the
        // first ability button ended above the screen), the sheet then stays in its usual place (a card under it is fine)
        const fit = room => { sheet.style.maxHeight = room + 'px'; const extra = sh - (side ? 0 : iw * 88 / 63); const w2 = Math.floor(side ? Math.min(iw, (room - 16) * 63 / 88) : Math.min(iw, (room - extra) * 63 / 88)); if (w2 >= 110 && (!side || !sideEl || sideEl.scrollHeight <= room - 16)) { sheet.style.setProperty('--lift-img', w2 + 'px'); return true; } sheet.style.maxHeight = H + 'px'; return false; };
        if (below >= above && fit(below)) { sh = sheet.offsetHeight; y = bottom - sh; }
        else if (above > below && fit(above)) { sh = sheet.offsetHeight; y = top; }
      }
    }
    const sw = sheet.offsetWidth;
    sheet.style.left = Math.round((R.width - sw) / 2) + 'px';
    sheet.style.top = Math.round(y) + 'px';
  }

  function close() {
    if (lifted?.hinted) { try { localStorage.setItem(HINT_KEY, String((Number(localStorage.getItem(HINT_KEY)) || 0) + 1)); } catch { /* private mode */ } }
    if (lifted?.e) lifted.e.classList.remove('tw-lifted');
    lifted = null;
    sheet.hidden = true;
    sheet.innerHTML = '';
  }

  // a tap anywhere else puts the card back, and does nothing more (owner: no accidental plays); a tap on another card of
  // your hand / command zone / tray lifts that one instead (a first tap never plays)
  root.addEventListener('pointerdown', ev => {
    if (!lifted || sheet.hidden) return;
    if (ev.target.closest?.('.tw-lift')) return;
    const card = ev.target.closest?.('.tw-card');
    if (card && Number(card.dataset.cid) === lifted.id) return;   // the lifted card: its second tap, or a drag up
    const other = card && /^(hand|cmd|tray)$/.test(zoneOf(card));
    close();
    if (!other) swallowUntil = Date.now() + 700;
  }, { capture: true, signal });
  addEventListener('click', ev => {
    if (Date.now() >= swallowUntil || !root.contains(ev.target)) return;
    swallowUntil = 0;
    ev.preventDefault(); ev.stopPropagation();
  }, { capture: true, signal });
  // a drag (the card dragged up onto the board) or a new question / a card that left its zone: put it back or refresh
  root.addEventListener('pointermove', () => { if (lifted && ctx.dragging) close(); }, { capture: true, passive: true, signal });
  addEventListener('keydown', ev => { if (ev.key === 'Escape' && lifted) { ev.preventDefault(); ev.stopImmediatePropagation(); close(); } }, { capture: true, signal });
  addEventListener('resize', () => place(), { passive: true, signal });

  /** After each render of the table / the question: the lifted card still there? Its buttons follow the new question. */
  function refresh() {
    if (!lifted) return;
    const e = ctx.visibleEl(lifted.id);
    const d = ctx.decision;
    if (!e || !e.isConnected || (d && d.kind !== 'priority') || ctx.arrows?.aiming || (ctx.isOut && ctx.isOut())) { close(); return; }
    if (e !== lifted.e) { lifted.e.classList.remove('tw-lifted'); lifted.e = e; e.classList.add('tw-lifted'); }
    if (lifted.seq !== d?.seq) { lifted.seq = d?.seq; fill(); place(); }
  }

  /** inspect.js: a long press on a card = the right-click: its details panel. */
  ctx.touchLongPress = e => {
    const c = e?._card;
    if (!c || !ctx.inspect?.openPin) return false;
    close();
    ctx.inspect.openPin(ctx.findCard(c.id) || c);
    return true;
  };

  return { intercept, close, refresh, place, get liftedId() { return lifted ? lifted.id : null; } };
}

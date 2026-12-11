// Card inspection in three tiers: hover preview, pinned detail panel, zone viewers. GPL-3.0-or-later.
// Reading a card never pauses or blocks the game.

import { el, esc, icon, manaPips, richText, isCreature, shortLabel } from './util.js';
import { cachedUrl, imageUrl, largeUrl } from './images.js';
import { chosenLines } from './cards.js';   // R15 table-prompts2
import { keywordHtml } from './keywords.js';   // R15 newcomer: Forge's keyword reminders in the details panel

const HOVER_MS = 450;          // QA #12: long enough that sweeping over cards never pops previews

export function createInspector(ctx) {
  const { root } = ctx;
  const preview = root.querySelector('.tw-preview');
  const pin = root.querySelector('.tw-pin');
  const viewer = root.querySelector('.tw-viewer');
  let timer = 0, hovered = null, pinnedId = null;
  const oracle = new Map();          // name -> lookup answer (or pending promise)

  /** Rules text: card.text, then a cached lookup, then the decision options' ability text. */
  function textFor(c) {
    if (c.text) return c.text;
    const o = c.token ? null : oracle.get(c.name);   // R8: a token's text comes only from the engine, never a name lookup
    if (o && o.oracleText) return o.oracleText;
    const opts = (ctx.decision?.options || []).filter(x => x.card?.id === c.id && x.ability && x.ability !== c.name && !/^Play land$/.test(x.ability));
    return opts.map(x => x.ability).join('\n');
  }
  function costFor(c) { return c.manaCost || oracle.get(c.name)?.manaCost || ''; }
  function fetchOracle(c, then) {
    if (!c.name || c.text || c.token || oracle.has(c.name)) return;
    oracle.set(c.name, null);
    ctx.lookup(c.name).then(ans => { oracle.set(c.name, ans && ans.found ? ans : false); then && then(); });
  }

  function detailsHtml(c, full) {
    const text = textFor(c);
    const creature = isCreature(c);
    const parts = [];
    parts.push(`<div class="tw-ins-head"><b>${esc(c.name || 'Face-down card')}</b>${manaPips(costFor(c))}</div>`);
    parts.push(`<div class="tw-ins-type">${esc(ctx.cards.typeLine(c))}</div>`);
    if (text) parts.push(`<div class="tw-ins-text">${richText(text)}</div>`);
    // R15 live-modes: this "else" had come to hang on "if (full)" (the keyword line went in between), so every hover
    // preview read "No rules text." under the card's own rules text
    else parts.push(`<div class="tw-ins-text tw-dim">${oracle.get(c.name) === null ? 'Rules text loading…' : 'No rules text.'}</div>`);
    if (full) { const kw = keywordHtml(c, text); if (kw) parts.push(kw); }   // R15 newcomer: "Flying: This creature can't be blocked…"
    const stats = [];
    if (creature && c.power != null) {
      const bp = c.basePower ?? c.power, bt = c.baseToughness ?? c.toughness;
      stats.push(`<span class="tw-chip">${icon('sword')} ${c.power}/${c.toughness}${(bp !== c.power || bt !== c.toughness) ? ` <i class="tw-dim">(printed ${bp}/${bt})</i>` : ''}</span>`);
    }
    if (c.loyalty != null) stats.push(`<span class="tw-chip">${icon('shield')} Loyalty ${c.loyalty}</span>`);
    if (c.damage) stats.push(`<span class="tw-chip tw-chip-bad">${c.damage} damage marked</span>`);
    for (const [k, v] of Object.entries(c.counters || {})) if (v) stats.push(`<span class="tw-chip">${esc(k.replace('P1P1', '+1/+1').replace('M1M1', '-1/-1'))} counter ×${v}</span>`);
    if (c.tapped) stats.push(`<span class="tw-chip">Tapped</span>`);
    if (c.summoningSick && creature) stats.push(`<span class="tw-chip">${icon('sleep')} Summoning sick</span>`);
    if (c.token) stats.push(`<span class="tw-chip">Token</span>`);
    if (c.commander) {   // R15 live-modes: Oathbreaker games name the role ("Signature spell · Tax +2")
      const cm = ctx.findCommander(c.id);
      stats.push(`<span class="tw-chip tw-chip-acc">${icon('crown')} ${esc(cm?.role || 'Commander')}${cm ? ` · Tax +${cm.tax || 0}${cm.timesCast ? ` · Cast ${cm.timesCast}×` : ''}` : ''}</span>`);
    }
    for (const l of chosenLines(c)) stats.push(`<span class="tw-chip tw-chip-acc" title="${esc(l.full)}">${esc(l.full)}</span>`);   // R15 table-prompts2: chosen / merged / face down
    if (stats.length) parts.push(`<div class="tw-ins-stats">${stats.join('')}</div>`);
    // R9: what is attached, by kind ("Equipped: Sword of X"); in the detail panel the chips preview on hover, open on click
    if (c.attachments?.length) {
      const groups = new Map();
      for (const a of c.attachments) {
        const full = ctx.findCard(a.id) || a;
        const sub = full.subtypes || [];
        const kind = a.kind === 'Aura' || sub.includes('Aura') ? 'Enchanted by' : a.kind === 'Equipment' || sub.includes('Equipment') ? 'Equipped' : sub.includes('Fortification') ? 'Fortified' : 'Attached';
        if (!groups.has(kind)) groups.set(kind, []);
        groups.get(kind).push(`<span class="tw-chip tw-chip-att" data-cid="${a.id}">${icon(kind === 'Enchanted by' ? 'spark' : 'link')} ${esc(a.name)}</span>`);
      }
      for (const [kind, chips] of groups) parts.push(`<div class="tw-ins-sub tw-ins-att"><span class="tw-dim">${kind}:</span> ${chips.join(' ')}</div>`);
    }
    if (c.attachedTo != null) {
      const h = ctx.findCard(c.attachedTo);
      const sub = c.subtypes || [];
      const verb = sub.includes('Aura') ? 'Enchanting' : sub.includes('Equipment') ? 'Equipping' : 'Attached to';
      if (h) parts.push(`<div class="tw-ins-sub tw-ins-att"><span class="tw-dim">${verb}</span> <span class="tw-chip tw-chip-att" data-cid="${h.id}">${esc(h.name)}</span></div>`);
    }
    if (c.attachedToPlayer) parts.push(`<div class="tw-ins-sub">Attached to ${esc(c.attachedToPlayer)}</div>`);
    if (full && c.set) parts.push(`<div class="tw-ins-credit">${esc(c.set)} ${esc(c.collectorNumber || '')} · image © its artist and publisher</div>`);
    return parts.join('');
  }

  function imgHtml(c, big) {
    const u = cachedUrl(c);
    return u ? `<img src="${esc(big ? largeUrl(u) : u)}" alt="">` : '';
  }

  // ---------------------------------------------------------------- tier 1: hover
  function bind(e) {
    e.addEventListener('pointerenter', ev => {
      if (ev.pointerType === 'touch') return;
      hovered = e; clearTimeout(timer);
      if (quiet(e)) return;
      timer = setTimeout(() => show(e), ctx.arrows.aiming && !e.closest('.tw-modal, .tw-pin, .tw-viewer') ? HOVER_MS * 2.2 : HOVER_MS);
    });
    e.addEventListener('pointerleave', ev => {
      if (hovered === e) hovered = null;
      hide();
      // R9: from an attachment's strip back onto its host card (which never saw a new pointerenter): preview the host
      const to = ev.relatedTarget?.closest?.('.tw-card');
      if (to && to !== e && to.contains(e) && !quiet(to) && ev.pointerType !== 'touch') {
        hovered = to;
        timer = setTimeout(() => show(to), HOVER_MS);
      }
    });
    // R8: a press (click or the start of a drag) hides the preview at once and cancels a pending one
    e.addEventListener('pointerdown', () => hide());
    // R8 (owner): right-click opens the detail panel; right-click on the same card again (or anywhere else) closes it,
    // another card switches to it. While an arrow is live the arrow layer puts it away first (arrows.js), then this runs.
    e.addEventListener('contextmenu', ev => {
      if (ctx.arrows.aiming && !e.closest('.tw-modal, .tw-pin, .tw-viewer')) return;
      ev.preventDefault(); ev.stopPropagation(); hide(); togglePin(e._card);
    });
  }

  /**
   * No preview while dragging, or for table cards behind an open question dialog. Cards inside the dialog (galleries,
   * choices, reveals) do get it (R8), in the same fixed spot.
   */
  function quiet(e) {
    if (ctx.dragging) return true;
    const dlg = ctx.dialogs?.current && !ctx.dialogs.minimized;
    return !!dlg && !(e && e.closest && e.closest('.tw-modal, .tw-pin, .tw-viewer'));
  }

  function show(e) {
    const c = e._card;
    if (!c || !e.isConnected || quiet(e) || hovered !== e) return;
    fetchOracle(c, () => { if (hovered === e && !preview.hidden) show(e); });
    if (!cachedUrl(c)) imageUrl(c).then(() => { if (hovered === e && !preview.hidden) fill(); });
    const fill = () => {
      preview.innerHTML = `<div class="tw-prev-img ${cachedUrl(c) ? '' : 'tw-noimg'}">${imgHtml(c, true) || `<div class="tw-prev-frame">${esc(c.name)}</div>`}</div><div class="tw-prev-txt">${detailsHtml(c, false)}</div>`;
    };
    fill();
    preview.hidden = false;
    place(e);
    preview.classList.remove('tw-in'); void preview.offsetWidth; preview.classList.add('tw-in');
  }
  /**
   * Round 8 (owner): the preview always shows in ONE place: centred horizontally, its bottom edge just above the
   * bottom band (your hand and the decision dock), for every card hovered anywhere. It is never drawn over the card
   * being hovered nor over an open question's buttons: only then (e.g. a card of your own battlefield right above the
   * hand) it moves to the second fixed spot, centred under the top bar. Never left/right of the card.
   */
  function place(e) {
    const R = root.getBoundingClientRect(), r = e.getBoundingClientRect();
    const rel = q => ({ l: q.left - R.left, t: q.top - R.top, r: q.right - R.left, b: q.bottom - R.top });
    const topEl = root.querySelector('.tw-top'), botEl = root.querySelector('.tw-bottom');
    const top = (topEl ? rel(topEl.getBoundingClientRect()).b : 46) + 6;
    const bottomTop = botEl && botEl.offsetHeight ? rel(botEl.getBoundingClientRect()).t : R.height;
    // R19 layout (owner: the preview covered the top of the middle hand cards): the hand is an arc whose middle cards
    // rise above the bottom band, and a hovered card lifts 30% and grows 16% (table.css). The floor is the highest
    // point any hovered hand card can reach (plus its "why" chip when the hand shows those), so the one fixed spot
    // clears every card of the arc at every hand size; it does not depend on which card is hovered.
    let handTop = Infinity;
    const hand = root.querySelector('.tw-hand');
    if (hand && !hand.classList.contains('tw-nohover')) {
      for (const k of hand.children) {
        const h = k.offsetHeight; if (!h) continue;
        const q = k.getBoundingClientRect(), cy = (q.top + q.bottom) / 2 - R.top;
        handTop = Math.min(handTop, cy - h * 0.88, k.dataset.why ? cy - h * 0.9 - 32 : Infinity);
      }
    }
    const floor = Math.min(bottomTop, handTop) - 8;
    // natural size: the image as wide as before, never taller than the band between the top bar and the bottom band
    const natW = Math.round(Math.max(150, Math.min(290, Math.max(220, R.width * .19), (floor - top) * 63 / 88)));
    const size = w => { preview.style.setProperty('--prev-w', Math.round(w) + 'px'); return [preview.offsetWidth, preview.offsetHeight]; };
    let [pw, ph] = size(natW);
    const x = Math.max(4, Math.round((R.width - pw) / 2));
    // what it must not cover: the hovered card, an open question's buttons, the dock's buttons
    const obs = [rel(r)];
    for (const sel of ['.tw-modal:not([hidden]):not(.tw-minimized) .tw-dlg footer', '.tw-actions .tw-btnrow']) {
      for (const n of root.querySelectorAll(sel)) { const q = n.getBoundingClientRect(); if (q.width) obs.push(rel(q)); }
    }
    const inCol = obs.filter(o => o.r > x - 6 && o.l < x + pw + 6);
    // room for spot 1 (bottom edge on the bottom band) and spot 2 (top edge under the top bar)
    const lowSpace = floor - Math.max(top, ...inCol.filter(o => o.t <= floor).map(o => o.b + 8));
    const highSpace = Math.min(floor, ...inCol.filter(o => o.b >= top).map(o => o.t - 8)) - top;
    let high = false;
    if (ph <= lowSpace) high = false;
    else if (ph <= highSpace) high = true;
    else {
      // neither spot has room at full size: the roomier one, with a smaller image (never over the card)
      high = highSpace > lowSpace;
      const room = high ? highSpace : lowSpace;
      if (room >= 200) [pw, ph] = size(Math.max(120, (room - 4) * 63 / 88));
    }
    const y = high ? top : Math.max(top, floor - ph);
    const x2 = Math.max(4, Math.round((R.width - pw) / 2));
    preview.classList.toggle('tw-prev-high', high);
    preview.style.translate = `${x2}px ${Math.round(y)}px`;
  }
  function hide() { clearTimeout(timer); preview.hidden = true; }

  // ---------------------------------------------------------------- tier 2: pinned panel
  function openPin(c) {
    if (!c) return;
    pinnedId = c.id;
    fetchOracle(c, () => { if (pinnedId === c.id) openPin(ctx.findCard(c.id) || c); });
    if (!cachedUrl(c)) imageUrl(c).then(() => { if (pinnedId === c.id) openPin(ctx.findCard(c.id) || c); });
    const opts = (ctx.decision?.options || []).filter(o => o.card?.id === c.id);
    const text = textFor(c);
    const related = relatedTokens(c, text);
    // R8: a card in your own graveyard / exile is yours too (no "Always let … resolve" for it)
    const meP = ctx.player?.(ctx.me);
    const mine = ctx.controllerOf(c.id) === ctx.me || ['graveyard', 'exile'].some(z => (meP?.[z] || []).some(x => x.id === c.id));
    const optLabel = o => ctx.decision?.kind === 'target' ? 'Choose as the target' : esc(o.ability && o.kindOf === 'ability' ? o.ability : shortLabel(o.label));
    const yielded = ctx.settings.stops.yieldTo.includes(c.name);
    pin.innerHTML = `<button class="tw-x" title="Close (Esc)">${icon('close')}</button>
      <div class="tw-pin-img">${imgHtml(c, true) || `<div class="tw-prev-frame">${esc(c.name)}</div>`}</div>
      <div class="tw-pin-body">${detailsHtml(c, true)}
        ${opts.length ? `<h4>Available now</h4><div class="tw-pin-opts">${opts.map(o => `<button data-oid="${o.id}" class="${o.affordable === false ? 'tw-unaff' : ''}">${manaPips(o.cost)}<span>${optLabel(o)}</span>${o.affordable === false ? (o.maybe === false ? '<i>Not enough mana now</i>' : '<i>May not be affordable</i>') : ''}</button>`).join('')}</div>` : ''}
        ${related.length ? `<h4>Related</h4><div class="tw-pin-rel"></div>` : ''}
        ${!mine && c.name ? `<h4>Stops</h4><label class="tw-check"><input type="checkbox" class="tw-yield" ${yielded ? 'checked' : ''}> Always let ${esc(c.name)} resolve <i class="tw-dim">(still stops if it targets you)</i></label>` : ''}
      </div>`;
    const relBox = pin.querySelector('.tw-pin-rel');
    for (const t of related) relBox.append(ctx.cards.copy(t));
    pin.querySelector('.tw-x').onclick = closePin;
    pin.querySelectorAll('[data-oid]').forEach(b => b.onclick = () => { closePin(); ctx.pickOption(Number(b.dataset.oid), c.id); });
    pin.querySelectorAll('.tw-chip[data-cid]').forEach(ch => {
      ch.onclick = () => { const x = ctx.findCard(Number(ch.dataset.cid)); if (x) openPin(x); };
      const x = ctx.findCard(Number(ch.dataset.cid));
      if (x) { ch._card = x; ch.title = 'Hover to preview · click to open its details'; bind(ch); }   // R9: hoverable chips
    });
    const y = pin.querySelector('.tw-yield');
    if (y) y.onchange = () => ctx.setYield(c.name, y.checked);
    pin.hidden = false;
    pin.classList.remove('tw-in'); void pin.offsetWidth; pin.classList.add('tw-in');
  }
  function closePin() { pin.hidden = true; pinnedId = null; }
  // R8 (owner): the panel closes with a left click anywhere outside it, a right-click anywhere (cards switch or
  // close through their own handler above), or Esc (table.js). The click still does what it does (non-modal).
  root.addEventListener('pointerdown', ev => {
    if (pin.hidden || ev.button !== 0 || ev.target.closest?.('.tw-pin')) return;
    closePin();
  }, true);
  root.addEventListener('contextmenu', ev => {
    if (pin.hidden || ev.target.closest?.('.tw-card, .tw-sitem')) return;      // their own handlers open / switch / close
    closePin();
  });
  /** Round 6: right-click toggles: the same card again closes the panel, another card switches to it. */
  function togglePin(c) {
    if (!c) return;
    if (!pin.hidden && pinnedId === c.id) closePin(); else openPin(c);
  }

  function relatedTokens(c, text) {
    if (!text) return [];
    const out = [], seen = new Set();
    for (const p of ctx.state?.players || []) for (const t of p.battlefield || []) {
      if (!t.token || seen.has(t.name)) continue;
      const base = t.name.replace(/\s*Token$/i, '');
      if (base.length > 2 && new RegExp(`\\b${base.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b`, 'i').test(text)) { seen.add(t.name); out.push(t); }
    }
    return out.slice(0, 6);
  }

  // ---------------------------------------------------------------- tier 3: zone viewers
  function openZone(title, cards, note = '') {
    viewer.innerHTML = `<div class="tw-viewer-box"><header><h3>${esc(title)}</h3><span class="tw-dim">${cards.length} card${cards.length === 1 ? '' : 's'}${note ? ' · ' + esc(note) : ''}</span><button class="tw-x" title="Close (Esc)">${icon('close')}</button></header><div class="tw-grid"></div></div>`;
    const grid = viewer.querySelector('.tw-grid');
    if (!cards.length) grid.innerHTML = '<p class="tw-dim">Empty.</p>';
    for (const c of [...cards].reverse()) grid.append(ctx.cards.copy(c));
    viewer.querySelector('.tw-x').onclick = closeZone;
    viewer.onclick = e => { if (e.target === viewer) closeZone(); };
    viewer.hidden = false;
  }
  function closeZone() { viewer.hidden = true; }

  return {
    bind, show, hide, openPin, closePin, togglePin, openZone, closeZone, textFor, fetchOracle,
    get hovered() { return hovered; },
    get pinned() { return !pin.hidden; },
    get viewing() { return !viewer.hidden; },
    refreshPin() { if (pinnedId != null && !pin.hidden) { const c = ctx.findCard(pinnedId); if (c) openPin(c); } },
  };
}

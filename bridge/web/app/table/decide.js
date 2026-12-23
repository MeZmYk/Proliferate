// Decisions answered on the table itself: priority, targets, attacks, blocks, manual mana payment.
// Everything else goes to dialogs.js. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.

import { damageToYou, mateMayBlock, bandsOf } from './combatmath.js';
import { splitOf, setSplit, splitEven, canAttack, aimLabel } from './split.js';
import { el, esc, icon, manaPips, shortLabel, priceHtml, isCreature, isLand, isType, promptKey, taxWords, extraWords, cleanForge, readableTypes, joinGeneric, applySavedOrder, aboutCards, movesCard, gainLifeFirst, orderSaid, offerVerb, commanderHomeText, PHASES } from './util.js';
import { grantWords, cancelWords, whyCant, cardWhy, targetText, askSingle, keepButton, stepTargets, someTargeted, autoLimit, cantPay, autoCosts, handPay } from './casting.js';

/** Round 6: server-sent prompts and reasons are shown with a capital first letter (only the first letter changes,
 *  so card names inside the text are untouched). */
export const capFirst = s => { const t = String(s ?? ''); const i = t.search(/\S/); return i >= 0 && /[a-z]/.test(t[i]) ? t.slice(0, i) + t[i].toUpperCase() + t.slice(i + 1) : t; };
/** R15 table-prompts2 (coordinator, live-practice report): questions whose answer is never remembered nor replayed. A remembered
 *  answer is keyed with every number blanked (promptKey), so "Pay 3 life?" (Toxic Deluge) would later also answer "Pay 20
 *  life?": no remember for anything that pays (mana, life, a cost), carries a number, or that the server marks important,
 *  unless / optional (pay-or-else), an offer to cast a card, a commander move, or a reveal. */
export const noRemember = d => !!(d && (d.important || d.commanderMove || d.unless || d.optional || d.reveal || offerVerb(d)
  || /\bpay|\blife\b|\{[^}]*\}|\d/i.test(String(d.prompt || '').replace(/\(\s*#?\d+\s*\)|#\d+/g, ''))));

/**
 * The key a remembered answer is saved under: the card the question is about (else its source), what the asking ability does,
 * and the question. 0.3.3 (split B #65: Dire Undercurrents has two "you may" triggers that Forge asks with the same words, and
 * "Always give this answer" for one answered the other too): the ability's own text (server "abilityText") is part of it.
 */
export function rememberKey(d) {
  const who = (d.card && d.card.name) || (d.source && d.source.name) || '';
  const what = String(d.abilityTrigger || d.abilityText || '').replace(/\s+/g, ' ').trim();
  return d.kind + ':' + (who ? who + ':' : '') + promptKey(d.prompt) + (what ? '\n|' + promptKey(what) : '');
}

/** 0.3.3: the next draws could lose you the game (your library is nearly empty, or your life is low: a rival's Sheoldred takes 2
 *  for each card) and this question is about drawing: no kept Yes and no "Always target" answers it for you (Curiosity drew the
 *  last cards; Niv-Mizzet, Parun went on by itself). What waits on the stack counts when
 *  its own text draws, or it has none. "library", "life" or "". */
export const fewCards = (d, st, me) => {
  const p = (st?.players || []).find(p => p.name === me), left = p?.librarySize, waiting = (st?.stack || []).filter(it => !it.text || /\bdraw/i.test(it.text)).length;
  const why = typeof left === 'number' && left <= 5 + 2 * waiting ? 'library' : typeof p?.life === 'number' && p.life <= 5 ? 'life' : '';
  return why && /\bdraw/i.test([d.prompt, d.abilityText, d.abilityTrigger, d.source?.text, d.source?.oracleText].join(' ')) ? why : '';
};

/**
 * R15 table-polish (table-prompts2 "still risky": a Rhystic Study window for every spell): may this pay-or-else question
 * offer "Don't pay for <card> for the rest of this game"? Only when declining costs the player nothing and only gives the
 * opponent a benefit (they draw a card, create a token): never ward, a counterspell (Mana Leak) or anything that hurts the
 * player's own spell or permanents.
 */
export function unlessSkippable(d, src) {
  if (!d || d.kind !== 'payMana' || !d.unless || !d.unlessCard) return false;
  const s = src || d.source || {};
  const text = cleanForge(d.unlessText || s.text || s.oracleText || '');
  if (!text) return false;
  if (/becomes the target|\bward\b|\bcounter|\bsacrific|\bdestroy|\bexile|\bdamage|\blose|\bdiscard|\btap\b|\bmill/i.test(text)) return false;
  return /\bmay draw (?:a|one) card|\bdraws? (?:a|one) card|\bcreates? (?:a|an|one) [A-Za-z ]+? token/i.test(text);
}

/** 0.3.3 (R-1): something was paid by hand and the server names no plan for the rest: Auto is never pressed for the player. */
export const paidWithoutPlan = d => (d.paidWith || []).length > 0 && !(d.plannedTaps || []).length;

/** 0.3.3: Auto's plan could cost life or poison that nobody can put a number on ("X could deal damage to you when Y is sacrificed",
 *  "may pay life"): only a click on Auto-pay pays it, not Space or Enter. The server has no field of its own for this, only the
 *  words of the plan's line (AutoPlans.risks, PayHelp.withLife; riskykey.check.mjs compares them). Asked of the open question each time. */
export const clickOnlyPay = d => d?.kind === 'payMana' && d.canPay !== false && !!d.autoPaysLife && / could (?:take life from|deal damage to|give) |\bmay pay life\b/.test(d.autoPayText || '');

export function createDecider(ctx) {
  const { root } = ctx;
  // R15 table-polish: the player's "don't pay for <card> for the rest of this game" rules (card names), kept for this
  // game only (sessionStorage under the game's key, so a reload keeps them), cleared at game over and at a new game
  let neverPay = null;
  const npKey = () => 'tw.neverPay.' + (ctx.gameKey ? ctx.gameKey() : '');
  const npSet = () => {
    if (!neverPay) { neverPay = new Set(); try { for (const n of JSON.parse(sessionStorage.getItem(npKey()) || '[]')) neverPay.add(String(n)); } catch { /* ignore */ } }
    return neverPay;
  };
  const npSave = () => { try { if (npSet().size) sessionStorage.setItem(npKey(), JSON.stringify([...npSet()])); else sessionStorage.removeItem(npKey()); } catch { /* ignore */ } };
  ctx.neverPay = {
    has: n => !!n && !!ctx.state && npSet().has(n),
    add: n => { if (n) { npSet().add(n); npSave(); } },
    remove: n => { npSet().delete(n); npSave(); },
    clear: () => { if (ctx.state) { npSet().clear(); npSave(); } neverPay = null; },
    list: () => ctx.state ? [...npSet()] : [],
  };
  const marked = new Set();               // elements carrying selection classes
  let declHold = null;                    // R19 finish (#9): {state, until}: attack / block marks kept until the next state
  const MARKS = ['tw-playable', 'tw-unaff', 'tw-choosable', 'tw-selected', 'tw-attacking', 'tw-blocking', 'tw-focus', 'tw-defender', 'tw-targetable', 'tw-stack-target', 'tw-willdie', 'tw-willtap', 'tw-willtap-hi', 'tw-mustatk', 'tw-mustblk', 'tw-paidsrc', 'tw-keepsrc'];   // R15 table-prompts2: tw-mustblk (must block); R17 mana: tw-paidsrc; R26 mana: tw-keepsrc (kept open for a held card)
  // R15 table-prompts: a creature that must attack (goad, "attacks each combat if able"; server "mustAttack") shows a dashed
  // sword badge while you declare attackers (class tw-mustatk; R15 table-visual: its rule now lives in table.css).
  let atk = new Map();                    // attack mode: cardId -> option id
  let defender = null;                    // attack mode: defender for the next clicks
  let blocks = new Map();                 // block mode: blockerId -> option id
  // 0.3.3 (table audit: Palace Guard, Brave the Sands): a creature that may block several attackers ("blocksMax" > 1) keeps
  // its further blocks here: blockerId -> Set of option ids (the first block stays in `blocks`)
  let extraBlocks = new Map();
  const blocksMax = (d, bid) => { const o = d.options.find(x => x.card?.id === bid && x.blocksMax); return o ? o.blocksMax : 1; };
  const extraIds = () => [...extraBlocks.values()].flatMap(set => [...set]);
  const blockCount = () => blocks.size + extraIds().length;
  /** Another attacker for a blocker that is already blocking: added when it may block more, else null (move it as before). */
  function addExtraBlock(d, bid, optionId) {
    if (!blocks.has(bid) || blocks.get(bid) === optionId || blocksMax(d, bid) <= 1) return false;
    const set = extraBlocks.get(bid) || new Set();
    if (set.has(optionId)) { set.delete(optionId); if (!set.size) extraBlocks.delete(bid); return true; }   // a second click takes it back
    if (1 + set.size >= blocksMax(d, bid)) { ctx.toast(`${d.options.find(o => o.id === optionId)?.card?.name || 'It'} can't block any more attackers.`); return true; }
    set.add(optionId); extraBlocks.set(bid, set);
    return true;
  }
  /** 0.3.3 (split A #39): "−" on a stack takes back ONE block of a member that blocks several: the one on the picked
   *  attacker(s), else the last one set. The first block taken back leaves its place to the next one. */
  function takeBackBlock(d, bid, focusPile) {
    const attackerOf = oid => d.options.find(o => o.id === oid)?.attacker.id;
    const extra = [...(extraBlocks.get(bid) || [])], every = [blocks.get(bid), ...extra];
    const oid = [...every].reverse().find(x => focusPile.includes(attackerOf(x))) ?? every[every.length - 1];
    const rest = every.filter(x => x !== oid);
    if (!rest.length) { blocks.delete(bid); extraBlocks.delete(bid); return; }
    blocks.set(bid, rest[0]);
    if (rest.length > 1) extraBlocks.set(bid, new Set(rest.slice(1))); else extraBlocks.delete(bid);
  }
  let blockFocus = null;                  // block mode: attacker id chosen first
  let blockGang = false;                  // 0.3.3 (hunt batch 1 #8): the next blockers join the attacker of the picked pile blocked last
  let targetSession = null;               // {sourceId, picked: [elements]} while choosing several targets
  let lastAim = null;                     // R30 (m10): the targets of the spell just aimed ({src, names}), for its payment line
  let optOf = new Map();                  // element -> option id (targets, mana sources)
  let pending = {};                       // one-shot smart stop flags for the next reply
  let bottomPlan = null;                  // mulligan: {ids: card ids to put on the bottom, sent: Set}
  let confirmSure = false;                // 0.3.3 (L1): that press was warned of LETHAL, not only of "may be lethal"
  let confirmLethal = 0;                  // when the first "take lethal damage" press came (0 = none)
  // 0.3.3 (split B #43): "Press again to ..." is a warning to read: the second half of a double-click is not that second press
  const REPRESS_MS = 500;
  const tooSoon = at => performance.now() - at < REPRESS_MS;
  let lastTap = null;                     // split B #48: {id, at} of the mana source just tapped for a payment
  let manualPay = null;                   // R15 table-prompts2: the pay-or-else question the player chose to pay by hand (key)
  // R2-14: an input that lands in the short gap between your reply and the next question (the table has no
  // open decision for ~100-500 ms) is kept for a moment and replayed when the next question arrives.
  let lastReplyAt = 0;
  let queued = null;                      // {type: 'card'|'primary', id?, at}
  const QUEUE_MS = 1200;
  function queueInput(q) {
    // not waiting for our own answer: drop it (E is kept a little longer: "End turn" pressed while the AI
    // is still finishing is what the player means for their next priority, R2-14)
    if (performance.now() - lastReplyAt > (q.type === 'endTurn' ? 8000 : 2500)) return false;
    queued = Object.assign({ at: performance.now() }, q);
    return true;
  }
  // R30 (M12): on a phone "Pass until my turn" can be armed while an AI acts (most of the game): it runs at your next stop
  let endArmed = false;
  /**
   * 0.3.3 (priority audit #4): a stop that a queued / armed End turn must never pass: an opponent's item on top of the
   * stack, or a stop about an attack, a block, a target, a wipe, lethal damage or your answer to their spell.
   */
  function threatStop(d) {
    const top = ctx.state?.stack?.[0];
    if (top && top.controller && top.controller !== ctx.me) return true;
    return /attack|block|target|affects everyone|lethal|can respond|win the game|end the game/i.test(String(d?.stop || ''));
  }
  function replayQueued() {
    const q = queued; queued = null;
    const d = ctx.decision;
    if (endArmed && d && d.kind === 'priority') {
      endArmed = false; els.endTurn.setAttribute('aria-pressed', 'false');
      if (ctx.state?.activePlayer === ctx.me) ctx.toast('Your turn: "Pass until my turn" is off');
      else if (threatStop(d)) ctx.toast('"Pass until my turn" stopped: ' + (d.stop || 'something needs you'));
      else { endTurn(); return; }
    }
    if (!q || !d || performance.now() - q.at > (q.type === 'endTurn' ? 3000 : QUEUE_MS)) return;
    // 0.3.3 (table audit): a double-click on a pinger replayed its second click onto the target question (it shot itself);
    // a double-click on a land while paying tapped and untapped it
    if (q.type === 'card' && d.kind === 'target' && (q.id === ctx.lastSource || q.id === d.source?.id)) return;
    if (q.type === 'card' && d.kind === 'payMana' && (d.paidWith || []).some(p => p && p.id === q.id)) return;
    if (q.type === 'card' && (d.kind === 'priority' || d.kind === 'attack' || d.kind === 'block' || d.kind === 'payMana' || d.kind === 'target')) onCardClick(q.id, {});
    else if (q.type === 'player' && d.kind === 'target') onPlayerClick(q.name);
    else if (q.type === 'endTurn' && d.kind === 'priority' && !threatStop(d)) endTurn();   // 0.3.3: never onto a threat
    else if (q.type === 'primary' && d.kind === 'priority') {
      // only a pass that cannot surprise you: your own spell/ability on top, or your own empty-stack step
      const top = ctx.state?.stack?.[0];
      // 0.3.3 (table audit): only with something of yours on the stack: "To main 2" pressed twice no longer ends the turn
      if (top && top.controller === ctx.me) els.primary.onclick && els.primary.onclick();
    }
  }

  const els = {
    prompt: root.querySelector('.tw-prompt'),
    chips: root.querySelector('.tw-chips'),
    dyn: root.querySelector('.tw-dyn'),
    optrow: root.querySelector('.tw-optrow'),   // QA4 A3: options that must never be clipped ("Always target")
    primary: root.querySelector('.tw-primary-btn'),
    endTurn: root.querySelector('.tw-endturn'),
    hold: root.querySelector('.tw-hold'),
    undo: root.querySelector('.tw-undo'),   // R10: Undo for misclicks
    resolveAll: root.querySelector('.tw-resolveall'),
    banner: root.querySelector('.tw-banner'),
    menu: root.querySelector('.tw-menu'),
  };

  function mark(e, ...cls) { if (!e) return; e.classList.add(...cls); marked.add(e); }
  function clearMarks() {
    // R19 finish (#9): right after you declare attackers / blockers the cards keep their lift (tw-attacking / tw-blocking)
    // until the next state marks them in combat; clearing at once dropped them for ~28 ms (a dip) before they rose again
    const hold = declHold && !ctx.decision && ctx.state === declHold.state && performance.now() < declHold.until;
    if (!hold) declHold = null;
    const keep = ['tw-attacking', 'tw-blocking'], rest = MARKS.filter(c => !keep.includes(c));
    for (const e of [...marked]) {
      if (hold && e.isConnected && keep.some(c => e.classList.contains(c))) { e.classList.remove(...rest); continue; }
      e.classList.remove(...MARKS);
      marked.delete(e);
    }
    root.querySelectorAll('.tw-stackn, .tw-loop-n, .tw-aim-b').forEach(x => x.remove());   // R18 attack: the red / blue "how many of this stack" counts; R26 loops: drain order
    optOf = new Map();
    els.dyn.innerHTML = ''; els.chips.innerHTML = ''; if (els.optrow) els.optrow.innerHTML = '';
  }

  const cardEl = id => ctx.visibleEl(id);
  /** The stack item whose source is this card (an ability or spell already on the stack), as its card element. */
  const stackItemOf = id => { const it = (ctx.state?.stack || []).find(x => x.source?.id === id); return it ? ctx.stackEl(it.id) : null; };
  const playerEl = name => ctx.playerAnchor(name);
  const panelOf = name => ctx.playerPanel(name);

  /**
   * R14 final (owner: targeting was "clunky"): Forge's target prompt repeats the source and all its rules text before
   * the instruction ("The Wise Mothman - The Wise Mothman: Whenever one or more … [Amount: 6]\n\nSelect up to X target
   * creatures\n(6 more can be targeted)"), so the dock showed only the start of the rules text. Lead with the
   * instruction, with X replaced by the amount; the full text stays in the tooltip (and on the card).
   */
  function targetPrompt(p) {
    const s = String(p || '');
    const cut = s.indexOf('\n\n');
    if (cut < 0) return s;
    // "Targeted: A B" repeats the Chosen chip below it (and runs the names together): left out. R15 live-owner: Forge's
    // "Parent Targeted:[A, B]" on later slots of a multi-slot spell too (it left a stray "Parent" in the dock)
    const head = s.slice(0, cut), rest = s.slice(cut + 2).replace(/\s*\n\s*/g, ' ').replace(/\s*(?:Parent\s+)?Targeted:.*?(?=\(\d+ more can be targeted\)|$)/, ' ').replace(/\s+/g, ' ').trim();
    if (!/^(select|choose)\b/i.test(rest)) return s;
    const amount = (/\[Amount: (\d+)\]/.exec(head) || [])[1];
    const name = (/^(.{2,60}?) - \1:/.exec(head) || /^(.{2,60}?)\s*[-:]\s/.exec(head) || [])[1];
    const what = amount ? rest.replace(/\bup to X\b/, `up to ${amount}`).replace(/\bX\b(?= target)/, amount) : rest;
    return name ? `${name}: ${what.charAt(0).toLowerCase()}${what.slice(1)}` : what;
  }
  function setPrompt(why, text, cls = '', what = null) {
    if (text) text = readableTypes(text);   // 0.3.3: Forge's codes and tags in words here too, as in the question windows
    if (what && typeof what.text === 'string') what = { ...what, text: readableTypes(what.text) };
    if (ctx.touchText) text = ctx.touchText(text);   // R21 mtable: "Tap the attacker…" on a phone
    if (ctx.touchText && ctx.phone?.active) { if (typeof why === 'string') why = ctx.touchText(why); if (what && typeof what.text === 'string') what = { ...what, text: ctx.touchText(what.text) }; }   // R31 (6)
    els.prompt.className = 'tw-prompt ' + cls + (what ? ' tw-has-what' : '');
    els.prompt.removeAttribute('title');   // R14 final: targetPrompt's full text is set per question
    els.prompt.innerHTML = (why ? `<span class="tw-why">${esc(capFirst(why))}</span>` : '')
      + (what ? `<span class="tw-what" title="${esc(what.title)}">${what.lead ? `<b>${esc(what.lead)}:</b> ` : ''}<span class="tw-what-t">${esc(capFirst(what.text))}</span></span>` : '')
      + (text ? `<span class="tw-ptext">${esc(capFirst(text))}</span>` : '');
    // R16 prompt / R17 mana / R18 finish / R19 layout: the ability text and Forge's line get the room the panel really
    // has (fitPrompt), measured after layout and again whenever the panel or its rows change size
    if (what || text) fitSoon();
  }
  let promptRO = null, fitRaf = 0;
  function fitSoon() {
    if (!promptRO && typeof ResizeObserver === 'function' && els.prompt.parentElement) {
      promptRO = new ResizeObserver(() => fitSoon());
      for (const e of [els.prompt.parentElement, els.optrow, els.chips, els.dyn]) if (e) promptRO.observe(e);
    }
    cancelAnimationFrame(fitRaf);
    fitRaf = requestAnimationFrame(() => { fitRaf = 0; fitPrompt(); });
  }
  /**
   * The height the prompt may take: the panel's inner height less the rows under it at their natural height (chips,
   * quick buttons, the button row) and the gaps. The prompt is the one that gives way (table.css), so its own box
   * cannot tell how much room there is.
   */
  function promptRoom(p, a) {
    const ar = a.getBoundingClientRect();
    if (!ar.height) return null;
    const cs = getComputedStyle(a), gap = parseFloat(cs.rowGap) || 0;
    let used = 0;
    const rowWrap = cs.flexDirection === 'row', lines = new Map();   // R23 table: a phone's panel may put two rows side by side (table.css)
    for (const c of a.children) {
      if (c === p) continue;
      const s = getComputedStyle(c);
      if (s.display === 'none' || s.position === 'absolute' || s.position === 'fixed') continue;
      const mh = parseFloat(s.maxHeight);
      const h = Math.max(parseFloat(s.minHeight) || 0, Number.isFinite(mh) ? Math.min(c.scrollHeight, mh) : c.scrollHeight) + gap;
      if (rowWrap) { const k = Math.round(c.getBoundingClientRect().bottom); lines.set(k, Math.max(lines.get(k) || 0, h)); } else used += h;
    }
    for (const h of lines.values()) used += h;
    return ar.bottom - parseFloat(cs.borderBottomWidth) - parseFloat(cs.paddingBottom) - p.getBoundingClientRect().top - used;
  }
  /**
   * R19 layout (owner: the panel said "Foundry Helix deals 4 damage to any target. …" on one line, cut, with a big empty
   * space under it): R16's check put the ability text on ONE line whenever the prompt overflowed once (e.g. while the
   * panel was still being laid out) and never took it back. Now, every time: the whole text on up to 4 lines (Forge's
   * line up to 3, 2 under an ability text); if that does not fit, the same a little smaller (at most 2 px); then fewer
   * lines (Forge's line first), and only then a shorter text that ends at a sentence boundary, with "…". A line that
   * has no room at all is hidden (R18 finish). The full text is always the tooltip.
   */
  function fitPrompt() {
    const p = els.prompt, a = p && p.parentElement;
    if (!a || !p.isConnected) return;
    const w = p.querySelector('.tw-what'), t = p.querySelector('.tw-ptext');
    if (!w && !t) return;
    const wt = w && w.querySelector('.tw-what-t');
    for (const e of [wt, t]) if (e && e.dataset.full != null) { e.textContent = e.dataset.full; delete e.dataset.full; }
    for (const e of [w, t]) if (e) { e.style.fontSize = ''; e.style.display = ''; }
    p.classList.remove('tw-tight');
    const maxW = root.classList.contains('tw-m') ? 4 : 6, maxT = w ? 2 : 3;   // R30b (F2): the desktop dock grows: up to 6 lines of what it does
    if (w) w.style.webkitLineClamp = String(maxW);
    if (t) t.style.webkitLineClamp = String(maxT);
    let room = promptRoom(p, a);
    if (room == null) return;
    // R30b (F2, desktop): the dock's row may grow (table.js fitDock) up to 45% of the table: the prompt keeps its whole text
    // in that room rather than dropping lines ("Pay {1}{R} for Twinferno" vanished beside a hold-up warning)
    if (!root.classList.contains('tw-m')) { const st = root.querySelector('.tw-stage'); if (st) room += Math.max(0, Math.round(st.clientHeight * 0.45) - a.getBoundingClientRect().height); }
    const flex = p.style.flex;
    p.style.flex = 'none';                       // its natural height while measuring
    const fits = () => p.offsetHeight <= room + 1;
    const cut = e => !!e && e.style.display !== 'none' && e.scrollHeight > e.clientHeight + 1;
    try {
      const bw = w ? parseFloat(getComputedStyle(w).fontSize) : 0, bt = t ? parseFloat(getComputedStyle(t).fontSize) : 0;
      let ok = false;
      for (const d of [0, 1, 2]) {
        if (d) { if (w) w.style.fontSize = Math.max(12, bw - d) + 'px'; if (t) t.style.fontSize = Math.max(11.5, bt - d) + 'px'; }
        if (fits() && !cut(w) && !cut(t)) { ok = true; break; }
      }
      if (!ok) {
        const steps = [];
        if (t) for (let n = maxT - 1; n >= 1; n--) steps.push(() => { t.style.webkitLineClamp = String(n); });
        if (w) for (let n = maxW - 1; n >= 2; n--) steps.push(() => { w.style.webkitLineClamp = String(n); });
        if (t) steps.push(() => { t.style.display = 'none'; });
        if (w) steps.push(() => { w.style.webkitLineClamp = '1'; });
        for (const step of steps) { if (fits()) break; step(); }
        // shorten at a sentence boundary rather than mid-thought (the clamp's "…" stays the last resort)
        for (const [box, txt] of [[w, wt], [t, t]]) {
          if (!cut(box) || !txt || (ctx.phone?.active || ctx.touchText?.('click') === 'tap')) continue;   // R31: the phone shows the whole text (its banner grows / scrolls)
          const full = txt.textContent, parts = full.match(/[^.!?]+[.!?]+["')\]]*\s*|[^.!?]+$/g) || [full];
          for (let k = parts.length - 1; k >= 1; k--) {
            txt.dataset.full = full;
            txt.textContent = parts.slice(0, k).join('').trim() + ' …';
            if (!cut(box)) break;
            txt.textContent = full; delete txt.dataset.full;
          }
        }
        if (t && !p.title && (t.style.display === 'none' || t.dataset.full != null || cut(t))) p.title = t.dataset.full ?? t.textContent;
      }
    } finally { p.style.flex = flex; }
  }
  /**
   * R16 prompt (owner: the dock said "Choose a target / Balefire Liege: select target player or planeswalker" and not what
   * the card does; "I had to hover over the card to find out"): the server's "abilityText" leads, a little larger
   * ("Balefire Liege deals 3 damage to target player or planeswalker."), with the card's name in front when the text does
   * not say it ("Ravenous Chupacabra: Destroy target creature an opponent controls."). Its tooltip has the whole text (a
   * trigger's with its condition). Null without abilityText (an older server): the dock shows Forge's prompt as before.
   */
  function whatOf(d) {
    const t = String(d?.abilityText || '').replace(/\s+/g, ' ').trim();
    if (!t) return null;
    const name = d.source?.name && d.source.name !== '(hidden)' ? d.source.name : '';
    const lead = name && !t.toLowerCase().startsWith(name.toLowerCase()) ? name : '';
    return { text: t, lead, title: (lead ? lead + ': ' : '') + String(d.abilityTrigger || t) };
  }
  const NUMW = '(?:x|\\d{1,3}|one|two|three|four|five|six|seven|eight|nine|ten)';
  /**
   * R16 prompt: Forge's target line as an instruction: "Balefire Liege: select target player or planeswalker" -> "Choose a
   * player or planeswalker.", "select up to two target creatures" -> "Choose up to two creatures.", "Select any target"
   * with "(3 more can be targeted)" -> "Choose any target (up to 3)." Null when the line is not Forge's usual one.
   */
  function targetInstr(tp, d) {
    let s = String(tp || '').replace(/\s+/g, ' ').trim();
    const more = /\((\d+) more can be targeted\)\s*$/.exec(s);
    if (more) s = s.slice(0, more.index).trim();
    const name = d.source?.name || '';
    if (name && s.toLowerCase().startsWith(name.toLowerCase() + ':')) s = s.slice(name.length + 1).trim();
    else s = s.replace(/^[^:]{2,60}:\s*(?=(?:select|choose)\b)/i, '');
    if (!/^(?:select|choose)\s+\S/i.test(s)) return null;
    s = s.replace(/^(?:select|choose)\s+/i, '').replace(/[.\s]+$/, '').replace(/ to distribute damage to$/i, '');   // (the text above says how the damage is divided)
    if (/^target\s+\S/i.test(s)) { s = s.replace(/^target\s+/i, ''); if (!/^(?:a|an|the|any|each|up to|\d)\b/i.test(s)) s = (/^[aeiou]/i.test(s) ? 'an ' : 'a ') + s; }
    s = s.replace(new RegExp(`\\b((?:up to )?${NUMW}|any number of) target\\b`, 'i'), '$1');
    let out = `Choose ${s}`;
    if (/^Enchant\b/.test(String(d.abilityText || '')) && /^an? \w+$/i.test(s)) out += ' to enchant';   // an Aura spell (Rancor)
    const n = more ? Number(more[1]) : 0;
    if (n > 1 && !/\bup to\b|\bany number\b/i.test(s)) out += d._doneN ? ` (up to ${n} more)` : ` (up to ${n})`;
    else if (n >= 1 && d._doneN) out += ` (${n} more allowed)`;
    return out + '.';
  }
  /** R16 prompt: the effect hurts whatever it targets (damage, destroy, exile...): Tab visits your own things last. */
  const HARMFUL = /\b(?:deals? (?:\d+|x|that much) damage|damage to|destroy|exile|sacrifices?|discards?|mills?|loses? (?:\d+|x) life|gets? -\d|counter target|tap target|return target [^.]*to (?:its|their) owner)/i;
  const harmful = d => { const t = String(d?.abilityText || ''); return HARMFUL.test(t) && !/\byou control\b|\breturn (?:it|that card|them|those cards) to the battlefield\b/i.test(t); };
  function primary(label, fn, opts = {}) {
    // R8: labels may carry a key hint (<kbd>); text from the server is escaped by the callers
    if (/<kbd>/.test(label)) els.primary.innerHTML = label; else els.primary.textContent = capFirst(ctx.touchText ? ctx.touchText(label) : label);   // R21 mtable: "Tap a target" 
    els.primary.disabled = !fn;
    // 0.3.3 (table audit: a double-click on "To combat" also answered the attack question 6 ms later with "No attacks";
    // Space twice on "To main 2" ended the turn): the big button ignores a press within 350 ms of a new question
    els.primary.onclick = fn ? () => { if (ctx.decisionAt && performance.now() - ctx.decisionAt < 350) return; fn(); } : null;
    els.primary.classList.toggle('tw-ready', !!fn && !opts.quiet);
    els.primary.classList.toggle('tw-danger', !!opts.danger);
  }
  function dyn(label, fn, cls = '') {
    const b = el('button', 'tw-btn ' + cls, label);
    b.onclick = e => { e.stopPropagation(); fn(); };
    els.dyn.append(b);
    return b;
  }
  function chip(html, cls = '') { const c = el('span', 'tw-chip ' + cls, html); els.chips.append(c); return c; }

  // ---------------------------------------------------------------- replies
  function reply(body, user = true) {
    const d = ctx.decision;
    if (!d) return;
    const msg = Object.assign({ seq: d.seq }, body);
    // R26 loops: "Keep choosing" tells the server with this answer, so it stops offering for this loop
    if (d.loopOffer && !msg.loop && loopHide && loopHide === offerKey(d)) { msg.loop = { mode: 'decline' }; loopHide = null; }
    if (msg.loop) loopPick = null;
    // 0.3.3: "No thanks" to a combo repeat tells the server with this answer (no more offers for it this step)
    // (sent once: the server then offers nothing more for it this step; cleared so a later step can offer again)
    if (d.cycleOffer && !msg.cycle && cycleHide && cycleHide === cycleKey(d)) { msg.cycle = { decline: true }; cycleHide = null; }
    if (msg.cycle) cycleDraft = null;
    // QA3 N3: remember what each source card targeted last, to offer "Always target <it>" next time
    if (d.kind === 'target' && Array.isArray(body.choose) && body.choose.length === 1) {
      const o = d.options.find(x => x.id === body.choose[0]);
      if (o && targetSession) targetSession.click = { seq: d.seq, o };
      const src = o && !o.button ? targetSourceName(d) : null;
      if (src && (o.player || o.card)) lastTargetBySource.set(src, o.player ? { player: o.player } : { card: o.card.name });
    }
    msg.smartStops = Object.assign({}, ctx.settings.stops, pending);
    pending = {};
    // R6 QA: the server skips its AI pace pause while the table's animation speed is Instant (0); any other value turns it back on
    if (ctx.anim && typeof ctx.anim.speed === 'number') msg.animSpeed = ctx.anim.speed;
    msg.packStack = true;   // 0.3.3 (A-143): see unpackStack (a new game asks anew)
    showHold();
    if (user) ctx.metrics.actions++;
    cancelAutoPick();
    lastReplyAt = performance.now();
    ctx.onReply && ctx.onReply(d, msg, user);
    if (d.kind === 'attack' || d.kind === 'block') {   // R19 finish (#9): keep the declared cards lifted until the next state
      declHold = { state: ctx.state, until: performance.now() + 1500 };
      setTimeout(() => { if (declHold && !ctx.decision && ctx.state === declHold.state) render(); }, 1550);
    }
    ctx.decision = null;
    atk = new Map(); blocks = new Map(); extraBlocks = new Map(); blockFocus = null;
    ctx.arrows.stopAim();
    closeMenu();
    ctx.dialogs.close();
    ctx.send(msg);
    render();
  }
  const choose = (ids, user) => reply({ choose: Array.isArray(ids) ? ids : [ids] }, user);
  const passOption = d => d.options.find(o => o.button === 'pass') || d.options.find(o => o.label === 'Pass');

  // ---------------------------------------------------------------- answer-once rules (same as /play)
  function autoAnswer(d) {
    const s = ctx.settings;
    // out of the game (or just conceded): questions that still arrive are answered quietly (QA #7)
    if (ctx.isOut && ctx.isOut()) { politeAnswer(d); return true; }
    // R30 (m11): on a phone, an opponent's end step with an empty stack and nothing you can play is not worth a stop
    if (ctx.phone?.active && d.kind === 'priority' && ctx.state && ctx.state.activePlayer !== ctx.me && ctx.state.phase === 'END_OF_TURN'
      && !(ctx.state.stack || []).length && !pending.hold && !d.held && !(d.options || []).some(o => o.card && !o.mana && o.kindOf !== 'mana' && o.affordable !== false)) {
      const pass = passOption(d);
      if (pass) { ctx.metrics.autoAnswered++; choose(pass.id, false); return true; }
    }
    // QA #6b: the "Keep?" Forge asks right after the bottom step was already answered in the bottom dialog
    if (d.kind === 'mulligan' && ctx.mullAfterBottom) {
      const want = ctx.mullAfterBottom; ctx.mullAfterBottom = null;
      const o = d.options.find(x => (want === 'keep' ? /^keep/i : /^mulligan/i).test(x.label));
      if (o) { choose(o.id, false); return true; }
    }
    if (d.kind === 'mulliganBottom') {
      if (bottomPlan) return bottomStep(d);
      if (bottomCount(d) === 0) {          // a free mulligan: nothing to put back, just confirm (QA #6)
        const ok = d.options.find(o => o.button === 'ok');
        if (ok) { ctx.freeMull = true; choose(ok.id, false); return true; }
      }
    }
    // R15 table-polish (boards-c): "Which dungeon do you want to venture into?" with ONE dungeon (the initiative's Undercity)
    // is not a choice: take it and say so
    if (/which dungeon do you want to venture into/i.test(d.prompt || '')) {
      const real = d.options.filter(o => !o.button);
      if (real.length === 1 && d.options.length === 1 && (d.min ?? 1) >= 1) { ctx.metrics.autoAnswered++; choose(real[0].id, false); ctx.toast(`Venturing into ${shortLabel(real[0].label)} (the only dungeon you can enter)`); return true; }
    }
    // R15 table-polish: the player chose "Don't pay for Rhystic Study for the rest of this game" (only offered when not
    // paying merely gives the opponent a card or a token; unlessSkippable is checked again here)
    if (d.kind === 'payMana' && d.unless && ctx.neverPay.has(d.unlessCard) && unlessSkippable(d)) {
      const no = d.options.find(o => o.button === 'cancel');
      if (no) { ctx.metrics.autoAnswered++; choose(no.id, false); ctx.toast(`Not paying for ${d.unlessCard}: your choice for this game`); return true; }
    }
    if (d.kind === 'payMana' && s.autoPay) {
      const auto = d.options.find(o => !o.card && /^auto/i.test(o.label));   // 0.3.3: never a card named Auto...
      // R10: with "Show which lands auto-pay will tap first" (default on) the payment waits, its sources lit up, for Space
      // R29 (M7): on a phone with Smart auto-pay a spell is paid at once (lift, Cast: two taps, not three); a payment with a
      // hold-up warning still waits (below), and "Let me pick" never auto-pays (autoPay off)
      const preview = s.autoPayPreview !== false && (d.plannedTaps || []).length > 0 && !(ctx.phone?.active && s.payMode !== 'forge');
      // R15 table-prompts2 (boards-c C-1): an "unless that player pays" tax (Rhystic Study, Mana Leak, ward) or your own "you
      // may pay" (Mentor of the Meek, echo) is a choice, not a cost: never paid for you, whatever the auto-pay settings
      // R26 mana: a payment that would leave a card you pinned uncastable ("holdWarning") always waits for you
      // 0.3.3 (payment audit #10): never auto-accept a plan that sacrifices for a Phyrexian Altar ("autoSacrifices")
      // 0.3.3 (hunt batch 1 #3): never pressed for the player when Auto pays life (K'rrik, Phyrexian mana: "autoPaysLife")
      if (auto && !d.lastError && d.canPay !== false && !preview && !d.unless && !d.optional && !d.holdWarning && !d.autoSacrifices && !d.autoPaysLife && !paidWithoutPlan(d)) { ctx.metrics.autoAnswered++; choose(auto.id, false); return true; }
    }
    if (d.kind === 'confirm') {
      // R30 (m3): on a phone, "Sacrifice Terramorphic Expanse?" right after you tapped Activate on that very card (its
      // cost: you already said yes) is answered yes; Cancel / Undo still take the ability back
      if (ctx.phone?.active && !d.important && ctx.lastSourceCard?.name && ctx.lastSource != null && ctx.lastSourceAt && performance.now() - ctx.lastSourceAt < 8000) {
        const m = /^\s*(?:do you want to )?sacrifice ([^?]+)\?\s*$/i.exec(String(d.prompt || '').replace(/^[^\n]*\n/, ''));
        const yes = d.options.find(o => /^(yes|ok)$/i.test(String(o.label).trim()));
        if (m && yes && m[1].trim().toLowerCase() === String(ctx.lastSourceCard.name).toLowerCase()) { ctx.metrics.autoAnswered++; choose(yes.id, false); return true; }
      }
      // R14 table: an optional cast / play / put of a card (Chandra's +1, cascade...) or a question the server marks
      // important is ALWAYS asked: no remembered answer, no rule ever answers it for you
      if (offerVerb(d) || d.important) return false;
      // 0.3.3 (audit): the setting promises graveyard / exile (and library); never a commander going to your hand
      // 0.3.3 (split A #173, C CO-26): only the real "commander to the command zone?" question ("commanderMove"): any other
      // question that merely names the command zone (Hellkite Courser: put a commander from there onto the battlefield) is yours
      if (s.commanderHome && d.commanderMove && /^(Graveyard|Exile)$/.test(String(d.from || ''))) {
        const yes = d.options.find(o => /^(yes|ok|command)/i.test(o.label)) || d.options[0];
        ctx.metrics.autoAnswered++; choose(yes.id, false);
        ctx.tell(commanderHomeText(d.card?.name, d.why, (ctx.player(ctx.me)?.commanders || []).find(c => c.id === d.card?.id))); return true;   // fb-0193
      }
      // 0.3.3 (audit: "Always Yes" to Rhystic Study answered other cards with the same sentence): the key names the card
      // the question is about, else its source; an old answer saved without a card name only applies when there is neither
      const who = (d.card && d.card.name) || (d.source && d.source.name) || '';
      const saved = noRemember(d) ? null : s.remembered[rememberKey(d)]
        ?? (who ? undefined : s.remembered[d.kind + ':' + promptKey(d.prompt)]);
      const o = saved && d.options.find(x => x.label === saved);
      if (o && /^(yes|ok)\b/i.test(o.label) && fewSaid(d)) return false;
      if (o) { ctx.metrics.autoAnswered++; choose(o.id, false); ctx.toast(`Remembered answer: ${o.label}`); return true; }
    }
    // QA3 N7: an opponent's "Looking at cards in X's hand" (reveal:true) needs only an OK: answer it and show the
    // cards in the non-blocking reveal panel (setting "Pause on opponent reveals", off by default)
    if (d.kind === 'confirm' && d.reveal && !s.pauseOnReveals) {
      const ok = d.options.find(o => o.button !== 'pass') || d.options[0];
      if (ok) {
        ctx.metrics.autoAnswered++;
        keepEndTurn();
        choose(ok.id, false);
        ctx.showRevealPanel && ctx.showRevealPanel({ text: revealText(d), cards: d.cards || [], source: d.source });
        return true;
      }
    }
    if (d.kind === 'order' && d.min === d.options.length) {
      // QA4 A2: a saved order matches the same source cards / trigger kinds in any count, not just the exact group
      // 0.3.3: never when the wrong order could kill you right now (server "lifeOrder":"lethal"): that one is asked
      const ids = d.lifeOrder === 'lethal' ? null : applySavedOrder(s, d);
      if (ids && ids.length === d.options.filter(o => !o.button).length) { ctx.metrics.autoAnswered++; keepEndTurn(); choose(ids, false); ctx.toast('Ordered the way you saved'); return true; }
      // QA3 N3 / N6: orders that cannot change anything are answered at once (setting "Auto-order identical triggers")
      // 0.3.3 (audit: two Hero of Bladeholds ordered tokens/cry/tokens/cry, not lethal): "my triggers without choices" is a
      // new setting, off by default (autoOrderMine; the old autoOrderNoChoice, stored as on for everyone, is not read any more)
      const why = (s.autoOrderTriggers ? orderDoesNotMatter(d) : null) || (s.autoOrderMine ? noChoiceOrder(d) : null);
      if (why) {
        ctx.metrics.autoAnswered++; keepEndTurn();
        choose(gainLifeFirst(d.options.filter(o => !o.button)), false);
        ctx.toast(orderSaid(why, d.options.filter(o => !o.button)));
        return true;
      }
    }
    // QA3 N3: "Always target Ashling with Queza's ability" (remembered per source card)
    if (d.kind === 'target') {
      const rt = rememberedTarget(d);
      if (rt) {
        ctx.metrics.autoAnswered++; keepEndTurn(); autoTargets.did(d, ctx.state);
        // R26 loops: the same rule repeats a loop on the server (no round trip per trigger) until that target is gone
        if (d.loopOffer && (d.loopOffer.players || []).includes(rt.option.player)) reply({ choose: [rt.option.id], loop: { mode: 'same' } }, false);
        else choose(rt.option.id, false);
        ctx.toast(`Targeted ${rt.name} (always, for ${rt.source}). Change it in settings.`);
        return true;
      }
    }
    return false;
  }

  /** "Looking at cards in Brannoc's hand" -> "Brannoc revealed" (it is a reveal, not a look at a hand, QA3 N7). */
  function revealText(d) {
    const p = cleanForge(d.prompt || '');
    const m = /looking at cards? in (.+?)['’]s? hand/i.exec(p);
    const names = (d.cards || []).map(c => c && c.name).filter(Boolean);
    const src = d.source && d.source.name ? ` (${d.source.name})` : '';
    if (m) return `${m[1]} revealed ${names.length ? names.join(', ') : 'cards'}${src}`;
    return p || 'Revealed cards';
  }

  /**
   * QA3 N3 / N6: why the order of this "order" question cannot matter (or null): every item comes from the same
   * card, the items read the same, the cards go into exile (a public, unordered zone), or every trigger only
   * gains/loses life or draws cards (the owner's Irulan + Queza + Crawler + Font of Mythos draw steps).
   */
  function orderDoesNotMatter(d) {
    const items = d.options.filter(o => !o.button);
    if (items.length < 2) return items.length ? 'Ordered for you (only one item)' : null;
    const p = String(d.prompt || '');
    if (/exile zone|into exile/i.test(p)) return 'Cards exiled in any order (it does not matter)';
    const isTrigger = /simultaneous|trigger|abilit/i.test(p) || items.every(o => /:/.test(o.label || ''));
    if (!isTrigger) return null;
    const text = o => cleanForge(o.label || '').replace(/^[^:]{1,60}:\s*/, '').trim().toLowerCase();
    const srcOf = o => o.card?.id ?? (/^([^:]{1,60}):/.exec(cleanForge(o.label || '')) || [])[1] ?? null;
    const srcs = new Set(items.map(srcOf));
    // 0.3.3 (H-10: two Flickerwisps, Soul Warden and Wood Elves came back in an order nobody chose): "([Soul Warden])" at the end
    // of a trigger is the card it is about: it counts here, though it isn't shown
    const full = o => text({ label: String(o.label || '').replace(/\(\[([^\]]*)\]\)/g, '\u27e6$1\u27e7') });
    const texts = new Set(items.map(full));
    // 0.3.3 (H-11: Luminous Broodmoth with Soul Warden and Wood Elves): the text doesn't say which card comes back, the server's
    // "about" does ([{id, name, under}]): different cards = your call. Cards of the same name are the same here too, if they come
    // back under the same player. One without "about" isn't compared (Broodmoth: one Wood Elves and eleven dead tokens)
    if (new Set(items.map(aboutCards).filter(Boolean)).size > 1 && items.some(o => movesCard(full(o)) || movesCard(cleanForge(o.effect || '').toLowerCase()))) return null;
    // (J-33, Dingus Egg: the same words, but another player loses the life: when the order can kill, only if the server's "life"
    // says the same for every one and is sure of it ("lifeNotSure"); without it nobody knows)
    const sameLife = items.every(o => o.life && !o.lifeNotSure) && new Set(items.map(o => o.life)).size === 1;
    if (texts.size === 1 && (d.lifeOrder !== 'lethal' || sameLife)) return `Ordered ${items.length} identical triggers for you`;
    if (d.lifeOrder !== 'lethal' && sameButForACard(items, items.map(full), srcs)) return `Ordered ${items.length} triggers of ${items[0].card.name} for you (they differ only in what set them off)`;
    // 0.3.3 (hunt batch 2 #23: at 1 life Phyrexian Arena was put ahead of Fountain of Renewal, and you died): the server says
    // when a loss among them could kill you before the rest resolves: then it is your call. Gain and loss merely mixed
    // (Arena and Fountain at 40 life) is ordered for you, the gain first (gainLifeFirst)
    if (d.lifeOrder === 'lethal') return null;
    // 0.3.3 (audit): "all from one card" is gone: Hero of Bladehold's battle cry and tokens come from one card and their
    // order decides the damage (srcs stays for the identical-text case above)
    void srcs;
    // 0.3.3 (H-12: The Ten Rings with Vislor Turlough at 3 cards: 11 life or 4): one that counts cards in hand or life, or looks
    // at what happened this turn, depends on what the others did before it
    // (hunt: "greater" and "this turn" alone also meant power, or a creature that died: Elemental Bond and Soul Warden asked)
    const counts = t => /\b(?:cards?|fewer|more|less)\b[^.]{0,30}\bin [^.]{0,30}\bhands?\b|\bcards? in [^.]{0,30}\blibrar|\b(?:half|third of)\b[^.]*\blife\b|\blife totals?\b|\blife\b[^.]{0,25}\bthis turn\b|\bdr(?:ew|awn)\b[^.]*\bthis turn\b|\b(?:more|less|fewer|most|least|higher|highest|greatest) life\b|\blife or (?:less|more)\b|\b(?:your|their) speed\b/.test(t);
    // ... or the size or the number it counts changes when you draw or gain life (Ajani's Pridemate, Psychosis Crawler: power; a
    // token for each card drawn: creatures). Shrines or lands don't
    const now = (ctx.state?.players || []).flatMap(p => (p.battlefield || []).map(c => String(c.text || c.oracleText || ''))), onLife = '\\bwhenever (?:you|a player|an opponent) (?:gains?|loses?|draws?)\\b[^.]*';
    const sizes = now.some(x => /\b(?:power|toughness)\b[^.]*\b(?:hands?|life)\b|\bgets? \+[^.]*\b(?:hand|life)\b|\b(?:as long as|if)\b[^.]*\b(?:life|hand)\b[^.]*\bgets? \+/i.test(x) || new RegExp(onLife + '\\b(?:counters?|gets?)\\b', 'i').test(x)), makes = now.some(x => new RegExp(onLife + '\\bcreate', 'i').test(x));
    const sized = whole => { const t = whole.replace(/\bwhen(?:ever)?\b[^,]*,/, ''); return sizes &&   // ("whenever a creature with power 3 or greater enters" is when, not how much)
       /\b(?:power|toughness)\b/.test(t) || makes && /\b(?:for each|equal to|number of|if you control|greatest|fewer|more)\b[^.]*\b(?:power|toughness|creatures?|tokens?|artifacts?|permanents?)\b/.test(t); };
    // life gained may be life lost (Tainted Remedy, Rain of Gore): then "gain first" isn't better
    if (now.some(x => /\bwould\b[^.]*\bgain life\b[^.]*\bloses?\b/i.test(x)) && items.some(o => /\bgains?\b[^.]*\blife\b/.test(text(o)))) return null;
    // Transcendence: at 19 life the gain first kills you
    if ((ctx.state?.players || []).some(p => p.name === ctx.me && (p.battlefield || []).some(c => /\bor more life, you lose the game/i.test(String(c.text || c.oracleText || ''))))) return null;   // Transcendence
    const harmless = t => !counts(t) && !sized(t) && !/\b(?:win|wins|lose|loses) the game\b|\b(?:have|has) (?:exactly )?\d+ life\b/.test(t) && /\b(gains?|loses?|draws?)\b/.test(t) && /\b(life|cards?)\b/.test(t)
      && !/\b(sacrific\w*|destroy\w*|exile\w*|counter\w*|return\w*|search\w*|create\w*|copy|copies|tap|untap|discard\w*|mill\w*|shuffle\w*|attach\w*|damage|choose|chooses|if you do|instead|reveal\w*|put\w*|token|target (creature|permanent|artifact|enchantment|land|spell|card))\b/.test(t);
    // 0.3.3: Zndrsplt and Okaun (twelve of each after a lucky flip): cards drawn and one card doubling its own power, over and
    // over: the doublings are all the same one, and nothing drawn changes them
    const pumps = [...new Set(items.map(text).filter(t => !harmless(t)))];
    const selfPump = t => !/\b(?:target|choose|each|other|may)\b/.test(t) && /\bdouble\b[^.]*\bpower and toughness until end of turn\.?$/.test(t);
    if (pumps.length === 1 && selfPump(pumps[0]) && !items.some(o => harmless(text(o)) && /\bpower\b/.test(text(o)))) return `Ordered ${items.length} triggers for you (order can't matter)`;
    if (items.every(o => harmless(text(o)))) return `Ordered ${items.length} life/draw triggers for you (order can't matter)`;
    return null;
  }

  /**
   * 0.3.3 (hunt): five Kazuul triggers that differ only in the attacker's name asked for an order. True when every item comes
   * from the same permanent, the texts are the same but for ONE card name in the same place, and nothing in them is chosen.
   */
  function sameButForACard(items, texts, srcs) {
    if (srcs.size !== 1 || !items.every(o => o.card && o.card.id != null)) return false;
    if (texts.some(t => /\b(target\w*|choose\w*|may|copy|copies|divide\w*)\b/.test(t))) return false;
    // 0.3.3 (H-10): which card moves first can matter (what comes back sees the next one come back)
    if (texts.some(movesCard)) return false;
    const names = new Set();
    for (const p of ctx.state?.players || []) for (const z of ['battlefield', 'graveyard', 'exile', 'command']) for (const c of p[z] || []) if (c?.name) names.add(c.name.toLowerCase());
    // each text without one known name (the source's own name does not count): one rest must be shared by all of them
    const own = items[0].card.name.toLowerCase(), rests = t => new Set([...names].filter(n => n !== own && t.includes(n)).map(n => t.split(n).join('\u0001')));
    const oneName = list => { const all = list.map(rests); return [...all[0]].some(r => all.every(x => x.has(r))); };
    // (the server's "effect" holds the same name: it was compared as it stands, so a real Kazuul question was still asked)
    const effects = items.map(o => cleanForge(o.effect || '').toLowerCase());
    return oneName(texts) && (new Set(effects).size === 1 || oneName(effects));
  }

  /**
   * QA4 A2: every trigger is yours and none targets, chooses or offers a "may": the order cannot matter for you
   * (setting "Auto-order my triggers without choices"). Irulan + Fate Unraveler, Firesong's damage triggers, etc.
   */
  function noChoiceOrder(d) {
    const items = d.options.filter(o => !o.button);
    if (items.length < 2) return null;
    if (d.lifeOrder === 'lethal') return null;   // 0.3.3 (hunt batch 2 #23): the wrong order could kill you: always yours
    if ((ctx.state?.players || []).some(p => p.name === ctx.me && (p.battlefield || []).some(c => /\bor more life, you lose the game/i.test(String(c.text || c.oracleText || ''))))) return null;   // Transcendence
    const p = String(d.prompt || '');
    if (!(/simultaneous|trigger|abilit/i.test(p) || items.every(o => /:/.test(o.label || '')))) return null;
    const ctl = id => {
      for (const pl of ctx.state?.players || []) for (const z of ['battlefield', 'command', 'graveyard', 'exile', 'hand'])
        if ((pl[z] || []).some(c => c && c.id === id)) return (pl[z].find(c => c.id === id).controller) || pl.name;
      return null;
    };
    const owners = new Set(items.map(o => o.card?.controller || (o.card ? ctl(o.card.id) : null)).filter(Boolean));
    if (owners.size > 1 || (owners.size === 1 && !owners.has(ctx.me))) return null;
    const text = o => cleanForge(o.label || '').replace(/^[^:]{1,60}:\s*/, '').toLowerCase();
    const chooses = t => /\b(target\w*|choose\w*|chosen|choice|may|vote\w*|divide\w*|any order|search\w*|order|sacrific\w*|discard\w*)\b/.test(t);   // 0.3.3: what is sacrificed or discarded is a choice too
    if (items.some(o => chooses(text(o)))) return null;
    return `Ordered ${items.length} of your triggers for you (none targets or chooses)`;
  }

  /** The source card of a target question (for remembered targets): the server's "source", else the prompt / last play. */
  function targetSourceName(d) {
    if (d.source && d.source.name) return d.source.name;
    const top = ctx.state?.stack?.[0];
    const m = /^\s*(?:You (?:cast|activated) )?([^()\r\n:]+?)(?: \(\d+\))?\s*[-:]/.exec(d.prompt || '');
    if (m && (ctx.lastSourceCard?.name === m[1].trim() || top?.source?.name === m[1].trim())) return m[1].trim();
    return ctx.lastSourceCard?.name || null;
  }
  const targetName = o => o.player ? o.player : o.card ? o.card.name : null;
  // R15 live-owner (Lorehold Command: after "3 damage to Corvina" the table offered "Always target Corvina" for "target player
  // gains 3 life"): a source whose text names more than one target (modal / multi-part spells) has slots that mean different
  // things, so "always target X" is neither offered nor applied for it, nor on a later slot of the same spell.
  function multiTargetSource(d) {
    if (targetSession && (targetSession.names || []).length) return true;
    const c = d.source || (ctx.lastSourceCard && (ctx.findCard(ctx.lastSourceCard.id) || ctx.lastSourceCard)) || {};
    return (String(c.text || c.oracleText || '').match(/\btarget\b/gi) || []).length > 1;
  }
  const autoTargets = autoLimit();
  let fewTold = new Set();
  /** fewCards, and why you are asked again: each reason is said once a game. */
  function fewSaid(d) {
    const why = fewCards(d, ctx.state, ctx.me);
    if (why && !fewTold.has(why)) { fewTold.add(why); ctx.toast(why === 'life' ? "Your life is low, so you're asked again." : "Drawing could run you out of cards, so you're asked again."); }
    return why;
  }
  function rememberedTarget(d) {
    if (someTargeted(d) || !autoTargets.ok(d, ctx.state)) return null;   // 0.3.3 (K-5): choosing it again would take it back
    if (ok(d) || (d.max ?? 1) > 1 || d.retarget || multiTargetSource(d)) return null;   // R15 table-prompts2: never on a retarget
    const src = targetSourceName(d); if (!src) return null;
    const rule = ctx.settings.rememberedTargets[src]; if (!rule) return null;
    // 0.3.3 (table audit): never when Forge refused the last pick, nor when copies with that name have different
    // controllers (it could pick your own Llanowar Elves for Royal Assassin)
    if (d.lastError) return null;
    if (!rule.player) {
      const same = d.options.filter(o => !o.button && o.card && o.card.name === rule.card);
      const ctl = new Set(same.map(o => ctx.controllerOf ? ctx.controllerOf(o.card.id) : o.card.controller));
      if (ctl.size > 1) return null;
    }
    const option = d.options.find(o => !o.button && (rule.player ? o.player === rule.player : o.card && o.card.name === rule.card));
    if (option && fewSaid(d)) return null;
    return option ? { option, name: rule.player ? (rule.player === ctx.me ? 'yourself' : rule.player) : rule.card, source: src } : null;
  }
  const ok = d => d.options.find(o => o.button === 'ok');
  /** Last pick per source card (this session), so the next target question can offer "Always target <it>". */
  const lastTargetBySource = new Map();

  /** While an End turn run is going on, an answer given for you keeps it going (QA3 N7: reveals and order prompts broke it). */
  function keepEndTurn() {
    const run = ctx.endTurnRun && ctx.endTurnRun();
    if (!run || !ctx.state) return;
    // never past your own next turn: only while it is someone else's turn, or still the turn the run started in
    if (ctx.state.activePlayer !== ctx.me || ctx.state.turn === run.turn) { pending.endTurn = true; passingRun = true; }
  }

  /** A harmless answer: pass, cancel, Forge's own "Auto", or the fewest picks allowed. */
  function politeAnswer(d) {
    ctx.metrics.autoAnswered++;
    if (d.kind === 'priority') { const p = passOption(d); if (p) return choose(p.id, false); }
    // R15 table-prompts2: a player who is out never pays a pay-or-else tax for nothing
    if (d.kind === 'payMana' && (d.unless || d.optional)) { const no = d.options.find(o => o.button === 'cancel'); if (no) return choose(no.id, false); }
    const auto = d.options.find(o => !o.card && /^auto/i.test(o.label));   // 0.3.3: never a card named Auto...
    if (auto && d.kind !== 'mulliganBottom') return choose(auto.id, false);
    if (d.kind === 'number' && !d.options.length) return reply({ number: d.min }, false);
    if (d.kind === 'text') return reply({ text: d.initial || '' }, false);
    if (d.kind === 'assignDamage' || d.kind === 'divide') {
      const t = d.options.find(o => !o.button); return reply({ amounts: t ? { [t.id]: d.total } : {} }, false);
    }
    const cancel = d.options.find(o => o.button === 'cancel' || /^(cancel|no|decline)/i.test(o.label));
    if (cancel && d.min <= 1 && !/^mulligan/.test(d.kind)) return choose(cancel.id, false);
    const keep = d.options.find(o => /^(keep|ok|yes)/i.test(o.label));
    if (keep && d.max <= 1) return choose(keep.id, false);
    const n = Math.max(0, d.min || 0);
    const items = d.options.filter(o => !o.button);
    return choose((items.length >= n ? items : d.options).slice(0, n).map(o => o.id), false);
  }

  /** How many cards Forge still wants on the bottom ("Return 2 card(s) to the bottom of your library"). */
  function bottomCount(d) {
    const m = /(\d+)\s*card/i.exec(d.prompt || '');
    return m ? Number(m[1]) : Math.max(1, d.max || 1);
  }
  /** Forge takes the bottom cards one click at a time: send the player's picks one per question, then OK. */
  function startBottom(ids) {
    bottomPlan = { ids: [...ids], sent: new Set(), first: true };
    ctx.bottomed = new Set(ids);          // QA #6a: the hand behind the dialog stops showing them at once
    const d = ctx.decision;
    if (d && d.kind === 'mulliganBottom') bottomStep(d);
  }
  function bottomStep(d) {
    const next = bottomPlan.ids.find(id => !bottomPlan.sent.has(id));
    const user = bottomPlan.first; bottomPlan.first = false;
    if (next != null) {
      const o = d.options.find(x => x.card?.id === next && !x.button);
      if (o) { bottomPlan.sent.add(next); choose(o.id, user); setPrompt('Mulligan', 'Putting your cards on the bottom…', 'tw-idle'); return true; }
    } else {
      const ok = d.options.find(o => o.button === 'ok');
      bottomPlan = null;
      if (ok) { choose(ok.id, false); return true; }
    }
    bottomPlan = null;                     // Forge did not take it as planned: ask the player again
    ctx.toast('Please choose the cards for the bottom again', 'bad');
    return false;
  }

  // ---------------------------------------------------------------- render the open decision
  function render() {
    clearMarks();
    const d = ctx.decision, st = ctx.state;
    // R31 (7): "Hold" pressed during an AI turn on the phone stopped the game at this, your next chance to act: the
    // usual stops come back
    if (pending.stopNext && d) { pending.stopNext = false; ctx.send({ type: 'settings', smartStops: Object.assign({}, ctx.settings.stops) }); showHold(); ctx.toast('Stopped: your chance to act'); }
    if (ctx.renderPlayZone) ctx.renderPlayZone(d);   // R11: the "Playable now" tray (cards from exile / graveyards / library tops)
    ctx.markTargetTabs?.(d);   // R26 targeting: opponent tabs whose board holds legal targets glow with a count (table.js)
    els.banner.hidden = true;
    const aiActs = !d && !!ctx.phone?.active && !!st && !ctx.gameIsOver && !(ctx.isOut && ctx.isOut());   // R30 (M12): usable while an AI acts
    els.endTurn.disabled = !(d && d.kind === 'priority') && !aiActs;
    // 0.3.3: while End turn runs, its button says so and stops it (also E or Esc)
    if ((d && d.kind === 'priority') || ctx.gameIsOver) passingRun = false;
    const passing = passingNow();
    if (passing) els.endTurn.disabled = false;
    els.endTurn.classList.toggle('tw-on', passing);
    if (!ctx.phone?.active) els.endTurn.setAttribute('aria-pressed', String(passing));
    const et = els.endTurn;   // the phone layout relabels this button too (phone.js endTurnLabel): swap the text in and out
    if (passing && et.dataset.stopTxt == null) {
      et.dataset.stopTxt = et.textContent; et.dataset.stopTitle = et.title;
      et.textContent = 'Stop passing'; et.title = 'End turn is running: stop it and get asked at your next stop (E or Esc)';
    } else if (!passing && et.dataset.stopTxt != null) {
      et.textContent = et.dataset.stopTxt; et.title = et.dataset.stopTitle || ''; delete et.dataset.stopTxt; delete et.dataset.stopTitle;
    }
    // fb-0173 (Dualcaster Mage in answer to your own Molten Duplication: Hold was grey once the spell was being cast): also while
    // you choose targets, modes or pay: the spell isn't on the stack yet, so the stop comes right after it
    els.hold.disabled = !(d && canHold(d)) && !pending.hold && !aiActs;   // an armed hold can always be switched off
    showHold();
    // 0.3.3 (combos audit #6): also when the same opponent trigger stopped you again (a drain loop: one item at a time)
    els.resolveAll.hidden = !(d && d.kind === 'priority' && ((st?.stack?.length || 0) >= 2 || (d.repeatStop >= 2 && st?.stack?.length)));
    if (els.resolveAll.dataset.tip == null) els.resolveAll.dataset.tip = els.resolveAll.title || '';
    els.resolveAll.title = d?.repeatStop >= 2 ? 'The same trigger keeps coming back: let it resolve each time (R). Anything else that targets you still stops you' : els.resolveAll.dataset.tip;
    // R15 table-polish (LO-18): Hold and End turn are gone (not dimmed) once you are out or the game is over; N6: the small
    // End turn also steps aside when the big button already says "End turn" (renderPriority). visibility keeps the layout.
    const gone = !!((ctx.isOut && ctx.isOut()) || ctx.gameIsOver);
    els.hold.style.visibility = els.endTurn.style.visibility = gone ? 'hidden' : '';
    if (els.undo) els.undo.style.visibility = gone ? 'hidden' : '';   // R17 mana: a dead Undo next to "You are out" / the game over is gone too
    showUndo(d);
    // R15 table-polish: each "don't pay for <card>" rule of this game is a small chip; a click asks again from then on
    if (!gone) for (const n of ctx.neverPay.list()) {
      const c = chip(`Not paying for ${esc(n)} ${icon('close')}`, 'tw-chip-np');
      c.title = `You chose not to pay for ${n} for the rest of this game. Click to be asked again.`;
      c.setAttribute('role', 'button'); c.tabIndex = 0;
      c.onclick = ev => { ev.stopPropagation(); ctx.neverPay.remove(n); ctx.toast(`${n} will ask you again`); render(); };
    }
    root.classList.toggle('tw-my-prio', !!d);
    // R8: the gap between two target questions of one spell (no decision open) keeps what was already chosen
    if (d?.kind !== 'target' && !isSourcePick(d)) { if (d) { if (targetSession) lastAim = { src: targetSession.srcCard, names: [...(targetSession.names || [])] }; targetSession = null; } parkedSeq = null; cancelAutoPick(); ctx.arrows.stopAim(); ctx.collapseAuto(); }   // R17 choices: a source pick aims too
    if (!d || !['target', 'payMana', 'choose', 'number'].includes(d.kind)) ctx.hideCasting();
    // R19 table: paying for a spell with no target (Volcanic Fallout) showed it nowhere: it had left the hand and the stack
    // said "Empty". It shows as "You · Casting" at the top of the stack, as a targeted spell already did while aiming.
    else if (d.kind === 'payMana' && !d.unless && !d.optional && d.source?.id != null && d.source.name && !cardEl(d.source.id) && !stackItemOf(d.source.id)) ctx.showCasting(d.source);
    if (d && d.kind !== 'payMana') manualPay = null;   // R15 table-prompts2
    if (ctx.isOut && ctx.isOut()) {
      els.endTurn.disabled = true; els.hold.disabled = true; els.resolveAll.hidden = true;
      if (els.undo) { els.undo.disabled = true; els.undo.title = 'Undo: you are out of the game'; }
      // R2-10: the "you are out" notice lives here in the action panel, never over the opponents' names
      if (ctx.outWaits?.()) setPrompt('You conceded', "You're out as soon as the game gets to it.", 'tw-idle tw-out-prompt');
      else setPrompt('You are out', (ctx.outText ? ctx.outText() + ' ' : '') + (ctx.state && !ctx.gameIsOver ? 'The others play on: you are watching.' : ''), 'tw-idle tw-out-prompt');
      primary(`${icon('exit')} Leave the table`, ctx.exit ? () => ctx.exit() : null, { quiet: true });
      els.primary.innerHTML = `${icon('exit')} Leave the table`;
      ctx.dialogs.close();
      return;
    }
    markHand(d);
    if (!d) {
      // R15 table-polish (live-modes): after a game over (a team win too) nobody is thinking any more
      const thinking = !ctx.gameIsOver && st?.priorityPlayer && st.priorityPlayer !== ctx.me;
      const held = !ctx.gameIsOver && st && ctx.paused;   // R19 pause: nobody is thinking: the game waits for Play
      setPrompt('', ctx.gameIsOver ? 'Game over' : held ? (ctx.pausedText?.() || 'Paused') : st ? (thinking ? `${st.priorityPlayer} is thinking…` : 'Waiting…') : 'Connecting…', 'tw-idle' + (thinking && !held ? ' tw-thinking' : ''));
      // N1: nothing from the server for a long time: say so, and offer to ask for the open question again
      if (st && !ctx.gameIsOver && ctx.stalledFor && ctx.stalledFor() > 20000) {   // R15 table-polish: not after the game
        const mineNow = ctx.stateWaitsForMe && ctx.stateWaitsForMe();
        setPrompt('Still waiting', mineNow ? 'The game should be asking you something, but no question has arrived. Ask the server again.' : thinking ? `Still waiting for ${st.priorityPlayer}… If the game seems stuck, ask the server again.` : 'Nothing has arrived for a while. If the game seems stuck, ask the server again.', 'tw-idle tw-thinking');
        dyn(`${icon('link')} Reconnect`, () => ctx.resync && ctx.resync(true)).title = 'Ask the server for the open question again (and reconnect if needed)';
      }
      if (loopRun && !ctx.gameIsOver) {   // R26 loops: a loop repeating for you on the server: a counter and Stop
        setPrompt('Repeating', loopText(loopRun), 'tw-idle tw-thinking tw-loop-run');
        dyn(`${icon('close')} Stop <kbd>Esc</kbd>`, stopLoop, 'tw-btn-cancel tw-loop-stop').title = 'Stop repeating: the next question is yours again';
      }
      primary(st?.stack?.length ? 'Resolve' : 'Pass', null);
      ctx.dialogs.close();
      ctx.arrows.follow(30);
      return;
    }
    switch (d.kind) {
      case 'priority': renderPriority(d); break;
      case 'target': renderTarget(d); break;
      case 'attack': renderAttack(d); break;
      case 'block': renderBlock(d); break;
      case 'payMana': renderPay(d); break;
      case 'choose':   // R17 choices: "choose a source" (Deflecting Palm) is clicked on the table
        if (isSourcePick(d) && renderSourcePick(d)) break;
      // falls through
      default:
        setPrompt('Your choice', String(d.prompt || '').replace(/\s*\bRemaining (?:mana )?cost:[\s\S]*$/i, '').replace(/\s*\(or:\s*([^)]*?)[\s.]*\)\s*$/i, ". If you don't: $1."));   // R15 table-polish (LO-20)   // 0.3.3 (D-157): the window beside it shows what is left to pay, in symbols
        primary('Answer above', null, { quiet: true });
        if (ctx.dialogs.current !== d) ctx.dialogs.open(d);
    }
    if (d.sameOffer) renderSameOffer(d);   // fb-0137: many identical triggers wait
    if (d.loopOffer && !(loopPick && loopPick.seq === d.seq)) renderLoopOffer(d);   // R26 loops
    else if (d.cycleOffer) renderCycleOffer(d);   // 0.3.3: combos the player drives
    ctx.arrows.follow(30);
  }

  function renderPriority(d) {
    const st = ctx.state;
    // R15 table-prompts: the server's plain priority list (smart stops off) has no "kindOf": read it from the label's verb,
    // so the play menu never says "Activate" for a spell
    for (const o of d.options) if (o.card && !o.kindOf) o.kindOf = o.mana ? 'mana' : /^Cast /.test(o.label || '') ? 'spell' : /^Play /.test(o.label || '') ? 'land' : 'ability';
    const byCard = new Map();
    for (const o of d.options) if (o.card) { if (!byCard.has(o.card.id)) byCard.set(o.card.id, []); byCard.get(o.card.id).push(o); }
    let playable = 0, maybe = 0, cant = 0;
    for (const [id, opts] of byCard) {
      // mana abilities are not "plays": they neither count nor glow (QA #17); they stay clickable when auto-pay is off.
      // Cards Forge thinks you cannot pay for get the "?" look and are counted apart.
      const real = opts.filter(o => !o.mana && o.kindOf !== 'mana');
      if (!real.length) continue;
      const e = cardEl(id); if (!e) continue;
      // R19 rules (#9): the "?" is only for a card you may still be able to pay for ("maybe"; older servers: always);
      // one that clearly can't be paid now ("maybe":false: Banefire with only a Plains) gets no mark, its hover says why
      if (real.every(o => o.affordable === false)) { if (real.some(o => o.maybe !== false)) { maybe++; mark(e, 'tw-unaff'); } else cant++; } else { playable++; mark(e, 'tw-playable'); }
    }
    const top = st.stack?.[0];
    const mine = st.activePlayer === ctx.me;
    let label;
    // N7: an opponent's item "resolves", it is not you resolving their creature
    if (top) label = top.controller !== ctx.me ? 'Let it resolve' : top.spell === false ? 'Resolve ability' : `Resolve ${shortName(top.source?.name || 'top')}`;
    else if (mine) label = ({ MAIN1: hasAttackers() ? 'To combat' : 'To main 2', COMBAT_DECLARE_ATTACKERS: 'To blocks', COMBAT_DECLARE_BLOCKERS: 'To damage', MAIN2: 'End turn', END_OF_TURN: 'Pass' })[st.phase] || 'Next';
    // R15 newcomer: attacked, with an untapped creature: "Pass" read like giving up; the next step is your block
    else label = st.phase === 'COMBAT_DECLARE_ATTACKERS' && /attacks you/i.test(d.stop || '') && (ctx.player(ctx.me)?.battlefield || []).some(c => isCreature(c) && !c.tapped) ? 'To blocks' : 'Pass';
    const pass = passOption(d);
    primary(label, pass ? () => choose(pass.id) : null);
    if (label === 'End turn') els.endTurn.style.visibility = 'hidden';   // R15 table-polish (N6): one "End turn" button, not two (E still works)
    const why = capFirst(d.stop || '');
    const can = root.classList.contains('tw-offline') ? '' : playable ? `${playable} card${playable > 1 ? 's' : ''} can be played${maybe ? ` (+${maybe} you may not afford)` : ''}. ` : maybe ? `Nothing affordable (${maybe} marked "?"). ` : cant ? 'Nothing you can afford yet. ' : '';
    const byHand = ctx.settings.autoPay && handMana(d) && d.options.some(o => o.mana) ? `${ctx.phone?.active ? 'Tap' : 'Click'} a land to tap it for mana. ` : '';
    setPrompt(why, `${can}${byHand}Space: ${label}`);
    // R17 finish: the mid-table banner showed exactly the dock's tag ("Bob attacks you with 3 creatures") a second time;
    // the dock says it (and the arrows show it), so the banner stays hidden here
  }
  // #29: cut at a word boundary, never mid-word ("Resolve Ghalta, Primal Hu…" -> "Resolve Ghalta…")
  const shortName = n => { if (n.length <= 20 || (ctx.phone?.active || ctx.touchText?.('click') === 'tap')) return n;   // R31: never cut on the phone (its buttons wrap)
    const cut = n.slice(0, 19); const sp = cut.lastIndexOf(' '); return (sp > 8 ? cut.slice(0, sp) : cut).replace(/[,\s]+$/, '') + '…'; };
  let unaffArmed = null;
  /** R15 final-table: the server's "Not enough mana: ... Cancel takes it back." without the Cancel sentence (said by the buttons). */
  const noCancelText = r => String(r).replace(/\s*Cancel takes (?:it|the card) back\.?/i, '').trim();
  /** Item 6 / N12: why a hand card can't be played right now ('' = playable or unknown). */
  function whyNot(id, d = ctx.decision) {
    const st = ctx.state; if (!st) return '';
    const me = ctx.player(ctx.me);
    let c = (me?.hand || []).find(x => x.id === id);
    // R16 castable: your commander waiting in the command zone says why too (the server's "cantCast")
    const cz = c ? null : (me?.command || []).find(x => x.id === id && (me.commanders || []).some(m => m.id === id));
    if (!c && !cz) return ctx.trayWhy ? ctx.trayWhy(id) : '';   // R15 final-table: a "Playable now" card listed but not offered now
    const opts = d?.kind === 'priority' ? d.options.filter(o => o.card?.id === id && !o.mana && o.kindOf !== 'mana') : [];
    // the server's own reason (e.g. "Not enough mana (needs 2 more)") wins over the table's guess
    if (opts.length) return opts.every(o => o.affordable === false) ? (cardWhy(opts) || (c || cz).cantCast || 'Not enough mana') : '';
    // R16 castable (owner: Jaya's Immolating Inferno "wasn't even an option"): the server's reason from Forge's own checks
    // ("Legendary sorcery: you need a legendary creature or planeswalker", "No legal targets"...), sent for this very step
    if ((c || cz).cantCast) return capFirst((c || cz).cantCast);
    if (!c) return '';
    const mine = st.activePlayer === ctx.me, main = /^MAIN/.test(st.phase || ''), empty = !(st.stack || []).length;
    if (isLand(c) && !isCreature(c)) {
      if (!mine) return 'Lands only on your turn';
      if (!main || !empty) return 'Lands only in your main phase, with an empty stack';
      return d?.kind === 'priority' ? 'You already played a land this turn' : '';
    }
    // 0.3.3 (table audit): a Flash card (Snapcaster Mage) is not sorcery speed; and with no question open the server's own
    // reason (sent for this very step) is the only one to trust
    const flash = (c.keywords || []).some(k => /^flash$/i.test(String(k)));
    if (!flash && d && !isType(c, 'Instant') && !(mine && main && empty)) return 'Only at sorcery speed (your main phase, empty stack)';
    if (!d || d.kind !== 'priority') return '';
    // R16 castable (owner: "say WHICH condition"): an older server sends no "cantCast": quote the card's own condition
    const cond = String(c.text || '').replace(/\([^)]*\)/g, ' ').split(/(?<=[.!])\s*|\n+/).map(t => t.trim())
      .find(t => /\bonly (if|during|before|after|when|as|while|on)\b|can't be cast|cast this spell only/i.test(t));
    return cond ? `Only when its condition is met: "${cond}"` : "Can't be cast right now (no legal target, or a condition isn't met)";
  }
  /** The reason shows above a hand card while it is hovered (CSS reads data-why). */
  function markHand(d) {
    const me = ctx.player(ctx.me);
    // R16 castable: also your commander in the command zone (data-why only: its box clips a tooltip; a click toasts the reason)
    for (const c of [...(me?.hand || []), ...(me?.command || []).filter(x => (me.commanders || []).some(m => m.id === x.id))]) {
      const e = ctx.visibleEl(c.id); if (!e) continue;
      const why = ctx.isOut && ctx.isOut() ? '' : whyNot(c.id, d);
      if ((e.dataset.why || '') !== why) { if (why) e.dataset.why = why; else delete e.dataset.why; }
    }
  }
  const hasAttackers = () => (ctx.player(ctx.me)?.battlefield || []).some(c => isCreature(c) && !c.tapped && !c.summoningSick);

  /** A card on the table was clicked. */
  function onCardClick(id, ev) {
    const d = ctx.decision;
    if (!d) {
      // R16 castable (owner: "I couldn't click it to even try"): a hand / commander card that can't be played says why at
      // once, on an opponent's turn or while waiting too; anything else is kept for the next question as before
      const why = !(ctx.isOut && ctx.isOut()) && whyNot(id, null);
      if (why) { ctx.anim.shake(cardEl(id), 0.5); ctx.toast(why); return; }
      queueInput({ type: 'card', id }); return;
    }
    const opts = d.options.filter(o => o.card?.id === id || ctx.pileMembers(id).includes(o.card?.id));
    switch (d.kind) {
      case 'priority': {
        // fb-0151: Krark-Clan Ironworks, Ashnod's Altar ("outlet"): sacrificing is a move of its own, not only a way to pay
        const real = handMana(d) ? opts : opts.filter(o => !o.mana || o.outlet);
        // R15 live-practice: unless Auto-pay is "Let me pick each time" (the name in the table settings, fb-0204), clicking a land or a Treasure at priority did nothing at all
        if (!real.length && opts.some(o => o.mana)) { ctx.toast('Mana is tapped for you when you pay. To tap this by hand, press Hold (H) first, or set Auto-pay to "Let me pick each time" in the table settings (S).'); return; }
        // R17 mana: the land you just tapped for mana (its mana still floating), clicked again, untaps: Forge's undo of that tap
        const tc = !real.length && ctx.findCard(id);
        // 0.3.3 (undo audit #6): matched by the card's id when the server sends it: with two Forests tapped, clicking the
        // first one untapped the last one tapped
        if (tc?.tapped && d.undo?.can && d.undo.label === `Tap ${tc.name} for mana` && (d.undo.cardId == null || d.undo.cardId === id)) { reply({ undo: true }); return; }   // the server's "Undone: ..." toasts
        if (tc?.tapped && d.undo?.can && d.undo.label === `Tap ${tc.name} for mana` && d.undo.cardId !== id) { ctx.anim.shake(cardEl(id), 0.4); ctx.toast(`Undo untaps the last ${tc.name} you tapped first (Z)`); return; }
        if (!real.length) { const why = whyNot(id); if (why) { ctx.anim.shake(cardEl(id), 0.5); ctx.toast(why); } return; }
        // #17 / N11: a card Forge thinks you cannot pay for does not open a dead payment screen on a misclick:
        // the first click says why, a second click within 4 s tries anyway (Forge's check can be wrong)
        if (real.every(o => o.affordable === false) && unaffArmed && unaffArmed.id === id && tooSoon(unaffArmed.at)) return;
        if (real.every(o => o.affordable === false) && !(unaffArmed && unaffArmed.id === id && performance.now() - unaffArmed.at < 4000)) {
          unaffArmed = { id, at: performance.now() };
          ctx.anim.shake(cardEl(id), 0.4);
          ctx.toast(`${cardWhy(real) || 'Not enough mana'} for ${ctx.findCard(id)?.name || 'that'}${real.some(o => o.maybe !== false) ? ' (as far as Forge can tell)' : ''}. Click again to try anyway.`);   // R19 rules (#9)
          return;
        }
        unaffArmed = null;
        if (real.length === 1 && !(ctx.settings.autoPay && real[0].outlet)) return act(real[0], id);   // an outlet: its menu first, a misclick sacrifices nothing
        return openMenu(ev, real, id);
      }
      case 'payMana': {
        // R17 mana (owner: "a click taps the mana and a click untaps it"): a source you tapped for THIS payment, clicked
        // again, untaps and its mana comes off the cost (server option "untap":true). A pile: the card itself first.
        const self = opts.find(x => x.untap && x.card?.id === id);
        // 0.3.3 (split B #48): a double-click tapped the land and untapped it again: the second click is not a change of mind
        if (self && lastTap && lastTap.id === id && performance.now() - lastTap.at < 400) return;
        if (self) { choose(self.id); return; }
        // a pile: tap the hidden members first, so the card you see stays where it is (QA #21)
        // soak B6: sources that can't pay anything still owed ("useless") are not tapped: their mana would only float
        const taps = opts.filter(x => !x.untap && !x.useless);
        const o = taps.find(x => x.card?.id !== id) || taps[0] || opts.find(x => x.untap);
        if (o) { if (!o.untap) lastTap = { id: o.card?.id, at: performance.now() }; choose(o.id); return; }
        const idle = opts.find(x => x.useless);
        if (idle) { ctx.anim.shake(cardEl(id), 0.4); ctx.toast(`${ctx.findCard(id)?.name || 'That'}: ${idle.hint || "its mana can't pay anything still owed"}`); return; }
        // tapped for this payment but not reversible (a sacrificed Treasure, life paid...): say why
        const paid = (d.paidWith || []).find(p => p.id === id || ctx.pileMembers(id).includes(p.id));
        const c = ctx.findCard(id);
        const why = paid && !paid.canUntap ? paid.why
          : c?.tapped ? `${c.name} was already tapped before this payment` : '';
        if (why) { ctx.anim.shake(cardEl(id), 0.4); ctx.toast(why); }
        return;
      }
      case 'attack': return toggleAttacker(id, ev);
      case 'block': return blockClick(id, ev);
      case 'target': {         // R8: with the arrow put away, a highlighted target is still picked with a plain click
        // 0.3.3 (table audit): the source itself, clicked within 400 ms of the question opening, is the double-click's
        // second click, not a choice
        if ((id === d.source?.id || id === ctx.lastSource) && ctx.decisionAt && performance.now() - ctx.decisionAt < 400) return;
        const t = [...optOf.keys()].find(x => x.classList?.contains('tw-card') && (Number(x.dataset.cid) === id || ctx.pileMembers(Number(x.dataset.cid)).includes(id)));
        if (t) return pickTarget(t);
        const c = ctx.findCard(id);
        if (c) { ctx.anim.shake(cardEl(id), 0.5); ctx.toast(isTargeted(d, id) ? `${c.name} is already chosen` : `${c.name} is not a legal target for this`); }
        return;
      }
      case 'choose': {         // R17 choices: a source on the table (the arrow put away, or a plain click)
        if (!isSourcePick(d)) return;
        const t = [...optOf.keys()].find(x => x.classList?.contains('tw-card') && (Number(x.dataset.cid) === id || ctx.pileMembers(Number(x.dataset.cid)).includes(id)));
        if (t) return pickSource(t);
        quietClick(cardEl(id));
        return;
      }
    }
  }

  /** Play an option; remember its card so a following target arrow starts from it. */
  function act(o, cardId) {
    ctx.lastSource = cardId ?? o.card?.id ?? null;
    ctx.lastSourceCard = o.card || null;
    ctx.lastSourceAt = performance.now();   // R30 (m3)
    choose(o.id);
  }

  /** 0.3.3 (hunt): a Mount's row said only "Activate: Tap any number of untapped creatures...": "Saddle 3" (a Vehicle's too, unless it says Crew). */
  function tapPower(o, cardId) {
    const t = String(o.ability || o.label || '');
    if (!/\btap any number of\b[^:]*\btotal power\b/i.test(t) || /\b(?:saddle|crew)\b/i.test(t)) return '';
    const c = ctx.findCard(cardId) || o.card || {}, all = `${(c.keywords || []).join('\n')}\n${c.text || c.oracleText || ''}`;
    const need = (/\btotal power (\d+)/i.exec(t) || [])[1];
    for (const w of ['Saddle', 'Crew']) for (const k of all.matchAll(new RegExp(`\\b${w}[ :](\\d+)`, 'gi'))) if (!need || k[1] === need) return `${w} ${k[1]}`;
    return '';
  }
  function openMenu(ev, opts, cardId) {
    const m = els.menu;
    const seq = ctx.decision?.seq;
    m.innerHTML = '';
    // 0.3.3 (table audit): a pile of 20 identical Clues listed 20 identical "Activate" rows: one row per distinct action
    const seen = new Set();
    opts = opts.filter(o => {
      const k = [o.kindOf, o.ability, o.altCost, o.altCostText, o.face, o.cost, o.costNow, o.affordable, o.mana ? 1 : 0, o.card?.name, o.grantedBy].join('\u0001');
      if (seen.has(k)) return false;
      seen.add(k); return true;
    });
    for (const o of opts) {
      const b = el('button', o.affordable === false ? 'tw-unaff' : '');
      // R15 live-practice: the server names the face (o.face: "Find" / "Finality", an adventure, an MDFC's back) and an
      // alternative cost (o.altCost / o.altCostText: Overload, Evoke, Force of Will's "instead pay"); both read "Cast" before
      const spaced = t => String(t).replace(/([a-z])([A-Z])/g, '$1 $2');
      // R15 live-practice: Force of Will's cost text is Forge's "Pay 1 life, Exile a Card.Blue+Other card from your hand"
      const costWords = t => cleanForge(String(t).replace(/^\s*pay\s+/i, '').replace(/\ba Card\.([A-Za-z]+)(\+Other)? card\b/g, (m, c, other) => `${other ? 'another' : 'a'} ${c.toLowerCase()} card`).replace(/,\s*([A-Z])/g, (m, c) => `, ${c.toLowerCase()}`));   // 0.3.3: web-slinging's "Return a Creature.tapped you control" in words
      const alt = o.kindOf === 'spell' ? (o.altCostText ? `instead pay ${costWords(o.altCostText)}` : o.altCost ? spaced(o.altCost) : '') : '';
      const what = o.outlet ? 'Use for mana' : o.mana ? 'Tap for mana' : o.kindOf === 'spell' ? (o.face ? `Cast ${o.face}` : 'Cast') : o.kindOf === 'land' ? (o.face ? `Play ${o.face}` : 'Play land') : tapPower(o, cardId) || 'Activate';
      // two ways to play the same card (pathways, adventures, split cards): say which face
      const twins = opts.filter(x => x.kindOf === o.kindOf).length > 1;
      // R15 table-prompts: when the server names the face or the alternative cost, that is the difference: no reminder text
      // after it ("Overload · You may cast this spell for…", "Cast Harnfel… Harnfel…"). The plain twin names its front face
      // (an MDFC) or says "normal cost" (next to Overload, Evoke, Dash…)
      const others = twins ? opts.filter(x => x !== o && x.kindOf === o.kindOf) : [];
      const face = !twins || o.face || alt ? alt
        : others.some(x => x.face) ? (o.card?.name || '')
        : others.some(x => x.altCost || x.altCostText) ? 'normal cost'
        : (/\(([^)]+)\)\s*$/.exec(o.ability || '')?.[1] || o.ability || shortLabel(o.label));
      const detail = o.kindOf === 'spell' || o.kindOf === 'land'
        ? [...(String(face).length > 60 ? [extraWords(o, face), face] : [face, extraWords(o)]), o.zone && o.zone !== 'Hand' ? `from ${o.zone.toLowerCase()}` : '', grantWords(o), taxWords(o)].filter(Boolean).join(' · ')
        : (o.ability || shortLabel(o.label));
      b.innerHTML = `<span class="tw-menu-cost">${priceHtml(o)}</span><b>${what}</b><span class="tw-menu-detail">${esc(cleanForge(detail))}</span>${o.affordable === false ? `<i>${esc(whyCant(o, opts))}</i>` : ''}`;   // R19 rules (#9); 0.3.3: the server's own reason
      b.onclick = e => {
        e.stopPropagation(); closeMenu();
        // the game moved on while the menu was open: its options belong to an old question
        if (ctx.decision?.seq !== seq) { ctx.toast('The game moved on: click the card again'); return; }
        act(o, cardId);
      };
      m.append(b);
    }
    m.hidden = false;
    // R23 table: on a phone the menu is an action sheet at the bottom (table.css) titled with the card's name; a tap outside
    // it only closes it (it used to fall through and play / open the card under the finger)
    if (root.classList.contains('tw-m')) {
      const name = opts.find(o => o.card)?.card?.name || ctx.findCard?.(cardId)?.name || '';
      if (name) m.prepend(el('div', 'tw-menu-h', esc(name)));
      setTimeout(() => root.addEventListener('click', e => { if (!m.hidden && !e.target.closest('.tw-menu')) { e.stopPropagation(); e.preventDefault(); closeMenu(); } }, { capture: true, once: true }), 0);
    }
    const R = root.getBoundingClientRect();
    let cx = ev.clientX, cy = ev.clientY;
    if (!cx && !cy) { const r = cardEl(cardId)?.getBoundingClientRect(); if (r) { cx = r.right; cy = r.top + r.height / 2; } }
    const x = Math.max(8, Math.min(R.width - m.offsetWidth - 8, cx - R.left + 6));
    const y = Math.max(8, Math.min(R.height - m.offsetHeight - 8, cy - R.top - m.offsetHeight / 2));
    m.style.translate = `${x}px ${y}px`;
  }
  function closeMenu() { els.menu.hidden = true; }

  /** Pick an option by id (from the detail panel). */
  function pickOption(oid, cardId) {
    const d = ctx.decision; if (!d) return;
    const o = d.options.find(x => x.id === oid); if (!o) return;
    // the detail panel was opened for an older question: its option ids may mean something else now
    if (cardId != null && o.card && o.card.id !== cardId && !ctx.pileMembers(cardId).includes(o.card.id)) { ctx.toast('The game moved on: try again'); return; }
    if (d.kind === 'priority') return act(o, cardId);
    if (d.kind === 'attack' || d.kind === 'block') return onCardClick(cardId, {});
    if (d.kind === 'target' && o.card) noteName(o, o.card.name);   // R8: the "Chosen" chip
    choose(o.id);
  }

  // ---------------------------------------------------------------- targets (live arrow)
  /** The Chosen chip's names after a click on o: a chosen one ("selected") is taken back. */
  function noteName(o, name) {
    if (!targetSession) return;
    const i = o?.selected ? targetSession.names.lastIndexOf(name) : -1;
    if (i >= 0) targetSession.names.splice(i, 1); else if (!o?.selected) targetSession.names.push(name);
  }
  function renderTarget(d) {
    if (parkedSeq != null && parkedSeq !== d.seq) parkedSeq = null;
    // R15 table-prompts2 (boards-c C-6): "choose new targets for the copy" (Twinferno, Dualcaster Mage, Deflecting Swat): the
    // server's first line says what is being retargeted; the rest is Forge's usual target prompt. Its cancel button KEEPS
    // the current target ("Keep the current target: Hill Giant"): shown as its own choice, never as Cancel / Undo
    if (d.retarget && d._rtLine == null) {
      const p = String(d.prompt || ''), nl = p.indexOf('\n');
      d._rtLine = nl > 0 ? p.slice(0, nl).trim() : p.trim();
      if (nl > 0) d.prompt = p.slice(nl + 1);
    }
    // 0.3.3 (E-6): an opponent's Flagbearer has to be chosen: said in its own chip, not twice
    if (d.mustTarget && !d._must) { d._must = true; d.prompt = targetText(d); }
    const targets = [], placed = new Set();
    if (targetSession && d.source?.id != null && targetSession.srcCard != null && targetSession.srcCard !== d.source.id) targetSession = null;   // another spell
    // R26 loops (owner: "Chosen: Ashling, Ashling, Ashling, …"): the server's "chain" counts stack resolutions, so the next
    // trigger of the same card (Vito, once per drain) starts its own question instead of adding to the last one's picks
    if (targetSession && d.chain != null && targetSession.chain != null && targetSession.chain !== d.chain) targetSession = null;
    if (!targetSession) targetSession = { sourceId: null, picked: [], names: [], srcCard: d.source?.id ?? null, seqs: [], chain: d.chain ?? null };
    // 0.3.3 (K-3): what is chosen comes from the question ("targeted"); an older server doesn't send it: the page's own memory
    const told = Array.isArray(d.targeted);
    if (told && !d._told) { d._told = true; stepTargets(targetSession, d, ctx.me); }
    const refs = told ? [...targetSession.early, ...targetSession.step] : [];
    ctx.splitPiles(d.options.filter(o => o.card && !o.button).map(o => o.card.id), told ? refs.map(r => r.card).filter(Number.isFinite) : targetSession.picked.map(t => Number(t?.dataset?.cid)).filter(Number.isFinite));
    if (told) targetSession.picked = refs.map(r => r.player != null ? playerEl(r.player) : r.card != null ? cardEl(r.card) : null).filter(Boolean);
    if (told) for (const r of targetSession.step) mark(r.player != null ? playerEl(r.player) : cardEl(r.card), 'tw-selected');
    for (const o of d.options) {
      let e = null;
      // R3: an item on the stack (Counterspell): "stackId" names it in state.stack; its "card" is only the
      // item's source (for an ability that is a permanent on the battlefield), so the stack item wins
      if (o.stackId != null && ctx.stackEl(o.stackId)) {
        e = ctx.stackEl(o.stackId);
        mark(e.closest('.tw-sitem'), 'tw-stack-target');
      } else if (o.card) e = cardEl(o.card.id);
      else if (o.player) e = playerEl(o.player);
      // R26 targeting: an opponent whose board is not shown is reached through their tab, and during a target question a tab
      // only opens that board (table.js onTab): it is not marked as a target. Tab / Space can still pick that player.
      // R29 phone: there the chip IS the player (ctx.playerAnchor): it is marked and one tap on it picks them
      const p2 = !!ctx.phone?.active;
      const inTab = !p2 && !!e?.closest?.('.tw-otab');
      if (e) {
        placed.add(o.id);
        const again = optOf.has(e) && targets.includes(e);   // another card of the same pile: its first card is the one a click picks
        if (!again) { if (!inTab) mark(e, 'tw-choosable'); targets.push(e); }
        if (!again || o.card && Number(e.dataset.cid) === o.card.id) optOf.set(e, o.id);
      }
      if (o.player) { const p = panelOf(o.player); if (p && (p2 || !p.classList.contains('tw-otab'))) mark(p, 'tw-targetable'); }
    }
    const ok = d.options.find(o => o.button === 'ok');
    const cancel = d.options.find(o => o.button === 'cancel');
    const onStack = d.options.some(o => o.stackId != null && ctx.stackEl(o.stackId));
    // R8 (owner): cards the table does not show (graveyard, exile, library, someone's hand, command zone) are chosen
    // in a card gallery with full, readable images; cards on the battlefield keep the click-on-the-table arrow
    const off = d.options.filter(o => o.card && !o.button && !placed.has(o.id));
    if (loopPick && loopPick.seq === d.seq && d.loopOffer?.players) { renderLoopPick(d); return; }   // R26 loops: drain order
    const pickedNames = targetSession.names || [];
    // R15 table-prompts (G-9): after Forge refuses a click, its prompt becomes the error ("Rampaging Yao Guai - Cannot target
    // this card (mana value limit exceeded)") and the instruction was lost: keep the instruction, show the error beside it
    if (!d._err) {
      const em = /^\s*(?:[^\n]*?\s[-:]\s+)?((?:Cannot (?:target|enchant) this \w+|The selected card is not)[^\n]*)$/i.exec(String(d.prompt || '').trim());
      if (em) { d._err = em[1].trim(); d._rawPrompt = d.prompt; d.prompt = targetSession.lastPrompt || `Choose a target for ${d.source?.name || 'this'}`; }
      else targetSession.lastPrompt = d.prompt;
    }
    if (!d._err && d.lastError) d._err = d.lastError;
    // R14 table (Reconstruct History, Decimate...): one question per target slot. Say which slot this is ("2 of 5")
    // when the source's text names several targets, so a skipped / chosen slot is never a surprise.
    if (!targetSession.seqs.includes(d.seq)) targetSession.seqs.push(d.seq);
    const srcText = cleanForge((d.source && d.source.text) || (ctx.lastSourceCard && (ctx.findCard(ctx.lastSourceCard.id) || ctx.lastSourceCard).text) || '');
    // R15 table-prompts: Boros Charm's modes, Chandra's three abilities or Brash Taunter's fight each say "target" but only
    // one is asked: count slots only for an instant / sorcery without modes (Reconstruct History, Decimate)
    const srcCardT = d.source || (ctx.lastSourceCard && (ctx.findCard(ctx.lastSourceCard.id) || ctx.lastSourceCard)) || {};
    const spellT = (srcCardT.types || []).some(t => t === 'Instant' || t === 'Sorcery');
    const modalT = /\bchoose (?:one|two|three|four|one or more|one or both|any number)\b|\u2022|\bescalate\b|\bentwine\b/i.test(srcText);
    const slots = spellT && !modalT ? (srcText.match(/\btarget\b/gi) || []).length : 0;
    // R15 table-prompts (G-11, "Done (OK)"): what Forge's OK means here. "skip" = no target for this slot, "none" = no targets
    // at all (several can be chosen), "done" = stop after picks. The server's "skip" marks the first two; an OK without it
    // while nothing is chosen yet (per-opponent "up to one", a refused click) means the same.
    const okT = d.options.find(o => o.button === 'ok');
    const tpT = targetPrompt(d.prompt);
    const manyT = /\bup to (?:x|\d{1,2}|two|three|four|five|six|seven|eight|nine|ten)\b/i.test(tpT) && !/\bup to (?:one|1)\b/i.test(tpT) || /\(\d+ more can be targeted\)/.test(d.prompt || '') || /\bany number of\b/i.test(tpT);
    const tgtListed = (() => { const m = /Targeted:\s*([\s\S]*?)(?:\(\d+ more can be targeted\)|$)/.exec(d._rawPrompt || d.prompt || ''); return m ? m[1].split(/\n/).map(s => s.trim()).filter(Boolean).length : 0; })();
    const doneN = told ? d.targeted.length : Math.max(tgtListed, pickedNames.filter(n => n !== '(none)').length);
    d._doneN = doneN;
    // (an "up to one" slot, min 0 / max 1 without "skip" from an older server, is still a slot to skip, unless the prompt
    // says several targets can be chosen)
    d._okMeans = !okT ? null : okT.skip || !doneN || ((d.min ?? 1) === 0 && (d.max ?? 1) <= 1 && !manyT) ? (manyT && !d._slots ? 'none' : 'skip') : 'done';
    d._step = targetSession.seqs.indexOf(d.seq) + 1;
    d._slots = slots >= 2 && d._step <= slots ? slots : 0;
    if (d._okMeans && d._slots) d._okMeans = 'skip';   // a multi-slot spell (Reconstruct History): OK always skips THIS slot
    if (off.length) {
      d._off = off.map(o => o.id);
      d._onTable = targets.length;
      d._picked = pickedNames;
      if (ctx.dialogs.current !== d) ctx.dialogs.open(d);
    } else if (ctx.dialogs.current && ctx.dialogs.current.kind === 'target') ctx.dialogs.close();
    const parked = parkedSeq === d.seq;
    const tp0 = targetPrompt(d.prompt);   // R14 final: "The Wise Mothman: select up to 6 target creatures (6 more can be targeted)"
    // R16 prompt: what the ability does leads (abilityText); the line under it says what to choose ("Choose a player or planeswalker.")
    // The instruction is the tag ("Choose a player or planeswalker"), so the dock keeps its height on a 720p screen.
    const what = whatOf(d);
    const instr = what && !d.retarget ? targetInstr(tp0, d) : null;
    const tp = instr ? '' : tp0;
    let why = d.retarget ? 'New targets?' : instr ? instr.replace(/\.$/, '') + (d._slots ? ` (${d._step} of ${d._slots})` : '') : d._slots ? `Choose a target (${d._step} of ${d._slots})` : 'Choose a target';
    // R29 phone (owner: "I couldn't target a player"): the banner says plainly what to tap
    const pOpts = ctx.phone?.active && !d.retarget ? d.options.filter(o => o.player && !o.button && !ctx.player(o.player)?.eliminated) : [];
    if (pOpts.length) {
      const meToo = pOpts.some(o => o.player === ctx.me), them = pOpts.some(o => o.player !== ctx.me);
      const cards = targets.some(t => t.closest?.('.tw-card'));
      // R30 (B2): a lit chip picks the player; holding a chip shows that board (its creatures) without picking
      const hiddenBoard = n => !root.querySelector(`.tw-opp[data-name="${CSS.escape(n)}"]:not([hidden])`);
      const elsewhere = them && (ctx.state?.players || []).some(p => p.name !== ctx.me && !p.eliminated && hiddenBoard(p.name) && d.options.some(o => o.card && !o.button && ctx.controllerOf(o.card.id) === p.name));
      why = (!them ? (cards ? 'Tap a lit card or your chip' : 'Tap your own chip')
        : cards && elsewhere ? 'Tap a target, or hold a chip to see that board'
        : elsewhere ? 'Tap a player, or hold one to see their creatures'
        : cards || d.options.some(o => o.card && !o.button) ? 'Tap a lit card or a player' : `Tap a player at the top${meToo ? ' (or yours)' : ''}`) + (d._slots ? ` (${d._step} of ${d._slots})` : '');
    }
    setPrompt(why, ((d.retarget ? rtLead(d, tp) : '') + (d.retarget && !off.length ? '' : off.length
      ? (targets.length ? `${tp} Pick a card in the window, or click a highlighted target on the table (View battlefield).` : tp)
      : `${tp}${!targets.length ? ' (no target is on the table: use the buttons)' : onStack ? ' Targets on the stack are marked in the stack column.' : ''}${parked ? `${!tp || /[.!?)]\s*$/.test(tp) ? '' : '.'} Arrow put away: click a highlighted target (Tab brings the arrow back). Esc ${d.retarget ? 'keeps the current target' : 'cancels'}.` : ''}`)).trim(), 'tw-aim-prompt', what);
    if (tp !== d.prompt) els.prompt.title = d.prompt || '';
    // R8: what is already chosen for this spell stays visible in the dock
    if (pickedNames.length) chip(`${icon('check')} Chosen: ${pickedNames.map(n => n === '(none)' ? 'skipped' : esc(n)).join(', ')}`, 'tw-chip-ok tw-picked-chip');   // R15 live-owner: skipped slots read "skipped", as in the gallery
    if (d.mustTarget) chip(`${icon('warn')} ${esc(d.mustTarget)}`, 'tw-chip-warn tw-unclamp');
    if (d._err) chip(`${icon('warn')} ${esc(capFirst(d._err))}`, 'tw-chip-bad').title = 'Forge refused the last click: choose another target';   // R15 table-prompts (G-9)
    for (const o of d.options.filter(o => !o.card && !o.player && !o.button)) {
      const k = keepButton(o), b = dyn((k ? icon('check') + ' ' : '') + esc(o.label), () => choose(o.id), k ? k.cls : '');
      if (k) b.title = k.title;   // 0.3.3 (CA-15)
    }
    // R2-23: one Cancel (with its key); the big button only says what to do
    if (cancel && d.retarget) {   // R15 table-prompts2: the keep button, with the server's label
      dyn(`${icon('check')} ${esc(capFirst(cancel.label))} <kbd>Esc</kbd>`, () => choose(cancel.id), 'tw-btn-skip tw-btn-keep').title = 'Leave the targets as they are (Esc)';
      for (const n of String(d.currentTargets || '').split(/,\s*/).filter(Boolean)) {
        const c = chip(`${icon('link')} Now: ${esc(n)}`, 'tw-chip-ok tw-chip-hover tw-rt-chip');
        const els_ = () => (ctx.state?.players || []).flatMap(p => [p.name === n ? playerEl(p.name) : null, ...(p.battlefield || []).filter(x => x.name === n).map(x => cardEl(x.id))]).filter(Boolean);
        c.title = `The current target: ${n}`;
        c.onmouseenter = () => els_().forEach(x => x.classList.add('tw-snap'));
        c.onmouseleave = () => els_().forEach(x => x.classList.remove('tw-snap'));
      }
    } else if (cancel && ctx.phone?.active && !ok && /\b(?:when|whenever|at)\b[^.]*\byou may\b/i.test(`${what?.text || ''} ${srcText}`) && !spellT) {
      dyn(`${icon('close')} Skip`, () => choose(cancel.id), 'tw-btn-cancel tw-btn-skip').title = 'Use no target: the "you may" ability does nothing';   // R29 (m10): an optional trigger's target step can be skipped, and says so
    } else if (cancel) dyn(`${icon('close')} Cancel <kbd>Esc</kbd>`, () => choose(cancel.id), 'tw-btn-cancel');
    // R14 table (Reconstruct History returned nothing; engine.md E3): on an "up to one" slot Forge's OK means "no
    // target here". It was the big "Done (OK)" button that Space presses, so a selected-but-not-sent card was
    // skipped. Now skipping is a separate, explicit "Skip this one" button; Space / the big button never skip.
    // R15 table-prompts: the labels follow d._okMeans (above). The R14 final "pickedHere" test read "(3 more can be
    // targeted)" as "already picked" and offered "Done: no more targets" before any pick (Jaya's Immolating Inferno)
    const skipSlot = ok && d._okMeans !== 'done';
    if (skipSlot) dyn(d._okMeans === 'none' ? 'None: no targets' : 'Skip this one (no target)', () => { targetSession?.names.push('(none)'); choose(ok.id); }, 'tw-btn-skip').title = d._okMeans === 'none' ? 'Choose no targets and go on' : 'Choose no target for this part and go on';
    const basePrimary = () => {
      if (ok && !skipSlot) primary(d._doneN ? `Done (${d._doneN})` : 'Done: no more targets', () => choose(ok.id));   // R15 table-prompts (was "Done (OK)")
      else if (off.length && !targets.length) primary('Choose a card above', null, { quiet: true });
      else primary('Click a target', null, { quiet: true });
    };
    basePrimary();
    // QA3 N3: the same card targeted this player/card last time: offer to always do that (one tick = picked now too)
    const srcName = !ok && !d.retarget && (d.max ?? 1) <= 1 && !someTargeted(d) && !multiTargetSource(d) ? targetSourceName(d) : null;   // R15 live-owner: see multiTargetSource
    const last = srcName ? lastTargetBySource.get(srcName) : null;
    const lastOpt = last && d.options.find(o => !o.button && (last.player ? o.player === last.player : o.card && o.card.name === last.card));
    if (lastOpt && !ctx.settings.rememberedTargets[srcName] && !d.loopOffer) {   // R30b (F1): not beside a loop offer (no room; the offer repeats it)
      const nm = last.player ? (last.player === ctx.me ? 'yourself' : last.player) : last.card;
      const lab = el('label', 'tw-check tw-alwaystarget', `<input type="checkbox"> <span>Always target <b>${esc(nm)}</b> with ${esc(srcName)}${/s$/i.test(srcName) ? '’' : '’s'} ability</span>`);
      lab.title = 'Picks it now, and from now on this card targets it for you automatically (when legal). Undo in settings (S).';
      lab.querySelector('input').onchange = ev => {
        if (!ev.target.checked) return;
        ctx.settings.rememberedTargets[srcName] = last.player ? { player: last.player } : { card: last.card };
        ctx.saveSettings();
        ctx.toast(`${srcName} will always target ${nm} when it can`);
        choose(lastOpt.id);
      };
      (els.optrow || els.dyn).append(lab);   // QA4 A3: its own row, full height, the whole label clickable
    }

    const st = ctx.state;
    // source of the arrow: the card named in the prompt ("Brash Taunter (12) - ..."), else the card just played
    const named = /\((\d+)\)/.exec(d.prompt || '');
    const namedId = named && cardEl(Number(named[1])) ? Number(named[1]) : null;
    // R3: the server's "source" (the spell being cast / the ability's host) comes first when the table shows it
    const dsrc = d.source && d.source.id != null ? d.source : null;
    const dsrcId = dsrc && (cardEl(dsrc.id) || stackItemOf(dsrc.id)) ? dsrc.id : null;
    let srcId = targetSession.sourceId ?? dsrcId ?? namedId ?? ctx.lastSource;
    let src = srcId != null ? (cardEl(srcId) || stackItemOf(srcId)) : null;
    // a spell being cast that the table does not show yet: the "casting" tile from the server's source card
    if (!src && dsrc && targetSession.sourceId == null) { ctx.lastSourceCard = dsrc; srcId = dsrc.id; }
    // a spell being cast is in no zone yet: show it as "casting" at the top of the stack column
    if (!src && ctx.lastSourceCard && (srcId == null || srcId === ctx.lastSourceCard.id)) src = ctx.showCasting(ctx.lastSourceCard);
    if (!src && st.stack?.length) src = ctx.stackEl(st.stack[0].id);
    if (!src) {   // e.g. after a reconnect: rebuild the source from the prompt ("Timely Ward (92) - ...")
      const pm = /^\s*([^()\r\n]+?) \((\d+)\)/.exec(d.prompt || '');
      if (pm) src = ctx.showCasting({ id: Number(pm[2]), name: pm[1] });
    }
    if (targetSession.sourceId == null) targetSession.sourceId = srcId;
    targetSrcEl = src;
    const valid = new Set(targets);
    // R8: nothing to aim at on the table (all targets in the gallery), or the arrow was put away: no live arrow
    if (!targets.length || parked) { ctx.arrows.stopAim(); autoPickSingle(d, targets, ok); return; }
    const nameOfTarget = t => { const o = d.options.find(x => x.id === optOf.get(t)); return !o ? '' : o.card ? o.card.name : o.player === ctx.me ? 'yourself' : o.player; };
    // R16 prompt: a harmful effect (Balefire Liege's 3 damage) aimed at yourself or your own permanent: the big button turns
    // red ("Target yourself"), and Tab visits opponents and their things first. Nothing is ever picked for you here.
    const mineT = t => { const o = d.options.find(x => x.id === optOf.get(t)); return !!o && (o.player ? o.player === ctx.me : !!o.card && ctx.controllerOf?.(o.card.id) === ctx.me); };
    const hurts = harmful(d);
    const ownHarm = t => hurts && mineT(t);
    const taken = t => !!d.options.find(x => x.id === optOf.get(t))?.selected;   // K-3: a click takes it back: last for Tab, and the button says so
    const tabOrder0 = hurts ? [...targets.filter(t => !mineT(t)), ...targets.filter(mineT)] : targets;
    const tabOrder = [...tabOrder0.filter(t => !taken(t)), ...tabOrder0.filter(taken)];
    const aimWords = t => `${taken(t) ? 'Take back' : 'Target'} ${esc(shortName(nameOfTarget(t)))} <kbd>Space</kbd>`;
    const p2 = !!ctx.phone?.active;   // R29 phone: a chip is the player; the board around their cards is not
    ctx.arrows.startAim(src || els.primary, {
      targetOf: node => {
        const tab = node.closest?.('.tw-otab');
        if (tab) { if (!p2) return null; const a = tab.querySelector('[data-anchor]'); return a && valid.has(a) ? a : null; }   // R26 targeting: on a desktop a tab opens that board (table.js onTab), never a target
        const t = node.closest?.('.tw-card, [data-anchor]');
        if (t && valid.has(t)) return t;
        const si = node.closest?.('.tw-sitem');          // R3: anywhere on a targetable stack item (its text too)
        if (si && !node.closest('button')) { const c = si.querySelector('.tw-card'); if (c && valid.has(c)) return c; }
        // 2026-12-18 final QA (w10): a click on a card that is not a legal target (already chosen, hexproof...) never aims at
        // its controller: onMiss says why. The player is their panel / avatar / life / name / empty board.
        if (node.closest?.('.tw-card')) return null;
        const pan = node.closest?.(p2 ? '.tw-opp-head, .tw-me-chip' : '.tw-opp, .tw-me-chip');
        if (pan) { const a = pan.querySelector('[data-anchor]'); if (a && valid.has(a)) return a; }
        return null;
      },
      onPick: t => pickTarget(t),
      // R8: Esc / right-click / a click on empty table put the arrow away; the question stays open (Esc again cancels)
      onCancel: () => parkAim(),
      onEmpty: () => parkAim(),
      // R8: the snapped target is what the big button (and Space / Enter) picks
      onSnap: t => { if (ctx.decision !== d) return; if (t) primary(aimWords(t), () => pickTarget(t), { danger: ownHarm(t) }); else basePrimary(); },
      // N12: a click on something that is not a legal target says why instead of doing nothing
      onMiss: node => {
        if (node.closest?.('.tw-otab')) return;          // R26 targeting: the commander picture on a tab opens the board, no "can't be targeted"
        const ce = node.closest?.('.tw-card');
        const c = ce?._card;
        if (c && c.name) {
          const kw = (c.keywords || []).map(k => String(k).toLowerCase());
          const why = kw.includes('hexproof') && ctx.controllerOf(c.id) !== ctx.me ? ' (hexproof)' : kw.includes('shroud') ? ' (shroud)' : kw.includes('protection') ? ' (protection)' : '';
          ctx.anim.shake(ce, 0.6);
          ctx.toast(isTargeted(d, c.id) ? `${c.name} is already chosen` : `${c.name} can't be targeted by this${why}`);
        } else if (!p2 && node.closest?.('.tw-opp, .tw-me-chip')) ctx.toast('That player is not a legal target for this');   // R29 phone: a chip that is not lit shows that board / sheet instead
      },
      committed: targetSession.picked.filter(x => x && x.isConnected),
      focusList: () => tabOrder,
    });
    if (ctx.arrows.snap) { const t = ctx.arrows.snap; primary(aimWords(t), () => pickTarget(t), { danger: ownHarm(t) }); }
    // R30 (m7): the spell was dragged onto a card (table.js): that card is the target, if it is a legal one
    const dropped = ctx.dropTarget && performance.now() - ctx.dropTarget.at < 8000 ? ctx.dropTarget : null;
    if (dropped) {
      ctx.dropTarget = null;
      const t = targets.find(x => { const o = d.options.find(o => o.id === optOf.get(x)); return dropped.player ? o?.player === dropped.player && !o.card : o?.card?.id === dropped.id; });   // R31 (B1): or a player
      if (t) { pickTarget(t, true); return; }
    }
    autoPickSingle(d, targets, ok);
  }
  /** R29 phone: the players already chosen for the spell being targeted (their chip shows a check). */
  ctx.pickedTargets = () => (ctx.decision?.kind === 'target' && targetSession ? (targetSession.names || []).map(n => n === 'you' ? ctx.me : n) : []);
  let parkedSeq = null;                   // R8: the arrow of this target question was put away (Esc / right-click / empty click)
  /** R15 table-prompts2: the dock line of a retarget question: "The copy of Lightning Bolt (now: Hill Giant): select any target, or keep it." */
  function rtLead(d, tp) {
    const m = /^Choose new targets for (.+?)(?: \(now: (.+?)\))?, or keep/i.exec(d._rtLine || '');
    const what = String(tp || '').replace(/^[^:]{2,60}:\s*/, '').replace(/[.\s]+$/, '') || 'choose a new target';
    if (!m) return `${d._rtLine} `;
    return `${capFirst(m[1])}${m[2] ? ` (now: ${m[2]})` : ''}: ${what.charAt(0).toLowerCase()}${what.slice(1)}, or keep ${m[2] ? 'it' : 'the current ones'}. `;
  }
  let targetSrcEl = null;
  const isTargeted = (d, id) => (d.targeted || []).some(t => t.card === id);
  /** R8: pick a target element: the arrow settles on it at once, then the answer goes out. */
  function pickTarget(t, dropped = false) {
    const d = ctx.decision;
    if (!d || d.kind !== 'target' || !optOf.has(t)) return;
    const o = d.options.find(x => x.id === optOf.get(t));
    // 0.3.3 (split B #47): a double-click on a pinger: its second click landed on the target question it had just opened and
    // the pinger shot itself. The source itself can be picked once the question has been there for a moment
    if (o?.card && !dropped && (o.card.id === d.source?.id || o.card.id === ctx.lastSource) && ctx.decisionAt && performance.now() - ctx.decisionAt < 400) return;
    // 2026-12-18 (QA: dividing damage, the same player clicked again and again read "Done: 128 chosen" beside "1 more
    // allowed"): Forge takes a click on a target its prompt already lists under "Targeted:" as taking that target back,
    // so the count and the Chosen chip drop it instead of adding it again
    const listed = (/Targeted:\s*([\s\S]*?)(?:\(\d+ more can be targeted\)|$)/.exec(d._rawPrompt || d.prompt || '') || [, ''])[1].split(/\n/).map(s => s.trim()).filter(Boolean);
    const nm = o ? (o.card ? o.card.name : o.player === ctx.me ? 'you' : o.player) : null, lnm = o ? (o.card ? o.card.name : o.player) : null;
    const again = Array.isArray(d.targeted) ? !!o?.selected : nm && listed.some(s => s === lnm || s.startsWith(lnm + ' (')) && (o.player != null || targetSession?.picked.includes(t));
    if (again && targetSession) {
      const i = targetSession.names.lastIndexOf(nm); if (i >= 0) targetSession.names.splice(i, 1);
      const j = targetSession.picked.lastIndexOf(t); if (j >= 0) targetSession.picked.splice(j, 1);
    } else {
      targetSession?.picked.push(t);
      if (o) targetSession?.names.push(nm);
    }
    ctx.arrows.stopAim();
    if (targetSrcEl && targetSrcEl !== els.primary) ctx.arrows.settle(targetSrcEl, t);
    choose(optOf.get(t));
  }
  /** R8: put the live arrow away; the targets stay highlighted and clickable, Esc again cancels the spell. */
  function parkAim() {
    const d = ctx.decision;
    cancelAutoPick();
    if (!d || d.kind !== 'target') { ctx.arrows.stopAim(); return; }
    parkedSeq = d.seq;
    ctx.arrows.stopAim();
    render();
  }
  // R2-24: exactly one legal target and only one to choose: light it up, say so, and pick it after a short
  // pause (Esc or right-click cancels in that time). Setting: "Auto-pick a single legal target" (default on).
  let autoPick = null;                    // {seq, timer, el}
  const AUTOPICK_MS = 900;
  function autoPickSingle(d, targets, ok) {
    if (!ctx.settings.autoPickSingle || repeatOffered(d) || ok || (d.max ?? 1) > 1 || askSingle(d) || someTargeted(d) || !autoTargets.ok(d, ctx.state)) return;   // R15 table-prompts2: keeping is a choice too
    const real = d.options.filter(o => (o.card || o.player) && !o.button);
    const others = d.options.filter(o => !o.card && !o.player && !o.button);
    if (real.length !== 1 || others.length || targets.length !== 1) return;
    const t = targets[0], o = real[0];
    const name = o.card ? o.card.name : o.player === ctx.me ? 'you' : o.player;
    t.classList.add('tw-snap', 'tw-autopick');
    setPrompt('Only one legal target', `Targeting ${name}… (Esc cancels)`, 'tw-aim-prompt', whatOf(d));   // R16 prompt
    if (autoPick && autoPick.seq === d.seq) return;          // already counting down (render runs often)
    cancelAutoPick();
    autoPick = { seq: d.seq, el: t, timer: setTimeout(() => {
      const ap = autoPick; autoPick = null;
      ap?.el.classList.remove('tw-autopick', 'tw-snap');
      if (ctx.decision !== d) return;
      ctx.toast(`Targeted ${name}`); autoTargets.did(d, ctx.state);
      if (optOf.has(t)) pickTarget(t); else choose(o.id);
    }, AUTOPICK_MS) };
  }
  function cancelAutoPick() {
    if (!autoPick) return;
    clearTimeout(autoPick.timer); autoPick.el?.classList.remove('tw-autopick', 'tw-snap'); autoPick = null;
  }
  let cancelArm = null;                   // R14 table: {seq, at} of the first Esc on a later target slot
  function cancelTarget() {
    const d = ctx.decision;
    if (!d || d.kind !== 'target') return false;
    // R8 (owner): Esc first puts a live arrow (or a pending auto-pick) away; the next Esc cancels the spell
    if ((ctx.arrows.aiming || autoPick) && !(ctx.dialogs.current === d && !ctx.dialogs.minimized)) { parkAim(); ctx.toast('Arrow put away: click a highlighted target, or press Esc again to cancel'); return true; }
    cancelAutoPick();
    const cancel = d.options.find(o => o.button === 'cancel');
    // R14 table: a later slot of a multi-target spell: one stray Esc would throw away every pick made so far
    // (Forge cancels the whole spell). Ask for a second Esc within 2.5 s.
    if (cancel && (targetSession?.names || []).length && !(cancelArm && cancelArm.seq === d.seq && performance.now() - cancelArm.at < 2500)) {
      cancelArm = { seq: d.seq, at: performance.now() };
      ctx.toast(`Press Esc again to cancel the spell (the ${targetSession.names.length} choice${targetSession.names.length === 1 ? '' : 's'} so far would be lost)`);
      return true;
    }
    cancelArm = null;
    if (cancel) { choose(cancel.id); return true; }
    ctx.toast('This target is required');
    return true;
  }

  // ---------------------------------------------------------------- R26 loops: "This looks like a loop. Keep repeating?"
  /**
   * R26 loops (owner: Vito + Exquisite Blood, "Ashling" clicked dozens of times while the AI runs the same loop at once).
   * The server (LoopRepeat.java) marks the 4th repeat of the same question in one chain ("loopOffer": source, count, kind,
   * answer, answerLabel, players for a player target). One compact banner in the dock offers: repeat until that player is
   * out, then the next (or an order clicked on the opponents), repeat 10 times, or keep choosing. An accepted loop runs on
   * the server with no round trip per trigger; the dock then shows a counter and Stop ({"type":"loop"} messages, onLoop).
   */
  let loopPick = null;                    // {seq, order: [names]} while the player clicks the opponents in drain order
  let loopHide = null;                    // offerKey of the offer answered "Keep choosing" (sent with the next answer)
  let loopRun = null;                     // the server's last {"type":"loop","running":true} while a loop repeats
  let loopAfter = null;                   // R30b (F1): the loop that last stopped ({source, done}): its next offer says so
  const offerKey = d => d?.loopOffer ? `${d.loopOffer.source}|${d.loopOffer.kind}` : null;
  const firstWord = n => String(n || '').split(',')[0].trim();   // "Vito, Thorn of the Dusk Rose" -> "Vito"
  const who = n => n === ctx.me ? 'you' : n;
  function loopText(m) {
    const n = Number(m.done) || 0;
    const tgt = m.target ? `, targeting ${who(m.target)}` : '';
    const lim = m.mode === 'count' ? ` of ${m.limit}` : '';
    if (m.same) return `${firstWord(m.source)}: ${n} of ${m.limit} answered…`;
    if (m.combo) return `${firstWord(m.source)} combo: round ${n}${lim}…`;
    return `${firstWord(m.source)}: ${n}${lim} time${n === 1 ? '' : 's'}${tgt}…`;
  }
  function stopLoop() {
    if (!loopRun) return;
    ctx.send({ type: 'settings', smartStops: { loopStop: true } });
    ctx.toast('Stopping the loop…');
  }
  function startLoop(d, mode, order, times = 10) {
    const lo = d.loopOffer;
    if (!lo || ctx.decision !== d) return;
    let id = lo.answer;
    if (lo.players && order && order.length) id = d.options.find(o => o.player === order[0] && !o.button)?.id ?? -1;
    if (id == null || id < 0) return;
    const loop = mode === 'count' ? { mode, n: times } : mode === 'untilOut' ? { mode, order: [...order] } : { mode };
    loopPick = null;
    loopRun = { source: lo.source, mode, done: 1, limit: mode === 'count' ? times : lo.cap, target: lo.players ? order?.[0] : null };
    reply({ choose: [id], loop });
  }
  let lastLoopN = 10, loopDraft = null;   // the number in the trigger loop's box; what is being typed (a redraw keeps it)
  function renderLoopOffer(d) {
    const lo = d.loopOffer;
    if (!lo || loopHide === offerKey(d) || (ctx.isOut && ctx.isOut())) return;
    const box = el('div', 'tw-loop-offer');
    const src = firstWord(lo.source);
    const verb = lo.kind === 'target' ? 'keeps triggering' : 'keeps asking';
    // R30b (F1): offered again right after a run of it: the server's count is the chain's ("(6×)" after Repeat 10×), so say
    // what was done instead
    const again = loopAfter && loopAfter.source === lo.source && loopAfter.done > 0;
    box.append(el('span', 'tw-loop-what', (again ? `<b>${esc(src)}</b> ${lo.kind === 'target' ? 'is still triggering' : 'is still asking'} (repeated ${loopAfter.done}×). Keep repeating?`
      : `<b>${esc(src)}</b> ${verb} (${Number(lo.count) || 0}×). Looks like a loop: keep repeating? Stop ends it early.`)));
    box.title = `${lo.source}: answered for you on the server, with no clicks. It stops by itself when a target can't be chosen, an opponent acts, a new question comes, or after ${lo.cap} times. Stop is in the dock while it runs.`;
    const add = (label, fn, cls, title) => { const b = el('button', 'tw-btn ' + cls, label); b.onclick = e => { e.stopPropagation(); fn(); }; if (title) b.title = title; box.append(b); return b; };
    const ps = lo.players || null;
    if (ps && ps.length) {
      const rest = ps.length > 1 ? ', then the next' : '';
      add(`Repeat: ${esc(who(ps[0]))} until out${rest}`, () => startLoop(d, 'untilOut', ps), 'tw-loop-go', `Target ${who(ps[0])} until they're out${ps.length > 1 ? `, then ${ps.slice(1).map(who).join(', then ')}` : ''}`);
      if (ps.length > 1) add(ctx.phone?.active ? 'Choose the order' : 'Order…', () => { loopPick = { seq: d.seq, order: [] }; render(); }, 'tw-loop-order', 'Click the opponents in the order to drain them');
    } else {
      add(`Repeat “${esc(shortLabel(lo.answerLabel || ''))}”`, () => startLoop(d, 'same'), 'tw-loop-go', 'The same answer every time, until something changes');
    }
    // 0.3.3 (split A #131): a number to type, as in the combo offer (it was always 10)
    const cap = Number(lo.cap) || 500, n = el('input', 'tw-cycle-n');
    const typing = document.activeElement && document.activeElement.classList && document.activeElement.classList.contains('tw-cycle-n');
    n.type = 'number'; n.min = '1'; n.max = String(cap); n.step = '1'; n.value = loopDraft ?? String(lastLoopN);
    n.setAttribute('aria-label', 'How many times');
    n.addEventListener('input', () => { loopDraft = n.value; });
    for (const ev of ['keydown', 'keyup', 'keypress', 'click', 'pointerdown']) n.addEventListener(ev, e => e.stopPropagation());
    const go = () => {
      const v = Math.floor(Number(n.value));
      if (!(v >= 1)) { ctx.toast('Type how many times (1 or more).'); n.focus(); return; }
      lastLoopN = Math.min(cap, v); loopDraft = null;
      startLoop(d, 'count', ps ? [ps[0]] : null, lastLoopN);
    };
    n.addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); go(); } });
    box.append(n);
    if (typing) setTimeout(() => { try { n.focus(); } catch { /* gone */ } }, 0);
    add('times', go, 'tw-loop-ten', `${ps ? `Target ${who(ps[0])}` : 'The same answer'} this many times, then ask again`);
    add('Keep choosing', () => { loopHide = offerKey(d); render(); }, 'tw-loop-no', 'Answer each one yourself (not asked again for this loop)');
    (els.optrow || els.dyn).append(box);
  }
  /** fb-0137 (300 clicks on "Don't pay"): the server counts the identical triggers on the stack ("sameOffer": source, count, the
   *  answers that may go to all of them): one click answers every one (SameAnswer.java), with the loop's counter and Stop. */
  function sameRow(d, cls) {
    const so = d.sameOffer, n = Number(so.count) || 0;
    const box = el('div', cls);
    box.append(el('span', 'tw-loop-what', `<b>${esc(firstWord(so.source))}</b>: ${n} of these are waiting. One answer for all?`));
    box.title = 'Answers every one that is on the stack now. Anything else is still asked, and Stop is in the dock while it runs.';
    for (const id of so.options || []) {
      const o = d.options.find(x => x.id === id); if (!o) continue;
      const b = el('button', 'tw-btn tw-same-all', `${esc(shortLabel(o.label || ''))} (all ${n})`);
      b.onclick = e => { e.stopPropagation(); if (ctx.decision === d) reply({ choose: [id], same: true }); };
      box.append(b);
    }
    return box;
  }
  function renderSameOffer(d) {
    if (ctx.isOut && ctx.isOut()) return;
    (els.optrow || els.dyn).append(sameRow(d, 'tw-loop-offer tw-same-offer'));
    // the question's own window covers the dock: the same row above its buttons
    const foot = ctx.dialogs.current === d ? root.querySelector('.tw-modal .tw-dlg > footer') : null;
    if (foot && !foot.parentElement.querySelector('.tw-same-dlg')) foot.before(sameRow(d, 'tw-same-dlg'));
  }
  function renderLoopPick(d) {
    const lo = d.loopOffer, order = loopPick.order;
    ctx.arrows.stopAim(); cancelAutoPick();
    for (const name of lo.players) {
      const a = playerEl(name), p = panelOf(name);
      if (a) mark(a, 'tw-choosable');
      if (p) { mark(p, 'tw-targetable'); const i = order.indexOf(name); if (i >= 0) (p.querySelector('.tw-opp-head') || p).append(el('span', 'tw-loop-n', String(i + 1))); }
    }
    setPrompt('Drain order', (order.length ? `${order.map(who).join(', then ')}${order.length < lo.players.length ? ', then the others' : ''}. Click more opponents, or Start.`
      : `Click the opponents in the order ${firstWord(lo.source)} should drain them.`), 'tw-aim-prompt');
    primary(order.length ? `Start: ${who(order[0])} first` : 'Click an opponent', order.length ? () => startLoop(d, 'untilOut', order) : null, { quiet: !order.length });
    dyn(`${icon('close')} Back <kbd>Esc</kbd>`, () => { loopPick = null; render(); }, 'tw-btn-cancel');
  }
  function loopPickAdd(name) {
    const d = ctx.decision;
    if (!loopPick || !d?.loopOffer?.players?.includes(name)) return false;
    const i = loopPick.order.indexOf(name);
    if (i >= 0) loopPick.order.splice(i, 1); else loopPick.order.push(name);
    if (loopPick.order.length === d.loopOffer.players.length) { startLoop(d, 'untilOut', loopPick.order); return true; }
    render();
    return true;
  }
  /**
   * 0.3.3 (combos audit #2): a combo you drive yourself (Kiki-Jiki + Zealous Conscripts, Food Chain, Gravecrawler + Altar)
   * repeated three times the same way: the server (CycleRepeat.java) marks the first question of the next round
   * ("cycleOffer": source, steps, rounds, summary, answer, cap, lifeCost). Type how many more rounds and press Repeat: the
   * server answers each question of the round itself and stops on any difference, a new question, an opponent acting,
   * Stop, or before a round that could cost your last life. The dock then shows the same counter and Stop as a loop.
   */
  let cycleHide = null;                   // cycleKey of the offer answered "No thanks"
  let lastCycleN = 10;
  let cycleDraft = null;                  // what the player is typing in "Times" (a redraw keeps it, and the focus)
  const cycleKey = d => d?.cycleOffer ? `${d.cycleOffer.source}|${d.cycleOffer.steps}` : null;
  /** A "repeat this?" is open beside this question: nothing answers the question by a timer then (the only legal target was taken
   *  after 0.9 s, and the offer went with it before anyone could read it). */
  const repeatOffered = d => !!(d.loopOffer && loopHide !== offerKey(d) || d.cycleOffer && cycleHide !== cycleKey(d));
  function renderCycleOffer(d) {
    const co = d.cycleOffer;
    if (!co || cycleHide === cycleKey(d) || loopRun || (ctx.isOut && ctx.isOut())) return;
    const cap = Number(co.cap) || 500;
    const box = el('div', 'tw-loop-offer tw-cycle-offer');
    const life = co.lifeCost ? ` Each round costs ${Number(co.lifeCost)} life: it stops before your last.` : '';
    box.append(el('span', 'tw-loop-what', `<b>${esc(firstWord(co.source))}</b>: the same ${Number(co.steps) || 0} steps ${Number(co.rounds) || 3} times${co.summary ? `<span class="tw-cyc-more"> (${esc(co.summary)})</span>` : ''}. Repeat it for you?<span class="tw-cyc-more"> Type how many more times and press Repeat; Stop ends it early.</span>${life}`));
    box.title = `Answered for you on the server: it stops by itself on any difference, a new question, an opponent acting, or after ${cap} rounds. Stop is in the dock while it runs.`;
    const typing = document.activeElement && document.activeElement.classList && document.activeElement.classList.contains('tw-cycle-n');
    const n = el('input', 'tw-cycle-n');
    n.type = 'number'; n.min = '1'; n.max = String(cap); n.step = '1'; n.value = cycleDraft ?? String(lastCycleN);
    n.addEventListener('input', () => { cycleDraft = n.value; });
    n.setAttribute('aria-label', 'How many more rounds');
    for (const ev of ['keydown', 'keyup', 'keypress', 'click', 'pointerdown']) n.addEventListener(ev, e => e.stopPropagation());
    const go = () => {
      const v = Math.floor(Number(n.value));
      if (!(v >= 1)) { ctx.toast('Type how many rounds (1 or more).'); n.focus(); return; }
      const times = Math.min(cap, v);
      lastCycleN = times;
      loopRun = { source: co.source, mode: 'count', done: 0, limit: times, combo: true };
      reply({ choose: co.answer, cycle: { n: times } });
    };
    n.addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); go(); } });
    const add = (label, fn, cls, title) => { const b = el('button', 'tw-btn ' + cls, label); b.onclick = e => { e.stopPropagation(); fn(); }; if (title) b.title = title; box.append(b); return b; };
    box.append(el('span', 'tw-dim', 'Times'), n);
    if (typing) setTimeout(() => { try { n.focus(); const v = n.value.length; n.setSelectionRange?.(v, v); } catch { /* number inputs: no caret API */ } }, 0);
    add('Repeat', go, 'tw-loop-go', 'Repeat the combo this many more times');
    add('No thanks', () => { cycleHide = cycleKey(d); render(); }, 'tw-loop-no', 'Keep doing it yourself (not offered again this step)');
    (els.optrow || els.dyn).append(box);
  }

  /** A {"type":"loop"} message: progress while the server repeats a loop, or why it stopped. */
  function onLoop(m) {
    if (m.running) {
      loopRun = m;
      if (m.switched) ctx.toast(m.switched);
    } else {
      loopRun = null;
      loopAfter = m.source ? { source: m.source, done: Number(m.done) || 0 } : null;
      if (m.reason && m.reason !== 'The game is over') ctx.toast(`${firstWord(m.source)} repeated ${Number(m.done) || 0}×: ${m.reason}`, '', 10000);
    }
    if (!ctx.decision) render();
  }

  // ---------------------------------------------------------------- R17 choices: "choose a source" on the table
  /**
   * R17 choices (owner, Deflecting Palm: "It should be the same as choosing a target: I just pick the source that is
   * attacking me, with an arrow. This window shouldn't come up."): the server marks Forge's "choose a source" question
   * ("sourceChoice") and ranks every option (0 = attacking you / blocking your creature, 1 = other combatants and opponents'
   * stack items, 2 = other creatures and planeswalkers, 3 = lands, other permanents, the spell itself). The likely ones
   * (rank 0-2) glow on the table and the stack, and an arrow from the spell picks one, as for a target. Nothing legal is
   * ever removed: "Show all sources" lights up the rest, and a click on an unlit legal source asks for a second click.
   * Sources the table does not show (command zone, emblems) are in a gallery window ("Other sources"). Returns false when
   * nothing is on the table (the gallery window then opens as usual).
   */
  function isSourcePick(d) { return !!(d && d.kind === 'choose' && d.sourceChoice); }
  let srcShowAll = null;                  // seq of the source question whose unlikely sources are lit too
  let srcArm = null;                      // {oid, at}: the first click on an unlit (unlikely) legal source
  let srcQuiet = new Map();               // element -> option id: legal sources that are not lit
  let srcFrom = null;                     // the arrow's start (the spell on the stack)
  /**
   * The dock's tag, from the spell's own text: "Choose the source to prevent" (Deflecting Palm, Circle of Protection), else
   * "Choose a source". Short: at 1280x720 the tag is one line and the spell's text under it may be cut to one line.
   */
  function sourceInstr(d) {
    const t = String(d.abilityText || '').replace(/\s+/g, ' ').toLowerCase();
    if (/source of your choice/.test(t) && /\bprevent/.test(t)) return 'Choose the source to prevent';
    return 'Choose a source';
  }
  const onTableCard = id => (ctx.state?.players || []).some(p => (p.battlefield || []).some(c => c.id === id)) || (ctx.state?.stack || []).some(x => x.source?.id === id);
  function renderSourcePick(d) {
    const opts = d.options.filter(o => o.card && !o.button);
    const showAll = srcShowAll === d.seq;
    const anyLikely = opts.some(o => (o.rank ?? 3) <= 2 && onTableCard(o.card.id));
    const lit = o => showAll || !anyLikely || (o.rank ?? 3) <= 2;
    ctx.splitPiles(opts.filter(lit).map(o => o.card.id));   // a lit card in a pile stands apart from the unlit ones
    const elOf = o => {
      if (o.stackId != null && ctx.stackEl(o.stackId)) return ctx.stackEl(o.stackId);
      return cardEl(o.card.id);
    };
    const placed = opts.map(o => ({ o, e: elOf(o), r: o.rank ?? 3 }));
    const off = placed.filter(x => !x.e && !onTableCard(x.o.card.id)).map(x => x.o);
    const shown = placed.filter(x => x.e);
    if (!shown.length) { d._srcGallery = true; d._off = opts.map(o => o.id); d._onTable = 0; return false; }
    srcQuiet = new Map();
    const targets = [];
    for (const x of [...shown].sort((a, b) => a.r - b.r)) {
      if (!lit(x.o)) { if (!optOf.has(x.e) && !srcQuiet.has(x.e)) srcQuiet.set(x.e, x.o.id); continue; }
      if (optOf.has(x.e)) continue;    // two cards of one pile: either one is the same source
      const box = x.o.stackId != null ? x.e.closest('.tw-sitem') : null;
      if (box) mark(box, 'tw-stack-target');
      mark(x.e, 'tw-choosable');
      optOf.set(x.e, x.o.id);
      targets.push(x.e);
    }
    const hiddenN = opts.filter(o => !lit(o) && onTableCard(o.card.id)).length;   // (sources off the table: Other sources)
    const name = o => o.card?.name || 'that';
    const nameOfT = t => { const o = d.options.find(x => x.id === optOf.get(t)); return o ? name(o) : ''; };
    // the dock: what the spell does, the instruction, and who is attacking you
    const top = opts.filter(o => (o.rank ?? 3) === 0 && onTableCard(o.card.id));
    const said = top.slice(0, 2).map(o => `${o.card.name} is ${o.likely || 'a likely source'}`).join('; ');
    // the tag says what to do ("Choose the source to prevent"); the line under it is what the spell does (as for targets)
    const what = whatOf(d) || { lead: '', text: d.source?.name ? `${d.source.name} needs a source` : 'Choose a source', title: d.source?.name || '' };
    const parked = parkedSeq === d.seq;
    // (720p: the dock has room for the tag and the two-line instruction only; who attacks you is shown by the glow and
    // the combat arrows, and said in the tooltip)
    setPrompt(sourceInstr(d), parked ? 'Arrow put away: click a lit source, or Tab to aim again.' : '', 'tw-aim-prompt', what);
    if (said) els.prompt.title = `${said}. Lit sources can be clicked on the table${off.length ? '; Other sources lists the rest' : ''}.`;
    if (hiddenN || showAll) dyn(showAll ? 'Likely sources only' : `Show all sources (${hiddenN} more)`, () => { srcShowAll = showAll ? null : d.seq; render(); }).title = showAll ? 'Light up only the likely sources again' : 'Light up every legal source: lands and other permanents too';
    if (off.length) dyn(`${icon('eye')} Other sources (${off.length})`, () => {
      d._srcGallery = true; d._off = off.map(o => o.id); d._onTable = targets.length;
      ctx.dialogs.open(d);
    }).title = 'Sources the table does not show (command zone, emblems): pick one in a window';
    const none = d.options.find(o => !o.card && !o.button && /^none$/i.test(String(o.label || '').trim()));
    if (none) dyn(`${icon('close')} None <kbd>Esc</kbd>`, () => choose(none.id), 'tw-btn-cancel');
    const base = () => primary('Click a source', null, { quiet: true });
    base();
    const dsrc = d.source && d.source.id != null ? d.source : null;
    srcFrom = (dsrc && (stackItemOf(dsrc.id) || cardEl(dsrc.id))) || els.primary;
    if (!targets.length || parked) { ctx.arrows.stopAim(); return true; }
    ctx.arrows.startAim(srcFrom, {
      kind: 'source',
      targetOf: node => {
        const t = node.closest?.('.tw-card');
        if (t && optOf.has(t)) return t;
        const si = node.closest?.('.tw-sitem');
        if (si && !node.closest('button')) { const c = si.querySelector('.tw-card'); if (c && optOf.has(c)) return c; }
        return null;
      },
      onPick: t => pickSource(t),
      onCancel: () => parkSource(),
      onEmpty: () => parkSource(),
      onSnap: t => { if (ctx.decision !== d) return; if (t) primary(`Choose ${esc(shortName(nameOfT(t)))} <kbd>Space</kbd>`, () => pickSource(t)); else base(); },
      onMiss: node => quietClick(node.closest?.('.tw-card')),
      focusList: () => targets,
    });
    if (ctx.arrows.snap && optOf.has(ctx.arrows.snap)) { const t = ctx.arrows.snap; primary(`Choose ${esc(shortName(nameOfT(t)))} <kbd>Space</kbd>`, () => pickSource(t)); }
    return true;
  }
  /** A click on a legal source that is not lit (a land...): the first click says so, a second one within 4 s picks it. */
  function quietClick(ce) {
    const d = ctx.decision;
    if (!isSourcePick(d) || !ce) return false;
    const oid = srcQuiet.get(ce);
    const c = ce._card || {};
    if (oid == null) { ctx.anim.shake(ce, 0.5); ctx.toast(`${c.name || 'That'} can't be chosen as the source`); return true; }
    if (srcArm && srcArm.oid === oid && performance.now() - srcArm.at < 4000) { srcArm = null; ctx.arrows.stopAim(); ctx.arrows.settle(srcFrom, ce); choose(oid); return true; }
    srcArm = { oid, at: performance.now() };
    ctx.anim.shake(ce, 0.4);
    ctx.toast(`${c.name || 'That card'} is an unlikely source. Click it again to choose it anyway.`);
    return true;
  }
  function pickSource(t) {
    const d = ctx.decision;
    if (!isSourcePick(d) || !optOf.has(t)) return;
    ctx.arrows.stopAim();
    if (srcFrom && srcFrom !== els.primary) ctx.arrows.settle(srcFrom, t);
    choose(optOf.get(t));
  }
  function parkSource() {
    const d = ctx.decision;
    if (!isSourcePick(d)) { ctx.arrows.stopAim(); return; }
    parkedSeq = d.seq;
    ctx.arrows.stopAim();
    render();
  }

  // ---------------------------------------------------------------- attacks
  function defenders(d) { return [...new Set(d.options.map(o => o.defender))]; }
  // R18 attack (owner: "I have to think 1, 2, 3, 4, 5, hitting it 5 times, and if I accidentally click it 6 times it goes
  // completely off"): a stack of identical tokens is one card; each click adds ONE more attacker from it and stops at the
  // stack's size (the old click took the whole stack back out on the 6th). A red count above the yellow ×N says how many
  // attack; its − takes one back. Blocks work the same way (blue count). Goad (owner: "All → Corvina did not pick all of the
  // things that had to attack"): Forge offers no "attacks Corvina" option for a creature Corvina goaded while another player
  // can be attacked; the server marks why a creature must attack ("mustWhy") and where that is satisfied ("mustBest").
  // Must-attack creatures are pre-assigned when the question opens, and "All → X" sends them to a legal player.
  let atkSeq = null;                      // R18 attack: the attack question the must-attack creatures were pre-assigned for
  let splitCard = null;                   // fb-0152: the token stack clicked last in this attack: its numbers per target show in the dock
  let fullCue = null;                     // R18 attack: {e, at} of the last "this stack is all in" hint
  const stackOf = id => [id, ...ctx.pileMembers(id)];
  const isMinus = ev => !!ev?.target?.closest?.('.tw-stackn-minus');
  // 0.3.3 (combat audit #8): only creatures whose requirement can really be met (goaded, but the only opponent has
  // Propaganda: Forge accepts no attack, so "must attack if able" was wrong); the server marks those options mustBest:false
  const mustCards = d => new Set(d.options.filter(o => o.mustAttack && o.mustBest !== false).map(o => o.card.id));
  /** The option a must-attack creature should take: at `prefer` when that satisfies its requirement, else its first best one. */
  function bestOpt(d, id, prefer) {
    const mine = d.options.filter(o => o.card.id === id);
    const ok = o => !o.mustAttack || o.mustBest !== false;
    return mine.find(o => o.defender === prefer && ok(o)) || mine.find(o => o.mustAttack && o.mustBest === true) || mine.find(ok) || null;
  }
  /** Plain words: why a creature must attack ("goaded by Corvina", "attacks each combat if able"). */
  function mustWhyOf(d, id) {
    const o = d.options.find(o => o.card.id === id && o.mustWhy);
    if (o) return o.mustWhy;
    const g = d.options.find(o => o.card.id === id)?.card?.goadedBy;
    return Array.isArray(g) && g.length ? `Goaded by ${g.join(' and ')}` : 'Must attack if able';
  }
  /** "Toxrill is goaded by Corvina, so it attacks Ashling" (or "can't attack Corvina"). */
  function elsewhereNote(d, ids, x, to) {
    ids = [].concat(ids);
    const cards = ids.map(id => d.options.find(o => o.card.id === id)?.card || {});
    const g = cards.every(c => Array.isArray(c.goadedBy) && c.goadedBy.includes(x)), many = ids.length > 1;
    const count = new Map();
    for (const c of cards) count.set(c.name || 'It', (count.get(c.name || 'It') || 0) + 1);
    const names = [...count].map(([n, k]) => k > 1 ? `${n} ×${k}` : n);
    const list = names.length > 1 ? names.slice(0, -1).join(', ') + ' and ' + names[names.length - 1] : names[0];
    return `${list} ${g ? `${many ? 'are' : 'is'} goaded by ${x}` : `can't attack ${x}`}, so ${many ? 'they attack' : 'it attacks'} ${to}`;
  }
  /** A red (attack) / blue (block) count above the yellow ×N of a stack, with a − that takes one back. */
  function stackBadges(eligible, chosen, kind) {
    const seen = new Set();
    for (const id of eligible) {
      const e = cardEl(id);
      if (!e || seen.has(e)) continue;
      seen.add(e);
      const all = stackOf(Number(e.dataset.cid)).filter(x => eligible.has(x));
      const n = all.filter(x => chosen.has(x)).length;
      if (all.length < 2 || !n) continue;
      const b = el('span', `tw-stackn tw-stackn-${kind}${n >= all.length ? ' tw-stackn-full' : ''}`,
        `<button class="tw-stackn-minus" type="button" aria-label="One less">−</button><b>×${n}</b>`);
      b.title = `${n} of ${all.length} ${kind === 'blk' ? 'blocking' : 'attacking'}. Click the card for one more; − takes one back.`;
      e.append(b);
      const cb = e.querySelector(':scope > .tw-countb');   // sit right on top of the yellow ×N, whatever size it has
      if (cb && cb.offsetHeight) b.style.bottom = `${e.clientHeight - cb.offsetTop}px`;
    }
  }
  /** fb-0152 / fb-0161: "43 of 80 attack", and a number to type for each player or planeswalker (split.js moves the creatures). */
  function renderSplit(d, ids, defs, defShort, must) {
    if (splitCard == null) return;
    const members = stackOf(splitCard).filter(id => ids.has(id));
    if (members.length < 3) return;
    const by = splitOf(atk, members, d.options), total = [...by.values()].reduce((a, n) => a + n, 0);
    const box = el('div', 'tw-loop-offer tw-split');
    const again = x => { render(); const f = x && els.optrow?.querySelector(`[data-split="${CSS.escape(x)}"]`); if (f) { f.focus(); f.setSelectionRange(f.value.length, f.value.length); } };
    box.append(el('span', 'tw-loop-what', `<b>${esc(ctx.findCard(splitCard)?.name || 'This stack')}</b>: ${total} of ${members.length} attack`));
    for (const x of defs) {
      if (!d.options.some(o => o.defender === x && members.includes(o.card.id))) continue;
      const n = by.get(x) || 0, row = el('label', 'tw-split-to', `<span>${esc(defShort(x))}</span>`);
      const f = el('input', 'tw-cycle-n');
      f.type = 'text'; f.inputMode = 'numeric'; f.value = String(n); f.dataset.split = x; f.setAttribute('aria-label', `How many attack ${x}`);
      f.onfocus = () => f.select();
      f.oninput = () => { if (/^\d+$/.test(f.value.trim())) { setSplit(atk, members, d.options, x, f.value, must); again(x); } };
      for (const ev of ['keydown', 'keyup', 'keypress', 'click', 'pointerdown']) f.addEventListener(ev, e => { e.stopPropagation(); if (ev === 'keydown' && (e.key === 'Enter' || e.key === 'Escape')) { e.preventDefault(); f.blur(); } });
      row.append(f); box.append(row);
    }
    const foes = defs.filter(x => ctx.player(x) && canAttack(d.options, members, x));   // a goaded stack: not the player who goaded it
    if (foes.length > 1) {
      const b = el('button', 'tw-btn', 'Split evenly'); b.title = `All ${members.length}, spread over ${foes.join(', ')}`;
      b.onclick = e => { e.stopPropagation(); splitEven(atk, members, d.options, foes, must); render(); };
      box.append(b);
    }
    (els.optrow || els.dyn).append(box);
  }
  /**
   * fb-0179, fb-0174 ("I can only attack one, what do I do to target multiple opponents"): with two or more opponents each wears a
   * button: "Attacking here" on the aimed one, "Attack here too" on the others. It aims the next creatures there, on a tab as well
   * (a click beside the tab's portrait only shows that board). A phone's chips aim with one tap: no button there.
   */
  function renderAim(foes, atkTo) {
    if (foes.length < 2 || ctx.phone?.active) return;
    for (const x of foes) {
      const p = panelOf(x);
      if (!p) continue;
      const aimed = x === defender, b = el('button', `tw-aim-b${aimed ? ' tw-aim-on' : ''}`, `${icon('sword')}<span>${esc(aimLabel(aimed, atkTo.get(x) || 0, atkTo.size > 0))}</span>`);
      b.type = 'button';
      b.setAttribute('aria-pressed', String(aimed));
      b.title = aimed ? `The creatures you click attack ${x}` : `Aim at ${x}: the creatures you click next attack ${x}. The others stay where they are`;
      b.setAttribute('aria-label', `${b.textContent}: ${x}`);
      b.onclick = e => { e.stopPropagation(); ctx.aimAt(x); };
      p.append(b);
    }
  }
  /** Clicked a stack that is already all in: nothing wraps; a small shake, and the hint once in a while. */
  function stackFull(e, n, what) {
    ctx.anim.shake(e, 0.25);
    const now = performance.now();
    if (fullCue && fullCue.e === e && now - fullCue.at < 6000) return;
    fullCue = { e, at: now };
    ctx.toast(`All ${n} are ${what}. Click − on the count to take one back.`);
  }
  function renderAttack(d) {
    const defs = defenders(d);
    if (!defender || !defs.includes(defender)) defender = defs.find(x => ctx.player(x)) || defs[0];
    const ids = new Set(d.options.map(o => o.card.id));
    const mustSet = mustCards(d);
    if (atkSeq !== d.seq) {                // R18 attack: must-attack creatures start assigned (the Attack button counts them)
      atkSeq = d.seq; splitCard = null;
      for (const id of mustSet) if (!atk.has(id)) { const o = bestOpt(d, id, defender); if (o && (!o.mustAttack || o.mustBest !== false)) atk.set(id, o.id); }
    }
    for (const id of ids) { const e = cardEl(id); if (e && !atk.has(id)) mark(e, 'tw-choosable'); }
    // R19 combat (owner #7): the sword stands alone (no defender's letter); its tooltip names the defender ("Attacking
    // Ashling"; a stack: "Attacking Ashling (3)")
    const swordSays = new Map();
    for (const [cid, oid] of atk) {
      const o = d.options.find(x => x.id === oid), e = cardEl(cid);
      if (!e) continue;
      mark(e, 'tw-attacking', 'tw-selected');
      const sw = e.querySelector(':scope > .tw-ov .tw-b-sword');
      if (sw) { sw.querySelector('em')?.replaceChildren(); const m = swordSays.get(sw) || new Map(); m.set(o.defender, (m.get(o.defender) || 0) + 1); swordSays.set(sw, m); }
    }
    for (const id of ids) { const sw = cardEl(id)?.querySelector(':scope > .tw-ov .tw-b-sword'); if (sw && !swordSays.has(sw)) sw.title = 'Attacking'; }
    for (const [sw, m] of swordSays) sw.title = `Attacking ${[...m].map(([x, n]) => n > 1 ? `${x} (${n})` : x).join(', ')}`;
    for (const x of defs) {
      const p = panelOf(x);
      if (p) mark(p, x === defender ? 'tw-defender' : 'tw-targetable');
      else { const pw = defenderCard(d, x); if (pw) mark(pw, x === defender ? 'tw-defender' : 'tw-targetable'); }
    }
    // quick buttons per defender. 0.3.3: a planeswalker or battle by its short name, and whose it is when several can be attacked
    const foes = defs.filter(x => ctx.player(x)).length;
    const defShort = x => {
      if (ctx.player(x)) return x;
      const pw = defenderCard(d, x), id = pw ? Number(pw.dataset.cid) : null, own = id != null ? ctx.controllerOf(id) : null;
      const base = String(x).replace(/\s*\([^()]*\)\s*$/, '').split(', ')[0];
      return foes > 1 && own ? `${base} (${own})` : defs.some(y => y !== x && !ctx.player(y) && y.split(', ')[0] === base) ? x : base;
    };
    // R18 finish: how many attack each player now: a small red count on its button (at 720p it replaces the summary chips,
    // and with 3+ players the button reads "→ Name", so the dock fits without clipping its title)
    const atkTo = new Map();
    for (const oid of atk.values()) { const o = d.options.find(x => x.id === oid); if (o) atkTo.set(o.defender, (atkTo.get(o.defender) || 0) + 1); }
    renderAim(defs.filter(x => x !== ctx.me && ctx.player(x)), atkTo);
    for (const x of defs) {
      // R18 attack: every creature that can attack x does; a must-attack creature that can't (goaded by x) goes to a legal player
      const n = [...ids].filter(id => { const o = d.options.find(o => o.card.id === id && o.defender === x); return o && (!o.mustAttack || o.mustBest !== false); }).length;
      dyn(`${icon('sword')}<span class="tw-all-t"><span class="tw-all-l">All </span>→ ${esc(defShort(x))}</span>${atkTo.get(x) ? `<em class="tw-atk-n">${atkTo.get(x)}</em>` : ''}`, () => {
        atk.clear();
        for (const id of ids) {
          const o = d.options.find(o => o.card.id === id && o.defender === x);
          const best = mustSet.has(id) ? bestOpt(d, id, x) : null;
          if (o && (!mustSet.has(id) || o.mustBest !== false || !best)) atk.set(id, o.id);
          else if (best) atk.set(id, best.id);
        }
        defender = x; render();
      }, 'tw-btn-atk').title = `Attack ${x} with every creature that can (${n})` + (ids.size > n && [...mustSet].some(id => !d.options.some(o => o.card.id === id && o.defender === x && o.mustBest !== false)) ? '; creatures that must attack someone else go there' : '');
    }
    if (atk.size) { const cb = dyn(ctx.phone?.active ? icon('close') : 'Clear', () => { atk.clear(); render(); }, 'tw-btn-clear'); if (ctx.phone?.active) { cb.title = 'Clear: no attackers'; cb.setAttribute('aria-label', 'Clear all attackers'); } }   // R30 (M1): an icon on a phone, so the row fits
    // R15 table-prompts (G-10): creatures that must attack if able ("mustAttack"): dashed sword badge + a chip; the reason
    // Forge refused the last declaration ("Last try was invalid: …") is shown instead of being dropped
    const mustIds = [...mustSet];
    for (const id of mustIds) { const e = cardEl(id); if (e) mark(e, 'tw-mustatk'); }
    const mustLeft = mustIds.filter(id => !atk.has(id));
    if (mustIds.length) {
      // R18 attack: say why, grouped by reason, and where a creature goes when it can't attack the aimed player (one chip, the
      // dock has little room): "Must attack: Hill Giant (goaded by Brannoc); Slug Token, Toxrill (goaded by Corvina, so they
      // attack Brannoc)"
      const groups = new Map();
      for (const id of mustIds) {
        const o = atk.has(id) && d.options.find(x => x.id === atk.get(id));
        const away = o && o.defender !== defender && !d.options.some(x => x.card.id === id && x.defender === defender && x.mustBest !== false) ? o.defender : '';
        const w = mustWhyOf(d, id), k = w + '|' + away;
        if (!groups.has(k)) groups.set(k, { w, away, ids: [] });
        groups.get(k).ids.push(id);
      }
      const nameList = gids => {
        const count = new Map();
        for (const id of gids) { const nm = String(d.options.find(o => o.card.id === id).card.name || '').split(', ')[0]; count.set(nm, (count.get(nm) || 0) + 1); }   // "Toxrill" (the tooltip has the rest)
        return [...count].map(([nm, k]) => esc(nm) + (k > 1 ? ` ×${k}` : '')).join(', ');
      };
      const parts = [...groups.values()].map(g => `${nameList(g.ids)} <span class="tw-chip-why">(${esc(g.w.charAt(0).toLowerCase() + g.w.slice(1))}${g.away ? `, so ${g.ids.length > 1 ? 'they attack' : 'it attacks'} ${esc(g.away)}` : ''})</span>`);
      const c = chip(`${icon('sword')}<span>Must attack: ${parts.join('; ')}</span>`, (mustLeft.length ? 'tw-chip-warn' : 'tw-chip-ok') + ' tw-chip-hover tw-chip-must');
      c.title = [...groups.values()].map(g => g.away ? elsewhereNote(d, g.ids, defender, g.away) : g.w).join('. ') + '. Forge refuses an attack declaration without ' + (mustIds.length > 1 ? 'them' : 'it') + '.';
      c.onmouseenter = () => mustIds.forEach(id => cardEl(id)?.classList.add('tw-snap'));
      c.onmouseleave = () => mustIds.forEach(id => cardEl(id)?.classList.remove('tw-snap'));
    }
    stackBadges(ids, atk, 'atk');
    renderSplit(d, ids, defs, defShort, mustSet);
    const refused = (/Last try was invalid:\s*([\s\S]+)$/i.exec(d.prompt || '') || [])[1];
    // summary chips: "3 attackers → Bob"
    const by = new Map();
    for (const oid of atk.values()) { const o = d.options.find(x => x.id === oid); by.set(o.defender, (by.get(o.defender) || 0) + 1); }
    for (const [x, n] of by) chip(`${icon('sword')} ${n} attacker${n > 1 ? 's' : ''} → ${esc(x)}`, 'tw-chip-atk');
    // 0.3.3 (combat audit #8): attack taxes (Propaganda, Ghostly Prison) before Attack is pressed: per defender, once
    const taxes = new Map();
    for (const o of d.options) if (o.attackTax && !taxes.has(o.defender)) taxes.set(o.defender, o.attackTax);
    for (const [x, t] of taxes) chip(`${icon('warn')} Attacking ${esc(x)} costs ${manaPips(String(t))} for each creature`, 'tw-chip-warn');
    // the dock shows about one line: lead with what to change ("Soldier Token must attack."), the full reason is the tooltip
    const mustSaid = refused && (/Must attack if able:\s*([^.]+)/i.exec(refused) || [])[1];
    const refusedShort = !refused ? '' : mustSaid ? `${mustSaid.trim()} must attack.` : refused.replace(/^Forge says /i, '').split(/(?<=\.)\s/)[0].replace(/\.?$/, '.');
    setPrompt(refused ? 'Attack refused' : d.attacksFor ? `You attack for ${d.attacksFor}` : 'Declare attackers', `${refusedShort ? refusedShort + ' ' : ''}Click ${d.attacksFor ? `${d.attacksFor}'s ` : ''}creatures to attack ${defender === ctx.me ? 'you' : defender}.${defs.length > 1 ? (ctx.phone?.active ? ' To attack someone else too, tap their chip, then more creatures.' : foes > 1 ? ' To attack someone else too, click “Attack here” on them, then more creatures.' : ' Click another player to aim the next ones there.') : ''}`, refused ? 'tw-bad-prompt' : '');   // R29 phone: the chips
    if (refused) els.prompt.title = 'Forge refused the last attack declaration: ' + refused.trim();
    primary(atk.size ? `Attack (${atk.size})` : 'No attacks', () => {
      // R15 table-prompts: leaving a must-attack creature home is refused by Forge: say so first (a second press sends anyway)
      if (mustLeft.length && mustArm && mustArm.seq === d.seq && tooSoon(mustArm.at)) return;
      if (mustLeft.length && !(mustArm && mustArm.seq === d.seq && performance.now() - mustArm.at < 4000)) {
        mustArm = { seq: d.seq, at: performance.now() };
        const n = [...new Set(mustLeft.map(id => d.options.find(o => o.card.id === id).card.name))].join(', ');
        ctx.toast(`${n} must attack if able. Add ${mustLeft.length > 1 ? 'them' : 'it'}, or press again to send this anyway.`);
        mustLeft.forEach(id => ctx.anim.shake(cardEl(id), 0.5));
        return;
      }
      mustArm = null;
      choose([...atk.values()]);
    }, { danger: !!atk.size });
  }
  let mustArm = null;                     // R15 table-prompts: {seq, at} of a first press that left a must-attack creature home
  const initialsOf = n => String(n || '?').split(/\s+/).map(w => w[0]).join('').slice(0, 2).toUpperCase();
  /** A planeswalker/battle defender: by defenderId when Forge sends it, else by name on an opponent's battlefield. */
  function defenderCard(d, x) {
    const o = d.options.find(o => o.defender === x && o.defenderId != null);
    if (o) return cardEl(o.defenderId);
    for (const p of ctx.state?.players || []) {
      if (p.name === ctx.me) continue;
      const c = (p.battlefield || []).find(c => c.name === x && (c.types || []).some(t => t === 'Planeswalker' || t === 'Battle'));
      if (c) return cardEl(c.id);
    }
    return null;
  }
  const defenderEl = (d, o) => o.defenderId != null ? cardEl(o.defenderId) : (playerEl(o.defender) || defenderCard(d, o.defender));
  let lastAtkClick = { id: null, at: 0 };
  function toggleAttacker(cardId, ev) {
    const d = ctx.decision;
    // 0.3.3 (hunt): a double-click put the creature in the attack and took it out again: the second click on the same one is ignored
    const again = lastAtkClick.id === cardId && performance.now() - lastAtkClick.at < 400;
    lastAtkClick = { id: cardId, at: performance.now() };
    const members = [cardId, ...ctx.pileMembers(cardId)];
    const candidates = members.filter(id => d.options.some(o => o.card.id === id));
    if (!candidates.length) {
      // clicking a planeswalker defender picks it as the defender
      const asDef = d.options.find(o => o.defenderId === cardId) || d.options.find(o => !ctx.player(o.defender) && defenderCard(d, o.defender) === cardEl(cardId));
      if (asDef) { defender = asDef.defender; render(); return; }
      // 0.3.3 (combat audit #8): your creature that can't attack said nothing (blocking does say why)
      const c = ctx.findCard(cardId);
      const mine = c && (ctx.player(ctx.me)?.battlefield || []).some(x => x.id === cardId);
      if (mine && isCreature(c)) {
        const why = c.tapped ? 'is tapped' : c.sick || c.summoningSick ? 'came in this turn (summoning sickness)'
          : (c.keywords || []).some(k => /defender/i.test(String(k))) ? 'has defender' : null;
        ctx.toast(why ? `${c.name} ${why}: it can't attack.` : `${c.name} can't attack right now.`);
      }
      return;
    }
    // R18 attack: a must-attack creature goes where its requirement is met (goaded by the aimed player: to another player)
    const pick = id => bestOpt(d, id, defender) || d.options.find(o => o.card.id === id && o.defender === defender) || d.options.find(o => o.card.id === id);
    const say = (id, o) => { if (o.defender !== defender && o.mustAttack) ctx.toast(elsewhereNote(d, id, defender, o.defender)); };
    splitCard = candidates.length > 2 ? cardId : null;
    if (candidates.length > 1) {           // R18 attack: a stack: one more per click, never wraps to none; − takes one back
      const must = mustCards(d);
      const inAtk = [...atk.keys()].filter(id => candidates.includes(id));   // in the order they were added
      if (isMinus(ev)) {
        const back = [...inAtk].reverse().find(id => !must.has(id)) ?? inAtk[inAtk.length - 1];
        if (back != null) atk.delete(back);
        return render();
      }
      const free = candidates.filter(id => !atk.has(id));
      if (ev?.shiftKey) candidates.forEach(id => atk.set(id, pick(id).id));   // shift-click: the whole stack
      else if (free.length) { const next = free.find(id => must.has(id)) ?? free[0]; const o = pick(next); atk.set(next, o.id); say(next, o); }
      else {
        // all in: one aimed at another player moves to the aimed one (as a single card retargets); else it stays full
        const away = [...inAtk].reverse().find(id => { const o = pick(id); return o.defender === defender && d.options.find(x => x.id === atk.get(id)).defender !== defender; });
        if (away == null) return stackFull(cardEl(cardId), candidates.length, 'attacking');
        atk.set(away, pick(away).id);
      }
    } else {
      const id = candidates[0];
      const cur = atk.get(id);
      const o = pick(id);
      if (isMinus(ev)) { atk.delete(id); return render(); }
      if (cur != null && d.options.find(x => x.id === cur).defender !== defender && o.defender === defender) atk.set(id, o.id);   // retarget
      else if (cur != null) { if (again) return; atk.delete(id); }
      else { atk.set(id, o.id); say(id, o); }
    }
    render();
  }
  function onPlayerClick(name) {
    const d = ctx.decision;
    if (!d) { queueInput({ type: 'player', name }); return false; }     // R2-14: a click just before the target question
    if (d.kind === 'attack' && defenders(d).includes(name)) { defender = name; render(); return true; }
    if (d.kind === 'target') {
      if (loopPick && loopPick.seq === d.seq) return loopPickAdd(name);   // R26 loops: a click sets the drain order
      const o = d.options.find(o => o.player === name);
      if (o) { const t = playerEl(name); if (t && optOf.has(t)) { pickTarget(t); return true; } targetSession?.picked.push(t); noteName(o, name === ctx.me ? 'you' : name); choose(o.id); return true; }
    }
    return false;
  }

  // ---------------------------------------------------------------- blocks
  // 0.3.3 (hunt batch 1 #8: nine Zombie tokens drawn as one "x9" attacked, and every blocker clicked onto the pile went to the
  // same Zombie): a pile of attackers is one card on the table but each of its members is blocked on its own
  /** The attackers drawn as this attacker's card (itself alone when it isn't in a pile). */
  function attackPile(d, id) {
    const rep = Number(cardEl(id)?.dataset?.cid);
    const all = (Number.isFinite(rep) ? stackOf(rep) : [id]).filter(x => d.options.some(o => o.attacker.id === x));
    return all.includes(id) ? all : [id];
  }
  /** The attackers this blocker is assigned to now. */
  const attackersOf = (d, bid) => [blocks.get(bid), ...(extraBlocks.get(bid) || [])].map(oid => d.options.find(o => o.id === oid)?.attacker.id).filter(x => x != null);
  /**
   * The member of a pile the next blocker takes: one with too few blockers yet (menace), else the next unblocked one, else the
   * least blocked. With `gang`, the one blocked last again. null when this blocker can't take any (another) of them.
   */
  function nextInPile(d, pile, bid, gang) {
    if (pile.length < 2) return pile[0] ?? null;   // a single attacker: as picked
    const mine = attackersOf(d, bid), multi = blocksMax(d, bid) > 1;
    const can = pile.filter(a => d.options.some(o => o.card.id === bid && o.attacker.id === a) && !(multi && mine.includes(a)));
    if (can.length < 2) return can[0] ?? null;
    const n = new Map(can.map(a => [a, 0]));
    let last = null;
    for (const b2 of new Set([...blocks.keys(), ...extraBlocks.keys()])) if (b2 !== bid) for (const a of attackersOf(d, b2)) if (n.has(a)) { n.set(a, n.get(a) + 1); last = a; }
    if (gang && last != null) return last;
    const need = a => (ctx.findCard(a)?.keywords || []).some(k => /^menace/i.test(String(k))) ? 2 : 1;
    return can.find(a => n.get(a) > 0 && n.get(a) < need(a)) ?? can.reduce((best, a) => n.get(a) < n.get(best) ? a : best);
  }
  function renderBlock(d) {
    const attackers = [...new Set(d.options.map(o => o.attacker.id))];
    const focusPile = blockFocus == null ? [] : attackPile(d, blockFocus);
    for (const id of attackers) {
      const e = cardEl(id); if (!e) continue;
      mark(e, focusPile.includes(id) ? 'tw-focus' : 'tw-targetable');
    }
    const canBlock = new Set(d.options.filter(o => blockFocus == null || focusPile.includes(o.attacker.id)).map(o => o.card.id));
    for (const id of canBlock) if (!blocks.has(id)) mark(cardEl(id), 'tw-choosable');
    for (const [bid] of blocks) mark(cardEl(bid), 'tw-blocking', 'tw-selected');
    stackBadges(new Set(d.options.map(o => o.card.id)), blocks, 'blk');   // R18 attack: "how many of this stack block"
    // R15 table-prompts2 (boards-c C-9): creatures that must block if able (Lure, "blocks each combat if able"; server
    // "mustBlock"): a dashed shield badge and a chip, a warning before a declaration without them, and Forge's refusal
    // ("Last try was invalid: …") shown instead of dropped
    const mustB = [...new Set(d.options.filter(o => o.mustBlock).map(o => o.card.id))];
    for (const id of mustB) { const e = cardEl(id); if (e) mark(e, 'tw-mustblk'); }
    const mustBLeft = mustB.filter(id => !blocks.has(id));
    if (mustB.length) {
      const names = [...new Set(mustB.map(id => d.options.find(o => o.card.id === id).card.name))];
      const c = chip(`${icon('shield')} Must block: ${esc(names.join(', '))}`, (mustBLeft.length ? 'tw-chip-warn' : 'tw-chip-ok') + ' tw-chip-hover');
      c.title = 'Lure, or "blocks each combat if able": Forge refuses a block declaration without it';
      c.onmouseenter = () => mustB.forEach(id => cardEl(id)?.classList.add('tw-snap'));
      c.onmouseleave = () => mustB.forEach(id => cardEl(id)?.classList.remove('tw-snap'));
    }
    // 0.3.3 (A-116): one of several creatures has to block an attacker ("One of these must block Hill Giant if able: ...")
    for (const g of d.oneMustBlock || []) {
      if (!g.text) continue;
      const n = (g.blockers || []).filter(id => attackersOf(d, id).includes(g.attacker)).length;
      const c = chip(`${icon('shield')} ${esc(g.text)}`, (n < (g.need || 1) ? 'tw-chip-warn' : 'tw-chip-ok') + ' tw-chip-hover tw-chip-long tw-unclamp');
      const all = () => [g.attacker, ...(g.blockers || [])].map(id => cardEl(id)).filter(Boolean);
      c.onmouseenter = () => all().forEach(x => x.classList.add('tw-snap'));
      c.onmouseleave = () => all().forEach(x => x.classList.remove('tw-snap'));
    }
    const refusedB = ((/Last try was invalid:\s*([\s\S]+?)\s*(?:Must block if able:[^.]*\.?)?\s*$/i.exec(d.prompt || '') || [])[1] || '').trim();
    // 0.3.3 (A-51): who attacks as a band
    for (const b of bandsOf(ctx.state?.combat)) {
      if (!b.some(id => attackers.includes(id))) continue;   // not one you can block
      const c = chip(`${icon('sword')} Band: ${esc(b.map(id => ctx.findCard(id)?.name || 'a creature').join(' + '))}. Blocking one blocks them all.`, 'tw-chip-warn tw-chip-hover tw-chip-long tw-unclamp');
      c.onmouseenter = () => b.forEach(id => cardEl(id)?.classList.add('tw-snap'));
      c.onmouseleave = () => b.forEach(id => cardEl(id)?.classList.remove('tw-snap'));
    }
    // incoming damage (with trample excess) and the lethal warning (QA #20)
    const me = ctx.player(ctx.me);
    const blockersOf = new Map();
    for (const [bid, oid] of [...blocks, ...[...extraBlocks].flatMap(([b2, set]) => [...set].map(o2 => [b2, o2]))]) { const a = d.options.find(o => o.id === oid).attacker.id; if (!blockersOf.has(a)) blockersOf.set(a, []); blockersOf.get(a).push(bid); }
    // 0.3.3 (hunt batch 1 #8): how many attackers of each pile are blocked, right above its ×N
    const piles = new Map();
    for (const id of attackers) { const e = cardEl(id); if (e && !piles.has(e)) piles.set(e, attackPile(d, id)); }
    for (const [e, pile] of piles) {
      const n = pile.filter(a => blockersOf.has(a)).length;
      if (pile.length < 2 || !n) continue;
      const b = el('span', `tw-stackn tw-stackn-blk${n >= pile.length ? ' tw-stackn-full' : ''}`, `<b>${n}/${pile.length}</b>`);
      b.style.padding = '0 .5em';   // no − here: a blocker is taken back on the blocker
      b.title = `${n} of these ${pile.length} attackers blocked`;
      e.append(b);
      const cb = e.querySelector(':scope > .tw-countb');
      if (cb && cb.offsetHeight) b.style.bottom = `${e.clientHeight - cb.offsetTop}px`;
    }
    const blockOpt = (bid, aid) => d.options.find(o => o.card.id === bid && o.attacker.id === aid) || null;
    // 0.3.3: who dies and what comes through, all in one sum (combatmath.js damageToYou)
    const poisonMax = me?.poisonToLose ?? ctx.poisonMax();   // 15 for a team
    const { unblocked, trample, past, poison, gain, cmd, planeswalkers, team, lethal, maybeLethal, moved, drain, grown, dies, shaky, doubt } = damageToYou({
      combat: ctx.state?.combat || [], me, myName: ctx.me, blockersOf, card: ctx.findCard, opt: blockOpt, mine: id => ctx.controllerOf(id) === ctx.me,
      player: ctx.player, all: (ctx.state?.players || []).flatMap(p => [...(p.battlefield || []), ...(p.command || []).filter(c => !c.commander || /command zone|eminence/i.test(c.text || ''))]), poisonMax, watching: !!d.blocksFor, mateBlocks: mateMayBlock(ctx.state, ctx.me) });
    const incoming = unblocked + trample;
    const redirected = maybeLethal && moved > 0, drained = maybeLethal && drain > 0, bigger = maybeLethal && grown > 0;   // Sivvi's Valor; afflict; rampage
    if (incoming > 0 || poison > 0 || redirected || drained || bigger) {
      const parts = [];
      if (incoming > 0) parts.push(`${incoming} damage to ${team ? 'your team' : 'you'}${trample ? ` (${[trample > past ? `${trample - past} trample` : '', past ? `${past} past the blockers` : ''].filter(Boolean).join(', ')})` : ''}`);
      if (incoming > 0 && gain[0] + gain[1] > 0) parts.push(`you gain ${gain[0] + gain[1]} life`);
      if (drained) parts.push(`you may lose ${Number.isFinite(drain) ? drain + ' ' : ''}life once blocks are declared`);
      if (redirected) parts.push(`${moved} blocker damage may hit you`);
      if (bigger) parts.push(`${Number.isFinite(grown) ? grown + ' more' : 'more'} damage may get through`);
      if (poison > 0) parts.push(`${poison} poison (you'd have ${(me?.poison || 0) + poison} of ${poisonMax})`);
      if (cmd) parts.push(`${cmd.total} commander damage from ${esc(ctx.findCard(cmd.id)?.name || 'a commander')}`);
      const b = chip(`${icon(lethal || maybeLethal ? 'warn' : 'heart')} ${parts.join(', ')}${lethal ? ' — LETHAL' : maybeLethal ? ' — may be lethal' : ''}`, (lethal ? 'tw-chip-bad tw-pulse' : 'tw-chip-warn') + (lethal || maybeLethal ? ' tw-chip-long' : ''))   /* its last word must not be cut */;
      if (maybeLethal) b.title = `Something may still save you: ${doubt ? 'a spell from earlier this turn, an attacker that goes back to its owner or leaves with them, ' : ''}a change after the first strike, life you gain, damage that is prevented, or what a card in play says${team || ctx.state?.variant?.sharedLife ? ', or your teammate\u2019s blocks' : ''}`;
    }
    if (shaky) chip(`${icon('warn')} Damage may change after first strike`, 'tw-chip-warn tw-chip-long tw-unclamp').title = 'A creature that makes others bigger or smaller dies before the regular damage';
    for (const [pw, [n, sure]] of planeswalkers) {
      const dead = sure - (pw.preventNext > 0 ? pw.preventNext : 0) >= pw.loyalty;   // a shield on it takes its part first
      chip(`${icon(dead ? 'warn' : 'shield')} ${n} damage to ${esc(pw.name)} (loyalty ${pw.loyalty})${dead ? ' \u2014 it would die' : ''}`, dead ? 'tw-chip-bad' : 'tw-chip-warn');
    }
    if (blocks.size) dyn('Clear', () => { blocks.clear(); extraBlocks.clear(); blockFocus = null; render(); });
    // same-named creatures get a number (Rat Token #1 / #2); hovering a chip lights up both cards
    const label = (id, name, pool) => {
      const same = pool.filter(x => x.name === name).map(x => x.id).sort((a, b) => a - b);
      return same.length > 1 ? `${name} #${same.indexOf(id) + 1}` : name;
    };
    const attackerPool = [...new Map(d.options.map(o => [o.attacker.id, o.attacker])).values()];
    const blockerPool = [...new Map(d.options.map(o => [o.card.id, o.card])).values()];
    // N15: who dies in each block (combatmath.js, above): power against toughness left, first and double strike, deathtouch, and
    // what the server says a doubler or prevention makes of the damage (hitBlocker / hitAttacker)
    for (const id of dies) { const e = cardEl(id); if (e) mark(e, 'tw-willdie'); }
    // R18 attack: blockers from one stack on the same attacker share a chip ("Slug Token ×3 → Craw Wurm ☠ all 3 die")
    const shown = new Set();
    for (const [bid, oid] of blocks) {
      const o = d.options.find(x => x.id === oid);
      const rep = cardEl(bid);
      const same = [...blocks].filter(([b2, o2]) => cardEl(b2) === rep && rep && stackOf(Number(rep.dataset.cid)).length > 1 && d.options.find(x => x.id === o2).attacker.id === o.attacker.id).map(([b2]) => b2);
      if (same.length > 1) {
        if (shown.has(same[0])) continue;
        shown.add(same[0]);
        const nDie = same.filter(b2 => dies.has(b2)).length;
        const fate = [nDie ? (nDie === same.length ? (nDie > 2 ? `all ${nDie} die` : nDie === 2 ? 'both die' : 'it dies') : `${nDie} of them die${nDie > 1 ? '' : 's'}`) : '', dies.has(o.attacker.id) ? `${esc(label(o.attacker.id, o.attacker.name, attackerPool))} dies` : ''].filter(Boolean);
        const c = chip(`${icon('shield')} ${esc(o.card.name)} ×${same.length} → ${esc(label(o.attacker.id, o.attacker.name, attackerPool))}${fate.length ? ` <span class="tw-chip-dies">☠ ${fate.join(', ')}</span>` : ''}`, 'tw-chip-blk tw-chip-hover');
        const pair = () => [rep, cardEl(o.attacker.id)].filter(Boolean);
        c.onmouseenter = () => pair().forEach(x => x.classList.add('tw-snap'));
        c.onmouseleave = () => pair().forEach(x => x.classList.remove('tw-snap'));
        continue;
      }
      const fate = [dies.has(bid) ? `${esc(label(bid, o.card.name, blockerPool))} dies` : '', dies.has(o.attacker.id) ? `${esc(label(o.attacker.id, o.attacker.name, attackerPool))} dies` : ''].filter(Boolean);
      const c = chip(`${icon('shield')} ${esc(label(bid, o.card.name, blockerPool))} → ${esc(label(o.attacker.id, o.attacker.name, attackerPool))}${fate.length ? ` <span class="tw-chip-dies">☠ ${[...new Set(fate)].join(', ')}</span>` : ''}`, 'tw-chip-blk tw-chip-hover');
      const pair = () => [cardEl(bid), cardEl(o.attacker.id)].filter(Boolean);
      c.onmouseenter = () => pair().forEach(x => x.classList.add('tw-snap'));
      c.onmouseleave = () => pair().forEach(x => x.classList.remove('tw-snap'));
    }
    // 0.3.3 (hunt batch 1 #8): in a pile each blocker takes the next attacker; the button makes them gang up on one instead
    const inPile = focusPile.filter(a => blockersOf.has(a)).length;
    if (focusPile.length > 1 && inPile) {
      const g = dyn(blockGang ? 'One each' : 'Gang up on one', () => { blockGang = !blockGang; render(); });
      g.title = blockGang ? 'The next blockers each take another attacker of this stack' : 'The next blockers join the attacker of this stack you blocked last';
    }
    const focusName = blockFocus != null ? label(blockFocus, ctx.findCard(blockFocus)?.name || 'it', attackerPool) : '';
    const onFocus = blockFocus != null ? (blockersOf.get(blockFocus) || []).length : 0;
    const set = blocks.size ? `${blockCount()} block${blockCount() > 1 ? 's' : ''} set. ` : '';
    if (refusedB) els.banner.hidden = true;
    const whose = d.blocksFor ? `${d.blocksFor}'s` : 'your';   // 0.3.3 (D-31): Odric: you choose another player's blocks
    setPrompt(refusedB ? 'Block refused' : d.blocksFor ? `You block for ${d.blocksFor}` : 'Declare blockers', (refusedB ? `${capFirst(refusedB.replace(/^Forge says /i, '').replace(/\.?$/, '.'))} ` : '') + (blockFocus == null
      ? (blocks.size ? `${set}Click another attacker to block it, or press Block (${blockCount()}).` : `Click an attacker, then ${whose} blocker(s) — or drag a blocker onto an attacker.`)
      : focusPile.length > 1 ? `${inPile ? `${inPile} of ${focusPile.length}` : `None of the ${focusPile.length}`} ${ctx.findCard(blockFocus)?.name || 'attackers'} blocked. ${blockGang && inPile ? 'The next blockers join the one you blocked last.' : 'Each blocker you click takes the next one.'}`
      : onFocus ? `${set}${onFocus} on ${focusName}. Add more blockers, pick another attacker, or press Block (${blockCount()}).`
        : `Now click the creature(s) that block ${focusName}.`), refusedB ? 'tw-bad-prompt' : '');
    if (refusedB) els.prompt.title = 'Forge refused the last block declaration: ' + refusedB;
    // 0.3.3: the extra blocks of a multi-blocker each get a chip too
    for (const [bid, set] of extraBlocks) for (const oid of set) {
      const o = d.options.find(x => x.id === oid);
      if (o) chip(`${icon('shield')} ${esc(o.card.name)} → ${esc(o.attacker.name)} <span class="tw-dim">(also)</span>`);
    }
    primary(blockCount() ? `Block (${blockCount()})` : 'No blocks', () => {
      // R15 table-prompts2: leaving a must-block creature out is refused by Forge: say so first (a second press sends anyway)
      if (mustBLeft.length && mustBArm && mustBArm.seq === d.seq && tooSoon(mustBArm.at)) return;
      if (mustBLeft.length && !(mustBArm && mustBArm.seq === d.seq && performance.now() - mustBArm.at < 4000)) {
        mustBArm = { seq: d.seq, at: performance.now() };
        const n = [...new Set(mustBLeft.map(id => d.options.find(o => o.card.id === id).card.name))].join(', ');
        ctx.toast(`${n} must block if able. Add ${mustBLeft.length > 1 ? 'them' : 'it'}, or press again to send this anyway.`);
        mustBLeft.forEach(id => ctx.anim.shake(cardEl(id), 0.5));
        return;
      }
      mustBArm = null;
      if ((lethal || maybeLethal) && confirmLethal && tooSoon(confirmLethal)) return;
      if (lethal && !confirmSure || maybeLethal && !confirmLethal) { confirmLethal = performance.now(); confirmSure = lethal; ctx.toast(`That damage ${lethal ? 'is' : 'may be'} lethal. Press again to take it.`); return; }
      confirmLethal = 0; confirmSure = false;
      choose([...blocks.values(), ...extraIds()]);
    });
  }
  let mustBArm = null;                    // R15 table-prompts2: {seq, at} of a first press that left a must-block creature out
  function blockClick(cardId, ev) {
    const d = ctx.decision;
    const isAttacker = d.options.some(o => o.attacker.id === cardId);
    if (isAttacker) { blockFocus = blockFocus === cardId ? null : cardId; blockGang = false; return render(); }
    const focusPile = blockFocus == null ? [] : attackPile(d, blockFocus);   // 0.3.3 (hunt batch 1 #8): the picked attacker, or its whole pile
    // R18 attack: a stack of identical blockers: each click blocks with one more (the next free member), never wraps; − takes
    // one back (the one on the picked attacker first)
    const stack = stackOf(cardId).filter(id => d.options.some(o => o.card.id === id));
    if (stack.length > 1) {
      const inBlk = [...blocks.keys()].filter(id => stack.includes(id));
      if (isMinus(ev)) {
        const on = id => blockFocus == null || attackersOf(d, id).some(a => focusPile.includes(a));
        const most = [...inBlk].reverse().sort((a, b) => attackersOf(d, b).length - attackersOf(d, a).length);   // a second block goes before anyone's only one
        const back = most.find(on) ?? most[0];
        if (back != null) takeBackBlock(d, back, focusPile);
        return render();
      }
      const free = stack.filter(id => !blocks.has(id));
      // 0.3.3 (split A #38): every member blocks once, but Palace Guards (tokens under Brave the Sands) may block more
      const room = free.length ? [] : roomToBlock(d, stack, focusPile);
      if (!free.length && !room.length) return stackFull(cardEl(cardId), stack.length, 'blocking');
      if (!free.length && blockFocus == null) return aimBlock(room[0]);
      cardId = free.length ? free[0] : room[0];
    }
    const cands = d.options.filter(o => o.card.id === cardId);
    if (!cands.length) {
      // R7 QA: say why a click does nothing (an attacker nothing of yours can block, or a creature that can't block)
      const c = ctx.findCard(cardId);
      const attacking = (ctx.state.combat || []).some(x => x.id === cardId);
      if (attacking) ctx.toast(`None of your creatures can block ${c?.name || 'that attacker'}.`);
      else if (c && ctx.controllerOf?.(cardId) === ctx.me && (ctx.player(ctx.me)?.battlefield || []).some(x => x.id === cardId)) ctx.toast(`${c.name} can't block right now.`);
      else if (c) ctx.toast(`${c.name || 'It'} isn't attacking.`);   // 0.3.3
      return;
    }
    // 0.3.3 (hunt batch 1 #8): a creature that may block several takes the next one of the pile first; when it can't, it is taken back
    const target = blockFocus == null ? null : nextInPile(d, focusPile, cardId, blockGang);
    const more = focusPile.length > 1 && target != null && attackersOf(d, cardId).length < blocksMax(d, cardId);
    if (blocks.has(cardId) && !more && (blockFocus == null || focusPile.includes(attackersOf(d, cardId)[0]))) { blocks.delete(cardId); extraBlocks.delete(cardId); return render(); }
    if (blockFocus != null && !cands.some(o => focusPile.includes(o.attacker.id))) {
      // R7 QA: never quietly block a different attacker than the one picked
      ctx.toast(`${ctx.findCard(cardId)?.name || 'That creature'} can't block ${ctx.findCard(blockFocus)?.name || 'that attacker'}.`);
      return;
    }
    const o = cands.find(o => o.attacker.id === target) || (cands.length === 1 ? cands[0] : null);
    if (!o) return aimBlock(cardId);
    if (addExtraBlock(d, cardId, o.id)) return render();   // 0.3.3: a multi-blocker blocks one more
    blocks.set(cardId, o.id);
    render();
  }
  /** The members of a stack that already block but may block one more (of the picked attackers, when any is picked). */
  function roomToBlock(d, stack, focusPile) {
    return stack.filter(id => {
      const on = attackersOf(d, id);
      return on.length && on.length < blocksMax(d, id)
        && d.options.some(o => o.card.id === id && !on.includes(o.attacker.id) && (blockFocus == null || focusPile.includes(o.attacker.id)));
    });
  }
  /** Arrow from a blocker to the attacker it should block (click or drag). */
  function aimBlock(blockerId, onDone) {
    const d = ctx.decision;
    const cands = d.options.filter(o => o.card.id === blockerId);
    const valid = new Map(cands.map(o => [cardEl(o.attacker.id), o]).filter(([e]) => e));
    // 0.3.3 (hunt batch 1 #8): a pile is one card here: the drop takes its next member (it always took the last one)
    const optFor = t => { const o = valid.get(t), a = nextInPile(d, attackPile(d, o.attacker.id), blockerId, false); return cands.find(x => x.attacker.id === a) || o; };
    ctx.arrows.startAim(cardEl(blockerId), {
      kind: 'block',
      targetOf: node => { const t = node.closest?.('.tw-card'); return t && valid.has(t) ? t : null; },
      onPick: t => { ctx.arrows.stopAim(); const o = optFor(t); if (!addExtraBlock(d, blockerId, o.id)) blocks.set(blockerId, o.id); blockFocus = null; render(); onDone && onDone(true); },
      onCancel: () => { ctx.arrows.stopAim(); render(); onDone && onDone(false); },
      focusList: () => [...valid.keys()],
    });
    setPrompt('Declare blockers', 'Click the attacker this creature blocks (right-click cancels).');
  }
  /** Drag start from a card (block mode: blocker onto an attacker). Returns true if a drag began. */
  function dragStart(cardId) {
    const d = ctx.decision;
    if (d && d.kind === 'priority' && playOptions(cardId).length && (ctx.player(ctx.me)?.hand || []).some(c => c.id === cardId)) return 'play';
    // R31 (m17): on the phone an attacker dragged onto a player's chip attacks that player
    if (d && d.kind === 'attack' && ctx.phone?.active && d.options.some(o => o.card?.id === cardId)) return 'attack';
    if (!d || d.kind !== 'block' || !d.options.some(o => o.card.id === cardId)) return false;
    const free = stackOf(cardId).filter(id => !blocks.has(id) && d.options.some(o => o.card.id === id));   // R18 attack: a stack: the next free one
    const pile = stackOf(cardId);
    aimBlock(pile.length > 1 ? free[0] ?? roomToBlock(d, pile, [])[0] ?? cardId : cardId);   // 0.3.3 (split A #38)
    return 'block';
  }
  /** R2-20: what dragging this hand card onto the battlefield can do (no mana abilities). */
  function playOptions(cardId) {
    const d = ctx.decision;
    if (!d || d.kind !== 'priority') return [];
    return d.options.filter(o => o.card?.id === cardId && !o.mana && o.kindOf !== 'mana');
  }
  /** A hand card dropped on the board: play it (one way) or offer the ways at the drop point. Targets follow as arrows. */
  /** R31 (m17): an attacker dropped on a player's chip: that player is the one it attacks (as a chip tap, then the creature). */
  function dropAttack(cardId, name) {
    const d = ctx.decision; if (!d || d.kind !== 'attack' || !name) return;
    if (!d.options.some(o => o.card?.id === cardId && o.defender === name)) { ctx.toast(`It can't attack ${name}`); return; }
    onPlayerClick(name);
    if (ctx.decision === d) onCardClick(cardId);
  }
  function dropPlay(cardId, ev) {
    const real = playOptions(cardId);
    if (!real.length) return false;
    if (real.length === 1) act(real[0], cardId); else openMenu(ev, real, cardId);
    return true;
  }

  // ---------------------------------------------------------------- manual mana payment
  /** R15 table-prompts2: what a pay-or-else question asks you to pay ("{1}"), and a key for "the same question" across the
   *  payMana decisions Forge sends while you tap lands one by one. */
  const payCost = d => joinGeneric((/\bpay\s+((?:\{[^}]+\})+)/i.exec(d.prompt || '') || /Pay Mana Cost:\s*((?:\{[^}]+\})+)/i.exec(d.prompt || '') || [])[1] || '');
  /** R17 mana: the cost first ("Pay {W/U} for Mystic Gate"): Forge's "Mystic Gate - {W/U}, {T}: Add {W}{W}, {W}{U}, or
   *  {U}{U}. Pay Mana Cost: {W/U}" put it last, where a short dock cut it off. The whole prompt stays in the tooltip. */
  function payText(d) {
    const p = String(d.prompt || '');
    // "<name> - <text> Pay Mana Cost: {2}" or "<name>\nPay Mana Cost: {2}" (an artifact like Talisman of Progress)
    const m = /^([\s\S]*?)Pay Mana Cost:\s*([^\n]+)([\s\S]*)$/.exec(p);
    // 0.3.3 (hunt): a door of a Room is unlocked under the name of the other one, and the name can already say (X=2)
    const door = m ? /\bUnlock ([^\n.]+?)\s*\.?\s*(?:\n|$)/.exec(m[1]) : null;
    const name = door ? '' : m ? m[1].split(/ - |\n/)[0].replace(/\s*\(X=\d+\)/g, '').trim() : '';
    if (door) return `Pay ${joinGeneric(m[2].trim())} to unlock ${door[1]}`;
    if (!m || !name || name.length > 80) return p;
    const x = /\(X=(\d+)\)/.exec(m[1]);
    const rest = m[3].replace(x ? /\(X=\d+\)/g : /$^/, ' ').replace(/\s+/g, ' ').trim();
    const cost = m[2].replace(x ? /\(X=\d+\)/g : /$^/, ' ').trim();
    return `Pay ${joinGeneric(cost)} for ${name}${x ? ` (X=${x[1]})` : ''}${rest ? ' ' + rest : ''}`;
  }
  /** Paying for an ability of something already in play (or the planar die): there is no card to take back. */
  const isAbilityPay = d => d.source?.name === 'Planar Dice' || /\}: Unlock /.test(d.prompt || '') || (d.source?.id != null && (ctx.state?.players || []).some(p => (p.battlefield || []).some(c => c.id === d.source.id)));
  const payAskKey = d => [d.unless ? 1 : 0, d.payFor || '', d.unlessCard || '', d.source?.id ?? d.source?.name ?? ''].join('|');
  function renderPay(d) {
    // soak B6 (0.2.4 audit): a source whose mana can't pay anything still owed ("useless") doesn't glow; a click says why
    for (const o of d.options) if (o.card) { const e = cardEl(o.card.id); if (e) { if (!o.useless) mark(e, 'tw-choosable'); optOf.set(e, o.id); } }
    const auto = d.options.find(o => !o.card && /^auto/i.test(o.label));   // 0.3.3: never a card named Auto...
    const cancel = d.options.find(o => o.button === 'cancel' || /^cancel/i.test(o.label));
    // R10: the auto-pay preview: the sources Auto would tap glow on the board, and the dock names them
    const taps = (d.plannedTaps || []).filter(x => x && x.id != null);
    const tapEls = [...new Set(taps.map(x => cardEl(x.id)).filter(Boolean))];
    for (const e of tapEls) mark(e, 'tw-willtap');
    // R15 table-prompts2 (boards-c C-1): a pay-or-else question (an opponent's Rhystic Study / Smothering Tithe / Mana Leak /
    // ward: "unless"; your own "you may pay": "optional") gets its own window (dialogs.js payAsk): the asking card, what you
    // pay, what happens if you don't, and two buttons with no keyboard default. "Choose lands myself" closes it; then the dock
    // keeps both answers as buttons (still no Space default) while you click lands.
    const cancelP = d.options.find(o => o.button === 'cancel');
    if ((d.unless || d.optional) && cancelP) {
      const key = payAskKey(d);
      if (manualPay !== key) { if (ctx.dialogs.current !== d) ctx.dialogs.open(d); }
      else if (ctx.dialogs.current === d) ctx.dialogs.close();
      const cost = payCost(d), say = whyChip(d), costs = manualPay === key ? autoCosts(d) : '';
      if (costs) chip(`${icon('warn')} ${esc(costs)}`, 'tw-chip-warn tw-chip-long tw-unclamp').title = costs;
      // R15 final-table (acceptance F7): the server's reason ends "Cancel takes it back." but this window's button is "Don't pay"
      setPrompt(d.unless ? `${d.payFor || 'An opponent'}'s ${d.unlessCard || 'card'}` : 'You may pay', `${cost ? `Pay ${cost}` : 'Pay'}, or ${shortLabel(cancelP.label)}.${manualPay === key ? ' Click your lands to pay your own way.' : ''}${d.canPay === false && !say ? ` (${cantPay(d).text.replace(/\.$/, '')})` : ''}${d.lastError ? ' — ' + d.lastError : ''}`, d.canPay === false ? 'tw-bad-prompt' : '');
      els.prompt.title = (d.prompt || '') + (d.canPay === false ? `\n${cantPay(d).text}` : '');
      if (auto) dyn(esc(`${d.canPay === false ? 'Try to pay' : 'Pay'} ${cost || ''}`.trim()), () => choose(auto.id)).title = 'Pay it with auto-pay' + (taps.length ? ` (taps ${taps.map(x => x.name).join(', ')})` : '');
      // paying by hand: life for a symbol (K'rrik, Phyrexian mana) and floating mana, as in every payment
      if (manualPay === key) for (const o of d.options.filter(handPay)) dyn(esc(shortLabel(o.label)), () => choose(o.id));
      dyn(`${esc(capFirst(cancelP.label))} <kbd>Esc</kbd>`, () => choose(cancelP.id), 'tw-btn-cancel');
      primary(manualPay === key ? 'Click lands, or a button' : 'Answer above', null, { quiet: true });
      return;
    }
    // R17 mana: the sources tapped for this payment keep a steady ring; a click on one untaps it (onCardClick). Mana that
    // can't be taken back (a sacrificed Treasure, life paid) says why when its source is clicked; no extra chip: the board
    // already shows what is tapped, and the auto-pay chip's tooltip says how to untap.
    for (const p of d.paidWith || []) { const e = p && p.canUntap && cardEl(p.id); if (e) mark(e, 'tw-paidsrc'); }
    // 0.3.3 (hunt batch 1 #3): the life Auto pays is shown even with nothing to tap (K'rrik, no other mana)
    if (!taps.length && auto && d.canPay !== false && d.autoPaysLife && d.autoPayText) chip(`${icon('warn')} ${esc(d.autoPayText)}`, 'tw-chip-warn tw-willtap-chip tw-unclamp');
    if (taps.length && auto && d.canPay !== false) {
      // R26 mana: when no way to pay keeps a card you pinned castable, say so first, before you accept (no question: Auto,
      // tapping other sources yourself and Cancel all still work)
      if (d.holdWarning) chip(`${icon('warn')} ${esc(d.holdWarning)}`, 'tw-chip-warn tw-holdwarn-chip').title = 'Pay anyway with Auto-pay, tap other sources yourself, or Cancel to keep the mana.';
      // 0.3.3: orange when Auto costs you life or could (City of Brass, Mayhem Devil watching a Treasure go)
      const costs = d.autoPaysLife || d.autoSacrifices;   // life, or a card of yours: said in full
      const c = chip(`${icon(costs ? 'warn' : 'check')} ${esc(d.autoPayText || ('Auto-pay will tap: ' + taps.map(x => x.name).join(', ')))}`, (costs ? 'tw-chip-warn tw-unclamp' : 'tw-chip-ok') + ' tw-chip-hover tw-willtap-chip');
      c.title = (clickOnlyPay(d) ? 'A click on Auto-pay' : 'Space (or Auto-pay)') + ' taps exactly these. Click other sources to pay your own way: the plan updates after each tap. Click a source you tapped again to untap it.';   // R17 mana
      c.onmouseenter = () => tapEls.forEach(e => e.classList.add('tw-willtap-hi'));
      c.onmouseleave = () => tapEls.forEach(e => e.classList.remove('tw-willtap-hi'));
      // R26 mana: the sources left untapped for a held card ("Keeps open: Island ×2 for Counterspell", in the chip's text)
      for (const k of d.keepOpen || []) for (const x of k.sources || []) mark(cardEl(x.id), 'tw-keepsrc');
    }
    // soak B5 (0.2.4 audit): Cancel can't give back a sacrificed Treasure / a pain land's damage: its mana would float
    if (cancel?.warning) chip(`${icon('warn')} ${esc(cancel.warning)}`, 'tw-chip-warn tw-cancelwarn-chip tw-unclamp').title = cancelWords(d, isAbilityPay(d)).chip;
    // server (QA3): canPay false = this cost cannot be paid with what you have; Cancel is the recommended answer
    const cant = d.canPay === false, byHand = cant && cantPay(d).hand, unsure = byHand && handUnsure(d);   // byHand: only Auto can't or won't (cantPay reads the server's reason)
    // R15 live-practice: an optional payment while something resolves (Rhystic Study's "unless that player pays {1}"): the
    // server's second button is "Don't pay", but it read "Cancel" (and "Cancel takes the card back" when you can't pay)
    const optPay = !!(d.unless || d.optional) && cancel && !/^cancel$/i.test(String(cancel.label).trim());
    const cancelText = optPay ? shortLabel(cancel.label) : 'Cancel';   // plain text: primary() sets textContent, dyn() gets esc()
    // R15 final-table (acceptance F7): never "Cancel takes ... back" when the button is not called Cancel (or there is none)
    const cantWhy = noCancelText(d.reason || 'not enough mana').replace(/\.\s*$/, '');
    // R30 (m10): on a phone the payment says what the spell is aimed at ("Pay {R} for Shock -> Brannoc")
    const aimed = ctx.phone?.active && lastAim && lastAim.src != null && d.source?.id === lastAim.src ? lastAim.names.filter(n => n && n !== '(none)') : [];
    // 0.3.3 (J-35): why, and what to do instead, as a chip of its own: at the end of the prompt just that was cut. Only the plain
    // "Not enough mana" stays there
    const say = whyChip(d, unsure ? UNSURE : '');
    const back = optPay ? ` ${shortLabel(cancel.label)}: the effect happens.` : cancel && /^cancel$/i.test(String(cancel.label).trim()) ? ` Cancel takes ${isAbilityPay(d) ? 'it' : 'the card'} back.` : '';
    setPrompt(cant && !byHand ? "Can't pay this" : 'Pay the cost', payText(d) + (aimed.length ? ` → ${aimed.join(', ')}` : '') + (cant && !byHand && (back || !say) ? ` —${say ? '' : ` ${cantWhy}.`}${back}` : '') + (d.lastError ? ' — ' + d.lastError : ''), cant && !byHand ? 'tw-bad-prompt' : '');
    if (payText(d) !== String(d.prompt || '')) els.prompt.title = d.prompt + (cant ? `\n${cantWhy}.` : '');   // R17 mana: Forge's whole prompt
    for (const o of d.options.filter(o => !o.card && o !== auto && o !== cancel && !o.useless)) dyn(esc(shortLabel(o.label)), () => choose(o.id));   // soak B6: no pool button that pays nothing
    if (cant && cancel) {
      if (auto) dyn('Try Auto-pay anyway', () => choose(auto.id));
      // 0.3.3: you can still pay it yourself: Space and Enter must not take the spell back
      if (byHand) { dyn(`${esc(cancelText)} <kbd>Esc</kbd>`, () => choose(cancel.id), 'tw-btn-cancel'); primary(unsure ? 'Click a mana source' : 'Click what pays for it', null, { quiet: true }); return; }
      primary(`${cancelText} (Esc)`, () => choose(cancel.id));
      return;
    }
    if (cancel && auto) dyn(esc(cancelText), () => choose(cancel.id));
    // autoLife: life for the cost itself; autoHurts: what tapping for it costs (City of Brass, Manabarbs); neither contains the other
    const lose = (d.autoLife || 0) + (d.autoHurts || 0), risky = d.autoPaysLife && / (?:could|may|up to) | poison counter/.test(d.autoPayText || '');
    primary(auto ? (risky ? 'Auto-pay (risky)' : lose ? `Auto-pay (${lose} life)` : 'Auto-pay') : byHand ? (unsure ? 'Click a mana source' : 'Click what pays for it') : cancelText, (auto || cancel) ? () => choose((auto || cancel).id) : null);
  }

  // ---------------------------------------------------------------- R10: undo for misclicks
  /**
   * What Undo (button or Z) does right now: at priority, the server's own undo (Forge's checkpoint: the land you tapped,
   * the land you played, the spell you cast or the ability you activated since you got priority), when the decision
   * offers it ("undo":{"can":true}); while a spell is being cast (choosing targets, X, paying), Forge's Cancel, which
   * takes the cast back and untaps what you tapped for it. Never after another player acted or hidden cards were seen:
   * the server says why ("undo":{"why":...}).
   */
  const castCancel = d => d.options.find(o => (o.button === 'cancel' && !/^auto/i.test(String(o.label))) || /^cancel$/i.test(String(o.label).trim()));
  function undoState(d = ctx.decision) {
    if (!d) return { can: false, why: ctx.state ? 'Undo works when the game is waiting for you' : 'No game yet' };
    if (d.kind === 'priority') {
      const u = d.undo;
      if (u && u.can) return { can: true, label: u.label, why: `Undo: ${u.label}${u.steps > 1 ? ` (${u.steps} steps can be undone)` : ''}`, act: () => reply({ undo: true }) };
      return { can: false, why: u ? (u.why || 'Nothing to undo') : 'This server has no undo yet' };
    }
    const back = d.options.find(o => o.castBack);   // R18 undo: any casting question with the server's way back (modes, kicker, conspire...)
    if (back) return { can: true, label: 'cancel this cast', why: `Undo: ${back.backHint || 'cancel this cast (sources you tapped for it untap)'}`, act: () => choose(back.id) };
    if (['payMana', 'target', 'number', 'chooseAbility', 'convoke'].includes(d.kind) && !d.retarget && !d.unless && !d.optional) {   // R15 table-prompts2: there "cancel" keeps the target / declines the payment
      const c = castCancel(d);
      // soak B5 (0.2.4 audit): a Treasure sacrificed / a pain land's damage can't be undone: the server's "warning" says so
      const does = d.kind === 'payMana' ? cancelWords(d, isAbilityPay(d)).undo : 'cancel this cast';   // 0.3.3 (E-8): a mana source's own cost
      if (c) return { can: true, label: does, why: `Undo: ${does} (${c.warning || 'sources you tapped for it untap'})`, act: () => choose(c.id) };
      return { can: false, why: "Forge offers no way back at this step (the spell is already being cast)" };
    }
    return { can: false, why: 'Answer this question first; undo works at priority and while casting' };
  }
  function showUndo(d) {
    if (!els.undo) return;
    const u = undoState(d);
    els.undo.disabled = !u.can;
    els.undo.title = `${u.can ? u.why : "Can't undo: " + u.why} (Z)`;
    els.undo.classList.toggle('tw-on', !!u.can && d?.kind === 'priority');
  }
  function undo() {
    if (ctx.isOut && ctx.isOut()) return;
    const u = undoState();
    if (!u.can) { ctx.toast(`Can't undo: ${u.why}`); return; }
    u.act();
  }

  // ---------------------------------------------------------------- pass helpers
  /**
   * 0.3.3 (a Mac player "couldn't get back out of End turn"): End turn is running and nothing is being asked. Its own flag
   * (not ctx.endTurnRun, which the summary card clears at any question, a discard included): set when End turn starts or
   * goes on after another question (keepEndTurn), cleared by the next priority question (End turn never asks one), Stop
   * passing, or the game ending.
   */
  let passingRun = false;
  // "Auto finds no way...": the server says it too when it can't tell (Damping Sphere): perhaps nothing pays, so no promise
  const UNSURE = "Auto can't pay this. Click your own mana sources if you see a way.", handUnsure = d => /^auto finds no way to pay this\. tap your sources/i.test(cantPay(d).text), touch = t => ctx.touchText ? ctx.touchText(t) : t;
  /** Why Auto can't or won't pay (text = other words for it), as a chip that is never cut: what to do instead stands at its end. '' = the plain "Not enough mana", which the prompt says. */
  function whyChip(d, text = '') {
    if (d.canPay !== false || /^not enough mana/i.test(cantPay(d).text)) return '';
    const say = touch(text || cantPay(d).text);
    chip(`${icon('warn')} ${esc(say)}`, 'tw-chip-warn tw-chip-long tw-unclamp').title = say;
    return say;
  }
  /** Space or Enter at a payment that only a click on Auto-pay makes ('' = the key presses the big button). */
  const clickHint = (d = ctx.decision) => clickOnlyPay(d) ? 'Auto-pay is risky here: click it, or click your own mana sources' : '';
  /** Space or Enter at a payment that only you can make: what to do instead ('' = nothing to say). */
  function payHint(d = ctx.decision) {
    if (d?.kind !== 'payMana' || d.canPay !== false || d.unless || d.optional || !cantPay(d).hand) return '';
    return (handUnsure(d) ? UNSURE.replace(/\.$/, '') : 'Click what pays for it') + (d.options.some(o => o.button === 'cancel') ? ' · Esc cancels' : '');
  }
  function passingNow() { return passingRun && !ctx.decision && !ctx.gameIsOver && !(ctx.isOut && ctx.isOut()); }
  /** Stop an End turn run: the server ends it at once; the next moment that is one of your stops asks you. */
  function stopPassing() {
    if (!passingNow() && !pending.endTurn) return false;
    passingRun = false; pending.endTurn = false; pending.resolveAll = false; endArmed = false;
    ctx.send({ type: 'settings', smartStops: { endTurn: false, resolveAll: false } });
    ctx.onEndTurnStop && ctx.onEndTurnStop();
    ctx.toast('Stopped passing: the game asks you at your next stop');
    render();
    return true;
  }
  /** 0.3.3: with Smart stops off a button (or a ticked step) can't do what it promises: said once a game (always: at every press). True while they are off. */
  let stopsSaid = false;
  function stopsOff(what, always) {
    if (ctx.settings.stops.enabled !== false) return false;
    if (always || !stopsSaid) ctx.toast(`Smart stops are off, so ${what}. Turn on Smart stops in the app's Settings, under Stops.`, 'warn', 8000);
    return stopsSaid = true;
  }
  const endTurnOff = () => stopsOff(`${ctx.phone?.active ? 'Pass until my turn' : 'End turn'} passes only once`);
  function endTurn() {
    if (passingNow()) { stopPassing(); return; }   // 0.3.3: the same button / E key stops it
    const d = ctx.decision;
    if (!d && ctx.phone?.active && !ctx.gameIsOver) {   // R30 (M12): armed now, runs at your next stop
      endArmed = !endArmed; els.endTurn.setAttribute('aria-pressed', String(endArmed));
      if (!endArmed || !endTurnOff()) ctx.toast(endArmed ? 'Passing until your turn, from your next stop' : 'Pass until my turn: off');
      return;
    }
    if (!d) { if (queueInput({ type: 'endTurn' })) ctx.toast('End turn: as soon as the game asks you'); return; }   // R2-14
    if (d.kind !== 'priority') { ctx.toast('Answer the open question first, then End turn'); return; }
    pending.endTurn = true;
    passingRun = true;
    ctx.onEndTurnStart && ctx.onEndTurnStart();
    choose(passOption(d).id);
    if (!endTurnOff()) ctx.toast('Passing until your turn (stops if you are attacked or targeted, or for a spell that hits everyone). Stop passing: E or Esc');
  }
  function resolveAll() {
    const d = ctx.decision; if (!d || d.kind !== 'priority' || !ctx.state.stack?.length) return;
    pending.resolveAll = true;
    choose(passOption(d).id);
    if (!stopsOff('Resolve all resolves only the top item')) ctx.toast('Resolving the whole stack');
  }
  const canHold = d => ['priority', 'attack', 'block', 'payMana', 'target', 'choose', 'number', 'select', 'confirm', 'convoke'].includes(d.kind) && !!ctx.state?.phase;
  /**
   * fb-0105, fb-0163: may a mana source be tapped by hand at this priority? Always with automatic payment off; with it on while
   * Hold is on: you asked for the moment to act, and floating mana (before a bounce land returns the Mountain) is part of it.
   */
  const handMana = d => !ctx.settings.autoPay || !!pending.hold || !!d?.held;
  function toggleHold() {
    if (ctx.isOut && ctx.isOut()) return;
    if (!pending.hold && !pending.stopNext && stopsOff('Hold does nothing', true)) return;   // not armed: its banner would promise a stop, so only these words answer the press
    // R31 (7): on the phone, Hold while the AIs play (nothing asked of you) means "stop at my next chance to act": every
    // step of their turns and every spell stops for you once, then your usual stops come back (render)
    if (ctx.phone?.active && !ctx.decision && ctx.state?.activePlayer !== ctx.me) {
      pending.stopNext = !pending.stopNext;
      const all = PHASES.map(p => p[0]).filter(k => !['UNTAP', 'CLEANUP'].includes(k));
      ctx.send({ type: 'settings', smartStops: pending.stopNext ? Object.assign({}, ctx.settings.stops, { theirStops: all, stopOnEveryOpponentSpell: true }) : Object.assign({}, ctx.settings.stops) });
      showHold();
      if (!pending.stopNext) ctx.toast('Hold off: the game goes on to your usual stops');
      return;
    }
    pending.hold = !pending.hold;
    showHold();
    if (ctx.decision?.kind === 'priority') render();   // the mana sources can be tapped now (handMana), or no longer
    if (!pending.hold) ctx.toast('Hold off');   // 0.3.3 (hunt): turning it on is said by the banner; a notice said it twice
  }
  /** Hold armed: the button stays lit and a small banner says so until it is used or switched off (QA #28). */
  function showHold() {
    const on = !!pending.hold || !!pending.stopNext;
    els.hold.classList.toggle('tw-on', on);
    els.hold.setAttribute('aria-pressed', String(on));
    els.hold.innerHTML = `${icon('hold')} ${on ? 'Holding' : 'Hold'}`;
    root.classList.toggle('tw-hold-armed', on);
    const bar = root.querySelector('.tw-holdbar');
    if (bar) bar.hidden = !on;
    // R31 (M11): the phone's bar says it in its own words (the desktop one ends in a keyboard hint)
    if (bar && ctx.phone?.active) { const t = pending.stopNext ? 'Stopping at your next chance to act. Tap Hold again to cancel.' : 'Hold on: the game stops once, at your next chance to act. Tap Hold again to cancel.'; if (bar.dataset.p2 !== t) { bar.dataset.p2 = t; bar.innerHTML = `${icon('hold')} ${t}`; } }
  }
  /** Pass the open priority right now (used by "Always let X resolve", QA #19). */
  function passNow() {
    const d = ctx.decision; if (!d || d.kind !== 'priority') return false;
    const p = passOption(d); if (!p) return false;
    choose(p.id);
    return true;
  }
  /** Forget everything about the last game's decisions (rematch). */
  function reset() {
    stopsSaid = false; fewTold = new Set();
    atk = new Map(); blocks = new Map(); extraBlocks = new Map(); blockFocus = null; defender = null; targetSession = null; parkedSeq = null;
    atkSeq = null; fullCue = null;   // R18 attack: a rematch's first attack question pre-assigns again
    pending = {}; bottomPlan = null; confirmLethal = 0; confirmSure = false; lastTap = null; queued = null; cancelAutoPick();
    loopPick = null; loopHide = null; loopRun = null; loopAfter = null;   // R26 loops
    cycleHide = null; cycleDraft = null;   // 0.3.3: combo repeat
    ctx.bottomed = null; ctx.mullAfterBottom = null; ctx.freeMull = false;
    clearMarks(); closeMenu(); showHold();
    ctx.dialogs.resetModes && ctx.dialogs.resetModes();
    neverPay = null;   // R15 table-polish: the next game has its own key
  }

  /** Escape: cancel what the table is doing. Returns true if something was cancelled. */
  function escape() {
    if (!els.menu.hidden) { closeMenu(); return true; }
    const d = ctx.decision;
    if (loopPick && d && loopPick.seq === d.seq) { loopPick = null; render(); return true; }   // R26 loops: back to the offer
    if (!d && loopRun && !ctx.gameIsOver) { stopLoop(); return true; }                     // R26 loops: Stop
    if (ctx.arrows.aiming && d?.kind === 'block') { ctx.arrows.stopAim(); render(); return true; }
    if (d?.kind === 'target') return cancelTarget();
    if (isSourcePick(d) && !(ctx.dialogs.current === d && !ctx.dialogs.minimized)) {   // R17 choices
      if (ctx.arrows.aiming) { parkSource(); ctx.toast('Arrow put away: click a lit source, or Tab to aim again'); return true; }
      const none = d.options.find(o => !o.card && !o.button && /^none$/i.test(String(o.label || '').trim()));
      if (none) { choose(none.id); return true; }
      ctx.toast(`${d.source?.name || 'This spell'} needs a source: click one on the table`);
      return true;
    }
    if (d?.kind === 'attack' && atk.size) { atk.clear(); render(); return true; }
    if (d?.kind === 'block' && (blockFocus != null || blocks.size)) { blockFocus = null; blocks.clear(); extraBlocks.clear(); render(); return true; }
    if (d?.kind === 'payMana' && !(ctx.dialogs.current === d && !ctx.dialogs.minimized)) { const c = d.options.find(o => o.button === 'cancel' || /^cancel/i.test(o.label)); if (c) { choose(c.id); return true; } }   // R15 table-prompts2: a pay-or-else window answers Esc itself
    return false;
  }

  /** Pending (not yet sent) attack/block arrows for the arrow layer. */
  function pendingArrows() {
    const d = ctx.decision, out = [];
    if (!d) return out;
    // R18 attack: several members of one stack aimed at the same place share one line that says how many ("3 attacking")
    const add = (from, to, kind, verb) => {
      const s = out.find(a => a.from === from && a.to === to && a.kind === kind);
      if (s) { s.n++; return; }   // R19 combat: no "N attacking" pill (the red ×N on the stack counts them; owner #2)
      out.push({ from, to, kind, cls: 'tw-pending', n: 1 });
    };
    if (d.kind === 'attack') for (const [cid, oid] of atk) {
      const o = d.options.find(x => x.id === oid);
      add(cardEl(cid), defenderEl(d, o), 'attack', 'attacking');
    }
    if (d.kind === 'block') for (const [bid, oid] of blocks) {
      const o = d.options.find(x => x.id === oid);
      add(cardEl(bid), cardEl(o.attacker.id), 'block', 'blocking');
    }
    return out;
  }

  return { payHint, clickHint,
    render, reply, choose, autoAnswer, onCardClick, undo, onPlayerClick, pickOption, endTurn, resolveAll, toggleHold, stopsOff, escape, stopPassing,
    closeMenu, pendingArrows, dragStart, dropPlay, dropAttack, passNow, reset, bottomCount, startBottom, replayQueued,
    queuePrimary: () => queueInput({ type: 'primary' }),
    onLoop,   // R26 loops: {"type":"loop"} messages (table.js)
    /** R15 table-prompts2: "Choose lands myself" in a pay-or-else window: the window closes, the dock keeps both answers. */
    payManually() { const d = ctx.decision; if (!d || d.kind !== 'payMana') return; manualPay = payAskKey(d); ctx.dialogs.close(); render(); },
    /** R8: Space while aiming: pick the snapped target. Returns true when it did something. */
    resumeAim() { const d = ctx.decision; if (!d || (d.kind !== 'target' && !isSourcePick(d)) || parkedSeq !== d.seq) return false; parkedSeq = null; render(); return ctx.arrows.aiming; },   // R17 choices: a source pick too
    pickSnapped() { const t = ctx.arrows.snap; if (t && optOf.has(t)) { if (isSourcePick(ctx.decision)) pickSource(t); else pickTarget(t); return true; } return false; },
    /** R8: a card picked in the gallery: remember its name for the "Chosen" chip. */
    notePicked: (name, o) => noteName(o, name),
    /** R14 table: a skipped "up to one" slot shows as "none" in the Chosen chips. */
    noteSkipped() { if (targetSession) targetSession.names.push('(none)'); },
    get holdOn() { return !!pending.hold; },
    handMana,
  };
}

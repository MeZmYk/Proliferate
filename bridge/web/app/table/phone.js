// R28 phone table v2: the game table on a phone as its own layout, not a shrunk desktop. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// See docs/MOBILE-TABLE-V2.md. Owner, after playing on his phone on its side: "Look how insanely busy this screen
// looks ... this needs to be so much simpler and cleaner."
//
// Active only while the table root has tw-m (a phone upright or on its side, table.js mobileMode): this module sets
// tw-p2 at the same time, and phone.css scopes every rule to .tw-table.tw-p2, so the desktop never sees any of it.
// localStorage['tw.phoneLayout'] = 'classic' (or ?phone=classic in the address) keeps the R27 phone layout (an escape hatch, no UI).
//
// What it adds to the table (everything else is phone.css restyling the table's own elements):
//   - the top strip: the opponents' tabs become chips there (their left edge / width measured: --p2-chips-l / -w)
//   - player chips (R29, owner: "I couldn't target a player"): while a question lets you pick players (a target, the
//     defender of an attack, the loop's drain order) every legal player's chip is lit, yours too, and ONE tap on a lit
//     chip picks that player, whatever board is shown. A tap on another chip only shows that board for the moment
//     (table.js ctx.peekBoard: never a pin), a long press too; the chip of the board shown opens the player's sheet.
//   - player sheets: the table's own header / counts / command zone, restyled (phone.css), so every count, zone button,
//     mark and the commander stay live and clickable; a scrim, Pin / Follow the game, Whole board and Close are added here
//   - the action corner: "..." holds Hold, Pass until my turn, Resolve all and Undo (the main button stays)
//   - land stacks: each battlefield's lands are one stack ("Lands 7"; table.js sizeField asks landStack()) that opens
//     with a tap, and opens by itself while a question needs a land (paying, a target, a land to choose); an opened row
//     has a "Fold" button
//   - the stack pill: "Stack 2" + the top item, in the top strip when it has room (else under it); a tap opens the full
//     list, which folds again when the question changes (unless the question targets the stack)
//   - root classes for the prompt banner: tw-p2-ask (you must decide: the banner shows), tw-p2-idle (nobody asks you)
//   - Android: sticky immersive (status and navigation bars hidden) while the table is open (MainActivity.setImmersive)

const CSS_HREF = new URL('./phone.css', import.meta.url).href;
const MODE_KEY = 'tw.phoneLayout';
const DOTS = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h.01M12 12h.01M19 12h.01" stroke-width="3.2"/></svg>';
const PIN = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M9 4h6l-1 5 3 3v2H7v-2l3-3zM12 14v6"/></svg>';
const ZOOM = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.5" cy="10.5" r="6.5"/><path d="M15.5 15.5L21 21M7.5 10.5h6M10.5 7.5v6"/></svg>';
const CLOSE = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg>';
const FOLD = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M7 14l5-5 5 5"/></svg>';

export function createPhone(ctx, { root, signal }) {
  const $ = s => root.querySelector(s);
  // after mlayout.css (table.js loads it first): phone.css wins ties. R29 (B3): a remount puts table.css / frame.css
  // back BEFORE the layout sheets (table.js), so this order holds after Leave + Resume too
  if (!document.querySelector('link[data-tw-phone]')) {
    const l = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: CSS_HREF });
    l.setAttribute('data-tw-phone', '');
    document.head.append(l);
  }
  // "?phone=classic" in the page address (or the stored key) keeps the R27 layout: before / after comparisons, an escape hatch
  const wanted = () => { try { return new URLSearchParams(location.search).get('phone') !== 'classic' && localStorage.getItem(MODE_KEY) !== 'classic'; } catch { return true; } };
  const on = () => root.classList.contains('tw-p2');
  const esc = s => CSS.escape(String(s));
  const tabOf = name => root.querySelector(`.tw-otab[data-name="${esc(name)}"]`);
  const panelOf = name => root.querySelector(`.tw-opp[data-name="${esc(name)}"]`);

  // ------------------------------------------------------------------ Android: fullscreen while the table is open
  const host = window.ProliferateHost;
  const immersive = v => { try { if (host && typeof host.setImmersive === 'function') host.setImmersive(!!v); } catch { /* an older app */ } };
  immersive(true);
  signal.addEventListener('abort', () => immersive(false));

  // ------------------------------------------------------------------ the scrim and the sheet's own buttons
  // R29 (B1): the scrim lives in the stage, next to the boards: the stage is its own stacking context (isolation, table.css),
  // so a scrim outside it covered the sheet whatever its z-index, and every tap on the sheet only closed it
  const scrim = document.createElement('div');
  scrim.className = 'tw-p2-scrim'; scrim.hidden = true;
  ($('.tw-stage') || root).append(scrim);
  const bar = document.createElement('div');   // Pin / Follow the game / Whole board / Close: lives in the open sheet
  bar.className = 'tw-p2-sbar';
  let sheetFor = null;                         // the player whose sheet is open (null: none)

  function closeSheet() {
    if (sheetFor == null) return;
    sheetFor = null;
    root.classList.remove('tw-p2-sheet');
    for (const e of root.querySelectorAll('.tw-p2-sheeted')) e.classList.remove('tw-p2-sheeted');
    bar.remove();
    scrim.hidden = true;
  }
  function openSheet(name) {
    closeSheet();
    const mine = name === ctx.me;
    const box = mine ? $('.tw-me') : panelOf(name);
    const head = mine ? box?.querySelector('.tw-me-chip') : box?.querySelector('.tw-opp-head');
    if (!box || !head) return;
    sheetFor = name;
    box.classList.add('tw-p2-sheeted');
    root.classList.add('tw-p2-sheet');
    scrim.hidden = false;
    fillBar(name);
    head.append(bar);
  }
  function fillBar(name) {
    const mine = name === ctx.me;
    const tab = mine ? null : tabOf(name);
    const pinned = !!tab?.classList.contains('tw-pinned');
    const zoom = mine ? $('.tw-mid .tw-bzoom-me') : root.querySelector(`.tw-opp[data-name="${esc(name)}"] .tw-bzoom`);
    bar.innerHTML = '';
    const add = (cls, html, fn, title) => {
      const b = document.createElement('button');
      b.className = 'tw-btn ' + cls; b.innerHTML = html; if (title) b.title = title;
      b.addEventListener('click', ev => { ev.stopPropagation(); fn(); }, { signal });
      bar.append(b);
      return b;
    };
    if (zoom) add('tw-p2-zoom', `${ZOOM}<span>Whole board</span>`, () => { closeSheet(); zoom.click(); }, 'Every permanent on this board as big cards');
    if (tab) {
      add('tw-p2-pin', `${PIN}<span>${pinned ? 'Unpin' : 'Pin this board'}</span>`, () => { const p = tab.querySelector('.tw-otab-pin'); passThrough(() => (p || tab).click()); fillBar(name); },
        pinned ? 'Follow the game again' : 'Keep this board on screen');
      if (pinned || ctx.peeking?.()) add('tw-p2-auto', '<span>Follow the game</span>', () => { passThrough(() => $('.tw-otab-auto')?.click()); closeSheet(); }, 'Show whoever the game is about');
    }
    add('tw-p2-close', `${CLOSE}<span>Close</span>`, closeSheet, 'Close');
  }
  scrim.addEventListener('click', ev => { ev.stopPropagation(); closeSheet(); }, { signal });
  // Esc (and Android's Back, which sends Esc: shell.js proliferateBack) closes the sheet, the "..." menu, an opened stack
  addEventListener('keydown', ev => {
    if (ev.key !== 'Escape' || !on()) return;
    const st = root.querySelector('.tw-stack.tw-p2-sopen');
    if (sheetFor != null) closeSheet();
    else if (root.querySelector('.tw-actions.tw-p2-menu')) root.querySelector('.tw-p2-more')?.click();
    else if (st && !st.querySelector('.tw-sitem.tw-stack-target')) foldStack();
    else return;
    ev.preventDefault(); ev.stopImmediatePropagation();
  }, { capture: true, signal });

  // a click the table must handle the usual way (the sheet's Pin / Follow buttons click the hidden tab parts)
  let passing = false;
  function passThrough(fn) { passing = true; try { fn(); } finally { passing = false; } }

  /** True when the open question lets you pick this player (a target, a defender, the loop's drain order). */
  function playerPickable(name) {
    const d = ctx.decision;
    if (!d || d.kind === 'priority') return false;
    const els = name === ctx.me ? [$('.tw-me .tw-me-chip')] : [tabOf(name), panelOf(name)];
    for (const e of els) if (e && (e.matches('.tw-targetable, .tw-defender, .tw-choosable') || e.querySelector('[data-anchor].tw-choosable'))) return true;
    if (d.kind === 'target') return (d.options || []).some(o => o.player === name && !o.button);
    if (d.kind === 'attack') return (d.options || []).some(o => o.defender === name && o.defenderId == null);
    return false;
  }
  /** A chip pressed: pick the player (lit chip), else show that board for now, else (the board shown) their sheet. */
  function chipTap(name, long) {
    if (!long && playerPickable(name)) { ctx.decide.onPlayerClick(name); return; }
    // R30b (m12): during a target question your own chip says why nothing happened (a long press still opens your sheet)
    if (name === ctx.me && !long && ctx.decision?.kind === 'target' && root.classList.contains('tw-aiming')) { ctx.toast?.("You can't be targeted by this"); return; }
    if (name === ctx.me) { openSheet(name); return; }
    const p = panelOf(name), shown = !!p && !p.hidden;
    if (!shown) ctx.peekBoard?.(name);
    else openSheet(name);
  }

  // ------------------------------------------------------------------ long press on a chip: that board (or sheet)
  let lpTimer = 0, lpDone = 0, lpHeld = false, lpStart = null;   // lpHeld: the finger that pressed long has not started a new press (held longer than 0.8 s, its click still targeted the player)
  root.addEventListener('pointerdown', ev => {
    lpHeld = false;
    if (!on() || ev.pointerType === 'mouse') return;
    const chip = ev.target.closest?.('.tw-otab[data-name], .tw-me-chip, .tw-opp-head');   // 0.3.3: + a lone opponent's chip, which has no tab
    if (!chip || chip.closest('.tw-p2-sheeted')) return;
    const name = chip.classList.contains('tw-me-chip') ? ctx.me : chip.dataset.name || chip.closest('.tw-opp')?.dataset.name;
    if (!name) return;
    lpStart = { x: ev.clientX, y: ev.clientY };
    clearTimeout(lpTimer);
    lpTimer = setTimeout(() => { lpTimer = 0; lpDone = Date.now(); lpHeld = true; chipTap(name, true); try { navigator.vibrate?.(10); } catch { /* not allowed */ } }, 480);
  }, { capture: true, signal });
  // R30 (B2): the click that ends a long press on a chip does nothing more (the arrow's own click handler on the table
  // would pick the player: on window, capture, so it runs first)
  // 0.3.3 (N1): it lands on the scrim that came up under the finger, and closed the sheet as you let go. Only that click: the
  // next press on the screen ends lpHeld, so a tap on the scrim closes it, also on a phone that sends no click after a long press
  addEventListener('click', ev => {
    if (on() && lpHeld && ev.target === scrim) { lpHeld = false; ev.stopImmediatePropagation(); ev.preventDefault(); return; }
    if (!on() || !lpHeld && Date.now() - lpDone > 800 || !ev.target.closest?.('.tw-otab[data-name], .tw-me-chip, .tw-opp-head')) return;
    lpHeld = false;
    ev.stopImmediatePropagation(); ev.preventDefault();
  }, { capture: true, signal });
  addEventListener('contextmenu', ev => { if (on() && ev.target.closest?.('.tw-otab[data-name], .tw-me-chip, .tw-opp-head')) ev.preventDefault(); }, { capture: true, signal });
  const lpCancel = ev => { if (lpTimer && (ev.type !== 'pointermove' || Math.hypot(ev.clientX - lpStart.x, ev.clientY - lpStart.y) > 10)) { clearTimeout(lpTimer); lpTimer = 0; } };
  for (const t of ['pointerup', 'pointercancel', 'pointermove']) root.addEventListener(t, lpCancel, { capture: true, passive: true, signal });

  // ------------------------------------------------------------------ taps on chips (capture: before the table's own)
  root.addEventListener('click', ev => {
    if (!on() || passing) return;
    if (ev.defaultPrevented) return;   // R29 (M1): the live arrow already picked this player (arrows.js): no sheet on top
    const t = ev.target;
    // the open sheet: a tap on its header line does nothing more (zone buttons and the bar's buttons work as usual)
    if (sheetFor != null && t.closest?.('.tw-p2-sheeted')) {
      if (t.closest('.tw-zone')) { setTimeout(closeSheet, 0); return; }   // a zone opens its own viewer: the sheet steps aside
      if (t.closest('button, .tw-card, .tw-mark, .tw-stat')) return;
      ev.stopPropagation();
      return;
    }
    // an opponent's chip (a tab; with one opponent their header is the chip), or yours
    const tab = t.closest?.('.tw-otab[data-name]');
    const head = !tab && t.closest?.('.tw-opp-head');
    const me = !tab && !head && t.closest?.('.tw-me-chip');
    if (head && t.closest('button, .tw-zone, .tw-card')) return;
    if (me && t.closest('button, .tw-zone, .tw-card, .tw-nextdraw')) return;
    const name = tab ? tab.dataset.name : head ? head.closest('.tw-opp')?.dataset.name : me ? ctx.me : null;
    if (name == null) return;
    ev.stopImmediatePropagation(); ev.preventDefault();
    if (Date.now() - lpDone < 800) return;   // the long press already acted
    chipTap(name, false);
  }, { capture: true, signal });

  // a dialog's prompt is two lines on a phone: a tap shows all of it (and folds it again)
  root.addEventListener('click', ev => { if (on() && root.classList.contains('tw-touch')) { const t = ev.target.closest?.('.tw-dlg-ptext'); if (t) t.classList.toggle('tw-unclamp'); } }, { signal });

  // ------------------------------------------------------------------ the action corner's "..." (Hold, End turn, ...)
  const more = document.createElement('button');
  more.className = 'tw-btn tw-p2-more';
  more.innerHTML = DOTS;
  more.title = 'More: Hold, Pass until my turn, Resolve all, Undo';
  more.setAttribute('aria-label', 'More actions');
  more.setAttribute('aria-haspopup', 'menu');
  const acts = $('.tw-actions'), row = $('.tw-btnrow');
  const closeMenu = () => { acts.classList.remove('tw-p2-menu'); more.setAttribute('aria-expanded', 'false'); };
  more.addEventListener('click', ev => { ev.stopPropagation(); const open = !acts.classList.contains('tw-p2-menu'); acts.classList.toggle('tw-p2-menu', open); more.setAttribute('aria-expanded', String(open)); undoWhy(); }, { signal });
  // a choice in the menu closes it (after the button's own click ran)
  acts.addEventListener('click', ev => { if (ev.target.closest?.('.tw-hold, .tw-endturn, .tw-resolveall, .tw-undo')) setTimeout(closeMenu, 0); }, { signal });
  root.addEventListener('pointerdown', ev => { if (acts.classList.contains('tw-p2-menu') && !ev.target.closest?.('.tw-hold, .tw-endturn, .tw-resolveall, .tw-undo, .tw-p2-more')) closeMenu(); }, { capture: true, signal });
  // R29 (m7): a disabled Undo says why on the button itself (its tooltip never shows on a finger)
  function undoWhy() {
    const u = acts.querySelector(':scope > .tw-undo'); if (!u) return;
    let w = u.querySelector('.tw-p2-why');
    const why = u.disabled ? String(u.title || '').replace(/^[^:]*:\s*/, '').replace(/\s*\((?:Z|Ctrl\+Z)\)\s*$/i, '') : '';
    if (!why) { w?.remove(); return; }
    if (!w) { w = document.createElement('small'); w.className = 'tw-p2-why'; u.append(w); }
    if (w.textContent !== why) w.textContent = why;
  }
  // Hold armed: a lit ring on "..." (the Hold button itself is in the menu)
  { const hold = $('.tw-hold'); if (hold) { const mo = new MutationObserver(() => more.classList.toggle('tw-on', hold.getAttribute('aria-pressed') === 'true')); mo.observe(hold, { attributes: true, attributeFilter: ['aria-pressed', 'class'] }); signal.addEventListener('abort', () => mo.disconnect()); } }
  function placeMore() { if (on()) { if (more.parentNode !== row) row.prepend(more); } else if (more.parentNode) { more.remove(); closeMenu(); } }
  // R29 (M8): ONE meaning for "End turn" on a phone: the main button ends this turn; the menu's item passes until your next one
  function endTurnLabel() {
    const et = $('.tw-endturn'); if (!et) return;
    if (on()) { if (et.dataset.p2txt == null) { et.dataset.p2txt = et.textContent; et.textContent = 'Pass until my turn'; } }
    else if (et.dataset.p2txt != null) { et.textContent = et.dataset.p2txt; delete et.dataset.p2txt; }
  }

  // ------------------------------------------------------------------ land stacks (table.js sizeField asks)
  const openLands = new Set();     // fields whose lands the player opened (a tap); key: the field element
  const folds = new Map();         // field -> its "Fold" button (R29 M12: touch snapped a tap on the row's free space to a card)
  /** Should this land row be one stack? Sets its classes and count; false = lay the lands out as usual. */
  function landStack(field, land, paying) {
    // a pile of identical lands counts as its members (R29 m8: a lone pile of 29 is "Lands 29", not "x29")
    let total = 0, untapped = 0;
    for (const k of land.children) {
      const id = Number(k.dataset.cid), m = Number.isFinite(id) ? 1 + ctx.pileMembers(id).length : 1;
      total += m;
      if (!k.classList.contains('tw-tapped')) untapped += m;
    }
    const many = on() && total > 1;
    // fb-0121: "Show each of my lands on its own" keeps your own row open, as while you pay
    const apart = ctx.settings.landsApart && !field.classList.contains('tw-oppfield');
    const stack = many && !apart && !openLands.has(field) && !landsNeeded(land, paying);
    land.classList.toggle('tw-p2-lstack', stack);
    land.classList.toggle('tw-p2-lopen', many && !stack);
    if (many) {
      // R29 (m7 / p7): the label stays inside its card; "N untapped" only on your own stack (an opponent's said it all game)
      const mine = !field.classList.contains('tw-oppfield');
      // (two or three short lines: they fit a narrow card; the card's width is not known yet at this point)
      // R30b (m3): "6/7 / ready" (your own, some tapped) or "7 / lands", short lines that fit a narrow card (was "Lands / 7 / 6 up")
      const n = mine && untapped < total ? `${untapped}/${total}` : `${total}`, open = mine && untapped < total ? '\nready' : '\nlands';
      if (land.dataset.n !== n) land.dataset.n = n;
      if (land.dataset.open !== open) land.dataset.open = open;
      const tt = mine && untapped < total ? `${untapped}/${total}` : String(total);
      if (land.dataset.t !== tt) land.dataset.t = tt;   // R30b: what a very narrow pile shows
    } else if (land.dataset.n) { delete land.dataset.n; delete land.dataset.open; }
    return stack;
  }
  function landsNeeded(land, paying) {
    const d = ctx.decision;
    if (paying) return true;
    if (!d) return false;
    const ids = new Set();
    for (const k of land.children) { const id = Number(k.dataset.cid); if (Number.isFinite(id)) { ids.add(id); for (const m of ctx.pileMembers(id)) ids.add(m); } }
    if (d.kind === 'priority') return ctx.decide.handMana(d) && (d.options || []).some(o => (o.mana || o.kindOf === 'mana') && o.card && ids.has(o.card.id));
    return (d.options || []).some(o => o.card && ids.has(o.card.id)) || (d.options || []).some(o => o.attacker && ids.has(o.attacker.id));
  }
  // a tap on a stacked row opens it; its "Fold" button (or a tap on the open row's free space) folds it again
  root.addEventListener('click', ev => {
    if (!on()) return;
    const land = ev.target.closest?.('.tw-r-land');
    if (!land) return;
    const field = land.closest('.tw-field');
    if (land.classList.contains('tw-p2-lstack')) {
      ev.stopImmediatePropagation(); ev.preventDefault();   // (R29 m6: never also "can't be targeted")
      openLands.add(field); ctx.refit?.(); requestAnimationFrame(() => requestAnimationFrame(placeFolds));
    } else if (land.classList.contains('tw-p2-lopen') && ev.target === land && openLands.has(field)) {
      ev.stopPropagation();
      openLands.delete(field); ctx.refit?.(); placeFolds();
    }
  }, { capture: true, signal });
  // touch.js lifts on pointerup / click: a press on a stacked row never lifts a land (the click above opens the row)
  root.addEventListener('pointerdown', ev => { if (on() && ev.target.closest?.('.tw-r-land.tw-p2-lstack')) ev.stopPropagation(); }, { capture: true, signal });
  function placeFolds() {
    for (const [field, b] of folds) if (!openLands.has(field) || !field.isConnected || !on()) { b.remove(); folds.delete(field); }
    if (!on()) return;
    const R = root.getBoundingClientRect();
    for (const field of openLands) {
      const land = field.querySelector('.tw-r-land.tw-p2-lopen');
      const r = land && land.offsetWidth ? land.getBoundingClientRect() : null;
      let b = folds.get(field);
      if (!r || !field.isConnected || field.closest('[hidden]')) { if (b) b.hidden = true; continue; }
      if (!b) {
        b = document.createElement('button');
        b.type = 'button'; b.className = 'tw-btn tw-p2-lfold'; b.innerHTML = `${FOLD}<span>Fold</span>`; b.title = 'Fold the lands into one stack again';
        b.addEventListener('click', ev => { ev.stopPropagation(); openLands.delete(field); ctx.refit?.(); placeFolds(); }, { signal });
        root.append(b); folds.set(field, b);
      }
      b.hidden = false;
      // R30b (m4): right of the row when there is room, else just above its right end (it covered the last land)
      const room = r.right - R.left + 6 + 80 <= R.width;
      const x = Math.round(room ? r.right - R.left + 6 : Math.max(0, r.right - R.left - 80)) + 'px';
      const y = Math.round(room ? Math.max(0, r.top - R.top + Math.max(2, (r.height - 36) / 2)) : (r.top - R.top >= 42 ? r.top - R.top - 40 : r.bottom - R.top + 4)) + 'px';
      if (b.style.left !== x) b.style.left = x;
      if (b.style.top !== y) b.style.top = y;
    }
  }
  // a new turn folds the rows the player opened
  let turnSeen = null;

  // ------------------------------------------------------------------ the stack pill
  const stack = $('.tw-stack');
  let stackAuto = false, stackSeq;   // opened by itself (a stack-target question) / the question it was opened by hand in
  const sclose = document.createElement('button');
  sclose.type = 'button'; sclose.className = 'tw-btn tw-p2-sclose'; sclose.innerHTML = `${CLOSE}<span>Close</span>`; sclose.title = 'Close the stack list';
  sclose.hidden = true;
  sclose.addEventListener('click', ev => { ev.stopPropagation(); foldStack(); }, { signal });
  stack.append(sclose);
  function foldStack() { stack.classList.remove('tw-p2-sopen'); sclose.hidden = true; stackAuto = false; ctx.arrows?.follow?.(300); }
  root.addEventListener('click', ev => {
    if (!on()) return;
    const st = ev.target.closest?.('.tw-stack');
    if (!st) return;
    const open = st.classList.contains('tw-p2-sopen');
    if (!open) { if (ev.target.closest('button')) return; ev.stopPropagation(); ev.preventDefault(); st.classList.add('tw-p2-sopen'); sclose.hidden = false; stackAuto = false; stackSeq = ctx.decision?.seq ?? null; ctx.arrows?.follow?.(300); return; }
    if (ev.target.closest('h4')) { ev.stopPropagation(); foldStack(); }
  }, { capture: true, signal });
  function stackPill() {
    const s = ctx.state;
    const items = s?.stack || [];
    const casting = stack.querySelector('.tw-casting');
    const top = items[0];
    const h4 = stack.querySelector('h4');
    const who = n => n === ctx.me ? 'you' : n;
    const txt = casting ? `Casting ${casting.querySelector('.tw-sitem-txt p')?.textContent || ''}` : top ? `${top.source?.name || top.name || 'Spell'} · ${who(top.controller)}` : '';
    if (h4 && h4.dataset.top !== txt) h4.dataset.top = txt;
    // a question that needs a stack item opens the list; it folds again once answered (if it opened by itself). One
    // opened by hand folds when the question changes (R29 M2: it stayed open over the boards for the rest of the game)
    const need = !!stack.querySelector('.tw-sitem.tw-stack-target');
    const open = stack.classList.contains('tw-p2-sopen');
    if (need && !open) { stack.classList.add('tw-p2-sopen'); stackAuto = true; }
    else if (!need && stackAuto) foldStack();
    else if (open && !need && (ctx.decision?.seq ?? null) !== stackSeq) foldStack();
    if (!items.length && !casting && stack.classList.contains('tw-p2-sopen')) foldStack();
    sclose.hidden = !stack.classList.contains('tw-p2-sopen');
  }

  // ------------------------------------------------------------------ after every render
  function classes() {
    placeMore(); endTurnLabel();   // (the button row is the table's own: put "..." back should it ever be rebuilt)
    const d = ctx.decision;
    const dynN = acts.querySelector('.tw-dyn')?.children.length || 0;
    const opt = !!acts.querySelector('.tw-optrow')?.children.length;
    const chips = !!acts.querySelector('.tw-chips')?.children.length;
    const out = !!(ctx.isOut && ctx.isOut());
    // the banner: a question that is not a plain "you may play" stop, an offer (loop, hold-up), choices, or a notice
    // "Waiting…" / "X is thinking…" (also between your answer and the next question): no banner, no main button; the
    // thinking dot is on the opponent's chip. A stalled game ("Still waiting", Reconnect) or a loop running does show.
    const idleP = !d && !acts.querySelector('.tw-prompt.tw-loop-run, .tw-prompt.tw-out-prompt, .tw-prompt.tw-bad-prompt') && !dynN
      || (!!acts.querySelector('.tw-prompt.tw-idle:not(.tw-loop-run):not(.tw-out-prompt)') && !dynN);   // R29 (m3): no "Waiting…" banner
    const ask = !idleP && (!!d && (d.kind !== 'priority' || opt || chips) || out || dynN > 0 || !!acts.querySelector('.tw-prompt.tw-loop-run'));
    if (root.classList.contains('tw-p2-ask') !== ask) requestAnimationFrame(() => ctx.refit?.());   // R30 (M3): the hand's room changes with the banner
    root.classList.toggle('tw-p2-ask', ask);
    root.classList.toggle('tw-p2-idle', (!d || idleP) && !out);
    root.classList.toggle('tw-p2-dyn', dynN > 0);
    root.classList.toggle('tw-p2-dynmany', dynN > 2);
    more.classList.toggle('tw-on', $('.tw-hold')?.getAttribute('aria-pressed') === 'true' || $('.tw-endturn')?.getAttribute('aria-pressed') === 'true');   // R30 (p5 / M12)
    const s = ctx.state;
    if (s && turnSeen !== s.turn) { if (turnSeen != null && openLands.size) { openLands.clear(); queueMicrotask(() => ctx.refit?.()); } turnSeen = s.turn; }
    // R29: every player the question lets you pick has a lit chip (yours too); one tap on it picks them
    const picked = new Set(ctx.pickedTargets?.() || []);   // (multi-target spells: a chip already chosen shows a check)
    const lightUp = (e, n) => { if (!e) return; e.classList.toggle('tw-p2-tgt', playerPickable(n)); e.classList.toggle('tw-p2-picked', picked.has(n)); };
    for (const t of root.querySelectorAll('.tw-otabs-list > .tw-otab[data-name]')) lightUp(t, t.dataset.name);
    for (const h of root.querySelectorAll('.tw-opps > .tw-opp > .tw-opp-head')) lightUp(h, h.parentElement.dataset.name);
    lightUp($('.tw-me .tw-me-chip'), ctx.me);
    stack.classList.remove('tw-stack-open', 'tw-stack-min');   // the R23 bar / chip states: the pill replaces them
    stackPill();
    if (sheetFor != null) { if (!ctx.player(sheetFor) || (sheetFor !== ctx.me && !root.querySelector(`.tw-opp[data-name="${esc(sheetFor)}"]:not([hidden])`))) closeSheet(); else fillBar(sheetFor); }
    if (acts.classList.contains('tw-p2-menu')) undoWhy();
    measureTop();
    placeFolds();
  }
  // the chips' place in the top strip: after the step pill; the announcement line takes the room after the chips
  function measureTop() {
    if (!on()) return;
    const top = $('.tw-top'), rail = $('.tw-rail'), list = $('.tw-otabs-list'), strip = $('.tw-opptabs'), stage = $('.tw-stage');
    if (!top || !stage) return;
    const head = root.querySelector('.tw-opps > .tw-opp:not([hidden]) > .tw-opp-head');
    root.classList.toggle('tw-p2-solo', !!head && (!strip || strip.hidden));
    const sr = stage.getBoundingClientRect(), rr = root.getBoundingClientRect();
    const land = root.classList.contains('tw-m-land');
    // on its side the chips follow the step pill in the one strip; upright they have their own row (phone.css 10)
    const vis = e => e && e.offsetWidth && !e.hidden;
    const ends = [$('.tw-turn'), rail?.querySelector('li.tw-now'), $('.tw-sbx-chip')].filter(vis).map(e => e.getBoundingClientRect().right);
    const l = land && ends.length ? Math.round(Math.max(...ends) - sr.left + 8) : 0;
    const y = Math.round(top.getBoundingClientRect().top - sr.top);
    const w = strip && !strip.hidden && list ? Math.ceil(Math.min(list.scrollWidth, list.getBoundingClientRect().width)) : head ? Math.ceil(head.getBoundingClientRect().width) : 0;   // as shown (a long row scrolls inside its room)
    const set = (k, v) => { if (root.style.getPropertyValue(k) !== v) root.style.setProperty(k, v); };
    set('--p2-chips-l', l + 'px');
    set('--p2-chips-w', (land ? w : 0) + 'px');   // upright the chips have their own row: the announcement starts after the step
    set('--p2-top-y', y + 'px');
    // the fixed chip of a lone opponent and the stack pill are placed from the table's own edge
    set('--p2-stage-x', Math.round(sr.left - rr.left) + 'px');
    set('--p2-stage-y', Math.round(sr.top - rr.top) + 'px');
    set('--p2-act-w', Math.ceil(row.getBoundingClientRect().width || 150) + 'px');
    // upright: how far your chip and commander reach (the corner's buttons stay right of them, R29 M11)
    const meR = [$('.tw-me .tw-me-chip'), $('.tw-me .tw-me-cmd')].filter(vis).map(e => e.getBoundingClientRect().right);
    set('--p2-me-w', Math.ceil(meR.length ? Math.max(...meR) - rr.left : 130) + 'px');
    // R30 (M11): upright, while you are asked, your board ends above the question (it sat on your land stack)
    if (!land) {
      const a = acts.getBoundingClientRect(), mid = $('.tw-mid')?.getBoundingClientRect();
      const need = root.classList.contains('tw-p2-ask') && mid ? Math.max(0, Math.ceil(mid.bottom - a.top + 4)) : 0;
      const cur = parseFloat(root.style.getPropertyValue('--p2-ask-h')) || 0;
      // (the board's box stays the same: its padding is what keeps its cards above the question)
      if (Math.abs(need - cur) > 2) { set('--p2-ask-h', need + 'px'); requestAnimationFrame(() => ctx.refit?.()); }
    } else {
      if (root.style.getPropertyValue('--p2-ask-h')) root.style.removeProperty('--p2-ask-h');
      // R30 (M4): on its side, when the corner's question rises above the hand row (attack choices, a hold-up warning),
      // your board keeps clear of it (the land stack's label sat under the banner)
      const a = acts.getBoundingClientRect(), mid = $('.tw-mid')?.getBoundingClientRect();
      const over = root.classList.contains('tw-p2-ask') && mid && mid.bottom - a.top > 10 ? Math.ceil(a.width + 8) : 0;
      const cur = parseFloat(root.style.getPropertyValue('--p2-corner-over')) || 0;
      if (Math.abs(over - cur) > 2) { set('--p2-corner-over', over + 'px'); requestAnimationFrame(() => ctx.refit?.()); }
    }
    // R29 (M2 / M7): the stack pill goes in the strip, in the announcement's room (it says the same), when it fits there;
    // else it hangs under the strip, clear of Pause and More
    const btns = $('.tw-topbtns')?.getBoundingClientRect();
    const leftEnd = (land ? sr.left + l + w : Math.max(sr.left, ...ends)) + 10;
    const free = btns && btns.width ? Math.floor(btns.left - leftEnd - 12) : 0;
    // R30b (M9): with less room (740 px wide) it still goes in the strip, folded to its card and count ("STACK 3"), rather
    // than hanging over the top right of the opponent's board
    const mini = free >= 50 && free < 130;
    const inStrip = free >= 130 || mini;
    root.classList.toggle('tw-p2-pillstrip', inStrip);
    root.classList.toggle('tw-p2-pillmini', mini);
    if (inStrip) { set('--p2-pill-r', Math.round(rr.right - btns.left + 12) + 'px'); set('--p2-pill-w', Math.min(free, 300) + 'px'); }
  }
  { const ro = new ResizeObserver(() => { measureTop(); placeFolds(); }); ro.observe(root); signal.addEventListener('abort', () => ro.disconnect()); }
  // R30b (M2): also when the corner or the bottom row changes size (an empty hand: the corner drops to the bottom), so the
  // board's room above the question follows
  { let raf = 0; const ro = new ResizeObserver(() => { if (on() && !raf) raf = requestAnimationFrame(() => { raf = 0; measureTop(); }); });
    for (const e of [acts, $('.tw-bottom'), $('.tw-top'), $('.tw-turn'), $('.tw-rail'), $('.tw-pausedchip'), $('.tw-otabs-list')]) if (e) ro.observe(e); /* R31 (M4): the strip's parts too */ signal.addEventListener('abort', () => { ro.disconnect(); cancelAnimationFrame(raf); }); }
  // R29 (m3): decide.js re-renders the corner from inside itself too (after an answer: "Waiting…"), without the table's
  // render hook: the banner / idle classes follow the corner's own changes as well
  { let raf = 0; const mo = new MutationObserver(() => { if (!raf && on()) raf = requestAnimationFrame(() => { raf = 0; classes(); }); });
    mo.observe(acts, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'disabled'] }); signal.addEventListener('abort', () => { mo.disconnect(); cancelAnimationFrame(raf); }); }
  root.addEventListener('scroll', () => { if (folds.size) placeFolds(); }, { capture: true, passive: true, signal });
  // R30 (B3): Pause / Play changes the strip (the step comes back beside the paused pill): the chips are placed again
  { let was = root.classList.contains('tw-paused'), raf = 0;
    const mo = new MutationObserver(() => { const now = root.classList.contains('tw-paused'); if (now !== was && on()) { was = now; cancelAnimationFrame(raf); raf = requestAnimationFrame(() => { measureTop(); requestAnimationFrame(measureTop); }); } });
    mo.observe(root, { attributes: true, attributeFilter: ['class'] }); signal.addEventListener('abort', () => mo.disconnect()); }
  // R30b: the strip's feed line never ends in "...": a long line steps its type down (11.5, 11 px) until its three
  // lines hold it all; a line that still does not fit beside the chips is not shown (the log keeps every line)
  { const tk = $('.tw-ticker');
    const fit = () => { const t = tk?.querySelector('.tw-tk-in'); if (!t) return;
      t.style.removeProperty('font-size'); tk.classList.remove('tw-tk-nofit');
      if (!on() || tk.hidden) return;
      let ok = false;
      for (const px of [11.5, 11]) { t.style.setProperty('font-size', px + 'px', 'important'); if (t.scrollHeight <= t.clientHeight + 1 && t.scrollWidth <= t.clientWidth + 1) { ok = true; break; } }
      tk.classList.toggle('tw-tk-nofit', !ok); };
    if (tk) { let raf = 0; const go = () => { cancelAnimationFrame(raf); raf = requestAnimationFrame(fit); };
      const mo = new MutationObserver(go); mo.observe(tk, { childList: true, attributes: true, attributeFilter: ['hidden'] });
      const ro = new ResizeObserver(go); ro.observe(tk); go();
      signal.addEventListener('abort', () => { mo.disconnect(); ro.disconnect(); cancelAnimationFrame(raf); }); } }

  // R31 (6): no desktop words in labels on the phone: every aria-label and title on the table goes through ctx.touchText
  // ("click" -> "tap", keyboard hints dropped), also those set later
  { const fix = e => { for (const k of ['aria-label', 'title']) { const v = e.getAttribute?.(k); if (v) { const t = ctx.touchText?.(v); if (t && t !== v) e.setAttribute(k, t); } } };
    const scan = n => { if (n.nodeType !== 1) return; fix(n); for (const x of n.querySelectorAll('[aria-label], [title]')) fix(x); };
    const mo = new MutationObserver(ms => { if (!on()) return; for (const m of ms) { if (m.type === 'attributes') fix(m.target); else for (const n of m.addedNodes) scan(n); } });
    mo.observe(root, { subtree: true, childList: true, attributes: true, attributeFilter: ['aria-label', 'title'] });
    signal.addEventListener('abort', () => mo.disconnect());
    ctx.p2ScanLabels = () => { if (on()) scan(root); }; }
  /** table.js mobileMode: the phone classes changed (or the table mounted). */
  function sync() {
    const want = root.classList.contains('tw-m') && wanted();
    if (want !== on()) { root.classList.toggle('tw-p2', want); if (!want) { closeSheet(); stack.classList.remove('tw-p2-sopen'); sclose.hidden = true; } }
    placeMore(); endTurnLabel();
    if (want) ctx.p2ScanLabels?.();   // R31 (6)
    if (!want) { for (const l of root.querySelectorAll('.tw-r-land')) { l.classList.remove('tw-p2-lstack', 'tw-p2-lopen'); delete l.dataset.n; delete l.dataset.open; } placeFolds(); }
  }

  return { sync, landStack, after: () => { if (on()) classes(); }, closeSheet, placeFolds, get active() { return on(); } };
}

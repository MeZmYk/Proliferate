// R10 goldfish: the Practice (goldfish) table's sandbox tools and session summary. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Shown ONLY when the server marks the game as practice (state.practice, SandboxSupport.java); a normal game never
// builds any of this. Every tool is a {"type":"sandbox","op":...} message, applied by the server on Forge's game thread
// while you have priority (docs/PROTOCOL.md "Practice (goldfish) and sandbox tools"); the server logs it as "[Sandbox] ...".

import { el, esc, reasonText, appDialogOpen } from './util.js';

const SVG = p => `<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true">${p}</svg>`;
// original line icons in the table's style
const IC = {
  flask: SVG('<path d="M9 3h6M10 3v6l-5 9a2 2 0 0 0 1.8 3h10.4a2 2 0 0 0 1.8-3l-5-9V3"/><path d="M7.5 15h9"/>'),
  close: SVG('<path d="M6 6l12 12M18 6L6 18"/>'),
  chart: SVG('<path d="M4 20h16"/><path d="M7 16v-5M12 16V7M17 16v-8"/>'),
  target: SVG('<circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="4"/><circle cx="12" cy="12" r=".6"/>'),
};
const ZONES = [['hand', 'Hand'], ['battlefield', 'Battlefield'], ['graveyard', 'Graveyard'], ['exile', 'Exile'], ['library', 'Library (top)']];
const COLORS = [['W', 'White'], ['U', 'Blue'], ['B', 'Black'], ['R', 'Red'], ['G', 'Green'], ['C', 'Colourless']];   // R14 final: British spelling, as across the app

export function createSandbox(ctx, { signal, recap } = {}) {
  const root = ctx.root;
  const $ = s => root.querySelector(s);
  let info = null;          // the newest state.practice
  let built = false, busy = false, busyT = 0, resetArmed = 0, lastDecision = null, lastSession = null;
  let btn, chip, drawer, modal;

  // the stylesheet, once per document (like table.css)
  const cssHref = new URL('./sandbox.css', import.meta.url).href;
  if (![...document.querySelectorAll('link[data-tw-sandbox]')].some(l => l.href === cssHref)) {
    document.head.append(Object.assign(document.createElement('link'), { rel: 'stylesheet', href: cssHref }));
    document.head.lastChild.setAttribute('data-tw-sandbox', '');
  }

  const priorityOpen = () => !!(ctx.decision && ctx.decision.kind === 'priority' && !ctx.gameIsOver && !(ctx.isOut && ctx.isOut()));
  const dummy = () => info?.dummy || 'Dummy';
  // R15 live-modes: these are YOUR turns; "Turn 7" stood next to the game's "Turn 13" in the top bar
  // 2026-12-18 (QA F16): "Your 4th turn" (your own turn count), so it does not read against the top bar's game "Turn 9"
  const ordinal = n => n + (n % 100 >= 11 && n % 100 <= 13 ? 'th' : ['th', 'st', 'nd', 'rd'][n % 10] || 'th');
  const turnText = p => `Your ${ordinal(p.turn || 0)} turn · ${p.damageTotal || 0} damage to the dummy`;

  function build() {
    btn = el('button', 'tw-ibtn tw-b-sandbox', `${IC.flask}<span>Practice</span>`);
    btn.title = 'Practice tools: add cards, draw, set life, untap, mana, extra turns, reset (P)';
    btn.setAttribute('aria-label', 'Practice tools');
    const bar = $('.tw-topbtns');
    // R29 (M9): on a phone the Log button lives in the More menu (table.js foldTop), not in this bar: inserting before
    // it threw (a blank practice table); Practice then goes into More too
    const lg = bar.querySelector(':scope > .tw-b-log');
    bar.insertBefore(btn, lg || bar.firstChild);
    ctx.refold?.();
    btn.onclick = () => toggle();
    chip = el('button', 'tw-sbx-chip');
    chip.title = 'Practice session: your turns and the damage dealt to the dummy. Click for the summary.';
    $('.tw-turn').after(chip);
    chip.onclick = () => showSummary();
    drawer = el('aside', 'tw-drawer tw-sandbox');
    drawer.hidden = true;
    drawer.setAttribute('aria-label', 'Practice tools');
    root.append(drawer);
    modal = el('div', 'tw-sbx-modal');
    modal.hidden = true;
    root.append(modal);
    modal.addEventListener('click', e => { if (e.target === modal || e.target.closest('[data-sum-close]')) modal.hidden = true; });
    renderDrawer();
    // the log, the settings or the "?" help drawer opening closes this one (they share the right edge). R15 final-table
    // (acceptance F8): the help drawer opened underneath this one
    const mo = new MutationObserver(() => { if (!drawer.hidden && (!$('.tw-log').hidden || !$('.tw-settings').hidden || $('.tw-help')?.hidden === false)) drawer.hidden = true; syncBtn(); });
    for (const d of root.querySelectorAll('.tw-log, .tw-settings, .tw-help')) mo.observe(d, { attributes: true, attributeFilter: ['hidden'] });
    signal?.addEventListener('abort', () => mo.disconnect());
    // the open question changes without a state (a decision's state lands before ctx.decision is set): follow it
    const iv = setInterval(() => { if (ctx.decision !== lastDecision) { lastDecision = ctx.decision; if (busy && ctx.decision) setBusy(false); syncEnabled(); } }, 250);
    signal?.addEventListener('abort', () => clearInterval(iv));
    root.addEventListener('keydown', e => {
      if (e.key === 'Escape' && !modal.hidden) { modal.hidden = true; e.stopPropagation(); return; }
      if (e.key === 'Escape' && !drawer.hidden && !ctx.windowOpen?.() && drawer.contains(e.target) && e.target.tagName !== 'INPUT') { drawer.hidden = true; syncBtn(); e.stopPropagation(); }
    }, { capture: true, signal });
    addEventListener('keydown', e => {   // P opens the tools (only at a practice table; never while typing)
      if (!root.isConnected || appDialogOpen() || e.ctrlKey || e.metaKey || e.altKey || /^(INPUT|TEXTAREA|SELECT)$/.test(e.target?.tagName || '')) return;
      if ((e.key === 'p' || e.key === 'P') && (!drawer.hidden || !ctx.windowOpen?.())) { e.preventDefault(); toggle(); }
    }, { signal });
    built = true;   // R29 (M9): only once it all stands (a throw above used to leave a half-built tool that threw on every state)
  }

  function toggle(force) {
    if (!built) return;
    drawer.hidden = force != null ? !force : !drawer.hidden;
    if (!drawer.hidden) { $('.tw-log').hidden = true; $('.tw-settings').hidden = true; const h = $('.tw-help'); if (h) h.hidden = true; renderDrawer(); if (!ctx.phone?.active) setTimeout(() => drawer.querySelector('[data-name]')?.focus(), 30); }   // R31 (minor 12): not on a phone (its keyboard would cover the screen)   // R15 final-table: the help drawer too
    syncBtn();
  }
  function syncBtn() { if (btn) btn.setAttribute('aria-pressed', String(!drawer.hidden)); }

  // ---------------------------------------------------------------- the drawer
  function renderDrawer() {
    if (!drawer) return;
    const players = [['You', 'You'], [dummy(), dummy()]];
    const who = (id) => `<select data-${id} aria-label="Whose">${players.map(([v, l]) => `<option value="${esc(v)}">${esc(l)}</option>`).join('')}</select>`;
    drawer.innerHTML = `<header><h3>${IC.flask} Practice tools</h3><button class="tw-x" title="Close (P or Esc)" aria-label="Close the practice tools">${IC.close}</button></header>
      <div class="tw-drawer-body tw-sbx-body">
        <div class="tw-sbx-status" aria-live="polite"></div>
        <p class="tw-sbx-wait tw-dim" hidden>The tools work when you have priority (your main phase, or press Hold).</p>
        <h4>Add a card</h4>
        <div class="tw-sbx-add">
          <div class="tw-sbx-ac"><input type="text" data-name placeholder="Card name…" autocomplete="off" spellcheck="false" aria-label="Card name" aria-autocomplete="list" aria-controls="twSbxList"><ul class="tw-sbx-list" id="twSbxList" role="listbox" hidden></ul></div>
          <div class="tw-sbx-row"><select data-zone aria-label="Zone">${ZONES.map(([v, l]) => `<option value="${v}">${l}</option>`).join('')}</select>${who('cardwho')}
            <input type="number" data-count min="1" max="20" value="1" aria-label="How many" title="How many copies"><button class="tw-btn tw-sbx-go" data-act="addCard">Add</button></div>
        </div>
        <h4>Cards and turns</h4>
        <div class="tw-sbx-row"><button class="tw-btn" data-act="draw">Draw</button><input type="number" data-draw min="1" max="30" value="1" aria-label="Cards to draw">
          <button class="tw-btn" data-act="mulligan" title="Shuffle your hand into your library and draw this many">Mulligan to</button><input type="number" data-mull min="0" max="15" value="6" aria-label="Mulligan to how many cards"></div>
        <div class="tw-sbx-row"><button class="tw-btn" data-act="untapAll" title="Untap every permanent you control">Untap all</button>
          <button class="tw-btn" data-act="extraTurn" title="Take another turn after this one">Extra turn</button>
          <button class="tw-btn" data-act="skipDummyTurn" title="The dummy's next turn is skipped (with one dummy this is the same as an extra turn for you)">Skip dummy's turn</button></div>
        <div class="tw-sbx-row"><label class="tw-check"><input type="checkbox" data-peek ${info?.peek ? 'checked' : ''}><span>Top card of my library face up<small>Only you see it</small></span></label></div>
        <div class="tw-sbx-top"></div>
        <h4>Mana</h4>
        <div class="tw-sbx-row tw-sbx-mana">${COLORS.map(([c, n]) => `<button class="tw-sbx-pip tw-sbx-${c}" data-mana="${c}" title="Add ${n} mana to your pool">${c}</button>`).join('')}
          <input type="number" data-amount min="1" max="20" value="1" aria-label="How much mana"></div>
        <h4>Life</h4>
        <div class="tw-sbx-row">${who('lifewho')}<input type="number" data-life min="0" max="9999" value="${esc(String(SANE(ctx.player(ctx.me)?.life, 40)))}" aria-label="Life total"><button class="tw-btn" data-act="setLife">Set life</button></div>
        <h4>Session</h4>
        <div class="tw-sbx-row"><button class="tw-btn" data-sum>${IC.chart} Summary</button><button class="tw-btn tw-sbx-reset" data-act="reset" title="Start again: the same deck, shuffled again (this session's numbers start over)">Reset game</button></div>
        <p class="tw-dim tw-sbx-note">Every tool shows in the Log as “[Sandbox] …”. Practice games never count in your win–loss records.</p>
      </div>`;
    drawer.querySelector('.tw-x').onclick = () => toggle(false);
    drawer.querySelector('[data-sum]').onclick = () => showSummary();
    drawer.querySelector('[data-peek]').onchange = e => act('peek', { on: e.target.checked });
    drawer.querySelectorAll('[data-mana]').forEach(b => b.onclick = () => act('addMana', { color: b.dataset.mana, amount: num('[data-amount]', 1) }));
    drawer.querySelector('[data-lifewho]').onchange = e => { const p = ctx.player(e.target.value === 'You' ? ctx.me : e.target.value); if (p) drawer.querySelector('[data-life]').value = p.life; };
    drawer.querySelectorAll('[data-act]').forEach(b => b.onclick = () => {
      const op = b.dataset.act;
      if (op === 'addCard') return addCard();
      if (op === 'draw') return act('draw', { count: num('[data-draw]', 1) });
      if (op === 'mulligan') return act('mulligan', { count: num('[data-mull]', 6) });
      if (op === 'setLife') return act('setLife', { player: drawer.querySelector('[data-lifewho]').value, life: num('[data-life]', 0) });
      if (op === 'reset') {
        if (Date.now() - resetArmed > 3000) { resetArmed = Date.now(); b.textContent = 'Click again to reset'; setTimeout(() => { if (b.isConnected) b.textContent = 'Reset game'; }, 3000); return; }
        resetArmed = 0;
        return act('reset');
      }
      act(op);
    });
    wireAutocomplete();
    renderStatus();
    syncEnabled();
  }
  const SANE = (v, d) => (typeof v === 'number' ? v : d);
  const num = (sel, d) => { const v = Number(drawer.querySelector(sel)?.value); return Number.isFinite(v) ? Math.round(v) : d; };

  function renderStatus() {
    if (!drawer || !info) return;
    const st = drawer.querySelector('.tw-sbx-status');
    if (st) st.innerHTML = `<b>${esc(turnText(info))}</b><span class="tw-dim"> · ${info.damageThisTurn || 0} this turn · ${esc(dummy())} at ${SANE(info.dummyLife, '?')}</span>`;
    const top = drawer.querySelector('.tw-sbx-top');
    if (top) {
      top.replaceChildren();
      if (info.peek && info.libraryTop) {
        const c = ctx.cards?.copy ? ctx.cards.copy(info.libraryTop) : el('div', '', esc(info.libraryTop.name));
        c.classList?.add('tw-sbx-topcard');
        ctx.bindInspect?.(c);
        top.append(el('span', 'tw-dim', 'Top of your library:'), c);
      }
    }
    const pk = drawer.querySelector('[data-peek]');
    if (pk && document.activeElement !== pk) pk.checked = !!info.peek;
  }
  function syncEnabled() {
    if (!drawer) return;
    const ok = priorityOpen() && !busy;
    drawer.querySelectorAll('[data-act], [data-mana], [data-peek]').forEach(b => { b.disabled = !ok; });
    const w = drawer.querySelector('.tw-sbx-wait');
    if (w) w.hidden = priorityOpen() || ctx.gameIsOver;
    drawer.classList.toggle('tw-sbx-busy', busy);
  }
  function setBusy(on) {
    busy = on;
    clearTimeout(busyT);
    if (on) busyT = setTimeout(() => setBusy(false), 6000);   // never stuck: the server always answers or asks again
    syncEnabled();
  }

  function act(op, args = {}) {
    if (!priorityOpen()) { ctx.toast('Practice tools work when you have priority', 'bad'); return; }
    if (busy) return;
    setBusy(true);
    ctx.send({ type: 'sandbox', op, ...args });
  }
  function addCard() {
    const name = drawer.querySelector('[data-name]').value.trim();
    if (!name) { drawer.querySelector('[data-name]').focus(); ctx.toast('Type a card name first'); return; }
    act('addCard', { name, zone: drawer.querySelector('[data-zone]').value, player: drawer.querySelector('[data-cardwho]').value, count: num('[data-count]', 1) });
  }

  // ---------------------------------------------------------------- card name autocomplete (GET /api/practice/cards)
  function wireAutocomplete() {
    const input = drawer.querySelector('[data-name]'), list = drawer.querySelector('.tw-sbx-list');
    let seq = 0, t = 0, items = [], active = -1;
    const close = () => { list.hidden = true; active = -1; input.setAttribute('aria-expanded', 'false'); };
    const pick = n => { input.value = n; close(); input.focus(); };
    const draw = () => {
      list.innerHTML = items.map((n, i) => `<li role="option" data-i="${i}" aria-selected="${i === active}" class="${i === active ? 'tw-sbx-on' : ''}">${esc(n)}</li>`).join('');
      list.hidden = !items.length;
      input.setAttribute('aria-expanded', String(!!items.length));
    };
    input.addEventListener('input', () => {
      clearTimeout(t);
      const q = input.value.trim();
      if (q.length < 2) { items = []; close(); return; }
      t = setTimeout(async () => {
        const my = ++seq;
        try {
          const r = await fetch(`/api/practice/cards?q=${encodeURIComponent(q)}&limit=10`, { cache: 'no-store' }).then(x => x.json());
          if (my !== seq || !input.isConnected) return;
          items = (r && r.ok && r.names) || []; active = items.length ? 0 : -1; draw();
        } catch { /* no server list: the server still finds close names when you press Add */ }
      }, 120);
    });
    input.addEventListener('keydown', e => {
      if (e.key === 'ArrowDown' && items.length) { e.preventDefault(); active = (active + 1) % items.length; draw(); }
      else if (e.key === 'ArrowUp' && items.length) { e.preventDefault(); active = (active - 1 + items.length) % items.length; draw(); }
      else if (e.key === 'Enter') { e.preventDefault(); e.stopPropagation(); if (!list.hidden && active >= 0) pick(items[active]); else addCard(); }
      else if (e.key === 'Escape' && !list.hidden) { e.preventDefault(); e.stopPropagation(); close(); }
    });
    list.addEventListener('mousedown', e => { const li = e.target.closest('li'); if (li) { e.preventDefault(); pick(items[Number(li.dataset.i)]); } });
    input.addEventListener('blur', () => setTimeout(close, 150));
  }

  // ---------------------------------------------------------------- summary
  function summaryHtml(p, title = 'Practice summary') {
    if (!p) return '';
    const per = p.perTurn || [];
    const turns = p.turn || per.length;
    const total = p.damageTotal || 0;
    const lands = per.reduce((a, x) => a + (x.lands || 0), 0), mana = per.reduce((a, x) => a + (x.mana || 0), 0);
    const avg = turns ? (total / turns).toFixed(1) : '0';
    return `<div class="tw-sbx-sum">
      <h3>${IC.target} ${esc(title)}</h3>
      <div class="tw-over-stats">
        <div><b>${turns}</b><span>Your turns</span></div>
        <div><b>${total}</b><span>Damage to the dummy</span></div>
        <div><b>${avg}</b><span>Damage per turn</span></div>
        <div title="The turn you first cast your commander"><b>${p.commanderCast ? 'T' + p.commanderCast : '—'}</b><span>Commander cast</span></div>
        <div><b>${lands}</b><span>Lands played</span></div>
        <div title="Mana paid for your spells and abilities (as Forge counts it)"><b>${mana}</b><span>Mana spent</span></div>
      </div>
      ${per.length ? `<div class="tw-rc-box tw-sbx-chart"><div class="tw-rc-head"><b>Damage to the dummy per turn</b><span class="tw-dim">your turns</span></div>${barChart(per)}</div>
      <table class="tw-sbx-table"><thead><tr><th>Turn</th><th>Damage</th><th>Lands</th><th>Mana</th></tr></thead><tbody>${per.map(x => `<tr><td>${x.turn}</td><td>${x.damage}</td><td>${x.lands}</td><td>${x.mana}</td></tr>`).join('')}</tbody></table>` : '<p class="tw-dim">No turns played yet.</p>'}
      ${p.actions ? `<p class="tw-dim tw-sbx-note">${p.actions} sandbox ${p.actions === 1 ? 'tool' : 'tools'} used this game.</p>` : ''}
    </div>`;
  }
  /** One series: thin rounded bars on a shared baseline, a hover title per bar, recessive grid. */
  function barChart(per) {
    const W = 520, H = 150, L = 30, R = 8, T = 10, B = 22;
    const max = Math.max(4, ...per.map(x => x.damage || 0));
    const step = max <= 10 ? 2 : max <= 25 ? 5 : max <= 60 ? 10 : 20;
    const top = Math.ceil(max / step) * step;
    const n = per.length, slot = (W - L - R) / n, bw = Math.max(3, Math.min(26, slot - 2));
    const Y = v => T + (top - v) / top * (H - T - B);
    const grid = [];
    for (let v = 0; v <= top; v += step) grid.push(`<line x1="${L}" x2="${W - R}" y1="${Y(v).toFixed(1)}" y2="${Y(v).toFixed(1)}" class="tw-rc-grid${v === 0 ? ' tw-rc-zero' : ''}"/><text x="${L - 6}" y="${(Y(v) + 3.5).toFixed(1)}" class="tw-rc-ax" text-anchor="end">${v}</text>`);
    const bars = per.map((x, i) => {
      const cx = L + slot * i + slot / 2, y = Y(x.damage || 0), h = Math.max(0, Y(0) - y);
      const r = Math.min(4, bw / 2, h);
      const path = h <= 0 ? '' : `M${(cx - bw / 2).toFixed(1)},${Y(0).toFixed(1)}V${(y + r).toFixed(1)}q0,-${r} ${r},-${r}h${(bw - 2 * r).toFixed(1)}q${r},0 ${r},${r}V${Y(0).toFixed(1)}z`;
      const label = n <= 16 || i % Math.ceil(n / 16) === 0 ? `<text x="${cx.toFixed(1)}" y="${H - 7}" class="tw-rc-ax" text-anchor="middle">${x.turn}</text>` : '';
      return `<g class="tw-sbx-bar"><title>Turn ${x.turn}: ${x.damage} damage · ${x.lands} land${x.lands === 1 ? '' : 's'} · ${x.mana} mana</title><rect x="${(cx - slot / 2).toFixed(1)}" y="${T}" width="${slot.toFixed(1)}" height="${H - T - B}" fill="transparent"/>${path ? `<path d="${path}"/>` : ''}</g>${label}`;
    }).join('');
    return `<svg class="tw-sbx-svg" viewBox="0 0 ${W} ${H}" role="img" aria-label="Damage to the dummy per turn">${grid.join('')}${bars}</svg>`;
  }
  function showSummary() {
    if (!built) return;
    const p = info || lastSession;
    modal.innerHTML = `<div class="tw-over-box tw-sbx-sumbox" role="dialog" aria-label="Practice summary">${summaryHtml(p)}
      ${lastSession && info && lastSession !== info ? `<p class="tw-dim tw-sbx-note">Before the last reset: ${lastSession.turn} turns, ${lastSession.damageTotal} damage.</p>` : ''}
      <div class="tw-over-btns"><button class="tw-btn" data-sum-close>Close</button></div></div>`;
    modal.hidden = false;
    // R31 (minor 11): on a phone the summary opens at its top (focusing Close scrolled it to the bottom)
    if (ctx.phone?.active) { modal.querySelector('.tw-sbx-sumbox')?.scrollTo?.(0, 0); modal.querySelector('[data-sum-close]').focus({ preventScroll: true }); } else modal.querySelector('[data-sum-close]').focus();
  }

  // ---------------------------------------------------------------- hooks from table.js
  /** R15 table-polish (live-modes): why a practice session ended, in one plain line ("Ended on turn 15 (your turn 8): Dummy — 21 commander damage."). */
  function endWhy(m) {
    const out = Array.isArray(m.eliminated) ? m.eliminated : [];
    const e = out.find(x => x && x.player !== ctx.me) || out[0];
    const yours = m.practice && m.practice.turn ? ` (your turn ${m.practice.turn})` : '';
    if (e) {
      const who = e.player === ctx.me ? 'you' : e.player;
      const how = reasonText(e.reason) || e.how || 'out of the game';
      const t = e.turn ?? m.turns;
      return `Ended${t ? ` on turn ${t}${yours}` : ''}: ${who} — ${how}.`;
    }
    if (m.turnCapReached) return `Ended at the turn limit${m.turns ? ` (turn ${m.turns})` : ''}.`;
    if (m.draw) return `Ended in a draw${m.turns ? ` on turn ${m.turns}` : ''}.${m.drawReason ? ' ' + m.drawReason : ''}`;
    return m.turns ? `Ended on turn ${m.turns}${yours}.` : '';
  }
  return {
    /** Esc with the focus on the table: closes the tools like the other side panels (0.3.3, D-143). true = they were open. */
    escape() { if (!built || drawer.hidden) return false; toggle(false); return true; },
    /** Every state the table applies (decisions and updates). */
    state(s) {
      const p = s && s.practice;
      if (!p) return;                 // a normal game: nothing is ever built
      info = p;
      if (!built) build();
      chip.innerHTML = `${IC.target}<span class="tw-sbx-long">${esc(turnText(p))}</span><span class="tw-sbx-short">T${p.turn || 0} · ${p.damageTotal || 0} dmg</span>`;
      chip.title = `Practice: ${p.damageThisTurn || 0} damage this turn, ${p.damageTotal || 0} in total; ${dummy()} at ${SANE(p.dummyLife, '?')} life. Click for the summary.`;
      if (!drawer.hidden) renderStatus();
      syncEnabled();
    },
    /** {"type":"sandbox"} answers. */
    onReply(m) {
      setBusy(false);
      if (m.ok) ctx.toast(`[Sandbox] ${m.text || m.op}`);
      else ctx.toast(m.error || 'That sandbox tool did not work', 'bad');
    },
    /** gameOver: true = a Reset (the table starts the next game at once; no game-over panel). */
    gameOver(m, newGameReset) {
      if (!m || !(m.practiceGame || m.practice)) return false;
      if (m.practice) lastSession = m.practice;
      if (m.practiceReset) {
        newGameReset();
        info = null;
        if (modal) modal.hidden = true;
        ctx.toast(`[Sandbox] Reset · same deck, new shuffle${lastSession ? ` (last session: ${lastSession.turn} turns, ${lastSession.damageTotal} damage)` : ''}`, '', 4200);
        return true;
      }
      // a practice game that really ended (you conceded or lost): retitle the game-over card after it is drawn
      queueMicrotask(() => {
        const h = root.querySelector('.tw-over h2'), p = root.querySelector('.tw-over-box > p.tw-dim');
        if (h) h.textContent = 'Practice over';
        if (p) p.textContent = `${endWhy(m)} Practice games never count in your win–loss records.`;   // R15 table-polish: say why it ended
        const again = root.querySelector('.tw-over-again');
        if (again) again.textContent = 'Practice again';
      });
      return false;
    },
    /** Extra html for the game-over card of a practice game. */
    overHtml(m) { return m && m.practice ? summaryHtml(m.practice, 'This practice session') : ''; },
    /** A new game at the same table (rematch / reset). */
    reset() { info = null; setBusy(false); if (modal) modal.hidden = true; },
    get active() { return built && !!info; },
  };
}

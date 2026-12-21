// mtg-ar /play client. GPL-3.0-or-later.
// A smooth table client for the bridge (docs/PROTOCOL.md). Forge decides every rule; this page only
// shows the game and picks among the options Forge offers. Rendering never blocks the game: every
// message is applied at once, and card moves animate on their own (FLIP) while play continues.

const $ = (s, el = document) => el.querySelector(s);
const el = (tag, cls, html) => { const e = document.createElement(tag); if (cls) e.className = cls; if (html != null) e.innerHTML = html; return e; };
const esc = s => String(s ?? '').replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

// ------------------------------------------------------------------ settings (saved in this browser)
const DEFAULTS = {
  stops: { enabled: true, myStops: ['MAIN1', 'MAIN2'], theirStops: [], stopWhenTargeted: true, stopWhenAttacked: true,
           stopOnMassEffects: true, stopBeforeMyTurn: true, stopOnEveryOpponentSpell: false, endTurnInterrupts: true, aiPaceMs: 600 },
  autoPay: true,          // answer "pay mana" with Forge's auto-payment
  commanderHome: true,    // always send a dying/exiled commander to the command zone
  remembered: {},         // prompt pattern -> answer label
  rememberedOrders: {},   // sorted labels -> ordered labels
};
const settings = Object.assign(structuredClone(DEFAULTS), JSON.parse(localStorage.getItem('play.settings') || '{}'));
settings.stops = Object.assign(structuredClone(DEFAULTS.stops), settings.stops);
const saveSettings = () => localStorage.setItem('play.settings', JSON.stringify(settings));

// ------------------------------------------------------------------ connection
let ws, state = null, prevState = null, decision = null, me = null, seatToken = localStorage.getItem('play.token.' + location.host);
const metrics = { clicks: 0, actions: 0, asked: 0, autoAnswered: 0, autoPassed: 0, started: Date.now() };
let pendingFlags = {};   // one-shot smartStops flags sent with the next reply (hold, endTurn)

function connect() {
  ws = new WebSocket(`ws://${location.host}/`);
  ws.onopen = () => ws.send(JSON.stringify(seatToken ? { type: 'join', token: seatToken } : { type: 'join' }));
  ws.onmessage = e => onMessage(JSON.parse(e.data));
  ws.onclose = () => { toast('Connection lost, reconnecting…'); setTimeout(connect, 1500); };
}

function send(obj) { ws.send(JSON.stringify(obj)); }

/** Answer the open decision. user = a person clicked it (counts in the metrics). */
function reply(body, user = true) {
  if (!decision) return;
  const msg = Object.assign({ seq: decision.seq }, body);
  msg.smartStops = Object.assign({}, settings.stops, pendingFlags);
  pendingFlags = {};
  if (user) metrics.actions++;
  decision = null;
  selection = new Map(); blockAttacker = null;
  closeMenu(); closeModal();
  send(msg);
  renderDecision();
  renderMetrics();
}
const choose = (ids, user) => reply({ choose: Array.isArray(ids) ? ids : [ids] }, user);

function onMessage(m) {
  switch (m.type) {
    case 'welcome':
      seatToken = m.token; me = m.name; localStorage.setItem('play.token.' + location.host, m.token);
      if (m.state) applyState(m.state);
      toast(m.rejoined ? 'Reconnected' : `You are ${m.name}. Waiting for the game…`);
      break;
    case 'update':
      if (m.log) addLog(m.log);
      applyState(m.state, m);
      break;
    case 'decision':
      if (m.log) addLog(m.log);
      if (m.state) applyState(m.state);
      if (typeof m.autoPassed === 'number') metrics.autoPassed = m.autoPassed;
      decision = m;
      if (!autoAnswer(m)) { metrics.asked++; renderDecision(); }
      renderMetrics();
      break;
    case 'error':
      toast('⚠ ' + (m.error || m.text));
      break;
    case 'autoDecided':
      toast(`Forge answered for you: ${m.decision}`);
      break;
    case 'concede': toast(m.text || 'Conceded'); break;
    case 'gameOver': showGameOver(m); break;
    case 'waiting': waitingForNewGame = true; break;
    case 'card': break;
  }
}
let waitingForNewGame = false;

// ------------------------------------------------------------------ automatic answers (the "answer once" rules)
function promptKey(text) { return String(text || '').replace(/\(\s*#?\d+\s*\)|#\d+|\d+/g, '#').trim(); }

function autoAnswer(d) {
  const labels = d.options.map(o => o.label);
  if (d.kind === 'payMana' && settings.autoPay) {
    const auto = d.options.find(o => /^auto/i.test(o.label));
    if (auto && !d.lastError) { metrics.autoAnswered++; choose(auto.id, false); return true; }
  }
  if (d.kind === 'confirm') {
    if (settings.commanderHome && /command zone/i.test(d.prompt)) {
      const yes = d.options.find(o => /^(yes|ok|command)/i.test(o.label)) || d.options[0];
      metrics.autoAnswered++; choose(yes.id, false); toast('Commander sent to the command zone'); return true;
    }
    const saved = settings.remembered[d.kind + ':' + promptKey(d.prompt)];
    const o = saved && d.options.find(x => x.label === saved);
    if (o) { metrics.autoAnswered++; choose(o.id, false); return true; }
  }
  if (d.kind === 'order' && d.min === d.options.length) {
    const key = labels.map(promptKey).sort().join('|');
    const saved = settings.rememberedOrders[key];
    if (saved) {
      const used = new Set(), ids = [];
      for (const lab of saved) {
        const o = d.options.find(x => promptKey(x.label) === lab && !used.has(x.id));
        if (o) { ids.push(o.id); used.add(o.id); }
      }
      if (ids.length === d.options.length) { metrics.autoAnswered++; choose(ids, false); toast('Triggers ordered the way you saved'); return true; }
    }
  }
  return false;
}

// ------------------------------------------------------------------ card images
const imgCache = new Map();   // key -> working url, or 'none'
let scryQueue = Promise.resolve();
function scryThrottle() { const p = scryQueue.then(() => new Promise(r => setTimeout(r, 110))); scryQueue = p; return p; }

function imageCandidates(c) {
  const n = encodeURIComponent(c.name || '');
  const list = [];
  if (c.set) list.push(`/pic?set=${encodeURIComponent(c.set)}&name=${n}&art=${c.art || ''}`);
  if (c.set && c.collectorNumber) list.push(`https://api.scryfall.com/cards/${c.set.toLowerCase()}/${encodeURIComponent(c.collectorNumber)}?format=image&version=normal`);
  if (c.name && !c.token) list.push(`https://api.scryfall.com/cards/named?exact=${n}&format=image&version=normal`);
  return list;
}

function loadImage(img, card, holder) {
  const key = `${card.name}|${card.set}|${card.collectorNumber}`;
  const known = imgCache.get(key);
  if (known === 'none') return;
  if (known) { img.src = known; return; }
  const cands = imageCandidates(card);
  let i = 0;
  const next = async () => {
    if (i >= cands.length) { imgCache.set(key, 'none'); return; }
    const url = cands[i++];
    if (url.startsWith('https://api.scryfall.com')) await scryThrottle();
    img.onerror = next;
    img.onload = () => { imgCache.set(key, url); img.classList.add('loaded'); holder.classList.add('has-img'); };
    img.src = url;
  };
  next();
}

// ------------------------------------------------------------------ cards (one element per card id, kept for the whole game)
const cardEls = new Map();

/** A separate copy of a card for dialogs (not tracked, so it never steals the table's element). */
function staticCard(c) { return cardElement(c, false); }

function cardElement(c, track = true) {
  let e = track ? cardEls.get(c.id) : null;
  if (!e) {
    e = el('div', 'card');
    e.dataset.id = c.id;
    e.innerHTML = `<img alt=""><div class="frame"></div>`;
    const img = e.querySelector('img');
    img.addEventListener('load', () => { img.classList.add('loaded'); e.classList.add('has-img'); });
    e.addEventListener('mouseenter', () => scheduleZoom(e));
    e.addEventListener('mouseleave', hideZoom);
    e.addEventListener('click', ev => { metrics.clicks++; onCardClick(Number(e.dataset.id), ev); });
    e.addEventListener('contextmenu', ev => { ev.preventDefault(); showZoom(e, true); });
    if (track) cardEls.set(c.id, e);
  }
  if (e._name !== c.name) {   // new card or face changed (transform, face-down -> face-up)
    e._name = c.name;
    e.classList.remove('has-img');
    const img = e.querySelector('img'); img.classList.remove('loaded'); img.removeAttribute('src');
    if (c.name) loadImage(img, c, e);
  }
  e._card = c;
  const frame = e.querySelector('.frame');
  frame.innerHTML = `<b>${esc(c.name || 'Face-down card')}</b><i>${esc([...(c.supertypes || []), ...(c.types || [])].join(' '))}${c.subtypes?.length ? ' — ' + esc(c.subtypes.join(' ')) : ''}</i>`;
  e.classList.toggle('tapped', !!c.tapped);
  e.classList.toggle('sick', !!c.summoningSick && (c.types || []).includes('Creature'));
  e.querySelectorAll('.pt,.loyalty,.counters,.dmg,.attach').forEach(x => x.remove());
  if (c.power != null && (c.types || []).includes('Creature')) {
    const cls = (c.power > (c.basePower ?? c.power) || c.toughness > (c.baseToughness ?? c.toughness)) ? 'up'
              : (c.power < (c.basePower ?? c.power) || c.toughness < (c.baseToughness ?? c.toughness)) ? 'down' : '';
    e.append(el('div', 'pt ' + cls, `${c.power}/${c.toughness}`));
  }
  if (c.loyalty != null) e.append(el('div', 'loyalty', c.loyalty));
  if (c.damage) e.append(el('div', 'dmg', c.damage));
  if (c.counters && Object.keys(c.counters).length) {
    e.append(el('div', 'counters', Object.entries(c.counters).map(([k, v]) => `<span>${esc(k)} ×${v}</span>`).join('')));
  }
  if (c.attachments?.length) e.append(el('div', 'attach', '⚔' + c.attachments.length));
  return e;
}

// ------------------------------------------------------------------ zoom preview
let zoomTimer = null;
function scheduleZoom(e) { clearTimeout(zoomTimer); zoomTimer = setTimeout(() => showZoom(e), 380); }
function hideZoom() { clearTimeout(zoomTimer); $('#zoom').classList.add('hidden'); }
function showZoom(e, pinned) {
  const c = e._card; if (!c) return;
  const z = $('#zoom');
  const img = e.querySelector('img.loaded');
  const opts = decision?.options?.filter(o => o.card?.id === c.id && o.ability) || [];
  z.innerHTML = (img ? `<img src="${img.src.replace('version=normal', 'version=large')}">` : '')
    + `<div class="ztext"><b>${esc(c.name)}</b>${c.power != null ? ` — ${c.power}/${c.toughness}` : ''}\n${esc([...(c.types || []), ...(c.subtypes || [])].join(' '))}`
    + (opts.length ? '\n\n' + opts.map(o => '• ' + esc(o.ability)).join('\n') : '') + '</div>';
  const r = e.getBoundingClientRect();
  const left = r.right + 316 < innerWidth ? r.right + 12 : Math.max(8, r.left - 312);
  z.style.left = left + 'px';
  z.style.top = Math.max(48, Math.min(innerHeight - 520, r.top - 120)) + 'px';
  z.classList.remove('hidden');
  if (pinned) setTimeout(() => document.addEventListener('click', hideZoom, { once: true }), 0);
}

// ------------------------------------------------------------------ state -> screen
const PHASES = [['UNTAP', 'Untap'], ['UPKEEP', 'Upkeep'], ['DRAW', 'Draw'], ['MAIN1', 'Main 1'], ['COMBAT_BEGIN', 'Combat'],
  ['COMBAT_DECLARE_ATTACKERS', 'Attack'], ['COMBAT_DECLARE_BLOCKERS', 'Block'], ['COMBAT_DAMAGE', 'Damage'], ['COMBAT_END', 'End combat'],
  ['MAIN2', 'Main 2'], ['END_OF_TURN', 'End'], ['CLEANUP', 'Cleanup']];

function player(name) { return state?.players.find(p => p.name === name); }
const isLand = c => (c.types || []).includes('Land');

function applyState(s, update) {
  if (!s) return;
  prevState = state; state = s; me = s.you || me;
  const oldRects = new Map();
  for (const [id, e] of cardEls) if (e.isConnected) oldRects.set(id, e.getBoundingClientRect());
  renderTop(); renderOpponents(); renderMe(); renderStack();
  flip(oldRects);
  lifeChanges();
  if (update) animateEvent(update);
  renderDecision();
  requestAnimationFrame(drawArrows);
}

/** FLIP: cards that moved slide from where they were; cards that left the screen fade where they were. */
function flip(oldRects) {
  for (const [id, e] of cardEls) {
    const old = oldRects.get(id);
    if (!e.isConnected) {
      if (old) ghost(e, old);
      cardEls.delete(id);
      continue;
    }
    if (!old) { e.animate([{ opacity: 0, transform: (e.classList.contains('tapped') ? 'rotate(90deg) ' : '') + 'scale(.6)' }, { opacity: 1 }], { duration: 300, easing: 'ease-out' }); continue; }
    const now = e.getBoundingClientRect();
    const dx = old.left + old.width / 2 - (now.left + now.width / 2), dy = old.top + old.height / 2 - (now.top + now.height / 2);
    if (Math.abs(dx) > 2 || Math.abs(dy) > 2) {
      e.animate([{ translate: `${dx}px ${dy}px` }, { translate: '0 0' }], { duration: 420, easing: 'cubic-bezier(.2,.8,.2,1)' });
    }
  }
}

/** A card that left (died, exiled, bounced to a hidden hand...): a copy shrinks and fades where it was. */
function ghost(e, rect) {
  const g = e.cloneNode(true);
  g.classList.add('flying');
  Object.assign(g.style, { left: rect.left + 'px', top: rect.top + 'px', width: rect.width + 'px', height: rect.height + 'px', margin: 0 });
  document.body.append(g);
  g.animate([{ opacity: 1, transform: 'scale(1)' }, { opacity: 0, transform: 'scale(.5) translateY(30px)', filter: 'grayscale(1)' }], { duration: 500, easing: 'ease-in', fill: 'forwards' });
  setTimeout(() => g.remove(), 600);   // also when the tab is in the background (animations pause there)
}

function renderTop() {
  const active = state.activePlayer;
  $('#turnowner').textContent = !active ? 'Game starting…' : active === me ? 'Your turn' : `${active}'s turn`;
  $('#turnnum').textContent = `turn ${state.turn}`;
  const ol = $('#phases'); ol.innerHTML = '';
  const mine = active === me, stops = mine ? settings.stops.myStops : settings.stops.theirStops;
  for (const [key, label] of PHASES) {
    const li = el('li', '', label);
    if (state.phase === key || (key === 'COMBAT_DAMAGE' && state.phase === 'COMBAT_FIRST_STRIKE_DAMAGE')) li.classList.add('now');
    if (stops.includes(key)) li.classList.add('stop');
    li.title = `Click: always stop here on ${mine ? 'your' : 'opponents\''} turns`;
    li.onclick = () => { toggleStop(mine ? 'myStops' : 'theirStops', key); };
    ol.append(li);
  }
}

function toggleStop(which, key) {
  const list = settings.stops[which];
  const i = list.indexOf(key);
  if (i >= 0) list.splice(i, 1); else list.push(key);
  saveSettings(); renderTop(); renderSettings();
}

function seatHead(p, mine) {
  const h = el('div', 'seathead');
  const stats = [];
  if (!mine) stats.push(`✋ ${p.handSize ?? 0}`);
  stats.push(`▤ ${p.librarySize ?? 0}`);
  stats.push(`<span class="pile" data-zone="graveyard" title="Graveyard (click)">⚰ ${p.graveyard?.length ?? 0}</span>`);
  if (p.exile?.length) stats.push(`<span class="pile" data-zone="exile" title="Exile (click)">✦ ${p.exile.length}</span>`);
  if (p.poison) stats.push(`☠ ${p.poison}`);
  const cmd = (p.commanders || []).map(c => `<span title="Commander tax +${c.tax}">👑 ${esc(c.name)}${c.zone === 'Command' ? ` (tax ${c.tax})` : ''}</span>`).join(' ');
  const cmdDmg = (state.players.find(x => x.name === me)?.commanderDamage || []).filter(d => d.owner === p.name && d.damage)
    .map(d => `<span title="Commander damage dealt to you">⚔ ${d.damage}/21</span>`).join(' ');
  h.innerHTML = `<span class="name">${esc(mine ? 'You' : p.name)}</span><span class="stats">${stats.join('')}</span>
    <span class="stats">${cmd} ${mine ? '' : cmdDmg}</span><span class="life" data-player="${esc(p.name)}">${p.life}</span>`;
  h.querySelectorAll('.pile').forEach(x => x.onclick = ev => { ev.stopPropagation(); showPile(p, x.dataset.zone); });
  return h;
}

function fillBattlefield(container, p) {
  const nonland = container.querySelector('.nonland'), lands = container.querySelector('.lands');
  const attachedIds = new Set((p.battlefield || []).filter(c => c.attachedTo != null).map(c => c.id));
  const keepN = [], keepL = [];
  for (const c of p.battlefield || []) {
    if (attachedIds.has(c.id) && !isLand(c)) { /* shown on its host via the ⚔ marker, and in the row too */ }
    (isLand(c) ? keepL : keepN).push(cardElement(c));
  }
  nonland.replaceChildren(...keepN);
  lands.replaceChildren(...keepL);
}

function renderOpponents() {
  const box = $('#opponents');
  const opps = state.players.filter(p => p.name !== me);
  // keep panels by name so they don't flicker
  for (const p of opps) {
    let panel = box.querySelector(`.opp[data-name="${CSS.escape(p.name)}"]`);
    if (!panel) {
      panel = el('div', 'opp'); panel.dataset.name = p.name;
      panel.innerHTML = `<div class="seathead"></div><div class="battlefield"><div class="row nonland"></div><div class="row lands"></div></div>`;
      panel.addEventListener('click', ev => { if (ev.target.closest('.card')) return; metrics.clicks++; onPlayerClick(p.name); });
      box.append(panel);
    }
    panel.querySelector('.seathead').replaceWith(seatHead(p, false));
    panel.classList.toggle('active', state.activePlayer === p.name);
    panel.classList.toggle('out', !!p.eliminated);
    fillBattlefield(panel.querySelector('.battlefield'), p);
  }
  for (const panel of [...box.children]) if (!opps.find(p => p.name === panel.dataset.name)) panel.remove();
}

function renderMe() {
  const p = player(me); if (!p) return;
  fillBattlefield($('#me .battlefield'), p);
  const hand = $('#hand');
  hand.replaceChildren(...(p.hand || []).map(cardElement));
  const mp = $('#mypanel');
  const pool = Object.entries(p.manaPool || {}).flatMap(([k, v]) => Array(v).fill(k)).map(k => `<span class="pip ${k}">${k}</span>`).join('');
  const cmdDmg = (p.commanderDamage || []).filter(d => d.damage).map(d => `${esc(d.commander)} ${d.damage}/21`).join(', ');
  mp.innerHTML = `<div class="playerchip" data-player="${esc(p.name)}"><span class="life" data-player="${esc(p.name)}">${p.life}</span>
      <span class="stats">▤ ${p.librarySize} · <span class="pile" data-zone="graveyard">⚰ ${p.graveyard?.length ?? 0}</span>${p.exile?.length ? ` · <span class="pile" data-zone="exile">✦ ${p.exile.length}</span>` : ''}${p.poison ? ` · ☠ ${p.poison}` : ''}</span></div>
    <div class="mana">${pool || '<span class="stats" style="color:var(--dim);font-size:12px">no floating mana</span>'}</div>
    ${cmdDmg ? `<div class="stats" style="font-size:12px;color:var(--red)">Commander damage: ${cmdDmg}</div>` : ''}
    <div class="cmdzone"></div>`;
  mp.querySelectorAll('.pile').forEach(x => x.onclick = () => showPile(p, x.dataset.zone));
  mp.querySelector('.playerchip').onclick = () => { metrics.clicks++; onPlayerClick(p.name); };
  const cz = mp.querySelector('.cmdzone');
  for (const c of p.command || []) { const e = cardElement(c); e.style.setProperty('--card-w', '64px'); e.style.setProperty('--card-h', '89px'); cz.append(e); }
}

function renderStack() {
  const box = $('#stack');
  const items = (state.stack || []).map((s, i) => {
    const wrap = el('div', 'stackitem' + (i === 0 ? ' top' : ''));
    wrap.dataset.stack = s.id;
    // A spell IS that card (track it, so it flies hand -> stack -> battlefield). An ability's source card is
    // still on the battlefield, so the stack shows a separate copy instead of taking the table's card.
    const src = s.source && s.source.id != null ? (s.spell ? cardElement(Object.assign({}, s.source)) : staticCard(s.source)) : el('div', 'card');
    wrap.append(src, el('div', 'who', `${esc(s.controller === me ? 'You' : s.controller)}: ${esc(s.text).slice(0, 90)}`));
    return wrap;
  });
  box.replaceChildren(...items);
}

// ------------------------------------------------------------------ life totals and event animations
function lifeChanges() {
  if (!prevState) return;
  for (const p of state.players) {
    const old = prevState.players.find(x => x.name === p.name);
    if (old && old.life !== p.life) {
      const d = p.life - old.life;
      for (const lifeEl of document.querySelectorAll(`.life[data-player="${CSS.escape(p.name)}"]`)) floatText(lifeEl, (d > 0 ? '+' : '') + d, d > 0 ? 'plus' : 'minus');
    }
  }
}

function floatText(target, text, cls) {
  const r = target.getBoundingClientRect();
  const f = el('div', 'float ' + cls, esc(text));
  f.style.left = (r.left + r.width / 2 - 12) + 'px'; f.style.top = (r.top - 4) + 'px';
  document.body.append(f);
  setTimeout(() => f.remove(), 1200);
}

function animateEvent(u) {
  switch (u.event) {
    case 'TurnBegan':
      toast(state.activePlayer === me ? 'Your turn' : `${state.activePlayer}'s turn`, 'big');
      break;
    case 'DamageDealt':
      if (u.targetId != null) { const t = cardEls.get(u.targetId); if (t) { t.classList.remove('hit'); void t.offsetWidth; t.classList.add('hit'); floatText(t, '-' + u.amount, 'minus'); } }
      break;
    case 'SpellAbilityCast':
      if (u.player && u.player !== me && u.spell) toast(`${u.player} casts ${u.name}`);
      break;
    case 'PlayerEliminated':
      toast(`${u.player} is out (${u.reason})`, 'big');
      break;
  }
}

// ------------------------------------------------------------------ arrows (stack targets, attacks)
function centerOf(e) { const r = e.getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2]; }
function playerTarget(name) {
  if (name === me) return $('#mypanel .life');
  return $(`.opp[data-name="${CSS.escape(name)}"] .life`);
}
let gameIsOver = false;
function drawArrows() {
  const svg = $('#arrows');
  if (gameIsOver) { svg.innerHTML = ''; return; }
  const paths = [];
  const line = (a, b, color) => {
    if (!a || !b) return;
    const [x1, y1] = centerOf(a), [x2, y2] = centerOf(b);
    const mx = (x1 + x2) / 2, my = Math.min(y1, y2) - 60;
    paths.push(`<path d="M${x1},${y1} Q${mx},${my} ${x2},${y2}" stroke="${color}"/>`);
  };
  if (!state) return;
  for (const s of state.stack || []) {
    const from = $(`.stackitem[data-stack="${s.id}"] .card`);
    for (const id of s.targetCards || []) line(from, cardEls.get(id), '#ffd36b');
    for (const n of s.targetPlayers || []) line(from, playerTarget(n), '#ffd36b');
  }
  for (const c of state.combat || []) {
    const a = cardEls.get(c.id);
    if (a) a.classList.add('attacking');
    const target = c.attackingId != null ? cardEls.get(c.attackingId) : playerTarget(c.attacking);
    line(a, target, '#e05a4f');
    for (const b of c.blockedBy || []) { const be = cardEls.get(b.id ?? b); if (be) { be.classList.add('blocking'); line(be, a, '#5aa8e0'); } }
  }
  if (!state.combat?.length) document.querySelectorAll('.card.attacking,.card.blocking').forEach(x => x.classList.remove('attacking', 'blocking'));
  svg.innerHTML = paths.join('');
}
addEventListener('resize', () => requestAnimationFrame(drawArrows));

// ------------------------------------------------------------------ decisions on the table
let selection = new Map();   // attack: cardId -> option id; block: optionId set; select: ids
let attackDefender = null, blockAttacker = null;

function clearMarks() {
  document.querySelectorAll('.card.playable,.card.unaffordable,.card.choosable,.card.selected').forEach(x => x.classList.remove('playable', 'unaffordable', 'choosable', 'selected'));
  document.querySelectorAll('.targetable,.defender').forEach(x => x.classList.remove('targetable', 'defender'));
  document.querySelectorAll('.card .order').forEach(x => x.remove());
}

function renderDecision() {
  clearMarks();
  clearDynButtons();
  const prompt = $('#prompt'), primary = $('#btn-primary'), endTurn = $('#btn-endturn'), banner = $('#banner');
  primary.classList.remove('waiting');
  if (!decision) {
    prompt.innerHTML = state ? `<span style="color:var(--dim)">${state.priorityPlayer && state.priorityPlayer !== me ? esc(state.priorityPlayer) + ' is thinking…' : 'Waiting…'}</span>` : '';
    primary.disabled = true; endTurn.disabled = true; primary.textContent = 'Pass'; banner.classList.add('hidden');
    return;
  }
  const d = decision;
  primary.disabled = false; endTurn.disabled = d.kind !== 'priority';
  primary.classList.add('waiting');
  banner.classList.add('hidden');
  switch (d.kind) {
    case 'priority': return renderPriority(d);
    case 'target': return renderTargets(d);
    case 'attack': return renderAttack(d);
    case 'block': return renderBlock(d);
    case 'payMana': return renderPayMana(d);
    default: return openModalFor(d);
  }
}

function setPrompt(why, text) {
  $('#prompt').innerHTML = (why ? `<span class="why">${esc(why)}</span>` : '') + (text ? esc(text) : '');
}

function renderPriority(d) {
  const byCard = new Map();
  for (const o of d.options) if (o.card) { if (!byCard.has(o.card.id)) byCard.set(o.card.id, []); byCard.get(o.card.id).push(o); }
  for (const [id, opts] of byCard) {
    const e = cardEls.get(id); if (!e) continue;
    const real = opts.filter(o => !o.mana);
    if (!real.length) continue;   // lands that only tap for mana: auto-pay handles them
    e.classList.add('playable');
    if (real.every(o => o.affordable === false)) e.classList.add('unaffordable');
  }
  const stackTop = state.stack?.[0];
  const primary = $('#btn-primary');
  primary.textContent = stackTop ? 'Resolve' : (state.activePlayer === me ? (state.phase === 'MAIN2' || state.phase === 'END_OF_TURN' ? 'End step' : 'Next') : 'Pass');
  primary.onclick = () => choose(d.options.find(o => o.button === 'pass' || o.label === 'Pass').id);
  const why = d.stop || '';
  setPrompt(why, byCard.size ? 'Glowing cards can be played. Space = ' + primary.textContent : '');
  if (why && state.activePlayer !== me) { const b = $('#banner'); b.textContent = why; b.classList.remove('hidden'); }
}

function onCardClick(id, ev) {
  hideZoom();
  const d = decision; if (!d) return;
  const opts = d.options.filter(o => o.card?.id === id);
  if (d.kind === 'priority') {
    if (!opts.length) return;
    const real = opts.filter(o => !o.mana);
    if (real.length === 1 && opts.length === 1) return choose(real[0].id);
    return openMenu(ev, opts);
  }
  if (d.kind === 'target' || d.kind === 'payMana') { if (opts.length) choose(opts[0].id); return; }
  if (d.kind === 'attack') return toggleAttacker(id);
  if (d.kind === 'block') return blockClick(id);
}

function onPlayerClick(name) {
  const d = decision; if (!d) return;
  if (d.kind === 'target') { const o = d.options.find(o => o.player === name || o.label === name); if (o) choose(o.id); }
  if (d.kind === 'attack') { attackDefender = name; renderAttack(d); }
}

function openMenu(ev, opts) {
  const m = $('#menu'); m.innerHTML = '';
  for (const o of opts) {
    const b = el('button', o.affordable === false ? 'unaffordable' : '');
    const what = o.mana ? 'Tap for mana' : o.kindOf === 'spell' ? 'Cast' : o.kindOf === 'land' ? 'Play land' : 'Activate';
    b.innerHTML = `<span class="cost">${esc(o.cost || '')}</span><b>${what}</b> ${esc(o.kindOf === 'spell' || o.kindOf === 'land' ? '' : (o.ability || ''))}${o.affordable === false ? ' <i>(may not be affordable)</i>' : ''}`;
    b.onclick = e => { e.stopPropagation(); metrics.clicks++; choose(o.id); };
    m.append(b);
  }
  m.style.left = Math.min(innerWidth - 430, ev.clientX + 8) + 'px';
  m.style.top = Math.max(48, Math.min(innerHeight - 40 - opts.length * 44, ev.clientY - 20)) + 'px';
  m.classList.remove('hidden');
  setTimeout(() => document.addEventListener('click', closeMenu, { once: true }), 0);
}
function closeMenu() { $('#menu').classList.add('hidden'); }

function buttonsRow(d, extra = []) {
  // button options (OK / Cancel / Auto ...) as real buttons in the action area
  const row = $('#actionbuttons');
  row.querySelectorAll('.dyn').forEach(x => x.remove());
  for (const o of d.options.filter(o => o.button || (!o.card && !o.player))) {
    if (o.button === 'pass' || o.label === 'Pass') continue;
    const b = el('button', 'dyn', esc(o.label)); b.onclick = () => choose(o.id); row.prepend(b);
  }
  for (const [label, fn] of extra) { const b = el('button', 'dyn', esc(label)); b.onclick = fn; row.prepend(b); }
}
function clearDynButtons() { $('#actionbuttons').querySelectorAll('.dyn').forEach(x => x.remove()); }

function renderTargets(d) {
  for (const o of d.options) {
    if (o.card) cardEls.get(o.card.id)?.classList.add('choosable');
    if (o.player) {
      if (o.player === me) $('#mypanel .playerchip')?.classList.add('targetable');
      else $(`.opp[data-name="${CSS.escape(o.player)}"]`)?.classList.add('targetable');
    }
  }
  setPrompt('Choose a target', d.prompt);
  const cancel = d.options.find(o => o.button === 'cancel');
  const primary = $('#btn-primary');
  primary.textContent = cancel ? 'Cancel' : 'OK';
  const ok = d.options.find(o => o.button === 'ok');
  primary.onclick = () => (ok || cancel) && choose((ok || cancel).id);
  primary.disabled = !(ok || cancel);
}

function renderPayMana(d) {
  for (const o of d.options) if (o.card) cardEls.get(o.card.id)?.classList.add('choosable');
  setPrompt('Pay the cost', d.prompt + (d.lastError ? ' — ' + d.lastError : ''));
  const auto = d.options.find(o => /^auto/i.test(o.label)), cancel = d.options.find(o => o.button === 'cancel' || /^cancel/i.test(o.label));
  const primary = $('#btn-primary');
  primary.textContent = auto ? 'Auto-pay' : 'Cancel';
  primary.onclick = () => choose((auto || cancel).id);
  if (auto && cancel) { clearDynButtons(); buttonsRow({ options: [] }, [['Cancel', () => choose(cancel.id)]]); }
}

function renderAttack(d) {
  const defenders = [...new Set(d.options.map(o => o.defender))];
  if (!attackDefender || !defenders.includes(attackDefender)) attackDefender = defenders[0];
  for (const o of d.options) cardEls.get(o.card.id)?.classList.add('choosable');
  for (const [cid] of selection) cardEls.get(cid)?.classList.add('selected');
  $(`.opp[data-name="${CSS.escape(attackDefender)}"]`)?.classList.add('defender');
  setPrompt('Declare attackers', `Click creatures to attack ${attackDefender}${defenders.length > 1 ? ' (click another player to switch)' : ''}. ${selection.size} selected.`);
  const primary = $('#btn-primary');
  primary.textContent = selection.size ? `Attack (${selection.size})` : 'No attack';
  primary.onclick = () => { const ids = [...selection.values()]; selection.clear(); choose(ids); };
  clearDynButtons();
  buttonsRow({ options: [] }, [[`All → ${attackDefender}`, () => {
    selection.clear();
    for (const o of d.options) if (o.defender === attackDefender && !selection.has(o.card.id)) selection.set(o.card.id, o.id);
    renderAttack(d);
  }]]);
}

function toggleAttacker(cardId) {
  const d = decision;
  if (selection.has(cardId)) selection.delete(cardId);
  else {
    const o = d.options.find(o => o.card.id === cardId && o.defender === attackDefender) || d.options.find(o => o.card.id === cardId);
    if (!o) return;
    selection.set(cardId, o.id);
  }
  renderAttack(d);
}

function renderBlock(d) {
  const attackers = new Set(d.options.map(o => o.attacker.id));
  for (const id of attackers) cardEls.get(id)?.classList.add('choosable');
  if (blockAttacker != null) {
    cardEls.get(blockAttacker)?.classList.add('selected');
    for (const o of d.options) if (o.attacker.id === blockAttacker) cardEls.get(o.card.id)?.classList.add('choosable');
  }
  for (const oid of selection.keys()) { const o = d.options[oid]; cardEls.get(o.card.id)?.classList.add('selected'); }
  const pairs = [...selection.keys()].map(oid => d.options[oid]).map(o => `${o.card.name} → ${o.attacker.name}`);
  setPrompt('Declare blockers', blockAttacker == null ? 'Click an attacker, then the creature(s) that block it.' + (pairs.length ? ' Blocks: ' + pairs.join(', ') : '')
    : 'Now click a creature to block it.' + (pairs.length ? ' Blocks: ' + pairs.join(', ') : ''));
  const primary = $('#btn-primary');
  primary.textContent = selection.size ? `Block (${selection.size})` : 'No blocks';
  primary.onclick = () => { const ids = [...selection.keys()]; selection.clear(); blockAttacker = null; choose(ids); };
}

function blockClick(cardId) {
  const d = decision;
  const isAttacker = d.options.some(o => o.attacker.id === cardId);
  if (isAttacker && (blockAttacker == null || !d.options.some(o => o.attacker.id === blockAttacker && o.card.id === cardId))) {
    blockAttacker = blockAttacker === cardId ? null : cardId; return renderBlock(d);
  }
  // a blocker: pair with the chosen attacker (or the only attacker it can block)
  const candidates = d.options.filter(o => o.card.id === cardId);
  let o = candidates.find(o => o.attacker.id === blockAttacker) || (candidates.length === 1 ? candidates[0] : null);
  if (!o) { toast('Click the attacker first'); return; }
  for (const k of [...selection.keys()]) if (d.options[k].card.id === cardId) selection.delete(k);   // one block per creature by default
  if (!selection.has(o.id)) selection.set(o.id, true);
  renderBlock(d);
}

// ------------------------------------------------------------------ dialogs (everything else Forge asks)
function closeModal() { $('#modal').classList.add('hidden'); clearDynButtons(); }

function openModalFor(d) {
  const box = $('#modalbox');
  const isCards = d.options.some(o => o.card);
  const nonButtons = d.options.filter(o => !o.button);
  const buttons = d.options.filter(o => o.button);
  const single = d.min === 1 && d.max === 1 && !d.ordered;
  const picked = [];
  setPrompt('Forge is asking you', d.prompt);
  $('#btn-primary').disabled = true;
  const titles = { mulligan: 'Keep this hand?', confirm: 'Question', order: 'Put these in order', choose: 'Choose', select: 'Select', mulliganBottom: 'Put cards on the bottom',
    libraryTop: 'Order the top of your library', libraryBottom: 'Scry: choose cards for the bottom', number: 'Choose a number', text: 'Type an answer',
    assignDamage: 'Assign combat damage', divide: 'Divide', convoke: 'Tap to help pay' };
  box.innerHTML = `<h2>${esc(titles[d.kind] || d.kind)}</h2><div class="sub">${esc(d.prompt)}${d.lastError ? `<br><b style="color:var(--red)">${esc(d.lastError)}</b>` : ''}</div>`;

  if (d.kind === 'mulligan') {
    const hand = el('div', 'opts cards');
    for (const c of player(me)?.hand || []) { const o = el('div', 'opt'); o.append(staticCard(c)); hand.append(o); }
    box.append(hand);
  }

  if (d.kind === 'number' && !d.options.some(o => !o.button)) {   // open-ended (X); may carry a Cancel button
    const r = el('div', 'row2', `<input type="number" min="${d.min}" max="${d.max}" value="${d.min}"><button class="primary">OK</button>`);
    r.querySelector('button').onclick = () => reply({ number: Number(r.querySelector('input').value) });
    for (const o of d.options) { const b = el('button', '', esc(o.label)); b.onclick = () => reply({ choose: [o.id] }); r.append(b); }
    box.append(r); return showModal();
  }
  if (d.kind === 'text') {
    const r = el('div', 'row2', `<input type="text" value="${esc(d.initial || '')}" style="width:260px"><button class="primary">OK</button>`);
    r.querySelector('button').onclick = () => reply({ text: r.querySelector('input').value });
    box.append(r); return showModal();
  }
  if (d.kind === 'assignDamage' || d.kind === 'divide') return amountsDialog(d, box);

  const list = el('div', 'opts ' + (isCards ? 'cards' : 'text'));
  const refresh = () => {
    list.querySelectorAll('.opt').forEach(x => {
      const i = picked.indexOf(Number(x.dataset.id));
      x.classList.toggle('selected', i >= 0);
      x.querySelector('.badge')?.remove();
      if (i >= 0 && (d.ordered || d.kind === 'order')) x.prepend(el('span', 'badge', i + 1));
    });
    done.disabled = !(picked.length >= d.min && picked.length <= d.max);
    done.textContent = d.ordered ? `Done (${picked.length}/${d.min === d.max ? d.min : d.max})` : picked.length ? `OK (${picked.length})` : 'OK';
  };
  if (d.kind !== 'mulligan' && d.kind !== 'confirm') {
    for (const o of nonButtons) {
      const opt = el('div', 'opt'); opt.dataset.id = o.id;
      if (o.card) { const ce = staticCard(o.card); ce.style.pointerEvents = 'none'; opt.append(ce, el('div', '', esc(shortLabel(o.label)))); }
      else opt.innerHTML = esc(o.label);
      opt.onclick = () => {
        metrics.clicks++;
        if (single) return choose(o.id);
        const i = picked.indexOf(o.id);
        if (i >= 0) picked.splice(i, 1); else if (picked.length < d.max) picked.push(o.id);
        refresh();
      };
      list.append(opt);
    }
    box.append(list);
  }
  const row = el('div', 'row2');
  let remember = null;
  if (d.kind === 'confirm' || (d.kind === 'order' && d.min === d.options.length)) {
    remember = el('label', '', `<input type="checkbox"> ${d.kind === 'order' ? 'Always use this order for these triggers' : 'Always give this answer'}`);
    row.append(remember);
  }
  const answerWith = (ids, label) => {
    if (remember?.querySelector('input').checked) {
      if (d.kind === 'confirm') settings.remembered[d.kind + ':' + promptKey(d.prompt)] = label;
      else settings.rememberedOrders[d.options.map(o => promptKey(o.label)).sort().join('|')] = ids.map(id => promptKey(d.options[id].label));
      saveSettings();
    }
    choose(ids);
  };
  if (d.kind === 'mulligan' || d.kind === 'confirm') {
    for (const o of d.options) { const b = el('button', /^(keep|yes|play)/i.test(o.label) ? 'primary' : '', esc(o.label)); b.onclick = () => answerWith([o.id], o.label); row.append(b); }
  } else {
    for (const o of buttons) { const b = el('button', '', esc(o.label)); b.onclick = () => choose(o.id); row.append(b); }
  }
  const done = el('button', 'primary', 'OK');
  if (!single && d.kind !== 'mulligan' && d.kind !== 'confirm') {
    if (d.ordered || d.kind === 'order') { const reset = el('button', '', 'Reset'); reset.onclick = () => { picked.length = 0; refresh(); }; row.append(reset); }
    done.onclick = () => answerWith([...picked]);
    row.append(done);
    refresh();
  }
  box.append(row);
  showModal();
}

function shortLabel(label) { return String(label).replace(/\s*\((?:[^()]*#\d+)\)\s*/g, ' ').slice(0, 80); }

function amountsDialog(d, box) {
  const amounts = {};
  const targets = d.options.filter(o => !o.button);
  const wrap = el('div', 'opts text');
  const left = el('div', 'sub');
  const update = () => { const used = Object.values(amounts).reduce((a, b) => a + b, 0); left.textContent = `${d.total - used} of ${d.total} left`; ok.disabled = used !== d.total; };
  for (const o of targets) {
    amounts[o.id] = 0;
    const r = el('div', 'amount', `<button>−</button><b>0</b><button>+</button> ${esc(o.label)}${o.lethal != null ? ` <i>(lethal ${o.lethal})</i>` : ''}`);
    const [minus, plus] = r.querySelectorAll('button'), num = r.querySelector('b');
    minus.onclick = () => { amounts[o.id] = Math.max(0, amounts[o.id] - 1); num.textContent = amounts[o.id]; update(); };
    plus.onclick = () => { amounts[o.id]++; num.textContent = amounts[o.id]; update(); };
    wrap.append(r);
  }
  const row = el('div', 'row2');
  for (const o of d.options.filter(o => o.button || /^auto/i.test(o.label))) { const b = el('button', '', esc(o.label)); b.onclick = () => choose(o.id); row.append(b); }
  const ok = el('button', 'primary', 'OK');
  ok.onclick = () => { const a = {}; for (const [k, v] of Object.entries(amounts)) if (v) a[k] = v; reply({ amounts: a }); };
  row.append(ok);
  box.append(left, wrap, row);
  update();
  showModal();
}

function showModal() { $('#modal').classList.remove('hidden'); }

function showPile(p, zone) {
  const cards = p[zone] || [];
  const box = $('#modalbox');
  box.innerHTML = `<h2>${esc(p.name === me ? 'Your' : p.name + "'s")} ${zone}</h2><div class="sub">${cards.length} cards</div>`;
  const list = el('div', 'opts cards');
  for (const c of cards) { const o = el('div', 'opt'); o.append(staticCard(c)); list.append(o); }
  const row = el('div', 'row2'); const close = el('button', 'primary', 'Close');
  close.onclick = () => closeModal();
  row.append(close); box.append(list, row); showModal();
}

function showGameOver(m) {
  decision = null; renderDecision();
  $('#arrows').innerHTML = ''; gameIsOver = true;
  const box = $('#modalbox');
  const won = m.winner === me;
  const mins = Math.round((Date.now() - metrics.started) / 60000);
  box.innerHTML = `<h2>${m.draw ? 'Draw' : won ? '🏆 You win!' : `${esc(m.winner)} wins`}</h2>
    <div class="sub">${m.turns} turns · ${mins} min · you made ${metrics.actions} decisions with ${metrics.clicks} clicks; the table skipped ${metrics.autoPassed} unimportant priority passes and answered ${metrics.autoAnswered} routine questions for you.</div>
    ${m.draw && m.drawReason ? `<div class="sub">${esc(m.drawReason)}</div>` : ''}
    <div class="sub">${(m.eliminated || []).map(e => `${esc(e.player)}: ${esc(e.how || e.reason)} (turn ${e.turn})`).join('<br>')}</div>`;
  const row = el('div', 'row2');
  const again = el('button', 'primary', 'New game');
  again.onclick = () => { send({ type: 'newGame' }); closeModal(); gameIsOver = false; Object.assign(metrics, { clicks: 0, actions: 0, asked: 0, autoAnswered: 0, autoPassed: 0, started: Date.now() }); };
  row.append(again); box.append(row); showModal();
}

// ------------------------------------------------------------------ side panels: log, settings, metrics
function addLog(lines) {
  const box = $('#loglines');
  for (const l of lines) box.prepend(el('div', '', esc(typeof l === 'string' ? l : (l.text || JSON.stringify(l)))));
  while (box.children.length > 400) box.lastChild.remove();
}

function renderSettings() {
  const s = settings.stops, panel = $('#settings');
  const chk = (key, label, note, obj = s) => `<label><input type="checkbox" data-key="${key}" data-obj="${obj === s ? 'stops' : 'root'}" ${obj[key] ? 'checked' : ''}><span>${label}${note ? `<br><span class="note">${note}</span>` : ''}</span></label>`;
  panel.innerHTML = `<h3>When should the game stop for you?</h3>
    <p class="note">The table only stops when something matters to you, and then shows everything you could do (even things it isn't sure you can afford), so it never silently skips your abilities.</p>
    ${chk('stopWhenTargeted', 'Something targets me or my stuff')}
    ${chk('stopWhenAttacked', 'I\'m being attacked')}
    ${chk('stopOnMassEffects', 'An opponent casts something that hits everyone', 'board wipes, "each player sacrifices"…')}
    ${chk('stopBeforeMyTurn', 'End step of the player before me', 'the usual moment for instant-speed plays')}
    ${chk('stopOnEveryOpponentSpell', 'Every opponent spell and ability', 'full control: many more stops')}
    ${chk('endTurnInterrupts', '"End turn" still stops if I\'m targeted or attacked')}
    <label><span>Pause after each opponent spell: <select id="pace">${[0, 300, 600, 1000, 1500].map(v => `<option value="${v}" ${s.aiPaceMs === v ? 'selected' : ''}>${v ? v / 1000 + ' s' : 'none'}</option>`).join('')}</select><br><span class="note">so you can see what they cast (NeoForge waits about 3 s per AI play)</span></span></label>
    <h3>Extra stops</h3>
    <div class="grid"><b>Step</b><b>My turn</b><b>Theirs</b>
    ${PHASES.filter(p => !['UNTAP', 'CLEANUP'].includes(p[0])).map(([k, l]) => `<span>${l}</span><input type="checkbox" data-step="${k}" data-which="myStops" ${s.myStops.includes(k) ? 'checked' : ''}><input type="checkbox" data-step="${k}" data-which="theirStops" ${s.theirStops.includes(k) ? 'checked' : ''}>`).join('')}
    </div>
    <h3>Answer for me</h3>
    ${chk('autoPay', 'Pay mana automatically', 'Forge picks the lands; turn off to tap by hand', settings)}
    ${chk('commanderHome', 'Send my commander to the command zone when it would die or be exiled', '', settings)}
    <p class="note">${Object.keys(settings.remembered).length + Object.keys(settings.rememberedOrders).length} remembered answers. <button id="forget">Forget them</button></p>
    <p class="note">Keys: Space = pass / next · E = end turn · H = hold priority · L = log · M = counter · Esc = close</p>`;
  panel.querySelectorAll('input[data-key]').forEach(i => i.onchange = () => { (i.dataset.obj === 'stops' ? s : settings)[i.dataset.key] = i.checked; saveSettings(); });
  panel.querySelectorAll('input[data-step]').forEach(i => i.onchange = () => toggleStop(i.dataset.which, i.dataset.step));
  $('#pace', panel).onchange = e => { s.aiPaceMs = Number(e.target.value); saveSettings(); };
  $('#forget', panel).onclick = () => { settings.remembered = {}; settings.rememberedOrders = {}; saveSettings(); renderSettings(); };
}

function renderMetrics() {
  const m = metrics;
  $('#metrics').innerHTML = `Decisions you made: <b>${m.actions}</b> · clicks: <b>${m.clicks}</b><br>
    Routine questions answered for you: <b>${m.autoAnswered}</b><br>Unimportant priority passes skipped: <b>${m.autoPassed}</b>`;
}

// ------------------------------------------------------------------ buttons and keys
$('#btn-endturn').onclick = () => { metrics.clicks++; if (decision?.kind !== 'priority') return; pendingFlags.endTurn = true; choose(decision.options.find(o => o.button === 'pass' || o.label === 'Pass').id); toast('Passing until your turn'); };
$('#btn-hold').onclick = () => { metrics.clicks++; const on = !pendingFlags.hold; pendingFlags.hold = on; $('#btn-hold').classList.toggle('on', on); };
$('#btn-primary').addEventListener('click', () => { metrics.clicks++; $('#btn-hold').classList.toggle('on', !!pendingFlags.hold); });
$('#btn-log').onclick = () => $('#log').classList.toggle('hidden');
$('#btn-settings').onclick = () => { renderSettings(); $('#settings').classList.toggle('hidden'); };
$('#btn-metrics').onclick = () => { renderMetrics(); $('#metrics').classList.toggle('hidden'); };
addEventListener('keydown', e => {
  if (e.target.tagName === 'INPUT') return;
  if (e.code === 'Space') { e.preventDefault(); const b = $('#btn-primary'); if (!b.disabled && $('#modal').classList.contains('hidden')) b.click(); }
  else if (e.key === 'e' || e.key === 'E') $('#btn-endturn').click();
  else if (e.key === 'h' || e.key === 'H') $('#btn-hold').click();
  else if (e.key === 'l' || e.key === 'L') $('#btn-log').click();
  else if (e.key === 'm' || e.key === 'M') $('#btn-metrics').click();
  else if (e.key === 's' || e.key === 'S') $('#btn-settings').click();
  else if (e.key === 'Escape') { closeMenu(); hideZoom(); $('#log').classList.add('hidden'); $('#settings').classList.add('hidden'); }
});

let toastCount = 0;
function toast(text, cls = '') {
  const t = el('div', 'toast ' + cls, esc(text));
  $('#toasts').append(t);
  if (++toastCount > 50) toastCount = 0;
  setTimeout(() => t.classList.add('out'), cls === 'big' ? 1100 : 2200);
  setTimeout(() => t.remove(), cls === 'big' ? 1600 : 2700);
  while ($('#toasts').children.length > 4) $('#toasts').firstChild.remove();
}

window.__play = { get state() { return state; }, get decision() { return decision; }, metrics, settings, send };   // for testing
connect();

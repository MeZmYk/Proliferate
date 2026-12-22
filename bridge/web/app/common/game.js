// Proliferate: start a live game and mount the game table (table/table.js, built separately). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api } from './api.js';
import { h, icon, esc, toast, confirmDialog } from './ui.js';

const WS_KEY = 'stackwise.lastWs';
let mounted = null;

/**
 * The true state of the server's game (QA #10/#25), from GET /api/game/status:
 * {kind:'running'|'over'|'none', turn, winner, draw, players, startedAt, endedAt, session}. Older servers that only
 * send "running"/"status" are mapped too. Never throws (no server = 'none').
 */
export async function gameState() {
  let s;
  try { s = await api.gameStatus(); } catch { return { kind: 'none' }; }
  if (!s) return { kind: 'none' };
  // R6 QA: the server says where its game socket is; a new window (empty sessionStorage) used to fall back to the
  // default port 7779 and could knock on another server's game (seen with a server on 7800/7801)
  if (typeof s.ws === 'string' && /^wss?:\/\//.test(s.ws)) { try { sessionStorage.setItem(WS_KEY, s.ws); } catch { /* blocked */ } }
  const status = s.status || 'none';
  const over = s.over != null ? !!s.over : status === 'over';
  const running = s.over != null ? !!s.running : !!s.running && status !== 'over';
  const kind = running ? 'running' : over ? 'over' : 'none';
  return { kind, status, turn: s.turn, winner: s.winner ?? (s.lastResult && s.lastResult.winner) ?? null,
    draw: !!(s.draw ?? (s.lastResult && s.lastResult.draw)), players: s.players || [], startedAt: s.startedAt,
    endedAt: s.endedAt, session: s.session != null ? !!s.session : !!s.running, turns: s.turns,
    // QA R2-11: your own seat as the server keeps it: {out, reason, decisions, autoPassed, turns, elapsedMs}
    watch: !!s.watch,   // 0.3.3: a game you only watch (Forge's AI plays every seat)
    you: s.you || null, out: !!(s.you && s.you.out) };
}

/** "conceded", "life reached 0", ... for a loss reason from the server (Forge's LifeReachedZero, Conceded, ...). */
export function outReason(reason) {
  const r = String(reason || '');
  return ({ Conceded: 'you conceded', LifeReachedZero: 'your life reached 0', CommanderDamage: '21 commander damage',
    Poisoned: 'poison', Milled: 'you drew from an empty library', OpponentWon: 'an opponent won', SpellEffect: 'a card effect' })[r]
    || (r ? r.replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase() : 'you are out');
}

/**
 * Ask before a new game replaces one in progress (QA #10). True = go ahead (no game running, or the player agreed).
 */
export async function confirmReplaceGame() {
  const g = await gameState();
  if (g.kind !== 'running') return true;
  // 0.3.3 (hunt): "A game is in progress with You, Ashling": your own seat is not one of the others
  const who = g.players.filter(p => !p.out && !(p.seat === 1 && !p.ai)).map(p => p.name || p).join(', ');
  if (g.out) {   // you're out already (R2-11): the AIs are only finishing their game
    return confirmDialog("End the AIs' game?",
      `You're out of the current game (${outReason(g.you && g.you.reason)}); ${who || 'the AIs'} are still playing${g.turn ? ` (turn ${g.turn})` : ''}. Starting a new game ends it.`,
      'End it and start a new game', 'danger');
  }
  return confirmDialog('End the current game?',
    `${g.watch ? 'A game you are watching' : 'A game'} is in progress${g.turn ? ` (turn ${g.turn})` : ''}${who ? ` with ${who}` : ''}. Starting a new game ends it for good.`,
    'End it and start a new game', 'danger');
}

/**
 * POST /api/game/start, then show the table full-screen. Throws on errors (message is user-facing).
 * Asks first if a game is in progress; returns null when the player keeps the running game.
 */
export async function startGame(body, { confirm = true } = {}) {
  if (confirm && !(await confirmReplaceGame())) return null;
  const r = await api.gameStart(body);
  if (!r || r.ok === false || !r.ws) throw new Error((r && r.error) || 'The server did not start a game.');
  sessionStorage.setItem(WS_KEY, r.ws);
  await mountGame(r.ws);
  return r;
}

export const lastWs = () => sessionStorage.getItem(WS_KEY) || 'ws://127.0.0.1:7779/';
export const gameMounted = () => !!mounted;

/** Show the table layer for a game socket. Falls back to a friendly panel if table/table.js is missing. */
export async function mountGame(ws) {
  const layer = document.getElementById('tableLayer');
  const app = document.getElementById('app');
  unmountGame();
  layer.hidden = false;
  layer.innerHTML = '';
  // QA #38: the screen under the table is hidden (not just inert): out of the accessibility tree and the tab order.
  // It stays in the page, so the Play setup is exactly as it was when the table closes.
  app.setAttribute('aria-hidden', 'true');
  app.inert = true;
  app.style.display = 'none';
  document.documentElement.classList.add('in-game');
  const container = document.createElement('div');
  container.style.cssText = 'position:absolute;inset:0';
  layer.appendChild(container);
  // QA3 N10: leaving the table always shows a freshly rendered Home (it used to keep the Home drawn before the game,
  // e.g. "A game is in progress · Rejoin" for a game that had ended meanwhile).
  const onExit = () => {
    unmountGame();
    if (location.hash !== '#/home') location.hash = '#/home';
    else window.dispatchEvent(new HashChangeEvent('hashchange'));
  };
  try {
    const m = await import('../table/table.js');
    if (typeof m.mountTable !== 'function') throw new Error('table.js has no mountTable()');
    const handle = m.mountTable(container, { ws, onExit });
    mounted = { handle };
    // QA #38: the address says where you are (#/game) while the table is open. Going to any other screen (browser
    // Back, a typed #/play) closes the table and shows that screen; the game keeps running (Home offers Rejoin).
    if (!location.hash.startsWith('#/game')) history.pushState({ appIdx: ((history.state && history.state.appIdx) || 0) + 1 }, '', '#/game');   // 0.3.3: with its depth, so Forward from Home opens the table again (shell.js)
  } catch (e) {
    console.warn('Game table not available:', e && e.message);
    mounted = { handle: null };
    container.appendChild(fallback(ws, onExit));
  }
}

export function unmountGame() {
  const layer = document.getElementById('tableLayer');
  const app = document.getElementById('app');
  if (mounted && mounted.handle && typeof mounted.handle.unmount === 'function') {
    try { mounted.handle.unmount(); } catch (e) { console.warn(e); }
  }
  mounted = null;
  if (layer) { layer.hidden = true; layer.innerHTML = ''; }
  if (app) { app.removeAttribute('aria-hidden'); app.inert = false; app.style.display = ''; }
  document.documentElement.classList.remove('in-game');
}

function fallback(ws, onExit) {
  let classic = '';
  try { const u = new URL(ws); classic = `http://${u.host}/play`; } catch { /* no link */ }
  const el = h(`<div class="table-fallback"><div class="panel" style="padding:34px 36px">
      <div style="width:60px;height:60px;border-radius:18px;display:grid;place-items:center;margin:0 auto 16px;background:rgba(244,184,96,.12);color:var(--accent)">${icon('swords', 'lg')}</div>
      <h2>Your game is running</h2>
      <p class="dim" style="margin:10px 0 20px">The new game table isn't installed in this build yet. The game itself started on the server
        (socket <code>${esc(ws)}</code>), so you can play it in the classic table window meanwhile.</p>
      <div class="row" style="justify-content:center">
        ${classic ? `<a class="btn primary" href="${esc(classic)}" target="_blank" rel="noopener">${icon('external', 'sm')} Open classic table</a>` : ''}
        <button class="btn danger" data-stop>${icon('close', 'sm')} End game</button>
        <button class="btn" data-home>${icon('home', 'sm')} Back to Home</button>
      </div></div></div>`);
  el.querySelector('[data-home]').onclick = onExit;
  el.querySelector('[data-stop]').onclick = async () => {
    try { await api.gameStop(); toast('Game ended.', 'good'); } catch (e) { toast(e.message, 'bad'); }
    onExit();
  };
  setTimeout(() => el.querySelector('.btn').focus(), 50);
  return el;
}

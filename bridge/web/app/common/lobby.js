// Proliferate: "Play with friends" guest side (docs/MULTIPLAYER.md). The lobby protocol to a host's room, over the home
// network (ws://<host>:7780/r/<CODE>) or the relay (wss://<relay>/g/<CODE>). Used by views/online.js and join.html
// (a plain browser on the home network). No app server calls here, so a plain browser can use it too. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.

export const QUICK_CHAT = ['Good game', 'One sec', 'Your turn', 'Good luck, have fun', 'Nice play!', 'Be right back'];
export const CODE_RE = /^[A-HJ-NP-Z2-9]{6}$/;
export const DEFAULT_PORT = 7780;
/**
 * R15 live-friends (M3): the lobby/guest protocol version (OnlineHost.PROTOCOL). Sent in the hello as "v" with the app
 * version as "app"; a host with another protocol is refused here, and the host refuses a friend with another one, each
 * with an "update to play together" message. Raise both together when a lobby or guest message changes.
 */
export const PROTOCOL = 1;

/** R15 live-friends: the message for a host whose protocol differs from ours ('' = they match). */
export function versionProblem(hostProtocol, hostApp) {
  const p = hostProtocol == null || hostProtocol === '' || !Number.isFinite(Number(hostProtocol)) ? 1 : Number(hostProtocol);   // older hosts send none: 1
  if (p === PROTOCOL) return '';
  const v = hostApp ? ` (${hostApp})` : '';
  return p > PROTOCOL
    ? `Your host's Proliferate${v} is newer than yours, so you can't play together. Update Proliferate, then join again.`
    : `Your host's Proliferate${v} is older than yours, so you can't play together. Ask your host to update, then join again.`;
}

/**
 * What a friend typed -> where to connect. A 6-letter code = online (needs a relay address); anything with a host =
 * home network: "192.168.1.20:7780/K7QP4M", "http://192.168.1.20:7780/r/K7QP4M", "192.168.1.20 K7QP4M".
 * Returns {url, code, via:'home'|'online'}; throws an Error with a friendly message.
 */
export function guestTarget(input, relay) {
  const raw = String(input || '').trim();
  if (!raw) throw new Error('Type the room code (or the address) your host gave you.');
  const plain = raw.replace(/[\s-]/g, '').toUpperCase();
  if (CODE_RE.test(plain)) {
    const base = cleanRelay(relay);
    if (!base) throw new Error('Online codes need a relay server, and none is set up. Ask your host for the home-network address (like 192.168.1.20:7780/' + plain + '), or set a relay address below.');
    return { url: `${base}/g/${plain}`, code: plain, via: 'online' };
  }
  let s = raw.replace(/^(https?|wss?):\/\//i, '');
  let code = '';
  const sp = s.split(/\s+/);
  if (sp.length > 1) { code = sp[sp.length - 1]; s = sp[0]; }
  const slash = s.indexOf('/');
  let hostPart = slash < 0 ? s : s.slice(0, slash);
  const path = slash < 0 ? '' : s.slice(slash);
  if (!code) { const m = path.match(/^\/(?:r\/)?([A-Za-z0-9]{6})\/?$/); if (m) code = m[1]; }
  code = code.toUpperCase();
  if (!CODE_RE.test(code)) throw new Error('That address has no room code. It looks like 192.168.1.20:7780/K7QP4M.');
  if (!/^[A-Za-z0-9.\-]+(:\d{1,5})?$|^\[[0-9a-fA-F:]+\](:\d{1,5})?$/.test(hostPart)) throw new Error("That doesn't look like an address. It looks like 192.168.1.20:7780/K7QP4M.");
  if (!/:\d+$/.test(hostPart)) hostPart += ':' + DEFAULT_PORT;
  return { url: `ws://${hostPart}/r/${code}`, code, via: 'home' };
}

/** "wss://relay.example.org" (no trailing slash) or '' when it isn't a ws:// or wss:// address. */
export function cleanRelay(url) {
  const u = String(url || '').trim().replace(/\/+$/, '');
  return /^wss?:\/\/[A-Za-z0-9.\-\[\]:]+(\/[A-Za-z0-9._~\-\/]*)?$/i.test(u) ? u : '';
}

/**
 * Open the lobby: {send(obj), deck(obj), ready(bool), chat(text), leave(), close(), get state()}.
 * handlers: onLobby(m), onStart(m), onDeckOk(m), onDeckError(text), onChat(m), onNotice(text), onStatus('connecting'|
 * 'open'|'reconnecting'|'closed', text), onGone(text) (refused / kicked / room closed: no more reconnects).
 * Reconnects by itself (1, 2, 4 ... 10 s) with the lobby key, so a dropped Wi-Fi or a relay blip keeps the seat.
 */
export function connectLobby(url, { room, name, key = '', app = '', ...on }) {
  let ws = null, closed = false, retry = 0, timer = 0, lobbyKey = key, opened = false, lastOk = 0, warned = false;
  const call = (f, ...a) => { try { if (typeof on[f] === 'function') on[f](...a); } catch (e) { console.warn(e); } };
  function open() {
    if (closed) return;
    call('onStatus', opened ? 'reconnecting' : 'connecting');
    try { ws = new WebSocket(url); } catch (e) { schedule(); return; }
    const my = ws;
    my.onopen = () => { send({ type: 'hello', room, name, key: lobbyKey, v: PROTOCOL, app: app || '' }); };
    my.onmessage = e => {
      if (my !== ws) return;
      let m; try { m = JSON.parse(e.data); } catch { return; }
      switch (m.type) {
        case 'lobby': {
          // R15 live-friends (M3): a host with another protocol can't play with us: say so plainly, no reconnects
          const problem = versionProblem(m.protocol, m.app);
          if (problem) { closed = true; clearTimeout(timer); try { my.close(); } catch { /* gone */ } call('onGone', problem, 'version'); break; }
          if (app && m.app && m.app !== app && !warned) { warned = true; call('onNotice', `Your host has Proliferate ${m.app}, you have ${app}. You can play together; if anything looks odd, both update.`); }
          opened = true; lastOk = Date.now(); retry = 0; if (m.key) lobbyKey = m.key; call('onStatus', 'open'); call('onLobby', m); break;
        }
        case 'start': call('onStart', m); break;
        case 'deckOk': call('onDeckOk', m); break;
        case 'deckError': call('onDeckError', m.text || m.error || 'The host refused that deck.'); break;
        case 'chat': call('onChat', m); break;
        case 'notice': call('onNotice', m.text || ''); break;
        case 'refused': case 'kicked': case 'closed': closed = true; call('onGone', m.text || m.error || 'The room closed.', m.type); break;
        case 'error': call('onNotice', m.error || m.text || 'Error'); break;
      }
    };
    my.onclose = ev => {
      if (my !== ws) return;
      if (ev && ev.code === 4000) { closed = true; call('onGone', 'You opened this room in another window.', 'replaced'); return; }
      if (ev && ev.code === 4001) { closed = true; call('onGone', 'The host closed the room.', 'closed'); return; }
      if (closed) { call('onStatus', 'closed'); return; }
      if (!opened && retry >= 2) { closed = true; call('onGone', "Couldn't reach that room. Check the code or address, and that the host is still hosting.", 'unreachable'); return; }
      schedule();
    };
  }
  function schedule() {
    if (closed) return;
    clearTimeout(timer);
    const delay = Math.min(10000, 1000 * 2 ** retry);
    retry = Math.min(retry + 1, 5);
    call('onStatus', 'reconnecting', `Reconnecting in ${Math.round(delay / 1000)} s…`);
    timer = setTimeout(open, delay);
  }
  function send(obj) { if (ws && ws.readyState === 1) { ws.send(JSON.stringify(obj)); return true; } return false; }
  open();
  return {
    send,
    deck: obj => send({ type: 'deck', ...obj }),
    ready: on2 => send({ type: 'ready', ready: !!on2 }),
    chat: text => send({ type: 'chat', text: String(text || '').slice(0, 200) }),
    leave() { send({ type: 'leave' }); closed = true; clearTimeout(timer); setTimeout(() => { try { ws && ws.close(); } catch { /* gone */ } }, 150); },
    close() { closed = true; clearTimeout(timer); try { ws && ws.close(); } catch { /* gone */ } },
    get key() { return lobbyKey; },
    get open() { return !!ws && ws.readyState === 1 && Date.now() - lastOk >= 0; },
  };
}

/** The table joins with the seat token the host gave out (common/game.js mountGame / table.js read it from here). */
export function rememberSeat(url, token) {
  try { localStorage.setItem('play.token.' + url, token); } catch { /* private mode: the table asks the lobby again */ }
}

/** One seat row's text: "Gus · Elves (Lathril)". */
export function seatLine(s) {
  const who = s.kind === 'open' ? 'Open seat' : s.name || '';
  const deck = s.deck ? `${s.deck}${s.commander ? ` (${s.commander})` : ''}` : '';
  return { who, deck };
}

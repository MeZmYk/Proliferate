// Proliferate: "Play with friends" (docs/MULTIPLAYER.md). Host a room (Forge runs the game on your PC; friends join with
// a code and bring their own deck; empty seats get an AI) or join a friend's room. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api, get, post } from '../common/api.js';
import { h, esc, icon, toast, confirmDialog, deckTitle, isDeckFile } from '../common/ui.js';
import { mountGame, gameMounted, gameState, lastWs } from '../common/game.js';
import { QUICK_CHAT, guestTarget, cleanRelay, connectLobby, rememberSeat, seatLine } from '../common/lobby.js';
import { qrSvg } from '../common/qr.js';            // R21 connect: the invite as a QR code (made here, no outside service)
import { androidApp } from '../common/platform.js';   // R21 connect: "this phone" wording when the phone app hosts
import { onlineEnabled, comingSoonHtml } from '../common/features.js';   // 2026-12-17: the public build shows "Coming soon"
const DEV = androidApp ? 'phone' : document.documentElement.classList.contains('mac') ? 'Mac' : 'PC';   // 2026-12-20 Mac app: "Mac"   // R23 shell: the app on a phone says "phone" where the PC build says "PC"
// R29 screens (m05): the phone app is also known from the server (/api/status platform, html.android), not only the UA
const onAndroid = () => androidApp || document.documentElement.classList.contains('android');
const onPhone = () => document.documentElement.classList.contains('phone');

const KEY = 'app.online';      // {name, relay, tab, join, format, deck, seats, lan, online, internet, strict, strongAi}  (R16 upnp: internet)
const SESSION = 'online.guest'; // {url, code, key, name}: a reload goes back to the same room and seat

function loadOpts() { try { return JSON.parse(localStorage.getItem(KEY) || '{}') || {}; } catch { return {}; } }
function saveOpts(o) { try { localStorage.setItem(KEY, JSON.stringify(o)); } catch { /* private mode */ } }

export async function render(view, params = {}) {
  // 2026-12-17: the public build (release.properties online=off) has no online play: no Host / Join, no requests to
  // /api/online (the server answers them with 404 "disabled" anyway); an invite deep link (#/online?join=...) lands here too
  if (!(await onlineEnabled())) {
    if (!view.isConnected) return () => {};
    view.innerHTML = comingSoonHtml();
    try { sessionStorage.removeItem(SESSION); } catch { /* private mode */ }
    return () => {};
  }
  const opts = loadOpts();
  let alive = true, poll = 0, lobby = null, restoreFetch = null;
  let info = { relayDefault: '', relayConfigured: false, lanPort: 7780, addresses: [], ready: false, hosting: false, graceSeconds: 180,
    appVersion: '', idleWarnSeconds: 120, tailscale: [] };   // R15 live-friends: version (M3), idle limit (M4), Tailscale (S8)
  let deckList = { mine: [], precons: [] };
  const relay = () => cleanRelay(opts.relay != null && opts.relay !== '' ? opts.relay : info.relayDefault);
  // 2026-12-17 house rules: the host's "Allow banned cards": off for every new room, never saved with the options
  let hostHouse = false;

  view.classList.add('wide');
  view.innerHTML = `
    <div class="page-head">
      <div><div class="eyebrow">Multiplayer</div><h1>Play with friends</h1>
        <p>One of you hosts: Forge runs the whole game on the host's ${onAndroid() ? 'phone or PC' : 'PC'}. Friends join with a room code and bring their own deck. Seats nobody takes get an AI.</p></div>
      <div class="actions"><div class="seg" role="tablist" aria-label="Host or join">
        <button type="button" role="tab" data-tab="host">Host a game</button><button type="button" role="tab" data-tab="join">Join a game</button></div></div>
    </div>
    <div id="olBody"></div>
    <details class="panel ol-settings" id="olSettings">
      <summary><b>Online rooms</b> <span class="dim small" id="olRelayState"></span></summary>
      <div class="ol-set-body">
        <label class="field">Relay server address
          <input type="url" id="olRelay" placeholder="wss://relay.example.org" spellcheck="false" autocomplete="off"></label>
        <p class="small dim" id="olRelayNote"></p>
        <div class="row"><button type="button" class="btn sm" id="olRelaySave">Save</button><button type="button" class="btn sm ghost" id="olRelayReset">Use the default</button></div>
      </div>
    </details>`;
  const body = view.querySelector('#olBody');
  const $ = s => view.querySelector(s);

  try { info = { ...info, ...(await get('/api/online/info')) }; } catch (e) {
    // R15 screens-settings: "needs a newer server" only for a server without the route (404); a server that did not
    // answer (busy, restarting) says so and offers Try again (it read "needs a newer server: Can't reach the server")
    if (!view.isConnected) return () => {};
    const old = e && e.kind === 'missing';
    body.innerHTML = `<div class="notice bad">${icon('warn')}<div>${old ? 'Play with friends needs a newer version of Proliferate.' : esc(e.message)}
      ${old ? '' : '<div style="margin-top:8px"><button type="button" class="btn sm" id="olRetry">Try again</button></div>'}</div></div>`;
    $('#olSettings').hidden = true;   // its buttons are wired only once the server has answered
    const retry = body.querySelector('#olRetry');
    if (retry) retry.onclick = () => window.dispatchEvent(new HashChangeEvent('hashchange'));   // the router draws this screen again
    return () => {};
  }
  // R15 live-friends: a failed deck list (busy server) left an empty picker with no word why; now it says so + Try again
  let deckLoadFailed = false;
  try { deckList = await api.decks(); } catch { deckLoadFailed = true; }
  const deckRetryNote = () => deckLoadFailed
    ? `<p class="small ol-bad" style="margin-top:6px">Your decks could not be loaded. <button type="button" class="btn sm" data-deck-retry>Try again</button></p>` : '';
  body.addEventListener('click', async e => {
    const b = e.target.closest('[data-deck-retry]');
    if (!b) return;
    b.disabled = true;
    try { deckList = await api.decks(); deckLoadFailed = false; } catch { deckLoadFailed = true; }
    if (!alive) return;
    const sel = body.querySelector('#olDeck, #olGDeck');
    if (sel) sel.innerHTML = deckOptions(sel.id === 'olDeck' ? opts.deck || '' : opts.guestDeck || '');
    b.closest('p').outerHTML = deckRetryNote() || '<span></span>';
  });

  // ------------------------------------------------------------------ relay setting
  function renderRelay() {
    const r = relay();
    $('#olRelay').value = opts.relay != null ? opts.relay : '';
    $('#olRelay').placeholder = info.relayDefault || 'wss://relay.example.org';
    $('#olRelayState').textContent = r ? '· online codes on' : '· online codes off';
    $('#olRelayNote').innerHTML = r
      ? `Online rooms go through <code>${esc(r)}</code>. The relay only passes messages between you and your friends; it never sees your deck files.`
      : 'No relay is set up, so online codes are off. Friends on the same home network (Wi-Fi) can still join with your address. Online codes will work once a relay address is filled in above or comes with an update.';
  }
  $('#olRelaySave').onclick = () => {
    const v = $('#olRelay').value.trim();
    if (v && !cleanRelay(v)) { toast('A relay address starts with wss:// (or ws:// for testing).', 'bad'); return; }
    opts.relay = v; saveOpts(opts); renderRelay(); renderTab(); toast(v ? 'Relay address saved' : 'Relay address cleared');
  };
  $('#olRelayReset').onclick = () => { delete opts.relay; saveOpts(opts); renderRelay(); renderTab(); };
  renderRelay();

  // ------------------------------------------------------------------ tabs
  const tabs = view.querySelectorAll('[data-tab]');
  // R18 lab (owner: screens reopen at the start): Host first on every visit; a room you are in still opens its own tab
  let tab = 'host';
  if (opts.tab) { delete opts.tab; saveOpts(opts); }
  const saved = (() => { try { return JSON.parse(sessionStorage.getItem(SESSION) || 'null'); } catch { return null; } })();
  if (saved && saved.url) tab = 'join';
  if (info.hosting) tab = 'host';
  // R22 p2p: an invite link opened in the phone app (#/online?join=ip:port/CODE, MainActivity) fills in Join
  if (params && params.join) {
    if (info.hosting || (saved && saved.url)) toast(info.hosting ? 'Close your room first, then join the other game.' : 'Leave this room first, then join the other game.');
    else { tab = 'join'; opts.join = String(params.join).slice(0, 200); saveOpts(opts); }
  }
  tabs.forEach(b => b.onclick = () => { if (lobby || (tab === 'host' && info.hosting)) { toast(tab === 'host' ? 'Close your room first.' : 'Leave the room first.'); return; } tab = b.dataset.tab; renderTab(); });
  function renderTab() {
    tabs.forEach(b => b.setAttribute('aria-selected', String(b.dataset.tab === tab)));
    clearInterval(poll); poll = 0;
    if (tab === 'host') info.hosting ? hostLobby() : hostSetup();
    else if (lobby) guestLobbyView(); else joinSetup();
  }

  // ------------------------------------------------------------------ deck picker (your own decks / precons)
  function deckOptions(selected) {
    const mine = (deckList.mine || []).filter(isDeckFile);
    const pre = (deckList.precons || []).map(p => p.name || p);
    return `<option value="">Choose a deck…</option>
      ${mine.length ? `<optgroup label="My decks">${mine.map(f => `<option value="file:${esc(f)}" ${selected === 'file:' + f ? 'selected' : ''}>${esc(deckTitle(f))}</option>`).join('')}</optgroup>` : ''}
      <optgroup label="Precons">${pre.map(n => `<option value="precon:${esc(n)}" ${selected === 'precon:' + n ? 'selected' : ''}>${esc(n)}</option>`).join('')}</optgroup>`;
  }
  const specOf = v => v.startsWith('file:') ? { file: v.slice(5) } : v.startsWith('precon:') ? { precon: v.slice(7) } : null;

  // ------------------------------------------------------------------ host: set up the room
  // R15 acceptance: the four text inputs of this view (name, chat, join name, room code) carry type="text" so app.css styles them
  function hostSetup() {
    const fmt = opts.format === 'constructed' ? 'constructed' : 'commander';
    let seats = Array.isArray(opts.seats) && opts.seats.length ? opts.seats.slice(0, 5) : (fmt === 'commander' ? ['friend', 'friend', 'ai'] : ['friend']);
    const relayOn = !!relay();
    body.innerHTML = `
      ${!info.ready ? `<div class="notice">${icon('hourglass')}<div>The card database is still loading…</div></div>` : ''}
      <div class="ol-grid">
        <section class="panel" aria-labelledby="h-olh1">
          <div class="panel-title"><h2 id="h-olh1"><span class="step-num">1</span>Your table</h2>
            <div class="seg" role="group" aria-label="Format"><button type="button" data-fmt="commander">Commander</button><button type="button" data-fmt="constructed">Constructed</button></div></div>
          <label class="field">Your name<input type="text" id="olName" maxlength="24" value="${esc(opts.name || '')}" placeholder="Host"></label>
          <label class="field" style="margin-top:12px">Your deck<select id="olDeck">${deckOptions(opts.deck || '')}</select></label>${deckRetryNote()}
          <div class="ol-seats" id="olSeats"></div>
          <div class="row" style="margin-top:10px"><button type="button" class="btn sm" id="olAddFriend">${icon('plus', 'sm')} Friend seat</button>
            <button type="button" class="btn sm" id="olAddAi">${icon('plus', 'sm')} AI seat</button><span class="dim small" id="olSeatNote"></span></div>
        </section>
        <section class="panel" aria-labelledby="h-olh2">
          <div class="panel-title"><h2 id="h-olh2"><span class="step-num">2</span>Where friends join from</h2></div>
          <label class="ol-check"><input type="checkbox" id="olLan" ${opts.lan !== false ? 'checked' : ''}><span><b>Home network</b> · friends on the same Wi-Fi or router. They type your address (shown after you open the room).</span></label>
          <label class="ol-check"><input type="checkbox" id="olOnline" ${relayOn && opts.online !== false ? 'checked' : ''} ${relayOn ? '' : 'disabled'}><span><b>Online</b> · friends anywhere, with just the room code. ${relayOn ? 'Goes through the relay; no port forwarding.' : '<span class="ol-off">Off: no relay server is set up (see Online rooms below).</span>'}</span></label>
          <label class="ol-check"><input type="checkbox" id="olNet" ${opts.internet ? 'checked' : ''}><span><b>Let friends join over the internet</b> · your router lets friends anywhere in with an invite (address and code). Nothing to set up in the router if it allows it.</span></label>
          <div class="divider"></div>
          <label class="ol-check"><input type="checkbox" id="olStrict" ${opts.strict ? 'checked' : ''}><span><b>Only format-legal decks</b> · otherwise friends' decks that break the format's rules are allowed and marked.</span></label>
          <label class="ol-check"><input type="checkbox" id="olHouse" ${hostHouse ? 'checked' : ''}><span><b>House rules: Allow banned cards</b> · everyone's own deck may use cards from the banned list (Rule 0). Friends see it in the lobby before they ready up. AI seats keep legal decks. Off again for every new room.</span></label><!-- 2026-12-17: only the host sets it; never saved -->
          <div class="row" style="margin-top:12px"><span class="small dim">AI difficulty</span>
            <div class="seg" role="group" aria-label="AI difficulty"><button type="button" data-ai="std">Standard</button><button type="button" data-ai="strong" title="Forge's look-ahead AI: finds better lines, takes longer to act">Strong</button></div></div><!-- R19 screens: same tooltip as Play setup -->
          <p class="small dim" style="margin-top:14px">Your ${onAndroid() ? 'phone' : DEV} runs the game, so keep Proliferate open until it ends. A friend whose connection drops has ${Math.round((info.graceSeconds || 180) / 60)} minutes to come back before their seat concedes.</p>
          <div class="row" style="margin-top:16px"><button type="button" class="btn primary" id="olOpen">${icon('users', 'sm')} Open the room</button></div>
          <div id="olHostErr" style="margin-top:12px"></div>
        </section>
      </div>`;
    const fmtBtns = body.querySelectorAll('[data-fmt]');
    let format = fmt, strong = !!opts.strongAi;
    const paintFmt = () => fmtBtns.forEach(b => b.setAttribute('aria-pressed', String(b.dataset.fmt === format)));
    fmtBtns.forEach(b => b.onclick = () => { format = b.dataset.fmt; paintFmt(); });
    paintFmt();
    const aiBtns = body.querySelectorAll('[data-ai]');
    const paintAi = () => aiBtns.forEach(b => b.setAttribute('aria-pressed', String((b.dataset.ai === 'strong') === strong)));
    aiBtns.forEach(b => b.onclick = () => { strong = b.dataset.ai === 'strong'; paintAi(); });
    paintAi();
    function paintSeats() {
      const el = body.querySelector('#olSeats');
      el.innerHTML = `<div class="ol-seat ol-me"><span class="ol-num">1</span><span class="ol-who">You</span><span class="dim small">host</span></div>`
        + seats.map((k, i) => `<div class="ol-seat"><span class="ol-num">${i + 2}</span>
            <div class="seg" role="group" aria-label="Seat ${i + 2}"><button type="button" data-k="friend" data-i="${i}" aria-pressed="${k === 'friend'}">${icon('users', 'sm')} Friend</button><button type="button" data-k="ai" data-i="${i}" aria-pressed="${k === 'ai'}">AI</button></div>
            <span class="dim small">${k === 'ai' ? 'Random precon' : 'Brings their own deck'}</span>
            <button type="button" class="btn sm ghost" data-rm="${i}" aria-label="Remove seat ${i + 2}" ${seats.length <= 1 ? 'disabled' : ''}>${icon('close', 'sm')}</button></div>`).join('');
      el.querySelectorAll('[data-k]').forEach(b => b.onclick = () => { seats[+b.dataset.i] = b.dataset.k; paintSeats(); });
      el.querySelectorAll('[data-rm]').forEach(b => b.onclick = () => { seats.splice(+b.dataset.rm, 1); paintSeats(); });
      const friends = seats.filter(k => k === 'friend').length;
      body.querySelector('#olSeatNote').textContent = `${seats.length + 1} players · ${friends} friend${friends === 1 ? '' : 's'}`;
      body.querySelector('#olAddFriend').disabled = body.querySelector('#olAddAi').disabled = seats.length >= 5;
    }
    body.querySelector('#olAddFriend').onclick = () => { if (seats.length < 5) seats.push('friend'); paintSeats(); };
    body.querySelector('#olAddAi').onclick = () => { if (seats.length < 5) seats.push('ai'); paintSeats(); };
    paintSeats();
    body.querySelector('#olOpen').onclick = async () => {
      const deck = body.querySelector('#olDeck').value;
      const err = body.querySelector('#olHostErr');
      err.innerHTML = '';
      if (!specOf(deck)) { err.innerHTML = `<div class="notice bad">${icon('warn')}<div>Pick your deck first.</div></div>`; return; }
      if (!seats.includes('friend')) { err.innerHTML = `<div class="notice bad">${icon('warn')}<div>Add at least one friend seat.</div></div>`; return; }
      const lan = body.querySelector('#olLan').checked, online = body.querySelector('#olOnline').checked, internet = body.querySelector('#olNet').checked;   // R16 upnp
      if (!lan && !online && !internet) { err.innerHTML = `<div class="notice bad">${icon('warn')}<div>Choose at least one way for friends to join.</div></div>`; return; }
      Object.assign(opts, { name: body.querySelector('#olName').value.trim(), format, deck, seats, lan, online, internet, strict: body.querySelector('#olStrict').checked, strongAi: strong });
      saveOpts(opts);
      hostHouse = format !== 'constructed' && body.querySelector('#olHouse').checked;   // 2026-12-17: not saved with opts
      const btn = body.querySelector('#olOpen');
      btn.disabled = true; btn.innerHTML = '<span class="spinner"></span> Opening…';
      try {
        const r = await post('/api/online/host', { name: opts.name || 'Host', format, deck: specOf(deck), seats: seats.map(k => k === 'ai' ? { kind: 'ai', deck: { random: true } } : { kind: 'friend' }),
          lan, online, internet, relay: relay(), strict: opts.strict, strongAi: strong, houseRules: hostHouse });
        if (!r || r.ok === false) throw new Error((r && r.error) || 'The room could not be opened.');
        info.hosting = true;
        if (alive) hostLobby(r);
      } catch (e) {
        err.innerHTML = `<div class="notice bad">${icon('warn')}<div>${esc(e.message)}</div></div>`;
        btn.disabled = false; btn.innerHTML = `${icon('users', 'sm')} Open the room`;
      }
    };
  }

  // ------------------------------------------------------------------ host: the lobby
  /** R21 connect: the home-network link as a QR code. A phone camera opens it (join.html, no app needed); the phone app's Join takes the same link pasted. */
  function lanQr(link) {
    if (!link) return '';
    try { return `<div class="ol-qr" title="Scan with a phone on the same Wi-Fi">${qrSvg(link, { ecl: 'M', size: 132, label: 'QR code: ' + link })}<span class="tiny dim">Scan with a phone</span></div>`; }
    catch { return ''; }
  }

  function hostLobby(first) {
    body.innerHTML = `
      <div class="ol-grid">
        <section class="panel ol-room" aria-labelledby="h-olroom">
          <div class="panel-title"><h2 id="h-olroom">Your room</h2><span class="chip" id="olFmt"></span></div>
          <label class="ol-check ol-house"><input type="checkbox" id="olHouseLive"><span><b>House rules: Allow banned cards</b> · friends see it in the lobby; changing it asks everyone to ready up again.</span></label><!-- 2026-12-17 -->
          <div class="ol-code-wrap"><div class="ol-code-label">Room code</div><div class="ol-code" id="olCode">······</div>
            <button type="button" class="btn sm ph-only m-share-code" id="olShare">${icon('external', 'sm')} Share invite</button></div><!-- R29 screens: phone only -->
          <div id="olWhere"></div>
        </section>
        <section class="panel" aria-labelledby="h-olseats">
          <div class="panel-title"><h2 id="h-olseats">At the table</h2><span class="dim small" id="olReadyNote"></span></div>
          <div class="ol-list" id="olList"></div>
          <div class="row ol-startrow" style="margin-top:16px">
            <button type="button" class="btn primary" id="olStart">${icon('play', 'sm')} Start the game</button>
            <button type="button" class="btn" id="olBack" hidden>${icon('swords', 'sm')} Back to the game</button>
            <span class="spacer"></span>
            <button type="button" class="btn danger" id="olClose">${icon('close', 'sm')} Close the room</button></div>
          <div id="olStartErr" style="margin-top:12px"></div>
          <div class="divider"></div>
          <div id="olChat"></div>
        </section>
      </div>`;
    // R29 screens (M11): on a phone Start / Close sit in a bar pinned to the bottom of the screen (mobile.css .ol-startrow)
    if (onPhone()) { body.append(body.querySelector('.ol-startrow'), body.querySelector('#olStartErr')); const m = document.getElementById('main'); if (m) m.scrollTop = 0; }   // the room code first
    let shareWhat = null;   // R29 screens: what "Share invite" sends (phone)
    body.querySelector('#olShare').onclick = async () => {
      if (!shareWhat) return;
      const lines = [`Join my Proliferate game: room ${shareWhat.code}`];
      if (shareWhat.online) lines.push(`Online: type the code ${shareWhat.code} in Play with friends › Join.`);
      if (shareWhat.invite) lines.push(`Same Wi-Fi: ${shareWhat.invite}`);
      if (shareWhat.link) lines.push(`Without the app: ${shareWhat.link}`);
      const text = lines.join('\n');
      const host = window.ProliferateHost;
      try {
        if (host && typeof host.share === 'function') { host.share('Proliferate invite', text); return; }
        if (navigator.share) { await navigator.share({ title: 'Proliferate invite', text }); return; }
        await navigator.clipboard.writeText(text); toast('Invite copied');
      } catch (e) { if (!e || e.name !== 'AbortError') toast('Could not share: copy the code instead.', 'bad'); }
    };
    const chat = chatBox(body.querySelector('#olChat'), text => post('/api/online/chat', { text }).then(paint).catch(e => toast(e.message, 'bad')));
    let lastSeats = '';
    function paint(v) {
      if (!alive || !v) return;
      if (!v.hosting) { info.hosting = false; renderTab(); return; }
      body.querySelector('#olCode').textContent = v.code;
      body.querySelector('#olFmt').textContent = v.format === 'constructed' ? 'Constructed' : 'Commander';
      { // 2026-12-17 house rules: the host's switch, live (re-sends the room with the same settings)
        const hl = body.querySelector('#olHouseLive');
        hostHouse = !!v.houseRules;
        hl.checked = hostHouse;
        hl.closest('label').hidden = v.format === 'constructed';
        hl.disabled = !!v.started;
        hl.onchange = async () => {
          hl.disabled = true;
          try {
            const r = await post('/api/online/host', { name: opts.name || 'Host', format: opts.format || v.format, deck: specOf(opts.deck),
              seats: (opts.seats || []).map(k => k === 'ai' ? { kind: 'ai', deck: { random: true } } : { kind: 'friend' }),
              lan: opts.lan !== false, online: !!opts.online, internet: !!opts.internet, relay: relay(), strict: !!opts.strict, strongAi: !!opts.strongAi, houseRules: hl.checked });
            if (!r || r.ok === false) throw new Error((r && r.error) || 'The room could not be changed.');
            paint(r);
          } catch (e) { toast(e.message, 'bad'); hl.checked = hostHouse; }
          hl.disabled = false;
        };
      }
      const w = [];
      if (v.lan && v.lan.enabled) {
        if (v.lan.error) w.push(`<div class="notice bad">${icon('warn')}<div>${esc(v.lan.error)}</div></div>`);
        else if (v.lan.invite) w.push(`<div class="ol-where"><div class="ol-where-h">${icon('home', 'sm')} Home network</div>
            ${lanQr(v.lan.link)}<div class="ol-copy"><code>${esc(v.lan.invite)}</code><button type="button" class="btn sm" data-copy="${esc(v.lan.invite)}">Copy</button></div>
            <p class="small dim ol-lan-help">${v.lan.discovery === 'on' ? 'Friends on your Wi-Fi see this game under <b>Play with friends › Join › Games on your Wi-Fi</b> and join with one tap, or type this invite there' : 'Friends on your Wi-Fi type this in <b>Play with friends › Join</b>'}, on a PC or in the Proliferate phone app. Without Proliferate they can open <code>${esc(v.lan.link)}</code> in a browser${v.lan.link ? ', or scan the QR code with a phone camera' : ''}.
            ${(v.lan.addresses || []).length > 1 ? `Other addresses of this ${onAndroid() ? 'phone' : 'PC'}: ${v.lan.addresses.slice(1).map(a => `<code>${esc(a)}</code>`).join(' ')}.` : ''}
            ${onAndroid() ? 'Your friends must be on the same Wi-Fi as this phone.' : (document.documentElement.classList.contains('mac') ? 'Your Mac may ask whether Proliferate may find devices on your local network: allow it.' : 'Windows may ask whether Proliferate may use the network: allow it on <b>private</b> networks.')}</p></div>`);
        else w.push(`<div class="notice">${icon('warn')}<div>This ${onAndroid() ? 'phone' : 'PC'} has no home-network address right now. Is it connected to Wi-Fi${onAndroid() ? '' : ' or a router'}?</div></div>`);
        // R15 live-friends (S8): Tailscale addresses (100.x) are not "home network" to Java, so they were never shown
        // (only while the friends' port listens on every network card: a failed port or a 127.0.0.1-only test bind can't be reached)
        const ts = v.lan.listening && !v.lan.error && (info.bind === '0.0.0.0' || info.bind === '::') ? (info.tailscale || [])[0] : '';
        if (ts) {
          const inv = `${ts}:${v.lan.port || info.lanPort}/${v.code}`;
          w.push(`<div class="ol-where ol-ts"><div class="ol-where-h">${icon('external', 'sm')} Tailscale</div>
            <div class="ol-copy"><code>${esc(inv)}</code><button type="button" class="btn sm" data-copy="${esc(inv)}">Copy</button></div>
            <p class="small dim">Friends in another house who share your Tailscale network join with this.${onAndroid() ? '' : (document.documentElement.classList.contains('mac') ? " If they can't connect, check that your Mac's firewall (System Settings > Network > Firewall) lets Proliferate's Java accept connections." : " If they can't connect, allow Proliferate's Java on <b>public</b> networks in Windows Firewall.")}</p></div>`);
        } else if (!(v.online && v.online.enabled) && !(v.internet && v.internet.enabled)) {
          w.push(`<p class="small dim ol-ts">Friends in another house? Until online codes are set up, both of you can install Tailscale (free, tailscale.com); its address (100.x.x.x) then shows here.</p>`);
        }
      }
      if (v.online && v.online.enabled) {
        const st = v.online.status;
        w.push(`<div class="ol-where"><div class="ol-where-h">${icon('external', 'sm')} Online</div>
          ${st === 'ready' ? `<div class="ol-copy"><code>${esc(v.code)}</code><button type="button" class="btn sm" data-copy="${esc(v.code)}">Copy</button></div>
              <p class="small dim">Friends anywhere type this code in <b>Play with friends › Join</b>.</p>`
            : `<p class="small ${st === 'error' ? 'ol-bad' : 'dim'}">${st === 'connecting' ? '<span class="spinner"></span> ' : ''}${esc(v.online.error || (st === 'connecting' ? 'Connecting to the relay…' : 'Online is off.'))}</p>`}</div>`);
      }
      if (v.internet) w.push(internetBlock(v));   // R16 upnp
      const where = body.querySelector('#olWhere');
      const html = w.join('');
      if (where.dataset.html !== html) {
        where.dataset.html = html; where.innerHTML = html;
        where.querySelectorAll('[data-copy]').forEach(b => b.onclick = () => navigator.clipboard.writeText(b.dataset.copy).then(() => toast('Copied'), () => toast('Select it and press Ctrl+C', 'bad')));
        // R16 upnp: the internet switch (and Try again) while the room is open
        const setNet = async on => {
          where.querySelectorAll('[data-net], [data-net-retry]').forEach(x => { x.disabled = true; });
          opts.internet = on; saveOpts(opts);
          try { paint(await post('/api/online/internet', { on })); } catch (e) { toast(e.message, 'bad'); refresh(); }
        };
        const sw = where.querySelector('[data-net]');
        if (sw) sw.onchange = () => setNet(sw.checked);
        const again = where.querySelector('[data-net-retry]');
        if (again) again.onclick = () => setNet(true);
      }
      const sj = JSON.stringify(v.seats);
      if (sj !== lastSeats) {
        lastSeats = sj;
        body.querySelector('#olList').innerHTML = v.seats.map(seatRow).join('');
        body.querySelectorAll('[data-kick]').forEach(b => b.onclick = async () => {
          // R15 live-friends (M4): a player in the game can be removed too (their seat concedes): an idle friend no longer stalls everyone
          const inGame = b.dataset.ingame === '1';
          if (!(await confirmDialog(inGame ? 'Remove this player from the game?' : 'Remove this player?',
            inGame ? 'Their seat concedes and the game goes on without them. They can join your next game with the code.' : 'They leave the room and can join again with the code.',
            inGame ? 'Remove from the game' : 'Remove', 'danger'))) return;
          try { paint(await post('/api/online/kick', { id: b.dataset.kick })); } catch (e) { toast(e.message, 'bad'); }
        });
      }
      const friends = v.seats.filter(s => s.kind === 'friend'), open = v.seats.filter(s => s.kind === 'open').length;
      const notReady = friends.filter(s => !s.ready).length;
      body.querySelector('#olReadyNote').textContent = `${friends.length} joined${open ? ` · ${open} open (AI if nobody comes)` : ''}${notReady ? ` · ${notReady} not ready` : ''}`;
      body.querySelector('#olStart').hidden = !!v.started;
      shareWhat = { code: v.code, invite: (v.lan && v.lan.invite) || (v.internet && v.internet.invite) || '', link: (v.lan && v.lan.link) || '', online: !!(v.online && v.online.enabled && v.online.status === 'ready') };
      body.querySelector('#olBack').hidden = !v.started;
      chat.set(v.chat || []);
    }
    async function refresh() { try { paint(await get('/api/online/lobby')); } catch { /* next poll */ } }
    /**
     * R16 upnp: "Let friends join over the internet". The router forwards the friends' port (UPnP / NAT-PMP, Upnp.java);
     * the invite is address:port/CODE, joined like a home-network address. Plain words for each outcome.
     */
    function internetBlock(v) {
      const n = v.internet, on = !!n.enabled, st = on ? n.status : 'off', port = n.port || info.lanPort;
      const sw = `<label class="ol-check"><input type="checkbox" data-net ${on ? 'checked' : ''}><span><b>Let friends join over the internet</b>${on ? '' : ' · your router lets friends anywhere in with an invite.'}</span></label>`;
      const retry = '<div class="row" style="margin-top:8px"><button type="button" class="btn sm" data-net-retry>Try again</button></div>';
      let inner = '';
      if (st === 'opening') inner = `<p class="small ol-net-note"><span class="spinner"></span><span>Asking your router to let friends in…</span></p>`;   // R17 finish: aligned like the notes below
      else if (st === 'ready' && n.invite) inner = `<div class="ol-copy"><code>${esc(n.invite)}</code><button type="button" class="btn sm" data-copy="${esc(n.invite)}">Copy</button></div>
          <p class="small dim">Friends can join with this invite: they paste it in <b>Play with friends › Join</b>. Without Proliferate they can open <code>${esc(n.link)}</code> in a browser.
          ${onAndroid() ? '' : (document.documentElement.classList.contains('mac') ? 'The first time, your Mac may ask whether Proliferate may use the network: allow it.' : 'The first time, Windows may ask whether Proliferate may use the network: allow it.')}</p>`;
      // R17 finish: these three are advice, not failures of the app: dim text with a warn icon instead of red
      else if (st === 'refused') inner = `<p class="small ol-net-note">${icon('warn', 'sm')}<span>Your router didn't allow it. Turn on UPnP in your router, forward port ${esc(String(port))}, or use Tailscale.</span></p>${retry}`;
      else if (st === 'noRouter') inner = `<p class="small ol-net-note">${icon('warn', 'sm')}<span>Your router didn't answer, so friends can't reach this ${onAndroid() ? 'phone' : DEV} directly. Turn on UPnP in your router, forward port ${esc(String(port))}, or use Tailscale.</span></p>${retry}`;
      else if (st === 'shared') inner = `<p class="small ol-net-note">${icon('warn', 'sm')}<span>Your internet provider shares your address, so friends can't reach this ${onAndroid() ? 'phone' : DEV} directly. Use Tailscale, or online room codes once they're available.</span></p>`;
      else if (st === 'error') inner = `<p class="small ol-bad">${esc(n.error || "The friends' port could not open.")}</p>${retry}`;
      return `<div class="ol-where"><div class="ol-where-h">${icon('external', 'sm')} Internet</div>${sw}${inner}</div>`;
    }
    body.querySelector('#olStart').onclick = async () => {
      const err = body.querySelector('#olStartErr');
      err.innerHTML = '';
      const go = async force => {
        const g = await gameState();
        if (g.kind === 'running' && !(await confirmDialog('End the current game?', `A game is in progress on this ${onAndroid() ? 'phone' : DEV}. Starting the room's game ends it.`, 'End it and start', 'danger'))) return;
        const r = await post('/api/online/start', { force });
        if (r && r.notReady && !force) {
          if (await confirmDialog('Start anyway?', `${r.error} An AI takes the seats of friends who aren't ready.`, 'Start anyway')) return go(true);
          return;
        }
        if (!r || r.ok === false || !r.ws) throw new Error((r && r.error) || 'The game did not start.');
        paint(r);
        await mountGame(r.ws);
        gameState().catch(() => {});   // R15 live-friends: remembers this game's socket for Back to the game / Rejoin (lastWs)
      };
      try { await go(false); } catch (e) { err.innerHTML = `<div class="notice bad">${icon('warn')}<div>${esc(e.message)}</div></div>`; }
    };
    // R15 live-friends: ask the server first: lastWs() fell back to the default port (ws://127.0.0.1:7779/) because the
    // room's game was never remembered, so on another port "Back to the game" hung at "Connecting…"
    body.querySelector('#olBack').onclick = async () => { await gameState().catch(() => null); mountGame(lastWs()); };
    body.querySelector('#olClose').onclick = async () => {
      const v = await get('/api/online/lobby').catch(() => null);
      const text = v && v.started ? 'The game with your friends ends too.' : 'Friends in the lobby are told the room closed.';
      if (!(await confirmDialog('Close the room?', text, 'Close the room', 'danger'))) return;
      try { await post('/api/online/stop', {}); } catch (e) { toast(e.message, 'bad'); }
      info.hosting = false; renderTab();
    };
    if (first) paint(first);
    refresh();
    poll = setInterval(() => { if (!document.hidden && !gameMounted()) refresh(); }, 1500);
  }

  function seatRow(s) {
    const { who, deck } = seatLine(s);
    const badges = [];
    if (s.kind === 'host') badges.push('<span class="chip">Host</span>');
    if (s.kind === 'ai') badges.push('<span class="chip">AI</span>');
    if (s.kind === 'friend') {
      badges.push(s.inGame ? '<span class="chip ol-good">Playing</span>' : s.ready ? `<span class="chip ol-good">${icon('check', 'sm')} Ready</span>` : '<span class="chip ol-wait">Not ready</span>');
      // R15 live-friends (M4): how long the game has waited for this friend; idle past the limit = a warning
      if (s.inGame && typeof s.deciding === 'number' && s.deciding >= 10) {
        const idle = s.deciding >= (info.idleWarnSeconds || 120);
        badges.push(`<span class="chip ${idle ? 'ol-warn' : 'ol-wait'}" title="${idle ? 'Not answering for a while: you can remove them from the game' : 'The game is waiting for their decision'}">${idle ? icon('warn', 'sm') + ' Idle' : 'Deciding'} ${Math.floor(s.deciding / 60)}:${String(s.deciding % 60).padStart(2, '0')}</span>`);
      }
      // R15 live-friends (M3): a friend on another app version (same protocol, so they can play)
      if (s.app && info.appVersion && s.app !== info.appVersion) badges.push(`<span class="chip ol-warn" title="You have Proliferate ${esc(info.appVersion)}">Proliferate ${esc(s.app)}</span>`);
      if (s.via) badges.push(`<span class="chip">${s.via === 'online' ? 'Online' : s.via === 'internet' ? 'Internet' : 'Home network'}</span>`);   // R16 upnp: internet
      if (s.connected === false && !s.inGame) badges.push('<span class="chip ol-wait">Away</span>');
      if (s.legality) badges.push(`<span class="chip ol-warn" title="${esc(s.legality)}">${icon('warn', 'sm')} Not format-legal</span>`);
    }
    if (s.banned) badges.push(`<span class="chip ol-warn" title="${esc(s.banned)}">Banned cards (house rules)</span>`);   // 2026-12-17
    return `<div class="ol-row ${s.kind === 'open' ? 'ol-open' : ''} ${s.you ? 'ol-you' : ''}">
      <span class="ol-num">${s.seat}</span>
      <div class="ol-main"><div class="ol-who">${esc(who)}${s.you ? ' <span class="dim small">(you)</span>' : ''}</div>
        <div class="dim small">${s.kind === 'open' ? 'Waiting for a friend…' : esc(deck || (s.kind === 'friend' ? 'Choosing a deck…' : ''))}</div></div>
      <div class="ol-badges">${badges.join('')}</div>
      ${s.id ? `<button type="button" class="btn sm ghost" data-kick="${esc(s.id)}" data-ingame="${s.inGame ? 1 : 0}" aria-label="Remove ${esc(who)}${s.inGame ? ' from the game' : ''}">${icon('close', 'sm')}</button>` : ''}
    </div>`;
  }

  function chatBox(el, onSend) {
    el.innerHTML = `<div class="ol-chat-h small dim">Chat</div><div class="ol-chat-log" aria-live="polite"></div>
      <div class="ol-quick">${QUICK_CHAT.map(q => `<button type="button" class="btn sm" data-q="${esc(q)}">${esc(q)}</button>`).join('')}</div>
      <form class="row ol-chat-form"><input type="text" maxlength="200" placeholder="Say something…" aria-label="Chat message"><button class="btn sm" type="submit">Send</button></form>`;
    const log = el.querySelector('.ol-chat-log');
    let shown = '';
    el.querySelectorAll('[data-q]').forEach(b => b.onclick = () => onSend(b.dataset.q));
    el.querySelector('form').onsubmit = e => { e.preventDefault(); const i = el.querySelector('input'); if (i.value.trim()) onSend(i.value.trim()); i.value = ''; };
    return {
      set(list) {
        const key = JSON.stringify(list.map(c => c.at));
        if (key === shown) return;
        shown = key;
        log.innerHTML = list.length ? list.map(c => `<div><b>${esc(c.from)}</b> ${esc(c.text)}</div>`).join('') : '<div class="dim small">No messages yet.</div>';
        log.scrollTop = log.scrollHeight;
      },
    };
  }

  // ------------------------------------------------------------------ join
  function joinSetup(prefill) {
    const r = relay();
    body.innerHTML = `
      <div class="ol-grid">
        <section class="panel" aria-labelledby="h-olj">
          <div class="panel-title"><h2 id="h-olj">Join a friend's room</h2></div>
          <label class="field">Your name<input type="text" id="olJName" maxlength="24" value="${esc(opts.name || '')}" placeholder="Friend" spellcheck="false" autocomplete="nickname"></label>
          <label class="field" style="margin-top:12px">Room code or address
            <input type="text" id="olJCode" value="${esc(prefill || opts.join || '')}" placeholder="${onPhone() ? (r ? 'Code, or paste an invite' : 'Paste the invite') : r ? 'K7QP4M  or  192.168.1.20:7780/K7QP4M' : '192.168.1.20:7780/K7QP4M'}" spellcheck="false" autocomplete="off" autocapitalize="characters" autocorrect="off"></label>
          <p class="small dim ol-join-hint">${r ? 'A 6-letter code joins online. An address joins over your home network.' : 'Online codes are off (no relay set up): pick a game on your Wi-Fi below, or ask your host for their home-network address.'}</p>
          <div class="row" style="margin-top:12px"><button type="button" class="btn primary" id="olJoin">${icon('users', 'sm')} Join</button></div>
          <div id="olJoinErr" style="margin-top:12px"></div>
          <div class="ol-lan" aria-labelledby="h-ollan"><h3 id="h-ollan">Games on your Wi-Fi</h3>
            <div id="olLanList" aria-live="polite"><p class="small dim">Looking for games on your Wi-Fi…</p></div></div>
        </section>
        <section class="panel ol-help" data-m-fold aria-labelledby="h-olhow"><div class="panel-title"><h2 id="h-olhow">How it works</h2></div>
          <ol class="small dim"><li>Your host opens a room and tells you the code.</li><li>You pick one of your decks; its list goes to the host's Proliferate, which checks it.</li>
          <li>When everyone is ready the host starts. You see only your own hand; Forge on the host's ${onAndroid() ? 'phone or PC' : 'PC'} runs every rule.</li></ol></section>
      </div>`;
    body.querySelector('#olJoin').onclick = () => {
      const err = body.querySelector('#olJoinErr');
      err.innerHTML = '';
      let t;
      try { t = guestTarget(body.querySelector('#olJCode').value, relay()); } catch (e) { err.innerHTML = `<div class="notice bad">${icon('warn')}<div>${esc(e.message)}</div></div>`; return; }
      opts.name = body.querySelector('#olJName').value.trim(); opts.join = body.querySelector('#olJCode').value.trim(); saveOpts(opts);
      startGuest(t.url, t.code, opts.name || 'Friend', '');
    };
    body.querySelector('#olJCode').addEventListener('keydown', e => { if (e.key === 'Enter') body.querySelector('#olJoin').click(); });
    // R30 screens (m15): on a phone, typing the code keeps the Join button in view above the keyboard
    if (onPhone()) {
      const keep = () => { const b = body.querySelector('#olJoin'); if (b && document.activeElement && document.activeElement.id === 'olJCode') b.scrollIntoView({ block: 'nearest' }); };
      const vv = window.visualViewport;
      body.querySelector('#olJCode').addEventListener('focus', () => { setTimeout(keep, 350); setTimeout(keep, 800); });
      if (vv) { vv.addEventListener('resize', keep); const off = () => vv.removeEventListener('resize', keep); window.addEventListener('hashchange', off, { once: true }); }
    }
    scanLan();
  }

  /**
   * R22 p2p: "Games on your Wi-Fi". Rooms open on this network answer LanDiscovery (GET /api/online/discover asks); one
   * tap fills in the invite and joins. Asks every 3 s while this Join form is on screen.
   */
  function scanLan() {
    clearInterval(poll);
    const paintLan = games => {
      const box = body.querySelector('#olLanList');
      if (!box) return false;
      if (!games.length) {
        box.innerHTML = `<p class="small dim">No open games found on this Wi-Fi yet. When a friend opens a room (Host a game, with <b>Home network</b> on), it shows up here.</p>`;
        return true;
      }
      box.innerHTML = `<ul class="ol-lan-list">${games.map(g => {
        const what = [g.format === 'constructed' ? 'Constructed' : 'Commander',
          g.started ? 'playing now' : g.open ? `${g.open} seat${g.open === 1 ? '' : 's'} open` : 'no open seat'].join(' · ');
        const off = !g.compatible ? 'needs the same Proliferate version' : '';
        return `<li><span class="ol-lan-who"><b>${esc(g.name)}</b><span class="small dim">${esc(what)}${off ? ' · ' + esc(off) : ''} · <code>${esc(g.invite)}</code></span></span>
          <button type="button" class="btn sm primary" data-inv="${esc(g.invite)}" ${off ? 'disabled' : ''}>${icon('users', 'sm')} Join</button></li>`;
      }).join('')}</ul>`;
      box.querySelectorAll('[data-inv]').forEach(b => b.onclick = () => {
        const code = body.querySelector('#olJCode');
        if (!code) return;
        code.value = b.dataset.inv;
        body.querySelector('#olJoin').click();
      });
      return true;
    };
    let busy = false;
    const ask = async () => {
      if (busy || !alive || document.hidden || lobby || tab !== 'join' || !body.querySelector('#olLanList')) return;
      busy = true;
      try { const r = await get('/api/online/discover'); if (alive && !lobby && !paintLan(Array.isArray(r.games) ? r.games : [])) clearInterval(poll); }
      catch (e) { if (e && e.kind === 'missing') { clearInterval(poll); body.querySelector('.ol-lan')?.remove(); } /* else busy: the next try */ }
      finally { busy = false; }
    };
    ask();
    poll = setInterval(ask, 3000);
  }

  // ------------------------------------------------------------------ guest: the lobby
  let gState = null;
  function startGuest(url, code, name, key) {
    clearInterval(poll); poll = 0;   // R22 p2p: the Wi-Fi scan of the Join form
    gState = { url, code, name, lobby: null, deck: null, deckErr: '', status: 'connecting', statusText: '', chat: [] };
    try { sessionStorage.setItem(SESSION, JSON.stringify({ url, code, name, key })); } catch { /* ignore */ }
    lobby = connectLobby(url, {
      room: code, name, key, app: info.appVersion || '',   // R15 live-friends (M3)
      onStatus: (st, text) => { gState.status = st; gState.statusText = text || ''; if (alive && tab === 'join') paintGuest(); },
      onLobby: m => {
        gState.lobby = m; gState.chat = m.chat || [];
        try { sessionStorage.setItem(SESSION, JSON.stringify({ url, code, name, key: m.key })); } catch { /* ignore */ }
        if (alive && tab === 'join') { if (body.querySelector('#olGList')) paintGuest(); else guestLobbyView(); }   // keep the deck choice and a half-typed message
      },
      onDeckOk: m => { gState.deck = m; gState.deckErr = ''; gState.sending = false; paintGuest(); toast(`${m.name} is ready to go`, 'good'); },
      onDeckError: t => { gState.deckErr = t; gState.sending = false; paintGuest(); },
      onChat: m => { gState.chat.push(m); if (gState.chat.length > 40) gState.chat.shift(); paintGuest(); },
      onNotice: t => toast(t),
      onStart: m => {
        rememberSeat(url, m.token);
        guardStatus();
        if (gameMounted()) return;   // the lobby reconnected during the game: the table is already up
        toast(`The game is starting: you're seat ${m.seat}`, 'good');
        mountGame(url);
      },
      onGone: (text, why) => {
        lobby = null;
        try { sessionStorage.removeItem(SESSION); } catch { /* ignore */ }
        if (!alive) return;
        tab = 'join';
        renderTab();
        const err = body.querySelector('#olJoinErr');
        if (err) err.innerHTML = `<div class="notice ${why === 'closed' ? '' : 'bad'}">${icon('warn')}<div>${esc(text)}</div></div>`;
      },
    });
    guestLobbyView();
  }

  function guestLobbyView() {
    if (!gState) { joinSetup(); return; }
    body.innerHTML = `
      <div class="ol-grid">
        <section class="panel" aria-labelledby="h-olg">
          <div class="panel-title"><h2 id="h-olg">Room <span class="ol-code sm">${esc(gState.code)}</span></h2><span class="small dim" id="olGStatus"></span></div>
          <div class="ol-list" id="olGList"><div class="row dim"><span class="spinner"></span> Connecting to the room…</div></div>
          <div class="divider"></div>
          <div id="olGChat"></div>
        </section>
        <section class="panel" aria-labelledby="h-olgd">
          <div class="panel-title"><h2 id="h-olgd"><span class="step-num">1</span>Your deck</h2><span class="chip" id="olGFmt"></span></div>
          <label class="field">Deck<select id="olGDeck">${deckOptions(opts.guestDeck || '')}</select></label>${deckRetryNote()}
          <div class="row" style="margin-top:10px"><button type="button" class="btn" id="olGSend">${icon('check', 'sm')} Use this deck</button></div>
          <div id="olGDeckNote" style="margin-top:12px"></div>
          <div class="divider"></div>
          <div id="olGHouse"></div><!-- 2026-12-17: the host's house rules, seen before ready -->
          <div class="panel-title"><h2><span class="step-num">2</span>Ready?</h2></div>
          <div class="row"><button type="button" class="btn primary" id="olGReady">I'm ready</button><button type="button" class="btn" id="olGBack" hidden>${icon('swords', 'sm')} Back to the game</button>
            <span class="spacer"></span><button type="button" class="btn danger" id="olGLeave">Leave</button></div>
          <p class="small dim" style="margin-top:12px">Your deck list is sent to the host's Proliferate when you press <b>Use this deck</b>; nothing else from your ${onAndroid() ? 'phone' : DEV} is shared.</p>
        </section>
      </div>`;
    gState.chatBox = chatBox(body.querySelector('#olGChat'), text => lobby && lobby.chat(text));
    body.querySelector('#olGSend').onclick = async () => {
      const v = body.querySelector('#olGDeck').value;
      const spec = specOf(v);
      if (!spec) { gState.deckErr = 'Choose a deck first.'; paintGuest(); return; }
      opts.guestDeck = v; saveOpts(opts);
      gState.sending = true; gState.deckErr = ''; paintGuest();
      try {
        if (spec.precon) lobby.deck({ precon: spec.precon });
        else {
          const f = await api.deckFile(spec.file);
          if (!f || f.error || !f.text) throw new Error((f && f.error) || 'Could not read that deck.');
          lobby.deck({ name: deckTitle(spec.file), text: f.text, commanders: f.commanders || [] });
        }
      } catch (e) { gState.sending = false; gState.deckErr = e.message; paintGuest(); }
    };
    body.querySelector('#olGReady').onclick = () => {
      const me = gState.lobby && gState.lobby.seats.find(s => s.you);
      if (lobby) lobby.ready(!(me && me.ready));
    };
    body.querySelector('#olGBack').onclick = () => mountGame(gState.url);
    body.querySelector('#olGLeave').onclick = async () => {
      if (!(await confirmDialog('Leave the room?', 'Your seat goes to someone else (or an AI).', 'Leave', 'danger'))) return;
      if (lobby) lobby.leave();
      lobby = null; gState = null;
      try { sessionStorage.removeItem(SESSION); } catch { /* ignore */ }
      renderTab();
    };
    paintGuest();
  }

  function paintGuest() {
    if (!alive || !gState || tab !== 'join' || !body.querySelector('#olGList')) return;
    const L = gState.lobby;
    const st = body.querySelector('#olGStatus');
    st.textContent = gState.status === 'open' ? (L ? `Host: ${L.host}` : '') : gState.status === 'reconnecting' ? (gState.statusText || 'Reconnecting…') : 'Connecting…';
    if (L) {
      body.querySelector('#olGList').innerHTML = L.seats.map(seatRow).join('');
      body.querySelector('#olGFmt').textContent = L.format === 'constructed' ? 'Constructed' : 'Commander';
      const me = L.seats.find(s => s.you) || {};
      const ready = body.querySelector('#olGReady');
      ready.textContent = me.ready ? 'Not ready' : "I'm ready";
      ready.className = me.ready ? 'btn' : 'btn primary';
      ready.disabled = !me.deck || !!me.inGame;
      body.querySelector('#olGBack').hidden = !(L.started || me.inGame);
      body.querySelector('#olGHouse').innerHTML = L.houseRules   // 2026-12-17
        ? `<div class="notice warn" role="note">${icon('warn')}<div><b>House rules: banned cards allowed.</b> The host allows cards from the banned list in everyone's own deck for this game. Ready up only if that is fine with you.</div></div>` : '';
    }
    const note = body.querySelector('#olGDeckNote');
    note.innerHTML = gState.sending ? '<div class="row dim"><span class="spinner"></span> The host is checking your deck…</div>'
      : gState.deckErr ? `<div class="notice bad">${icon('warn')}<div>${esc(gState.deckErr)}</div></div>`
      : gState.deck ? `<div class="notice good">${icon('check')}<div><b>${esc(gState.deck.name)}</b>${gState.deck.commander ? ` · ${esc(gState.deck.commander)}` : ''} · ${gState.deck.cards} cards${gState.deck.legality ? `<br><span class="small">Not format-legal: ${esc(gState.deck.legality)}. The host allows it.</span>` : ''}${gState.deck.banned ? `<br><span class="small">${esc(gState.deck.banned)}</span>` : ''}</div></div>` : '';
    if (gState.chatBox) gState.chatBox.set(gState.chat || []);
  }

  /**
   * The table asks this computer's own server whether "its" game still exists after a few failed reconnects, and shows
   * "This game has ended" when not. A friend's game runs on the host, so while the room is open that question is not
   * asked here (the host's socket says "ended" itself). See the note for table.js in docs/MULTIPLAYER.md.
   */
  function guardStatus() {
    if (restoreFetch) return;
    const orig = window.fetch;
    window.fetch = function (input, init) {
      const u = typeof input === 'string' ? input : input && input.url;
      if (gameMounted() && typeof u === 'string' && /(^|\/\/[^/]+)\/api\/game\/status/.test(u) && !/^https?:\/\/(?!127\.0\.0\.1|localhost)/.test(u)) {
        return Promise.resolve(new Response('{}', { status: 503, headers: { 'Content-Type': 'application/json' } }));
      }
      return orig.call(this, input, init);
    };
    restoreFetch = () => { window.fetch = orig; restoreFetch = null; };
  }

  renderTab();
  // a reload while in a friend's room: back into it (and to the table, if the game is on)
  if (!lobby && saved && saved.url && !info.hosting) startGuest(saved.url, saved.code, saved.name || opts.name || 'Friend', saved.key || '');

  return () => {
    alive = false;
    clearInterval(poll);
    // leaving this screen keeps a room you host open (the lobby is on the server); a friend's lobby connection closes
    // unless their game is on (the table keeps its own connection), and the seat waits for a reload
    if (lobby && !gameMounted()) { lobby.close(); lobby = null; }
    if (restoreFetch && !gameMounted()) restoreFetch();
  };
}

// Proliferate: settings mirror (Round 9). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//
// The app keeps its settings in this page's localStorage, which belongs to ONE browser profile. The desktop app window
// now opens in its own profile (so the browser's autoplay switch applies and the music starts without a click; see
// ProliferateMain.Launcherless), whose localStorage starts empty. So the server keeps a copy of the app's keys on disk
// (Documents\Proliferate\prefs.json, GET/POST /api/prefs, AppServer.Prefs) and this script:
//   1. at load, BEFORE any app module reads localStorage: copies the saved settings in when this profile has none of
//      the app's keys; sends this profile's
//      keys when the server has none (this also creates prefs.json, which tells the launcher the own profile is safe);
//      when both have keys, the newer side wins per key (the server copy when it changed since this profile last
//      synced, else this profile) and keys only one side has are kept.
//   2. then mirrors every change: every few seconds, and on pagehide / hidden (sendBeacon).
// Only the app's own keys (app.* play.* stackwise.* tw.* updates.*) and never caches or per-game session data.
// window.__prefsync = {state, restored, pushed, ...} for tests. A server without /api/prefs (or a --quiet test server
// without --prefs): nothing happens.
// R24 final: the request at load is no longer synchronous (a stalled loopback, e.g. a busy phone, showed a blank page
// until it returned). index.html starts the app (shell.js) once window.__prefsReady settles: when the answer is in and
// merged, or after WAIT ms at most; then the app starts with this profile's own settings (or the defaults), and a late
// answer is still merged into localStorage (seen at the next start) before mirroring begins.
(function () {
  'use strict';
  var API, WAIT = 1500, ready;
  window.__prefsReady = new Promise(function (r) { ready = r; });
  try { API = new URL('../../api/prefs', document.currentScript && document.currentScript.src || location.href).href; } catch (e) { ready('off'); return; }
  var KEY_OK = /^(app|play|stackwise|tw|updates)\.[A-Za-z0-9_.\-]{1,100}$/;
  // caches and per-game / per-tab data: rebuilt by the app, never mirrored
  var SKIP = /^(stackwise\.(cards|img)\.|tw\.(img|picmiss|log|outTurn)\.|play\.token\.|stackwise\.(lastWs|sessionCounted|prefsync)(\.|$))/;
  var MARK = 'stackwise.prefsync.at';   // savedAt of the server copy this profile last matched (not mirrored itself)
  var MAX_VALUE = 512 * 1024;
  var info = (window.__prefsync = { state: 'starting', restored: 0, pushed: 0, merged: 0 });

  function appKey(k) { return typeof k === 'string' && KEY_OK.test(k) && !SKIP.test(k); }
  function snapshot() {
    var o = {};
    try {
      for (var i = 0; i < localStorage.length; i++) {
        var k = localStorage.key(i);
        if (!appKey(k)) continue;
        var v = localStorage.getItem(k);
        if (v != null && v.length <= MAX_VALUE) o[k] = v;
      }
    } catch (e) { /* storage blocked */ }
    return o;
  }
  function count(o) { return Object.keys(o).length; }
  function diff(from, to) {   // what to send so a copy equal to `from` becomes `to`
    var set = {}, remove = [], n = 0, k;
    for (k in to) if (Object.prototype.hasOwnProperty.call(to, k) && from[k] !== to[k]) { set[k] = to[k]; n++; }
    for (k in from) if (Object.prototype.hasOwnProperty.call(from, k) && !Object.prototype.hasOwnProperty.call(to, k)) { remove.push(k); n++; }
    return n ? { set: set, remove: remove } : null;
  }
  function mark(savedAt) { if (savedAt) try { localStorage.setItem(MARK, String(savedAt)); } catch (e) { /* ignore */ } }

  // ---------------------------------------------------------------- 1. at load (asynchronous, R24 final)
  var done = false;
  var timer = setTimeout(function () { info.late = true; ready('timeout'); }, WAIT);
  function answered(server) {
    if (done) return;
    done = true;
    clearTimeout(timer);
    if (!server || !server.ok) { info.state = 'off'; ready('off'); return; }
    start(server);
    ready(info.state);
  }
  try {
    var x = new XMLHttpRequest();
    x.open('GET', API, true);
    x.timeout = 20000;   // a late answer is still used (see above); after 20 s: no mirroring this session
    x.onload = function () { var s = null; try { if (x.status === 200) s = JSON.parse(x.responseText); } catch (e) { /* not JSON */ } answered(s); };
    x.onerror = x.ontimeout = x.onabort = function () { answered(null); };
    x.send();
  } catch (e) { answered(null); }

  function start(server) {
  var remote = {};
  for (var rk in server.keys || {}) if (appKey(rk) && typeof server.keys[rk] === 'string') remote[rk] = server.keys[rk];
  var local = snapshot();
  var lastMark = Number((function () { try { return localStorage.getItem(MARK); } catch (e) { return 0; } })()) || 0;
  var serverNewer = !lastMark || Number(server.savedAt || 0) > lastMark;
  var k2;
  try {
    if (count(local) === 0 && count(remote) > 0) {
      for (k2 in remote) { localStorage.setItem(k2, remote[k2]); info.restored++; }
      mark(server.savedAt);
      info.state = 'restored';
    } else if (count(local) > 0 && count(remote) > 0) {
      for (k2 in remote) {
        if (!(k2 in local) || (serverNewer && local[k2] !== remote[k2])) { localStorage.setItem(k2, remote[k2]); info.merged++; }
      }
      info.state = 'merged';
    } else {
      info.state = count(local) ? 'pushing' : 'empty';
    }
  } catch (e) { info.state = 'error'; info.error = String(e && e.message || e); }

  // what the server holds (as far as we know); the first push below brings it in step with this profile
  var known = server.exists ? remote : null;

  function send(body, beacon) {
    var text = JSON.stringify(body);
    if (beacon && navigator.sendBeacon && text.length < 60000) {
      try { if (navigator.sendBeacon(API, new Blob([text], { type: 'text/plain;charset=UTF-8' }))) return Promise.resolve({ ok: true }); } catch (e) { /* fall back */ }
    }
    return fetch(API, { method: 'POST', body: text, headers: { 'Content-Type': 'text/plain;charset=UTF-8' }, keepalive: text.length < 60000 })
      .then(function (r) { return r.ok ? r.json() : { ok: false }; });
  }

  var busy = false;
  function sync(beacon) {
    if (busy && !beacon) return;
    var now = snapshot();
    var d = known ? diff(known, now) : { set: now, remove: [] };   // no prefs.json yet: create it (even if empty)
    if (!d) return;
    busy = true;
    var sent = now;
    var p = send(d, beacon).then(function (r) {
      if (r && r.ok) {
        known = sent;
        info.pushed += count(d.set) + d.remove.length;
        if (r.savedAt) mark(r.savedAt);
      }
    }, function () { /* server gone: try again on the next tick */ });
    if (beacon) known = sent;   // the page is going away: assume it arrived
    p.then(function () { busy = false; }, function () { busy = false; });
  }

  sync(false);
  setInterval(function () { sync(false); }, 3000);
  addEventListener('pagehide', function () { sync(true); });
  document.addEventListener('visibilitychange', function () { if (document.visibilityState === 'hidden') sync(true); });
  }
})();

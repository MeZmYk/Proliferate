// Proliferate: automatic update notices (new cards from Forge, new app versions) and the Settings "App updates"
// panel. Server side: AppUpdate.java, GET/POST /api/update/... (docs/APP-API.md "Automatic updates"). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { get, post, askAgainIn } from './api.js';
import { esc, icon, toast, dialog, confirmDialog, announce } from './ui.js';
import { gameMounted } from './game.js';
import { allowLeave } from './leaveguard.js';
import { sessionCount, YOUTUBE_CHANNEL_URL } from './store.js';   // 2026-12-20: + the channel (What's new)   // R15 shell-polish: no card reminder in a stranger's first minutes

const SEEN_KEY = 'updates.dismissed';   // notice keys the player closed ("Later"): shown again only for something newer
const plural = (n, w) => `${n} ${w}${n === 1 ? '' : 's'}`;
const day = iso => { try { return new Date(iso).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' }); } catch { return iso || ''; } };

function seen() { try { return JSON.parse(localStorage.getItem(SEEN_KEY) || '[]'); } catch { return []; } }
function dismiss(key) {
  try { localStorage.setItem(SEEN_KEY, JSON.stringify([...seen().filter(k => k !== key), key].slice(-30))); } catch { /* private mode */ }
}

export const getUpdateStatus = () => get('/api/update/status');

/**
 * 0.3.3 (hunt): the room an app update takes: the zip, the unpacked app and the updater's own copy, about four times the
 * download (119 MB came to 485 MB). app.needBytes from the server wins; app.freeBytes = what the app's drive has left.
 */
export function updateSpace(app = {}) {
  const MB = 1024 * 1024, size = (app.latest && app.latest.size) || 0;
  const need = app.needBytes > 0 ? app.needBytes : Math.max(500 * MB, Math.ceil(size * 4.1 / (50 * MB)) * 50 * MB);
  const known = typeof app.freeBytes === 'number' && app.freeBytes >= 0;
  const mb = n => `${Math.round(n / MB)} MB`;
  return { need, short: known && app.freeBytes < need, text: `needs about ${mb(need)} free`, freeText: known ? mb(app.freeBytes) : '' };
}
/** 0.3.3 (hunt): the last update's result, until the player says OK here or in Settings: {key, ok, title, text}, or null. */
export function updateResult(app = {}) {
  const res = app.lastResult;
  if (!res || seen().includes('result:' + res.id)) return null;
  const to = res.to || 'the new version';
  return res.ok ? { key: 'result:' + res.id, ok: true, title: `Updated to ${to}`, text: `Proliferate was updated to ${to}.` }
    : { key: 'result:' + res.id, ok: false, title: `Update to ${to} undone`, text: `The update to ${to} did not work, so your previous version was put back. ${res.error || ''}`.trim() };
}

/** Very small Markdown for release notes: headings, bullets, **bold**, `code`, paragraphs. Escaped first. */
export function notesHtml(md) {
  const inline = s => esc(s).replace(/\*\*(.+?)\*\*/g, '<b>$1</b>').replace(/`([^`]+)`/g, '<code>$1</code>');
  const out = [];
  let list = false;
  for (const raw of String(md || '').split(/\r?\n/)) {
    const line = raw.trimEnd();
    const li = line.match(/^\s*[-*]\s+(.*)$/);
    if (li) { if (!list) { out.push('<ul style="margin:4px 0 8px 18px">'); list = true; } out.push(`<li>${inline(li[1])}</li>`); continue; }
    if (list) { out.push('</ul>'); list = false; }
    const h = line.match(/^(#{1,4})\s+(.*)$/);
    if (h) out.push(`<h3 style="margin:10px 0 4px">${inline(h[2])}</h3>`);
    else if (line.trim()) out.push(`<p style="margin:4px 0">${inline(line)}</p>`);
  }
  if (list) out.push('</ul>');
  return out.join('') || '<p class="dim">No notes for this version.</p>';
}

export function showNotes(latest) {
  dialog({ title: `What's new in Proliferate ${latest.version}`, wide: true,
    body: `<div class="small dim" style="margin-bottom:8px">${latest.date ? esc(latest.date) + ' · ' : ''}${esc(latest.sizeText || '')}</div>${notesHtml(latest.notes)}`
      + `<p class="small dim" style="margin-top:12px">See what's new in action: <a href="${YOUTUBE_CHANNEL_URL}" target="_blank" rel="noopener">Proliferate on YouTube</a></p>`,
    buttons: [{ label: 'Close', value: true, kind: 'primary' }] });
}

export async function downloadUpdate() {
  // 2026-12-20 Mac app (AppUpdate.manualInstall): a new Proliferate.app comes from the download page
  try {
    const st = await getUpdateStatus();
    if (st.manual && st.downloadPage) { window.open(st.downloadPage, '_blank', 'noopener'); toast('Opening the download page…'); return null; }
    const space = updateSpace(st.app);   // 0.3.3 (hunt): said before the download, not when unpacking fails
    if (space.short) { toast(`Not enough disk space: the update ${space.text}, and this drive has ${space.freeText}. Free some space, then try again.`, 'bad', 10000); return null; }
  } catch { /* the server answers below */ }
  const r = await post('/api/update/download', {});
  if (r.ok === false) { toast(r.error, 'bad'); return null; }
  toast('Downloading the update…');
  return r;
}

/** 0.3.3: what a restart would end, in words for the dialogs ("" = nothing): a game, a running test, a tournament. */
export async function endsNow() {
  const [game, test, event] = await Promise.all(['/api/game/status', ...Object.keys(JOBS)].map(u => get(u).catch(() => null)));
  return (game && game.running ? 'A game is in progress: it will end. ' : '') + jobEnds('/api/status', test) + jobEnds('/api/tournament/status', event);
}
const JOBS = {
  '/api/status': [['running', 'starting', 'cancelling'], s => `A Deck Lab test is running${s.total ? ` (${s.done} of ${plural(s.total, 'game')})` : ''}: it will stop, and the finished games are saved. `],
  '/api/tournament/status': [['running', 'starting', 'paused'], s => `A tournament is running (${s.gamesDone} of ${plural(s.gamesTotal, 'game')}): it will stop, and the finished games are saved in Past runs. `],
};
/** The same for one answer of /api/status or /api/tournament/status: what would end, or "" (also used when the window closes). */
export const jobEnds = (path, s) => (s && JOBS[path] && JOBS[path][0].includes(s.status) ? JOBS[path][1](s) : '');

export async function applyUpdate(version) {
  const ends = await endsNow();
  const ok = await confirmDialog(`Restart to update to ${version}?`,
    ends + 'Proliferate closes, installs the new version (your decks, results and settings are kept) and opens again. This takes up to a minute.',
    'Restart to update');
  if (!ok) return;
  const r = await post('/api/update/apply', {});
  if (r.ok === false) { toast(r.error, 'bad'); return; }
  allowLeave();   // 0.3.3: this window closes itself: no "Leave?" question
  document.body.insertAdjacentHTML('beforeend', `<div style="position:fixed;inset:0;z-index:200;display:grid;place-items:center;background:rgba(8,10,16,.88)">
    <div class="panel" style="max-width:440px;text-align:center"><h2>Updating to ${esc(version)}…</h2>
    <p class="dim">Proliferate is installing the update and will open again in a new window. You can close this one.</p></div></div>`);
  setTimeout(() => { try { window.close(); } catch { /* not allowed: the message stays */ } }, 4000);
}

/** 2026-12-18 (owner): "Restart now" after a card update: the launcher starts the server again (the new cards go in as
 *  it starts) and this page reloads when it answers. Without the launcher (a dev server) it says to restart by hand. */
export async function restartApp() {
  const ends = await endsNow();
  const ok = await confirmDialog('Restart Proliferate now?',
    ends + 'Proliferate restarts and installs the new cards. Your decks, results and settings are kept. This takes about a minute.',
    'Restart now');
  if (!ok) return;
  const r = await post('/api/app/restart', {});
  if (r.ok === false) { toast(r.error, 'warn', 8000); return; }
  allowLeave();
  document.body.insertAdjacentHTML('beforeend', `<div id="restartVeil" style="position:fixed;inset:0;z-index:200;display:grid;place-items:center;background:rgba(8,10,16,.88)">
    <div class="panel" style="max-width:440px;text-align:center"><h2>Restarting Proliferate…</h2>
    <p class="dim">Installing the new cards. This window reloads by itself when it's ready.</p></div></div>`);
  const started = Date.now();
  let wentDown = false;
  const tick = async () => {
    try {
      const st = await fetch('/api/status', { cache: 'no-store' });
      if (st.ok && (wentDown || Date.now() - started > (ends ? 30000 : 8000))) { noticesRestart(); location.reload(); return; }
    } catch { wentDown = true; }
    if (Date.now() - started > 6 * 60 * 1000) {
      document.querySelector('#restartVeil .panel').innerHTML = '<h2>Still starting…</h2><p class="dim">If nothing happens, close this window and start Proliferate again.</p>';
      return;
    }
    setTimeout(tick, 1000);
  };
  setTimeout(tick, 1500);
}

// ------------------------------------------------------------------ things the player must hear (0.3.3)
// st.notices (Notices.java): [{id, kind: 'bad' | 'warn' | 'info', title, text}]: a game or settings that could not be saved,
// damaged records, decks left in OneDrive. Lines at the top of the screen, in the page's own flow: they cover nothing, take
// no focus and are no part of the update badge or its count. All of them on Home; the 'bad' ones on every screen. Closed =
// away until Proliferate is started again, 'info' for good. Title and text hold folder and file names: plain text only.
const NOTICE_GONE = 'notices.dismissed';   // info ids (localStorage), the others (sessionStorage)
const spoken = new Set();
let notices = [], noticeBox = null;
const goneIds = store => { try { const a = JSON.parse(store().getItem(NOTICE_GONE) || '[]'); return Array.isArray(a) ? a : []; } catch { return []; } };
const forGood = () => localStorage, thisRun = () => sessionStorage;
const closedNow = new Set();   // also when the browser stores nothing
/** The server was started again in this window: what was closed may be said once more. */
export function noticesRestart() { try { sessionStorage.removeItem(NOTICE_GONE); } catch { /* nothing stored */ } }
function closeNotice(n) {
  const store = n.kind === 'info' ? forGood : thisRun;
  closedNow.add(n.id);
  try { store().setItem(NOTICE_GONE, JSON.stringify([...new Set([...goneIds(store), n.id])])); } catch { /* private mode */ }
}
/** What this screen shows of the server's list (an older server sends none). */
export function noticesToShow(list, home) {
  const gone = new Set([...closedNow, ...goneIds(forGood), ...goneIds(thisRun)]);
  return (Array.isArray(list) ? list : []).filter(n => n && n.id && (n.title || n.text) && !gone.has(String(n.id)))
    .map(n => ({ id: String(n.id), kind: ['bad', 'warn'].includes(n.kind) ? n.kind : 'info', title: String(n.title || ''), text: String(n.text || ''), ...(n.actions ? { actions: n.actions } : {}) }))
    .filter(n => home || n.kind === 'bad');
}
const onHome = () => /^(#\/?(home.*)?)?$/.test(location.hash);
let appNotice = null;   // a new version of the app, said on Home by its number (owner, Dec 22: clearer than the chip in the menu)
/** The Home notice for this chip of render() (key "app:<version>"), or null. */
export function updateNotice(chip, version, now, manual) {
  if (!chip || !version || !/^app:/.test(chip.key) || !(chip.actions || []).some(a => !a.dim)) return null;
  const ready = /:ready$/.test(chip.key);
  return { id: chip.key, kind: chip.kind === 'warn' ? 'warn' : 'info', title: chip.kind === 'warn' ? chip.line : ready ? `Proliferate ${version} is ready to install` : `Proliferate ${version} is out`,
    text: `${now ? `You have ${now}. ` : ''}${chip.kind === 'warn' ? chip.tip : ready ? 'Press Restart here: closing and opening Proliferate yourself doesn\'t install it. It opens again by itself in about a minute. Your decks, results and settings stay.' : `The update is free and keeps your decks, results and settings.${manual ? ' It opens the download page.' : ''}`}`,
    actions: chip.actions };
}
function drawNotices() {
  const main = document.getElementById('main');
  if (!main) return;
  const home = onHome(), show = noticesToShow([...(appNotice ? [appNotice] : []), ...notices], home);
  if (!noticeBox) {
    noticeBox = document.createElement('div');
    noticeBox.id = 'appNotices';
    noticeBox.setAttribute('role', 'region');
    noticeBox.setAttribute('aria-label', 'Notices');
    // a new screen replaces everything in #main: the lines go back on top of it before it is painted
    new MutationObserver(drawNotices).observe(main, { childList: true });
  }
  const sig = JSON.stringify(show);
  if (noticeBox.dataset.sig !== sig) {
    noticeBox.dataset.sig = sig;
    noticeBox.replaceChildren(...show.map(n => {
      const el = document.createElement('div');
      el.className = `notice ${n.kind === 'info' ? '' : n.kind}`;
      el.dataset.id = n.id;
      el.innerHTML = `${icon(n.kind === 'info' ? 'info' : 'warn')}<div class="an-words"><b></b><div class="small"></div></div><button type="button" class="btn sm">OK</button>`;
      el.querySelector('b').textContent = n.title;
      el.querySelector('.small').textContent = n.text;
      const ok = el.querySelector('button');
      if (n.actions) {   // the new version: its own buttons, the first one in gold
        el.classList.add('an-update');
        ok.replaceWith(...n.actions.map((a, i) => { const b = document.createElement('button'); b.type = 'button'; b.className = `btn sm${i ? '' : ' primary'}`; b.textContent = a.label; b.onclick = () => a.run(el); return b; }));
        return el;
      }
      ok.setAttribute('aria-label', `OK: ${n.title || 'close this notice'}`);
      ok.onclick = () => { closeNotice(n); drawNotices(); const next = noticeBox.querySelector('button'); if (next) next.focus({ preventScroll: true }); };
      return el;
    }));
  }
  if (show.length ? main.firstElementChild !== noticeBox : noticeBox.isConnected) { if (show.length) main.prepend(noticeBox); else noticeBox.remove(); }
  for (const n of show) if (!spoken.has(n.id)) { spoken.add(n.id); announce(`${n.title}. ${n.text}`); }
}
let pagesVersion = null;   // version.json, read from the disk through the server (never from a cache)
function takeNotices(st) { notices = [...(st && Array.isArray(st.notices) ? st.notices : []), ...mixedVersion(pagesVersion, st)];
  if (notices.some(n => n.id === 'files-replaced')) notices = notices.filter(n => n.id !== 'mixed-version');   // the same thing, said better
  drawNotices();
}

// ------------------------------------------------------------------ quiet notices (shell)
import { cardFailText, failedCardsKey } from './cardfail.js';
import { mixedVersion } from './mixedversion.js';
let box = null, timer = null, busyKey = null;
const hiddenNow = new Set();   // R8: progress notices closed with × stay away for this session

// R15 shell-polish (U1, owner: nothing on top of a screen, nothing that pushes it down): the notices are a small, calm
// chip in the left sidebar's footer, above the "Server ready" line. They cover nothing and move nothing in the main
// area. Two lines: what it is, then small text buttons (Install / Later ...). More than one: one chip "2 updates" that
// opens Settings. With the sidebar collapsed (narrow window: the footer is hidden) a dot on Settings says the same,
// with a tooltip. Hidden during a game and on Settings (its panels show the same with buttons), as before.
function ensureBox() {
  if (box && box.isConnected) return box;
  const foot = document.querySelector('.nav .nav-foot');
  box = document.createElement('div');
  box.id = 'updateNotices';
  box.setAttribute('aria-live', 'polite');
  box.setAttribute('aria-label', 'Updates');
  if (foot) foot.prepend(box);
  if (!document.getElementById('updChipCss')) {
    const css = document.createElement('style');
    css.id = 'updChipCss';
    css.textContent = `
      #updateNotices:empty { display: none; }
      .upd-chip { margin: 0 0 10px; padding: 7px 9px 5px; border: 1px solid var(--line); border-radius: 10px; background: rgba(255,255,255,.03); font-size: 12px; line-height: 1.35; color: var(--ink-dim); }
      .upd-chip .upd-line { display: flex; align-items: center; gap: 7px; color: var(--ink); font-weight: 600; min-width: 0; }
      .upd-chip .upd-line span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; min-width: 0; }
      .upd-chip .upd-line::before { content: ""; flex: none; width: 7px; height: 7px; border-radius: 50%; background: var(--upd-c, var(--info)); }
      .upd-chip.good { --upd-c: var(--good); } .upd-chip.warn { --upd-c: var(--warn); } .upd-chip.bad { --upd-c: var(--bad); }
      .upd-chip .upd-acts { display: flex; flex-wrap: wrap; gap: 0 2px; margin: 2px 0 0 8px; }
      .upd-chip .upd-acts button { background: none; border: 0; padding: 2px 6px; margin-left: -6px; margin-right: 6px; border-radius: 6px; font: inherit; font-size: 12px; color: var(--accent); cursor: pointer; }
      .upd-chip .upd-acts button:hover { background: rgba(255,255,255,.06); }
      .upd-chip .upd-acts button.dim { color: var(--ink-dim); }
      .upd-chip .upd-text { margin: 3px 0 2px 14px; overflow-wrap: anywhere; }
      .upd-chip.has-text .upd-line span { white-space: normal; }
      .upd-chip .progress { height: 4px; margin: 5px 0 3px 14px; }
      @media (max-width: 820px) {
        .nav a.nav-item[data-upd]::after { content: ""; position: absolute; top: 7px; right: 12px; width: 8px; height: 8px; border-radius: 50%; background: var(--accent); box-shadow: 0 0 6px var(--accent); }
      }`;
    document.head.appendChild(css);
  }
  return box;
}

/** One chip: {key, kind, line, text (shown in full below the line), tip, actions: [{label, run, dim}], pct}. */
function chipEl(n) {
  const el = document.createElement('div');
  el.className = `upd-chip ${n.kind || 'info'}${n.text ? ' has-text' : ''}`;
  el.dataset.key = n.key;
  if (n.tip) el.title = n.tip;
  el.innerHTML = `<div class="upd-line"><span>${esc(n.line)}</span></div>${n.text ? `<div class="upd-text">${esc(n.text)}</div>` : ''}
    ${n.pct != null ? `<div class="progress"><div class="fill" style="width:${n.pct}%"></div></div>` : ''}
    ${(n.actions || []).length ? `<div class="upd-acts">${n.actions.map((a, i) => `<button type="button" data-i="${i}"${a.dim ? ' class="dim"' : ''}>${esc(a.label)}</button>`).join('')}</div>` : ''}`;
  el.querySelectorAll('button[data-i]').forEach(b => b.onclick = () => n.actions[+b.dataset.i].run(el));
  return el;
}

/** The dot on Settings when the sidebar is collapsed (and its tooltip). */
function markSettings(items) {
  const nav = document.querySelector('.nav a.nav-item[data-route="settings"]');
  if (!nav) return;
  if (!nav.dataset.baseTitle) nav.dataset.baseTitle = nav.getAttribute('title') || '';
  if (items.length) {
    nav.dataset.upd = String(items.length);
    nav.title = items.length === 1 ? `${items[0].line} (see Settings)` : `${items.length} updates (see Settings)`;
  } else {
    delete nav.dataset.upd;
    if (nav.dataset.baseTitle) nav.title = nav.dataset.baseTitle; else nav.removeAttribute('title');
  }
}

/** Starts the card update; true = it runs now. */
async function installCards() {
  try {
    const r = await post('/api/cards/update', {});
    if (r.ok === false) { toast(cardFailText(r.error), 'bad', 8000); return false; }
  } catch (e) { toast(e.message, 'bad'); return false; }
  toast('Installing new cards in the background…'); setTimeout(poll, 1500);
  return true;
}

const toldFailed = new Set();   // failures already said in a toast (where the sidebar's footer is hidden)
function render(st) {
  const b = ensureBox();
  if (gameMounted() || document.documentElement.classList.contains('in-game')) sawGame = true;   // R15 shell-polish: see firstRunQuiet()
  const done = seen();
  const items = [];
  const later = key => ({ label: 'Later', dim: true, run: () => { dismiss(key); if (appNotice && appNotice.id === key) { appNotice = null; drawNotices(); } poll(); } });
  const ok = key => ({ label: 'OK', run: () => { dismiss(key); poll(); } });
  const app = st.app || {}, cards = st.cards || {};

  // 1) the result of an app update (shown once)
  const res = updateResult(app);
  if (res) items.push({ key: res.key, kind: res.ok ? 'good' : 'bad', line: res.title, tip: res.text, result: true,
    actions: [...(res.ok ? [] : [{ label: 'Why?', run: () => { location.hash = '#/settings'; } }]), ok(res.key)] });
  // 2) a new app version
  const v = app.latest && app.latest.version;
  if (v && ['available', 'downloading', 'verified', 'ready', 'error'].includes(app.state)) {
    const k = 'app:' + v + (app.state === 'ready' ? ':ready' : '');
    if (app.state === 'downloading') {
      const pct = app.total ? Math.round(100 * app.done / app.total) : 0;
      items.push({ key: 'app-dl', line: `Downloading ${v}… ${pct}%`, tip: `Downloading Proliferate ${v}`, pct });
    } else if (!done.includes(k)) {
      if (app.state === 'ready') {
        items.push({ key: k, kind: 'good', line: `Proliferate ${v} is ready`, tip: `Proliferate ${v} is downloaded. Press Restart to install it: closing and opening Proliferate yourself doesn't. Decks, results and settings are kept.`,
          actions: [{ label: 'Restart', run: async () => { await applyUpdate(v); poll(); } }, { label: "What's new", run: () => showNotes(app.latest) }, later(k)] });
      } else if (app.state === 'verified') {
        items.push({ key: k, line: `Proliferate ${v} downloaded`, tip: `Proliferate ${v} was downloaded and verified. ${app.message || ''}`, actions: [later(k)] });
      } else if (app.state === 'error') {
        items.push({ key: k, kind: 'warn', line: `${v} could not download`, tip: `Proliferate ${v} could not be downloaded. ${app.message || ''}`,
          actions: [{ label: 'Try again', run: async () => { await downloadUpdate(); poll(); } }, later(k)] });
      } else {
        items.push({ key: k, line: `Proliferate ${v} is available`, tip: `A new version of Proliferate (${v}) is available${st.manual ? '' : `; it ${updateSpace(app).text}`}.`,
          actions: [{ label: 'Download', run: async () => { await downloadUpdate(); poll(); } }, { label: "What's new", run: () => showNotes(app.latest) }, later(k)] });
      }
    }
  }
  // 3) cards from Forge
  if (cards.installing) {
    const job = cards.job || {};
    items.push({ key: 'cards-job', line: `Installing card updates…${job.total ? ` ${job.done}/${job.total}` : ''}`, tip: `Installing card updates: ${job.phase || ''}`,
      pct: job.total ? Math.round(100 * job.done / job.total) : null });
  } else if (cards.pendingRestart && cards.pendingCommit) {
    const k = 'cards-restart:' + cards.pendingCommit;
    const n = cards.pendingNewCards || cards.pendingCards || 0;
    if (!done.includes(k)) items.push({ key: k, kind: 'good', line: 'Card updates: restart to use', tip: `Installed ${plural(n, cards.pendingNewCards ? 'new card' : 'card')}. Restart Proliferate to use them; the cards go in as it starts.`, actions: [{ label: 'Restart now', run: restartApp }, ok(k)] });
  } else if (failedCardsKey(cards.job) && !done.includes(failedCardsKey(cards.job))) {
    // 0.3.3: the offer simply came back, and nothing said why. "Later" hides this failure only; the offer is there again then
    const k = failedCardsKey(cards.job), why = cardFailText(cards.job.error);
    items.push({ key: k, kind: 'bad', line: 'Card updates: not installed', text: why, tip: why, result: true,
      actions: [{ label: 'Try again', run: async el => { if (await installCards()) el.remove(); } }, later(k)] });
  } else if (cards.available && cards.upstreamCommit && !firstRunQuiet()) {
    const k = 'cards:' + cards.upstreamCommit;
    if (!done.includes(k)) {
      // R15 shell-polish: plain words for a stranger ("1 card fix available (from Forge)" meant nothing). The count is the
      // daily check's (only scripts this engine can use); Settings > Card updates explains when its own check differs.
      const parts = [];
      if (cards.newCards) parts.push(plural(cards.newCards, 'new card'));
      if (cards.changedCards) parts.push(`${cards.changedCards} fix${cards.changedCards === 1 ? '' : 'es'}`);
      const sample = (cards.sampleNew || []).slice(0, 4);
      items.push({ key: k, line: `Card updates: ${parts.join(', ')}`,
        tip: `New and corrected cards from the Forge rules project. Installing takes a minute; restart Proliferate afterwards.${sample.length ? ' New: ' + sample.join(', ') + (cards.newCards > sample.length ? '…' : '') : ''}`,
        actions: [{ label: 'Install', run: async el => { if (await installCards()) el.remove(); } }, later(k)] });
    }
  }
  for (let i = items.length - 1; i >= 0; i--) if (hiddenNow.has(items[i].key)) items.splice(i, 1);
  // on Home the new version has its own notice, whatever else waits: the chip doesn't say it twice there
  const chip = items.find(n => /^app:/.test(n.key));
  appNotice = updateNotice(chip, v, st.version, st.manual); drawNotices();
  busyKey = app.state === 'downloading' || cards.installing ? 'busy' : null;
  // never during a game; not on Settings either (its Card updates / App updates panels show the same, with buttons)
  const away = gameMounted() || /^#\/?settings/.test(location.hash);
  markSettings(away ? [] : items);
  // 0.3.3 (hunt): how the last update went keeps its own chip: folded into "2 updates" it was never read, and never went away
  const result = items.filter(n => n.result), rest = items.filter(n => !n.result && !(appNotice && n === chip && onHome()));
  const shown = away ? [] : [...result, ...(rest.length > 1
    ? [{ key: 'many:' + rest.map(n => n.key).join(','), line: /^app/.test(rest[0].key) && v ? `Proliferate ${v}, and card updates` : `${rest.length} updates`, tip: rest.map(n => n.line).join(' · '),
      actions: [{ label: 'Open Settings', run: () => { location.hash = '#/settings'; } }] }]
    : rest)];
  const sig = shown.map(n => n.key + '|' + n.line).join(',');
  if (b.dataset.sig !== sig) { b.dataset.sig = sig; b.replaceChildren(...shown.map(chipEl)); }
  // a phone or a narrow window has no such footer: a failed card update is said once in a toast (Settings keeps the reason)
  const bad = items.find(n => n.text);
  if (bad && !away && !b.offsetParent && !document.hidden && !toldFailed.has(bad.key)) {
    toldFailed.add(bad.key);
    toast(`${bad.line}. ${bad.text}`, 'bad', 15000, { label: 'Open Settings', run: () => { location.hash = '#/settings?show=cards'; } });
  }
}

// R15 shell-polish: a stranger's first start shows no card reminder until a first game is over (or the second launch).
let playedOnce = false, sawGame = false;
function firstRunQuiet() {
  if (playedOnce || sessionCount() >= 2) return false;
  if (gameMounted() || document.documentElement.classList.contains('in-game')) sawGame = true;
  else if (sawGame) playedOnce = true;   // back from a game of this session
  return !playedOnce;
}
async function noteRecords() {   // a game finished in an earlier session (records kept by the server)
  if (playedOnce || sessionCount() >= 2) return;
  try { const r = await get('/api/records?limit=1'); if (r && r.total > 0) playedOnce = true; } catch { /* no records route */ }
}

let missed = 0;   // looks in a row without an answer
async function poll() {
  clearTimeout(timer);
  let st = null;
  await noteRecords();
  try { st = await getUpdateStatus(); } catch { /* server offline or older: no notices */ }
  if (st && st.ok !== false) { missed = 0; takeNotices(st); render(st); } else missed++;
  clearTimeout(timer);   // 0.3.3: a screen change can start a second look while this one waits: never two loops
  timer = setTimeout(poll, !busyKey ? 60000 : missed ? askAgainIn(missed - 1) : 2000);
}

/** Started once by the shell. First look a few seconds after start; the server's own checks run ~45 s after start. */
export function startUpdateNotices() {
  setTimeout(poll, 6000);
  fetch(new URL('../version.json', import.meta.url), { cache: 'no-store' }).then(r => r.ok && r.json()).then(v => { pagesVersion = v && v.version; }).catch(() => { /* not known: no notice */ });
  getUpdateStatus().then(st => { if (st && st.ok !== false) takeNotices(st); }).catch(() => { /* an older server, or none yet: poll looks again */ });
  window.addEventListener('hashchange', () => { if (noticeBox) drawNotices(); });
  // R15 shell-polish: a game of this session (the table puts "in-game" on <html>; "#/game" is not always a hashchange)
  new MutationObserver(() => { if (document.documentElement.classList.contains('in-game')) sawGame = true; })
    .observe(document.documentElement, { attributes: true, attributeFilter: ['class'] });
  // R15 shell-polish: note a game of this session at once (the table can take longer than 300 ms to mount)
  window.addEventListener('hashchange', () => { if (gameMounted() || /^#\/?game/.test(location.hash)) sawGame = true; setTimeout(poll, 300); });   // hide while the table is open, show after
}

// ------------------------------------------------------------------ Settings: App updates panel + card toggle
export function mountAppUpdates(el) {
  let t = null;
  const draw = st => {
    const app = st.app || {};
    const v = app.latest && app.latest.version;
    const notSetUp = !st.configured && !st.store;
    const state = notSetUp ? 'Updates not set up yet.' : (app.message || '');
    const btn = [];
    if (!st.store) btn.push(`<button class="btn" id="auCheck" ${notSetUp || app.state === 'checking' || app.state === 'downloading' ? 'disabled' : ''}>${icon('search', 'sm')} Check now</button>`);
    if (v && app.state === 'available') btn.push(`<button class="btn primary" id="auDownload">${icon('import', 'sm')} ${st.manual ? 'Get' : 'Download'} ${esc(v)}</button>`);
    if (v && app.state === 'error') btn.push(`<button class="btn primary" id="auDownload">Try again</button>`);
    if (app.canApply) btn.push(`<button class="btn primary" id="auApply">Restart to update</button>`);
    if (v && ['available', 'ready', 'verified', 'downloading', 'error'].includes(app.state)) btn.push(`<button class="btn" id="auNotes">What's new</button>`);
    const pct = app.state === 'downloading' && app.total ? Math.round(100 * app.done / app.total) : null;
    const res = updateResult(app), space = updateSpace(app);   // 0.3.3 (hunt)
    const room = v && !st.manual && !st.store && ['available', 'error'].includes(app.state)
      ? `<br><span class="small${space.short ? '' : ' dim'}"${space.short ? ' style="color:var(--bad)"' : ''}>The update ${space.text}${space.short ? `; this drive has ${space.freeText}` : ' on this drive'}.</span>` : '';
    el.innerHTML = `
      ${res ? `<div class="notice ${res.ok ? 'good' : 'bad'}" role="status" style="margin:4px 0 10px">${icon(res.ok ? 'check' : 'warn')}<div style="flex:1;min-width:0;overflow-wrap:anywhere"><b>${esc(res.title)}</b><div class="small">${esc(res.text)}</div></div><button type="button" class="btn sm" id="auResultOk">OK</button></div>` : ''}
      <div class="set-row"><div class="lbl"><b>Version</b><span>Proliferate ${esc(st.version)} · ${esc(st.channel)} channel${st.packaged ? '' : ' · running from the project'}</span></div></div>
      <div class="set-row"><div class="lbl"><b>Updates</b><span>${esc(state)}${app.lastCheck ? ` <span class="dim">Last checked ${esc(day(app.lastCheck))}.</span>` : ''}${room}
        ${notSetUp && st.notConfiguredReason ? `<br><span class="dim small">${esc(st.notConfiguredReason)}</span>` : ''}
        ${app.state === 'notAvailable' ? `<br><span class="dim small">Nothing has been released for everyone yet.${st.releasesPage ? '' : ' Proliferate keeps looking once a day.'}</span>` : ''}</span></div>
        <div class="row" style="gap:8px;flex-wrap:wrap;justify-content:flex-end">${btn.join('')}</div></div>
      ${pct !== null ? `<div style="padding:0 0 12px"><div class="progress" role="progressbar" aria-label="Download progress"><div class="fill" style="width:${pct}%"></div></div><div class="small dim" style="margin-top:6px">${pct}%</div></div>` : ''}
      ${st.releasesPage && !st.store && !st.manual ? /* R17 finish: how often is said here only (the line above repeated it) */ `<p class="small dim">Releases page: <code>${esc(st.releasesPage)}</code>. Proliferate checks once a day; downloads are verified (SHA-256 + signature) before anything is installed, and the previous version is kept.</p>` : ''}`;
    const $ = s => el.querySelector(s);
    if ($('#auResultOk')) $('#auResultOk').onclick = () => { dismiss(res.key); refresh(); };
    if ($('#auCheck')) $('#auCheck').onclick = async () => { await post('/api/update/check', { what: 'app' }); toast('Checking for a new version…'); setTimeout(refresh, 1200); setTimeout(refresh, 4000); };
    if ($('#auDownload')) $('#auDownload').onclick = async () => { await downloadUpdate(); refresh(); };
    if ($('#auApply')) $('#auApply').onclick = async () => { await applyUpdate(v); refresh(); };   // 0.3.3: a newer version may have come out meanwhile ("ready" goes back to "available")
    if ($('#auNotes')) $('#auNotes').onclick = () => showNotes(app.latest);
    return app.state === 'downloading' || app.state === 'checking';
  };
  let missed = 0;   // looks in a row without an answer
  const refresh = async () => {
    clearTimeout(t);
    if (!el.isConnected) return;
    let st, lost = '';
    try { st = await getUpdateStatus(); if (st.ok === false) lost = st.error; } catch (e) { lost = e.message; }
    if (!el.isConnected) return;
    clearTimeout(t);   // (a second look meanwhile: never two loops)
    // 0.3.3 (hunt): one missed answer left "Can't reach the Proliferate server" here although the download went on: look again
    if (lost) { el.innerHTML = `<p class="dim small">${esc(lost)}</p>`; t = setTimeout(refresh, askAgainIn(missed++)); return; }
    missed = 0;
    if (draw(st)) t = setTimeout(refresh, 1000);
  };
  refresh();
}

/** The "Install new cards automatically" switch in Settings → Card updates. */
export async function mountAutoCards(input) {
  try {
    const st = await getUpdateStatus();
    input.checked = !!(st.cards && st.cards.autoInstall);
  } catch { input.disabled = true; }
  input.onchange = async () => {
    try {
      const r = await post('/api/update/settings', { autoInstallCards: input.checked });
      if (r.ok === false) throw new Error(r.error);
      toast(input.checked ? 'New cards will install by themselves (you still restart to use them).' : 'You will be asked before new cards install.', 'good');
    } catch (e) { toast(e.message, 'bad'); input.checked = !input.checked; }
  };
}

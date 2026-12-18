// Proliferate: what this build has (2026-12-17). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// GET /api/status says "online": false in the public build (release.properties online=off): Play with friends shows
// "Coming soon" and no Host / Join controls appear anywhere. The friends build (online=on) answers true. An older server
// without the field counts as on (it had online play). The shell marks <html class="online-off"> once the server has
// answered (pollServer), so CSS can hide online-only bits (.online-only) before any script asks.
import { api } from './api.js';

let known = null;   // a Promise<boolean> once asked

/** Called by the shell with every /api/status answer. */
export function markFeatures(status) {
  if (!status || typeof status !== 'object') return;
  const on = status.online !== false;
  known = Promise.resolve(on);
  document.documentElement.classList.toggle('online-off', !on);
  document.documentElement.classList.toggle('online-on', on);
}

/** true = this build has online play (Play with friends works). A server that does not answer: the last known value. */
export function onlineEnabled() {
  if (document.documentElement.classList.contains('online-off')) return Promise.resolve(false);
  if (!known) known = api.status().then(s => { markFeatures(s); return s.online !== false; }, () => { known = null; return !document.documentElement.classList.contains('online-off'); });
  return known;
}

/** Synchronous best guess (false only once the server said so). */
export const onlineKnownOff = () => document.documentElement.classList.contains('online-off');

/** The "Coming soon" page of Play with friends (same words as the join page the server sends in the public build). */
export function comingSoonHtml() {
  return `
    <div class="page-head">
      <div><div class="eyebrow">Multiplayer</div><h1>Play with friends</h1></div>
    </div>
    <section class="panel coming-soon" aria-labelledby="csTitle">
      <span class="cs-badge">Coming soon</span>
      <h2 id="csTitle">Online play is on its way</h2>
      <p>Play with friends is being tested and will come in a free update.</p>
      <ul class="cs-list">
        <li>Host a table and share a room code</li>
        <li>Friends join from their own PC or phone, with their own decks</li>
        <li>Empty seats are filled by the AI</li>
      </ul>
      <div class="row" style="gap:8px;flex-wrap:wrap;margin-top:14px"><a class="btn primary" href="#/play">Play against the AI</a><a class="btn ghost" href="#/home">Home</a></div>
    </section>`;
}

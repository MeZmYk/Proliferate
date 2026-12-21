// Proliferate: "Report a bug". Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// 0.3.3 (owner: a button that gathers what a bug report needs). Builds a plain-text report: app version and platform,
// and at the table the game (format, turn, step, every board, the stack, the open question, the last log lines).
// Player names become "You" / "Opponent 1..." and anything that looks like a file path or an e-mail address is cut.
// The player sees the whole text first; nothing is sent anywhere: it is copied, and the player pastes it into Discord
// #bug-reports or a GitHub issue themselves.

import { dialog, esc } from './ui.js';

export const DISCORD_URL = 'https://discord.gg/Yka6ZMcmhU';
export const ISSUES_URL = 'https://github.com/cmiles7888/Proliferate/issues/new';

const get = async url => { try { const r = await fetch(url, { cache: 'no-store' }); return r.ok ? await r.json() : null; } catch { return null; } };

/** Cut what could identify the player: file paths (Windows, Mac, Linux), e-mail addresses, web addresses with a query. */
export function scrub(text, names = new Map()) {
  let s = String(text ?? '');
  for (const [real, alias] of names) if (real) s = s.split(real).join(alias);
  return s
    // folders may have spaces ("C:\Users\Some Name\..."): a folder runs to its separator, the last part to a space
    .replace(/[A-Za-z]:[\\/](?:[^"'<>|\r\n\\/]*[\\/])*[^\s"'<>|]*/g, '<path>')
    .replace(/(?:\/Users|\/home|\/var|\/private|\/tmp|\/data)\/(?:[^"'<>|\r\n\/]*\/)*[^\s"'<>|]*/g, '<path>')
    .replace(/[\w.+-]+@[\w-]+\.[\w.-]+/g, '<e-mail>')
    .replace(/https?:\/\/[^\s?]+\?[^\s]*/g, '<link>');
}

const cardList = (cards = []) => cards.map(c => c.name + (c.tapped ? ' (tapped)' : '')
  + (c.counters && Object.keys(c.counters).length ? ' [' + Object.entries(c.counters).map(([k, v]) => `${v} ${k}`).join(', ') + ']' : '')).join(', ') || '-';

/**
 * The game part of the report, from the table's state. game: {state, decision, log: [{t, x}], format, me}.
 * Names: the viewer is "You", the others "Opponent 1..." in seat order (the board, the stack, the log and the question).
 */
export function gameSection(game) {
  const s = game && game.state;
  if (!s) return '';
  const me = game.me || s.you;
  const names = new Map();
  let n = 0;
  for (const p of s.players || []) names.set(p.name, p.name === me ? 'You' : `Opponent ${++n}`);
  // longest names first, so "Sam" inside "Samantha" doesn't cut a longer name in two
  const ordered = new Map([...names].sort((a, b) => String(b[0]).length - String(a[0]).length));
  const out = [];
  const fmt = game.format || `${(s.players || []).length} players${(s.players || []).some(p => (p.command || []).length) ? ', command zone in use' : ''}${s.variant ? ', variant game' : ''}`;
  out.push(`Game: ${fmt}, turn ${s.turn ?? '?'}, ${s.phase || '?'}, active: ${names.get(s.activePlayer) || '-'}`);
  for (const p of s.players || []) {
    const who = names.get(p.name);
    out.push(`- ${who}: life ${p.life}${p.poison ? `, poison ${p.poison}` : ''}${p.eliminated ? ' (out)' : ''}, hand ${p.handSize ?? (p.hand || []).length}, library ${p.librarySize ?? '?'}`);
    if (who === 'You' && p.hand) out.push(`    hand: ${cardList(p.hand)}`);
    out.push(`    battlefield: ${cardList(p.battlefield)}`);
    if ((p.command || []).length) out.push(`    command zone: ${cardList(p.command)}`);
    if ((p.graveyard || []).length) out.push(`    graveyard: ${cardList(p.graveyard)}`);
    if ((p.exile || []).length) out.push(`    exile: ${cardList(p.exile)}`);
  }
  if ((s.stack || []).length) {
    out.push('Stack (top first):');
    for (const it of s.stack) out.push(`- ${scrub(it.text || (it.source && it.source.name) || '?', ordered)}`);
  }
  const d = game.decision;
  if (d) {
    out.push(`Open question (${d.kind || '?'}): ${scrub(d.prompt || '', ordered)}`);
    const opts = (d.options || []).slice(0, 25).map(o => scrub(o.label || '', ordered));
    if (opts.length) out.push(`  options: ${opts.join(' | ')}`);
  }
  const log = (game.log || []).filter(e => !/^Phase: /.test(e.x || '')).slice(-40);   // the steps crowd out what happened
  if (log.length) {
    out.push('Last log lines:');
    for (const e of log) out.push(`  [T${e.t ?? '?'}] ${scrub(e.x || '', ordered)}`);
  }
  return out.join('\n');
}

/** The whole report: what the player writes goes first, then version, platform and (at the table) the game. */
export async function buildReport(game) {
  const [upd, st] = await Promise.all([get('/api/update/status'), get('/api/status')]);
  const lines = [
    '**What went wrong:** (write one or two sentences here)',
    '',
    '```',
    `Proliferate ${upd && upd.version || '?'}${upd && upd.store ? ' (Microsoft Store)' : ''}`,
    `Platform: ${(st && (st.os || st.platform)) || navigator.platform || '?'}, window ${innerWidth}x${innerHeight}`,
    `Screen: ${scrub(location.hash || '/', new Map()).slice(0, 80)}`,
  ];
  const g = gameSection(game);
  if (g) lines.push('', g);
  lines.push('```');
  return lines.join('\n');
}

async function copy(text) {
  try { await navigator.clipboard.writeText(text); return true; } catch { /* older engine: a hidden text box */ }
  try {
    const t = document.createElement('textarea');
    t.value = text; t.style.position = 'fixed'; t.style.opacity = '0';
    document.body.appendChild(t); t.select();
    const ok = document.execCommand('copy');
    t.remove();
    return ok;
  } catch { return false; }
}

/**
 * Show the report, then copy it and open Discord #bug-reports or a new GitHub issue (the player pastes it there).
 * game: as for gameSection, or null outside a game.
 */
export async function reportBug(game = null) {
  const text = await buildReport(game);
  const body = `<p>This is everything the report holds. Player names are replaced and file paths are removed. Nothing is sent: it is copied, and you paste it yourself.</p>
    <textarea class="bug-text" rows="14" style="width:100%;font-family:var(--mono, monospace);font-size:12px" spellcheck="false">${esc(text)}</textarea>
    <p class="small dim">Add a sentence on what went wrong at the top. A screenshot helps too.</p>`;
  let edited = text;
  const r = await dialog({ title: 'Report a bug', wide: true, body,
    onOpen: d => {
      const t = d.querySelector('.bug-text');
      t.addEventListener('input', () => { edited = t.value; });
      // typing replaces the placeholder only (the dialog selects the whole box when it opens)
      const ph = '(write one or two sentences here)', at = t.value.indexOf(ph);
      if (at >= 0) { t.focus(); t.setSelectionRange(at, at + ph.length); t.scrollTop = 0; }
    },
    buttons: [{ label: 'Cancel', value: '' }, { label: 'Copy and open GitHub', value: 'github' }, { label: 'Copy and open Discord', value: 'discord', kind: 'primary' }] });
  const v = r && r.value;
  if (!v) return false;
  const ok = await copy(edited);
  const url = v === 'discord' ? DISCORD_URL
    : `${ISSUES_URL}?title=${encodeURIComponent('Bug: ')}&labels=bug`;
  window.open(url, '_blank', 'noopener');
  return ok;
}

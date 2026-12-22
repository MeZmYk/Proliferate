// Proliferate: "Report a bug". Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// 0.3.3 (owner: a button that gathers what a bug report needs). Builds a plain-text report: app version and platform,
// and at the table the game (format, turn, step, every board, the stack, the open question, the last log lines).
// Player names become "You" / "Opponent 1..." and anything that looks like a file path or an e-mail address is cut.
// The player sees the whole text first; nothing is sent anywhere: it is copied, and the player pastes it into Discord
// #bug-reports or a GitHub issue themselves.

import { dialog, esc, toast } from './ui.js';

export const DISCORD_URL = 'https://discord.gg/Yka6ZMcmhU';
export const ISSUES_URL = 'https://github.com/cmiles7888/Proliferate/issues/new';

const get = async url => { try { const r = await fetch(url, { cache: 'no-store' }); return r.ok ? await r.json() : null; } catch { return null; } };

/** Cut what could identify the player: file paths (Windows, Mac, Linux), e-mail addresses, web addresses with a query. */
export function scrub(text, names = new Map(), cards = []) {
  let s = String(text ?? '');
  // 0.3.3 (hunt): a player called "Ashling" turned the card Ashling the Pilgrim into "Opponent 1 the Pilgrim": card names on
  // the table are set aside first, and "<name> the Something" is a card too
  const kept = [];
  for (const c of cards) if (s.includes(c)) { s = s.split(c).join(`\u0001${kept.length}\u0002`); kept.push(c); }
  for (const [real, alias] of names) if (real)
    s = s.replace(new RegExp(`(?<![\\p{L}\\p{N}])${real.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?![\\p{L}\\p{N}]|,? (?:the|of) \\p{Lu})`, 'gu'), () => alias);
  s = s.replace(/\u0001(\d+)\u0002/g, (all, i) => kept[+i]);
  return s
    // folders may have spaces ("C:\Users\Some Name\..."): a folder runs to its separator, the last part to a space
    .replace(/[A-Za-z]:[\\/](?:[^"'<>|\r\n\\/]*[\\/])*[^\s"'<>|]*/g, '<path>')
    .replace(/(?:\/Users|\/home|\/var|\/private|\/tmp|\/data)\/(?:[^"'<>|\r\n\/]*\/)*[^\s"'<>|]*/g, '<path>')
    .replace(/[\w.+-]+@[\w-]+\.[\w.-]+/g, '<e-mail>')
    .replace(/https?:\/\/[^\s?]+\?[^\s]*/g, '<link>');
}

const NOT_HERE = '(a card not on the table)', FACE_DOWN = 'face-down card', LEFT = '(left out: could not be checked)';
/** What lies face down is not named, on your side neither: it can be a rival's card (your Thieving Amalgam), and the state has no owner. */
const cardList = cards => (cards || []).map(c => !c ? LEFT : (c.faceDown ? FACE_DOWN : c.name) + (c.tapped ? ' (tapped)' : '')
  + (c.counters && Object.keys(c.counters).length ? ' [' + Object.entries(c.counters).map(([k, v]) => `${v} ${k}`).join(', ') + ']' : '')).join(', ') || '-';

/** Every "name" of a card in the state (players have a life total, cards do not). */
function cardNames(v, out = new Set(), depth = 0) {
  if (!v || typeof v !== 'object' || depth > 9) return out;
  if (Array.isArray(v)) { for (const x of v) cardNames(x, out, depth + 1); return out; }
  if (typeof v.name === 'string' && v.life === undefined) out.add(v.name);
  for (const x of Object.values(v)) if (x && typeof x === 'object') cardNames(x, out, depth + 1);
  return out;
}

/** A line of the page's log that only this player saw (marked h: shown cards, chat, notices); this finds one written without the mark. */
const SHOWN = /^(?:Looking at|Revealing) cards (?:in|from)\b|\bis on top of your library\b/;
const isCard = v => v && typeof v === 'object' && v.id !== undefined && typeof v.name === 'string' && v.life === undefined;
/** Every card in a question or an option (its card, an attacker, the cards of a pile...). */
function cardsIn(v, out = [], depth = 0) {
  if (!v || typeof v !== 'object' || depth > 6) return out;
  if (Array.isArray(v)) { for (const x of v) cardsIn(x, out, depth + 1); return out; }
  if (isCard(v)) out.push(v);
  else for (const x of Object.values(v)) cardsIn(x, out, depth + 1);
  return out;
}
/** text with each name in pairs [[name, instead]] replaced; a longer name in keep that holds one of them stays whole. */
function swap(text, pairs, keep = []) {
  let s = String(text ?? '');
  for (const [name, instead] of pairs) {
    if (!name || !s.includes(name)) continue;
    const kept = [];
    for (const k of keep) if (k.length > name.length && k.includes(name) && s.includes(k)) { s = s.split(k).join(`\u0003${kept.length}\u0004`); kept.push(k); }
    s = s.replace(new RegExp(`(?<![\\p{L}\\p{N}])${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(?![\\p{L}\\p{N}])(?: \\(face down\\))?`, 'gu'), () => instead);
    s = s.replace(/\u0003(\d+)\u0004/g, (all, i) => kept[+i]);
  }
  return s;
}
/**
 * 0.3.3: a report can end up on a public page, and the player may be looking at somebody's library, hand or face-down card.
 * Open = your own hand and everything that lies face up on the table (by the card's id: a second copy in a library is not
 * open). Your own library is not open either. Everything else a question or the log names is taken out:
 * {source(), prompt(), option(o), stack(it), log(text, fd)} give the texts without those names. fd = the names a log line's cards
 * had while they lay face down (table.js addLog); wasDown = those of the whole log.
 */
function secrets(s, d, me, wasDown = []) {
  const open = new Set(), down = new Map(), openNames = new Set();
  const lay = c => { if (isCard(c)) { open.add(c.id); openNames.add(c.name); } };
  for (const p of (s.players || []).filter(Boolean)) {
    for (const c of [p.name === me ? p.hand : [], p.battlefield, p.phasedOut, p.command, p.graveyard, p.exile].flatMap(z => z || [])) if (c && c.faceDown) down.set(c.id, c.name); else lay(c);
    for (const c of (p.commanders || []).filter(Boolean)) openNames.add(c.name);   // who the commander is, is public; where it is may not be
  }
  for (const it of s.stack || []) if (it && it.source) { if (it.source.faceDown) down.set(it.source.id, it.source.name); else lay(it.source); }
  cardsIn(s.variant).forEach(lay);   // planes, schemes
  // The card a question comes from is being cast or is resolving, so everybody knows it, also while it is in no zone we list.
  // Not when the question is about that very card (you may play it from a library: nobody else has seen it)
  const src = d && d.source;
  if (isCard(src) && !down.has(src.id) && !src.faceDown && d.kind !== 'chooseAbility' && !(d.card && d.card.id === src.id)) lay(src);
  /** What to say instead of this card's name; null = it may be named. */
  const instead = c => open.has(c.id) ? null : down.has(c.id) || c.faceDown ? FACE_DOWN : NOT_HERE;
  const real = n => n && !/^\(hidden/.test(n);
  /** [[name, instead]] of the cards that may not be named, longest first; "Fire // Ice" also by its halves. */
  const pairs = cards => cards.filter(c => real(c.name) && instead(c))
    .flatMap(c => [c.name, ...(c.name.includes(' // ') ? c.name.split(' // ') : [])].map(n => [n, instead(c)])).sort((a, b) => b[0].length - a[0].length);
  const downCards = [...[...down].map(([id, name]) => ({ id, name })), ...wasDown.map(name => ({ id: -1, name, faceDown: true }))], keep = [...openNames].filter(Boolean).sort((a, b) => b.length - a.length);
  // cards this player knows that are not on the table: in the question, a hand laid open to them, the top of somebody's library
  const known = [...downCards, ...cardsIn(d), ...(s.players || []).flatMap(p => p.name === me
    ? (p.mayPlay || []).filter(m => !(m.playFrom && m.playFrom.mine)).map(m => m.card) : p.hand || []).filter(isCard),
    ...(s.players || []).flatMap(p => [p.topCard, p.nextDraw]).filter(isCard)];
  // a name that also lies open somewhere stays in running text: there it can be the open card
  const loose = pairs(known).filter(([n]) => !openNames.has(n)), looseDown = pairs(downCards).filter(([n]) => !openNames.has(n));
  const text = (t, own = []) => swap(swap(t, pairs(own), keep), loose, keep);
  return {
    /** The card the question comes from, when it may be named. */
    source: () => isCard(src) && real(src.name) && !instead(src) ? src.name : '',
    // Forge writes a card's name into some questions without sending the card ("Do you want to move X from Library to
    // Battlefield?", "Put X on the top or bottom of your library?", "Current card: X"): any name there that isn't open goes too
    prompt: () => text(d.prompt || '', [d.card, ...(d.cards || [])].filter(isCard)).replace(
      /(\b(?:[Mm]ove|[Pp]lay|[Cc]ast|[Cc]opy|reveal|discard|exile|[Aa]ttach|[Pp]ut|Exile|Reveal|Discard) |\bCurrent card: )(\p{Lu}[^?\n]*)/gu,
      (all, lead, rest) => !/\blibrary\b/i.test(rest) && keep.some(n => rest.startsWith(n) && !/^[\p{L}\p{N}]/u.test(rest.slice(n.length))) ? all : lead + NOT_HERE),
    option: o => {
      const hidden = cardsIn(o).filter(instead), label = String(o.label || '');
      if (!hidden.length) return text(label);
      if (o.card && instead(o.card) === NOT_HERE) return NOT_HERE;
      if (o.pile || o.cards) return `${label.split(': ')[0]}: ${NOT_HERE}`;
      const out = text(label, hidden);
      // (a face-down card whose name the label gives in other words: nothing of it stays)
      return o.card && instead(o.card) && !out.includes(FACE_DOWN) && real(o.card.name) ? FACE_DOWN : out;
    },
    stack: it => text(it.text || (it.source && it.source.name) || '?', [it.source].filter(isCard)),
    log: (t, fd = []) => swap(swap(t, [...fd].sort((a, b) => b.length - a.length).map(n => [n, FACE_DOWN]), keep), looseDown, keep),
  };
}

/**
 * The game part of the report, from the table's state. game: {state, decision, log: [{t, x}], format, me}.
 * Names: the viewer is "You", the others "Opponent 1..." in seat order (the board, the stack, the log and the question).
 */
export function gameSection(game) {
  const s = game && game.state;
  if (!s) return '';
  const me = game.me || s.you, players = (s.players || []).filter(Boolean);
  const names = new Map();
  let n = 0;
  for (const p of players) names.set(p.name, p.name === me ? 'You' : `Opponent ${++n}`);
  // longest names first, so "Sam" inside "Samantha" doesn't cut a longer name in two
  const ordered = new Map([...names].sort((a, b) => String(b[0]).length - String(a[0]).length));
  // every card name in the game's state that holds a player's name, longest first (never a player's own name)
  const holds = () => [...cardNames([s, game.decision])].filter(c => !names.has(c) && [...names.keys()].some(n => n && c.includes(n))).sort((a, b) => b.length - a.length);
  // one odd card must not cost the whole report; what could not be checked is left out, never printed as it is
  let secret = null, cards = []; try { cards = holds(); secret = secrets(s, game.decision, me, [...new Set((game.log || []).flatMap(e => e?.fd || []))]); } catch { /* left out below */ }
  const safe = f => { try { return secret ? scrub(f(), ordered, cards) : LEFT; } catch { return LEFT; } };
  const out = [];
  const fmt = game.format || `${players.length} players${players.some(p => (p.command || []).length) ? ', command zone in use' : ''}${s.variant ? ', variant game' : ''}`;
  out.push(`Game: ${fmt}, turn ${s.turn ?? '?'}, ${s.phase || '?'}, active: ${names.get(s.activePlayer) || '-'}`);
  for (const p of players) {
    const who = names.get(p.name), at = out.length;
    try {
      out.push(`- ${who}: life ${p.life}${p.poison ? `, poison ${p.poison}` : ''}${p.eliminated ? ' (out)' : ''}, hand ${p.handSize ?? (p.hand || []).length}, library ${p.librarySize ?? '?'}`);
      if (who === 'You' && p.hand) out.push(`    hand: ${cardList(p.hand)}`);
      out.push(`    battlefield: ${cardList(p.battlefield)}`);
      if ((p.command || []).length) out.push(`    command zone: ${cardList(p.command)}`);
      if ((p.graveyard || []).length) out.push(`    graveyard: ${cardList(p.graveyard)}`);
      if ((p.exile || []).length) out.push(`    exile: ${cardList(p.exile)}`);
    } catch { out.splice(at, Infinity, `- ${who}: ${LEFT}`); }
  }
  if ((s.stack || []).length) {
    out.push('Stack (top first):');
    for (const it of s.stack) out.push(`- ${safe(() => secret.stack(it))}`);
  }
  const d = game.decision;
  if (d) {
    out.push(`Open question (${d.kind || '?'}): ${safe(() => secret.prompt())}`);
    const from = safe(() => secret.source());
    if (from) out.push(`  source: ${from}`);
    const opts = (d.options || []).slice(0, 25).map(o => safe(() => secret.option(o)));
    if (opts.length) out.push(`  options: ${opts.join(' | ')}`);
  }
  // 0.3.3 (hunt): nor "Auto-passed: ..." and the like (q = quiet lines), which filled the whole report; an undo or a loop stays
  const log = (game.log || []).filter(e => e && !/^Phase: /.test(e.x || '') && !(e.q && !/^Undo:|: repeated \d/.test(e.x || ''))).slice(-40);   // the steps crowd out what happened
  if (log.length) {
    out.push('Last log lines:');
    for (const e of log) out.push(`  [T${e.t ?? '?'}] ${e.h || SHOWN.test(e.x || '') ? '(a note only this player saw: left out)' : safe(() => secret.log(e.x || '', e.fd))}`);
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
  let g = ''; try { g = gameSection(game); } catch { g = 'Game: could not be read'; }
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

/** What the dialog says above the report. Your own hand is named only when the text has it (a watched game's hand is not yours). */
export const reportIntro = (text, watching = false) => `This is everything the report holds. Player names are replaced and file paths are removed.${!watching && /^    hand: (?!-$)/m.test(text) ? ' It includes your own hand.' : ''} Nothing is sent: it is copied, and you paste it yourself.`;

/**
 * Show the report, then copy it and open Discord #bug-reports or a new GitHub issue (the player pastes it there).
 * game: as for gameSection, or null outside a game.
 */
export async function reportBug(game = null, again = '') {
  const text = again || await buildReport(game);
  const body = `<p>${reportIntro(text, !!(game && game.state && game.state.watch))}</p>
    ${again ? '<p role="alert" style="color:var(--bad)"><b>Could not copy the report.</b> Select the text, copy it (Ctrl+C) and paste it in Discord or GitHub yourself.</p>' : ''}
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
  // 0.3.3 (hunt): say what happened; a failed copy keeps the report on screen instead of opening an empty form
  if (!ok) return reportBug(game, edited);
  toast(`Report copied. Paste it in ${v === 'discord' ? 'Discord, under #bug-reports' : 'the GitHub form'}.`, 'good', 9000);
  const url = v === 'discord' ? DISCORD_URL
    : `${ISSUES_URL}?title=${encodeURIComponent('Bug: ')}&labels=bug`;
  window.open(url, '_blank', 'noopener');
  return ok;
}

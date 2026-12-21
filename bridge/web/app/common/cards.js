// Proliferate: card data lookups through /api/card (CardLookup on the server). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Cached in memory and localStorage; up to 8 requests at a time (local server, answers in milliseconds).
import { api } from './api.js';

const LS_KEY = 'stackwise.cards.v2';   // 0.3.3: v1 kept a guessed colour identity (Azula, Cunning Usurper read U B R)
try { localStorage.removeItem('stackwise.cards.v1'); } catch { /* no storage */ }
const cache = new Map();
let stored = {};
try { stored = JSON.parse(localStorage.getItem(LS_KEY) || '{}'); } catch { stored = {}; }
for (const [k, v] of Object.entries(stored)) cache.set(k, v);

const key = n => String(n || '').trim().toLowerCase();
let saveTimer = 0;
function persist(k, v) {
  stored[k] = v;
  clearTimeout(saveTimer);
  saveTimer = setTimeout(() => {
    const keys = Object.keys(stored);
    if (keys.length > 3000) for (const old of keys.slice(0, keys.length - 2500)) delete stored[old];
    try { localStorage.setItem(LS_KEY, JSON.stringify(stored)); } catch { /* memory cache still works */ }
  }, 800);
}

/** The cached card (or undefined) without asking the server. */
export const peekCard = name => cache.get(key(name));

// ------------------------------------------------------------------ throttled queue
const RATE_MS = 0;        // /api/card is our own local server (Forge database): no need to pace it
// 2026-12-17 speed: 8 at once used every one of the browser's 6 connections to this server, so a click on another
// screen waited behind card lookups; 4 leaves 2 free for navigation
const PARALLEL = 4;
const queue = [];
const pending = new Map();
let active = 0, lastStart = 0, routeMissing = null;

function pump() {
  if (routeMissing) {   // old server without /api/card: fail the rest at once instead of asking 100 times
    while (queue.length) { const job = queue.shift(); pending.delete(job.k); job.reject(routeMissing); }
    return;
  }
  while (active < PARALLEL && queue.length) {
    const wait = lastStart + RATE_MS - performance.now();
    if (wait > 0) { setTimeout(pump, wait); return; }
    const job = queue.shift();
    lastStart = performance.now();
    active++;
    api.card(job.name)
      .then(r => {
        const slim = r && r.found ? slimCard(r) : { found: false, name: job.name, suggestions: (r && r.suggestions) || [] };
        cache.set(job.k, slim);
        if (slim.found) persist(job.k, slim);
        job.resolve(slim);
      })
      .catch(e => {
        if (e.kind === 'missing') routeMissing = e;
        job.reject(e);
      })
      .finally(() => { active--; pending.delete(job.k); pump(); });
  }
}

function slimCard(r) {
  const c = {
    found: true, name: r.name, manaCost: r.manaCost || '', manaValue: r.manaValue ?? 0,
    types: r.types || [], subtypes: r.subtypes || [], supertypes: r.supertypes || [],
    colors: r.colors || [], oracleText: r.oracleText || '', set: r.set, art: r.art,
  };
  if (r.power != null) { c.power = r.power; c.toughness = r.toughness; }
  if (r.loyalty != null) c.loyalty = r.loyalty;
  if (r.layout) c.layout = r.layout;
  if (r.otherFace) c.otherFace = { name: r.otherFace.name, types: r.otherFace.types || [], manaCost: r.otherFace.manaCost || '' };
  c.identity = Array.isArray(r.identity) ? r.identity : identityOf(c, r);
  return c;
}

/** Color identity: colors plus mana symbols in the cost and rules text (only for a server that does not send the real one: reminder text counts here). */
function identityOf(c, r) {
  const set = new Set(c.colors);
  const text = [r.manaCost, r.oracleText, r.otherFace && r.otherFace.manaCost, r.otherFace && r.otherFace.oracleText].join(' ');
  for (const m of text.matchAll(/\{([^}]+)\}/g)) for (const ch of m[1].toUpperCase()) if ('WUBRG'.includes(ch)) set.add(ch);
  if (r.otherFace && r.otherFace.colors) r.otherFace.colors.forEach(x => set.add(x));
  return 'WUBRG'.split('').filter(x => set.has(x));
}

/** Look up one card. Rejects with ApiError (kind 'missing') if the server has no /api/card yet. */
export function lookupCard(name) {
  const k = key(name);
  if (cache.has(k)) return Promise.resolve(cache.get(k));
  if (routeMissing) return Promise.reject(routeMissing);
  if (pending.has(k)) return pending.get(k);
  const p = new Promise((resolve, reject) => { queue.push({ k, name, resolve, reject }); });
  pending.set(k, p);
  pump();
  return p;
}

/** Look up many names; onProgress(done, total) after each. Resolves {cards: Map(name -> card), error}. */
export async function lookupMany(names, onProgress) {
  const uniq = [...new Set(names)];
  const out = new Map();
  let done = 0, error = null;
  await Promise.all(uniq.map(n => lookupCard(n)
    .then(c => out.set(n, c))
    .catch(e => { error = error || e; })
    .finally(() => { done++; onProgress && onProgress(done, uniq.length, out); })));
  return { cards: out, error };
}

/** The main type used for breakdowns. */
export function primaryType(c) {
  const t = c.types || [];
  for (const x of ['Creature', 'Planeswalker', 'Battle', 'Land', 'Instant', 'Sorcery', 'Artifact', 'Enchantment']) {
    if (t.includes(x)) return x;
  }
  return t[0] || 'Other';
}
export const isLand = c => (c.types || []).includes('Land') && !(c.types || []).includes('Creature');
export const typeLine = c => [...(c.supertypes || []), ...(c.types || [])].join(' ') + (c.subtypes && c.subtypes.length ? ' — ' + c.subtypes.join(' ') : '');

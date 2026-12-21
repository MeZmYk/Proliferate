// Proliferate: R13 "Online deck insights" (Deck Lab). One place for the switch, the one-time notice, the shared
// insights request and store links. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//
// The switch lives in app.settings.onlineInsights (mirrored by prefsync like every app.settings key):
//   undefined/null = never asked (the Deck Lab shows the one-time notice), true = on, false = off.
// OFF: the page sends no insight request that can reach the network; insights() asks the server with
// {"online": false}, which answers from its caches only (OptimizerOnline.allowed). Only card names are ever sent out.
// Data: POST /api/curve/optimize/insights (OptimizerOnline.java; docs/APP-API.md "R13 insights").
import { loadAppSettings, saveAppSettings } from './store.js';
import { esc, icon } from './ui.js';
import { post } from './api.js';

export const insightsOn = () => loadAppSettings().onlineInsights === true;
export const insightsAsked = () => { const v = loadAppSettings().onlineInsights; return v === true || v === false; };

/** Turns the switch on or off (Settings, the one-time notice) and tells open views. */
export function setInsights(on) {
  const s = loadAppSettings();
  s.onlineInsights = !!on;
  saveAppSettings(s);
  memo.clear();
  window.dispatchEvent(new CustomEvent('insights-changed', { detail: { on: !!on } }));
}

// one request per deck version and switch state while the page lives (the server caches too: prices 24 h,
// Commander Spellbook 7 days per deck version), so the Overview line and the Optimize tab share one answer
const memo = new Map();
// R19 tutorial: while the first-run tour runs (<html data-tour>, common/tour.js) the Lab asks the caches only: the tour
// itself never starts a price or combo lookup
const askOnline = () => insightsOn() && !document.documentElement.hasAttribute('data-tour');
const keyOf = body => JSON.stringify([body.text, body.commanders || [], body.format || '', askOnline()]);

/** The insights for a deck body {text, commanders, name, format}; force = ask again (e.g. after "Refresh"). */
export function insights(body, force = false) {
  const key = keyOf(body);
  if (!force && memo.has(key)) return memo.get(key);
  const p = post('/api/curve/optimize/insights', { ...body, online: askOnline() })
    .then(r => {
      if (!r || r.ok === false) memo.delete(key);
      // 0.3.3 (lab audit): one offline moment stuck for as long as the page lived; half a minute later it is asked again
      else if (r.value?.error || r.value?.offline || r.spellbook?.error) setTimeout(() => { if (memo.get(key) === p) memo.delete(key); }, 30000);
      return r;
    })
    .catch(e => { memo.delete(key); return { ok: false, error: e.message }; });
  if (memo.size > 20) memo.clear();
  memo.set(key, p);
  return p;
}

export const money = v => v == null ? '–' : '$' + Number(v).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const day = ms => { try { return new Date(ms).toLocaleDateString(undefined, { day: 'numeric', month: 'short' }); } catch { return ''; } };

/** "Commander Spellbook: Spicy" (or '' when there is no tag). */
export function spellbookTag(sb) {
  return sb && sb.ok && sb.bracketLabel ? `Commander Spellbook: ${sb.bracketLabel}` : '';
}

/** The value as a short phrase: "$412.30" plus "(prices from 3 Dec)" when not today's. */
export function valueText(v) {
  if (!v || !v.priced) return '';
  return `${money(v.total)}${v.stale && v.at ? ` <span class="dim">(prices from ${esc(day(v.at))})</span>` : ''}`;
}

/**
 * The Overview's one line: "Value $X · Bracket 3 (Commander Spellbook: Powerful) · 2 combos". ourBracket = our own
 * estimate (number); r = the insights answer (or null while loading).
 */
export function overviewLine(r, ourBracket) {
  const parts = [];
  const on = insightsOn();
  const v = r && r.value, sb = r && r.spellbook;
  if (v && v.priced) parts.push(`Value <b>${valueText(v)}</b>${v.unknown ? ` <span class="dim">(+${v.unknown} unpriced)</span>` : ''}`);
  const b = ourBracket || (r && r.ours && r.ours.bracket);
  if (b) parts.push(`Bracket <b>${b}</b>${spellbookTag(sb) ? ` <span class="dim">(${esc(spellbookTag(sb))})</span>` : ''}`);
  if (sb && sb.ok) parts.push(`${sb.comboCount || 0} combo${sb.comboCount === 1 ? '' : 's'}`);
  if (on && v && v.error) parts.push(`<span class="dim">today's prices could not be loaded</span>`);   // 0.3.3 (lab audit)
  if (on && sb && !sb.ok && sb.error) parts.push('<span class="dim">combos could not be loaded</span>');
  if (!r) parts.push('<span class="spinner" aria-label="Loading deck insights"></span>');
  else if (!on) parts.push('<span class="dim">Offline estimate</span>');
  return parts.join(' <span class="dim">·</span> ');
}

// ------------------------------------------------------------------ store links
// Scryfall's purchase links are used as-is (they carry Scryfall's own referral, which supports Scryfall).
// The owner may add his own affiliate IDs later: this is the ONE place to do it (AFFILIATE below).
// Disclosure placeholder (no UI text yet): if affiliate IDs are added, the app must say so plainly near the Buy links
// and in the About / credits panel before shipping.
export const STORES = { tcgplayer: 'TCGplayer', cardkingdom: 'Card Kingdom', cardmarket: 'Cardmarket' };
const AFFILIATE = { tcgplayer: null, cardkingdom: null, cardmarket: null };   // e.g. { param: 'partner', value: '...' }

/** The store page for a card: c = {name, buy:{tcgplayer,cardkingdom,cardmarket}} from the plan; store = a STORES key. */
export function buyLink(c, store = 'tcgplayer') {
  const links = (c && c.buy) || {};
  let href = links[store] || links.tcgplayer || links.cardkingdom || links.cardmarket || '';
  if (!href) return `https://scryfall.com/search?q=${encodeURIComponent('!"' + String((c && c.name) || '').split(' // ')[0] + '"')}`;
  const aff = AFFILIATE[store];
  if (aff && aff.param && aff.value) {
    try { const u = new URL(href); u.searchParams.set(aff.param, aff.value); href = u.href; } catch { /* keep as-is */ }
  }
  return href;
}

// ------------------------------------------------------------------ the one-time notice
// R14 lab: the notice also names the background Scryfall card-data download (ScryfallBulk) and where to change it
const NOTICE_CSS = `.ins-ask { display: flex; gap: 12px; align-items: center; justify-content: space-between; flex-wrap: wrap;
  border: 1px solid rgba(244, 184, 96, .3); background: rgba(244, 184, 96, .06); border-radius: var(--radius-sm); padding: 8px 12px; margin: 0 0 10px; font-size: 13px; }
.ins-ask p { margin: 0; flex: 1; min-width: 260px; } .ins-ask .acts { display: flex; gap: 6px; }`;

/** Shows the one-time notice in `host` (an empty element) when the switch was never answered. Returns true if shown. */
export function mountConsent(host) {
  if (!host || insightsAsked()) { if (host) host.innerHTML = ''; return false; }
  if (host.querySelector('.ins-ask')) return true;   // already showing
  if (!document.getElementById('ins-ask-css')) {
    const st = document.createElement('style');
    st.id = 'ins-ask-css';
    st.textContent = NOTICE_CSS;
    document.head.appendChild(st);
  }
  host.innerHTML = `<div class="ins-ask" role="region" aria-label="Online deck insights">
    <p><b>Online deck insights:</b> Proliferate can look up today's card prices (Scryfall, which includes a background download of its card data at most once a day) plus combos and a second-opinion bracket (Commander Spellbook). Only card names are sent. You can change this in Settings.</p>
    <p class="ins-short ph-only"><b>Look up prices and combos online?</b> Only card names are sent (Scryfall, Commander Spellbook). Change it any time in Settings.</p><!-- R29 screens: a phone gets this short line instead (mobile.css) -->
    <div class="acts"><button type="button" class="btn sm primary" data-ins="on">${icon('check', 'sm')} Turn on</button><button type="button" class="btn sm ghost" data-ins="off">Not now</button></div></div>`;
  host.querySelectorAll('[data-ins]').forEach(b => b.onclick = () => { host.innerHTML = ''; setInsights(b.dataset.ins === 'on'); });
  return true;
}

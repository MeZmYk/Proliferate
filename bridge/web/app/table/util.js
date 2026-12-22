// Small shared helpers for the game table. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.

import { typeCodes, typePhrase } from './typewords.js';

export const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

/** R14 table (extreme boards): 12,345 up to a million, then 1.2M / 3.4B; anything not a number is shown as it is. */
export function fmtNum(n) {
  if (typeof n !== 'number' || !Number.isFinite(n)) return String(n ?? '');
  const a = Math.abs(n);
  if (a < 1e6) return Math.round(n).toLocaleString('en-US');
  const [d, u] = a < 1e9 ? [1e6, 'M'] : a < 1e12 ? [1e9, 'B'] : [1e12, 'T'];
  return (n / d).toFixed(Math.abs(n / d) < 100 ? 1 : 0).replace(/\.0$/, '') + u;
}

/** Create an element: el('div', 'cls other', '<b>html</b>') */
export function el(tag, cls, html) {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (html != null) e.innerHTML = html;
  return e;
}

export const clamp = (v, a, b) => Math.max(a, Math.min(b, v));

export const isType = (c, t) => !!c && (c.types || []).includes(t);
export const isLand = c => isType(c, 'Land');
export const isCreature = c => isType(c, 'Creature');

/** "Cast Shock (You, #136)" -> "Cast Shock" */
export const shortLabel = label => String(label ?? '').replace(/\s*\((?:[^()]*#\d+)\)\s*/g, ' ').replace(/\s+/g, ' ').trim();

/** Key for remembered answers: numbers and ids removed so the same question matches next time. */
export const promptKey = text => String(text || '').replace(/\(\s*#?\d+\s*\)|#\d+|\d+/g, '#').trim();

/**
 * R14 table: an optional "cast / play / put this card?" question (Chandra's +1, cascade, "you may cast that card"):
 * 'cast' | 'play' | 'put' | null. Such questions are never answered for you (no remembered answer, no auto rule) and
 * get the card-confirm dialog. Server fields (if sent) win: offer {verb}, mayCast / mayPlay, important.
 */
export function offerVerb(d) {
  if (!d || d.kind !== 'confirm' || d.reveal) return null;
  const o = d.offer && typeof d.offer === 'object' ? d.offer : null;
  if (o && /^(cast|play|put)$/i.test(o.verb || '')) return o.verb.toLowerCase();
  if (d.mayCast) return 'cast';
  if (d.mayPlay) return 'play';
  const p = cleanForge(d.prompt || '');
  // R15 live-practice: the coin toss ("Would you like to play or draw?", buttons Play / Draw) is not a card offer: it got
  // the card dialog with "Don't play" for Draw
  if (/play or draw|coin toss/i.test(p) || (d.options || []).some(x => /^draw$/i.test(String(x.label || '').trim()))) return null;
  if (/command zone|triggered ability|\bpay\b(?!ing its mana cost)/i.test(p)) return null;
  const m = /\b(?:do you want to |would you like to |you may )?(cast|play)\b(?! (?:first|second|a game))/i.exec(p);
  if (m && /\?|\bwithout paying\b|\bthat card\b|\(\d+\)/i.test(p)) return m[1].toLowerCase();
  if (/\bput\b.+\bonto the battlefield\b/i.test(p) && /\?/.test(p)) return 'put';
  return null;
}

/** Mana cost text "{2}{W}{U/P}" -> pip spans (symbols drawn as styled circles, letter inside: never colour alone). */
export function manaPips(cost, cls = '') {
  if (!cost) return '';
  const parts = String(cost).match(/\{[^}]+\}/g);
  if (!parts) return `<span class="tw-costtext">${esc(cost)}</span>`;
  return `<span class="tw-pips ${cls}">` + parts.map(p => {
    const s = p.slice(1, -1).toUpperCase();
    const k = /^[WUBRGC]$/.test(s) ? s : /^\d+$|^X$/.test(s) ? 'N' : s.includes('/') ? 'H' : s === 'T' ? 'T' : 'N';
    return `<i class="tw-pip tw-pip-${k}" title="${esc(p)}">${esc(s === 'T' ? '⟳' : s.replace('/', ''))}</i>`;
  }).join('') + '</span>';
}

/** 0.3.3: "{3}{4}{G}" (Forge keeps a spell's own cost and what was added to it apart) reads as 34: one number, "{7}{G}". */
export const joinGeneric = t => String(t ?? '').replace(/(?:\{\d+\}){2,}/g, m => `{${m.match(/\d+/g).reduce((a, b) => a + Number(b), 0)}}`);
/** Replace {X} symbols inside rules text with pips. */
export const richText = text => esc(text || '').replace(/\{CHAOS\}/gi, '<b>CHAOS</b>').replace(/\{[^}]+\}/g, m => manaPips(m, 'tw-inline')).replace(/\r?\n/g, '<br>');

/** Settings shared with the old /play client (same localStorage key, same shape). */
export const DEFAULTS = {
  stops: {
    enabled: true, myStops: ['MAIN1', 'MAIN2'], theirStops: [], stopWhenTargeted: true, stopWhenAttacked: true,
    stopOnMassEffects: true, stopBeforeMyTurn: true, stopOnEveryOpponentSpell: false, endTurnInterrupts: true, aiPaceMs: 600,
    autoEndTurn: true,    // R14: "End my turn automatically when I have nothing to play" (server SmartStops.autoEndTurn)
    yieldTo: [],          // card names whose spells/abilities always resolve without a stop (unless they target you)
    payMode: 'smart',     // R26 mana: auto-pay's plan: 'smart' (keeps instants castable) or 'forge' (server SmartStops.payMode)
  },
  autoPay: true,
  autoPayPreview: true,   // R10: show which sources auto-pay will tap and wait for Space (off = pay at once)
  commanderHome: true,
  autoPickSingle: true,   // R2-24: a single legal target is picked for you after a short highlight
  autoOrderTriggers: true,   // QA3 N3: triggers whose order cannot matter are ordered for you (toast)
  autoOrderMine: false,      // QA4 A2 / 0.3.3: all your own triggers and none targets or chooses: ordered for you (toast). Off by
                             // default since 0.3.3 (the order of your own triggers can matter: Hero of Bladehold); was autoOrderNoChoice
  pauseOnReveals: false,     // QA3 N7: an opponent's "Looking at cards in X's hand" is acknowledged for you
  remembered: {},
  rememberedOrders: {},
  rememberedTargets: {},     // QA3 N3: source card name -> {player} or {card: name}: "Always target Ashling with Queza"
};

export function loadSettings() {
  let saved = {};
  try { saved = JSON.parse(localStorage.getItem('play.settings') || '{}') || {}; } catch { saved = {}; }
  const s = Object.assign(structuredClone(DEFAULTS), saved);
  s.stops = Object.assign(structuredClone(DEFAULTS.stops), saved.stops || {});
  s.remembered ||= {}; s.rememberedOrders ||= {}; s.rememberedTargets ||= {};
  if (!Array.isArray(s.stops.yieldTo)) s.stops.yieldTo = [];
  delete s.stops.hold; delete s.stops.endTurn; delete s.stops.resolveAll;   // one-shot flags never persist
  return s;
}
export const saveSettings = s => { try { localStorage.setItem('play.settings', JSON.stringify(s)); } catch { /* private mode */ } };

// [key, full name, short name for narrow screens (R2-19: readable words, the full name is the tooltip)]
export const PHASES = [
  ['UNTAP', 'Untap', 'Untap'], ['UPKEEP', 'Upkeep', 'Upkeep'], ['DRAW', 'Draw', 'Draw'], ['MAIN1', 'Main 1', 'Main 1'],
  ['COMBAT_BEGIN', 'Combat', 'Combat'], ['COMBAT_DECLARE_ATTACKERS', 'Attackers', 'Attack'], ['COMBAT_DECLARE_BLOCKERS', 'Blockers', 'Block'],
  ['COMBAT_DAMAGE', 'Damage', 'Damage'], ['COMBAT_END', 'End combat', 'End cmb'], ['MAIN2', 'Main 2', 'Main 2'],
  ['END_OF_TURN', 'End step', 'End'], ['CLEANUP', 'Cleanup', 'Cleanup'],
];
export const phaseIndex = ph => {
  if (ph === 'COMBAT_FIRST_STRIKE_DAMAGE') ph = 'COMBAT_DAMAGE';
  return PHASES.findIndex(p => p[0] === ph);
};

/** Small SVG icon set (stroke icons, currentColor). */
const ICONS = {
  hand: '<path d="M7 11V5.5a1.5 1.5 0 0 1 3 0V10m0-1V4a1.5 1.5 0 0 1 3 0v6m0-4.5a1.5 1.5 0 0 1 3 0V12m0-3a1.5 1.5 0 0 1 3 0v5a7 7 0 0 1-7 7h-1a7 7 0 0 1-6-3.4L4 14a1.6 1.6 0 0 1 2.6-1.8L7 13"/>',
  library: '<rect x="5.5" y="3" width="13" height="18" rx="2"/><path d="M12 7.5l3.2 4.5-3.2 4.5-3.2-4.5z"/>',   // R19 finish (#5): a card back in line style (frame + emblem), grey like hand / graveyard / exile
  grave: '<path d="M7 21V10a5 5 0 0 1 10 0v11M5 21h14M12 9v6M9.5 11.5h5"/>',
  exile: '<path d="M7 8.2c-2.2 0-3.9 1.7-3.9 3.8s1.7 3.8 3.9 3.8c3.2 0 6.8-7.6 10-7.6 2.2 0 3.9 1.7 3.9 3.8s-1.7 3.8-3.9 3.8c-3.2 0-6.8-7.6-10-7.6z"/>',   // Round 6: an infinity sign
  poison: '<path d="M12 3c3 4 6 7.5 6 11a6 6 0 0 1-12 0c0-3.5 3-7 6-11z"/><path d="M10 14h4"/>',
  crown: '<path d="M3 8l4.5 4L12 5l4.5 7L21 8l-2 11H5z"/>',
  sword: '<path d="M14.5 3H21v6.5L10 20.5l-3-3z"/><path d="M5 15l4 4M3 21l3-3"/>',
  shield: '<path d="M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z"/>',
  check: '<path d="M5 12.5l4.5 4.5L19 7.5"/>',
  spark: '<path d="M12 2v6M12 16v6M2 12h6M16 12h6M5 5l3.5 3.5M15.5 15.5L19 19M19 5l-3.5 3.5M8.5 15.5L5 19"/>',
  log: '<path d="M6 4h10l3 3v13H6z"/><path d="M9 10h7M9 14h7M9 18h4"/>',
  gear: '<circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z"/>',
  gauge: '<path d="M4 18a8 8 0 1 1 16 0"/><path d="M12 18l4-6"/>',
  exit: '<path d="M14 4h5v16h-5M10 8l-4 4 4 4M6 12h10"/>',
  heart: '<path d="M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z"/>',
  hold: '<rect x="5" y="11" width="14" height="10" rx="2"/><path d="M8 11V7.5a4 4 0 0 1 8 0V11M12 15v2"/>',   // R19 finish (#2): a lock (keep priority), not two bars like Pause
  stop: '<circle cx="12" cy="12" r="8"/>',
  dot: '<circle cx="12" cy="12" r="4"/>',
  sleep: '<path d="M9 7h5l-5 6h5M15 13h4l-4 5h4"/>',
  close: '<path d="M6 6l12 12M18 6L6 18"/>',
  download: '<path d="M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19h14"/>',   // 2026-12-17: save the game log
  eye: '<path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/>',
  chevron: '<path d="M9 6l6 6-6 6"/>',
  warn: '<path d="M12 3l10 18H2z"/><path d="M12 10v5M12 18v.5"/>',
  link: '<path d="M10 14l4-4M8 12l-2 2a3 3 0 0 0 4 4l2-2M16 12l2-2a3 3 0 0 0-4-4l-2 2"/>',
  flag: '<path d="M5 21V4M5 4h11l-2 4 2 4H5"/>',
  undo: '<path d="M9 14L4 9l5-5"/><path d="M4 9h10.5a5.5 5.5 0 0 1 0 11H11"/>',   // R10
};
export const icon = (name, cls = '') => `<svg class="tw-ic ${cls}" viewBox="0 0 24 24" aria-hidden="true">${ICONS[name] || ''}</svg>`;

/** Human-readable name for a player relative to me. */
export const who = (name, me) => name === me ? 'You' : name;

/** Initials for a player avatar. */
export const initials = name => String(name || '?').split(/\s+/).map(w => w[0]).join('').slice(0, 2).toUpperCase();

/** Forge's loss reason enum -> words ("LifeReachedZero" -> "life reached 0"). */
const REASONS = {
  LifeReachedZero: 'life reached 0', CommanderDamage: '21 commander damage', Poisoned: '10 poison counters', Milled: 'drew from an empty library',
  Conceded: 'conceded', ConcededToAI: 'conceded', SpellEffect: 'a card effect', OpponentWon: 'an opponent won', IntentionalDraw: 'the game was a draw',
};
/** 0.3.3: one line of the end screen's "Out of the game" list: how this player went out ({reason, how} of gameOver.eliminated). */
export const outHow = (e, me) => e.teammate   // (D-218) your team is out with you: what happened to the teammate
  ? `${e.teammate === me ? 'you' : e.teammate} ${e.how === 'conceded' ? 'conceded' : 'drew from an empty library'}`
  : e.reason === 'Milled' ? REASONS.Milled
  : (e.reason === 'OpponentWon' || e.reason === 'SpellEffect') && e.how && !/card effect/.test(e.how) ? `lost to ${e.how}`
  : e.how || reasonText(e.reason) || 'out';
/** 0.3.3 (D-210): your team wins together, also when you were out before the end ({winner, winners} of gameOver). */
export const iWon = (m, me) => !!m && (m.winner === me || Array.isArray(m.winners) && m.winners.includes(me));
/** 0.3.3 (D-219): "Your team won on turn 9." for a game that ended while this page was away, '' when nobody won. */
export function wonLine(r, me) {
  if (!r || !r.winner && !(r.winners || []).length) return '';
  const team = (r.winners || []).length > 1;
  return `${iWon(r, me) ? (team ? 'Your team' : 'You') : team ? r.winners.join(' and ') : r.winner || r.winners[0]} won${r.turns ? ` on turn ${r.turns}` : ''}.`;
}
/** 0.3.3: the line under "Draw" on the end screen: why, when the server knows (gameOver.drawReason; stoppedBy = an older server). */
export const drawText = m => m.drawReason || (m.stoppedBy ? m.stoppedBy + '.' : 'Nobody won this one.');
export const reasonText = r => !r ? '' : REASONS[r] || String(r).replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase();

/** QA3 N22: Forge's third-person verbs after "You" ("You gains 2 life" -> "You gain 2 life"). */
const YOU_FORMS = { has: 'have', is: 'are', was: 'were', does: 'do', searches: 'search', scries: 'scry' };
const YOU_VERBS = new RegExp('\\bYou (has|is|was|does|loses|gains|draws|discards|sacrifices|reveals|puts|exiles|chooses|controls|pays|mills|'
  + 'searches|shuffles|returns|creates|gets|takes|deals|adds|casts|plays|attacks|blocks|wins|keeps|looks|scries|surveils|'
  + 'untaps|taps|activates|assigns|skips|flips|rolls|owns|mulligans|proliferates|investigates|fights|'
  + 'becomes|counters|destroys|copies|cycles|explores|connives|discovers|manifests|ventures|'
  + 'levels|removes|unlocks|locks|receives|names|goads|prevents|distributes|accepts|declines)\\b', 'g');   // 0.3.3 (D-40): the server's list (Decider.java)
const youForm = v => YOU_FORMS[v] || (v.endsWith('ies') ? v.slice(0, -3) + 'y' : /(ches|shes|sses|xes)$/.test(v) ? v.slice(0, -2) : v.slice(0, -1));
export const youGrammar = t => String(t ?? '').replace(YOU_VERBS, (m, v) => 'You ' + youForm(v)).replace(/\byou controls\b/g, 'you control');
/** QA3 N20: Forge tags in stack / trigger text: "[Phase: Brannoc]", "(Targeting: [[Dungrove Elder]])", "[[Name]]". */
export const stripTags = t => String(t ?? '')
  .replace(/\s*\[Phase:[^\]]*\]/gi, '')
  .replace(/\(\s*Targeting:\s*((?:\[\[[^\]]+\]\][,\s]*)+)\)/gi, (m, list) => '(targeting ' + list.replace(/\[\[|\]\]/g, '').trim() + ')')
  .replace(/\[\[([^\]]+)\]\]/g, '$1');

/** Stack text without ids and without placeholder P/T ("Psychosis Crawler - Creature * / *" -> "... - Creature"). */
export function cleanStackText(t, name) {
  const s = youGrammar(stripTags(t)).replace(/\s*\(\d+\)/g, '')
    .replace(/\b(Creature)\s+([*\dX+-]+)\s*\/\s*([*\dX+-]+)/g, (m, w, p, q) => (/[*X]/.test(p + q) ? w : `${w} ${p}/${q}`));
  // R19 finish (#7): Forge's "Hate Mirage - Corvina creates …": the stack item already shows the card and its controller,
  // so the "<its own name> - " lead is dropped (only that exact name; any other text stays as it is)
  const lead = name ? name + ' - ' : '';
  if (!lead || !s.startsWith(lead) || s.length - lead.length < 3) return s;
  const r = s.slice(lead.length);
  return r.charAt(0).toUpperCase() + r.slice(1);
}

// 0.3.3: Forge's cost codes in a question ("unless its controller pays {Discard<1/Card>}") in words
const COST_VERB = { Discard: 'discard', Sac: 'sacrifice', Exile: 'exile', ExileFromHand: 'exile', ExileFromGrave: 'exile', Return: 'return', Reveal: 'reveal', tapXType: 'tap', Mill: 'mill' };
const TYPE_LOW = /^(Card|Creature|Artifact|Enchantment|Land|Permanent|Planeswalker|Token)$/i;
const third = v => v === 'pay' ? 'pays' : v === 'discard' ? 'discards' : v + 's';
function costCode(m, pays, kind, args) {
  const [n, type = 'Card', desc] = args.split('/');
  if (/^Pay(Life|Energy)$/.test(kind)) return `${pays ? 'pays ' : 'pay '}${n} ${/Life/.test(kind) ? 'life' : 'energy'}`;
  const verb = COST_VERB[kind];
  if (!verb) return m;
  const one = n === '1';
  // 0.3.3: "discard a nonland card", not "discard a card": the rest of the type counts too
  if (!desc && /[.+]/.test(type)) {
    const w = typePhrase(type, !one, plural);
    return `${pays ? third(verb) : verb} ${/^(this card$|that card$|the top )/.test(w) ? w : one ? (w.startsWith('other ') ? 'an' : /^[aeiou]/i.test(w) ? 'an ' : 'a ') + w : `${n} ${w}`}`;
  }
  const noun = (desc || (/^CARDNAME$/.test(type) ? 'it' : type.split('.')[0])).replace(TYPE_LOW, x => x.toLowerCase());
  const what = noun === 'it' ? 'it' : kind === 'Mill' ? (one ? 'a card' : `${n} cards`) : one ? `${/^[aeiou]/i.test(noun) ? 'an' : 'a'} ${noun}` : `${n} ${plural(noun)}`;
  return `${pays ? third(verb) : verb} ${what}`;
}
/**
 * 0.3.3: a noun's plural, and the singular of Forge's "1 Creatures" / "2 Foxs" (it only ever adds an s, so only that s comes
 * off). The words that do not follow that are listed: Forge's own type list (res/lists/TypeLists.txt) plus a few common nouns.
 */
const IRREGULAR = 'Ally:Allies Army:Armies Cyberman:Cybermen Cyclops:Cyclopes Dwarf:Dwarves Elf:Elves Fungus:Fungi Harpy:Harpies Hero:Heroes Homunculus:Homunculi Mercenary:Mercenaries Mouse:Mice Nautilus:Nautili Octopus:Octopi Ox:Oxen Pegasus:Pegasi Spy:Spies Werewolf:Werewolves Wolf:Wolves Fox:Foxes Drix:Drixes Phoenix:Phoenixes Sphinx:Sphinxes Leech:Leeches Jellyfish:Jellyfishes Platypus:Platypuses Walrus:Walruses Thalakos:Thalakoses sorcery:sorceries ability:abilities library:libraries copy:copies class:classes Primarch:Primarchs Locus:Loci'.split(' ').map(x => x.split(':'));
const SAME = new Set("aetherborn astartes aurochs azra borg c'tan custodes eldrazi ferengi fish gith graveborn jem'hadar kavu kithkin kree merfolk moonfolk na'kuhl ocampa q qu sheep shi'ar starfish treefolk vau-n'akat vorta xindi spacecraft plains".split(' '));
const ONE_S = new Set([...[...SAME, ...IRREGULAR.map(x => x[0].toLowerCase())].filter(x => x.endsWith('s'))]);   // singular as it stands
const like = (w, x) => /^[A-Z]/.test(w) ? x.charAt(0).toUpperCase() + x.slice(1) : x.charAt(0).toLowerCase() + x.slice(1);
const plural = w => {
  const l = w.toLowerCase(), r = IRREGULAR.find(x => x[0].toLowerCase() === l);
  return r ? like(w, r[1]) : SAME.has(l) ? w : /(?:[xz]|ss|ch|sh)$/i.test(w) ? w + 'es' : /[^aeiou]y$/i.test(w) ? w.slice(0, -1) + 'ies' : w + 's';
};
const single = w => {
  const l = w.toLowerCase();
  if (!l.endsWith('s') || /['\u2019]s$/.test(l) || ONE_S.has(l)) return w;
  const r = IRREGULAR.find(x => x[1].toLowerCase() === l);
  return r ? like(w, r[0]) : l.endsWith('ss') && !ONE_S.has(l.slice(0, -1)) ? w : w.slice(0, -1);
};
const COUNT_LEAD = '(?:Select|Choose|Return|Sacrifice|Discard|Exile|Tap|Untap|Reveal|Remove|Put|up to|exactly)';
const ADJ = '(?:(?:other|another|target|tapped|untapped|nontoken|token|attacking|blocking|legendary|basic|nonland|creature|artifact|enchantment|land|permanent|planeswalker|instant|sorcery|time) )*';
function countWords(s) {
  return s
    // The Wise Mothman, Harold and Bob: "Select up to 1 another creature to sacrifice", "up to 3 another creatures"
    .replace(/\bup to 1 another ([^.,;:\n]*[^.,;:\s])/gi, 'another $1, or none')
    .replace(/\b((?:up to )?(?:[2-9]|\d\d+)) another /gi, '$1 other ')
    // The Dining Car: "Select 1 a creature with the least toughness"
    .replace(new RegExp(`\\b(${COUNT_LEAD}) 1 (an?) `, 'gi'), '$1 $2 ')
    // web-slinging: "Return 1 tapped creature cards to Hand" is a creature on the battlefield
    .replace(/\bReturn (\d+) ([^.,;]+?) cards? to Hand\b/g, (m, n, what) => n === '1' ? `Return ${/^[aeiou]/i.test(what) ? 'an' : 'a'} ${what} to your hand` : `Return ${n} ${plural(what)} to your hand`)
    // "up to 1 Creatures", "Select 1 cards", "up to 1 Foxs", "Select 2 Foxs"
    .replace(new RegExp(`\\b(${COUNT_LEAD}) (\\d+) (${ADJ})([A-Za-z][A-Za-z'\u2019-]*s)\\b`, 'gi'), (m, lead, n, adj, w) => {
      const s1 = single(w), s2 = TYPE_LOW.test(s1) ? s1.toLowerCase() : s1;
      return `${lead} ${n} ${adj}${n === '1' ? s2 : s1 === w ? w : plural(s2)}`;
    })
    // conspire: "Tap two untapped creature that shares a color"
    .replace(/\b(two|three|four|five|six|[2-9]|\d\d+) ((?:(?:other|untapped|tapped|nontoken) )+)(creature|artifact|permanent|land)\b(?! (?:card|token|spell))( that shares\b)?/gi, (m, n, adj, w, sh) => `${n} ${adj}${w}s${sh ? ' that share' : ''}`);
}
/** 0.3.3: a counter's name for a choice: "P1P1" -> "+1/+1", "LOYALTY" -> "Loyalty". */
export const counterName = k => { const s = String(k ?? '').trim(); const m = /^([PM])(\d+)([PM])(\d+)$/.exec(s); return m ? `${m[1] === 'P' ? '+' : '-'}${m[2]}/${m[3] === 'P' ? '+' : '-'}${m[4]}` : /^[A-Z][A-Z ]+$/.test(s) ? s.charAt(0) + s.slice(1).toLowerCase() : s; };

export function readableTypes(t) {
  return countWords(String(t)
    // 0.3.3: tags Forge leaves in trigger and target texts: a Saga chapter's "[Added once: The Eldest Reborn]", "Parent
    // Targeted:[Sol Ring]" (schemes too), Kitt Kanto's "Goad that creature. ([Bob])"
    .replace(/\s*\[Added once:[^\]]*\]/gi, '').replace(/\s*Parent Targeted:\s*\[[^\]]*\]/g, '').replace(/\s*\(\[[^\]()]*\]\)/g, '')
    .replace(/(\bpays? )?\{?\b([A-Za-z]+)<([^<>]+)>\}?/g, (m, p, k, a) => { const w = costCode(m, /^pays/.test(p || ''), k, a); return w; })
    .replace(/\b([PM]\d+[PM]\d+)\b/g, m => counterName(m))
    // 0.3.3 (staples audit #8): "Use triggered ability of Isochron Scepter? Triggered by: Isochron Scepter" says its card twice
    .replace(/(triggered ability of ([^?\n]+)\?)\s*Triggered by:\s*\2\.?/gi, '$1')
    // Finale of Devastation: "1 cards match your searching type in Alternate Zones"
    .replace(/\b(\d+) cards? match(?:es)? your searching type in Alternate Zones/gi, (m, n) => `${n} card${n === '1' ? '' : 's'} you can choose outside your library`)
    .replace(/up to -(\d+) more/g, 'up to $1 more')   // Forge's waterbend prompt counts down from the wrong side
    .replace(/^[^]*$/, x => typeCodes(x, plural))   // "Card.Blue+Other", "Creature.YouCtrl" (typewords.js)
    .replace(/\ba\(n\) other /gi, 'another ').replace(/\ba\(n\) ([aeiou])/gi, 'an $1').replace(/\ba\(n\) /gi, 'a '));
}

/** Forge markup that still reaches the log or labels: "[Zone Changer: Temple of Plenty]" -> "Temple of Plenty", "[Player: You]" -> "You". */
export const cleanForge = t => readableTypes(youGrammar(stripTags(t)))
  .replace(/\s*\[(?:Card|Activator|SpellAbility|Player)[^\]]*\]\s*$/, '')
  .replace(/\[(?:Zone Changer|Player|Card|Source|Target|Activator)[^\]:]*:\s*([^\]]+)\]/g, '$1')
  .replace(/\s*\(#?\d+\)/g, '')
  // R19 finish (#7): "Land Tax (38)\n\nSelect up to 3 cards…" read "Land Tax Select up to 3…": a short first line (the
  // card's name) without its own punctuation gets ": " before the next paragraph ("Land Tax: Select up to 3…"); and
  // "Soul Warden (12) : you gain 1 life" loses the space before its colon ("Soul Warden: you gain 1 life")
  .replace(/^([^\n]{0,59}[^\s.!?:;,(—-])[ \t]*(?:\r?\n[ \t]*){2,}(?=\S)/, '$1: ')
  .replace(/(\S)[ \t]+:(?=\s)/g, '$1:')
  .replace(/\s{2,}/g, ' ').trim()
  .replace(/(\S)\s+[-\u2013\u2014]$/, '$1');   // 0.3.3 (hunt): "All Shall Smolder in My Wake -" once its tag is gone

/**
 * 0.3.3: a question put in the player's words as it arrives (its option ids and everything the answer needs stay as sent):
 *  - read ahead: Forge asks "How many counters?"; it means the chapter to start on;
 *  - "Select up to 2 cards" when exactly 2 are needed (Brainstorm);
 *  - counter types: "P1P1 / LOYALTY".
 */
export function tidyDecision(d) {
  if (!d || typeof d.prompt !== 'string') return d;
  const src = d.source || {};
  if (d.kind === 'number' && /how many counters\?/i.test(d.prompt) && (/\bread ahead\b/i.test(src.text || src.oracleText || '') || (src.keywords || []).some(k => /^read ahead/i.test(String(k))))) {
    d.prompt = `${src.name ? src.name + ': ' : ''}Which chapter do you start on?`; d.chapter = true;
  }
  if ((d.kind === 'select' || d.kind === 'choose') && d.min > 0 && d.min === d.max) d.prompt = d.prompt.replace(new RegExp(`\\bup to ${d.max}\\b`), String(d.max));
  if (/\bcounters? type|\btypes? of counters?/i.test(d.prompt)) for (const o of d.options || []) if (!o.button && !o.card && typeof o.label === 'string') o.label = counterName(o.label);
  return d;
}

// ---------------------------------------------------------------- QA4 A2: saved trigger orders that generalise
/** One trigger row -> its source name and its text without ids, numbers or Forge tags. */
export function triggerParts(o) {
  const lab = cleanForge(o.label || '');
  const m = /^([^:]{1,60}):\s*(.*)$/.exec(lab);
  const src = (o.card && o.card.name) || (m ? m[1].trim() : lab);
  const text = promptKey((m ? m[2] : lab).replace(/\[[^\]]*\]/g, '')).replace(/\s+/g, ' ').trim().toLowerCase();
  const sk = promptKey(src).replace(/\s*#$/, '').trim().toLowerCase();   // legacy keys hold "Name #" (ids made '#')
  return { src: sk, kind: sk + ': ' + text };
}
/** Keys a saved order is stored under: the exact multiset (old format), the set of trigger kinds, the set of sources. */
export function orderKeys(d) {
  const items = d.options.filter(o => !o.button);
  const parts = items.map(triggerParts);
  return {
    exact: d.options.map(o => promptKey(o.label)).sort().join('|'),
    kinds: 'kinds:' + [...new Set(parts.map(p => p.kind))].sort().join('|'),
    srcs: 'srcs:' + [...new Set(parts.map(p => p.src))].sort().join('|'),
  };
}
/**
 * 0.3.3 (order of life triggers): the ids of an order the table answers by itself, first = resolves first (the server's list
 * and the order window count the same way). When some triggers gain you life and others make you lose it (Fountain of
 * Renewal with Phyrexian Arena), the gain goes first: the same total, and never lower on the way. Otherwise as listed.
 */
export function gainLifeFirst(items) {
  const text = o => cleanForge(o.effect || o.label || '').replace(/^[^:]{1,60}:\s*/, '');
  const gains = o => /\byou (?:\w+ )?gain\b[^.]*\blife\b|^\s*gain\b[^.]*\blife\b/i.test(text(o));
  const loses = o => /\byou\b[^.]*\blose\b[^.]*\blife\b|\beach player loses\b[^.]*\blife\b|^\s*lose\b[^.]*\blife\b/i.test(text(o)) && !gains(o);
  if (!items.some(gains) || !items.some(loses)) return items.map(o => o.id);
  return [...items.filter(gains), ...items.filter(o => !gains(o))].map(o => o.id);
}
/** Save the order the player chose under all three keys. */
export function saveOrder(settings, d, seqIds) {
  const k = orderKeys(d);
  const byId = id => d.options.find(o => o.id === id);
  const uniq = a => [...new Set(a)];
  settings.rememberedOrders[k.exact] = seqIds.map(id => promptKey(byId(id).label));
  settings.rememberedOrders[k.kinds] = uniq(seqIds.map(id => triggerParts(byId(id)).kind));
  settings.rememberedOrders[k.srcs] = uniq(seqIds.map(id => triggerParts(byId(id)).src));
}
/**
 * The saved order for this group, or null: the exact group first, then the same trigger kinds in any count
 * (Irulan + 1, 2 or 3 Fate Unravelers), then the same source cards. Items of one kind keep the server's order.
 */
export function applySavedOrder(settings, d) {
  const items = d.options.filter(o => !o.button);
  const saved = settings.rememberedOrders || {};
  const k = orderKeys(d);
  if (saved[k.exact]) {
    const used = new Set(), ids = [];
    for (const lab of saved[k.exact]) {
      const o = items.find(x => promptKey(x.label) === lab && !used.has(x.id));
      if (o) { ids.push(o.id); used.add(o.id); }
    }
    if (ids.length === items.length) return ids;
  }
  for (const [key, field] of [[k.kinds, 'kind'], [k.srcs, 'src']]) {
    const rank = saved[key];
    if (!Array.isArray(rank)) continue;
    const r = items.map((o, i) => ({ o, i, at: rank.indexOf(triggerParts(o)[field]) }));
    if (r.some(x => x.at < 0)) continue;
    return r.sort((a, b) => a.at - b.at || a.i - b.i).map(x => x.o.id);
  }
  // orders saved before QA4 (exact groups only): one with the same trigger kinds teaches this group too
  const want = k.kinds;
  for (const [key, list] of Object.entries(saved)) {
    if (/^(kinds|srcs):/.test(key) || !Array.isArray(list)) continue;
    const kinds = list.map(lab => triggerParts({ label: lab }).kind);
    if ('kinds:' + [...new Set(kinds)].sort().join('|') !== want) continue;
    const rank = [...new Set(kinds)];
    return items.map((o, i) => ({ o, i, at: rank.indexOf(triggerParts(o).kind) })).sort((a, b) => a.at - b.at || a.i - b.i).map(x => x.o.id);
  }
  return null;
}

// Decision dialogs: every question Forge asks that is not answered on the table itself. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// One consistent frame: title, prompt, cards or options, a footer with the buttons. Ordering works by
// click-sequence and by dragging. Cards inside dialogs can be hovered and right-clicked like table cards.

import { el, esc, icon, shortLabel, isLand, cleanForge, saveOrder, offerVerb, manaPips, richText, promptKey, appDialogOpen, questionHasTab, aboutCards } from './util.js';
import { goalOf, okWaits, costWords, assistOf, cantPay, autoCosts, handPay } from './casting.js';
import { capFirst, noRemember, rememberKey, unlessSkippable } from './decide.js';   // R15 table-prompts2: noRemember; R15 table-polish: unlessSkippable

const TITLES = {
  mulligan: 'Keep this hand?', mulliganBottom: 'Put cards on the bottom', confirm: 'Question', order: 'Put these in order',
  choose: 'Choose', select: 'Select', libraryTop: 'Order the top of your library', libraryBottom: 'Scry: choose cards for the bottom',
  number: 'Choose a number', text: 'Type an answer', assignDamage: 'Assign combat damage', divide: 'Divide', convoke: 'Tap to help pay',
  payMana: 'Pay the cost', target: 'Choose a target', attack: 'Attack', block: 'Block',
  chooseAbility: 'Which ability?',   // R15 table-prompts: was the raw kind "ChooseAbility"
};
// R15 table-prompts: titles that say nothing on their own; a short prompt ("Choose a source", "Do you want to pay 2 life?")
// becomes the title instead, so the dialog never reads "Choose / Choose"
const GENERIC_TITLES = new Set(['Choose', 'Select', 'Question', 'Which ability?']);
const normText = s => String(s || '').toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim();
/** R15 table-prompts: Esc answers only buttons that mean "cancel / no" (Forge's proliferate "Mine" or a coin's "Tails" is a
 *  cancel-slot button too, and a reflex Esc must never press those). */
const CANCEL_WORDS = /^(cancel|no|decline|don['’]?t\b|do not\b|skip|not now|never ?mind|close|back|keep the current)\b/i;   // R15 table-prompts2: + a retarget's "Keep the current target: …"
const isCancelLike = o => { const l = String(o.label || '').trim(); return /^cancel$/i.test(l) || (o.button === 'cancel' && !/^auto/i.test(l) && CANCEL_WORDS.test(l)); };
const MANA_WORDS = { WHITE: 'W', BLUE: 'U', BLACK: 'B', RED: 'R', GREEN: 'G', COLORLESS: 'C', COLOURLESS: 'C' };

/** Forge's trigger labels end with "[Card: …, Activator: …, SpellAbility: …]": keep the readable part. */
const cleanLabel = label => cleanForge(label);

// R15 live-practice: Forge appends "Parent Targeted:[Sol Ring]" to each later slot of a multi-slot spell; the gallery's
// "Already chosen" chips say the same thing readably
const PARENT_TARGETED = /\s*Parent Targeted:\s*\[[^\]]*\]/g;

// R15 table-polish (LO-20): an "unless" cost Forge asks as a card pick ends "(or: enters tapped. )" (Furycalm Snarl's reveal),
// and its Cancel means "don't, and that happens". Say it in words: "If you don't: Furycalm Snarl enters tapped.", "Don't reveal".
const OR_ELSE = /\s*\(or:\s*([^)]*?)\s*\)\s*$/i;
function orElseText(d, src) {
  const m = OR_ELSE.exec(cleanForge(d.prompt || ''));
  if (!m || !m[1]) return null;
  let t = m[1].replace(/\s+/g, ' ').replace(/[.\s]+$/, '');
  if (src && src.name && /^[a-z]/.test(t)) t = src.name + ' ' + t;
  return capFirst(t) + '.';
}
function dontLabel(d) {
  const p = String(d.prompt || '').replace(OR_ELSE, '');
  const verb = /\breveal/i.test(p) ? 'reveal' : /\bdiscard/i.test(p) ? 'discard' : /\bsacrific/i.test(p) ? 'sacrifice' : /\bexile/i.test(p) ? 'exile' : /\bpay\b/i.test(p) ? 'pay' : '';
  return verb ? `Don't ${verb}` : "Don't";
}

// 0.3.3: Forge asks "Exert Attackers? (first = Exerted)" as an order question: it is "which ones", the order means nothing
const isExert = d => d.kind === 'order' && /^\s*(exert|enlist) attackers\?/i.test(String(d.prompt || ''));
const exertWord = d => /^\s*enlist/i.test(String(d.prompt || '')) ? 'enlist' : 'exert';
const isCompanionAsk = d => /^\s*choose a companion\b/i.test(String(d.prompt || ''));

/** R2-22: a title that says what the question is about ("Discard", "Sacrifice") instead of "Select". */
function titleFor(d) {
  let p = String(d.prompt || '');
  // R15 live-practice: a target question's prompt can carry the whole card text (Reconstruct History: "... Exile Reconstruct
  // History. Select up to one target artifact card ..."): the title follows Forge's closing instruction, not the rules text
  if (d.kind === 'target') { p = p.replace(PARENT_TARGETED, ''); const m = /(?:^|[.!?]\s+|\n)\s*((?:Select|Choose)\b[^\n]*?)\s*$/i.exec(p); if (m) p = m[1]; }
  for (const n of [d.source && d.source.name, d.card && d.card.name]) if (n) p = p.split(n).join(' ');   // R15 table-prompts: Path to Exile's search is not an "Exile" question
  if (isLegendRule(d)) return 'Which one do you keep?';   // fb-0191
  if (d.reveal) return 'Revealed cards';            // QA3 N7: it is a reveal, not "looking at a hand" 
  if (Array.isArray(d.piles) && d.piles.length === 2) return 'Choose a pile';   // R10
  if (d.kind === 'number' && /\bX\b/.test(p)) return 'Choose X';
  if (d.chapter) return 'Which chapter do you start on?';   // 0.3.3: read ahead (util.js tidyDecision)
  if (isExert(d)) return exertWord(d) === 'enlist' ? 'Enlist with any attackers?' : 'Exert any attackers?';
  if (isCompanionAsk(d)) return 'Choose your companion';
  if (d.kind === 'libraryBottom' && d.options.filter(o => !o.button).length === 1 && (d.min || 0) === 0) return /scry/i.test(p) || /top or bottom/i.test(p) ? 'Scry 1' : 'Top or bottom?';
  if (/who would you like to start|who goes first|play first/i.test(p)) return 'Who goes first?';
  if (/play or draw/i.test(p)) return 'Play or draw?';   // R15 live-practice: the coin toss (no longer a card offer)
  if (d.kind === 'confirm' && /top of (?:your )?library or (?:your )?graveyard/i.test(p)) return 'Surveil 1';   // R15 live-practice
  if (d.kind === 'confirm' && /^\s*use triggered ability of\b/i.test(String(d.prompt || '')) && d.source?.name) return `Use ${d.source.name}'s ability?`;   // R30: it said "Question"
  // R15 table-polish (boards-c): "Do you want to pay 3 life?" said nothing about what for
  if (d.kind === 'confirm' && /\bpay (\d+) life\b/i.test(p) && d.source && d.source.name) return `Pay ${/\bpay (\d+) life\b/i.exec(p)[1]} life for ${d.source.name}?`;
  if (d.kind === 'divide' && /\bmana\b/i.test(p) && (d.options || []).some(o => MANA_WORDS[String(o.label || '').trim().toUpperCase()])) return 'Choose the mana colours';   // R15 table-prompts
  // 0.3.3 (hunt batch 2 #18: "Do you want to draw a card? If you do: you discard a card." was titled "Discard"): the title is
  // what Yes does first
  { const m = d.kind === 'confirm' && /\bdo you want to (draw|mill) (a card|\d+ cards?)\b/i.exec(p); if (m) return `${capFirst(m[1].toLowerCase())} ${m[2]}?`; }
  if (d.kind === 'convoke') return null;
  // 0.3.3 (hunt): crewing a Vehicle was just called "Select"
  if (/^\s*tap creatures with total power \d+ or more/i.test(p)) {
    const c = d.source || {}, t = `${(c.keywords || []).join(' ')} ${c.text || c.oracleText || ''}`;
    return /\bsaddle\b/i.test(t) ? 'Saddle: tap creatures' : /\bcrew\b/i.test(t) || (c.subtypes || []).includes('Vehicle') ? 'Crew: tap creatures' : 'Tap creatures';
  }
  // R17 choices: say which kind of order this is
  if (d.kind === 'order' && ((d.options || []).some(o => o.itemKind === 'replacement') || /replacement effect/i.test(p))) return 'Order the replacement effects';
  { const m = /^\s*apply replacement effect of (.+?)\?\s*$/i.exec(String(d.prompt || '')); if (m) return `Use ${m[1]}'s replacement effect?`; }   // R31 (P4): it said "Question"
  if (d.kind === 'order' && ((d.options || []).some(o => o.itemKind === 'trigger') || /simultaneous (?:abilities|triggers)/i.test(p))) return d._team ? "Order your team's triggers" : 'Order your triggers';
  if (['mulligan', 'mulliganBottom', 'order', 'libraryTop', 'libraryBottom', 'assignDamage', 'divide', 'convoke', 'number', 'text'].includes(d.kind)) return null;
  // fb-0180 (Ezri Dax as Flesh Duplicate was asked under the title "Sacrifice", a word of vanishing's reminder text): a clone's
  // question says what it is, and reminder text ("(... When the last is removed, sacrifice it.)") never makes the title
  if (d.kind === 'confirm' && /\benters? (?:the battlefield )?(?:tapped )?as a copy of\b/i.test(p)) return 'Enter as a copy?';
  p = p.replace(/\([A-Z][^()]*[.!]\)/g, ' ');
  if (/choose (a |one |two |three )?modes?\b/i.test(p)) return 'Choose a mode';
  if (/^\s*Delve:/i.test(p)) return 'Delve';   // R15 table-polish: the one delve question (BridgeController.chooseCardsToDelve)
  // R15 final-table (acceptance F7): Expressive Iteration's "... and exile one of them. Choose cards to put into hand" was
  // titled "Exile": when the prompt ends with what the pick does, the title says that
  const does = /(?:^|[.!?:]\s*|\n)\s*(?:Select|Choose)\b[^.\n]*?\bto put (?:it |them )?(into (?:your |their )?hand|on the bottom|on top|onto the battlefield|into (?:your |their )?graveyard)\b[^.\n]*[.:]?\s*$/i.exec(p);
  if (does) return { 'on the bottom': 'Put on the bottom', 'on top': 'Put on top', 'onto the battlefield': 'Put onto the battlefield' }[does[1].toLowerCase()]
    || (/hand$/i.test(does[1]) ? 'Put into your hand' : 'Put into your graveyard');
  // R30 (m3): "Search Ashling's hand?" (Vendilion Clique) is a look at a hand; a library search whose ability text names a
  // sacrifice cost (Terramorphic Expanse: "{T}, Sacrifice ...: Search your library") is a search
  { const hm = /\bsearch ([^?.\n]{1,40}?)['’]s hand\b/i.exec(p); if (hm) return `Look at ${hm[1].trim()}'s hand`; }
  if (/\bsearch your library\b/i.test(p) && !/\b(?:select|choose)\b[^.\n]*\bto (?:sacrifice|discard|exile)\b/i.test(p)) return 'Search your library';
  if (/\bdiscard/i.test(p)) return 'Discard';
  if (/\bsacrific/i.test(p)) return 'Sacrifice';
  if (/\bexile/i.test(p)) return 'Exile';
  if (/\breturn\b.*\bhand/i.test(p)) return 'Return to hand';
  if (/\btarget/i.test(p)) return 'Choose a target';
  // R15 table-prompts: "Search your library for … reveal it" is a search (it said "Reveal")
  if (/\bsearch|from your library/i.test(p)) return 'Search your library';
  if (/\breveal/i.test(p)) return 'Reveal';
  if (/\bchoose a source\b/i.test(p)) return 'Choose a source';
  if (/\bproliferate\b/i.test(p)) return 'Proliferate';
  if (/\boptional costs?\b/i.test(p)) return 'Optional costs';
  if (/\bchoose an? (player|opponent)\b/i.test(p)) { const w = RegExp.$1.toLowerCase(); return `Choose ${w === 'opponent' ? 'an' : 'a'} ${w}`; }
  return null;
}

/** The legend rule's question (the server's words, or Forge's own from an older host). */
export const isLegendRule = d => d.kind === 'select' && /^\s*Legend rule:|\bthe one to stay on battlefield\b/i.test(String(d.prompt || ''));

/**
 * fb-0191: what sets cards of one name apart in a window that lets you choose between them, as far as the pictures don't say it
 * (tapped, counters, damage and power are on them): the card itself or a token, your commander, what is attached.
 * One text per card, '' = nothing to say.
 */
export function apartWords(cards) {
  const facts = c => [c.token ? 'Token' : 'The card, not a token', c.commander ? 'Commander' : '', (c.attachments || []).length ? 'With ' + c.attachments.map(a => a.name).sort().join(', ') : ''];
  const by = new Map();
  for (const c of cards) if (c?.name && c.tapped != null) (by.get(c.name) || by.set(c.name, []).get(c.name)).push(facts(c));   // (tapped: only what is in play)
  return cards.map(c => {
    const same = c?.tapped != null && by.get(c.name) || [];
    return same.length < 2 ? '' : facts(c).filter((f, i) => f && same.some(x => x[i] !== f)).join(' \u00b7 ');
  });
}

/**
 * fb-0198 (Signal the Clans with one creature chosen: no card at all): the server's "allOrNothing" of a search that does nothing
 * with fewer cards than it wants: {guide: how to choose, warn: what is missing with the cards chosen so far, '' = enough}.
 */
export function allOrNothing(d, chosen) {
  const a = d.allOrNothing;
  if (!(a?.need > 1)) return null;
  if (a.oneByOne) return { guide: `You need all ${a.need}, one after another`, warn: `If you stop before you have ${a.need}, nothing happens` };
  const names = new Set(chosen.map(o => o.card?.name ?? o.label)).size, short = chosen.length < a.need;
  return { guide: `Choose ${a.need} at once${a.differentNames ? ', with different names' : ''}`,
    warn: short ? `With fewer than ${a.need} nothing happens` : a.differentNames && names < a.need ? `Without ${a.need} different names nothing happens` : '' };
}

/**
 * fb-0097: the line in the order window about the targets (the server's "asksTarget" on a trigger), '' when none asks. By the
 * rules they are chosen after the order, as the triggers go on the stack: the one that resolves last goes first.
 */
export function targetsNext(items) {
  const n = items.filter(o => o.asksTarget).length;
  return n > 1 ? 'You choose the targets next, one trigger at a time, starting with the one that resolves last.' : n ? 'One of these needs a target: you choose it next, after the order.' : '';
}

/** fb-0097: "1 of 3" for rows that read the same (keys: one text per row), '' for a row that is the only one of its kind. */
export function sameRows(keys) {
  return keys.map((k, i) => { const all = keys.filter(x => x === k).length; return all < 2 ? '' : `${keys.slice(0, i + 1).filter(x => x === k).length} of ${all}`; });
}

/** Tab in an order window: OK comes right after the last row. Reset is before it on the screen, and Enter there clears every number (J-34). */
export function okAfterRows(list) {
  const rows = list.filter(x => x.classList.contains('tw-oitem')), ok = list.find(x => x.classList.contains('tw-primary'));
  if (!rows.length || !ok) return list;
  const rest = list.filter(x => x !== ok);
  rest.splice(rest.indexOf(rows[rows.length - 1]) + 1, 0, ok);
  return rest;
}

/**
 * 0.3.3: the warning under "Put your commander into the command zone?". It only says what the server's "No:" text says: the
 * commander may come back to the hand, or for a cost (Squee, Jarad), or to another player, a teammate too (Grave Betrayal). '' = nothing to warn of.
 */
export function commanderWarning(d, ifNot) {
  const t = String(ifNot || '');
  const never = d.important ? ' This question is never answered for you.' : '';
  // the end of the sentence only (a player's name comes before it and can hold any words); the server doesn't mark this one important
  if (/\bunder their control\.?\s*$/i.test(t)) return `Careful: if you say No, another player can take your commander.${never}`;
  if (!d.important) return '';
  if (/\bcast it\b|goes to your hand\.?$/i.test(t)) return `Choose carefully: it can still be cast from ${d.from === 'Exile' ? 'exile' : 'there'}.${never}`;
  if (/comes? back|returns it/i.test(t)) return `Choose carefully: No leaves it where it can still come back.${never}`;
  return `Choose carefully.${never}`;
}

export function createDialogs(ctx) {
  const { root } = ctx;
  const modal = root.querySelector('.tw-modal');
  let current = null;        // the decision shown
  let minimized = false;
  // R15 table-prompts: Tab / Shift+Tab move the focus ring through this window's cards and buttons only (it used to walk
  // off into the table behind it); Enter / Space then press the focused one (confirmDefault)
  // (on window, capture: right after a page load the focus is on <body>, outside the table; removed with the table)
  addEventListener('keydown', function tabTrap(e) {
    if (!root.isConnected) { removeEventListener('keydown', tabTrap, true); return; }
    if (!questionHasTab(e, !!current && !minimized && !modal.hidden, ctx.windowOpen?.(), appDialogOpen())) return;
    const dlg = modal.querySelector('.tw-dlg'); if (!dlg) return;
    const list = okAfterRows([...dlg.querySelectorAll('.tw-dlg-body button, .tw-dlg-body .tw-tile[tabindex], .tw-dlg-body .tw-oitem[tabindex], .tw-dlg-body input, footer button, footer input, header button')]
      .filter(x => !x.disabled && !x.hidden && x.getClientRects().length));
    if (!list.length) return;
    e.preventDefault(); e.stopPropagation();
    const i = list.indexOf(document.activeElement);
    list[i < 0 ? (e.shiftKey ? list.length - 1 : 0) : (i + (e.shiftKey ? -1 : 1) + list.length) % list.length].focus();
  }, true);

  function close() { modal.hidden = true; modal.innerHTML = ''; current = null; minimized = false; root.classList.remove('tw-modal-min'); modal.style.top = ''; modal.classList.remove('tw-modal-pregame'); }

  /** R2-22: the card a question is about: "source" (server, Dec 10), "card", or the card just played when the prompt names it. */
  // R17 finish: "Mystic Gate: divide 2 mana" (a land / mana source splitting its mana while you pay for a spell; the server
  // drops the "(#id)"): that card on your battlefield (else anyone's), with the id when Forge's raw text still has it
  const MANA_DIVIDE = /^\s*([^()\r\n:]+?)(?: \(#?(\d+)\))?\s*:\s*divide \d+ mana\b/i;
  const manaDivider = d => {
    const m = d.kind === 'divide' && MANA_DIVIDE.exec(d.prompt || '');
    if (!m) return null;
    if (m[2]) { const c = ctx.findCard(Number(m[2])); if (c) return c; }
    const name = m[1].trim(), mine = ctx.player(ctx.me)?.battlefield || [];
    return mine.find(c => c.name === name) || (ctx.state?.players || []).flatMap(p => p.battlefield || []).find(c => c.name === name) || null;
  };
  function sourceCard(d) {
    if (/^mulligan/.test(d.kind)) return null;
    const md = manaDivider(d); if (md) return md;   // R17 finish: the window showed the spell being paid for (d.source), not the land that asks
    if (d.source && d.source.name) return d.source;
    if (d.card && d.card.name) return d.card;
    const last = ctx.lastSourceCard;
    if (last && last.name && String(d.prompt || '').includes(last.name)) return ctx.findCard(last.id) || last;
    const m = /^\s*(?:You (?:cast|activated) )?([^()\r\n:]+?)(?: \((\d+)\))?\s*[-:]/.exec(d.prompt || '');
    if (m && m[2]) { const c = ctx.findCard(Number(m[2])); if (c) return c; }
    return null;
  }
  /** "You activated Destroy Evil - Choose a mode" -> "Choose a mode" when the card is shown anyway. */
  const reEsc = t => String(t).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const promptText = (d, src) => {
    let full = cleanForge(d.prompt || '').replace(/^\s*You (?:cast|activated) /, '');   // N22
    if (OR_ELSE.test(full)) full = full.replace(OR_ELSE, '').replace(/([^.!?])$/, '$1.') + " If you don't: " + orElseText(d, src);   // R15 table-polish (LO-20)
    // R15 live-practice: "Targeted: Grizzly Bears" repeats the "Already chosen" chips (as F7 did in the dock)
    if (d.kind === 'target') full = full.replace(PARENT_TARGETED, '').replace(/\n\s*Targeted:[^\n]*/g, '').trim();
    // R15 live-practice: surveil 1 ("Island\n\nPut Island on the top of library or graveyard?"): the card is shown below
    if (d.kind === 'confirm' && /top of (?:your )?library or (?:your )?graveyard/i.test(full)) return `Surveil 1${src && src.name ? ` for ${src.name}` : ''}: the card below is the top card of your library. Keep it on top, or put it into your graveyard.`;
    // N14: "Move cards to top or bottom of library: choose the cards to put on the BOTTOM (in order; the rest stay on top)"
    // QA4 A5: the tile next to the text is the SOURCE (Temple of Deceit), the top card is the big card below
    if (d.kind === 'libraryBottom' && d.options.filter(o => !o.button).length === 1) return src && src.name ? `Scry 1 for ${src.name}: the card below is the top card of your library. Keep it on top or put it on the bottom.` : 'Scry 1: the card below is the top card of your library. Keep it on top or put it on the bottom.';
    // R15 table-prompts: convoke / improvise: Forge repeats the whole spell first; the instruction and the cost left come last
    else if (d.kind === 'convoke') { const keep = full.split(/\n/).map(s => s.trim()).filter(s => /^(choose .* to tap for|remaining mana cost)/i.test(s)); if (keep.length) return keep.join(' · '); }
    else if (d.kind === 'libraryBottom') full = full.replace(/^(?:Move cards to top or bottom of library|Top or bottom of your library):?\s*/i, '').replace(/choose the cards to put on the BOTTOM \(in order; the rest stay on top\)/i, 'Click the cards to put on the bottom (in order). The rest stay on top.');
    if (!src || !src.name) return full;
    // R15 table-prompts: also "Brainstorm\nSelect up to 2 cards" (name, then a new line): it became the title "Brainstorm Select…"
    // (cleanForge folds "\n\n" into one space, so the line break is looked for in Forge's raw prompt)
    const nameLine = new RegExp('^\\s*' + reEsc(src.name) + '[ \\t]*\\r?\\n').test(String(d.prompt || ''));
    const p = full.replace(new RegExp('^\\s*(?:You (?:cast|activated) )?' + reEsc(src.name) + (nameLine ? '(?:\\s*[-:]\\s*|\\s+)' : '\\s*[-:]\\s*')), '').trim();
    return p || full;
  };
  /**
   * R16 prompt: what the spell / ability does (the server's "abilityText": "Fleshbag Marauder: each player sacrifices a
   * creature", "Jaya's Immolating Inferno deals X damage to each of up to three targets") above a bare Forge prompt
   * ("Select a creature to sacrifice", "Choose X for ..."). Not for mode lists (the options are the text) or yes / no
   * questions (Forge's own question says it), nor when the prompt already says it.
   */
  function whatLine(d, over) {
    // R17 finish: a mana source's "divide N mana": the tile and prompt show the land; this line names the spell being paid for
    const md = !(over && 'src' in over) && manaDivider(d);
    if (md) return d.source && d.source.name && d.source.id !== md.id ? `<div class="tw-dlg-what">Paying for ${esc(d.source.name)}</div>` : '';
    const t = String(d.abilityText || '').replace(/\s+/g, ' ').trim();
    // 0.3.3 (split B #65): "Use this triggered ability?" says nothing when the card has two: its text goes above the question
    const bareTrigger = d.kind === 'confirm' && /\b(?:triggered|optional) ability\b/i.test(d.prompt || '');
    if (!t || (over && 'src' in over) || !(bareTrigger || ['target', 'select', 'choose', 'number', 'divide'].includes(d.kind))) return '';
    if (d.kind === 'choose' && (/\bmodes?\b/i.test(d.prompt || '') || /^choose (?:one|two|three|four|one or more|one or both|any number)\b|\u2022/i.test(t))) return '';
    const norm = s => String(s || '').toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim();
    if (norm(d.prompt).includes(norm(t))) return '';
    // (the window's header tile and name line already say which card)
    return `<div class="tw-dlg-what" title="${esc(d.abilityTrigger || t)}">${richText(capFirst(t))}</div>`;
  }
  function frame(d, title, over) {
    const src = over && 'src' in over ? over.src : sourceCard(d);   // R14 table: the card-offer dialog names its own source
    // R17 mana ("drop text that is already there"): the source's name line only when the lines above don't name it
    // ("Endless One - (X=0)" / "Choose X for Endless One" / "Endless One" said it three times next to its picture)
    const what = whatLine(d, over), ptext = (ctx.touchText || String)(over && 'prompt' in over ? over.prompt : promptText(d, src));   // R29 (m4): "Click the cards...", "CLICK 1 CARD" said for a finger
    const named = src && String(src.name || '').length > 2 && (String(ptext || '') + ' ' + what.replace(/<[^>]*>/g, ' ')).toLowerCase().includes(String(src.name).toLowerCase());
    modal.innerHTML = `<div class="tw-dlg" role="dialog" aria-modal="false" aria-label="${esc(title)}">
      <header><h2>${esc(capFirst(title))}</h2><button class="tw-min" title="Look at the battlefield (the question stays open)">${icon('eye')} View battlefield</button></header>
      <div class="tw-dlg-prompt${src ? ' tw-has-src' : ''}"><div class="tw-dlg-ptext">${what}${richText(capFirst(ptext))}${src && !named ? `<div class="tw-src-name">${esc(src.name)}</div>` : ''}</div>${d.lastError || d._err ? `<div class="tw-err">${icon('warn')} ${esc(capFirst(d.lastError || d._err))}</div>` : ''}</div>
      <div class="tw-dlg-body"></div>
      <footer><div class="tw-dlg-left"></div><span class="tw-keyhint"></span><div class="tw-dlg-right"></div></footer></div>
      <button class="tw-restore" hidden>${icon('eye')} Back to the question: ${esc(capFirst(title))}</button>`;
    if (src) { const t = el('div', 'tw-src-tile'); t.append(ctx.cards.copy(src)); modal.querySelector('.tw-dlg-prompt').prepend(t); }
    modal.querySelector('.tw-min').onclick = () => setMin(true);
    modal.querySelector('.tw-restore').onclick = () => setMin(false);
    modal.hidden = false;
    setMin(false);
    const dlg = modal.querySelector('.tw-dlg');
    dlg.classList.remove('tw-in'); void dlg.offsetWidth; dlg.classList.add('tw-in');
    return {
      body: modal.querySelector('.tw-dlg-body'),
      left: modal.querySelector('.tw-dlg-left'),
      right: modal.querySelector('.tw-dlg-right'),
      hint: modal.querySelector('.tw-keyhint'),
    };
  }
  /** Enter / Esc hints in the footer, matching what the keys really do (QA #2). */
  function hints(f) {
    const ent = modal.querySelector('footer .tw-primary:not([data-nodefault])');
    const escB = modal.querySelector('footer [data-esc]');
    const yn = modal.querySelector('footer [data-key="y"]');   // R14 table: a Yes / No with no default
    const nb = modal.querySelector('footer [data-key="n"]');
    // R19 table: buttons that show their own key ("Yes Y", "No N") are not repeated in the hint ("Y Yes · N No" said it twice)
    const h = [yn && !yn.querySelector('kbd') ? `<kbd>Y</kbd> ${esc(btnText(yn))}${nb ? ` · <kbd>N</kbd> ${esc(btnText(nb))}` : ''}` : '', ent ? '<kbd>Enter</kbd> Confirm' : '', escB && escB !== nb ? '<kbd>Esc</kbd> ' + esc(capFirst(btnText(escB).replace(/\s*\(Esc\)$/i, ''))) : nb && escB === nb ? '<kbd>Esc</kbd> ' + esc(btnText(nb)) : ''].filter(Boolean).join(' · ');
    const extra = f.hint.dataset.extra || '';   // R17 choices: a dialog's own keys (ordering: 1-9, A) next to Enter / Esc
    // (with the focus on a row of an order list Enter numbers it: the CSS hides "Enter Confirm" then)
    if (extra) f.hint.innerHTML = extra + (h ? ` · ${h}` : '').replace(' · <kbd>Enter</kbd> Confirm', '<span class="tw-h-enter"> · <kbd>Enter</kbd> Confirm</span>');
    else if (h || !f.hint.innerHTML) f.hint.innerHTML = h;   // R10: a dialog's own hint (piles: 1 / 2) stays when there is nothing else
  }
  /** R15 table-prompts: a button's words without its <kbd> key hint ("No N" read as "No"). */
  const btnText = b => [...b.childNodes].filter(n => n.nodeName !== 'KBD').map(n => n.textContent).join('').replace(/\s+/g, ' ').trim();
  function setMin(on) {
    minimized = on;
    modal.classList.toggle('tw-minimized', on);
    root.classList.toggle('tw-modal-min', on);
    const r = modal.querySelector('.tw-restore'); if (r) r.hidden = !on;
  }

  const button = (label, cls, fn) => { const b = el('button', cls || '', label); b.onclick = () => { fn(); }; return b; };
  /** A decision's own button; a plain "Cancel" also answers to Esc. */
  const optButton = (d, o, cls, fn) => {
    // R15 table-polish (LO-20): Forge's bare "Cancel" on an "(or: …)" cost is the "don't" answer: name it
    const plainCancel = /^cancel$/i.test(String(o.label || '').trim()) && OR_ELSE.test(cleanForge(d.prompt || ''));
    const b = button(esc(plainCancel ? dontLabel(d) : isCompanionAsk(d) && isCancelLike(o) ? 'No companion' : capFirst(o.label)), cls, fn);
    // QA3 N4: any real cancel button (button:"cancel" or a plain "Cancel") answers to Esc; Forge's "Auto" never does
    if (isCancelLike(o) && !/^mulligan/.test(d.kind)) b.dataset.esc = '';   // R15 table-prompts: not "Mine", "Tails"…
    return b;
  };
  /**
   * QA3 N4: X and mode questions get Cancel (Esc) whenever the decision offers a cancel option. When Forge offers
   * none (it asks X / the mode after the spell has left your hand and has no way back at that step), the footer
   * says so, and Esc explains instead of doing nothing.
   */
  const NO_CANCEL = 'No Cancel here: Forge offers no way back at this step (the spell is already being cast).';
  const hasCancel = d => d.options.some(isCancelLike);
  function noCancelNote(d, f) {
    if (hasCancel(d)) return;
    // R18 undo: the server says why in plain words ("backWhy": "Hill Giant is already resolving, so this choice can't be taken back.")
    const n = el('span', 'tw-nocancel tw-dim', `${icon('warn')} ${d.backWhy ? 'No way back here' : "Can't cancel"}`);
    n.title = d.backWhy || NO_CANCEL;
    n.dataset.why = d.backWhy || NO_CANCEL;
    f.left.append(n);
  }
  /**
   * R18 undo (owner: "there's no back button... I just want to back out"): the option that takes the whole cast back
   * ("castBack":true, server) is a "Back" button at the left end of the footer (OK stays on the right); Esc presses it.
   * Its tooltip says what it does ("Cancels the spell: Everflowing Chalice goes back to your hand...").
   */
  const isBack = o => !!(o && o.castBack);
  function backButton(d, f) {
    const o = d.options.find(isBack);
    if (!o) return null;
    const b = button(`${icon('undo')} Back`, 'tw-back', () => ctx.choose([o.id]));
    b.dataset.esc = '';
    b.title = o.backHint || 'Cancel the whole cast: sources tapped for it untap';   // soak B5: true wording
    f.left.prepend(b);
    return b;
  }

  function cardTile(o, extraCls = '') {
    const t = el('div', 'tw-tile ' + extraCls);
    t.dataset.oid = o.id;
    t.tabIndex = 0;   // R15 table-prompts: Tab reaches the cards; Enter / Space clicks the focused one
    if (o.card) {
      t.append(ctx.cards.copy(o.card, { markToken: true }));
      if (o.card.tapped) t.append(el('span', 'tw-tapbadge', 'Tapped'));   // R2-9: tiles stay upright; a badge says it
      // R2-22 / N20: no Forge tags ("[Phase: You]"), and no repeat of the card's own name before the text
      let lab = cleanLabel(shortLabel(o.label));
      if (lab.startsWith(o.card.name + ':')) lab = lab.slice(o.card.name.length + 1).trim();
      if (lab && lab !== o.card.name) t.append(el('div', 'tw-tile-lab', esc(lab)));
    } else t.append(el('div', 'tw-tile-text', esc(cleanLabel(o.label))));
    return t;
  }

  // ---------------------------------------------------------------- R8: cards that are not on the table
  const ZONES = { hand: 'hand', graveyard: 'graveyard', exile: 'exile', command: 'command zone', battlefield: 'battlefield' };
  /** Where a card is, for the gallery caption ("Your graveyard", "Alice's exile"); null if the table can't tell. */
  function zoneOf(c, d) {
    if (!c) return null;
    for (const p of ctx.state?.players || []) for (const z of Object.keys(ZONES)) {
      if ((p[z] || []).some(x => x.id === c.id)) return (p.name === ctx.me ? 'Your ' : p.name + '’s ') + ZONES[z];
    }
    if ((ctx.state?.stack || []).some(x => x.source?.id === c.id)) return 'On the stack';
    if (/librar/i.test(d?.prompt || '')) return 'Library';
    return null;
  }
  /** A card the table shows right now (battlefield, stack): those are clicked on the table, not in a gallery. */
  const onTable = c => !!c && (!!ctx.visibleEl(c.id) || (ctx.state?.stack || []).some(x => x.source?.id === c.id && ctx.stackEl(x.id)));
  /** Name (and zone) under a gallery tile: the owner could not read little name chips (R8). */
  function caption(t, o, d) {
    if (!o.card) return;
    const z = zoneOf(o.card, d);
    t.append(el('div', 'tw-tile-name', `<b>${esc(o.card.name || 'Face-down card')}</b>${z ? `<span class="tw-chip tw-zone-chip">${esc(z)}</span>` : ''}`));
    t.title = (o.card.name || '') + (z ? ' · ' + z : '') + ' · hover to read, right-click for details';
  }

  /**
   * R8 (owner): a target question whose legal targets are cards the table does not show (graveyard, exile, library,
   * a hand, the command zone): a gallery with full card images. Click selects (double-click picks at once), the big
   * button picks, Cancel / Esc cancels, "Done" stops choosing more targets. Targets that ARE on the table stay
   * clickable there (View battlefield).
   */
  function gallery(d, f) {
    const offIds = new Set(d._off || d.options.filter(o => o.card && !o.button && !onTable(o.card)).map(o => o.id));
    const items = d.options.filter(o => offIds.has(o.id));
    const onTableN = d._onTable || 0;
    const okOpt = d.options.find(o => o.button === 'ok');
    const cancel = d.options.find(o => o.button === 'cancel');
    const others = d.options.filter(o => !o.button && !o.card && !o.player);
    let sel = null;
    const slot = d._slots ? ` <span class="tw-chip">${d._step} of ${d._slots}</span>` : '';   // R14 table: multi-slot spells
    const g = el('div', 'tw-guide', (ctx.touchText || String)(`<b>${d._srcGallery ? 'Choose a source' : (d.min ?? 1) === 0 && (d.max ?? 1) <= 1 ? 'Choose up to one target' : 'Choose a target'}</b>${slot} <span class="tw-dim">— ${items.length} card${items.length === 1 ? '' : 's'} not on the table · click to select, then Choose (double-click picks at once) · hover to read, right-click for details</span>`));   // R21 mtable: touch wording
    if ((d._picked || []).length) g.insertAdjacentHTML('beforeend', ` <span class="tw-dim">Already chosen:</span> ${d._picked.map(n => n === '(none)' ? '<span class="tw-chip tw-dim">skipped</span>' : `<span class="tw-chip tw-chip-ok">${icon('check')} ${esc(n)}</span>`).join(' ')}`);
    f.body.append(g);
    // one gallery, the cards of a zone side by side (your zones first); each tile names its zone
    const zoneKey = o => { const z = zoneOf(o.card, d) || '~'; return (z.startsWith('Your') ? '0' : '1') + z; };
    const sorted = items.map((o, i) => [zoneKey(o), i, o]).sort((x, y) => x[0] < y[0] ? -1 : x[0] > y[0] ? 1 : x[1] - y[1]).map(x => x[2]);
    const ok = button('Choose', 'tw-primary', () => { if (sel) pickIt(sel); });
    const pickIt = o => { ctx.decide.notePicked?.(o.card.name, o); ctx.choose([o.id]); };
    const tiles = [];
    let doneBtn = null, doneSkip = false;
    const refresh = () => {
      for (const t of tiles) t.classList.toggle('tw-picked', !!sel && Number(t.dataset.oid) === sel.id);
      if (doneBtn) doneBtn.classList.toggle('tw-primary', !doneSkip && !sel);   // R14 table: never the default while a card is selected
      ok.disabled = !sel;
      ok.innerHTML = sel ? `${sel.selected ? 'Take back' : 'Choose'}: ${esc(shortName(sel.card.name))}` : 'Choose';
    };
    const row = el('div', 'tw-tiles tw-tiles-big tw-gallery');
    for (const o of sorted) {
      const t = cardTile(o, 'tw-gtile');
      caption(t, o, d);
      if (o.selected) { t.append(el('span', 'tw-opt-hint', 'Chosen · choose it again to take it back')); t.style.outline = '2px solid rgba(226,195,138,.85)'; t.style.outlineOffset = '2px'; }   // 0.3.3 (K-3)
      t.onclick = () => { sel = sel === o ? null : o; refresh(); };
      t.ondblclick = () => { sel = o; refresh(); pickIt(o); };
      tiles.push(t); row.append(t);
    }
    f.body.append(row);
    // R30 (m8): on a phone a lone legal card (the only spell on the stack to counter) is chosen already: one tap on Choose (0.3.3: not one you chose before: Done would take it back)
    if (ctx.phone?.active && sorted.length === 1 && !sorted[0].selected && !onTableN && !others.length) sel = sorted[0];
    if (onTableN) {
      const v = button(`${icon('eye')} ${onTableN} on the table: click there`, 'tw-gal-table', () => setMin(true));
      v.title = 'Some legal targets are on the table: look at the battlefield and click one (this window comes back with the button at the bottom)';
      f.left.append(v);
    }
    for (const o of others) f.left.append(button(esc(capFirst(cleanLabel(o.label))), '', () => ctx.choose([o.id])));
    if (cancel) f.right.append(optButton(d, cancel, '', () => ctx.choose([cancel.id])));
    // R14 table (owner: Reconstruct History returned nothing): with an "up to one" slot Forge's OK means "no target
    // here". It used to sit next to Choose as a second gold button labelled "OK", so selecting a card and pressing OK
    // skipped the slot. Now it says "Skip this one", is never the primary button, and a selected card goes first.
    // R15 table-prompts (G-11): decide.js says what OK means here ("skip" this slot, "none" at all, or "done" after picks)
    const means = d._okMeans || (okOpt && (okOpt.skip || ((d.min ?? 1) === 0 && (d.max ?? 1) <= 1)) ? 'skip' : 'done');
    const skip = okOpt && means !== 'done';
    // R14 table (second pass): the same holds for "Done" after some targets are already chosen ("up to three target
    // cards"): a selected card is sent first, and Done is the default button only while nothing is selected.
    if (okOpt) {
      const b = optButton(d, okOpt, 'tw-gal-done', () => {
        if (sel) return pickIt(sel);
        if (skip) ctx.decide.noteSkipped?.();
        ctx.choose([okOpt.id]);
      });
      if (skip && means === 'none') { b.textContent = 'None: no targets'; b.title = 'Choose no targets at all and go on'; }
      else if (skip) { b.textContent = 'Skip this one'; b.title = 'Choose no target for this slot and go on'; }
      else { if (/^ok$/i.test(String(okOpt.label).trim())) b.textContent = d._doneN ? `Done: ${d._doneN} chosen` : 'Done choosing targets'; b.title = 'Stop choosing targets (a selected card is chosen first)'; }
      doneBtn = b; doneSkip = !!skip;
      f.right.append(b);
    }
    f.right.append(ok);
    refresh();
  }

  /**
   * R10 (bug: "choose a pile" showed only the cards): Forge's pile question (Fact or Fiction, Steam Augury, Truth or
   * Tale...) as two clear groups side by side, each with its cards and its own button. Keys 1 / 2 take a pile.
   */
  function piles(d, f) {
    f.body.append(el('div', 'tw-guide', (ctx.touchText || String)('<b>Choose one pile</b> <span class="tw-dim">— hover a card to read it, right-click for details</span>')));   // R29 (M14): touch wording
    const box = el('div', 'tw-piles');
    for (const p of d.piles) {
      const o = d.options.find(x => x.id === p.option) || d.options.find(x => x.pile === p.pile);
      if (!o) continue;
      const cards = (p.cards || []).filter(c => c && c.name);
      const col = el('div', 'tw-pilebox');
      col.dataset.pile = p.pile;
      col.append(el('div', 'tw-pile-head', `<b>Pile ${p.pile}</b><span class="tw-dim">${p.count} card${p.count === 1 ? '' : 's'}${p.hidden ? ` · ${p.hidden} face down` : ''}</span>`));
      const row = el('div', 'tw-tiles tw-pile-cards');
      for (const c of cards) { const t = el('div', 'tw-tile'); t.append(ctx.cards.copy(c)); row.append(t); }
      for (let i = 0; i < (p.hidden || 0); i++) row.append(el('div', 'tw-tile tw-pile-facedown', '<span>Face down</span>'));
      if (!cards.length && !p.hidden) row.append(el('div', 'tw-dim tw-center tw-pile-empty', 'Empty pile'));
      col.append(row);
      const take = button(`Take pile ${p.pile} <kbd>${p.pile}</kbd>`, 'tw-primary tw-pile-take', () => ctx.choose([o.id]));
      take.dataset.key = String(p.pile);
      take.title = cards.length ? `Choose pile ${p.pile}: ${cards.map(c => c.name).join(', ')}` : `Choose pile ${p.pile}`;
      col.append(take);
      col.onmouseenter = () => col.classList.add('tw-pile-hot');
      col.onmouseleave = () => col.classList.remove('tw-pile-hot');
      box.append(col);
    }
    f.body.append(box);
    f.hint.innerHTML = '<kbd>1</kbd> / <kbd>2</kbd> take a pile';
  }

  function rememberBox(text) {
    const l = el('label', 'tw-check', `<input type="checkbox"> ${esc(text)}`);
    return l;
  }

  /** Open the right dialog for a decision. */
  function open(d) {
    current = d;
    modal.style.top = ''; modal.classList.remove('tw-modal-pregame');
    // R15 table-prompts2 (boards-c C-1 / C-3): a pay-or-else payment and the commander-to-the-command-zone question get their
    // own clear windows (the asking card, what each answer does, no keyboard default where the answer matters)
    if (d.kind === 'payMana' && (d.unless || d.optional)) { const a = payAskInfo(d); const f = frame(d, a.title, { src: null, prompt: a.prompt }); payAsk(d, f, a); hints(f); arm(f); return; }
    if (d.kind === 'confirm' && d.commanderMove && !d.reveal) { const a = commanderInfo(d); const f = frame(d, a.title, { src: null, prompt: a.prompt }); commanderAsk(d, f, a); hints(f); arm(f); return; }
    const offer = offerOf(d);   // R14 table: "Cast Lightning Bolt?" (Chandra's +1, cascade, "you may cast that card")
    if (offer) { const f = frame(d, offer.title, { src: offer.src, prompt: offer.prompt }); offerConfirm(d, f, offer); hints(f); return; }
    if (d.kind === 'order') d._team = itemOwners(d).size > 1 && !!ctx.state?.variant?.teams;   // 0.3.3 (hunt): an ally's triggers are ordered with yours
    let title = titleFor(d) || TITLES[d.kind] || (d.kind.startsWith('input:') ? d.kind.slice(6).replace(/^Input/, '').replace(/([a-z])([A-Z])/g, '$1 $2').trim() : d.kind);
    // R15 table-prompts: no "Choose / Choose": a prompt that only repeats the title is left out, and a generic title
    // ("Choose", "Question") takes a short one-line prompt ("Choose optional costs", "Do you want to pay 2 life?")
    let over;
    const pt = promptText(d, sourceCard(d)).trim();
    if (isCompanionAsk(d) || d.chapter || isExert(d)) over = { prompt: '', ...(isCompanionAsk(d) ? { src: null } : {}) };   // 0.3.3: the title says it; the companion is the choice itself, not the asking card
    else if (normText(pt) && normText(pt) === normText(title)) over = { prompt: '' };
    else if (GENERIC_TITLES.has(title) && pt.length >= 3 && pt.length <= 64 && !/\n/.test(pt) && !d.reveal) { title = pt.replace(/[.:]\s*$/, ''); over = { prompt: '' }; }
    // R30b (F5): before the game starts ("Who goes first?", "Play or draw?") the window leaves the top bar uncovered, so its
    // Leave and Concede (on a phone: the strip's menu) still work
    if (title === 'Who goes first?' || title === 'Play or draw?') {
      // R31 (N1): measured once the table has its layout (as the first message it came before the stylesheet: y 426)
      const place = (tries = 0) => {
        if (current !== d) return;
        const tb = (root.querySelector('.tw-stage > .tw-top') || root.querySelector('.tw-top'))?.getBoundingClientRect(), R = root.getBoundingClientRect();
        if (!tb || !tb.height || R.height > innerHeight + 2 || tb.bottom - R.top >= R.height / 3) { if (tries < 60) requestAnimationFrame(() => place(tries + 1)); return; }
        modal.style.top = Math.max(0, Math.round(tb.bottom - R.top)) + 'px'; modal.classList.add('tw-modal-pregame');
      };
      place();
    }
    const f = frame(d, title, over);
    build(d, f);
    hints(f);
    arm(f);
  }
  /** R14 table (trap sweep): a Space / Enter / Esc already on its way (passing quickly) never answers a question that just appeared. */
  function arm(f) {
    const btns = [...f.right.querySelectorAll('button'), ...f.left.querySelectorAll('button')];
    btns.forEach(b => b.classList.add('tw-arming'));
    // 0.3.3 (table audit): a second click of a double-click that lands on a question that just opened is ignored too
    // (keys were already blocked for 450 ms; clicks were not)
    const stop = e => { if (e.target.closest && e.target.closest('.tw-arming')) { e.stopPropagation(); e.preventDefault(); } };
    btns.forEach(b => b.addEventListener('click', stop, true));
    setTimeout(() => btns.forEach(b => { b.classList.remove('tw-arming'); b.removeEventListener('click', stop, true); }), 450);
  }
  function build(d, f) {
    if (d.kind === 'libraryBottom' && d.options.filter(o => !o.button).length === 1 && (d.min || 0) === 0) return scryOne(d, f);
    if (d.kind === 'mulligan') return mulligan(d, f);
    if (d.kind === 'mulliganBottom') return mulliganBottom(d, f);
    if (d.kind === 'confirm') return confirm(d, f);
    if (d.kind === 'number') return number(d, f);
    if (d.kind === 'text') return textInput(d, f);
    if (d.kind === 'assignDamage' || d.kind === 'divide') return amounts(d, f);
    if (d.kind === 'target' || d._srcGallery) return gallery(d, f);   // R17 choices: sources that are not on the table
    if (Array.isArray(d.piles) && d.piles.length === 2) return piles(d, f);   // R10: Fact or Fiction, Steam Augury...
    if (d.ordered || d.kind === 'order' || d.kind === 'libraryTop' || d.kind === 'libraryBottom') return ordered(d, f);
    return pick(d, f);
  }

  // ---------------------------------------------------------------- mulligan / confirm
  // ---------------------------------------------------------------- mulligan (QA #6)
  // Forge (London mulligan): "mulligan" Keep / Mulligan. After a Mulligan it deals 7 and asks
  // "mulliganBottom" ("Return N card(s)") one click at a time; then "mulligan" again with the smaller hand.
  // The table shows the hand with Keep / Mulligan, then ONE bottom dialog with N picks and a live preview
  // of the hand you keep; decide.js sends the clicks one by one. A "Return 0" step is answered silently.
  function handLine(hand) {
    const lands = hand.filter(isLand).length;
    return `${hand.length} card${hand.length === 1 ? '' : 's'} · ${lands} land${lands === 1 ? '' : 's'}`;
  }
  function mulligan(d, f) {
    const hand = ctx.player(ctx.me)?.hand || [];
    const row = el('div', 'tw-tiles tw-tiles-big');
    for (const c of hand) { const t = el('div', 'tw-tile'); t.append(ctx.cards.copy(c)); row.append(t); }
    if (hand.length) { f.body.append(row); f.body.append(el('div', 'tw-center tw-mull-sum', handLine(hand))); }
    else f.body.append(el('div', 'tw-dim tw-center tw-mull-wait', 'Dealing your hand…'));
    const n = ctx.mulligans || 0;
    // QA #6c / QA3 N16: say exactly what the next mulligan costs. Multiplayer (3+ players): the first one is free.
    const multi = (ctx.state?.players || []).length > 2 || !!ctx.freeMull;
    const cost = Math.max(0, n + 1 - (multi ? 1 : 0));
    f.body.append(el('div', 'tw-dim tw-center', (n ? `You have taken ${n} mulligan${n > 1 ? 's' : ''}. ` : '')
      + (cost === 0 ? '<b>Free mulligan:</b> shuffle this hand away and draw a new 7; you keep all 7.'
        : `Mulligan: shuffle this hand away and draw a new 7, then put <b>${cost}</b> card${cost > 1 ? 's' : ''} on the bottom. You'll keep ${Math.max(0, 7 - cost)}.`)));
    for (const o of [...d.options].sort((a, b) => /^keep/i.test(a.label) - /^keep/i.test(b.label))) {   // R19 table: Keep (the gold answer) at the right, as in every window
      const keep = /^keep/i.test(o.label);
      f.right.append(button(esc(capFirst(o.label)), keep ? 'tw-primary' : '', () => { if (!keep) ctx.mulligans = n + 1; ctx.choose([o.id]); }));
    }
    // N13: the header's Concede is under the dialog's backdrop: offer it here too
    if (ctx.askConcede) { const c = button(`${icon('flag')} Concede`, 'tw-btn-concede', () => ctx.askConcede()); c.title = 'Concede this game'; f.left.append(c); }
  }
  function mulliganBottom(d, f) {
    const n = ctx.decide.bottomCount(d);
    const items = d.options.filter(o => o.card);
    const auto = d.options.find(o => o.button === 'cancel' && /auto/i.test(o.label));
    const picked = [];
    const sect1 = el('div', 'tw-sect'), pool = el('div', 'tw-tiles tw-tiles-big');
    const sect2 = el('div', 'tw-sect'), keep = el('div', 'tw-tiles tw-keepgrid');
    f.body.append(sect1, pool, sect2, keep);
    // QA #6b: Forge asks "Keep?" again after the bottom step. The table asks once per hand: keeping here
    // (putting cards on the bottom) answers that "Keep?" for you; "Mulligan again" lets Forge put any cards
    // back, then answers it with Mulligan.
    const ok = button('OK', 'tw-primary', () => { ctx.mullAfterBottom = 'keep'; ctx.decide.startBottom(picked.map(o => o.card.id)); });
    const again = button(`Mulligan again (keep ${Math.max(0, items.length - n - 1)})`, '', () => {
      ctx.mullAfterBottom = 'mulligan'; ctx.mulligans = (ctx.mulligans || 0) + 1;
      if (auto) ctx.choose([auto.id], false); else ctx.decide.startBottom(items.slice(0, n).map(o => o.card.id));
    });
    again.title = 'Shuffle this hand away too and draw a new 7 (one more card goes to the bottom)';
    f.left.append(again);
    if (auto) f.left.append(button('Let Forge choose', '', () => { ctx.mullAfterBottom = 'keep'; ctx.choose([auto.id]); }));
    f.left.append(button('Clear', '', () => { picked.length = 0; draw(); }));
    f.right.append(ok);
    function draw() {
      sect1.innerHTML = (ctx.touchText || String)(`Click <b>${n}</b> card${n === 1 ? '' : 's'} to put on the bottom of your library · <b>${picked.length} of ${n}</b> chosen`);   // R29 (m4): "Tap" on a phone
      pool.innerHTML = '';
      for (const o of items) {
        const t = cardTile(o);
        const i = picked.indexOf(o);
        if (i >= 0) { t.classList.add('tw-picked'); t.prepend(el('span', 'tw-num-badge', 'B')); t.title = 'Going to the bottom (click to keep it)'; }
        t.onclick = () => {
          const k = picked.indexOf(o);
          if (k >= 0) picked.splice(k, 1);
          else if (picked.length < n) picked.push(o);
          else if (n === 1) { picked.length = 0; picked.push(o); }
          draw();
        };
        pool.append(t);
      }
      const kept = items.filter(o => !picked.includes(o)).map(o => o.card);
      sect2.textContent = `The hand you keep: ${handLine(kept)}`;
      keep.innerHTML = '';
      for (const c of kept) { const t = el('div', 'tw-tile tw-tile-mini'); t.append(ctx.cards.copy(c)); keep.append(t); }
      ok.disabled = picked.length !== n;
      ok.textContent = picked.length === n ? `Keep · put ${n} on the bottom` : `OK (${picked.length}/${n})`;
    }
    draw();
  }

  /**
   * R14 table (owner: Chandra's +1 cast the exiled card without showing it): an optional cast / play / put of a card.
   * Finds the card (server "offer.card" / "offerCard", else the id or name in the prompt, else the question's card),
   * the source that offers it, the cost, and what happens if you decline ("If you don't, Chandra deals 2 damage to each
   * opponent", read from the server's "ifNot" or from the source's rules text). Null when it is not such a question.
   */
  function offerOf(d) {
    let verb = offerVerb(d); if (!verb) return null;
    const o = d.offer && typeof d.offer === 'object' ? d.offer : {};
    const raw = String(d.prompt || ''), p = cleanForge(raw);
    const st = ctx.state || {};
    const top = (st.stack || [])[0];
    const byName = n => {
      if (!n) return null;
      for (const pl of st.players || []) for (const z of ['exile', 'graveyard', 'hand', 'battlefield', 'command']) {
        const c = (pl[z] || []).find(x => x && x.name === n); if (c) return c;
      }
      const s = (st.stack || []).find(x => x.source && x.source.name === n);
      return s ? s.source : null;
    };
    let card = o.card || d.offerCard || null;
    if (!card && d.card && d.source && d.card.id !== d.source.id) card = d.card;
    if (!card) { const m = /\((\d+)\)/.exec(raw); if (m) card = ctx.findCard(Number(m[1])); }
    if (!card) {
      const m = /\b(?:cast|play|put)\s+(.+?)(?:\s*\(\d+\))?(?:\s+(?:without|from|onto|for|this|now)\b.*)?\s*\?\s*$/i.exec(raw.replace(/\s*\[[^\]]*\]\s*/g, ' ').trim());
      const n = m && m[1].replace(/^(?:the |that |this )?card\s*/i, '').trim();
      if (n && !/^(it|that card|the card|this card|them|one)$/i.test(n)) card = byName(n) || (d.card && d.card.name === n ? d.card : null) || { name: n };
    }
    if (!card && d.card && d.card.name && p.includes(d.card.name)) card = d.card;
    if (card && card.id != null) card = ctx.findCard(card.id) || card;
    let src = o.source || (d.source && (!card || d.source.id !== card.id) ? d.source : null);
    if (!src && top && top.source && (!card || top.source.id !== card.id) && top.controller === ctx.me) src = top.source;
    if (!src && ctx.lastSourceCard && (!card || ctx.lastSourceCard.id !== card.id)) src = ctx.lastSourceCard;
    if (src && src.id != null) src = ctx.findCard(src.id) || src;
    const free = /without paying/i.test(p) || o.free === true;
    const cost = free ? '' : (o.cost || d.cost || (card && card.manaCost) || '');
    let ifNot = String(o.ifNot || d.ifNot || d.otherwise || '').replace(/^\s*if (?:you|they) don['’]t[^,]*,\s*/i, '').replace(/\.\s*$/, '');
    if (!ifNot) for (const t of [top && top.text, src && src.text, d.source && d.source.text]) {
      const m = t && /\bif (?:you|they) don['’]t(?:\s+(?:cast|play)\s+(?:it|that card|the card|them|one of them|a spell this way))?,\s*([^.]+)\./i.exec(cleanForge(t));
      if (m) { ifNot = m[1].trim(); break; }
    }
    if (verb === 'play' && card && Array.isArray(card.types) && card.types.length && !card.types.includes('Land')) verb = 'cast';   // Forge says "play" for spells too
    const V = verb === 'put' ? 'Put' : capFirst(verb);
    const name = card && card.name ? card.name : 'this card';
    return {
      verb, card, src, cost, free, ifNot,
      costText: free ? '' : costWords(o), noTarget: o.noTarget ? o.noTargetText || 'No legal target right now' : '',   // 0.3.3 (B-93, CA-2b)
      title: verb === 'put' ? `Put ${name} onto the battlefield?` : `${V} ${name}?`,
      // 0.3.3 (hunt batch 2 #20): the same offer again after Cancel says so
      prompt: (o.again ? 'It isn’t cast yet. ' : '') + (src && src.name ? `${src.name}: ` : '') + (verb === 'put' ? 'you may put this card onto the battlefield.' : `you may ${verb} this card${free ? ' without paying its mana cost' : ''}.`),
      yesLabel: verb === 'put' ? 'Put it onto the battlefield' : V, noLabel: verb === 'put' ? "Don't" : `Don't ${verb}`,
    };
  }
  function offerConfirm(d, f, offer) {
    // R15 live-practice: discover asks "cast it without paying its mana cost or put it into your hand?" with Forge's
    // buttons Cast / Hand; the second one was relabelled "Don't cast", which hid that the card goes to your hand
    const declines = d.options.filter(o => o.button !== 'pass' && !/^(yes|ok|play|cast|accept|put)/i.test(String(o.label)));
    const toHand = declines.length === 1 && /^(?:put (?:it )?into (?:your )?)?hand$/i.test(String(declines[0].label).trim());
    if (toHand) { offer = { ...offer, noLabel: 'Put it into your hand', ifNot: offer.ifNot || 'it goes into your hand' }; }
    const many = (d.offer && Array.isArray(d.offer.cards) ? d.offer.cards : []).filter(c => c && c.name);
    const list = many.length ? many : offer.card ? [offer.card] : [];
    if (list.length) {
      const row = el('div', 'tw-tiles tw-tiles-big tw-offer');
      for (const c of list) { const t = el('div', 'tw-tile'); t.append(ctx.cards.copy(c)); row.append(t); }
      f.body.append(row);
    }
    const lines = [];
    if (offer.free) lines.push('<b>Cost:</b> free (without paying its mana cost)' + (/\{X\}/i.test(offer.card?.manaCost || '') ? `<br><b>${manaPips('{X}')} is 0</b> when you cast it this way` : ''));   // 0.3.3 (split C CA-17)
    else if (offer.costText) lines.push(`<b>Cost:</b> ${richText(offer.costText)}`);   // 0.3.3 (B-93): the life or the discard in it too
    else if (offer.cost) lines.push(`<b>Cost:</b> ${manaPips(offer.cost)}`);
    if (offer.noTarget) lines.push(`<span class="tw-warn-text">${icon('warn')} ${esc(offer.noTarget)}</span>`);   // 0.3.3 (CA-2b)
    if (offer.ifNot) lines.push(`<b>If you don't:</b> ${esc(capFirst(offer.ifNot))}`);
    lines.push((ctx.touchText || String)('<span class="tw-dim">Hover the card to read it · right-click for details</span>'));   // R30b (M11)
    f.body.append(el('div', 'tw-center tw-offer-info', lines.join('<br>')));
    const yes = d.options.find(o => o.button !== 'pass' && /^(yes|ok|play|cast|accept|put)/i.test(String(o.label))) || d.options[0];
    const others = d.options.filter(o => o !== yes);
    // R15 table-prompts (trap: a default Yes on an optional action): Enter / Space no longer cast it. The gold button
    // still marks the usual answer, but it is clicked, or Y; Don't is N (or Esc, as before).
    for (const o of others) {
      const b = button(esc(others.length === 1 ? offer.noLabel : capFirst(o.label)), '', () => ctx.choose([o.id]));
      if (others.length === 1) { b.dataset.esc = ''; b.dataset.key = 'n'; b.insertAdjacentHTML('beforeend', ' <kbd>N</kbd>'); }
      f.right.append(b);
    }
    if (yes) {
      const b = button(esc(offer.yesLabel) + ' <kbd>Y</kbd>', offer.noTarget ? 'tw-cant-now' : 'tw-primary', () => ctx.choose([yes.id]));
      b.dataset.nodefault = ''; b.dataset.key = 'y';
      b.title = `${offer.yesLabel} ${offer.card && offer.card.name ? offer.card.name : 'it'} (click or press Y; Enter and Space do not answer this question)`;
      f.right.append(b);
    }
    // a Space / Enter / Esc already on its way (passing quickly) must not answer a question that just appeared
    const btns = [...f.right.querySelectorAll('button')];
    btns.forEach(b => b.classList.add('tw-arming'));
    setTimeout(() => btns.forEach(b => b.classList.remove('tw-arming')), 450);
  }

  function confirm(d, f) {
    if (d.reveal) return revealConfirm(d, f);
    // R15 table-prompts2 (coordinator): no "Always give this answer" where replaying it would be wrong (see noRemember)
    const rem = noRemember(d) ? null : rememberBox('Always give this answer');
    if (rem) f.left.append(rem);
    const cardOpts = d.options.filter(o => o.card);
    // R15 table-polish (boards-c): a "pay N life?" question quotes the line of its card that asks for the life
    // (Shatterskull, the Hammer Pass: "As it enters, you may pay 3 life. If you don't, it enters tapped.")
    if (/\bpay \d+ life\b/i.test(d.prompt || '')) {
      const sc = sourceCard(d);
      const txt = sc ? String(sc.text || sc.oracleText || ctx.inspect?.textFor?.(sc) || '') : '';
      const line = txt.split(/\r?\n+/).map(s => cleanForge(s)).find(s => /\bpays? (?:\d+|X) life\b/i.test(s));
      if (sc && sc.name && line) f.body.append(el('div', 'tw-center tw-offer-info', `<span class="tw-dim">${esc(sc.name)}: “${esc(line)}”</span>`));
    }
    // the card the question is about (d.card / d.source) is shown by frame() as the header tile (R2-22)
    if (cardOpts.length) { const row = el('div', 'tw-tiles'); cardOpts.forEach(o => row.append(cardTile(o))); f.body.append(row); }
    // R15 live-practice: a question about a card other than its source (the server's "card": surveil 1's top card) shows it
    else if (d.card && d.card.name && d.card.name !== '(hidden)' && d.source && d.card.id !== d.source.id) { const row = el('div', 'tw-tiles tw-tiles-big tw-offer'); const t = el('div', 'tw-tile'); t.append(ctx.cards.copy(d.card)); row.append(t); f.body.append(row); }
    // remembered answers are per card when the question names one (paying life for one land is not a rule for all)
    const memKey = rememberKey(d);   // 0.3.3: per card, else per source, and per ability (decide.js)
    // R14 table (trap sweep, same class as the Chandra report): a plain Yes / No about an optional action ("Use the
    // optional ability of Sunspeaker? (pay {1})", "Do you want to pay {2}?", "Use triggered ability?") had Yes as the
    // default, so a Space pressed to pass priority said Yes (and paid). It now has NO default: click, or Y / N.
    // Questions with their own answer words (Play / Draw, Keep) and the command-zone question keep their default.
    const lab = o => String(o.label || '').trim();
    const answers = d.options.filter(o => !isBack(o));   // R18 undo: conspire / casualty: Yes / No, and Back (the whole cast)
    const yn = answers.length === 2 && answers.some(o => /^yes$/i.test(lab(o))) && answers.some(o => /^no$/i.test(lab(o)))
      && !/command zone/i.test(d.prompt || '');
    // R15 table-prompts (coordinator, server field from boards-a): "defaultNo":true = Forge's own default is No ("Untap
    // X?" for a stolen creature, some binary choices): the No / cancel option is the primary button (Enter / Space), and
    // no other button is. Questions without a Forge default stay default-less (above).
    const noDefault = d.defaultNo ? (answers.find(o => o.button === 'cancel') || answers.find(o => /^no$/i.test(lab(o)))) : null;
    backButton(d, f);   // R18 undo
    for (const o of answers) {
      const b = optButton(d, o, noDefault ? (o === noDefault ? 'tw-primary' : '') : !yn && o.button !== 'pass' && /^(yes|ok|keep|play|accept|command)/i.test(o.label) ? 'tw-primary' : '', () => {
        if (rem && rem.querySelector('input').checked) { ctx.settings.remembered[memKey] = o.label; ctx.saveSettings(); }
        ctx.choose([o.id]);
      });
      if (yn) { const y = /^yes$/i.test(lab(o)); b.dataset.key = y ? 'y' : 'n'; b.insertAdjacentHTML('beforeend', ` <kbd>${y ? 'Y' : 'N'}</kbd>`); }
      f.right.append(b);
    }
    // R19 table: the answer that goes ahead sits at the right end, as in every window (scry: Bottom | Keep on top, offers:
    // Don't | Cast, mulligan: Mulligan | Keep): Yes after No, the gold answer last (never a cancel moved there)
    const ahead = yn ? f.right.querySelector('[data-key="y"]') : f.right.querySelector('.tw-primary:not([data-esc])');
    if (ahead && ahead !== f.right.lastElementChild) f.right.append(ahead);
  }

  /**
   * R3: "Looking at cards in Bob's hand": a confirm with "reveal":true and the cards in "cards". The cards are the
   * point, so they are shown big; "OK" closes it, the "pass" button ("OK, and pass until end of turn") is Forge's
   * End Turn, never a cancel. Nothing to remember here.
   */
  function revealConfirm(d, f) {
    const list = (d.cards || []).filter(c => c && c.name);
    if (list.length) {
      const row = el('div', 'tw-tiles tw-tiles-big tw-reveal-grid');
      for (const c of list) { const t = el('div', 'tw-tile'); t.append(ctx.cards.copy(c)); row.append(t); }
      f.body.append(row);
      f.body.append(el('div', 'tw-dim tw-center', (ctx.touchText || String)(`${list.length} card${list.length === 1 ? '' : 's'} · hover to read, right-click for details`)));   // R27 touch
    } else f.body.append(el('div', 'tw-dim tw-center', 'No cards to show.'));
    const pass = d.options.filter(o => o.button === 'pass');
    const rest = d.options.filter(o => o.button !== 'pass');
    for (const o of pass) {
      const b = optButton(d, o, '', () => ctx.choose([o.id]));
      b.title = 'Close, and pass priority until the end of this turn (it still stops if something targets you)';
      f.right.append(b);
    }
    rest.forEach((o, i) => f.right.append(optButton(d, o, i === 0 ? 'tw-primary' : '', () => ctx.choose([o.id]))));
  }

  /** QA3 N14: scry 1 (one card, top or bottom): the card big and two buttons, no drop zone. */
  function scryOne(d, f) {
    const o = d.options.find(x => !x.button);
    const row = el('div', 'tw-tiles tw-tiles-big tw-scry1');
    row.append(cardTile(o));
    f.body.append(row);
    f.body.append(el('div', 'tw-dim tw-center', 'Keep this card on top of your library, or put it on the bottom?'));
    const bottom = button(`Bottom <kbd>B</kbd>`, 'tw-scry-bottom', () => ctx.choose([o.id]));
    const top = button(`Keep on top <kbd>T</kbd>`, 'tw-primary', () => ctx.choose([]));
    bottom.dataset.key = 'b'; top.dataset.key = 't';
    f.right.append(bottom, top);
  }

  // ---------------------------------------------------------------- number / text
  // QA #16: amounts of mana (X) carry "affordableMax" (what your untapped sources and pool can pay). The stepper
  // stops there, "Max" jumps there, and short lists mark the values above it.
  function number(d, f) {
    const aff = typeof d.affordableMax === 'number' && d.affordableMax >= d.min ? d.affordableMax : null;
    if (d.options.some(o => !o.button)) {        // short range: one button per number (a lone Cancel is not a range)
      const grid = el('div', 'tw-numgrid');
      for (const o of d.options.filter(o => o.button !== 'cancel')) {
        const unaff = o.affordable === false || (aff != null && Number(o.label) > aff);
        const b = button(esc(o.label), 'tw-num' + (unaff ? ' tw-num-unaff' : ''), () => ctx.choose([o.id]));
        if (unaff) b.title = 'More than your untapped mana can pay right now';
        grid.append(b);
      }
      f.body.append(grid);
      if (aff != null) f.body.append(el('div', 'tw-dim tw-center', `You can pay up to <b>${aff}</b> right now. Dashed values may not be affordable.`));
      for (const o of d.options.filter(o => o.button === 'cancel' && !isBack(o))) f.right.append(optButton(d, o, '', () => ctx.choose([o.id])));
      backButton(d, f);   // R18 undo
      noCancelNote(d, f);
      return;
    }
    // R7 QA: "affordable" is an estimate (cost reducers, treasures and mana creatures can beat it), so it guides
    // (Max jumps there, a warning shows above it) but never blocks a bigger number the rules allow.
    // R18 undo (owner: "it calculates for me the max amount of times I could kick"): a headline "You can afford up to N",
    // "Max (N)", and + stops there (a bigger number can still be typed, with the warning).
    const max = d.max > 1e6 ? null : d.max;
    const phoneX = !!ctx.phone?.active && /\bX\b/.test(d.prompt || '') && aff != null;
    const top = aff != null ? (max != null ? Math.min(max, aff) : aff) : max;
    if (aff != null) f.body.append(el('div', 'tw-afford', `You can afford up to <b>${top}</b> <span class="tw-dim">with your untapped mana (lands, mana rocks, Treasures, floating mana)</span>`));
    // R29 (m1, Fireball): "costs {1} more to cast for each target beyond the first": say so before X is chosen (it became
    // "Can't pay this" only after the targets were picked)
    { const src = d.source?.text || ctx.lastSourceCard?.text || '';
      const per = /costs? \{(\d+)\} more to cast for each target beyond the first/i.exec(src);
      if (aff != null && per) f.body.append(el('div', 'tw-dim tw-center tw-afford-note', `Each target after the first costs ${manaPips(`{${per[1]}}`)} more: with 2 targets you can afford up to <b>${Math.max(0, top - Number(per[1]))}</b>, with 3 up to <b>${Math.max(0, top - 2 * Number(per[1]))}</b>.`)); }
    const wrap = el('div', 'tw-stepper', `<button class="tw-dec" title="One less">−</button><input type="number" min="${d.min}" ${max != null ? `max="${max}"` : ''} value="${d.min}"><button class="tw-inc" title="One more">+</button>${top != null ? `<button class="tw-max" title="${aff != null ? 'The most your untapped mana can pay' : 'The highest number allowed'}">Max${aff != null ? ` (${top})` : ''}</button>` : ''}`);
    const inp = wrap.querySelector('input');
    const note = el('div', 'tw-dim tw-center');
    let okB = null;
    const say = () => {
      const v = Number(inp.value);
      // R14 table (trap sweep): the stepper starts at the lowest value (often 0); the OK button says what it sends
      const xv = inp.value === '' ? d.min : v;
      if (okB) okB.textContent = /\bX\b/.test(d.prompt || '') ? (phoneX ? `Cast with X = ${xv}` : `OK: X = ${xv}`) : `OK: ${xv}`;   // R30 (M13): what the tap does
      note.innerHTML = aff != null
        ? (v > aff ? `<span class="tw-warn-text">${icon('warn')} More than your untapped mana seems able to pay (about <b>${aff}</b>)</span>`
          : `From ${d.min}${max != null ? ' to ' + max : ''} · <span class="tw-aff">${icon('check')} Affordable</span>`)   // R18 undo: the headline says how many
        : `From ${d.min}${max != null ? ' to ' + max : ''}`;
    };
    const setV = v => {
      v = Number.isFinite(v) ? Math.round(v) : d.min;
      inp.value = Math.max(d.min, max != null ? Math.min(max, v) : v);
      wrap.querySelector('.tw-inc').disabled = (max != null && Number(inp.value) >= max) || (aff != null && Number(inp.value) >= top);   // R18 undo: + stops at what you can afford
      if (aff != null) wrap.querySelector('.tw-inc').title = Number(inp.value) >= top ? 'That is the most your untapped mana can pay (type a bigger number if you have other mana)' : 'One more';
      wrap.querySelector('.tw-dec').disabled = Number(inp.value) <= d.min;
      say();
    };
    wrap.querySelector('.tw-dec').onclick = () => setV(Number(inp.value) - 1);
    wrap.querySelector('.tw-inc').onclick = () => setV(Number(inp.value) + 1);
    const mx = wrap.querySelector('.tw-max'); if (mx) mx.onclick = () => setV(top);
    inp.oninput = () => { if (inp.value !== '' && max != null && Number(inp.value) > max) setV(Number(inp.value)); else say(); };
    f.body.append(wrap, note);
    const ok = button('OK', 'tw-primary', () => { setV(Number(inp.value)); ctx.reply({ number: Number(inp.value) }); });
    okB = ok;
    inp.onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); if (!ok.classList.contains('tw-arming')) ok.click(); } };
    for (const o of d.options.filter(o => o.button && !isBack(o))) f.right.append(optButton(d, o, '', () => ctx.choose([o.id])));
    f.right.append(ok);
    backButton(d, f);   // R18 undo
    noCancelNote(d, f);
    // R30 (M13): on a phone the X of a spell starts at the most you can afford ("Cast with X = 3"): 0 cast Banefire for nothing
    setV(phoneX && top != null && top > d.min ? top : d.min);
    // R23 table: on a touch screen the field is not focused (that raised the phone's keyboard over the sheet; - / + / Max
    // are there); a tap on it still types, with the number keypad
    if (root.classList.contains('tw-touch')) inp.inputMode = 'numeric';
    else setTimeout(() => { inp.focus(); inp.select(); }, 30);
  }

  function textInput(d, f) {
    const inp = el('input', 'tw-textin');
    inp.type = d.numeric ? 'number' : 'text';
    inp.value = d.initial || '';
    f.body.append(inp);
    const ok = button('OK', 'tw-primary', () => ctx.reply({ text: inp.value }));
    inp.onkeydown = e => { if (e.key === 'Enter') ok.click(); };
    for (const o of d.options.filter(o => o.button)) f.right.append(optButton(d, o, '', () => ctx.choose([o.id])));
    f.right.append(ok);
    setTimeout(() => inp.focus(), 30);
  }

  // ---------------------------------------------------------------- choose / select / convoke / input:*
  // modal spells (QA #15): Forge may ask "Choose a mode" once per mode with the same prompt; remember what
  // was picked so the second question says "mode 2" and shows the first choice.
  let modeRun = null;          // {key, labels[], step}
  const NUM = ['zero', 'one', 'two', 'three', 'four', 'five'];
  function pick(d, f) {
    // R15 live-modes: an optional "discard two" (Thrilling Discovery) arrives as min 1 so that Cancel alone is valid; OK
    // needs pickMin cards (Forge refused one: "choose 2"). Cancel stays its own button.
    if (d.pickMin > d.min) d.min = Math.min(d.pickMin, d.max);
    // R6 QA: Forge's "Choose a source" list (Deflecting Palm, prevention effects) has section rows such as
    // "--PERMANENTS:-- (#-1)"; they were drawn as choosable tiles and picking one asked again forever
    const header = o => !o.card && /^--[^-].*--\s*(\(#-\d+\))?$/.test(String(o.label || '').trim());
    // R15 table-prompts: a plain "Cancel" row (chooseAbility sends it without "button") is the Cancel button (Esc), not a choice
    const plainCancel = o => !o.button && !o.card && !o.player && /^cancel$/i.test(String(o.label || '').trim());
    const items = d.options.filter(o => !o.button && !header(o) && !plainCancel(o));
    const buttons = d.options.filter(o => o.button || plainCancel(o));
    const forgeHasOk = buttons.some(o => o.button === 'ok');
    // a target question in a list (stack targets): Forge's "Done" with nothing chosen means "no targets": never the default
    const targetList = d.kind !== 'convoke' && /\btarget/i.test(String(d.prompt || '').split((d.source && d.source.name) || '\u0000').join(' '));
    const isCards = items.some(o => o.card);
    const nameTiles = !!d.nameACard && !isCards && items.length <= 30;   // R15 table-prompts2: names as card tiles (short lists)
    // QA #30: identical cards ("group") are one tile with a count; the ids sent are the first N members
    const units = [];
    const byGroup = new Map();
    for (const o of items) {
      if (o.group && isCards) {
        let u = byGroup.get(o.group);
        if (!u) { u = { key: o.group, members: [], rep: o }; byGroup.set(o.group, u); units.push(u); }
        u.members.push(o);
      } else units.push({ key: 'o' + o.id, members: [o], rep: o });
    }
    const count = new Map(units.map(u => [u.key, 0]));
    const total = () => [...count.values()].reduce((a, b) => a + b, 0);
    const ids = () => units.flatMap(u => u.members.slice(0, count.get(u.key)).map(o => o.id));
    // a shared "Card Name : " / "Card Name - " prefix on every row is said once, above the list
    let prefix = '';
    // R15 live-owner (Deafening Clarion, "choose one or both"): Forge's second mode question is "<the other mode>" + "None".
    // "None" never carries the prefix, so it no longer stops the prefix from being found (one named row is enough when it
    // starts with the source's own name), and it keeps its own word.
    const noneRow = o => /^none$/i.test(String(o.label || '').trim());
    const named = items.filter(o => !noneRow(o));
    if (!isCards && items.length > 1 && named.length) {
      const m = /^(.{2,60}?)\s*[:\-–]\s+/.exec(cleanLabel(shortLabel(named[0].label)));
      const srcName = (d.source && d.source.name) || (/^(.{2,60}?) - /.exec(d.prompt || '') || [])[1] || '';
      if (m && named.every(o => cleanLabel(shortLabel(o.label)).startsWith(m[0])) && (named.length > 1 || m[1] === srcName)) prefix = m[0];
    }
    // 0.3.3 (hunt): "Promise Gift - Gift something" never said what they get: the card's own "Gift a card" does
    const giftOf = () => { const c = sourceCard(d) || {}, m = /(?:^|\n)\s*Gift (an? [^(\n]+?)\s*(?:\(|\n|$)/i.exec(c.text || c.oracleText || ctx.inspect?.textFor?.(c) || ''); return m ? `Promise a gift: they get ${m[1]}` : ''; };
    const rowText = o => { const g = /\bGift something\b/i.test(o.label || '') ? giftOf() : ''; if (g) return g; const t = cleanLabel(shortLabel(o.label)); const r = colourWord(prefix && t.startsWith(prefix) ? t.slice(prefix.length) : t); return (ctx.phone?.active || ctx.touchText?.('click') === 'tap') ? youVoice(r, d) : r; };   // R31 (M10)   // R15 table-prompts2: "WHITE" -> "White"
    // R2-13: one pick = click to select (clear highlight), then confirm with OK / Enter (double-click = both).
    // Only short, obvious text lists answer on the first click: no cards, at most 8 rows of a few words, and
    // not a spell's modes (e.g. "who goes first", a colour, a creature type, Play / Draw).
    const single = d.max === 1;
    const instant = single && d.min === 1 && !isCards && items.length <= 8
      && !/\bmode/i.test(d.prompt || '') && items.every(o => rowText(o).length <= 40);
    let guideN = null;
    if (d.kind === 'choose' && !isCards) {
      const key = promptKey(d.prompt);
      const labels = items.map(rowText);
      if (modeRun && modeRun.key === key && modeRun.chosen.length && d.seq === modeRun.seq + 1 && labels.filter(l => !/^none$/i.test(l)).every(l => modeRun.all.includes(l))) modeRun.step++;   // R15 live-owner: + "None"
      else modeRun = { key, all: labels, chosen: [], step: 1 };
      modeRun.seq = d.seq;
      const want = d.max > 1 ? (d.min === d.max ? `Choose ${NUM[d.max] || d.max}` : `Choose ${d.min ? NUM[d.min] || d.min : 'up to'}${d.min ? ' to ' : ' '}${NUM[d.max] || d.max}`) : '';
      const g = el('div', 'tw-guide');
      // the card's own text says how many ("Choose two —") when Forge asks one mode at a time (QA #15)
      const srcCard = d.source || ctx.lastSourceCard || ctx.findCard(Number((/\((\d+)\)/.exec(d.prompt || '') || [])[1])) || {};
      const srcText = srcCard.text || srcCard.oracleText || ctx.inspect?.textFor?.(srcCard) || '';
      const cm = /choose (one or more|one or both|two|three|four)\b/i.exec(srcText);
      const n = cm ? (/one or both/i.test(cm[1]) ? 2 : NUM.indexOf(cm[1].toLowerCase())) : -1;   // R15 live-owner: "one or both" = up to 2 modes
      if (want) g.innerHTML = `<b>${want}</b> <span class="tw-guide-n"></span>`;
      else if (n > 1) {   // R15 live-owner: a "None" row means a mode was already chosen (also right after a reload)
        const st = modeRun.step === 1 && items.some(noneRow) ? 2 : modeRun.step;
        g.innerHTML = `<b>Choose ${cm[1].toLowerCase()} (${st}/${n})</b> <span class="tw-dim">— ${st === 1 ? 'first' : st === 2 ? 'second' : 'next'} mode${items.some(noneRow) ? ', or None to stop here' : ''}</span>`;
      }
      else if (/\bmode/i.test(d.prompt || '')) g.innerHTML = modeRun.step > 1 ? `<b>Mode ${modeRun.step}</b> <span class="tw-dim">— choose the next mode</span>` : `<b>Choose one</b>`;
      if (modeRun.chosen.length) g.insertAdjacentHTML('beforeend', ` <span class="tw-dim">Already chosen:</span> ${modeRun.chosen.map(l => `<span class="tw-chip tw-chip-ok">${icon('check')} ${esc(l)}</span>`).join(' ')}`);
      if (prefix && !sourceCard(d)) g.insertAdjacentHTML('afterbegin', `<span class="tw-dim">${esc(prefix.replace(/\s*[:\-–]\s+$/, ''))}</span> `);
      if (g.innerHTML) f.body.append(g);
    } else if (d.allOrNothing?.need > 1) {   // fb-0198
      f.body.append(el('div', 'tw-guide', `<b>${esc(allOrNothing(d, []).guide)}</b>${d.allOrNothing.oneByOne ? '' : ' <span class="tw-guide-n"></span>'}`));
    } else if (d.max > 1 && d.max < 99) {
      f.body.append(el('div', 'tw-guide', `<b>${d.min === d.max ? `Choose ${d.max}` : d.min ? `Choose ${d.min} to ${d.max}` : `Choose up to ${d.max}`}${isCards ? ', all at once' : ''}</b> <span class="tw-guide-n"></span>`));   // fb-0198: + at once
    } else if (d.kind === 'convoke') {   // R15 table-prompts: it said "Choose one … then OK" next to a "Done" button
      f.body.append(el('div', 'tw-guide', (ctx.touchText || String)('<b>Tap a creature to help pay</b> <span class="tw-dim">— one at a time: click it, then confirm (double-click taps at once) · Done: pay the rest with mana</span>')));   // R30b (M11)
    } else if (single && !instant) {
      f.body.append(el('div', 'tw-guide', (ctx.touchText || String)(`<b>${isLegendRule(d) ? 'Choose the one that stays' : d.min ? 'Choose one' : 'Choose one, or none'}</b> <span class="tw-dim">— click to select, then ${forgeHasOk ? 'confirm' : 'OK'} (double-click picks at once)</span>`)));   // R21 mtable: touch wording
    }
    guideN = f.body.querySelector('.tw-guide-n');
    // 0.3.3 (A-29): a cost that needs a total: the running total, and no OK before it is reached
    const goal = () => goalOf(d, units.flatMap(u => u.members.slice(0, count.get(u.key))));
    const goalEl = goal() ? el('div', 'tw-guide tw-goal') : null;
    if (goalEl) { goalEl.setAttribute('aria-live', 'polite'); f.body.append(goalEl); }
    const remember = list => { if (modeRun && d.kind === 'choose') for (const id of list) { const o = items.find(x => x.id === id); if (o) modeRun.chosen.push(rowText(o)); } };
    // R8: cards the table does not show (library, graveyard, exile, a hand...) get the big gallery tiles with names
    const offCards = isCards && items.some(o => o.card && !onTable(o.card));
    const list = el('div', isCards ? 'tw-tiles' + (offCards ? ' tw-tiles-big tw-gallery' : '') : 'tw-optlist');
    const submit = () => { const sel = ids(); if (okWaits(d, sel.length, goal())) return; remember(sel); ctx.choose(sel); };
    const ok = button('OK', 'tw-primary', submit);
    const nameOf = o => o.card ? o.card.name : rowText(o);
    // fb-0198: what too few cards do, in words right beside OK
    const few = d.allOrNothing?.need > 1 ? el('span', 'tw-few') : null;
    if (few) few.setAttribute('aria-live', 'polite');
    const forgeOk = [];          // R14 table: Forge's own OK / Done buttons (see below)
    const refresh = () => {
      for (const u of units) {
        const t = u.el, c = count.get(u.key);
        t.classList.toggle('tw-picked', c > 0);
        const cb = t.querySelector('.tw-grp-n'); if (cb) cb.textContent = c ? `${c} of ${u.members.length}` : `×${u.members.length}`;
        const dec = t.querySelector('.tw-grp-dec'), inc = t.querySelector('.tw-grp-inc');
        if (dec) dec.disabled = c === 0;
        if (inc) inc.disabled = c >= u.members.length || total() >= d.max;
      }
      const n = total();
      const g = goalEl && goal();
      ok.disabled = okWaits(d, n, g);
      if (g) goalEl.innerHTML = `<span class="tw-chip ${g.met ? 'tw-chip-ok' : ''}">${g.met ? icon('check') + ' ' : ''}${esc(g.text)}</span>`;
      const sel = units.filter(u => count.get(u.key));
      ok.textContent = !n ? (d.min === 0 && !g ? 'None' : 'OK')
        : single && sel[0].rep.card ? `${isLegendRule(d) ? 'Keep' : 'OK'}: ${shortName(nameOf(sel[0].rep))}`
        : single ? 'OK'
        : `OK (${n}${d.max > 1 && d.max < 99 ? '/' + d.max : ''})`;
      if (few) { const w = allOrNothing(d, units.flatMap(u => u.members.slice(0, count.get(u.key)))).warn; few.innerHTML = w ? `${icon('warn')} ${esc(w)}` : ''; few.hidden = !w; }
      if (guideN) guideN.textContent = `${n} of ${d.max} chosen`;
      for (const b of forgeOk) b.classList.toggle('tw-primary', n === 0 && !targetList);   // R15 table-prompts
      if (forgeOk.length) ok.hidden = n === 0;   // Forge's Done already means "none": one button, not two
    };
    const setCount = (u, v) => {
      v = Math.max(0, Math.min(u.members.length, v));
      if (single && v > 0) { for (const k of count.keys()) count.set(k, 0); v = 1; }
      else if (total() - count.get(u.key) + v > d.max) v = Math.max(0, d.max - (total() - count.get(u.key)));
      count.set(u.key, v);
      refresh();
    };
    // R14 final (live play, Struggle for Project Purity: "Brotherhood / Enclave" with no hint): a named choice the
    // source card explains ("Brotherhood — At the beginning of…") shows that line under the option
    const optSrc = isCards ? '' : (() => { const c = d.source || ctx.lastSourceCard || {}; return c.text || c.oracleText || ctx.inspect?.textFor?.(c) || ''; })();
    const optHint = label => {
      if (!optSrc || !label || label.length > 40) return '';
      const lit = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
      const m = new RegExp('(?:^|\\n)\\s*(?:\\u2022\\s*)?' + lit + '\\s*[\\u2014\\u2013]\\s*([^\\n]+)', 'i').exec(optSrc);
      return m ? m[1].trim() : '';
    };
    const apart = apartWords(units.map(u => u.rep.card));   // fb-0191
    for (const [ui, u] of units.entries()) {
      const o = u.rep;
      const hint = isCards ? '' : optHint(rowText(o));
      // R15 table-prompts2: a "name a card" list shows the names as card tiles (art looked up by name; the state's printing when
      // the card is in sight); a very long row (Suspend / Foretell reminder text) is cut, the full text in its tooltip
      const nameTile = nameTiles ? cardTile({ ...o, card: { ...cardNamed(rowText(o)), tapped: false } }, 'tw-name-tile') : null;
      const long = !isCards && !nameTile && rowText(o).length > LONG_ROW;
      const t = nameTile || (isCards ? cardTile(o, offCards ? 'tw-gtile' : '') : el('button', 'tw-opt', (/\{[^{}\s]{1,5}\}/.test(rowText(o)) ? richText : esc)(long ? cutRow(rowText(o)) : rowText(o)) + (hint ? `<span class="tw-opt-hint">${esc(hint)}</span>` : '')));
      if (long) t.title = rowText(o);
      // 0.3.3 (A-43): a mode you surely can't pay for says so; it can still be chosen
      if (!isCards && o.affordable === false) { t.classList.add('tw-cant-now'); t.append(el('span', 'tw-opt-hint', `${icon('warn')} ${esc(o.reason || 'Not enough mana')}`)); }
      if (nameTile) { nameTile.append(el('div', 'tw-tile-name', `<b>${esc(rowText(o))}</b>`)); nameTile.title = `${rowText(o)} · hover to read`; }
      if (offCards) caption(t, o, d);
      if (apart[ui]) t.append(el('div', 'tw-tile-lab tw-tile-apart', esc(apart[ui])));
      // R15 live-practice: a creature already chosen to help pay (server "selected"): marked, since choosing it again untaps it
      if (d.kind === 'convoke' && o.selected) {
        t.classList.add('tw-convoked');
        t.style.outline = '2px solid rgba(226,195,138,.85)'; t.style.outlineOffset = '2px';
        t.append(el('span', 'tw-opt-hint', 'Tapped to help pay · choose it again to untap'));
        t.title = 'Already tapped to help pay: choosing it again untaps it';
      }
      t.dataset.oid = o.id;
      u.el = t;
      if (u.members.length > 1) {
        t.classList.add('tw-grp');
        t.append(el('span', 'tw-grp-n', `×${u.members.length}`));
        if (d.max > 1) {
          const st = el('div', 'tw-grp-step', `<button class="tw-grp-dec" title="One fewer">−</button><button class="tw-grp-inc" title="One more">+</button>`);
          st.querySelector('.tw-grp-dec').onclick = ev => { ev.stopPropagation(); setCount(u, count.get(u.key) - 1); };
          st.querySelector('.tw-grp-inc').onclick = ev => { ev.stopPropagation(); setCount(u, count.get(u.key) + 1); };
          t.append(st);
        }
      }
      t.onclick = () => {
        if (instant) { remember([o.id]); return ctx.choose([o.id]); }
        setCount(u, count.get(u.key) ? 0 : 1);
      };
      t.ondblclick = () => { if (instant) return; setCount(u, Math.max(1, count.get(u.key))); if (few && !few.hidden && !d.allOrNothing.oneByOne) return; submit(); };   // fb-0198: a double-click on the first of three never sends that one alone
      list.append(t);
    }
    f.body.append(list);
    // R15 live-practice: "Choose a creature type" listed all 382 types and a tutor showed the whole library (89 cards) with
    // no way to find one but scrolling: a long list gets a filter box (Enter selects the only match, Enter again confirms)
    // "Name a card" (Pithing Needle) lists only the cards you can see; the server takes any name typed ({"text"}, R15 boards-c
    // G-5, "nameACard"), which no control offered: the same box names any card (Enter)
    if (units.length > 24 || d.nameACard) {
      const box = el('input', 'tw-optfilter');
      box.type = 'search'; box.autocomplete = 'off'; box.spellcheck = false;
      box.placeholder = (ctx.touchText || String)(d.nameACard ? `Type any card name (${Number(d.searchable) > 0 ? Number(d.searchable).toLocaleString('en-US') + ' names' : 'any card'}), then Enter` : isCards ? 'Filter by card name…' : 'Type to filter…');   // R31 (m10)
      box.setAttribute('aria-label', 'Filter the choices');
      box.style.cssText = 'display:block;width:100%;box-sizing:border-box;margin:0 0 8px;padding:6px 10px;border-radius:6px;border:1px solid rgba(226,195,138,.35);background:rgba(0,0,0,.25);color:inherit;font:inherit';
      box.oninput = () => { const q = box.value.trim().toLowerCase(); for (const u of units) u.el.style.display = q && !String(nameOf(u.rep)).toLowerCase().includes(q) ? 'none' : ''; };
      box.onkeydown = ev => { if (ev.key !== 'Enter') return; const vis = units.filter(u => u.el.style.display !== 'none'); if (vis.length === 1) { ev.preventDefault(); if (vis[0].el.classList.contains('tw-picked') && !ok.disabled) ok.click(); else vis[0].el.click(); } else if (d.nameACard && total() > 0 && !ok.disabled) { ev.preventDefault(); ok.click(); } else if (d.nameACard && box.value.trim()) { ev.preventDefault(); ctx.reply({ text: box.value.trim() }); } };   // R15 table-prompts2: a suggestion already clicked is what Enter sends (not the typed text again)
      list.before(box);
      // R15 table-prompts2: "Name it" sends what is typed (as Enter does); a near-miss answer comes back as this question again
      // with the server's closest names and its lastError, the typed text kept in the box
      if (d.nameACard) {
        const send = () => { const v = box.value.trim(); if (!v) { ctx.toast('Type a card name first'); box.focus(); return; } lastNamed = v; ctx.reply({ text: v }); };
        const nb = button(`${icon('check')} Name it`, '', send);
        nb.title = 'Name exactly the card typed in the box (any card, not only those shown)';
        f.left.append(nb);
        if (d.lastError && lastNamed) { box.value = lastNamed; }
        box.addEventListener('keydown', ev => { if (ev.key === 'Enter' && box.value.trim()) lastNamed = box.value.trim(); }, true);
        if (nameTiles || d.lastError) setTimeout(() => box.focus(), 30);
        if (d.lastError) f.body.insertBefore(el('div', 'tw-guide', `<b>${items.length} close name${items.length === 1 ? '' : 's'}</b> <span class="tw-dim">— choose one, or change the text and ${ctx.touchText?.('click') === 'tap' ? 'tap Name it' : 'press Enter / Name it'}</span>`), box);
      }
    }
    if (d.max > 1 && items.length > 1) {
      f.left.append(button('All', '', () => {
        let room = d.max - total();
        for (const u of units) { const add = Math.min(room, u.members.length - count.get(u.key)); count.set(u.key, count.get(u.key) + add); room -= add; }
        refresh();
      }));
      f.left.append(button('Clear', '', () => { for (const k of count.keys()) count.set(k, 0); refresh(); }));
    }
    // R14 table (trap sweep): Forge's own OK button (input:* prompts: "finish" / "no more") was the gold default even
    // while cards were selected, so Enter / Space sent "done" and threw the selection away. With a selection it now
    // sends the selection, and it is the default only while nothing is selected. A bare "OK" next to ours reads "Done".
    backButton(d, f);   // R18 undo: optional costs, modes, delve while casting
    for (const o of buttons) {
      if (isBack(o)) continue;
      // R15 table-prompts: Forge's "Mine / All / Clear all" (proliferate, "any number of permanents") cycle a selection on
      // Forge's side and sat in the Cancel slot (Esc pressed "Mine"). "Mine" now selects your own here; All / Clear exist.
      if (o.button === 'cancel' && /^(mine|all|clear all)$/i.test(String(o.label || '').trim()) && items.length) {
        if (/^mine$/i.test(String(o.label).trim()) && d.max > 1) {
          const isMine = x => x.player ? x.player === ctx.me : !!x.card && (ctx.controllerOf?.(x.card.id) === ctx.me || new RegExp('\\((?:You|' + String(ctx.me || 'You').replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '),').test(x.label || ''));
          const mb = button('Mine', '', () => {
            let room = d.max - total();
            for (const u of units) if (isMine(u.rep)) { const add = Math.min(room, u.members.length - count.get(u.key)); count.set(u.key, count.get(u.key) + add); room -= add; }
            refresh();
          });
          mb.title = 'Select everything of yours in this list';
          f.left.append(mb);
        }
        continue;
      }
      const b = optButton(d, o, o.button === 'ok' && !targetList ? 'tw-primary' : '', () => {
        if (o.button === 'ok' && !instant && total() > 0 && d.kind !== 'convoke') return submit();   // 0.3.3: convoke's "Done: pay the rest with mana" tapped the highlighted creature instead
        ctx.choose([o.id]);
      });
      if (o.button === 'ok' && !instant) { forgeOk.push(b); if (/^ok$/i.test(String(o.label).trim()) && items.length) b.textContent = d.kind === 'convoke' ? 'Done: pay the rest with mana' : 'Done'; }
      f.right.append(b);
    }
    if (few) f.right.append(few);
    if (!instant) { f.right.append(ok); refresh(); }
    if (d.kind === 'choose' && /\bmode/i.test(d.prompt || '')) noCancelNote(d, f);
  }
  const shortName = n => { n = String(n || ''); return n.length > 28 && !(ctx.phone?.active || ctx.touchText?.('click') === 'tap') ? n.slice(0, 27) + '…' : n; };   // R31: whole on the phone
  // R15 table-prompts2 helpers: colour words, long rows, cards named in a "name a card" list
  const colourWord = t => /^[A-Z]+$/.test(t) && MANA_WORDS[t] ? t.charAt(0) + t.slice(1).toLowerCase() : t;
  const LONG_ROW = 110;
  // R31 (M10): a choice another player's card puts to you, in the card's words ("That player sacrifices...", "you draw" meaning
  // its caster) reads from your side: "You sacrifice...", "You lose 2 life and Corvina draws two cards" (phone).
  // 0.3.3 (hunt): only there. Your own card's "that player" is somebody else (Collective Brutality said "You discard that card"),
  // and so is the caster in Covenant of Minds and Liar's Pendulum: every other text, or an unknown caster, stays as printed.
  // Only in a list with a row that begins "That player": in Fatal Lore the other row is "You draw three cards", and that "you" is its caster.
  // While you decide for another player (Mindslaver: "handControlled") the question may be theirs, so nothing is reworded.
  const NO_VERB = /^(?:this|that|and|or|until|unless|with|at|as|to|from|in|on|for|if|may|can|could|would|must|don)$/;
  function youVoice(text, d) {
    const src = d?.source, ctl = (src && (ctx.controllerOf?.(src.id) || src.controller)) || null;
    if (!ctl || ctl === ctx.me || !/\bthat player\b/i.test(text) || !/^(?:That player\b|You (?!may\b))/.test(text) || (ctx.state?.players || []).some(p => p.handControlled)
      || !(d.options || []).some(o => /(?:^|[:\-\u2013] +)That player\b/.test(o.label || ''))) return text;
    const third = v => NO_VERB.test(v) ? v : v === 'have' ? 'has' : /(s|sh|ch|x|z)$/.test(v) ? v + 'es' : /[^aeiou]y$/.test(v) ? v.slice(0, -1) + 'ies' : v + 's';
    const base = v => NO_VERB.test(v) ? v : v === 'has' ? 'have' : v === 'is' ? 'are' : /(sses|shes|ches|xes|zes)$/.test(v) ? v.slice(0, -2) : /ies$/.test(v) ? v.slice(0, -3) + 'y' : v.replace(/s$/, '');
    return text.replace(/\b[Yy]our\b/g, `${ctl}'s`).replace(/\b[Yy]ou (\w+)/g, (m, v) => `${ctl} ${third(v)}`)
      .replace(/\b([Tt])hat player's\b/g, (m, c) => c === 'T' ? 'Your' : 'your').replace(/\b([Tt])hat player (\w+)/g, (m, c, v) => `${c === 'T' ? 'You' : 'you'} ${base(v)}`)
      .replace(/\b([Tt])hat player\b/g, (m, c) => c === 'T' ? 'You' : 'you').replace(/\btheir\b/g, 'your');
  }
  const cutRow = t => { if ((ctx.phone?.active || ctx.touchText?.('click') === 'tap')) return t; const end = /\s*\(\+(?:\{[^}]+\})+\)\s*$/.exec(t)?.[0].trimEnd() || ''; const c = t.slice(0, LONG_ROW - 8 - end.length); const sp = c.lastIndexOf(' '); return (sp > 40 ? c.slice(0, sp) : c).replace(/[\s,;:(—-]+$/, '') + '…' + end; };   // 0.3.3 (CA-N1): a Spree mode's "(+{1})" stays
  let lastNamed = '';
  function cardNamed(name) {
    const st = ctx.state || {};
    for (const p of st.players || []) for (const z of ['battlefield', 'hand', 'graveyard', 'exile', 'command']) {
      const c = (p[z] || []).find(x => x && x.name === name && !x.faceDown); if (c) return c;
    }
    const s = (st.stack || []).find(x => x.source && x.source.name === name);
    return s ? s.source : { id: -1, name };
  }

  // ---------------------------------------------------------------- R15 table-prompts2: pay-or-else (boards-c C-1)
  /** What a pay-or-else payment asks: the card, the cost, what happens if you don't pay (from the server's fields and the
   *  card's text). "unless" = another player's card taxes you (Rhystic Study, Mana Leak, ward); "optional" alone = your own
   *  "you may pay" (Mentor of the Meek, cumulative upkeep, echo). */
  function payAskInfo(d) {
    const p = String(d.prompt || '');
    const cost = (/\bpay\s+((?:\{[^}]+\})+)/i.exec(p) || /Pay Mana Cost:\s*((?:\{[^}]+\})+)/i.exec(p) || [])[1] || '';
    const src = sourceCard(d);
    const who = d.payFor || 'An opponent', what = d.unlessCard || (src && src.name) || 'a card';
    const rawText = d.unlessText || (src && (src.text || src.oracleText)) || '';
    const text = cleanForge(rawText);
    // R15 table-polish (N10): the quoted card text keeps its lines (cleanForge folds them: "Protection from Rats Eminence — …")
    const textLines = String(rawText).split(/\r?\n+/).map(s => cleanForge(s)).filter(Boolean);
    let ifNot = '', ifPay = '';
    if (d.unless) {
      if (/becomes the target|\bward\b/i.test(text)) ifNot = 'your spell or ability that targets it is countered';
      else if (/counter target (?:spell|activated|triggered)|counter (?:it|that spell)/i.test(text)) ifNot = 'your spell is countered';
      else if (/\bmay draw (?:a|one) card/i.test(text)) ifNot = `${who} may draw a card`;
      else if (/\bdraws? (?:a|one) card/i.test(text)) ifNot = `${who} draws a card`;
      else if (/create[s]? (?:a|an|one) ([A-Za-z ]+?) token/i.test(text)) { const w = RegExp.$1.trim(); ifNot = `${who} creates ${/^[aeio]/i.test(w) ? 'an' : 'a'} ${w} token`; }
      else ifNot = `${what} does what its text says (below)`;
      ifPay = `${what}'s effect does not happen`;
    } else {
      const m = /\bif you don['’]t(?: pay)?,?\s*([^.]+)\./i.exec(text), m2 = /\bif you do,?\s*([^.]+)\./i.exec(text);
      if (m) ifNot = m[1].trim();
      else if (/cumulative upkeep|\becho\b/i.test(text + ' ' + p)) ifNot = 'you sacrifice it';
      else if (m2) ifNot = `nothing happens (no "${m2[1].trim()}")`;
      else ifNot = 'nothing happens';
      if (m2) ifPay = m2[1].trim();
      else { const ab = (/\n([^\n]+?) - (\{[^}]+\}[^\n]*?):\s*([^\n]+)/.exec(p) || [])[3]; if (ab) ifPay = ab.replace(/\.\s*$/, ''); }
    }
    // 0.3.3: help with another player's assist spell: nothing of yours depends on it
    const help = assistOf(d);
    if (help) return { cost, src, who, what, text, textLines, ifNot: `you don't help, and ${help.caster} has to pay it`, ifPay: `${help.caster} pays that much less for ${help.spell}`,
      title: `Pay ${cost || 'your part'} to help ${help.caster} cast ${help.spell}?`, prompt: 'Your help is your choice.' };
    const title = d.unless ? `Pay ${cost || 'the cost'} for ${who}'s ${what}?` : `Pay ${cost || 'the cost'}${src && src.name ? ` for ${src.name}` : ''}?`;
    // 0.3.3 (staples audit #8: Pact of Negation said "It is optional." right above "If you don't pay: You lose the game")
    const loses = /lose the game/i.test(ifNot || '');
    const prompt = d.unless ? `${who}'s ${what} asks you to pay ${cost || 'a cost'}. You choose: pay, or let its effect happen.`
      : loses ? `Pay ${cost || 'the cost'}, or you lose the game.` : `You may pay ${cost || 'a cost'}. It is optional.`;
    return { cost, src, who, what, text, textLines, ifNot, ifPay, title, prompt };
  }
  function payAsk(d, f, a) {
    const auto = d.options.find(o => !o.card && /^auto/i.test(o.label));   // 0.3.3: never a card named Auto...
    const no = d.options.find(o => o.button === 'cancel');
    if (a.src) { const row = el('div', 'tw-tiles tw-tiles-big tw-offer'); const t = el('div', 'tw-tile'); t.append(ctx.cards.copy(a.src)); row.append(t); f.body.append(row); }
    const lines = [];
    lines.push(`<b>You pay:</b> ${a.cost ? manaPips(a.cost) : 'the cost'}${(d.plannedTaps || []).length && d.canPay !== false && !autoCosts(d) ? ` <span class="tw-dim">(auto-pay taps ${esc(d.plannedTaps.map(x => x.name).join(', '))})</span>` : ''}`);
    if (a.ifPay) lines.push(`<b>If you pay:</b> ${esc(capFirst(a.ifPay))}`);
    lines.push(`<b>If you don't pay:</b> ${esc(capFirst(a.ifNot))}`);
    const cant = d.canPay === false ? cantPay(d) : null;
    if (autoCosts(d)) lines.push(`<span class="tw-warn-text">${icon('warn')} ${esc(autoCosts(d))}</span>`);   // 0.3.3: life or a creature, said before you press Pay
    if (cant) lines.push(`<span class="tw-warn-text">${icon('warn')} ${esc((ctx.touchText || String)(cant.text))}</span>`);
    if (a.text) lines.push(`<span class="tw-dim">${esc(a.what)}: “${(a.textLines && a.textLines.length ? a.textLines : [a.text]).map(esc).join('<br>')}”</span>`);
    f.body.append(el('div', 'tw-center tw-offer-info', lines.join('<br>')));
    // R15 table-polish: the safe opt-in for a tax that only feeds the opponent (Rhystic Study, Smothering Tithe): a plain link,
    // never a default and no key; remembered for this card for this game only (a chip in the action panel undoes it)
    if (no && ctx.neverPay && unlessSkippable(d, a.src)) {
      const l = button(`Don't pay for ${esc(a.what)} for the rest of this game`, 'tw-linkbtn tw-np-link', () => { ctx.neverPay.add(d.unlessCard); ctx.choose([no.id]); });
      l.title = `From now on in this game, ${a.what} is not paid for you (${capFirst(a.ifNot)}). The chip "Not paying for ${a.what}" in the action panel undoes it.`;
      const w = el('div', 'tw-center'); w.append(l); f.body.append(w);
    }
    if ((!cant || cant.hand) && d.options.some(o => o.card || handPay(o))) {   // R15 final-table (acceptance F7): not next to "Not enough mana"
      const m = button(d.options.some(o => o.card) ? 'Choose lands myself' : 'Pay it myself', '', () => ctx.decide.payManually?.());
      m.title = 'Close this window and click the lands (or other sources) you want to tap; the answers stay in the action panel';
      f.left.append(m);
    }
    if (no) {
      const b = button(`${esc(capFirst(no.label))} <kbd>N</kbd>`, '', () => ctx.choose([no.id]));
      b.dataset.esc = ''; b.dataset.key = 'n';
      b.title = `${capFirst(no.label)}: ${capFirst(a.ifNot)} (N or Esc)`;
      f.right.append(b);
    }
    if (auto) {
      const b = button(`${esc(`${d.canPay === false ? 'Try to pay' : 'Pay'} ${a.cost || ''}`.trim())} <kbd>Y</kbd>`, d.canPay === false ? '' : 'tw-primary', () => ctx.choose([auto.id]));
      b.dataset.nodefault = ''; b.dataset.key = 'y';
      b.title = 'Pay it (click or press Y; Enter and Space do not answer this question)';
      f.right.append(b);
    }
  }

  // ---------------------------------------------------------------- R15 table-prompts2: commander to the command zone (C-3)
  function commanderInfo(d) {
    const c = d.card || sourceCard(d) || {};
    const p = String(d.prompt || '');
    const where = ((/\?\s*(It is [^.]+\.)/.exec(p) || [])[1] || '').trim();
    const ifNot = String(d.ifNot || (/No:\s*(.+)$/.exec(p) || [])[1] || '').trim();
    return { card: c, ifNot, title: `Put ${c.name || 'your commander'} into the command zone?`, prompt: (d.why && where ? `It ${d.why}. ` : '') + (where || cleanForge(p)) };   // fb-0193: why
  }
  function commanderAsk(d, f, a) {
    if (a.card && a.card.name) { const row = el('div', 'tw-tiles tw-tiles-big tw-offer'); const t = el('div', 'tw-tile'); t.append(ctx.cards.copy(a.card)); row.append(t); f.body.append(row); }
    const lines = [`<b>Yes:</b> it goes to your command zone (cast from there, it costs its commander tax).`];
    if (a.ifNot) lines.push(`<b>No:</b> ${esc(capFirst(a.ifNot))}`);
    const warn = commanderWarning(d, a.ifNot);
    if (warn) lines.push(`<span class="tw-warn-text">${icon('warn')} ${esc(warn)}</span>`);
    f.body.append(el('div', 'tw-center tw-offer-info', lines.join('<br>')));
    const yes = d.options.find(o => o.button === 'ok') || d.options.find(o => /^(yes|ok)/i.test(String(o.label)));
    const no = d.options.find(o => o.button === 'cancel' && o !== yes) || d.options.find(o => o !== yes);
    for (const o of d.options) {
      const isYes = o === yes, isNo = o === no;
      const b = button(esc(capFirst(o.label)) + (isYes ? ' <kbd>Y</kbd>' : isNo ? ' <kbd>N</kbd>' : ''), isYes && !d.important ? 'tw-primary' : '', () => ctx.choose([o.id]));
      if (isYes) { b.dataset.key = 'y'; if (d.important) b.dataset.nodefault = ''; b.title = 'Send it to the command zone'; }
      if (isNo) { b.dataset.key = 'n'; b.dataset.esc = ''; b.title = capFirst(a.ifNot || 'Leave it where it is'); }
      f.right.append(b);
    }
    const yb = f.right.querySelector('[data-key="y"]'); if (yb) f.right.append(yb);   // R19 table: No | Yes, as in every window (Yes at the right)
  }
  // ---------------------------------------------------------------- ordering (order, scry, mulligan bottom, ordered picks)
  /**
   * R17 choices (owner: "It should just show what is going to happen, and I put them in order 1, 2, 3 by clicking them in
   * the order I want them to resolve ... And it should have an Auto button so it just handles it if you don't care"): one
   * clean list instead of the drag strip. Each item shows its card; replacement effects and triggers also say what they do
   * (the server's "effect", R17). A click gives an item the next number (1, 2, 3...); a click on a numbered item takes its
   * number back (the later ones move up). Reset clears; Confirm sends (when everything must be ordered, unnumbered items
   * follow in the listed order); Auto sends Forge's own (listed) order at once. Keys: 1-9 number the nth item, Enter
   * confirms, A = Auto. "Which go to the bottom" (scry, libraryBottom) works the same way, without Auto.
   */
  const ownerOf = o => o.card ? ctx.controllerOf?.(o.card.id) || o.card.controller || null : null;
  const itemOwners = d => new Set(d.options.filter(o => !o.button).map(ownerOf).filter(Boolean));
  function ordered(d, f) {
    const mixed = itemOwners(d).size > 1;   // 0.3.3 (hunt): say whose each one is
    const whose = o => { const w = mixed ? ownerOf(o) : null; return w ? ` <small class="tw-dim">(${w === ctx.me ? 'yours' : `${esc(w)}'s`})</small>` : ''; };
    const items = d.options.filter(o => !o.button);
    const buttons = d.options.filter(o => o.button);
    const n = items.length;
    const all = d.min === n && d.max === n;
    // "which of these, in order" (the rest stay where they are) versus "put all of these in order"
    // 0.3.3 (audit: Glorybringer always exerted): an "order" question that may take fewer than all (exert, enlist: min 0)
    // is a pick-some question too, with a None button and no Auto
    const pickSome = d.kind === 'libraryBottom' || (!all && (d.kind !== 'order' || d.min < n));
    const seq = [];
    let firstIs = ((/\(first\s*=\s*([^)]+)\)/i.exec(d.prompt || '') || [])[1] || '').trim().replace(/^./, c => c.toLowerCase());   // "(first = Resolve first)"
    if (!firstIs && /first one resolves first/i.test(d.prompt || '')) firstIs = 'resolves first';   // R15 table-prompts: "Order your simultaneous triggers (the first one resolves first)"
    const isRepl = items.some(o => o.itemKind === 'replacement') || /replacement effect/i.test(d.prompt || '');
    const isTrig = !isRepl && (items.some(o => o.itemKind === 'trigger') || /simultaneous|trigger|abilit/i.test(d.prompt || ''));
    const rows = isRepl || isTrig || items.some(o => o.effect) || items.some(o => !o.card);
    const nameOf = o => o.card?.name || cleanLabel(shortLabel(o.label)).split(/:\s/)[0] || 'Item';
    const effectOf = o => {   // 0.3.3 (H-11): with the card it is about, when the text doesn't name it
      const t = plainEffect(o), list = x => (Array.isArray(x.about) ? x.about : []).filter(c => c && c.name);
      // the same name under two players: whose it is, too ("Soul Warden, yours")
      const twice = c => c.under && items.some(x => list(x).some(y => y.name === c.name && y.under && y.under !== c.under));
      const n = [...new Set(list(o).map(c => [t.includes(c.name) ? '' : c.name, twice(c) ? (c.under === ctx.me ? 'yours' : `${c.under}'s`) : ''].filter(Boolean).join(', ')).filter(Boolean))];
      return n.length ? `${t} (${n.join(', ')})`.trim() : t;
    };
    const plainEffect = o => {
      if (o.effect) return o.effect.replace(/\(\[([^\]]*?)(?: \(\d+\))?\]\)/g, '($1)');   // "([Soul Warden])": the card it is about
      let lab = cleanLabel(shortLabel(o.label));
      const nm = o.card?.name;
      if (nm && lab.startsWith(nm)) lab = lab.slice(nm.length).replace(/^(?:'s Effect)?\s*[:\-–]\s*/, '').trim();
      return lab === nm ? '' : lab;
    };
    const verb = isRepl ? 'applies' : isTrig ? 'resolves' : '';
    const which = isExert(d);   // 0.3.3: which ones, in no order
    const head = which ? (exertWord(d) === 'enlist' ? '<b>Click the attackers that enlist</b> <span class="tw-dim">— then you tap a creature for each</span>' : '<b>Click the attackers to exert</b> <span class="tw-dim">— an exerted creature stays tapped in your next untap step</span>')
      : d.kind === 'libraryTop' ? '<b>Click the cards from the top down</b> <span class="tw-dim">— 1 = the top card of your library</span>'
      : d.kind === 'libraryBottom' ? '<b>Numbered cards go to the bottom</b> <span class="tw-dim">— in that order; the rest stay on top</span>'
      : isRepl ? '<b>Click them in the order they apply</b> <span class="tw-dim">— 1 applies first; each one after it applies to the result</span>'
      : isTrig ? '<b>Click them in the order they resolve</b> <span class="tw-dim">— 1 resolves first</span>'
      : pickSome ? `<b>Click the ones you want, in order</b> <span class="tw-dim">— 1 = ${esc(firstIs || 'first')}</span>`
      : `<b>Click them in order</b> <span class="tw-dim">— 1 = ${esc(firstIs || 'first')}</span>`;
    // Forge's own line ("Select order for replacement effects (first = Apply first)") only repeats the title and the guide
    const fp = f.body.parentElement?.querySelector('.tw-dlg-prompt');
    if (fp && (isRepl || isTrig) && !d.lastError && !d._err && !fp.classList.contains('tw-has-src')) fp.hidden = true;
    f.body.append(el('div', 'tw-guide tw-ohead', (ctx.touchText || String)(`${head} <span class="tw-dim">· click again to ${which ? 'unselect' : 'take a number back'} · hover to read, right-click for details</span>`)));   // R27 touch: "tap again…, long-press to read"
    // 0.3.3 (J-23): why this one is asked at all (lifeOrder "lethal" alone means another player), and why there is no Auto
    const deadly = d.lifeOrder === 'lethal' && !pickSome;
    // the server's "life" of a row ("Alice loses 3, Bob gains life"): who it hits, when the words are the same
    const lifeOf = o => String(o.life).split(', ').map(x => x.startsWith(`${ctx.me} `) ? x.replace(`${ctx.me} loses`, 'You lose').replace(`${ctx.me} gains`, 'You gain').replace(`${ctx.me} may `, 'You may ') : x).join(', ');
    if (deadly) f.body.append(el('div', 'tw-center tw-olethal', `<span class="tw-warn-text">${icon('warn')} The wrong order could kill ${d.lifeOrderYou ? 'you' : 'a player'}.</span> <span class="tw-dim">Auto is off here: the order matters. Number them.</span>`));
    if (isTrig) { const t = targetsNext(items); if (t) f.body.append(el('div', 'tw-center tw-otargets', t)); }
    // rows that read the same: which of them it is, and what sets their cards apart (a token, what is attached)
    const nth = rows ? sameRows(items.map(o => `${nameOf(o)}|${ownerOf(o)}|${effectOf(o)}|${o.life || ''}`)) : items.map(() => ''), apart = apartWords(items.map(o => o.card));
    const list = el('div', 'tw-olist ' + (rows ? 'tw-olist-rows' + (n > 6 ? ' tw-olist-2col' : '') : 'tw-olist-cards'));
    const nodes = items.map((o, i) => {
      const r = el('div', 'tw-oitem');
      r.dataset.oid = o.id;
      if (i < 9) r.dataset.n = String(i + 1);
      r.tabIndex = 0;
      const badge = el('span', 'tw-obadge');
      if (rows) {
        const th = el('div', 'tw-othumb');
        if (o.card) th.append(ctx.cards.copy(o.card));
        const eff = effectOf(o);
        r.append(badge, th, el('div', 'tw-otext', `<b>${esc(nameOf(o))}${whose(o)}${nth[i] ? ` <small class="tw-dim tw-onth">${nth[i]}${apart[i] ? ` \u00b7 ${esc(apart[i])}` : ''}</small>` : ''}</b>${eff ? `<span>${esc(capFirst(eff))}</span>` : ''}${o.life ? `<span class="tw-olife${/ loses? |not known| may /.test(` ${lifeOf(o)}`) ? '' : ' tw-dim'}">${esc(capFirst(lifeOf(o)))}</span>` : ''}`));
        if (i < 9) r.append(el('kbd', 'tw-okey', String(i + 1)));
        r.title = `${nameOf(o)}${eff ? ': ' + eff : ''}`;
      } else {
        if (o.card) r.append(ctx.cards.copy(o.card)); else r.append(el('div', 'tw-tile-text', esc(cleanLabel(o.label))));
        if (o.card?.tapped) r.append(el('span', 'tw-tapbadge', 'Tapped'));
        r.append(badge, el('div', 'tw-oname', esc(nameOf(o)) + whose(o)));
        r.title = nameOf(o) + ' · hover to read, right-click for details';
      }
      r.onclick = () => toggle(o.id);
      list.append(r);
      return r;
    });
    f.body.append(list);
    const sum = el('div', 'tw-osum');
    f.body.append(sum);

    const rem = d.kind === 'order' && !pickSome && !deadly && (isTrig || isRepl) ? rememberBox(isRepl ? 'Always use this order for these effects' : 'Always use this order for these cards’ triggers (any number of copies)') : null;   // N6; 0.3.3 (split A #34): replacement effects too (asked again for every permanent that gets counters)
    const saveIfAsked = ids => { if (rem?.querySelector('input').checked) { saveOrder(ctx.settings, d, ids); ctx.saveSettings(); } };   // QA4 A2
    if (rem) f.left.append(rem);
    f.left.append(button('Reset', '', () => { seq.length = 0; draw(); }));
    // everything gets ordered: items left unnumbered follow in the listed order (when that could kill: only once
    // everything left reads the same: the same player's, about the same cards, the same words)
    const fill = !pickSome && !deadly;
    const listed = items.map(o => o.id);
    // R17 choices: the server's "autoOrder" (always the same for the same items, good for you: see HeadlessGui.autoOrder),
    // else Forge's listed order
    const ao = Array.isArray(d.autoOrder) ? d.autoOrder.filter(id => listed.includes(id)) : [];
    const autoIds = ao.length === listed.length && new Set(ao).size === ao.length ? ao : listed;
    // (no "life", or "lifeNotSure": nobody knows whom it hits, so no other row is known to be the same)
    const reads = o => JSON.stringify([ownerOf(o), nameOf(o), effectOf(o), aboutCards(o), String(o.label || '').replace(/\(\[[^\]]*\]\)/g, '').replace(` (${o.card?.id})`, ''), o.targets || null, o.life && !o.lifeNotSure ? o.life : o.id]);
    const sameLeft = () => deadly && new Set(items.filter(o => !seq.includes(o.id)).map(reads)).size <= 1;
    const toSend = () => fill || sameLeft() ? [...seq, ...listed.filter(id => !seq.includes(id))].slice(0, d.max) : [...seq];
    if (!pickSome && !deadly) {
      const auto = button('Auto <kbd>A</kbd>', 'tw-oauto', () => { saveIfAsked(autoIds.slice(0, d.max)); ctx.choose(autoIds.slice(0, d.max)); });
      auto.dataset.key = 'a';
      auto.title = d.kind === 'libraryTop' ? 'Keep the cards in the order they are now' : autoIds !== listed ? 'Order them for you (the same way every time, the order that is better for you) and go on' : 'Let Forge order them (its default order, as listed) and go on';
      f.left.append(auto);
    }
    const ok = button('OK', 'tw-primary', () => { const ids = toSend(); if (ids.length < d.min || ids.length > d.max) return; saveIfAsked(ids); ctx.choose(ids); });   // R19 table: "OK", as in every other window (was "Confirm")
    for (const o of buttons) f.right.append(optButton(d, o, '', () => ctx.choose([o.id])));
    if (pickSome && d.min === 0 && d.kind === 'order') f.right.append(button('None', '', () => ctx.choose([])));   // 0.3.3: exert / enlist none
    f.right.append(ok);
    // a click on the grey OK says what is missing, as Enter does (a disabled button hears no click: the CSS lets it through to the footer)
    f.right.onclick = e => {
      if (!ok.disabled || !ok.dataset.why) return;
      const r = ok.getBoundingClientRect();
      if (e.clientX >= r.left && e.clientX <= r.right && e.clientY >= r.top && e.clientY <= r.bottom) ctx.toast(ok.dataset.why);
    };
    f.hint.dataset.extra = `<kbd>1</kbd>${n > 1 ? `–<kbd>${Math.min(n, 9)}</kbd>` : ''} ${which ? 'choose' : 'number'} · <kbd>Tab</kbd> <kbd>Space</kbd> any row, again takes it back${pickSome || deadly ? '' : ' · <kbd>A</kbd> Auto'}`;

    /**
     * R17 choices (owner: "It should just show what is going to happen"): one line for the case the owner hit, when it can
     * be said for sure (rule 616.1): damage that is fully prevented first is gone, so a doubling no longer applies; damage
     * doubled first is prevented doubled. A prevention card that "deals that much damage" (Deflecting Palm) deals back the
     * amount it prevented. Amounts are not known here, so no numbers. Null otherwise (the plain order line is shown).
     */
    function outcome(ids) {
      if (ids.length !== 2) return null;
      const [a, b] = ids.map(id => items.find(o => o.id === id));
      const t = o => effectOf(o);
      const fullPrev = o => /\bprevent (?:that|all|the) damage\b/i.test(t(o)) && !/\bprevent (?:the next )?\d+/i.test(t(o));
      const doubles = o => /\bdamage\b/i.test(t(o)) && /\b(?:double|twice)\b/i.test(t(o)) && !/\bprevent\b/i.test(t(o));
      const back = o => /\bdeals? that much damage\b/i.test(String(o.card?.text || o.card?.oracleText || ''));
      const n = o => `<b>${esc(nameOf(o))}</b>`;
      if (fullPrev(a) && doubles(b)) return `${n(a)} prevents all of the damage first, so ${n(b)} has nothing to double${back(a) ? ` (${n(a)} deals back the undoubled amount)` : ''}.`;
      if (doubles(a) && fullPrev(b)) return `${n(a)} doubles the damage first, then ${n(b)} prevents all of it${back(b) ? ` (${n(b)} deals back the doubled amount)` : ''}.`;
      return null;
    }
    function toggle(id) {
      const i = seq.indexOf(id);
      if (i >= 0) seq.splice(i, 1);
      else if (seq.length < d.max) seq.push(id);
      else { ctx.toast(`Only ${d.max} can be chosen: click a numbered one to take its number back`); return; }
      draw();
    }
    function draw() {
      nodes.forEach((r, i) => {
        const k = seq.indexOf(items[i].id);
        r.classList.toggle('tw-onum', k >= 0);
        const bd = r.querySelector('.tw-obadge');
        if (which) bd.innerHTML = k >= 0 ? icon('check') : ''; else bd.textContent = k >= 0 ? String(k + 1) : '';
      });
      const names = ids => ids.map(id => esc(nameOf(items.find(o => o.id === id))));
      const ids = toSend();
      if (which) sum.innerHTML = seq.length ? `${exertWord(d) === 'enlist' ? 'Enlisting' : 'Exerting'}: <b>${names(seq).join('</b>, <b>')}</b>.` : '<span class="tw-dim">None chosen yet.</span>';
      else if (!seq.length) sum.innerHTML = pickSome ? `<span class="tw-dim">Nothing chosen yet${d.kind === 'libraryBottom' ? ': all stay on top' : ''}.</span>` : deadly ? '<span class="tw-dim">Nothing numbered yet.</span>' : (isRepl && outcome(autoIds) ? `<span class="tw-dim">Nothing numbered yet. Auto:</span> ${outcome(autoIds)}` : `<span class="tw-dim">Nothing numbered yet. Auto${autoIds !== listed ? `: <b>${names(autoIds).join('</b>, then <b>')}</b>.` : ' uses the listed order.'}</span>`);
      else if (d.kind === 'libraryBottom') sum.innerHTML = `To the bottom: <b>${names(seq).join('</b>, then <b>')}</b>.`;
      else if (d.kind === 'libraryTop') sum.innerHTML = `Top card: <b>${names(ids)[0]}</b>${ids.length > 1 ? `, then <b>${names(ids).slice(1).join('</b>, <b>')}</b>` : ''}.`;
      else if (verb) sum.innerHTML = (isRepl && outcome(ids)) || `<b>${names(ids)[0]}</b> ${verb} first${ids.length > 1 ? `, then <b>${names(ids).slice(1).join('</b>, then <b>')}</b>` : ''}.${seq.length < ids.length ? ' <span class="tw-dim">(unnumbered ones follow in the listed order)</span>' : ''}`;
      else sum.innerHTML = `Your order: <b>${names(ids).join('</b>, <b>')}</b>.${seq.length < ids.length && fill ? ' <span class="tw-dim">(unnumbered ones follow in the listed order)</span>' : ''}`;
      ok.disabled = deadly ? !sameLeft() : fill ? !seq.length && d.min > 0 : seq.length < d.min || seq.length > d.max;
      ok.textContent = d.kind === 'libraryBottom' ? (seq.length ? `OK: ${seq.length} to the bottom` : 'OK: all stay on top') : 'OK';   // R15 table-prompts; R19 table: "OK" (was "Confirm")
      if (ok.disabled) {
        // how many rows still need one: all but the largest group that reads the same
        const left = new Map(); for (const o of items) if (!seq.includes(o.id)) { const k = reads(o); left.set(k, (left.get(k) || 0) + 1); }
        const need = [...left.values()].reduce((a, b) => a + b, 0) - Math.max(0, ...left.values());
        ok.dataset.why = deadly ? `${need} still ${need === 1 ? 'needs' : 'need'} a number: the order matters here` : fill ? 'Number at least one first (or press Auto)' : 'Make your choice first, then confirm';
      } else delete ok.dataset.why;
      f.right.title = ok.dataset.why || '';
      if (deadly && ok.disabled) ok.title = ok.dataset.why;
      else if (fill && !seq.length) ok.title = 'Number at least one first (or press Auto)';
      else ok.removeAttribute('title');
    }
    draw();
  }

  // ---------------------------------------------------------------- assign damage / divide
  function amounts(d, f) {
    const targets = d.options.filter(o => !o.button && (o.card || !/^auto/i.test(o.label)) && !/first$/i.test(o.label));   // 0.3.3: a card named Auto... is a target
    const extra = d.options.filter(o => !targets.includes(o));
    const amt = {};
    // 0.3.3: a battle takes no "lethal" damage (Forge sends 0 for one attacked with trample): no Lethal button or mark there
    const lethalOf = o => (o.card?.types || []).includes('Battle') ? null : o.lethal ?? null;
    const left = el('div', 'tw-remaining');
    const list = el('div', 'tw-amounts');
    const ok = button('OK', 'tw-primary', () => { const a = {}; for (const [k, v] of Object.entries(amt)) if (v) a[k] = v; ctx.reply({ amounts: a }); });
    const used = () => Object.values(amt).reduce((a, b) => a + b, 0);
    const refresh = () => {
      const u = used();
      left.innerHTML = `<b>${d.total - u}</b> of ${d.total} left to assign`;
      left.classList.toggle('tw-done', u === d.total);
      ok.disabled = u !== d.total;
      list.querySelectorAll('.tw-amt').forEach(r => {
        const id = Number(r.dataset.oid), o = targets.find(x => x.id === id), v = amt[id];
        r.querySelector('.tw-amt-v').textContent = v;
        const lethal = lethalOf(o) != null && v >= lethalOf(o);
        r.classList.toggle('tw-lethal', lethal);
        const bar = r.querySelector('.tw-amt-fill');
        if (bar) bar.style.scale = `${Math.min(1, v / Math.max(1, d.total))} 1`;
      });
    };
    // R29 (m2): dividing damage among chosen targets ("divided as you choose among one, two, or three targets") gives each at
    // least 1: start there (it started at 0 / 0, and a target left at 0 is not a legal split). Mana colours may get 0.
    const manaDiv = targets.some(o => !o.card && MANA_WORDS[String(o.label || '').trim().toUpperCase()]);
    const floor = o => o.min ?? (d.kind === 'divide' && !manaDiv && d.total >= targets.length ? 1 : 0);
    // R30 (m9): two targets with the same name ("Grizzly Bears" twice) say whose they are, or which one
    const dupName = new Map(); for (const o of targets) if (o.card?.name) dupName.set(o.card.name, (dupName.get(o.card.name) || 0) + 1);
    const seenName = new Map();
    const nameOf = o => {
      const nm = o.card?.name; if (!nm || dupName.get(nm) < 2) return nm;
      const i = (seenName.get(nm) || 0) + 1; seenName.set(nm, i);
      const who = ctx.controllerOf?.(o.card.id), whoTxt = who ? (who === ctx.me ? 'yours' : `${who}'s`) : '';
      const sameOwner = targets.filter(x => x.card?.name === nm).every(x => ctx.controllerOf?.(x.card.id) === who);
      return `${nm} (${sameOwner || !whoTxt ? `#${i}` : whoTxt})`;
    };
    for (const o of targets) {
      amt[o.id] = floor(o);
      const r = el('div', 'tw-amt');
      r.dataset.oid = o.id;
      const manaSym = !o.card && MANA_WORDS[String(o.label || '').trim().toUpperCase()];   // R15 table-prompts
      const art = o.card ? ctx.cards.copy(o.card) : el('div', 'tw-amt-player', manaSym ? manaPips(`{${manaSym}}`) : icon('heart'));
      const lethalPos = lethalOf(o) != null ? Math.min(100, o.lethal / Math.max(1, d.total) * 100) : null;
      r.append(art);
      r.insertAdjacentHTML('beforeend', `<div class="tw-amt-mid"><div class="tw-amt-name">${esc(nameOf(o) || (manaSym ? capFirst(String(o.label).trim().toLowerCase()) : shortLabel(String(o.label).replace(/,\s*lethal \d+\s*$/i, ''))))}${lethalOf(o) != null ? ` <span class="tw-chip">Lethal ${o.lethal}</span>` : ''}${o.min != null ? ` <span class="tw-dim">Min ${o.min}${o.max != null ? ', max ' + o.max : ''}</span>` : ''}</div>
        <div class="tw-amt-bar"><i class="tw-amt-fill"></i>${lethalPos != null ? `<b class="tw-amt-mark" style="left:${lethalPos}%" title="Lethal"></b>` : ''}</div></div>
        <div class="tw-amt-ctl"><button class="tw-dec" title="One less">−</button><span class="tw-amt-v">0</span><button class="tw-inc" title="One more">+</button><button class="tw-rest" title="Put everything still left here">Rest</button>${lethalOf(o) != null ? '<button class="tw-leth" title="Assign exactly lethal">Lethal</button>' : ''}<span class="tw-amt-skull" title="Lethal damage">${icon('warn')} Dies</span></div>`);
      const set = v => { const lo = floor(o), hi = o.max ?? d.total; amt[o.id] = Math.max(lo, Math.min(hi, v, amt[o.id] + d.total - used())); refresh(); };
      r.querySelector('.tw-dec').onclick = () => { amt[o.id] = Math.max(floor(o), amt[o.id] - 1); refresh(); };
      r.querySelector('.tw-inc').onclick = () => set(amt[o.id] + 1);
      r.querySelector('.tw-rest').onclick = () => set(amt[o.id] + d.total - used());   // 0.3.3 (table audit): dividing 50 one at a time
      const lb = r.querySelector('.tw-leth'); if (lb) lb.onclick = () => set(o.lethal);
      list.append(r);
    }
    f.body.append(left, list);
    for (const o of extra) f.left.append(button(esc(shortLabel(o.label)), '', () => ctx.choose([o.id])));
    f.left.append(button('Clear', '', () => { for (const o of targets) amt[o.id] = floor(o); refresh(); }));
    f.right.append(ok);
    refresh();
  }

  return {
    open, close,
    get open_() { return !!current; },
    get current() { return current; },
    get minimized() { return minimized; },
    toggleMin() { if (current) setMin(!minimized); },
    confirmDefault() {             // Enter in a dialog: press its primary button if enabled
      // R15 table-prompts: Tab moved the focus ring to a button or card of this dialog: Enter / Space press THAT one
      const a = document.activeElement;
      if (a && a !== modal && modal.contains(a) && !modal.hidden && !a.disabled && (a.tagName === 'BUTTON' || a.classList.contains('tw-tile')) && a.matches(':focus-visible')) {
        if (!a.classList.contains('tw-arming')) a.click();
        return true;
      }
      // 0.3.3 (J-34): Tab moved the focus to a row of an order list (keys 1-9 reach only nine): it gets the next number, or gives its
      // number back, like a click; never OK. (Not click(): the table takes the focus back after one, and Tab would start over)
      if (a?.classList?.contains('tw-oitem') && modal.contains(a) && !modal.hidden && a.matches(':focus-visible')) { a.onclick(); return true; }
      const b = modal.querySelector('footer .tw-primary:not([disabled]):not(.tw-arming):not([data-nodefault])');
      if (b) { b.click(); return true; }
      // R14 table (trap sweep): never silent. A key already on its way is swallowed; otherwise say why nothing happened.
      if (modal.querySelector('footer .tw-arming')) return true;
      if (!current || modal.hidden) return false;
      const yB = modal.querySelector('footer [data-key="y"]'), nB = modal.querySelector('footer [data-key="n"]');
      if (yB) ctx.toast(`This question has no default answer: click ${btnText(yB)}${nB ? ' or ' + btnText(nB) : ''} (or press Y${nB ? ' / N' : ''})`);
      else if (modal.querySelector('footer .tw-primary[disabled]')) ctx.toast(modal.querySelector('footer .tw-primary[disabled]').dataset.why || 'Make your choice first, then confirm');
      else ctx.toast('This question has no default answer: click your choice');
      return true;
    },
    cancelDefault() {              // Esc in a dialog: press its plain "Cancel" button, if it has one
      const b = modal.querySelector('footer [data-esc]:not([disabled])');
      if (b && b.classList.contains('tw-arming')) return true;   // R14 table: offer dialog just opened
      if (b) { b.click(); return true; }
      // QA3 N4: X / mode without a cancel option: say why Esc does nothing
      if (modal.querySelector('footer .tw-nocancel')) { ctx.toast(modal.querySelector('footer .tw-nocancel').dataset.why || NO_CANCEL); return true; }   // R18 undo: the server's reason
      return false;
    },
    resetModes() { modeRun = null; },
    pressKey(k) {                  // single-letter buttons (scry 1: B = bottom, T = keep on top)
      const b = modal.querySelector(`footer [data-key="${k}"]:not([disabled]):not(.tw-arming)`) || modal.querySelector(`.tw-piles [data-key="${k}"]:not([disabled])`);   // R10: pile buttons
      if (b) { b.click(); return true; }
      // R15 live-owner: 1-9 choose the nth row of a text option list (a spell's modes; table.md lists "digits for modes",
      // but they did nothing). Same as clicking the row; swallowed while the dialog is still arming (450 ms).
      if (/^[1-9]$/.test(k)) {
        if (modal.querySelector('footer .tw-arming')) return true;
        const row = modal.querySelector(`.tw-olist .tw-oitem[data-n="${k}"]`) || [...modal.querySelectorAll('.tw-optlist .tw-opt')][Number(k) - 1];   // R17 choices: ordering lists
        // 0.3.3 (J-34): a row that Tab reached lets go of the focus, or the next Enter would take its number back instead of confirming
        const a = document.activeElement; if (row && a?.classList?.contains('tw-oitem') && modal.contains(a)) a.blur();
        if (row) { row.click(); return true; }
      }
      return false;
    },
  };
}

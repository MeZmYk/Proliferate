// 0.3.3: what the server marks on the questions asked while casting (docs/PROTOCOL.md, "Casting questions"), in words.
// Every mark is optional: without it the question is shown as before. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.

const GOAL = { manaValue: 'Total mana value', power: 'Total power', types: 'Different card types' };
/**
 * A cost that needs a total (collect evidence 8, crew 3, "four card types"...): what the chosen cards come to so far. Null
 * when the question has no goal, else {have, goal, met, text: "Total mana value: 5 of 8 or more"}.
 */
export function goalOf(d, chosen) {
  if (!d?.goalKind || !(d.goal > 0)) return null;
  const have = d.goalKind === 'types' ? new Set(chosen.flatMap(o => o.types || [])).size : chosen.reduce((n, o) => n + (Number(o.value) || 0), 0);
  const colour = String(d.goalColor || '').replace(/^./, c => c.toUpperCase());
  const what = d.goalKind === 'manaSymbols' ? `${colour ? colour + ' mana' : 'Mana'} symbols` : GOAL[d.goalKind] || 'Total';
  return { have, goal: d.goal, met: d.goalExact ? have === d.goal : have >= d.goal, text: `${what}: ${have} of ${d.goalExact ? 'exactly ' : ''}${d.goal}${d.goalExact ? '' : ' or more'}` };
}

/** OK waits for enough cards and, when a total is asked for (goal = goalOf's answer), until it is reached; Cancel is always there. */
export const okWaits = (d, n, goal) => n < d.min || n > d.max || goal?.met === false;

/**
 * Why this way to play a card can't be paid for. The server's reason is about the card's first such way ("needs 1 more" for
 * Cyclonic Rift, not for its overload), so with several of them each row says it in general words.
 */
// (only "X can only be 0 right now" is this option's own: always said; every other one is about the card)
const OWN = /^X can only be 0/;
export const whyCant = (o, all) => o.reason && (all.filter(x => x.affordable === false).length < 2 || OWN.test(o.reason)) ? o.reason
  : o.maybe === false ? 'Not enough mana now' : 'May not be affordable';

/** One line for a card none of whose ways can be paid for: the server's reason if it fits them all, '' if there is none. */
export function cardWhy(opts) {
  const all = new Set(opts.map(o => o.reason || '')), said = [...all].filter(Boolean);
  if (said.length < 2 && (all.size < 2 || !OWN.test(said[0]))) return said[0] || '';
  return opts.some(o => o.maybe !== false) ? 'Might not be enough mana' : 'Not enough mana';
}

/** The reason in an option's own row, under the card's line (why): only without that line, or when the ways differ. */
export const rowWhy = (o, all, why) => !why || new Set(all.map(x => whyCant(x, all))).size > 1 ? whyCant(o, all) : '';

/** On a phone a way you surely can't pay for is a note, not a button; one that may work can be tried. */
export const onlyNote = (o, phone) => !!phone && o.affordable === false && o.maybe === false;

/** A target question's text without the rule that has its own chip (mustTarget: an opponent's Flagbearer). */
export const targetText = d => d.mustTarget ? String(d.prompt || '').split('\n').filter(l => l.trim() !== d.mustTarget.trim()).join('\n') : d.prompt;

/** Is the only target yours to choose, not picked for you? You may keep the old one, or cancel instead of the Flagbearer. */
export const askSingle = d => !!(d.retarget || d.mustTarget);

/** "Done: keep Hill Giant" (keepRest) looks like the other keep button: {check, cls, title}; null for any other button. */
export const keepButton = o => o.keepRest ? { check: true, cls: 'tw-btn-skip tw-btn-keep', title: 'Change only the targets you chose: the others stay as they are' } : null;

const nameOfLabel = l => String(l || '').replace(/^(.+?) \(.*#\d+\)$/, '$1');   // "Sol Ring (You, #57)"
/**
 * 0.3.3 (K-3): fills a target session from the question's own list ("targeted": what is chosen in the step being asked), so it is
 * right after a reload too. s: {click: {seq, o} the last answer, early: refs of the finished steps, step: refs of this one, names}.
 * A step is over when its answer was OK, or a new target that the next question doesn't list; not when Forge refused it or the
 * same question comes again (a lost connection). refs = {card} or {player}, with the name as the Chosen chip says it.
 */
export function stepTargets(s, d, me) {
  const player = p => ({ player: p, name: p === me ? 'you' : p }), same = (a, b) => a.player != null ? a.player === b.player : a.card != null && a.card === b.card;
  const now = d.targeted.map(t => t.player != null ? player(t.player) : { card: t.card, name: nameOfLabel(t.label) });
  const c = s.click, o = c?.o; s.click = null; s.early ||= []; s.step ||= [];
  if (o && c.seq !== d.seq && !d.lastError) {
    const r = o.player != null ? player(o.player) : o.card ? { card: o.card.id, name: o.card.name || nameOfLabel(o.label) } : null;
    if (o.button === 'ok') s.early.push(...s.step, ...(s.step.length ? [] : [{ name: '(none)' }]));
    else if (!o.button && !o.selected && !(r && now.some(t => same(t, r)))) s.early.push(...s.step, ...(r ? [r] : []));
  }
  s.step = now;
  s.names = [...s.early, ...now].map(r => r.name);
}

/** Is something chosen in this step already? (an older server: its prompt lists it; "Parent Targeted" are earlier steps) */
export const someTargeted = d => Array.isArray(d.targeted) ? d.targeted.length > 0 : /Targeted:\s*\S/.test(String(d._rawPrompt || d.prompt || '').replace(/Parent\s+Targeted:/g, ''));

/**
 * 0.3.3 (K-5: "Always target Alice" chose her and took her back for ever): the page never answers the same question by itself more
 * than twice. The same = the same source, with nothing changed on the stack, in life totals, the step or the server's "chain".
 */
export function autoLimit(max = 2) {
  let last = null, n = 0;
  const key = (d, st) => JSON.stringify([d.source?.id, d.source?.name, d.chain, st?.turn, st?.phase, (st?.stack || []).map(x => x.id), (st?.players || []).map(p => p.life)]);
  return { ok: (d, st) => key(d, st) !== last || n < max, did(d, st) { const k = key(d, st); n = k === last ? n + 1 : 1; last = k; } };
}

/** What a trigger loop does to your library, in the combo repeat's words: "It stops before your library runs out (it takes up to 3 cards each time)." */
export const loopNote = lo => !lo?.note ? '' : ` It ${lo.note}${lo.libraryCost > 0 ? ` (it takes up to ${lo.libraryCost} card${lo.libraryCost === 1 ? '' : 's'} each time)` : ''}.`;

/**
 * Why Auto is off at a payment (canPay false): {hand, text}. hand: you can still pay it yourself, only Auto won't (it would kill
 * you, use up the spell's own target...). Three of the server's reasons say you can't: "Not enough mana...", "Only X could
 * pay this, and Y needs it for its own cost..." (a click on X would use up what the spell itself needs), and "... life can't pay
 * the rest. Cancel, choose ..." (nothing to untap). text = the whole reason, without what Cancel does (the buttons say that), and
 * without Cancel at all where the button is called "Don't pay", or there is none.
 */
export function cantPay(d) {
  let r = String(d.reason || '').replace(/\s*Cancel takes (?:it|the card) back\.?/i, '').trim();
  const short = !r || /^not enough mana/i.test(r), hand = !short && !/life can.t pay the rest\. Cancel,|needs it for its own cost/i.test(r);
  if (d.unless || d.optional || !(d.options || []).some(o => o.button === 'cancel' || /^cancel/i.test(o.label))) r = r.replace(/,? or Cancel(?=\.)/i, '').replace(/\s*Cancel doesn.t stop what already triggered\./i, '').replace(/\s*Cancel, choose .*$/i, '');
  return { hand, text: !short ? r.replace(/([^.!?])$/, '$1.') : "Not enough mana: you can't pay this with your untapped mana." };
}

/** A way to pay by hand that is no card: "Pay 2 life instead of {B}", "Use {G} from mana pool". */
export const handPay = o => !o.card && !o.button && !o.player && !o.useless && !/^(?:auto|cancel)/i.test(o.label);

/** What Auto costs you beside mana, before you press it: the server's words when it pays life or gives up a card, '' otherwise. */
export function autoCosts(d) {
  if (d.canPay === false || !d.autoPaysLife && !d.autoSacrifices) return '';
  const said = String(d.autoPayText || '').trim().replace(/\.$/, '');
  return [said, d.autoPaysLife && !/\b(life|poison|damage)\b/i.test(said) ? 'It costs you life' : '', d.autoSacrifices && !/sacrific|exil|discard|return another|remove counters/i.test(said) ? 'It sacrifices or exiles something of yours' : ''].filter(Boolean).join('. ') + '.';
}

/** The whole cost of an offered card in words ("{2}{B}, pay 8 life"), '' when mana says it all. */
export const costWords = offer => String(offer?.costText || '').replace(/, ([A-Z])/g, (m, c) => ', ' + c.toLowerCase());

/** "allowed by Fist of Suns": two ways to pay the same cost, told apart by the card that grants them. */
export const grantWords = o => o?.grantedBy ? `allowed by ${o.grantedBy}` : '';

/**
 * What Cancel (and Undo) does at a payment: {undo, chip}. The whole cast goes back when the server says so, or when the card
 * being paid for isn't in play. A source's own cost (School of the Unseen's {2}, while a spell waits for its mana) or an
 * ability of something in play (inPlay) only drops that payment; so it is also said when the card isn't known.
 */
export function cancelWords(d, inPlay) {
  const cast = !!d.cancelTakesAllBack || !!d.source && !inPlay;
  return { undo: cast ? 'cancel this cast' : 'cancel this payment', chip: `Cancel ${cast ? 'still takes the spell back' : 'takes back only this payment'}; that mana stays in your mana pool until the step ends.` };
}

/** Help with another player's assist spell ("Pay {3} to help Bob cast X?"): {caster, spell}, or null. */
export function assistOf(d) {
  const m = d?.assist ? /\bto help (.+?) cast (.+?)\?/.exec(String(d.prompt || '')) : null;
  return m && { caster: m[1], spell: m[2] };
}

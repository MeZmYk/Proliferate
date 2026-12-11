// Proliferate: a deck list editor with live checking through /api/check (did-you-mean fixes, commander choice).
// Used by Play setup (pasted decks) and the Deck Lab. GPL-3.0-or-later.
import { api } from './api.js';
import { esc, icon, debounce, capFirst } from './ui.js';

const PLACEHOLDER = `Paste a list, one card per line, e.g.
Commander
1 Atraxa, Praetors' Voice
Deck
1 Sol Ring
1x Arcane Signet (C21) 236
Llanowar Elves

Arena, MTGO, Moxfield and Archidekt exports all work.`;

/**
 * makeDeckEditor(root, opts)
 *   opts.format()       -> 'commander' | 'constructed'
 *   opts.onResult(ed)   after every check (and when the text changes: ed.result may be stale, see ed.ok())
 *   opts.rows           textarea rows (default 12)
 *   opts.live           check while typing (default true)
 *   opts.label          accessible label for the textarea
 */
export function makeDeckEditor(root, opts = {}) {
  const format = opts.format || (() => 'commander');
  root.classList.add('editor');
  root.innerHTML = `
    <textarea class="list" rows="${opts.rows || 12}" spellcheck="false" aria-label="${esc(opts.label || 'Deck list')}" placeholder="${esc(PLACEHOLDER)}"></textarea>
    <div class="status" aria-live="polite"></div>
    <div class="cmd-pick" hidden>
      <label>Commander <select class="cmd1" aria-label="Commander"></select></label>
      <label>Partner <select class="cmd2" aria-label="Partner commander"></select></label>
    </div>
    <div class="problems"></div>`;
  const ta = root.querySelector('textarea');
  const statusEl = root.querySelector('.status');
  const probEl = root.querySelector('.problems');
  const cmdRow = root.querySelector('.cmd-pick');
  const ed = { result: null, checkedText: null, checkedFormat: null, commanders: [], error: null, checking: false };
  let seq = 0;

  ed.text = () => ta.value;
  ed.textarea = ta;
  ed.ok = () => !!ed.result && ed.result.ok && ed.checkedText === ta.value && ed.checkedFormat === format();
  ed.fresh = () => !!ed.result && ed.checkedText === ta.value && ed.checkedFormat === format();
  ed.setText = (t, commanders = []) => { ta.value = t || ''; ed.result = null; ed.commanders = commanders; ed.error = null; render(); };
  ed.payload = name => ({ name: name || 'My deck', text: ta.value, commanders: ed.commanders });
  ed.focus = () => ta.focus();

  ed.check = async () => {
    const text = ta.value, fmt = format(), my = ++seq;
    if (!text.trim()) { ed.result = null; ed.error = null; render(); return null; }
    ed.checking = true; renderStatus();
    try {
      const r = await api.check(text, fmt, ed.commanders);
      if (my !== seq) return ed.result;
      ed.result = r; ed.checkedText = text; ed.checkedFormat = fmt; ed.error = null;
      // keep the server's view of who the commanders are (it may have picked them from the list)
      if (r.commanders && r.commanders.length && !ed.commanders.length) ed.commanders = [];
    } catch (e) {
      if (my !== seq) return ed.result;
      ed.error = e; ed.result = null;
    } finally {
      if (my === seq) ed.checking = false;
    }
    render();
    return ed.result;
  };

  const liveCheck = debounce(() => ed.check(), 650);
  ta.addEventListener('input', () => {
    renderStatus();
    opts.onResult && opts.onResult(ed);
    if (opts.live !== false) liveCheck();
  });

  function renderStatus() {
    const r = ed.result;
    if (ed.checking) { statusEl.innerHTML = `<span class="spinner" aria-hidden="true"></span><span class="dim">Checking…</span>`; return; }
    if (ed.error) { statusEl.innerHTML = `<span class="chip bad">${icon('warn', 'sm')} ${esc(ed.error.message)}</span>`; return; }
    if (!ta.value.trim()) { statusEl.innerHTML = `<span class="dim small">Paste or type a list to check it.</span>`; return; }
    if (!r) { statusEl.innerHTML = `<span class="dim small">Not checked yet.</span>`; return; }
    if (!ed.fresh()) { statusEl.innerHTML = `<span class="dim small">Edited — checking soon…</span>`; return; }
    const bad = r.lines.filter(l => !l.ok).length;
    // R15 screens-firstrun: the deck's own count (commanders + main deck). It used to add the sideboard / companion /
    // maybeboard-like cards, so a legal 100-card list showed "102 cards"; those are now said apart.
    const inDeck = deckCount(r);
    let s = `<span class="chip">${inDeck} card${inDeck === 1 ? '' : 's'}</span>`;
    if (r.cards > inDeck) s += `<span class="chip" title="Sideboard or companion cards: not part of the deck you play">+${r.cards - inDeck} outside the deck</span>`;
    if (r.commanders && r.commanders.length) s += `<span class="chip accent">${icon('crown', 'sm')} ${esc(r.commanders.join(' + '))}</span>`;
    if (bad) s += `<span class="chip bad">${icon('warn', 'sm')} ${bad} name${bad > 1 ? 's' : ''} not recognized</span>`;
    else if (r.ok) s += `<span class="chip good">${icon('check', 'sm')} Ready to play</span>`;
    else s += `<span class="chip warn">${icon('warn', 'sm')} Needs attention</span>`;
    statusEl.innerHTML = s;
  }

  function render() {
    renderStatus();
    const r = ed.result;
    probEl.innerHTML = '';
    cmdRow.hidden = true;
    if (r && ed.fresh()) {
      let html = '';
      for (const l of r.lines) {
        if (l.ok) continue;
        const sug = l.suggestions || [];
        html += `<div class="problem"><span class="ln">Line ${l.line}</span><span class="typed">${esc(l.typed)}</span>
          <span class="dim">${sug.length ? 'Did you mean' : 'No similar card found'}</span>
          ${sug.map(s => `<button type="button" class="btn sm fix" data-line="${l.line - 1}" data-typed="${esc(l.typed)}" data-fix="${esc(s)}">${esc(s)}</button>`).join('')}
          <button type="button" class="btn sm ghost" data-remove="${l.line - 1}" title="Delete this line">${icon('trash', 'sm')}<span class="sr-only">Delete line ${l.line}</span></button></div>`;
      }
      const canPick = ['commander', 'brawl', 'brawl100'].includes(format()) && r.commanderOptions && r.commanderOptions.length;
      for (const p of r.problems || []) {
        if (p.startsWith('unknown card')) continue;
        // R15 screens-firstrun: the Commander box is right below; say so (a plain list has no commander line)
        const text = canPick && p.startsWith('no commander') ? 'No commander yet: pick it in the Commander box, or put it under a "Commander" line in the list.' : capFirst(p);
        html += `<div class="problem soft">${icon('warn', 'sm')}<span>${esc(text)}</span></div>`;
      }
      // QA R2-15: while names are unrecognized the card count is short because of them; the note would only confuse
      // R15 screens-firstrun: not when the list cannot start anyway ("the deck still plays" next to "No commander yet")
      if (r.legality && !r.lines.some(l => !l.ok) && r.ok) html += `<div class="problem soft">${icon('info', 'sm')}<span>Legality note (the deck still plays): ${esc(legalityText(r, format()))}</span></div>`;
      // R10 formats: Brawl / Oathbreaker say what the format asks and whether the list meets it
      if (r.formatNote && !r.lines.some(l => !l.ok)) html += `<div class="problem soft ${r.formatLegal ? 'good' : ''}">${icon(r.formatLegal ? 'check' : 'info', 'sm')}<span>${esc(r.formatNote)}</span></div>`;
      // R15 shell-polish: Oathbreaker boxes list the deck's own planeswalkers / signature spells (server: oathbreakers,
      // signatures with colour identity); a deck without a planeswalker says so plainly
      const obList = format() === 'oathbreaker' && Array.isArray(r.oathbreakers) ? r.oathbreakers : null;
      if (obList && !obList.length && !r.lines.some(l => !l.ok)) html += `<div class="problem soft">${icon('info', 'sm')}<span>This deck has no planeswalker: pick another deck or paste an Oathbreaker list.</span></div>`;
      probEl.innerHTML = html;
      // commander choice
      if (['commander', 'brawl', 'brawl100', 'oathbreaker'].includes(format()) && r.commanderOptions && r.commanderOptions.length && !(obList && !obList.length)) {   // R10 formats
        const cur = r.commanders || [];
        let opts1 = r.commanderOptions, opts2 = r.commanderOptions;
        if (obList) {   // R15 shell-polish: signature spells within the chosen Oathbreaker's colours
          const ob = obList.find(o => o.name === cur[0]);
          opts1 = obList.map(o => o.name);
          opts2 = (r.signatures || []).filter(s => !ob || [...(s.colors || '')].every(ch => ob.colors.includes(ch))).map(s => s.name);
        }
        const o1 = `<option value="">— Pick —</option>` + opts1.map(o => `<option${o === cur[0] ? ' selected' : ''}>${esc(o)}</option>`).join('');
        const o2 = `<option value="">None</option>` + opts2.map(o => `<option${o === cur[1] ? ' selected' : ''}>${esc(o)}</option>`).join('');
        cmdRow.querySelector('.cmd1').innerHTML = o1;
        cmdRow.querySelector('.cmd2').innerHTML = o2;
        cmdRow.hidden = false;
        // R10 formats: Oathbreaker picks an Oathbreaker (planeswalker) and a Signature Spell
        const ob = format() === 'oathbreaker';
        cmdRow.querySelector('.cmd1').parentNode.firstChild.textContent = ob ? 'Oathbreaker ' : 'Commander ';
        cmdRow.querySelector('.cmd2').parentNode.firstChild.textContent = ob ? 'Signature spell ' : 'Partner ';
        cmdRow.querySelector('.cmd2').setAttribute('aria-label', ob ? 'Signature spell' : 'Partner commander');
      }
    }
    opts.onResult && opts.onResult(ed);
  }

  // did-you-mean: fix the line in place and check again
  probEl.addEventListener('click', e => {
    const fix = e.target.closest('button.fix');
    const rm = e.target.closest('button[data-remove]');
    if (!fix && !rm) return;
    const all = ta.value.split('\n');
    if (fix) {
      const i = +fix.dataset.line;
      all[i] = all[i].includes(fix.dataset.typed) ? all[i].replace(fix.dataset.typed, fix.dataset.fix) : fix.dataset.fix;
    } else {
      all.splice(+rm.dataset.remove, 1);
    }
    ta.value = all.join('\n');
    ed.check();
  });
  const pick = () => {
    ed.commanders = [cmdRow.querySelector('.cmd1').value, cmdRow.querySelector('.cmd2').value].filter(Boolean);
    ed.check();
  };
  cmdRow.querySelector('.cmd1').addEventListener('change', pick);
  cmdRow.querySelector('.cmd2').addEventListener('change', pick);

  render();
  return ed;
}

/** R15 screens-firstrun: cards in the deck itself (commanders + main deck), without sideboard / companion cards. */
function deckCount(r) {
  return typeof r.mainCards === 'number' ? r.mainCards + (r.commanders || []).length : r.cards;
}

/**
 * R15 screens-firstrun: Forge counts a Commander deck without its commanders ("should have at least 99 cards") while the
 * count chip shows all 100, so a 99-card list read "99 cards ... should have at least 99 cards". Say it in whole-deck terms.
 */
function legalityText(r, fmt) {
  const m = /^should have (at least|no more than) \d+ cards$/.exec(String(r.legality || '').trim());
  if (!m || fmt !== 'commander') return r.legality;
  return `a Commander deck has exactly 100 cards, commander included; this list has ${deckCount(r)}.`;
}

/** Card lines of a check result, merged by name: [{name, count}]. */
export function deckCards(result) {
  const m = new Map();
  for (const l of (result && result.lines) || []) {
    if (!l.ok || !l.name) continue;
    if (l.section === 'sideboard') continue;   // R15 screens-firstrun: sideboard / companion cards are not drawn or counted
    m.set(l.name, (m.get(l.name) || 0) + (l.count || 1));
  }
  return [...m].map(([name, count]) => ({ name, count }));
}

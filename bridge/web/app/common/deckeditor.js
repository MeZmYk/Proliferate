// Proliferate: a deck list editor with live checking through /api/check (did-you-mean fixes, commander choice).
// Used by Play setup (pasted decks) and the Deck Lab. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api, get } from './api.js';
import { esc, icon, debounce, capFirst, toast } from './ui.js';
import { legalInFor, legalInBody } from './legalin.js';   // fb-0024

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
 *   opts.view           'all' | 'notes': only shows what the check says (common/saveddeck.js): no box, nothing to edit
 */
export function makeDeckEditor(root, opts = {}) {
  const format = opts.format || (() => 'commander');
  const rules = () => format() + '|' + legalInFor(format());   // fb-0024: what the list is checked for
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
  const view = opts.view || '';
  if (view) { ta.hidden = true; root.classList.add('ed-view'); if (view === 'notes') root.querySelector('.status').hidden = true; }
  const statusEl = root.querySelector('.status');
  const probEl = root.querySelector('.problems');
  const cmdRow = root.querySelector('.cmd-pick');
  const ed = { result: null, checkedText: null, checkedFormat: null, commanders: [], error: null, checking: false };
  let seq = 0, typed = false, waiting = [];   // typed: the text changed and the check for it comes by itself (liveCheck)

  ed.text = () => ta.value;
  ed.textarea = ta;
  ed.ok = () => !!ed.result && ed.result.ok && ed.checkedText === ta.value && ed.checkedFormat === rules();
  ed.fresh = () => !!ed.result && ed.checkedText === ta.value && ed.checkedFormat === rules();
  ed.setText = (t, commanders = []) => { ta.value = t || ''; ed.result = null; ed.commanders = commanders; ed.error = null; render(); };
  ed.payload = name => ({ name: name || 'My deck', text: ta.value, commanders: ed.commanders });
  ed.focus = () => ta.focus();
  /** 0.3.3: why the list can't be used after check(): no answer = the reason this box shows, never the list's fault; else what the caller says. */
  ed.whyNot = says => (ed.error && !ed.result ? ed.error.message : says);
  // 0.3.3: Start refused this list: its problems come into view (they were under Play setup's Start bar). After the
  // message is in the bar, which can make it taller. On a phone the keyboard stays away: it would cover them again.
  ed.showProblems = () => {
    const phone = document.documentElement.classList.contains('phone');
    if (!phone) ta.focus({ preventScroll: true });
    setTimeout(() => (probEl.firstElementChild ? probEl : root).scrollIntoView({ block: phone ? 'start' : 'center' }), 60);
  };

  /**
   * Checks the list; the answer is always the one for the list as it is then. 0.3.3: a check overtaken by a newer one (0.65 s
   * after an edit the box checks by itself) gave its caller the answer from before, so one click on Run test or Start said
   * "Fix the problems in the list first" about a good list. Now everybody waits for the newest; null = empty, or ed.error.
   */
  ed.check = () => new Promise((yes, no) => { waiting.push({ yes, no }); checkNow().catch(e => waiting.splice(0).forEach(w => w.no(e))); });
  const tell = () => waiting.splice(0).forEach(w => w.yes(ed.result));
  async function checkNow() {
    const text = ta.value, fmt = rules(), my = ++seq;
    typed = false;
    if (!text.trim()) { ed.result = null; ed.error = null; ed.checking = false; render(); tell(); return; }
    ed.checking = true; renderStatus();
    try {
      const r = await api.check(text, format(), ed.commanders, undefined, legalInBody(format()));
      if (my !== seq) return;
      ed.result = r; ed.checkedText = text; ed.checkedFormat = fmt; ed.error = null;
      // keep the server's view of who the commanders are (it may have picked them from the list)
      if (r.commanders && r.commanders.length && !ed.commanders.length) ed.commanders = [];
    } catch (e) {
      if (my !== seq) return;
      ed.error = e; ed.result = null;
    } finally {
      if (my === seq) ed.checking = false;
    }
    render();
    if (ta.value === text && rules() === fmt) tell();
    else if (!typed) await checkNow();   // another list or format meanwhile, and no check is on its way
  }

  const liveCheck = debounce(() => ed.check(), 650);
  // 0.3.3 (lost data): a change made by a click is told at once, as typing is. It was told only with the check's answer, so
  // leaving the Deck Lab before that lost it
  const clicked = () => { opts.onResult && opts.onResult(ed); return ed.check(); };
  // 0.3.3 (deck audit): a paste that replaces the whole list starts a new deck: the old Commander-box pick goes with it
  ta.addEventListener('paste', () => {
    const whole = !ta.value.trim() || (ta.selectionStart === 0 && ta.selectionEnd === ta.value.length);
    if (whole) ed.commanders = [];
  });
  ta.addEventListener('input', () => {
    renderStatus();
    opts.onResult && opts.onResult(ed);
    if (opts.live !== false) { typed = true; liveCheck(); }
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
    // 2026-12-18 QA F1: "Ready to play" only for a deck with no rule problem at all; else how many (listed below)
    const issues = Array.isArray(r.issues) ? r.issues : null;
    if (bad) s += `<span class="chip bad">${icon('warn', 'sm')} ${bad} name${bad > 1 ? 's' : ''} not recognized</span>`;
    else if (issues && issues.length) s += `<span class="chip warn">${icon('warn', 'sm')} Not legal${r.legalIn ? ` in ${esc(r.legalIn)}` : ''}: ${issues.length} issue${issues.length === 1 ? '' : 's'}</span>`;
    else if (r.ok) s += `<span class="chip good">${icon('check', 'sm')} ${r.legalIn ? `Legal in ${esc(r.legalIn)}` : 'Ready to play'}</span>`;
    else s += `<span class="chip warn">${icon('warn', 'sm')} Needs attention</span>`;
    statusEl.innerHTML = s;
  }

  function render() {
    renderStatus();
    const r = ed.result;
    probEl.innerHTML = '';
    probEl.classList.remove('more');
    cmdRow.hidden = true;
    if (r && ed.fresh()) {
      let html = '';
      // 0.3.3 (deck audit): what the server read in a way you may not expect (cards outside the deck, a heading named like a
      // card): first, so a long list of names below never hides it. It stops nothing
      const left = !view && r.leftOut;   // fb-0150: one line for all of them, instead of a note for each plain section
      if (left) html += `<div class="problem soft">${icon('info', 'sm')}<span>${esc(left)}.</span></div>`;
      for (const n of Array.isArray(r.notes) ? r.notes : []) if (n && !(left && /^\d+ cards? under "[^"]*" (is|are) not in the deck\.$/.test(n))) html += `<div class="problem soft read-note">${icon('info', 'sm')}<span>${esc(n)}</span></div>`;
      const unknown = r.lines.filter(l => !l.ok);
      for (const l of unknown) {
        const sug = l.suggestions || [];
        // 0.2.4 import audit: a real card the rules engine has no rules for says so (l.tooNew); a name with no close
        // match says what it may be (l.note); a typo keeps its did-you-mean buttons
        const what = l.tooNew ? esc(l.note) : sug.length ? 'Did you mean' : esc(l.note || 'No similar card found');
        if (view) {
          html += `<div class="problem"><span class="ln">Line ${l.line}</span><span class="typed">${esc(l.typed)}</span> <span class="dim">${!l.tooNew && sug.length ? `Did you mean ${esc(sug.join(', '))}?` : what}</span></div>`;
          continue;
        }
        html += `<div class="problem"><span class="ln">Line ${l.line}</span><span class="typed">${esc(l.typed)}</span>
          <span class="dim">${what}</span>
          ${l.tooNew ? '' : sug.map(s => `<button type="button" class="btn sm fix" data-line="${l.line - 1}" data-typed="${esc(l.typed)}" data-fix="${esc(s)}">${esc(s)}</button>`).join('')}
          <button type="button" class="btn sm ghost" data-remove="${l.line - 1}" title="Delete this line">${icon('trash', 'sm')}<span class="sr-only">Delete line ${l.line}</span></button></div>`;
      }
      // 0.2.4 import audit: an explicit way to play without the cards the game cannot play (they stay in the list as
      // "# left out" comments, so nothing is lost and the deck can start)
      if (unknown.length && !view) html += `<div class="problem soft">${icon('info', 'sm')}<span>A deck with unrecognized lines cannot start. Fix them above, or play without ${unknown.length === 1 ? 'this card' : `these ${unknown.length} cards`}.</span>
          <button type="button" class="btn sm" data-leave-out="1">Play without ${unknown.length === 1 ? 'this card' : 'these cards'}</button></div>`;
      const canPick = ['commander', 'brawl', 'brawl100'].includes(format()) && r.commanderOptions && r.commanderOptions.length;
      const issues = Array.isArray(r.issues) ? r.issues : null;   // 2026-12-18 QA F1: every rule problem (server)
      for (const p of r.problems || []) {
        if (p.startsWith('unknown card')) continue;
        if (issues && p.startsWith('no commander') && issues.some(i => i.kind === 'commander')) continue;   // said in the list below
        // R15 screens-firstrun: the Commander box is right below; say so (a plain list has no commander line)
        const text = view && p.startsWith('no commander') ? 'No commander yet: pick one in the Deck Lab and save the deck.'
          : canPick && p.startsWith('no commander') ? 'No commander yet: pick it in the Commander box, or put it under a "Commander" line in the list.' : capFirst(p);
        html += `<div class="problem soft">${icon('warn', 'sm')}<span>${esc(text)}</span></div>`;
      }
      // QA R2-15: while names are unrecognized the card count is short because of them; the note would only confuse
      // R15 screens-firstrun: not when the list cannot start anyway ("the deck still plays" next to "No commander yet")
      // 2026-12-17: banned cards play only with House rules › Allow banned cards (Play setup), so say that instead of "still plays"
      const bannedOnly = (r.banned || []).length && /banned list/.test(String(r.legality || ''));
      if (issues && !r.lines.some(l => !l.ok)) {
        // Brawl / Oathbreaker: their one Forge answer is the format note below; Commander: each rule on its own line
        const shown = issues.filter(i => !(i.kind === 'legality' && r.formatNote));
        for (const i of shown) html += `<div class="problem soft issue" data-kind="${esc(i.kind)}">${icon('warn', 'sm')}<span>${esc(i.text)}</span></div>`;
        // what Start really does: no commander / banned cards (without the house rule) are refused, the rest plays as a casual game
        if ((format() === 'commander' || r.legalIn) && shown.some(i => !i.blocks)) html += `<div class="problem soft legal">${icon('info', 'sm')}<span>${shown.some(i => i.blocks) ? 'The other issues do' : 'These issues do'} not stop a game: Forge still plays the deck as a casual game.</span></div>`;
      } else if (r.legality && !r.lines.some(l => !l.ok) && r.ok) html += `<div class="problem soft legal">${icon('info', 'sm')}<span>${bannedOnly ? `Legality note: ${r.banned.length} banned card${r.banned.length === 1 ? '' : 's'} (${esc(r.banned.join(', '))}). The deck plays only with House rules › Allow banned cards.` : `Legality note (the deck still plays): ${esc(legalityText(r, format()))}`}</span><button type="button" class="m-note-btn" aria-expanded="false">Legality note</button></div>`;   // R30 screens: the button shows only in the folded list on a phone (mobile.css)
      // 0.2.4 import audit: cards Forge's AI never plays (AI:RemoveDeck:All) when it plays this list
      const skips = Array.isArray(r.aiSkips) ? r.aiSkips : [];
      if (skips.length && !r.lines.some(l => !l.ok)) html += `<div class="problem soft ai-skips">${icon('info', 'sm')}<span>When Forge's AI plays this deck (Deck Lab tests, an AI rival), it never casts ${skips.length === 1 ? 'this card' : `these ${skips.length} cards`}: ${esc(skips.join(', '))}. Strong AI (slower) may still use ${skips.length === 1 ? 'it' : 'them'}; your own games are not affected.</span></div>`;
      // R10 formats: Brawl / Oathbreaker say what the format asks and whether the list meets it
      if (r.formatNote && !r.lines.some(l => !l.ok)) html += `<div class="problem soft ${r.formatLegal ? 'good' : ''}">${icon(r.formatLegal ? 'check' : 'info', 'sm')}<span>${esc(r.formatNote)}</span></div>`;
      // R15 shell-polish: Oathbreaker boxes list the deck's own planeswalkers / signature spells (server: oathbreakers,
      // signatures with colour identity); a deck without a planeswalker says so plainly
      const obList = format() === 'oathbreaker' && Array.isArray(r.oathbreakers) ? r.oathbreakers : null;
      if (obList && !obList.length && !r.lines.some(l => !l.ok)) html += `<div class="problem soft">${icon('info', 'sm')}<span>This deck has no planeswalker: pick another deck or paste an Oathbreaker list.</span></div>`;
      if (view === 'notes') html = (html.match(/^(?:<div class="problem soft read-note">[\s\S]*?<\/div>)+/) || [''])[0];
      else if (view && html && !r.ok) html += '<div><button type="button" class="btn sm" data-openlab>Open in Deck Lab</button></div>';
      probEl.innerHTML = html;
      requestAnimationFrame(moreBelow);   // 2026-12-18 final QA (minor 4)
      // commander choice
      if (!view && ['commander', 'brawl', 'brawl100', 'oathbreaker'].includes(format()) && r.commanderOptions && r.commanderOptions.length && !(obList && !obList.length)) {   // R10 formats
        // 2026-12-18 QA F24: the boxes keep the player's own order (the server may list a pair the other way round, so
        // clearing Partner put the old partner back as the commander)
        const mine = (ed.commanders || []).filter(Boolean);
        const cur = mine.length && (r.commanders || []).length === mine.length && mine.every(c => r.commanders.includes(c)) ? mine : (r.commanders || []);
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

  // 2026-12-18 final QA (minor 4): a long issues list says there is more below (a fade, app.css .problems.more)
  function moreBelow() { probEl.classList.toggle('more', probEl.scrollHeight - probEl.scrollTop - probEl.clientHeight > 4); }
  probEl.addEventListener('scroll', moreBelow, { passive: true });

  // did-you-mean: fix the line in place and check again
  probEl.addEventListener('click', e => {
    const fix = e.target.closest('button.fix');
    const rm = e.target.closest('button[data-remove]');
    const leave = e.target.closest('button[data-leave-out]');
    if (!fix && !rm && !leave) return;
    const all = ta.value.split('\n');
    if (leave) {   // 0.2.4 import audit: every unrecognized line becomes a comment the server skips
      if (!ed.result || !ed.fresh()) return;
      for (const l of ed.result.lines) if (!l.ok && all[l.line - 1] != null && !/^\s*#/.test(all[l.line - 1])) all[l.line - 1] = '# left out (the game cannot play it): ' + all[l.line - 1].trim();
    } else if (fix) {
      const i = +fix.dataset.line;
      all[i] = all[i].includes(fix.dataset.typed) ? all[i].replace(fix.dataset.typed, fix.dataset.fix) : fix.dataset.fix;
    } else {
      all.splice(+rm.dataset.remove, 1);
    }
    ta.value = all.join('\n');
    clicked();
  });
  const pick = () => {
    ed.commanders = [cmdRow.querySelector('.cmd1').value, cmdRow.querySelector('.cmd2').value].filter(Boolean);
    clicked();
  };
  cmdRow.querySelector('.cmd1').addEventListener('change', pick);
  cmdRow.querySelector('.cmd2').addEventListener('change', pick);

  if (opts.touchRows) touchRows(root, ed, ta);   // R29 screens: card rows on a phone
  root.addEventListener('click', e => {   // R30 screens: "Legality note" (folded list, phone) opens the full note
    const b = e.target.closest('.m-note-btn');
    if (!b) return;
    const open = !b.parentElement.classList.contains('m-note-open');
    b.parentElement.classList.toggle('m-note-open', open);
    b.setAttribute('aria-expanded', String(open));
  });
  render();
  return ed;
}

// ------------------------------------------------------------------ R29 screens: a touch deck editor for phones
// The list as card rows (count, name, − / + / remove; a tap on the name shows the card), a search box with suggestions
// from the server's card names (GET /api/practice/cards, the sandbox's own list) and "Edit as text" for the plain
// textarea. Every change is made to the TEXT of the list (the textarea stays the one source of truth) and is announced
// with an "input" event, so the live check, the Deck Lab's draft and Save work exactly as when typing. Hidden on every
// layout but a phone (mobile.css .m-ed).
const HEADER = /^\s*(\/\/\s*)?(commander|commanders|oathbreakers?|signature\s+spells?|deck|main ?deck|mainboard|main|sideboard|side|companion|maybeboard|maybe|considering|tokens?)\s*:?\s*(\(\d+\))?\s*$/i;
const LINE = /^\s*(\d+)\s*[xX]?\s+(.+?)\s*$/;
// 0.3.3 (D-18): the importer's other headings: a second commander's, sections the game doesn't use (Attractions ...) and a
// .dck file's own, in brackets ("[Main]", "[Planes]"). They showed as cards, and an added card landed among the
// Attractions, outside the deck. A .dck file's head ("[metadata]", "Name=...") is no card either. bridge/test/web/
// deckeditor.check.mjs compares these lists with DeckImport.java's.
const MORE_HEAD = /^\s*(\/\/\s*)?(partners?|backgrounds?|oathbreakers?|signature\s+spells?|attractions?|stickers?|contraptions?)\s*:?\s*(\(\d+\))?\s*$/i;
const DCK_META = /^\[(metadata|general)\]$|^(name|title|comment|description|deck type|source url|tags|draftnotes|keycards|altcommanders|sleeveart|sleeveoffset|player|playertype|custom pool|aihints)\s*=/i;
const DCK_HEAD = /^\[(avatar|planes|schemes|conspiracy|dungeon)\]$/i;
/** One text line: {count, name} for a card line, {header} for a section heading, null for blanks, comments and a .dck file's head. */
function parseLine(s) {
  let t = String(s || '').trim();
  if (DCK_META.test(t)) return null;
  if (DCK_HEAD.test(t)) return { header: t.slice(1, -1) };
  const open = t.replace(/^(\/\/\s*)?\[([a-z ]+)\]/i, '$1$2');
  if (HEADER.test(open)) t = open;
  if (MORE_HEAD.test(open)) return { header: open.replace(/^\/\/\s*/, '').replace(/[:\s]*(\(\d+\))?\s*$/, '') };
  if (!t || /^(\/\/|#)/.test(t) && !HEADER.test(t)) return null;
  if (HEADER.test(t)) return { header: t.replace(/^\/\/\s*/, '').replace(/[:\s]*(\(\d+\))?\s*$/, '') };
  const m = LINE.exec(t);
  const raw = m ? m[2] : t;
  const name = raw.replace(/\s*\*[A-Z]+\*\s*/g, ' ').replace(/\s+\([A-Za-z0-9]{2,6}\)\s*[\w-]*\s*$/, '').replace(/\s+\[[^\]]*\]\s*$/, '').replace(/\s+#.*$/, '').trim();
  return { count: m ? Math.max(0, parseInt(m[1], 10)) : 1, name, hasCount: !!m };
}
/**
 * 2026-12-18 owner, final QA (A): write the commanders picked in the Commander box into the list itself, so a saved file
 * and Play this deck keep them, whatever shape the list has. The list is read the way DeckImport.java reads it: a
 * "Commander" section, *CMDR* / Archidekt [Commander{top}] / Deckstats "# !Commander" marks, or (nothing marked) an
 * MTGO-style 1-2 card sideboard or headerless last / first block. When those already name exactly the picks, the text
 * comes back byte-identical. Otherwise the old commanders go back to the deck (marks removed; lines in the Commander
 * section or the sideboard move to the main deck) and each pick is marked the list's own way (moved into its Commander
 * section, or given the mark the list already uses, *CMDR* by default). Every other line, comment and count stays. A
 * companion is never touched: a pick found only in the companion or maybeboard leaves the text as it is.
 */
export function markCommanders(text, names, serverLines = null) {
  const same = (a, b) => a === b || a.split(/\s+\/\/?\s+/)[0] === b || b.split(/\s+\/\/?\s+/)[0] === a;
  const want = [];
  for (const n of names || []) { const w = String(n || '').trim().toLowerCase(); if (w && !want.some(x => same(x, w))) want.push(w); }
  if (!want.length) return text;
  const lines = String(text || '').split('\n');
  const eol = lines.some(l => /\r$/.test(l)) ? '\r' : '';
  const bare = lines.map(l => l.replace(/\r$/, ''));
  const ents = scanList(bare);
  // 0.3.3 (deck audit): with the server's check of this very text, each line's name is the card the server resolved
  // (a curly apostrophe, a missing accent, an "x1" prefix or an alternate name matched no pick, and Save said "Saved"
  // without the commander), and a sideboard counts as the commander(s) only where the server put it there
  const byLine = new Map();
  if (Array.isArray(serverLines)) for (const l of serverLines) if (l && l.line != null) byLine.set(+l.line, l);
  if (byLine.size) for (const e of ents) {
    const sl = byLine.get(e.i + 1);
    if (sl && sl.name) e.name = String(sl.name).toLowerCase();
    e.serverSec = sl && sl.section ? String(sl.section) : null;
  }
  const isPick = n => want.some(w => same(w, n));
  let cur = ents.filter(e => e.sec === 'commander' || e.mark);
  const explicit = cur.length > 0;
  if (!explicit) cur = implicitCommanders(ents, byLine.size > 0);
  if (cur.length === want.length && cur.every(e => isPick(e.name)) && want.every(w => cur.some(e => same(w, e.name)))) return text;
  const cmdHead = bare.findIndex(l => /^(commanders?|oathbreakers?)$/.test(headerOf(l) || ''));
  const style = (explicit && (cur.find(e => e.mark) || {}).mark) || 'cmdr';
  const out = bare.slice(), drop = new Set(), before = new Map(), after = new Map(), toMain = [], toCmd = [];
  const add = (m, i, l) => { if (!m.has(i)) m.set(i, []); m.get(i).push(l); };
  // the commanders now: a marked one that is still picked stays; the others go back into the main deck (a headerless
  // block needs nothing: it is part of the deck as soon as a pick is marked)
  const kept = [];
  for (const e of cur) {
    if (explicit && isPick(e.name) && !kept.some(k => same(k.name, e.name))) { kept.push(e); continue; }
    if (e.loose || (!explicit && isPick(e.name))) continue;
    const l = unmarkCommander(e.sb ? bare[e.i].replace(/^(\s*)SB:\s*/i, '$1') : bare[e.i]);
    if (e.sec === 'main' || (e.sb && e.home === 'main')) out[e.i] = l;   // (an MTGO "SB:" line just loses its prefix)
    else { drop.add(e.i); toMain.push(l.trim()); }
  }
  // each pick that is not a commander yet: its line in the deck (else the sideboard), never a companion or maybeboard
  const taken = new Set(kept.map(e => e.i));
  for (const w of want) {
    if (kept.some(e => same(w, e.name))) continue;
    const pool = ents.filter(e => !taken.has(e.i) && !drop.has(e.i) && !e.companion && !e.mark && (e.sec === 'main' || e.sec === 'side') && same(w, e.name));
    const e = pool.find(x => x.sec === 'main') || pool[0];
    if (!e) return text;   // not in the list (or only as a companion): leave it as it is
    taken.add(e.i);
    const line = out[e.i];
    const cnt = (l, k) => { const m = /^(\s*SB:\s*)(.*)$/i.exec(l); return m ? m[1] + setCount(m[2], k) : !LINE.test(l) && /\s+\(?[xX]\s?\d{1,3}\)?\s*$/.test(l) ? l.replace(/(\(?[xX]\s?)\d{1,3}(\)?\s*)$/, `$1${k}$2`) : setCount(l, k); };
    if (cmdHead >= 0) {   // the list has a Commander section: the pick moves into it (one copy)
      if (e.count > 1) out[e.i] = cnt(line, e.count - 1); else drop.add(e.i);
      toCmd.push(cnt(line.replace(/^(\s*)SB:\s*/i, '$1'), 1).trim());
    } else if (e.count > 1) {
      out[e.i] = cnt(line, e.count - 1);
      add(after, e.i, markCommander(cnt(line, 1), style));
    } else out[e.i] = markCommander(line, style);
  }
  if (toCmd.length) after.set(cmdHead, [...toCmd, ...(after.get(cmdHead) || [])]);
  if (toMain.length) {
    const first = ents.find(e => e.sec === 'main' && !drop.has(e.i));
    if (first) toMain.forEach(l => add(before, first.i, l));   // at the top of the main deck
    else {
      let end = out.length;
      while (end > 1 && !out[end - 1].trim()) end--;
      ['', 'Deck', ...toMain].forEach(l => add(after, end - 1, l));
    }
  }
  const res = [];
  out.forEach((l, i) => { (before.get(i) || []).forEach(x => res.push(x)); if (!drop.has(i)) res.push(l); (after.get(i) || []).forEach(x => res.push(x)); });
  return res.join(eol + '\n');
}

/**
 * 0.3.3 (player reports): a list with its picked commanders written into it, for every way out of a screen (Save, Play,
 * Share, Recent decks): {text, kept}. The server resolves the names first (a curly apostrophe, a missing accent), then
 * reads the result back; kept = false means the list still does not name the picks, so the caller has to say so.
 */
export async function textWithCommanders(text, names, format = 'commander', lines = null) {
  const picks = [];
  for (const n of names || []) if (n && !picks.some(p => sameCard(p, n))) picks.push(n);
  if (!picks.length) return { text, kept: true };
  try { if (!lines) lines = (await api.check(text, format, picks)).lines; } catch { /* no server: match the names as typed */ }
  const marked = markCommanders(text, picks, lines);
  let kept = marked !== text;
  try {
    const got = (await api.check(marked, format, [])).commanders || [];
    kept = got.length === picks.length && picks.every(p => got.some(g => sameCard(g, p)));
  } catch { /* no server: trust the marks */ }
  return { text: marked, kept };
}
const sameCard = (a, b) => { const [x, y] = [a, b].map(s => String(s).trim().toLowerCase()); return x === y || x.split(/\s+\/\/?\s+/)[0] === y || y.split(/\s+\/\/?\s+/)[0] === x; };
/** What to say when a pick could not be written into the list. */
export const pickLost = names => `The list does not name ${(names || []).filter(Boolean).join(' and ')} as commander. Put it under a "Commander" line in the list, then save again.`;

// The importer's own reading of a list (DeckImport.parse): its patterns, in the same order.
// 0.3.3: an Oathbreaker list's own headings ("Oathbreaker", "Signature Spell") are its Commander section
// 0.2.4 import audit: kept in step with DeckImport.HEADER (Main Deck, Partner / Background, Unfinity sections)
const IMP_HEADER = /^(?:\/\/\s*)?\[?(commanders?|oathbreakers?|signature\s+spells?|companion|deck|main|mainboard|maindeck|main\s+deck|sideboard|side|maybeboard|maybe|considering|tokens?|partners?|backgrounds?|attractions?|stickers?|contraptions?)\]?\s*:?\s*(?:\(\d+\))?$/i;   // 0.3.3: "[Commander]" too (DeckImport)
const IMP_CATEGORY = /^(?:\/\/\s*)?(creatures?|lands?|instants?|sorcery|sorceries|artifacts?|enchantments?|planeswalkers?|battles?|spells?|other|nonland|non-land)\s*:?\s*(?:\(\d+\))?$/i;
const IMP_GROUP = /^([A-Za-z][A-Za-z0-9 &/,'+-]{0,40}?)\s*\((\d{1,3})\)$/;
const IMP_COUNT = /^(?:[xX]\s?)?(\d+)\s*[xX]?\s+(.+)$/;
const IMP_BULLET = /^[-*•·▪●–]\s+/;
const IMP_DIVIDER = /^[-=_*~—─]{2,}$/;
const IMP_URL = /^(?:https?:\/\/|www\.)\S*$/i;
const impClean = raw => String(raw).replace(/[﻿​-‍⁠]/g, '').replace(/[  -   　]/g, ' ').trim().replace(IMP_BULLET, '').trim();
function headerOf(raw) { const m = IMP_HEADER.exec(impClean(raw)); return m ? m[1].toLowerCase() : null; }
function cmdMark(s) { return /\*CMDR\*/.test(s) ? 'cmdr' : /\[(?:[^\]]*,)?\s*[Cc]ommanders?(?:\{[^}]*\})*\s*(?:,[^\]]*)?\]/.test(s) ? 'tag' : /\s#\s*!\s*[Cc]ommander/.test(s) ? 'ds' : null; }

/** Card lines as DeckImport reads them: {i, name (lower case), count, sec: commander|main|side, home (its section), sb, mark, companion, loose, block}. */
function scanList(lines) {
  const out = [];
  let sawHeader = false, sec = 'main', companion = false, block = 0, blockHasCards = false, cmdCards = false;
  // as DeckImport: "Signature Spells" is also a card, so in a list without counts the bare name is that card
  const clean = lines.map(impClean), counts = clean.filter(l => IMP_COUNT.test(l)).length > clean.filter(l => IMP_GROUP.test(l)).length;
  lines.forEach((raw, i) => {
    let line = clean[i];
    if (!line) {
      if (!sawHeader && blockHasCards) { block++; blockHasCards = false; }
      else if (sec === 'commander' && cmdCards) sec = 'main';
      return;
    }
    let category = IMP_CATEGORY.test(line);
    if (line.startsWith('#') || (line.startsWith('//') && !IMP_HEADER.test(line) && !category)) {
      if (line.startsWith('//') && sec === 'commander' && cmdCards) sec = 'main';   // 0.3.3: "// Ramp" ends the Commander section (as DeckImport)
      return;
    }
    if (/^name /i.test(line) || /^about$/i.test(line)) return;
    if (IMP_DIVIDER.test(line) || IMP_URL.test(line) || line.startsWith('<')) return;   // (an MTGO .dek XML line is left alone)
    if (!category) category = IMP_GROUP.test(line) && !IMP_HEADER.test(line);
    if (category) { sawHeader = true; if (sec === 'commander') sec = 'main'; return; }
    const h = counts || !/^signature spells$/i.test(line) ? IMP_HEADER.exec(line) : null;
    if (h) {
      sawHeader = true;
      const w = h[1].toLowerCase();
      companion = w.startsWith('companion');
      sec = /^(commander|partner|background|oathbreaker|signature)/.test(w) ? 'commander' : w.startsWith('side') || companion ? 'side' : /^(maybe|consider|token|attraction|sticker|contraption)/.test(w) ? null : 'main';
      return;
    }
    if (sec == null) return;
    let sb = false;
    if (/^SB:/i.test(line)) { sb = true; line = line.slice(3).trim(); if (!line) return; }
    if (line.includes('{noDeck}')) return;
    let count = 1, rest = line;
    const c = IMP_COUNT.exec(line);   // 0.3.3: "x1 Omnath" too (DeckImport reads it)
    if (c) { if (c[1].length > 3) return; count = +c[1]; rest = c[2]; }
    else { const t = /^(.+?)\s+\(?[xX]\s?(\d{1,3})\)?$/.exec(line); if (t) { count = +t[2]; rest = t[1]; } }
    if (rest.indexOf('\t') > 0) { const cols = rest.split(/\t+/); rest = cols[0].trim() + (cols.length > 1 && /^[A-Za-z0-9]{2,6}$/.test(cols[1].trim()) ? ' (' + cols[1].trim() + ')' : ''); }
    const mark = cmdMark(rest);
    let name = rest.replace(/\*[A-Za-z][A-Za-z-]*\*/g, '').replace(/\^[^^]*\^/g, '').replace(/<[^>]*>/g, '').replace(/\s+#.*$/, '').trim();
    name = name.replace(/\s*\[[^\]]*[a-z ][^\]]*\]\s*$/, '').trim();
    const lead = /^\[([A-Za-z0-9]{2,6})(?:[#:][^\]]*)?\]\s+(.+)$/.exec(name);   // 0.3.3: "[M21] Cultivate" (DeckImport LEAD_SET)
    if (lead) name = lead[2].trim();
    const s = lead ? null : /^(.*?)\s*[(\[]([A-Za-z0-9]{2,6})[)\]]\s*(\S+)?$/.exec(name);
    if (s) name = s[1].trim();
    if (!name) return;
    const target = sb ? 'side' : sec;
    const loose = !sawHeader && target === 'main' && !mark;
    if (mark || target === 'commander') cmdCards = true;
    out.push({ i, name: name.toLowerCase(), count, sec: target, home: sec, sb, mark, companion: !sb && companion && sec === 'side', loose, block });
    if (loose) blockHasCards = true;
  });
  return out;
}

/** The commander(s) DeckImport takes from a list that marks none: a headerless last / first block of 1-2 single cards, else a 1-2 card sideboard (not a companion). */
function implicitCommanders(ents, server = false) {
  const loose = ents.filter(e => e.loose);
  const one = es => es.length >= 1 && es.length <= 2 && es.every(e => e.count === 1);
  if (loose.length) {
    const last = Math.max(...loose.map(e => e.block));
    const blk = b => loose.filter(e => e.block === b);
    if (last > 0 && one(blk(last))) return blk(last);
    if ((last > 0 || ents.some(e => e.sec === 'main' && !e.loose)) && one(blk(0))) return blk(0);
  }
  const side = ents.filter(e => e.sec === 'side' && !e.companion && (!server || e.serverSec === 'commander'));   // 0.3.3: see markCommanders
  const n = side.reduce((t, e) => t + e.count, 0);
  return n >= 1 && n <= 2 ? side : [];
}

/** A card line marked as a commander the list's own way: *CMDR*, Archidekt [Commander{top},...], Deckstats "# !Commander". */
function markCommander(line, style) {
  const l = line.replace(/\s+$/, '');
  if (style === 'ds') return l + ' # !Commander';
  if (style === 'tag') {
    const m = /\[([^\]]*[a-z ][^\]]*)\]$/.exec(l);
    return m ? l.slice(0, m.index) + `[Commander{top},${m[1]}]` : l + ' [Commander{top}]';
  }
  return l + ' *CMDR*';
}

/** The same line without any commander mark (other Archidekt categories and comments stay). */
function unmarkCommander(line) {
  return line.replace(/\s*\*CMDR\*/g, '')
    .replace(/\s*#\s*!\s*[Cc]ommander\b/g, '')
    .replace(/\s*\[([^\]]*[Cc]ommander[^\]]*)\]/g, (all, inner) => {
      const rest = inner.split(',').map(s => s.trim()).filter(s => s && !/commander/i.test(s));
      return rest.length ? ` [${rest.join(',')}]` : '';
    })
    .replace(/\s+$/, '');
}

function setCount(line, n) {
  const m = LINE.exec(line);
  return m ? line.replace(/^(\s*)\d+/, `$1${n}`) : `${n} ${line.trim()}`;
}

function touchRows(root, ed, ta) {
  root.classList.add('has-m-ed');
  const box = document.createElement('div');
  box.className = 'm-ed';
  box.innerHTML = `<div class="m-ed-bar"><div class="search m-ed-search">${icon('search', 'sm')}<input type="search" placeholder="Add a card…" aria-label="Add a card by name" autocomplete="off" spellcheck="false" enterkeyhint="done"></div>
      <button type="button" class="btn sm m-ed-mode" aria-pressed="false">Edit as text</button></div>
    <div class="m-ed-sug" role="listbox" aria-label="Card suggestions" hidden></div>
    <div class="m-ed-rows" aria-live="off"></div>`;
  ta.before(box);
  const q = box.querySelector('input'), sug = box.querySelector('.m-ed-sug'), rows = box.querySelector('.m-ed-rows'), mode = box.querySelector('.m-ed-mode');
  const setMode = text => {
    root.classList.toggle('m-text', text);
    mode.textContent = text ? 'Card rows' : 'Edit as text';
    mode.setAttribute('aria-pressed', String(text));
    if (!text) draw();
  };
  // an empty list starts as the paste box (pasting a whole export is the usual first step); a list opens as card rows
  let chosen = false;
  setMode(!ta.value.trim());
  const setText = ed.setText;
  ed.setText = (t, c) => { setText(t, c); if (!chosen) setMode(!ta.value.trim()); };
  mode.onclick = () => { chosen = true; setMode(!root.classList.contains('m-text')); };

  const commit = text => {
    ta.value = text;
    ta.dispatchEvent(new Event('input', { bubbles: true }));
    draw();
  };
  // R30 screens (M3): Undo of a removal puts back ONLY the removed line, at its place (after the line that preceded it,
  // if that line is still there), and keeps every edit made since. If the card was added again meanwhile, its count
  // goes up instead of a second line.
  function undoRemove(line, at, prevLine) {
    const lines = ta.value.split('\n');
    const p = parseLine(line);
    const same = p && !p.header ? lines.findIndex(s => { const q = parseLine(s); return q && !q.header && q.name.toLowerCase() === p.name.toLowerCase(); }) : -1;
    if (same >= 0) lines[same] = setCount(lines[same], parseLine(lines[same]).count + p.count);
    else {
      let pos = Math.min(at, lines.length);
      if (prevLine != null) {
        const near = lines.reduce((best, s, k) => s === prevLine && (best < 0 || Math.abs(k + 1 - at) < Math.abs(best - at)) ? k + 1 : best, -1);
        if (near >= 0) pos = near;
      }
      lines.splice(pos, 0, line);
    }
    commit(lines.join('\n'));
  }
  function draw() {
    if (root.classList.contains('m-text')) return;
    const lines = ta.value.split('\n');
    const r = ed.fresh() ? ed.result : null;
    const byLine = new Map();
    if (r) for (const l of r.lines || []) byLine.set(l.line - 1, l);
    let html = '', total = 0;
    lines.forEach((s, i) => {
      const p = parseLine(s);
      if (!p) return;
      if (p.header) { html += `<div class="m-ed-h">${esc(capFirst(p.header))}</div>`; return; }
      const chk = byLine.get(i);
      const name = chk && chk.ok && chk.name ? chk.name : p.name;
      const bad = chk && !chk.ok;
      total += p.count;
      html += `<div class="m-ed-row${bad ? ' bad' : ''}" data-i="${i}">
        <span class="m-ed-n">${p.count}</span>
        <span class="m-ed-name">${bad ? `${icon('warn', 'sm')} ${esc(name)}` : `<span class="card-name" data-card="${esc(name)}">${esc(name)}</span>`}</span>
        <button type="button" class="m-ed-b" data-act="dec" aria-label="One less ${esc(name)}" ${p.count <= 1 ? 'disabled' : ''}>−</button>
        <button type="button" class="m-ed-b" data-act="inc" aria-label="One more ${esc(name)}">+</button>
        <button type="button" class="m-ed-b rm" data-act="rm" aria-label="Remove ${esc(name)}">${icon('trash', 'sm')}</button></div>`;
    });
    rows.innerHTML = html || `<p class="small dim m-ed-empty">No cards yet. Search above to add cards, or use <b>Edit as text</b> to paste a whole list.</p>`;
  }
  rows.addEventListener('click', e => {
    const b = e.target.closest('button[data-act]');
    if (!b) return;
    const i = +b.closest('.m-ed-row').dataset.i;
    const lines = ta.value.split('\n');
    const p = parseLine(lines[i]);
    if (!p || p.header) return;
    if (b.dataset.act === 'inc') lines[i] = setCount(lines[i], p.count + 1);
    else if (b.dataset.act === 'dec' && p.count > 1) lines[i] = setCount(lines[i], p.count - 1);
    else if (b.dataset.act === 'rm') {
      const [line] = lines.splice(i, 1), prevLine = i > 0 ? lines[i - 1] : null;
      commit(lines.join('\n'));
      toast(`Removed ${p.name}`, '', 5000, { label: 'Undo', run: () => undoRemove(line, i, prevLine) });
      return;
    }
    else return;
    commit(lines.join('\n'));
  });

  // search: names from the server (prefix first), one tap adds the card (or one more of it)
  let seq = 0, timer = 0, items = [];
  const close = () => { sug.hidden = true; sug.innerHTML = ''; items = []; };
  const paintSug = note => {
    sug.innerHTML = note ? `<div class="small dim m-ed-note">${esc(note)}</div>`
      : items.map((n, k) => `<button type="button" class="m-ed-s" role="option" data-k="${k}">${icon('plus', 'sm')} ${esc(n)}</button>`).join('');
    sug.hidden = !note && !items.length;
  };
  q.addEventListener('input', () => {
    clearTimeout(timer);
    const t = q.value.trim();
    if (t.length < 2) { close(); return; }
    timer = setTimeout(async () => {
      const my = ++seq;
      try {
        const r = await get(`/api/practice/cards?q=${encodeURIComponent(t)}&limit=8`);
        if (my !== seq || !q.isConnected) return;
        items = (r && r.ok && Array.isArray(r.names)) ? r.names : [];
        paintSug(r && r.ok === false ? (r.error || 'Card search is not ready yet.') : items.length ? '' : `No card name matches “${t}”.`);
      } catch (e) { if (my === seq) { items = []; paintSug(e.message); } }
    }, 160);
  });
  q.addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); if (items[0]) add(items[0]); } else if (e.key === 'Escape') close(); });
  sug.addEventListener('click', e => { const b = e.target.closest('[data-k]'); if (b) add(items[+b.dataset.k]); });
  function add(name) {
    const lines = ta.value.split('\n');
    const at = lines.findIndex(s => { const p = parseLine(s); return p && !p.header && p.name.toLowerCase() === name.toLowerCase(); });
    if (at >= 0) lines[at] = setCount(lines[at], parseLine(lines[at]).count + 1);
    else {
      // before a Sideboard / Maybeboard / Companion / Attractions ... heading, else at the end of the list
      const side = lines.findIndex(s => { const p = parseLine(s); return p && p.header && /^(side|companion|maybe|consider|token|attraction|sticker|contraption|avatar|planes|schemes|conspiracy|dungeon)/i.test(p.header); });
      let end = side >= 0 ? side : lines.length;
      while (end > 0 && !lines[end - 1].trim()) end--;
      lines.splice(end, 0, `1 ${name}`);
    }
    q.value = '';
    close();
    commit(lines.join('\n'));
    toast(at >= 0 ? `One more ${name}` : `Added ${name}`, 'good', 2200);
    q.focus({ preventScroll: true });
  }
  // the check result came back: names resolved, unknown lines marked
  const statusEl = root.querySelector('.status');
  new MutationObserver(() => draw()).observe(statusEl, { childList: true });
  ta.addEventListener('input', () => { if (!root.classList.contains('m-text')) draw(); });
}

/** R15 screens-firstrun: cards in the deck itself (commanders + main deck), without sideboard / companion cards. */
export function deckCount(r) {
  return typeof r.mainCards === 'number' ? r.mainCards + (r.commanders || []).length : r.cards;
}

/**
 * R15 screens-firstrun: Forge counts a Commander deck without its commanders ("should have at least 99 cards") while the
 * count chip shows all 100, so a 99-card list read "99 cards ... should have at least 99 cards". Say it in whole-deck terms.
 */
function legalityText(r, fmt) {
  const m = /^should have (at least|no more than) \d+ cards$/.exec(String(r.legality || '').trim());
  // R31 screens: Forge's "more than 1 copies" reads "more than 1 copy" on a phone
  if (!m || fmt !== 'commander') return document.documentElement.classList.contains('phone') ? String(r.legality || '').replace(/\b1 copies\b/, '1 copy').replace(/ of the card /, ' of ') : r.legality;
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

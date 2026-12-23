// Proliferate: "Paste a new list" on a saved deck (fb-0045): the list changed on another site is pasted, the window shows what
// changes, and Update deck keeps the old version as a dated copy. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api, post } from './api.js';
import { esc, icon, dialog, confirmDialog, toast, deckTitle, errorNotice } from './ui.js';
import { makeDeckEditor, textWithCommanders, pickLost } from './deckeditor.js';
import { deckReplaced } from './decksave.js';

const LINK = /^(?:https?:\/\/|www\.)\S*$|^[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|net|org|gg|io|app)\/\S*$/i;
/** Only a deck link was pasted, no list. */
export const onlyLink = text => { const l = String(text || '').split('\n').map(s => s.trim()).filter(Boolean); return l.length > 0 && l.every(s => LINK.test(s)); };
export const LINK_HELP = "That is a link, not a list. Proliferate can't open deck links: on that site, copy or export the deck as text, then paste the text here.";

const CSS = `
html:not(.phone) .pl-dlg .editor textarea { max-height: calc(19vh / var(--a11y-zoom, 1)); }
html:not(.phone) .pl-dlg .m-foot { position: sticky; bottom: 0; background: #10172b; border-top: 1px solid var(--line); padding-top: 12px; padding-bottom: 14px; }
html:not(.phone) .pl-dlg .cmd-pick:not([hidden]) { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; }
html:not(.phone) .pl-dlg .cmd-pick label { display: flex; align-items: center; gap: 8px; }
html.phone dialog.modal.m-full.pl-dlg textarea { height: calc(22vh / var(--a11y-zoom, 1)); }
/* typing on a phone: only the box, as in the import window (mobile.css) */
html.phone.m-kbd dialog.modal.m-full.pl-dlg:has(textarea:focus) .m-content > .pl-ed { display: flex !important; flex-direction: column; flex: 1 1 auto; min-height: 0; }
html.phone.m-kbd dialog.modal.m-full.pl-dlg:has(textarea:focus) .pl-ed > textarea { flex: 1 1 auto; height: auto; min-height: 60px; }
html.phone.m-kbd dialog.modal.m-full.pl-dlg:has(textarea:focus) .pl-ed > :not(textarea) { display: none; }
.pl-dlg .cmd-pick select { min-width: 0; flex: 1; }
.pl-dlg .editor .problems { max-height: 130px; }
.pl-diff { margin-top: 14px; padding-top: 12px; border-top: 1px solid var(--line); }
.pl-diff:empty { display: none; }
.pl-cols { display: grid; grid-template-columns: 1fr 1fr; gap: 8px 22px; }
.pl-cols h4 { margin: 0 0 4px; font-size: 14px; }
.pl-cols ul { list-style: none; margin: 0; padding: 0; max-height: 132px; overflow-y: auto; font-size: 14px; line-height: 1.55; }
.pl-in { color: var(--good); } .pl-out { color: var(--bad); }
.pl-diff p { margin: 0 0 8px; }
.pl-diff p b { color: var(--ink); }
html.phone .pl-cols ul { max-height: none; }`;

const count = list => list.reduce((n, c) => n + c.count, 0);
const cards = n => `${n} card${n === 1 ? '' : 's'}`;
const column = (list, kind, word) => `<div><h4 class="${list.length ? kind : 'dim'}">${list.length ? cards(count(list)) : 'No cards'} ${word}</h4><ul>${list.map(c => `<li>${c.count} ${esc(c.name)}${c.side ? ' <span class="dim">(sideboard)</span>' : ''}</li>`).join('')}</ul></div>`;

function diffHtml(c, keptCommander) {
  const was = c.commandersBefore.join(' + '), now = c.commandersAfter.join(' + ');
  let html = '';
  if (keptCommander) html += `<p>The new list doesn't say who the commander is, so <b>${esc(now)}</b> stays.</p>`;
  else if (now && [...c.commandersBefore].sort().join('|') !== [...c.commandersAfter].sort().join('|'))
    html += `<div class="problem soft" style="margin-bottom:8px">${icon('crown', 'sm')}<span>${was ? `The commander changes from <b>${esc(was)}</b> to <b>${esc(now)}</b>.` : `The commander is <b>${esc(now)}</b>.`}</span></div>`;
  if (!c.added.length && !c.removed.length) return html + '<p>Same cards as the saved deck.</p>';
  return html + `<p>${c.before === c.after ? `The deck stays at ${cards(c.after)}.` : `The deck goes from ${c.before} to ${cards(c.after)}.`}</p><div class="pl-cols">${column(c.added, 'pl-in', 'added')}${column(c.removed, 'pl-out', 'removed')}</div>`;
}

/** Ask for the new list of a saved deck and save it. Returns the new text, or null when nothing was changed. pre, why: the window again after a list that was not saved. */
export async function pasteNewList(file, pre = '', why = '') {
  const name = deckTitle(file);
  let old;
  try { old = await post('/api/deck/compare', { file, text: '' }); } catch (e) { old = { error: e.message }; }
  if (!old || !old.ok) { toast((old && old.error) || 'Could not read that deck.', 'bad', 9000); return null; }
  let ed, format = old.format, keptFor = null, shown = null;
  const r = await dialog({
    title: `Paste a new list for “${name}”`,
    wide: true,
    body: `<style>${CSS}</style>${why ? errorNotice(why) : ''}<p>Copy the whole list as text on the site where you changed it and paste it here. Nothing is saved until you press Update deck.</p>
      <div class="pl-ed"></div><div class="pl-diff" aria-live="polite"></div>
      <p class="small dim" style="margin:12px 0 0">The version you have now is kept as “${esc(deckTitle(old.copy))}”.</p>`,
    buttons: [{ label: 'Cancel', value: null }, { label: 'Update deck', value: true, kind: 'primary' }],
    onOpen: d => {
      d.classList.add('pl-dlg');
      const ok = d.querySelector('[data-primary]'), out = d.querySelector('.pl-diff');
      ok.disabled = true;
      let seq = 0;
      const onResult = async e => {
        const my = ++seq, text = e.text();
        ok.disabled = true;
        if (!e.fresh() || !text.trim() || onlyLink(text)) { out.innerHTML = ''; return; }
        // a list that marks no commander (a plain copy from most sites): the deck's own stays when it is in there
        const mine = old.commandersBefore;
        if (format === 'commander' && !e.result.commanders.length && keptFor !== text && mine.length && mine.every(c => (e.result.commanderOptions || []).includes(c))) {
          keptFor = text;
          e.commanders = [...mine];
          e.check();
          return;
        }
        const kept = keptFor === text && e.commanders.join('|') === mine.join('|');
        let c;
        try { c = await post('/api/deck/compare', { file, text, format, commanders: e.commanders }); } catch (x) { c = { error: x.message }; }
        if (my !== seq) return;
        if (!c || !c.ok) { out.innerHTML = `<p>${esc((c && c.error) || 'Could not compare the lists.')}</p>`; return; }
        shown = c;
        out.innerHTML = (e.ok() ? '' : `<p><b>The saved deck can't be updated with this list yet: fix what is marked above first.</b></p>`) + diffHtml(c, kept);
        ok.disabled = !e.ok();
      };
      ed = makeDeckEditor(d.querySelector('.pl-ed'), { format: () => format, rows: 9, label: 'New deck list', onResult: e => ed && onResult(e) });
      if (pre) { ed.setText(pre); ed.check(); }
      if (!document.documentElement.classList.contains('touch')) ed.focus();
      const askDiscard = async e => {
        if (!ed.text().trim()) return;
        e.preventDefault();
        if (await confirmDialog('Discard the pasted list?', `“${name}” stays as it is.`, 'Discard', 'danger')) d.close();
      };
      d.addEventListener('cancel', askDiscard);
      d.querySelector('.m-foot button[value="0"]').addEventListener('click', askDiscard);
    },
  });
  if (!r || !r.value) return null;
  const typed = ed.text(), picks = ed.commanders;
  const c = await textWithCommanders(typed, picks, format);
  if (!c.kept) return pasteNewList(file, typed, pickLost(picks));
  let a;
  try { a = await post('/api/deck/update', { file, text: c.text, format }); } catch (e) { a = { error: e.message }; }
  if (!a || !a.ok) return pasteNewList(file, typed, (a && a.error) || 'The deck was not changed.');
  let text = c.text;
  try { const f = await api.deckFile(file); if (f && !f.error) text = f.text; } catch { /* as pasted */ }   // a .dck reads back in its own way
  deckReplaced(file, text);
  toast(`Updated “${name}”: ${count(shown.added)} added, ${count(shown.removed)} removed. The old version is “${deckTitle(a.copy)}”.`, 'good', 9000);
  return text;
}

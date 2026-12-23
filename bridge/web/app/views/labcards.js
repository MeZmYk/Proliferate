// fb-0136 ("a view where you can see the cards of the chosen deck, like in a grid / gallery / stacks"): the Lab's "Cards"
// tab. The deck as card pictures, by type, cheapest first. Grid shows whole cards; Stacks lays each type in one column
// with only the names showing. Hovering (or a tap on a phone) shows a card big, as everywhere else in the Lab.
import { h, esc, icon } from '../common/ui.js';
import { typeLine } from '../common/cards.js';
import { groupCards } from '../common/cardgroups.js';
import { cardImage } from '../common/images.js';

const KEY = 'stackwise.labCards';
/** Draws the tab. opts: editor, find(name), loading() (card details are on their way). Returns the clean-up. */
export function renderCards(body, { editor, find, loading }) {
  const r = editor.result;
  if (!editor.text().trim()) {
    body.innerHTML = `<div class="empty">${icon('decks', 'lg')}<h3>No cards yet</h3><p>Paste a list into Deck list, or open a deck from the <a href="#/decks">Deck Library</a>.</p></div>`;
    return null;
  }
  if (!r || loading()) {
    body.innerHTML = !r && editor.error ? `<div class="notice bad">${icon('warn')}<div>${esc(editor.error.message)}</div></div>`
      : '<div class="row"><span class="spinner"></span><span class="dim">Laying out the cards…</span></div>';
    return null;
  }
  const groups = groupCards(r.lines, r.commanders, find);
  let look = 'grid';
  try { if (localStorage.getItem(KEY) === 'stacks') look = 'stacks'; } catch { /* private mode */ }
  body.innerHTML = `<div class="lc-bar"><div class="seg" role="group" aria-label="How to lay out the cards">
      <button type="button" data-look="grid">Grid</button><button type="button" data-look="stacks">Stacks</button></div></div><div class="lc"></div>`;
  const box = body.querySelector('.lc');
  // a hundred pictures: each one is asked for only when it comes near the screen
  const near = new IntersectionObserver(all => all.forEach(e => {
    if (!e.isIntersecting) return;
    near.unobserve(e.target);
    const c = e.target.cardShown;
    const pic = cardImage({ name: c.name, set: c.card?.set, art: c.card?.art, typeLine: c.card ? typeLine(c.card) : '' });
    pic.dataset.tapPreview = '';
    pic.tabIndex = 0;   // the keyboard shows a card big too
    if (c.card?.set) { pic.dataset.set = c.card.set; if (c.card.art) pic.dataset.art = c.card.art; }
    e.target.prepend(pic);
  }), { rootMargin: '400px' });
  for (const g of groups) {
    const sec = h(`<section class="lc-group"><h4>${esc(g.title)} <span class="dim">${g.count}</span></h4><div class="lc-cards"></div></section>`);
    for (const c of g.cards) {
      const cell = h(`<div class="lc-card">${c.count > 1 ? `<b class="lc-n" aria-label="${c.count} copies">×${c.count}</b>` : ''}</div>`);
      cell.cardShown = c;
      sec.lastElementChild.append(cell);
      near.observe(cell);
    }
    box.append(sec);
  }
  const lay = () => {
    box.classList.toggle('stacks', look === 'stacks');
    body.querySelectorAll('[data-look]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.look === look)));
  };
  body.querySelectorAll('[data-look]').forEach(b => { b.onclick = () => { look = b.dataset.look; try { localStorage.setItem(KEY, look); } catch { /* private mode */ } lay(); }; });
  lay();
  return () => near.disconnect();
}

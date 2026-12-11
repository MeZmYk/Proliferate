// Proliferate: searchable pick list (decks, precons). GPL-3.0-or-later.
import { esc, icon, pips } from './ui.js';

/**
 * makePicker(root, items, opts)
 *   items: [{value, label, colors?, sub?}]
 *   opts: {selected, onPick(value, item), placeholder, maxHeight, label, empty}
 * Returns {set(value), value(), setItems(items)}.
 * Keyboard: type in the box, ArrowDown into the list, arrows move, Enter/Space picks.
 */
export function makePicker(root, items, opts = {}) {
  let selected = opts.selected ?? null, all = items;
  root.innerHTML = `
    <div class="search">${icon('search', 'sm')}<input type="search" placeholder="${esc(opts.placeholder || 'Search…')}" aria-label="${esc(opts.label || 'Search')}"></div>
    <div class="list" role="listbox" aria-label="${esc(opts.label || 'Choices')}" style="margin-top:10px;${opts.maxHeight ? 'max-height:' + opts.maxHeight + 'px' : ''}"></div>`;
  const input = root.querySelector('input');
  const list = root.querySelector('.list');

  function draw() {
    const q = input.value.trim().toLowerCase();
    const shown = q ? all.filter(i => i.label.toLowerCase().includes(q) || (i.sub || '').toLowerCase().includes(q)) : all;
    if (!shown.length) {
      list.innerHTML = `<div class="empty small" style="padding:20px">${esc(q ? `Nothing matches “${input.value}”.` : (opts.empty || 'Nothing here yet.'))}</div>`;
      return;
    }
    list.innerHTML = shown.map(i => `<button type="button" class="list-item" role="option" data-v="${esc(i.value)}" aria-selected="${i.value === selected}">
        ${i.colors != null ? pips(i.colors) : ''}<span class="name">${esc(i.label)}</span>${i.sub ? `<span class="dim tiny nowrap">${esc(i.sub)}</span>` : ''}</button>`).join('');
  }
  input.addEventListener('input', draw);
  input.addEventListener('keydown', e => {
    if (e.key === 'ArrowDown') { e.preventDefault(); const f = list.querySelector('.list-item'); f && f.focus(); }
    if (e.key === 'Enter') { e.preventDefault(); const f = list.querySelector('.list-item'); f && f.click(); }
  });
  list.addEventListener('keydown', e => {
    const items = [...list.querySelectorAll('.list-item')];
    const i = items.indexOf(document.activeElement);
    if (e.key === 'ArrowDown' && i < items.length - 1) { e.preventDefault(); items[i + 1].focus(); }
    if (e.key === 'ArrowUp') { e.preventDefault(); i > 0 ? items[i - 1].focus() : input.focus(); }
  });
  list.addEventListener('click', e => {
    const b = e.target.closest('.list-item');
    if (!b) return;
    selected = b.dataset.v;
    list.querySelectorAll('.list-item').forEach(x => x.setAttribute('aria-selected', String(x === b)));
    opts.onPick && opts.onPick(selected, all.find(i => i.value === selected));
  });
  draw();
  if (selected) {
    const s = list.querySelector('[aria-selected="true"]');
    if (s) requestAnimationFrame(() => { list.scrollTop = s.offsetTop - list.offsetTop - 60; });
  }
  return {
    value: () => selected,
    set: v => { selected = v; draw(); },
    setItems: it => { all = it; draw(); },
    input,
  };
}

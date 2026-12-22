// The phone's Back button and an open dialog (shell.js proliferateBack).  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs'; import path from 'node:path';
class Dlg extends EventTarget {
  constructor(name) { super(); this.name = name; this.open = true; }
  close() { this.open = false; }
}
export default async ({ eq, root }) => {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/shell.js'), 'utf8').replace(/\r\n/g, '\n');
  const body = src.slice(src.indexOf('window.proliferateBack = '));
  if (!globalThis.KeyboardEvent) globalThis.KeyboardEvent = class extends Event { constructor(t, o) { super(t, o); this.key = o.key; } };
  let open = [], went = 0;
  const doc = { body: new EventTarget(), activeElement: null, getElementById: () => null,
    querySelector: s => (/^dialog/.test(s) ? open.filter(d => d.open)[0] : null) || null, querySelectorAll: s => (/^dialog/.test(s) ? open.filter(d => d.open) : []) };
  const win = {};
  new Function('window', 'document', 'gameMounted', 'goBack', body)(win, doc, () => false, () => { went++; return true; });
  const back = win.proliferateBack, shown = () => open.filter(d => d.open).map(d => d.name);

  open = [new Dlg('plain')];
  eq('a plain dialog closes', [back(), shown(), went], [true, [], 0]);

  // Import with a pasted list: its "cancel" asks first (views/library.js askDiscard)
  const imp = new Dlg('import');
  let asked = 0;
  imp.addEventListener('cancel', e => { e.preventDefault(); asked++; open.push(new Dlg('question')); });
  open = [imp];
  eq('a pasted list: Back asks', [back(), shown(), asked], [true, ['import', 'question'], 1]);
  eq('Back again: the question goes, the list stays', [back(), shown(), asked], [true, ['import'], 1]);

  // a card preview over a dialog takes the key (common/mobile.js): only the preview closes
  const under = new Dlg('under');
  under.addEventListener('keydown', e => e.preventDefault());
  open = [under];
  eq('a key used by something else leaves the dialog', [back(), shown()], [true, ['under']]);

  open = [];
  eq('no dialog: one screen back', [back(), went], [true, 1]);
};

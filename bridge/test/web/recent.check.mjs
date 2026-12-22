// Recent decks as the place where a list that was never saved is kept (common/store.js): nothing falls out of it that exists
// nowhere else, and a full browser storage loses nothing.  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
const list = (n, more = '') => `Commander\n1 Leader ${n}\nDeck\n99 Island${more}`;

export default async ({ eq, page }) => {
  const box = new Map(); let room = true;
  globalThis.localStorage = new Proxy({ getItem: k => (box.has(k) ? box.get(k) : null), setItem: (k, v) => { if (!room) throw new Error('full'); box.set(k, String(v)); }, removeItem: k => { box.delete(k); } },
    { ownKeys: () => [...box.keys()], getOwnPropertyDescriptor: () => ({ enumerable: true, configurable: true }) });
  const s = await page('common/store.js'), recent = () => s.recentDecks(), names = () => recent().map(d => d.name), clear = () => box.clear();
  try {
    { // the last 12, and older lists that were never saved
      s.pushRecent({ name: 'Typed', text: list(1) });
      for (let i = 0; i < 11; i++) s.pushRecent({ name: `Deck ${i}`, file: `Deck ${i}.txt` });
      eq('while there is room nothing goes', recent().length, 12);
      for (let i = 11; i < 20; i++) s.pushRecent({ name: `Deck ${i}`, file: `Deck ${i}.txt` });
      eq('20 saved decks later the typed list is still there; saved decks only up to 12', [recent().length, names().includes('Typed')], [13, true]);
    }
    { // J-25: every round of "open the saved deck, change it, play, do not save" makes a tile of its own
      const round = (i, more = {}) => s.pushRecent({ name: 'Alpha, with unsaved changes', from: 'Alpha.txt', base: 'x', text: list('A', `\n1 Card ${i}`), shown: ['A'], ...s.goOn(), ...more });
      clear(); s.pushRecent({ name: 'Other', text: list('O'), shown: ['O'] }); s.pushRecent({ name: 'Saved', file: 'Saved.txt' });
      for (let i = 0; i < 38; i++) round(i);
      eq('38 rounds and two others: nothing went that exists nowhere else', recent().filter(d => d.text).length, 39);
      for (let i = 38; i < 45; i++) round(i);
      const at = recent(); eq('45 rounds with one deck: the other deck\'s unsaved list is still there', [at.length, at.filter(d => d.name === 'Other').length], [40, 1]);
      eq('the oldest rounds went', at.filter(d => /Card/.test(d.text || '')).map(d => Number(/Card (\d+)/.exec(d.text)[1])), Array.from({ length: 39 }, (_, i) => 44 - i));
      eq('just played: never the one that goes', at[0].text, list('A', '\n1 Card 44'));
      clear(); for (let i = 0; i < 41; i++) s.pushRecent({ name: `Leader ${i}`, text: list(i), shown: [`Leader ${i}`] });
      eq('41 different decks never saved: the oldest goes', [recent().length, names().includes('Leader 0'), names().includes('Leader 1')], [40, false, true]);
      const undo = s.removeRecent({ name: 'Leader 1' }); s.pushRecent({ name: 'New', text: list('N'), shown: ['N'] }); undo();
      eq('Undo when it is full again: the list is back', [recent().length, names().includes('Leader 1')], [40, true]);
      s.pushRecent({ name: 'S', file: 'S.txt' }); s.pushRecent({ name: 'L', text: list('L'), shown: ['L'] });
      eq('a saved deck\'s tile goes before any list', [recent().length, names().includes('S'), recent().every(d => d.text)], [40, false, true]);
    }
    { // removed, and Undo
      clear(); for (const n of ['C', 'B', 'A']) s.pushRecent({ name: n, text: list(n) });
      const back = s.removeRecent({ name: 'B' }); eq('removed', names(), ['A', 'C']);
      s.pushRecent({ name: 'B', text: list('new') });
      back(); eq('back in its place, under a name of its own', [names(), recent()[1].text], [['B', 'B 2', 'A', 'C'], list('B')]);
      const twice = s.removeRecent({ name: 'nobody' }); twice(); eq('nothing removed: nothing comes back', recent().length, 4);
    }
    { // a list that loses its place
      clear();
      eq('blank: not kept', [s.keepList({ text: ' \n' }), recent().length], [false, 0]);
      eq('kept', [s.keepList({ text: list(1), shown: ['Leader 1'] }), names()], [true, ['Leader 1']]);
      eq('the same list: once', [s.keepList({ text: list(1) + '\r\n' }), recent().length], [false, 1]);
      s.keepList({ text: list(2) }); s.keepList({ text: list(3) }); s.keepList({ text: list(4), file: 'Alpha.txt' });
      eq('names of their own', names(), ['Alpha (edited)', 'Pasted list 2', 'Pasted list', 'Leader 1']);
      s.keepList({ text: list(5) }, 'window a'); s.keepList({ text: list(5, '\n1 Opt') }, 'window a'); s.keepList({ text: list(6) }, 'window b');
      eq('one place: its newer version instead of the older one', recent().slice(0, 3).map(d => d.text), [list(6), list(5, '\n1 Opt'), list(4)]);
      s.pushRecent({ name: 'Leader 1', text: list(1, '\n1 Opt') });
      eq('a list played under its name does not push it out', recent().filter(d => /^Leader 1/.test(d.name)).map(d => [d.name, d.text]), [['Leader 1', list(1, '\n1 Opt')], ['Leader 1 2', list(1)]]);
      s.keepList({ text: list(7), commanders: ['X'] }); s.keepList({ text: list(7) });
      eq('another commander picked: another list', recent().filter(d => d.text === list(7)).length, 2);
    }
    { // played: which list is an older version
      const play = (more, line, over) => s.pushRecent({ name: 'L', text: list(1, more), line, over, shown: ['Leader 1'] }), texts = () => recent().map(d => d.text), old = ['a', Date.now() + 1000];
      clear(); play('\n1 A', 'a'); play('\n1 B', 'a'); eq('the same line of changes: the newer version', texts(), [list(1, '\n1 B')]);
      play('\n1 C', 'b', [old]); eq('developed from it: too', texts(), [list(1, '\n1 C')]);
      play('\n1 D', 'c'); play('\n1 E'); play('\n1 F'); eq('not known: all stay', [texts().length, new Set(names()).size], [4, 4]);
      s.keepList({ text: list(9) }, 'w'); s.recentCopySaved('Nine.txt', 'Nine', [list(9)]); s.keepList({ text: list(8) }, 'w'); eq('a kept list saved as a deck since stays', names().includes('Nine'), true);
    }
    { // Krenko.dck and Krenko.txt: two decks, one name (A1), and their tiles (A2)
      const K = 'Krenko, with unsaved changes', dck = { name: K, from: 'Krenko.dck', text: list(1, '\n1 A'), line: 'd', shown: ['K'] }, txt = { name: K, from: 'Krenko.txt', text: list(1, '\n1 B'), line: 't', shown: ['K'] };
      const kept = () => recent().map(d => [d.from || d.file, d.text]);
      clear(); s.pushRecent(dck); s.pushRecent(txt);
      eq('played: the other file\'s unsaved list stays', kept(), [[txt.from, txt.text], [dck.from, dck.text]]);
      const back = s.removeRecent(dck); eq('Remove takes this tile\'s list only', kept(), [[txt.from, txt.text]]);
      back(); back(); eq('Undo: once, in its place', kept(), [[txt.from, txt.text], [dck.from, dck.text]]);
      s.recentSaved(txt, 'New.txt'); eq('Save makes this tile\'s list the saved deck, not the other', kept(), [['New.txt', undefined], [dck.from, dck.text]]);
      clear(); s.pushRecent({ name: 'L', text: list(1, '\n1 theirs') });
      s.recentSaved({ name: 'L', text: list(1) }, 'L.txt'); s.removeRecent({ name: 'L', text: list(1) });
      eq('another window\'s list under the name of the tile: Save and Remove leave it alone', recent().map(d => d.text), [list(1, '\n1 theirs')]);
      clear(); box.set('stackwise.recent', JSON.stringify([{ name: 'P', precon: 'P' }, { name: 'Q', precon: 'Q' }, { name: 'P', precon: 'P', at: 1 }]));
      s.removeRecent({ name: 'P', precon: 'P' })(); eq('Undo of Remove: nothing is missing', new Set(names()).size, 2);
    }
    { // an edited list of Alpha saved as a deck of its own
      const alpha = { name: 'Alpha, with unsaved changes', from: 'Alpha.txt', base: 'x', text: list(1), commanders: ['A'], shown: ['A'] }, tile = () => recent().map(d => [d.name, d.file || null, d.from || null, d.text || null]);
      clear(); s.pushRecent(alpha); s.recentCopySaved('Two.txt', 'Two', [list(1, ' marked'), list(1)], ['A']);
      eq('its tile is the new deck', tile(), [['Two', 'Two.txt', null, null]]);
      clear(); s.pushRecent(alpha); s.recentCopySaved('Two.txt', 'Two', [list(1, '\n1 Opt')], ['A']); s.recentCopySaved('Two.txt', 'Two', [list(1)], ['B']);
      eq('changed further, or saved with another commander: the older list stays', tile(), [[alpha.name, null, 'Alpha.txt', list(1)]]);
    }
    { // a changed precon, then the precon itself is played (F2)
      clear(); s.pushRecent({ name: 'Precon', text: list(1) }); s.pushRecent({ name: 'Precon', precon: 'Precon' }); s.pushRecent({ name: 'Precon', precon: 'Precon' });
      eq('the changed precon stays beside the precon', recent().map(d => [d.name, d.precon || null, d.text || null]), [['Precon', 'Precon', null], ['Precon', null, list(1)]]);
      // rounds of "play the precon, then its changed list"
      const m = s.goOn(), tiles = () => recent().map(d => [d.name, d.text || null]), precon = () => s.pushRecent({ name: 'Precon', precon: 'Precon' }), test = (text, mark) => s.pushRecent({ name: 'Precon', text, shown: ['A'], ...mark });
      clear(); for (let i = 0; i < 4; i++) { precon(); test(list(1, `\n1 Card ${i}`), m); }
      eq('four rounds: one tile for the changed list', tiles(), [['Precon', list(1, '\n1 Card 3')]]);
      precon(); test(list(2), s.goOn()); precon();
      eq('another list with that name: both stay, told apart', tiles(), [['Precon', null], ['Precon', list(2)], ['Precon 2', list(1, '\n1 Card 3')]]);
    }
    { // the same text with another commander picked beside it (A6)
      const pick = who => ({ name: 'New deck', text: list(1), commanders: [who], shown: [who], line: 'a' });
      clear(); s.pushRecent(pick('A')); s.pushRecent(pick('B')); s.pushRecent(pick('B'));
      eq('pasted: both picks stay', recent().map(d => d.commanders[0]), ['B', 'A']);
      const edited = who => ({ ...pick(who), name: 'X, with unsaved changes', from: 'X.txt' });
      clear(); s.pushRecent(edited('A')); s.pushRecent(edited('B'));
      eq('of a saved deck: both picks stay', recent().map(d => [d.from || null, d.commanders[0]]), [['X.txt', 'B'], [null, 'A']]);
      s.recentEditSaved('X.txt', 'X', { text: list(1), line: 'a', commanders: ['B'] });
      eq('saved: the other pick stays', recent().map(d => [d.file || null, (d.commanders || [])[0]]), [['X.txt', 'B'], [null, 'A']]);
    }
    { // a full storage
      clear(); s.saveDraft({ text: list(1) }); box.set('stackwise.cards.v2', '{}'); room = false;
      s.saveDraft({ text: list(2) });
      eq('full: this window goes on with the new list', [s.loadDraft().text, JSON.parse(box.get('stackwise.labDraft')).text], [list(2), list(1)]);
      eq('the cache of card data made room', box.has('stackwise.cards.v2'), false);
      box.set('stackwise.labDraft', JSON.stringify({ text: list(3) })); eq('another window stored a newer one: that one', s.loadDraft().text, list(3));
      room = true; s.saveDraft({ text: list(4) }); eq('room again: stored', [s.loadDraft().text, JSON.parse(box.get('stackwise.labDraft')).text], [list(4), list(4)]);
    }
  } finally { delete globalThis.localStorage; }
};

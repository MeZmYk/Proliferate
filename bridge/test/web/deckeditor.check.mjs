// The phone's deck editor (common/deckeditor.js touchRows): which lines are headings, and where an added card goes.  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Its functions are private and need a page, so the three pieces are taken from the file's own text.
import fs from 'node:fs'; import path from 'node:path';

export default function ({ eq, root }) {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/common/deckeditor.js'), 'utf8').replace(/\r/g, '');
  const from = src.indexOf('\nconst HEADER = '), to = src.indexOf('\n}\n', src.indexOf('\nfunction parseLine(')) + 3;
  const parseLine = new Function(src.slice(from, to) + 'return parseLine;')();
  const place = new Function('p', 'return ' + /const side = lines\.findIndex\(s => \{ const p = parseLine\(s\); return ([^;]+); \}\);/.exec(src)[1]);
  const shape = list => list.split('\n').map(parseLine).filter(Boolean).map(p => p.header ? '# ' + p.header : p.count + ' ' + p.name);
  /** The heading an added card goes before (null = it goes at the end of the list). */
  const before = list => list.split('\n').find(s => { const p = parseLine(s); return p && place(p); }) || null;

  // D-18: Attractions and the like are headings, not cards
  const cmd = "Commander\n1 Atraxa, Praetors' Voice\n";
  const list = cmd + '\nDeck\n1 Sol Ring\n\nAttractions\n1 Balloon Stand\n2 Bumper Cars\n\nStickers (1)\n1 Ancestral Hot Dog Minotaur\n\n// Contraptions:\n1 Boomflinger';
  eq('Attractions, stickers and Contraptions are headings', shape(list),
    ['# Commander', "1 Atraxa, Praetors' Voice", '# Deck', '1 Sol Ring', '# Attractions', '1 Balloon Stand', '2 Bumper Cars', '# Stickers', '1 Ancestral Hot Dog Minotaur', '# Contraptions', '1 Boomflinger']);
  eq('an added card goes before Attractions', before(list), 'Attractions');
  eq('with a sideboard, before that', before(cmd + 'Deck\n1 Sol Ring\nSideboard\n1 Naturalize\nAttractions\n1 Balloon Stand'), 'Sideboard');
  eq('a plain list: at the end', before(cmd + 'Deck\n1 Sol Ring'), null);

  // a .dck file's headings
  const dck = '[Commander]\n1 Krenko, Mob Boss\n[Main]\n1 Sol Ring\n[Attractions]\n1 Balloon Stand\n[Planes]\n1 Academy at Tolaria West\n[Schemes]\n2 All in Good Time\n[Conspiracy]\n[Avatar]\n[Dungeon]';
  eq('.dck headings', shape(dck).filter(x => x[0] === '#'), ['# Commander', '# Main', '# Attractions', '# Planes', '# Schemes', '# Conspiracy', '# Avatar', '# Dungeon']);
  eq('an added card goes before [Attractions]', before(dck), '[Attractions]');
  eq('and before [Planes]', before('[Main]\n1 Sol Ring\n[Planes]\n1 Academy at Tolaria West'), '[Planes]');

  eq('a .dck file\'s head is no card', shape('[metadata]\nName=Fair\nDeck Type=Commander\nComment=\n[Commander]\n1 Krenko, Mob Boss\n[Main]\n1 Sol Ring'), ['# Commander', '1 Krenko, Mob Boss', '# Main', '1 Sol Ring']);

  // the importer's lists (DeckImport.java): every heading and every .dck key it knows is known here, in each way of writing it
  const java = fs.readFileSync(path.join(root, 'bridge/src/mtgar/bridge/DeckImport.java'), 'utf8').replace(/\r/g, '');
  /** The words of a Java pattern's first big group, e.g. "commanders?|companion|..." -> commander, commanders, companion ... */
  const words = name => {
    const at = java.indexOf(`Pattern ${name} = `), all = [...java.slice(at, java.indexOf(';\n', at)).replace(/\/\/ .*$/gm, '').matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m => m[1]).join('').replace(/\\\\/g, '\\');
    const list = [...all.matchAll(/\(((?!\?)[^()]*\|[^()]*)\)|\(\?:([^()]*\|[^()]*)\)/g)].map(m => m[1] || m[2]).sort((a, b) => b.length - a.length)[0];
    return list.split('|').flatMap(w => { const x = w.replace(/\\s\+/g, ' '); return x.endsWith('?') ? [x.slice(0, -2), x.slice(0, -1)] : [x]; });
  };
  const heads = words('HEADER'), outside = words('DCK_OUTSIDE'), keys = words('DCK_KEY');
  eq('the importer\'s lists were found', [heads.length > 25 && heads.includes('attractions') && heads.includes('main deck'), outside.includes('planes'), keys.includes('deck type')], [true, true, true]);
  eq('every heading of the importer is one here', heads.flatMap(w => [w, w + ':', w + ' (3)', '// ' + w, '[' + w + ']', w.toUpperCase()]).filter(l => !(parseLine(l) || {}).header), []);
  eq('every .dck section too', outside.map(w => `[${w}]`).filter(l => !(parseLine(l) || {}).header), []);
  eq('every .dck key is skipped', keys.flatMap(k => [k + '=x', k + ' = x']).filter(l => parseLine(l)), []);

  eq('cards stay cards', shape('1 Mainframe Test\n1 Planes\n[M21] Cultivate\n1 Attraction Test\nSol Ring\n1 Signature Spells\n1 Signature Slam\nBackground Check\nName Sticker Goblin'), ['1 Mainframe Test', '1 Planes', '1 [M21] Cultivate', '1 Attraction Test', '1 Sol Ring', '1 Signature Spells', '1 Signature Slam', '1 Background Check', '1 Name Sticker Goblin']);
}

// fb-0177: each action as one short line in the middle of the table (table/captions.js), from the log's own words
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, page, root }) => {
  const read = f => fs.readFileSync(path.join(root, 'bridge/web/app/table', f), 'utf8').replace(/\r/g, '');
  const { createCaptions, captionWords, captionOf, captionTime } = await page('table/captions.js'), { cleanForge, DEFAULTS, isCreature } = await page('table/util.js');
  const src = read('table.js'), cut = (from, to) => src.slice(src.indexOf(from), src.indexOf(to, src.indexOf(from)));
  const isManaLine = /const isManaLine = .*/.exec(src)[0], plain = cut('  function plainLog(raw) {', "  let logMode = 'turns';"), mid = cut('  function midCaption(line) {', '\n  }\n') + '\n  }', turn = /const TURN_LINE = .*/.exec(src)[0];
  const said = [];   // every line as the table's own code makes it
  const table = new Function('cleanForge', 'isCreature', 'seenCards', 'ctx', 'midCap', `${isManaLine}\n${turn}\n${plain}\n${mid}\nreturn midCaption;`)(cleanForge, isCreature, new Map([['Sol Ring', { name: 'Sol Ring', types: ['Artifact'] }]]), { me: 'You' }, { add: p => { const c = captionOf(p); said.push(c && captionWords(c)); } });
  for (const [line, want] of [
    ['Stack: Ashling cast Sol Ring', 'Ashling casts Sol Ring'],
    ['Stack: You cast Shock targeting Grizzly Bears', 'You cast Shock targeting Grizzly Bears'],
    ['Stack: Ashling activated Prodigal Sorcerer targeting You', 'Ashling activates Prodigal Sorcerer targeting You'],
    ['Stack: Ashling triggered Soul Warden', 'Soul Warden triggers'],
    ['Land: Brannoc played Forest', 'Brannoc plays Forest'],
    ['Combat: Ashling assigned Grizzly Bears to attack You', 'Ashling attacks you with Grizzly Bears'],
    ['Combat: You assigned Hill Giant to block Grizzly Bears', 'You block Grizzly Bears with Hill Giant'],
    ['Life: You 40 > 38', 'You lose 2 life (40 \u2192 38)'],
    ['Moved: Grizzly Bears was put into Graveyard from Battlefield', 'Grizzly Bears dies'],
    ['Turn: Turn 3 (Ashling)', "Turn 3: Ashling's turn"], ['Turn: Turn 4 (You)', 'Turn 4: your turn'],
    ["Resolved: Ashling's villainous choice (Davros, Dalek Creator): Ashling discards 1 card.", "Ashling's villainous choice (Davros, Dalek Creator): Ashling discards 1 card"],   // fb-0200
    ['Phase: Ashling Draw step', null], ['Mana: Forest - {T}: Add {G}.', null], ['Resolved: Sol Ring', null], ['Damage: Grizzly Bears deals 2 combat damage to You.', null], ['Info: something the engine notes', null],
  ]) { said.length = 0; table(line); eq(`says: ${line}`, said, [want]); }

  // one line at a time, long enough to read, and never far behind the game
  const clock = () => { let t = 0, id = 0; const jobs = new Map(), log = []; return { log, wait: (f, ms) => { jobs.set(++id, [t + ms, f]); return id; }, stop: x => jobs.delete(x), show: x => log.push([t, x]), hide: () => { if (log.length && log[log.length - 1][1] !== null) log.push([t, null]); },
    run(to) { for (;;) { const n = [...jobs].filter(([, [at]]) => at <= to).sort((a, b) => a[1][0] - b[1][0])[0]; if (!n) break; jobs.delete(n[0]); t = n[1][0]; n[1][1](); } t = to; } }; };
  const cast = t => ({ k: 'cast', t }), dies = t => ({ k: 'gone', t });
  let c = clock(), q = createCaptions(c);
  q.add(cast('Ashling casts Sol Ring')); q.add({ k: 'land', t: 'Ashling plays Forest' });
  eq('the second waits for the first', c.log, [[0, 'Ashling casts Sol Ring']]);
  c.run(60000);
  eq('then it comes, and goes when nothing follows', c.log, [[0, 'Ashling casts Sol Ring'], [2100, 'Ashling plays Forest'], [6100, null]]);
  eq('time to read: short and long lines', [captionTime('You win'), captionTime('x'.repeat(200))], [1600, 3600]);
  c = clock(); q = createCaptions(c); q.add(cast('A')); c.run(1700); q.add(cast('B'));
  eq('nothing waited: a new line takes the place of an old one at once', c.log, [[0, 'A'], [1700, 'B']]);
  c = clock(); q = createCaptions(c);
  for (const x of ['Bear', 'Elf', 'Giant', 'Wurm']) q.add({ k: 'attack', who: 'You', def: 'Ashling', card: x });
  eq('one attack is one line', c.log.map(x => x[1]).slice(-2), ['You attack Ashling with Bear, Elf and Giant', 'You attack Ashling with 4 creatures']);
  c = clock(); q = createCaptions(c);
  for (let i = 0; i < 3; i++) q.add({ k: 'trigger', t: 'Soul Warden triggers' });
  eq('the same again counts up', c.log[c.log.length - 1][1], 'Soul Warden triggers \u00d73');
  c = clock(); q = createCaptions(c);
  q.add(cast('Ashling casts Wrath of God')); for (let i = 0; i < 9; i++) q.add(dies(`Token ${i} dies`)); q.add(cast('Ashling casts Sol Ring')); c.run(60000);
  eq('a board wipe: at most three wait, and what somebody did stays', [c.log.length, c.log.some(x => x[1] === 'Ashling casts Sol Ring')], [5, true]);
  q.add(cast('A')); q.clear(); const n = c.log.length; c.run(120000); eq('a new game: nothing left', c.log.length, n);

  // off by default, with the other options, over no card and in nobody's way
  eq('off by default', DEFAULTS.midCaptions, false);
  eq('in the table\'s Settings', /\$\{chk\('midCaptions', 'Show each action in the middle of the table'/.test(src), true);
  const css = read('table.css').replace(/\/\*[\s\S]*?\*\//g, ''), rule = sel => { const i = css.indexOf(sel + ' {'); return i < 0 ? '' : css.slice(i, css.indexOf('}', i)); };
  eq('a strip of its own, no clicks, nothing while it is off', [/margin-top: var\(--midcap-h\)/.test(rule('.tw-table.tw-midcaps .tw-mid')), /pointer-events: none/.test(rule('.tw-table.tw-midcaps .tw-midcap')), /display: none/.test(rule('\n.tw-midcap'))], [true, true, true]);
  eq('a trigger that found no target is not said', captionOf({ k: 'trigger', t: "Barret, Avalanche Leader - Couldn't add to stack, failed to target" }), null);
  eq('a phone held upright: two rows for a long line', [/--midcap-h: 38px/.test(rule('.tw-table.tw-m.tw-m-port.tw-midcaps')), /white-space: normal/.test(rule('.tw-table.tw-m.tw-m-port .tw-midcap > span'))], [true, true]);
  eq('the turn is said once: no big banner under it', /case 'TurnBegan': \{\r?\n\s*if \(ctx\.midCaption\) break;/.test(src), true);
  eq('a screen reader reads it', /class="tw-midcap" role="status" aria-live="polite"/.test(src), true);
  eq('reduced motion: no fading', [/classList\.toggle\('tw-still', reducedMotion\(\)\)/.test(src), /transition: none/.test(rule('.tw-midcap.tw-still > span'))], [true, true]);
};

// Forge's texts in the player's words (table/util.js cleanForge, table/typewords.js). words.json = [text, wanted] pairs, read by a person
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, page, root, here }) => {
  const { cleanForge, counterName } = await page('table/util.js');
  const w = JSON.parse(fs.readFileSync(path.join(here, 'words.json'), 'utf8'));
  for (const [t, want] of w.texts) eq(t, cleanForge(t), want);
  for (const [code, want] of w.codes) {   // every type code Forge's card scripts use in a cost without words of its own
    const got = cleanForge(`Select a(n) ${code} to pay`);
    eq(code, got, `Select ${want} to pay`);
    eq(code + ' shows no code', /[A-Za-z]\.[A-Za-z]|\+[A-Za-z]/.test(got), false);
  }
  eq('counters', ['P1P1', 'LOYALTY', 'M1M1', 'P1P0', 'Charge'].map(counterName), ['+1/+1', 'Loyalty', '-1/-1', '+1/+0', 'Charge']);
  // every creature type in Forge's own list, one and two of it ("Foxs" is how the engine writes the plural)
  const list = path.join(process.env.FORGE_DIR || path.join(root, 'engine/forge'), 'forge-gui/res/lists/TypeLists.txt');
  // the same notes in a line on the stack (D-39, D-73, D-223)
  const { cleanStackText } = await page('table/util.js');
  for (const [t, want] of [['Goad that creature. ([Bob])', 'Goad that creature. (Bob)'], ['Return it. ([Soul Warden (71)])', 'Return it. (Soul Warden)'], ['Put it back. Parent Targeted:[Bear (12)]', 'Put it back.'], ['Each opponent sacrifices a creature. [Added once: The Eldest Reborn]', 'Each opponent sacrifices a creature.']]) eq('stack: ' + t, cleanStackText(t), want);
  if (!fs.existsSync(list)) { console.log('words        (creature types skipped: no engine/forge here; FORGE_DIR can name one)'); return; }
  let sec = '';
  for (const l of fs.readFileSync(list, 'utf8').split(/\r?\n/)) {
    const h = /^\[(.+)\]/.exec(l); if (h) { sec = h[1]; continue; }
    if (sec !== 'CreatureTypes' || !l.includes(':')) continue;
    const [t, p] = l.split(':');
    eq(t, cleanForge(`Select up to 1 ${t}s to sacrifice`), `Select up to 1 ${t} to sacrifice`);
    eq(p, cleanForge(`Select 2 ${t}s to sacrifice`), `Select 2 ${p} to sacrifice`);
  }
};

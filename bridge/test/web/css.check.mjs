// a rule for the small notes ("i") of a list must not reach the mana symbols in it: they are "i" too (util.js manaPips)
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, page, root }) => {
  const { manaPips } = await page('table/util.js');
  eq('a mana symbol is an <i class="tw-pip">', /^<span[^>]*><i class="tw-pip /.test(manaPips('{G}')), true);
  const hit = [];
  for (const f of ['table.css', 'phone.css', 'mlayout.css']) {
    const css = fs.readFileSync(path.join(root, 'bridge/web/app/table', f), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
    for (const m of css.matchAll(/([^{}]+)\{/g)) for (const s of m[1].split(',')) if (/\.tw-(pin-opts|menu|lift-act)\b[^,]* i\s*$/.test(s)) hit.push(`${f}: ${s.trim()}`);
  }
  eq('card panel, play menu, lifted card: the notes\' colour and size leave the mana symbols alone', hit, []);
};

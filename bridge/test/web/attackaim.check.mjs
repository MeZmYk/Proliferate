// fb-0179, fb-0174 "I can only attack one, what do I do to target multiple opponents": while you attack with two or more opponents,
// each of them wears a button that says so (table/decide.js renderAim)
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, page, root }) => {
  const { aimLabel } = await page('table/split.js'), src = fs.readFileSync(path.join(root, 'bridge/web/app/table/decide.js'), 'utf8').replace(/\r/g, '');
  const cut = /\n  function renderAim\([\s\S]*?\n  \}\n/.exec(src)?.[0];
  eq('the attack question draws them', /function renderAttack\(d\) \{[\s\S]*?\n    renderAim\([\s\S]*?\n  \}\n/.test(src), true);
  if (!cut || !aimLabel) { eq('renderAim', false, true); return; }
  const draw = (foes, aimed, atk = {}, phone = false) => {
    const boxes = Object.fromEntries(foes.map(x => [x, []])), aims = [];
    const el = (tag, cls, html) => ({ tag, cls, attrs: {}, textContent: html.replace(/<[^>]*>/g, ''), setAttribute(k, v) { this.attrs[k] = v; } });
    new Function('ctx', 'panelOf', 'defender', 'el', 'icon', 'esc', 'aimLabel', `${cut}; return renderAim`)({ phone: { active: phone }, aimAt: x => aims.push(x) }, x => boxes[x] && { append: b => boxes[x].push(b) }, aimed, el, () => '', x => x, aimLabel)(foes, new Map(Object.entries(atk)));
    return { boxes, aims, says: foes.map(x => boxes[x].map(b => b.textContent).join()) };
  };
  const three = ['Ann', 'Bob', 'Cas'];
  eq('nothing picked yet', draw(three, 'Ann').says, ['Attacking here', 'Attack here', 'Attack here']);
  eq('two creatures at Ann', draw(three, 'Ann', { Ann: 2 }).says, ['2 attacking here', 'Attack here too', 'Attack here too']);
  eq('split, now aimed at Bob', draw(three, 'Bob', { Ann: 2, Bob: 1 }).says, ['2 attacking here \u00b7 add more', '1 attacking here', 'Attack here too']);
  const d = draw(three, 'Ann'), b = d.boxes.Bob[0]; let stopped = 0;
  b.onclick({ stopPropagation: () => stopped++ });
  eq('a click aims there, and does not reach the tab or board below', [d.aims, stopped], [['Bob'], 1]);
  eq('a screen reader hears who, and which one is aimed', [b.attrs, d.boxes.Ann[0].attrs['aria-pressed']], [{ 'aria-pressed': 'false', 'aria-label': 'Attack here: Bob' }, 'true']);
  eq('one opponent: no button', draw(['Ann'], 'Ann').says, ['']);
  eq('a phone: its chips aim with one tap', draw(three, 'Ann', {}, true).says, ['', '', '']);
};

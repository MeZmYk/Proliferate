// every icon a page asks for by name is in the sprite: a missing one draws nothing, and nothing says so (the pencil of fb-0148)
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, root }) => {
  const app = path.join(root, 'bridge/web/app');
  const files = d => fs.readdirSync(d, { withFileTypes: true }).flatMap(e => e.isDirectory() ? files(path.join(d, e.name)) : e.name.endsWith('.js') ? [path.join(d, e.name)] : []);
  const ids = f => new Set([...fs.readFileSync(f, 'utf8').matchAll(/<symbol[^>]*\bid="([^"]+)"/g)].map(m => m[1]));
  const sprite = ids(path.join(root, 'bridge/web/app/assets/icons.svg')), missing = [];
  for (const f of files(app)) {
    const src = fs.readFileSync(f, 'utf8');
    if (!/import \{[^}]*\bicon\b[^}]*\} from '[^']*common\/ui\.js'|import \{[^}]*\bicon\b[^}]*\} from '\.\/ui\.js'/.test(src)) continue;   // the table draws its own set
    for (const m of src.matchAll(/\bicon\('([\w-]+)'/g)) if (!sprite.has(m[1])) missing.push(`${path.basename(f)}: ${m[1]}`);
  }
  eq('the sprite was read', sprite.size > 20, true);
  eq('every icon asked for exists', missing, []);
};

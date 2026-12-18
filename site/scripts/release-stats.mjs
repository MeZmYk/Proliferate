import { readFile } from 'node:fs/promises';
const config = JSON.parse(await readFile(new URL('../src/release.json', import.meta.url), 'utf8'));
const response = await fetch(`https://api.github.com/repos/${config.repo}/releases`, { headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'Proliferate-site-release-stats' } });
if (!response.ok) throw new Error(`GitHub release stats lookup failed (${response.status})`);
for (const release of await response.json()) {
  for (const asset of release.assets ?? []) {
    if (/windows.*\.zip$/i.test(asset.name)) console.log(`${release.tag_name}\t${asset.name}\t${asset.download_count}`);
  }
}

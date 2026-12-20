import { createHash } from 'node:crypto';
import { readFile, writeFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const site = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const root = resolve(site, '..');
const output = resolve(site, 'src', 'release.json');
const version = (await readFile(resolve(root, 'version.txt'), 'utf8')).trim();
const props = await readFile(resolve(root, 'release.properties'), 'utf8');
const repo = props.match(/^repo\s*=\s*([\w.-]+\/[\w.-]+)\s*$/m)?.[1];
if (!repo) throw new Error('release.properties must define repo=owner/name');

const result = { version, repo, assets: [] };
if (process.env.RELEASE_ONLINE === '1') {
  const response = await fetch(`https://api.github.com/repos/${repo}/releases/latest`, { headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'Proliferate-site-release-sync' } });
  if (!response.ok) throw new Error(`GitHub latest release lookup failed (${response.status})`);
  const release = await response.json();
  if (release.draft || release.prerelease || !Array.isArray(release.assets)) throw new Error('Latest release is not a published stable release');
  const metaAsset = release.assets.find(a => a.name === 'latest.json');
  if (!metaAsset?.browser_download_url || !validAssetUrl(metaAsset.browser_download_url, repo, release.tag_name)) throw new Error('Release has no valid latest.json asset');
  await new Promise(r=>setTimeout(r,1050));
  const metadataResponse = await fetch(metaAsset.browser_download_url, { headers: { 'User-Agent': 'Proliferate-site-release-sync' } });
  if (!metadataResponse.ok) throw new Error(`Release metadata fetch failed (${metadataResponse.status})`);
  const metadata = await metadataResponse.json();
  const candidates = Array.isArray(metadata.assets) ? metadata.assets : [metadata];
  for (const item of candidates) {
    const name = String(item.filename ?? item.file ?? (item.url ? new URL(item.url).pathname.split('/').pop() : item.name ?? ''));
    const platform = /windows.*\.zip$/i.test(name) ? 'windows' : null;
    if (!platform) continue;
    const releaseAsset = release.assets.find(a => a.name === name);
    const url = item.url ?? item.browser_download_url ?? releaseAsset?.browser_download_url;
    const sha256 = String(item.sha256 ?? '').toLowerCase();
    const size = Number(item.size ?? releaseAsset?.size);
    if (!releaseAsset || releaseAsset.browser_download_url !== url || size !== releaseAsset.size || size > 300*1024*1024 || !validAssetUrl(url, repo, release.tag_name) || !/^[a-f0-9]{64}$/.test(sha256) || !Number.isSafeInteger(size) || size <= 0) continue;
    await new Promise(r=>setTimeout(r,1050));
    const bytes = await fetchBytes(url);
    if (bytes.length !== size || createHash('sha256').update(bytes).digest('hex') !== sha256) throw new Error(`Release asset verification failed: ${name}`);
    result.assets.push({ platform, url, version: String(metadata.version ?? release.tag_name.replace(/^v/, '')), size, sha256 });
  }
  // 2026-12-20 Mac app: the .dmg is not in latest.json (that describes the Windows zip the app updater installs): take it
  // from the release itself and record its SHA-256 from the downloaded bytes (same size cap and URL checks)
  const dmg = release.assets.find(a => /-mac\.dmg$/i.test(a.name));
  if (dmg && validAssetUrl(dmg.browser_download_url, repo, release.tag_name) && Number.isSafeInteger(dmg.size) && dmg.size > 0 && dmg.size <= 300*1024*1024) {
    await new Promise(r=>setTimeout(r,1050));
    const bytes = await fetchBytes(dmg.browser_download_url);
    if (bytes.length !== dmg.size) throw new Error(`Release asset verification failed: ${dmg.name}`);
    const dmgSha = createHash('sha256').update(bytes).digest('hex');
    if (metadata.mac?.sha256 && String(metadata.mac.sha256).toLowerCase() !== dmgSha) throw new Error(`Release asset verification failed: ${dmg.name} (SHA-256 differs from latest.json)`);
    result.assets.push({ platform: 'mac', url: dmg.browser_download_url, version: String(metadata.version ?? release.tag_name.replace(/^v/, '')), size: dmg.size, sha256: dmgSha });
  }
  if(!result.assets.length)throw Error('No verified release assets')
  result.version = String(metadata.version ?? release.tag_name.replace(/^v/, ''));
}
await writeFile(output, `${JSON.stringify(result, null, 2)}\n`, 'utf8');
console.log(`Wrote ${output} (${result.assets.length} verified assets${process.env.RELEASE_ONLINE === '1' ? ', online' : ', offline'})`);

function validAssetUrl(value, repository, tag) {
  try {
    const url = new URL(value);
    return url.protocol === 'https:' && url.hostname === 'github.com' && url.pathname.startsWith(`/${repository}/releases/download/${tag}/`) && !url.search;
  } catch { return false; }
}
async function fetchBytes(url) {
  const response = await fetch(url, { headers: { 'User-Agent': 'Proliferate-site-release-sync' } });
  if (!response.ok) throw new Error(`Asset fetch failed (${response.status})`);
  const bytes = Buffer.from(await response.arrayBuffer());
  if (bytes.length > 300 * 1024 * 1024) throw new Error('Release asset exceeds 300 MB verification cap');
  return bytes;
}

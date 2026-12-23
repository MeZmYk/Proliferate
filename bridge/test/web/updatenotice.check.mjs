// the new version's own notice on Home (common/updates.js; owner, Dec 22: a clearer notice before the update, naming the version)
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, root }) => {
  const js = fs.readFileSync(path.join(root, 'bridge/web/app/common/updates.js'), 'utf8').replace(/\r/g, '');
  const cut = (from, to) => js.slice(js.indexOf(from), js.indexOf(to, js.indexOf(from)));
  const updateNotice = new Function(`${cut('export function updateNotice', '\nfunction drawNotices').replace('export ', '')}; return updateNotice;`)();
  const acts = [{ label: 'Download' }, { label: "What's new" }, { label: 'Later', dim: true }];
  const n = updateNotice({ key: 'app:0.3.4', line: 'Proliferate 0.3.4 is available', actions: acts }, '0.3.4', '0.3.3', false);
  eq('names both versions', [n.id, n.title, /You have 0\.3\.3\./.test(n.text), n.actions.map(a => a.label)], ['app:0.3.4', 'Proliferate 0.3.4 is out', true, ['Download', "What's new", 'Later']]);
  eq('ready', updateNotice({ key: 'app:0.3.4:ready', kind: 'good', actions: acts }, '0.3.4', '0.3.3').title, 'Proliferate 0.3.4 is ready to install');
  eq('ready: only the button installs it (fb-0185)', /Press Restart here: closing and opening Proliferate yourself doesn't install it/.test(updateNotice({ key: 'app:0.3.4:ready', kind: 'good', actions: acts }, '0.3.4', '0.3.3').text), true);
  eq('a Mac says where it goes', /download page/.test(updateNotice({ key: 'app:0.3.4', actions: acts }, '0.3.4', '0.3.3', true).text), true);
  eq('the download failed', updateNotice({ key: 'app:0.3.4', kind: 'warn', line: '0.3.4 could not download', tip: 'No internet.', actions: acts }, '0.3.4', '0.3.3').text, 'You have 0.3.3. No internet.');
  eq('nothing to do, no notice', [updateNotice(undefined, '0.3.4'), updateNotice({ key: 'cards:abc', actions: acts }, '0.3.4'), updateNotice({ key: 'app:0.3.4', actions: [acts[2]] }, '0.3.4')], [null, null, null]);
  eq('Home says who makes the rules', /Rules and AI by <a href="https:\/\/github\.com\/Card-Forge\/forge"/.test(fs.readFileSync(path.join(root, 'bridge/web/app/views/home.js'), 'utf8')), true);
};

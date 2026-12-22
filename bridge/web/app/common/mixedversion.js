// 0.3.3: a new version unzipped over a running one with "Skip" for the files in use: new pages, old program.  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
const parts = v => (/^(\d+)\.(\d+)\.(\d+)$/.exec(v || '') || []).slice(1).map(Number);

/**
 * [the notice] when the pages on the disk (version.json) are newer than the program that runs, else []: also when one of the two is not
 * known. st = /api/update/status, also an older version's. Never for the Mac app (manual) and the Store's (store): nobody unzips those.
 */
export function mixedVersion(pages, st) {
  const program = st && !st.manual && !st.store && st.version;
  const a = parts(pages), b = parts(program), i = a.findIndex((n, k) => n !== b[k]);
  if (!a.length || !b.length || i < 0 || a[i] < b[i]) return [];
  return [{ id: 'mixed-version', kind: 'warn', title: 'Part of the update is missing',
    text: `Proliferate ${program} is running with the pages of ${pages}. Close every Proliferate window and wait half a minute. Then unzip ${pages} once more to the same place, and let Windows replace the files.` }];
}

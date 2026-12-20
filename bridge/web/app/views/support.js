// Proliferate: Support page. Free forever; optional tips via Ko-fi (primary) or GitHub Sponsors. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { loadAppSettings, linkIsSet, KOFI_PLACEHOLDER, SPONSORS_PLACEHOLDER, YOUTUBE_CHANNEL_URL } from '../common/store.js';
import { icon } from '../common/ui.js';
import { LEGAL_HTML } from '../common/legal.js';
import { openDonate } from './home.js';
import * as nudge from '../common/supportnudge.js';   // R10: supporters are never reminded

export function render(view) {
  const s = loadAppSettings();
  const kofiSet = linkIsSet(s.donateUrl, KOFI_PLACEHOLDER), ghSet = linkIsSet(s.sponsorsUrl, SPONSORS_PLACEHOLDER);
  view.innerHTML = `
    <div class="page-head support-head"><div><div class="eyebrow">Support</div></div></div><!-- R19 screens: the same head (and Back button) as every other screen -->
    <section class="support-hero">
      <div class="cup">${icon('coffee')}</div>
      <h1>Free forever. Powered by coffee.</h1>
      <p>Proliferate is free for the community: every feature works without paying, and always will. No accounts, ads, premium tiers or locked features.
         It is an independent project built in spare hours, and keeping the website and downloads online isn't free.
         If it has brought you some good games, a one-off tip helps it keep growing. Thank you!</p>
      ${kofiSet || ghSet ? `<div class="row" style="justify-content:center;gap:14px">
        ${kofiSet ? `<button class="btn xl primary" data-kofi>${icon('coffee')} Buy me a coffee</button>` : ''}
        ${ghSet ? `<button class="btn ${kofiSet ? 'lg' : 'xl primary'}" data-gh>${icon('heart')} Sponsor on GitHub</button>` : ''}
      </div>
      <p class="small" style="margin:18px auto 0">Links open in your browser.</p>
      <label class="small supporter-toggle" style="display:inline-flex;gap:8px;align-items:center;margin:12px auto 0;cursor:pointer">
        <input type="checkbox" data-supporter ${nudge.isSupporter() ? 'checked' : ''}> I've supported Proliferate: no more tip reminders
      </label>
      <p class="small supporter-thanks" style="margin:6px auto 0;color:var(--accent)" ${nudge.isSupporter() ? '' : 'hidden'}>♥ Thank you for supporting Proliferate!</p>`
      : `<p class="small" style="margin:18px auto 0"><span class="chip">Coming soon</span> Tipping isn't open yet. Until then, the best help is below.</p>`}
    </section>

    <div class="grid ${kofiSet && ghSet ? 'c2' : kofiSet || ghSet ? 'c3' : 'c2'}" style="margin-top:22px"><!-- R15 screens-firstrun: no empty third column with one link -->
      ${kofiSet ? `<div class="panel"><h3>${icon('coffee', 'sm')} Ko-fi</h3><p class="dim small">One-off tips of any size, with no platform fee — the whole tip (minus the payment processor's cut) goes to development.</p></div>` : ''}
      ${ghSet ? `<div class="panel" style="margin-top:0"><h3>${icon('heart', 'sm')} GitHub Sponsors</h3><p class="dim small">One-time or monthly support from your GitHub account, for those who prefer it.</p></div>` : ''}
      <div class="panel" style="margin-top:0"><h3>${icon('heart', 'sm')} Where a tip goes</h3><p class="dim small">Keeping the website and downloads online, and the time behind each update: rules fixes, new cards and new features. Any amount is noticed and appreciated.</p></div><!-- 2026-12-17: say plainly what tips pay for -->
      <div class="panel" style="margin-top:0"><h3>${icon('star', 'sm')} Free ways to help</h3><p class="dim small"><a href="https://github.com/cmiles7888/Proliferate/issues" target="_blank" rel="noopener">Report bugs</a>, share decks the AI struggles with, star the project, <a href="${YOUTUBE_CHANNEL_URL}" target="_blank" rel="noopener">subscribe on YouTube</a>, or tell a friend. It all helps.</p><!-- 2026-12-20 owner: the channel --><!-- R15 screens-firstrun: say where to report (same repository as common/legal.js) --></div>
    </div>

    <section class="panel" style="margin-top:22px">
      <h3>What a tip does — and doesn't do</h3>
      <p class="dim small">Tips buy nothing: no features, no card data, no priority. Proliferate keeps no record of who donated.
         Card data and images stay free for everyone, as Wizards' Fan Content Policy and Scryfall's terms require.</p>
      <div class="divider"></div>
      <div class="legal">${LEGAL_HTML}</div>
    </section>`;
  const kofi = view.querySelector('[data-kofi]'), gh = view.querySelector('[data-gh]');
  if (kofi) kofi.onclick = () => { nudge.clicked(); openDonate(s.donateUrl, KOFI_PLACEHOLDER, 'Ko-fi'); };
  if (gh) gh.onclick = () => { nudge.clicked(); openDonate(s.sponsorsUrl, SPONSORS_PLACEHOLDER, 'GitHub Sponsors'); };
  const sup = view.querySelector('[data-supporter]');
  if (sup) sup.onchange = () => { nudge.markSupporter(sup.checked); const t = view.querySelector('.supporter-thanks'); if (t) t.hidden = !sup.checked; };
}

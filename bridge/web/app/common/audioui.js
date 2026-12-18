// Sound settings controls, shared by the Settings screen and the table's settings drawer. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { getAudio, setAudio, resetAudio, musicTracks, play, isUnlocked } from './audio.js';

const CSS = `
.sw-audio{display:grid;grid-template-columns:minmax(0,1fr);gap:10px;max-width:560px;min-width:0}
.sw-audio .sw-row{display:grid;grid-template-columns:110px minmax(0,1fr) 44px;align-items:center;gap:10px}
.sw-audio .sw-row span{font-size:.92em}
.sw-audio .sw-row output{text-align:right;font-variant-numeric:tabular-nums;opacity:.8;font-size:.9em}
.sw-audio input[type=range]{width:100%;min-width:0;accent-color:var(--accent,#7aa7ff)}
.sw-audio .sw-line{display:flex;flex-wrap:wrap;align-items:center;gap:10px 16px}
.sw-audio label.sw-chk{display:flex;align-items:center;gap:8px;cursor:pointer}
.sw-audio select{min-width:min(220px,100%);max-width:100%}
.sw-audio .sw-note{opacity:.7;font-size:.85em;margin:0}
.sw-audio.sw-muted .sw-row{opacity:.5}
`;
function ensureCss() {
  if (document.getElementById('sw-audio-css')) return;
  const s = document.createElement('style');
  s.id = 'sw-audio-css';
  s.textContent = CSS;
  document.head.append(s);
}

const SLIDERS = [['master', 'Master'], ['music', 'Music'], ['effects', 'Game sounds'], ['ui', 'Interface']];
const TESTS = ['cast_creature', 'land_G', 'land_R', 'land_U', 'token', 'hit_medium', 'life_gain', 'equip', 'cast_enchantment'];

/**
 * Build the controls into `host`. opts.btnClass / opts.selectClass style the button and select like their screen.
 * Returns a cleanup function.
 */
export function mountAudioControls(host, opts = {}) {
  ensureCss();
  const box = document.createElement('div');
  box.className = 'sw-audio';
  const render = async () => {
    const a = getAudio();
    const tracks = await musicTracks().catch(() => []);
    box.classList.toggle('sw-muted', !!a.muted);
    box.innerHTML = `
      ${SLIDERS.map(([k, label]) => `<label class="sw-row"><span>${label}</span><input type="range" min="0" max="100" step="1" value="${Math.round(a[k] * 100)}" data-vol="${k}" aria-label="${label} volume"><output>${Math.round(a[k] * 100)}%</output></label>`).join('')}
      <div class="sw-line">
        <label class="sw-chk"><input type="checkbox" data-mute ${a.muted ? 'checked' : ''}> Mute all sound${document.documentElement.classList.contains('touch') ? '' : ' <small style="opacity:.7">(Shift+M)</small>'}</label><!-- R23 shell2: no keyboard hint on a touch screen -->
        <button type="button" class="${opts.btnClass || 'btn'}" data-test>Test sound</button>
      </div>
      <div class="sw-line">
        <label>Music <select class="${opts.selectClass || ''}" data-track>
          <option value="auto" ${a.track === 'auto' ? 'selected' : ''}>Automatic (calm on menus, battle in games)</option>
          ${tracks.map(t => `<option value="${t.key}" ${a.track === t.key ? 'selected' : ''}>${t.title} (always)</option>`).join('')}
          <option value="shuffle" ${a.track === 'shuffle' ? 'selected' : ''}>Shuffle</option>
          <option value="off" ${a.track === 'off' ? 'selected' : ''}>No music</option>
        </select></label>
        <label class="sw-chk"><input type="checkbox" data-heart ${a.heartbeat ? 'checked' : ''}> Heartbeat when my life is low</label>
        <label class="sw-chk"><input type="checkbox" data-bgmute ${a.muteInBackground !== false ? 'checked' : ''}> Silent when Proliferate is in the background</label>
      </div>
      <p class="sw-note">${isUnlocked() ? '' : document.documentElement.classList.contains('touch') ? 'Sound starts after your first tap. ' : 'Sound starts after your first click or key press (browser rule). '}Above 50% is a boost. Original music and sound effects made for this app.
        <button type="button" class="${opts.linkClass || 'linklike'}" data-reset style="background:none;border:0;color:inherit;text-decoration:underline;cursor:pointer;padding:0">Reset sound settings</button></p>`;
    box.querySelectorAll('[data-vol]').forEach(inp => {
      inp.oninput = () => {
        inp.nextElementSibling.textContent = inp.value + '%';
        setAudio({ [inp.dataset.vol]: Number(inp.value) / 100 });
      };
      inp.onchange = () => {
        const k = inp.dataset.vol;
        if (k === 'ui') play('ui_confirm', { bus: 'ui' });
        else if (k !== 'music') play('resolve');
      };
    });
    box.querySelector('[data-mute]').onchange = e => { setAudio({ muted: e.target.checked }); };
    box.querySelector('[data-heart]').onchange = e => { setAudio({ heartbeat: e.target.checked }); };
    box.querySelector('[data-bgmute]').onchange = e => { setAudio({ muteInBackground: e.target.checked }); };
    box.querySelector('[data-track]').onchange = e => { setAudio({ track: e.target.value }); };
    box.querySelector('[data-test]').onclick = () => { play(TESTS[Math.floor(Math.random() * TESTS.length)], { gain: 0 }); };
    box.querySelector('[data-reset]').onclick = () => { resetAudio(); };
  };
  const onChange = e => {
    // keep sliders in step when something else changes the settings (Shift+M, the other panel); don't rebuild mid-drag
    void e;
    if (box.contains(document.activeElement) && document.activeElement.type === 'range') return;
    render();
  };
  window.addEventListener('stackwise-audio', onChange);
  host.append(box);
  render();
  return () => { window.removeEventListener('stackwise-audio', onChange); box.remove(); };
}

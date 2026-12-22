// Proliferate audio engine: original sound effects and music (made by tools/audio/*.py), Web Audio only.
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//   - one AudioContext, created/resumed on the first user gesture (browser autoplay rules)
//   - buses: master -> {music (with ducking), effects (gentle compressor), ui}; volumes + mute in localStorage
//     ("app.audio"); window "stackwise-audio" event when they change
//   - effects: 2-4 rendered variants per sound + random pitch, a polyphony cap and per-sound rate limits so a
//     flood (20 tokens, a board wipe) never blasts
//   - music: looping tracks (sample-accurate loop points from the manifest), crossfades between scenes
//   - Shift+M toggles mute everywhere; plain M too where no game table is open (the table uses M itself)
//   - window.__sfxLog: ring buffer of what was triggered (for tests; never printed)

import { toast } from './ui.js';

const KEY = 'app.audio';
// 2026-12-18 boost: a slider at 50% plays as loud as 100% did before; 50-100% is a boost on top (up to twice as
// loud). 0.3.3 (a viewer: "painfully loud on first launch"): every slider started at 100%, the boost, and the buses
// multiply (master x effects = four times the old full level). They start at 50% now: exactly the old 100%, no boost.
// Only settings never changed follow the defaults (save() keeps the differences), so a level a player chose stays.
export const AUDIO_DEFAULTS = Object.freeze({ master: 0.5, music: 0.5, effects: 0.5, ui: 0.5, muted: false, track: 'auto', heartbeat: false, muteInBackground: true });
const OLD_DEFAULTS = { master: 0.8, music: 0.35, effects: 0.7, ui: 0.4 };   // before the boost (saved settings without "vol2")
const VOLS = ['master', 'music', 'effects', 'ui'];
const BASE = new URL('../assets/', import.meta.url).href;

let settings = load();
let ctx = null, buses = null, unlocked = false;
let sfxManifest = null, musicManifest = null, manifestP = null;
const buffers = new Map();      // url -> AudioBuffer | Promise
const lastVariant = new Map();
const lastPlayed = new Map();   // name -> last time (ms)
const voices = [];              // {src, gain, until, bus, started}
const LOG_MAX = 300;
const log = (window.__sfxLog = window.__sfxLog || []);

function load() {
  try {
    const raw = JSON.parse(localStorage.getItem(KEY) || '{}');
    // 2026-12-18 boost: settings saved on the old scale keep their loudness: old 100% is now 50%, and a level left
    // at the old default keeps the old default's loudness
    if (raw && !raw.vol2 && VOLS.some(k => k in raw)) {
      for (const k of VOLS) raw[k] = (k in raw ? Number(raw[k]) || 0 : OLD_DEFAULTS[k]) / 2;
      localStorage.setItem(KEY, JSON.stringify({ ...raw, vol2: 1 }));   // converted once
    }
    delete raw.vol2;
    return { ...AUDIO_DEFAULTS, ...raw };
  } catch { return { ...AUDIO_DEFAULTS }; }
}
function save() {
  try {
    const diff = Object.fromEntries(Object.entries(settings).filter(([k, v]) => AUDIO_DEFAULTS[k] !== v));
    if (Object.keys(diff).length) localStorage.setItem(KEY, JSON.stringify({ ...diff, vol2: 1 })); else localStorage.removeItem(KEY);
  } catch { /* private mode */ }
  applyVolumes();
  window.dispatchEvent(new CustomEvent('stackwise-audio', { detail: { ...settings } }));
}
function note(entry) {
  log.push({ t: Math.round(performance.now()), ...entry });
  if (log.length > LOG_MAX) log.splice(0, log.length - LOG_MAX);
}

// ---------------------------------------------------------------- context and buses
function ensureContext() {
  if (ctx) return ctx;
  const AC = window.AudioContext || window.webkitAudioContext;
  if (!AC) return null;
  ctx = new AC({ latencyHint: 'interactive' });
  const master = ctx.createGain();
  // 2026-12-18 boost: sliders go to 200%. A limiter on the way out keeps a boosted mix from crackling; it only acts
  // on peaks within 1 dB of full scale, so at 100% and below the sound is as before.
  const limiter = ctx.createDynamicsCompressor();
  limiter.threshold.value = -1; limiter.knee.value = 0; limiter.ratio.value = 20; limiter.attack.value = 0.002; limiter.release.value = 0.15;
  master.connect(limiter).connect(ctx.destination);
  const music = ctx.createGain(), duck = ctx.createGain(), effects = ctx.createGain(), ui = ctx.createGain();
  const effectsBoost = ctx.createGain();               // 2026-12-18 boost: game sounds above 100% are raised after the compressor
  const comp = ctx.createDynamicsCompressor();         // glue for stacked effects; nothing should ever clip
  comp.threshold.value = -14; comp.knee.value = 10; comp.ratio.value = 4; comp.attack.value = 0.004; comp.release.value = 0.2;
  music.connect(duck).connect(master);
  effects.connect(comp).connect(effectsBoost).connect(master);
  ui.connect(master);
  buses = { master, music, duck, effects, effectsBoost, ui, limiter };
  applyVolumes();
  return ctx;
}
function applyVolumes() {
  if (!buses) return;
  const t = ctx.currentTime;
  const set = (node, v) => node.gain.setTargetAtTime(v, t, 0.05);
  set(buses.master, settings.muted || hiddenMute() ? 0 : curve(settings.master));
  set(buses.music, curve(settings.music));
  set(buses.effects, Math.min(1, curve(settings.effects)));      // up to 100%: into the compressor, as before
  set(buses.effectsBoost, Math.max(1, curve(settings.effects))); // above 100%: after it, so the boost is heard
  set(buses.ui, curve(settings.ui));
}
/** R8: silent while the window is hidden or minimised (setting "muteInBackground", on by default). */
let serverQuiet = false;   // a test server started with --quiet true: never any sound
const statusP = fetch(new URL('../../api/status', import.meta.url)).then(r => r.ok ? r.json() : {}).then(j => { if (j && j.quiet) { serverQuiet = true; applyVolumes(); } }).catch(() => {});
const hiddenMute = () => serverQuiet || (settings.muteInBackground !== false && document.visibilityState === 'hidden');
// R8b: music the moment the window opens. The app window is started with Edge's autoplay switch, so the audio
// context may start without a click; resume() also settles as soon as the browser allows sound (first click or key
// otherwise). Only after the status answer, so a --quiet test server is already known and stays silent.
statusP.then(() => {
  const c = ensureContext();
  if (!c) return;
  if (c.state === 'running') { unlock(); return; }
  c.resume().then(() => { if (c.state === 'running') unlock(); }).catch(() => {});
});
document.addEventListener('visibilitychange', () => applyVolumes());
/** Sliders are 0..1; perceived loudness is closer to a power curve. 2026-12-18 boost: 0-50% is the old 0-100%
 *  (same curve), 50-100% raises the gain from 1 to 2 (+6 dB at the top). */
const curve = v => { const x = 2 * Math.max(0, Math.min(1, Number(v) || 0)); return x <= 1 ? Math.pow(x, 1.7) : x; };

function unlock() {
  const c = ensureContext();
  if (!c) return;
  if (c.state === 'suspended') c.resume().catch(() => {});
  if (unlocked) return;
  unlocked = true;
  note({ name: '(unlocked)' });
  manifests().then(() => {
    if (!effectsOff()) preloadCommon();   // 2026-12-18 perf: nothing decoded while muted (soundsOn loads them on un-mute)
    if (wantScene) startScene(wantScene);
  });
}
const preloadCommon = () => preload(['ui_click', 'ui_hover', 'draw', 'resolve', 'cast_creature', 'land_C', 'hit_light', 'priority', 'turn_start']);
// 2026-12-18 perf (muted: ~53 MB of decoded audio and a 320-460 ms frame at game start for nothing): while muted, or
// with the volume that matters at 0, the music is not fetched / decoded and the common sounds are not preloaded. They
// load when sound comes back on (soundsOn); the first sound after that may come a moment late.
const musicOff = () => settings.muted || curve(settings.master) === 0 || curve(settings.music) === 0;
const effectsOff = () => settings.muted || curve(settings.master) === 0 || (curve(settings.effects) === 0 && curve(settings.ui) === 0);
/** After a settings change: what was off and is on now starts loading (and the scene's music starts). */
function soundsOn(musicWasOff, effectsWereOff) {
  if (!unlocked) return;
  if (effectsWereOff && !effectsOff()) manifests().then(() => { if (!effectsOff()) preloadCommon(); });
  if (musicWasOff && !musicOff() && wantScene) startScene(wantScene);
}
for (const ev of ['pointerdown', 'keydown', 'touchstart']) addEventListener(ev, unlock, { capture: true, passive: true });

let sfxRev = '', musicRev = '';   // "rev" in the manifests: a new render is never served from an old cache
function manifests() {
  if (!manifestP) {
    manifestP = Promise.all([
      fetch(BASE + 'sfx/manifest.json').then(r => r.ok ? r.json() : { sounds: {} }).catch(() => ({ sounds: {} })),
      fetch(BASE + 'music/manifest.json').then(r => r.ok ? r.json() : { tracks: {} }).catch(() => ({ tracks: {} })),
    ]).then(([s, m]) => { sfxManifest = s.sounds || {}; sfxRev = s.rev || ''; musicManifest = m.tracks || {}; musicRev = m.rev || ''; });
  }
  return manifestP;
}
manifests();

function fetchBuffer(url) {
  if (buffers.has(url)) return Promise.resolve(buffers.get(url));
  const p = fetch(url).then(r => { if (!r.ok) throw new Error(r.status + ' ' + url); return r.arrayBuffer(); })
    .then(a => new Promise((res, rej) => ensureContext().decodeAudioData(a, res, rej)))
    .then(b => { buffers.set(url, b); return b; })
    .catch(e => { buffers.delete(url); throw e; });
  buffers.set(url, p);
  return p;
}
function variantUrl(name, v) {
  const m = sfxManifest?.[name];
  return `${BASE}sfx/${name}_${v}.${m?.ext || 'ogg'}${sfxRev ? '?r=' + sfxRev : ''}`;
}
function preload(names) {
  if (!ctx) return;
  for (const n of names) {
    const m = sfxManifest?.[n];
    if (m) for (let v = 1; v <= m.v; v++) fetchBuffer(variantUrl(n, v)).catch(() => {});
  }
}

// ---------------------------------------------------------------- effects
// Owner rule (R6): small and rare. At most ONE sound per category per 150 ms, at most 2 effects sounding at once
// (the newest replaces the oldest with a fast fade), 1 interface sound. Some sounds have longer personal gaps.
const CATEGORY = name => /^(cast|ability|loyalty|equip|resolve)/.test(name) ? 'cast'
  : /^(attack|block)/.test(name) ? 'combat'   // hits are their own kind: damage after a block still thuds
  : /^(dies|destroy|exile|token|treasure|draw|discard|peek|shuffle|tap|untap)/.test(name) ? 'zone'
  : /^(victory|defeat|cmd)/.test(name) ? 'stinger'
  : name.replace(/_.*$/, '');
const CATEGORY_GAP = 150;
const GAPS = { priority: 2500, turn_start: 2000, warn: 2000, shuffle: 1500, victory: 5000, defeat: 5000, heartbeat: 900, target_lock: 400, ui_hover: 120 };
const MAX_EFFECTS = 2, MAX_UI = 1;
const lastCategory = new Map(), lastOnBus = new Map();
let pending = null, pendingTimer = 0;   // R6 QA: the one sound waiting for the 150 ms gap to end
let quietUntil = 0, leaving = false;
/** No effects for `ms` (page start, rejoin, resync replays). */
export function hush(ms = 1500) { quietUntil = Math.max(quietUntil, performance.now() + ms); }
addEventListener('pagehide', () => { leaving = true; }, { capture: true });
addEventListener('beforeunload', () => { leaving = true; setTimeout(() => { leaving = false; }, 1500); }, { capture: true });   // 0.3.3: sound comes back after "Stay" (common/leaveguard.js)

/**
 * Play a sound effect. opts: {gain (dB), pitch (cents of random spread, default 30), rate, pan (-1..1), delay (s),
 * bus ('effects' | 'ui'), duck (dB to lower the music by)}. Returns true if it was (or will be) played.
 */
export function play(name, opts = {}) {
  const now = performance.now();
  const bus = opts.bus === 'ui' ? 'ui' : 'effects';
  if (leaving || (bus === 'effects' && now < quietUntil && !/^(victory|defeat)$/.test(name))) { note({ name, dropped: 'quiet' }); return false; }
  const cat = bus === 'ui' ? name : CATEGORY(name);
  const lastN = lastPlayed.get(name) || -1e9, lastC = lastCategory.get(cat) || -1e9;
  if (now - lastC < CATEGORY_GAP || now - lastN < (GAPS[name] || 0)) { note({ name, dropped: 'rate' }); return false; }
  // R6 QA (owner: no "boom bang bing" pile-ups): never two effects started within 150 ms, whatever their kind (the result
  // stingers excepted); a hover tick never follows another interface sound that closely
  const lastBus = lastOnBus.get(bus) ?? -1e9;
  if (now - lastBus < CATEGORY_GAP && (bus === 'effects' ? !/^(victory|defeat)$/.test(name) : name === 'ui_hover')) {
    // a table sound with a priority waits for the end of the gap instead (only the most important one waits), so a
    // burst (instant animations: block, damage, your turn in 100 ms) still says the thing that matters most
    if (bus === 'effects' && typeof opts.prio === 'number' && (!pending || opts.prio > pending.opts.prio)) {
      if (pending) note({ name: pending.name, dropped: 'stack' });
      pending = { name, opts };
      clearTimeout(pendingTimer);
      pendingTimer = setTimeout(() => { const p = pending; pending = null; if (p) play(p.name, { ...p.opts, prio: undefined }); }, CATEGORY_GAP - (now - lastBus) + 5);
      return true;
    }
    note({ name, dropped: 'stack' }); return false;
  }
  lastOnBus.set(bus, now);
  lastCategory.set(cat, now); lastPlayed.set(name, now);
  const silent = !ctx || settings.muted || curve(settings.master) === 0 || curve(settings[bus]) === 0;
  note({ name, bus, gain: opts.gain || 0, silent: silent || undefined, ctx: ctx ? ctx.state : 'none' });
  if (!ctx || !unlocked || settings.muted) return !!ctx;
  manifests().then(() => {
    const m = sfxManifest[name];
    if (!m) { note({ name, dropped: 'unknown' }); return; }
    let v = 1 + Math.floor(Math.random() * m.v);
    if (m.v > 1 && v === lastVariant.get(name)) v = (v % m.v) + 1;
    lastVariant.set(name, v);
    fetchBuffer(variantUrl(name, v)).then(buf => start(buf, name, m, opts, bus)).catch(e => note({ name, dropped: 'decode', error: String(e.message || e) }));
  });
  return true;
}

function start(buf, name, m, opts, bus) {
  if (!ctx || settings.muted) return;
  const t0 = ctx.currentTime + Math.max(0, opts.delay || 0);
  // polyphony: drop finished voices; when the bus is full the oldest one fades out fast (newest wins)
  for (let i = voices.length - 1; i >= 0; i--) if (voices[i].until < ctx.currentTime) voices.splice(i, 1);
  const mineBus = voices.filter(x => x.bus === bus);
  while (mineBus.length >= (bus === 'ui' ? MAX_UI : MAX_EFFECTS)) {
    const old = mineBus.shift();
    voices.splice(voices.indexOf(old), 1);
    try { old.gain.gain.setTargetAtTime(0, ctx.currentTime, 0.012); old.src.stop(ctx.currentTime + 0.06); } catch { /* gone */ }
  }
  const src = ctx.createBufferSource();
  src.buffer = buf;
  const spread = opts.pitch ?? 30;
  src.playbackRate.value = (opts.rate || 1) * Math.pow(2, ((Math.random() * 2 - 1) * spread) / 1200);
  const g = ctx.createGain();
  g.gain.value = Math.pow(10, ((m.gain || 0) + (opts.gain || 0)) / 20);
  let node = src.connect(g);
  if (opts.pan && ctx.createStereoPanner) {
    const p = ctx.createStereoPanner();
    p.pan.value = Math.max(-1, Math.min(1, opts.pan));
    node = node.connect(p);
  }
  node.connect(buses[bus]);
  src.start(t0);
  const len = buf.duration / src.playbackRate.value;
  voices.push({ src, gain: g, until: t0 + len, bus, started: t0 });
  if (opts.duck) duck(opts.duck, Math.min(2.5, len), t0);
}

/** Lower the music by db for about `seconds` (big moments), then bring it back. */
export function duck(db = 6, seconds = 1.2, at) {
  if (!ctx || !buses) return;
  const t = at ?? ctx.currentTime;
  const p = buses.duck.gain;
  const lo = Math.pow(10, -Math.abs(db) / 20);
  p.cancelScheduledValues(t);
  p.setTargetAtTime(lo, t, 0.06);
  p.setTargetAtTime(1, t + seconds, 0.5);
}

// ---------------------------------------------------------------- music
let wantScene = null, current = null, tension = false;   // current = {key, src, gain}
const SCENE_TRACKS = { menu: ['menu'], match: ['battle'] };

function pickTrack(scene) {
  const tr = settings.track;
  const all = Object.keys(musicManifest || {});
  if (tr === 'off' || !all.length) return null;
  if (tr === 'shuffle') {
    const pool = all.filter(k => k !== current?.key);
    return pool[Math.floor(Math.random() * pool.length)] || all[0];
  }
  if (tr !== 'auto' && musicManifest[tr]) return tr;
  if (scene === 'match' && tension && musicManifest.tension) return 'tension';
  return (SCENE_TRACKS[scene] || ['menu']).find(k => musicManifest[k]) || all[0];
}

/** Which screen we are on: 'menu' (the app's screens), 'match' (a game table) or null (silence). */
export function scene(name) {
  if (wantScene === name) return;
  wantScene = name;
  note({ name: '(scene)', scene: name });
  if (unlocked) startScene(name);
  else if (name && !musicOff()) manifests().then(() => {   // R8b: decode the track now, so it starts the instant sound is allowed
    if (musicOff()) return;   // 2026-12-18 perf: muted: nothing to decode
    const key = pickTrack(name), tr = key && musicManifest[key];
    if (tr) fetchBuffer(BASE + 'music/' + tr.file + (musicRev ? '?r=' + musicRev : '')).catch(() => {});
  });
}
/** Low life: the "tension" variant replaces the battle track (only in "auto" mode). */
export function setTension(on) {
  if (tension === !!on) return;
  tension = !!on;
  note({ name: '(tension)', on: tension });
  if (unlocked && wantScene === 'match' && settings.track === 'auto') startScene('match');
}

async function startScene(name) {
  await manifests();
  // 2026-12-18 perf: muted (or music at 0) and nothing playing yet: no track is fetched / decoded; soundsOn starts it
  if (!current && musicOff()) return;
  const key = name && !musicOff() ? pickTrack(name) : null;   // (a track playing when sound went off fades out at the next change)
  if (current && current.key === key) return;
  crossfadeTo(key);
}

let musicToken = 0;
async function crossfadeTo(key) {
  const my = ++musicToken;
  const fadeOut = cur => {
    if (!cur) return;
    const t = ctx.currentTime;
    cur.gain.gain.cancelScheduledValues(t);
    cur.gain.gain.setValueAtTime(cur.gain.gain.value, t);
    cur.gain.gain.linearRampToValueAtTime(0, t + 2.2);
    try { cur.src.stop(t + 2.4); } catch { /* fine */ }
    setTimeout(() => releaseTrack(cur.key), 3000);
  };
  if (!key) { fadeOut(current); current = null; note({ name: '(music)', track: null }); return; }
  const tr = musicManifest[key];
  let buf;
  try { buf = await fetchBuffer(BASE + 'music/' + tr.file + (musicRev ? '?r=' + musicRev : '')); } catch (e) { note({ name: '(music)', error: String(e.message || e) }); return; }
  if (my !== musicToken || !ctx) return;
  fadeOut(current);
  const src = ctx.createBufferSource();
  src.buffer = buf;
  src.loop = true;
  src.loopStart = 0;
  src.loopEnd = Math.min(buf.duration, tr.loopEnd || buf.duration);
  const g = ctx.createGain();
  const t = ctx.currentTime;
  g.gain.setValueAtTime(0, t);
  g.gain.linearRampToValueAtTime(1, t + (current ? 2.0 : 0.4));   // R8b: the first track comes in almost at once
  src.connect(g).connect(buses.music);
  src.start(t + 0.05);
  current = { key, src, gain: g };
  note({ name: '(music)', track: key });
}
function releaseTrack(key) {
  if (current?.key === key) return;
  const tr = musicManifest?.[key];
  if (tr) buffers.delete(BASE + 'music/' + tr.file + (musicRev ? '?r=' + musicRev : ''));   // decoded music is big: keep only what plays
}

// ---------------------------------------------------------------- settings API
export const getAudio = () => ({ ...settings });
export function setAudio(patch) {
  const trackChanged = 'track' in patch && patch.track !== settings.track;
  const mOff = musicOff(), eOff = effectsOff();
  settings = { ...settings, ...patch };
  save();
  if (trackChanged && unlocked && wantScene) startScene(wantScene);
  soundsOn(mOff, eOff);
}
export function resetAudio() { const eOff = effectsOff(); settings = { ...AUDIO_DEFAULTS }; save(); if (unlocked && wantScene) startScene(wantScene); soundsOn(false, eOff); }
export function toggleMute() {
  setAudio({ muted: !settings.muted });
  return settings.muted;
}
export const musicTracks = async () => { await manifests(); return Object.entries(musicManifest).map(([k, v]) => ({ key: k, title: v.title, kind: v.kind })); };
export const nowPlaying = () => current?.key || null;
export const isUnlocked = () => unlocked;

window.addEventListener('storage', e => { if (e.key === KEY) { const mOff = musicOff(), eOff = effectsOff(); settings = load(); applyVolumes(); soundsOn(mOff, eOff); } });

// ---------------------------------------------------------------- global keys and soft UI sounds
function typing(t) { return t && (t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName)); }
addEventListener('keydown', e => {
  if (e.key !== 'm' && e.key !== 'M') return;
  if (e.ctrlKey || e.metaKey || e.altKey || typing(e.target) || e.repeat) return;
  const tableOpen = !!document.querySelector('.tw-table');
  if (!e.shiftKey && tableOpen) return;          // the table's own M (click counter) keeps working
  e.preventDefault();
  e.stopImmediatePropagation();
  const muted = toggleMute();
  flashMuted(muted);
}, { capture: true });

function flashMuted(muted) {
  toast(muted ? 'Sound muted (Shift+M to turn it back on)' : 'Sound on', '', 1800);
}

const CLICKABLE = 'button, .btn, .nav-item, [role="button"], .tw-btn, .tw-primary-btn, summary, .chip, .tab';
addEventListener('pointerdown', e => {
  if (e.button !== 0) return;
  const b = e.target.closest?.(CLICKABLE);
  if (!b || b.disabled || b.getAttribute('aria-disabled') === 'true') return;
  play('ui_click', { bus: 'ui', pitch: 60, gain: b.matches('.tw-primary-btn, .btn.primary, .primary') ? 1 : 0 });
}, { capture: true, passive: true });
let hoverEl = null;
addEventListener('pointerover', e => {
  const b = e.target.closest?.('.nav-item, .btn.primary, .tw-primary-btn');
  if (b === hoverEl) return;
  hoverEl = b;
  if (b && !b.disabled) play('ui_hover', { bus: 'ui', pitch: 80 });
}, { capture: true, passive: true });

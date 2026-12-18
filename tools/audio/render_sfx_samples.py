# Renders Proliferate's sound effects from REAL RECORDINGS (CC0 / public domain) into bridge/web/app/assets/sfx/.
# Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later (this script). The source recordings are CC0 - see tools/audio/SOURCES.md.
#   python -I tools/audio/render_sfx_samples.py [name ...]        (all sounds if no names; writes manifest.json)
#   python -I tools/audio/render_sfx_samples.py --list-used       (prints every source file the renders use)
# Needs: numpy, scipy (not required), soxr (high-quality resampling for pitch/tape shifts), ffmpeg on PATH (or $FFMPEG).
# Sources: tools/audio/sources/ (not in the repo; fetch them with tools/audio/fetch_sources.py - see SOURCES.md).
#
# R11 palette ("recorded"): owner feedback on R10 - "still way too generic, way too cartoonish... simple MIDI chimes...
# I want refined, actually distinguished sounds, really resonating with the action". So every effect is now carried
# by real recorded material, layered 2-4 deep and processed lightly:
#   - cards: real cards (Kenney Casino Audio) on a table - slides, shoves, a riffle shuffle, a card laid down
#   - lands: a real card laid down + a recorded colour texture (W air + a triangle ting, U water drops, B a slow bubble,
#     R pebbles + embers, G dry leaves + a muted marimba bar, C a pebble on wood)
#   - combat: real blade swishes and knife slices, leather and cloth for the body, a faint steel ring for the edge
#   - tonal cues: real instruments (VSCO 2 CE harp, glockenspiel, marimba, tubular bells, F horn - CC0), a real singing
#     bowl, crystal and wine glasses, retuned to the music's key (D Dorian, A = 440 Hz) with a high-quality resampler
#   - one shared, short, real room (a CC0 living-room impulse response, high-passed so it never muddies)
# Each layer is trimmed to its transient, layers are aligned on their onsets, and the mix goes through the same
# loudness/peak rules as R10: about -30 LUFS (K-weighted loudest-400 ms estimate), UI 8-13 dB quieter, decoded peaks
# <= -12.5 dBFS. Variants use different takes (different recordings or different events in one recording), not just
# pitch shifts.
import glob
import json
import os
import subprocess
import sys
import time

import numpy as np
import soxr

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from dsp import SR, encode, fft_filter, place, write_wav, ffmpeg  # noqa: E402
from render_sfx import loudness_400ms, stft_shape, gauss_oct  # noqa: E402  (the same loudness meter as R10)

ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
OUT = os.environ.get('SFX_OUT') or os.path.join(ROOT, 'bridge', 'web', 'app', 'assets', 'sfx')
SRC = os.path.join(HERE, 'sources')
KEN = {'casino': 'kenney_casino-audio/x/Audio', 'rpg': 'kenney_rpg-audio/x/Audio',
       'impact': 'kenney_impact-sounds/x/Audio', 'ui': 'kenney_ui-audio/x/Audio'}
USED = set()

# D Dorian (MIDI)
A2, C3, D3, E3, F3, G3, A3, B3, C4, D4, E4, F4, G4, A4, B4, C5, D5, E5, F5, G5, A5, B5, C6, D6, E6, F6, G6, A6, B6, C7, D7, E7 = \
    45, 48, 50, 52, 53, 55, 57, 59, 60, 62, 64, 65, 67, 69, 71, 72, 74, 76, 77, 79, 81, 83, 84, 86, 88, 89, 91, 93, 95, 96, 98, 100
G7, A7 = 103, 105


def hz(m):
    return 440.0 * 2 ** ((m - 69) / 12)


# ---------------------------------------------------------------- loading
_cache = {}
_fsindex = None


def path_of(key):
    """'casino/card-place-2' -> a Kenney file; 'fs/280206' -> a Freesound preview (via sources/freesound/index.json)."""
    global _fsindex
    kind, name = key.split('/', 1)
    if kind == 'fs':
        if _fsindex is None:
            with open(os.path.join(SRC, 'freesound', 'index.json'), encoding='utf-8') as f:
                _fsindex = json.load(f)
        return os.path.join(SRC, 'freesound', _fsindex[name]['file'])
    return os.path.join(SRC, KEN[kind], name + '.ogg')


def load(key):
    """Decoded mono float at SR, DC and sub-sonic rumble removed. Cached."""
    if key not in _cache:
        p = path_of(key)
        r = subprocess.run([ffmpeg(), '-hide_banner', '-loglevel', 'error', '-i', p, '-f', 'f32le', '-ac', '1', '-ar', str(SR), '-'],
                           capture_output=True, check=True)
        x = np.frombuffer(r.stdout, dtype='<f4').astype(float)
        _cache[key] = fft_filter(x - np.mean(x), hp=30, order=2)
        USED.add(key)
    return _cache[key]


# ---------------------------------------------------------------- editing
def nrm(x):
    return x / (np.max(np.abs(x)) + 1e-12)


def db(g):
    return 10 ** (g / 20)


def smooth_env(x, ms=1.0):
    n = max(1, int(SR * ms / 1000))
    return np.convolve(np.abs(x), np.ones(n) / n, 'same')


def onset(x, thr_db=-20, after=0.0):
    """Index of the first point (after `after` s) where the 1 ms envelope reaches thr_db below the clip's peak."""
    e = smooth_env(x)
    i0 = int(after * SR)
    lim = e[i0:].max() * db(thr_db)
    return i0 + int(np.argmax(e[i0:] >= lim))


def fade(x, fi=0.0008, fo=0.01):
    x = x.copy()
    a, b = min(len(x), int(fi * SR)), min(len(x), int(fo * SR))
    if a > 0:
        x[:a] *= np.sin(0.5 * np.pi * np.linspace(0, 1, a)) ** 2
    if b > 0:
        x[-b:] *= np.cos(0.5 * np.pi * np.linspace(0, 1, b)) ** 2
    return x


def take(key, at=None, dur=0.3, pre=0.003, thr=-20, fo=None, after=0.0):
    """A cut of a recording: from its onset (or `at` s) minus `pre`, `dur` long, smooth fades. Peak-normalised."""
    x = load(key)
    i = int(at * SR) if at is not None else onset(x, thr, after)
    s = max(0, i - int(pre * SR))
    y = x[s:s + int(dur * SR)]
    return nrm(fade(y, min(pre, 0.002) * 0.8 if pre > 0 else 0.0004, fo if fo is not None else min(0.06, dur * 0.4)))


def damp(x, tau, hold=0.0):
    """Shorten a ring naturally: exponential decay (time constant tau) after `hold` s."""
    t = np.arange(len(x)) / SR
    return x * np.exp(-np.maximum(t - hold, 0) / tau)


def tape(x, semis):
    """Tape-style pitch shift (speed and pitch together) with a very-high-quality resampler (soxr VHQ)."""
    if abs(semis) < 1e-3:
        return x
    r = 2 ** (semis / 12)
    return soxr.resample(x, SR, SR / r, quality='VHQ')


def glide(x, semis_end, curve=1.5):
    """Varispeed: the playback speed drifts from 1 to 2^(semis_end/12) - a recorded tone sagging (falling) or lifting."""
    n = len(x)
    k = np.linspace(0, 1, n) ** curve
    rate = 2 ** (semis_end * k / 12)
    pos = np.cumsum(rate)
    pos = pos[pos < n - 1]
    return np.interp(pos, np.arange(n), x)


def hp(x, f, order=2):
    return fft_filter(x, hp=f, order=order)


def lp(x, f, order=2):
    return fft_filter(x, lp=f, order=order)


def bp(x, lo, hi, order=2):
    return fft_filter(x, hp=lo, lp=hi, order=order)


def eq(x, bands):
    """Peaking EQ (zero phase): [(fc, gain_db, width_oct), ...]."""
    n = len(x)
    N = 1 << int(np.ceil(np.log2(n + 2048)))
    f = np.fft.rfftfreq(N, 1 / SR)
    H = np.ones_like(f)
    for fc, g, w in bands:
        H *= 1 + (db(g) - 1) * gauss_oct(f, fc, w)
    return np.fft.irfft(np.fft.rfft(x, N) * H, N)[:n]


def rev(x):
    return x[::-1].copy()


def thin(x, f0, f1, start=0.0):
    """Dissolve: a high-pass whose corner sweeps f0 -> f1 (from `start` s to the end) - the sound thins into air."""
    dur = len(x) / SR

    def g(t, f):
        k = np.clip((t - start) / max(dur - start, 1e-3), 0, 1)
        fc = f0 * (f1 / f0) ** k
        return 1 / np.sqrt(1 + (fc / np.maximum(f, 1)) ** 4)
    return stft_shape(x, g, n=1024, hop=256)


def swell_env(n, a=0.5, p=2.0):
    k = np.linspace(0, 1, n)
    return np.where(k < a, np.sin(0.5 * np.pi * k / a) ** p, 1.0)


def sw(x, a=0.5, p=2.0):
    return x * swell_env(len(x), a, p)


def mix(dur, *layers):
    """layers: (signal, start_s, gain_db). Each signal already starts at its (pre-rolled) onset."""
    out = np.zeros(int(dur * SR))
    for x, at, g in layers:
        place(out, x, at, db(g))
    return out


def gap_jitter(r, s=0.004):
    return float(r.uniform(-s, s))


# ---------------------------------------------------------------- tuned recorded instruments
# (source id, measured Hz of the reference partial, MIDI of that partial) - measured from the files (strongest partial,
# parabolic peak interpolation over the first 0.7 s). VSCO 2 CE (sgossner, CC0): harp, glockenspiel, marimba,
# tubular bells and F horn; the tubular bells' reference is their virtual strike tone (partials in 2:3:4).
INSTR = {
    'harp': [('373567', 164.2, E3), ('373572', 194.8, G3), ('373565', 291.5, D4), ('373570', 349.0, F4),
             ('373568', 655.0, E5), ('373573', 781.6, G5), ('373566', 1169.7, D6)],
    'glock': [('373364', 1053.7, C6), ('373368', 1578.8, G6), ('373365', 2111.6, C7), ('373369', 3164.6, G7)],
    'marimba': [('373583', 349.1, F4), ('373580', 524.6, C5), ('373586', 782.9, G5), ('373578', 987.8, B5)],
    'horn': [('373269', 147.2, D3), ('373261', 219.5, A3), ('373268', 260.4, C4)],
    'tubular': [('374275', 1583.4 / 4, G4), ('374274', 1051.1 / 2, C5), ('374272', 1402.0 / 2, F5)],
}
# single tonal objects: id -> measured Hz of the main partial
BOWL_SUZY, BOWL_INO, BOWL_TPK = '280206', '271370', '841989'
TONE = {'280206': 662.7, '271370': 698.8, '841989': 761.6, '150454': 1512.9, '150453': 1427.9, '549899': 3925.7,
        '549900': 1533.6, '198401': 713.3, '691805': 784.9, '218459': 1486.2, '344334': 349.0, '369428': 454.3,
        '94024': 809.5, '398496': 486.6}


def note(fam, m, dur, tau=None, hold=0.0, pre=0.002, prefer=None):
    """A recorded instrument note retuned exactly to MIDI note m (the nearest sample is shifted the least)."""
    opts = INSTR[fam] if prefer is None else [o for o in INSTR[fam] if o[0] == prefer]
    sid, ref, rm = min(opts, key=lambda o: abs(12 * np.log2(hz(m) / o[1])))
    semis = 12 * np.log2(hz(m) / ref)
    x = load('fs/' + sid)
    i = onset(x, -24)
    seg = x[max(0, i - int(pre * SR)): i + int((dur * 2 ** (semis / 12) + 0.05) * SR)]
    y = tape(seg, semis)[:int(dur * SR)]
    if tau:
        y = damp(y, tau, hold)
    return nrm(fade(y, 0.0006, min(0.08, dur * 0.35)))


def tone(sid, m, dur, tau=None, hold=0.0, pre=0.002, at=None):
    """A recorded single tonal object (bowl, glass, kalimba...) retuned to MIDI note m."""
    semis = 12 * np.log2(hz(m) / TONE[sid])
    x = load('fs/' + sid)
    i = int(at * SR) if at is not None else onset(x, -24)
    seg = x[max(0, i - int(pre * SR)): i + int((dur * 2 ** (semis / 12) + 0.05) * SR)]
    y = tape(seg, semis)[:int(dur * SR)]
    if tau:
        y = damp(y, tau, hold)
    return nrm(fade(y, 0.0006, min(0.08, dur * 0.35)))


def bowl_swell(sid, m, dur):
    """A reversed singing-bowl tail: a real resonance that swells in (used under rising / arriving cues)."""
    y = tone(sid, m, 1.6)
    tail = y[int(0.25 * SR):int((0.25 + dur) * SR)]
    return nrm(fade(rev(tail), 0.02, 0.004))


def glass_dust(r, dur, count, notes, rising=False, tau=0.05):
    """Crystal dust from real struck glasses (Tairblenn's small and medium wine glasses): tiny pings on key notes."""
    out = np.zeros(int(dur * SR))
    seq = sorted(r.choice(notes, count)) if rising else list(r.choice(notes, count))
    times = np.sort(r.uniform(0, dur * 0.65, count))
    for k, (m, at) in enumerate(zip(seq, times)):
        sid = '549899' if m >= 98 else '549900'
        g = r.uniform(0.5, 1.0) * ((1 - 0.5 * k / max(1, count)) if rising else 1.0)
        place(out, tone(sid, int(m), 0.14, tau), at, g)
    return nrm(out)


# ---------------------------------------------------------------- the shared room (a real CC0 impulse response)
_ROOM = None


def room():
    """Fission9's 'Living Room Impulse' (freesound 466020, CC0): direct sound removed, 0.32 s, high-passed 300 Hz and
    low-passed 8 kHz so it adds air and a sense of a table in a room, never mud or fizz."""
    global _ROOM
    if _ROOM is None:
        x = load('fs/466020')
        i = int(np.argmax(np.abs(x)))
        ir = x[i:i + int(0.34 * SR)].copy()
        ir[:int(0.0025 * SR)] = 0                                # wet only: no direct sound
        t = np.arange(len(ir)) / SR
        ir *= np.exp(-t / 0.09) * np.cos(0.5 * np.pi * np.clip((t - 0.26) / 0.08, 0, 1)) ** 2
        ir = fft_filter(ir, hp=300, lp=8000, order=2)
        _ROOM = ir / (np.sqrt(np.sum(ir ** 2)) + 1e-9)
    return _ROOM


# ---------------------------------------------------------------- common building blocks
def card_down(v, soft=False):
    """A real card laid on the table (Kenney card-place takes), from just before the tap, ~0.12 s."""
    takes = [('casino/card-place-2', 0.13), ('casino/card-place-4', 0.29), ('casino/card-place-3', 0.43), ('casino/card-place-1', 0.12)]
    key, near = takes[v % len(takes)]
    x = load(key)
    i = onset(x, -6, max(0, near - 0.05))
    y = x[max(0, i - int(0.018 * SR)): i + int(0.16 * SR)]
    y = hp(y, 220 if not soft else 300)
    y = eq(y, [(2600, 1.5, 1.0), (180, -3, 1.0)])
    return nrm(fade(y, 0.004, 0.06))


def blade(v, dur=None, which=None):
    """A real blade swish: Kenney knife slices and XxChr0nosxX sword swings (the bright, airy part only)."""
    opts = [('rpg/knifeSlice', None, 0.32), ('rpg/knifeSlice2', None, 0.34), ('fs/268225', None, 0.36), ('fs/268227', None, 0.42),
            ('fs/268226', None, 0.36)]
    key, at, d = opts[which if which is not None else v % len(opts)]
    y = take(key, at, dur or d, pre=0.03, thr=-26)
    return nrm(bp(y, 700, 11000))


def ring(v, dur=0.35):
    """A faint steel ring: the tail of a blade drawn / tapped (Kenney drawKnife, a sword tap, a sword unsheathed)."""
    opts = [('fs/844258', -20), ('rpg/drawKnife2', -20), ('fs/107589', -20), ('rpg/drawKnife1', -20)]
    key, thr = opts[v % len(opts)]
    y = take(key, None, dur, pre=0.002, thr=thr)
    return nrm(hp(y, 1800))


def tick(v):
    """A tiny real click (Kenney UI Audio: mechanical clicks and switches)."""
    opts = ['ui/click3', 'ui/switch2', 'ui/click4', 'ui/switch3', 'ui/switch7', 'ui/click5']
    y = take(opts[v % len(opts)], None, 0.04, pre=0.001, thr=-20, fo=0.015)
    return nrm(hp(y, 900))


def air(v, dur, lo=1200, hi=9000):
    """Real moving air: short wind gusts / whooshes (NIKOKnecht, sqeeeek, florianreichelt), band-limited to its light part."""
    opts = [('fs/569109', 0.70), ('fs/381853', 0.62), ('fs/569109', 1.30), ('fs/381853', 0.95)]
    key, at = opts[v % len(opts)]
    y = take(key, at, dur, pre=0.0, fo=dur * 0.5)
    y = bp(y, lo, hi) * swell_env(len(y), 0.4)
    return nrm(fade(y, 0.01, dur * 0.5))


def paper(v, dur=0.14):
    """A paper flick / whoosh: a card shoved or a page turned quickly (Kenney, eyesonlegs, SpaceJoe, LilMati)."""
    opts = [('casino/card-shove-1', None), ('fs/484968', None), ('casino/card-shove-3', None), ('fs/464302', None)]
    key, at = opts[v % len(opts)]
    y = take(key, at, dur, pre=0.02, thr=-12)
    return nrm(hp(y, 500))


def whoosh(v, dur=0.2, semis=0.0):
    """A cast: something leaving the hand through the air (XxChr0nosxX swings / woosh), slightly slowed for weight."""
    opts = [('fs/268226', -20), ('fs/268225', -20), ('fs/268227', -20)]
    key, thr = opts[v % len(opts)]
    y = take(key, None, (dur + 0.06) * 2 ** (-semis / 12), pre=0.015, thr=thr)
    y = tape(y, semis)[:int(dur * SR)]
    return nrm(fade(bp(y, 350, 10000), 0.01, dur * 0.4))


# ---------------------------------------------------------------- the sounds
S = {}


def sound(name, variants=3, room_mix=0.10, desc='', group=''):
    def deco(fn):
        S[name] = dict(fn=fn, variants=variants, room=room_mix, desc=desc, group=group)
        return fn
    return deco


# ===== interface (very soft; the app plays these on the UI bus)
@sound('ui_click', 4, 0.03, 'a button pressed: a tiny real switch click', 'Interface')
def _(r, v):
    x = tick([0, 2, 1, 3][v])
    return mix(0.06, (lp(x, 9000), 0.0, 0))


@sound('ui_hover', 4, 0.02, 'pointer over a button: the faintest brush of a card edge', 'Interface')
def _(r, v):
    key, at = [('casino/card-slide-7', 0.30), ('casino/card-slide-4', 0.09), ('casino/card-slide-8', 0.24), ('casino/card-shove-3', 0.16)][v]
    y = take(key, at, 0.045, pre=0.0, fo=0.03)
    y = bp(y, 1800, 9000) * swell_env(len(y), 0.4)
    return mix(0.05, (fade(nrm(y), 0.006, 0.03), 0, 0))


@sound('ui_open', 3, 0.05, 'a panel opens: a short paper unfold', 'Interface')
def _(r, v):
    key = ['fs/484968', 'fs/397548', 'rpg/bookFlip2'][v]
    y = take(key, None, 0.14, pre=0.03, thr=-14)
    return mix(0.15, (hp(y, 600), 0, 0))


@sound('ui_confirm', 3, 0.06, 'a setting accepted: a click + one small glockenspiel note', 'Interface')
def _(r, v):
    m = [D6, A6, D7][v]
    return mix(0.24, (tick(v + 1), 0, -6), (note('glock', m, 0.22, 0.09), 0.002, 0))


# ===== cards
@sound('draw', 4, 0.06, 'you draw a card: a real card sliding off the deck', 'Cards')
def _(r, v):
    key, near = [('casino/card-slide-4', 0.05), ('casino/card-slide-7', 0.18), ('casino/card-slide-6', 0.10), ('casino/card-slide-8', 0.20)][v]
    x = load(key)
    i = onset(x, -4, near)
    y = x[max(0, i - int(0.11 * SR)): i + int(0.06 * SR)]
    y = eq(hp(y, 380), [(3500, 2, 1.0)])
    return mix(0.17, (fade(nrm(y), 0.03, 0.04), 0, 0))


@sound('peek', 3, 0.06, 'look at a card: lifted, glanced at, put back', 'Cards')
def _(r, v):
    a = take(['casino/card-slide-6', 'casino/card-slide-4', 'casino/card-slide-7'][v], None, 0.09, pre=0.05, thr=-6)
    b = take(['casino/card-slide-3', 'casino/card-slide-5', 'casino/card-slide-1'][v], None, 0.08, pre=0.03, thr=-6)
    return mix(0.25, (hp(a, 400), 0, 0), (hp(b, 450), 0.13, -3))


@sound('discard', 3, 0.07, 'a card discarded: tossed onto the pile', 'Cards')
def _(r, v):
    a = take(['casino/card-shove-1', 'casino/card-shove-3', 'casino/card-shove-2'][v], None, 0.12, pre=0.03, thr=-8)
    return mix(0.24, (hp(a, 400), 0, -1), (card_down(v + 1, True), 0.085, -4))


@sound('shuffle', 3, 0.06, 'a deck shuffled: a real riffle, squared up with a tap', 'Cards')
def _(r, v):
    if v == 0:
        x = take('casino/card-fan-2', 0.50, 0.60, pre=0.0, fo=0.05)          # an accelerating riffle (fan)
        x = x * swell_env(len(x), 0.12)
        end = 0.56
    elif v == 1:
        x = take('casino/card-shuffle', 0.12, 0.36, pre=0.0, fo=0.04)        # one riffle of a real shuffle
        x = x * swell_env(len(x), 0.2)
        end = 0.34
    else:
        x = take('casino/card-shuffle', 0.48, 0.34, pre=0.0, fo=0.04)
        x = x * swell_env(len(x), 0.2)
        end = 0.33
    sq = card_down(0, True)
    return mix(end + 0.16, (hp(fade(x, 0.01, 0.04), 350), 0, 0), (sq, end, -5), (card_down(2, True), end + 0.03, -11))


@sound('tap', 4, 0.04, 'a permanent tapped: a short sideways slide and stop', 'Cards')
def _(r, v):
    key = ['casino/card-slide-1', 'casino/card-slide-5', 'casino/card-slide-3', 'casino/card-slide-2'][v]
    x = load(key)
    i = onset(x, -3)
    y = x[max(0, i - int(0.05 * SR)): i + int(0.04 * SR)]
    y = eq(hp(y, 450), [(3000, 2, 1.0)])
    return mix(0.1, (fade(nrm(y), 0.012, 0.025), 0, 0))


@sound('untap', 4, 0.04, 'a permanent untapped: a light slide back', 'Cards')
def _(r, v):
    key = ['casino/card-slide-4', 'casino/card-slide-6', 'casino/card-slide-8', 'casino/card-slide-7'][v]
    x = load(key)
    i = onset(x, -3)
    y = x[max(0, i - int(0.07 * SR)): i + int(0.008 * SR)]                    # the friction before the stop
    y = hp(y, 700) * swell_env(len(y), 0.6)
    return mix(0.08, (fade(nrm(y), 0.01, 0.02), 0, 0))


# ===== lands: a real card laid down + a recorded colour texture
@sound('land_W', 3, 0.10, 'Plains: card down + bright open air and a tiny triangle ting', 'Lands')
def _(r, v):
    ting = hp(take('fs/373542', None, 0.3, pre=0.001, thr=-20), 2500)
    ting = damp(ting, 0.09)
    return mix(0.32, (card_down(v), 0, 0), (air(v, 0.26, 1800, 10000), 0.004, -9), (ting, 0.03 + 0.01 * v, -16))


@sound('land_U', 3, 0.10, 'Island: card down + real water drops', 'Lands')
def _(r, v):
    drops = [(('fs/348022', 0), ('fs/165206', 0)), (('fs/174718', 0), ('fs/348022', 2)), (('fs/165206', 0), ('fs/273870', 0))][v]
    a = take(drops[0][0], None, 0.12, pre=0.002, thr=-14)
    b = tape(take(drops[1][0], None, 0.1, pre=0.002, thr=-14), drops[1][1])
    a, b = hp(a, 400), hp(b, 500)
    return mix(0.3, (card_down(v), 0, 0), (a, 0.03, -5), (b, 0.10 + 0.02 * v, -9))


@sound('land_B', 3, 0.10, 'Swamp: card down + one slow dark bubble', 'Lands')
def _(r, v):
    bub = take(['fs/235264', 'fs/447910', 'fs/235264'][v], None, 0.2, pre=0.002, thr=-18)
    bub = tape(bub, [-5, -9, -7][v])[:int(0.22 * SR)]
    bub = lp(hp(bub, 160), 3500)
    murk = lp(air(v + 1, 0.25, 120, 3000), 900)                                # a low breath of real wind
    return mix(0.3, (card_down(v + 3 if v == 0 else v), 0, 0), (fade(nrm(bub), 0.002, 0.05), 0.045 + 0.01 * v, -4), (murk, 0, -15))


@sound('land_R', 3, 0.10, 'Mountain: card down + a few pebbles and an ember crackle', 'Lands')
def _(r, v):
    peb = [take('fs/319226', None, 0.1, pre=0.001, thr=-16), take('fs/319228', None, 0.1, pre=0.001, thr=-16),
           take('fs/398698', None, 0.22, pre=0.002, thr=-14)][v]
    peb2 = tape(take(['fs/319228', 'fs/319226', 'fs/319226'][v], None, 0.08, pre=0.001, thr=-16), [3, 2, 4][v])
    emb = take('fs/471160', [0.84, 2.71, 3.32][v], 0.16, pre=0.003, fo=0.08)
    return mix(0.3, (card_down(v), 0, 0), (hp(peb, 500), 0.02, -6), (hp(peb2, 600), 0.075 + 0.01 * v, -11),
               (hp(emb, 900), 0.05, -12))


@sound('land_G', 3, 0.10, 'Forest: card down + a soft hollow wood knock and dry leaves', 'Lands')
def _(r, v):
    leaf = take(['fs/235754', 'fs/106131', 'fs/235755'][v], None, 0.22, pre=0.01, thr=-10, fo=0.1)
    knock = note('marimba', [D4, E4, D4][v], 0.16, 0.045)
    return mix(0.3, (card_down(v), 0, 0), (lp(knock, 3000), 0.004, -7), (hp(leaf, 1200), 0.02, -10))


@sound('land_C', 3, 0.08, 'colourless land: card down + a small stone click', 'Lands')
def _(r, v):
    st = take(['fs/319226', 'fs/319228', 'fs/319226'][v], None, 0.1, pre=0.001, thr=-16)
    st = tape(st, [0, -1, -2][v])
    return mix(0.22, (card_down(v), 0, 0), (hp(st, 400), 0.003, -4))


# ===== a permanent enters (yours): card down + a type-coloured recorded tone
@sound('enter_creature', 4, 0.09, 'your creature arrives: card down + an earthy footfall and a hint of warm wood', 'Arrivals')
def _(r, v):
    m = [D4, A4, D4, F4][v]
    step = take(['rpg/footstep03', 'rpg/footstep08', 'rpg/footstep01', 'rpg/footstep05'][v], None, 0.18, pre=0.003, thr=-14)
    return mix(0.32, (card_down(v), 0, 0), (hp(step, 140), 0.0, -5), (lp(note('marimba', m, 0.26, 0.08), 3000), 0.004, -10))


@sound('enter_artifact', 4, 0.08, 'your artifact arrives: card down + a small metal mechanism click', 'Arrivals')
def _(r, v):
    a = take(['rpg/metalClick', 'rpg/metalLatch', 'rpg/metalClick', 'rpg/metalLatch'][v], None, 0.14, pre=0.002, thr=-14)
    b = tick([1, 3, 4, 1][v])
    return mix(0.24, (card_down(v), 0, -1), (lp(hp(a, 700), 9000), 0.008, -6), (b, 0.05 + 0.01 * v, -14))


@sound('enter_enchantment', 4, 0.12, 'your enchantment arrives: card down + a struck wine glass and a little crystal dust', 'Arrivals')
def _(r, v):
    g = [tone('549900', A6, 0.3, 0.12), tone('198401', A5, 0.3, 0.14), tone('549900', G6, 0.3, 0.12), tone('198401', F5, 0.3, 0.14)][v]
    sh = glass_dust(r, 0.2, 3, [A6, D7, E7, A7])
    return mix(0.34, (card_down(v), 0, -1), (g, 0.012, -5), (sh, 0.04, -15))


@sound('enter_planeswalker', 4, 0.12, 'your planeswalker arrives: card down + a singing bowl and a high sheen', 'Arrivals')
def _(r, v):
    m = [D5, A4, D5, F5][v]
    b = tone([BOWL_SUZY, BOWL_INO, BOWL_INO, BOWL_SUZY][v], m, 0.42, 0.25)
    g = note('glock', A6 if v % 2 == 0 else D7, 0.3, 0.1)
    return mix(0.44, (card_down(v), 0, 0), (b, 0.006, -7), (g, 0.05, -10))


# ===== casting: a paper flick / whoosh (the spell leaves your hand) + a recorded type hint
@sound('cast_creature', 3, 0.10, 'a creature spell cast: a rounded whoosh + an earthy footfall and a low harp note', 'Casting')
def _(r, v):
    step = take(['rpg/footstep00', 'rpg/footstep06', 'rpg/footstep02'][v], None, 0.2, pre=0.003, thr=-14)
    return mix(0.3, (whoosh(v, 0.18, -2), 0, -1), (hp(step, 120), 0.1, -8), (note('harp', [D4, A3, D4][v], 0.2, 0.12), 0.1, -6))


@sound('cast_artifact', 3, 0.10, 'an artifact spell cast: a whoosh + two small mechanism clicks', 'Casting')
def _(r, v):
    a = take(['rpg/metalClick', 'rpg/metalLatch', 'rpg/metalClick'][v], None, 0.1, pre=0.002, thr=-14)
    b = tick([1, 4, 3][v])
    return mix(0.28, (whoosh(v + 1, 0.15), 0, -2), (hp(a, 700), 0.11, -5), (b, 0.155, -9))


@sound('cast_enchantment', 3, 0.12, 'an enchantment spell cast: an airy whoosh + a wine-glass shimmer', 'Casting')
def _(r, v):
    g = [tone('549900', A6, 0.24, 0.1), tone('198401', A5, 0.24, 0.1), tone('549900', G6, 0.24, 0.1)][v]
    return mix(0.32, (air(v, 0.22, 900, 10000), 0, -1), (whoosh(v, 0.16), 0, -8), (g, 0.11, -6))


@sound('cast_instant', 4, 0.10, 'an instant cast: a quick flick + a crisp snap and a glint', 'Casting')
def _(r, v):
    snap = take(['casino/chips-collide-2', 'casino/chips-collide-1', 'casino/chips-collide-4', 'casino/chips-collide-2'][v], None, 0.05, pre=0.001, thr=-14, fo=0.03)
    g = note('glock', [E7, D7, A6, E7][v], 0.14, 0.05)
    return mix(0.22, (paper(v, 0.11), 0, -2), (hp(snap, 1200), 0.07, -4), (g, 0.072, -11))


@sound('cast_sorcery', 3, 0.12, 'a sorcery cast: a slower, deeper whoosh + a singing bowl', 'Casting')
def _(r, v):
    b = tone([BOWL_INO, BOWL_SUZY, BOWL_INO][v], [D5, A4, D5][v], 0.24, 0.16)
    return mix(0.32, (whoosh(v + 2, 0.22, -4), 0, -1), (b, 0.12, -5))


@sound('cast_planeswalker', 3, 0.12, 'a planeswalker cast: a whoosh into a swelling bowl + a harp note', 'Casting')
def _(r, v):
    sw = bowl_swell(BOWL_SUZY, D5, 0.16)
    b = tone(BOWL_SUZY, D5, 0.28, 0.2)
    return mix(0.42, (whoosh(v, 0.2, -2), 0, -1), (sw, 0.0, -12), (b, 0.15, -6), (note('harp', [A5, F5, A5][v], 0.24, 0.15), 0.18, -6))


@sound('ability', 4, 0.08, 'an ability activated: a click + a small glockenspiel note', 'Casting')
def _(r, v):
    return mix(0.18, (tick(v), 0, -2), (note('glock', [A6, D7, F6, A6][v], 0.16, 0.045), 0.003, -4), (air(v, 0.1, 2500, 9000), 0.0, -14))


@sound('resolve', 4, 0.08, 'your spell resolves: a soft clean confirm (a harp dyad)', 'Casting')
def _(r, v):
    a, b = [(D5, A5), (A4, D5), (D5, A5), (F5, A5)][v]
    return mix(0.24, (tick(v + 2), 0, -14), (note('harp', a, 0.22, 0.14), 0.003, -1), (note('harp', b, 0.22, 0.14), 0.014 + 0.003 * v, -3))


@sound('token', 4, 0.10, 'a token created: a small pop + a music-box sparkle', 'Arrivals')
def _(r, v):
    pop = take(['fs/447910', 'fs/235264', 'fs/447910', 'fs/235264'][v], None, 0.06, pre=0.001, thr=-14, fo=0.03)
    pop = hp(tape(pop, [3, 5, 1, 7][v]), 400)
    sp = tone('218459', [A6, E6, G6, A6][v], 0.16, 0.06)
    return mix(0.2, (pop, 0, -2), (sp, 0.028, -8))


@sound('treasure', 3, 0.08, 'a Treasure created: a real coin set down', 'Arrivals')
def _(r, v):
    if v == 0:
        c = take('fs/350876', None, 0.18, pre=0.001, thr=-20)
    elif v == 1:
        c = take('fs/17502', 0.255, 0.22, pre=0.003)
    else:
        c = take('fs/630018', 0.115, 0.22, pre=0.003)
    return mix(0.24, (lp(hp(c, 600), 11000), 0, 0))


@sound('counter_add', 4, 0.05, 'a counter added: two soft wooden ticks, rising', 'Arrivals')
def _(r, v):
    a, b = [(A5, D6), (D6, E6), (A5, D6), (F5, A5)][v]
    return mix(0.14, (note('marimba', a, 0.06, 0.02), 0, -2), (note('marimba', b, 0.08, 0.025), 0.045 + 0.003 * v, 0))


@sound('counter_remove', 4, 0.05, 'a counter removed: two soft wooden ticks, falling', 'Arrivals')
def _(r, v):
    a, b = [(D6, A5), (E6, D6), (D6, A5), (A5, F5)][v]
    return mix(0.14, (note('marimba', a, 0.06, 0.02), 0, 0), (note('marimba', b, 0.08, 0.025), 0.045 + 0.003 * v, -2))


@sound('loyalty', 3, 0.10, 'a loyalty ability: a cloth breath + a bowl and a harp note', 'Casting')
def _(r, v):
    cl = take(['fs/496188', 'fs/494797', 'fs/496188'][v], None, 0.14, pre=0.02, thr=-14)
    return mix(0.28, (hp(cl, 400), 0, -2), (tone(BOWL_SUZY, [D5, D5, A4][v], 0.26, 0.14), 0.05, -6), (note('harp', [D6, A5, D6][v], 0.2, 0.12), 0.06, -4))


# ===== combat
@sound('attack', 3, 0.10, 'attackers declared: a forward blade swish + a faint leather creak and steel', 'Combat')
def _(r, v):
    sw = whoosh([1, 2, 0][v], 0.22, -1)
    lea = take(['rpg/clothBelt', 'rpg/handleSmallLeather2', 'rpg/clothBelt2'][v], None, 0.14, pre=0.01, thr=-14)
    st = ring(v + 1, 0.22)
    return mix(0.3, (sw, 0, 0), (lp(hp(lea, 900), 8000), 0.01, -12), (st, 0.06, -17))


@sound('block', 3, 0.08, 'a block: a shield takes it - a clean knock on wood and metal', 'Combat')
def _(r, v):
    sh = take('fs/370203', None, 0.18, pre=0.002, thr=-16)
    kn = take(['rpg/bookPlace1', 'rpg/bookPlace3', 'rpg/doorClose_4'][v], None, 0.14, pre=0.002, thr=-14)
    return mix(0.22, (hp(sh, 250), 0, [-2, -4, -3][v]), (hp(kn, 200), 0.0, -3))


def _hit(r, v, w):
    """A mild, clean slash (w = weight 0..1). The blade: a real knife slice / sword swing; at the cut a soft leather or
    cloth contact (never a thud) and a faint steel ring; heavier = a longer swing, a fuller contact, a longer ring."""
    sw = blade(v, 0.24 + 0.12 * w, which=[0, 1, 2, 4][v] if w < 0.4 else ([1, 0, 4, 2][v] if w < 0.7 else [2, 3, 4][v % 3]))
    e = smooth_env(sw, 4)
    cut = float(np.argmax(e[:int(0.2 * SR)])) / SR - 0.004 + gap_jitter(r, 0.002)   # contact at the blade's loudest moment
    body = take(['rpg/dropLeather', 'rpg/handleSmallLeather', 'rpg/cloth1', 'rpg/cloth2'][v % 4], None, 0.12 + 0.06 * w, pre=0.002, thr=-12)
    body = eq(hp(body, 160 - 40 * w), [(1200, 2, 1.2)])
    st = ring(v, 0.2 + 0.2 * w)
    layers = [(sw, 0, 0), (body, cut, -9 + 4 * w), (st, cut + 0.004, -19 + 4 * w)]
    if w > 0.7:
        sw2 = blade(v + 1, 0.3, which=[0, 1, 0][v % 3])
        layers.append((sw2, 0.012, -7))
    return mix(0.24 + 0.14 * w, *layers)


@sound('hit_light', 4, 0.09, 'light damage (1-2): a quick, light slash', 'Damage and life')
def _(r, v):
    return _hit(r, v, 0.0)


@sound('hit_medium', 4, 0.10, 'medium damage (3-6): a fuller slash with a brighter ring', 'Damage and life')
def _(r, v):
    return _hit(r, v, 0.5)


@sound('hit_heavy', 3, 0.11, 'heavy damage (7+): a longer, wider slash with leather under the cut', 'Damage and life')
def _(r, v):
    return _hit(r, v, 1.0)


@sound('life_gain', 3, 0.14, 'life gained: a rising harp G-B-D, a struck crystal bowl, crystal dust over a swelling bowl', 'Damage and life')
def _(r, v):
    notes = [(G5, B5, D6), (D5, G5, B5, D6), (G5, B5, D6)][v]
    step = [0.06, 0.05, 0.065][v]
    L = [(bowl_swell(BOWL_SUZY, D5, 0.12), 0.0, -16)]
    for i, m in enumerate(notes):
        L.append((note('harp', m, 0.42, 0.25), step * i, -3 + 2 * i / max(1, len(notes) - 1)))
    last = step * (len(notes) - 1)
    L.append((tone(['150454', '549900', '150453'][v], [G6, A6, G6][v], 0.34, 0.16), last + 0.004, -9))
    L.append((glass_dust(r, 0.2, 3, [D7, G7, A7, B6 + 12], rising=True), last + 0.05, -14))
    return mix(0.56, *L)


@sound('life_loss', 3, 0.10, 'life lost (no damage): a soft, muted falling minor third on wood', 'Damage and life')
def _(r, v):
    a, b = [(C5, A4), (D5, B4), (F5, D5)][v]
    return mix(0.38, (note('marimba', a, 0.2, 0.09), 0, -1), (note('marimba', b, 0.26, 0.11), 0.115, -1),
               (lp(note('harp', a - 12, 0.2, 0.1), 2500), 0, -12), (lp(note('harp', b - 12, 0.25, 0.12), 2500), 0.115, -12))


@sound('destroy', 3, 0.08, 'your permanent destroyed: a dry crack and a little crumble', 'Losses')
def _(r, v):
    cr = [take('fs/183453', None, 0.18, pre=0.002, thr=-10), take('fs/183451', 1.0, 0.18, pre=0.002),
          take('fs/364699', None, 0.14, pre=0.002, thr=-12)][v]
    cru = take('fs/262118', None, 0.2, pre=0.002, thr=-10)
    dust = take('fs/326304', 1.0 + 0.3 * v, 0.18, pre=0.0, fo=0.12)
    return mix(0.24, (hp(cr, 350), 0, 0), (hp(cru, 400), 0.02, -9), (sw(bp(dust, 2500, 9000), 0.3), 0.03, -16))


@sound('exile', 3, 0.14, 'your permanent exiled: an airy glass shimmer that lifts away and dissolves', 'Losses')
def _(r, v):
    sh = glass_dust(r, 0.3, 5, [A6, D7, E7, G7, A7], rising=True, tau=0.06)
    g = tone('549899', [A7, G7, E7][v], 0.3, 0.14)
    a = air(v + 1, 0.32, 1500, 10000)
    x = mix(0.38, (sh, 0.03, -3), (a, 0, -6), (g, 0.01, -8))
    return thin(x, 300, 5000, 0.08)


@sound('dies', 3, 0.12, 'your creature dies: a soft low fall, a sagging string and a little dust', 'Losses')
def _(r, v):
    body = take(['rpg/dropLeather', 'rpg/cloth3', 'rpg/bookClose'][v], None, 0.2, pre=0.003, thr=-12)
    body = eq(hp(body, 110), [(900, 2, 1.0)])
    st = glide(note('harp', [A3, D4, A3][v], 0.42, 0.2), -2.5)
    dust = take('fs/326304', 2.0 + 0.4 * v, 0.24, pre=0.0, fo=0.14)
    return mix(0.4, (body, 0, -2), (lp(st, 3500), 0.0, -5), (sw(bp(dust, 2500, 9000), 0.3), 0.06, -15))


@sound('equip', 4, 0.08, 'equip: a leather strap pulled + a buckle clink', 'Combat')
def _(r, v):
    strap = take(['rpg/clothBelt', 'rpg/handleSmallLeather2', 'rpg/clothBelt2', 'rpg/handleSmallLeather'][v], None, 0.1, pre=0.01, thr=-14)
    buckle = [take('fs/649853', None, 0.14, pre=0.002, thr=-14), take('rpg/beltHandle1', None, 0.14, pre=0.002, thr=-14),
              take('rpg/metalLatch', None, 0.14, pre=0.002, thr=-14), take('fs/331719', None, 0.14, pre=0.002, thr=-14)][v]
    return mix(0.24, (lp(hp(strap, 500), 9000), 0, -5), (lp(hp(buckle, 900), 8500), 0.06, -1))


# ===== turn flow and attention cues
@sound('turn_start', 3, 0.12, 'your turn: a gentle bell phrase A -> D (glockenspiel and tubular bell)', 'Turn flow')
def _(r, v):
    if v == 2:
        a, d = note('harp', A4, 0.3, 0.2), note('harp', D5, 0.42, 0.3)
    else:
        a, d = note('glock', A5, 0.32, 0.14), note('glock', D6, 0.44, 0.2)
    bell = note('tubular', [D5, D5, D4][v], 0.42, 0.22)
    return mix(0.56, (a, 0, -2), (d, 0.14 + gap_jitter(r), 0), (lp(bell, 5000), 0.14, -9))


@sound('turn_end', 3, 0.10, 'turn ends / draw game: D -> A, falling (harp or muted marimba)', 'Turn flow')
def _(r, v):
    if v == 1:                                                                     # the same fall on muted marimba
        return mix(0.3, (note('marimba', D5, 0.16, 0.07), 0, 0), (note('marimba', A4, 0.22, 0.09), 0.09, -1))
    lo = 12 if v == 2 else 0                                                       # v3: an octave lower, other strings
    return mix(0.3, (note('harp', D5 - lo, 0.16, 0.1), 0, 0), (note('harp', A4 - lo, 0.22, 0.13), 0.09, -1))


@sound('priority', 3, 0.06, 'the table waits for you: a barely-there click + glint', 'Turn flow')
def _(r, v):
    return mix(0.14, (tick(v + 3), 0, -1), (tone('549899', [A7, E7, A7][v], 0.12, 0.035), 0.002, -6))


@sound('warn', 3, 0.08, 'a warning / notice: two quick taps on a marimba bar, a glockenspiel edge on top', 'Turn flow')
def _(r, v):
    pa, pb = [(None, None), ('373586', '373580'), ('373586', None)][v]               # different marimba bars per variant
    t2 = 0.12 - 0.01 * v
    return mix(0.3, (note('marimba', D5, 0.14, 0.05, prefer=pa), 0, 0), (note('marimba', F5, 0.14, 0.05, prefer=pb), t2, 0),
               (note('glock', D6, 0.12, 0.04), 0.001, -9), (note('glock', F6, 0.12, 0.04), t2 + 0.001, -9),
               (tick(v), 0, -10), (tick(v + 1), t2, -10))


@sound('target_lock', 4, 0.06, 'a target picked: a crisp switch click + a glass glint', 'Turn flow')
def _(r, v):
    return mix(0.16, (tick([1, 3, 1, 4][v]), 0, 0), (tone('549899', [A7, G7, E7, A7][v], 0.14, 0.04), 0.002, -8))


@sound('coin', 3, 0.08, 'a coin flip: a real coin flicked, spinning and landing', 'Table')
def _(r, v):
    if v == 0:
        x = take('fs/17502', 0.24, 0.5, pre=0.004, fo=0.12)
    elif v == 1:
        x = take('fs/630018', 0.10, 0.5, pre=0.004, fo=0.12)
    else:
        x = mix(0.5, (take('rpg/handleCoins2', None, 0.12, pre=0.002, thr=-14), 0, -6), (take('fs/350876', None, 0.18, pre=0.001, thr=-20), 0.16, 0),
                (take('fs/343462', None, 0.14, pre=0.001, thr=-20), 0.30, -6))
    return mix(0.5, (lp(hp(x, 500), 11000), 0, 0))


@sound('dice', 3, 0.07, 'a die roll: a real die tumbling to rest', 'Table')
def _(r, v):
    x = take(['casino/die-throw-1', 'casino/die-throw-4', 'casino/die-throw-2'][v], None, 0.42, pre=0.003, thr=-16, fo=0.1)
    return mix(0.42, (eq(hp(x, 300), [(2800, 5, 1.4), (6000, 2, 1.0)]), 0, 0))


@sound('heartbeat', 2, 0.03, 'low life (optional): a soft heartbeat (a real one)', 'Turn flow')
def _(r, v):
    x = take(['fs/22440', 'fs/22417'][v], None, 0.4, pre=0.004, thr=-20, fo=0.08)
    return mix(0.4, (lp(x, 300), 0, 0))


@sound('victory', 2, 0.14, 'you win: a rising harp arpeggio to D, a tubular bell, a horn swell and glockenspiel', 'Game over')
def _(r, v):
    notes = [D4, F4, A4, D5, F5] if v == 0 else [A3, D4, E4, A4, D5]
    L = []
    for i, m in enumerate(notes):
        L.append((note('harp', m, 1.1, 0.5), 0.075 * i + gap_jitter(r, 0.003), -4))
    last = 0.075 * (len(notes) - 1)
    hr = sw(note('horn', D4 if v == 0 else A3, 1.0, 0.6), 0.35)
    L += [(hr, last - 0.1, -10), (note('tubular', D5, 1.0, 0.45), last + 0.02, -10),
          (note('glock', D6 if v == 0 else A6, 0.8, 0.35), last + 0.06, -12), (tone('549900', A6, 0.6, 0.25), last + 0.1, -18)]
    return mix(1.5, *L)


@sound('defeat', 2, 0.14, 'you lose: a slow falling harp line (D-C-A or A-G-D) over a soft low gong and horn', 'Game over')
def _(r, v):
    L = [(lp(tone('369428', D4, 1.5, 0.7), 2500), 0, -6)]
    for i, m in enumerate([D5, C5, A4] if v == 0 else [A4, G4, D4]):
        L.append((note('harp', m, 0.9, 0.45), 0.12 + 0.28 * i, -3))
    hr = sw(note('horn', D3, 1.1, 0.7, prefer=None if v == 0 else '373261'), 0.4)
    L.append((lp(hr, 1800), 0.2, -9))
    return mix(1.5, *L)


# ===== commander entrance: one short stinger per colour
@sound('cmd_boom', 3, 0.12, '(spare) a commander arrives: a drawn breath of air + a soft low drum', 'Commander stingers')
def _(r, v):
    br = sw(air(v, 0.3, 300, 6000), 0.9, 1.5)
    dr = take(['impact/impactSoft_heavy_001', 'impact/impactSoft_heavy_003', 'impact/impactPlate_light_001'][v], None, 0.3, pre=0.002, thr=-14)
    kn = take('rpg/bookPlace2', None, 0.12, pre=0.002, thr=-14)
    return mix(0.6, (br, 0, -6), (hp(dr, 60), 0.27, 0), (hp(kn, 250), 0.27, -10))


@sound('cmd_W', 3, 0.14, 'a white commander: a singing bowl, bright air and rising glockenspiel glints', 'Commander stingers')
def _(r, v):
    L = [(tone([BOWL_SUZY, BOWL_INO, BOWL_TPK][v], [A4, A4, A5][v], 0.9, 0.5), 0, -4), (air(v, 0.6, 2000, 10000), 0, -7)]
    for i, m in enumerate([A6, D7, E7] if v != 1 else [D7, E7, A7]):
        L.append((note('glock', m, 0.4, 0.16), 0.08 + 0.09 * i, -6 - 2 * i))
    return mix(0.9, *L)


@sound('cmd_U', 3, 0.14, 'a blue commander: a singing bowl + falling water drops', 'Commander stingers')
def _(r, v):
    L = [(tone([BOWL_SUZY, BOWL_INO, BOWL_TPK][v], [D5, D5, A5][v], 0.9, 0.5), 0, -3)]
    keys = ['fs/348022', 'fs/165206', 'fs/174718', 'fs/348022', 'fs/273870']
    for i in range(5):
        d = hp(take(keys[(i + v) % 5], None, 0.12, pre=0.002, thr=-14), 450)
        L.append((d, 0.05 + 0.12 * i + 0.01 * ((i * 7 + v) % 3), -1 - 2.0 * i))
    return mix(0.9, *L)


@sound('cmd_B', 3, 0.14, 'a black commander: a dark low horn, a soft gong and a slow dark bubble', 'Commander stingers')
def _(r, v):
    hr = sw(note('horn', D3, 0.85, 0.5, prefer=[None, '373261', None][v]), 0.35)
    g = lp(tone('369428', [D4, A4, A4][v], 0.9, 0.5), 2500)
    bub = lp(tape(take(['fs/235264', 'fs/235264', 'fs/447910'][v], None, 0.2, pre=0.002, thr=-18), [-8, -6, -10][v]), 2500)
    return mix(0.9, (lp(hr, 2000), 0, -3), (g, 0.05, -6), (bub, 0.3 + 0.05 * v, -8))


@sound('cmd_R', 3, 0.12, 'a red commander: a horn call (A -> D or D -> A) + crackling embers and a soft drum', 'Commander stingers')
def _(r, v):
    m1, m2 = [(A3, D4), (D3, A3), (A3, D4)][v]
    h1 = note('horn', m1, 0.3, 0.2)
    h2 = sw(note('horn', m2, 0.6, 0.35, prefer='373261' if v == 2 else None), 0.2)
    emb = take(['fs/714566', 'fs/714566', 'fs/188038'][v], [0.2, 0.9, 0.4][v], 0.7, pre=0.0, fo=0.3)
    dr = take(['impact/impactSoft_heavy_002', 'impact/impactSoft_heavy_001', 'impact/impactSoft_heavy_003'][v], None, 0.25, pre=0.002, thr=-14)
    return mix(0.9, (lp(h1, 3000), 0, -4), (lp(h2, 3000), 0.18, -2), (hp(emb, 900), 0.02, -6), (hp(dr, 60), 0.0, -6))


@sound('cmd_G', 3, 0.12, 'a green commander: hollow wood knocks, a soft horn and leaves', 'Commander stingers')
def _(r, v):
    k1, k2 = note('marimba', [D4, E4, D4][v], 0.2, 0.07), note('marimba', [A4, A4, F4][v], 0.2, 0.06)
    hr = sw(note('horn', D4, 0.75, 0.4), 0.35)
    leaf = take(['fs/106131', 'fs/235754', 'fs/235755'][v], None, 0.6, pre=0.01, thr=-10, fo=0.3)
    return mix(0.9, (k1, 0, -3), (k2, 0.16, -5), (lp(hr, 2500), 0.03, -8), (hp(leaf, 1500), 0.03, -6))


@sound('cmd_C', 3, 0.14, 'a colourless commander: a stone click + two singing bowls (D, A)', 'Commander stingers')
def _(r, v):
    st = take(['fs/319226', 'fs/319228', 'fs/262118'][v], None, 0.08, pre=0.001, thr=-12)
    b1, b2 = [(BOWL_SUZY, BOWL_TPK), (BOWL_INO, BOWL_TPK), (BOWL_TPK, BOWL_SUZY)][v]
    return mix(0.9, (hp(st, 500), 0, -6), (tone(b1, D5, 0.9, 0.5), 0.01, -3), (tone(b2, A5, 0.8, 0.4), 0.12, -7))


# ---------------------------------------------------------------- finishing
# Per sound: (max length s, level dB vs the -30 LUFS target, high-pass Hz) - the R10 levels (approved), R11 lengths.
SOFT_DEFAULT = (0.25, 0.0, 160)
SOFT = {
    'ui_click': (0.06, -9, 400), 'ui_hover': (0.05, -13, 800), 'ui_open': (0.15, -10, 400), 'ui_confirm': (0.24, -8, 300),
    'shuffle': (0.8, -2, 300), 'tap': (0.1, -6, 400), 'untap': (0.08, -7, 500), 'draw': (0.17, -3, 380), 'peek': (0.25, -3, 400),
    'discard': (0.24, -2, 300),
    'land_W': (0.32, -2, 200), 'land_U': (0.3, -2, 200), 'land_B': (0.3, -2, 150), 'land_R': (0.3, -2, 200),
    'land_G': (0.3, -2, 180), 'land_C': (0.22, -2, 200),
    'enter_creature': (0.32, -1, 140), 'enter_artifact': (0.24, -2, 200), 'enter_enchantment': (0.34, -2, 200),
    'enter_planeswalker': (0.44, -1, 160),
    'cast_creature': (0.3, 0, 140), 'cast_enchantment': (0.32, 0, 200), 'cast_planeswalker': (0.42, 0, 160),
    'cast_instant': (0.22, 0, 250), 'cast_sorcery': (0.32, 0, 160), 'cast_artifact': (0.28, 0, 200),
    'resolve': (0.24, -2, 150), 'ability': (0.18, -3, 250), 'token': (0.2, -1, 250), 'treasure': (0.24, -1, 500),
    'hit_light': (0.24, 0.5, 250), 'hit_medium': (0.31, 1, 220), 'hit_heavy': (0.38, 1.5, 180),
    'attack': (0.3, 1, 200), 'block': (0.22, 1, 200), 'warn': (0.3, 1, 200), 'priority': (0.14, -6, 300),
    'turn_start': (0.56, 0, 150), 'turn_end': (0.3, -4, 200), 'target_lock': (0.16, -3, 300),
    'life_gain': (0.56, 1, 180), 'life_loss': (0.38, -1, 160), 'counter_add': (0.14, -4, 300), 'counter_remove': (0.14, -4, 300),
    'exile': (0.38, -1, 300), 'dies': (0.4, 0, 110), 'destroy': (0.24, -1, 250), 'equip': (0.24, 0, 400),
    'coin': (0.5, -1, 500), 'dice': (0.42, -1, 220),
    'heartbeat': (0.4, -4, 35), 'victory': (1.5, 3, 110), 'defeat': (1.5, 3, 70),
    'cmd_W': (0.9, 1, 150), 'cmd_U': (0.9, 1, 150), 'cmd_B': (0.9, 1, 70), 'cmd_R': (0.9, 1, 120), 'cmd_G': (0.9, 1, 120),
    'cmd_C': (0.9, 1, 150), 'cmd_boom': (0.6, -2, 60),
}
# extra top-end roll-off for the brightest recordings (fizz above 8 kHz is not detail at these levels)
TOP = {'untap': 9000, 'equip': 9500, 'destroy': 10000, 'coin': 10000, 'draw': 11000, 'ui_hover': 10000, 'cast_artifact': 11000}
TARGET_LUFS = -30.0
CEIL_DB = -13.4            # pre-encode ceiling; the decoded file is then checked against DECODED_MAX_DB
DECODED_MAX_DB = -12.5


def finish(x, name, spec):
    mx, lvl, hpf = SOFT.get(name, SOFT_DEFAULT)
    # gentle: tame the low end, no harsh top (shelf -3 dB above 9 kHz, 15 kHz low-pass), keep the 1-6 kHz detail
    x = fft_filter(x, lp=TOP.get(name, 14000), hp=hpf, order=2, shelf=[(8000, -4.0, 'high')])
    x = fade(x, 0.0005, 0.0)
    wet = np.convolve(x, room())[:len(x) + len(room()) - 1] if len(x) < 4096 else fft_conv(x, room())
    x = np.concatenate([x, np.zeros(len(wet) - len(x))]) + spec['room'] * wet
    # trim the silent tail, cap the length, no DC, smooth ending
    e = smooth_env(x, 5)
    idx = np.where(e > e.max() * db(-52))[0]
    x = x[:min(len(x), (idx[-1] if len(idx) else len(x)) + int(0.01 * SR))]
    x = x[:int(mx * SR)]
    x = x - np.mean(x)
    x = fade(x, 0.0005, min(0.06, len(x) / SR * 0.3))
    ceil = db(CEIL_DB)
    target = TARGET_LUFS + lvl
    for _ in range(3):                              # normalise -> limit the transient (smooth, 40 ms release)
        x = x * db(target - loudness_400ms(x))
        if np.max(np.abs(x)) > ceil:
            x = limiter(x, ceil, 6.0, 0.04)
    for _ in range(3):                              # very peaky recordings (a die, a coin, a card tap): a faster, deeper
        x = x * db(target - loudness_400ms(x))      # limiter on the first milliseconds of the spike only
        if np.max(np.abs(x)) <= ceil * 1.001:
            break
        x = limiter(x, ceil, 12.0, 0.012)
    pk = np.max(np.abs(x))
    if pk > ceil:
        x *= ceil / pk
    return x


def limiter(x, ceil, max_db, release, look=0.0012):
    """Transparent lookahead peak limiter (gain riding, never clipping): gain <= ceil/|x| around each peak, a
    raised-cosine attack over the lookahead, an exponential release; at most max_db of reduction."""
    from numpy.lib.stride_tricks import sliding_window_view
    need = np.clip(ceil / np.maximum(np.abs(x), 1e-12), db(-max_db), 1.0)
    w = max(1, int(look * SR))
    g = sliding_window_view(np.concatenate([np.ones(w), need, np.ones(w)]), 2 * w + 1).min(axis=1)
    k = np.hanning(w + 2)[1:-1]
    k /= k.sum()
    g = np.minimum(g, np.convolve(np.concatenate([np.ones(w), g, np.ones(w)]), k, 'same')[w:-w])
    a = 1 - np.exp(-1 / (release * SR))
    out = g.copy()
    for i in range(1, len(out)):
        out[i] = min(g[i], out[i - 1] + (1 - out[i - 1]) * a)
    return x * out


def fft_conv(x, ir):
    n = len(x) + len(ir) - 1
    N = 1 << int(np.ceil(np.log2(n)))
    return np.fft.irfft(np.fft.rfft(x, N) * np.fft.rfft(ir, N), N)[:n]


def decode_file(p):
    r = subprocess.run([ffmpeg(), '-hide_banner', '-loglevel', 'error', '-i', p, '-f', 'f32le', '-ac', '1', '-ar', str(SR), '-'],
                       capture_output=True, check=True)
    return np.frombuffer(r.stdout, dtype='<f4').astype(float)


def render(names=None):
    os.makedirs(OUT, exist_ok=True)
    manifest_path = os.path.join(OUT, 'manifest.json')
    manifest = {}
    if os.path.exists(manifest_path):
        with open(manifest_path) as f:
            manifest = json.load(f).get('sounds', {})
    total = 0
    for name, spec in S.items():
        if names and name not in names:
            continue
        for v in range(spec['variants']):
            rng = np.random.default_rng(sum(map(ord, name)) * 131 + v * 7919 + 11)      # +11: the R11 palette
            x = finish(spec['fn'](rng, v), name, spec)
            out = os.path.join(OUT, f'{name}_{v + 1}.ogg')
            for attempt in range(4):                       # keep decoded peaks under the ceiling (codec overshoot)
                wav = os.path.join(OUT, f'{name}_{v + 1}.wav')
                write_wav(wav, x)
                encode(wav, out, quality=6)
                pk = 20 * np.log10(np.max(np.abs(decode_file(out))) + 1e-12)
                if pk <= DECODED_MAX_DB:
                    break
                x = x * db(DECODED_MAX_DB - pk - 0.2)
            total += os.path.getsize(out)
            print(f'{name:18s} v{v + 1} {len(x) / SR:4.2f}s  loud {loudness_400ms(x):6.1f}  peak(decoded) {pk:6.1f} dBFS')
        manifest[name] = {'v': spec['variants'], 'ext': 'ogg', 'gain': 0}
    with open(manifest_path, 'w') as f:
        json.dump({'note': 'Sound effects built from real CC0 recordings by tools/audio/render_sfx_samples.py (R11 "recorded" palette: '
                           'cards, blades, leather, water, wood, stone and tuned instruments - harp, glockenspiel, marimba, bells, '
                           'singing bowls and glass - in D Dorian; sources and licences in tools/audio/SOURCES.md); each normalised '
                           'to about -30 LUFS (UI quieter), decoded peaks <= -12.5 dBFS. gain = extra dB applied by the app.',
                   'sounds': dict(sorted(manifest.items())), 'rev': time.strftime('%Y%m%d%H%M%S')}, f, indent=1)
    print(f'wrote {OUT} ({total / 1024:.0f} KiB this run)')


def used_sources():
    """Render every sound into memory (no files) and return the set of source keys used."""
    for name, spec in S.items():
        for v in range(spec['variants']):
            spec['fn'](np.random.default_rng(v), v)
    room()
    return sorted(USED)


def descriptions():
    return {k: (v['group'], v['desc']) for k, v in S.items()}


if __name__ == '__main__':
    if '--list-used' in sys.argv:
        for k in used_sources():
            print(k, os.path.relpath(path_of(k), SRC))
    else:
        render(set(a for a in sys.argv[1:] if not a.startswith('-')) or None)

# Renders Proliferate's original music (procedural composition + synthesis, no samples) into
# bridge/web/app/assets/music/. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
#   python tools/audio/render_music.py [battle] [menu] [tension]
# battle  : D Dorian/Phrygian, 96 BPM, taiko groove, low string drone + ostinato, formant "choir" pads,
#           a chanted motif; sections intro / A / B / breakdown / A' ; loops seamlessly (60 bars, 2:30).
# menu    : the same motif, 80 BPM, ambient: choir pads, plucked arpeggios, soft frame drum (40 bars, 2:00).
# tension : 104 BPM Phrygian variant for low-life moments (24 bars).
# Each file loops exactly: reverb tails and note releases past the end are folded back onto the start.
import json
import os
import sys
import time

import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
from dsp import SR, additive, convolve, encode, exp_env, fft_filter, loudness_lufs, make_ir, n_samples, write_wav

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
OUT = os.path.join(ROOT, 'bridge', 'web', 'app', 'assets', 'music')
TARGET_LUFS = -16.0


def midi_f(m):
    return 440.0 * 2 ** ((m - 69) / 12)


# ---------------------------------------------------------------- instruments (mono renders, cached)
VOWELS = {   # formant centre (Hz), bandwidth (Hz), gain - male/alto-ish "choir" colours
    'ah': [(730, 90, 1.0), (1090, 110, 0.55), (2440, 170, 0.22), (3300, 250, 0.08)],
    'oh': [(500, 80, 1.0), (850, 100, 0.5), (2500, 170, 0.12), (3300, 250, 0.05)],
    'oo': [(330, 70, 1.0), (750, 100, 0.3), (2400, 170, 0.07), (3200, 250, 0.03)],
    'eh': [(560, 80, 1.0), (1700, 120, 0.45), (2550, 170, 0.2), (3400, 250, 0.08)],
}
_cache = {}


def env_asr(n, a, r, curve=1.6):
    e = np.ones(n)
    na, nr = min(n, n_samples(a)), min(n, n_samples(r))
    if na: e[:na] = np.linspace(0, 1, na) ** curve
    if nr: e[-nr:] *= np.linspace(1, 0, nr) ** 2
    return e


def choir_voice(m, dur, vowel, rng, vib=0.13):
    f0 = midi_f(m)
    forms = VOWELS[vowel]

    def amp(fr):
        a = 0.015 * np.ones_like(fr)
        for fc, bw, g in forms:
            a = a + g * np.exp(-0.5 * ((fr - fc) / bw) ** 2)
        return a * (f0 / fr) ** 0.35
    n = n_samples(dur)
    t = np.arange(n) / SR
    drift = 1 + 0.0012 * np.sin(2 * np.pi * rng.uniform(0.1, 0.3) * t + rng.uniform(0, 6))   # slow, human pitch drift
    x = additive(f0 * 2 ** (rng.uniform(-7, 7) / 1200), dur, amp, vib_rate=rng.uniform(4.6, 5.6), vib_depth=vib,
                 vib_delay=0.5, max_f=4200, phases=rng.uniform(0, 6.28, 16), drift=drift)
    # breath: a little noise shaped by the first two formants
    br = rng.standard_normal(n)
    br = fft_filter(br, lp=forms[1][0] * 1.4, hp=forms[0][0] * 0.7, order=2) * 0.02
    return x + br


def choir(m, dur, vowel, seed, voices=3, a=0.35, r=0.9, vib=0.13):
    """Small ensemble on one pitch -> stereo (n, 2). Cached by (pitch, vowel, length)."""
    key = ('choir', m, vowel, round(dur, 2), seed % 4, voices)
    if key in _cache:
        return _cache[key]
    rng = np.random.default_rng(1000 + m * 13 + seed % 4)
    n = n_samples(dur + r)
    out = np.zeros((n, 2))
    for v in range(voices):
        x = choir_voice(m, dur + r, vowel, rng, vib) * env_asr(n, a * rng.uniform(0.8, 1.2), r)
        pan = (v / max(1, voices - 1)) * 1.4 - 0.7 if voices > 1 else 0
        out[:, 0] += x * np.cos((pan + 1) * np.pi / 4)
        out[:, 1] += x * np.sin((pan + 1) * np.pi / 4)
    out /= voices
    _cache[key] = out
    return out


def saw_ens(m, dur, lp, voices=2, a=0.4, r=1.0, seed=0, bright=1.0):
    """Low strings/brass: detuned saw ensemble (additive, band-limited) -> stereo."""
    key = ('saw', m, round(dur, 2), lp, voices, seed % 3, bright)
    if key in _cache:
        return _cache[key]
    rng = np.random.default_rng(77 + m + seed % 3)
    f0 = midi_f(m)
    n = n_samples(dur + r)
    out = np.zeros((n, 2))
    for v in range(voices):
        det = 2 ** ((v - (voices - 1) / 2) * 9 / 1200)
        x = additive(f0 * det, dur + r, lambda fr: (f0 / fr) ** (1.0 / bright) / (1 + (fr / lp) ** 4), max_f=lp * 2.2,
                     vib_rate=rng.uniform(4, 5.5), vib_depth=0.05, vib_delay=0.8, phases=rng.uniform(0, 6.28, 16))
        x *= env_asr(n, a, r)
        pan = (v / max(1, voices - 1)) * 1.0 - 0.5 if voices > 1 else 0
        out[:, 0] += x * np.cos((pan + 1) * np.pi / 4)
        out[:, 1] += x * np.sin((pan + 1) * np.pi / 4)
    out /= voices
    _cache[key] = out
    return out


def stacc(m, seed):
    """Staccato low string note (ostinato)."""
    key = ('stacc', m, seed % 3)
    if key in _cache:
        return _cache[key]
    rng = np.random.default_rng(300 + m + seed % 3)
    f0 = midi_f(m)
    dur = 0.32
    x = additive(f0 * 2 ** (rng.uniform(-4, 4) / 1200), dur, lambda fr: (f0 / fr) * (1 / (1 + (fr / 1300) ** 3)), max_f=3500,
                 phases=rng.uniform(0, 6.28, 16))
    n = len(x)
    env = np.minimum(1, np.arange(n) / n_samples(0.008)) * np.exp(-np.arange(n) / n_samples(0.09))
    bow = fft_filter(rng.standard_normal(n), lp=2500, hp=500) * np.exp(-np.arange(n) / n_samples(0.02)) * 0.04
    x = x * env + bow
    _cache[key] = x
    return x


def pluck(m, seed, dur=2.2):
    """Harp-like pluck: each harmonic decays faster than the one below."""
    key = ('pluck', m, seed % 3)
    if key in _cache:
        return _cache[key]
    rng = np.random.default_rng(500 + m + seed % 3)
    f0 = midi_f(m)
    n = n_samples(dur)
    t = np.arange(n) / SR
    x = np.zeros(n)
    for k in range(1, int(5000 / f0) + 1):
        tau = 1.4 / (1 + 0.55 * (k - 1))
        x += (1 / k ** 1.4) * np.sin(2 * np.pi * f0 * k * (1 + 0.0004 * k) * t + rng.uniform(0, 6)) * np.exp(-t / tau)
    x *= np.minimum(1, t / 0.003)
    _cache[key] = x
    return x


def drum(kind, seed):
    """Taiko (big), mid drum, frame/rim click, shaker. Several seeded variants each."""
    key = ('drum', kind, seed % 4)
    if key in _cache:
        return _cache[key]
    rng = np.random.default_rng({'big': 1, 'mid': 2, 'rim': 3, 'shk': 4, 'frame': 5}[kind] * 100 + seed % 4)
    if kind == 'big':
        dur = 1.3
        t = np.arange(n_samples(dur)) / SR
        f = 54 + 46 * np.exp(-t / 0.05) * rng.uniform(0.95, 1.05)
        body = np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-t / 0.42)
        over = sum(a * np.sin(2 * np.pi * r * np.cumsum(f) / SR + rng.uniform(0, 6)) * np.exp(-t / d)
                   for r, a, d in ((1.59, 0.25, 0.12), (2.14, 0.14, 0.08), (2.65, 0.08, 0.05)))
        hit = fft_filter(rng.standard_normal(len(t)), lp=1600, hp=150, order=2) * np.exp(-t / 0.02) * 0.9
        x = np.tanh(1.4 * (body + over + hit)) / np.tanh(1.4)
    elif kind == 'mid':
        dur = 0.7
        t = np.arange(n_samples(dur)) / SR
        f = 125 + 60 * np.exp(-t / 0.03) * rng.uniform(0.95, 1.05)
        x = np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-t / 0.2)
        x += 0.3 * np.sin(2 * np.pi * 1.7 * np.cumsum(f) / SR) * np.exp(-t / 0.07)
        x += fft_filter(rng.standard_normal(len(t)), lp=2200, hp=200) * np.exp(-t / 0.012) * 0.45
    elif kind == 'frame':
        dur = 0.6
        t = np.arange(n_samples(dur)) / SR
        f = 95 + 30 * np.exp(-t / 0.04)
        x = np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-t / 0.25)
        x += fft_filter(rng.standard_normal(len(t)), lp=900, hp=100) * np.exp(-t / 0.03) * 0.3
    elif kind == 'rim':
        dur = 0.15
        t = np.arange(n_samples(dur)) / SR
        x = sum(a * np.sin(2 * np.pi * fr * t + rng.uniform(0, 6)) * np.exp(-t / d)
                for fr, a, d in ((420, 1, 0.03), (1130, 0.5, 0.015), (2080, 0.25, 0.01)))
        x += fft_filter(rng.standard_normal(len(t)), lp=4000, hp=1500) * np.exp(-t / 0.006) * 0.5
    else:   # shaker
        dur = 0.09
        t = np.arange(n_samples(dur)) / SR
        x = fft_filter(rng.standard_normal(len(t)), lp=7000, hp=3500) * np.minimum(1, t / 0.01) * np.exp(-t / 0.025)
    x = x / (np.max(np.abs(x)) + 1e-9)
    _cache[key] = x
    return x


# ---------------------------------------------------------------- mixing
class Mix:
    def __init__(self, seconds, tail=7.0):
        self.L = n_samples(seconds)
        self.n = self.L + n_samples(tail)
        self.dry = np.zeros((self.n, 2))
        self.send = np.zeros((self.n, 2))   # reverb bus
        self.rng = np.random.default_rng(7)

    def add(self, x, at, gain=1.0, pan=0.0, rev=0.25):
        i = max(0, int(round(at * SR)))   # humanised notes never start before the loop (no cut attacks)
        if x.ndim == 1:
            p = (pan + 1) * np.pi / 4
            x = np.stack([x * np.cos(p), x * np.sin(p)], axis=1) * 1.41
        j = min(self.n, i + len(x))
        if j <= i:
            return
        seg = x[:j - i] * gain
        self.dry[i:j] += seg
        self.send[i:j] += seg * rev

    def render(self, rev_seconds=2.6, rev_gain=0.55):
        rng = np.random.default_rng(42)
        irL = make_ir(rev_seconds, rng, damping=4200, predelay=0.025, brightness=0.45)
        irR = make_ir(rev_seconds, rng, damping=4200, predelay=0.031, brightness=0.45)
        wet = np.stack([convolve(self.send[:, 0], irL)[:self.n], convolve(self.send[:, 1], irR)[:self.n]], axis=1)
        mix = self.dry + wet * rev_gain
        # fold everything past the loop point back onto the start: a seamless loop
        out = mix[:self.L].copy()
        tail = mix[self.L:]
        k = min(len(tail), self.L)
        out[:k] += tail[:k]
        return out


def master(x, name, shelf=((110, -4.0, 'low'), (1800, 2.5, 'high'), (7000, -3.0, 'high'))):
    """EQ, glue, loudness to TARGET_LUFS, gentle peak control, encode."""
    for c in range(2):
        x[:, c] = fft_filter(x[:, c], hp=32, lp=14000, order=2, shelf=list(shelf))
    x = x / (np.max(np.abs(x)) + 1e-9) * 0.5
    os.makedirs(OUT, exist_ok=True)
    tmp = os.path.join(OUT, f'{name}.tmp.wav')
    write_wav(tmp, x)
    lufs = loudness_lufs(tmp) or -20.0
    x = x * 10 ** ((TARGET_LUFS - lufs) / 20)
    # soft knee limiter at -1.5 dBFS (sample peak); a loop has no fade so this is the only peak control
    ceil = 10 ** (-1.5 / 20)
    a = np.abs(x)
    over = a > ceil * 0.7
    x[over] = np.sign(x[over]) * (ceil * 0.7 + (ceil * 0.3) * np.tanh((a[over] - ceil * 0.7) / (ceil * 0.3)))
    wav = os.path.join(OUT, f'{name}.wav')
    write_wav(wav, x)
    os.remove(tmp)
    final = loudness_lufs(wav)
    out = encode(wav, os.path.join(OUT, f'{name}.ogg'), quality=4)
    return out, final


def humanize(rng, ms=8):
    return rng.normal(0, ms / 1000)


# ---------------------------------------------------------------- harmony
CHORDS = {   # chord -> (root midi in octave 2, choir voicing around D3-G4)
    'Dm': (38, [50, 57, 62, 65]), 'C': (36, [48, 55, 60, 64]), 'Bb': (34, [50, 53, 58, 62]),
    'Am': (33, [52, 57, 60, 64]), 'F': (41, [53, 57, 60, 65]), 'Gm': (43, [50, 55, 58, 62]),
    'Eb': (39, [51, 55, 58, 63]), 'A': (33, [52, 57, 61, 64]), 'Dsus': (38, [50, 57, 62, 64]),
}


def merged(prog):
    """['Dm','Dm','C'] -> [('Dm', start_bar, bars), ...]"""
    out = []
    for i, c in enumerate(prog):
        if out and out[-1][0] == c:
            out[-1] = (c, out[-1][1], out[-1][2] + 1)
        else:
            out.append((c, i, 1))
    return out


# motif phrases: (beat offset in the 4-bar phrase, length in beats, midi)
MOTIF = [(0, 1, 57), (1, 1, 62), (2, .5, 62), (2.5, .5, 64), (3, 1, 65),
         (4, 1.5, 64), (5.5, .5, 62), (6, 1, 60), (7, 1, 62),
         (8, 1, 65), (9, 1, 67), (10, 1.5, 69), (11.5, .5, 67),
         (12, 1, 65), (13, 1, 64), (14, 2, 62)]
MOTIF_B = [(0, 1, 62), (1, 1, 65), (2, .5, 67), (2.5, .5, 65), (3, 1, 62),
           (4, 1.5, 60), (5.5, .5, 62), (6, 1, 65), (7, 1, 64),
           (8, 2, 67), (10, 1, 65), (11, 1, 64),
           (12, 1.5, 64), (13.5, .5, 62), (14, 2, 61)]


def lead_line(mix, phrase, start, beat, transpose=0, vowel='oh', gain=0.5, seed=0, rev=0.3):
    rng = np.random.default_rng(900 + seed)
    for b, length, m in phrase:
        dur = max(0.2, length * beat * 0.92)
        x = choir(m + transpose, round(dur, 2), vowel, seed + int(b * 2), voices=3, a=0.06, r=0.35, vib=0.18)
        mix.add(x, start + b * beat + humanize(rng, 10), gain * rng.uniform(0.9, 1.05), rev=rev)


def pads(mix, prog, start, bar, vowel='ah', gain=0.25, seed=0, low=False):
    for c, b0, nb in merged(prog):
        root, voicing = CHORDS[c]
        for i, m in enumerate(voicing):
            if low and i == len(voicing) - 1:
                continue
            x = choir(m, round(nb * bar - 0.05, 2), vowel, seed + i, voices=3, a=0.5, r=1.2)
            mix.add(x, start + b0 * bar + 0.01 * i, gain, rev=0.55)


def drone(mix, root, start, seconds, gain=0.22, lp=420):
    for m, g in ((root, 1.0), (root + 7, 0.5), (root - 12, 0.3)):
        x = saw_ens(m, round(seconds, 2), lp, voices=2, a=2.0, r=2.0, seed=m)
        mix.add(x, start, gain * g, rev=0.2)


def ostinato(mix, prog, start, bar, gain=0.28, density=8, seed=0, pattern=(0, 0, 12, 0, 7, 0, 12, 0)):
    rng = np.random.default_rng(1200 + seed)
    step = bar / density
    for bi, c in enumerate(prog):
        root = CHORDS[c][0] + 12   # octave 3 low strings
        if root > 50: root -= 12
        for s in range(density):
            m = root + pattern[s % len(pattern)]
            acc = 1.0 if s % 4 == 0 else 0.75 if s % 2 == 0 else 0.6
            mix.add(stacc(m, s + bi), start + bi * bar + s * step + humanize(rng, 5), gain * acc * rng.uniform(0.85, 1.05),
                    pan=-0.25 if s % 2 else 0.2, rev=0.18)


def drums(mix, start, bar, pattern, bars, gain=1.0, seed=0, fill_every=4, final_fill=True):
    """pattern: {kind: {step: velocity}} on a 16-step grid."""
    rng = np.random.default_rng(1500 + seed)
    st = bar / 16
    pans = {'big': 0, 'mid': 0.3, 'rim': -0.35, 'shk': 0.45, 'frame': -0.1}
    levels = {'big': 0.7, 'mid': 0.45, 'rim': 0.18, 'shk': 0.07, 'frame': 0.4}
    revs = {'big': 0.3, 'mid': 0.25, 'rim': 0.15, 'shk': 0.1, 'frame': 0.3}
    for b in range(bars):
        pat = {k: dict(v) for k, v in pattern.items()}
        if fill_every and (b % fill_every == fill_every - 1) and (final_fill or b != bars - 1):
            pat.setdefault('mid', {})
            for s, v in ((12, .55), (13, .6), (14, .75), (15, .9)):
                pat['mid'][s] = v
        for kind, steps in pat.items():
            for s, v in steps.items():
                vel = v * rng.uniform(0.88, 1.06)
                swing = st * 0.08 if s % 2 else 0
                mix.add(drum(kind, s + b * 3), start + b * bar + s * st + swing + humanize(rng, 6), gain * levels[kind] * vel,
                        pan=pans[kind] + rng.uniform(-.05, .05), rev=revs[kind])


def brass_hit(mix, chord, at, gain=0.3, seed=0):
    root, _ = CHORDS[chord]
    for m in (root, root + 7, root + 12):
        x = saw_ens(m, 1.0, 1400, voices=2, a=0.05, r=0.8, seed=seed + m, bright=1.3)
        n = len(x)
        e = np.exp(-np.arange(n) / n_samples(0.5))[:, None] * 0.8 + 0.2
        mix.add(x * e, at, gain, rev=0.35)


# ---------------------------------------------------------------- pieces
def battle():
    bpm = 96
    beat = 60 / bpm
    bar = beat * 4
    form = [('intro', ['Dm', 'Dm', 'Bb', 'C']),
            ('A', ['Dm', 'Dm', 'C', 'C', 'Bb', 'Bb', 'C', 'Am'] * 2),
            ('B', ['Bb', 'F', 'C', 'Dm', 'Bb', 'F', 'C', 'A'] * 2),
            ('brk', ['Dm', 'Eb', 'Dm', 'Eb', 'Gm', 'Eb', 'A', 'A']),
            ('A2', ['Dm', 'Dm', 'C', 'C', 'Bb', 'Bb', 'C', 'Am', 'Dm', 'Dm', 'C', 'C', 'Bb', 'Gm', 'A', 'A'])]
    total_bars = sum(len(p) for _, p in form)
    mix = Mix(total_bars * bar)
    groove = {'big': {0: 1.0, 6: 0.7, 8: 0.85, 11: 0.55}, 'mid': {4: 0.55, 12: 0.65},
              'rim': {2: .5, 6: .35, 10: .5, 14: .35}, 'shk': {s: (0.9 if s % 2 == 0 else 0.5) for s in range(16)}}
    drive = {'big': {0: 1.0, 3: 0.5, 6: 0.75, 8: 0.9, 11: 0.6, 14: 0.5}, 'mid': {4: 0.6, 12: 0.7, 13: 0.4},
             'rim': {2: .5, 6: .4, 10: .5, 14: .4}, 'shk': {s: (0.9 if s % 2 == 0 else 0.55) for s in range(16)}}
    t = 0.0
    for name, prog in form:
        nb = len(prog)
        if name == 'intro':
            drone(mix, 38, t, nb * bar + 0.5, gain=0.2)
            pads(mix, prog, t, bar, 'oo', 0.22, seed=1)
            drums(mix, t, bar, {'big': {0: 0.8}, 'frame': {8: 0.5}}, nb, 0.9, seed=1)
            lead_line(mix, MOTIF[:9], t + 2 * bar, beat, -12, 'oo', 0.28, seed=2)
        elif name in ('A', 'A2'):
            drone(mix, 38, t, nb * bar, gain=0.2)
            pads(mix, prog, t, bar, 'ah', 0.3, seed=3)
            ostinato(mix, prog, t, bar, 0.26, seed=4 if name == 'A' else 9)
            drums(mix, t, bar, groove if name == 'A' else drive, nb, 1.0, seed=5 if name == 'A' else 11)
            brass_hit(mix, prog[0], t, 0.3)
            for ph in range(nb // 4):
                motif = MOTIF if ph % 2 == 0 else MOTIF_B
                lead_line(mix, motif, t + ph * 4 * bar, beat, 0, 'oh', 0.62, seed=6 + ph)
                if name == 'A2':   # a lower doubling makes the final section fuller
                    lead_line(mix, motif, t + ph * 4 * bar, beat, -12, 'ah', 0.22, seed=20 + ph)
        elif name == 'B':
            drone(mix, 34, t, nb * bar, gain=0.17)
            pads(mix, prog, t, bar, 'eh', 0.28, seed=7)
            ostinato(mix, prog, t, bar, 0.28, seed=8, pattern=(0, 12, 0, 7, 0, 12, 7, 12))
            drums(mix, t, bar, drive, nb, 1.0, seed=8)
            for k in range(0, nb, 4):
                brass_hit(mix, prog[k], t + k * bar, 0.28, seed=k)
            for ph in range(nb // 4):
                lead_line(mix, MOTIF if ph % 2 == 0 else MOTIF_B, t + ph * 4 * bar, beat, 12, 'ah', 0.42, seed=30 + ph)
        elif name == 'brk':
            drone(mix, 38, t, nb * bar, gain=0.24)
            pads(mix, prog, t, bar, 'oo', 0.32, seed=9)
            drums(mix, t, bar, {'big': {0: 0.85}, 'frame': {8: 0.4}}, nb - 2, 0.85, seed=9, fill_every=0)
            # build: two bars of rising drums into A'
            roll = {'big': {0: .7, 8: .8}, 'mid': {s: 0.3 + 0.04 * s for s in range(0, 16, 2)}}
            drums(mix, t + (nb - 2) * bar, bar, roll, 1, 0.9, seed=10, fill_every=0)
            roll2 = {'big': {s: 0.7 + 0.02 * s for s in range(0, 16, 4)}, 'mid': {s: 0.45 + 0.035 * s for s in range(16)}}
            drums(mix, t + (nb - 1) * bar, bar, roll2, 1, 0.95, seed=11, fill_every=0)
            lead_line(mix, MOTIF[:9], t + 2 * bar, beat * 2, -12, 'oo', 0.3, seed=40)   # half-time, distant
            ostinato(mix, prog[-2:], t + (nb - 2) * bar, bar, 0.2, density=16, seed=12, pattern=(0, 0, 12, 0))
        t += nb * bar
    return mix.render(2.6, 0.5), total_bars * bar


def menu():
    bpm = 80
    beat = 60 / bpm
    bar = beat * 4
    form = [('intro', ['Dm', 'Dm', 'Bb', 'Bb']),
            ('A', ['Dm', 'Dm', 'C', 'C', 'Bb', 'Bb', 'C', 'Am'] * 2),
            ('B', ['Bb', 'F', 'C', 'Dm', 'Gm', 'Bb', 'Dsus', 'A', 'Bb', 'F', 'C', 'Dm']),
            ('out', ['Dm', 'Dm', 'Bb', 'C', 'Dm', 'Dm', 'Bb', 'A'])]
    total_bars = sum(len(p) for _, p in form)
    mix = Mix(total_bars * bar, tail=8.0)
    rng = np.random.default_rng(3)
    t = 0.0
    arp = [0, 7, 12, 15, 19, 15, 12, 7]   # in steps over the chord root (minor) - adjusted per chord below
    for name, prog in form:
        nb = len(prog)
        drone(mix, 26, t, nb * bar, gain=0.16, lp=300)
        pads(mix, prog, t, bar, 'oo' if name in ('intro', 'out') else 'ah', 0.2, seed=50 + len(name))
        if name != 'intro':
            for bi, c in enumerate(prog):
                root, voicing = CHORDS[c]
                notes = sorted(set([voicing[0], voicing[1], voicing[2], voicing[0] + 12, voicing[1] + 12]))
                order = notes + notes[-2:0:-1]
                for s in range(8):
                    if name == 'out' and bi >= 6 and s % 2:
                        continue
                    mix.add(pluck(order[s % len(order)] + 12, s + bi), t + bi * bar + s * beat / 2 + humanize(rng, 6),
                            0.16 * (1 if s % 4 == 0 else 0.75) * rng.uniform(0.85, 1.05), pan=0.35 * np.sin(s), rev=0.5)
        if name == 'A':
            for ph in range(nb // 4):
                lead_line(mix, MOTIF if ph % 2 == 0 else MOTIF_B, t + ph * 4 * bar, beat, 0, 'oo', 0.32, seed=60 + ph, rev=0.45)
        if name == 'B':
            drums(mix, t, bar, {'frame': {0: 0.55, 10: 0.3}, 'shk': {4: 0.4, 12: 0.4}}, nb, 0.7, seed=61, fill_every=0)
            for ph in range(nb // 4):
                lead_line(mix, MOTIF_B if ph % 2 == 0 else MOTIF, t + ph * 4 * bar, beat, 0, 'ah', 0.3, seed=70 + ph, rev=0.45)
        t += nb * bar
    return mix.render(3.2, 0.6), total_bars * bar


def tension():
    bpm = 104
    beat = 60 / bpm
    bar = beat * 4
    prog = ['Dm', 'Eb', 'Dm', 'Eb', 'Dm', 'Eb', 'Gm', 'A'] * 3
    nb = len(prog)
    mix = Mix(nb * bar)
    drone(mix, 38, 0, nb * bar, gain=0.24, lp=500)
    pads(mix, prog, 0, bar, 'ah', 0.3, seed=80)
    ostinato(mix, prog, 0, bar, 0.26, density=16, seed=81, pattern=(0, 0, 12, 0, 0, 1, 0, 12))
    pat = {'big': {0: 1, 3: .6, 6: .8, 8: .9, 10: .6, 12: .8, 14: .6}, 'mid': {4: .6, 12: .7},
           'rim': {s: .35 for s in range(2, 16, 4)}, 'shk': {s: (0.8 if s % 2 == 0 else 0.5) for s in range(16)}}
    drums(mix, 0, bar, pat, nb, 1.0, seed=82)
    for k in range(0, nb, 8):
        brass_hit(mix, 'Dm', k * bar, 0.3, seed=k)
        lead_line(mix, MOTIF[:9], (k + 4) * bar, beat, 0, 'oh', 0.55, seed=83 + k)
    return mix.render(2.2, 0.45), nb * bar


PIECES = {'battle': battle, 'menu': menu, 'tension': tension}


def main(names):
    manifest_path = os.path.join(OUT, 'manifest.json')
    man = {}
    if os.path.exists(manifest_path):
        with open(manifest_path) as f:
            man = json.load(f).get('tracks', {})
    titles = {'battle': ('Clash of Banners', 'match'), 'menu': ('Gathering Light', 'menus'), 'tension': ('Last Stand', 'match')}
    for name in names:
        t0 = time.time()
        x, loop = PIECES[name]()
        out, lufs = master(x, name, ((110, 1.5, 'low'), (2500, 3.0, 'high'), (8000, -2.0, 'high')) if name == 'menu' else ((110, -4.0, 'low'), (1800, 2.5, 'high'), (7000, -3.0, 'high')))
        man[name] = {'file': os.path.basename(out), 'title': titles[name][0], 'kind': titles[name][1],
                     'loopEnd': round(loop, 4), 'lufs': lufs}
        print(f'{name}: {loop:.1f}s loop, {lufs} LUFS, {os.path.getsize(out) / 1e6:.2f} MB, {time.time() - t0:.0f}s')
        _cache.clear()
    with open(manifest_path, 'w') as f:
        json.dump({'note': 'Original music composed and synthesised by tools/audio/render_music.py.', 'tracks': man, 'rev': time.strftime('%Y%m%d%H%M%S')}, f, indent=1)


if __name__ == '__main__':
    main(sys.argv[1:] or list(PIECES))

# Renders Proliferate's original sound effects (pure synthesis, no samples) into bridge/web/app/assets/sfx/.
# Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.   Usage:  python tools/audio/render_sfx.py [name ...]
# Each sound has 2-4 variants (different seeds, micro-variation in timing, material and pitch of non-tonal layers).
# Output: <name>_<n>.ogg (mono, Ogg Vorbis) + manifest.json {name: {"v": variants, "gain": dB}}.
#
# R10 palette ("clean earcons"). Owner feedback on R8: "just thumps, muted, stock and generic; a hit should be a mild,
# clean slash; gaining life should sound positive". Diagnosis (measured, see the R10 report): R8 put every sound through
# a 3.5-7.5 kHz low-pass AND a -3 dB dip at 3.2 kHz, used felt mallets 2-4 ms wide (which filter their own attack),
# and built most cues on 50-200 Hz bodies (felt board, frame drum, 48 Hz thump) - hits had 77-91 % of their energy
# below 200 Hz and a spectral centroid of 130-350 Hz. R10 rules:
#   - the meaning lives in 600 Hz - 6 kHz (where the ear is most sensitive and the music leaves room); bodies are tiny
#   - crisp but soft transients: narrow contact pulses (0.2-0.8 ms) at low level, no saturation, no booms
#   - high-pass 140-220 Hz on most sounds; only dies / heartbeat / defeat / black stingers keep some low body
#   - de-harsh the top instead of the presence band: a -4 dB shelf above 9 kHz and a 14 kHz low-pass
#   - one light, bright, short room (0.3 s), high-passed so it never muddies; tails short
#   - a gentle lookahead limiter so crisp sounds reach the same loudness as soft ones under the -12 dBFS ceiling
# Earcons: hits = an airy blade swish with a faint "shing" at the cut (heavier = longer and fuller, never a thud);
# life gain = a rising G-B-D celesta arpeggio (a major triad that lands on the music's tonic) with a shimmer;
# life loss = a soft falling minor third; draw = a crisp card slide; exile = an airy rising shimmer that vanishes;
# dies = a soft falling tone + dust; destroy = a dry crack; token = a pop + sparkle; treasure = a coin clink.
# All tonal elements use the music's key: D Dorian (D E F G A B C), A = 440 Hz equal temperament (render_music.py),
# and tonal layers are never pitch-shifted between variants - variants change the note choice, not the tuning.
import json
import os
import sys
import time

import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
from dsp import (SR, additive, bandpass, convolve, encode, fade, fft_filter, modal, n_samples, noise, place, t_axis,
                 trim_silence, write_wav)

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
OUT = os.path.join(ROOT, 'bridge', 'web', 'app', 'assets', 'sfx')

# D Dorian note numbers (MIDI)
A2, C3, D3, E3, F3, G3, A3, B3, C4, D4, E4, F4, G4, A4, B4, C5, D5, E5, F5, G5, A5, B5, C6, D6, E6, F6, G6, A6, D7 = \
    45, 48, 50, 52, 53, 55, 57, 59, 60, 62, 64, 65, 67, 69, 71, 72, 74, 76, 77, 79, 81, 83, 84, 86, 88, 89, 91, 93, 98


def midi(m):
    return 440.0 * 2 ** ((m - 69) / 12)


def buf(dur):
    return np.zeros(n_samples(dur))


def nrm(x):
    return x / (np.max(np.abs(x)) + 1e-12)


def pick(r, options):
    return options[int(r.integers(len(options)))]


# ---------------------------------------------------------------- envelopes and spectral shaping
def env(dur, a, tau):
    """Smooth (sin^2) attack of a seconds, then exponential decay with time constant tau."""
    t = t_axis(dur)
    e = np.exp(-np.maximum(t - a, 0) / max(tau, 1e-4))
    if a > 0:
        e *= np.where(t < a, np.sin(0.5 * np.pi * np.minimum(t / a, 1)) ** 2, 1)
    return e


def swell(dur, peak=0.4, rise=2.0, fall=1.6):
    k = np.linspace(0, 1, n_samples(dur))
    return np.where(k < peak, np.sin(0.5 * np.pi * np.minimum(k / peak, 1)) ** rise, np.clip((1 - k) / (1 - peak + 1e-9), 0, 1) ** fall)


def gauss_oct(f, fc, width):
    return np.exp(-0.5 * (np.log2(np.maximum(f, 1) / fc) / width) ** 2)


def stft_shape(x, gain_fn, n=512, hop=128):
    """Time-varying spectral filter: gain_fn(t[frames,1], f[1,bins]) -> gain. Hann overlap-add (hop n/4)."""
    if len(x) == 0:
        return x
    win = np.hanning(n)
    pad = np.concatenate([np.zeros(n), x, np.zeros(n)])
    frames = 1 + (len(pad) - n) // hop
    idx = np.arange(n)[None, :] + hop * np.arange(frames)[:, None]
    F = np.fft.rfft(pad[idx] * win, axis=1)
    t = (np.arange(frames) * hop + n / 2 - n) / SR
    f = np.fft.rfftfreq(n, 1 / SR)
    y = np.fft.irfft(F * gain_fn(t[:, None], f[None, :]), n, axis=1) * win
    out = np.zeros(len(pad)); norm = np.zeros(len(pad))
    for i in range(frames):
        out[i * hop:i * hop + n] += y[i]
        norm[i * hop:i * hop + n] += win ** 2
    return (out / np.maximum(norm, 1e-3))[n:n + len(x)]


def eq(x, bands):
    """Static peaking EQ in the frequency domain: bands = [(fc, gain_db, width_oct), ...]."""
    n = len(x)
    N = 1 << int(np.ceil(np.log2(n + 2048)))
    f = np.fft.rfftfreq(N, 1 / SR)
    H = np.ones_like(f)
    for fc, gdb, w in bands:
        H *= 1 + (10 ** (gdb / 20) - 1) * gauss_oct(f, fc, w)
    return np.fft.irfft(np.fft.rfft(x, N) * H, N)[:n]


# ---------------------------------------------------------------- exciters and resonators
def mallet(rng, width=0.0005, grit=0.1):
    """Half-sine contact pulse: the wider, the softer. R10: narrow (0.2-0.8 ms) so the attack stays crisp."""
    n = max(2, n_samples(width))
    pulse = np.sin(np.pi * np.arange(n) / n)
    return pulse * (1 + grit * rng.standard_normal(n))


def resonate(exc, freqs, amps, taus, dur, rng, detune=0.0):
    ok = [i for i, f in enumerate(freqs) if f < 10000]          # nothing ringing above 10 kHz (no harshness)
    ir = modal([freqs[i] for i in ok], [amps[i] for i in ok], [taus[i] for i in ok], dur, rng, detune)
    return nrm(convolve(exc, ir)[:n_samples(dur)])


def grain(rng, L, fc, q=1.2):
    n = max(8, n_samples(L))
    return nrm(bandpass(rng.standard_normal(n) * np.hanning(n), fc, q))


def tick(rng, fc=3000, L=0.0012, q=1.0):
    """The cleanest possible contact: a tiny band-limited click (a fingertip, a card edge)."""
    return grain(rng, L, fc, q)


def celesta(m, rng, dur=0.5, tau=0.35, bright=1.0, hammer=0.12):
    """Celesta / music-box bar: a nearly pure fundamental, a soft octave from the resonator, a faint upper bar mode and
    a tiny hammer tick. Clean and warm; reads as 'magic' and 'positive' when it rises."""
    f = midi(m)
    x = resonate(mallet(rng, 0.0003, 0.02), [f, 2 * f, 2.76 * f, 4 * f, 5.4 * f],
                 [1, .32 * bright, .12 * bright, .07 * bright, .03 * bright], [tau, tau * .45, tau * .2, tau * .15, tau * .08], dur, rng)
    if hammer:
        x = nrm(place(x.copy(), tick(rng, min(6000, 4 * f), 0.0008), 0, hammer))
    return x * env(dur, 0.0004, 1e9)


def glass(f, rng, dur=0.4, tau=0.3, bloom=0.0):
    """Crystal: few, nearly pure partials struck with a small hard mallet; bloom = slow swell-in (s)."""
    x = resonate(mallet(rng, 0.0003, 0.05), [f, f * 2.32, f * 4.25], [1, .18, .05], [tau, tau * .4, tau * .2], dur, rng, 0.001)
    return x * env(dur, bloom, 1e9) if bloom else x


def marimba(m, rng, dur=0.25, tau=0.12, hard=0.0005):
    """Rosewood bar: fundamental + the 4th and 10th partials of a tuned bar, struck with a firm yarn mallet."""
    f = midi(m) if m < 200 else m
    return resonate(mallet(rng, hard, 0.05), [f, 3.93 * f, 9.2 * f], [1, .16, .03], [tau, tau * .25, tau * .08], dur, rng)


def bowl(f, rng, dur=0.6, tau=1.4, soft=0.0012):
    """Singing bowl struck with a light mallet: detuned mode pairs beat slowly (1-3 Hz)."""
    freqs, amps, taus = [], [], []
    for i, (r, a) in enumerate(zip([1, 2.76, 5.15, 8.2], [1, .35, .12, .04])):
        beat = rng.uniform(0.8, 2.5)
        for s in (-0.5, 0.5):
            freqs.append(f * r + s * beat); amps.append(a * 0.5); taus.append(tau / (1 + 1.2 * i))
    return resonate(mallet(rng, soft, 0.05), freqs, amps, taus, dur, rng) * env(dur, 0.002, 1e9)


def metal(f, rng, dur=0.12, tau=0.05, n=5, beat=(3, 9)):
    """Bright small metal (coin, buckle, gear, blade edge): inharmonic modes in slowly beating pairs."""
    freqs, amps, taus = [], [], []
    for i, r in enumerate([1, 1.34, 1.87, 2.41, 3.02, 3.7][:n]):
        b = rng.uniform(*beat)
        for s in (-0.5, 0.5):
            freqs.append(f * r + s * b); amps.append(0.62 ** i); taus.append(tau / (1 + 0.45 * i))
    return resonate(mallet(rng, 0.00015, 0.2), freqs, amps, taus, dur, rng)


def shing(rng, f, dur=0.22, tau=0.07):
    """The faint metallic edge of a blade at the moment of the cut: a high metal ring excited by a hiss, not a strike."""
    exc = fft_filter(noise(0.006, rng), hp=2500, lp=9000) * np.hanning(n_samples(0.006))
    freqs, amps, taus = [], [], []
    for i, r in enumerate([1, 1.34, 1.87, 2.41]):
        b = rng.uniform(5, 12)
        for s in (-0.5, 0.5):
            freqs.append(f * r + s * b); amps.append(0.55 ** i); taus.append(tau / (1 + 0.6 * i))
    return resonate(exc, freqs, amps, taus, dur, rng)


def ks(m, dur, rng, tau=0.6, bright=0.5, pick_pos=0.2, body=0.15):
    """Karplus-Strong harp string, tuned exactly (fractional delay), bright pick, a small light body."""
    f = midi(m)
    n = n_samples(dur)
    P = SR / f
    N = int(np.floor(P - 0.5)); d = P - 0.5 - N          # loop delay = N + 0.5 (averager) + d (linear interp.)
    c0, c1, c2 = 0.5 * (1 - d), 0.5, 0.5 * d
    g = np.exp(-P / (tau * SR))
    exc = fft_filter(rng.uniform(-1, 1, N), lp=f * (2 + 16 * bright), order=1)
    k = max(1, int(pick_pos * N))
    exc = exc - np.concatenate([np.zeros(k), exc[:-k]])  # pluck position comb
    x = np.zeros(n); x[:min(N, n)] = exc[:n]
    o = N + 2
    y = np.zeros(n + o)
    for s in range(0, n, N):
        e = min(n, s + N); i = o + s; L = e - s
        y[i:i + L] = x[s:e] + g * (c0 * y[i - N:i - N + L] + c1 * y[i - N - 1:i - N - 1 + L] + c2 * y[i - N - 2:i - N - 2 + L])
    out = nrm(y[o:])
    if body:
        b = nrm(modal([420, 980, 2100], [1, .5, .2], [.012, .008, .005], 0.04, np.random.default_rng(5)))
        out = nrm(out + body * nrm(convolve(out, b)[:n]))
    return out * env(dur, 0.0008, 1e9)


def mellow(m, rng, dur, tau=0.22, a=0.004, bend=0.0, h2=0.3, h3=0.1):
    """A soft rounded tone (muted vibraphone): fundamental + a little 2nd/3rd harmonic; bend = semitones over dur."""
    f = midi(m)
    t = t_axis(dur)
    drift = 2 ** (bend * np.clip(t / dur, 0, 1) ** 1.5 / 12)
    amps = {1: 1.0, 2: h2, 3: h3}
    x = additive(f, dur, lambda fr: np.array([amps.get(int(round(v / f)), 0.0) for v in fr]), max_f=f * 3.5,
                 drift=drift, phases=rng.uniform(0, 6.28, 4))
    return nrm(x) * env(dur, a, tau)


# ---------------------------------------------------------------- textures
def swish(rng, dur, f0, f1, width=0.4, peak=0.6, rise=1.8, fall=1.3, air=0.0):
    """Band-passed noise whose centre glides f0 -> f1: something moving fast through air (a blade, a card, a spell)."""
    def gain(t, f):
        fc = f0 * (f1 / f0) ** np.clip(t / dur, 0, 1)
        return gauss_oct(f, fc, width) + air * gauss_oct(f, np.minimum(fc * 2, 9000), width)
    return nrm(stft_shape(noise(dur, rng), gain, n=256, hop=64) * swell(dur, peak, rise, fall))


def friction(rng, dur, lo=1200, hi=7000, rough=0.5, rate=60):
    """Paper / card friction: band noise with a random 'grip' modulation."""
    n = n_samples(dur)
    m = fft_filter(rng.standard_normal(n), lp=rate, order=2)
    m = np.clip(1 + rough * m / (np.max(np.abs(m)) + 1e-9), 0, None)
    return nrm(fft_filter(noise(dur, rng), lp=hi, hp=lo, order=2) * m)


def slide(rng, dur, f0=2200, f1=4800, peak=0.55, rough=0.4):
    """A card sliding off a deck: crisp friction whose brightness rises with the speed."""
    x = friction(rng, dur, 900, 9000, rough)
    shaped = stft_shape(x, lambda t, f: gauss_oct(f, f0 * (f1 / f0) ** np.clip(t / dur, 0, 1), 0.9), n=256, hop=64)
    return nrm(shaped * swell(dur, peak, 1.6, 1.2))


def snap(rng, p=1.0, dur=0.05, body=0.35):
    """A card laid on the table (R10, clean): a crisp edge tick, a light tabletop knock (no boom), a breath of air."""
    x = buf(dur)
    place(x, tick(rng, 3200 * p, 0.0012), 0, 0.55)
    board = resonate(mallet(rng, 0.0006, 0.1), np.array([430, 790, 1340, 2150]) * p, [1, .55, .3, .12], [.010, .007, .004, .003], dur, rng)
    place(x, board, 0.0004, body)
    place(x, nrm(fft_filter(noise(dur, rng), lp=4000, hp=900) * env(dur, 0.0008, 0.006)), 0, 0.22)
    return nrm(x)


def crackle(rng, dur, rate, fc=(1800, 4500), L=(0.0005, 0.002), decay=None):
    """Parchment crackle / leaves / embers / dust: sparse tiny grains (Poisson times)."""
    x = buf(dur)
    t = 0.0
    while True:
        t += rng.exponential(1 / rate)
        if t >= dur:
            break
        g = 1.0 if decay is None else np.exp(-t / decay)
        place(x, grain(rng, rng.uniform(*L), rng.uniform(*fc), 1.0), t, rng.uniform(0.3, 1) * g)
    return nrm(x) if np.any(x) else x


VOWELS = {'oh': [(430, 1.0), (820, .55), (2500, .15)], 'ah': [(700, 1.0), (1150, .55), (2600, .18)],
          'hh': [(1100, .5), (2100, .5), (3800, .25)], 'ee': [(300, .4), (2300, .7), (3300, .4)]}


def breath(rng, dur, peak=0.45, s0=1.0, s1=1.0, vowel='hh', air=0.3, width=0.4):
    """Breathy air: noise through formants that glide by s0 -> s1 (a whoosh with a vowel colour)."""
    fm = VOWELS[vowel]

    def gain(t, f):
        s = s0 * (s1 / s0) ** np.clip(t / dur, 0, 1)
        g = sum(a * gauss_oct(f, fc * s, width) for fc, a in fm)
        return g + air * gauss_oct(f, np.minimum(5500 * s, 8500), 0.6)
    return nrm(stft_shape(noise(dur, rng), gain) * swell(dur, peak))


def drop(rng, f0, dur=0.07):
    """A water drop / pop: Minnaert-style rising bubble resonance."""
    t = t_axis(dur)
    f = f0 * (1 + 0.7 * (1 - np.exp(-t / 0.010)))
    return np.sin(2 * np.pi * np.cumsum(f) / SR) * env(dur, 0.0006, 0.014)


def sparkle(rng, dur, count, notes, tau=0.05, rising=False):
    """Crystal dust: tiny glass pings on key notes (rising=True: in ascending order, like something lifting away)."""
    x = buf(dur)
    seq = sorted(rng.choice(notes, count)) if rising else rng.choice(notes, count)
    times = np.sort(rng.uniform(0, dur * 0.7, count)) if rising else rng.uniform(0, dur * 0.7, count)
    for k, (m, at) in enumerate(zip(seq, times)):
        g = rng.uniform(0.5, 1) * ((1 - 0.5 * k / max(1, count)) if rising else 1)
        place(x, glass(midi(m), rng, 0.12, tau), at, g)
    return nrm(x)


def horn(rng, notes, dur, peak=0.5, lp=1400):
    """Soft horn: brassy harmonics whose brightness follows the swell, with a small pitch scoop."""
    t = t_axis(dur)
    out = np.zeros(len(t))
    for m in notes:
        drift = 2 ** (-0.35 * np.exp(-t / 0.05) / 12)
        out += additive(midi(m), dur, lambda fr, f0=midi(m): (f0 / fr) ** 1.0, max_f=5000, drift=drift,
                        phases=rng.uniform(0, 6.28, 8), vib_rate=4.6, vib_depth=0.04)
    e = swell(dur, peak, 1.6, 1.4)
    shaped = stft_shape(out, lambda tt, f: 1 / (1 + (f / (300 + lp * np.interp(tt, t, e))) ** 3))
    return nrm(shaped * e)


def drum(f, rng, dur=0.25, tau=0.12, soft=0.002, slap=0.3):
    """Frame drum / hand on skin: circular-membrane modes with a small pitch drop as the skin relaxes."""
    t = t_axis(dur)
    bend = 1 + 0.07 * np.exp(-t / 0.03)
    ir = np.zeros_like(t)
    for i, (r, a) in enumerate(zip([1, 1.59, 2.14, 2.30, 2.65, 2.92], [1, .5, .32, .22, .14, .09])):
        ir += a * np.sin(2 * np.pi * np.cumsum(f * r * bend) / SR + rng.uniform(0, 6.28)) * np.exp(-t / (tau / (1 + 0.8 * i)))
    x = nrm(convolve(mallet(rng, soft, 0.1), ir)[:len(t)])
    s = fft_filter(noise(dur, rng), lp=3500, hp=600) * env(dur, 0.0005, 0.005)
    return nrm(x + slap * nrm(s))


_ROOM = None


def room():
    """The shared space (R10): a small, bright, clean room - 0.3 s, early reflections, no low-end build-up. Wet only."""
    global _ROOM
    if _ROOM is None:
        rng = np.random.default_rng(1010)
        rt = 0.3
        n = n_samples(rt + 0.02)
        t = np.arange(n) / SR
        ir = fft_filter(rng.standard_normal(n), lp=7000, hp=300, order=1) * np.exp(-6.9 * t / rt)
        ir[:n_samples(0.006)] = 0
        for ms, g in ((3.1, .6), (5.3, -.5), (7.7, .42), (11.2, -.35), (15.8, .28), (21.4, -.2)):
            ir[n_samples(ms / 1000)] += g * 5
        ir = fft_filter(ir, lp=8000, hp=250, order=2)
        _ROOM = ir / (np.sqrt(np.sum(ir ** 2)) + 1e-9)
    return _ROOM


# ---------------------------------------------------------------- the sounds
S = {}


def sound(name, variants=3, room_mix=0.12, lp=14000, desc=''):
    def deco(fn):
        S[name] = dict(fn=fn, variants=variants, room=room_mix, lp=lp, desc=desc)
        return fn
    return deco


# ---- UI (very soft)
@sound('ui_click', 4, 0.05, desc='a button pressed: a tiny crisp tick')
def _(r, p):
    x = buf(0.05)
    place(x, tick(r, 3400 * p, 0.0010), 0, 0.7)
    place(x, marimba(1900 * p, r, 0.04, 0.008, 0.0003), 0.0003, 0.35)
    return x


@sound('ui_hover', 4, 0.03, desc='pointer over a button: a faint airy brush')
def _(r, p):
    return swish(r, 0.035, 4200 * p, 5200 * p, 0.5, 0.35)


@sound('ui_open', 3, 0.06, desc='a panel opens: a short paper unfold, rising')
def _(r, p):
    x = buf(0.14)
    place(x, slide(r, 0.11, 1800 * p, 4600 * p, 0.6), 0)
    place(x, tick(r, 3600 * p), 0.105, 0.25)
    return x


@sound('ui_confirm', 3, 0.08, desc='a setting accepted: tick + one small celesta note')
def _(r, p):
    x = buf(0.24)
    place(x, tick(r, 3200 * p), 0, 0.3)
    place(x, celesta(pick(r, [D6, A6, D6]), r, 0.22, 0.14, 1.0), 0.002, 0.7)
    return x


# ---- cards: paper on a table
@sound('draw', 4, 0.07, desc='you draw a card: a crisp card slide off the deck')
def _(r, p):
    x = buf(0.16)
    d = r.uniform(0.085, 0.11)
    place(x, slide(r, d, 2000 * p, 5200 * p, 0.62), 0)
    place(x, tick(r, 4200 * p, 0.0009), d - 0.012, 0.22)                         # the edge leaves the deck
    return x


@sound('peek', 3, 0.07, desc='look at a card: lift, glance, put back')
def _(r, p):
    x = buf(0.24)
    place(x, slide(r, 0.08, 2200 * p, 4800 * p, 0.55), 0)
    place(x, slide(r, 0.08, 4400 * p, 2400 * p, 0.4), 0.12, 0.6)
    place(x, tick(r, 3400 * p), 0.2, 0.2)
    return x


@sound('discard', 3, 0.08, desc='a card discarded: a flick and a falling slide onto the pile')
def _(r, p):
    x = buf(0.22)
    place(x, tick(r, 3800 * p, 0.0008), 0, 0.35)                                 # flick
    place(x, slide(r, 0.11, 5000 * p, 2000 * p, 0.35), 0.004, 0.7)
    place(x, snap(r, 1.05 * p, 0.05, 0.25), 0.11, 0.5)
    return x


@sound('shuffle', 3, 0.07, desc='a deck shuffled: a riffle that accelerates, squared up')
def _(r, p):
    x = buf(0.42)
    n = int(r.integers(34, 46))
    k = np.linspace(0, 1, n)
    ts = 0.02 + 0.24 * k ** 0.8 + r.uniform(-0.002, 0.002, n)
    for i, t in enumerate(ts):
        a = (0.55 + 0.45 * np.sin(np.pi * k[i])) * r.uniform(0.5, 1)
        place(x, grain(r, r.uniform(0.001, 0.0025), r.uniform(2200, 4400) * p, 1.3), t, a)
    place(x, crackle(r, 0.09, 500, (2000, 4200), (0.0006, 0.0015)) * 0.3, 0.27)   # the bridge cascade
    place(x, snap(r, 1.0 * p, 0.05, 0.3), 0.37, 0.6)
    place(x, snap(r, 1.1 * p, 0.05, 0.3), 0.395, 0.35)
    return x


@sound('tap', 4, 0.04, desc='a permanent tapped: a short sideways slide and stop')
def _(r, p):
    x = buf(0.09)
    place(x, slide(r, 0.06, 2600 * p, 3600 * p, 0.5), 0, 0.6)
    place(x, tick(r, 3000 * p), 0.058, 0.35)
    return x


@sound('untap', 4, 0.04, desc='a permanent untapped: a light slide back')
def _(r, p):
    return slide(r, 0.06, 3200 * p, 4400 * p, 0.6) * 0.7


# ---- lands: a card laid down + a clean colour layer
@sound('land_W', 3, 0.1, desc='Plains: card down + bright open air and two high glints')
def _(r, p):
    x = buf(0.3)
    place(x, snap(r, 1.05 * p), 0)
    place(x, breath(r, 0.24, 0.3, 1.4, 1.8, 'hh', 0.9, 0.5), 0.008, 0.35)
    place(x, sparkle(r, 0.22, 2, [A5, E6, A6, D6], 0.07), 0.02, 0.22)
    return x


@sound('land_U', 3, 0.1, desc='Island: card down + two water drops')
def _(r, p):
    x = buf(0.28)
    place(x, snap(r, p), 0)
    f0 = r.uniform(950, 1150) * p
    place(x, drop(r, f0), 0.012, 0.6)
    place(x, drop(r, f0 * r.uniform(1.3, 1.45), 0.05), 0.07 + r.uniform(0, .02), 0.3)
    place(x, drop(r, f0 * r.uniform(1.55, 1.7), 0.04), 0.13 + r.uniform(0, .02), 0.14)
    return x


@sound('land_B', 3, 0.1, 9000, desc='Swamp: card down + one slow dark bubble')
def _(r, p):
    x = buf(0.28)
    place(x, snap(r, 0.85 * p), 0)
    t = t_axis(0.12); f = r.uniform(380, 440) * p * (1 + 0.5 * (1 - np.exp(-t / 0.035)))
    bub = np.sin(2 * np.pi * np.cumsum(f) / SR) + 0.25 * np.sin(4 * np.pi * np.cumsum(f) / SR)
    place(x, bub * env(0.12, 0.004, 0.035), r.uniform(0.04, 0.07), 0.55)
    place(x, nrm(fft_filter(noise(0.18, r), lp=900, hp=250) * swell(0.18, 0.2)), 0.0, 0.12)
    return x


@sound('land_R', 3, 0.1, desc='Mountain: card down + a trickle of pebbles and embers')
def _(r, p):
    x = buf(0.28)
    place(x, snap(r, 0.95 * p), 0, 0.8)
    t = 0.01
    for _ in range(int(r.integers(8, 13))):                                         # pebbles settling
        place(x, marimba(r.uniform(1400, 2600) * p, r, 0.03, 0.006, 0.0002), t, 0.35 * np.exp(-t / 0.08) * r.uniform(0.4, 1))
        t += r.exponential(0.014)
    place(x, crackle(r, 0.22, 25, (2000, 5000), (0.0004, 0.001)), 0.03, 0.2)        # embers
    return x


@sound('land_G', 3, 0.1, desc='Forest: card down + a hollow wood knock and a leaf rustle')
def _(r, p):
    x = buf(0.28)
    place(x, snap(r, p), 0)
    place(x, marimba(r.uniform(330, 370) * p, r, 0.14, 0.05, 0.0006), 0.002, 0.5)   # hollow wood
    place(x, crackle(r, 0.2, 60, (2200, 4500), (0.004, 0.012), 0.1), 0.015, 0.3)     # leaves
    return x


@sound('land_C', 3, 0.08, desc='colourless land: card down + a small stone click')
def _(r, p):
    x = buf(0.2)
    place(x, snap(r, p, 0.05, 0.5), 0, 0.6)
    place(x, marimba(r.uniform(900, 1100) * p, r, 0.1, 0.025, 0.0004), 0.002, 0.6)
    return x


# ---- a permanent enters (yours): card down + a type-coloured tone
@sound('enter_creature', 4, 0.1, desc='your creature arrives: card down + a warm wooden bar note')
def _(r, p):
    x = buf(0.3)
    place(x, snap(r, 0.95 * p), 0, 0.7)
    m = pick(r, [D5, A4, D5, F5])
    place(x, marimba(m, r, 0.3, 0.13, 0.0005), 0.003, 0.8)
    place(x, marimba(m - 12, r, 0.3, 0.1, 0.0008), 0.003, 0.3)                          # a little warmth an octave down
    return x


@sound('enter_artifact', 4, 0.08, desc='your artifact arrives: card down + a small bright metal click')
def _(r, p):
    x = buf(0.22)
    place(x, snap(r, p), 0, 0.7)
    place(x, metal(r.uniform(1700, 2000) * p, r, 0.12, 0.04, 4), 0.006, 0.5)
    place(x, metal(r.uniform(2300, 2600) * p, r, 0.06, 0.02, 3), 0.035 + r.uniform(0, 0.01), 0.22)
    return x


@sound('enter_enchantment', 4, 0.12, desc='your enchantment arrives: card down + a glassy two-note bloom')
def _(r, p):
    x = buf(0.32)
    place(x, snap(r, 1.05 * p), 0, 0.6)
    place(x, breath(r, 0.22, 0.4, 1.3, 1.7, 'hh', 0.8, 0.5), 0.01, 0.2)
    m = pick(r, [(D6, A6), (A5, E6), (F5, A5), (D6, F6)])
    for i, n in enumerate(m):
        place(x, glass(midi(n), r, 0.3, 0.22, 0.01), 0.012 + 0.045 * i, 0.55 * (1 - 0.3 * i))
    return x


@sound('enter_planeswalker', 4, 0.12, desc='your planeswalker arrives: card down + a singing bowl and a high sheen')
def _(r, p):
    x = buf(0.42)
    place(x, snap(r, p), 0, 0.6)
    place(x, bowl(midi(pick(r, [D5, A4, D5, F5])), r, 0.42, 0.9), 0.004, 0.7)
    place(x, celesta(A6, r, 0.3, 0.2, 0.6, 0), 0.05, 0.3)
    return x


# ---- casting: a whoosh (the spell leaves your hand) + a small tonal hint by type
@sound('cast_creature', 3, 0.1, desc='a creature spell cast: a rounded whoosh + a low harp note')
def _(r, p):
    x = buf(0.28)
    place(x, breath(r, r.uniform(0.15, 0.18), 0.6, 0.9 * p, 1.3 * p, 'oh', 0.35), 0, 0.75)
    place(x, ks(pick(r, [D4, A3, D4]), 0.18, r, 0.18, 0.5), 0.1, 0.5)
    return x


@sound('cast_artifact', 3, 0.1, desc='an artifact spell cast: a whoosh + two small gear clicks')
def _(r, p):
    x = buf(0.26)
    place(x, breath(r, 0.15, 0.65, 1.0 * p, 1.4 * p, 'hh', 0.35), 0, 0.75)
    f = r.uniform(1500, 1700) * p
    place(x, metal(f, r, 0.07, 0.025, 4), 0.11, 0.4)
    place(x, metal(f * 1.26, r, 0.06, 0.02, 3), 0.15, 0.25)
    return x


@sound('cast_enchantment', 3, 0.12, desc='an enchantment spell cast: an airy rising whoosh + a glass note')
def _(r, p):
    x = buf(0.3)
    place(x, breath(r, 0.2, 0.55, 1.0 * p, 1.6 * p, 'hh', 0.6, 0.45), 0, 0.7)
    place(x, glass(midi(pick(r, [A5, D6, F6])), r, 0.22, 0.18, 0.02), 0.1, 0.45)
    return x


@sound('cast_instant', 4, 0.1, desc='an instant cast: a quick bright flick upward + a glint')
def _(r, p):
    x = buf(0.22)
    d = r.uniform(0.08, 0.1)
    place(x, swish(r, d, 1500 * p, 5000 * p, 0.45, 0.75, 1.6, 1.0, 0.3), 0, 0.8)
    place(x, glass(midi(pick(r, [E6, D6, A5, E6])), r, 0.12, 0.06), d - 0.01, 0.4)
    return x


@sound('cast_sorcery', 3, 0.12, desc='a sorcery cast: a slower, deeper whoosh + a bowl')
def _(r, p):
    x = buf(0.3)
    place(x, breath(r, 0.2, 0.55, 0.8 * p, 1.05 * p, 'ah', 0.3), 0, 0.7)
    place(x, bowl(midi(pick(r, [A4, D5, A4])), r, 0.2, 0.6), 0.12, 0.4)
    return x


@sound('cast_planeswalker', 3, 0.12, desc='a planeswalker cast: a whoosh + bowl + a harp note')
def _(r, p):
    x = buf(0.4)
    place(x, breath(r, 0.22, 0.55, 0.9 * p, 1.3 * p, 'oh', 0.35), 0, 0.7)
    place(x, bowl(midi(D5), r, 0.28, 0.8), 0.13, 0.4)
    place(x, ks(pick(r, [A4, F4, A4]), 0.24, r, 0.3, 0.55), 0.17, 0.3)
    return x


@sound('ability', 4, 0.08, desc='an ability activated: a tick + a small glass note')
def _(r, p):
    x = buf(0.18)
    place(x, tick(r, 3200 * p), 0, 0.4)
    place(x, glass(midi(pick(r, [A6, D6, F6, A6])), r, 0.16, 0.08), 0.003, 0.7)
    return x


@sound('resolve', 4, 0.08, desc='your spell resolves: a short clean confirm (tick + harp dyad)')
def _(r, p):
    x = buf(0.24)
    place(x, tick(r, 3000 * p, 0.0012), 0, 0.3)
    a, b = pick(r, [(D4, A4), (A4, D5), (D4, A4), (F4, A4)])
    place(x, ks(a, 0.2, r, 0.16, 0.55), 0.004, 0.55)
    place(x, ks(b, 0.2, r, 0.16, 0.55), 0.004 + r.uniform(0.008, 0.016), 0.45)
    return x


@sound('token', 4, 0.1, desc='a token created: a small pop + a sparkle')
def _(r, p):
    x = buf(0.2)
    place(x, drop(r, r.uniform(1100, 1300) * p, 0.05), 0, 0.7)
    place(x, glass(midi(pick(r, [D6, A6, F6, D6])), r, 0.15, 0.06), 0.025, 0.35)
    return x


@sound('treasure', 3, 0.08, desc='a Treasure created: a tiny coin clink')
def _(r, p):
    x = buf(0.24)
    f = r.uniform(2600, 3000) * p
    place(x, metal(f, r, 0.18, 0.07, 4), 0, 0.7)
    place(x, metal(f * r.uniform(1.06, 1.12), r, 0.14, 0.05, 4), 0.055 + r.uniform(0, 0.02), 0.4)
    return x


@sound('counter_add', 4, 0.06, desc='a counter added: two soft ticks rising')
def _(r, p):
    x = buf(0.14)
    a, b = pick(r, [(A5, D6), (D6, E6), (A5, D6), (F5, A5)])
    place(x, marimba(a, r, 0.06, 0.025, 0.0003), 0, 0.6)
    place(x, marimba(b, r, 0.08, 0.03, 0.0003), 0.045 + r.uniform(0, 0.008), 0.7)
    return x


@sound('counter_remove', 4, 0.06, desc='a counter removed: two soft ticks falling')
def _(r, p):
    x = buf(0.14)
    a, b = pick(r, [(D6, A5), (E6, D6), (D6, A5), (A5, F5)])
    place(x, marimba(a, r, 0.06, 0.025, 0.0003), 0, 0.7)
    place(x, marimba(b, r, 0.08, 0.03, 0.0003), 0.045 + r.uniform(0, 0.008), 0.55)
    return x


@sound('loyalty', 3, 0.1, desc='a loyalty ability: a short breath + a bowl and harp note')
def _(r, p):
    x = buf(0.28)
    place(x, breath(r, 0.12, 0.5, 1.0 * p, 1.3 * p, 'oh', 0.35), 0, 0.5)
    place(x, bowl(midi(pick(r, [A4, D5, A4])), r, 0.26, 0.5), 0.05, 0.55)
    place(x, ks(D5, 0.2, r, 0.2, 0.5), 0.06, 0.25)
    return x


# ---- combat
@sound('attack', 3, 0.1, desc='attackers declared: a forward whoosh + a light two-note horn call')
def _(r, p):
    x = buf(0.3)
    place(x, swish(r, 0.16, 900 * p, 2800 * p, 0.5, 0.75, 1.6, 1.0, 0.2), 0, 0.45)
    place(x, horn(r, [D4, A4] if r.random() < 0.6 else [A3, D4], 0.26, 0.4, 1600), 0.03, 0.75)
    return x


@sound('block', 3, 0.08, desc='a block: a clean tap on a round shield')
def _(r, p):
    x = buf(0.2)
    f = r.uniform(480, 540) * p
    plate = resonate(mallet(r, 0.0005, 0.1), [f, 1.59 * f, 2.14 * f, 2.65 * f, 3.5 * f], [1, .6, .4, .25, .12],
                     [.05, .035, .025, .018, .012], 0.2, r)
    place(x, plate, 0, 0.8)
    place(x, tick(r, 3500 * p, 0.0008), 0, 0.35)
    place(x, metal(r.uniform(2400, 2700) * p, r, 0.1, 0.03, 3), 0.001, 0.12)            # the rim
    return x


def _hit(r, p, w):
    """A mild, clean slash. w (0..1): weight - longer, wider, a hint more body; never a thud.
    The blade: a band-passed air swish gliding down 6 -> 1.5 kHz, loudest just before the cut;
    the cut: a faint metallic 'shing' and a crisp edge tick; heavier hits add a tiny soft body under the cut."""
    d = 0.075 + 0.06 * w + r.uniform(-0.006, 0.006)
    dur = d + 0.16 + 0.08 * w
    x = buf(dur)
    f0 = (4800 - 500 * w) * p
    f1 = (1600 - 300 * w) * p * r.uniform(0.95, 1.05)
    place(x, swish(r, d, f0, f1, 0.42 + 0.12 * w, 0.72, 2.2, 0.9, 0.15), 0, 1.0)      # the swish
    cut = d * 0.72
    place(x, tick(r, 3600 * p, 0.0007), cut, 0.35 + 0.1 * w)                          # the edge meets
    place(x, shing(r, r.uniform(2900, 3300) * (1 - 0.08 * w), 0.16 + 0.08 * w, 0.05 + 0.03 * w), cut, 0.18 + 0.06 * w)
    tail = swish(r, 0.05 + 0.04 * w, f1, f1 * 0.7, 0.6, 0.15, 1.0, 1.4)              # air closing behind the blade
    place(x, tail, cut + 0.004, 0.3 + 0.1 * w)
    if w > 0.2:                                                                       # a small soft body, not a boom
        fb = r.uniform(300, 340) * (1 - 0.12 * w)
        body = resonate(mallet(r, 0.0012, 0.1), [fb, 2.3 * fb, 3.9 * fb], [1, .4, .15], [.03, .015, .008], 0.1, r)
        place(x, body, cut + 0.002, 0.28 * w)
    return x


@sound('hit_light', 4, 0.1, 10000, desc='light damage (1-2): a quick, light slash')
def _(r, p):
    return _hit(r, p, 0.0)


@sound('hit_medium', 4, 0.11, 10000, desc='medium damage (3-6): a fuller slash with a brighter ring')
def _(r, p):
    return _hit(r, p, 0.5)


@sound('hit_heavy', 3, 0.12, 10000, desc='heavy damage (7+): a longer, wider slash with a small body under the cut')
def _(r, p):
    return _hit(r, p, 1.0)


@sound('life_loss', 3, 0.1, desc='life lost (no damage): a soft falling minor third')
def _(r, p):
    x = buf(0.36)
    a, b = pick(r, [(C6, A5), (D6, B5), (C6, A5)])
    for i, (m, at, g) in enumerate(((a, 0.0, 0.8), (b, 0.11, 0.75))):
        place(x, mellow(m, r, 0.24, 0.12 + 0.05 * i, 0.003, -0.25 * i, 0.4, 0.12), at, g)          # the 2nd note sags a little
        place(x, mellow(m - 12, r, 0.24, 0.1, 0.004), at, 0.3 * g)                      # soft octave below for warmth
        place(x, tick(r, 2400, 0.001), at, 0.08)
    return x


@sound('life_gain', 3, 0.14, desc='life gained: a bright rising G-B-D celesta arpeggio with a shimmer')
def _(r, p):
    x = buf(0.52)
    notes = pick(r, [(G5, B5, D6), (D5, G5, B5, D6), (G5, B5, D6)])
    step = r.uniform(0.055, 0.068)
    for i, m in enumerate(notes):
        place(x, celesta(m, r, 0.4, 0.22 + 0.08 * (i == len(notes) - 1), 1.0, 0.1), step * i + r.uniform(0, 0.004),
              0.55 + 0.15 * i / max(1, len(notes) - 1))
    last = step * (len(notes) - 1)
    place(x, glass(midi(notes[-1] + 12), r, 0.3, 0.16), last + 0.003, 0.12)                # an octave sheen on the top note
    place(x, sparkle(r, 0.18, 3, [D6, G6, A6, D7], 0.05, rising=True), last + 0.03, 0.28)   # a gentle shimmer
    place(x, breath(r, 0.3, 0.6, 1.5, 2.0, 'hh', 1.0, 0.5), 0.0, 0.06)                      # air rising underneath
    return x


@sound('destroy', 3, 0.08, desc='your permanent destroyed: a dry crack and splinters')
def _(r, p):
    x = buf(0.2)
    for k in range(int(r.integers(6, 10))):                                             # the crack: a quick burst of dry grains
        place(x, grain(r, r.uniform(0.001, 0.003), r.uniform(1200, 4000) * p, 0.9), 0.0025 * k + r.uniform(0, 0.002), r.uniform(0.5, 1))
    place(x, nrm(fft_filter(noise(0.03, r), lp=3500, hp=900) * env(0.03, 0.0005, 0.007)), 0, 0.5)
    place(x, marimba(r.uniform(520, 620) * p, r, 0.06, 0.012, 0.0003), 0.001, 0.4)      # dry wood body
    place(x, crackle(r, 0.14, 180, (1800, 4200), (0.0006, 0.0016), 0.045), 0.01, 0.6)  # splinters
    return x


@sound('exile', 3, 0.14, desc='your permanent exiled: an airy shimmer that lifts away and vanishes')
def _(r, p):
    x = buf(0.36)
    place(x, breath(r, 0.3, 0.35, 1.0 * p, 2.0 * p, 'hh', 0.7, 0.45), 0, 0.6)
    place(x, sparkle(r, 0.26, 5, [A5, D6, F6, A6, D7], 0.05, rising=True), 0.04, 0.45)
    return x


@sound('dies', 3, 0.12, 10000, desc='your creature dies: a soft low falling tone + a little dust')
def _(r, p):
    x = buf(0.38)
    m = pick(r, [A4, D5, A4])
    place(x, mellow(m, r, 0.34, 0.14, 0.006, -5, 0.35, 0.12), 0, 0.7)                  # falls a fourth, softly
    place(x, mellow(m - 12, r, 0.34, 0.12, 0.008, -5, 0.2, 0.0), 0, 0.35)
    place(x, crackle(r, 0.22, 90, (2000, 4500), (0.0006, 0.0018), 0.08), 0.06, 0.25)    # dust settling
    place(x, snap(r, 0.85 * p, 0.05, 0.3), 0, 0.3)
    return x


@sound('equip', 4, 0.08, desc='equip: a leather strap pulled + a buckle clink')
def _(r, p):
    x = buf(0.22)
    place(x, friction(r, 0.06, 1000, 4500, 0.7) * swell(0.06, 0.6), 0, 0.4)            # strap
    f = r.uniform(1900, 2200) * p
    place(x, metal(f, r, 0.12, 0.045, 4), 0.055, 0.6)                                   # buckle
    place(x, metal(f * 1.18, r, 0.06, 0.02, 3), 0.085 + r.uniform(0, .01), 0.25)
    return x


# ---- turn flow and attention cues
@sound('turn_start', 3, 0.12, desc='your turn: the music\'s opening interval A -> D, plucked, over a light bowl')
def _(r, p):
    x = buf(0.55)
    a, d = pick(r, [(A4, D5), (A4, D5), (A3, D4)])
    place(x, ks(a, 0.3, r, 0.35, 0.55), 0, 0.55)
    place(x, ks(d, 0.42, r, 0.45, 0.55), 0.14 + r.uniform(-0.005, 0.005), 0.62)
    place(x, bowl(midi(D5), r, 0.45, 0.8), 0.14, 0.18)
    return x


@sound('turn_end', 3, 0.1, desc='turn ends / draw game: D -> A, plucked, falling')
def _(r, p):
    x = buf(0.3)
    place(x, ks(D5, 0.16, r, 0.18, 0.5), 0, 0.5)
    place(x, ks(A4, 0.22, r, 0.22, 0.5), 0.09, 0.45)
    return x


@sound('priority', 3, 0.06, desc='the table waits for you: a barely-there tick + glint')
def _(r, p):
    x = buf(0.14)
    place(x, tick(r, 2800 * p), 0, 0.4)
    place(x, glass(midi(A6), r, 0.12, 0.05), 0.002, 0.5)
    return x


@sound('warn', 3, 0.08, desc='a warning / notice: two quick taps on a tuned block')
def _(r, p):
    x = buf(0.3)
    for i, m in enumerate([D5, F5]):
        place(x, marimba(m, r, 0.15, 0.06, 0.0004), 0.12 * i, 0.7)
        place(x, marimba(m + 12, r, 0.12, 0.04, 0.0003), 0.12 * i, 0.3)
        place(x, tick(r, 3000), 0.12 * i, 0.15)
    return x


@sound('target_lock', 4, 0.06, desc='a target picked: a crisp lock-on tick + glint')
def _(r, p):
    x = buf(0.16)
    place(x, tick(r, 3800 * p, 0.0008), 0, 0.5)
    place(x, glass(midi(pick(r, [E6, D6, A5, E6])), r, 0.14, 0.05), 0.002, 0.45)
    return x


@sound('coin', 3, 0.08, desc='a coin flip: a flick ping, a spin and a landing')
def _(r, p):
    x = buf(0.42)
    f = r.uniform(2600, 2900) * p
    place(x, metal(f, r, 0.08, 0.03, 4), 0, 0.5)                                         # thumb flick
    n = n_samples(0.25); t = np.arange(n) / SR
    spin = (0.5 + 0.5 * np.sin(2 * np.pi * np.cumsum(14 + 40 * t / 0.25) / SR)) * np.linspace(0.7, 0.2, n)
    place(x, metal(f * 0.97, r, 0.25, 0.25, 4) * spin, 0.02, 0.2)                         # spinning
    place(x, snap(r, 1.2 * p, 0.05, 0.3), 0.31, 0.4)                                     # lands
    place(x, metal(f, r, 0.08, 0.02, 3), 0.312, 0.3)
    return x


@sound('dice', 3, 0.07, desc='a die roll: a small die tumbling to rest')
def _(r, p):
    x = buf(0.4)
    t, gap, g = 0.0, 0.085, 1.0
    for _ in range(int(r.integers(5, 8))):
        place(x, marimba(r.uniform(1100, 1500) * p, r, 0.04, 0.008, 0.0002), t, g * 0.6)
        place(x, tick(r, r.uniform(2500, 3500)), t, g * 0.35)
        t += gap * r.uniform(0.75, 1.2); gap *= 0.8; g *= 0.78
    return x


@sound('heartbeat', 2, 0.03, 1500, desc='low life (optional): a soft heartbeat')
def _(r, p):
    x = buf(0.4)
    for at, g in ((0, 1), (0.22, 0.7)):
        place(x, drum(56 * p, r, 0.16, 0.06, 0.008, 0.02), at, g)
    return fft_filter(x, lp=300)


@sound('victory', 2, 0.14, desc='you win: a rising harp arpeggio to D, horn, sparkle')
def _(r, p):
    x = buf(1.5)
    notes = [D4, F4, A4, D5, F5] if r.random() < 0.5 else [A3, D4, E4, A4, D5]
    for i, m in enumerate(notes):
        place(x, ks(m, 1.1, r, 0.7, 0.55), 0.075 * i + r.uniform(0, 0.008), 0.42)
    last = 0.075 * (len(notes) - 1)
    place(x, bowl(midi(D4), r, 1.3, 1.4), 0, 0.2)
    place(x, horn(r, [D4, A4, D5], 1.0, 0.35, 1600), last + 0.02, 0.3)
    place(x, celesta(D6, r, 0.8, 0.5, 1.0, 0.1), last + 0.06, 0.25)
    place(x, sparkle(r, 0.6, 5, [D6, F6, A6, E6], 0.08), last + 0.08, 0.12)
    return x


@sound('defeat', 2, 0.14, 9000, desc='you lose: a slow falling D-C-A with a low horn')
def _(r, p):
    x = buf(1.5)
    place(x, bowl(midi(D3) if r.random() < 0.5 else midi(A2), r, 1.5, 1.6), 0, 0.35)
    for i, m in enumerate([D5, C5, A4]):
        place(x, ks(m, 0.9, r, 0.5, 0.4), 0.12 + 0.28 * i, 0.4)
    place(x, horn(r, [D3, A3], 1.1, 0.4, 700), 0.2, 0.35)
    return x


# ---- commander entrance: one gentle stinger per colour
@sound('cmd_boom', 3, 0.12, 8000, desc='(spare) a commander arrives: a drawn breath + a soft frame drum')
def _(r, p):
    x = buf(0.6)
    place(x, breath(r, 0.28, 0.9, 0.7, 1.0, 'oh', 0.2), 0, 0.4)
    place(x, drum(r.uniform(110, 125) * p, r, 0.3, 0.14, 0.002, 0.4), 0.27, 0.8)
    return x


@sound('cmd_W', 3, 0.14, desc='a white commander: bowl + bright air + high glints')
def _(r, p):
    x = buf(0.9)
    place(x, bowl(midi(A4), r, 0.9, 1.0), 0, 0.45)
    place(x, breath(r, 0.6, 0.35, 1.5, 2.0, 'hh', 1.0, 0.5), 0, 0.3)
    place(x, sparkle(r, 0.6, 6, [A5, D6, E6, A6], 0.08, rising=True), 0.05, 0.3)
    return x


@sound('cmd_U', 3, 0.14, desc='a blue commander: bowl + falling water drops')
def _(r, p):
    x = buf(0.9)
    place(x, bowl(midi(D5), r, 0.9, 1.0), 0, 0.4)
    place(x, nrm(fft_filter(noise(0.7, r), lp=3000, hp=600) * swell(0.7, 0.4)), 0, 0.08)
    for i in range(5):
        place(x, drop(r, r.uniform(900, 1500) * p), 0.05 + 0.12 * i + r.uniform(0, 0.04), 0.45 * (1 - i / 6))
    return x


@sound('cmd_B', 3, 0.14, 7000, desc='a black commander: a dark low horn and bowl')
def _(r, p):
    x = buf(0.9)
    place(x, horn(r, [D3, F3, D4], 0.85, 0.35, 1500), 0, 0.55)
    place(x, bowl(midi(D5), r, 0.9, 1.2), 0.05, 0.35)
    place(x, nrm(fft_filter(noise(0.7, r), lp=1200, hp=200) * swell(0.7, 0.3)), 0, 0.08)
    return x


@sound('cmd_R', 3, 0.12, desc='a red commander: a horn call + crackling embers')
def _(r, p):
    x = buf(0.9)
    place(x, horn(r, [D4, A4], 0.8, 0.3, 1600), 0, 0.5)
    place(x, drum(r.uniform(150, 170) * p, r, 0.25, 0.1, 0.0015, 0.5), 0, 0.3)
    place(x, crackle(r, 0.7, 35, (1800, 5000), (0.0004, 0.0012), 0.35), 0.02, 0.35)
    return x


@sound('cmd_G', 3, 0.12, desc='a green commander: hollow wood knocks, a horn and leaves')
def _(r, p):
    x = buf(0.9)
    place(x, marimba(r.uniform(290, 320) * p, r, 0.2, 0.08, 0.0006), 0, 0.5)
    place(x, marimba(r.uniform(390, 420) * p, r, 0.15, 0.06, 0.0006), 0.16, 0.35)
    place(x, horn(r, [D4, A4], 0.75, 0.4, 1300), 0.03, 0.4)
    place(x, crackle(r, 0.6, 50, (2200, 4500), (0.004, 0.012), 0.3), 0.03, 0.3)
    return x


@sound('cmd_C', 3, 0.14, desc='a colourless commander: a stone click + two bowls (D, A)')
def _(r, p):
    x = buf(0.9)
    place(x, marimba(r.uniform(900, 1000) * p, r, 0.06, 0.012, 0.0002), 0, 0.35)
    place(x, bowl(midi(D5), r, 0.9, 1.1), 0.01, 0.45)
    place(x, bowl(midi(A5), r, 0.8, 0.9), 0.12, 0.3)
    return x


# ---------------------------------------------------------------- render
# Per sound: (max length s, level dB vs the -30 LUFS target, high-pass Hz). Defaults: 0.25 s, 0 dB, 160 Hz.
# R10: high-passes raised (most 150-220 Hz); life_gain +1 dB and hits +0.5..1.5 dB so they read over the music.
SOFT_DEFAULT = (0.25, 0.0, 160)
SOFT = {
    'ui_click': (0.06, -9, 400), 'ui_hover': (0.05, -13, 800), 'ui_open': (0.15, -10, 400), 'ui_confirm': (0.24, -8, 300),
    'shuffle': (0.42, -2, 300), 'tap': (0.1, -6, 400), 'untap': (0.08, -7, 400), 'draw': (0.16, -3, 400), 'peek': (0.24, -3, 400),
    'discard': (0.22, -2, 250),
    'land_W': (0.3, -2, 200), 'land_U': (0.28, -2, 200), 'land_B': (0.28, -2, 150), 'land_R': (0.28, -2, 200),
    'land_G': (0.28, -2, 180), 'land_C': (0.2, -2, 200),
    'enter_creature': (0.3, -1, 150), 'enter_artifact': (0.22, -2, 200), 'enter_enchantment': (0.32, -2, 200),
    'enter_planeswalker': (0.42, -1, 160),
    'cast_creature': (0.28, 0, 150), 'cast_enchantment': (0.3, 0, 200), 'cast_planeswalker': (0.4, 0, 160),
    'cast_instant': (0.22, 0, 250), 'cast_sorcery': (0.3, 0, 160), 'cast_artifact': (0.26, 0, 200),
    'resolve': (0.24, -2, 150), 'ability': (0.18, -3, 250), 'token': (0.2, -1, 250), 'treasure': (0.24, -1, 400),
    'hit_light': (0.24, 0.5, 300), 'hit_medium': (0.3, 1, 250), 'hit_heavy': (0.36, 1.5, 200),
    'attack': (0.3, 1, 150), 'block': (0.2, 1, 200), 'warn': (0.3, 1, 200), 'priority': (0.14, -6, 300),
    'turn_start': (0.55, 0, 150), 'turn_end': (0.3, -4, 200), 'target_lock': (0.16, -3, 300),
    'life_gain': (0.52, 1, 250), 'life_loss': (0.36, -1, 180), 'counter_add': (0.14, -4, 300), 'counter_remove': (0.14, -4, 300),
    'exile': (0.36, -1, 300), 'dies': (0.38, 0, 120), 'destroy': (0.2, -1, 200), 'equip': (0.22, 0, 300),
    'coin': (0.42, -1, 400), 'dice': (0.4, -1, 400),
    'heartbeat': (0.4, -4, 40), 'victory': (1.5, 3, 120), 'defeat': (1.5, 3, 70),
    'cmd_W': (0.9, 1, 150), 'cmd_U': (0.9, 1, 150), 'cmd_B': (0.9, 1, 80), 'cmd_R': (0.9, 1, 130), 'cmd_G': (0.9, 1, 130),
    'cmd_C': (0.9, 1, 150), 'cmd_boom': (0.6, -2, 80),
}
TARGET_LUFS = -30.0
PEAK_CEILING_DB = -12.0
MAX_LIMIT_DB = 6.0          # the limiter may shave at most this much off the sharpest transient


def loudness_400ms(x):
    """Momentary-style loudness (dB, approx. LUFS): K-weighting approximation, loudest 400 ms window."""
    k = fft_filter(x, hp=100, order=1, shelf=[(1700, 4.0, 'high')])
    w = n_samples(0.4)
    sq = np.concatenate([k ** 2, np.zeros(max(0, w - len(k)))])
    c = np.cumsum(np.concatenate([[0], sq]))
    ms = (c[w:] - c[:-w]) / w
    return -0.691 + 10 * np.log10(np.max(ms) + 1e-12)


def limit(x, ceil, look=0.0015, release=0.04):
    """Transparent lookahead peak limiter (gain riding, no clipping): gain <= ceil/|x| around every peak, then a
    smooth attack (raised-cosine over the lookahead) and an exponential release. At most MAX_LIMIT_DB of reduction."""
    a = np.abs(x)
    need = np.clip(ceil / np.maximum(a, 1e-12), 10 ** (-MAX_LIMIT_DB / 20), 1.0)
    w = max(1, n_samples(look))
    from numpy.lib.stride_tricks import sliding_window_view
    g = sliding_window_view(np.concatenate([np.ones(w), need, np.ones(w)]), 2 * w + 1).min(axis=1)
    k = np.hanning(w + 2)[1:-1]; k /= k.sum()
    g = np.minimum(g, np.convolve(np.concatenate([np.ones(w), g, np.ones(w)]), k, 'same')[w:-w])
    rel = 1 - np.exp(-1 / (release * SR))
    out = g.copy()
    for i in range(1, len(out)):                    # release: rise slowly back to unity
        out[i] = min(g[i], out[i - 1] + (1 - out[i - 1]) * rel)
    return x * out


def soften(x, rng, name, spec):
    mx, lvl, hp = SOFT.get(name, SOFT_DEFAULT)
    # R10: tame the low end, keep the presence band, de-harsh only the very top (shelf above 9 kHz, 14 kHz low-pass)
    x = fft_filter(x, lp=spec['lp'], hp=hp, order=2, shelf=[(9000, -4.0, 'high')])
    x = fade(x, 0.0008, 0.0)                     # raised from zero: no click at the start, the transient kept
    wet = convolve(x, room())                    # the shared small bright room (high-passed: no mud)
    x = np.concatenate([x, np.zeros(len(wet) - len(x))]) + spec['room'] * wet
    x = trim_silence(x, -50, 0.01)
    n = n_samples(mx)
    if len(x) > n:
        x = x[:n]
    x = x - np.mean(x)                           # no DC offset
    x = fade(x, 0.0008, min(0.06, len(x) / SR * 0.35))
    ceil = 10 ** ((PEAK_CEILING_DB - 1.5) / 20)  # a hard ceiling for every sound, with room for codec overshoot
    for _ in range(2):                           # normalise -> limit the transient -> normalise again
        x = x * 10 ** ((TARGET_LUFS + lvl - loudness_400ms(x)) / 20)
        if np.max(np.abs(x)) > ceil:
            x = limit(x, ceil)
    peak = np.max(np.abs(x)) + 1e-12
    if peak > ceil:
        x *= ceil / peak
    return x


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
        files = []
        for v in range(spec['variants']):
            seed = sum(map(ord, name)) * 97 + v * 7919 + 10          # +10: the R10 palette
            rng = np.random.default_rng(seed)
            p = 1.0 + (v - (spec['variants'] - 1) / 2) * 0.03 + rng.uniform(-0.01, 0.01)   # non-tonal layers only
            x = spec['fn'](rng, p)
            x = soften(x, rng, name, spec)
            wav = os.path.join(OUT, f'{name}_{v + 1}.wav')
            write_wav(wav, x)
            out = encode(wav, os.path.join(OUT, f'{name}_{v + 1}.ogg'), quality=6)
            files.append(os.path.basename(out))
            total += os.path.getsize(out)
        manifest[name] = {'v': spec['variants'], 'ext': os.path.splitext(files[0])[1][1:], 'gain': 0}
        print(f'{name:18s} {spec["variants"]} x {len(x) / SR:4.2f}s  loud {loudness_400ms(x):6.1f}  peak {20 * np.log10(np.max(np.abs(x)) + 1e-12):6.1f} dBFS')
    with open(manifest_path, 'w') as f:
        json.dump({'note': 'Original sounds synthesised by tools/audio/render_sfx.py (R10 palette: clean earcons - air swishes, '
                           'celesta, glass, harp, small metal and wood, card and paper, in D Dorian); each normalised to about '
                           '-30 LUFS (UI quieter), peaks <= -12 dBFS. gain = extra dB applied by the app.',
                   'sounds': dict(sorted(manifest.items())), 'rev': time.strftime('%Y%m%d%H%M%S')}, f, indent=1)
    print(f'wrote {OUT} ({total / 1024:.0f} KiB this run)')


def descriptions():
    """{name: one-line meaning} for the audition page."""
    return {k: v['desc'] for k, v in S.items()}


if __name__ == '__main__':
    render(set(sys.argv[1:]) or None)

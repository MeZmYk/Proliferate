# Small numpy-only DSP kit for Proliferate's original sounds and music. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
# Everything here is synthesis from scratch (oscillators, noise, filters, synthetic reverb) - no samples.
import os
import subprocess
import wave

import numpy as np

SR = 44100


def t_axis(dur, sr=SR):
    return np.arange(int(round(dur * sr))) / sr


def n_samples(dur, sr=SR):
    return int(round(dur * sr))


def noise(dur, rng, sr=SR):
    return rng.standard_normal(n_samples(dur, sr))


# ---------------------------------------------------------------- envelopes
def exp_env(dur, tau, sr=SR):
    """Exponential decay with time constant tau (s)."""
    t = t_axis(dur, sr)
    return np.exp(-t / max(tau, 1e-4))


def adsr(dur, a, d, s, r, sr=SR, curve=3.0):
    """Attack/decay/sustain/release, total length dur (release included at the end)."""
    n = n_samples(dur, sr)
    env = np.zeros(n)
    na, nd, nr = n_samples(a, sr), n_samples(d, sr), n_samples(r, sr)
    na = max(1, min(na, n)); nd = min(nd, n - na); nr = min(nr, n - na - nd)
    ns = n - na - nd - nr
    i = 0
    env[i:i + na] = (np.linspace(0, 1, na)) ** 1.5; i += na
    if nd > 0:
        env[i:i + nd] = s + (1 - s) * np.exp(-curve * np.linspace(0, 1, nd)); i += nd
    if ns > 0:
        env[i:i + ns] = env[i - 1] if i > 0 else s; i += ns
    if nr > 0:
        start = env[i - 1] if i > 0 else s
        env[i:i + nr] = start * np.exp(-curve * 1.6 * np.linspace(0, 1, nr)) * np.linspace(1, 0, nr) ** 0.5
    return env


def fade(x, fin=0.002, fout=0.01, sr=SR):
    x = x.copy()
    a, b = min(len(x), n_samples(fin, sr)), min(len(x), n_samples(fout, sr))
    if a > 0: x[:a] *= np.linspace(0, 1, a)
    if b > 0: x[-b:] *= np.linspace(1, 0, b) ** 2
    return x


# ---------------------------------------------------------------- oscillators
def sweep_phase(f0, f1, dur, curve='exp', sr=SR):
    """Phase (radians) of a sine gliding f0 -> f1."""
    n = n_samples(dur, sr)
    k = np.linspace(0, 1, n)
    if curve == 'exp':
        f = f0 * (f1 / f0) ** k
    else:
        f = f0 + (f1 - f0) * k
    return 2 * np.pi * np.cumsum(f) / sr


def sine_glide(f0, f1, dur, tau=None, curve='exp', sr=SR):
    """Pitch-falling/rising sine; with tau the pitch moves exponentially fast toward f1 (drum-like)."""
    n = n_samples(dur, sr)
    t = np.arange(n) / sr
    if tau is not None:
        f = f1 + (f0 - f1) * np.exp(-t / tau)
    elif curve == 'exp':
        f = f0 * (f1 / f0) ** (t / max(dur, 1e-6))
    else:
        f = f0 + (f1 - f0) * t / max(dur, 1e-6)
    return np.sin(2 * np.pi * np.cumsum(f) / sr)


def modal(freqs, amps, taus, dur, rng=None, detune=0.0, sr=SR):
    """Sum of decaying sine modes (bells, wood, metal, glass)."""
    t = t_axis(dur, sr)
    out = np.zeros_like(t)
    for f, a, tau in zip(freqs, amps, taus):
        if rng is not None and detune:
            f *= 1 + rng.uniform(-detune, detune)
        ph = rng.uniform(0, 2 * np.pi) if rng is not None else 0
        out += a * np.sin(2 * np.pi * f * t + ph) * np.exp(-t / tau)
    return out


def additive(f0, dur, amp_fn, sr=SR, vib_rate=0.0, vib_depth=0.0, vib_delay=0.25, max_f=6000, phases=None, drift=None):
    """Harmonic additive tone. amp_fn(freq_array) -> amplitude per harmonic. Vibrato depth in semitones."""
    n = n_samples(dur, sr)
    t = np.arange(n) / sr
    fm = np.ones(n)
    if vib_rate and vib_depth:
        ramp = np.clip(t / max(vib_delay, 1e-3), 0, 1)
        fm = 2 ** (vib_depth * ramp * np.sin(2 * np.pi * vib_rate * t + (phases[0] if phases is not None else 0)) / 12)
    if drift is not None:
        fm = fm * drift
    base = 2 * np.pi * np.cumsum(f0 * fm) / sr
    out = np.zeros(n)
    kmax = max(1, int(max_f / f0))
    ks = np.arange(1, kmax + 1)
    amps = amp_fn(ks * f0)
    for k, a in zip(ks, amps):
        if a < 1e-4:
            continue
        out += a * np.sin(k * base + (phases[k % len(phases)] if phases is not None else 0))
    return out


# ---------------------------------------------------------------- filters
def _bw(f, fc, order):
    return 1.0 / np.sqrt(1 + (f / fc) ** (2 * order))


def fft_filter(x, lp=None, hp=None, order=2, sr=SR, shelf=None):
    """Zero-phase static filtering in the frequency domain (fine for one-shot sounds and whole stems).
    shelf: list of (freq, gain_db, 'low'|'high') smooth shelves."""
    n = len(x)
    if n == 0:
        return x
    N = 1 << int(np.ceil(np.log2(n + 1024)))
    X = np.fft.rfft(x, N)
    f = np.fft.rfftfreq(N, 1 / sr)
    H = np.ones_like(f)
    if lp: H *= _bw(f, lp, order)
    if hp: H *= 1.0 / np.sqrt(1 + (hp / np.maximum(f, 1e-6)) ** (2 * order))
    if shelf:
        for fc, gdb, kind in shelf:
            g = 10 ** (gdb / 20)
            s = 1 / (1 + (f / fc) ** 2) if kind == 'low' else (f / fc) ** 2 / (1 + (f / fc) ** 2)
            H *= 1 + (g - 1) * s
    return np.fft.irfft(X * H, N)[:n]


def bandpass(x, fc, q=1.0, sr=SR):
    """Zero-phase resonant band (gaussian in log-frequency)."""
    n = len(x)
    N = 1 << int(np.ceil(np.log2(n + 1024)))
    X = np.fft.rfft(x, N)
    f = np.maximum(np.fft.rfftfreq(N, 1 / sr), 1.0)
    width = 1.0 / max(q, 0.05)
    H = np.exp(-0.5 * (np.log2(f / fc) / (width * 0.5)) ** 2)
    return np.fft.irfft(X * H, N)[:n]


def svf(x, fc, q=0.7, mode='lp', sr=SR):
    """Time-varying state-variable filter (Chamberlin, oversampled 2x). fc may be an array (sweeps).
    Pure python loop - only for short one-shots."""
    n = len(x)
    fc = np.broadcast_to(np.asarray(fc, dtype=float), (n,))
    f = 2 * np.sin(np.pi * np.minimum(fc, sr / 6) / (2 * sr))
    damp = 1.0 / max(q, 0.5)
    lp = bp = 0.0
    out = np.empty(n)
    xs = x.tolist(); fs = f.tolist()
    sel = {'lp': 0, 'bp': 1, 'hp': 2}[mode]
    for i in range(n):
        fi = fs[i]; xi = xs[i]
        for _ in range(2):
            hp = xi - lp - damp * bp
            bp += fi * hp
            lp += fi * bp
        out[i] = lp if sel == 0 else bp if sel == 1 else hp
    return out


def one_pole_lp(x, fc, sr=SR):
    a = np.exp(-2 * np.pi * fc / sr)
    out = np.empty_like(x)
    y = 0.0
    for i, v in enumerate(x.tolist()):
        y = (1 - a) * v + a * y
        out[i] = y
    return out


# ---------------------------------------------------------------- effects
def saturate(x, drive=1.5):
    return np.tanh(x * drive) / np.tanh(drive)


def make_ir(seconds, rng, damping=4000, predelay=0.012, early=True, sr=SR, brightness=0.5):
    """Synthetic room/hall impulse response: early reflections + exponentially decaying noise whose
    high end dies faster (damping), normalised."""
    n = n_samples(seconds + predelay, sr)
    t = np.arange(n) / sr
    tail = rng.standard_normal(n)
    rt = seconds
    env = np.exp(-6.9 * t / rt)   # -60 dB at rt
    bright = fft_filter(tail, lp=damping, order=1) * env
    dark = fft_filter(tail, lp=damping * 0.25, order=1) * np.exp(-6.9 * t / (rt * 1.3))
    ir = brightness * bright + (1 - brightness) * dark
    pd = n_samples(predelay, sr)
    ir[:pd] = 0
    ir[pd:pd + 64] *= np.linspace(0, 1, min(64, n - pd))
    if early:
        for k in range(8):
            d = pd + int(rng.uniform(0.002, 0.03) * sr)
            if d < n:
                ir[d] += rng.uniform(-1, 1) * 0.8 * (1 - k / 10)
    ir /= np.sqrt(np.sum(ir ** 2)) + 1e-9
    return ir


def convolve(x, ir):
    n = len(x) + len(ir) - 1
    N = 1 << int(np.ceil(np.log2(n)))
    return np.fft.irfft(np.fft.rfft(x, N) * np.fft.rfft(ir, N), N)[:n]


def reverb(x, rng, seconds=1.2, mix=0.25, damping=5000, predelay=0.012, brightness=0.5, keep_len=False):
    ir = make_ir(seconds, rng, damping=damping, predelay=predelay, brightness=brightness)
    wet = convolve(x, ir)
    dry = np.concatenate([x, np.zeros(len(wet) - len(x))])
    out = dry * (1 - mix * 0.5) + wet * mix
    return out[:len(x)] if keep_len else out


def trim_silence(x, thresh_db=-60, pad=0.01, sr=SR):
    a = np.abs(x)
    lim = np.max(a) * 10 ** (thresh_db / 20)
    idx = np.where(a > lim)[0]
    if len(idx) == 0:
        return x
    end = min(len(x), idx[-1] + n_samples(pad, sr))
    return x[:end]


def normalize(x, peak_db=-1.0):
    p = np.max(np.abs(x)) + 1e-12
    return x * (10 ** (peak_db / 20) / p)


def rms_db(x):
    return 20 * np.log10(np.sqrt(np.mean(x ** 2)) + 1e-12)


def place(dst, src, at, gain=1.0, sr=SR):
    """Mix src into dst starting at time at (s); grows nothing - clips at dst's end."""
    i = int(round(at * sr))
    if i >= len(dst) or i + len(src) <= 0:
        return dst
    s0 = max(0, -i)
    j = min(len(dst), i + len(src))
    dst[max(i, 0):j] += gain * src[s0:s0 + j - max(i, 0)]
    return dst


# ---------------------------------------------------------------- files
def write_wav(path, x, sr=SR):
    """x: mono (n,) or stereo (n, 2) float in [-1, 1] -> 16-bit PCM WAV."""
    x = np.asarray(x)
    ch = 1 if x.ndim == 1 else x.shape[1]
    pcm = (np.clip(x, -1, 1) * 32767).astype('<i2')
    with wave.open(path, 'wb') as w:
        w.setnchannels(ch)
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes(pcm.tobytes())


def ffmpeg():
    return os.environ.get('FFMPEG', 'ffmpeg')


def encode(wav_path, out_path, quality=5, mono=False):
    """WAV -> Ogg Vorbis (falls back to keeping the WAV if ffmpeg is missing). Returns the path written."""
    args = [ffmpeg(), '-y', '-hide_banner', '-loglevel', 'error', '-i', wav_path]
    if mono:
        args += ['-ac', '1']
    # 2026-12-18: every render carries the maker's tags (tag-only; see NOTICE.md)
    args += ['-metadata', 'ALBUM=Proliferate', '-metadata', 'ARTIST=Smiles',
             '-metadata', 'COMMENT=Made for Proliferate by Smiles.']
    args += ['-c:a', 'libvorbis', '-q:a', str(quality), out_path]
    try:
        subprocess.run(args, check=True)
        os.remove(wav_path)
        return out_path
    except (OSError, subprocess.CalledProcessError) as e:
        print('  (ffmpeg failed, keeping WAV):', e)
        return wav_path


def loudness_lufs(wav_path):
    """Integrated loudness via ffmpeg's ebur128 filter (None if unavailable)."""
    try:
        r = subprocess.run([ffmpeg(), '-hide_banner', '-nostats', '-i', wav_path, '-af', 'ebur128', '-f', 'null', '-'],
                           capture_output=True, text=True)
        txt = r.stderr
        k = txt.rfind('I:')
        return float(txt[k + 2:].split('LUFS')[0].strip())
    except Exception:
        return None

# Listen-by-analysis for Proliferate's sound effects. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
#   python tools/audio/review_sfx.py BEFORE_DIR AFTER_DIR [OUT_DIR]
# Decodes every <name>_<n>.ogg in both folders (ffmpeg), measures loudness (same ~LUFS estimate as render_sfx.py),
# duration, peak, DC offset, first/last sample level (clicks), the 2-5 kHz share of the energy and the sharpest
# 2-5 kHz spectral peak above its neighbourhood (harshness), then writes compare.csv, index.html and two spectrogram
# strips (variant 1 of every sound, in name order) to OUT_DIR (default tools/audio/review/).
import csv
import glob
import html
import os
import subprocess
import sys
import wave

import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
from dsp import SR, ffmpeg, write_wav  # noqa: E402
from render_sfx import loudness_400ms  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))


def decode(path):
    r = subprocess.run([ffmpeg(), '-hide_banner', '-loglevel', 'error', '-i', path, '-f', 's16le', '-ac', '1', '-ar', str(SR), '-'],
                       capture_output=True, check=True)
    return np.frombuffer(r.stdout, dtype='<i2').astype(float) / 32768.0


def measure(x):
    n = len(x)
    X = np.abs(np.fft.rfft(x * np.hanning(n), 1 << int(np.ceil(np.log2(max(n, 4096)))))) ** 2
    f = np.fft.rfftfreq((len(X) - 1) * 2, 1 / SR)
    tot = X[(f > 60) & (f < 16000)].sum() + 1e-18
    band = X[(f >= 2000) & (f <= 5000)].sum()
    # harshness: smoothed spectrum (1/6 octave) in dB; the highest 2-5 kHz bin above the 1-octave median around it
    db = 10 * np.log10(X + 1e-18)
    lf = np.log2(np.maximum(f, 1))
    grid = np.arange(np.log2(200), np.log2(10000), 1 / 24)
    sm = np.array([db[(lf > g - 1 / 12) & (lf < g + 1 / 12)].mean() if np.any((lf > g - 1 / 12) & (lf < g + 1 / 12)) else -180 for g in grid])
    peak_over = -99.0
    for i, g in enumerate(grid):
        if 2000 <= 2 ** g <= 5000:
            nb = sm[max(0, i - 12):i + 13]
            peak_over = max(peak_over, sm[i] - np.median(nb))
    edge = 8   # first / last 8 samples (0.2 ms): a click is a jump from or to silence
    return dict(dur=n / SR, lufs=loudness_400ms(x), peak=20 * np.log10(np.max(np.abs(x)) + 1e-12),
                dc=20 * np.log10(abs(np.mean(x)) + 1e-9), first=20 * np.log10(np.max(np.abs(x[:edge])) + 1e-9),
                last=20 * np.log10(np.max(np.abs(x[-edge:])) + 1e-9), harsh_share=100 * band / tot, harsh_peak=peak_over)


def collect(d):
    out = {}
    for p in sorted(glob.glob(os.path.join(d, '*_[0-9].ogg'))):
        b = os.path.basename(p)[:-4]
        name, v = b.rsplit('_', 1)
        out.setdefault(name, {})[int(v)] = decode(p)
    return out


def strip(sounds, path, title):
    gap = np.zeros(int(0.12 * SR))
    parts = []
    for name in sorted(sounds):
        parts += [sounds[name][min(sounds[name])], gap]
    x = np.concatenate(parts) * 4  # +12 dB so quiet sounds show
    wav = path[:-4] + '.wav'
    write_wav(wav, np.clip(x, -1, 1))
    subprocess.run([ffmpeg(), '-y', '-hide_banner', '-loglevel', 'error', '-i', wav, '-lavfi',
                    f'showspectrumpic=s=4000x400:legend=1:scale=log:fscale=lin:stop=12000:color=intensity,'
                    f'drawtext=text=\'{title}\':x=20:y=10:fontcolor=white:fontsize=22', path], check=False)
    os.remove(wav)


def main():
    before_dir, after_dir = sys.argv[1], sys.argv[2]
    out_dir = sys.argv[3] if len(sys.argv) > 3 else os.path.join(HERE, 'review')
    os.makedirs(out_dir, exist_ok=True)
    B, A = collect(before_dir), collect(after_dir)
    rows = []
    for name in sorted(set(A) | set(B)):
        r = {'sound': name}
        for tag, S in (('before', B), ('after', A)):
            if name not in S:
                continue
            ms = [measure(x) for x in S[name].values()]
            r[f'{tag}_n'] = len(ms)
            for k in ms[0]:
                vals = [m[k] for m in ms]
                r[f'{tag}_{k}'] = round(max(vals) if k in ('dur', 'peak', 'dc', 'first', 'last', 'harsh_share', 'harsh_peak') else float(np.mean(vals)), 2)
        rows.append(r)
    keys = ['sound'] + [f'{t}_{k}' for t in ('before', 'after') for k in ('n', 'dur', 'lufs', 'peak', 'dc', 'first', 'last', 'harsh_share', 'harsh_peak')]
    with open(os.path.join(out_dir, 'compare.csv'), 'w', newline='') as f:
        w = csv.DictWriter(f, keys)
        w.writeheader()
        for r in rows:
            w.writerow({k: r.get(k, '') for k in keys})
    strip(B, os.path.join(out_dir, 'spectrogram_before.png'), 'BEFORE (variant 1 of each sound, A-Z, +12 dB)')
    strip(A, os.path.join(out_dir, 'spectrogram_after.png'), 'AFTER (variant 1 of each sound, A-Z, +12 dB)')

    def stats(tag):
        v = [r for r in rows if f'{tag}_dur' in r]
        return dict(n=len(v), dur_med=np.median([r[f'{tag}_dur'] for r in v]), dur_max=max(r[f'{tag}_dur'] for r in v),
                    le300=sum(r[f'{tag}_dur'] <= 0.3 for r in v), lufs_med=np.median([r[f'{tag}_lufs'] for r in v]),
                    peak_max=max(r[f'{tag}_peak'] for r in v), dc_max=max(r[f'{tag}_dc'] for r in v),
                    edge_max=max(max(r[f'{tag}_first'], r[f'{tag}_last']) for r in v),
                    harsh_share_med=np.median([r[f'{tag}_harsh_share'] for r in v]), harsh_peak_max=max(r[f'{tag}_harsh_peak'] for r in v))
    sb, sa = stats('before'), stats('after')
    summary = '\n'.join(f'{k:16s} before {sb[k]:8.2f}   after {sa[k]:8.2f}' for k in sb)
    print(summary)
    with open(os.path.join(out_dir, 'index.html'), 'w', encoding='utf-8') as f:
        f.write('<!doctype html><meta charset="utf-8"><title>Proliferate sfx review</title>'
                '<style>body{font:13px system-ui;background:#1b1712;color:#e8dcc0}td,th{padding:2px 6px;text-align:right}'
                'th{position:sticky;top:0;background:#2a231a}tr:nth-child(even){background:#231d15}img{width:100%}</style>'
                '<h1>Sound palette review: before (R6) vs after (R8)</h1><p>dur = longest variant (s); lufs = mean of variants '
                '(loudest 400 ms, ~LUFS); peak/dc/first/last = worst variant (dBFS; first/last = level of the first and last 8 samples); '
                'harsh% = share of energy in 2-5 kHz; harsh pk = sharpest 2-5 kHz peak above its 1-octave median (dB).</p>'
                f'<pre>{html.escape(summary)}</pre><img src="spectrogram_before.png"><img src="spectrogram_after.png"><table><tr>')
        f.write(''.join(f'<th>{html.escape(k)}</th>' for k in keys) + '</tr>')
        for r in rows:
            f.write('<tr>' + ''.join(f'<td>{r.get(k, "")}</td>' for k in keys) + '</tr>')
        f.write('</table>')


if __name__ == '__main__':
    main()

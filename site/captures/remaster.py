"""Remaster the website's gameplay media from the master footage bank (owner, Dec 19: the site's clips were blurry).

    C:/Python311/python.exe captures/remaster.py        (from site/)

Sources: E:/mtg-local/data/master_bank (lossless 1080p60 recordings of real games vs the Forge AI, and 4K stills).
Clips: the same edits as captures/*/make-clip.mjs (same marks, same speeds, the 0.6 s dissolve back to the first frame
for a seamless loop). Two changes: 60 fps instead of 30, and about 4x the bitrate (the old 1,150-1,350 kbps at
1600x900 blurred the card text). Stills: the 4K captures, downscaled once to 2560 wide (copy-assets.mjs makes the
640-1920 webp/avif sizes from them).
"""
import json
import subprocess
from pathlib import Path

from PIL import Image

BANK = Path("E:/mtg-local/data/master_bank/footage")
CAP = Path(__file__).resolve().parent
FADE = 0.6
TAG = ["-color_range", "tv", "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709"]


def ff(*a):
    subprocess.run(["ffmpeg", "-v", "error", "-y", *map(str, a)], check=True)


def marks(clip):
    d = json.loads((BANK / "clips" / clip / "frames.json").read_text("utf-8"))
    t0 = min(f["t"] for f in d["frames"])
    return {m["label"]: m["t"] - t0 for m in d["marks"]}


def remaster(clip, cuts, name, outs):
    src = BANK / "clips" / clip / "lossless.mkv"
    work = CAP / ("combat" if name == "combat" else "gameplay")
    first = work / "first_v2.png"
    ff("-ss", f"{cuts[0][0]:.3f}", "-i", src, "-frames:v", "1", first)
    parts = f"[0:v]split={len(cuts)}" + "".join(f"[s{i}]" for i in range(len(cuts))) + ";" + ";".join(
        f"[s{i}]trim={a:.3f}:{b:.3f},setpts=(PTS-STARTPTS)/{s},fps=60[p{i}]" for i, (a, b, s) in enumerate(cuts))
    length = sum((b - a) / s for a, b, s in cuts)
    graph = (f"{parts};{''.join(f'[p{i}]' for i in range(len(cuts)))}concat=n={len(cuts)}:v=1,settb=AVTB,setsar=1[main];"
             f"[1:v]fps=60,format=yuv444p,trim=duration={FADE},settb=AVTB,setsar=1[still];"
             f"[main]format=yuv444p[m];[m][still]xfade=transition=fade:duration={FADE}:offset={length - FADE:.3f}[out]")
    master = work / "master_v2.mkv"   # near-lossless 4:4:4 edit, the source for the web encodes
    ff("-i", src, "-loop", "1", "-t", FADE + 0.2, "-i", first, "-filter_complex", graph, "-map", "[out]",
       "-c:v", "libx264rgb", "-crf", "4", "-preset", "medium", "-an", master)
    for w, h, fps, kbps, mp4, webm in outs:
        vf = f"fps={fps},scale={w}:{h}:flags=lanczos:out_range=tv:out_color_matrix=bt709,format=yuv420p"
        ff("-i", master, "-vf", vf, "-c:v", "libx264", "-profile:v", "high", "-preset", "veryslow", "-b:v", f"{kbps}k",
           "-maxrate", f"{int(kbps * 1.6)}k", "-bufsize", f"{kbps * 3}k", *TAG, "-g", fps * 2, "-movflags", "+faststart",
           "-an", mp4)
        log = work / f"vp9_{w}"
        for p in (1, 2):
            ff("-i", master, "-vf", vf, "-c:v", "libvpx-vp9", "-b:v", f"{int(kbps * 0.85)}k", "-pass", p,
               "-passlogfile", log, *TAG, "-row-mt", "1", "-cpu-used", 4 if p == 1 else 1, "-g", fps * 4, "-an",
               *(["-f", "null", "NUL"] if p == 1 else [webm]))
    print(f"{name}: {length:.1f} s at 60 fps -> {[str(o[4].name) for o in outs]}")
    return first


# combat: the same three stretches as captures/combat/make-clip.mjs
m = marks("combat-first-strike-lifelink")
remaster("combat-first-strike-lifelink",
         [[m["start"], m["to-combat"], 1.4], [m["to-combat"], m["attack"], 1.25], [m["attack"], m["main2"] + 0.3, 1.0]],
         "combat", [(1920, 1080, 60, 5000, CAP / "combat.mp4", CAP / "combat.webm")])

# home page hero: our turn (hand, land, Sheoldred with auto-pay, Putrefy on the Titan), then the loop. This recording's
# AI turn is a still wait, so it ends at end-turn instead of the old clip's AI cast.
m = marks("gameplay-land-sheoldred-autopay-putrefy")
web = CAP / "gameplay" / "web"
first = remaster("gameplay-land-sheoldred-autopay-putrefy",
                 [[m["start"], m["hand-browsed"], 1.4], [m["hand-browsed"], m["end-turn"] + 0.1, 1.7]],
                 "gameplay", [(1920, 1080, 60, 5000, web / "gameplay.mp4", web / "gameplay.webm"),
                              (960, 540, 30, 1100, web / "gameplay-960.mp4", web / "gameplay-960.webm")])
Image.open(first).convert("RGB").resize((1600, 900), Image.LANCZOS).save(web / "gameplay-poster.webp", quality=85)

# stills: site key -> 4K bank still (captions checked against what each shows)
STILLS = {"app-table": "gameplay-putrefy-targets-titan", "app-split": "combat-attackers-declared",
          "app-setup": "setup-rivals-184-precons", "app-home": "home-play-test-refine",
          "app-lab": "decklab-bracket-2-before", "app-test": "testai-results-29pct",
          "combat": "combat-attackers-declared", "pay": "gameplay-sheoldred-pay-prompt",
          "target": "gameplay-putrefy-choose-target", "stack": "gameplay-putrefy-targets-titan"}
for key, still in STILLS.items():
    im = Image.open(BANK / "stills" / f"{still}.png").convert("RGB")
    im.resize((2560, round(2560 * im.height / im.width)), Image.LANCZOS).save(CAP / f"{key}.png", optimize=True)
print("stills:", ", ".join(STILLS))

"""Write bridge/web/app/assets/brand/preview.html (PNG icons inlined as data URIs, SVGs by relative path)
and screenshot it to tools/assets/brand/preview.png with headless Edge (no server needed)."""
import base64
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from symbols import CONCEPTS  # noqa: E402

ROOT = os.path.abspath(os.path.join(HERE, '..', '..', '..'))
OUT = os.path.join(ROOT, 'bridge', 'web', 'app', 'assets', 'brand', 'preview.html')
SHOT = os.path.join(HERE, 'preview.png')
EDGE = r'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
RECOMMENDED = 'bloom'


def png(slug, px):
    with open(os.path.join(HERE, 'proliferate-%s-%d.png' % (slug, px)), 'rb') as f:
        return 'data:image/png;base64,' + base64.b64encode(f.read()).decode()


CSS = r"""
:root{--bg0:#06080f;--bg1:#0b1020;--bg2:#121a2e;--ink:#e9edf7;--dim:#98a3bd;--line:rgba(150,168,210,.14);
--accent:#f4b860;--bronze:rgba(196,140,70,.38);--serif:"Palatino Linotype","Book Antiqua",Palatino,Georgia,serif}
*{box-sizing:border-box;margin:0}
body{background:radial-gradient(1200px 700px at 20% -10%,#16203a 0,var(--bg1) 45%,var(--bg0) 100%);color:var(--ink);
font:14px/1.45 "Segoe UI",system-ui,sans-serif;padding:44px 52px 60px;width:1600px}
h1{font:400 30px var(--serif);letter-spacing:.06em;color:#f3e6c6}
.sub{color:var(--dim);margin:6px 0 30px;max-width:980px}
.concept{border:1px solid var(--bronze);border-radius:22px;background:linear-gradient(180deg,rgba(26,36,64,.55),rgba(11,16,32,.6));
padding:26px 30px 28px;margin-bottom:26px;display:grid;grid-template-columns:262px 1fr 560px;gap:34px;position:relative}
.concept.rec{border-color:rgba(244,184,96,.75);box-shadow:0 0 0 1px rgba(244,184,96,.25),0 24px 60px -30px rgba(244,184,96,.35)}
.badge{position:absolute;top:-11px;left:28px;background:#f4b860;color:#1b1204;font:600 11px "Segoe UI";letter-spacing:.12em;
padding:3px 10px;border-radius:20px}
.cap{font:400 21px var(--serif);color:#f3e6c6;letter-spacing:.04em}
.desc{color:var(--dim);font-size:13px;margin:4px 0 16px}
.lbl{color:#7d88a3;font-size:10.5px;letter-spacing:.14em;text-transform:uppercase;margin:16px 0 8px}
.row{display:flex;align-items:flex-end;gap:18px;flex-wrap:wrap}
.px{image-rendering:pixelated}
.sizes figure{display:flex;flex-direction:column;align-items:center;gap:6px;color:#6f7a95;font-size:10.5px}
.sw{width:74px;height:74px;border-radius:14px;display:grid;place-items:center;border:1px solid var(--line)}
.sw img{width:56px;height:56px}
.parch{background:#efe8d6}.dark{background:#0b1020}
.title{height:32px;background:#1b2236;border-radius:10px 10px 0 0;display:flex;align-items:center;gap:8px;padding:0 0 0 10px;
font:12px "Segoe UI";color:#d7dbe6;border:1px solid #2a3350;border-bottom:none}
.title .ctl{margin-left:auto;display:flex}.title .ctl span{width:44px;text-align:center;color:#9aa3b8;font-size:13px}
.appwin{border:1px solid #2a3350;border-top:none;border-radius:0 0 10px 10px;overflow:hidden}
.home{height:64px;background:linear-gradient(180deg,#0f1628,#0b1020);display:flex;align-items:center;padding:0 22px;gap:26px;
border-bottom:1px solid rgba(196,140,70,.35)}
.home nav{margin-left:auto;display:flex;gap:20px;color:var(--dim);font-size:13px}
.home nav b{color:#f3e6c6;font-weight:500}
.hero{height:70px;background:radial-gradient(400px 120px at 30% 0,rgba(244,184,96,.10),transparent),#0b1020;padding:16px 22px;color:var(--dim);font-size:12px}
.hero div{font:400 19px var(--serif);color:#efe2c2;margin-bottom:2px}
.task{margin-top:14px;height:48px;background:rgba(28,32,44,.92);border-radius:10px;display:flex;align-items:center;justify-content:center;gap:6px;border:1px solid #2b3142}
.task .slot{width:40px;height:40px;border-radius:6px;display:grid;place-items:center}
.task .slot.on{background:rgba(255,255,255,.08);position:relative}
.task .slot.on:after{content:"";position:absolute;bottom:2px;width:16px;height:3px;border-radius:2px;background:#9ad0ff}
.task .dot{width:24px;height:24px;border-radius:5px;background:#3a4258}
.lock{display:block}
"""


def concept_html(slug, title, desc):
    b = 'proliferate-%s' % slug
    rec = slug == RECOMMENDED
    return f"""
<section class="concept{' rec' if rec else ''}">
  {'<div class="badge">RECOMMENDED</div>' if rec else ''}
  <div>
    <img src="{png(slug,256)}" width="256" height="256" alt="">
    <div class="lbl">App icon at size</div>
    <div class="row sizes">
      <figure><img src="{png(slug,48)}" width="48" height="48">48</figure>
      <figure><img src="{png(slug,32)}" width="32" height="32">32</figure>
      <figure><img src="{png(slug,16)}" width="16" height="16">16</figure>
      <figure><img class="px" src="{png(slug,16)}" width="64" height="64">16 @4x</figure>
    </div>
  </div>
  <div>
    <div class="cap">{title}</div>
    <div class="desc">{desc}</div>
    <img class="lock" src="{b}-lockup-h-color.svg" style="height:78px">
    <div class="lbl">Light on dark &middot; single colour</div>
    <img class="lock" src="{b}-lockup-h-light.svg" style="height:46px">
    <div style="background:#efe8d6;border-radius:12px;padding:14px 18px;margin-top:12px;display:inline-block">
      <img class="lock" src="{b}-lockup-h-mono.svg" style="height:40px"></div>
    <div class="lbl">Symbol: colour / gold / light / mono</div>
    <div class="row">
      <div class="sw dark"><img src="{b}-symbol-color.svg"></div>
      <div class="sw dark"><img src="{b}-symbol-gold.svg"></div>
      <div class="sw dark"><img src="{b}-symbol-light.svg"></div>
      <div class="sw parch"><img src="{b}-symbol-mono.svg"></div>
      <img class="lock" src="{b}-wordmark-gold.svg" style="height:26px;margin-left:14px;margin-bottom:24px">
    </div>
  </div>
  <div>
    <div class="title"><img src="{png(slug,16)}" width="16" height="16">Proliferate<div class="ctl"><span>&#x2013;</span><span>&#x25A1;</span><span>&#x2715;</span></div></div>
    <div class="appwin">
      <div class="home"><img src="{b}-lockup-h-gold.svg" style="height:34px"><nav><b>Play</b><span>Decks</span><span>Collection</span><span>Settings</span></nav></div>
      <div class="hero"><div>Welcome back</div>Resume your last game or build a new deck.</div>
    </div>
    <div class="task"><div class="slot"><div class="dot"></div></div><div class="slot"><div class="dot" style="background:#2f6fb5"></div></div>
      <div class="slot on"><img src="{png(slug,32)}" width="32" height="32" style="width:24px;height:24px"></div>
      <div class="slot"><div class="dot" style="background:#4a5a3a"></div></div></div>
    <div style="display:flex;justify-content:center;margin-top:18px"><img src="{b}-lockup-stacked-color.svg" style="height:150px"></div>
  </div>
</section>"""


def main():
    secs = ''.join(concept_html(s, t, d) for s, t, d, _ in CONCEPTS)
    html = f"""<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><title>Proliferate - brand concepts</title><style>{CSS}</style></head>
<body>
<h1>PROLIFERATE &nbsp;<span style="color:#7d88a3;font-size:18px;letter-spacing:.04em">brand concepts</span></h1>
<p class="sub">Four colour-neutral symbol directions on the idea of counters spreading, each paired with a custom path-drawn
serif wordmark (no font dependency). Colour versions use five muted tints that read as one warm metal family; gold, light and
single-colour versions are provided for every mark. Small sizes (16&ndash;24 px) use a simplified drawing.</p>
{secs}
</body></html>
"""
    with open(OUT, 'w', encoding='utf-8', newline='\n') as f:
        f.write(html)
    if '--shot' in sys.argv:
        url = 'file:///' + OUT.replace('\\', '/').replace(' ', '%20')
        subprocess.run([EDGE, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=1',
                        '--window-size=1704,2900', '--user-data-dir=' + os.path.join(os.environ.get('TEMP', HERE), 'proliferate-edge-shot'), '--no-first-run', '--screenshot=' + SHOT, url], timeout=90,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    print('ok')


if __name__ == '__main__':
    main()

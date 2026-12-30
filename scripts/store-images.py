#!/usr/bin/env python3
"""Draws the App Store and Google Play images from the app screenshots in store/shots.
One landscape runs through all the frames, from morning to night.
Needs Google Chrome and ImageMagick."""
import pathlib, subprocess, tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
STORE = ROOT / "store"
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"

FRAMES = [
    ("home", "Send books to<br>your e-reader", "Over Wi-Fi, without a cable", ""),
    ("share", "Share books<br>from any app", "Files, Safari, Mail and others", ""),
    ("library", "See what’s on<br>your e-reader", "Search, sort and delete books", ""),
    ("stats", "Check your<br>reading time", "For every book you’ve opened", ""),
    ("book", "Look up your<br>highlights", "Copy or share them", ""),
    ("asleep", "Send books when<br>you’re away", "They arrive once it’s on Wi-Fi", "night"),
]

ANDROID = [
    ("android-home", *FRAMES[0][1:]),
    ("android-library", *FRAMES[2][1:]),
    ("android-book", *FRAMES[4][1:]),
    ("android-stats", *FRAMES[3][1:]),
]


def hill(width, height, base, swing, step, phase):
    """A smooth ridge across the whole landscape."""
    points, x, i = [], 0, phase
    while x <= width + step:
        points.append((x, base + (swing if i % 2 else -swing)))
        x += step
        i += 1
    d = f"M0 {points[0][1]}"
    for (x0, y0), (x1, y1) in zip(points, points[1:]):
        d += f"C{x0 + step / 2} {y0} {x1 - step / 2} {y1} {x1} {y1}"
    return d + f"V{height}H0Z"


def page(w, h, unit, shots, place, extra=""):
    n, total = len(shots), w * len(shots)
    night = shots[-1][-1] == "night"
    stops = [(.5, "#dff2ea", "#fdf6e3"), (1.5, "#dcf1ea", "#fdf4dc"), (2.5, "#dcefe4", "#fdf1d2"), (3.5, "#fbe6c4", "#fdd9a6"), (4.45, "#f6cfae", "#f7bd97"), (5.05, "#3f6a69", "#6f9088"), (5.4, "#0d2b2c", "#1d5049")]
    across = lambda k: "linear-gradient(90deg," + ",".join(f"{s[k]} {s[0] / n * 100:.1f}%" for s in stops) + ")"
    ridge = [("#cfe9d9", "#22594d", .60, 34, 520), ("#a5d6bd", "#18473d", .73, 30, 430), ("#6dbb98", "#103830", .87, 24, 610)]
    grads = "".join(f'<linearGradient id="r{i}"><stop offset=".6" stop-color="{a}"/><stop offset=".93" stop-color="{b if night else a}"/></linearGradient>' for i, (a, b, *_) in enumerate(ridge))
    hills = "".join(f'<path fill="url(#r{i})" d="{hill(total, h, h * y, s, step, i)}"/>' for i, (_, _, y, s, step) in enumerate(ridge))
    stars = "" if not night else f'<circle cx="{total - w * .14}" cy="{h * .04}" r="{w * .05}" fill="#fff3d0"/>' + "".join(f'<circle cx="{total - w + x * w}" cy="{y * h}" r="{r}" fill="#fff6dc" opacity=".8"/>' for x, y, r in
                    [(.08, .05, 1.5), (.22, .29, 1.2), (.9, .28, 1.6), (.62, .035, 1.2), (.05, .2, 1.1), (.95, .14, 1.2), (.4, .27, 1)])
    frames = ""
    for i, (shot, title, sub, cls) in enumerate(shots):
        frames += f"""<section class="{cls}" style="left:{i * w}px"><h1>{title}</h1><p>{sub}</p>
          <div class="phone"><i></i><i></i><i></i><div class="glass"><img src="{(STORE / 'shots' / (shot + '.webp')).as_uri()}"></div></div></section>"""
    pose = lambda name, x, size, y: f'<img class="pose" src="{(STORE / "art" / (name + ".webp")).as_uri()}" style="left:{x * w}px;height:{size * w}px;bottom:{y * h}px">'
    return f"""<!doctype html><meta charset="utf-8"><link rel="stylesheet" href="{(ROOT / 'site/public/style.css').as_uri()}"><style>
    @font-face {{ font-family: Figtree; src: url({(ROOT / 'site/public/fonts/figtree.woff2').as_uri()}); font-weight: 300 900; }}
    body {{ margin: 0; width: {total}px; height: {h}px; overflow: hidden; position: relative; background: {across(1)}; }}
    .low {{ position: absolute; inset: 0; background: {across(2)}; -webkit-mask: linear-gradient(transparent 5%, #000 62%); }}
    svg {{ position: absolute; inset: 0; width: 100%; height: 100%; }}
    section {{ position: absolute; top: 0; width: {w}px; height: {h}px; padding: {h * .062}px 0 0; box-sizing: border-box; text-align: center; }}
    h1 {{ font-size: {w * .108}px; line-height: 1.06; letter-spacing: -.045em; margin: 0; color: #12261f; font-weight: 750; }}
    section p {{ font-size: {w * .046}px; margin: {w * .032}px 0 0; color: #40594f; }}
    .night h1 {{ color: #fff9ec; }} .night p {{ color: #b9d6cb; }}
    .phone {{ --u: {unit}px; position: absolute; left: 50%; {place}; translate: -50%; margin: 0; }}
    .pose {{ position: absolute; z-index: 3; }} {extra}
    </style><div class="low"></div><svg viewBox="0 0 {total} {h}"><defs>{grads}</defs>
      <circle cx="{w * 3.5}" cy="{h * .52}" r="{w * .5}" fill="#fff0c9" opacity=".7"/><circle cx="{w * 3.5}" cy="{h * .52}" r="{w * .36}" fill="#ffd98c"/>
      {stars}{hills}</svg>{frames}
      {pose('sit', .66, .5, .012)}{pose('wave', 2.70, .46, .012)}{pose('sleep', 5.04, .44, .012) if night else ""}"""


def render(html, w, h, scale, out):
    with tempfile.TemporaryDirectory() as tmp:
        pathlib.Path(tmp, "p.html").write_text(html)
        subprocess.run([CHROME, "--headless=new", f"--user-data-dir={tmp}/c", "--allow-file-access-from-files", "--hide-scrollbars", f"--force-device-scale-factor={scale}",
                        "--virtual-time-budget=5000", f"--window-size={w},{h}", f"--screenshot={out}", f"file://{tmp}/p.html"], check=True, capture_output=True)


def frames(folder, w, h, scale, unit, shots, place, extra=""):
    out = STORE / folder
    out.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        render(page(w, h, unit, shots, place, extra), w * len(shots), h, scale, f"{tmp}/all.png")
        size, step = f"{round(w * scale)}x{round(h * scale)}", round(w * scale)
        for i, (name, *_) in enumerate(shots):  # the stores refuse an alpha channel
            subprocess.run(["magick", f"{tmp}/all.png", "-crop", f"{size}+{i * step}+0", "+repage", "-alpha", "off", "-strip", out / f"{i + 1}-{name.removeprefix('android-')}.png"], check=True)


def feature():
    """Google Play's banner, 1024 x 500."""
    art = lambda f: (STORE / f).as_uri()
    html = f"""<!doctype html><meta charset="utf-8"><link rel="stylesheet" href="{(ROOT / 'site/public/style.css').as_uri()}"><style>
    @font-face {{ font-family: Figtree; src: url({(ROOT / 'site/public/fonts/figtree.woff2').as_uri()}); font-weight: 300 900; }}
    body {{ margin: 0; width: 1024px; height: 500px; overflow: hidden; position: relative; background: linear-gradient(#dff2ea, #fdf6e0 62%, #cfe9da); }}
    svg {{ position: absolute; inset: 0; }} h1 {{ position: absolute; left: 64px; top: 116px; margin: 0; font-size: 92px; letter-spacing: -.045em; font-weight: 750; color: #12261f; }}
    p {{ position: absolute; left: 68px; top: 232px; margin: 0; font-size: 31px; line-height: 1.3; font-weight: 500; color: #2c463b; }}
    .phone {{ --u: .82px; position: absolute; left: 560px; top: 48px; margin: 0; }} {PUNCH}
    .pose {{ position: absolute; right: 30px; bottom: 18px; height: 330px; z-index: 3; }}</style>
    <svg viewBox="0 0 1024 500"><circle cx="880" cy="150" r="120" fill="#fff0c9"/><circle cx="880" cy="150" r="84" fill="#ffd98c"/>
    <path fill="#a9d8c0" d="M0 410C190 340 360 370 546 410S890 430 1024 340V500H0Z"/><path fill="#6fba99" d="M0 474C220 430 440 474 660 458S940 420 1024 436V500H0Z"/></svg>
    <h1>Yomochi</h1><p>Send books from your phone<br>to your e-reader</p>
    <div class="phone"><i></i><i></i><i></i><div class="glass"><img src="{art('shots/android-home.webp')}"></div></div><img class="pose" src="{art('art/sit.webp')}">"""
    out = STORE / "google-play/feature.png"
    render(html, 1024, 500, 1, out)
    subprocess.run(["magick", out, "-alpha", "off", "-strip", out], check=True)


# A round camera hole instead of the iPhone's.
PUNCH = ".glass::before { width: calc(17 * var(--u)); height: calc(17 * var(--u)); top: calc(17 * var(--u)); }"
frames("app-store", 440, 956, 3, 1.14, FRAMES, f"bottom: {-956 * .045}px")  # iPhone 6.9", 1320 x 2868
# The same images for the 6.3" iPhones, 1206 x 2622, which is the size App Store Connect requires.
(STORE / "app-store/medium").mkdir(exist_ok=True)
for shot in (STORE / "app-store").glob("*.png"):
    subprocess.run(["magick", shot, "-resize", "1206x2622!", "-strip", STORE / "app-store/medium" / shot.name], check=True)
frames("google-play", 432, 768, 2.5, 1.02, ANDROID, "top: 216px", PUNCH)  # 1080 x 1920
feature()

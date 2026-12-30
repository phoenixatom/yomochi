#!/usr/bin/env python3
"""Draws the website's link preview images (1200 x 630) and favicons.
Run scripts/make-icon.py first if the icon changed.
Needs Google Chrome and ImageMagick."""
import pathlib, subprocess, tempfile
from concurrent.futures import ThreadPoolExecutor

ROOT = pathlib.Path(__file__).resolve().parent.parent
SITE, STORE = ROOT / "site/public", ROOT / "store"
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"

# file, heading, line below, app screenshot, mascot pose
IMAGES = [
    ("social", "Send books to<br>your Kobo from<br>your phone", "Over Wi-Fi. Free and open source.", "home", "sit"),
    ("social-install", "Install Yomochi<br>on your Kobo", "From Chrome or Edge, with a USB cable.<br>Makes a backup first.", None, "wave"),
    ("social-send", "Send a book<br>to a Kobo from<br>your browser", "Encrypted before it’s uploaded.", None, "sit"),
]


def html(title, line, shot, pose):
    phone = f'<div class="phone"><i></i><i></i><i></i><div class="glass"><img src="{(STORE / "shots" / (shot + ".webp")).as_uri()}"></div></div>' if shot else ""
    return f"""<!doctype html><meta charset="utf-8"><link rel="stylesheet" href="{(SITE / 'style.css').as_uri()}"><style>
    @font-face {{ font-family: Figtree; src: url({(SITE / 'fonts/figtree.woff2').as_uri()}); font-weight: 300 900; }}
    body {{ margin: 0; width: 1200px; height: 630px; overflow: hidden; position: relative; background: linear-gradient(#dff2ea, #fdf6e0 62%, #cfe9da); }}
    svg {{ position: absolute; inset: 0; width: 100%; height: 100%; }}
    .logo {{ position: absolute; left: 68px; top: 54px; display: flex; gap: 15px; align-items: center; font-weight: 750; font-size: 35px; letter-spacing: -.02em; }}
    .logo img {{ width: 60px; }}
    .text {{ position: absolute; left: 68px; top: 156px; }}
    h1 {{ font-size: 82px; line-height: 1.04; letter-spacing: -.045em; font-weight: 750; margin: 0; color: #12261f; }}
    p {{ font-size: 28px; line-height: 1.4; margin: 24px 0 0; color: #2c463b; font-weight: 500; }}
    .phone {{ --u: 1.02px; position: absolute; left: 700px; top: 52px; margin: 0; }}
    .pose {{ position: absolute; right: {24 if shot else 64}px; bottom: 22px; height: {330 if shot else 500}px; z-index: 3; }}
    </style><svg viewBox="0 0 1200 630"><circle cx="1010" cy="200" r="150" fill="#fff0c9"/><circle cx="1010" cy="200" r="104" fill="#ffd98c"/>
    <path fill="#a9d8c0" d="M0 520C220 440 420 470 640 520S1040 540 1200 430V630H0Z"/><path fill="#6fba99" d="M0 600C260 540 520 600 780 580S1100 530 1200 550V630H0Z"/></svg>
    <div class="logo"><img src="{(SITE / 'img/logo.svg').as_uri()}">Yomochi</div><div class="text"><h1>{title}</h1><p>{line}</p></div>
    {phone}<img class="pose" src="{(STORE / 'art' / (pose + '.webp')).as_uri()}">"""


def render(page, w, h, out, *extra):
    with tempfile.TemporaryDirectory() as tmp:
        pathlib.Path(tmp, "p.html").write_text(page)
        subprocess.run([CHROME, "--headless=new", f"--user-data-dir={tmp}/c", "--allow-file-access-from-files", "--hide-scrollbars", "--force-device-scale-factor=1", *extra,
                        "--virtual-time-budget=5000", f"--window-size={w},{h}", f"--screenshot={out}", f"file://{tmp}/p.html"], check=True, capture_output=True)


def social(image):
    name, *rest = image
    out = SITE / "img" / f"{name}.png"
    render(html(*rest), 1200, 630, out)
    subprocess.run(["magick", out, "-alpha", "off", "-strip", "-define", "png:compression-level=9", out], check=True)


def icons():
    icon = SITE / "img/icon-512.png"
    render(f'<body style="margin:0"><img src="{(SITE / "img/logo.svg").as_uri()}" width="512" height="512" style="display:block">', 512, 512, icon, "--default-background-color=00000000")
    subprocess.run(["magick", icon, "-strip", icon], check=True)
    subprocess.run(["magick", icon, "-define", "icon:auto-resize=48,32,16", SITE / "favicon.ico"], check=True)


with ThreadPoolExecutor() as pool:
    list(pool.map(lambda job: job(), [icons, *(lambda i=i: social(i) for i in IMAGES)]))

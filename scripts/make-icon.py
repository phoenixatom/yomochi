#!/usr/bin/env python3
"""Draws the logo: the mascot behind a Kobo whose lines of text make an E.
Writes it wherever it's used. Needs Google Chrome and ImageMagick."""
import pathlib, subprocess, tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"

LIGHT = dict(top="#FFF4D6", bottom="#FFDD95", body="#17996F", shade="#0C7A5A", leaf="#17996F", vein="#0C7A5A", face="#FFF9EC",
             ink="#0A4A3A", cheek="#FFC861", device="#0A4A3A", edge="#0F6550", screen="#FFF9EC", line="#0A4A3A")
DARK = LIGHT | dict(top="#17382E", bottom="#081A15", body="#23B184", shade="#178A66", leaf="#23B184", vein="#178A66", device="#052019", edge="#0F4A3A")
TINTED = dict(top="#1c1c1c", bottom="#0c0c0c", body="#8f8f8f", shade="#6c6c6c", leaf="#8f8f8f", vein="#6c6c6c", face="#f6f6f6",
              ink="#1a1a1a", cheek="#cfcfcf", device="#1a1a1a", edge="#3a3a3a", screen="#f6f6f6", line="#1a1a1a")

MASCOT = """
<g>
  <path fill="{leaf}" d="M514 330C500 236 430 168 292 178C262 180 252 200 266 224C312 306 418 330 514 330Z"/>
  <path fill="{vein}" d="M514 330C486 268 400 226 262 212C262 216 263 220 266 224C312 306 418 330 514 330Z"/>
  <path fill="{leaf}" d="M510 330C476 178 580 74 762 84C792 86 802 104 796 132C770 262 660 338 510 330Z"/>
  <path fill="{vein}" d="M510 330C540 246 600 176 702 142C664 236 606 306 510 330Z"/>
  <path fill="{body}" d="M512 292C770 292 944 500 962 760C970 880 960 980 944 1060H80C64 980 54 880 62 760C80 500 254 292 512 292Z"/>
  <path fill="{face}" d="M512 382C704 382 822 474 822 594C822 716 690 796 512 796S202 716 202 594C202 474 320 382 512 382Z"/>
  <ellipse fill="{ink}" cx="384" cy="558" rx="30" ry="41"/><ellipse fill="{ink}" cx="640" cy="558" rx="30" ry="41"/>
  <circle fill="{cheek}" cx="294" cy="634" r="44"/><circle fill="{cheek}" cx="730" cy="634" r="44"/>
  <path fill="none" stroke="{ink}" stroke-width="21" stroke-linecap="round" d="M466 604Q512 650 558 604"/>
  <rect fill="{device}" x="300" y="684" width="424" height="430" rx="52"/>
  <rect fill="{edge}" x="300" y="684" width="424" height="100" rx="52" opacity=".55"/><rect fill="{device}" x="300" y="698" width="424" height="400" rx="50"/>
  <rect fill="{screen}" x="344" y="736" width="336" height="380" rx="20"/>
  <g fill="{line}"><rect x="424" y="790" width="176" height="40" rx="20"/><rect x="424" y="866" width="118" height="40" rx="20"/><rect x="424" y="942" width="176" height="40" rx="20"/></g>
  <path fill="{shade}" d="M96 862C150 772 262 764 328 812C372 846 366 912 314 932C240 958 160 944 96 910Z"/>
  <path fill="{shade}" d="M928 862C874 772 762 764 696 812C652 846 658 912 710 932C784 958 864 944 928 910Z"/>
  <path fill="{body}" d="M84 836C140 758 256 750 322 798C366 832 360 896 308 916C234 942 150 932 84 900Z"/>
  <path fill="{body}" d="M940 836C884 758 768 750 702 798C658 832 664 896 716 916C790 942 874 932 940 900Z"/>
</g>"""


def svg(style, background=True, radius=0, inset=0):
    scale = 1 - 2 * inset / 1024
    art = MASCOT.format(**style)
    if inset:
        art = f'<g transform="translate({inset} {inset}) scale({scale})">{art}</g>'
    back = f'<rect width="1024" height="1024" fill="url(#g)"/>' if background else ""
    return f"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024"><defs><linearGradient id="g" x1="0" y1="0" x2="0" y2="1"><stop stop-color="{style['top']}"/><stop offset="1" stop-color="{style['bottom']}"/></linearGradient><clipPath id="c"><rect width="1024" height="1024" rx="{radius}"/></clipPath></defs><g clip-path="url(#c)">{back}{art}</g></svg>"""


def png(path, size, *args, opaque=False, **kwargs):
    path = ROOT / path
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        page = pathlib.Path(tmp, "icon.html")
        page.write_text(f"<style>body{{margin:0}}svg{{display:block;width:1024px}}</style>{svg(*args, **kwargs)}")
        subprocess.run([CHROME, "--headless=new", f"--user-data-dir={tmp}/chrome", "--default-background-color=00000000", "--hide-scrollbars",
                        "--window-size=1024,1024", f"--screenshot={tmp}/icon.png", page.as_uri()], check=True, capture_output=True)
        subprocess.run(["magick", f"{tmp}/icon.png", "-resize", f"{size}x{size}", "-strip", path], check=True)
    if opaque:  # the App Store refuses icons with an alpha channel
        subprocess.run(["magick", path, "-alpha", "off", path], check=True)


ios = "ios/App/Assets.xcassets/AppIcon.appiconset/"
png(ios + "icon.png", 1024, LIGHT, opaque=True)
png(ios + "icon-dark.png", 1024, DARK, opaque=True)
png(ios + "icon-tinted.png", 1024, TINTED, opaque=True)
png("docs/logo.png", 512, LIGHT, radius=230)
png("store/play-icon.png", 512, LIGHT, opaque=True)
png("site/public/img/apple-touch-icon.png", 180, LIGHT, opaque=True)
(ROOT / "site/public/img/logo.svg").write_text(svg(LIGHT, radius=230))

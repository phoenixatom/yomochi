#!/usr/bin/env python3
"""Writes the website's pages into site/public. Edit the pages here, not the HTML."""
import json, pathlib

P = str(pathlib.Path(__file__).resolve().parent.parent / "site/public") + "/"

# Fill these in when the apps are published. Until then the buttons don't link anywhere.
APP_STORE = ''
GOOGLE_PLAY = ''  # https://play.google.com/store/apps/details?id=dev.yomochi.app

APPLE = '<path fill="#fff" d="M12.152 6.896c-.948 0-2.415-1.078-3.96-1.04-2.04.027-3.91 1.183-4.961 3.014-2.117 3.675-.546 9.103 1.519 12.09 1.013 1.454 2.208 3.09 3.792 3.039 1.52-.065 2.09-.987 3.935-.987 1.831 0 2.35.987 3.96.948 1.637-.026 2.676-1.48 3.676-2.948 1.156-1.688 1.636-3.325 1.662-3.415-.039-.013-3.182-1.221-3.22-4.857-.026-3.04 2.48-4.494 2.597-4.559-1.429-2.09-3.623-2.324-4.39-2.376-2-.156-3.675 1.09-4.61 1.09zM15.53 3.83c.843-1.012 1.4-2.427 1.245-3.83-1.207.052-2.662.805-3.532 1.818-.78.896-1.454 2.338-1.273 3.714 1.338.104 2.715-.688 3.559-1.701"/>'
PLAY = '<path fill="#00d2ff" d="M1.337.924a1.486 1.486 0 0 0-.112.568v21.017c0 .217.045.419.124.6l11.155-11.087z"/><path fill="#00f076" d="M13.544 10.989l3.258-3.238L3.45.195a1.466 1.466 0 0 0-.946-.179z"/><path fill="#ffc900" d="M22.018 13.298l-3.919 2.218-3.515-3.493 3.543-3.521 3.891 2.202a1.49 1.49 0 0 1 0 2.594z"/><path fill="#ff3a44" d="M13.544 13.056l-11 10.933c.298.036.612-.016.906-.183l13.324-7.54z"/>'

def store(url, icon, above, name):
    return f'<a class="button store"{f' href="{url}"' if url else ""}><svg viewBox="0 0 24 24" aria-hidden="true">{icon}</svg><span><small>{above}</small>{name}</span></a>'
STORES = store(APP_STORE, APPLE, 'Download on the', 'App Store') + store(GOOGLE_PLAY, PLAY, 'Get it on', 'Google Play')

SITE = 'https://yomochi.seastack.mv'
# Link preview images, drawn by scripts/site-images.py
IMAGES = {
    'install.html': ('social-install.png', 'Install Yomochi on your Kobo. The Yomochi mascot, a green sprout, waves next to a pile of books.'),
    'send.html': ('social-send.png', 'Send a book to a Kobo from your browser. The Yomochi mascot, a green sprout, reads on an e-reader.'),
}
HOME_IMAGE = ('social.png', 'Send books to your Kobo from your phone. The Yomochi app on an iPhone, next to its mascot, a green sprout reading on an e-reader.')
PAGES = []  # for the sitemap

def details(desc):
    """What search engines read about the site and the app."""
    app = {'@type': 'SoftwareApplication', '@id': f'{SITE}/#app', 'name': 'Yomochi', 'description': desc, 'url': f'{SITE}/', 'applicationCategory': 'UtilitiesApplication',
           'operatingSystem': 'iOS, Android', 'offers': {'@type': 'Offer', 'price': '0', 'priceCurrency': 'USD'}, 'image': f'{SITE}/img/icon-512.png',
           'screenshot': f'{SITE}/img/app-home.webp', 'license': 'https://opensource.org/license/mit', 'sameAs': 'https://github.com/phoenixatom/yomochi'}
    links = [u for u in (APP_STORE, GOOGLE_PLAY) if u]
    if links: app['downloadUrl'] = links
    data = {'@context': 'https://schema.org', '@graph': [{'@type': 'WebSite', '@id': f'{SITE}/#site', 'name': 'Yomochi', 'url': f'{SITE}/'}, app]}
    return '<script type="application/ld+json">' + json.dumps(data, ensure_ascii=False) + '</script>\n'

def page(name,title,desc,body,script=''):
    path = '/' if name=='index.html' else '/'+name.removesuffix('.html')
    image, alt = IMAGES.get(name, HOME_IMAGE)
    if name=='404.html':
        meta = '<meta name="robots" content="noindex">\n'
    else:
        PAGES.append(path)
        meta = f'''<meta name="description" content="{desc}">
<link rel="canonical" href="{SITE}{path}">
<meta property="og:type" content="website">
<meta property="og:site_name" content="Yomochi">
<meta property="og:url" content="{SITE}{path}">
<meta property="og:title" content="{title}">
<meta property="og:description" content="{desc}">
<meta property="og:image" content="{SITE}/img/{image}">
<meta property="og:image:width" content="1200">
<meta property="og:image:height" content="630">
<meta property="og:image:alt" content="{alt}">
<meta name="twitter:card" content="summary_large_image">
''' + (details(desc) if name=='index.html' else '')
    closing='''
    <div class="closing"><h2>Get Yomochi</h2><p>Get the app for your phone, then install Yomochi on your Kobo from a computer.</p><div class="actions">'''+STORES+'''<a class="button" href="/install">Install on your Kobo</a></div></div>''' if name=='index.html' else ''
    open(P+name,'w').write(f'''<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{title}</title>
{meta}<meta name="theme-color" content="#ffffff">
<link rel="icon" href="/favicon.ico" sizes="48x48">
<link rel="icon" href="/img/logo.svg" type="image/svg+xml">
<link rel="apple-touch-icon" href="/img/apple-touch-icon.png">
<link rel="preload" href="/fonts/figtree.woff2" as="font" type="font/woff2" crossorigin>
<link rel="stylesheet" href="/style.css">
</head>
<body>
<header class="site"><div class="wrap">
  <a class="brand" href="/"><img src="/img/logo.svg" alt="" width="34" height="34">Yomochi</a>
  <nav><a class="minor" href="/#how">How it works</a><a href="/send">Send a book</a><a href="/install">Install</a></nav>
</div></header>
{body}
<footer class="site">
  <svg class="wordmark" viewBox="0 0 1000 240" aria-hidden="true"><text x="-6" y="234" textLength="1006" lengthAdjust="spacingAndGlyphs">Yomochi</text></svg>
  <div class="wrap">{closing}
    <div class="colophon">
      <nav aria-label="More"><a href="/install">Install</a><a href="/send">Send</a><a href="/support">Help</a><a href="/privacy">Privacy</a><a href="https://github.com/phoenixatom/yomochi">GitHub</a></nav>
      <p>Yomochi is an independent open-source project. It isn’t made, endorsed or supported by Rakuten Kobo Inc. “Kobo” is their trademark.</p>
    </div>
  </div>
</footer>
{script}</body>
</html>
''')
page('index.html','Yomochi: send books to your Kobo from your phone','Yomochi sends EPUB, PDF and comic files from your phone to a Kobo e-reader over Wi-Fi, and shows your reading progress and highlights. Free and open source.','''<main>
<div class="hero">
  <div class="wrap">
    <h1>Send books to your Kobo from your&nbsp;phone</h1>
    <p class="lead">Choose an EPUB, PDF or comic on your phone, and Yomochi adds it to your Kobo’s library over Wi-Fi. You only need a computer once, to install it on the Kobo.</p>
    <div class="actions">'''+STORES+'''<a class="button" href="/install">Install on your Kobo</a></div>
    <p class="soon">Free and open source. <a href="/support#e-readers">Which e-readers work</a></p>
  </div>
  <div class="stage">
    <svg class="hills" aria-hidden="true" viewBox="0 0 1240 760" preserveAspectRatio="none">
      <path fill="#cfe9d9" d="M0 430C190 330 380 350 590 420S1010 470 1240 340V760H0Z"/>
      <path fill="#a5d6bd" d="M0 560C220 470 430 500 660 560S1060 600 1240 500V760H0Z"/>
      <path fill="#6dbb98" d="M0 690C260 610 520 640 760 668S1110 680 1240 630V760H0Z"/>
    </svg>
    <div class="devices">
      <div class="phone"><i></i><i></i><i></i><div class="glass"><img src="/img/app-home.webp" alt="The Yomochi app, showing the books being read on a Kobo and how far along they are" width="720" height="1565"></div></div>
      <div class="kobo" aria-hidden="true"><i></i><i></i><div class="page"><b><span>Pride and Prejudice</span><span>9:41</span></b><h4>Chapter 1</h4>
        <p>It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife.</p>
        <p>However little known the feelings or views of such a man may be on his first entering a neighbourhood, this truth is so well fixed in the minds of the surrounding families, that he is considered as the rightful property of some one or other of their daughters.</p>
        <p>“My dear Mr. Bennet,” said his lady to him one day, “have you heard that Netherfield Park is let at last?”</p>
        <small><span>1 of 12</span><span>64%</span></small></div></div>
      <img class="mascot" src="/img/mascot.webp" alt="">
    </div>
  </div>
</div>

<section id="how"><div class="wrap">
  <div class="intro"><h2>How it works</h2></div>
  <div class="steps">
    <div><h3>Install Yomochi on the Kobo</h3><p>Connect the Kobo to a computer with its USB cable and open <a href="/install">the installer</a> in Chrome or Edge. The Kobo restarts when it’s done.</p></div>
    <div><h3>Open the app</h3><p>Get it from the App Store or Google Play. When your phone and Kobo are on the same Wi-Fi, the Kobo shows up in the app. You don’t have to pair them.</p></div>
    <div><h3>Send a book</h3><p>Choose a file in the app, or tap Share in another app. Yomochi converts EPUBs to KEPUB, Kobo’s own format, and adds the book to the library.</p></div>
  </div>
</div></section>

<section class="away"><div class="wrap cols">
  <div>
    <h2>Sending books when you’re away from home</h2>
    <p>Turn on Send from Anywhere in the app’s settings. Books you send are then encrypted on your phone and kept on our server until the Kobo is next on Wi-Fi, for up to 7 days. We can’t read them, and they’re deleted once the Kobo has them.</p>
    <p>With the Kobo’s link code, you can also send books from a browser.</p>
    <a class="button" href="/send">Send from a browser</a>
  </div>
  <div class="phone"><i></i><i></i><i></i><div class="glass"><img src="/img/app-anywhere.webp" alt="The Send from Anywhere setting in the Yomochi app" width="720" height="1565" loading="lazy"></div></div>
</div></section>

<section><div class="wrap">
  <div class="intro"><h2>What else the app does</h2></div>
  <div class="features">
    <div><h3>Reading progress</h3><p>Shows the books you’re reading, with progress and time left. You can still see them when the Kobo is asleep.</p></div>
    <div><h3>Highlights and notes</h3><p>Lists what you marked in each book. You can copy or share them.</p></div>
    <div><h3>Several Kobos</h3><p>Give each Kobo a name and switch between them. The app shows their battery and free space.</p></div>
    <div><h3>Book details</h3><p>Looks up missing titles, authors and covers. You choose which services it asks, or turn it off.</p></div>
    <div><h3>PIN</h3><p>Set a PIN if other people use your Wi-Fi. Yomochi has no accounts and no tracking.</p></div>
    <div><h3>Without the app</h3><p>You can <a href="/send">send books from a browser</a>. On the same Wi-Fi, the Kobo’s own page at <a href="http://yomochi.local">yomochi.local</a> also shows your library.</p></div>
  </div>
</div></section>

</main>
''')
page('install.html','Install Yomochi and NickelMenu on a Kobo from your browser','Connect a Kobo to your computer and install Yomochi and NickelMenu from Chrome or Edge. It makes a full backup first, and can add reading fonts, KOReader and other mods.','''<main class="narrow">
<h1>Install on your Kobo</h1>
<p class="lead">You need a computer with Chrome or Edge, and the Kobo’s USB cable. It takes about five minutes, and your books stay where they are.</p>
<div class="panel" id="unsupported" hidden><h2>Open this page in Chrome or Edge on a computer</h2><p class="note">This browser can’t write to a Kobo. You can also <a href="https://github.com/phoenixatom/yomochi#install-on-a-kobo">install it by hand</a>.</p></div>
<div class="panel" id="connect">
  <h2>Connect your Kobo</h2>
  <ol><li>Plug the Kobo into this computer.</li><li>On the Kobo, tap <b>Connect</b>.</li><li>Click the button and choose the drive named <b>KOBOeReader</b>.</li></ol>
  <button class="button" id="choose">Choose Kobo…</button>
  <p class="bad" id="chooseError" role="alert" hidden></p>
</div>
<div class="panel" id="found" hidden>
  <h2 id="model"></h2>
  <dl class="facts" id="facts"></dl>
  <p class="bad" id="tooNew" style="margin-top:18px" hidden>Yomochi works with Kobo software version 4. This Kobo has another version, so it can’t be installed yet.</p>
  <fieldset id="options">
    <h3>Optional extras</h3>
    <p class="note">Free mods made by other people. You can also add them later.</p>
    <ul class="choices" id="addons"></ul>
    <h3>Backup</h3>
    <ul class="choices"><li><label><input type="checkbox" id="backup" checked><span><b>Save a full backup first</b><small id="backupSize">Counting…</small></span></label></li></ul>
    <button class="button" id="install">Install</button>
  </fieldset>
  <div id="working" hidden><progress id="bar" max="1" value="0"></progress><p class="note" id="status" role="status"></p></div>
</div>
<div class="panel" id="done" hidden>
  <h2>Almost done</h2>
  <ol><li>Eject <b>KOBOeReader</b> on this computer. Wait until it says it’s safe.</li><li>Unplug the Kobo. It installs the update and restarts by itself.</li><li>Turn on Wi-Fi on the Kobo and open the Yomochi app.</li></ol>
  <p class="note" id="saved" style="margin-top:14px"></p>
</div>
<div class="panel" id="preview">
  <h2>What you can choose</h2>
  <p class="note">After you connect the Kobo, you can turn each of these on or off.</p>
  <h3>Backup</h3>
  <ul class="choices"><li><b>Full backup</b><small>Saves everything on the Kobo’s drive to this computer as a ZIP file before anything is installed: books, reading progress, highlights and settings. It’s on unless you turn it off.</small></li></ul>
  <h3>Optional extras</h3>
  <p class="note">Free mods made by other people. None are installed unless you tick them.</p>
  <ul class="choices" id="extras"></ul>
</div>
<h2>What it installs</h2>
<ul><li><b>Yomochi</b>, a small program that receives books over Wi-Fi.</li><li><b>NickelDBus</b>, which lets it add books to your library right away.</li><li><b>NickelMenu</b>, for Yomochi’s menu items, if your Kobo doesn’t have it.</li></ul>
<p>It works on <a href="/support#e-readers">Kobos with software version 4</a>. Changing system files is at your own risk. The extras belong to their makers and come with <a href="/packages/licenses.txt">their own licences</a>.</p>
<h2>Restore a backup</h2>
<p>Unzip it, connect the Kobo, and copy everything in it back onto the KOBOeReader drive, replacing what’s there. The folders that start with a dot matter most; on a Mac, press Command-Shift-period to see them.</p>
<h2>Remove it</h2>
<p>Connect the Kobo above, then <button class="button quiet" id="remove" style="padding:8px 16px;font-size:15px" disabled>Remove Yomochi</button></p>
</main>
''','<script type="module" src="/install.js"></script>\n')
page('send.html','Send a book to a Kobo from your browser: Yomochi','Send EPUB, PDF and comic files to a Kobo from your browser, without an app. Works on the same Wi-Fi, or from anywhere with the Kobo’s link code.','''<main class="narrow">
<h1>Send a book</h1>
<p class="lead">Send books to a Kobo from this browser, without the app. The Kobo needs Yomochi <a href="/install">installed</a>.</p>
<div class="panel">
  <h2>Choose a Kobo</h2>
  <p class="note" id="findNote" role="status">This page can find Kobos that are awake on the same Wi-Fi as this device.</p>
  <button class="button" id="find">Find Kobos on This Wi-Fi</button>
  <p id="direct" hidden><a class="button quiet" href="http://yomochi.local">Open the Kobo’s Page</a></p>
  <ul class="choices" id="kobos"><li><label><input type="radio" name="to" value="code" id="useCode"><span><b>A Kobo somewhere else</b><small>Uses its link code. The book is encrypted in this browser, and the Kobo downloads it when its Wi-Fi is on.</small></span></label></li></ul>
  <div id="pinField" hidden><label class="field">PIN<input id="pin" type="password" inputmode="numeric" autocomplete="off" maxlength="8"></label>
    <p class="note" id="pinNote" style="margin-top:10px">It’s in the app’s settings, or tap <b>Yomochi status</b> in the Kobo’s menu.</p></div>
  <div id="codeField" hidden>
    <label class="field">Link code<input id="code" autocomplete="off" autocapitalize="characters" spellcheck="false" maxlength="30" placeholder="XXXX-XXXX-XXXX-XXXX-XXXX"></label>
    <p class="note" id="codeNote" style="margin-top:10px">In the Kobo’s menu, tap <b>Yomochi link code</b>. In the app, it’s in Settings.</p>
    <label class="note" style="display:flex;gap:9px;margin-top:12px"><input type="checkbox" id="remember"> Remember this code in this browser</label>
  </div>
</div>
<div class="panel">
  <h2>Choose books</h2>
  <label class="drop" id="drop"><b>Choose books</b> or drop them here<input type="file" id="files" multiple accept=".epub,.pdf,.mobi,.cbz,.cbr,.txt,.html,.htm,.rtf" hidden></label>
  <ul class="files" id="list"></ul>
</div>
</main>
''','<script type="module" src="/send.js"></script>\n')
page('privacy.html','Privacy: Yomochi','Yomochi has no accounts, ads, analytics or tracking. What the app, the Kobo and our server do with your books and data.','''<main class="narrow">
<h1>Privacy</h1><p class="lead">Yomochi has no accounts, ads, analytics or tracking. This page lists everything it does with your data.</p>
<h2>On your Wi-Fi</h2><p>The app talks directly to your Kobo. Books, reading progress and highlights go between the two and nowhere else. The app keeps a copy of what your Kobo showed last, on your phone only.</p>
<h2>Finding a Kobo from this website</h2><p>The Send page can look for Kobos on your Wi-Fi if you click the button and your browser gets your permission. It asks each Kobo for its name, battery and free space, and sends books straight to it. None of that goes through our server.</p>
<h2>Send from Anywhere (off unless you turn it on)</h2><p>Books are encrypted on your device with a key made from your Kobo’s link code, and stored on our server, hosted by Cloudflare, until your Kobo collects them or for 7 days. We can’t open them. The server sees the size of each book, when it was sent, and like any server, the network address it came from, which is used to limit abuse and isn’t stored by us.</p>
<h2>Looking up book details (can be switched off)</h2><p>If a book’s title, author or cover is missing or messy, your Kobo asks the services you chose (Apple Books, Open Library, Google Books or Hardcover) for it. They receive the title and author.</p>
<h2>Deleting your data</h2><p>Turning off Send from Anywhere makes the link code stop working, and anything still waiting is deleted within 7 days. Deleting the app deletes what it kept on your phone.</p>
<h2>Questions</h2><p>Ask in <a href="https://github.com/phoenixatom/yomochi/issues">the project’s issues</a>. Last changed 31 December 2026.</p>
</main>
''')
page('support.html','Help and supported Kobo e-readers: Yomochi','Which Kobo e-readers work with Yomochi, and what to do if the app can’t find your Kobo, a book hasn’t arrived or you forgot the PIN.','''<main class="narrow">
<h1>Help</h1><p class="lead">Common problems and how to fix them.</p>
<h2 id="e-readers">Which e-readers work</h2><p>Kobo e-readers with software version 4, such as the Clara, Libra, Sage, Elipsa, Forma and Nia. It’s been tested on the Clara Colour and Libra Colour. Version 5 doesn’t work yet, and neither do Kindles or other brands.</p><p>To see the version on a Kobo, open More › Settings › Device information.</p>
<h2>The app can’t find my Kobo</h2><p>The Kobo has to be awake with Wi-Fi on, and on the same network as your phone. On iPhone, check that Local Network is on for Yomochi in Settings › Privacy &amp; Security. Guest networks often keep devices apart.</p>
<h2>A book I sent isn’t in my library</h2><p>Open the menu on the Kobo and tap <b>Import new books</b>.</p>
<h2>A book I sent from anywhere hasn’t arrived</h2><p>The Kobo collects it when its Wi-Fi is on. To make it look right away, tap <b>Get sent books</b> in its menu. Books wait for up to 7 days.</p>
<h2>I forgot the PIN</h2><p>Tap <b>Yomochi status</b> in the Kobo’s menu to see it, or <b>Yomochi remove PIN</b>.</p>
<h2>Something else</h2><p><a href="https://github.com/phoenixatom/yomochi/issues">Tell us what happened</a>. The log at <code>.adds/yomochi/yomochi.log</code> on the Kobo helps, but it has the names of books you sent, so read it before you share it.</p>
</main>
''')
page('404.html','Not found: Yomochi','','<main class="narrow"><h1>Page not found</h1><p class="lead"><a href="/">Go to the home page</a></p></main>\n')

pathlib.Path(P+'sitemap.xml').write_text('<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n' + ''.join(f'  <url><loc>{SITE}{p}</loc></url>\n' for p in PAGES) + '</urlset>\n')
pathlib.Path(P+'robots.txt').write_text(f'User-agent: *\nAllow: /\n\nSitemap: {SITE}/sitemap.xml\n')

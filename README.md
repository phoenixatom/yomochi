<p align="center">
  <img src="docs/yomochi.png" width="150" alt="The Yomochi mascot, a green sprout reading on a Kobo">
</p>

<h1 align="center">Yomochi</h1>

<p align="center">Send books from your phone to your Kobo over Wi‑Fi, without a cable or an account.</p>

<p align="center">
  <img src="docs/screenshot-light.png" width="250" alt="Yomochi home: reading stats, Continue Reading with the mascot, and Also Reading">
  &nbsp;
  <img src="docs/screenshot-dark.png" width="250" alt="Yomochi in dark mode">
</p>

> [!IMPORTANT]
> Yomochi used to be called EzKobo, and the files under Releases are still EzKobo
> 0.4.0. Until the next release, install from the website or from source. The 0.4.0
> app can't connect to the new version.

## What it does

- **Finds your Kobos.** They show up in the app when they're on the same Wi‑Fi.
  The app shows each one's battery and free space, and you can name them.
- **Sends books.** Choose files in the app, or use the Share sheet in Files,
  Safari, Mail and other apps.
- **Sending when you're away.** You can turn on Send from Anywhere for a Kobo. Books
  are then encrypted on your phone and wait on a server until the Kobo is on
  Wi‑Fi, for up to 7 days. It's off by default, and the server can't read them.
- **Prepares them for the Kobo.** EPUBs are converted to KEPUB, Kobo's own format.
  Missing titles, authors and covers are looked up, files are named "Author -
  Title", and the book is added to the Kobo's library.
- **Shows your library.** You can browse, search and delete books, and see which
  ones haven't been imported yet.
- **Shows your reading.** Progress, time left and reading stats, plus the
  highlights and notes in each book, which you can copy or share.
- **Keeps things private.** Books go from your phone to the Kobo over your own Wi‑Fi unless you turn on
  Send from Anywhere.
  Looking up details sends the book's title and author to the services you choose:
  Apple Books, Open Library, Google Books or Hardcover. You can turn it off, and
  you can set a PIN.
- **Works in a browser.** You can send books from
  [yomochi.seastack.mv/send](https://yomochi.seastack.mv/send). In Chrome and Edge
  the page finds Kobos on the same Wi‑Fi, if you allow it. In any browser, you can
  open the Kobo's own page at `http://yomochi.local`.
- **Works with other mods.** It installs alongside NickelMenu, NickelHook mods and
  KOReader, and adds NickelMenu and NickelDBus if they're missing.

### Send from any app

Share an EPUB, PDF or comic from Files, Safari, Mail or any other app, choose
**Yomochi**, and tap the Kobo to send it to. The one you used last is listed first.

<p align="center"><img src="docs/share-kobos.png" width="360" alt="The Yomochi share sheet listing three Kobos with battery, free space and book count"></p>

## How it works

```mermaid
flowchart LR
    phone[iPhone] -- same Wi-Fi --> kobo[Kobo]
    phone -- away, encrypted --> mailbox[Mailbox]
    mailbox --> kobo
    kobo -- imports --> library[Library]
```

1. **Finding the Kobo.** A small program on the Kobo announces itself on your Wi‑Fi
   (Bonjour / mDNS, service `_yomochi._tcp`), and the app looks for it.
2. **Sending.** The app sends the book to the Kobo over HTTP. The Kobo converts
   EPUBs to KEPUB with [kepubify](https://github.com/pgaskin/kepubify), fixes
   missing details, and saves the book in its `Books` folder.
3. **Importing.** [NickelDBus](https://github.com/shermp/NickelDBus), installed
   alongside, tells the Kobo to add the book to its library.

If you turn on Send from Anywhere, books you send while the Kobo can't be reached
go to an encrypted mailbox instead. The Kobo looks there when its Wi‑Fi comes on
and every two minutes while it's awake. [docs/remote.md](docs/remote.md) describes
the format and the encryption.

The program is one static Go binary. It starts when the Kobo starts and when Wi‑Fi
comes on, and it's paused while the Kobo sleeps.

## Requirements

- A Kobo e-reader on firmware 4.x (ARMv7; e.g. Clara, Libra, Sage, Elipsa)
- An iPhone on iOS 26+, and a Mac with Xcode 26+ to build the app
- [Go](https://go.dev) 1.26+ and [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`)

## Install on a Kobo

> [!WARNING]
> Yomochi installs a small program on your Kobo's system storage. It's made
> for Kobos on firmware 4.x and tested on a Clara Colour and a Libra Colour
> (firmware 4.45). Back up your Kobo first (the web installer and
> `make install-kobo` do it for you) and use it at your own risk.

### In Chrome or Edge

Open [yomochi.seastack.mv/install](https://yomochi.seastack.mv/install) on a
computer and connect the Kobo with its USB cable. The page saves a full backup to
your computer, then installs Yomochi, NickelDBus and, if it's missing, NickelMenu.
Nothing is uploaded.

You can also tick these to install them at the same time:

| Extra | What it does |
|---|---|
| [Reading fonts](https://github.com/nicoverbruggen/ebook-fonts) | Nine typefaces tuned for e-ink |
| NickelTypeFix | Better justification, kerning and letter spacing |
| NickelClock | Shows the time and battery while you read |
| NickelHome | A simpler home screen |
| NickelDissolve | Animated page turns (Libra Colour, Clara Colour and Clara BW) |
| [KOReader](https://koreader.rocks) | A second reading app |

### By hand

1. From the [latest release](https://github.com/phoenixatom/yomochi/releases/latest),
   download **`KoboRoot-with-NickelMenu.tgz`** if your Kobo doesn't have
   [NickelMenu](https://pgaskin.net/NickelMenu/) yet, otherwise
   **`KoboRoot.tgz`**. Both include NickelDBus.
2. Connect the Kobo to your computer and copy your whole Kobo drive somewhere
   as a backup (include the hidden `.kobo` folder).
3. Rename the download to `KoboRoot.tgz` if needed, copy it into the hidden
   `.kobo` folder on the Kobo (⌘⇧. shows hidden folders on a Mac), and eject.
   If a `KoboRoot.tgz` is already there, another update is waiting: restart
   the Kobo first.

The Kobo installs Yomochi and restarts.

### From source (Mac)

Plug the Kobo in, tap **Connect** on the Kobo (close KOReader first), and run:

```sh
make install-kobo
```

This backs the Kobo up to `~/Kobo Backups/`, copies the right package into its
`.kobo` folder, and ejects it. Unplug it: the Kobo installs Yomochi and
restarts. With several Kobos plugged in, it installs on each.

The package includes [NickelDBus](https://github.com/shermp/NickelDBus)
0.2.0, so new books are imported automatically (tested on a Clara Colour and a
Libra Colour), and [NickelMenu](https://pgaskin.net/NickelMenu/) if the Kobo
doesn't have it, for Yomochi's menu items. Neither supports firmware 5.x yet;
there Yomochi is installed alone, and books still arrive but need a USB
connection to be imported.

**Updating from EzKobo:** Yomochi used to be called EzKobo. Install it the same
way; it replaces EzKobo on the Kobo and keeps its settings and PIN. The iPhone app
is a new app, so delete the old one.

**Remove:** `make uninstall-kobo` (or create a folder named `yomochi-uninstall`
at the top of the Kobo drive), eject, and restart the Kobo.

## Install the iPhone app

```sh
make app                      # generates ios/Yomochi.xcodeproj
open ios/Yomochi.xcodeproj
```

Choose your team under Signing & Capabilities for the **Yomochi** and
**ShareExtension** targets, or put your Apple team ID in `ios/Team.local`
(git-ignored) before `make app`. If the bundle ID is taken, change
`dev.yomochi.app` in `ios/project.yml`. Run on your iPhone and allow **Local
Network** access.

## Install the Android app

You need Android 8 or later, and Android Studio or the Android SDK to build it.

```sh
cd android && ./gradlew installDebug    # with the phone connected
```

## Use

1. Turn on Wi‑Fi on the Kobo.
2. Open Yomochi. Your Kobo shows up by itself. If you have several, choose one at
   the top.
3. Tap **Send Books** and choose files, or share a file to **Yomochi** from another
   app.
4. The book appears in the Kobo's library. If it doesn't, open the menu on the Kobo
   and tap **Import new books**.

If the Kobo is asleep, the books wait in the app until it wakes up. To look around
without a Kobo, tap **Try a Sample Kobo**.

Formats: EPUB, KEPUB, PDF, MOBI, CBZ, CBR, TXT, HTML, RTF and images.

### Send from anywhere

Turn on **Send from Anywhere** in the Kobo's settings while you're on the same
Wi‑Fi. From then on, books you send while the Kobo is asleep or you're out go to
its mailbox. The Kobo collects them when its Wi‑Fi comes on, or right away with
**Get sent books** in its menu.

To let another phone or a browser send to it, share the Kobo's link code. Enter it
in the app, or at [yomochi.seastack.mv/send](https://yomochi.seastack.mv/send).
Anyone with the code can send books and open the ones that are waiting; turning
the setting off makes it stop working. [How it works](docs/remote.md).

### Settings

Tap the gear in the app to change these for the selected Kobo. They're stored
on the Kobo, so they also apply to the Share sheet and the browser page.

| Setting | Default | What it does |
|---|---|---|
| Name | The model | What the app calls this Kobo, e.g. "Sam's Libra" |
| Convert to KEPUB | On | Converts EPUBs to Kobo's KEPUB format |
| Fix Missing Details | On | When a book's title or author is missing or messy (or it has no cover), looks it up online. Sends the title and author to the sources below |
| Details Sources | Apple Books, Open Library, Google Books | Which services to ask, in what order (drag to reorder). Google Books works best with your own API key; Hardcover needs a token |
| Rename as Author – Title | On | Names files "Author - Title.kepub.epub" |
| Hidden from Reading | None | Books hidden from Continue Reading (long-press a book › Hide from Reading); they stay on the Kobo |
| Send from Anywhere | Off | Lets books be sent when the Kobo is asleep or you're not on its Wi‑Fi |
| PIN | Off | Requires a 4–8 digit PIN to see, send or delete books |

## Compatibility with other mods

Yomochi adds four system files and doesn't change any of the Kobo's own:

| File | Purpose |
|---|---|
| `/usr/local/yomochi/yomochi` | The agent |
| `/usr/local/yomochi/boot.sh` | Starts it; handles uninstall |
| `/etc/udev/rules.d/99-yomochi.rules` | Runs `boot.sh` at boot and when Wi‑Fi turns on |
| `.adds/nm/yomochi` | The menu items below |

It keeps its settings and log in `.adds/yomochi`, and books in `Books`.

| Menu item on the Kobo | What it does |
|---|---|
| Yomochi status | Shows whether it's running, its address and the PIN |
| Import new books | Adds books to the library by hand |
| Get sent books | Turns on Wi‑Fi and collects books sent from anywhere |
| Yomochi link code | Shows the code for Send from Anywhere |
| Yomochi remove PIN | Turns off the PIN |

The install also adds NickelDBus (`/usr/bin/qndb`, its library in
`/usr/local/Kobo/imageformats`, and `.adds/nickeldbus`; delete that file and
restart to remove it), plus NickelMenu if it's missing.

It has been used alongside NickelMenu, NickelHook mods (NickelClock,
NickelHome, …) and KOReader. `make install-kobo` refuses to overwrite
another update waiting in `.kobo/KoboRoot.tgz`. Yomochi needs port 80 on the
Kobo.

## Troubleshooting

- **Kobo not found:** it must be awake with Wi‑Fi on, on the same network.
  Kobo turns Wi‑Fi off when idle; `ForceWifiOn=true` under
  `[DeveloperSettings]` in `.kobo/Kobo/Kobo eReader.conf` keeps it on (uses
  more battery).
- **Log:** `.adds/yomochi/yomochi.log` on the Kobo drive (size-capped).
- **Kobo doesn't show up over USB:** close KOReader first; it handles USB
  itself.

## Security

By default, anyone on the same Wi‑Fi can list, send and delete books while the
Kobo's Wi‑Fi is on. On networks you share with others, set a PIN in the settings. After five wrong PINs, the Kobo refuses tries for 30
seconds. Forgot it? **Yomochi status** in the Kobo's menu shows it, and **Yomochi
remove PIN** clears it.

The website's Send page can ask a Kobo for its name, battery and free space, and
send it books, using the PIN if there is one. It can't see or delete what's on the
Kobo. To turn that off, start the agent with `-site ""`.

With Send from Anywhere, the link code is the key: anyone who has it can send books
to the Kobo and open the ones that are waiting. The server never gets the code and
can't read the books. It sees their size, when they were sent and the network
address they came from.

## Development

```sh
make test     # Go tests (relay and site have their own: node --test)
make dev      # run the agent on your Mac as a fake Kobo; the Simulator finds it
make kobo     # build dist/KoboRoot.tgz and dist/KoboRoot-with-NickelMenu.tgz
make backup   # back up every plugged-in Kobo
```

Pretend to be a specific Kobo:

```sh
go run ./cmd/yomochi serve -addr :8081 -dir tmp/libra -state tmp/libra-state -rescan off \
  -model "Libra Colour" -name "Libra Colour 7F3A" -host kobo-7f3a
```

| Path | What |
|---|---|
| `cmd/yomochi/` | The agent: command line, HTTP API, settings and PIN, browser page (`web/`) |
| `internal/mdns/` | mDNS / DNS‑SD responder advertising `_yomochi._tcp` |
| `internal/kobo/` | Kobo model, serial, battery, storage, library database (read-only) |
| `internal/book/` | KEPUB conversion, metadata clean-up and lookup, file names |
| `kobo/` | Boot script and udev rule |
| `nickelmenu/` | The menu items |
| `scripts/` | Install, backup, packaging, app icon, website pages, store images |
| `internal/remote/` | Sending from anywhere: link codes, encryption, mailbox client |
| `relay/` | The mailbox server (Cloudflare Worker and R2) |
| `site/` | The website, browser installer and send page |
| `ios/` | iPhone app, Share extension, shared code |
| `android/` | Android app |
| `store/` | Store listing text and images |

## License

[MIT](LICENSE). Bundled third-party software: see
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Yomochi is an independent project, not affiliated with or endorsed by Rakuten
Kobo Inc. "Kobo" is a trademark of its owner.

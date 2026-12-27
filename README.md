# Quiet Frame

**A calm home screen and a museum on the wall for Android TV.**

Quiet Frame replaces the stock Google TV / Android TV home screen with a quiet one — a clock and
your inputs, nothing else — and turns the TV into an art display when you're not watching it,
drawing on **<!-- catalog:pitch -->321,000+ public-domain works from nine open-access collections<!-- /catalog:pitch -->**. It also gives you
your own splash screen and screensaver, and on Sony BRAVIA sets it dims the backlight while art is
showing so the TV can stay on all day at a fraction of the power.

No account, no ads, no tracking, no cloud service. The only network traffic is the TV fetching
pictures directly from the museums.

> **Status.** The launcher, art mode, dimming, screensaver and splash were built and used daily on
> a Sony BRAVIA X85J (Google TV, Android 10). The museum catalog in version 2.0 — picking works,
> downloading them and rotating the set — is new: it is covered by automated tests but has not
> been run on a TV yet. Expect rough edges there, and please report what you find.
>
> Everything uses standard Android TV APIs and should work on any Android TV 9+ device; backlight
> dimming over IP control is Sony-specific. Reports from other sets are welcome.

## What you get

| | |
|---|---|
| **Home screen** | Clock, date and one tile per input (HDMI ports, HDMI-CEC devices by name, antenna). Inputs with nothing connected tuck away behind a single "Not connected" tile. Optional artwork behind it all. |
| **Art mode** | Full-screen art with gallery mats (white, linen, charcoal, black or none), title cards with museum credit, and slow cross-fades. |
| **A real catalog** | Pick a ready-made collection or mix your own from kinds of art, subjects, styles, regions, periods and museums. The TV keeps a rotating set and brings in works you haven't seen on a schedule. |
| **Favorites and "never again"** | Press OK on any piece to keep it for good or to make sure it never comes back. |
| **Your own art** | Copy your own images to the TV and show them alone or mixed in. |
| **Low-power on** | While art shows, the backlight drops (Sony IP control, with Android-brightness and software fallbacks). Your picture settings return when you leave art mode. |
| **Schedule** | Art hours, start-after-idle, wake into art in the morning, standby at night. |
| **Screensaver & splash** | The same art as the Android screensaver, and your own image or text when the TV turns on. |
| **Debloat** | A script disables the stock home screen, ambient mode and recommendations, with optional removal of streaming apps, Assistant and Chromecast. Everything is logged and reversible. |

## The art

<!-- catalog:table -->
| Collection | Works | Marked as highlights |
|---|---:|---:|
| The Metropolitan Museum of Art | 92,710 | 1,568 |
| Smithsonian Institution | 68,504 | 460 |
| National Gallery of Art | 59,479 | 1,031 |
| Art Institute of Chicago | 40,995 | 543 |
| Cleveland Museum of Art | 25,286 | 126 |
| Finnish National Gallery | 12,025 | 611 |
| The Walters Art Museum | 9,128 | 40 |
| Wikimedia Commons | 8,506 | 5,647 |
| Rijksmuseum | 4,836 | 252 |
| **Total** | **321,469** | **10,278** |

42,912 paintings · 71,231 drawings & watercolors · 136,714 prints · 22,881 photographs · 37,349 textiles & wallpapers · 10,382 manuscripts & calligraphy. Catalog built 2026-12-27.
<!-- /catalog:table -->

The Smithsonian entries come from its American Art Museum, National Museum of Asian Art, Cooper
Hewitt, National Portrait Gallery and Hirshhorn. The Wikimedia Commons entries are paintings held
by museums with no open data service of their own — the Louvre, the Prado, the Uffizi, the
Hermitage, London's National Gallery, the Musée d'Orsay and thousands of smaller collections —
limited to artists who died before 1926 and to images verified as large enough for a TV. That
list is still growing: Wikimedia only allows slow lookups, and about 186,000 candidate paintings
are being checked a batch at a time (see [docs/CATALOG.md](docs/CATALOG.md)).

**Collections** (Settings › Art › Collection) — thirty-one ready-made ones:

- Masterpieces · All paintings · Everything
- *By subject:* Landscapes & nature · Seascapes & ships · Cities & architecture · Still lifes &
  flowers · Animals & birds · Portraits · Scenes of everyday life · Winter & snow · Night, dusk &
  dawn · Religious art · Mythology & history
- *By style:* Impressionism · Old Masters · Renaissance · Baroque & Dutch Golden Age · Romanticism
  & Realism · Art Nouveau & Symbolism · Abstract & modern
- *By place:* American art · Japanese prints · East Asian painting · Indian & Himalayan painting ·
  Persian & Islamic art
- *By kind:* Botanical & natural history · Maps & city views · Early photography · Patterns,
  textiles & wallpapers · Illuminated manuscripts

**Mix your own** from:

- **Kinds of art** — paintings, drawings & watercolors, prints, photographs, textiles & wallpapers,
  manuscripts & calligraphy
- **Subjects** — landscapes, seascapes & ships, cities & architecture, portraits, still lifes,
  flowers & plants, animals & birds, religious, mythology & history, everyday life,
  abstract & pattern, winter & snow, night/dusk/dawn, maps & bird's-eye views
- **Styles** — Impressionism & Post-Impressionism, Renaissance, Baroque & Dutch Golden Age,
  Romanticism & Realism, Rococo & Neoclassical, Modern, Art Nouveau & Symbolism, ukiyo-e
- **Regions** — Europe, United States & Canada, Japan, China & Korea, India/Himalayas/Southeast
  Asia, Persia & the Islamic world, Africa/Oceania/the Americas
- **Periods**, **museums**, **best-known works only**, **hide nudity** (on by default) and
  **picture shape** (landscape only, landscape & square, or anything)

Why no Rothko or Warhol? Copyright. Art made after about 1930 is generally still protected, so
"modern" here means the first decades of abstraction — Kandinsky, Mondrian, Klee, Malevich.

No images ship with the app. The catalog is a list (<!-- catalog:size -->10 MB<!-- /catalog:size -->); each TV downloads the works it
shows, 150 at a time by default (about 90 MB of storage), scaled to the screen.
Categories are assigned by keyword rules and are good, not perfect — see
[docs/CATALOG.md](docs/CATALOG.md).

## Install

You need a computer on the same network as the TV, with
[adb](https://developer.android.com/tools/releases/platform-tools) (it comes with Android Studio)
and PowerShell (built into Windows; `pwsh` on macOS/Linux). The scripts were written and used on
Windows. They avoid Windows-only commands, but nobody has run them on macOS or Linux yet — if
you do, please report how it went.

### 1. Get the APK

Download `QuietFrame.apk` from this repository's **Releases** page and put it in the top folder of
a copy of this repository (the scripts in `tools/` look for it there).

Release APKs are built by GitHub Actions from reviewed commits on `main` and signed with the
project's release key after the maintainer approves each one, so a newer release installs over an
older one and keeps your settings. You can also [build it yourself](#build-from-source); a
self-built APK is signed with your own computer's key, so moving between it and an official
release means uninstalling first (`adb uninstall com.quietframe.launcher`).

### 2. Prepare the TV

1. **Settings › System › About** → highlight **Build** and press OK seven times (developer mode).
2. **Settings › System › Developer options** → turn on **USB debugging**.
3. **Settings › Network & Internet** → note the TV's IP address.
4. Sony only, for dimming: **Settings › Network & Internet › Home network › IP control** →
   Authentication **Normal and Pre-Shared Key**, set a **Pre-Shared Key**, and
   **Simple IP control: On**.
5. **Settings › System › Power & Energy** → turn **Idle TV standby** off, or the TV will switch
   itself off partway through the day.

### 3. Install and debloat

```powershell
powershell -ExecutionPolicy Bypass -File tools\setup.ps1 -TvIp <tv-ip>     # Windows
pwsh tools/setup.ps1 -TvIp <tv-ip>                                          # macOS / Linux
```

Accept the "Allow USB debugging?" prompt on the TV. Optional flags:

- `-RemoveStreamingApps` — YouTube, Netflix, Prime Video, Disney+, Hulu, Apple TV, Spotify
- `-RemoveAssistant` — Google Assistant / voice search (the mic button stops working)
- `-RemoveCast` — Chromecast built-in
- `-SkipDebloat` — install the launcher and change nothing else
- `-WhatIf` — show what would change, change nothing

The debloat list (`tools/debloat.txt`) was written for Sony BRAVIA. Packages your TV doesn't have
are skipped, and the scripts refuse to touch anything a TV needs for inputs, settings and the
keyboard. `tools/review-packages.ps1` lists what's on yours.

Then on the TV open the **Quiet Frame** tile. For Sony dimming, go to **TV control**, enter the same
pre-shared key and choose **Test connection**.

Art starts arriving a minute or so after the first launch and keeps filling in from there.

## Using it

**In art mode**

| Button | Does |
|---|---|
| ◀ ▶ | Previous / next piece |
| OK | Keep as a favorite · Don't show this again |
| ▲ | Title card on/off |
| ▼ | Settings (Back returns to the art with changes applied) |
| anything else | Leave art mode |

**On the home screen**, Menu (≡) opens Quiet Frame's settings. Home always returns to Quiet Frame;
the Input button still opens the TV's own input list.

### Your own art and splash

```powershell
tools\push-art.ps1 -TvIp <tv-ip> -Folder "C:\Users\you\Pictures\TV Art" -Splash "C:\Users\you\Pictures\splash.png"
```

Use 1920×1080 or larger. A file's name becomes its title card (`Morning_on_the_Seine.jpg` →
"Morning on the Seine"). Set **Art › Show** to choose museum art, yours, or both.

### Art mode isn't dimming?

Art mode shows a short note in the corner saying whether it dimmed and, if not, why.
**Settings › TV control › Try each dimming method** runs Sony backlight, Sony power saving and
Android brightness for five seconds each; set **Dimming method** to whichever visibly dimmed.
(Some firmware answers "Illegal State" to backlight changes while an app is on screen — that's
what the other methods are for.) From the computer:

```powershell
tools\diagnose-dimming.ps1 -TvIp <tv-ip> -Psk <your-key> -TryDim
```

Until backlight control works, **Software dimming** darkens the picture itself so art mode still
looks dimmer, though it doesn't save power.

### Undo everything

```powershell
tools\restore.ps1 -TvIp <tv-ip> -UninstallQuietFrame
```

This re-enables or reinstalls every package `setup.ps1` touched (it keeps a log in `tools/state`)
and brings back the stock home screen and screensaver. A factory reset also returns the TV to stock.

## What it can't do

- **Replace the manufacturer's boot logo.** That lives on the read-only system partition. Quiet
  Frame's splash appears right after it.
- **Be a true Frame-style panel.** Samsung's Frame uses dedicated firmware and a matte panel. Here,
  "low power" means a very low backlight, which cuts power draw a lot — but it is still an LCD
  running normally.
- **Always wake the TV on schedule.** It works when the TV keeps its network on in standby
  (Sony: Settings › Network & Internet › Remote Start: On). Otherwise use the TV's own on-timer.

## Build from source

Plain Kotlin on Android framework APIs; no third-party libraries.

```powershell
tools\build.ps1                 # Windows: finds a JDK 17–24 or fetches a portable one
pwsh tools/build.ps1            # macOS / Linux, or simply:
./gradlew assembleDebug         # needs JDK 17–21 and the Android SDK
```

`tools/update.ps1 -TvIp <tv-ip>` reinstalls a new build and keeps settings and art. Every push and
pull request is tested and built in GitHub Actions; releases are cut by the maintainer as
described in [docs/RELEASING.md](docs/RELEASING.md).

To rebuild the art catalog from the museums' current data: `node tools/catalog/build-catalog.mjs`
(Node 20+, about half an hour). Details and how to add a museum are in [docs/CATALOG.md](docs/CATALOG.md).

Want a different typeface? Drop `custom_extralight`, `custom_light`, `custom_regular` and
`custom_bold` (.ttf/.otf) into `app/src/main/res/font/` and rebuild. That folder is git-ignored.

## Notes

- **Inputs** open through Android's TV input framework, the way the TV's own input menu does, so
  HDMI picture modes, ARC and CEC keep working. On Sony sets Quiet Frame falls back to IP control
  if a port won't open.
- **Picture settings** on Sony are stored per input and picture mode. Art mode changes only the
  backlight of the apps picture slot and puts it back afterwards.
- **If anything goes wrong** (say, no home screen after debloating), adb still works: run
  `tools/restore.ps1`.

## Credits and license

Code: [MIT](LICENSE). Font: Jost, SIL Open Font License. Art: public-domain works shared by the
institutions above under open-access programs — see [NOTICE.md](NOTICE.md). Quiet Frame is not
affiliated with any of them, nor with Sony, Google or Samsung.

Contributions are welcome: [CONTRIBUTING.md](CONTRIBUTING.md).

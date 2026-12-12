<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/logo-dark.png">
    <img src="docs/logo-light.png" alt="Vybe" width="420">
  </picture>
</p>

# Vybe

A fast, lightweight player for your Plex Media Server, for Android TV, Amazon Fire TV, and Android phones and tablets.

> **New:** Vybe is brand new and still being tested, so expect a few rough edges. Bug reports, ideas and feedback are very welcome: please [open an issue](../../issues).

Vybe is built for speed on low-powered streaming sticks. It draws each screen itself instead of using heavy UI toolkits, saves your Home screen so it appears instantly, and searches a local list of your titles rather than waiting on the server.

Measured on a Fire TV Stick 4K Max:

- Opens in about a third of a second.
- Home appears in under a second, from its saved copy, then refreshes.
- Uses about 65 MB of memory.

**New to Vybe?** Read the [guide](docs/GUIDE.md): signing in, the remote's buttons, every setting, the doorbell, and fixes for common problems. It's also in the app under Settings → Updates & help → Guide.

## Screenshots

| | |
|---|---|
| ![Home](docs/screenshots/home.jpg) | ![Side menu](docs/screenshots/menu.jpg) |
| Home | Side menu |
| ![Library](docs/screenshots/movies.jpg) | ![Film page](docs/screenshots/film.jpg) |
| Library | Film page |
| ![Player controls](docs/screenshots/player.jpg) | ![Settings](docs/screenshots/settings.jpg) |
| Player | Settings |

## Works on

Vybe needs **Android 9 or newer**.

| Device | Works? |
|---|---|
| Amazon Fire TV Stick 4K Max, Fire TV Stick 4K (2nd gen), Fire TV Stick (3rd gen) and Lite, Fire TV Cube (2nd and 3rd gen) | Yes |
| Older Fire TV sticks on Fire OS 6 (for example the 2018 Fire TV Stick 4K) | No, too old |
| Fire TV Stick 4K Select (2025, Vega OS) | No, it isn't Android |
| Chromecast with Google TV, Google TV Streamer, Nvidia Shield | Yes |
| TVs and boxes with Android TV or Google TV (Sony, TCL, Hisense, Philips and others) | Yes |
| **Android phones** | Yes: its own phone layout, with a tab bar, swipe scrolling and the phone's keyboard for search. Turns sideways to play. |
| **Android tablets** | Yes: the TV-style layout, scaled to the screen, with touch. |
| iPhone, iPad, Apple TV, Windows, Mac, and Samsung or LG TVs (Tizen, webOS) | No |

## Features

- **Home**: Continue watching, plus rows like New, Just released, Top rated and genres for each library. Move, hide or add rows. Optional seasonal row: Christmas, Halloween and Valentine's films at their time of year, found without any setup.
- **Libraries**: films, TV shows, music and photos, in your chosen order. Hide the ones you don't use.
- **Search**: results as you type, from a list kept on the device.
- **Player** (Media3 / ExoPlayer):
  - Direct play where possible, including MKV files edited after they were made. When the server has to help, the picture is passed through untouched where the device can play it.
  - Skip intro from Plex's markers; at the closing credits the next episode counts down with its picture (OK plays it now, Back keeps watching). Skip credits when nothing follows.
  - Chapters you can jump between.
  - Subtitle and audio track choice, subtitle size and timing, and sound delay.
  - Plays the next episode automatically, and a sleep timer.
  - Playback speed (0.75× to 2×).
  - **Stats for nerds**: direct play or converted, codecs, resolution, HDR, decoders, dropped frames, buffer and download speed.
  - **Night mode** (evens out loud bangs against quiet talk) and **Clearer voices**.
  - Dolby and DTS sent to your TV or soundbar, or decoded on the device if your soundbar struggles.
- **Music**:
  - A home page with the server's own rows (Recently played, More by…, decades, ones you haven't played for a while), plus Artists, Albums, Playlists and Shuffle everything.
  - Artists, albums and playlists (big playlists shuffle across the whole list), with a now-playing screen that shows what's next and the time left.
  - **Artist radio**: an artist mixed with the similar artists in your library. Artist pages show similar artists and music videos.
  - **Love** a song (saved to Plex as a rating, so your ❤️ playlists fill themselves).
  - **Songs that sound like this** and **Sonic adventure** (a path of songs from one sound to another), when the server has done Plex's sonic analysis.
  - Even volume between songs (from Plex's loudness analysis) and an optional fade between songs.
- **Photos**:
  - Pictures in their own shape, row by row. Views: **Timeline** (by month, with the years to jump to), **Folders**, **Favourites** (saved to Plex) and **On this day** (also as a Home row).
  - Viewer: zoom in and move about, details (date, size, camera, lens, settings), a strip of the pictures either side, turn a picture. On phones: pinch to zoom, double tap, swipe.
  - Slideshows with a slow pan and zoom, a choice of transitions, music from your library, and videos played along the way.
  - Lock private picture libraries with the Settings PIN.
  - A screensaver of your pictures for Android TV boxes that let you choose one (Fire TV only allows Amazon's).
- **Show pages**: episodes, then the cast; the theme tune plays quietly; long descriptions open in a reader; rate films and shows with stars (saved to Plex).
- **Two looks** (Settings → Look → Style): **Vybe**, or **Classic**, where each page takes its colour from the title, films and shows show their logo, show pages open on a Show tab with the seasons as posters, and the less-used buttons sit under ⋯. Going back to Vybe puts your own settings back.
- **Scores**: every score the server has on film and show pages (IMDb, Rotten Tomatoes critics and audience, TMDB).
- **Report a problem**: a QR code opens a new issue here with the last crash filled in, after server addresses, sign-in details and file names are taken out. Nothing is sent from the TV.
- **Music**: song words in Now Playing, timed when the server has synced lyrics.
- **Links**: `vybe://play/<id>`, `vybe://open/<id>` and `vybe://lib/<library number>` start or open things from Home Assistant or adb.
- **Control from your phone**: Vybe shows up as a player in the Plex app's cast list on your home network. Pick something on the phone to play it on the TV, then pause, seek and skip from the phone.
- **Plex Home users**: switch from the side menu, with a PIN pad for the remote. PINs can be remembered on the TV (encrypted), and the app can open as a chosen person automatically.
- **Frame-rate matching** (optional): switches the TV to the film's frame rate, then back. On Fire TV it needs *Match Original Frame Rate* turned on in the Fire TV display settings.
- **Phones and tablets**: swipe to scroll, tap to open, hold for options. On an upright phone: the Vybe logo at the top, a tab bar along the bottom (Home, Search, Libraries, Settings), a phone-style film page, phone-style music pages (album, artist and Now Playing with big buttons), search with the phone's keyboard, and a full-screen sideways player with big touch controls.
- **Mouse**: click posters, buttons, settings and menus; the scroll wheel works like the arrow keys.
- **Settings in categories** down the left, with each setting explained on the right. Settings can be locked with a PIN, and each person can have their own.
- **Customise**: text and poster size, what shows on posters, scores, background, banner size, start page, player buttons, jump lengths, screensaver, and your own rows built from filters (pin them to the side menu). Send your settings to another TV running Vybe.
- **Stays connected**: keeps all of the server's addresses and switches if one stops answering; retries quietly while the server restarts. Choose between your own and shared servers.
- **Updates**: checks this page for new releases and installs them (Settings → Updates and help). On Fire TV the home-screen picture is kept after an update.
- **Seerr** requests (optional).
- **Small touches**:
  - Hold OK on a title to mark it watched or unwatched.
  - A screensaver when paused (style and delay are up to you).
  - A choice of highlight colours.
  - Season or show posters for Continue watching.

## Install

1. Download the latest `Vybe-*.apk` from [Releases](../../releases).
2. Put it on your device:
   - **Fire TV:** use the *Downloader* app, or `adb install Vybe-*.apk` with ADB debugging turned on in Developer options.
   - **Android TV:** use any file manager that can install apps, or `adb install`.
   - **Phone or tablet:** open the downloaded file and allow installs from your browser or file manager when asked.
3. Open Vybe and choose how to connect:
   - **Sign in with Plex** (recommended): enter the code shown at plex.tv/link. Lists your own servers and any shared with you, and uses their secure addresses first.
   - **Find a server on this network**: for a server that lets the home network in without signing in (Plex's *List of IP addresses and networks that are allowed without auth* setting).
   - **Type the server address**: for example `192.168.1.20:32400`.

Needs Android 9 or later.

### Updates

Vybe checks this page for new versions itself (Settings → Updates and help), so once it's installed you can update from inside the app.

You can also use [Obtainium](https://github.com/ImranR98/Obtainium), a free app that installs and updates Android apps straight from their GitHub releases. It suits phones, tablets and Google TV best (its screens are made for touch):

1. Install Obtainium from its [releases page](https://github.com/ImranR98/Obtainium/releases).
2. Tap **Add App** and paste `https://github.com/Val-ix/vybe-tv`.
3. Tap **Add**, then **Install**. Obtainium lets you know when a new Vybe is out.

## Build

You need JDK 17 and the Android SDK (platform 35).

```sh
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`.

The build is signed with the debug key unless you add your own. To use your own key, create `keystore.properties` next to `settings.gradle.kts`. Git ignores this file.

```properties
storeFile=/path/to/your.jks
alias=your-key-alias
password=your-password
```

## Optional: doorbell pop-up (Home Assistant)

Vybe can show "Someone's at the door" over whatever is playing, with a camera picture. It works with any doorbell Home Assistant supports (Ring, Eufy, Reolink, Nest, Aqara and more).

1. On the TV: **Settings → Phone, doorbell & other TVs → Doorbell link**. Vybe shows this TV's link (with a secret code) and a QR code.
2. Scan the QR code with your phone and copy the text. It has two parts, with your TV's link already filled in:
   - a `rest_command` for `configuration.yaml` (restart Home Assistant after adding it);
   - an automation: change `event.front_door_ding` and `camera.front_door` to your doorbell's names (Settings → Entities).
3. Press OK on the Doorbell link page and pick **Ring it now (test)** to see what it looks like.

Give the TV a fixed address in your router so the link keeps working. Without the code, the TV ignores the request; **Make a new code** on that page replaces it. Anything else that can call a web address (Node-RED, Homey, a script) can use the same link: `http://<tv>:32500/doorbell?key=<code>&pic=<picture address>`.

The doorbell needs Home Assistant (or another home hub) on your network: doorbell apps on their own, such as Ring's, can't reach a TV.

Older way, still supported: Home Assistant's Android TV integration over ADB, with `androidtv.adb_command`:

```sh
am broadcast -a io.github.valix.vybe.DOORBELL -p io.github.valix.vybe --es pic 'http://<home-assistant>:8123{{ state_attr("camera.doorbell", "entity_picture") }}'
```

## Privacy

Vybe has no ads, analytics or tracking. It only talks to your Plex server, to plex.tv when you sign in (and to say it can be controlled from your phone), to phones on your home network if phone control is on, and to Seerr or Home Assistant if you set them up. Everything it remembers stays on the device. Full details: [privacy policy](PRIVACY.md).

## Not supported (yet)

- Live TV and DVR
- Picture previews while seeking

## Notes

- Vybe is not affiliated with or endorsed by Plex, Inc.

## License

[MIT](LICENSE)

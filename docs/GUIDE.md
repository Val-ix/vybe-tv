# Vybe guide

Vybe is a fast player for your Plex server on Fire TV, Android TV and Android phones. This guide covers installing it, finding things, the remote's buttons and every group of settings.

## Install

Vybe needs Android 9 or newer. Download the latest `Vybe-*.apk` from [Vybe's releases page](https://github.com/Val-ix/vybe-tv/releases/latest), then put it on the device.

| Device | Works? | How to install |
| --- | --- | --- |
| Fire TV Stick 4K Max, 4K (2nd gen), Stick (3rd gen) and Lite, Cube (2nd and 3rd gen) | Yes | The *Downloader* app, or `adb install` with ADB debugging on in Developer options |
| Chromecast with Google TV, Google TV Streamer, Nvidia Shield, Android TV / Google TV sets | Yes | A file manager that can install apps, or `adb install` |
| Android phones | Yes, with a phone layout | Open the downloaded file and allow installs from the browser or file manager |
| Android tablets | Yes, TV layout with touch | As for phones |
| Older Fire TV sticks on Fire OS 6, Fire TV Stick 4K Select (Vega OS) | No |  |
| iPhone, iPad, Apple TV, Windows, Mac, Samsung and LG TVs | No |  |

To update, install a newer APK over the old one, or use **Settings → Updates & help → Check for updates**. On Fire TV the home-screen picture survives an update.

## Sign in and who's watching

The first time Vybe opens, it asks how to reach your Plex server. Pick one:

1. **Sign in with Plex** (best): Vybe shows a code; enter it at plex.tv/link on your phone. It lists your own servers and any shared with you, and uses their secure addresses first.
2. **Find a server on this network**: only for a server that lets the home network in without signing in (Plex's *List of IP addresses and networks that are allowed without auth*).
3. **Type the server address**: for example `192.168.1.20:32400`.

Vybe keeps every address the server has and switches if one stops answering, so a server restart just shows a short wait.

**Plex Home users** (Settings → People):

- **Switch user** (also in the side menu) changes who's watching, so progress and Continue watching are theirs. People with a Plex PIN get a number pad for the remote.
- **When the app opens**: carry on as the last person, ask who's watching each time, or always open as one person.
- **Saved PINs**: PINs remembered on this TV (encrypted), so those people aren't asked again. Press it to forget them all.
- **Separate settings for each person**: each person keeps their own look and choices.
- **Lock Settings with a PIN**: stops others changing settings, and optionally switching user.
- **Plex sign-in**: shows that you're signed in; press it to sign out.

## Finding things

Home opens instantly from a saved copy, then refreshes. Everything else is reached with the arrows, OK, Back and ☰ (the menu button).

| To do this | Press |
| --- | --- |
| Open or play a title | **OK** |
| Play a title straight away | **Play** |
| More choices for a title (seen, My list, go to show…) | **☰** on it |
| Mark a title seen or not seen | Hold **OK** |
| Open the menu of libraries | **Left** from the edge, or **Back** |
| Move or hide a Home row, or pin it to the menu of libraries | **☰** on a title in that row |
| Move or hide a library | **☰** on it in the libraries menu |
| Reach Refresh and Settings | **Up** from the top of a page (beside the clock) |
| Jump through a library A to Z | **Right** from the last column |

**My list** holds only what you add (**☰** on a title → Add to My list) and keeps it until you take it off, watched or not. Pinned to the menu, it always shows the list as it is now.

**Home** has Continue watching, then rows such as New, Just released, Top rated and genres for each library. **Settings → Home & libraries** sets the start page, the banner, the Continue watching pictures, which libraries show, and **Home rows** (puts the usual rows back).

**Seasonal films** can appear on Home at their time of year: Christmas films from 1 to 26 December, Halloween films in October and Valentine's films from 1 to 14 February. Nothing needs setting up on the server. Vybe uses a collection named after the holiday if there is one, plus films with the holiday in their title (Valentine's adds the best-rated romance films), and shuffles the row each day. It's off to begin with: switch it on in **Settings → Home & libraries → Seasonal films on Home**.

**Search** shows results as you type, from a list of your titles kept on the device. If something new doesn't turn up, use **Settings → Home & libraries → Rebuild search list**.

**Film and show pages** show the scores (IMDb, Rotten Tomatoes critics and audience, TMDB), the episodes, then the cast (on a season, the cast of the episode you have highlighted). Pick an actor for their page: their photo, when and where they were born, the start of their life story (**Up**, then **OK** to read it all) and everything of theirs you have. The life story comes from Plex's online catalogue, only when you open an actor. Long descriptions open in a reader, the show's theme plays quietly, and you can rate with stars (saved to Plex).

**Classic look** (Settings → Look → Style): each page takes its colour from the title, films and shows show their logo, and show pages open on a Show tab with the seasons as posters. Choosing Vybe again puts your own settings back.

On a **phone**, a tab bar runs along the bottom (Home, Search, Libraries, Settings). Swipe to scroll, tap to open, hold for options.

## Playing

Vybe plays the file directly wherever it can. When the server has to help, the picture is passed through untouched if the device can play it.

| While playing | Press |
| --- | --- |
| Pause or play | **OK** or **Play/Pause** |
| Jump back or forward | **Left** / **Right** (hold to speed up; jump length in Settings → Player controls) |
| Control bar (subtitles, sound, speed, More…) | **Down** |
| The cast, then the chapters | **Down** again, and again |
| Everything else | **☰** (Settings → Player controls can make it open subtitles or sound instead) |
| Close the controls, then stop | **Back** |

**Intros and credits:** Skip intro appears where Plex has marked one. At the closing credits of an episode the next one counts down with its picture: OK plays it now, Back keeps watching. Settings → Playing can skip intros and credits by themselves, set the countdown (5 to 30 seconds), and ask if you're still watching after 3 episodes in a row.

**Subtitles and sound** (the control bar, or Settings → Subtitles & sound):

- Subtitle and audio track, subtitle size, colour, position and a dark box behind them.
- Preferred languages for sound and subtitles.
- **Sound delay**: set it while playing if the sound doesn't match lips.
- **Night mode** evens out loud bangs against quiet talk; **Clearer voices** lifts speech above music and effects.
- **Dolby and DTS**: normally sent untouched to the TV or soundbar; if yours crackles or goes silent, decode on the device instead.

**Also while playing:** playback speed (0.75× to 2×), a sleep timer, and **Stats for nerds** (direct play or converted, codecs, resolution, HDR, dropped frames, buffer and download speed). The clock shows top right while paused or with the controls open.

**Frame-rate matching** (Settings → Playing) switches the TV to each film's frame rate for smoother motion. On Fire TV it also needs *Match Original Frame Rate* turned on in the Fire TV display settings. After a switch Vybe waits for the TV's sound to come back before the film starts; if the TV doesn't bring it back, Vybe puts the TV back to its usual rate and carries on from the same spot.

## Music and pictures

**Music** carries on while you look round Vybe, and stops when a film starts or you leave the app.

- The music home page has the server's own rows (Recently played, More by…, decades, ones you haven't played for a while), plus Artists, Albums, Playlists and **Shuffle everything**.
- **Now Playing** shows what's next, the time left and the song's words (timed when the server has synced lyrics).
- **Artist radio** mixes an artist with similar artists in your library. Artist pages show similar artists and music videos.
- **Love** a song: it's saved to Plex as a rating, so your ❤️ playlists fill themselves.
- **Songs that sound like this** and **Sonic adventure** (a path from one sound to another) appear when the server has done Plex's sonic analysis.
- Settings → Music: **Even out the volume** between songs, **Fade between songs** (2 to 8 seconds), and song words on or off.

**Pictures** show in their own shape, row by row, as **Timeline** (by month, with years to jump to), **Folders**, **Favourites** (saved to Plex) and **On this day** (also a Home row).

| In the picture viewer | Press |
| --- | --- |
| Zoom in, then move about | **OK**, then the arrows |
| Details (date, size, camera, lens) | **Up** |
| The pictures either side | **Down** |
| Slideshow | **Play/Pause** |
| Favourite or turn the picture | **☰** |

On a phone: pinch to zoom, double tap, swipe.

**Slideshows** (Settings → Pictures) pan and zoom slowly, with a choice of transitions, music from your library, and videos played along the way. **Picture libraries that need the PIN** hides private libraries behind the Settings PIN, rows on Home included. On Android TV boxes that allow it, your pictures can be the TV's screensaver; Fire TV only allows Amazon's.

## Settings

Settings has groups down the left, the group's settings in the middle, and the highlighted one explained on the right. Reach it with **Up** from the top of any page.

| Group | What's in it |
| --- | --- |
| Look | Style (Vybe or Classic), text and poster size, marks on posters, scores, highlight colour, background (artwork, dark or pure black for OLED), button style, 24-hour clock, paused screensaver |
| Home & libraries | Start page, Home banner, Seasonal films on Home, Continue watching pictures and titles, which libraries show and their order, Home rows reset, Rebuild search list, Clear saved pictures |
| Playing | Frame-rate matching, next episode automatically and its countdown, still-watching check, skip intros, skip credits, theme music on show pages |
| Player controls | Which buttons are on the bar, Left/Right jump length (10 to 60 seconds), what ☰ opens, Stats for nerds |
| Subtitles & sound | Subtitle look and size, languages, dark box, sound delay, Dolby and DTS, Night mode, Clearer voices |
| Music | Even out the volume, fade between songs, song words |
| Pictures | Slideshows, screensaver for the whole TV, picture libraries that need the PIN |
| People | Switch user, who opens the app, saved PINs, separate settings for each person, Settings PIN, Plex sign-in |
| Phone, doorbell & other TVs | Control from your phone, doorbell over films, Doorbell link, send or get settings from another TV |
| Server | Which Plex server, its address, Seerr address |
| Updates & help | About, Check for updates, automatic checks, crash reports, debug logging, View logs, Report a problem |

Text size, poster size and style restart Vybe to take effect. **Send settings to another TV** shows a 4-digit code; enter it on the other TV under **Get settings from another TV** (both on the same network). Sign-in and saved PINs are never sent.

## Phone, doorbell and Seerr

**Control from your phone** (Settings → Phone, doorbell & other TVs): Vybe shows up in the Plex app's cast list on your home network. Pick something on the phone to play it on the TV, then pause, seek and skip from the phone.

**Doorbell pop-up**: shows "Someone's at the door" with a camera picture over whatever is playing. It works with any doorbell Home Assistant knows (Ring, Eufy, Reolink, Nest, Aqara and more).

1. On the TV: **Settings → Phone, doorbell & other TVs → Doorbell link**. Vybe shows this TV's link (with a secret code) and a QR code.
2. Scan the QR code with your phone and copy the text. It holds a `rest_command` for `configuration.yaml` (restart Home Assistant after adding it) and an automation.
3. In the automation, change `event.front_door_ding` and `camera.front_door` to your doorbell's names.
4. Press OK on the Doorbell link page and pick **Ring it now (test)**.

Give the TV a fixed address in your router so the link keeps working. **Make a new code** on that page replaces the secret code. **Show the doorbell over films** turns the pop-up off without removing the link.

**Seerr** (optional): request films and shows you don't have yet. Vybe finds Seerr or Overseerr on your network by itself and remembers its outside address for when you're away. You sign in with your Plex account. To point it somewhere else, use **Settings → Server → Seerr address**.

## Updates and help

All of these are in **Settings → Updates & help**.

- **About**: the version, what's new in it, and the remote's buttons. **Guide**, just below it, opens this guide in the app (Up and Down scroll, Back closes).
- **Check for updates**: looks on Vybe's GitHub page for a newer version and offers **Install it now**; Android asks you to confirm.
- **Check for updates automatically** (on by default): once a day when Vybe opens, it tells you if a new version is out. Nothing else is sent.
- **Save crash reports** (on by default): if Vybe ever closes by itself, it keeps a note of what went wrong, on the TV only.
- **Debug logging**: a detailed record for tracking down a problem. Leave it off normally.
- **View logs**: read crash reports and the log on screen; ☰ there deletes them.
- **Report a problem**: shows a QR code. Scan it with your phone to open a new issue on Vybe's GitHub page with the last crash filled in. Server addresses, sign-in details and file names are taken out, and you see it all before sending. It needs a free GitHub account.

Vybe has no ads, analytics or tracking. It talks only to your Plex server, plex.tv when signing in, phones on your network if phone control is on, GitHub when checking for updates, and Seerr or Home Assistant if you set them up.

## When something goes wrong

| Problem | Try this |
| --- | --- |
| A new film or episode doesn't show in Search | Settings → Home & libraries → **Rebuild search list** |
| Wrong or old posters | Settings → Home & libraries → **Clear saved pictures**; they load again as you browse |
| No sound, crackles or drop-outs with Dolby or DTS | Settings → Subtitles & sound → **Dolby and DTS sound** → decode on the device |
| Sound doesn't match lips | Sound button while playing → **Sound delay** |
| Frame-rate matching does nothing on Fire TV | Turn on *Match Original Frame Rate* in the Fire TV display settings |
| A file won't start, or starts with no picture | Vybe falls back to the server converting it by itself; give it a few seconds |
| "Can't reach the server" | Check the server is on; Vybe retries quietly while it restarts. If it moved, set Settings → Server → **Plex server address** |
| Asked for a PIN every time | Settings → People → **When the app opens**, and let the PIN be saved |
| Children changing settings | Settings → People → **Lock Settings with a PIN** |
| Playback stopped and asked "Still watching?" | After 3 episodes without a button press it asks; turn it off in Settings → Playing |
| Update didn't install from inside Vybe | Download the APK from the releases page and install it by hand once |
| Anything else | Settings → Updates & help → **Report a problem** |

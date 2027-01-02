<p align="center"><img src="art/ghost_watching_tv.svg" width="420" alt="The ghost watching TV"></p>
<h1 align="center">Ghost Cable TV</h1>

An IPTV player for Android TV, Google TV and Fire TV. Bring your own playlist: the app contains no channels.

**No links are hardcoded.** Add or remove as many different accounts as you want.

- **Playlists:** Xtream Codes logins, M3U links and Stalker portals, several at once
- **Radio:** your playlist's stations in their own place, playing on while you look around, and on a phone with the screen off
- **Check Channels:** tests your channels and puts a small mark on each: 4K, FHD, HD, SD, not working or black screen
- **Check Movies:** does the same for the movies of a category, on their posters
- **Play a Link:** play one address without adding a playlist, and keep your own list of links
- **Fast channel changes:** the next channel can be opened ahead, if your login allows two streams
- **A VPN for each playlist:** your own WireGuard or OpenVPN file, built in; if the VPN stops, the playlist stops too
- **When a provider's address is down:** give a login a backup address and the app switches to it by itself. If your internet can't find a provider's server, the app looks it up with Cloudflare or Google
- **Guide (EPG):** the playlist's own XMLTV guide plus any guide links you add, `.xml`, `.xml.gz` or `.xml.xz`, matched to channels automatically. **Free Guides by Country** and **Fix Missing Guides** fill the gaps
- **Watching:** live TV, videos on demand (movies and TV shows), catch-up, live pause, recording (to USB drives and your own Google Drive too), casting to a Chromecast, your phone as the remote, Night Mode, Multi-Watch, favourites, watchlist, new episode alerts, automatic backup channels, profiles, skip intro, trailers, File Info (resolution, HDR, sound and size of a movie or episode), downloads to watch offline (on the device, a USB drive or a folder you choose), your own lists, kids profiles with only the categories you pick, help choosing what to watch, search that finds a name however you type it (by voice too), what's on soon, sound with the screen off or the phone locked, parental locks
- **SportsHub:** scores, calendar, standings and team pages for football, American football, basketball, ice hockey, baseball, rugby, cricket, motorsport and more, with the channels likely to show each game. Pick one sport to see its college and smaller leagues too, and use **Missing a game?** to add more competitions. Your own TheSportsDB key, if you have one, fills in leagues the free source cuts short
- **Films in several qualities:** HD, 4K and other copies of a film share one poster, and the app asks which one to play
- **Sound and subtitles:** make subtitles earlier or later when they don't match the speech. The languages you pick are remembered for each TV show, movie and channel
- **Also:** Plex, Jellyfin, Emby, Stremio and network shares, nine themes (Ghost Glass is the default), 14 languages

Android 7.1 or newer. Older Fire TV Sticks work too, as long as they run the AFTVnews Downloader app and have Fire OS 6 or newer. Sticks with Fire OS 5 are too old, and the newest ones with Vega OS can't open Android apps.

The first time it opens, it asks how you will use it: **TV**, for a remote control, or **Phone or Tablet**, for a touchscreen. Change it later in Settings.

### New in 1.20

- **Your favorites are safe** when a provider sends an empty or cut-short list, or gives its movies new numbers
- **Errors in plain words**, with **Retry now** and a countdown to the next try
- **A warning when a video is too much for your device**, with the lower qualities to pick from

### New in 1.16

- **Fix Missing Guides** lists the channels with no TV guide and matches them for you
- **Free Guides by Country**, networks and sports, picked from a list
- **Fewer blank guides:** the guide updates by itself before it runs out
- **No black screen between channels:** the last picture stays until the next one is there
- **Categories always in view:** the list stays on the left of Live TV, Movies and TV Shows on a TV, and can be switched off for each
- **The guide stays loaded** while you move between categories and pages, and you can choose to update it only yourself

### New in 1.15

- **Subtitle Timing**, in the player's Subtitles menu
- **Your sound and subtitle choices are remembered**
- **One Poster per Film**, however many qualities your playlist has
- **Saved files look after themselves:** a month after saving, recordings, movies and TV shows can be made smaller or deleted, and they can move to your own Google Drive, with your own Google details kept on your device
- **Better recordings:** sound is kept on channels that send it separately, and long recordings carry on past the 4 GB limit of many USB drives
- **ExoPlayer plays everything by default**, and libmpv steps in for what it can't play
- **More games in SportsHub:** North American evening games show on the right day, more leagues show without following them, and **Missing a game?** adds others

Every version is described in [What's new](CHANGELOG.md).

## Screenshots

### On the TV

<img src="docs/screenshots/tv-guide.webp" width="100%" alt="The TV guide, with the channel playing behind it">

| Movies | Choose the quality |
|:---:|:---:|
| <img src="docs/screenshots/tv-movies.webp" width="100%" alt="Movies with the categories on the left"> | <img src="docs/screenshots/tv-quality.webp" width="100%" alt="A pop-up asking which quality to play"> |
| **TV shows** | **On Soon** |
| <img src="docs/screenshots/tv-series.webp" width="100%" alt="A TV show's page with seasons and episodes, and buttons for Shuffle, Trailer and Download"> | <img src="docs/screenshots/tv-on-soon.webp" width="100%" alt="What just started or starts soon, by kind"> |
| **Save an episode or a season** | **Downloads** |
| <img src="docs/screenshots/tv-download.webp" width="100%" alt="A menu to download one episode or the whole season"> | <img src="docs/screenshots/tv-downloads.webp" width="100%" alt="The Downloads page, with one episode downloading and others waiting"> |
| **Your own lists** | **Profiles, with one for kids** |
| <img src="docs/screenshots/tv-lists.webp" width="100%" alt="A list of your own called For the weekend, among the categories"> | <img src="docs/screenshots/tv-profiles.webp" width="100%" alt="Choosing who is watching: Main or Kids"> |
| **SportsHub** | **Subtitle Timing** |
| <img src="docs/screenshots/tv-sportshub.webp" width="100%" alt="SportsHub with the day's games and scores by league, and a live game playing on the channel that shows it"> | <img src="docs/screenshots/tv-subtitle-timing.webp" width="100%" alt="A menu over a film to show its subtitles earlier or later"> |
| **Movies, TV shows, or help choosing** | **Discover: five picks from your playlist** |
| <img src="docs/screenshots/tv-on-demand.webp" width="100%" alt="A pop-up asking for Movies or TV Shows, with Help Me Choose below"> | <img src="docs/screenshots/tv-discover.webp" width="100%" alt="Five films that fit the answers, with the chosen one described below"> |
| **Which channels work, and how sharp they are** | **Up Next** |
| <img src="docs/screenshots/tv-check-channels.webp" width="100%" alt="Check Channels, marking each channel 4K, FHD, HD, SD or not working"> | <img src="docs/screenshots/tv-up-next.webp" width="100%" alt="A small pop-up at the bottom of an episode with the next one and Play Now"> |
| **Radio** | **A station with the song it plays** |
| <img src="docs/screenshots/tv-radio.webp" width="100%" alt="The Radio page with six stations, one of them playing"> | <img src="docs/screenshots/tv-radio-station.webp" width="100%" alt="A radio station's page with the song title, Sleep Timer and Stop"> |

### On a phone

| Live TV | TV guide | Movies and TV shows |
|:---:|:---:|:---:|
| <img src="docs/screenshots/phone-live.webp" width="100%" alt="Live TV on a phone"> | <img src="docs/screenshots/phone-guide.webp" width="100%" alt="The TV guide on a phone"> | <img src="docs/screenshots/phone-movies.webp" width="100%" alt="Movies on a phone"> |
| **Home** | **Film page** | **Downloads** |
| <img src="docs/screenshots/phone-home.webp" width="100%" alt="Home on a phone, with the watchlist, a list and downloads"> | <img src="docs/screenshots/phone-film.webp" width="100%" alt="A film page on a phone, with Play and Download"> | <img src="docs/screenshots/phone-downloads.webp" width="100%" alt="Downloads on a phone"> |
| **Discover** | **Radio** | **A station** |
| <img src="docs/screenshots/phone-discover.webp" width="100%" alt="Five films picked by Discover, on a phone"> | <img src="docs/screenshots/phone-radio.webp" width="100%" alt="Radio stations on a phone, with one playing in the bar below"> | <img src="docs/screenshots/phone-radio-station.webp" width="100%" alt="A radio station's page on a phone, with the song it plays"> |

The channels, films, teams and artwork shown are made up for these pictures. The app comes with no content.

## Install

### Downloader code: `8877900`

1. On the Fire TV or Android TV, install the **Downloader** app by AFTVnews.
2. Type **8877900** in its address box and press **Go**.
3. Open the download, and allow installs from Downloader if asked.

The code always gets the newest version. After that, the app tells you about updates itself.

**On Windows, Linux or a Mac (macOS 14.4 or newer):** get it on the [download page](https://nucl3arturtl3.github.io/Ghost-Player/docs/download.html#computer).

**Other ways:** open [aftv.news/8877900](http://aftv.news/8877900), or get the APK from the
[latest release](https://github.com/Nucl3arTurtl3/Ghost-Player/releases/latest). From a computer:

```sh
adb connect <TV address>
adb install ghost-cable-tv.apk
```

### First start

Choose **Xtream Codes** or **M3U**, enter your details (or scan the QR code and type them on your phone), and wait
for the first load. Extra guides are under **Settings**, in the guide section.

## Build the APK

**On GitHub, nothing to install:** push this project to a repository. The *APK* workflow builds it; download the APK from
the run's **Artifacts**. Once your signing key is in the repository's secrets, pushing a new version to `main` also publishes a
release, which installed apps offer as an update.

**On a computer** with JDK 17 or newer and the Android SDK (platform 35):

```sh
./gradlew assembleRelease     # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest   # unit tests
```

### Signing

Android installs an update only if it is signed with the same key as the installed app, so make one key and keep it safe:

```sh
keytool -genkeypair -v -keystore release.keystore -alias ghostcable -keyalg RSA -keysize 4096 -validity 10000
```

- **On a computer:** describe it in `~/.config/ghost-cable-tv/keystore.properties`:
  `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.
- **On GitHub:** add the secrets `KEYSTORE_BASE64` (from `base64 -w0 release.keystore`), `KEYSTORE_PASSWORD`, `KEY_ALIAS`
  and `KEY_PASSWORD`.
- **TMDB for everyone (optional):** add your TMDB API key as the secret `TMDB_KEY`. It is built into released apps, and users can
  override it in Settings. Without it, each user needs their own. Anything built into an app can be read out of it: use only a free key.

Never commit the key.

### Every update

`tools/check-upstream.sh` shows what is new in the original app, `tools/check-others.sh` what is new in the other open-source
players we compare with, and `tools/bump-version.sh` gives this one its next version
number. The version is shown in Settings › About.

## Changing the look

`python3 art/make_mark.py && python3 art/make_logo.py && python3 art/make_scene.py && sh art/render.sh` redraws the logo, icons and TV banner. The name is `app_name` in
`app/src/main/res/values/strings.xml`.

## Credit and licence

Ghost Cable TV is a modified version of [IMD TV](https://github.com/majorleeevil/imd-tv) by majorleeevil,
Copyright (C) 2026 Jonathan Whittall. Licensed under [GPL-3.0](LICENSE); see [NOTICE](NOTICE). You may use, change and
share it, even for money, but anyone you give the APK to must be able to get its source code under the same licence.

Parts of SportsHub (calendar, team pages, On Now, likely channels, score alerts), Skip Intro and the layout of the TV guide's buttons and settings come from [OwnTV](https://github.com/ahXN00/OwnTV); the phone version's layout follows OwnTV Mobile. Both are by ahXN00, also GPL-3.0.

The idea for the automatic backup channel comes from [VesperTV](https://github.com/NoXqc/VesperTV) by NoXqc, also GPL-3.0. Fix Missing Guides, Free Guides by Country and early guide updates are adapted from it, and so is the WireGuard VPN for a playlist. OpenVPN files go through [OpenVPN's own core](https://github.com/OpenVPN/openvpn3).

The plain error messages with Retry now, the warning when a video is too much for the device, and keeping favorites safe from a provider's bad list are adapted from or follow [Nyx Player](https://github.com/kunai974/nyx-player) by kunai974, GPL-3.0-or-later.

The backup address for a login and the second lookup of a provider's server follow the ideas of [NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV) by homelessbrian, GPL-3.0; no code was copied.

Radio follows [OpenTV](https://github.com/opentvproject/opentv) by the OpenTV Contributors, GPL-3.0-or-later; how stations are recognized and song titles are tidied up comes from it.

The ideas for sound with the phone locked, Multi-Watch on a phone and choosing the download folder come from OwnTV Mobile; no code was copied for them.

The ideas for downloads, named lists, kids profiles, trailers with a cast, and Shuffle come from [IPTVnator](https://github.com/4gray/iptvnator) by 4gray, under the MIT License; no code was copied.

Playback: [ExoPlayer (Media3)](https://github.com/androidx/media) and [mpv](https://mpv.io) with [FFmpeg](https://ffmpeg.org), in the build [libmpv-android](https://github.com/jarnedemeulemeester/libmpv-android).

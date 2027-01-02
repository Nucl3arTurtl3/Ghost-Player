A test version of Ghost Cable TV for computers: Windows 10 and 11, and Linux (both 64-bit).

**Which file?**
- Windows: the `.exe`. Windows may say "Windows protected your PC", as the app is not signed with a paid certificate: choose More info, then Run anyway.
- Ubuntu, Mint, Debian and the like: the `.deb`. Open it with your software store.
- Any other Linux: the `.tar.gz`. Install VLC first, unpack, and open `ghost-cable-tv` in the folder.

**New in 1.48.0**
- Cast to a Chromecast: watch in the full window and press Cast. The computer must stay on, and on the same network. Windows may ask once whether the app may use your network: choose Allow, for private networks
- Your phone as the remote: Settings › Remote control shows a code to scan. It works with any phone on the same network, and Windows may ask the same question
- Night Mode: quiet voices louder, loud moments softer. In Settings, or under Sound while you watch
- Google Drive: finished recordings can move to your own Google Drive and play from there. Settings › Google Drive, with your own free Google details
- Sync: Settings › Sync › Connect to my TV or phone. Playlists with their logins, favorites and hidden channels come over, and your place in movies and episodes goes both ways
- Make old recordings smaller: about half the size, with the same picture size and sound. Off until you choose it in Settings. It then downloads the free FFmpeg program once (35 MB), and works only while nothing plays or records

**New in 1.47.0**
- Linux: the app no longer closes by itself when you open an HLS channel (links ending in .m3u8)
- HLS channels now play too when the app has to find your provider's address by itself
- Multi-Watch: up to four channels at once. Press the four squares beside a channel, or Multi-Watch on Live TV. Click a picture for its sound, double-click to watch only that one. Your login must allow that many streams, and an older computer may not manage four
- A VPN for one playlist: change the playlist in Settings and choose VPN, then add your WireGuard file (.conf). On Linux an OpenVPN file (.ovpn) works too. Everything of that playlist goes through the VPN: channels, movies, guide, pictures and recordings. If the VPN stops, the playlist stops too

**New in 1.46.0**
- The facts above Play: a movie's page shows its resolution, video type, sound and size right above Play. If your login allows one stream, open File Info to fill it in
- File Info: the resolution, sound, languages, size and more of a movie or episode. It's a button on a movie's page, and the round i beside an episode. HDR only shows when your provider says so

**New in 1.44.0**
- Hide or show channels and categories: Edit on Live TV. Nothing is deleted
- Skip Intro: a button over the intro, recap or credits (or the S key). Settings can skip them by itself, or turn it off. The times come from TheIntroDB
- Help Me Choose on Movies and TV Shows: a few questions, then five picks from your playlist. With your own TMDB key in Settings it finds better ones
- Profiles: everyone has their own favorites, history and SportsHub teams, with a PIN if they want one

**New in 1.43.0**
- One download page for every system: Android, Windows and Linux are in the same release, and the app looks for new versions there

**New in 1.42.0**
- The same number as the Android app. Nothing new here: the next versions bring over Skip Intro, Help Me Choose and profiles

**New in 1.41.0**
- Time zone: when the clock and guide are hours off, pick a place that shows the right time (Settings)

**New in 1.40.0**
- A much smaller download, with nothing taken away

**New in 1.30.1**
- A round icon

**New in 1.30.0**
- The same version number as the Android app from now on (the test before this was 0.2.0)
- Channel names in the size you like, on one line or two
- The first version for Linux
- Radio, with the song's name when the station sends it, and it plays on while you look around
- Up Next in an episode's last 10 seconds, Continue Watching, and favorites for movies and TV shows
- 4K, FHD, HD and SD marks, and Check Channels to find ones that are off or black
- A backup address for a login, and a choice of address lookup (DNS)
- Delete old recordings by themselves after a week up to 3 months (off until you choose it; pin the ones to keep)
- The last picture stays while the next channel loads, a sleep timer, speed, and sound and subtitle timing
- Clear words when a channel won't play

It comes with no channels or playlists. You add your own.

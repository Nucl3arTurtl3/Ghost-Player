# Saved for later

Ideas the owner wants kept. Don't start one without being asked.

**Asked for on 2027-01-01, in this order:** 1.43.0 a walkthrough for Sync on the home network (the steps one screen at a time, by itself the first time Sync is opened, "Show Me How" after that), a shorter Add Playlist page on TV, leaving a channel that keeps freezing, adding your own league to
SportsHub, less memory for movies on boxes under 2 GB; 1.44.0 and 1.45.0 the Windows and Linux catch-up (skip intro, Help Me Choose, profiles;
then Multi-Watch and VPN); 1.46.0 YouTube Live; 1.47.0 Setup Sync.

## Setup sync through each person's own Google Drive (saved 2026-12-31)

Sign in on a new TV or phone and playlists, favourites, settings, logins and VPN files come back.
The idea is NuvioPlusIPTV's Setup Sync; theirs needs a server of its own, ours would not.

- Already here: `GoogleDrive.kt` and `SyncManager.kt` (one main device, paired with a code), and since 1.42.0 each person types their own Google client in the app (the owner wants no Google details on GitHub).
- To build: sign in and type a sync password instead of pairing; lock logins and VPN files with that password; take changes from any device.
- The owner first: a Google Cloud project with the Drive API on, consent screen External and published, scope `drive.file`, a client of the
  type "TVs and Limited Input devices", and its id and secret typed in the app (never in the chat, the code or GitHub).

## YouTube Live page (saved 2026-12-31, approved 2026-12-31: after the Windows and Linux catch-up)

A page for watching YouTube live streams, with a setting to turn it off; hidden on kids profiles.

- YouTube's own embedded player in a WebView, not NuTube's unofficial access: ads stay, no recording or background play.
- First version without a key: paste a channel or stream link, keep a list, play it if it's live, else open the YouTube app (`Trailers.kt` does that).
- Search and "live now" labels need a YouTube Data API key; each person adds their own, as with TheSportsDB (about 100 searches a day per key).
- Check first: `www.youtube.com` allowed in the environment, and the player with a remote on a real Fire TV or Android TV box.

## Mentioned along the way, not chosen yet (listed for the owner 2027-01-01)

Night Mode (lifts quiet voices), the phone as a remote, casting to a Chromecast, automatic subtitle timing, a poster in the guide when it has none,
Sync, Google Drive and shrinking recordings on Windows and Linux; number keys to jump in a movie, artwork when the TV is idle, double press and hold on
remote shortcuts, a choice of app icons, more languages, a voice assistant with each person's own AI key.

## Apple devices, with AetherEngine (the owner's choice, 2027-01-01)

Mac, iPhone, iPad, Apple TV and Vision Pro play with AetherEngine; Android, Windows and Linux keep their engines. One number for all, released together.

- One app of our own in Swift (`apple/`), the Mac first. AetherEngine is LGPL-3.0 with an app store exception; it wants Xcode 27 (GitHub's `xcode-27` machines), macOS 14.4, iOS and tvOS 17.4.
- No code from IMD TV or the other GPL players in it: their licence doesn't go with the App Store. Lume (AGPL) is for ideas only.
- The owner first: an Apple Developer Program membership (99 USD a year). iPhone, iPad, Apple TV and Vision Pro can only get it through TestFlight or the App Store.
- A Mac version with VLC was begun and set aside on the same day, for this.

# Saved for later

Ideas the owner wants kept, not built. Don't start one without being asked.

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

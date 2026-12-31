# Saved for later

Ideas the owner wants kept, not built. Don't start one without being asked.

## Setup sync through each person's own Google Drive (saved 2026-12-31)

Sign in on a new TV or phone and playlists, favourites, settings, logins and VPN files come back.
The idea is NuvioPlusIPTV's Setup Sync; theirs needs a server of its own, ours would not.

- Already here: `GoogleDrive.kt` and `SyncManager.kt` (one main device, paired with a code). Hidden, as the build has no Google client.
- To build: read `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` from GitHub's secrets in `apk.yml` and `build.gradle.kts`; sign in and type
  a sync password instead of pairing; lock logins and VPN files with that password; take changes from any device.
- The owner first: a Google Cloud project with the Drive API on, consent screen External and published, scope `drive.file`, a client of the
  type "TVs and Limited Input devices", and its id and secret saved as those two GitHub secrets (never in the chat or the code).

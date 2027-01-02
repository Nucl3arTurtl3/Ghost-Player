# Ghost Cable TV

A fork of IMD TV (GPL-3.0, https://github.com/majorleeevil/imd-tv). Kotlin and Compose for Android TV.

## Every update, however small (the owner's standing rule)

1. **Check the original first:** `tools/check-upstream.sh`. Tell the owner in plain words what is new there. Merge it
   (`git merge upstream/main`) unless it is risky or clashes with something they asked for; then ask them. When merging, keep our:
   name, `applicationId`, version, logo and art, Ghost Glass colours, `updateRepo`, README, NOTICE and About credits. Leave
   out their `site/` and Pages workflow. Look for new "IMD TV" text, links and update addresses: `git grep -nE "IMD|majorleeevil|imd-tv"`.
   **Then every other project we take from, all of them, every time:** `tools/check-others.sh` (OwnTV, tiviate, VesperTV, iptvnator, Nyx Player, OpenTV, IPVIO Stream, NuvioPlusIPTV, StreamVault, AetherEngine; listed in
   `tools/others.txt`). They share no history with this app, so nothing is merged: look at what is new, see whether we have the
   same fault or lack the feature, and tell the owner in plain words what is worth having. Small fixes for faults we really
   have can go in with the update; ask before adding features. StreamVault is not open source: ideas only, never its code. Mind each one's licence and credit it in NOTICE if code is
   taken. When it has been looked through, `tools/check-others.sh --seen`, and commit `tools/others.txt`.
   `tools/bump-version.sh` runs both checks again and gives no new version when one of them can't be checked.
2. **Make the change** they asked for.
3. **Give it a new version:** `tools/bump-version.sh` (patch for fixes, `minor` for features or a merge of a new original
   release), and describe it for users in `CHANGELOG.md`:
   the most useful changes first, each as `- **Name:** one short sentence. More.` After an update the app shows the names and first sentences (at most 120 letters) of the first five. Never build two different APKs with the same version.
4. **Build all four together, every time** (the owner's rule): Android, Windows, Linux and the Mac, with the same version number. A new version builds all four on GitHub. Put a change into the computer app too where it makes sense, and in `desktop/NOTES.md`.
   **Test and build:** `./gradlew testDebugUnitTest assembleRelease -PsplitApks`, signed with the release key, never the debug key.
   The VPN engine in `wireguard/` needs Go and the Android NDK; its own tests are `go test ./...` in that folder.
   OpenVPN is `openvpn/` (C++ with OpenVPN's core; `openvpn/build.sh` fetches and builds it, kept in `~/.cache/ghost-ovpn`). Try it against a real server, as root with `openvpn` installed:
   `openvpn/build.sh host /tmp/libghost_ovpn.so`, then `GHOST_OVPN=/tmp/libghost_ovpn.so go test ./... -run OpenVPN` in `wireguard/`. Now and then, look for a newer OpenSSL 3.5 and openvpn3.
5. **Keep it fast and sound** (the owner's rule): compare the start time and the memory in use with the version before, on the virtual TV with nothing playing, and run all tests.
   Anything that costs speed, memory or internet, or changes how something already there works, is off by default or agreed first, and the owner is told plainly.
6. **Hand over** the APK as `ghost-cable-tv-<version>.apk`, once the Windows, Linux and Mac builds of the same version are green too. Say the version, what changed, and what both checks in step 1 found.

## Releases

Pushing a new version to `main` publishes it: `.github/workflows/apk.yml` tests, builds, signs and releases it, and installed
apps offer it within an hour of being opened. Only push to `main` what users should get. It attaches the APK as
`ghost-cable-tv-<version>.apk`, and again as `ghost-cable-tv.apk`, the only name version 1.0.1 looks for.
It also attaches `ghost-cable-tv-arm64.apk` and `ghost-cable-tv-arm32.apk`, about half the size: from 1.40.0 the app updates itself with the one
for its device. Hand over and link to the full one (`app-universal-release.apk`), which works on every device.
Downloader code 8877900 (AFTVnews) is meant to point to `releases/latest/download/ghost-cable-tv.apk`: never drop or rename that file.

Never commit the signing key, change `applicationId`, or remove the credit to the original (LICENSE, NOTICE, About).

One release holds the files of every system (the owner's wish, from 1.43.0): on `main`, `apk.yml` waits for `windows.yml` and the Mac job of `apple.yml` on the same commit, takes their files and
publishes `v<version>` with everything. If one fails, nothing is published. Installed computer apps up to 1.42.0 look for `windows-v<version>`, later ones for
`v<version>`. The owner has nothing to tap.

## Website

The site (GitHub Pages) is in `docs/`. After changing `CHANGELOG.md`, run `python3 tools/website.py`: it writes the pages, and What's New
is made from the change log. `docs/style.css` and `docs/site.js` are written by hand. The `index.html` in the top folder only leads to `docs/`.

## The app for Apple devices (`apple/`)
- Our own Swift app with AetherEngine; no code of IMD TV or the other GPL players in it. `.github/workflows/apple.yml` builds it, installs the Mac one and lets it play (`Sources/SelfTest.swift`);
  the log holds small pictures of it. Only the Mac file is published. It isn't signed with a paid certificate, so the first time people choose Open Anyway in System Settings.
- What its parts ask for is in `apple/Licenses`, which goes into the app. A Mac app that finds a newer release links to it; it doesn't update itself.

## The computer app, for Windows and Linux (`desktop/`)
- Its own Gradle build (`./gradlew -p desktop run|test`); it compiles some of the Android app's files in place (`sharedFiles` in `desktop/build.gradle.kts`), with small stand-ins in `src/shims`. Moving or renaming one of those files breaks it.
- Its version is the Android app's (`versionName` in `app/build.gradle.kts`): one number for all three. `.github/workflows/windows.yml` builds, installs and walks through it on Windows and Linux, and keeps the files with the run for `apk.yml` to publish. What's new there goes in `desktop/NOTES.md` and, when it matters to people, in `CHANGELOG.md`, the text of the release. `desktop/linux.sh` makes the Linux files; Linux uses the system's VLC.
- A playlist's VPN is the Android app's own code (`data/vpn/`) and programs (`wireguard/`, on Linux `openvpn/` too), bundled by the `vpn` task, which needs Go. VLC ignores proxies for https and HLS, so under a VPN it only ever gets links to `Relay` (`Vpn.kt`), never a real one: keep it so, or it leaks.
- Linux: always start the packaged app through `ghost-cable-tv`, never `bin/Ghost Cable TV`: it loads the system's libstdc++ first, or VLC crashes on HLS (`linux.sh`).
- Finished recordings (`SavedFiles` in `Drive.kt`): made smaller by FFmpeg (`Shrink.kt`, its own process, fetched from Maven Central when turned on, checked by its SHA-256), then to Google Drive. VLC's Windows package has no HEVC encoder.
- Sync (`Sync.kt`) makes the computer a follower in the Android app's own protocol (`SyncProtocol.kt`, shared). The little of the backup it reads is in `src/shims/kotlin/Backup.kt`: change it with `Backup.kt`.
- Casting and the phone remote are shared with Android (`cast/`, `remote/`). They can only be tested against the pretend Chromecast in `ci/pretend.py`.
- Multi-Watch (`MultiWatch.kt`) is one `Player` for each picture; on Windows with `directsound`, as the newer output has one sound level for the whole app.
- Try it here without a provider: `desktop/ci/provider.py` plus `GHOST_SELF_TEST` (see `SelfTest.kt`).

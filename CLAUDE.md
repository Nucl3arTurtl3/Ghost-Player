# Ghost Cable TV

A fork of IMD TV (GPL-3.0, https://github.com/majorleeevil/imd-tv). Kotlin and Compose for Android TV.

## Every update, however small (the owner's standing rule)

1. **Check the original first:** `tools/check-upstream.sh`. Tell the owner in plain words what is new there. Merge it
   (`git merge upstream/main`) unless it is risky or clashes with something they asked for; then ask them. When merging, keep our:
   name, `applicationId`, version, logo and art, Ghost Glass colours, `updateRepo`, README, NOTICE and About credits. Leave
   out their `site/` and Pages workflow. Look for new "IMD TV" text, links and update addresses: `git grep -nE "IMD|majorleeevil|imd-tv"`.
   **Then the other players we take ideas from, always VesperTV and OwnTV:** `tools/check-others.sh` (OwnTV, tiviate, VesperTV, iptvnator, Nyx Player, OpenTV, IPVIO Stream, NuvioPlusIPTV, StreamVault; listed in
   `tools/others.txt`). They share no history with this app, so nothing is merged: look at what is new, see whether we have the
   same fault or lack the feature, and tell the owner in plain words what is worth having. Small fixes for faults we really
   have can go in with the update; ask before adding features. StreamVault is not open source: ideas only, never its code. Mind each one's licence and credit it in NOTICE if code is
   taken. When it has been looked through, `tools/check-others.sh --seen`, and commit `tools/others.txt`.
   `tools/bump-version.sh` runs both checks again and gives no new version when IMD TV, OwnTV or VesperTV can't be checked.
2. **Make the change** they asked for.
3. **Give it a new version:** `tools/bump-version.sh` (patch for fixes, `minor` for features or a merge of a new original
   release), and describe it for users in `CHANGELOG.md`:
   the most useful changes first, each as `- **Name:** one short sentence. More.` After an update the app shows the names and first sentences (at most 120 letters) of the first five. Never build two different APKs with the same version.
4. **Build all three together, every time** (the owner's rule): Android, Windows and Linux, with the same version number. A push that touches `app/` or
   `desktop/` builds all three on GitHub. Put a change into the computer app too where it makes sense, and in `desktop/NOTES.md`.
   **Test and build:** `./gradlew testDebugUnitTest assembleRelease -PsplitApks`, signed with the release key, never the debug key.
   The VPN engine in `wireguard/` needs Go and the Android NDK; its own tests are `go test ./...` in that folder.
   OpenVPN is `openvpn/` (C++ with OpenVPN's core; `openvpn/build.sh` fetches and builds it, kept in `~/.cache/ghost-ovpn`). Try it against a real server, as root with `openvpn` installed:
   `openvpn/build.sh host /tmp/libghost_ovpn.so`, then `GHOST_OVPN=/tmp/libghost_ovpn.so go test ./... -run OpenVPN` in `wireguard/`. Now and then, look for a newer OpenSSL 3.5 and openvpn3.
5. **Keep it fast and sound** (the owner's rule): compare the start time and the memory in use with the version before, on the virtual TV with nothing playing, and run all tests.
   Anything that costs speed, memory or internet, or changes how something already there works, is off by default or agreed first, and the owner is told plainly.
6. **Hand over** the APK as `ghost-cable-tv-<version>.apk`, once the Windows and Linux builds of the same version are green too. Say the version, what changed, and what both checks in step 1 found.

## Releases

Pushing a new version to `main` publishes it: `.github/workflows/apk.yml` tests, builds, signs and releases it, and installed
apps offer it within an hour of being opened. Only push to `main` what users should get. It attaches the APK as
`ghost-cable-tv-<version>.apk`, and again as `ghost-cable-tv.apk`, the only name version 1.0.1 looks for.
It also attaches `ghost-cable-tv-arm64.apk` and `ghost-cable-tv-arm32.apk`, about half the size: from 1.40.0 the app updates itself with the one
for its device. Hand over and link to the full one (`app-universal-release.apk`), which works on every device.
Downloader code 8877900 (AFTVnews) is meant to point to `releases/latest/download/ghost-cable-tv.apk`: never drop or rename that file.

Never commit the signing key, change `applicationId`, or remove the credit to the original (LICENSE, NOTICE, About).

A release goes out on all three systems at once, by itself: on `main`, `apk.yml` waits for `windows.yml` on the same commit, then publishes both. If one fails,
nothing is published. The computer files go into `windows-v<version>` (installed computer apps look there; always a pre-release) and, without a version in their names,
into the Android release, where the website's buttons find them. `latest.yml` puts "latest" back on Android whatever is ticked. The owner has nothing to tap.

## Website

The site (GitHub Pages) is in `docs/`. After changing `CHANGELOG.md`, run `python3 tools/website.py`: it writes the pages, and What's New
is made from the change log. `docs/style.css` and `docs/site.js` are written by hand. The `index.html` in the top folder only leads to `docs/`.

## The computer app, for Windows and Linux (`desktop/`)
- Its own Gradle build (`./gradlew -p desktop run|test`); it compiles some of the Android app's files in place (`sharedFiles` in `desktop/build.gradle.kts`), with small stand-ins in `src/shims`. Moving or renaming one of those files breaks it.
- Its version is the Android app's (`versionName` in `app/build.gradle.kts`): one number for all three. `.github/workflows/windows.yml` builds, installs and walks through it on Windows and Linux, then makes one release for both, `windows-v<version>`: a draft, which `apk.yml` publishes (installed copies look for that name), with `desktop/NOTES.md` as its text: write what's new there. `desktop/linux.sh` makes the Linux files; Linux uses the system's VLC. Never mark a computer release as latest: the Android app updates from GitHub's latest release.
- Try it here without a provider: `desktop/ci/provider.py` plus `GHOST_SELF_TEST` (see `SelfTest.kt`).

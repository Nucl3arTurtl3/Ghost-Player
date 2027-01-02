#!/bin/sh
# Turns what Gradle made into the two Linux downloads: linux.sh <version> <folder>
set -e
V=$1; mkdir -p "$2"; OUT=$(cd "$2" && pwd); HERE=$(cd "$(dirname "$0")" && pwd); MADE="$HERE/build/compose/binaries/main"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
# The .deb says itself what it needs: jpackage writes down the names of the build machine's own libraries, which differ between releases.
# Its menu entry is a plain file, as jpackage's install scripts fail on systems without a desktop's menu folders.
dpkg-deb -R "$MADE"/deb/*.deb "$T/deb"; cd "$T/deb"
NEEDS="libc6, libstdc++6, zlib1g, libasound2 | libasound2t64, libfontconfig1, libfreetype6, libgl1, libx11-6, libxext6, libxi6, libxrender1, libxtst6, xdg-utils, libvlc5, vlc-plugin-base"
sed -i "s/^Depends:.*/Depends: $NEEDS/; s/^Section:.*/Section: video/; /^Provides:/d; s/^Description:.*/Description: Player for your own IPTV playlists/" DEBIAN/control
grep -q "^Depends: $NEEDS\$" DEBIAN/control
# Packaging takes away the right to run from what it copies.
runnable() { chmod 755 "$1"/lib/app/resources/vpn/ghost-vpn "$1"/lib/app/resources/vpn/ghost-openvpn; }
# jpackage's starter holds an old C++ library of its own, which gets mixed up with the one VLC's HLS part needs: the app fell over
# as soon as it opened an HLS channel. With the system's loaded first, everything uses that one.
starter() { printf '#!/bin/sh\nexport LD_PRELOAD="libstdc++.so.6${LD_PRELOAD:+ $LD_PRELOAD}"\nexec "$(dirname "$(readlink -f "$0")")/bin/Ghost Cable TV" "$@"\n' > "$1/ghost-cable-tv"; chmod 755 "$1/ghost-cable-tv"; }
runnable opt/ghost-cable-tv; starter opt/ghost-cable-tv
rm -f DEBIAN/preinst DEBIAN/postinst DEBIAN/prerm DEBIAN/postrm
mkdir -p usr/bin usr/share/applications; ln -s /opt/ghost-cable-tv/ghost-cable-tv usr/bin/ghost-cable-tv; rm -f opt/ghost-cable-tv/lib/*.desktop
cat > usr/share/applications/ghost-cable-tv.desktop <<'D'
[Desktop Entry]
Type=Application
Name=Ghost Cable TV
Comment=Player for your own IPTV playlists
Exec=ghost-cable-tv
Icon=/opt/ghost-cable-tv/lib/Ghost_Cable_TV.png
Terminal=false
Categories=AudioVideo;Video;Player;TV;
D
dpkg-deb --root-owner-group -Zxz -b . "$OUT/ghost-cable-tv-linux-$V.deb" > /dev/null
P="$T/ghost-cable-tv"; mkdir "$P"; cp -r "$MADE/app/Ghost Cable TV/." "$P"; cp "$HERE/../LICENSE" "$HERE/../NOTICE" "$P"
runnable "$P"; starter "$P"
printf 'Ghost Cable TV %s for Linux (64-bit)\n\n1. Install VLC from your software store: the app plays video with its engine.\n2. Open ghost-cable-tv in this folder.\n' "$V" > "$P/README.txt"
tar -C "$T" --owner=0 --group=0 -czf "$OUT/ghost-cable-tv-linux-$V.tar.gz" ghost-cable-tv
ls -la "$OUT"

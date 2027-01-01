#!/bin/sh
# The Mac download out of the built app: mac.sh <Ghost Cable TV.app> <version> <folder>
set -e
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$3"; cp -R "$1" "$T/"; APP="$T/$(basename "$1")"
# No paid Apple certificate yet: only marked as whole, which Apple's own chips insist on.
codesign --force --deep --sign - "$APP"; codesign --verify --deep --strict "$APP"
ln -s /Applications "$T/Applications"
hdiutil create -quiet -volname "Ghost Cable TV" -srcfolder "$T" -ov -format UDZO "$3/ghost-cable-tv-mac-$2.dmg"; ls -la "$3"

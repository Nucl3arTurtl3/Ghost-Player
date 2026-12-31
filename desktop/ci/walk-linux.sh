#!/bin/bash
# In a clean container, as root: installs the package ("deb") or unpacks the portable one ("tar"), then walks through the app.
set -e
export DEBIAN_FRONTEND=noninteractive GHOST_DATA=/tmp/data GHOST_SELF_TEST="$PWD/walk-$1" GHOST_SELF_TEST_SERVER=http://127.0.0.1:8765 GHOST_SELF_TEST_DNS=http://127.0.0.1:8765/dns
apt-get update -q > /dev/null
if [ "$1" = deb ]; then apt-get install -yq --no-install-recommends ./out/*.deb > /tmp/apt.txt || { tail -20 /tmp/apt.txt; exit 1; }; APP=ghost-cable-tv
else apt-get install -yq vlc > /tmp/apt.txt; mkdir /tmp/app; tar -C /tmp/app -xzf out/*.tar.gz; APP=/tmp/app/ghost-cable-tv/ghost-cable-tv; fi
apt-get install -yq --no-install-recommends xvfb xauth python3 ca-certificates > /dev/null
python3 desktop/ci/provider.py 8765 > /dev/null 2>&1 &
sleep 1
timeout 420 xvfb-run -a -s "-screen 0 1400x900x24" "$APP" > "$GHOST_SELF_TEST.log" 2>&1 || echo "exit $?"
cat "$GHOST_SELF_TEST/result.txt" /tmp/data/log.txt || cat "$GHOST_SELF_TEST.log"
grep -q "ALL OK" "$GHOST_SELF_TEST/result.txt"

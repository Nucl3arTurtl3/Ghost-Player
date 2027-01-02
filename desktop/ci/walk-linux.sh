#!/bin/bash
# In a clean container, as root: installs the package ("deb") or unpacks the portable one ("tar"), then walks through the app.
set -e
export DEBIAN_FRONTEND=noninteractive GHOST_DATA=/tmp/data GHOST_SELF_TEST="$PWD/walk-$1" GHOST_SELF_TEST_SERVER=http://127.0.0.1:8765 GHOST_SELF_TEST_DNS=http://127.0.0.1:8765/dns
apt-get update -q > /dev/null
if [ "$1" = deb ]; then apt-get install -yq --no-install-recommends ./out/*.deb > /tmp/apt.txt || { tail -20 /tmp/apt.txt; exit 1; }; APP=ghost-cable-tv
else apt-get install -yq vlc > /tmp/apt.txt; mkdir /tmp/app; tar -C /tmp/app -xzf out/*.tar.gz; APP=/tmp/app/ghost-cable-tv/ghost-cable-tv; fi
apt-get install -yq --no-install-recommends xvfb xauth python3 ca-certificates > /dev/null
python3 desktop/ci/provider.py 8765 > /dev/null 2>&1 &
peer/testpeer -dir peer -web 0 -seconds 20 > /dev/null 2>&1 &
sleep 1; export GHOST_SELF_TEST_VPN="$PWD/peer/client.conf"
# What is installed can be run, on this system's own libraries.
P=$(find /opt /tmp/app -name ghost-openvpn 2>/dev/null || true); ls -l "$(dirname "$P")"; printf '1 0 0\nx' | timeout 20 "$P" 3<> /dev/null | grep -q "^FAIL PROFILE"
apt-get install -yq --no-install-recommends gdb > /dev/null # TEMPORARY
export JAVA_TOOL_OPTIONS="-XX:OnError='gdb -p %p -batch -ex \"thread apply all bt 25\" > /tmp/gdb.txt 2>&1'"
timeout 600 xvfb-run -a -s "-screen 0 1400x900x24" "$APP" > "$GHOST_SELF_TEST.log" 2>&1 || echo "exit $?"
[ ! -f /tmp/gdb.txt ] || { echo GDB-BEGIN; grep -v "^\[New\|^warning" /tmp/gdb.txt | head -1500; echo GDB-END; } # TEMPORARY
# The engine fell over: which part, and the way there.
for f in hs_err_pid*.log; do [ -f "$f" ] && sed -n "1,/^Registers/p" "$f" && grep -A25 "^Event: \|^Java Threads" "$f" | head -90; done || true
cat "$GHOST_SELF_TEST/result.txt" /tmp/data/log.txt || grep -v "^ALSA" "$GHOST_SELF_TEST.log" | tail -80
grep -q "ALL OK" "$GHOST_SELF_TEST/result.txt"

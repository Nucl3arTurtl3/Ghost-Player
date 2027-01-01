#!/bin/bash
# Builds the OpenVPN client (main.cpp with OpenVPN's own core, openvpn3) for one kind of processor:
#   openvpn/build.sh arm64-v8a|armeabi-v7a|x86_64|host <output file> [<NDK folder>]
# The sources it is made of are fetched once, each checked against its sum below, and the libraries are built once for each processor.
# All of it is kept in $GHOST_OVPN_CACHE (~/.cache/ghost-ovpn). To update one, change its address and its sum.
set -euo pipefail
abi=$1; out=$2; ndk=${3:-${ANDROID_NDK_HOME:-}}
here=$(cd "$(dirname "$0")" && pwd)
cache=${GHOST_OVPN_CACHE:-$HOME/.cache/ghost-ovpn}
jobs=$(getconf _NPROCESSORS_ONLN)

SOURCES="
openvpn3 https://codeload.github.com/OpenVPN/openvpn3/tar.gz/268396ca6762d0fbc29f3a5fa619765c3a664fa1 ecf34812eca6f5b87a955e0b545c5d195d77a9808dfc985f0856ee32b1b4ecf6
asio https://codeload.github.com/chriskohlhoff/asio/tar.gz/refs/tags/asio-1-24-0 cbcaaba0f66722787b1a7c33afe1befb3a012b5af3ad7da7ff0f6b8c9b7a8a5b
openssl https://github.com/openssl/openssl/releases/download/openssl-3.5.10/openssl-3.5.10.tar.gz 809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03
lz4 https://github.com/lz4/lz4/releases/download/v1.10.0/lz4-1.10.0.tar.gz 537512904744b35e232912055ccf8ec66d768639ff3abe5788d90d792ec5f48b
xxhash https://codeload.github.com/Cyan4973/xxHash/tar.gz/refs/tags/v0.8.3 aae608dfe8213dfd05d909a57718ef82f30722c392344583d3f39050c7f29a80
"
# A change of sources makes new folders: nothing old is mixed in.
stamp=$(printf %s "$SOURCES" | sha256sum | cut -c1-12)
src=$cache/$stamp/src; lib=$cache/$stamp/$abi
mkdir -p "$src" "$lib" "$(dirname "$out")"
exec 9>"$cache/lock-$abi"; flock 9 # two builds at once (debug and release) take turns

(
  flock 8
  while read -r name url sum; do
    [ -n "$name" ] && [ ! -e "$src/$name/.ok" ] || continue
    for try in 1 2 3; do curl -sSfL -o "$src/$name.tgz" "$url" && break; [ $try = 3 ] && exit 1; sleep 3; done
    echo "$sum  $src/$name.tgz" | sha256sum -c --quiet -
    rm -rf "${src:?}/$name"; mkdir "$src/$name"; tar -xzf "$src/$name.tgz" -C "$src/$name" --strip-components=1; rm "$src/$name.tgz"
    # The changes to asio that openvpn3 needs come with openvpn3.
    if [ "$name" = asio ]; then for p in "$src"/openvpn3/deps/asio/patches/*.patch; do patch -s -p1 -d "$src/asio" < "$p"; done; fi
    touch "$src/$name/.ok"
  done <<< "$SOURCES"
) 8>"$cache/lock-src"

ssl_target=linux-x86_64; cc=${CC:-cc}; cxx=${CXX:-c++}; strip=strip; extra=()
if [ "$abi" != host ]; then
  bin=$(echo "$ndk"/toolchains/llvm/prebuilt/*/bin); [ -d "$bin" ] || { echo "The OpenVPN engine needs the Android NDK"; exit 1; }
  case $abi in
    arm64-v8a) triple=aarch64-linux-android; ssl_target=android-arm64;;
    armeabi-v7a) triple=armv7a-linux-androideabi; ssl_target=android-arm;;
    x86_64) triple=x86_64-linux-android; ssl_target=android-x86_64;;
    *) echo "Unknown processor: $abi"; exit 1;;
  esac
  export ANDROID_NDK_ROOT=$ndk PATH=$bin:$PATH
  cc=$bin/${triple}25-clang; cxx=$bin/${triple}25-clang++; strip=$bin/llvm-strip
  extra=(-static-libstdc++ -Wl,-z,max-page-size=16384); ssl_target="$ssl_target -D__ANDROID_API__=25"
else extra=(-static-libstdc++ -static-libgcc -pthread); fi

if [ ! -e "$lib/.ok" ]; then
  work=$lib/work; rm -rf "$work"; mkdir -p "$work"; cd "$work"
  # Only what a client needs, without loadable parts. TLS 1.2 and up.
  # shellcheck disable=SC2086
  perl "$src/openssl/Configure" $ssl_target --prefix="$lib" --libdir=lib --openssldir=/nonexistent no-shared no-module no-tests no-apps no-docs no-engine no-dso no-comp no-ssl3 \
    no-tls1 no-tls1_1 no-dtls no-quic no-srp no-cms no-ts no-ct no-cmp no-legacy no-idea no-camellia no-seed no-aria no-sm2 no-sm3 no-sm4 no-whirlpool no-rc2 no-rc4 no-mdc2 no-autoload-config \
    -ffunction-sections -fdata-sections > configure.log
  make -s -j"$jobs" build_libs > make.log 2>&1 || { tail -40 make.log; exit 1; }
  make -s install_dev > /dev/null 2>&1
  $cc -O2 -fPIC -ffunction-sections -c "$src/lz4/lib/lz4.c" -o "$lib/lz4.o"
  cd "$lib"; rm -rf "$work"; touch .ok
fi

ovpn=$src/openvpn3
$cxx -std=c++20 -O2 -fPIE -pie -fno-strict-aliasing -ffunction-sections -fdata-sections -fvisibility=hidden -w \
  -DASIO_STANDALONE -DUSE_ASIO -DUSE_OPENSSL -DHAVE_LZ4 -DUSE_TUN_BUILDER \
  -I"$ovpn" -I"$src/asio/asio/include" -I"$src/xxhash" -I"$src/lz4/lib" -I"$lib/include" \
  "$here/main.cpp" "$ovpn/openvpn/crypto/data_epoch.cpp" "$lib/lz4.o" "$lib/lib/libssl.a" "$lib/lib/libcrypto.a" \
  -Wl,--gc-sections "${extra[@]}" -o "$out.tmp"
$strip --strip-all "$out.tmp"; mv "$out.tmp" "$out"

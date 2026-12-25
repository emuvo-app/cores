#!/usr/bin/env bash
# CI test (needs a device / emulator on adb and the NDK): the new libmbatrac.so + libmbffmpeg.so decode an .at3
# to byte-identical PCM as the old, statically linked libmbatrac.so (same FFmpeg commit and configure flags).
#   pcm-equiv.sh <old libmbatrac.so (static)> <dir with the new libmbatrac.so + libmbffmpeg.so> <file.at3> [more .at3]
# Exit 0 only if every file gives the same sha256 with both builds.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
OLD="$1"; NEW="$2"; shift 2
BIN=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
"$BIN/aarch64-linux-android23-clang" -O2 -o "$T/pcm_dump" "$HERE/pcm_dump.c" -ldl -Wl,-z,max-page-size=16384
D=/data/local/tmp/mbatrac-equiv
adb shell "rm -rf $D && mkdir -p $D/old $D/new"
adb push -q "$T/pcm_dump" "$D/" >/dev/null; adb shell chmod 755 "$D/pcm_dump"
adb push -q "$OLD" "$D/old/libmbatrac.so" >/dev/null
adb push -q "$NEW/libmbatrac.so" "$NEW/libmbffmpeg.so" "$D/new/" >/dev/null
echo "device: Android $(adb shell getprop ro.build.version.release | tr -d '\r'), API $(adb shell getprop ro.build.version.sdk | tr -d '\r'), page size $(adb shell getconf PAGE_SIZE | tr -d '\r')"
fail=0
for at3 in "$@"; do
  adb push -q "$at3" "$D/in.at3" >/dev/null
  o=$(adb shell "cd $D/old && LD_LIBRARY_PATH=$D/old ../pcm_dump $D/old/libmbatrac.so $D/in.at3 2>/dev/null | sha256sum" | cut -d' ' -f1)
  n=$(adb shell "cd $D/new && LD_LIBRARY_PATH=$D/new ../pcm_dump $D/new/libmbatrac.so $D/in.at3 2>$D/new.err | sha256sum" | cut -d' ' -f1)
  info=$(adb shell cat "$D/new.err" | tr -d '\r')
  if [ -n "$n" ] && [ "$o" = "$n" ] && ! echo "$info" | grep -q " 0 values"; then echo "SAME  $at3  $n  ($info)"
  else echo "DIFF  $at3  old $o new $n  ($info)"; fail=1; fi
done
adb shell "rm -rf $D"
exit $fail

#!/usr/bin/env bash
# Builds libmbatrac.so (arm64-v8a), the JNI wrapper mbatrac.c, and libmbffmpeg.so, FFmpeg's ATRAC3plus
# and ATRAC3 decoders (libavcodec + libavutil, LGPL-2.1-or-later, no GPL parts enabled) as a SEPARATE
# shared library that libmbatrac.so links to dynamically (LGPL-2.1 section 6(b): the user can replace
# libmbffmpeg.so with a modified FFmpeg; lgpl/README-LGPL.md). Plays the sound of PSP ICON1.PMF
# previews and SND0.AT3 in the Modern library. Both libraries go into the app (AtracDecoder.java).
# Requires: ANDROID_NDK_HOME, git, make, python3.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
WORK="${ATRAC_WORK:-$ROOT/build/atrac}"
OUT="${ATRAC_OUT:-$ROOT/build/atrac-out}"
NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
API=23   # the app's minSdk (Android 6), see tools/cores/build-cores.sh
mkdir -p "$WORK" "$OUT"
# FFmpeg (pinned commit, configure flags and link): the published part, lgpl/build-mbffmpeg.sh
MBFFMPEG_WORK="$WORK" MBFFMPEG_OUT="$OUT" bash "$HERE/lgpl/build-mbffmpeg.sh"
BIN=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)
PREFIX="$WORK/prefix"
# the wrapper: FFmpeg's headers, linked against libmbffmpeg.so (no FFmpeg code copied into it)
"$BIN/aarch64-linux-android$API-clang" -shared -fPIC -O2 -I"$PREFIX/include" \
  -o "$OUT/libmbatrac.so" "$HERE/mbatrac.c" -L"$OUT" -lmbffmpeg -lm \
  -Wl,--no-undefined -Wl,--as-needed -Wl,--gc-sections -Wl,-z,max-page-size=16384 -Wl,-z,noexecstack
"$BIN/llvm-strip" --strip-unneeded "$OUT/libmbatrac.so"
ls -la "$OUT/libmbatrac.so" >&2
# the split must hold: libmbatrac.so needs libmbffmpeg.so and holds no FFmpeg code; both 16 KB aligned
python3 "$ROOT/tools/ci/check-lgpl-dynamic.py" "$OUT" >&2

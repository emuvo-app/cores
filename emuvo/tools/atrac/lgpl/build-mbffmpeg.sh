#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Copyright (C) 2026 Emuvo
#
# Builds libmbffmpeg.so: FFmpeg's ATRAC3 and ATRAC3plus decoders (libavcodec + libavutil,
# LGPL-2.1-or-later; no --enable-gpl, --enable-nonfree or --enable-version3) as ONE shared library
# for Android arm64-v8a, API 23, 16 KB pages. Emuvo's libmbatrac.so (sound of PSP previews) links to
# it dynamically (DT_NEEDED libmbffmpeg.so) and calls only FFmpeg's public API.
#
# This script is published with FFmpeg's source (README-LGPL.md): with MBFFMPEG_SRC pointing at a
# modified FFmpeg tree it builds the replacement library (LGPL-2.1 section 6(b)).
#
#   ANDROID_NDK_HOME   the NDK (Emuvo builds with r28+/r29; any NDK with API 23 platforms works)
#   MBFFMPEG_SRC       an FFmpeg tree to build as it is (your modified FFmpeg); default: the pinned
#                      commit below, fetched into $MBFFMPEG_WORK/ffmpeg
#   MBFFMPEG_WORK      work folder (default ./build/mbffmpeg)
#   MBFFMPEG_OUT       where libmbffmpeg.so goes (default $MBFFMPEG_WORK/out)
# Leaves the headers in $MBFFMPEG_WORK/prefix/include (to compile code against the library).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
API=23   # Emuvo's minSdk (Android 6)
FFMPEG_REPO=https://github.com/FFmpeg/FFmpeg.git
FFMPEG_COMMIT=db69d06eeeab4f46da15030a80d539efb4503ca8   # n7.1.1
WORK="${MBFFMPEG_WORK:-$PWD/build/mbffmpeg}"
OUT="${MBFFMPEG_OUT:-$WORK/out}"
mkdir -p "$WORK" "$OUT"
WORK="$(cd "$WORK" && pwd)"; OUT="$(cd "$OUT" && pwd)"
if [ -n "${MBFFMPEG_SRC:-}" ]; then
  SRC="$(cd "$MBFFMPEG_SRC" && pwd)"
  echo "mbffmpeg: building the FFmpeg tree $SRC as it is" >&2
else
  SRC="$WORK/ffmpeg"
  [ -d "$SRC/.git" ] || { git init -q "$SRC"; git -C "$SRC" remote add origin "$FFMPEG_REPO"; }
  git -C "$SRC" fetch -q --depth 1 origin "$FFMPEG_COMMIT"
  git -C "$SRC" checkout -q FETCH_HEAD
fi
BIN=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)
CC="$BIN/aarch64-linux-android$API-clang"
PREFIX="$WORK/prefix"
rm -rf "$PREFIX"
cd "$SRC"
# the same configuration as the earlier static build (identical decoder code): only the two ATRAC
# decoders, static archives with PIC that the link below turns into one shared library
./configure --disable-everything --enable-decoder=atrac3p,atrac3 --disable-programs --disable-doc \
  --disable-avformat --disable-avdevice --disable-swscale --disable-swresample --disable-avfilter \
  --disable-network --disable-autodetect --disable-debug --enable-static --disable-shared --enable-pic \
  --enable-small --prefix="$PREFIX" --enable-cross-compile --target-os=android --arch=aarch64 \
  --cc="$CC" --cxx="$BIN/aarch64-linux-android$API-clang++" \
  --ar="$BIN/llvm-ar" --ranlib="$BIN/llvm-ranlib" --strip="$BIN/llvm-strip" --nm="$BIN/llvm-nm" >&2
# licence guard: LGPL-2.1-or-later only (configure records it in config.h)
for c in GPL NONFREE VERSION3; do
  grep -q "^#define CONFIG_$c 0" config.h || { echo "mbffmpeg: CONFIG_$c is not 0 - refusing (LGPL-2.1 build only)" >&2; exit 1; }
done
make -j"$(nproc 2>/dev/null || sysctl -n hw.ncpu)" >&2
make install >&2
# one shared library from both archives: every object kept (--whole-archive, like FFmpeg's own
# shared build), FFmpeg's public API exported under the version node of mbffmpeg.map, everything
# else local; -Bsymbolic: the library's own calls stay inside it (no interposition by another FFmpeg)
"$CC" -shared -fPIC -o "$OUT/libmbffmpeg.so" -Wl,-soname,libmbffmpeg.so \
  -Wl,--whole-archive "$PREFIX/lib/libavcodec.a" "$PREFIX/lib/libavutil.a" -Wl,--no-whole-archive \
  -Wl,--version-script="$HERE/mbffmpeg.map" -Wl,-Bsymbolic -Wl,--no-undefined -Wl,--gc-sections \
  -Wl,-z,max-page-size=16384 -Wl,-z,noexecstack -lm
"$BIN/llvm-strip" --strip-unneeded "$OUT/libmbffmpeg.so"
ls -la "$OUT/libmbffmpeg.so" >&2

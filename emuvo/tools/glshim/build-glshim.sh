#!/usr/bin/env bash
# Builds libmbgl.so (arm64-v8a): the OpenGL state guard between OpenGL cores and LibretroDroid's
# picture (see mbgl.c). libretro.h (MIT) comes from libretro-common.
# Requires: ANDROID_NDK_HOME, git.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
WORK="${GLSHIM_WORK:-$ROOT/build/glshim}"
OUT="${GLSHIM_OUT:-$ROOT/build/glshim-out}"
NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
API=23   # the app's minSdk (Android 6), see tools/cores/build-cores.sh
LRC_COMMIT=52781c4a8b5aae19d858f4a2326c8f8308c70f54
mkdir -p "$WORK" "$OUT"
SRC="$WORK/libretro-common"
[ -d "$SRC/.git" ] || { git init -q "$SRC"; git -C "$SRC" remote add origin https://github.com/libretro/libretro-common; }
git -C "$SRC" fetch -q --depth 1 origin "$LRC_COMMIT"
git -C "$SRC" checkout -q FETCH_HEAD -- include/libretro.h
BIN=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)
# GLSHIM_ABI=armeabi-v7a: the 32-bit ARM build (pipeline.sh ABI32=1)
CC="$BIN/aarch64-linux-android$API-clang"; [ "${GLSHIM_ABI:-arm64-v8a}" = armeabi-v7a ] && CC="$BIN/armv7a-linux-androideabi$API-clang"
"$CC" -shared -fPIC -O2 -fvisibility=hidden -Wall -I"$SRC/include" \
  -o "$OUT/libmbgl.so" "$HERE/mbgl.c" -lGLESv3 -lEGL -llog -ldl -lm \
  -Wl,--gc-sections -Wl,-z,max-page-size=16384
"$BIN/llvm-strip" --strip-unneeded "$OUT/libmbgl.so"
ls -la "$OUT/libmbgl.so" >&2

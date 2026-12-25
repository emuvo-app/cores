#!/usr/bin/env bash
# Builds libmbps2.so (arm64-v8a): Emuvo's libretro frontend for the ARMSX2 PS2 core with Vulkan
# presentation and AAudio (see mbps2.cpp). libretro.h / libretro_vulkan.h (MIT) are the copies
# ARMSX2 keeps in 3rdparty/libretro.
# Requires: ANDROID_NDK_HOME.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="${PS2FRONT_OUT:-$HERE/../../build/ps2front-out}"
NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
API=28
mkdir -p "$OUT"
BIN=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)
# the same source three times: libmbps2.so (ARMSX2, PS2), libmbn64.so (Mupen64Plus-Next with
# GLideN64, N64; MB_N64=1) and libmbarcade.so (compact MAME, Arcade; MB_ARCADE=1: the N64 build's
# OpenGL ES path for a core that draws in software), see mbps2.cpp
# The PS2 build also has SoundTouch (soundtouch/, LGPL-2.1-or-later, the copy ARMSX2 keeps in
# 3rdparty/soundtouch, PCSX2's flags): the game's sound is time-stretched below full speed.
ST=( "$HERE"/soundtouch/source/{AAFilter,FIFOSampleBuffer,FIRFilter,InterpolateCubic,InterpolateLinear,InterpolateShannon,RateTransposer,SoundTouch,TDStretch,cpu_detect_x86}.cpp )
# PS2FRONT_ABI=armeabi-v7a (2026-12-16, 32-bit TV boxes): libmbn64.so only (N64 runs on 32-bit; ARMSX2 and the
# arcade do not)
CXX="$BIN/aarch64-linux-android$API-clang++"; VARIANTS="mbps2:0 mbn64:1 mbarcade:2 mbvita:3"
if [ "${PS2FRONT_ABI:-arm64-v8a}" = armeabi-v7a ]; then CXX="$BIN/armv7a-linux-androideabi$API-clang++"; VARIANTS="mbn64:1 mbarcade:2"; fi  # (2026-12-21) + the compact MAME's frontend
for v in $VARIANTS; do
  name=${v%%:*}; n64=${v##*:}
  extra=()
  if [ "$n64" = 0 ] || [ "$n64" = 3 ]; then
    extra=( -I"$HERE/soundtouch/include" -I"$HERE/soundtouch/source" -DSOUNDTOUCH_FLOAT_SAMPLES
      -DST_NO_EXCEPTION_HANDLING -DSOUNDTOUCH_USE_NEON "${ST[@]}" )
  fi
  "$CXX" -shared -fPIC -O2 -std=c++17 -fvisibility=hidden -Wall \
    -Wno-missing-field-initializers -DMB_N64=$((n64 == 1 || n64 == 2)) -DMB_ARCADE=$((n64 == 2)) -DMB_VITA=$((n64 == 3)) -I"$HERE" -o "$OUT/lib$name.so" "$HERE/mbps2.cpp" ${extra[@]+"${extra[@]}"} \
    -static-libstdc++ -lvulkan -lEGL -lGLESv3 -laaudio -landroid -llog -ldl \
    -Wl,--gc-sections -Wl,-z,max-page-size=16384 -Wl,--no-undefined
  "$BIN/llvm-strip" --strip-unneeded "$OUT/lib$name.so"
  ls -la "$OUT/lib$name.so" >&2
done

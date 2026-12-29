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
# PS2 on Turnip (mbps2.cpp MB_TURNIP): libadrenotools (adrenotools/, BSD-2-Clause) linked into libmbps2.so, its two
# hook libraries and the driver (turnip/, Mesa, MIT) as files of the module's assets ($OUT/ps2-turnip), which the
# game screen copies into the app's own storage (Emuvo's libraries stay inside the APK, a driver needs a path)
AD="$HERE/adrenotools"; ADSRC=()
if [ "${PS2FRONT_ABI:-arm64-v8a}" = arm64-v8a ]; then
  ADSRC=( -I"$AD/include" -I"$AD/lib/linkernsbypass" "$AD/src/driver.cpp" "$AD"/lib/linkernsbypass/{android_linker_ns,elf_soname_patcher}.cpp )
  T="$OUT/ps2-turnip"; rm -rf "$T"; mkdir -p "$T"
  Z="$HERE/turnip/turnip-axfl3-012-android.zip"
  echo "ae055b9936da6292eccdfe3d0b03e35f37ebe0b5916045637835d84d5358eee6  $Z" | shasum -a 256 -c - >&2
  unzip -oq "$Z" libvulkan_freedreno.so -d "$T"
  "$CXX" -shared -fPIC -O2 -std=c++17 -fvisibility=hidden -I"$AD/include" -I"$AD/lib/linkernsbypass" -o "$T/libhook_impl.so" \
    "$AD/src/hook/hook_impl.cpp" "$AD"/lib/linkernsbypass/{android_linker_ns,elf_soname_patcher}.cpp \
    -static-libstdc++ -landroid -llog -ldl -Wl,-soname,libhook_impl.so -Wl,-z,max-page-size=16384
  "${CXX%++}" -shared -fPIC -O2 -fvisibility=hidden -I"$AD/include" -o "$T/libmain_hook.so" "$AD/src/hook/main_hook.c" \
    -L"$T" -lhook_impl -Wl,-soname,libmain_hook.so -Wl,-z,global -Wl,-z,max-page-size=16384
  for f in "$T"/*.so; do "$BIN/llvm-strip" --strip-unneeded "$f"; done
  echo "turnip-axfl3-012 $(shasum -a 256 "$T"/*.so | shasum -a 256 | cut -c1-16)" > "$T/version"
  ls -la "$T" >&2
fi
for v in $VARIANTS; do
  name=${v%%:*}; n64=${v##*:}
  extra=()
  if [ "$n64" = 0 ] || [ "$n64" = 3 ]; then
    extra=( -I"$HERE/soundtouch/include" -I"$HERE/soundtouch/source" -DSOUNDTOUCH_FLOAT_SAMPLES
      -DST_NO_EXCEPTION_HANDLING -DSOUNDTOUCH_USE_NEON "${ST[@]}" )
  fi
  [ "$n64" != 0 ] || extra+=( "${ADSRC[@]}" )
  "$CXX" -shared -fPIC -O2 -std=c++17 -fvisibility=hidden -Wall \
    -Wno-missing-field-initializers -DMB_N64=$((n64 == 1 || n64 == 2)) -DMB_ARCADE=$((n64 == 2)) -DMB_VITA=$((n64 == 3)) -I"$HERE" -o "$OUT/lib$name.so" "$HERE/mbps2.cpp" ${extra[@]+"${extra[@]}"} \
    -static-libstdc++ -lvulkan -lEGL -lGLESv3 -laaudio -landroid -llog -ldl \
    -Wl,--gc-sections -Wl,-z,max-page-size=16384 -Wl,--no-undefined
  "$BIN/llvm-strip" --strip-unneeded "$OUT/lib$name.so"
  ls -la "$OUT/lib$name.so" >&2
done

#!/usr/bin/env bash
# Builds the libretro cores listed in cores.lock for Android arm64-v8a from pinned source commits
# and copies them to app/src/main/jniLibs/arm64-v8a/lib<name>_libretro_android.so
# Requires: ANDROID_NDK_HOME (NDK r26+), cmake, ninja, git.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="${CORES_WORK:-$ROOT/build/cores}"
OUT="${CORES_OUT:-$ROOT/build/cores-out}"
ABI=arm64-v8a
# the app's minSdk (Android 6): a core built for 24 needs libc symbols Android 6 does not have
# (mgba: "cannot locate symbol __write_chk", compat-emu job 1126-0130-compat1); engines that need a
# newer Android set their own (CORE_API=28: box64, ARMSX2)
API=23
NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
TOOLCHAIN="$NDK/build/cmake/android.toolchain.cmake"
ONLY="${1:-}"
mkdir -p "$WORK" "$OUT"

fetch() { # name repo commit
  local dir="$WORK/$1"
  if [ ! -d "$dir/.git" ]; then
    git init -q "$dir"
    git -C "$dir" remote add origin "$2"
  fi
  if [ "$(git -C "$dir" rev-parse HEAD 2>/dev/null || true)" != "$3" ]; then
    git -C "$dir" fetch -q --depth 1 origin "$3"
    git -C "$dir" checkout -q FETCH_HEAD
  fi
  # Dolphin's engine: Qt, the Windows FFmpeg binaries and WIL are never used on Android (large)
  if [ "$1" = dolphin_engine ]; then
    for m in Externals/Qt Externals/FFmpeg-bin Externals/wil; do git -C "$dir" config "submodule.$m.update" none; done
  fi
  # Flycast's engine: SDL, Syphon, Spout, discord-rpc, DreamPicoPort, googletest and breakpad are
  # never used by its Android build (desktop-only or switched off in build_flycast_engine)
  if [ "$1" = flycast_engine ]; then
    for m in core/deps/SDL core/deps/Syphon core/deps/Spout core/deps/discord-rpc \
      core/deps/DreamPicoPort-API core/deps/googletest core/deps/breakpad; do
      git -C "$dir" config "submodule.$m.update" none
    done
  fi
  # some repos have broken nested submodules (mupen64plus-next); fall back to first level only
  git -C "$dir" submodule update -q --init --recursive --depth 1 2>/dev/null \
    || git -C "$dir" submodule update -q --init --depth 1 || true
}

cmake_core() { # dir target-file extra-args...
  local src="$1"; shift; local built="$1"; shift
  cmake -S "$src" -B "$src/build-android" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-${CORE_API:-$API} \
    -DCMAKE_BUILD_TYPE=Release "$@" >&2
  # a failed build must not hand back the library of an earlier build (QA 2026-12-01: a failed
  # reconfigure of melonDS DS left the old .so, which was then reported as built)
  find "$src/build-android" -name "$built" -type f -delete 2>/dev/null
  cmake --build "$src/build-android" --parallel >&2 || return 1
  find "$src/build-android" -name "$built" -type f | head -1
}

ndk_core() { # jni-dir lib-name [extra ndk-build args]
  local jni="$1" lib="$2"; shift 2
  "$NDK/ndk-build" -C "$jni" APP_ABI=$ABI APP_PLATFORM=android-$API -j"$(nproc)" "$@" >&2
  find "$(dirname "$jni")" -path "*libs/$ABI/$lib" -type f | head -1
}

# Play!'s own Android engine for the PS2 module (MbPlayActivity, see docs/play-engine.md): libPlay.so
# built the way Play!'s build_android/build.gradle builds it (CMake target "Play", NEON, exceptions,
# RTTI, static libc++, full LTO as in its release build), plus the Java code (Source/ui_android/java),
# resources (build_android/src/main/res) and the asset GameConfig.xml of Play!'s Android app, all from
# the same pinned commit. Emuvo's patch (tools/cores/play/play-mb.patch) touches Java and
# resource names, and natively only adds the pad-1 motor state for the gamepad vibration
# (PH_Generic, MbPlayActivity.mbVibration) and pad 2 for the second phone with the screen
# (MbPlayActivity.mbPadButton / mbPadAxis). PLAY_LTO=off builds without LTO (faster, slower code).
build_play_engine() { # src
  local src="$1" mb="$ROOT/tools/cores/play"
  # start from upstream's files (the source dir is cached between runs)
  git -C "$src" reset -q --hard HEAD
  git -C "$src" clean -fdq -- build_android/src Source/ui_android
  git -C "$src" apply "$mb/play-mb.patch" || { echo "!! play_engine: play-mb.patch did not apply" >&2; return 1; }
  local cxx="-frtti"
  [ "${PLAY_LTO:-full}" = off ] || cxx="$cxx -flto=${PLAY_LTO:-full}"
  cmake -S "$src" -B "$src/build-jni" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
    -DANDROID_PLATFORM=android-21 -DCMAKE_BUILD_TYPE=Release -DANDROID_ARM_NEON=TRUE -DANDROID_TOOLCHAIN=clang \
    "-DANDROID_CPP_FEATURES=exceptions rtti" -DANDROID_STL=c++_static -DCMAKE_CXX_FLAGS="$cxx" \
    -DBUILD_PLAY=ON -DBUILD_LIBRETRO_CORE=OFF -DBUILD_TESTS=OFF -DBUILD_PSFPLAYER=OFF >&2
  cmake --build "$src/build-jni" --target Play --parallel >&2 \
    || { echo "!! play_engine: build failed (an older library must not be taken)" >&2; return 1; }
  local so; so=$(find "$src/build-jni" -name "libPlay.so" -type f | head -1)
  [ -n "$so" ] || { echo "!! play_engine: libPlay.so not built" >&2; return 1; }
  cp "$so" "$OUT/libPlay.so"
  # debug info goes, the symbol table stays (see build_one)
  "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-debug "$OUT/libPlay.so"
  ls -la "$OUT/libPlay.so" >&2
  # Java (patched), resources and assets of Play!'s Android app; place-cores.sh leaves out the
  # parts Emuvo does not use (game list, Play!'s own launcher screen)
  rm -rf "$OUT/play-android"; mkdir -p "$OUT/play-android/java" "$OUT/play-android/assets"
  cp -R "$src/Source/ui_android/java/." "$OUT/play-android/java/"
  cp -R "$src/build_android/src/main/res" "$OUT/play-android/res"
  cp "$src/GameConfig.xml" "$OUT/play-android/assets/"
}

# PPSSPP's own Android engine for the PSP module (MbPspActivity, see docs/psp-engine.md): the
# native part libppsspp_jni.so with Emuvo's bridge (tools/cores/ppsspp) and the Java code,
# resources and assets of PPSSPP's Android app, all from the same pinned commit as the core.
build_ppsspp_engine() { # src
  local src="$1" mb="$ROOT/tools/cores/ppsspp"
  local patch="$mb/ppsspp-mb.patch" files
  # start from upstream's version of the patched files (the source dir is cached between runs)
  files=$(sed -n 's|^+++ b/||p' "$patch")
  # shellcheck disable=SC2086
  git -C "$src" checkout -q -- $files
  git -C "$src" apply "$patch" || { echo "!! ppsspp: $patch did not apply" >&2; return 1; }
  cp "$mb/mb_bridge.cpp" "$mb/mb_bridge.h" "$src/android/jni/"
  cmake -S "$src" -B "$src/build-jni" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
    -DANDROID_PLATFORM=android-21 -DCMAKE_BUILD_TYPE=Release -DANDROID=true -DANDROID_TOOLCHAIN=clang \
    -DANDROID_CPP_FEATURES= -DANDROID_STL=c++_static -DCMAKE_CXX_FLAGS="-include cstdlib" >&2
  cmake --build "$src/build-jni" --target ppsspp_jni --parallel >&2 \
    || { echo "!! ppsspp: build failed (an older library must not be taken)" >&2; return 1; }
  local jni; jni=$(find "$src/build-jni" -name "libppsspp_jni.so" -type f | head -1)
  [ -n "$jni" ] || { echo "!! ppsspp: libppsspp_jni.so not built" >&2; return 1; }
  cp "$jni" "$OUT/libppsspp_jni.so"
  "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-debug "$OUT/libppsspp_jni.so"
  ls -la "$OUT/libppsspp_jni.so" >&2
  # Java (patched PpssppActivity included), resources and assets of PPSSPP's Android app
  rm -rf "$OUT/ppsspp-android"; mkdir -p "$OUT/ppsspp-android/java" "$OUT/ppsspp-android/res"
  cp -R "$src/android/src/org" "$OUT/ppsspp-android/java/"
  cp -R "$src/android/res/." "$OUT/ppsspp-android/res/"
  cp -R "$src/android/normal/res/." "$OUT/ppsspp-android/res/"
  cp -R "$src/assets" "$OUT/ppsspp-android/assets"
}

# Dolphin's own Android engine for the GameCube/Wii module (MbDolphinActivity, see
# docs/dolphin-engine.md): libdolphinmain.so (+ the libadrenotools hook libraries) built with CMake
# like Dolphin's Gradle build does, and Dolphin's Kotlin code, resources and Sys files, all from
# the pinned release with Emuvo's patch (tools/cores/dolphin/dolphin-mb.patch).
# DOLPHIN_NDK: another NDK for this build (Dolphin 2609 itself pins NDK 30.0.15729638).
build_dolphin_engine() { # src
  local src="$1" mb="$ROOT/tools/cores/dolphin"
  local dndk="${DOLPHIN_NDK:-$NDK}"
  local out="$OUT/dolphin-android"
  # start from upstream's files (the source dir is cached between runs; the patch renames files)
  git -C "$src" reset -q --hard HEAD
  git -C "$src" clean -fdq -- Source   # (2026-12-29) all of Source: the patch adds files outside Source/Android too
  git -C "$src" apply "$mb/dolphin-mb.patch" || { echo "!! dolphin_engine: dolphin-mb.patch did not apply" >&2; return 1; }
  cmake -S "$src" -B "$src/build-android" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$dndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=$ABI \
    -DANDROID_PLATFORM=android-24 -DCMAKE_BUILD_TYPE=Release -DANDROID_STL=c++_static \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DENABLE_TESTS=OFF -DENABLE_ANALYTICS=OFF \
    -DENCODE_FRAMEDUMPS=OFF -DENABLE_LTO=ON >&2
  cmake --build "$src/build-android" --target main --parallel >&2 \
    || { echo "!! dolphin_engine: build failed (an older library must not be taken)" >&2; return 1; }
  # custom GPU driver hooks (Dolphin's Graphics > GPU driver); optional
  cmake --build "$src/build-android" --target hook_impl main_hook gsl_alloc_hook file_redirect_hook --parallel >&2 \
    || echo "dolphin_engine: GPU driver hook libraries not built (custom drivers unavailable)" >&2
  rm -rf "$out"; mkdir -p "$out/jni" "$out/assets"
  local so
  so=$(find "$src/build-android" -name "libdolphinmain.so" -type f | head -1)
  [ -n "$so" ] || { echo "!! dolphin_engine: libdolphinmain.so not built" >&2; return 1; }
  cp "$so" "$out/jni/"
  for h in hook_impl main_hook gsl_alloc_hook file_redirect_hook; do
    so=$(find "$src/build-android" -name "lib$h.so" -type f | head -1)
    [ -n "$so" ] && cp "$so" "$out/jni/"
  done
  # debug info goes, the symbol table stays (see build_one)
  "$dndk"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-debug "$out"/jni/*.so
  ls -la "$out/jni" >&2
  # Dolphin's Kotlin code (patched), resources and Sys (Data/Sys without Themes, as Dolphin's
  # Source/Android/jni/CMakeLists.txt copies it into the app's assets)
  cp -R "$src/Source/Android/app/src/main/java" "$out/java"
  cp -R "$src/Source/Android/app/src/main/res" "$out/res"
  cp -R "$src/Data/Sys" "$out/assets/Sys"
  rm -rf "$out/assets/Sys/Themes"
  cp "$src/COPYING" "$out/COPYING" 2>/dev/null || cp "$src/license.txt" "$out/COPYING" 2>/dev/null || true
  git -C "$src" rev-parse HEAD > "$out/COMMIT"
}

# Flycast's own Android engine for the Dreamcast module (MbFlycastActivity, see
# docs/flycast-engine.md): libflycast.so built with CMake the way Flycast's Gradle build does
# (shell/android-studio/flycast/build.gradle.kts: the top CMakeLists.txt with ANDROID, arm64-v8a,
# ARM mode, no OpenMP, weak API definitions, static libc++), plus the Java code and the string
# resources of Flycast's Android app, all from the same pinned commit as the libretro core, with
# Emuvo's patch (tools/cores/flycast/flycast-mb.patch: embedding in Emuvo's process and the
# MbBridge natives for save states). Breakpad (crash upload) and Lua are left out.
build_flycast_engine() { # src
  local src="$1" mb="$ROOT/tools/cores/flycast"
  local app="$src/shell/android-studio/flycast/src/main" out="$OUT/flycast-android"
  # start from upstream's files (the source dir is cached between runs; version.h is generated)
  git -C "$src" reset -q --hard HEAD
  git -C "$src" clean -fdq -- shell/android-studio core/version.h
  git -C "$src" apply "$mb/flycast-mb.patch" || { echo "!! flycast_engine: flycast-mb.patch did not apply" >&2; return 1; }
  # Flycast's own screens off inside Emuvo (errors and notices go to Emuvo's game screen)
  git -C "$src" apply "$mb/flycast-mb-ui.patch" || { echo "!! flycast_engine: flycast-mb-ui.patch did not apply" >&2; return 1; }
  # Flycast's CMakeLists sets ZLIB_LIBRARY to "-lz" when CMake runs on a Mac (its Xcode setting,
  # evaluated before project()), which ninja then wants as a file: give it the NDK's libz.so
  local ndkroot libz
  ndkroot=$(cd "$(dirname "$TOOLCHAIN")/../.." && pwd)
  local triple=aarch64-linux-android; [ "$ABI" = armeabi-v7a ] && triple=arm-linux-androideabi   # (32-bit: its own libz)
  libz=$(ls "$ndkroot"/toolchains/llvm/prebuilt/*/sysroot/usr/lib/$triple/21/libz.so 2>/dev/null | head -1)
  cmake -S "$src" -B "$src/build-mb" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
    ${libz:+-DZLIB_LIBRARY="$libz"} -DCMAKE_OSX_ARCHITECTURES= \
    -DANDROID_PLATFORM=android-21 -DCMAKE_BUILD_TYPE=Release -DANDROID_STL=c++_static \
    -DANDROID_ARM_MODE=arm -DANDROID_WEAK_API_DEFS=ON -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DUSE_OPENMP=OFF -DUSE_BREAKPAD=OFF -DUSE_LUA=OFF -DSENTRY_UPLOAD_URL= \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 >&2
  cmake --build "$src/build-mb" --target flycast --parallel >&2 \
    || { echo "!! flycast_engine: build failed (an older library must not be taken)" >&2; return 1; }
  # custom GPU driver hooks of libadrenotools (Flycast's Video > custom driver); optional
  cmake --build "$src/build-mb" --target hook_impl main_hook file_redirect_hook gsl_alloc_hook --parallel >&2 \
    || echo "flycast_engine: GPU driver hook libraries not built (custom drivers unavailable)" >&2
  rm -rf "$out"; mkdir -p "$out/jni"
  local so
  so=$(find "$src/build-mb" -name "libflycast.so" -type f | head -1)
  [ -n "$so" ] || { echo "!! flycast_engine: libflycast.so not built" >&2; return 1; }
  cp "$so" "$out/jni/"
  for h in hook_impl main_hook file_redirect_hook gsl_alloc_hook; do
    so=$(find "$src/build-mb" -name "lib$h.so" -type f | head -1)
    [ -n "$so" ] && cp "$so" "$out/jni/"
  done
  # debug info goes, the symbol table stays (see build_one)
  "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-debug "$out"/jni/*.so
  ls -la "$out/jni" >&2
  # the JNI functions Emuvo's MbBridge declares are really in the library
  local nm bad=0 m
  nm=$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-nm | head -1)
  "$nm" -D --defined-only "$out/jni/libflycast.so" > "$src/build-mb/mb-dynsym.txt"
  for m in $(sed -n 's/^[[:space:]]*public static native [^ ]* \([A-Za-z0-9_]*\)(.*/\1/p' \
      "$ROOT/core_dc/src/mb/java/com/flycast/emulator/MbBridge.java"); do
    grep -q " Java_com_flycast_emulator_MbBridge_${m}\$" "$src/build-mb/mb-dynsym.txt" \
      || { echo "!! flycast_engine: libflycast.so has no JNI function for MbBridge.$m" >&2; bad=1; }
  done
  [ "$bad" = 0 ] || return 1
  # Flycast's Java code (patched; com.flycast.emulator.* and the Game SDK's com.google.androidgamesdk.*)
  # and its resources without the launcher icons, banner and file provider / network files of its
  # own app (place-cores.sh); its app_name stays out (Emuvo's base has one)
  cp -R "$app/java" "$out/java"
  mkdir -p "$out/res"
  (cd "$app/res" && for d in values* drawable mipmap; do [ -d "$d" ] && cp -R "$d" "$out/res/"; done)
  rm -f "$out/res/values/donottranslate.xml"
  cp "$src/LICENSE" "$out/LICENSE" 2>/dev/null || true
  git -C "$src" rev-parse HEAD > "$out/COMMIT"
}

# package C+D: a compact MAME (libretro OSD) with only the drivers in tools/cores/mame/drivers.txt
# (SOURCES=, GENie picks the devices they use). Afterwards the licence of every compiled source
# file is listed (tools/cores/mame/audit.py) next to the library.
build_mame_compact() { # src
  local src="$1" list
  list=$(grep -v '^#' "$ROOT/tools/cores/mame/drivers.txt" | awk 'NF{print $1}' | paste -sd, -)
  # MAME's own makefile with the android-arm64 goal named (what Makefile.libretro passes, but on a
  # Mac host its clang detection would ask for a goal "android-arm64_arm64_clang" that does not exist)
  ANDROID_NDK_HOME="$NDK" make -C "$src" -f makefile REGENIE=1 NOWERROR=1 OSD=retro NO_USE_MIDI=1 \
    NO_USE_PORTAUDIO=1 PYTHON_EXECUTABLE=python3 CONFIG=libretro TARGETOS=android-arm64 gcc=android-arm64 \
    PLATFORM=arm64 TARGET=mame SUBTARGET=emuvo SOURCES="$list" -j"$(nproc)" android-arm64 >&2 || return 1
  python3 "$ROOT/tools/cores/mame/audit.py" "$src" > "$OUT/mame-compact-licences.txt" 2>&1 || true
}

# MSX / MSX2 (package C+D completion, 2026-12-07): the libretro core of openMSX (WizzardSK's
# openmsx-libretro, branch libretro) built with openMSX's own make for Android arm64: first its static
# 3rd-party libraries (SDL3 without video/audio, Tcl, FreeType, GLEW, libpng, zlib), then the core.
# Its machines, scripts and the C-BIOS ROMs are packed into the core (written to <system>/openmsx/share
# at its first start). The tarballs openMSX checks by SHA-256 are taken from
# $CI/cache/openmsx-dl when they are there (copies of the same files from the projects' GitHub releases),
# else openMSX downloads them itself. API 23 (the app's minSdk) instead of upstream's 24.
build_openmsx() { # src
  local src="$1" bin cpu=aarch64 dl
  bin=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)
  git -C "$src" checkout -q -- .
  # every build from a clean derived/ (a failed earlier attempt leaves configured trees behind)
  rm -rf "$src/derived"
  sed -i.bak 's/-DANDROID_PLATFORM=24/-DANDROID_PLATFORM='$API'/' "$src/build/3rdparty.mk" && rm -f "$src/build/3rdparty.mk.bak"
  # (the one bionic call declared from API 24 only: getifaddrs, looked up at run time - tools/cores/openmsx/api23.py)
  python3 "$ROOT/tools/cores/openmsx/api23.py" "$src" >&2 || return 1
  dl="$src/derived/3rdparty/download"
  mkdir -p "$dl"
  if [ -d "${OPENMSX_DL:-$WORK/../openmsx-dl}" ]; then cp -n "${OPENMSX_DL:-$WORK/../openmsx-dl}"/* "$dl/" 2>/dev/null || true; fi
  # (CHOST: zlib's configure otherwise sees the Mac host and builds its archive with macOS libtool;
  # tcl_cv_sys_version: Tcl's configure takes its system from uname even when cross-compiling, and
  # built the Mac's clock code, mach/mach_time.h)
  local env=(PATH="$bin:$PATH" CC="aarch64-linux-android$API-clang" CXX="aarch64-linux-android$API-clang++"
    AR="$bin/llvm-ar" RANLIB="$bin/llvm-ranlib" STRIP="$bin/llvm-strip" LIBRETRO=true CHOST=aarch64-linux-android
    tcl_cv_sys_version=Linux-5.10
    # (openMSX's platform-android.mk adds -I$(PWD)/build/android-libretro, its GL header shim: make -C does
    # not change the environment's PWD, so it is given)
    PWD="$src")
  # (Tcl's configure also asks `uname -s` directly for its Darwin-only settings - TCL_WIDE_CLICKS, which
  # has no Linux/Android code: a uname that answers like the target, for the 3rd-party step only)
  local fu="$WORK/../openmsx-uname"; mkdir -p "$fu"
  # (only inside Tcl's build folder: pkg-config / glib are host tools built for the Mac and need its real uname)
  printf '#!/bin/sh\ncase "$PWD" in */tcl8*) case "$1" in -s) echo Linux; exit ;; -r) echo 5.10; exit ;; esac ;; esac\nexec /usr/bin/uname "$@"\n' > "$fu/uname"
  chmod +x "$fu/uname"
  env "${env[@]}" PATH="$fu:$bin:$PATH" make -C "$src" 3rdparty OPENMSX_TARGET_CPU=$cpu OPENMSX_TARGET_OS=android OPENMSX_FLAVOUR=opt \
    PYTHON=python3 -j"$(nproc)" >&2 || { echo "!! openmsx: 3rd-party libraries failed" >&2; return 1; }
  rm -f "$src"/derived/$cpu-android-opt-3rd/lib/openmsx_libretro*.so
  env "${env[@]}" make -C "$src" OPENMSX_TARGET_CPU=$cpu OPENMSX_TARGET_OS=android OPENMSX_FLAVOUR=opt \
    OPENMSX_STRIP=false 3RDPARTY_FLAG=true PYTHON=python3 -j"$(nproc)" >&2 || { echo "!! openmsx: core failed" >&2; return 1; }
}

# Apple II (package C+D completion): AppleWin's libretro core (audetto/AppleWin, GPL-2.0-or-later) with
# none of the firmware images it builds in (tools/cores/applewin/user-firmware.py: Apple's and other
# makers' ROMs are read from the player's files in <system>/applewin); networking (libslirp / pcap) off.
# check-no-firmware.py then looks for every removed image in the built library.
build_applewin() { # src
  local src="$1" so
  git -C "$src" checkout -q -- .
  python3 "$ROOT/tools/cores/applewin/user-firmware.py" "$src" >&2 || { echo "!! applewin: firmware patch did not apply" >&2; return 1; }
  so=$(cmake_core "$src" "applewin_libretro.so" -DBUILD_LIBRETRO=ON -DENABLE_NETWORKING=OFF -DANDROID_STL=c++_static) || return 1
  python3 "$ROOT/tools/cores/applewin/check-no-firmware.py" "$src" "$so" >&2 || { echo "!! applewin: firmware still in the library" >&2; return 1; }
  echo "$so"
}

build_one() {
  local name="$1" repo="$2" commit="$3" so=""
  [ -n "$ONLY" ] && [ "$ONLY" != "$name" ] && return 0
  echo "== $name @ $commit" >&2
  fetch "$name" "$repo" "$commit"
  local src="$WORK/$name"
  case "$name" in
    mgba)
      so=$(cmake_core "$src" "mgba_libretro*.so" -DBUILD_LIBRETRO=ON -DBUILD_QT=OFF -DBUILD_SDL=OFF \
        -DBUILD_SHARED=OFF -DBUILD_STATIC=OFF -DSKIP_LIBRARY=ON -DUSE_DEBUGGERS=OFF -DUSE_EDITLINE=OFF \
        -DUSE_FFMPEG=OFF -DUSE_ZLIB=OFF -DUSE_MINIZIP=OFF -DUSE_LIBZIP=OFF -DUSE_PNG=OFF -DUSE_SQLITE3=OFF \
        -DUSE_ELF=OFF -DUSE_LZMA=OFF -DUSE_EPOXY=OFF -DUSE_LUA=OFF -DUSE_JSON_C=OFF -DUSE_GDB_STUB=OFF \
        -DENABLE_SCRIPTING=OFF -DBUILD_GL=OFF -DBUILD_GLES2=OFF -DBUILD_GLES3=OFF -DUSE_DISCORD_RPC=OFF) ;;
    clownmdemu)
      # Emuvo patch: the colour table rebuilt after a state is loaded (a resume point loaded
      # into a freshly started core drew in the colours of the game's start: black screen)
      git -C "$src" checkout -q -- .   # the cached checkout may hold earlier edits: upstream first
      python3 "$ROOT/tools/cores/clownmdemu/resume-palette.py" "$src" >&2 || { echo "!! clownmdemu: patch did not apply" >&2; return 1; }
      # Emuvo patch (2026-12-13): a Team Player in each port, up to 8 players
      python3 "$ROOT/tools/cores/clownmdemu/team-player-8.py" "$src" >&2 || { echo "!! clownmdemu: team player patch did not apply" >&2; return 1; }
      # 32-bit ARM (CORES_ABI=armeabi-v7a): bionic has no ftello / fseeko below API 24 with 64-bit file offsets;
      # libchdr's CHD reading uses the plain ones there (a Sega CD image over 2 GB does not exist)
      if [ "$ABI" = armeabi-v7a ]; then
        # (2026-12-16 evening, owner's MiTV: the lp64 patch — 64-bit `long` types in the 32-bit build, so the
        #  phone's states load — crashed on real 32-bit ARM in FM_Operator_Process at the game's start; qemu-user
        #  did not show it. Not applied: the 32-bit build keeps its own state layout, a phone's state is skipped)
        so=$(cmake_core "$src" "*clownmdemu_libretro*.so" "-DCMAKE_C_FLAGS=-Dftello=ftell -Dfseeko=fseek")
      else
        so=$(cmake_core "$src" "*clownmdemu_libretro*.so")
      fi ;;
    pcsx_rearmed)
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    gpsp)
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    fceumm)
      # NES / Famicom / Dendy (package A): FCEUmm's own jni/Android.mk, one ABI, API 23
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    gearsystem)
      # Master System / Game Gear / SG-1000 (package A): Gearsystem's platforms/libretro/jni
      so=$(ndk_core "$src/platforms/libretro/jni" "libretro.so") ;;
    # package B (2026-12-06): each core's own NDK build (jni/Android.mk), one ABI, API 23
    beetle_wswan|beetle_ngp|beetle_vb|pokemini|prosystem|atari800|handy|freeintv|freechaf|o2em|uzem|beetle_pcfx)
      if [ "$name" = uzem ]; then
        git -C "$src" checkout -q -- .   # the cached checkout may hold earlier edits: upstream first
        python3 "$ROOT/tools/cores/uzem/audio-batch.py" "$src" >&2 || { echo "!! uzem: audio-batch did not apply" >&2; return 1; }
      fi
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    blastem)
      # Sega 32X + Pico (home consoles stage): the core's own Makefile.libretro, plain make with the NDK clang
      # (generated 68K/Z80/SH-2 cores from the .cpu files with python3: no JIT on Android)
      git -C "$src" clean -fdxq 2>/dev/null || true
      make -C "$src" -f Makefile.libretro platform=android-arm64 ANDROID_API=$API ANDROID_NDK_LLVM="$(echo "$NDK"/toolchains/llvm/prebuilt/*)" -j"$(nproc)" core >&2 || { echo "!! blastem: make failed" >&2; return 1; }
      so="$src/blastem_libretro_android.so" ;;
    geargrafx|gearcoleco)
      so=$(ndk_core "$src/platforms/libretro/jni" "libretro.so") ;;
    stella)
      so=$(ndk_core "$src/src/os/libretro/jni" "libretro.so") ;;
    geolith)
      # (package C+D, 2026-12-07: geolith .. mame_compact)
      so=$(ndk_core "$src/libretro/jni" "libretro.so") ;;
    neocd|puae|vecx)
      if [ "$name" = vecx ]; then
        git -C "$src" checkout -q -- .   # the cached checkout may hold earlier edits: upstream first
        python3 "$ROOT/tools/cores/vecx/no-bios.py" "$src" >&2 || { echo "!! vecx: no-bios did not apply" >&2; return 1; }
      fi
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    virtualjaguar)
      git -C "$src" checkout -q -- .
      python3 "$ROOT/tools/cores/virtualjaguar/no-bios.py" "$src" >&2 || { echo "!! virtualjaguar: no-bios did not apply" >&2; return 1; }
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    yabause)
      so=$(ndk_core "$src/yabause/src/libretro/jni" "libretro.so") ;;
    fuse)
      git -C "$src" checkout -q -- .
      python3 "$ROOT/tools/cores/fuse/free-roms.py" "$src" >&2 || { echo "!! fuse: free-roms did not apply" >&2; return 1; }
      so=$(ndk_core "$src/build/jni" "libretro.so") ;;
    vice_x64sc|vice_x128|vice_xvic|vice_xplus4)
      # (Dev 2026-12-20) the C128, VIC-20 and Plus/4 cores are the same VICE source built as x128 / xvic / xplus4
      git -C "$src" checkout -q -- .
      python3 "$ROOT/tools/cores/vice/free-roms.py" "$src" "$ROOT/tools/cores/vice/openroms" >&2 || { echo "!! vice: free-roms did not apply" >&2; return 1; }
      so=$(ndk_core "$src/jni" "libretro.so" EMUTYPE=${name#vice_}) ;;
    crocods)
      git -C "$src" checkout -q -- .
      python3 "$ROOT/tools/cores/crocods/no-rom.py" "$src" >&2 || { echo "!! crocods: no-rom did not apply" >&2; return 1; }
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    fake08)
      so=$(ndk_core "$src/platform/libretro/jni" "libfake08.so") ;;
    scummvm)
      # the libretro backend's own Android build with the LITE engine set (lite_engines.list); its
      # makefiles fetch libretro-deps / libretro-common at the commits they pin
      git -C "$src" checkout -q -- .
      python3 "$ROOT/tools/cores/scummvm/mac-make.py" "$src" >&2 || { echo "!! scummvm: make patch did not apply" >&2; return 1; }
      # package C+D completion (owner CD-4): every engine ScummVM builds by default (LITE=0, no
      # work-in-progress engines), not the LITE set
      # (APP_SHORT_COMMANDS: the full engine set links more objects than a Mac command line takes)
      so=$(ndk_core "$src/backends/platform/libretro/jni" "libretro.so" LITE=0 DEBUG_ALLOW_DIRTY_SUBMODULES=1 APP_SHORT_COMMANDS=true) ;;
    openmsx)
      build_openmsx "$src" || return 1
      so=$(find "$src/derived/aarch64-android-opt-3rd/lib" -name "openmsx_libretro*.so" | head -1) ;;
    applewin)
      so=$(build_applewin "$src" | tail -1) ;;
    vemulator)
      # (Dev 2026-12-20) Dreamcast VMU: its own jni/Android.mk
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    arduous)
      # (Dev 2026-12-20) Arduboy: its own CMake build (target arduous_libretro, "_android.so" suffix on Android)
      git -C "$src" checkout -q -- .   # upstream first (the cached checkout may hold the earlier patch)
      python3 "$ROOT/tools/cores/arduous/bad-hex.py" "$src" >&2 || { echo "!! arduous: patch did not apply" >&2; return 1; }
      so=$(cmake_core "$src" "arduous_libretro*.so") ;;
    cemu)
      git -C "$src" checkout -q -- vcpkg.json dependencies/vcpkg_overlay_ports_mac src/Cafe/CMakeLists.txt   # upstream first (an earlier patch may be in the cache)
      python3 "$ROOT/tools/cores/cemu/android-mac.py" "$src" >&2 || { echo "!! cemu: patch did not apply" >&2; return 1; }
      # (Dev 2026-12-20) Wii U: the Android port's native library as its gradle build makes it (src/android/app:
      # CMake with its own vcpkg submodule, Vulkan only, no SDL / wxWidgets / OpenGL), but with static libc++ (one
      # library to place). Its vcpkg bootstraps itself; built packages go to the shared binary cache.
      local ht="$WORK/../host-tools"; mkdir -p "$ht" "$WORK/../vcpkg-bincache"
      printf '#!/bin/sh\ncase "$1" in --version) echo 0.29.2 ;; --exists|--atleast-pkgconfig-version) exit 1 ;; esac\nexit 0\n' > "$ht/pkg-config"
      chmod +x "$ht/pkg-config"
      # (w507) vcpkg's libbacktrace port (boost-stacktrace) runs autoreconf: GNU autoconf / automake / libtool built
      # once into host-autotools with GNU m4 (the Mac has perl and make, but no Homebrew, and its m4 is too old)
      local at="$WORK/../host-autotools"
      if [ ! -x "$at/bin/autoreconf" ] || [ ! -x "$at/bin/libtoolize" ] || [ ! -x "$at/bin/automake" ] || [ ! -x "$at/bin/m4" ]; then
        local atb="$WORK/../host-autotools-src"; rm -rf "$atb"; mkdir -p "$atb"
        for p in m4-1.4.19 autoconf-2.72 automake-1.17 libtool-2.5.4; do
          curl -fsSL "https://ftp.gnu.org/gnu/${p%-*}/$p.tar.gz" -o "$atb/$p.tar.gz" >&2 || { echo "!! cemu: download $p" >&2; return 1; }
          tar xzf "$atb/$p.tar.gz" -C "$atb" && (cd "$atb/$p" && PATH="$at/bin:$PATH" ./configure --prefix="$at" >&2 && make -j4 >&2 && make install >&2) \
            || { echo "!! cemu: build $p" >&2; return 1; }
        done
        rm -rf "$atb"
      fi
      ht="$at/bin:$ht"
      PATH="$ht:$PATH" ANDROID_NDK_HOME="$NDK" VCPKG_DEFAULT_BINARY_CACHE="$WORK/../vcpkg-bincache" VCPKG_MAX_CONCURRENCY=4 \
        cmake -S "$src" -B "$src/build-android" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
        -DANDROID_PLATFORM=android-30 -DANDROID_NDK="$NDK" -DCMAKE_BUILD_TYPE=Release -DANDROID_STL=c++_static \
        -DENABLE_VCPKG=ON -DVCPKG_TARGET_ANDROID=ON -DENABLE_SDL=OFF -DENABLE_WXWIDGETS=OFF -DENABLE_OPENGL=OFF \
        -DENABLE_BLUEZ=OFF -DBUNDLE_SPEEX=ON -DENABLE_DISCORD_RPC=OFF -DENABLE_NSYSHID_LIBUSB=OFF -DENABLE_WAYLAND=OFF \
        -DENABLE_HIDAPI=OFF -DCMAKE_DISABLE_FIND_PACKAGE_ZArchive=ON -DCMAKE_FIND_USE_PACKAGE_REGISTRY=OFF >&2 || return 1
      find "$src/build-android" -name "libCemuAndroid.so" -type f -delete 2>/dev/null
      PATH="$ht:$PATH" cmake --build "$src/build-android" --target CemuAndroid --parallel >&2 || return 1
      so=$(find "$src/build-android" -name "libCemuAndroid.so" -type f | head -1) ;;
    easyrpg)
      # (Dev 2026-12-20, PC engines) RPG Maker 2000 / 2003: EasyRPG Player (GPL-3.0) as its libretro core, liblcf
      # (MIT, pinned) built along with it, libpng / zlib / fmt / pixman / expat from vcpkg (arm64-android). Optional
      # libraries off: FreeType / HarfBuzz (the built-in bitmap fonts), lhasa, MP3 / Ogg / Opus / sndfile / WildMIDI /
      # FluidSynth / XMP (WAV and MIDI play through its own dr_wav and FmMidi); no tests.
      local vc="$WORK/../vcpkg"
      if [ ! -x "$vc/vcpkg" ]; then
        [ -d "$vc/.git" ] || git clone -q https://github.com/microsoft/vcpkg.git "$vc" >&2 || return 1
        "$vc/bootstrap-vcpkg.sh" -disableMetrics >&2 || return 1
      fi
      mkdir -p "$WORK/../vcpkg-bincache"
      local ht="$WORK/../host-tools"; mkdir -p "$ht"
      printf '#!/bin/sh\ncase "$1" in --version) echo 0.29.2 ;; --exists|--atleast-pkgconfig-version) exit 1 ;; esac\nexit 0\n' > "$ht/pkg-config"
      chmod +x "$ht/pkg-config"
      local lcf="$src/lib/liblcf" lcfc=98460e4ff509fd0cc29cc2e60d6c6fd92cbb4c77
      if [ "$(git -C "$lcf" rev-parse HEAD 2>/dev/null)" != "$lcfc" ]; then
        rm -rf "$lcf"; git init -q "$lcf" && git -C "$lcf" fetch -q --depth 1 https://github.com/EasyRPG/liblcf "$lcfc" >&2 \
          && git -C "$lcf" checkout -q FETCH_HEAD >&2 || return 1
      fi
      # (w530) vcpkg's pixman builds with meson, which needs Python 3.10+ (the Mac has 3.9): a standalone CPython 3.12
      # (astral-sh/python-build-standalone 20261215, a build tool only: nothing of it goes into the app)
      local py="$WORK/../py312" pya; pya=$(uname -m); [ "$pya" = arm64 ] && pya=aarch64
      if [ ! -x "$py/bin/python3" ]; then
        rm -rf "$py"; mkdir -p "$py"
        curl -fsSL "https://github.com/astral-sh/python-build-standalone/releases/download/20261215/cpython-3.12.16%2B20261215-$pya-apple-darwin-install_only.tar.gz" \
          | tar xzf - -C "$py" --strip-components 1 >&2 || { echo "!! easyrpg: Python 3.12 download failed" >&2; return 1; }
      fi
      PATH="$py/bin:$ht:$PATH" ANDROID_NDK_HOME="$NDK" VCPKG_DEFAULT_BINARY_CACHE="$WORK/../vcpkg-bincache" \
        "$vc/vcpkg" install --triplet arm64-android --x-install-root="$src/vcpkg_installed" zlib libpng fmt pixman expat inih >&2 || return 1
      PATH="$py/bin:$ht:$PATH" ANDROID_NDK_HOME="$NDK" cmake -S "$src" -B "$src/build-android" -G Ninja \
        -DCMAKE_TOOLCHAIN_FILE="$vc/scripts/buildsystems/vcpkg.cmake" -DVCPKG_CHAINLOAD_TOOLCHAIN_FILE="$TOOLCHAIN" \
        -DVCPKG_TARGET_TRIPLET=arm64-android -DVCPKG_INSTALLED_DIR="$src/vcpkg_installed" -DVCPKG_MANIFEST_MODE=OFF \
        -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
        -DPLAYER_TARGET_PLATFORM=libretro -DBUILD_SHARED_LIBS=ON -DPLAYER_BUILD_LIBLCF=ON -DLIBLCF_WITH_ICU=OFF \
        -DLIBLCF_ENABLE_TOOLS=OFF -DLIBLCF_ENABLE_TESTS=OFF -DPLAYER_ENABLE_TESTS=OFF -DPLAYER_WITH_FREETYPE=OFF \
        -DPLAYER_WITH_HARFBUZZ=OFF -DPLAYER_WITH_LHASA=OFF -DPLAYER_WITH_MPG123=OFF -DPLAYER_WITH_LIBSNDFILE=OFF \
        -DPLAYER_WITH_OGGVORBIS=OFF -DPLAYER_WITH_OPUS=OFF -DPLAYER_WITH_WILDMIDI=OFF -DPLAYER_WITH_FLUIDSYNTH=OFF \
        -DPLAYER_WITH_FLUIDLITE=OFF -DPLAYER_WITH_XMP=OFF -DPLAYER_WITH_SPEEXDSP=OFF -DPLAYER_WITH_SAMPLERATE=OFF \
        -DPLAYER_WITH_NLOHMANN_JSON=OFF -DCMAKE_CXX_SCAN_FOR_MODULES=OFF >&2 || return 1
      find "$src/build-android" -name "easyrpg_libretro*.so" -type f -delete 2>/dev/null
      cmake --build "$src/build-android" --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name "easyrpg_libretro*.so" -type f | head -1) ;;
    onscripter)
      # (Dev 2026-12-20, PC engines) NScripter games: ONScripter's libretro core (GPL-3.0+). Its dependencies' SOURCES
      # come as the author's tarball (update-deps.sh: libretro-onscripter-deps-20240118, release v0.2) + deps.overlay
      if [ ! -f "$src/deps/bzip2/blocksort.c" ]; then
        local dz="$WORK/../onscripter-deps-20240118.tar.xz"
        [ -f "$dz" ] || curl -fsSL -o "$dz" https://github.com/iyzsong/onscripter-libretro/releases/download/v0.2/libretro-onscripter-deps-20240118.tar.xz >&2 || return 1
        shasum -a 256 "$dz" >&2
        rm -rf "$src/deps"; mkdir -p "$src/deps"; tar -C "$src/deps" -xf "$dz" >&2 || return 1
        chmod -R u+w "$src/deps"; cp -R "$src/deps.overlay/." "$src/deps/"
        perl -pi -e 's#vf, char \*initial#vf, const char *initial#' "$src/deps/sdl-mixer/dynamic_ogg.h"
        perl -pi -e 's#^\treturn;#\treturn 0;#' "$src/deps/sdl-mixer/music_mad.c"
      fi
      # (w735) SDL 1.2's SDL_ResetMouse tests SDL_BUTTON(0) = 1 << -1 (undefined): clang drops the whole body, the
      # function falls through into SDL_PrivateMouseButton. On 32-bit ARM its stray "push {r7, lr}" leaves sp 8 bytes off
      # in SDL_SetVideoMode (garbage mode size, SIGSEGV at 0x1e0 after the first frame); arm64 survives by luck.
      # Buttons are numbered from 1 (the fix of later SDL 1.2). Outside the tarball step: cached sources get it too.
      perl -pi -e 's#for \( i = 0; i < sizeof\(SDL_ButtonState\)\*8; \+\+i \)#for ( i = 1; i <= sizeof(SDL_ButtonState)*8; ++i )#' "$src/deps/sdl/src/events/SDL_mouse.c"
      grep -q 'i = 1; i <= sizeof(SDL_ButtonState)' "$src/deps/sdl/src/events/SDL_mouse.c" || { echo "onscripter: SDL_ResetMouse patch did not apply" >&2; return 1; }
      # (w536) the Mac's file system ignores case: libmad's VERSION file is found for C++'s <version> header
      for f in "$src"/deps/*/VERSION "$src"/deps/*/version; do [ -f "$f" ] && mv "$f" "$f.txt"; done
      # (w534) deps/libretro-common is a git submodule: back after the tarball replaced deps/
      [ -f "$src/deps/libretro-common/compat/compat_strl.c" ] || git -C "$src" submodule update -q --init --depth 1 >&2 || return 1
      cmake -S "$src" -B "$src/build-android" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
        -DANDROID_PLATFORM=android-$API -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 >&2 || return 1
      find "$src/build-android" -name "onscripter_libretro*.so" -type f -delete 2>/dev/null
      cmake --build "$src/build-android" --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name "onscripter_libretro*.so" -type f | head -1) ;;
    fheroes2)
      # (Dev 2026-12-20, PC engines) Heroes of Might and Magic II: fheroes2 (GPL-2.0) with its own Android ndk-build tree
      # (android/app/jni: engine, main = libmain.so, smacker). SDL2 and SDL2_mixer are built HERE from libsdl-org's
      # release sources (the project's CI uses a zip of prebuilt binaries: not used). Mixer: internal codecs only.
      # Step 1: does it build; the game data is the player's own HoMM2 (DATA/HEROES2.AGG, MAPS).
      [ "$ABI" = arm64-v8a ] || { echo "!! fheroes2: arm64-v8a only for now" >&2; return 1; }
      local jni="$src/android/app/jni" s
      for s in "SDL2 https://github.com/libsdl-org/SDL release-2.30.10" "SDL2_mixer https://github.com/libsdl-org/SDL_mixer release-2.8.1"; do
        set -- $s
        if [ "$(git -C "$jni/$1" describe --tags 2>/dev/null)" != "$3" ]; then
          rm -rf "$jni/$1"; git clone -q --depth 1 --branch "$3" "$2" "$jni/$1" >&2 || return 1
        fi
      done
      git -C "$src" checkout -q -- src/engine/system.cpp
      python3 "$ROOT/tools/cores/fheroes2/emuvo-dir.py" "$src" >&2 || { echo "!! fheroes2: patch did not apply" >&2; return 1; }
      rm -rf "$src/android/app/libs" "$src/android/app/obj"
      "$NDK/ndk-build" -C "$src/android/app" NDK_PROJECT_PATH="$src/android/app" APP_BUILD_SCRIPT="$jni/Android.mk" \
        APP_ABI=$ABI APP_PLATFORM=android-$API APP_STL=c++_static NDK_APPLICATION_MK="$ROOT/tools/cores/fheroes2/Application.mk" \
        SUPPORT_WAVPACK=false SUPPORT_MOD_XMP=false SUPPORT_GME=false SUPPORT_OGG_OPUS=false SUPPORT_MID_TIMIDITY=true \
        SUPPORT_OGG=false SUPPORT_OGG_STB=true SUPPORT_FLAC_LIBFLAC=false SUPPORT_FLAC_DRFLAC=true SUPPORT_MID_NATIVE=false SUPPORT_MP3_MINIMP3=true -j4 >&2 || return 1
      so="$src/android/app/libs/$ABI/libmain.so"
      [ -f "$so" ] || return 1 ;;
    ikemen)
      # (Dev 2026-12-20, PC engines) M.U.G.E.N games: Ikemen GO (MIT), Go + SDL2 as a c-shared libmain.so. Its own
      # build/build.sh Android target builds every dependency from source (SDL2, libxmp, libvpx, FFmpeg LGPL without
      # GPL parts); tools/cores/ikemen/emuvo.py: SDL 2.30.10 (core_pcsdl's), Android 6 as the lowest, the game folder
      # from EMUVO_GAME_DIR. Go 1.27.1 from go.dev and, when the Mac has none, pkgconf from its source.
      [ "$ABI" = arm64-v8a ] || { echo "!! ikemen: arm64-v8a only for now" >&2; return 1; }
      local tools="$WORK/.." ga goroot pkd
      case "$(uname -m)" in arm64) ga=arm64 ;; *) ga=amd64 ;; esac
      goroot="$tools/go-1.27.1"
      if [ ! -x "$goroot/bin/go" ]; then
        # A-006 (REPAIR-04): the archive is checked against go.dev's published SHA-256 before it is unpacked
        # (values from https://go.dev/dl/?mode=json, 2026-12-23)
        local gosum; case $ga in arm64) gosum=ee215d57e0ec269c60cc9ceca68e6bda321ba9ee5afe24f4b0988703c2d87d12 ;;
          *) gosum=8f8f52c6649542cf027bbc9b9c68d1ec042f9f34808a40413f0b8b3f66f3caa4 ;; esac
        rm -rf "$goroot.tmp"; mkdir -p "$goroot.tmp"
        curl -fsSL "https://go.dev/dl/go1.27.1.darwin-$ga.tar.gz" -o "$goroot.tmp/go.tgz" || return 1
        [ "$(shasum -a 256 "$goroot.tmp/go.tgz" | cut -d' ' -f1)" = "$gosum" ] \
          || { echo "!! ikemen: go1.27.1.darwin-$ga.tar.gz SHA-256 mismatch" >&2; rm -rf "$goroot.tmp"; return 1; }
        tar -xzf "$goroot.tmp/go.tgz" -C "$goroot.tmp" >&2 || return 1
        mv "$goroot.tmp/go" "$goroot" && rm -rf "$goroot.tmp"
      fi
      pkd="$tools/pkgconf"
      if ! command -v pkg-config >/dev/null 2>&1 && [ ! -x "$pkd/bin/pkg-config" ]; then
        rm -rf "$pkd.src"; mkdir -p "$pkd.src"
        curl -fsSL https://distfiles.ariadne.space/pkgconf/pkgconf-2.3.0.tar.xz | tar -xJ -C "$pkd.src" >&2 || return 1
        ( cd "$pkd.src/pkgconf-2.3.0" && ./configure --prefix="$pkd" && make -j4 && make install ) >&2 || return 1
        ln -sf pkgconf "$pkd/bin/pkg-config"
      fi
      git -C "$src" checkout -q -- src/util_android.go build/build.sh
      python3 "$ROOT/tools/cores/ikemen/emuvo.py" "$src" >&2 || { echo "!! ikemen: patch did not apply" >&2; return 1; }
      # (w554) an FFmpeg built before the _ik names: built again (its .pc files removed, which is what build.sh checks)
      local ad="$src/build/android-deps/lib"
      [ -f "$ad/libavcodec_ik.so" ] || rm -f "$ad"/pkgconfig/libav*.pc "$ad"/pkgconfig/libsw*.pc "$ad"/libav*.so "$ad"/libsw*.so
      local sh=bash; [ -x /opt/homebrew/bin/bash ] && sh=/opt/homebrew/bin/bash
      # (w542) go-sdl2's Android file converts SDL_bool to bool (a build break); upstream's own fix in build.sh did not
      # reach the module copy here: the modules are fetched first and the line is fixed in our module cache
      ( cd "$src" && PATH="$goroot/bin:$PATH" GOROOT="$goroot" GOPATH="$tools/gopath" GOMODCACHE="$tools/gopath/pkg/mod" \
          GOFLAGS=-modcacherw GOTOOLCHAIN=local go mod download ) >&2 || return 1
      local gf
      for gf in "$tools"/gopath/pkg/mod/github.com/veandco/go-sdl2@*/sdl/system_android.go; do
        [ -f "$gf" ] || continue
        chmod u+w "$(dirname "$gf")" "$gf"
        perl -pi -e 's/return bool\(C\.SDL_AndroidRequestPermission\(_permission\)\)/return C.SDL_AndroidRequestPermission(_permission) != C.SDL_FALSE/' "$gf"
      done
      rm -f "$src/bin/libmain.so"
      ( cd "$src" && PATH="$goroot/bin:$pkd/bin:$PATH" GOROOT="$goroot" GOPATH="$tools/gopath" GOMODCACHE="$tools/gopath/pkg/mod" \
          GOFLAGS=-modcacherw GOTOOLCHAIN=local ANDROID_NDK_HOME="$NDK" BUILD_ANDROID_APK=0 BUILD_IOS_IPA=0 \
          APP_VERSION=emuvo APP_BUILDTIME=2026.12.20 "$sh" ./build/build.sh Android ) >&2 || return 1
      so="$src/bin/libmain.so"
      [ -f "$so" ] || return 1 ;;
    krkrsdl2)
      # (Dev 2026-12-20, PC engines) KiriKiri visual novels: Kirikiri SDL2 (MIT; Kirikiri Z core BSD-3) with its own
      # CMake (SDL, FAudio, zlib, simde as its submodules). Its SDL submodule moved to release-2.30.10: the SDL Java
      # code and libSDL2.so core_pcsdl already carries. Windows plugin DLLs of a game cannot run (PARTIAL by design).
      [ "$ABI" = arm64-v8a ] || { echo "!! krkrsdl2: arm64-v8a only for now" >&2; return 1; }
      if [ "$(git -C "$src/external/SDL" describe --tags 2>/dev/null)" != "release-2.30.10" ]; then
        git -C "$src/external/SDL" fetch -q --depth 1 origin tag release-2.30.10 >&2 && git -C "$src/external/SDL" checkout -q release-2.30.10 >&2 || return 1
      fi
      git -C "$src" checkout -q -- src/core/sdl2/SDLApplication.cpp
      python3 "$ROOT/tools/cores/krkrsdl2/emuvo.py" "$src" >&2 || { echo "!! krkrsdl2: patch did not apply" >&2; return 1; }
      cmake -S "$src" -B "$src/build-android" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
        -DANDROID_PLATFORM=android-$API -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 >&2 || return 1
      find "$src/build-android" -name "libmain.so" -type f -delete 2>/dev/null
      cmake --build "$src/build-android" --target krkrsdl2 --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name libmain.so -type f | head -1)
      [ -n "$so" ] || return 1 ;;
    openxcom)
      # (Dev 2026-12-21, PC engines) X-COM: UFO Defense / Terror from the Deep: OpenXcom Extended 8.6.1 (GPL-3.0) in
      # Tibiaworx's Android port (SDL1 -> SDL2 shim in Engine/OptionInfo.h; SDL2_image, SDL2_mixer, SDL_gfx as its
      # own static copies). Its SDL copy is not used: SDL 2.30.10 shared from libsdl-org's release source (the one
      # core_pcsdl carries), tools/cores/openxcom/emuvo.py. The engine's data (common/, standard/) from OXCE 8.6.1
      # (MeridianOXC 6028475). The original game files are the player's own.
      [ "$ABI" = arm64-v8a ] || { echo "!! openxcom: arm64-v8a only for now" >&2; return 1; }
      local jni="$src/app/src/main/jni" dp="$src/emuvo-deps" ds="$src/emuvo-deps-src"
      local tc=(-DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release -G Ninja)
      mkdir -p "$ds"
      if [ ! -f "$dp/lib/libSDL2.so" ]; then
        [ -d "$ds/SDL" ] || git clone -q --depth 1 --branch release-2.30.10 https://github.com/libsdl-org/SDL "$ds/SDL" >&2 || return 1
        cmake -S "$ds/SDL" -B "$ds/SDL/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TEST=OFF >&2 \
          && cmake --build "$ds/SDL/build-a" --target install --parallel 4 >&2 || return 1
      fi
      if [ ! -d "$ds/oxce/bin/standard" ]; then
        rm -rf "$ds/oxce"; mkdir -p "$ds/oxce" && git -C "$ds/oxce" init -q && git -C "$ds/oxce" remote add origin https://github.com/MeridianOXC/OpenXcom \
          && git -C "$ds/oxce" fetch -q --depth 1 origin 602847529e79bde07aa73bb5d5fde11fef74ebc1 >&2 \
          && git -C "$ds/oxce" checkout -q FETCH_HEAD >&2 || return 1
      fi
      git -C "$src" checkout -q -- app/src/main/jni/CMakeLists.txt
      python3 "$ROOT/tools/cores/openxcom/emuvo.py" "$jni" "$dp" >&2 || { echo "!! openxcom: patch did not apply" >&2; return 1; }
      cmake -S "$jni" -B "$src/build-android" "${tc[@]}" -DANDROID_STL=c++_static -DCMAKE_POLICY_VERSION_MINIMUM=3.5 >&2 || return 1
      find "$src/build-android" -name "libopenxcom.so" -type f -delete
      cmake --build "$src/build-android" --target openxcom --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name libopenxcom.so -type f | head -1)
      [ -n "$so" ] || return 1 ;;
    alephone)
      # (Dev 2026-12-21, PC engines) Marathon 1/2/Infinity: Aleph One (GPL-3.0), software renderer (no OpenGL), sound
      # through OpenAL Soft. tools/cores/alephone/emuvo.py: CMake + config.h from its automake files. Dependencies from
      # source: SDL 2.30.10 (shared, the module's), SDL_image 2.8.4 (stb PNG) and SDL_ttf 2.22.0 (its FreeType copy)
      # static, OpenAL Soft 1.25.2 (shared, LGPL); Boost, asio, libsndfile (+ogg/vorbis/FLAC/opus) static from vcpkg.
      # The scenario data (Marathon's, freely downloadable from the Aleph One project) is the player's.
      [ "$ABI" = arm64-v8a ] || { echo "!! alephone: arm64-v8a only for now" >&2; return 1; }
      local vc="$WORK/../vcpkg" py="$WORK/../py312" pk="$WORK/../pkgconf" dp="$src/emuvo-deps" ds="$src/emuvo-deps-src"
      [ -x "$vc/vcpkg" ] && [ -x "$py/bin/python3" ] && [ -x "$pk/bin/pkg-config" ] || { echo "!! alephone: vcpkg / Python 3.12 / pkgconf needed" >&2; return 1; }
      local tc=(-DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release -G Ninja)
      local sdlx=(-DCMAKE_INSTALL_PREFIX="$dp" -DCMAKE_PREFIX_PATH="$dp" -DCMAKE_FIND_ROOT_PATH="$dp" -DSDL2_DIR="$dp/lib/cmake/SDL2" \
        -DSDL2_LIBRARY="$dp/lib/libSDL2.so" -DSDL2_INCLUDE_DIR="$dp/include/SDL2" -DBUILD_SHARED_LIBS=OFF -DCMAKE_POSITION_INDEPENDENT_CODE=ON)
      mkdir -p "$ds"
      if [ ! -f "$dp/lib/libSDL2.so" ]; then
        [ -d "$ds/SDL" ] || git clone -q --depth 1 --branch release-2.30.10 https://github.com/libsdl-org/SDL "$ds/SDL" >&2 || return 1
        cmake -S "$ds/SDL" -B "$ds/SDL/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TEST=OFF >&2 \
          && cmake --build "$ds/SDL/build-a" --target install --parallel 4 >&2 || return 1
      fi
      if [ ! -f "$dp/lib/libSDL2_image.a" ]; then
        rm -rf "$ds/SDL_image/build-a"
        [ -d "$ds/SDL_image" ] || git clone -q --depth 1 --branch release-2.8.4 https://github.com/libsdl-org/SDL_image "$ds/SDL_image" >&2 || return 1
        cmake -S "$ds/SDL_image" -B "$ds/SDL_image/build-a" "${tc[@]}" "${sdlx[@]}" -DSDL2IMAGE_SAMPLES=OFF -DSDL2IMAGE_TESTS=OFF \
          -DSDL2IMAGE_VENDORED=OFF -DSDL2IMAGE_BACKEND_STB=ON -DSDL2IMAGE_AVIF=OFF -DSDL2IMAGE_JXL=OFF -DSDL2IMAGE_TIF=OFF \
          -DSDL2IMAGE_WEBP=OFF -DSDL2IMAGE_JPG=ON -DSDL2IMAGE_PNG=ON >&2 \
          && cmake --build "$ds/SDL_image/build-a" --target install --parallel 4 >&2 || return 1
      fi
      if [ ! -f "$dp/lib/libSDL2_ttf.a" ]; then
        rm -rf "$ds/SDL_ttf"
        git clone -q --depth 1 --branch release-2.22.0 https://github.com/libsdl-org/SDL_ttf "$ds/SDL_ttf" >&2 \
          && git -C "$ds/SDL_ttf" submodule update -q --init --depth 1 external/freetype >&2 || return 1   # (w621) only FreeType: HarfBuzz is off
        cmake -S "$ds/SDL_ttf" -B "$ds/SDL_ttf/build-a" "${tc[@]}" "${sdlx[@]}" -DSDL2TTF_SAMPLES=OFF -DSDL2TTF_VENDORED=ON \
          -DSDL2TTF_HARFBUZZ=OFF -DCMAKE_POLICY_VERSION_MINIMUM=3.5 >&2 && cmake --build "$ds/SDL_ttf/build-a" --target install --parallel 4 >&2 || return 1
      fi
      if [ ! -f "$dp/lib/libopenal.so" ]; then
        [ -d "$ds/openal-soft" ] || git clone -q --depth 1 --branch 1.25.2 https://github.com/kcat/openal-soft "$ds/openal-soft" >&2 || return 1
        cmake -S "$ds/openal-soft" -B "$ds/openal-soft/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DLIBTYPE=SHARED \
          -DALSOFT_UTILS=OFF -DALSOFT_EXAMPLES=OFF -DALSOFT_TESTS=OFF -DALSOFT_INSTALL_CONFIG=OFF -DALSOFT_INSTALL_HRTF_DATA=OFF \
          -DALSOFT_INSTALL_AMBDEC_PRESETS=OFF -DALSOFT_INSTALL_EXAMPLES=OFF -DALSOFT_INSTALL_UTILS=OFF >&2 \
          && cmake --build "$ds/openal-soft/build-a" --target install --parallel 4 >&2 || return 1
      fi
      PATH="$py/bin:$pk/bin:$PATH" PKG_CONFIG="$pk/bin/pkg-config" ANDROID_NDK_HOME="$NDK" VCPKG_DEFAULT_BINARY_CACHE="$WORK/../vcpkg-bincache" \
        "$vc/vcpkg" install --triplet arm64-android-api23 --overlay-triplets="$ROOT/tools/cores/openrct2/triplets" \
        --x-install-root="$src/vcpkg_installed" boost-filesystem boost-system "boost-iostreams[core]" boost-property-tree \
        boost-algorithm boost-uuid boost-lockfree boost-dll boost-tokenizer boost-unordered boost-range boost-container asio \
        "libsndfile[core,external-libs]" >&2 || return 1
      python3 "$ROOT/tools/cores/alephone/emuvo.py" "$src" >&2 || { echo "!! alephone: generator failed" >&2; return 1; }
      cmake -S "$src/emuvo-build" -B "$src/build-android" "${tc[@]}" -DANDROID_STL=c++_static -DEMUVO_DEPS="$dp" \
        -DEMUVO_VCPKG="$src/vcpkg_installed/arm64-android-api23" >&2 || return 1
      find "$src/build-android" -name "libalephone.so" -type f -delete
      cmake --build "$src/build-android" --target alephone --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name libalephone.so -type f | head -1)
      [ -n "$so" ] || return 1 ;;
    vcmi)
      # (Dev 2026-12-21, PC engines) Heroes of Might and Magic III: VCMI 1.7.5 (GPL-2.0-or-later), its game client
      # alone (no Qt launcher: tools/cores/vcmi/emuvo.py), everything static in libvcmi.so (upstream's Android
      # ENABLE_STATIC_LIBS), the server in the same process as upstream's mobile build, the AIs Nullkiller
      # (FuzzyLite, GPL-3.0), BattleAI, StupidAI, EmptyAI; no video (FFmpeg), no MMAI / Nullkiller2, no Lua/ERM.
      # SDL 2.30.10 (shared, the module's), SDL_image 2.8.4 / SDL_ttf 2.22.0 / SDL_mixer 2.8.1 (static: PNG, its FreeType
      # copy, MP3 via minimp3 + Ogg via stb_vorbis built in), Boost / minizip / libsquish / oneTBB / zlib static from
      # vcpkg (API 23 triplet). VCMI's config/ and Mods/vcmi go in the module's assets (assets/vcmi); the game data
      # (Data/, Maps/, Mp3/ of the player's Heroes III) is the player's own.
      [ "$ABI" = arm64-v8a ] || { echo "!! vcmi: arm64-v8a only for now" >&2; return 1; }
      local vc="$WORK/../vcpkg" py="$WORK/../py312" pk="$WORK/../pkgconf" dp="$src/emuvo-deps" ds="$src/emuvo-deps-src"
      [ -x "$vc/vcpkg" ] && [ -x "$py/bin/python3" ] && [ -x "$pk/bin/pkg-config" ] || { echo "!! vcmi: vcpkg / Python 3.12 / pkgconf needed" >&2; return 1; }
      local tc=(-DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release -G Ninja)
      local sdlx=(-DCMAKE_INSTALL_PREFIX="$dp" -DCMAKE_PREFIX_PATH="$dp" -DCMAKE_FIND_ROOT_PATH="$dp" -DSDL2_DIR="$dp/lib/cmake/SDL2" \
        -DSDL2_LIBRARY="$dp/lib/libSDL2.so" -DSDL2_INCLUDE_DIR="$dp/include/SDL2" -DBUILD_SHARED_LIBS=OFF -DCMAKE_POSITION_INDEPENDENT_CODE=ON)
      mkdir -p "$ds"
      if [ ! -f "$dp/lib/libSDL2.so" ]; then
        [ -d "$ds/SDL" ] || git clone -q --depth 1 --branch release-2.30.10 https://github.com/libsdl-org/SDL "$ds/SDL" >&2 || return 1
        cmake -S "$ds/SDL" -B "$ds/SDL/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TEST=OFF >&2 \
          && cmake --build "$ds/SDL/build-a" --target install --parallel 4 >&2 || return 1
      fi
      if [ ! -f "$dp/lib/libSDL2_image.a" ]; then
        rm -rf "$ds/SDL_image/build-a"
        [ -d "$ds/SDL_image" ] || git clone -q --depth 1 --branch release-2.8.4 https://github.com/libsdl-org/SDL_image "$ds/SDL_image" >&2 || return 1
        cmake -S "$ds/SDL_image" -B "$ds/SDL_image/build-a" "${tc[@]}" "${sdlx[@]}" -DSDL2IMAGE_SAMPLES=OFF -DSDL2IMAGE_TESTS=OFF \
          -DSDL2IMAGE_VENDORED=OFF -DSDL2IMAGE_BACKEND_STB=ON -DSDL2IMAGE_AVIF=OFF -DSDL2IMAGE_JXL=OFF -DSDL2IMAGE_TIF=OFF \
          -DSDL2IMAGE_WEBP=OFF -DSDL2IMAGE_JPG=ON -DSDL2IMAGE_PNG=ON >&2 \
          && cmake --build "$ds/SDL_image/build-a" --target install --parallel 4 >&2 || return 1
      fi
      if [ ! -f "$dp/lib/libSDL2_ttf.a" ]; then
        rm -rf "$ds/SDL_ttf"
        git clone -q --depth 1 --branch release-2.22.0 https://github.com/libsdl-org/SDL_ttf "$ds/SDL_ttf" >&2 \
          && git -C "$ds/SDL_ttf" submodule update -q --init --depth 1 external/freetype >&2 || return 1
        cmake -S "$ds/SDL_ttf" -B "$ds/SDL_ttf/build-a" "${tc[@]}" "${sdlx[@]}" -DSDL2TTF_SAMPLES=OFF -DSDL2TTF_VENDORED=ON \
          -DSDL2TTF_HARFBUZZ=OFF -DCMAKE_POLICY_VERSION_MINIMUM=3.5 >&2 && cmake --build "$ds/SDL_ttf/build-a" --target install --parallel 4 >&2 || return 1
      fi
      if [ ! -f "$dp/lib/libSDL2_mixer.a" ]; then
        rm -rf "$ds/SDL_mixer/build-a"
        [ -d "$ds/SDL_mixer" ] || git clone -q --depth 1 --branch release-2.8.1 https://github.com/libsdl-org/SDL_mixer "$ds/SDL_mixer" >&2 || return 1
        cmake -S "$ds/SDL_mixer" -B "$ds/SDL_mixer/build-a" "${tc[@]}" "${sdlx[@]}" -DSDL2MIXER_SAMPLES=OFF -DSDL2MIXER_VENDORED=OFF \
          -DSDL2MIXER_FLAC=OFF -DSDL2MIXER_MOD=OFF -DSDL2MIXER_MIDI=OFF -DSDL2MIXER_OPUS=OFF -DSDL2MIXER_WAVPACK=OFF -DSDL2MIXER_GME=OFF \
          -DSDL2MIXER_MP3=ON -DSDL2MIXER_MP3_MINIMP3=ON -DSDL2MIXER_MP3_MPG123=OFF -DSDL2MIXER_VORBIS=STB -DSDL2MIXER_WAVE=ON >&2 \
          && cmake --build "$ds/SDL_mixer/build-a" --target install --parallel 4 >&2 || return 1
      fi
      # (w655) no boost-process (vcpkg: not for Android; VCMI uses it only for a separate server process, off on
      # mobile); boost-stacktrace without libbacktrace ([core]); GNU autotools of the earlier builds on the PATH
      PATH="$py/bin:$pk/bin:$WORK/../host-autotools/bin:$PATH" PKG_CONFIG="$pk/bin/pkg-config" ANDROID_NDK_HOME="$NDK" VCPKG_DEFAULT_BINARY_CACHE="$WORK/../vcpkg-bincache" \
        "$vc/vcpkg" install --triplet arm64-android-api23 --overlay-triplets="$ROOT/tools/cores/openrct2/triplets" \
        --x-install-root="$src/vcpkg_installed" zlib minizip libsquish tbb boost-filesystem boost-locale boost-program-options \
        boost-date-time boost-uuid boost-heap boost-multi-array boost-crc boost-format boost-algorithm boost-logic boost-bimap \
        boost-geometry boost-assign boost-endian boost-range boost-container boost-lexical-cast "boost-stacktrace[core]" \
        boost-asio boost-thread boost-iostreams boost-system >&2 || return 1
      # its Nullkiller AI's FuzzyLite (the tree's own copy, a submodule)
      [ -f "$src/AI/FuzzyLite/CMakeLists.txt" ] || git -C "$src" submodule update -q --init --depth 1 AI/FuzzyLite >&2 || return 1
      python3 "$ROOT/tools/cores/vcmi/emuvo.py" "$src" >&2 || { echo "!! vcmi: patch did not apply" >&2; return 1; }
      local vi="$src/vcpkg_installed/arm64-android-api23"
      cmake -S "$src" -B "$src/build-android" "${tc[@]}" -DANDROID_STL=c++_static -DCMAKE_PREFIX_PATH=/ -DCMAKE_FIND_ROOT_PATH="$dp;$vi" \
        -DENABLE_VIDEO=OFF -DENABLE_MMAI=OFF -DENABLE_NULLKILLER2_AI=OFF -DENABLE_LUA=OFF -DENABLE_ERM=OFF -DENABLE_TRANSLATIONS=OFF \
        -DENABLE_GITVERSION=OFF -DENABLE_LOBBY=OFF -DENABLE_TEST=OFF -DENABLE_DISCORD=OFF -DENABLE_PCH=OFF -DENABLE_GOLDMASTER=ON \
        -DFORCE_BUNDLED_FL=ON -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
        -DCMAKE_CXX_STANDARD_LIBRARIES="$dp/lib/libfreetype.a" >&2 || return 1   # (w657) SDL_ttf's own FreeType copy (static) at the link
      find "$src/build-android" -name "libvcmi.so" -type f -delete
      cmake --build "$src/build-android" --target vcmiclient --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name libvcmi.so -type f | head -1)
      [ -n "$so" ] || return 1 ;;
    cloudpilot)
      # (Dev 2026-12-21) Palm OS: CloudpilotEmu (GPL-3.0), its emulator core + its own SDL front end parts, with
      # Emuvo's main (tools/cores/cloudpilot/emuvo_main.cpp: no command line / proxy / debugger; the session kept in
      # the game's folder). SDL 2.30.10 (shared, the module's) and SDL_image 2.8.4 (static, PNG through its stb
      # backend: the silkscreen picture) from libsdl-org's release sources. The ROM is the player's own.
      [ "$ABI" = arm64-v8a ] || { echo "!! cloudpilot: arm64-v8a only for now" >&2; return 1; }
      local dp="$src/emuvo-deps" ds="$src/emuvo-deps-src"
      local tc=(-DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release -G Ninja)
      mkdir -p "$ds"
      if [ ! -f "$dp/lib/libSDL2.so" ]; then
        [ -d "$ds/SDL" ] || git clone -q --depth 1 --branch release-2.30.10 https://github.com/libsdl-org/SDL "$ds/SDL" >&2 || return 1
        cmake -S "$ds/SDL" -B "$ds/SDL/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TEST=OFF >&2 \
          && cmake --build "$ds/SDL/build-a" --target install --parallel 4 >&2 || return 1
      fi
      if [ ! -f "$dp/lib/libSDL2_image.a" ]; then
        rm -rf "$ds/SDL_image/build-a"
        [ -d "$ds/SDL_image" ] || git clone -q --depth 1 --branch release-2.8.4 https://github.com/libsdl-org/SDL_image "$ds/SDL_image" >&2 || return 1
        cmake -S "$ds/SDL_image" -B "$ds/SDL_image/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DCMAKE_PREFIX_PATH="$dp" -DCMAKE_FIND_ROOT_PATH="$dp" \
          -DSDL2_DIR="$dp/lib/cmake/SDL2" -DSDL2_LIBRARY="$dp/lib/libSDL2.so" -DSDL2_INCLUDE_DIR="$dp/include/SDL2" \
          -DBUILD_SHARED_LIBS=OFF -DSDL2IMAGE_SAMPLES=OFF -DSDL2IMAGE_TESTS=OFF -DSDL2IMAGE_VENDORED=OFF -DSDL2IMAGE_BACKEND_STB=ON \
          -DSDL2IMAGE_AVIF=OFF -DSDL2IMAGE_JXL=OFF -DSDL2IMAGE_TIF=OFF -DSDL2IMAGE_WEBP=OFF -DSDL2IMAGE_JPG=OFF -DSDL2IMAGE_PNG=ON \
          -DCMAKE_POSITION_INDEPENDENT_CODE=ON >&2 \
          && cmake --build "$ds/SDL_image/build-a" --target install --parallel 4 >&2 || return 1
      fi
      git -C "$src" checkout -q -- src/cloudpilot/emulator/stacktrace.cpp
      python3 "$ROOT/tools/cores/cloudpilot/emuvo.py" "$src" "$ROOT/tools/cores/cloudpilot/emuvo_main.cpp" >&2 || { echo "!! cloudpilot: patch did not apply" >&2; return 1; }
      cmake -S "$src/emuvo-build" -B "$src/build-android" "${tc[@]}" -DANDROID_STL=c++_static -DEMUVO_SDL2_PREFIX="$dp" >&2 || return 1
      find "$src/build-android" -name "libcloudpilot.so" -type f -delete
      cmake --build "$src/build-android" --target cloudpilot --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name libcloudpilot.so -type f | head -1)
      [ -n "$so" ] || return 1 ;;
    openbor)
      # (Dev 2026-12-21, PC engines) OpenBOR games (.pak; BSD-3). Built from the engine's source with
      # tools/cores/openbor/Android.mk; the tree's prebuilt Android libraries are not used: SDL 2.30.10 from
      # libsdl-org's release source (shared, the module's), libpng / libogg / libvorbis from vcpkg (static, API 23
      # triplet). tools/cores/openbor/emuvo.py: folders in the game's folder, no vibration call. The paks are the player's.
      [ "$ABI" = arm64-v8a ] || { echo "!! openbor: arm64-v8a only for now" >&2; return 1; }
      local vc="$WORK/../vcpkg" py="$WORK/../py312" pk="$WORK/../pkgconf" dp="$src/emuvo-deps" ds="$src/emuvo-deps-src"
      [ -x "$vc/vcpkg" ] && [ -x "$py/bin/python3" ] && [ -x "$pk/bin/pkg-config" ] || { echo "!! openbor: vcpkg / Python 3.12 / pkgconf from the earlier builds are needed" >&2; return 1; }
      local tc=(-DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release -G Ninja)
      mkdir -p "$ds"
      if [ ! -f "$dp/lib/libSDL2.so" ]; then
        [ -d "$ds/SDL" ] || git clone -q --depth 1 --branch release-2.30.10 https://github.com/libsdl-org/SDL "$ds/SDL" >&2 || return 1
        cmake -S "$ds/SDL" -B "$ds/SDL/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TEST=OFF >&2 \
          && cmake --build "$ds/SDL/build-a" --target install --parallel 4 >&2 || return 1
      fi
      PATH="$py/bin:$pk/bin:$PATH" PKG_CONFIG="$pk/bin/pkg-config" ANDROID_NDK_HOME="$NDK" VCPKG_DEFAULT_BINARY_CACHE="$WORK/../vcpkg-bincache" \
        "$vc/vcpkg" install --triplet arm64-android-api23 --overlay-triplets="$ROOT/tools/cores/openrct2/triplets" \
        --x-install-root="$src/vcpkg_installed" libpng libogg libvorbis >&2 || return 1
      git -C "$src" checkout -q -- engine/sdl/sdlport.c engine/sdl/control.c
      python3 "$ROOT/tools/cores/openbor/emuvo.py" "$src/engine" >&2 || { echo "!! openbor: patch did not apply" >&2; return 1; }
      ( cd "$src/engine" && bash version.sh ) >&2 < /dev/null
      [ -f "$src/engine/version.h" ] || { echo "!! openbor: no version.h" >&2; return 1; }
      rm -rf "$src/emuvo-ndk"; mkdir -p "$src/emuvo-ndk"
      "$NDK/ndk-build" -C "$src/emuvo-ndk" NDK_PROJECT_PATH="$src/emuvo-ndk" APP_BUILD_SCRIPT="$ROOT/tools/cores/openbor/Android.mk" \
        NDK_APPLICATION_MK="$ROOT/tools/cores/fheroes2/Application.mk" APP_ABI=$ABI APP_PLATFORM=android-$API \
        EMUVO_ENGINE="$src/engine" EMUVO_DEPS="$dp" EMUVO_VCPKG="$src/vcpkg_installed/arm64-android-api23" -j4 >&2 || return 1
      so="$src/emuvo-ndk/libs/$ABI/libopenbor_libretro_android.so"
      [ -f "$so" ] || return 1 ;;
    love)
      # (Dev 2026-12-21, PC engines) LÖVE 11.5 games (love-android 11.5a: LÖVE zlib licence; LuaJIT MIT, OpenAL Soft
      # and mpg123 LGPL (shared), FreeType FTL, Ogg/Vorbis/Theora BSD, libmodplug public domain, Oboe Apache-2.0).
      # Not used from the tree: its prebuilt libluajit.a files (LuaJIT is built here from the tree's source) and its
      # SDL 2.28 copy (SDL 2.30.10 from libsdl-org: the module's SDL Java side). The activity LÖVE talks to is
      # Emuvo's own (core_pcsdl org.love2d.android.GameActivity).
      [ "$ABI" = arm64-v8a ] || { echo "!! love: arm64-v8a only for now" >&2; return 1; }
      local lj="$src/love/src/jni" nb; nb=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)
      git -C "$src" submodule update -q --init --depth 1 love/src/jni/love >&2 || return 1
      if [ "$(cat "$lj/SDL2/.emuvo-sdl" 2>/dev/null)" != release-2.30.10 ]; then
        rm -rf "$lj/SDL2" && git clone -q --depth 1 --branch release-2.30.10 https://github.com/libsdl-org/SDL "$lj/SDL2" >&2 || return 1
        echo release-2.30.10 > "$lj/SDL2/.emuvo-sdl"
      fi
      local L="$lj/LuaJIT-2.1"
      rm -f "$L/android/$ABI/libluajit.a" "$L/android/$ABI/luajit.h"
      # (w606) LuaJIT's Makefile on a Mac host asks for the deployment target (its host tools: buildvm, minilua)
      export MACOSX_DEPLOYMENT_TARGET=11.0
      make -C "$L" clean >&2
      make -C "$L" -j4 HOST_CC="clang" CROSS="$nb/llvm-" STATIC_CC="$nb/aarch64-linux-android$API-clang" \
        DYNAMIC_CC="$nb/aarch64-linux-android$API-clang -fPIC" TARGET_LD="$nb/aarch64-linux-android$API-clang" \
        TARGET_AR="$nb/llvm-ar rcus" TARGET_STRIP="$nb/llvm-strip" TARGET_SYS=Linux BUILDMODE=static >&2 || return 1
      mkdir -p "$L/android/$ABI" && cp "$L/src/libluajit.a" "$L/src/luajit.h" "$L/android/$ABI/" || return 1
      rm -rf "$src/love/src/libs" "$src/love/src/obj"
      "$NDK/ndk-build" -C "$src/love/src" NDK_PROJECT_PATH="$src/love/src" APP_BUILD_SCRIPT="$lj/Android.mk" \
        NDK_APPLICATION_MK="$ROOT/tools/cores/love/Application.mk" APP_ABI=$ABI APP_PLATFORM=android-$API -j4 >&2 || return 1
      so="$src/love/src/libs/$ABI/liblove.so"
      [ -f "$so" ] || return 1 ;;
    wie)
      # (Dev 2026-12-22, owner 21:35 «Иә»: … → WIE → MRE) Korean feature-phone apps (WIPI / SKVM: KTF, LGT, SKT;
      # G-NEX; BREW): WIE by Inseok Lee (MIT), its interpreter (no JIT, so 32-bit too). WIE has no libretro
      # frontend: tools/cores/wie is Emuvo's (a crate added to WIE's workspace; its storage code is WIE's CLI's,
      # copied at build time without the tests). Rust as for vxpemu.
      local rh="$WORK/../rust" ra rt lk tl tv f; ra=$(uname -m); [ "$ra" = arm64 ] && ra=aarch64
      export RUSTUP_HOME="$rh/rustup" CARGO_HOME="$rh/cargo"
      if [ ! -x "$CARGO_HOME/bin/cargo" ]; then
        mkdir -p "$rh" && curl -fsSL "https://static.rust-lang.org/rustup/dist/$ra-apple-darwin/rustup-init" -o "$rh/rustup-init" \
          && chmod +x "$rh/rustup-init" && "$rh/rustup-init" -y --no-modify-path --profile minimal --default-toolchain stable >&2 || return 1
      fi
      tl=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)
      case $ABI in
        armeabi-v7a) rt="armv7""-linux-androideabi"; lk="$tl/armv7a""-linux-androideabi$API-clang" ;;
        *) rt="aarch64""-linux-android"; lk="$tl/aarch64""-linux-android$API-clang" ;;
      esac
      "$CARGO_HOME/bin/rustup" target add "$rt" >&2 || return 1
      git -C "$src" checkout -q -- Cargo.toml 2>/dev/null
      rm -rf "$src/wie-libretro"; mkdir -p "$src/wie-libretro/src"
      cp "$ROOT/tools/cores/wie/Cargo.toml" "$src/wie-libretro/" && cp "$ROOT/tools/cores/wie/src/lib.rs" "$src/wie-libretro/src/" || return 1
      for f in filesystem database; do
        python3 -c 'import sys; s=open(sys.argv[1]).read(); i=s.find("#[cfg(test)]"); open(sys.argv[2],"w").write(s[:i] if i>0 else s)' \
          "$src/src/cli/$f.rs" "$src/wie-libretro/src/$f.rs" || return 1
      done
      python3 -c 'import sys; p=sys.argv[1]; s=open(p).read(); a="    \"wie-web\",\n"; assert a in s; open(p,"w").write(s.replace(a, a+"    \"wie-libretro\",\n",1))' \
        "$src/Cargo.toml" || { echo "!! wie: workspace member not added" >&2; return 1; }
      tv=$(echo "$rt" | tr 'a-z-' 'A-Z_')
      # WIE's own «web» profile (size-optimised, its interpreter crates at full speed): 28 MB instead of 45 (x86 test)
      ( cd "$src" && env "CARGO_TARGET_${tv}_LINKER=$lk" CARGO_PROFILE_WEB_DEBUG=0 CARGO_PROFILE_WEB_STRIP=true \
          PATH="$CARGO_HOME/bin:$PATH" cargo build --profile web -p wie-libretro --target "$rt" ) >&2 || return 1
      so="$src/target/$rt/web/libwie_libretro.so"
      [ -f "$so" ] || { echo "!! wie: no libwie_libretro.so" >&2; return 1; } ;;
    vxpemu)
      # (Dev 2026-12-22, owner 21:35 «Иә»: Namco 246 → Triforce → WIE → MRE) MediaTek MRE / Vogins VRE (.vxp, .axf):
      # VxpEmu (GPL-3.0-or-later), its own libretro crate, Rust. No firmware. Rustup in the cache as for Ruffle; the
      # Rust target and the NDK linker by ABI (the triples are spelled in two parts: tools/abi32/v7a.sed rewrites
      # the NDK's spelling, which Rust's is not).
      local rh="$WORK/../rust" ra rt lk tl tv; ra=$(uname -m); [ "$ra" = arm64 ] && ra=aarch64
      export RUSTUP_HOME="$rh/rustup" CARGO_HOME="$rh/cargo"
      if [ ! -x "$CARGO_HOME/bin/cargo" ]; then
        mkdir -p "$rh" && curl -fsSL "https://static.rust-lang.org/rustup/dist/$ra-apple-darwin/rustup-init" -o "$rh/rustup-init" \
          && chmod +x "$rh/rustup-init" && "$rh/rustup-init" -y --no-modify-path --profile minimal --default-toolchain stable >&2 || return 1
      fi
      tl=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin)
      case $ABI in
        armeabi-v7a) rt="armv7""-linux-androideabi"; lk="$tl/armv7a""-linux-androideabi$API-clang" ;;
        *) rt="aarch64""-linux-android"; lk="$tl/aarch64""-linux-android$API-clang" ;;
      esac
      "$CARGO_HOME/bin/rustup" target add "$rt" >&2 || return 1
      tv=$(echo "$rt" | tr 'a-z-' 'A-Z_')
      ( cd "$src" && env "CARGO_TARGET_${tv}_LINKER=$lk" PATH="$CARGO_HOME/bin:$PATH" \
          cargo build --release -p vxpemu-libretro --target "$rt" ) >&2 || return 1
      so="$src/target/$rt/release/libvxpemu.so"
      [ -f "$so" ] || { echo "!! vxpemu: no libvxpemu.so" >&2; return 1; } ;;
    ruffle)
      # (Dev 2026-12-21, PC engines) Adobe Flash: Ruffle v0.8.0 (MIT / Apache-2.0) built from source for the web
      # (Rust → WebAssembly with wasm-bindgen 0.2.127, then its npm build; Java for its ActionScript library), run in
      # Emuvo's WebView screen. Toolchains into the cache: rustup (static.rust-lang.org), Node.js 24 (nodejs.org).
      # The core "library" is only a marker (tools/cores/ruffle/marker.c); the player is the assets.
      local rh="$WORK/../rust" nd="$WORK/../node24" ra; ra=$(uname -m); [ "$ra" = arm64 ] && ra=aarch64
      export RUSTUP_HOME="$rh/rustup" CARGO_HOME="$rh/cargo"
      if [ ! -x "$CARGO_HOME/bin/cargo" ]; then
        mkdir -p "$rh" && curl -fsSL "https://static.rust-lang.org/rustup/dist/$ra-apple-darwin/rustup-init" -o "$rh/rustup-init" \
          && chmod +x "$rh/rustup-init" && "$rh/rustup-init" -y --no-modify-path --profile minimal --default-toolchain stable >&2 || return 1
      fi
      "$CARGO_HOME/bin/rustup" target add wasm32-unknown-unknown >&2 || return 1
      [ "$("$CARGO_HOME/bin/wasm-bindgen" --version 2>/dev/null)" = "wasm-bindgen 0.2.127" ] \
        || "$CARGO_HOME/bin/cargo" install -q wasm-bindgen-cli --version 0.2.127 --locked >&2 || return 1
      if [ ! -x "$nd/bin/node" ]; then
        local na=arm64; [ "$(uname -m)" = arm64 ] || na=x64
        rm -rf "$nd"; mkdir -p "$nd" && curl -fsSL "https://nodejs.org/dist/v24.12.0/node-v24.12.0-darwin-$na.tar.gz" \
          | tar xzf - -C "$nd" --strip-components 1 >&2 || return 1
      fi
      local jh="${JAVA_HOME:-}"; [ -n "$jh" ] || jh="$WORK/../../tools/jdk/Contents/Home"
      rm -rf "$src/web/packages/selfhosted/dist"
      ( cd "$src/web" && PATH="$CARGO_HOME/bin:$nd/bin:$jh/bin:$PATH" JAVA_HOME="$jh" npm ci --no-audit --no-fund \
          && PATH="$CARGO_HOME/bin:$nd/bin:$jh/bin:$PATH" JAVA_HOME="$jh" npm run build ) >&2 || return 1
      [ -f "$src/web/packages/selfhosted/dist/ruffle.js" ] || { echo "!! ruffle: no selfhosted dist" >&2; return 1; }
      "$NDK"/toolchains/llvm/prebuilt/*/bin/aarch64-linux-android$API-clang -shared -fPIC -o "$src/libruffle-marker.so" \
        "$ROOT/tools/cores/ruffle/marker.c" >&2 || return 1
      so="$src/libruffle-marker.so" ;;
    openrct2)
      # (Dev 2026-12-21, PC engines) RollerCoaster Tycoon 1/2: OpenRCT2 v0.5.8 (GPL-3.0). Upstream's Android build
      # downloads prebuilt dependency binaries: not used. Here: SDL 2.30.10 from source (shared), libpng / zstd / ICU /
      # nlohmann-json from vcpkg (static), zlib from the NDK; tools/cores/openrct2/CMakeLists.txt builds the two
      # libraries as upstream's Android CMakeLists does, without network, OpenGL, TrueType, FLAC, Vorbis. Its data
      # (g2.dat and the other sprite files, built here by libsawyer's gxc for the Mac; languages, shaders, scenario
      # patches; the OpenRCT2 objects and title sequences of its assets.json) goes into the module's assets, where
      # OpenRCT2 reads it directly. The RCT2 / RCT1 game files are the player's.
      [ "$ABI" = arm64-v8a ] || { echo "!! openrct2: arm64-v8a only for now" >&2; return 1; }
      local vc="$WORK/../vcpkg" py="$WORK/../py312" ht="$WORK/../host-tools" dp="$src/emuvo-deps" ds="$src/emuvo-deps-src"
      [ -x "$vc/vcpkg" ] && [ -x "$py/bin/python3" ] || { echo "!! openrct2: vcpkg / Python 3.12 from the easyrpg build are needed first" >&2; return 1; }
      # (w594) vcpkg's host builds (ICU's tools, zlib for the Mac) need a real pkg-config: the pkgconf built from
      # source for Ikemen GO (cache/pkgconf), not the stub easyrpg uses
      local pk="$WORK/../pkgconf"
      [ -x "$pk/bin/pkg-config" ] || { echo "!! openrct2: pkgconf (from the ikemen build) missing" >&2; return 1; }
      local tc=(-DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release -G Ninja)
      mkdir -p "$ds"
      if [ ! -f "$dp/lib/libSDL2.so" ]; then
        [ -d "$ds/SDL" ] || git clone -q --depth 1 --branch release-2.30.10 https://github.com/libsdl-org/SDL "$ds/SDL" >&2 || return 1
        cmake -S "$ds/SDL" -B "$ds/SDL/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TEST=OFF >&2 \
          && cmake --build "$ds/SDL/build-a" --target install --parallel 4 >&2 || return 1
      fi
      PATH="$py/bin:$pk/bin:$PATH" PKG_CONFIG="$pk/bin/pkg-config" ANDROID_NDK_HOME="$NDK" VCPKG_DEFAULT_BINARY_CACHE="$WORK/../vcpkg-bincache" \
        "$vc/vcpkg" install --triplet arm64-android-api23 --overlay-triplets="$ROOT/tools/cores/openrct2/triplets" --x-install-root="$src/vcpkg_installed" libpng zstd icu nlohmann-json >&2 || return 1
      # host tool gxc (libsawyer, MIT) for the sprite files, with the Mac's own libpng / nlohmann-json from vcpkg
      local hostt; case "$(uname -m)" in arm64) hostt=arm64-osx ;; *) hostt=x64-osx ;; esac
      local sw="$ds/libsawyer" gxc="$ds/libsawyer/tools/gxc/build/gxc"
      if [ ! -x "$gxc" ]; then
        if [ "$(git -C "$sw" rev-parse HEAD 2>/dev/null)" != 99dcddc18c99582685f11cd0b1ea6bf5f4a05837 ]; then
          rm -rf "$sw"; git init -q "$sw" && git -C "$sw" fetch -q --depth 1 https://github.com/OpenRCT2/libsawyer 99dcddc18c99582685f11cd0b1ea6bf5f4a05837 >&2 \
            && git -C "$sw" checkout -q FETCH_HEAD >&2 || return 1
        fi
        PATH="$py/bin:$pk/bin:$PATH" PKG_CONFIG="$pk/bin/pkg-config" "$vc/vcpkg" install --triplet $hostt --x-install-root="$ds/host-vcpkg" libpng nlohmann-json >&2 || return 1
        env -u CC -u CXX -u CFLAGS -u CXXFLAGS -u LDFLAGS cmake -S "$sw" -B "$sw/build" -G Ninja -DCMAKE_BUILD_TYPE=Release \
          -DENABLE_TESTS=OFF -DCMAKE_PREFIX_PATH="$ds/host-vcpkg/$hostt" -DCMAKE_INSTALL_PREFIX="$sw/out" >&2 \
          && env -u CC -u CXX cmake --build "$sw/build" --target install --parallel 4 >&2 || return 1
        env -u CC -u CXX -u CFLAGS -u CXXFLAGS -u LDFLAGS cmake -S "$sw/tools/gxc" -B "$sw/tools/gxc/build" -G Ninja \
          -DCMAKE_BUILD_TYPE=Release -DCMAKE_PREFIX_PATH="$ds/host-vcpkg/$hostt;$sw/out" >&2 \
          && env -u CC -u CXX cmake --build "$sw/tools/gxc/build" --parallel 4 >&2 || return 1
      fi
      git -C "$src" checkout -q -- src/openrct2/platform/Platform.Android.cpp
      python3 "$ROOT/tools/cores/openrct2/emuvo.py" "$src" >&2 || { echo "!! openrct2: patch did not apply" >&2; return 1; }
      cmake -S "$ROOT/tools/cores/openrct2" -B "$src/build-emuvo" "${tc[@]}" -DANDROID_STL=c++_static -DORCT2_ROOT="$src" \
        -DEMUVO_SDL2_PREFIX="$dp" -DEMUVO_VCPKG_PREFIX="$src/vcpkg_installed/arm64-android-api23" >&2 || return 1
      find "$src/build-emuvo" -name "libopenrct2*.so" -type f -delete 2>/dev/null
      cmake --build "$src/build-emuvo" --target openrct2-ui --parallel 4 >&2 || return 1
      so=$(find "$src/build-emuvo" -name "libopenrct2-ui.so" -type f | head -1)
      [ -n "$so" ] || return 1 ;;
    openttd)
      # (Dev 2026-12-20, PC engines) Transport Tycoon: OpenTTD 14.1 (GPL-2.0), its last release on SDL2 (15.x needs
      # SDL3, whose Java has the same package as the SDL2 in core_pcsdl). Host tools (strgen, settingsgen) built for the
      # Mac first (OPTION_TOOLS_ONLY), then the game for Android against SDL 2.30.10 and liblzma (xz 5.8.5) from
      # source, zlib from the NDK; no PNG / FreeType / ICU / curl (sprite fonts, no online content). The game's own
      # runtime files (lang, baseset, ai, game, scripts) go with it; the base graphics (OpenGFX or the original
      # game's files) are the player's. FMT_CONSTEVAL empty: its bundled fmt 10.2 trips over newer clang's consteval
      # checks (w566).
      [ "$ABI" = arm64-v8a ] || { echo "!! openttd: arm64-v8a only for now" >&2; return 1; }
      local dp="$src/emuvo-deps" ds="$src/emuvo-deps-src"
      local tc=(-DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release -G Ninja)
      mkdir -p "$ds"
      if [ ! -f "$dp/lib/libSDL2.so" ]; then
        [ -d "$ds/SDL" ] || git clone -q --depth 1 --branch release-2.30.10 https://github.com/libsdl-org/SDL "$ds/SDL" >&2 || return 1
        cmake -S "$ds/SDL" -B "$ds/SDL/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TEST=OFF >&2 \
          && cmake --build "$ds/SDL/build-a" --target install --parallel 4 >&2 || return 1
      fi
      if [ ! -f "$ds/xz/build-a/liblzma.a" ]; then
        [ -d "$ds/xz" ] || git clone -q --depth 1 --branch v5.8.5 https://github.com/tukaani-project/xz "$ds/xz" >&2 || return 1
        cmake -S "$ds/xz" -B "$ds/xz/build-a" "${tc[@]}" -DBUILD_SHARED_LIBS=OFF -DCMAKE_POSITION_INDEPENDENT_CODE=ON >&2 \
          && cmake --build "$ds/xz/build-a" --target liblzma --parallel 4 >&2 || return 1
      fi
      git -C "$src" checkout -q -- CMakeLists.txt src/os/unix/unix_main.cpp src/network/core/host.cpp src/pathfinder/yapf/yapf_road.cpp src/ini.cpp
      python3 "$ROOT/tools/cores/openttd/emuvo.py" "$src" >&2 || { echo "!! openttd: patch did not apply" >&2; return 1; }
      if [ ! -x "$src/build-host/src/strgen/strgen" ] && [ -z "$(find "$src/build-host" -name strgen -type f -perm -u+x 2>/dev/null | head -1)" ]; then
        env -u CC -u CXX -u CFLAGS -u CXXFLAGS -u LDFLAGS cmake -S "$src" -B "$src/build-host" -G Ninja -DOPTION_TOOLS_ONLY=ON \
          -DCMAKE_BUILD_TYPE=Release "-DCMAKE_CXX_FLAGS=-DFMT_CONSTEVAL=" >&2 && env -u CC -u CXX cmake --build "$src/build-host" --target tools --parallel 4 >&2 || return 1
      fi
      cmake -S "$src" -B "$src/build-android" "${tc[@]}" -DANDROID_STL=c++_static -DHOST_BINARY_DIR="$src/build-host" \
        "-DCMAKE_CXX_FLAGS=-DFMT_CONSTEVAL=" \
        -DCMAKE_FIND_ROOT_PATH="$dp" -DSDL2_DIR="$dp/lib/cmake/SDL2" \
        -DLIBLZMA_INCLUDE_DIR="$ds/xz/src/liblzma/api" -DLIBLZMA_LIBRARY="$ds/xz/build-a/liblzma.a" \
        -DCMAKE_DISABLE_FIND_PACKAGE_PNG=ON -DCMAKE_DISABLE_FIND_PACKAGE_Freetype=ON -DCMAKE_DISABLE_FIND_PACKAGE_Fontconfig=ON \
        -DCMAKE_DISABLE_FIND_PACKAGE_ICU=ON -DCMAKE_DISABLE_FIND_PACKAGE_Harfbuzz=ON -DCMAKE_DISABLE_FIND_PACKAGE_LZO=ON \
        -DCMAKE_DISABLE_FIND_PACKAGE_CURL=ON -DCMAKE_DISABLE_FIND_PACKAGE_Fluidsynth=ON -DCMAKE_DISABLE_FIND_PACKAGE_Allegro=ON \
        -DCMAKE_DISABLE_FIND_PACKAGE_SDL=ON -DCMAKE_DISABLE_FIND_PACKAGE_OpenGL=ON -DCMAKE_DISABLE_FIND_PACKAGE_Grfcodec=ON \
        -DCMAKE_DISABLE_FIND_PACKAGE_Doxygen=ON -DCMAKE_DISABLE_FIND_PACKAGE_Iconv=ON >&2 || return 1
      find "$src/build-android" -maxdepth 1 -name "libopenttd.so" -type f -delete 2>/dev/null
      cmake --build "$src/build-android" --target openttd --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -maxdepth 2 -name libopenttd.so -type f | head -1)
      [ -n "$so" ] || return 1 ;;
    vanillaconquer)
      # (Dev 2026-12-20, PC engines) Command & Conquer (Tiberian Dawn) and Red Alert: Vanilla Conquer (GPL-3.0 with EA's
      # additional terms), SDL2 video + OpenAL sound. Dependencies from source into <src>/emuvo-deps: SDL 2.30.10 (the
      # one core_pcsdl carries) and OpenAL Soft 1.25.2 (LGPL, shared). tools/cores/vanillaconquer/emuvo.py: games as
      # shared libraries, paths = the game's folder. The game data (.MIX files) is the player's own.
      [ "$ABI" = arm64-v8a ] || { echo "!! vanillaconquer: arm64-v8a only for now" >&2; return 1; }
      local dp="$src/emuvo-deps" ds="$src/emuvo-deps-src" a
      local tc=(-DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release -G Ninja)
      mkdir -p "$ds"
      if [ ! -f "$dp/lib/libSDL2.so" ]; then
        [ -d "$ds/SDL" ] || git clone -q --depth 1 --branch release-2.30.10 https://github.com/libsdl-org/SDL "$ds/SDL" >&2 || return 1
        cmake -S "$ds/SDL" -B "$ds/SDL/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TEST=OFF >&2 \
          && cmake --build "$ds/SDL/build-a" --target install --parallel 4 >&2 || return 1
      fi
      if [ ! -f "$dp/lib/libopenal.so" ]; then
        [ -d "$ds/openal-soft" ] || git clone -q --depth 1 --branch 1.25.2 https://github.com/kcat/openal-soft "$ds/openal-soft" >&2 || return 1
        cmake -S "$ds/openal-soft" -B "$ds/openal-soft/build-a" "${tc[@]}" -DCMAKE_INSTALL_PREFIX="$dp" -DLIBTYPE=SHARED \
          -DALSOFT_UTILS=OFF -DALSOFT_EXAMPLES=OFF -DALSOFT_TESTS=OFF -DALSOFT_INSTALL_CONFIG=OFF -DALSOFT_INSTALL_HRTF_DATA=OFF \
          -DALSOFT_INSTALL_AMBDEC_PRESETS=OFF -DALSOFT_INSTALL_EXAMPLES=OFF -DALSOFT_INSTALL_UTILS=OFF >&2 \
          && cmake --build "$ds/openal-soft/build-a" --target install --parallel 4 >&2 || return 1
      fi
      git -C "$src" checkout -q -- CMakeLists.txt common/paths_posix.cpp
      python3 "$ROOT/tools/cores/vanillaconquer/emuvo.py" "$src" >&2 || { echo "!! vanillaconquer: patch did not apply" >&2; return 1; }
      cmake -S "$src" -B "$src/build-android" "${tc[@]}" -DANDROID_STL=c++_static -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
        -DBUILD_VANILLATD=ON -DBUILD_VANILLARA=ON -DBUILD_REMASTERTD=OFF -DBUILD_REMASTERRA=OFF -DNETWORKING=OFF -DBUILD_TOOLS=OFF \
        -DBUILD_TESTS=OFF -DSDL2=ON -DOPENAL=ON -DSDL2_LIBRARY="$dp/lib/libSDL2.so" -DSDL2_INCLUDE_DIR="$dp/include/SDL2" \
        -DSDL2_SDLMAIN_LIBRARY="$(ls "$dp"/lib/libSDL2main.a 2>/dev/null || echo "$dp/lib/libSDL2.so")" \
        -DOPENAL_LIBRARY="$dp/lib/libopenal.so" -DOPENAL_INCLUDE_DIR="$dp/include/AL" >&2 || return 1
      find "$src/build-android" -iname "libvanilla*.so" -type f -delete
      cmake --build "$src/build-android" --target VanillaTD VanillaRA --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -iname libvanillatd.so -type f | head -1)
      [ -n "$so" ] || return 1 ;;
    openlara)
      # (Dev 2026-12-20, PC engines) Tomb Raider 1-3: OpenLara (BSD-2), its SDL2 front end (GLES 2) built with ndk-build
      # against SDL 2.30.10 from libsdl-org's release source; tools/cores/openlara: Android.mk + emuvo.py (game folder
      # from EMUVO_GAME_DIR, touch controls, Back = Escape). The game data is the player's own.
      [ "$ABI" = arm64-v8a ] || { echo "!! openlara: arm64-v8a only for now" >&2; return 1; }
      local ej="$src/emuvo/jni"
      mkdir -p "$ej" "$src/emuvo/inc"
      if [ "$(git -C "$ej/SDL2" describe --tags 2>/dev/null)" != "release-2.30.10" ]; then
        rm -rf "$ej/SDL2"; git clone -q --depth 1 --branch release-2.30.10 https://github.com/libsdl-org/SDL "$ej/SDL2" >&2 || return 1
      fi
      ln -sfn ../jni/SDL2/include "$src/emuvo/inc/SDL2"
      cp "$ROOT/tools/cores/openlara/Android.mk" "$ej/Android.mk"
      git -C "$src" checkout -q -- src/platform/sdl2/main.cpp
      python3 "$ROOT/tools/cores/openlara/emuvo.py" "$src" >&2 || { echo "!! openlara: patch did not apply" >&2; return 1; }
      rm -rf "$src/emuvo/libs" "$src/emuvo/obj"
      "$NDK/ndk-build" -C "$src/emuvo" NDK_PROJECT_PATH="$src/emuvo" APP_BUILD_SCRIPT="$ej/Android.mk" \
        NDK_APPLICATION_MK="$ROOT/tools/cores/fheroes2/Application.mk" APP_ABI=$ABI APP_PLATFORM=android-$API -j4 >&2 || return 1
      so="$src/emuvo/libs/$ABI/libopenlara_libretro_android.so"
      [ -f "$so" ] || return 1 ;;
    tic80)
      # (Dev 2026-12-20, PC engines) TIC-80 (MIT): its libretro core from the upstream CMake (no SDL / Sokol front end,
      # no editors / SURF / player; all script languages except Ruby, whose mruby build needs a host Ruby + rake)
      cmake -S "$src" -B "$src/build-android" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
        -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release -DBUILD_LIBRETRO=ON -DBUILD_SDL=OFF -DBUILD_SOKOL=OFF \
        -DBUILD_PLAYER=OFF -DBUILD_EDITORS=OFF -DBUILD_SURF=OFF -DBUILD_TOOLS=OFF -DBUILD_WITH_RUBY=OFF -DBUILD_STATIC=ON \
        -DCMAKE_POLICY_VERSION_MINIMUM=3.5 >&2 || return 1
      find "$src/build-android" -name "tic80_libretro*.so" -type f -delete 2>/dev/null
      cmake --build "$src/build-android" --target tic80_libretro --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name "tic80_libretro*.so" -type f | head -1) ;;
    boom3)
      # (Dev 2026-12-20, PC engines) Doom 3 / RoE: boom3 = dhewm3 1.5.5 as a libretro core (GPL-3.0), its own
      # makefile's android target, OpenGL ES 3 (LibretroDroid gives a GLES 3 context), the NDK's clang
      make -C "$src/neo" platform=android-arm64 GLES_VER=3 ANDROID_NDK_LLVM="$(echo "$NDK"/toolchains/llvm/prebuilt/*)" \
        -j"$(nproc)" >&2 || return 1
      so="$src/neo/boom3_libretro_android.so" ;;
    prboom|tyrquake)
      # (Dev 2026-12-20, PC engines) Doom (PrBoom) and Quake (TyrQuake) libretro cores, ndk-build as upstream; started
      # from the PC category when a PC game's folder is that engine's game (PcEngines); the game data is the player's
      if [ "$name" = tyrquake ]; then
        git -C "$src" checkout -q -- common/host.c
        python3 "$ROOT/tools/cores/tyrquake/emuvo.py" "$src" >&2 || { echo "!! tyrquake: patch did not apply" >&2; return 1; }
      fi
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    eka2l1)
      # (Dev 2026-12-20, mobile systems) N-Gage, N-Gage 2.0, Symbian S60: EKA2L1's Android native library (native-lib,
      # from the repo root CMake as its gradle build configures it: no tools, no tests, no Vulkan backend, C++20);
      # the player's device firmware (ROM / RPKG) is never shipped; the asset folders its build stages go with it
      [ "$ABI" = arm64-v8a ] || { echo "!! eka2l1: arm64-v8a only for now" >&2; return 1; }
      cmake -S "$src" -B "$src/build-android" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
        -DANDROID_PLATFORM=android-23 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_FLAGS=-std=c++20 \
        -DEKA2L1_BUILD_TOOLS=OFF -DEKA2L1_BUILD_TESTS=OFF -DEKA2L1_BUILD_VULKAN_BACKEND=OFF -DCMAKE_CXX_SCAN_FOR_MODULES=OFF >&2 || return 1
      find "$src/build-android" -name "libnative-lib.so" -type f -delete 2>/dev/null
      cmake --build "$src/build-android" --target native-lib --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name "libnative-lib.so" -type f | head -1) ;;
    np2kai)
      # (Dev 2026-12-20, retro computers) NEC PC-98: NP2kai's libretro core (ndk-build, jni/) without fmgen
      # (tools/cores/np2kai/no-fmgen.py); the player's BIOS / font in <system>/np2kai
      git -C "$src" checkout -q -- .
      python3 "$ROOT/tools/cores/np2kai/no-fmgen.py" "$src" >&2 || { echo "!! np2kai: no-fmgen did not apply" >&2; return 1; }
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    minivmac)
      # (Dev 2026-12-20, retro computers) Classic Macintosh: Mini vMac's libretro core (Mac II), ndk-build as upstream;
      # no ROM shipped (the player's MacII.ROM in <system>)
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    hatari)
      # (Dev 2026-12-20, retro computers) Atari ST / STE: Hatari's libretro core as its Android CI builds it (CMake,
      # libretro only, static zlib) but WITHOUT capsimage (the IPF library's licence does not allow commercial use:
      # no .ipf disks), and with EmuTOS (GPL-2.0+, a free TOS) built in for players without their own tos.img
      git -C "$src" checkout -q -- .
      local et="$WORK/../emutos" ez=emutos-256k-1.4.zip
      mkdir -p "$et"
      if [ ! -f "$et/etos256us.img" ]; then
        curl -fsSL -o "$et/$ez" "https://downloads.sourceforge.net/project/emutos/emutos/1.4/$ez" >&2 || { echo "!! hatari: EmuTOS download failed" >&2; return 1; }
        (cd "$et" && unzip -o -j -q "$ez" "*/etos256us.img") >&2 || return 1
        shasum -a 256 "$et/$ez" "$et/etos256us.img" >&2
      fi
      python3 "$ROOT/tools/cores/hatari/emutos.py" "$src" "$et/etos256us.img" >&2 || { echo "!! hatari: EmuTOS patch did not apply" >&2; return 1; }
      cmake -S "$src" -B "$src/build-android" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
        -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release -DENABLE_LIBRETRO=ON -DENABLE_HATARI=OFF -DENABLE_TOOLS=OFF \
        -DENABLE_STATIC_ZLIB=ON -DENABLE_STATIC_CAPSIMAGE=OFF -DCMAKE_DISABLE_FIND_PACKAGE_CapsImage=ON \
        -DCMAKE_DISABLE_FIND_PACKAGE_PortMidi=ON -DCMAKE_DISABLE_FIND_PACKAGE_Udev=ON >&2 || return 1
      find "$src/build-android" -name "hatari_libretro*.so" -type f -delete 2>/dev/null
      cmake --build "$src/build-android" --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name "hatari_libretro*.so" -type f | head -1) ;;
    armsx3)
      # (Dev 2026-12-20) PlayStation 3: ARMSX3's core as its android/configure.sh configures it (from the repo root,
      # arm64, API 33, Release, LLVM from the pinned submodule built in-tree and linked statically, no SDL / Discord /
      # FAudio / gamemode, bundled libusb / curl / OpenCV / FFmpeg, LTO off), then stripped. The librashader upscaler
      # is dlopen()ed at runtime by the core and not built here (no Rust toolchain on the runner).
      [ "$ABI" = arm64-v8a ] || { echo "!! armsx3: arm64-v8a only" >&2; return 1; }
      # (w518) the core includes librashader's header-only runtime loader (include/librashader_ld.h, dlopen at run
      # time; nothing linked): its include folder, as the port's README asks (3rdparty/librashader), pinned
      local lr="$src/3rdparty/librashader" lrc=9d0116f86aadb866b0275b19a9fe48ee29b165e7
      if [ "$(git -C "$lr" rev-parse HEAD 2>/dev/null)" != "$lrc" ]; then
        rm -rf "$lr"; git init -q "$lr" && git -C "$lr" fetch -q --depth 1 https://github.com/SnowflakePowered/librashader "$lrc" >&2 \
          && git -C "$lr" checkout -q FETCH_HEAD >&2 || return 1
      fi
      cmake -S "$src" -B "$src/build-android" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
        -DANDROID_PLATFORM=android-33 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
        -DUSE_NATIVE_INSTRUCTIONS=OFF -DUSE_SDL=OFF -DUSE_SYSTEM_SDL=OFF -DUSE_GAMEMODE=OFF \
        -DUSE_SYSTEM_LIBUSB=OFF -DUSE_SYSTEM_CURL=OFF -DUSE_SYSTEM_OPENCV=OFF -DUSE_SYSTEM_FFMPEG=OFF -DUSE_SYSTEM_ZLIB=ON \
        -DUSE_DISCORD_RPC=OFF -DUSE_FAUDIO=OFF -DUSE_LIBEVDEV=OFF \
        -DWITH_LLVM=ON -DBUILD_LLVM=ON -DSTATIC_LINK_LLVM=ON -DUSE_LTO=OFF -DASMJIT_NO_SHM_OPEN=ON \
        -DCMAKE_CXX_SCAN_FOR_MODULES=OFF >&2 || return 1
      # (w517: CMake 4's C++ module scanning left the SPU codegen step @...modmap arguments to files that do not exist)
      find "$src/build-android" -name "libarmsx3-core.so" -type f -delete 2>/dev/null
      cmake --build "$src/build-android" --target armsx3-core --parallel 4 >&2 || return 1
      so=$(find "$src/build-android" -name "libarmsx3-core.so" -type f | head -1)
      [ -n "$so" ] && "$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-strip" --strip-unneeded "$so"
      # the port's small JNI glue (libarmsx3-jni: Java_com_armsx3_core_ARMSX3_* forwarding to the core's _armsx3_*
      # entry points, which it dlopen()s by path), with libadrenotools (BSD-2, pinned) as the port's README asks;
      # only its own target (the screensavers in that folder are not built)
      local cpp="$src/android/armsx3-ui/app/src/main/cpp" adr=8fae8ce254dfc1344527e05301e43f37dea2df80
      if [ "$(git -C "$cpp/libadrenotools" rev-parse HEAD 2>/dev/null)" != "$adr" ]; then
        rm -rf "$cpp/libadrenotools"
        git clone -q https://github.com/bylaws/libadrenotools.git "$cpp/libadrenotools" >&2 || return 1
        git -C "$cpp/libadrenotools" checkout -q "$adr" >&2 || return 1
        git -C "$cpp/libadrenotools" submodule update -q --init --recursive --depth 1 >&2 || return 1
      fi
      cmake -S "$cpp" -B "$src/build-jni" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI \
        -DANDROID_PLATFORM=android-33 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release >&2 || return 1
      cmake --build "$src/build-jni" --target armsx3-jni --parallel 4 >&2 || return 1
      [ -f "$src/build-jni/libarmsx3-jni.so" ] || { echo "!! armsx3: JNI glue not built" >&2; return 1; } ;;
    vita3k)
      # (Dev 2026-12-20) PS Vita: configured as the port's CI does for Android: CMake's own Android support
      # (CMAKE_SYSTEM_NAME=Android, ANDROID_NDK_HOME) and vcpkg (its cmake/vcpkg_android.cmake chains the NDK
      # toolchain), which builds the port's libraries from vcpkg.json (Boost headers, OpenSSL, curl, zlib) for
      # arm64-android. vcpkg is kept next to the core sources, its built packages in a binary cache there.
      # API 28, flexible page sizes, the libretro target only; data, shaders and icons are compiled into the core.
      git -C "$src" checkout -q -- tools   # upstream first (the cached checkout may hold the earlier patch)
      python3 "$ROOT/tools/cores/vita3k/py39.py" "$src" >&2 || { echo "!! vita3k: patch did not apply" >&2; return 1; }
      local vc="$WORK/../vcpkg"
      if [ ! -x "$vc/vcpkg" ]; then
        [ -d "$vc/.git" ] || git clone -q https://github.com/microsoft/vcpkg.git "$vc" >&2 || return 1
        "$vc/bootstrap-vcpkg.sh" -disableMetrics >&2 || return 1
      fi
      git -C "$vc" fetch -q origin >&2 || true
      mkdir -p "$WORK/../vcpkg-bincache"
      # (a build dir configured before vcpkg, w497/w498, cannot switch to it)
      grep -qs "vcpkg" "$src/build-android/CMakeCache.txt" || rm -rf "$src/build-android"
      # (w499) vcpkg's OpenSSL port asks the host for pkg-config, which this Mac does not have (no Homebrew):
      # a stand-in that answers its version and finds no host packages (the Android libraries are vcpkg's own)
      local ht="$WORK/../host-tools"; mkdir -p "$ht"
      printf '#!/bin/sh\ncase "$1" in --version) echo 0.29.2 ;; --exists|--atleast-pkgconfig-version) exit 1 ;; esac\nexit 0\n' > "$ht/pkg-config"
      chmod +x "$ht/pkg-config"
      PATH="$ht:$PATH" ANDROID_NDK_HOME="$NDK" VCPKG_ROOT="$vc" VCPKG_DEFAULT_BINARY_CACHE="$WORK/../vcpkg-bincache" VCPKG_MAX_CONCURRENCY=4 \
        cmake -S "$src" -B "$src/build-android" -G Ninja -DCMAKE_SYSTEM_NAME=Android -DANDROID_ABI=$ABI \
        -DANDROID_PLATFORM=android-28 -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release -DBUILD_LIBRETRO=ON >&2 || return 1
      find "$src/build-android" -name "vita3k_libretro*.so" -type f -delete 2>/dev/null
      cmake --build "$src/build-android" --target vita3k_libretro --parallel >&2 || return 1
      so=$(find "$src/build-android" -name "vita3k_libretro*.so" -type f | head -1) ;;
    azahar)
      # (Dev 2026-12-20) Nintendo 3DS: Azahar's libretro target as its CI builds it for Android (static libc++),
      # OpenGL ES only (no Vulkan renderer: LibretroDroid gives the core a GLES 3 context), no built-in key blob
      # (Nintendo's keys are never shipped: decrypted games, or the player's own keys.txt), no tests, warnings
      # not errors (newer NDK than its CI). Compiled for API 21 as its CI does (w488: its libretro code takes the XSI
      # strerror_r, which bionic gives below API 23 only); the app starts 3DS games on Android 9+ (GameLauncher).
      so=$(CORE_API=21 cmake_core "$src" "azahar_libretro*.so" -DENABLE_LIBRETRO=ON -DENABLE_BUILTIN_KEYBLOB=OFF \
        -DENABLE_VULKAN=OFF -DENABLE_OPENGL=ON -DENABLE_TESTS=OFF -DCITRA_WARNINGS_AS_ERRORS=OFF -DENABLE_LTO=OFF \
        -DANDROID_STL=c++_static) ;;
    mame_compact)
      build_mame_compact "$src" || return 1
      # (GENIE on a Mac host names the Android library .dylib; it is an arm64 ELF like any other)
      so=$(find "$src" -maxdepth 1 \( -name "*_libretro_android.so" -o -name "*_libretro_android.dylib" \) | head -1) ;;
    box64)
      # PC games prototype (docs/pc-emulator-research.md): Box64 built for Android (bionic) with
      # its ARM64 dynarec; it is a program, not a library, shipped as libbox64.so in core_pc's
      # jniLibs so Android installs it where an app may start programs
      git -C "$src" checkout -q -- .   # the cached checkout may hold earlier edits: upstream first
      python3 "$ROOT/tools/cores/box64/android-syscalls.py" "$src" >&2 || { echo "!! box64: patch did not apply" >&2; return 1; }
      local b
      b=$(CORE_API=28 cmake_core "$src" "box64" -DANDROID=1 -DARM_DYNAREC=ON -DBAD_SIGNAL=ON \
        -DNOGIT=ON -DCMAKE_BUILD_TYPE=RelWithDebInfo)
      [ -n "$b" ] && [ -f "$b" ] || { echo "!! box64: program not built" >&2; return 1; }
      cp "$b" "$OUT/libbox64.so"
      "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-debug "$OUT/libbox64.so"
      cp "$src/LICENSE" "$OUT/box64-LICENSE" 2>/dev/null || true
      ls -la "$OUT/libbox64.so" >&2
      return 0 ;;
    dosbox_pure)
      # its own jni/Android.mk (arm64 dynarec); one ABI
      so=$(ndk_core "$src/jni" "libretro.so") ;;
    ppsspp)
      # PSP: only PPSSPP's own Android engine (the libretro core is no longer used)
      build_ppsspp_engine "$src" || return 1
      return 0 ;;
    play_engine)
      # PS2: Play!'s own Android engine (the libretro core "play" stays in the module as fallback)
      build_play_engine "$src" || return 1
      return 0 ;;
    dolphin_engine)
      # GameCube/Wii: Dolphin's own Android engine (the only one: B1, night 6)
      build_dolphin_engine "$src" || return 1
      return 0 ;;
    flycast_engine)
      # Dreamcast: Flycast's own Android engine (the only one: B1, night 6)
      build_flycast_engine "$src" || return 1
      return 0 ;;
    mupen64plus_next_gles3)
      # Emuvo (licence split, docs/n64-engine.md): GLideN64 only, and nothing under
      # GPL-3.0 / LGPL-3.0 next to GLideN64 (GPL-2.0 only) in the N64 process: no xBRZ (our
      # stand-in header, TextureFilters_xbrz.cpp left out), no ParaLLEl-RSP (it links GNU
      # Lightning statically: HAVE_PARALLEL_RSP=0), no ParaLLEl-RDP (Vulkan; not on most phones'
      # drivers: HAVE_PARALLEL_RDP=0), no Angrylion (no licence header: HAVE_THR_AL=0).
      local MB="$ROOT/tools/cores/mupen64/mb"
      # the cached checkout may hold earlier Emuvo edits: back to the pinned commit first
      git -C "$src" checkout -q -- . && git -C "$src" clean -fdq
      cp "$MB/TextureFilters_xbrz.h" "$src/GLideN64/src/GLideNHQ/TextureFilters_xbrz.h"
      if ! grep -q "Emuvo: no xBRZ" "$src/libretro/jni/Android.mk"; then
        awk -v ins="$MB/android-mk.patch.txt" '{ print } /^include \$\(ROOT_DIR\)\/Makefile.common/ { while ((getline l < ins) > 0) print l }' \
          "$src/libretro/jni/Android.mk" > "$src/libretro/jni/Android.mk.mb" && mv "$src/libretro/jni/Android.mk.mb" "$src/libretro/jni/Android.mk"
      fi
      grep -q "Emuvo: no xBRZ" "$src/libretro/jni/Android.mk" || { echo "!! mupen64: Android.mk insert did not apply" >&2; return 1; }
      # (the asm offsets header is made with llvm-strings: Android.mk names the Linux NDK's copy)
      local strs; strs=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strings)
      so=$(ndk_core "$src/libretro/jni" "libretro.so" GLES3=1 HAVE_THR_AL=0 HAVE_PARALLEL_RSP=0 HAVE_PARALLEL_RDP=0 STRINGS="$strs") || return 1
      # none of the left-out code may be in the library
      if "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-nm -D --defined-only "$so" 2>/dev/null | grep -qE "xbrz|jit_new_state|angrylion"; then
        echo "!! mupen64: xBRZ, Lightning or Angrylion code still in $so" >&2; return 1
      fi
      # ParaLLEl-RDP loads Vulkan by name (volk): no such name may be in the library
      if "$strs" "$so" | grep -qE "vkCreateShaderModule|parallel-rdp-upscaling"; then
        echo "!! mupen64: ParaLLEl-RDP still in $so" >&2; return 1
      fi ;;
    swanstation)
      # PS1's second engine (Ps1Engine). LibretroDroid answers GET_PREFERRED_HW_RENDER with
      # OPENGLES3 and accepts any context in SET_HW_RENDER; SwanStation counted only OPENGLES2 /
      # OPENGLES_VERSION as "prefers GLES" and then asked for desktop OpenGL first, which
      # LibretroDroid granted on its OpenGL ES surface (desktop GLSL on GLES: nothing drawn).
      # Emuvo patch: OPENGLES3 counts as GLES too.
      git -C "$src" checkout -q -- .   # the cached checkout may hold earlier edits: upstream first
      sed -i.bak 's/(preferred_renderer == RETRO_HW_CONTEXT_OPENGLES2 || preferred_renderer == RETRO_HW_CONTEXT_OPENGLES_VERSION)/(preferred_renderer == RETRO_HW_CONTEXT_OPENGLES2 || preferred_renderer == RETRO_HW_CONTEXT_OPENGLES3 || preferred_renderer == RETRO_HW_CONTEXT_OPENGLES_VERSION)/' \
        "$src/src/libretro/libretro_host_interface.cpp" && rm -f "$src/src/libretro/libretro_host_interface.cpp.bak"
      grep -q "RETRO_HW_CONTEXT_OPENGLES3 || preferred_renderer" "$src/src/libretro/libretro_host_interface.cpp" \
        || { echo "!! swanstation: GLES patch did not apply" >&2; return 1; }
      so=$(CORE_API=24 cmake_core "$src" "swanstation_libretro*.so" -DANDROID_STL=c++_static) ;;
    melondsds)
      # Android 7+: melonDS's network code uses getifaddrs (API 24); the app says so on Android 6
      # OpenGL off explicitly: this melonDS has no OpenGL ES ("melonDS does not support OpenGL ES
      # yet"); the CI's cached build dir once had it on (2026-12-01) and would keep it otherwise
      # (32-bit ARM: melonDS has no ARMv7 JIT backend, its interpreter only)
      local mjit=""; [ "$ABI" = armeabi-v7a ] && mjit="-DENABLE_JIT=OFF"
      so=$(CORE_API=24 cmake_core "$src" "melondsds_libretro*.so" -DENABLE_OPENGL=OFF -DOPENGL_PROFILE=OpenGLES3 -DANDROID_STL=c++_static $mjit) ;;
    play)
      # Play! puts its data under getenv("EXTERNAL_STORAGE") (/sdcard), which apps cannot write
      # on current Android: use the libretro system directory instead (aborted on start otherwise)
      # (sed -i.bak: works with GNU and BSD/macOS sed)
      sed -i.bak 's|Framework::PathUtils::SetFilesDirPath(getenv("EXTERNAL_STORAGE"));|{ const char* mbDir = nullptr; if(g_environ_cb \&\& g_environ_cb(RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY, \&mbDir) \&\& mbDir) Framework::PathUtils::SetFilesDirPath(mbDir); else Framework::PathUtils::SetFilesDirPath(getenv("EXTERNAL_STORAGE")); }|' \
        "$src/Source/ui_libretro/main_libretro.cpp" && rm -f "$src/Source/ui_libretro/main_libretro.cpp.bak"
      grep -q mbDir "$src/Source/ui_libretro/main_libretro.cpp" || { echo "!! play: data dir patch did not apply" >&2; return 1; }
      # The PS2 thread attaches itself to Java (PS2VM.cpp, __ANDROID__), but only Play!'s own app
      # sets the JavaVM (ui_android JNI_OnLoad): in a libretro frontend it stays null and the game
      # crashes at start (SIGSEGV in CJavaVM::AttachCurrentThread). The app runs System.load on
      # this core before the game, so this JNI_OnLoad gives it the VM.
      grep -q mbJniOnLoad "$src/Source/ui_libretro/main_libretro.cpp" || cat >> "$src/Source/ui_libretro/main_libretro.cpp" <<'EOF'

#ifdef __ANDROID__
#include <jni.h>
#include "android/JavaVM.h"
/* mbJniOnLoad (Emuvo) */
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*)
{
	Framework::CJavaVM::SetJavaVM(vm);
	return JNI_VERSION_1_6;
}
#endif
EOF
      # (Dev 2026-12-21) Namco System 246/256 sets through Play!'s own ArcadeUtils (tools/cores/play/arcade.py)
      python3 "$ROOT/tools/cores/play/arcade.py" "$src" >&2 || { echo "!! play: arcade patch did not apply" >&2; return 1; }
      so=$(cmake_core "$src" "play_libretro*.so" -DBUILD_LIBRETRO_CORE=yes -DBUILD_PLAY=off -DBUILD_TESTS=off \
        -DANDROID_STL=c++_static -DANDROID_TOOLCHAIN=clang) ;;
    armsx2)
      # PS2: ARMSX2's libretro core (pcsx2-libretro) with its Vulkan renderer, run by Emuvo's
      # own Vulkan frontend libmbps2.so (tools/ps2front). ARMSX2's script builds its static Android
      # dependencies (png, jpeg, zstd, lz4, webp, SDL3, freetype, plutosvg, curl without TLS,
      # libpcap, shaderc) into a prefix; API 28 is its minimum.
      # (2026-12-28) kept by that script's own content: an update of ARMSX2 that does not touch it builds them once
      local deps="$WORK/armsx2-deps-$(git -C "$src" hash-object .github/workflows/scripts/android/build-dependencies.sh | cut -c1-12)"
      if [ ! -e "$deps" ] && [ -d "$WORK/armsx2-deps-378e6bce00345886eb3f42851f8d8c8e7c29a99f" ] && [ "${deps##*-}" = 3d1ddf2dddd1 ]; then
        ln -s armsx2-deps-378e6bce00345886eb3f42851f8d8c8e7c29a99f "$deps"
      fi
      if [ ! -f "$deps/lib/libshaderc_combined.a" ]; then
        rm -rf "$deps" "$WORK/armsx2-depsbuild"; mkdir -p "$deps" "$WORK/armsx2-depsbuild"
        (cd "$WORK/armsx2-depsbuild" && ANDROID_NDK="$NDK" ANDROID_ABI=$ABI ANDROID_API=28 \
          bash "$src/.github/workflows/scripts/android/build-dependencies.sh" "$deps") >&2 \
          || { echo "!! armsx2: dependencies did not build" >&2; return 1; }
      fi
      # Emuvo's settings file (folders, BIOS, speed settings) on top of the core's
      # every file the patch touches back to upstream first (the source dir is cached between runs)
      # shellcheck disable=SC2046
      git -C "$src" checkout -q -- $(sed -n 's|^+++ b/||p' "$ROOT/tools/cores/armsx2/armsx2-libretro-mb.patch")
      git -C "$src" apply "$ROOT/tools/cores/armsx2/armsx2-libretro-mb.patch" \
        || { echo "!! armsx2: armsx2-libretro-mb.patch did not apply" >&2; return 1; }
      # flags follow upstream's linux_build_libretro.yml (no Qt/SDL frontends, no X11/Wayland),
      # Release with LTO and -O3 like ARMSX2's own Android build (3.1 reads the page size, 4 or 16 KB, at run time); the OpenGL renderer stays built
      # (the Android sources need it) but the frontend only grants Vulkan
      # PGO as in ARMSX2's Play Store build (platforms/android/tools/build-play-aab.sh: -Parmsx2.pgo=
      # optimize with the profile it keeps in platforms/android/pgo, NDK 29): the profile recorded on
      # phones from ARMSX2's own core is applied to the same core sources here, with the flags its
      # Android BuildParameters.cmake uses (static functions keyed by file name, drift tolerated).
      # ARMSX2_PGO=off, or a build that fails with it, builds without (as before).
      local pgo="$src/platforms/android/pgo/armsx2.profdata" pflags="" plink=""
      if [ "${ARMSX2_PGO:-on}" != off ] && [ -f "$pgo" ]; then
        pflags="-fprofile-use=$pgo -mllvm -static-func-full-module-prefix=false -Wno-error=profile-instr-out-of-date -Wno-error=profile-instr-unprofiled -Wno-profile-instr-out-of-date -Wno-profile-instr-unprofiled -Wno-backend-plugin"
        plink="-fprofile-use=$pgo"
      fi
      armsx2_build() { # extra C/C++ flags, extra link flags
        rm -rf "$src/build-android"
        CORE_API=28 cmake_core "$src" "armsx2_libretro*.so" -DANDROID_STL=c++_static \
          -DCMAKE_PREFIX_PATH="$deps" -DCMAKE_FIND_ROOT_PATH="$deps" \
          -DENABLE_LIBRETRO=ON -DENABLE_QT_UI=OFF -DENABLE_SDL_FRONTEND=OFF -DENABLE_GSRUNNER=OFF \
          -DENABLE_TESTS=OFF -DENABLE_RECOMPILER_TEST_HOOKS=OFF -DENABLE_SETCAP=OFF -DUSE_BACKTRACE=OFF \
          -DX11_API=OFF -DWAYLAND_API=OFF -DUSE_VULKAN=ON -DCMAKE_DISABLE_PRECOMPILE_HEADERS=ON \
          -DCMAKE_INTERPROCEDURAL_OPTIMIZATION=ON -DLTO_PCSX2_CORE=ON \
          -DCMAKE_C_FLAGS="-O3 $1" -DCMAKE_CXX_FLAGS="-O3 $1" -DCMAKE_SHARED_LINKER_FLAGS="$2"
      }
      so=""
      if [ -n "$pflags" ]; then
        so=$(armsx2_build "$pflags" "$plink") || so=""
        if [ -n "$so" ]; then echo "armsx2: built with ARMSX2's PGO profile" >&2
        else echo "!! armsx2: the build with the PGO profile failed, building without" >&2; fi
      fi
      [ -n "$so" ] || so=$(armsx2_build "" "") ;;
    bsnes)
      # bsnes gives frames in 0RGB1555 and never sets a pixel format; LibretroDroid then reads
      # them as RGB565, which turns the colours wrong (red -> olive, white -> light cyan).
      # Convert each frame to RGB565 and tell the frontend so.
      git -C "$src" checkout -q -- .   # the cached checkout may hold earlier edits: upstream first
      python3 - "$src/bsnes/target-libretro" <<'PY' || { echo "!! bsnes: RGB565 patch did not apply" >&2; return 1; }
import sys, os
d = sys.argv[1]
lib = os.path.join(d, "libretro.cpp")
s = open(lib).read()
old = "\t/*retro_pixel_format fmt = RETRO_PIXEL_FORMAT_0RGB1555;"
assert old in s, "libretro.cpp"
s = s.replace(old, "\tretro_pixel_format mbFmt = RETRO_PIXEL_FORMAT_RGB565; // Emuvo\n"
              "\tif (!environ_cb(RETRO_ENVIRONMENT_SET_PIXEL_FORMAT, &mbFmt))\n\t\treturn false;\n" + old, 1)
open(lib, "w").write(s)
prog = os.path.join(d, "program.cpp")
s = open(prog).read()
old = "\tvideo_cb(data, width, height, pitch);\n}"
assert old in s, "program.cpp"
s = s.replace(old, """\t// Emuvo: 0RGB1555 -> RGB565 (the format set in retro_load_game)
\tstatic std::vector<uint16_t> mbRgb565;
\tif (mbRgb565.size() < (size_t)width * height) mbRgb565.resize((size_t)width * height);
\tconst uint16* mbSrc = data;
\tuint16_t* mbDst = mbRgb565.data();
\tfor (uint y = 0; y < height; y++) {
\t\tfor (uint x = 0; x < width; x++) {
\t\t\tuint16_t c = mbSrc[x];
\t\t\tmbDst[x] = ((c & 0x7FE0) << 1) | ((c >> 4) & 0x20) | (c & 0x1F);
\t\t}
\t\tmbSrc += pitch >> 1;
\t\tmbDst += width;
\t}
\tvideo_cb(mbRgb565.data(), width, height, width * sizeof(uint16_t));
}""", 1)
if "#include <vector>" not in s:
    s = "#include <vector>\n" + s
open(prog, "w").write(s)
# (owner 2026-12-17 00:40: SNES 35 FPS on the 32-bit TV) bsnes' own frame skip (fast PPU: the skipped frames' lines are
# not drawn, the game and its sound run whole) as a core option, «bsnes_frameskip» 0–3; Emuvo sets it on weak devices
s = open(lib).read()
old = '\tvariable = { "bsnes_ppu_deinterlace", nullptr };'
assert old in s, "libretro.cpp frameskip"
s = s.replace(old, '\tvariable = { "bsnes_frameskip", nullptr }; // Emuvo\n'
              '\tif (environ_cb(RETRO_ENVIRONMENT_GET_VARIABLE, &variable) && variable.value)\n'
              '\t\temulator->setFrameSkip(atoi(variable.value));\n\n' + old, 1)
old = '\t\t{ "bsnes_dsp_fast", "DSP Fast mode; ON|OFF" },'
assert old in s, "libretro.cpp frameskip def"
s = s.replace(old, '\t\t{ "bsnes_frameskip", "Frameskip; 0|1|2|3" },\n' + old, 1)
# upstream reads «bsnes_cpu_sfx_overclock» but defines «bsnes_sfx_overclock»: the SuperFX clock option never took
# effect (found 2026-12-17 for the owner's Yoshi's Island on the 32-bit TV)
old = 'variable = { "bsnes_cpu_sfx_overclock", nullptr };'
assert old in s, "libretro.cpp sfx name"
s = s.replace(old, 'variable = { "bsnes_sfx_overclock", nullptr }; // Emuvo: the defined name', 1)
open(lib, "w").write(s)
PY
      # 32-bit ARM (owner's MiTV 2026-12-16: SIGSEGV at the first frame): libco's arm.c context switch is ARM-mode
      # machine code kept as data, and clang called it with a direct Thumb-mode branch (its first word ran as Thumb:
      # "ldr r0,[r6,#124]" with r6=1 -> fault at 0x7d). The whole core in ARM mode: the call stays in ARM mode.
      # (libco's setjmp switch is no way out on Android: bionic aborts on its changed jmp_buf, "setjmp checksum")
      local armmode=""; [ "$ABI" = armeabi-v7a ] && armmode="LOCAL_ARM_MODE=arm -B"
      # 32-bit: -O3 (ndk-build's release default is -O2) — every frame counts on the weak boxes
      local opt=""; [ "$ABI" = armeabi-v7a ] && opt=" -O3 -fomit-frame-pointer"
      so=$(ndk_core "$src/bsnes/target-libretro/jni" "libretro.so" "APP_CPPFLAGS=-Wno-invalid-specialization$opt" $armmode) ;;
  esac
  if [ -z "$so" ] || [ ! -f "$so" ]; then
    echo "!! $name: library not found" >&2; return 1
  fi
  cp "$so" "$OUT/lib${name}_libretro_android.so"
  # debug info goes, the symbol table (function names) stays: the app build takes it out of the
  # library into the bundle (ndk.debugSymbolLevel 'SYMBOL_TABLE'), so Play's crash reports name
  # the functions of the cores, and the APKs stay as small as before
  "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-debug "$OUT/lib${name}_libretro_android.so"
  ls -la "$OUT/lib${name}_libretro_android.so" >&2
  case "$name" in
    ikemen)
      # (Dev 2026-12-20) its dependency libraries (SDL2, libxmp, FFmpeg LGPL shared) and the engine's own files (data,
      # font, external: scripts, shaders; not its icons), with the licences
      local dl="$src/build/android-deps/lib" x
      rm -rf "$OUT/ikemen-extra"; mkdir -p "$OUT/ikemen-extra/lib" "$OUT/ikemen-extra/assets" "$OUT/ikemen-extra/licences"
      for x in SDL2 xmp avutil_ik swresample_ik swscale_ik avcodec_ik avformat_ik avfilter_ik; do cp -L "$dl/lib$x.so" "$OUT/ikemen-extra/lib/" 2>/dev/null; done
      for x in data font external; do cp -R "$src/$x" "$OUT/ikemen-extra/assets/" 2>/dev/null; done
      rm -rf "$OUT/ikemen-extra/assets/external/icons"
      cp "$src/LICENCE.txt" "$OUT/ikemen-extra/licences/LICENSE-Ikemen-GO.txt"
      x=$(find "$src/build" -maxdepth 3 -name COPYING.LGPLv2.1 | head -1); [ -n "$x" ] && cp "$x" "$OUT/ikemen-extra/licences/LICENSE-FFmpeg-LGPL-2.1.txt"
      x=$(find "$src/build" -maxdepth 3 -path "*libxmp*" -name README | head -1); [ -n "$x" ] && cp "$x" "$OUT/ikemen-extra/licences/README-libxmp.txt"
      x=$(find "$src/build" -maxdepth 3 -path "*libvpx*" -name LICENSE | head -1); [ -n "$x" ] && cp "$x" "$OUT/ikemen-extra/licences/LICENSE-libvpx.txt" ;;
    krkrsdl2)
      # (Dev 2026-12-20) its SDL2 (2.30.10; used when the module has none yet) and the licences
      rm -rf "$OUT/krkrsdl2-extra"; mkdir -p "$OUT/krkrsdl2-extra/lib"
      cp "$(find "$src/build-android" -name libSDL2.so -type f | head -1)" "$OUT/krkrsdl2-extra/lib/" 2>/dev/null
      cp "$src/LICENSE" "$OUT/krkrsdl2-extra/LICENSE-krkrsdl2.txt"; cp "$src/external/krkrz/LICENSE" "$OUT/krkrsdl2-extra/LICENSE-krkrz.txt" 2>/dev/null ;;
    alephone)
      # (Dev 2026-12-21) OpenAL Soft (shared, LGPL) beside it (the scenario folders carry the engine's data files)
      rm -rf "$OUT/alephone-extra"; mkdir -p "$OUT/alephone-extra/libs"
      cp "$src/emuvo-deps/lib/libopenal.so" "$OUT/alephone-extra/libs/" || return 1
      cp "$src/COPYING" "$OUT/alephone-extra/LICENSE-AlephOne.txt" 2>/dev/null || true ;;
    love)
      # (Dev 2026-12-21) OpenAL Soft and mpg123 (shared, LGPL) beside liblove
      rm -rf "$OUT/love-extra"; mkdir -p "$OUT/love-extra/libs"
      cp "$src/love/src/libs/$ABI/libopenal.so" "$src/love/src/libs/$ABI/libmpg123.so" "$OUT/love-extra/libs/" || return 1
      cp "$src/love/src/jni/love/license.txt" "$OUT/love-extra/LICENSE-LOVE.txt" 2>/dev/null || true ;;
    vcmi)
      # (Dev 2026-12-21) SDL2 (shared) and VCMI's own data (config/, Mods/vcmi) as module assets (assets/vcmi)
      rm -rf "$OUT/vcmi-extra"; mkdir -p "$OUT/vcmi-extra/libs" "$OUT/vcmi-extra/assets/vcmi"
      cp "$src/emuvo-deps/lib/libSDL2.so" "$OUT/vcmi-extra/libs/"
      cp -R "$src/config" "$OUT/vcmi-extra/assets/vcmi/" && mkdir -p "$OUT/vcmi-extra/assets/vcmi/Mods" \
        && cp -R "$src/Mods/vcmi" "$OUT/vcmi-extra/assets/vcmi/Mods/" || return 1
      cp "$src/license.txt" "$OUT/vcmi-extra/LICENSE-VCMI.txt" 2>/dev/null || true
      cp "$src/AI/FuzzyLite/LICENSE" "$OUT/vcmi-extra/LICENSE-FuzzyLite.txt" 2>/dev/null || true ;;
    openxcom)
      # (Dev 2026-12-21) SDL2 (shared) and the engine's data (common/, standard/) as module assets (assets/openxcom)
      rm -rf "$OUT/openxcom-extra"; mkdir -p "$OUT/openxcom-extra/libs" "$OUT/openxcom-extra/assets/openxcom"
      cp "$src/emuvo-deps/lib/libSDL2.so" "$OUT/openxcom-extra/libs/"
      cp -R "$src/emuvo-deps-src/oxce/bin/common" "$src/emuvo-deps-src/oxce/bin/standard" "$OUT/openxcom-extra/assets/openxcom/"
      cp "$src/LICENSE" "$OUT/openxcom-extra/LICENSE-OpenXcom.txt" 2>/dev/null || true ;;
    ruffle)
      # (Dev 2026-12-21) the self-hosted Ruffle player (ruffle.js + its WebAssembly) and its licences
      rm -rf "$OUT/ruffle-extra"; mkdir -p "$OUT/ruffle-extra/assets/ruffle"
      cp -R "$src/web/packages/selfhosted/dist/." "$OUT/ruffle-extra/assets/ruffle/"
      cp "$src/LICENSE.md" "$OUT/ruffle-extra/LICENSE-Ruffle.txt" 2>/dev/null || cat "$src"/LICENSE* > "$OUT/ruffle-extra/LICENSE-Ruffle.txt" ;;
    openrct2)
      # (Dev 2026-12-21) libopenrct2.so, SDL2 for a module without one, and OpenRCT2's data as upstream's
      # scripts/prepare-android-assets lays it out (assets/openrct2/data + manifest.txt "path|size")
      local dd="$OUT/openrct2-extra/assets/openrct2/data" gx="$src/emuvo-deps-src/libsawyer/tools/gxc/build/gxc" x u
      rm -rf "$OUT/openrct2-extra"; mkdir -p "$OUT/openrct2-extra/lib" "$dd"
      cp "$(find "$src/build-emuvo" -name libopenrct2.so -type f | head -1)" "$OUT/openrct2-extra/lib/"
      cp "$src/emuvo-deps/lib/libSDL2.so" "$OUT/openrct2-extra/lib/" 2>/dev/null
      "$gx" build "$dd/g2.dat" "$src/resources/g2/sprites.json" >&2 && "$gx" build "$dd/palettes.dat" "$src/resources/palettes/sprites.json" >&2 \
        && "$gx" build "$dd/fonts.dat" "$src/resources/fonts/sprites.json" >&2 && "$gx" build "$dd/tracks.dat" "$src/resources/tracks/sprites.json" >&2 \
        || echo "!! openrct2: sprite files (gxc) failed" >&2
      for x in language shaders scenario_patches; do cp -R "$src/data/$x" "$dd/" 2>/dev/null; done
      cp "$src/distribution/changelog.txt" "$src/contributors.md" "$dd/" 2>/dev/null
      for x in objects:object title-sequences:sequence; do
        u=$(python3 -c "import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]]['url'])" "$src/assets.json" "${x%%:*}")
        mkdir -p "$dd/${x##*:}" && curl -fsSL "$u" -o "$OUT/openrct2-extra/dl.zip" && unzip -q -o "$OUT/openrct2-extra/dl.zip" -d "$dd/${x##*:}" >&2
        rm -f "$OUT/openrct2-extra/dl.zip"
      done
      (cd "$OUT/openrct2-extra/assets" && find openrct2 -type f ! -name manifest.txt | while IFS= read -r f; do printf '%s|%s\n' "$f" "$(wc -c < "$f" | tr -d ' ')"; done > openrct2/manifest.txt)
      cp "$src/licence.txt" "$OUT/openrct2-extra/LICENSE-OpenRCT2.txt" 2>/dev/null || cp "$src/LICENSE" "$OUT/openrct2-extra/LICENSE-OpenRCT2.txt" 2>/dev/null ;;
    openttd)
      # (Dev 2026-12-20) OpenTTD's own runtime files (built language files, its base set files, AI / game script
      # compatibility, scripts), its SDL2 for a module without one, the licence
      rm -rf "$OUT/openttd-extra"; mkdir -p "$OUT/openttd-extra/lib" "$OUT/openttd-extra/assets"
      local d
      for d in lang baseset ai game; do cp -R "$src/build-android/$d" "$OUT/openttd-extra/assets/" 2>/dev/null; done
      cp -R "$src/bin/scripts" "$OUT/openttd-extra/assets/" 2>/dev/null
      cp "$src/emuvo-deps/lib/libSDL2.so" "$OUT/openttd-extra/lib/" 2>/dev/null
      cp "$src/COPYING.md" "$OUT/openttd-extra/LICENSE-OpenTTD.txt" 2>/dev/null || cp "$src/COPYING" "$OUT/openttd-extra/LICENSE-OpenTTD.txt" ;;
    vanillaconquer)
      # (Dev 2026-12-20) Red Alert as a second library (libvanillara.so), OpenAL Soft, its SDL2, the licences
      rm -rf "$OUT/vanillaconquer-extra"; mkdir -p "$OUT/vanillaconquer-extra/lib"
      cp "$(find "$src/build-android" -iname libvanillara.so -type f | head -1)" "$OUT/vanillaconquer-extra/lib/libvanillara.so"
      cp "$src/emuvo-deps/lib/libopenal.so" "$src/emuvo-deps/lib/libSDL2.so" "$OUT/vanillaconquer-extra/lib/" 2>/dev/null
      cp "$src/License.txt" "$OUT/vanillaconquer-extra/LICENSE-VanillaConquer.txt"
      cp "$src/emuvo-deps-src/openal-soft/COPYING" "$OUT/vanillaconquer-extra/LICENSE-OpenAL-Soft.txt" 2>/dev/null ;;
    openlara)
      # (Dev 2026-12-20) the SDL2 it was built with (same release as fheroes2's; used when that one is missing)
      rm -rf "$OUT/openlara-extra"; mkdir -p "$OUT/openlara-extra/lib"
      cp "$src/emuvo/libs/$ABI/libSDL2.so" "$OUT/openlara-extra/lib/" 2>/dev/null; cp "$src/LICENSE" "$OUT/openlara-extra/LICENSE-OpenLara.txt" ;;
    fheroes2)
      # (Dev 2026-12-20) the SDL libraries built with it and the game's own data files (fheroes2 files/: data, lang,
      # timidity, and the free maps), for the SDL engines module
      rm -rf "$OUT/fheroes2-extra"; mkdir -p "$OUT/fheroes2-extra/lib" "$OUT/fheroes2-extra/assets/files"
      cp "$src/android/app/libs/$ABI/"lib{SDL2,SDL2_mixer}.so "$OUT/fheroes2-extra/lib/" 2>/dev/null
      for d in data lang timidity; do cp -R "$src/files/$d" "$OUT/fheroes2-extra/assets/files/" 2>/dev/null; done
      cp -R "$src/maps" "$OUT/fheroes2-extra/assets/maps" 2>/dev/null; cp "$src/LICENSE" "$OUT/fheroes2-extra/LICENSE-fheroes2.txt" ;;
    eka2l1)
      # (Dev 2026-12-20) the asset folders EKA2L1's build stages (resources, patch DLLs, compat, scripts) for core_symbian
      rm -rf "$OUT/eka2l1-assets"; mkdir -p "$OUT/eka2l1-assets"
      for d in resources patch compat scripts; do cp -R "$src/src/emu/android/app/src/main/assets/$d" "$OUT/eka2l1-assets/" 2>/dev/null; done ;;
    armsx3)
      # (Dev 2026-12-20) the port's JNI glue goes with the PS3 core into core_ps3 (place-cores.sh)
      cp "$src/build-jni/libarmsx3-jni.so" "$OUT/libarmsx3-jni.so"
      "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-unneeded "$OUT/libarmsx3-jni.so"
      cp "$src/LICENSE" "$OUT/armsx3-LICENSE.txt"
      git -C "$src" rev-parse HEAD > "$OUT/armsx3-commit.txt" ;;
    scummvm)
      # the engine data and themes ScummVM's libretro backend bundles (its make datafiles:
      # scummvm.zip with scummvm/extra and scummvm/theme), for the module's assets
      ( cd "$src/backends/platform/libretro" && rm -f scummvm.zip && make datafiles DEBUG_ALLOW_DIRTY_SUBMODULES=1 >&2 ) \
        || { echo "!! scummvm: datafiles failed" >&2; return 1; }
      # only the data whose origin allows it (tools/cores/scummvm/engine-data.py: ship / hold, a report)
      python3 "$ROOT/tools/cores/scummvm/engine-data.py" "$src/backends/platform/libretro/scummvm.zip" \
        "$OUT/scummvm-data.zip" "$OUT/scummvm-data.tsv" >&2 || { echo "!! scummvm: engine data sort failed" >&2; return 1; }
      ls -la "$OUT/scummvm-data.zip" >&2 ;;
    armsx2)
      # shaders, fonts and the game database the core reads from <system>/pcsx2/resources (the
      # game screen copies them there from the module's assets), with ARMSX2's GameDB overlay and
      # the game patches (widescreen / no-interlacing) PCSX2 keeps in patches.zip
      mkdir -p "$OUT/armsx2-resources"
      (cd "$src/bin/resources" && tar cf - --exclude=dx11 --exclude='Twemoji*' --exclude=icons --exclude=game_controller_db.txt .) \
        | (cd "$OUT/armsx2-resources" && tar xf -)
      if [ -f "$src/bin/resources-overlay/armsx2_overrides.yaml" ]; then cp "$src/bin/resources-overlay/armsx2_overrides.yaml" "$OUT/armsx2-resources/"; fi
      if [ -f "$src/platforms/android/app/src/main/assets/resources/patches.zip" ]; then
        cp "$src/platforms/android/app/src/main/assets/resources/patches.zip" "$OUT/armsx2-resources/"
      fi
      git -C "$src" rev-parse HEAD > "$OUT/armsx2-resources/.armsx2-commit"
      mkdir -p "$OUT/armsx2-resources/licenses"
      cp "$src/COPYING.GPLv3" "$OUT/armsx2-resources/licenses/"
      if [ -f "$src/bin/docs/ThirdPartyLicenses.html" ]; then cp "$src/bin/docs/ThirdPartyLicenses.html" "$OUT/armsx2-resources/licenses/"; fi ;;
  esac
}

# (owner 2026-12-15 «32 биттікпен де істейтін қыл»: his TV box runs 32-bit apps only) CORES_ABI=armeabi-v7a builds
# the same core for 32-bit ARM (pipeline.sh: job line ABI32=1). Set here, after the header and the build_* functions,
# so the arm64 cores' cache keys (tools/mac/core-key.sh) stay as they were.
ABI=${CORES_ABI:-$ABI}
# (32-bit stage 4, 2026-12-21) the arm64-only build arms rewritten for 32-bit ARM: tools/abi32/v7a-arms.sh
[ "$ABI" = armeabi-v7a ] && . "$ROOT/tools/abi32/v7a-arms.sh"
grep -v '^#' "$(dirname "$0")/cores.lock" | while read -r name repo commit license; do
  [ -z "$name" ] && continue
  build_one "$name" "$repo" "$commit"
done

#!/usr/bin/env bash
# Builds libmbarchive.so (arm64-v8a): libarchive + liblzma (xz) linked statically with the small
# JNI wrapper mbarchive.c. Used by the browser to open .rar and .7z downloads. Archives with a
# password go through 7-Zip (mbsevenzip.cpp, sevenzip-sources.txt).
# Requires: ANDROID_NDK_HOME, cmake, ninja, git.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
WORK="${ARCHIVE_WORK:-$ROOT/build/archive}"
OUT="${ARCHIVE_OUT:-$ROOT/build/archive-out}"
NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
TOOLCHAIN="$NDK/build/cmake/android.toolchain.cmake"
API=23   # the app's minSdk (Android 6), see tools/cores/build-cores.sh
# pinned sources (see NOTICE)
XZ_REPO=https://github.com/tukaani-project/xz.git;            XZ_COMMIT=d3e650e63c110e830fd5391e7f8b45df0b91d3da  # v5.8.4, 0BSD
LA_REPO=https://github.com/libarchive/libarchive.git;          LA_COMMIT=27cbc7827172698143e440801fc0ba39ccb4f1f5  # v3.8.9, BSD-2-Clause
PREFIX="$WORK/prefix"
mkdir -p "$WORK" "$OUT" "$PREFIX"

fetch() {
  local dir="$WORK/$1"
  [ -d "$dir/.git" ] || { git init -q "$dir"; git -C "$dir" remote add origin "$2"; }
  git -C "$dir" fetch -q --depth 1 origin "$3"
  git -C "$dir" checkout -q FETCH_HEAD
  git -C "$dir" reset -q --hard FETCH_HEAD   # files removed from the sources by an earlier run come back
}
# ARCHIVE_ABI=armeabi-v7a: the 32-bit ARM build (pipeline.sh ABI32=1)
ABI=${ARCHIVE_ABI:-arm64-v8a}
TGT=aarch64-linux-android; [ "$ABI" = armeabi-v7a ] && TGT=armv7a-linux-androideabi
common=(-G Ninja -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$PREFIX" -DBUILD_SHARED_LIBS=OFF
  -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DCMAKE_FIND_ROOT_PATH="$PREFIX")

# fresh build folders: a CMake cache of another API level kept functions Android 6 does not have
# (getgrgid_r, API 24: build 1126-0715-build7)
# (outside the sources: libarchive keeps its CMake modules in its own build/ folder)
rm -rf "$WORK/xz-build" "$WORK/libarchive-build" "$PREFIX"; mkdir -p "$PREFIX"
fetch xz "$XZ_REPO" "$XZ_COMMIT"
cmake -S "$WORK/xz" -B "$WORK/xz-build" "${common[@]}" -DXZ_NLS=OFF -DXZ_DOC=OFF -DXZ_TOOL_XZ=OFF \
  -DXZ_TOOL_XZDEC=OFF -DXZ_TOOL_LZMADEC=OFF -DXZ_TOOL_LZMAINFO=OFF -DXZ_TOOL_SCRIPTS=OFF -DXZ_TOOL_SYMLINKS=OFF \
  -DBUILD_TESTING=OFF >&2
cmake --build "$WORK/xz-build" --target install --parallel >&2

fetch libarchive "$LA_REPO" "$LA_COMMIT"
cmake -S "$WORK/libarchive" -B "$WORK/libarchive-build" "${common[@]}" \
  -DENABLE_LZMA=ON -DLIBLZMA_INCLUDE_DIR="$PREFIX/include" -DLIBLZMA_LIBRARY="$PREFIX/lib/liblzma.a" \
  -DENABLE_ZLIB=ON -DENABLE_BZip2=OFF -DENABLE_ZSTD=OFF -DENABLE_LZ4=OFF -DENABLE_LZO=OFF -DENABLE_LIBB2=OFF \
  -DENABLE_OPENSSL=OFF -DENABLE_MBEDTLS=OFF -DENABLE_NETTLE=OFF -DENABLE_CNG=OFF -DENABLE_LIBXML2=OFF \
  -DENABLE_EXPAT=OFF -DENABLE_PCREPOSIX=OFF -DENABLE_PCRE2POSIX=OFF -DENABLE_LIBGCC=OFF -DENABLE_ICONV=OFF \
  -DENABLE_ACL=OFF -DENABLE_XATTR=OFF -DENABLE_TAR=OFF -DENABLE_CPIO=OFF -DENABLE_CAT=OFF -DENABLE_UNZIP=OFF \
  -DENABLE_TEST=OFF -DENABLE_INSTALL=ON -DHAVE_GETGRGID_R=OFF -DHAVE_GETPWUID_R=OFF -DHAVE_GETGRNAM_R=OFF -DHAVE_GETPWNAM_R=OFF >&2
cmake --build "$WORK/libarchive-build" --target archive_static --parallel >&2
LIBARCHIVE_A=$(find "$WORK/libarchive-build" -name "libarchive*.a" | head -1)

CC=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin/clang)

# (owner 2026-12-17) archives with a password: 7-Zip (7z, RAR 1-5, ZIP ZipCrypto / AES), only the
# sources of sevenzip-sources.txt, with the wrapper mbsevenzip.cpp; libc++ linked in statically
# E-016 (REPAIR-04): 25.01, not 24.09: CVE-2025-53816 / CVE-2025-53817 (RAR5 handler writes past a heap buffer;
# fixed in 25.00) are in code this library compiles, and archives come from the internet (the browser). The tag
# is checked against its commit, so a moved tag cannot change what is built.
SZ_REPO=https://github.com/ip7z/7zip.git;   SZ_TAG=25.01; SZ_COMMIT=5e96a8279489832924056b1fa82f29d5837c9469   # LGPL-2.1 + unRAR restriction
fetch 7zip "$SZ_REPO" "refs/tags/$SZ_TAG"
[ "$(git -C "$WORK/7zip" rev-parse HEAD)" = "$SZ_COMMIT" ] || { echo "!! 7-Zip $SZ_TAG is not commit $SZ_COMMIT" >&2; exit 1; }
CXX=$(echo "$NDK"/toolchains/llvm/prebuilt/*/bin/clang++)
SZ_OBJ="$WORK/7z-obj-$ABI"; rm -rf "$SZ_OBJ"; mkdir -p "$SZ_OBJ"
SZ_FLAGS="--target=$TGT$API -O2 -fPIC -fvisibility=hidden -ffunction-sections -fdata-sections -DNDEBUG -D_REENTRANT -DZ7_EXTERNAL_CODECS -D_FILE_OFFSET_BITS=64 -D_LARGEFILE_SOURCE -w"
export CC CXX SZ_FLAGS SZ_OBJ
SZ_SRC="$WORK/7zip"; SZ_COMPAT="$HERE/sz_compat.h"; export SZ_SRC SZ_COMPAT
# (one source per sh, given as $1: macOS xargs -I allows only a short command)
grep -v '^#' "$HERE/sevenzip-sources.txt" | grep . | xargs -n 1 -P "$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 4)" sh -c '
  o="$SZ_OBJ/$(basename "$1" | sed "s/\.[a-z]*$//").o"
  case "$1" in *.c) "$CC" $SZ_FLAGS -c "$SZ_SRC/$1" -o "$o" ;; *) "$CXX" $SZ_FLAGS -include "$SZ_COMPAT" -c "$SZ_SRC/$1" -o "$o" ;; esac' sh >&2
"$CXX" $SZ_FLAGS -include "$SZ_COMPAT" -I"$SZ_SRC/CPP" -c "$HERE/mbsevenzip.cpp" -o "$SZ_OBJ/mbsevenzip.o" >&2

"$CC" --target=$TGT$API -fPIC -O2 -fvisibility=hidden -I"$WORK/libarchive/libarchive" -I"$PREFIX/include" \
  -c "$HERE/mbarchive.c" -o "$SZ_OBJ/mbarchive-jni.o"
"$CXX" --target=$TGT$API -shared -fPIC -O2 -fvisibility=hidden -static-libstdc++ \
  -o "$OUT/libmbarchive.so" "$SZ_OBJ"/*.o "$LIBARCHIVE_A" "$PREFIX/lib/liblzma.a" \
  -lz -llog -Wl,--gc-sections -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL
"$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-unneeded "$OUT/libmbarchive.so"
ls -la "$OUT/libmbarchive.so" >&2

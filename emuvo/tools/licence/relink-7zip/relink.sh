#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# LGPL-2.1 section 6(a): links libmbarchive.so again with your own (modified) 7-Zip. Emuvo's two files in that library
# are given as object files (arm64-v8a/mbsevenzip.o, mbarchive-jni.o); everything else is built from source by
# tools/archive/build-archive.sh, whose steps and link command are used unchanged.
#   ANDROID_NDK_HOME=<ndk> bash tools/licence/relink-7zip/relink.sh <work-dir> <out-dir> [folder with your 7-Zip tree]
# (your tree: the files of 7-Zip 25.01, changed as you like; the functions the two object files call must stay)
set -euo pipefail
WORK="$(mkdir -p "$1" && cd "$1" && pwd)"; OUT="$(mkdir -p "$2" && cd "$2" && pwd)"; MINE="${3:-}"
[ -z "$MINE" ] || MINE="$(cd "$MINE" && pwd)"
HERE="$(cd "$(dirname "$0")" && pwd)"; AR="$(cd "$HERE/../../archive" && pwd)"
python3 - "$AR/build-archive.sh" "$HERE" "$AR" "$MINE" > "$WORK/relink-build.sh" <<'PY'
import re, sys
src, here, ar, mine = sys.argv[1:5]
t = open(src).read()
def sub(pat, new):
    global t
    t, n = re.subn(pat, lambda m: new, t, flags=re.M)
    if n != 1: sys.exit("relink: build-archive.sh has changed (%d places for %s)" % (n, pat))
sub(r'^HERE=.*$', 'HERE="%s"' % ar)
sub(r'^ROOT=.*$', 'ROOT="$HERE/../.."')
sub(r'^"\$CXX" \$SZ_FLAGS -include "\$SZ_COMPAT" -I"\$SZ_SRC/CPP" -c "\$HERE/mbsevenzip\.cpp".*$', 'cp "%s/$ABI/mbsevenzip.o" "$SZ_OBJ/mbsevenzip.o"' % here)
sub(r'^"\$CC" --target=\$TGT\$API -fPIC -O2 -fvisibility=hidden -I"\$WORK/libarchive/libarchive" -I"\$PREFIX/include" \\\n.*$', 'cp "%s/$ABI/mbarchive-jni.o" "$SZ_OBJ/mbarchive-jni.o"' % here)
if mine: sub(r'^SZ_SRC="\$WORK/7zip";', 'SZ_SRC="%s";' % mine)
print(t, end="")
PY
ARCHIVE_WORK="$WORK" ARCHIVE_OUT="$OUT" ARCHIVE_ABI=arm64-v8a bash "$WORK/relink-build.sh"
echo "relinked: $OUT/libmbarchive.so"

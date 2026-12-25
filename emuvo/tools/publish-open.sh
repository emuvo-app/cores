#!/usr/bin/env bash
# Exports the open parts of Emuvo into a folder of their own: the game modules (game_retro,
# core_*), common (MIT), the open host (open-host, MIT, the base app of this build), the N64 / PS2
# frontend (tools/ps2front, MIT), the core build tools (tools/cores, tools/glshim), the licences
# (LICENSES/, LICENSE-EXCEPTION.md) and the EPL source files of the Java ME part (epl/). Then it
# checks that nothing closed is in it (app code, server/, keys, keystores, secrets in .properties)
# and stops with an error if something is. Local export only: nothing is pushed anywhere.
#   tools/publish-open.sh [<out-dir>] [--archive]      (default: build/open-export)
# --archive: also writes <out-dir>.tar.gz, the source of the open components for the released
# version (versionName / versionCode of app/build.gradle and the commit, in SOURCE-VERSION.txt),
# kept to send on request (support@emuvo.app) until the public repository exists.
# Build the export: cd <out-dir> && ./gradlew :open-host:assemblePlayDebug  (CI: tools/ci/open-build.sh)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/build/open-export"; ARCHIVE=0
for a in "$@"; do case "$a" in --archive) ARCHIVE=1 ;; *) OUT="$a" ;; esac; done
cd "$ROOT"
rm -rf "$OUT"; mkdir -p "$OUT"

# the files of a path: tracked files in a git checkout; in a source copy without .git (the Mac
# CI's job archive is a git archive: tracked files only) every file except build outputs and
# placed native libraries (the CI places those into the export itself)
files0() {
  if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    git ls-files -z -- "$1"
  else
    find "$1" \( -name build -o -name .gradle -o -name .cxx \) -prune -o \
      -type f ! -name local.properties ! -name "*.so" -print0
  fi
}

copy() { # path... (directories or files, relative to the repository)
  for p in "$@"; do
    [ -e "$p" ] || { echo "publish-open: missing $p" >&2; exit 1; }
    mkdir -p "$OUT/$(dirname "$p")"
    # tracked files only (no build outputs, no local files)
    files0 "$p" | (cd "$ROOT" && xargs -0 -I{} sh -c 'mkdir -p "$1/$(dirname "$2")" && cp -p "$2" "$1/$2"' _ "$OUT" {})
  done
}

copy common game_retro open-host core_psp core_ps2 core_dolphin core_n64 core_nds core_dc core_ps2_armsx2
copy tools/cores tools/ps2front tools/glshim
copy gradle gradlew gradlew.bat gradle.properties build.gradle settings.gradle
copy docs/licences.md docs/n64-engine.md
copy tools/ci/open-build.sh tools/ci/licence-rules.sh tools/ci/tap_text.py
# EPL-1.0 source of the Java ME part (Symbian M3G and tone): published as source (EPL section 3)
mkdir -p "$OUT/epl"
for p in app/src/main/java/javax/microedition/m3g app/src/main/java/javax/microedition/media/tone app/src/main/cpp/m3g; do
  files0 "$p" | xargs -0 -I{} sh -c 'mkdir -p "$1/epl/$(dirname "$2")" && cp -p "$2" "$1/epl/$2"' _ "$OUT" {}
done
mkdir -p "$OUT/LICENSES"
cp COPYING "$OUT/LICENSES/GPL-3.0.txt"
cp common/LICENSE "$OUT/LICENSES/MIT-common.txt"
cp open-host/LICENSE "$OUT/LICENSES/MIT-open-host.txt"
cp LICENSE "$OUT/LICENSES/Apache-2.0.txt"
cp LICENSES/GPL-2.0.txt LICENSES/LGPL-2.1.txt "$OUT/LICENSES/"
cp LICENSE-EXCEPTION.md "$OUT/LICENSE-EXCEPTION.md"
cat > "$OUT/README.md" <<'MD'
# Emuvo open parts

The game engines of Emuvo as they are built into the app: the libretro screen (game_retro,
GPL-3.0-or-later), the engine modules (core_*, see each engine's licence in docs/licences.md), the
shared code (common, MIT) and a small open host (open-host, MIT) that opens a game file in each
engine the same way Emuvo does. Emuvo's own GPL-3.0 files carry an additional permission
under GPL-3.0 section 7 (LICENSE-EXCEPTION.md). epl/ has the EPL-1.0 Symbian sources of the Java ME
part. Build: `./gradlew :open-host:assemblePlayDebug` after placing the native libraries built by
tools/cores (see tools/ci/open-build.sh).
MD

# ------------------------------------------------------------------ nothing closed in it
fail=0
bad() { echo "publish-open: CLOSED CONTENT: $*" >&2; fail=1; }
cd "$OUT"
[ -d app ] && bad "app/"
[ -d server ] && bad "server/"
[ -d dexlib ] && bad "dexlib/"
for d in billing modern store browser; do
  f=$(find . -path "*/ru/playsoftware/j2meloader/$d" -o -path "*/ru/playsoftware/j2meloader/$d/*" | head -3)
  [ -n "$f" ] && bad "$d code: $f"
done
f=$(find . \( -name '*.jks' -o -name '*.keystore' -o -name 'keystore.properties' -o -name 'local.properties' \
  -o -name 'google-services.json' -o -name '*.p12' -o -name '*.pem' -o -name '*.key' \) | head -5)
[ -n "$f" ] && bad "key/keystore files: $f"
f=$(grep -rlE -- '-----BEGIN ([A-Z]+ )?PRIVATE KEY-----' . 2>/dev/null | head -5 || true)
[ -n "$f" ] && bad "private keys in: $f"
f=$(grep -rinE '^(storePassword|keyPassword|mbLicense[A-Za-z]*|MB_LICENSE[A-Z_]*|signing[A-Za-z]*)\s*=' --include='*.properties' . 2>/dev/null | head -5 || true)
[ -n "$f" ] && bad "secrets in .properties: $f"
# closed code named from the open code (docs and EPL sources excluded)
f=$(grep -rlE 'ru\.playsoftware\.j2meloader\.(billing|modern|store|browser|storage|retro|settings)' \
  --include='*.java' --include='*.kt' --include='*.xml' --include='*.gradle' . 2>/dev/null | grep -v '^./epl/' \
  | grep -v '/ProcessRules.java$' | head -5 || true)   # (ProcessRules lists the names it looks for)
[ -n "$f" ] && bad "closed classes named in: $f"
cd "$ROOT"
if [ "$fail" != 0 ]; then
  echo "publish-open: export stopped; $OUT is not clean" >&2
  exit 1
fi
if [ "$ARCHIVE" = 1 ]; then
  vn=$(sed -n 's/^ *versionName "\(.*\)"/\1/p' app/build.gradle | head -1)
  vc=$(sed -n 's/^ *versionCode \([0-9]*\)/\1/p' app/build.gradle | head -1)
  commit=$(git rev-parse --short=12 HEAD 2>/dev/null || echo "${MB_GIT_COMMIT:-unknown}")
  printf 'Emuvo open components\nversionName %s\nversionCode %s\ncommit %s\nexported %s\n' \
    "$vn" "$vc" "$commit" "$(date -u +%Y-%m-%dT%H:%MZ)" > "$OUT/SOURCE-VERSION.txt"
  tar -czf "$OUT.tar.gz" -C "$(dirname "$OUT")" "$(basename "$OUT")"
  echo "publish-open: archive $OUT.tar.gz (version $vn, code $vc, commit $commit)"
fi
echo "publish-open: exported to $OUT ($(find "$OUT" -type f | wc -l | tr -d ' ') files); nothing pushed"

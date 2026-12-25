#!/usr/bin/env bash
# The open build: tools/publish-open.sh exports the open parts into a separate folder (no app/,
# no closed code), the export is built there on its own with the open host as its base app, and
# the open host's APK opens a game in every engine on the emulator. The test fails when the
# export does not build without the closed code, or when an engine does not show a first frame.
# Native libraries: the ones this job built from tools/cores (the same sources as in the export).
# Usage: open-build.sh <apk> <test-files-dir> <out-dir>   (MODE=check CHECK=open-build)
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
FILES="$2"; OUT="$3"
CI="$HOME/Emuvo-ci"
EXP="$CI/work/open-export"
PKG=app.emuvo.open.debug
mkdir -p "$OUT"; S="$OUT/summary.txt"; : > "$S"
PASS=0; FAIL=0
log() { echo "$*" | tee -a "$S"; }
ok() { PASS=$((PASS+1)); log "  PASS $*"; }
bad() { FAIL=$((FAIL+1)); log "  FAIL $*"; }

# ---------------------------------------------------------------- export
if bash "$ROOT/tools/publish-open.sh" "$EXP" --archive > "$OUT/publish.log" 2>&1; then
  ok "export: $(tail -1 "$OUT/publish.log")"
else
  bad "export stopped (publish.log):"; tail -5 "$OUT/publish.log" | sed 's/^/      /' | tee -a "$S"
  log "result: $PASS passed, $FAIL failed"; exit 1
fi
[ -d "$EXP/app" ] && bad "export has app/" || ok "export has no app/ (closed code)"
# the source archive kept for each release (sent on request until the public repository exists)
if [ -f "$EXP.tar.gz" ] && tar -tzf "$EXP.tar.gz" | grep -q "SOURCE-VERSION.txt$"; then
  tar -tzf "$EXP.tar.gz" | grep -qE "^[^/]+/app/" && bad "source archive has app/" \
    || ok "source archive: $(basename "$EXP.tar.gz"), $(tar -tzf "$EXP.tar.gz" | wc -l | tr -d ' ') entries, $(grep -o 'version [^,]*, code [^,]*' "$OUT/publish.log" | head -1)"
  cp "$EXP.tar.gz" "$OUT/emuvo-open-source.tar.gz" 2>/dev/null
else
  bad "no source archive (publish-open.sh --archive)"
fi

# the native libraries of this job, placed the way the pipeline places them
cp -R "$ROOT/build/cores-out" "$EXP/cores-out" 2>/dev/null
(cd "$EXP" && bash tools/cores/place-cores.sh "$EXP/cores-out") > "$OUT/place.log" 2>&1
mkdir -p "$EXP/game_retro/src/main/jniLibs/arm64-v8a"
cp "$ROOT/build/lib-out/libmbgl.so" "$EXP/game_retro/src/main/jniLibs/arm64-v8a/" 2>/dev/null
[ -f "$EXP/core_ps2_armsx2/src/main/jniLibs/arm64-v8a/libarmsx2_libretro_android.so" ] && cp "$ROOT/build/lib-out/libmbps2.so" "$EXP/core_ps2_armsx2/src/main/jniLibs/arm64-v8a/"
[ -f "$EXP/core_n64/src/main/jniLibs/arm64-v8a/libmupen64plus_next_gles3_libretro_android.so" ] && cp "$ROOT/build/lib-out/libmbn64.so" "$EXP/core_n64/src/main/jniLibs/arm64-v8a/"
rm -rf "$EXP/cores-out"

# ---------------------------------------------------------------- build (in the export only)
echo "sdk.dir=$ANDROID_HOME" > "$EXP/local.properties"
if (cd "$EXP" && bash ./gradlew --no-daemon :open-host:bundlePlayDebug) > "$OUT/gradle.log" 2>&1; then
  ok "the export builds without the closed code (open-host + game modules)"
else
  bad "the export does not build (gradle.log):"; grep -E "error:|FAILED|What went wrong" -A3 "$OUT/gradle.log" | head -30 | sed 's/^/      /' | tee -a "$S"
  log "result: $PASS passed, $FAIL failed"; exit 1
fi
AAB=$(ls "$EXP"/open-host/build/outputs/bundle/playDebug/*.aab | head -1)
BT=$(ls "$CI"/cache/bundletool-all-*.jar | head -1)
rm -f "$OUT/open.apks"
java -jar "$BT" build-apks --bundle="$AAB" --output="$OUT/open.apks" --mode=universal > "$OUT/bundletool.log" 2>&1
unzip -o -q "$OUT/open.apks" universal.apk -d "$OUT" && mv "$OUT/universal.apk" "$OUT/Emuvo-open-universal-debug.apk"
OAPK="$OUT/Emuvo-open-universal-debug.apk"
[ -s "$OAPK" ] && ok "open host APK $(du -h "$OAPK" | cut -f1)" || { bad "no open host APK"; exit 1; }
if unzip -l "$OAPK" | grep -qE 'billingclient|play/core|playsoftware'; then bad "open APK names closed / Google Play code"; else ok "open APK: no Play Billing / Play Core / Emuvo app classes in its file list"; fi
n=$(unzip -p "$OAPK" 'classes*.dex' 2>/dev/null | grep -ac 'Lru/playsoftware/j2meloader/\(billing\|modern\|store\|browser\)\|Lcom/android/billingclient\|Lcom/google/android/play/core' || true)
[ "${n:-0}" = 0 ] && ok "open APK dex: no closed or Google Play classes" || bad "open APK dex: $n closed/Google Play class names"

# ---------------------------------------------------------------- run: one game per engine
timeout 180 adb wait-for-device
adb uninstall $PKG >/dev/null 2>&1
adb install -r -g "$OAPK" > "$OUT/install.txt" 2>&1; log "install: $(tail -1 "$OUT/install.txt")"
adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 6
DEV=/sdcard/Android/data/$PKG/files/test
adb shell mkdir -p $DEV
shot() { adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png "$OUT/$1.png" >/dev/null 2>&1; }
run() { # name file platform marker [engine]
  local name="$1" f="$2" plat="$3" marker="$4" engine="${5:-}" L="$OUT/$1.log"
  if [ ! -f "$f" ]; then log "== $name: no test game"; return; fi
  log "== $name ($plat${engine:+/$engine}): $(basename "$f")"
  # into the app's own files through run-as (a folder under Android/data made by adb is not
  # always readable by the app)
  local b; b=$(basename "$f")
  adb push "$f" "/data/local/tmp/$b" >/dev/null
  adb shell "chmod 644 '/data/local/tmp/$b'; run-as $PKG sh -c \"mkdir -p files/test && cp '/data/local/tmp/$b' files/test/\""
  adb shell rm -f "/data/local/tmp/$b"
  adb shell am force-stop $PKG; sleep 2
  adb logcat -c
  adb logcat -v time MBTEST:D OpenHost:V AndroidRuntime:E DEBUG:F libc:F '*:S' > "$L" &
  local lp=$!
  adb shell am start -n $PKG/app.emuvo.openhost.LauncherActivity --es path "/data/user/0/$PKG/files/test/$b" \
    --es platform "$plat" ${engine:+--es engine $engine} --ez autostart true >/dev/null
  for i in $(seq 1 75); do grep -aq "$marker" "$L" && break; sleep 2; done
  sleep 6; shot "$name"
  kill $lp 2>/dev/null
  if grep -aq "$marker" "$L"; then ok "$name: first frame (\"$marker\")"; else bad "$name: no first frame ($(grep -a -m1 'FATAL\|Fatal signal\|fail\|error' "$L" | cut -c1-160))"; fi
  grep -a "process rules" "$L" | sed 's/^.*MBTEST[^:]*: /    /' | sort -u | tee -a "$S" >/dev/null
  grep -aq "VIOLATION" "$L" && bad "$name: process rules VIOLATION"
}
run gba "$FILES/game.gba" gba "first frame"
run megadrive "$FILES/genesis.bin" md "first frame"
run snes "$FILES/snes.sfc" snes "first frame"
run nds "$FILES/game.nds" nds "first frame"
PSPT=$(mktemp -d)
if git clone -q --depth 1 --filter=blob:none --no-checkout https://github.com/hrydgard/pspautotests "$PSPT/pat" 2>/dev/null \
   && git -C "$PSPT/pat" checkout -q HEAD -- demos/celshading.pbp 2>/dev/null; then
  cp "$PSPT/pat/demos/celshading.pbp" "$PSPT/MBPspDemo.pbp"
  run psp "$PSPT/MBPspDemo.pbp" psp "psp engine first frame"
else
  log "== psp: test demo not available"
fi
# PS2 and N64: the owner's own test files on the owner's Mac (never in the repository or an APK)
P2="$CI/cache/ps2test"
run ps2-play "$(ls "$P2"/game.* 2>/dev/null | head -1)" ps2 "ps2 play engine first frame"
if [ -s "$P2/bios.bin" ]; then
  adb push "$P2/bios.bin" /data/local/tmp/ps2bios.bin >/dev/null
  adb shell "run-as $PKG mkdir -p files/retro/system/pcsx2/bios"
  adb shell "cat /data/local/tmp/ps2bios.bin | run-as $PKG sh -c 'cat > files/retro/system/pcsx2/bios/$(cat "$P2/bios.name")'"
  run ps2-armsx2 "$(ls "$P2"/game.* 2>/dev/null | head -1)" ps2 "ps2 core first frame" armsx2
else
  log "== ps2-armsx2: no BIOS in the test cache"
fi
run n64 "$(ls "$CI"/cache/n64test/game.* 2>/dev/null | head -1)" n64 "n64 core first frame"
# Dreamcast and GameCube/Wii: no free test game in the CI cache; the engine screen must come up in
# its process with the open host as base (no first frame is expected without a game)
for e in dc:dc:"dc engine activity create" gc:gc:"dolphin engine activity create"; do
  name=${e%%:*}; rest=${e#*:}; plat=${rest%%:*}; marker=${rest#*:}; marker=${marker//\"/}
  printf 'not a game' > "$OUT/empty-$name.bin"
  run "$name-screen" "$OUT/empty-$name.bin" "$plat" "$marker"
done
adb shell am force-stop $PKG
for f in "$OUT"/*.png; do [ -s "$f" ] && command -v sips >/dev/null && sips -Z 720 -s format jpeg "$f" --out "${f%.png}.jpg" >/dev/null 2>&1 && rm -f "$f"; done
log "result: $PASS passed, $FAIL failed"
[ "$FAIL" = 0 ]

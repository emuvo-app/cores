#!/usr/bin/env bash
# Copies built cores (and their support files) into their game modules (never the base app: the
# libretro cores run in game_retro's ":retro" process, docs/licences.md).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
# the engines' own look (menu pictures, sounds, fonts, databases) is left out: tools/cores/trim-ui.sh
. "$ROOT/tools/cores/trim-ui.sh"
reset_merge_state "$ROOT/core_ps2" "$ROOT/core_dolphin" "$ROOT/core_psp" "$ROOT/core_ps2_armsx2"
IN="${1:-$ROOT/build/cores-out}"
place() { # lib module
  local f="$IN/lib$1_libretro_android.so"
  if [ ! -f "$f" ]; then echo "missing core: $1" >&2; return 0; fi
  local dir="$ROOT/$2/src/main/jniLibs/arm64-v8a"
  mkdir -p "$dir"; cp "$f" "$dir/"
  echo "placed $1 -> $2" >&2
}
# Release 1.0 (owner, 2026-12-07/08): the base module game_retro gets the cores of the build's edition
# only (editions.json "game_retro_cores"; edition: ORG_GRADLE_PROJECT_mbEdition / -PmbEdition, else
# gradle.properties). Any other libretro core left there by an earlier build is removed, so production
# carries no DOSBox Pure, FCEUmm or Gearsystem at all - not just a hidden one.
EDITION="${ORG_GRADLE_PROJECT_mbEdition:-$(grep -E '^mbEdition=' "$ROOT/gradle.properties" 2>/dev/null | cut -d= -f2 | tr -d '[:space:]')}"
EDITION="${EDITION:-dev}"
GR_CORES=$(python3 -c 'import json,sys; print(" ".join(json.load(open(sys.argv[1]))[sys.argv[2]]["game_retro_cores"]))' "$ROOT/editions.json" "$EDITION")
echo "edition $EDITION: game_retro cores $GR_CORES" >&2
for f in "$ROOT"/game_retro/src/main/jniLibs/arm64-v8a/lib*_libretro_android.so; do
  [ -e "$f" ] || continue
  c=$(basename "$f"); c=${c#lib}; c=${c%_libretro_android.so}
  case " $GR_CORES " in *" $c "*) ;; *) rm -f "$f"; echo "removed $c from game_retro (not in edition $EDITION)" >&2 ;; esac
done
for c in $GR_CORES; do place $c game_retro; done
place play core_ps2
# (Dev 2026-12-22) Namco System 246 / 256: Play!'s arcadedefs (tools/namco246, BSD-2-Clause) as module assets, written to
# <system>/play/arcadedefs before such a game starts (SystemFiles); never in Production
rm -rf "$ROOT/core_ps2/src/main/assets/system/play"
if [ "$EDITION" != prod ] && [ -d "$ROOT/tools/namco246/arcadedefs" ]; then
  mkdir -p "$ROOT/core_ps2/src/main/assets/system/play/arcadedefs"
  cp "$ROOT/tools/namco246/arcadedefs/"*.arcadedef "$ROOT/core_ps2/src/main/assets/system/play/arcadedefs/"
  cp "$ROOT/tools/namco246/LICENSE-Play.txt" "$ROOT/core_ps2/src/main/assets/system/play/" 2>/dev/null
  echo "placed Namco 246 arcadedefs -> core_ps2" >&2
fi
# package B (2026-12-06): the on-demand module core_retro_b (Play Feature Delivery), loaded into :retro
for c in beetle_wswan beetle_ngp geargrafx beetle_vb pokemini stella prosystem atari800 handy gearcoleco freeintv freechaf o2em uzem beetle_pcfx blastem; do place $c core_retro_b; done
# package C+D (2026-12-07): consoles C (core_retro_c), computers and PICO-8 (core_retro_d), ScummVM and
# the compact MAME each in their own on-demand module; Sega CD uses clownmdemu in game_retro
for c in geolith neocd virtualjaguar yabause; do place $c core_retro_c; done
for c in fuse vice_x64sc vice_x128 vice_xvic vice_xplus4 hatari minivmac np2kai prboom tyrquake boom3 tic80 easyrpg onscripter puae fake08 vecx crocods arduous vemulator vxpemu wie; do place $c core_retro_d; done
# package C+D completion: MSX (openMSX) and Apple II (AppleWin) with the other computers
place openmsx core_retro_d; place applewin core_retro_d
place scummvm core_scummvm
# (Dev 2026-12-20) Nintendo 3DS: Azahar in its own module
place azahar core_3ds
# (Dev 2026-12-20) PS Vita: Vita3K in its own module (its frontend libmbvita.so: tools/mac/pipeline.sh)
place vita3k core_vita
# (Dev 2026-12-20) PS3: ARMSX3's core and the port's JNI glue (libarmsx3-jni.so) next to it
place armsx3 core_ps3
# (Dev 2026-12-20) N-Gage / Symbian: EKA2L1's library and the asset folders its build made
place eka2l1 core_symbian
# (Dev 2026-12-20) SDL PC engines: fheroes2 + the SDL2 / SDL2_mixer / libc++ it was built with, and its files
place fheroes2 core_pcsdl
rm -rf "$ROOT/core_pcsdl/src/main/assets/fheroes2"
for l in SDL2 SDL2_mixer; do rm -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/lib$l.so"; done
if [ -f "$IN/libfheroes2_libretro_android.so" ] && [ -d "$IN/fheroes2-extra" ]; then
  cp "$IN/fheroes2-extra/lib/"*.so "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  mkdir -p "$ROOT/core_pcsdl/src/main/assets/fheroes2"; cp -R "$IN/fheroes2-extra/assets/." "$ROOT/core_pcsdl/src/main/assets/fheroes2/"
  cp "$IN/fheroes2-extra/LICENSE-fheroes2.txt" "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed fheroes2-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-20) Ikemen GO (M.U.G.E.N): its libraries (SDL2 only when not there yet), files and licences
place ikemen core_pcsdl
rm -rf "$ROOT/core_pcsdl/src/main/assets/ikemen" "$ROOT/core_pcsdl/licences-ikemen"
for l in xmp avutil_ik swresample_ik swscale_ik avcodec_ik avformat_ik avfilter_ik; do rm -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/lib$l.so"; done
if [ -f "$IN/libikemen_libretro_android.so" ] && [ -d "$IN/ikemen-extra" ]; then
  for f in "$IN/ikemen-extra/lib/"*.so; do
    [ "$(basename "$f")" = libSDL2.so ] && [ -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libSDL2.so" ] && continue
    cp "$f" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  done
  mkdir -p "$ROOT/core_pcsdl/src/main/assets/ikemen"; cp -R "$IN/ikemen-extra/assets/." "$ROOT/core_pcsdl/src/main/assets/ikemen/"
  cp -R "$IN/ikemen-extra/licences" "$ROOT/core_pcsdl/licences-ikemen"; echo "placed ikemen-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-20) Kirikiri SDL2: its SDL2 only when the module has none yet (same SDL release), its licences
place krkrsdl2 core_pcsdl
if [ -f "$IN/libkrkrsdl2_libretro_android.so" ] && [ -d "$IN/krkrsdl2-extra" ]; then
  [ -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libSDL2.so" ] || cp "$IN/krkrsdl2-extra/lib/libSDL2.so" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  cp "$IN/krkrsdl2-extra/"LICENSE-*.txt "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed krkrsdl2-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-21) Aleph One (Marathon): its library, OpenAL Soft only when no other is there (one per module)
place alephone core_pcsdl
if [ -f "$IN/libalephone_libretro_android.so" ] && [ -d "$IN/alephone-extra" ]; then
  [ -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libopenal.so" ] || cp "$IN/alephone-extra/libs/libopenal.so" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  cp "$IN/alephone-extra/"LICENSE-*.txt "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed alephone-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-21) CloudpilotEmu (Palm OS): its library (SDL2 shared: the module's)
place cloudpilot core_pcsdl
# (Dev 2026-12-21) OpenBOR: its library (SDL2 shared: the module's)
place openbor core_pcsdl
# (Dev 2026-12-21) LÖVE: liblove (SDL inside) + OpenAL Soft and mpg123
place love core_pcsdl
if [ -f "$IN/liblove_libretro_android.so" ] && [ -d "$IN/love-extra" ]; then
  for f in "$IN/love-extra/libs/"*.so; do
    # Vanilla Conquer's OpenAL Soft (1.25.2) stays when it is there: one libopenal.so per module
    [ "$(basename "$f")" = libopenal.so ] && [ -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libopenal.so" ] && continue
    cp "$f" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  done
  cp "$IN/love-extra/"LICENSE-*.txt "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed love-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-21) VCMI (Heroes III): SDL2 if missing, VCMI's config/ and Mods/vcmi as module assets (assets/vcmi)
place vcmi core_pcsdl
rm -rf "$ROOT/core_pcsdl/src/main/assets/vcmi"
if [ -f "$IN/libvcmi_libretro_android.so" ] && [ -d "$IN/vcmi-extra" ]; then
  [ -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libSDL2.so" ] || cp "$IN/vcmi-extra/libs/libSDL2.so" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  mkdir -p "$ROOT/core_pcsdl/src/main/assets"; cp -R "$IN/vcmi-extra/assets/vcmi" "$ROOT/core_pcsdl/src/main/assets/"
  cp "$IN/vcmi-extra/"LICENSE-*.txt "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed vcmi-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-21) OpenXcom (X-COM): SDL2 if missing, the engine's data as module assets (assets/openxcom)
place openxcom core_pcsdl
rm -rf "$ROOT/core_pcsdl/src/main/assets/openxcom"
if [ -f "$IN/libopenxcom_libretro_android.so" ] && [ -d "$IN/openxcom-extra" ]; then
  [ -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libSDL2.so" ] || cp "$IN/openxcom-extra/libs/libSDL2.so" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  mkdir -p "$ROOT/core_pcsdl/src/main/assets"; cp -R "$IN/openxcom-extra/assets/openxcom" "$ROOT/core_pcsdl/src/main/assets/"
  cp "$IN/openxcom-extra/"LICENSE-*.txt "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed openxcom-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-21) Ruffle (Flash): the marker library and the web player as module assets (assets/ruffle)
place ruffle core_pcsdl
rm -rf "$ROOT/core_pcsdl/src/main/assets/ruffle"
if [ -f "$IN/libruffle_libretro_android.so" ] && [ -d "$IN/ruffle-extra" ]; then
  mkdir -p "$ROOT/core_pcsdl/src/main/assets"; cp -R "$IN/ruffle-extra/assets/ruffle" "$ROOT/core_pcsdl/src/main/assets/"
  cp "$IN/ruffle-extra/LICENSE-Ruffle.txt" "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed ruffle-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-21) OpenRCT2: libopenrct2.so (+ SDL2 if missing) and its data as module assets (assets/openrct2)
place openrct2 core_pcsdl
rm -rf "$ROOT/core_pcsdl/src/main/assets/openrct2"; rm -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libopenrct2.so"
if [ -f "$IN/libopenrct2_libretro_android.so" ] && [ -d "$IN/openrct2-extra" ]; then
  cp "$IN/openrct2-extra/lib/libopenrct2.so" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  [ -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libSDL2.so" ] || cp "$IN/openrct2-extra/lib/libSDL2.so" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  mkdir -p "$ROOT/core_pcsdl/src/main/assets"; cp -R "$IN/openrct2-extra/assets/openrct2" "$ROOT/core_pcsdl/src/main/assets/"
  cp "$IN/openrct2-extra/LICENSE-OpenRCT2.txt" "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed openrct2-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-20) OpenTTD: its runtime files as assets (copied into the game's folder), SDL2 if missing, licence
place openttd core_pcsdl
rm -rf "$ROOT/core_pcsdl/src/main/assets/openttd"
if [ -f "$IN/libopenttd_libretro_android.so" ] && [ -d "$IN/openttd-extra" ]; then
  [ -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libSDL2.so" ] || cp "$IN/openttd-extra/lib/libSDL2.so" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  mkdir -p "$ROOT/core_pcsdl/src/main/assets/openttd"; cp -R "$IN/openttd-extra/assets/." "$ROOT/core_pcsdl/src/main/assets/openttd/"
  cp "$IN/openttd-extra/LICENSE-OpenTTD.txt" "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed openttd-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-20) Vanilla Conquer: Tiberian Dawn (core) + Red Alert (libvanillara.so), OpenAL Soft, SDL2 if missing
place vanillaconquer core_pcsdl
for l in vanillara openal; do rm -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/lib$l.so"; done
if [ -f "$IN/libvanillaconquer_libretro_android.so" ] && [ -d "$IN/vanillaconquer-extra" ]; then
  for f in "$IN/vanillaconquer-extra/lib/"*.so; do
    [ "$(basename "$f")" = libSDL2.so ] && [ -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libSDL2.so" ] && continue
    cp "$f" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  done
  cp "$IN/vanillaconquer-extra/"LICENSE-*.txt "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed vanillaconquer-extra -> core_pcsdl" >&2
fi
# (Dev 2026-12-20) OpenLara (Tomb Raider): its SDL2 only when fheroes2's is not there (same SDL release)
place openlara core_pcsdl
if [ -f "$IN/libopenlara_libretro_android.so" ] && [ -d "$IN/openlara-extra" ]; then
  [ -f "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/libSDL2.so" ] || cp "$IN/openlara-extra/lib/libSDL2.so" "$ROOT/core_pcsdl/src/main/jniLibs/arm64-v8a/"
  cp "$IN/openlara-extra/LICENSE-OpenLara.txt" "$ROOT/core_pcsdl/" 2>/dev/null; echo "placed openlara-extra -> core_pcsdl" >&2
fi
rm -rf "$ROOT/core_symbian/src/main/assets/eka2l1"
if [ -d "$IN/eka2l1-assets" ]; then mkdir -p "$ROOT/core_symbian/src/main/assets"; cp -R "$IN/eka2l1-assets" "$ROOT/core_symbian/src/main/assets/eka2l1"; echo "placed eka2l1-assets -> core_symbian" >&2; fi
rm -f "$ROOT/core_ps3/src/main/jniLibs/arm64-v8a/libarmsx3-jni.so"
if [ -f "$IN/libarmsx3_libretro_android.so" ] && [ -f "$IN/libarmsx3-jni.so" ]; then
  cp "$IN/libarmsx3-jni.so" "$ROOT/core_ps3/src/main/jniLibs/arm64-v8a/"; echo "placed libarmsx3-jni -> core_ps3" >&2
fi
# (Dev 2026-12-20) Wii U: Cemu's Android library in its own module
place cemu core_wiiu
# ScummVM's engine data and themes (scummvm.zip of its libretro backend): the module's asset, unpacked to
# <system>/scummvm by the game screen (ScummvmData)
rm -f "$ROOT/core_scummvm/src/main/assets/scummvm-data.zip"
if [ -f "$IN/scummvm-data.zip" ]; then mkdir -p "$ROOT/core_scummvm/src/main/assets"; cp "$IN/scummvm-data.zip" "$ROOT/core_scummvm/src/main/assets/"; echo "placed scummvm-data.zip -> core_scummvm" >&2; fi
place mame_compact core_arcade
place mupen64plus_next_gles3 core_n64; place melondsds core_nds
# (B1, night 6: no libretro Dolphin / Flycast any more — GameCube/Wii and Dreamcast run on their engines)
rm -f "$ROOT/core_dolphin/src/main/jniLibs/arm64-v8a/libdolphin_libretro_android.so" "$ROOT/core_dc/src/main/jniLibs/arm64-v8a/libflycast_libretro_android.so"
# PC games prototype: Box64 (a program named libbox64.so) into core_pc
if [ -f "$IN/libbox64.so" ]; then
  mkdir -p "$ROOT/core_pc/src/main/jniLibs/arm64-v8a"; cp "$IN/libbox64.so" "$ROOT/core_pc/src/main/jniLibs/arm64-v8a/"
  echo "placed box64 -> core_pc" >&2
fi
# support files read by the cores from the system directory
# (PSP: no libretro core and no system/PPSSPP any more; the engine has its own assets)
rm -rf "$ROOT/core_psp/src/main/assets/system/PPSSPP" "$ROOT/core_psp/src/main/jniLibs/arm64-v8a/libppsspp_libretro_android.so"
# Play!'s own Android engine inside the PS2 module (core_ps2/build.gradle uses src/play when its java
# dir exists): libPlay.so, Play!'s Java code (Emuvo patch applied), resources and GameConfig.xml.
# Without them the module keeps only the libretro core. See docs/play-engine.md.
PLAYDIR="$ROOT/core_ps2/src/play"
rm -rf "$PLAYDIR"
if [ -f "$IN/libPlay.so" ] && [ -d "$IN/play-android/java" ]; then
  mkdir -p "$ROOT/core_ps2/src/main/jniLibs/arm64-v8a" "$PLAYDIR"
  cp "$IN/libPlay.so" "$ROOT/core_ps2/src/main/jniLibs/arm64-v8a/"
  cp -R "$IN/play-android/java" "$PLAYDIR/java"
  cp -R "$IN/play-android/res" "$PLAYDIR/res"
  cp -R "$IN/play-android/assets" "$PLAYDIR/assets"
  # not used inside Emuvo: Play!'s game list / launcher screen and what only it needs
  # (Emuvo's library starts the games). Bootable stays: libPlay's JNI_OnLoad looks it up.
  PJ="$PLAYDIR/java/com/virtualapplications/play"
  rm -rf "$PJ/database"
  rm -f "$PJ/MainActivity.java" "$PJ/NavigationDrawerFragment.java" "$PJ/GamesAdapter.java" \
    "$PJ/BootablesInterop.java" "$PJ/VirtualMachineManager.java" "$PJ/ImageUtils.java" \
    "$PJ/DataFilesImpExpProcess.java" "$PJ/DataFilesImpExpProcessTask.java"
  rm -f "$PLAYDIR/res/layout/main.xml" "$PLAYDIR/res/layout/tele.xml" \
    "$PLAYDIR/res/layout/fragment_navigation_drawer.xml" "$PLAYDIR/res/layout/game_list_item.xml"
  # Play!'s on-screen pad pictures, logo, banner and launcher icons
  blank_drawables "$PLAYDIR/res" '^(analogstick|circle|cross|square|triangle|up|down|left|right|lr|select|start|boxart|ic_banner|ic_logo|ic_launcher|ic_drawer)$'
  echo "placed Play! engine -> core_ps2" >&2
else
  echo "no Play! engine (libPlay.so / play-android): core_ps2 has the libretro core only" >&2
fi
# PPSSPP's own Android engine inside the PSP module (core_psp/build.gradle uses src/ppsspp when
# its java dir exists): libppsspp_jni.so, PPSSPP's Java code + Emuvo's MbBridge, resources
# and assets. Without them the module keeps only the libretro core.
PSPDIR="$ROOT/core_psp/src/ppsspp"
rm -rf "$PSPDIR"
if [ -f "$IN/libppsspp_jni.so" ] && [ -d "$IN/ppsspp-android/java" ]; then
  mkdir -p "$ROOT/core_psp/src/main/jniLibs/arm64-v8a" "$PSPDIR"
  cp "$IN/libppsspp_jni.so" "$ROOT/core_psp/src/main/jniLibs/arm64-v8a/"
  cp -R "$IN/ppsspp-android/java" "$PSPDIR/java"
  cp -R "$ROOT/tools/cores/ppsspp/java/." "$PSPDIR/java/"
  cp -R "$IN/ppsspp-android/res" "$PSPDIR/res"
  # the theme named in the module manifest lives in the base app (app/src/main/res); launcher
  # icons, the shortcut screen and the file pickers' proxy screens are not used inside Emuvo
  # (and the icon files would collide with the app's own in the bundle)
  rm -f "$PSPDIR/res/values/styles.xml" "$PSPDIR/res/values-v28/styles.xml" \
    "$PSPDIR/java/org/ppsspp/ppsspp/ShortcutActivity.java"
  rm -rf "$PSPDIR"/res/mipmap-* "$PSPDIR"/res/drawable-*
  cp -R "$IN/ppsspp-android/assets" "$PSPDIR/assets"
  trim_ppsspp "$PSPDIR/assets"
  echo "placed PPSSPP engine -> core_psp" >&2
else
  echo "no PPSSPP engine (libppsspp_jni.so / ppsspp-android): core_psp has the libretro core only" >&2
fi
# Dolphin's own Android engine inside the GameCube/Wii module (core_dolphin/build.gradle uses
# src/dolphin when its java dir exists; docs/dolphin-engine.md): libdolphinmain.so (+ GPU driver
# hook libraries), Dolphin's patched Kotlin code, resources and Sys. The libretro Dolphin core was
# removed (B1, owner-approved night 6): the engine is the only one.
DOLDIR="$ROOT/core_dolphin/src/dolphin"
rm -rf "$DOLDIR"
if [ -f "$IN/dolphin-android/jni/libdolphinmain.so" ] && [ -d "$IN/dolphin-android/java" ]; then
  mkdir -p "$ROOT/core_dolphin/src/main/jniLibs/arm64-v8a" "$DOLDIR"
  cp "$IN"/dolphin-android/jni/*.so "$ROOT/core_dolphin/src/main/jniLibs/arm64-v8a/"
  cp -R "$IN/dolphin-android/java" "$DOLDIR/java"
  cp -R "$IN/dolphin-android/res" "$DOLDIR/res"
  cp -R "$IN/dolphin-android/assets" "$DOLDIR/assets"
  trim_dolphin "$DOLDIR/assets/Sys"
  # no "Press Back to access the menu" toast at the game start: Emuvo's ⋮ button and menu are the
  # menu (Java only, so done here: the cached engine build stays as it is)
  EMU="$DOLDIR/java/org/dolphinemu/dolphinemu/activities/EmulationActivity.kt"
  if [ -f "$EMU" ]; then
    perl -0pi -e 's/\n\s*Toast\.makeText\(this, R\.string\.emulation_menu_help, Toast\.LENGTH_LONG\)\.show\(\)//' "$EMU"
    grep -q "emulation_menu_help" "$EMU" && echo "WARNING: Dolphin menu toast not removed (EmulationActivity changed)" >&2
  fi
  # Dolphin's toasts and alert windows become Emuvo's notices / dialogs while Emuvo's game
  # screen is open (MbBridge.showNotice / showAlert, core_dolphin/src/mb)
  NL="$DOLDIR/java/org/dolphinemu/dolphinemu/NativeLibrary.kt"
  if [ -f "$NL" ]; then
    perl -0pi -e 's/(fun displayToastMsg\(text: String, long_length: Boolean\) \{\n)/$1        if (MbBridge.showNotice(text)) return \/\/ Modified by Emuvo, 2026-11-22\n/; s/(\n(\s*)AlertMessage\.newInstance\(caption, text, yesNo, isWarning\)\n\s*\.show\(fragmentManager, "AlertMessage"\))/\n$2if (!MbBridge.showAlert(caption, text, yesNo)) \/\/ Modified by Emuvo, 2026-11-22$1/; s/result = AlertMessage\.getAlertResult\(\)/result = if (MbBridge.alertHandled()) MbBridge.alertResult() else AlertMessage.getAlertResult()/' "$NL"
    grep -q "MbBridge.showNotice" "$NL" && grep -q "MbBridge.showAlert" "$NL" && grep -q "MbBridge.alertResult" "$NL" \
      || echo "WARNING: Dolphin messages not routed to Emuvo (NativeLibrary changed)" >&2
  fi
  # Dolphin saves its settings in onStop: before its folders are ready (a screen turn while a
  # broken file starts) the native config does not exist yet and it crashed (job 1122-1135u)
  EA="$DOLDIR/java/org/dolphinemu/dolphinemu/activities/EmulationActivity.kt"
  if [ -f "$EA" ]; then
    perl -0pi -e 's/(override fun onStop\(\) \{\n\s*super\.onStop\(\)\n)(\s*)settings\.saveSettings\(\)/$1$2if (org.dolphinemu.dolphinemu.utils.DirectoryInitialization.areDolphinDirectoriesReady()) settings.saveSettings() \/\/ Modified by Emuvo, 2026-11-22/' "$EA"
    grep -q "areDolphinDirectoriesReady()) settings.saveSettings()" "$EA" \
      || echo "WARNING: Dolphin's onStop settings save not guarded (EmulationActivity changed)" >&2
    # FEATURE PACK 02 §1: Dolphin does not set the screen orientation itself (on every resume it asked for its
    # own setting and fought Emuvo's Автоповорот: the Wii screen was re-created in a loop). Java only: the
    # cached engine build stays as it is.
    perl -0pi -e 's/\n(\s*)requestedOrientation = IntSetting\.MAIN_EMULATION_ORIENTATION\.int\n/\n$1\/\/ (orientation: Emuvo\x27s, MbDolphinActivity — Modified by Emuvo, 2026-12-08)\n/' "$EA"
    grep -q "requestedOrientation = IntSetting.MAIN_EMULATION_ORIENTATION" "$EA" \
      && echo "WARNING: Dolphin still sets the orientation (EmulationActivity changed)" >&2
  fi
  # launcher icons belong to Dolphin's own app (and would collide with Emuvo's in the
  # universal APK, where the modules are fused)
  rm -rf "$DOLDIR"/res/mipmap-*
  # Dolphin's on-screen buttons (InputOverlay: GameCube pad, Wii Remote, Nunchuk, Classic) and logos
  blank_drawables "$DOLDIR/res" '^(gcpad|gcwii|wiimote|classic|nunchuk)_|^ic_dolphin|^no_banner$|^ic_(gamecube|wii)$'
  # Dolphin's own Android UI out of the code: Emuvo's trimmed EmulationActivity / Fragment, no
  # Dolphin alert / consent / folder picker windows, and every class and layout nothing kept uses
  # deleted (tools/cores/dolphin/trim-ui.py; list in core_dolphin/src/dolphin/MB_TRIMMED.txt)
  python3 "$ROOT/tools/cores/dolphin/trim-ui.py" "$DOLDIR" "$ROOT/core_dolphin/src/mb" "$ROOT/tools/cores/dolphin/ui"
  # (B1: the libretro Dolphin and its Sys files are never kept)
  rm -f "$ROOT/core_dolphin/src/main/jniLibs/arm64-v8a/libdolphin_libretro_android.so"
  rm -rf "$ROOT/core_dolphin/src/main/assets/system/dolphin-emu"
  echo "placed Dolphin engine -> core_dolphin" >&2
else
  echo "!! no Dolphin engine (dolphin-android): GameCube/Wii cannot run (no libretro core since B1)" >&2
fi
# Flycast's own Android engine inside the Dreamcast module (core_dc/build.gradle uses src/flycast
# when its java dir exists; docs/flycast-engine.md): libflycast.so (+ GPU driver hook libraries),
# Flycast's patched Java code and its string resources. The Flycast libretro core was removed
# (B1, owner-approved night 6): the engine is the only one.
FCDIR="$ROOT/core_dc/src/flycast"
rm -rf "$FCDIR"
if [ -f "$IN/flycast-android/jni/libflycast.so" ] && [ -d "$IN/flycast-android/java" ]; then
  mkdir -p "$ROOT/core_dc/src/main/jniLibs/arm64-v8a" "$FCDIR"
  # only libflycast.so: the libadrenotools hook libraries have the same names as Dolphin's (core_dolphin)
  # and bundletool refuses the same entry with different content in two modules; Flycast's custom GPU
  # drivers are not offered then
  cp "$IN/flycast-android/jni/libflycast.so" "$ROOT/core_dc/src/main/jniLibs/arm64-v8a/"
  cp -R "$IN/flycast-android/java" "$FCDIR/java"
  cp -R "$IN/flycast-android/res" "$FCDIR/res"
  # game vibration (Puru Puru pack): a gamepad without a vibration motor passes it to the phone,
  # and Emuvo's game-vibration setting off stops it (Java only, so done here: the cached
  # engine build stays as it is)
  IDM="$FCDIR/java/com/flycast/emulator/periph/InputDeviceManager.java"
  if [ -f "$IDM" ]; then
    perl -0pi -e 's/return vibrator\.hasVibrator\(\) \? vibrator : null;/return vibrator.hasVibrator() ? vibrator : (Vibrator)Emulator.getAppContext().getSystemService(Context.VIBRATOR_SERVICE);/; s/(private boolean rumble\(int i, float power, float inclination, int duration_ms\)\s*\{)/$1\n        if (!app.emuvo.common.PadRumble.enabled(Emulator.getAppContext()) || !app.emuvo.common.Haptics.master(Emulator.getAppContext())) return true;/' "$IDM"
    grep -q "PadRumble.enabled" "$IDM" && grep -q "hasVibrator() ? vibrator : (Vibrator)" "$IDM" \
      || echo "WARNING: Flycast vibration change not applied (InputDeviceManager changed)" >&2
  fi
  # launcher icons, banner, file provider and network config belong to Flycast's own app (and the
  # icon files would collide with Emuvo's in the universal APK, where the modules are fused)
  rm -rf "$FCDIR"/res/drawable-* "$FCDIR"/res/mipmap-* "$FCDIR/res/xml" "$FCDIR/res/values/donottranslate.xml"
  # (B1: the libretro Flycast is never kept)
  rm -f "$ROOT/core_dc/src/main/jniLibs/arm64-v8a/libflycast_libretro_android.so"
  echo "placed Flycast engine -> core_dc" >&2
else
  echo "!! no Flycast engine (flycast-android): Dreamcast cannot run (no libretro core since B1)" >&2
fi
# PS2 on ARMSX2's libretro core (Vulkan) inside the module core_ps2_armsx2 (its build.gradle compiles
# the game screen when src/armsx2/assets exists, docs/armsx2-engine.md): the core, and its resources
# as module assets (the game screen copies them to <system>/pcsx2/resources). Emuvo's frontend
# libmbps2.so is added by the CI pipeline (tools/ps2front, a library of its own).
A2DIR="$ROOT/core_ps2_armsx2/src/armsx2"
rm -rf "$A2DIR" "$ROOT/core_ps2_armsx2/src/main/assets/system/pcsx2" \
  "$ROOT/core_ps2_armsx2/src/main/jniLibs/arm64-v8a/libemucore_4k.so"
if [ -f "$IN/libarmsx2_libretro_android.so" ] && [ -d "$IN/armsx2-resources" ]; then
  mkdir -p "$ROOT/core_ps2_armsx2/src/main/jniLibs/arm64-v8a" "$A2DIR/assets/armsx2"
  cp "$IN/libarmsx2_libretro_android.so" "$ROOT/core_ps2_armsx2/src/main/jniLibs/arm64-v8a/"
  cp -R "$IN/armsx2-resources" "$A2DIR/assets/armsx2/resources"
  trim_armsx2 "$A2DIR/assets/armsx2/resources"
  # A-013 (R03): the arcade boards' data (Namco System 246 card images) is for Development's arcade systems only;
  # Production's PS2 (discs) does not read it
  if [ "$EDITION" = prod ] && [ -d "$A2DIR/assets/armsx2/resources/arcade" ]; then
    rm -rf "$A2DIR/assets/armsx2/resources/arcade"
    echo "removed ARMSX2 resources/arcade (not in edition $EDITION)" >&2
  fi
  echo "placed ARMSX2 libretro core -> core_ps2_armsx2" >&2
else
  rm -f "$ROOT/core_ps2_armsx2/src/main/jniLibs/arm64-v8a/libarmsx2_libretro_android.so"
  echo "no ARMSX2 core (libarmsx2_libretro_android.so / armsx2-resources): core_ps2_armsx2 stays empty" >&2
fi

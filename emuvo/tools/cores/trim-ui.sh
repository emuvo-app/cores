#!/usr/bin/env bash
# Takes the engines' own look out of what place-cores.sh placed into the game modules: their
# menus' pictures, sounds, fonts, themes, debugger pages and the game databases Emuvo's
# library already has. Only files the running game does not need go; what the games and the
# consoles' own system windows need stays (docs/licences.md "What Emuvo leaves out").
# Sourced by place-cores.sh; each function takes the placed directory and prints what it removed.
# Copyright (C) 2026 Emuvo. SPDX-License-Identifier: MIT

_trim_rm() { # dir paths...
  local d="$1"; shift; local n=0 f
  for f in "$@"; do
    for p in $d/$f; do [ -e "$p" ] && { rm -rf "$p"; n=$((n+1)); }; done
  done
  echo "$n"
}

# PPSSPP (core_psp/src/ppsspp/assets). PPSSPP builds its UI atlas from ui_images/images.svg and
# buttons.svg at start and cannot start without them: they become an empty picture of Emuvo's
# (nothing of PPSSPP's artwork, the atlas holds only its built-in white / empty squares).
# Stays: flash0 (PSP fonts), vfpu, ppge_atlas (the PSP's own save / load windows), compat.ini,
# asciifont_atlas (PPSSPP's text fallback), shaders, knownfuncs.ini, langregion.ini, the network
# files, lang/en_US.ini (the PSP's system windows' words; other languages fall back to English).
trim_ppsspp() {
  local a="$1"; [ -d "$a" ] || return 0
  local n
  n=$(_trim_rm "$a" 'sfx_*.wav' 'Roboto_Condensed-*.ttf' 'Inconsolata-Regular.ttf' debugger themes \
    redump.csv gamecontrollerdb.txt compatvr.ini upload mime font_atlas.zim font_atlas.meta \
    'ui_images/*.png' ui_images/svg_sources.txt)
  if [ -d "$a/lang" ]; then
    find "$a/lang" -type f ! -name 'en_US.ini' -delete
  fi
  mkdir -p "$a/ui_images"
  for s in images.svg buttons.svg; do
    printf '<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16"></svg>\n' > "$a/ui_images/$s"
  done
  echo "trimmed PPSSPP: $n entries, lang except en_US, ui_images/*.svg emptied" >&2
}

# ARMSX2 (core_ps2_armsx2/src/armsx2/assets/armsx2/resources). Stays: GameIndex.yaml (per-game
# fixes), shaders, upscale, patches.zip, armsx2_overrides.yaml, arcade, licenses, and
# fonts/Roboto-Regular.ttf: the core's ImGui layer must have it to start the GS (nothing is drawn
# with it: OSD off in armsx2-defaults.ini).
trim_armsx2() {
  local r="$1"; [ -d "$r" ] || return 0
  local n
  n=$(_trim_rm "$r" fullscreenui sounds cover-placeholder.png RedumpDatabase.yaml \
    fonts/RobotoMono-Medium.ttf fonts/fa-solid-900.ttf fonts/promptfont.otf fonts/promptfont-license \
    'fonts/*emoji*' 'icons')
  echo "trimmed ARMSX2: $n entries" >&2
}

# Dolphin (core_dolphin/src/dolphin/assets/Sys). Stays: GC (fonts, IPL), Wii (shared2 ...),
# GameSettings, Load/GraphicMods, Shaders, Resources needed by the core, ApprovedInis.json,
# codehandler.bin.
trim_dolphin() {
  local s="$1"; [ -d "$s" ] || return 0
  local n
  n=$(_trim_rm "$s" 'wiitdb-*.txt' 'triforcetdb-*.txt' totaldb.dsy)
  echo "trimmed Dolphin Sys: $n entries" >&2
}

# An engine's own on-screen button pictures, logos and launcher art: each such drawable becomes one
# transparent 1x1 PNG of Emuvo's (same name, so the engine's code still finds and decodes it,
# but none of its artwork is in the APK). res dir, extended regex of base names.
blank_drawables() {
  local res="$1" re="$2"; [ -d "$res" ] || return 0
  local names n=0 f b
  names=$(for f in "$res"/drawable*/*; do [ -f "$f" ] || continue; b=$(basename "$f"); b=${b%%.*}
    if echo "$b" | grep -Eq "$re"; then echo "$b"; fi; done | sort -u)
  for b in $names; do
    rm -f "$res"/drawable*/"$b".*
    mkdir -p "$res/drawable-nodpi"
    printf '%s' 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGNgYGBgAAAABQABpfZFQAAAAABJRU5ErkJggg==' \
      | base64 -d > "$res/drawable-nodpi/$b.png" 2>/dev/null || printf '%s' 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGNgYGBgAAAABQABpfZFQAAAAABJRU5ErkJggg==' | base64 -D > "$res/drawable-nodpi/$b.png"
    n=$((n+1))
  done
  echo "blanked $n drawables in $res" >&2
}

# Gradle's incremental resource / asset merge remembers the placed files of the last build; files
# that moved to another qualifier (drawable-nodpi) then count twice ("Duplicate resources"). The
# merge state of the trimmed modules is dropped (the merge is redone, the rest of the build stays).
reset_merge_state() { # module dir...
  local m
  for m in "$@"; do
    rm -rf "$m/build/intermediates/incremental" "$m/build/intermediates/merged_res" \
      "$m/build/intermediates/merged_res_blame_folder" "$m/build/intermediates/assets" 2>/dev/null || true
  done
}

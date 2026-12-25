# (owner 2026-12-21 «32 битке қосылатындарын қосшы», 32-bit stage 4) Sourced by tools/cores/build-cores.sh after its
# functions when CORES_ABI=armeabi-v7a. The build arms written for arm64 only (their targets, triplets and
# compilers named in the text) are rewritten here for 32-bit ARM, so build-cores.sh itself and the arm64 cores'
# cache keys stay as they were. Every library a 32-bit build hands back is checked to be 32-bit ARM.
abi32_sed() {
  sed -f "$ROOT/tools/abi32/v7a.sed"
}
# (w699: the Mac's bash 3.2 did not read back `declare -f` of these functions) the rewrite is done on the script's
# text instead: a rewritten copy of build-cores.sh (its build_one named build_one_v7a) is run in place of it, and
# that copy sources this file again (ABI32_T=1), which then only adds the build_one below.
if [ -z "${ABI32_T:-}" ]; then
  abi32_t="$ROOT/tools/cores/.build-cores-v7a.sh"
  abi32_sed < "$ROOT/tools/cores/build-cores.sh" | sed 's/^build_one() {/build_one_v7a() {/' > "$abi32_t"
  ABI32_T=1 exec bash "$abi32_t" "$@"
fi
build_one() {
  [ -n "$ONLY" ] && [ "$ONLY" != "$1" ] && return 0
  case "$1" in ikemen|love|eka2l1|armsx3|armsx2|azahar|vita3k|cemu|box64|dolphin_engine)
    # 64-bit-only engines; Ikemen's build.sh and LÖVE's LuaJIT (a 32-bit host compiler) are arm64-only too
    echo "!! $1: not for 32-bit ARM" >&2; return 1 ;;
  esac
  build_one_v7a "$@" || return 1
  local f bad=0 cls
  while IFS= read -r f; do
    cls=$("$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-readelf -h "$f" 2>/dev/null | awk '/Class:/{c=$2} /Machine:/{m=$2} END{print c" "m}')
    [ "$cls" = "ELF32 ARM" ] || { echo "!! $1: $(basename "$f") is not a 32-bit ARM library ($cls)" >&2; bad=1; }
  done < <(find "$OUT" -name '*.so' -type f)
  [ "$bad" = 0 ] || { find "$OUT" -name '*.so' -type f -delete; return 1; }
}

#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Gets the upstream source tree of each component of this release, at the exact commit Emuvo built,
# with the submodules Emuvo's build uses. Reads components/*/UPSTREAM (written for every release).
#
#   ./fetch-upstream.sh [--dest DIR] [--from-mirror URL-or-DIR] [--list] [COMPONENT...]
#
# --dest DIR      where the trees go (default: upstream-src). Each tree is DIR/<NAME> (NAME from
#                 UPSTREAM), the folder name Emuvo's tools/cores/build-cores.sh expects in CORES_WORK,
#                 so `CORES_WORK=upstream-src bash emuvo/tools/cores/build-cores.sh <NAME>` builds
#                 from these trees without fetching them again.
# --from-mirror   take the trees from Emuvo's mirror archives (the release assets listed in MIRRORS.md;
#                 a URL prefix or a local folder) instead of the upstream repositories; each archive is
#                 checked against MIRRORS.sha256.
# --list          print the components, their repositories and commits, and stop.
# No COMPONENT: all components that have an upstream repository.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
DEST="upstream-src"; MIRROR=""; LIST=0; ONLY=()
while [ $# -gt 0 ]; do
  case "$1" in
    --dest) DEST="$2"; shift 2 ;;
    --from-mirror) MIRROR="$2"; shift 2 ;;
    --list) LIST=1; shift ;;
    -h|--help) sed -n '3,19p' "$0"; exit 0 ;;
    -*) echo "unknown option $1" >&2; exit 2 ;;
    *) ONLY+=("$1"); shift ;;
  esac
done

val() { # file key -> value
  sed -n "s/^$2=//p" "$1" | head -1
}
sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }

rc=0
for u in "$HERE"/components/*/UPSTREAM; do
  id=$(val "$u" ID); name=$(val "$u" NAME); repo=$(val "$u" REPO); commit=$(val "$u" COMMIT)
  skip=$(val "$u" SKIP_SUBMODULES); mirror=$(val "$u" MIRROR_ARCHIVE)
  if [ ${#ONLY[@]} -gt 0 ]; then
    case " ${ONLY[*]} " in *" $id "*) ;; *) continue ;; esac
  fi
  case "$repo" in http*://*|git@*) ;; *) continue ;; esac
  if [ "$LIST" = 1 ]; then printf '%-24s %s @ %s\n' "$id" "$repo" "${commit:-UNKNOWN}"; continue; fi
  if ! echo "$commit" | grep -qE '^[0-9a-f]{40}$'; then
    echo "!! $id: no exact commit recorded (see components/$id/STATUS): skipped" >&2; rc=1; continue
  fi
  dir="$DEST/$name"
  echo "== $id: $repo @ $commit -> $dir" >&2
  if [ -n "$MIRROR" ]; then
    [ -n "$mirror" ] || { echo "!! $id: no mirror archive for this release" >&2; rc=1; continue; }
    mkdir -p "$DEST/.mirror"
    case "$MIRROR" in
      http*://*) curl -fL --retry 3 -o "$DEST/.mirror/$mirror" "${MIRROR%/}/$mirror" ;;
      *) cp "$MIRROR/$mirror" "$DEST/.mirror/$mirror" ;;
    esac
    want=$(awk -v f="$mirror" '$2 == f { print $1 }' "$HERE/MIRRORS.sha256")
    got=$(sha256 "$DEST/.mirror/$mirror" | cut -d' ' -f1)
    [ -n "$want" ] && [ "$want" = "$got" ] || { echo "!! $id: $mirror does not match MIRRORS.sha256" >&2; rc=1; continue; }
    rm -rf "$dir" "$DEST/.mirror/x"; mkdir -p "$DEST/.mirror/x"
    tar -xzf "$DEST/.mirror/$mirror" -C "$DEST/.mirror/x"
    mv "$DEST/.mirror/x/"*/upstream "$dir"
    rm -rf "$DEST/.mirror/x"
    continue
  fi
  if [ ! -d "$dir/.git" ]; then
    git init -q "$dir"
    git -C "$dir" remote add origin "$repo"
  fi
  if [ "$(git -C "$dir" rev-parse HEAD 2>/dev/null || true)" != "$commit" ]; then
    git -C "$dir" fetch -q --depth 1 origin "$commit" || git -C "$dir" fetch -q origin
    git -C "$dir" checkout -q --detach "$commit"
  fi
  [ "$(git -C "$dir" rev-parse HEAD)" = "$commit" ] || { echo "!! $id: checkout is not at $commit" >&2; rc=1; continue; }
  # the submodules Emuvo's build switches off (never used on Android) stay out, as in build-cores.sh
  for m in $skip; do git -C "$dir" config "submodule.$m.update" none; done
  git -C "$dir" submodule update -q --init --recursive --depth 1 2>/dev/null \
    || git -C "$dir" submodule update -q --init --depth 1 || { echo "!! $id: submodules" >&2; rc=1; }
done
exit "$rc"

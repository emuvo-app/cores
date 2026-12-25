#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Copyright (C) 2026 Emuvo
#
# The LGPL source package of libmbffmpeg.so for a release (publish it next to the release / send it on
# request): FFmpeg at the pinned commit + build-mbffmpeg.sh + mbffmpeg.map + README-LGPL.md.
# Contains NO Emuvo closed code (not mbatrac.c, not build-atrac.sh).
#   make-source-bundle.sh <out-dir> [ffmpeg git tree, default build/atrac/ffmpeg]
# -> <out-dir>/emuvo-libmbffmpeg-n7.1.1-src.tar.gz (+ .sha256)
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../../.." && pwd)"
OUTDIR="${1:?out dir}"; SRC="${2:-$ROOT/build/atrac/ffmpeg}"
COMMIT=$(sed -n 's/^FFMPEG_COMMIT=\([0-9a-f]*\).*/\1/p' "$HERE/build-mbffmpeg.sh")
[ -n "$COMMIT" ] || { echo "no FFMPEG_COMMIT in build-mbffmpeg.sh" >&2; exit 1; }
git -C "$SRC" cat-file -e "$COMMIT^{commit}" 2>/dev/null || { echo "$SRC does not hold commit $COMMIT (run build-atrac.sh first)" >&2; exit 1; }
mkdir -p "$OUTDIR"; OUTDIR="$(cd "$OUTDIR" && pwd)"
NAME=emuvo-libmbffmpeg-n7.1.1-src
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/$NAME"
git -C "$SRC" archive --format=tar --prefix=ffmpeg/ "$COMMIT" | tar -x -C "$T/$NAME"
cp "$HERE/build-mbffmpeg.sh" "$HERE/mbffmpeg.map" "$HERE/README-LGPL.md" "$T/$NAME/"
echo "$COMMIT" > "$T/$NAME/FFMPEG_COMMIT.txt"
# never Emuvo's closed files in the public package
if grep -rlq "All rights reserved" "$T/$NAME"/*.sh "$T/$NAME"/*.map "$T/$NAME"/*.md; then echo "closed file in the bundle" >&2; exit 1; fi
tar -C "$T" -czf "$OUTDIR/$NAME.tar.gz" "$NAME"
(cd "$OUTDIR" && { sha256sum "$NAME.tar.gz" 2>/dev/null || shasum -a 256 "$NAME.tar.gz"; } > "$NAME.tar.gz.sha256")
ls -la "$OUTDIR/$NAME.tar.gz" >&2

#!/usr/bin/env python3
"""(2026-12-22, 32-bit stage 4) openMSX's 3rd-party build for 32-bit ARM: libtheora's ARM assembly (made for GNU as
through its arm2gnu.pl) does not assemble with the NDK's clang: Theora is configured with --disable-asm (C code).
Usage: openmsx-v7a.py <openmsx source dir>"""
import sys
p = sys.argv[1] + "/build/3rdparty.mk"
s = open(p).read()
old = "\t\t--disable-encode \\\n\t\t--disable-examples \\\n"
if "--disable-asm" not in s:
    assert old in s, "3rdparty.mk theora"
    s = s.replace(old, old + "\t\t--disable-asm \\\n", 1)
    open(p, "w").write(s)
print("openmsx v7a: theora --disable-asm")
# (w704) 32-bit bionic defines PAGE_SIZE as a macro (<bits/page_size.h>): openMSX's own constants of that name
import os, re
src = sys.argv[1] + "/src"
n = 0
for d, _, files in os.walk(src):
    for f in files:
        if not f.endswith((".cc", ".hh", ".cpp", ".h")):
            continue
        p = os.path.join(d, f)
        t = open(p, encoding="utf-8", errors="surrogateescape").read()
        if not re.search(r"\bPAGE_SIZE\b", t) or "Emuvo 32-bit: PAGE_SIZE" in t:
            continue
        guard = "#ifdef PAGE_SIZE // Emuvo 32-bit: PAGE_SIZE is a macro of 32-bit bionic\n#undef PAGE_SIZE\n#endif\n"
        i = t.find("namespace openmsx")
        t = (t[:i] + guard + t[i:]) if i >= 0 else (guard + t)
        open(p, "w", encoding="utf-8", errors="surrogateescape").write(t)
        n += 1
print("openmsx v7a: PAGE_SIZE guard in %d files" % n)

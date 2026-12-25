#!/usr/bin/env python3
"""(owner 2026-12-21, 32-bit stage 3) The platforms a 32-bit device shows because their libretro core was built
for armeabi-v7a: every Platform enum entry whose core library sits in some module's jniLibs/armeabi-v7a.
Usage: platforms32.py <repo root> <already listed ids, comma-separated>. Prints the new ids, comma-separated."""
import glob, os, re, sys
root, have = sys.argv[1], set(filter(None, sys.argv[2].split(",")))
built = {os.path.basename(p)[3:-len("_libretro_android.so")]
         for p in glob.glob(os.path.join(root, "*/src/main/jniLibs/armeabi-v7a/lib*_libretro_android.so"))}
src = open(os.path.join(root, "common/src/main/java/app/emuvo/common/Platform.java")).read()
out = []
for pid, core in re.findall(r'^\s*[A-Z0-9_]+\("([^"]+)",\s*"[^"]*",\s*"([^"]+)"', src, re.M):
    if core in built and pid not in have and pid not in out:
        out.append(pid)
print(",".join(out))

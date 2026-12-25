#!/usr/bin/env python3
"""Emuvo patch for the 32-bit ARM build only (2026-12-16, owner: «Барлық эмуляторда телефон мен телевизорда
жалғастыруға болатын болсын»).

clownmdemu saves its state as a raw copy of its C structs (retro_serialize = memcpy of ClownMDEmu_StateBackup and
CDReader_StateBackup). Its "C89" integer types are built on `long` (cc_s32l, cc_u32l, cc_s32f, cc_u32f) and the CD
frame index on size_t: 8 bytes on arm64, 4 on armeabi-v7a. So a phone's (arm64) resume point read by the TV's
32-bit build lands on the wrong fields: black screen (owner's Xiaomi TV box, Battle City, 2026-12-16), or a crash.

On armeabi-v7a these types become the 64-bit `long long` (and the frame index `unsigned long long`): every state
struct then has the arm64 build's exact layout (checked field by field with clang's record layouts, and by running
both builds: a state made by one continues with the same frames in the other — tools/xabi). The arithmetic is the
arm64 build's own (the core already runs with 64-bit `long` there). The arm64 build is NOT patched: its states stay
as they are.

usage: lp64-state.py <clownmdemu source dir>
"""
import os, sys

src = sys.argv[1]
done = 0
for root, dirs, files in os.walk(src):
    for f in files:
        if f != 'clowncommon.h':
            continue
        p = os.path.join(root, f)
        s = open(p).read()
        n = s
        for a, b in (('typedef signed long cc_s32l;', 'typedef signed long long cc_s32l;'),
                     ('typedef unsigned long cc_u32l;', 'typedef unsigned long long cc_u32l;'),
                     ('typedef signed long cc_s32f;', 'typedef signed long long cc_s32f;'),
                     ('typedef unsigned long cc_u32f;', 'typedef unsigned long long cc_u32f;')):
            if a not in n:
                sys.exit('lp64-state: %s: %r not found' % (p, a))
            n = n.replace(a, b)
        # their printf formats with them ("l…" → "ll…"): a 64-bit value printed with %ld on 32-bit ARM would shift
        # every later argument of the log line
        import re
        n = re.sub(r'(#define CC_PRI[diouxX](?:LEAST|FAST)32 )"l([diouxX])"', r'\1"ll\2"', n)
        open(p, 'w').write(n)
        done += 1
p = os.path.join(src, 'common', 'cd-reader.h')
s = open(p).read()
a = 'typedef size_t  CDReader_FrameIndex;'
if a not in s:
    sys.exit('lp64-state: cd-reader.h: frame index typedef not found')
open(p, 'w').write(s.replace(a, 'typedef unsigned long long CDReader_FrameIndex;'))
if done == 0:
    sys.exit('lp64-state: no clowncommon.h')
print('lp64-state: %d clowncommon.h + cd-reader.h patched' % done)

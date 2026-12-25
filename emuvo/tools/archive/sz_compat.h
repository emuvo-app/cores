/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * Included into every 7-Zip C++ source (build-archive.sh): timespec_get comes with Android 10
 * (API 29), the app runs from Android 6; 7-Zip calls it when <time.h> has TIME_UTC.
 */
#pragma once
#include <time.h>
#ifdef __cplusplus
extern "C"
#endif
int mb_timespec_get(struct timespec *ts, int base);
#define timespec_get mb_timespec_get

/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

/**
 * Debug builds, game processes: disk / network work on the main thread and leaked closeables go
 * to the log (tag StrictMode; tools/ci/strict-scan.sh, cpu-check.sh), only after
 * {@code adb shell setprop debug.emuvo.strictmode 1} (as the main module does).
 */
final class GameStrictMode {
	private GameStrictMode() {
	}

	static void enable() {
		if (!"1".equals(ProcessRules.sysProp("debug.emuvo.strictmode"))) return;
		android.os.StrictMode.setThreadPolicy(new android.os.StrictMode.ThreadPolicy.Builder()
				.detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build());
		android.os.StrictMode.setVmPolicy(new android.os.StrictMode.VmPolicy.Builder()
				.detectLeakedClosableObjects().detectLeakedRegistrationObjects().penaltyLog().build());
		android.util.Log.d("MBTEST", "strictmode on pid " + android.os.Process.myPid());
	}
}

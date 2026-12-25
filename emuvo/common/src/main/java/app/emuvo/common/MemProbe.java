/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.os.Build;
import android.os.Debug;
import android.util.Log;

import java.util.Locale;


/**
 * Debug builds only: one log line with this process's memory, for tools/ci/mem-cycle.sh and
 * by hand ("adb logcat -s MBTEST | grep 'mem java='"):
 * <pre>MBTEST mem java=12.3 native=45.6 pss=123456 gfx=7890 at=game-exit proc=app.emuvo.emulator.debug</pre>
 * java: used Java heap (MB, Runtime), native: allocated native heap (MB, includes bitmap
 * pixels), pss / gfx: total PSS and its graphics part (KB, Debug.MemoryInfo, read from
 * /proc/self/smaps: a few ms to some tens of ms, so the library's call runs on its own thread).
 * Release builds: does nothing.
 */
public final class MemProbe {
	private MemProbe() {
	}

	/** Logs at once on the calling thread (a game screen's onDestroy: the process may end right after). */
	public static void now(String where) {
		if (!BuildConfig.DEBUG) return;
		try {
			Runtime rt = Runtime.getRuntime();
			double javaMb = (rt.totalMemory() - rt.freeMemory()) / 1048576.0;
			double nat = Debug.getNativeHeapAllocatedSize() / 1048576.0;
			Debug.MemoryInfo mi = new Debug.MemoryInfo();
			Debug.getMemoryInfo(mi);
			String gfx = "?";
			if (Build.VERSION.SDK_INT >= 23) {
				String g = mi.getMemoryStat("summary.graphics");
				if (g != null) gfx = g;
			}
			Log.d("MBTEST", String.format(Locale.ROOT, "mem java=%.1f native=%.1f pss=%d gfx=%s at=%s proc=%s",
					javaMb, nat, mi.getTotalPss(), gfx, where, processName()));
		} catch (Throwable t) {
			Log.d("MBTEST", "mem probe failed: " + t);
		}
	}

	/** Same, on a short-lived background thread (the library's onResume: no work on the UI thread). */
	public static void later(String where) {
		if (!BuildConfig.DEBUG) return;
		Thread t = new Thread(() -> now(where), "mem-probe");
		t.setPriority(Thread.MIN_PRIORITY);
		t.start();
	}

	static String processName() {
		if (Build.VERSION.SDK_INT >= 28) return android.app.Application.getProcessName();
		try (java.io.FileInputStream in = new java.io.FileInputStream("/proc/self/cmdline")) {
			byte[] b = new byte[256];
			int n = in.read(b);
			int end = 0;
			while (end < n && b[end] != 0) end++;
			return new String(b, 0, end);
		} catch (java.io.IOException e) {
			return "?";
		}
	}
}

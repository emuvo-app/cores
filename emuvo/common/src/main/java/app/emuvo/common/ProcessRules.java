/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Set;
import java.util.TreeSet;

/**
 * Debug builds: checks that no Google Play library (Feature Delivery / SplitCompat, Billing,
 * Integrity, AdMob / UMP) runs in this process and, in the game processes, none of Emuvo's closed store /
 * billing classes. Game processes and ":midlet" call it when their screen opens (and once more
 * 20 s later); the line "MBTEST process rules &lt;process&gt;: ok" or "... VIOLATION &lt;what&gt;" is read
 * by the CI (tools/ci/licence-rules.sh). Release builds: does nothing.
 *
 * <p>It does not ask the class loader whether a class is loaded: on ART, findLoadedClass of a
 * dex class loader looks the class up in the dex files and defines it, so every class of the APK
 * looks "loaded" (and the check itself would load them). Instead it looks for what running them
 * leaves behind:
 * <ul>
 * <li>Emuvo's own classes that use the Google libraries (purchases, licence client, store,
 * module installs, the library screen) call {@link #loaded} from their static initializer;</li>
 * <li>SplitCompat adds its split files (files/splitcompat) to the class loader;</li>
 * <li>the Play libraries' worker threads ("PlayBillingLibrary", Play Core, Integrity);</li>
 * <li>LibretroDroid's native library in /proc/self/maps outside ":retro".</li>
 * </ul>
 * {@link #checkClasses} lists the classes that really are loaded, from a heap dump of the process
 * (its LOAD CLASS records; debug builds, on request: tools/ci/n64-test.sh, or after
 * {@code adb shell setprop debug.emuvo.classcheck 1} 20 s after a game screen opens): no
 * class of the main module (app) in a game process, and in ":n64" no AndroidX, Material,
 * Kotlin or com.google class (GLideN64 is GPL-2.0 only; docs/licences.md). The line is
 * "MBTEST process classes &lt;process&gt;: ok &lt;count&gt;" or "... VIOLATION &lt;classes&gt;".
 */
public final class ProcessRules {
	private static final Set<String> LOADED = new TreeSet<>();
	private static boolean classesChecked;
	private static final String[] THREADS = {"PlayBilling", "PlayCore", "play-core", "Integrity", "MbAdsInit"};
	/** ":midlet" may run Emuvo's own closed code (offline licence check), not GPL */
	private static final String[] MIDLET_ALLOWED = {"closed:"};

	private ProcessRules() {
	}

	/** Called from the static initializer of Emuvo's classes that use a Google library. */
	public static void loaded(String what) {
		if (!BuildConfig.DEBUG) return;
		synchronized (LOADED) {
			LOADED.add(what);
		}
	}

	public static void check(Context c) {
		if (!BuildConfig.DEBUG) return;
		runCheck(c);
		Context app = c.getApplicationContext();
		new Handler(Looper.getMainLooper()).postDelayed(() -> {
			runCheck(app);
			// once per process (the heap dump pauses it for a moment)
			if (!classesChecked && "1".equals(sysProp("debug.emuvo.classcheck"))) {
				classesChecked = true;
				checkClasses(app);
			}
		}, 20000);
	}

	/** Packages of the main module (app): its own code and J2ME Loader's. */
	private static final String[] MAIN_MODULE = {"ru.playsoftware.", "ru.woesss.", "javax.microedition.",
			"javax.bluetooth.", "javax.obex.", "javax.wireless.", "org.microemu.", "com.nokia.", "com.siemens.",
			"com.motorola.", "com.mot.", "com.samsung.", "com.sonyericsson.", "com.vodafone.", "com.jblend.",
			"com.j_phone.", "com.kddi.", "com.mascotcapsule.", "com.mexa.", "com.sprintpcs.", "mmpp.media."};
	/** Apache-2.0 / other libraries that must not run next to GLideN64 (GPL-2.0 only) in ":n64". */
	private static final String[] NOT_IN_N64 = {"androidx.", "android.support.", "com.google.",
			"kotlin.", "kotlinx."};

	/**
	 * The loaded classes against the rules (see the class comment), on a background thread. Debug
	 * builds only; the heap dump pauses the process for about a second.
	 */
	public static void checkClasses(Context c) {
		if (!BuildConfig.DEBUG) return;
		Context app = c.getApplicationContext();
		Thread t = new Thread(() -> {
			String proc = MemProbe.processName();
			java.io.File f = new java.io.File(app.getCacheDir(), "classes.hprof");
			try {
				android.os.Debug.dumpHprofData(f.getPath());
				Set<String> classes = HprofClasses.read(f);
				boolean game = !proc.equals(app.getPackageName()) && !proc.endsWith(":midlet");
				// ":arcade" (compact MAME, GPL-2.0 as a whole) has the same rule as ":n64"
				boolean n64 = proc.endsWith(":n64") || proc.endsWith(":arcade") || proc.endsWith(":vita"); // (2026-12-22 :vita, Vita3K GPL-2.0)
				Set<String> bad = new TreeSet<>();
				ClassLoader boot = String.class.getClassLoader();
				int androidx = 0; // shown with "ok": proves the dump sees library classes where they run
				for (String n : classes) {
					if (n.startsWith("androidx.")) androidx++;
					while (n.endsWith("[]")) n = n.substring(0, n.length() - 2);
					boolean suspect = (game && startsWith(n, MAIN_MODULE)) || (n64 && startsWith(n, NOT_IN_N64));
					// Android's own classes with such names (com.google.android.gles_jni, ...) are fine
					if (suspect && !isPlatformClass(n, boot)) bad.add(n);
				}
				StringBuilder sb = new StringBuilder();
				int shown = 0;
				for (String n : bad) {
					if (shown++ == 40) {
						sb.append(" ... (").append(bad.size()).append(')');
						break;
					}
					sb.append(' ').append(n);
				}
				// an R8 synthetic (API outline, lambda) carries the name of one of the classes it was
				// merged from: say so, the fix is in the caller (see SystemBars)
				for (String n : bad) {
					if (n.contains("$$ExternalSynthetic")) {
						sb.append(" (R8 merged a synthetic class across the split)");
						break;
					}
				}
				Log.d("MBTEST", "process classes " + proc + ": "
						+ (bad.isEmpty() ? "ok " + classes.size() + " (androidx " + androidx + ")" : "VIOLATION" + sb));
				// CDC-9: every class of a violation, 40 per line, so the report has the whole list
				if (!bad.isEmpty()) {
					StringBuilder all = new StringBuilder();
					int k = 0, part = 0;
					for (String n : bad) {
						all.append(' ').append(n);
						if (++k % 40 == 0 || k == bad.size()) {
							Log.d("MBTEST", "process classes list " + proc + " " + (++part) + ":" + all);
							all.setLength(0);
						}
					}
				}
			} catch (Throwable e) {
				Log.d("MBTEST", "process classes " + proc + ": check failed " + e);
			} finally {
				//noinspection ResultOfMethodCallIgnored
				f.delete();
			}
		}, "mb-class-check");
		t.setPriority(Thread.MIN_PRIORITY);
		t.start();
	}

	private static boolean isPlatformClass(String n, ClassLoader boot) {
		try {
			Class.forName(n, false, boot);
			return true;
		} catch (Throwable e) {
			return false;
		}
	}

	private static boolean startsWith(String n, String[] prefixes) {
		for (String p : prefixes) if (n.startsWith(p)) return true;
		return false;
	}

	static String sysProp(String name) {
		try {
			Object v = Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, name);
			return v != null ? v.toString() : null;
		} catch (Exception e) {
			return null;
		}
	}

	private static void runCheck(Context c) {
		try {
			String proc = MemProbe.processName();
			boolean midlet = proc.endsWith(":midlet");
			StringBuilder bad = new StringBuilder();
			synchronized (LOADED) {
				for (String w : LOADED) {
					if (midlet && allowedInMidlet(w)) continue;
					bad.append(' ').append(w);
				}
			}
			ClassLoader cl = c.getClassLoader();
			for (ClassLoader l = cl; l != null; l = l.getParent()) {
				if (String.valueOf(l).contains("splitcompat")) {
					bad.append(" SplitCompat(split files in the class loader)");
					break;
				}
			}
			for (Thread t : Thread.getAllStackTraces().keySet()) {
				for (String n : THREADS) {
					if (t.getName().contains(n)) bad.append(" thread:").append(t.getName());
				}
			}
			if (!proc.endsWith(":retro") && mapsContain("libretrodroid")) bad.append(" LibretroDroid(native)");
			Log.d("MBTEST", "process rules " + proc + ": " + (bad.length() == 0 ? "ok" : "VIOLATION" + bad));
		} catch (Throwable t) {
			Log.d("MBTEST", "process rules check failed: " + t);
		}
	}

	private static boolean allowedInMidlet(String w) {
		for (String a : MIDLET_ALLOWED) if (w.startsWith(a)) return true;
		return false;
	}

	private static boolean mapsContain(String lib) {
		try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/maps"))) {
			for (String l; (l = r.readLine()) != null; ) {
				if (l.toLowerCase(java.util.Locale.ROOT).contains(lib)) return true;
			}
		} catch (Exception ignored) {
		}
		return false;
	}
}

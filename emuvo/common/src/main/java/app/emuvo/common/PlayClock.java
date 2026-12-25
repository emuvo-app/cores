/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * FEATURE-22: the time a game is really played, counted in the game's own process. Time counts
 * only while the game's screen is in front (an activity of this process resumed), no pause menu is
 * open and the game is still open ({@link PlayingMarker} set; Java: MicroActivity). Wall-clock time
 * (SystemClock.elapsedRealtime), so fast forward does not multiply it. A screen turn or a new screen
 * of the same game just stops and starts the count again: nothing is counted twice. The number of
 * starts is counted by the host when the library starts a game (PlayStats), not here.
 * <p>
 * Kept on the phone only: files/mb_stats/&lt;key&gt;.time (milliseconds, written at most once a
 * minute while playing, and when the count stops).
 */
public final class PlayClock {
	private static final String TAG = "PlayClock";
	private static final long FLUSH_MS = 60_000;
	private static final Handler MAIN = new Handler(Looper.getMainLooper());

	private static Context app;
	private static String key;
	private static int resumed;
	private static final Set<Object> menus = Collections.newSetFromMap(new IdentityHashMap<>());
	/** start of the running segment (elapsedRealtime), 0 = not counting */
	private static long segStart;
	private static boolean watching;

	private PlayClock() {
	}

	/** The library key of a console game ("r:&lt;id&gt;"), as the host's statistics use it. */
	public static String consoleKey(String gameId) {
		return "r:" + gameId;
	}

	public static File dir(Context c) {
		return new File(c.getFilesDir(), "mb_stats");
	}

	public static File timeFile(Context c, String key) {
		return new File(dir(c), key.replaceAll("[^A-Za-z0-9_.-]", "_") + ".time");
	}

	/** Milliseconds counted for a game (all processes, all runs). */
	public static long total(Context c, String key) {
		File f = timeFile(c, key);
		if (!f.isFile()) return 0;
		try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
			byte[] b = new byte[64];
			int n = in.read(b);
			return n > 0 ? Long.parseLong(new String(b, 0, n, StandardCharsets.UTF_8).trim()) : 0;
		} catch (Exception e) {
			return 0;
		}
	}

	/** The game is open in this process (a game screen was created for it). */
	public static synchronized void start(Context c, String gameKey) {
		if (gameKey == null) return;
		app = c.getApplicationContext();
		watch(c);
		if (gameKey.equals(key)) return;
		if (key != null) stopLocked();
		key = gameKey;
		update();
		if (BuildConfig.DEBUG) Log.d("MBTEST", "playclock start " + key + " resumed=" + resumed);
	}

	/** The game was closed in this process. */
	public static synchronized void stop(String gameKey) {
		if (gameKey == null || !gameKey.equals(key)) return;
		stopLocked();
	}

	private static void stopLocked() {
		long added = endSegment();
		if (BuildConfig.DEBUG) Log.d("MBTEST", "playclock stop " + key + " +" + added + " ms total=" + total(app, key));
		key = null;
	}

	/** A pause menu (or another window that pauses the game) opened / closed. */
	public static synchronized void menu(Object which, boolean open) {
		if (open) menus.add(which);
		else menus.remove(which);
		update();
	}

	private static void watch(Context c) {
		if (watching) return;
		Context ac = c.getApplicationContext();
		if (!(ac instanceof Application)) return;
		watching = true;
		// a game screen may already be in front (a start from its own onResume): counted as resumed
		if (c instanceof Activity && ((Activity) c).getWindow() != null && ((Activity) c).hasWindowFocus()) resumed = 1;
		((Application) ac).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
			@Override
			public void onActivityResumed(Activity a) {
				synchronized (PlayClock.class) {
					resumed++;
					update();
				}
			}

			@Override
			public void onActivityPaused(Activity a) {
				synchronized (PlayClock.class) {
					resumed = Math.max(0, resumed - 1);
					update();
				}
			}

			@Override
			public void onActivityCreated(Activity a, Bundle b) {
			}

			@Override
			public void onActivityStarted(Activity a) {
			}

			@Override
			public void onActivityStopped(Activity a) {
			}

			@Override
			public void onActivitySaveInstanceState(Activity a, Bundle b) {
			}

			@Override
			public void onActivityDestroyed(Activity a) {
			}
		});
	}

	private static final Runnable flusher = () -> {
		synchronized (PlayClock.class) {
			if (segStart == 0) return;
			endSegment();
			segStart = SystemClock.elapsedRealtime();
			MAIN.postDelayed(PlayClock.flusher, FLUSH_MS);
		}
	};

	/** Counting or not, from the state now. */
	private static void update() {
		boolean on = key != null && resumed > 0 && menus.isEmpty();
		if (on && segStart == 0) {
			segStart = SystemClock.elapsedRealtime();
			MAIN.removeCallbacks(flusher);
			MAIN.postDelayed(flusher, FLUSH_MS);
		} else if (!on && segStart != 0) {
			endSegment();
		}
	}

	/** Adds the running segment to the game's total; returns the milliseconds added. */
	private static long endSegment() {
		if (segStart == 0 || key == null || app == null) {
			segStart = 0;
			return 0;
		}
		long ms = SystemClock.elapsedRealtime() - segStart;
		segStart = 0;
		MAIN.removeCallbacks(flusher);
		if (ms <= 0) return 0;
		try {
			// read – add – write under a lock across processes: two game processes (or a flush and a
			// stop) never lose each other's time
			SharedFile.update(timeFile(app, key), old -> {
				long total = 0;
				if (old != null) {
					try {
						total = Long.parseLong(new String(old, StandardCharsets.UTF_8).trim());
					} catch (NumberFormatException ignored) {
					}
				}
				return String.valueOf(total + ms).getBytes(StandardCharsets.UTF_8);
			});
		} catch (Exception e) {
			Log.w(TAG, "save", e);
		}
		return ms;
	}
}

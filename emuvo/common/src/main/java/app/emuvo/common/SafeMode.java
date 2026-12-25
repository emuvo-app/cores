/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Safe Mode (FEATURE-37): one start of a game with safe settings, after a change of settings
 * made it fail. Not a reset: while it is on, the game screen's process reads the defaults instead
 * of this game's own picture settings and emulator options and the console's / emulator's general
 * choices ({@link RetroSettings#load}, {@link GraphicsSettings}, {@link CoreOptions#load}), and
 * writes none of them back, so the user's settings stay as they were for the next normal start.
 * Saves, BIOS, the game, the library, the account and purchases are not touched.
 * <p>
 * The library arms it for the next game screen ({@link #arm}); the screen's process takes it when
 * the screen is created ({@link #watch}: the app's lifecycle callback, before the screen reads its
 * settings). Failed starts are noticed without guessing: the loading screen marks the start
 * ({@link #started}) and the first picture ({@link #ok}); a start whose process died before its
 * first picture is a failed start ({@link #failedStarts}), and the library offers a safe start
 * (never automatically, never in a loop). Missing BIOS, a damaged game file and the like are told
 * by the launch checks before a game screen opens (LaunchCheck), so they are not hidden here.
 */
public final class SafeMode {
	private static final String TAG = "SafeMode";
	private static final String DIR = "mb_launch";
	/** an armed safe start is taken by a game screen created within this time */
	private static final long ARM_MS = 120_000;
	/** a start younger than this is not a failed one yet (the game may still be loading) */
	private static final long STARTING_MS = 20_000;
	private static final Set<String> GAME_SCREENS = new HashSet<>(Arrays.asList(
			"RetroGameActivity", "MbN64Activity", "MbPspActivity", "MbDolphinActivity", "MbFlycastActivity",
			"MbPlayActivity", "MbArmsx2Activity", "MbArcadeActivity"));

	private static volatile boolean active;
	private static volatile String activeGame;

	private SafeMode() {
	}

	/** the library builds the launch of a safe start (the engines get their options from it) */
	private static volatile boolean launching;

	/** Off in Production (editions.json features.safe_mode): every entry point does nothing. */
	public static final boolean ON = BuildConfig.SAFE_MODE;

	/** Safe Mode is on in this process (the game screen of a safe start, or the library building its launch). */
	public static boolean active() {
		if (!ON) return false;
		return active || launching;
	}

	/**
	 * The library builds a safe start's launch (the engines' options travel with it): on only
	 * around that call, on the main thread.
	 */
	public static void launching(boolean on) {
		if (!ON) return;
		launching = on;
	}

	private static File dir(Context c) {
		File d = new File(c.getApplicationContext().getFilesDir(), DIR);
		//noinspection ResultOfMethodCallIgnored
		d.mkdirs();
		return d;
	}

	private static File marker(Context c, String gameId) {
		return new File(dir(c), gameId.replaceAll("[^A-Za-z0-9._-]", "_") + ".json");
	}

	private static void write(File f, JSONObject j) {
		try {
			File tmp = new File(f.getPath() + ".tmp");
			try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
				out.write(j.toString().getBytes(StandardCharsets.UTF_8));
				out.getFD().sync();
			}
			//noinspection ResultOfMethodCallIgnored
			tmp.renameTo(f);
		} catch (Exception e) {
			Log.w(TAG, "write " + f, e);
		}
	}

	/** The next game screen (this game) starts in Safe Mode. */
	public static void arm(Context c, String gameId) {
		if (!ON) return;
		try {
			write(new File(dir(c), "safe-next.json"), new JSONObject().put("gameId", gameId).put("time", System.currentTimeMillis()));
			log("safe mode armed " + gameId);
		} catch (Exception ignored) {
		}
	}

	/** Every process: a game screen created anew takes an armed safe start, else Safe Mode is off. */
	public static void watch(Application app) {
		if (!ON) return;
		app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
			@Override
			public void onActivityCreated(Activity a, Bundle saved) {
				if (!GAME_SCREENS.contains(a.getClass().getSimpleName()) || saved != null) return;
				File f = new File(dir(a), "safe-next.json");
				JSONObject j = f.isFile() ? Json.readOrNull(f) : null;
				//noinspection ResultOfMethodCallIgnored
				f.delete();
				boolean on = j != null && System.currentTimeMillis() - j.optLong("time") < ARM_MS;
				active = on;
				activeGame = on ? j.optString("gameId") : null;
				if (on) log("safe mode on " + activeGame + " (" + a.getClass().getSimpleName() + ")");
			}

			@Override
			public void onActivityStarted(Activity a) {
			}

			@Override
			public void onActivityResumed(Activity a) {
			}

			@Override
			public void onActivityPaused(Activity a) {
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

	/** The loading screen of a game appeared (the start is marked; a previous unfinished one counts as failed). */
	public static void started(Activity a, String gameId) {
		if (!ON) return;
		if (gameId == null) return;
		File f = marker(a, gameId);
		JSONObject j = Json.readOrNull(f);
		int fails = j != null && "starting".equals(j.optString("state")) ? j.optInt("fails") + 1 : 0;
		try {
			write(f, new JSONObject().put("state", "starting").put("time", System.currentTimeMillis())
					.put("fails", fails).put("safe", active));
		} catch (Exception ignored) {
		}
		if (active) MbNotice.show(a, R.string.mb_fp_safe_on);
	}

	/** The game's first picture: the start worked. */
	public static void ok(Context c, String gameId) {
		if (!ON) return;
		if (gameId == null) return;
		try {
			write(marker(c, gameId), new JSONObject().put("state", "ok").put("time", System.currentTimeMillis())
					.put("fails", 0).put("safe", active));
		} catch (Exception ignored) {
		}
	}

	/** The screen closed before the first picture (Back while loading): not a failed start. */
	public static void left(Context c, String gameId) {
		if (!ON) return;
		if (gameId == null) return;
		File f = marker(c, gameId);
		JSONObject j = Json.readOrNull(f);
		if (j == null || !"starting".equals(j.optString("state"))) return;
		try {
			write(f, j.put("state", "left"));
		} catch (Exception ignored) {
		}
	}

	/**
	 * How many starts in a row ended before the game's first picture (the process died), 0 = none.
	 * {@code safe[0]} (if given) says whether the last of them was already a safe start.
	 */
	public static int failedStarts(Context c, String gameId, boolean[] safe) {
		if (!ON) return 0;
		JSONObject j = Json.readOrNull(marker(c, gameId));
		if (j == null || !"starting".equals(j.optString("state"))) return 0;
		if (System.currentTimeMillis() - j.optLong("time") < STARTING_MS) return 0;
		if (safe != null && safe.length > 0) safe[0] = j.optBoolean("safe");
		return j.optInt("fails") + 1;
	}

	/** The user chose a normal start after a failed one: asked again only after another failure. */
	public static void clear(Context c, String gameId) {
		if (!ON) return;
		//noinspection ResultOfMethodCallIgnored
		marker(c, gameId).delete();
	}

	private static void log(String s) {
		if (BuildConfig.DEBUG) Log.d("MBTEST", s);
		else Log.i(TAG, s);
	}
}

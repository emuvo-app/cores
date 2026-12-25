/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;

/**
 * (owner, 2026-12-23 15:51 / 16:00) A break in a game: the pause menu was opened, a save / load chosen in the
 * slots window has finished. When the main process has an interstitial ready and its 15 minutes are over
 * ({@link #READY_FILE}: the wall-clock time from which it may be shown), Google's ad is shown over the game
 * by the main process's ad screen (found by its action, {@link #ACTION}: the open module names no closed class), never by the game's own process (no
 * ads SDK here). Never during play: only these breaks call this class. No countdown before the ad.
 */
public final class AdBreak {
	/** In the app's files folder, written only by the main process (ads.Ads): one number, ms since 1970. */
	public static final String READY_FILE = "mb_ads_ready";
	/** The main process's ad screen answers this action (licence gate (a): no closed class named here). */
	public static final String ACTION = "app.emuvo.action.AD_BREAK";
	/** One ask in this time at most (a menu opened and closed again and again). */
	private static final long ASK_GAP_MS = 30_000;
	/** A save / load notice counts for the ad only this long after the slots window's choice. */
	private static final long SAVE_LOAD_WINDOW_MS = 60_000;
	private static long lastAsk = -ASK_GAP_MS;
	private static long saveLoadChosen = -1;

	private AdBreak() {
	}

	private static void log(String s) {
		if (BuildConfig.DEBUG) Log.d("MBTEST", "ads break " + s);
	}

	/** The slots window's «Сохранить» / «Загрузить» was chosen (a quick save by a key is no break). */
	public static void saveLoadChosen() {
		saveLoadChosen = SystemClock.elapsedRealtime();
	}

	/** The save / load notice: true once when it follows the slots window's choice. */
	static boolean takeSaveLoad() {
		boolean r = saveLoadChosen >= 0 && SystemClock.elapsedRealtime() - saveLoadChosen < SAVE_LOAD_WINDOW_MS;
		saveLoadChosen = -1;
		return r;
	}

	/** Any process: the main process has an ad ready and its time has come. */
	public static boolean due(Context c) {
		File f = new File(c.getFilesDir(), READY_FILE);
		if (!f.isFile()) return false;
		try (FileInputStream in = new FileInputStream(f)) {
			byte[] b = new byte[32];
			int n = in.read(b);
			if (n <= 0) return false;
			long from = Long.parseLong(new String(b, 0, n, "US-ASCII").trim());
			return System.currentTimeMillis() >= from;
		} catch (Exception e) {
			return false;
		}
	}

	/** BILL-004: the app's main process (its name is the package's) runs now; not known: true, as before. */
	static boolean mainProcessAlive(Context c) {
		try {
			android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
			java.util.List<android.app.ActivityManager.RunningAppProcessInfo> all = am != null ? am.getRunningAppProcesses() : null;
			if (all == null || all.isEmpty()) return true;
			String main = c.getPackageName();
			for (android.app.ActivityManager.RunningAppProcessInfo p : all) {
				if (p != null && main.equals(p.processName)) return true;
			}
			return false;
		} catch (RuntimeException e) {
			return true;
		}
	}

	/** A game's break ({@code why}: pause, save, load): the ad over the game when one is due. */
	public static void atGameBreak(Activity a, String why) {
		if (a == null || a.isFinishing()) return;
		long now = SystemClock.elapsedRealtime();
		if (now - lastAsk < ASK_GAP_MS) {
			log(why + ": asked " + (now - lastAsk) / 1000 + " s ago");
			return;
		}
		if (!due(a)) {
			log(why + ": no ad due");
			return;
		}
		// BILL-004: the ready note is removed only by the main process. When Android has closed that process behind
		// a heavy game, the note stayed: the ad screen was asked, the main process started again over the game (no
		// ad loaded in it), the game's screen was paused and resumed for nothing. An ad can only be ready in a main
		// process that is alive.
		if (!mainProcessAlive(a)) {
			log(why + ": the main process is gone, no ad");
			return;
		}
		lastAsk = now;
		try {
			a.startActivity(new Intent(ACTION).setPackage(a.getPackageName())
					.putExtra("why", why)
					.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
			a.overridePendingTransition(0, 0);
			log(why + ": ad asked");
		} catch (RuntimeException e) {
			log(why + ": " + e);
		}
	}
}

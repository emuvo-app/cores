/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;


/**
 * The host app's screens that a game screen opens (the library, settings, controls, a problem
 * report, a game started again). Game modules run in their own processes and must not use the
 * host's classes: the host names its screens in its manifest instead
 * (&lt;meta-data android:name="app.emuvo.screen.LIBRARY" android:value="class name"/&gt; inside
 * &lt;application&gt;), and a game screen opens them by that name with plain Intent extras. Emuvo
 * and the open host (open-host) each name their own screens; a screen a host does not have is
 * skipped.
 */
public final class AppScreens {
	private static final String TAG = "AppScreens";
	private static final String PREFIX = "app.emuvo.screen.";

	public static final String LIBRARY = "LIBRARY", SETTINGS = "SETTINGS", CONTROLS = "CONTROLS",
			PSP_SETTINGS = "PSP_SETTINGS", REPORT = "REPORT", LAUNCH_GAME = "LAUNCH_GAME",
			CORE_OPTIONS = "CORE_OPTIONS", GAME_SETTINGS = "GAME_SETTINGS";

	/** CORE_OPTIONS: the core (libretro name) */
	public static final String EXTRA_CORE = "core";
	/** CONTROLS, CORE_OPTIONS, LAUNCH_GAME, GAME_SETTINGS: the library id of the game */
	public static final String EXTRA_GAME_ID = "game_id";
	/** GAME_SETTINGS: opened from the running game's pause menu */
	public static final String EXTRA_FROM_GAME = "mb_from_game";
	/** REPORT: the details of the game and the engine (text) */
	public static final String EXTRA_REPORT_DETAILS = "mb_report_details";

	private AppScreens() {
	}

	/** The class name the host gave the screen, or null. */
	public static String className(Context c, String screen) {
		try {
			ApplicationInfo ai = c.getPackageManager().getApplicationInfo(c.getPackageName(), PackageManager.GET_META_DATA);
			Bundle md = ai.metaData;
			return md != null ? md.getString(PREFIX + screen) : null;
		} catch (PackageManager.NameNotFoundException e) {
			return null;
		}
	}

	/** An Intent for the screen, or null when the host has none. */
	public static Intent intent(Context c, String screen) {
		String cls = className(c, screen);
		return cls != null ? new Intent().setClassName(c.getPackageName(), cls) : null;
	}

	/** Opens the screen; false when the host has none or it cannot be opened. */
	public static boolean open(Context c, String screen, Bundle extras, int flags) {
		Intent i = intent(c, screen);
		if (i == null) {
			Log.i(TAG, "no " + screen + " screen in this host");
			return false;
		}
		if (extras != null) i.putExtras(extras);
		if (!(c instanceof Activity)) flags |= Intent.FLAG_ACTIVITY_NEW_TASK;
		if (flags != 0) i.addFlags(flags);
		try {
			c.startActivity(i);
			return true;
		} catch (RuntimeException e) {
			Log.w(TAG, screen, e);
			return false;
		}
	}

	public static boolean open(Context c, String screen) {
		return open(c, screen, null, 0);
	}

	/** The library on top (a game screen left on its own: test, a killed library). */
	public static boolean openLibrary(Context c) {
		return open(c, LIBRARY, null, Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
	}

	/** The game started again the library's way (only the game id goes across). */
	public static boolean launchGame(Context c, String gameId) {
		if (gameId == null) return false;
		Bundle b = new Bundle();
		b.putString(EXTRA_GAME_ID, gameId);
		return open(c.getApplicationContext(), LAUNCH_GAME, b, Intent.FLAG_ACTIVITY_NEW_TASK);
	}
}

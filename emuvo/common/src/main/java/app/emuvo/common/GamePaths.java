/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

import java.io.File;

/**
 * Where a library game's files are, from its id alone (files/retro/ of the app: saves/&lt;id&gt;,
 * states/&lt;id&gt;, settings/&lt;id&gt;.json, system/). The host's library writes the same layout, so
 * a game screen in another process needs only the id from its Intent.
 */
public final class GamePaths {
	private GamePaths() {
	}

	public static File root(Context c) {
		File f = new File(c.getFilesDir(), "retro");
		//noinspection ResultOfMethodCallIgnored
		f.mkdirs();
		return f;
	}

	public static File gameDir(Context c, String id) {
		return new File(root(c), "games/" + id);
	}

	public static File savesDir(Context c, String id) {
		return dir(new File(root(c), "saves/" + id));
	}

	public static File statesDir(Context c, String id) {
		return dir(new File(root(c), "states/" + id));
	}

	public static File settingsFile(Context c, String id) {
		return new File(dir(new File(root(c), "settings")), id + ".json");
	}

	public static File systemDir(Context c) {
		return dir(new File(root(c), "system"));
	}

	/** The library flags key of a console game (favourites, gamepad bindings per game). */
	public static String key(String id) {
		return "r:" + id;
	}

	private static File dir(File f) {
		//noinspection ResultOfMethodCallIgnored
		f.mkdirs();
		return f;
	}
}

/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pause menu → "Switch game": the games played last (the library's own list, read from its file:
 * the game screens run in their own processes). The choice is noted in a small file, the game
 * leaves the way "Library" does (its resume point is saved), and the library starts the chosen
 * game as soon as the old screen has closed ({@link #takePending}).
 */
public final class GameSwitcher {
	private static final String TAG = "GameSwitcher";
	private static final int MAX = 8;

	private GameSwitcher() {
	}

	private static File pendingFile(Context c) {
		return new File(new File(c.getFilesDir(), "mb_storage"), "switch_to");
	}
	/**
	 * Pause menu → «Начать заново», the same way for every engine (the owner: it did nothing in
	 * many of them — each engine had its own reset: a core reset some cores ignore, a restart of
	 * the screen that kept the old run): the game leaves as «Library» does, and the library starts
	 * it again from the beginning (FreshStart: its resume point is not loaded) as soon as the old
	 * screen has closed. False when the game has no library id (the caller resets its own way).
	 */
	public static boolean startOver(Activity a, String gameId, Runnable leave) {
		return again(a, gameId, leave, true);
	}

	/**
	 * The game started again from where it is (its resume point, saved by {@code leave} as when
	 * the game is left): settings read at the game's start take effect (RestartRequest).
	 */
	public static boolean restart(Activity a, String gameId, Runnable leave) {
		return again(a, gameId, leave, false);
	}

	private static boolean again(Activity a, String gameId, Runnable leave, boolean fresh) {
		if (gameId == null || gameId.isEmpty()) return false;
		File f = pendingFile(a);
		//noinspection ResultOfMethodCallIgnored
		f.getParentFile().mkdirs();
		try (FileOutputStream out = new FileOutputStream(f)) {
			out.write(gameId.getBytes(StandardCharsets.UTF_8));
		} catch (Exception e) {
			Log.w(TAG, "start over", e);
			return false;
		}
		if (fresh) FreshStart.request(a, gameId, true);
		RecentActions.add(a, (fresh ? "start over " : "restart ") + gameId);
		if (BuildConfig.DEBUG) Log.d("MBTEST", (fresh ? "start over " : "restart ") + gameId);
		leave.run();
		Context appCtx = a.getApplicationContext();
		new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
				() -> AppScreens.openLibrary(appCtx), 600);
		return true;
	}

	/** {id, "title · system"} of the games played last, newest first, without the current one. */
	static List<String[]> recent(Context c, String currentId) {
		List<Object[]> all = new ArrayList<>();
		try {
			File lib = new File(new File(c.getFilesDir(), "retro"), "library.json");
			JSONArray arr = new JSONArray(readText(lib));
			for (int i = 0; i < arr.length(); i++) {
				JSONObject g = arr.optJSONObject(i);
				if (g == null || g.optBoolean("hidden")) continue;
				String id = g.optString("id", null);
				long played = g.optLong("lastPlayedAt", 0);
				if (id == null || played <= 0 || id.equals(currentId)) continue;
				Platform p = Platform.byId(g.optString("platform", ""));
				String label = g.optString("title", id) + (p != null ? "  ·  " + p.title : "");
				all.add(new Object[]{played, id, label});
			}
		} catch (Exception e) {
			Log.w(TAG, "library", e);
		}
		Collections.sort(all, (x, y) -> Long.compare((Long) y[0], (Long) x[0]));
		List<String[]> out = new ArrayList<>();
		for (Object[] o : all) {
			if (out.size() >= MAX) break;
			out.add(new String[]{(String) o[1], (String) o[2]});
		}
		return out;
	}

	/** The library: the game picked in a game's "Switch game", once (null if none). */
	public static String takePending(Context c) {
		File f = pendingFile(c);
		if (!f.isFile()) return null;
		// an old choice (the library did not come back then) is not acted on later
		boolean fresh = System.currentTimeMillis() - f.lastModified() < 120000;
		try {
			if (!fresh) return null;
			String id = readText(f).trim();
			return id.isEmpty() ? null : id;
		} catch (Exception e) {
			return null;
		} finally {
			//noinspection ResultOfMethodCallIgnored
			f.delete();
		}
	}

	/** True while a game screen still has its game open (its playing marker is there). */
	public static boolean gameStillOpen(Context c) {
		File[] l = PlayingMarker.dir(c).listFiles();
		if (l == null) return false;
		for (File m : l) {
			try {
				int pid = Integer.parseInt(readText(m).trim());
				// a marker left by a screen whose process has ended does not count
				if (pid != android.os.Process.myPid() && new File("/proc/" + pid).exists()) return true;
			} catch (Exception ignored) {
			}
		}
		return false;
	}

	private static String readText(File f) throws java.io.IOException {
		try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
			java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
			byte[] b = new byte[16384];
			int n;
			while ((n = in.read(b)) > 0) out.write(b, 0, n);
			return new String(out.toByteArray(), StandardCharsets.UTF_8);
		}
	}
}

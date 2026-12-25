/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.util.Log;


import org.json.JSONObject;

import java.io.File;

/**
 * FEATURE-03: which skin ({@link ConsoleSkin}) a game screen uses. One small file
 * (files/retro/settings/_skins.json) read by every game process and written by the host's
 * Controls screen or a game's pause menu:
 * <ul>
 * <li>"p:&lt;console&gt;:port" / ":land": the console's skin in portrait / landscape;</li>
 * <li>"g:&lt;game id&gt;:port" / ":land": a game's own skin (before the console's);</li>
 * <li>"hideWithPad": hide the on-screen controller while a physical gamepad is connected.</li>
 * </ul>
 * Nothing set = {@link ConsoleSkin#DEFAULT}: an update never changes what the user sees; a skin is
 * used only after the user chose it. The buttons' layout is not stored here (RetroSettings).
 */
public final class SkinStore {
	private static final String TAG = "SkinStore";

	private SkinStore() {
	}

	public static File file(Context c) {
		return new File(new File(new File(c.getFilesDir(), "retro"), "settings"), "_skins.json");
	}

	private static JSONObject read(Context c) {
		JSONObject o = Json.readOrNull(file(c));
		return o != null ? o : new JSONObject();
	}

	private static String key(boolean game, String id, boolean portrait) {
		return (game ? "g:" : "p:") + id + (portrait ? ":port" : ":land");
	}

	/** The variant chosen for this game (its own, else its console's), or DEFAULT. */
	public static String variant(Context c, Platform p, String gameId, boolean portrait) {
		if (p == null) return ConsoleSkin.DEFAULT;
		JSONObject o = read(c);
		String v = gameId != null ? o.optString(key(true, gameId, portrait), null) : null;
		if (v == null) v = o.optString(key(false, p.id, portrait), null);
		return ConsoleSkin.offered(v) ? v : ConsoleSkin.DEFAULT;
	}

	/** The game's own choice, or null (it follows its console). */
	public static String gameVariant(Context c, String gameId, boolean portrait) {
		String v = read(c).optString(key(true, gameId, portrait), null);
		return ConsoleSkin.offered(v) ? v : null;
	}

	public static String platformVariant(Context c, Platform p, boolean portrait) {
		String v = read(c).optString(key(false, p.id, portrait), null);
		return ConsoleSkin.offered(v) ? v : ConsoleSkin.DEFAULT;
	}

	/**
	 * Sets a skin: for the game (gameId) or the console (gameId null), in one orientation or both.
	 * variant null: the game's own choice is removed (it follows the console again); for a console,
	 * back to Default.
	 */
	public static void set(Context c, Platform p, String gameId, String variant,
						   boolean portrait, boolean bothOrientations) {
		try {
			SharedFile.updateJson(file(c), o -> {
				for (boolean port : bothOrientations ? new boolean[]{true, false} : new boolean[]{portrait}) {
					String k = gameId != null ? key(true, gameId, port) : key(false, p.id, port);
					if (variant == null || (gameId == null && ConsoleSkin.DEFAULT.equals(variant))) o.remove(k);
					else o.put(k, variant);
				}
				return true;
			});
		} catch (Exception e) {
			Log.w(TAG, "save", e);
		}
		if (BuildConfig.DEBUG) Log.d("MBTEST", "skin set " + p.id + (gameId != null ? " game=" + gameId : "")
				+ " " + variant + (bothOrientations ? " both" : portrait ? " portrait" : " landscape"));
	}

	/** Every skin choice back to Default (consoles and games). */
	public static void resetAll(Context c) {
		try {
			SharedFile.updateJson(file(c), o -> {
				java.util.List<String> ks = new java.util.ArrayList<>();
				for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) ks.add(it.next());
				for (String k : ks) if (!k.equals("hideWithPad")) o.remove(k);
				return true;
			});
		} catch (Exception e) {
			Log.w(TAG, "reset", e);
		}
		if (BuildConfig.DEBUG) Log.d("MBTEST", "skin reset all");
	}

	public static boolean hideWithPad(Context c) {
		if (!BuildConfig.SKINS) return false; // FP06 §4: an option of the skin window (Development only)
		return read(c).optBoolean("hideWithPad", false);
	}

	public static void setHideWithPad(Context c, boolean on) {
		try {
			SharedFile.updateJson(file(c), o -> {
				o.put("hideWithPad", on);
				return true;
			});
		} catch (Exception e) {
			Log.w(TAG, "save", e);
		}
	}

	/** The game id of a game's settings file (files/retro/settings/&lt;id&gt;.json), or null. */
	public static String gameIdOf(File settingsFile) {
		if (settingsFile == null) return null;
		String n = settingsFile.getName();
		if (!n.endsWith(".json") || n.startsWith("_")) return null;
		return n.substring(0, n.length() - 5);
	}
}

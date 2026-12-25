/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.File;

/**
 * Gamepad options of one system, set on Controls → Gamepad and used by every game of the system:
 * the phone's vibration while a gamepad is connected (off by default), the gamepad's vibration
 * (on), the camera sensitivity of the gamepad's right stick (1 = as it is, 0.25..3).
 * Kept in a file next to the button assignments (files/retro/input), as those are: the game
 * screens run in processes of their own, where the app's settings file would not be read again.
 */
public final class PadOptions {
	private static final String PHONE = "phoneVibration", PAD = "gamepadVibration", CAM = "cameraSens";

	private static Platform cachedFor;
	private static JSONObject cached;
	private static long cachedAt;

	private PadOptions() {
	}

	private static File file(Context c, Platform p) {
		return new File(new File(c.getFilesDir(), "retro/input"), "options_" + p.id + ".json");
	}

	private static JSONObject read(Context c, Platform p) {
		JSONObject o = Json.readOrNull(file(c, p));
		return o != null ? o : new JSONObject();
	}

	/** Read again at most once a second (the camera sensitivity is asked for at every stick move). */
	private static synchronized JSONObject recent(Context c, Platform p) {
		long now = SystemClock.uptimeMillis();
		if (cached == null || cachedFor != p || now - cachedAt > 1000) {
			cached = read(c, p);
			cachedFor = p;
			cachedAt = now;
		}
		return cached;
	}

	private static synchronized void put(Context c, Platform p, String key, Object value) {
		try {
			JSONObject o = read(c, p);
			o.put(key, value);
			File f = file(c, p);
			File dir = f.getParentFile();
			if (dir != null && !dir.isDirectory()) dir.mkdirs();
			Json.write(f, o);
			cached = null;
		} catch (Exception ignored) {
		}
	}

	public static boolean phoneVibration(Context c, Platform p) {
		return recent(c, p).optBoolean(PHONE, false);
	}

	public static boolean gamepadVibration(Context c, Platform p) {
		return recent(c, p).optBoolean(PAD, true);
	}

	public static float cameraSens(Context c, Platform p) {
		return Math.max(0.25f, Math.min(3f, (float) recent(c, p).optDouble(CAM, 1)));
	}

	public static void setPhoneVibration(Context c, Platform p, boolean on) {
		put(c, p, PHONE, on);
	}

	public static void setGamepadVibration(Context c, Platform p, boolean on) {
		put(c, p, PAD, on);
	}

	public static void setCameraSens(Context c, Platform p, float s) {
		put(c, p, CAM, (double) Math.max(0.25f, Math.min(3f, s)));
	}
}

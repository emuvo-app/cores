/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.util.Log;
import android.view.InputDevice;

import org.json.JSONObject;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * FEATURE-28: each physical gamepad's own stick and trigger settings — dead zone, sensitivity,
 * inverted axes, how far a trigger must go to count as pressed. Kept per gamepad (its key, the same
 * as its button profile: {@link GamepadBindings#deviceKey}), so a gamepad that comes back gets them
 * again. Nothing set = the sticks exactly as before (dead zone 0 on top of the engine's own, sensitivity
 * 1, nothing inverted, triggers at half-way).
 * <p>
 * files/retro/input/_tuning.json: {"&lt;key&gt;": {"name": …, "dz": 0.15, "sens": 1.2, "invLY": true, …}},
 * written through {@link SharedFile} (the host's settings and a game process may both write).
 */
public final class PadTuning {
	private static final String TAG = "PadTuning";
	public static final float DZ_MAX = 0.6f, SENS_MIN = 0.5f, SENS_MAX = 2f;

	public final float deadZone, sensitivity, trigger;
	public final boolean invLX, invLY, invRX, invRY;

	private static final PadTuning NONE = new PadTuning(0, 1, 0.5f, false, false, false, false);
	private static final Map<String, PadTuning> cache = new HashMap<>();
	private static long cacheStamp = -1, checkedAt;

	public PadTuning(float deadZone, float sensitivity, float trigger, boolean invLX, boolean invLY, boolean invRX, boolean invRY) {
		this.deadZone = clamp(deadZone, 0, DZ_MAX);
		this.sensitivity = clamp(sensitivity, SENS_MIN, SENS_MAX);
		this.trigger = clamp(trigger, 0.1f, 0.9f);
		this.invLX = invLX;
		this.invLY = invLY;
		this.invRX = invRX;
		this.invRY = invRY;
	}

	public boolean isDefault() {
		return deadZone == 0 && sensitivity == 1 && trigger == 0.5f && !invLX && !invLY && !invRX && !invRY;
	}

	public static File file(Context c) {
		return new File(c.getFilesDir(), "retro/input/_tuning.json");
	}

	static PadTuning fromJson(JSONObject o) {
		if (o == null) return NONE;
		return new PadTuning((float) o.optDouble("dz", 0), (float) o.optDouble("sens", 1), (float) o.optDouble("trig", 0.5),
				o.optBoolean("invLX"), o.optBoolean("invLY"), o.optBoolean("invRX"), o.optBoolean("invRY"));
	}

	JSONObject toJson(String name) throws org.json.JSONException {
		JSONObject o = new JSONObject();
		if (name != null) o.put("name", name);
		if (deadZone != 0) o.put("dz", Json.num(deadZone));
		if (sensitivity != 1) o.put("sens", Json.num(sensitivity));
		if (trigger != 0.5f) o.put("trig", Json.num(trigger));
		if (invLX) o.put("invLX", true);
		if (invLY) o.put("invLY", true);
		if (invRX) o.put("invRX", true);
		if (invRY) o.put("invRY", true);
		return o;
	}

	/** The settings of a gamepad (read again when the file changed, e.g. set from the host meanwhile). */
	public static PadTuning of(Context c, InputDevice d) {
		return of(c, GamepadBindings.deviceKey(d));
	}

	public static synchronized PadTuning of(Context c, String key) {
		long now = android.os.SystemClock.uptimeMillis();
		File f = file(c);
		if (cacheStamp == -1 || now - checkedAt > 1000) { // (asked at every movement of a stick)
			checkedAt = now;
			long stamp = f.isFile() ? f.lastModified() ^ f.length() : 0;
			if (stamp != cacheStamp) {
				cache.clear();
				cacheStamp = stamp;
			}
		}
		PadTuning t = cache.get(key);
		if (t == null) {
			JSONObject all = Json.readOrNull(f);
			t = fromJson(all != null ? all.optJSONObject(key) : null);
			cache.put(key, t);
		}
		return t;
	}

	/** Stores a gamepad's settings (default values remove its entry). */
	public static void set(Context c, String key, String name, PadTuning t) {
		try {
			SharedFile.updateJson(file(c), o -> {
				if (t == null || t.isDefault()) o.remove(key);
				else o.put(key, t.toJson(name));
				return true;
			});
		} catch (Exception e) {
			Log.w(TAG, "save", e);
		}
		synchronized (PadTuning.class) {
			cacheStamp = -1;
		}
		if (BuildConfig.DEBUG) Log.d("MBTEST", "pad tuning " + key + " " + (t == null ? "default" : t));
	}

	/** Every gamepad's settings as stored (for profiles). */
	public static JSONObject all(Context c) {
		JSONObject o = Json.readOrNull(file(c));
		return o != null ? o : new JSONObject();
	}

	/**
	 * A stick value through these settings: a round dead zone (the stick reads 0 inside it and starts
	 * from 0 at its edge, no jump), the sensitivity, the inverted axes; the result stays within the unit circle.
	 */
	public float[] stick(boolean right, float x, float y) {
		if (deadZone == 0 && sensitivity == 1 && !(right ? invRX || invRY : invLX || invLY)) return new float[]{x, y}; // as before
		float m = (float) Math.hypot(x, y);
		if (m <= deadZone || m == 0) return new float[]{0, 0};
		float k = (deadZone > 0 ? (m - deadZone) / (1 - deadZone) / m : 1) * sensitivity;
		float ox = x * k, oy = y * k;
		float om = (float) Math.hypot(ox, oy);
		if (om > 1) {
			ox /= om;
			oy /= om;
		}
		if (right ? invRX : invLX) ox = -ox;
		if (right ? invRY : invLY) oy = -oy;
		return new float[]{ox, oy};
	}

	/** An analog trigger counts as pressed past this setting. */
	public boolean triggerDown(float v) {
		return v > trigger;
	}

	private static float clamp(float v, float lo, float hi) {
		return Float.isNaN(v) ? lo : Math.max(lo, Math.min(hi, v));
	}

	@Override
	public String toString() {
		return "dz=" + deadZone + " sens=" + sensitivity + " trig=" + trigger
				+ (invLX ? " invLX" : "") + (invLY ? " invLY" : "") + (invRX ? " invRX" : "") + (invRY ? " invRY" : "");
	}
}

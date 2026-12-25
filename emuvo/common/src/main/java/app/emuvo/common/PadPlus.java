/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.SparseArray;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * FEATURE PACK 02: Turbo / Auto Fire (FEATURE-09), Combo / Macro (FEATURE-10) and Universal Hotkeys
 * (FEATURE-40) in one place, on Emuvo's common input path ({@link GamepadView}): the on-screen buttons and
 * every gamepad button an engine resolves (GamepadView#gamepadSpecial) go through it, so no emulator has
 * its own turbo or macro code. Settings: {@link Config} — a console's general file
 * ({@code settings/_system_<console>.plus.json}) or a game's own ({@code settings/<game>.plus.json}); a game with
 * its own file uses it, else the console's.
 * <ul>
 * <li>{@code turbo.<key>} = [presses per second, mode]: hold (fires while held) or toggle (a press turns
 * the fire on, the next off).</li>
 * <li>{@code macro.<n>} = [mode, delay ms, key, key, …]: together (all held while the button is held) or a
 * sequence (each key pressed and let go in turn, the delay between).</li>
 * <li>{@code hk.mod} = [gamepad button]: the hotkey button; {@code hk.<action>} = [button]: held with the
 * hotkey button, that button does the action and never reaches the game (no conflict).</li>
 * <li>{@code extra.<target>} = [1]: an on-screen button for a macro or an action.</li>
 * </ul>
 * Anything running stops at once on {@link #stopAll} (pause, menu, leaving, the window losing the focus,
 * the gamepad going away): every key it pressed is let go — nothing stays held.
 */
public final class PadPlus {
	private static final String TAG = "PadPlus";

	public interface Sink {
		void key(int code, boolean down);
	}

	/** Hotkey actions: targets outside Android's key codes (assignable like the 2× and ⋮ buttons). */
	public static final int HK_QUICK_SAVE = 0x7F000001, HK_QUICK_LOAD = 0x7F000002, HK_SCREENSHOT = 0x7F000003,
			HK_SWAP_SCREENS = 0x7F000004, HK_TOGGLE_PAD = 0x7F000005, HK_REWIND = 0x7F000006;
	/** Macro buttons M1–M4. */
	public static final int MACRO_1 = 0x7F000101, MACROS = 4;
	/** All hotkey actions of the combo list, with the pause menu, speed-up and slow-down. */
	public static final int[] COMBO_ACTIONS = {GamepadView.KEY_MENU, HK_QUICK_SAVE, HK_QUICK_LOAD,
			GamepadView.KEY_FAST_FORWARD, GamepadView.KEY_SLOW_MOTION, HK_REWIND, HK_SCREENSHOT, HK_SWAP_SCREENS, HK_TOGGLE_PAD};

	public static final int MODE_HOLD = 0, MODE_TOGGLE = 1;
	public static final int MACRO_TOGETHER = 0, MACRO_SEQUENCE = 1;
	public static final int[] RATES = {5, 8, 10, 15, 20, 30};
	public static final int DEFAULT_RATE = 10;
	public static final int[] DELAYS = {33, 50, 100, 150, 250, 500};

	public static boolean isHotkey(int t) {
		return t >= HK_QUICK_SAVE && t <= HK_REWIND;
	}

	public static boolean isMacro(int t) {
		return t >= MACRO_1 && t < MACRO_1 + MACROS;
	}

	// ------------------------------------------------------------------ settings

	/** The keys above, read from / written to one file. */
	public static final class Config {
		public final java.util.Map<String, float[]> map = new java.util.LinkedHashMap<>();
		public java.io.File file;

		public static java.io.File generalFile(java.io.File settingsDir, Platform p) {
			return new java.io.File(settingsDir, "_system_" + p.id + ".plus.json");
		}

		/** A game's own file beside its settings file ({@code <game>.json} → {@code <game>.plus.json}). */
		public static java.io.File gameFile(java.io.File gameSettingsFile) {
			String n = gameSettingsFile.getName();
			if (n.endsWith(".json")) n = n.substring(0, n.length() - 5);
			return new java.io.File(gameSettingsFile.getParentFile(), n + ".plus.json");
		}

		public static Config read(java.io.File f) {
			Config c = new Config();
			c.file = f;
			org.json.JSONObject o = f != null && f.isFile() ? Json.readOrNull(f) : null;
			if (o != null) {
				java.util.Iterator<String> it = o.keys();
				while (it.hasNext()) {
					String k = it.next();
					float[] v = Json.optFloats(o, k);
					if (v != null) c.map.put(k, v);
				}
			}
			return c;
		}

		/** For a game screen: the game's own file if there is one, else the console's. */
		public static Config forGame(java.io.File gameSettingsFile, Platform p) {
			if (gameSettingsFile == null || p == null) return new Config();
			java.io.File own = gameFile(gameSettingsFile);
			if (own.isFile()) return read(own);
			return read(generalFile(gameSettingsFile.getParentFile(), p));
		}

		public void save() {
			if (file == null) return;
			try {
				org.json.JSONObject o = new org.json.JSONObject();
				for (java.util.Map.Entry<String, float[]> e : map.entrySet()) o.put(e.getKey(), Json.floats(e.getValue()));
				Json.write(file, o);
			} catch (Exception e) {
				Log.w(TAG, "save", e);
			}
		}

		float[] get(String k) {
			return map.get(k);
		}
	}

	/** [rate, mode] or null (no turbo on this key). */
	public static int[] turbo(Config s, int key) {
		float[] v = s != null ? s.get("turbo." + key) : null;
		if (v == null || v.length < 1 || v[0] <= 0) return null;
		return new int[]{Math.round(v[0]), v.length > 1 ? Math.round(v[1]) : MODE_HOLD};
	}

	public static void setTurbo(Config s, int key, int rate, int mode) {
		if (rate <= 0) s.map.remove("turbo." + key);
		else s.map.put("turbo." + key, new float[]{rate, mode});
	}

	/** Macro n (0-based): [mode, delay, keys…] or null. */
	public static int[] macro(Config s, int n) {
		float[] v = s != null ? s.get("macro." + n) : null;
		if (v == null || v.length < 3) return null;
		int[] r = new int[v.length];
		for (int i = 0; i < v.length; i++) r[i] = Math.round(v[i]);
		return r;
	}

	public static void setMacro(Config s, int n, int mode, int delay, List<Integer> keys) {
		if (keys == null || keys.isEmpty()) {
			s.map.remove("macro." + n);
			s.map.remove("extra." + (MACRO_1 + n));
			return;
		}
		float[] v = new float[2 + keys.size()];
		v[0] = mode;
		v[1] = delay;
		for (int i = 0; i < keys.size(); i++) v[2 + i] = keys.get(i);
		s.map.put("macro." + n, v);
	}

	public static int comboModifier(Config s) {
		float[] v = s != null ? s.get("hk.mod") : null;
		return v != null && v.length > 0 ? Math.round(v[0]) : 0;
	}

	public static void setComboModifier(Config s, int target) {
		if (target == 0) s.map.remove("hk.mod");
		else s.map.put("hk.mod", new float[]{target});
	}

	public static int comboButton(Config s, int action) {
		float[] v = s != null ? s.get("hk." + action) : null;
		return v != null && v.length > 0 ? Math.round(v[0]) : 0;
	}

	public static void setComboButton(Config s, int action, int target) {
		if (target == 0) s.map.remove("hk." + action);
		else s.map.put("hk." + action, new float[]{target});
	}

	public static boolean onScreen(Config s, int target) {
		float[] v = s != null ? s.get("extra." + target) : null;
		return v != null && v.length > 0 && v[0] > 0;
	}

	public static void setOnScreen(Config s, int target, boolean on) {
		if (on) s.map.put("extra." + target, new float[]{1});
		else s.map.remove("extra." + target);
	}

	// ------------------------------------------------------------------ running

	private final Handler h = new Handler(Looper.getMainLooper());
	private final SparseArray<Run> runs = new SparseArray<>();
	private final List<Integer> heldTargets = new ArrayList<>();
	private final android.util.SparseIntArray consumed = new android.util.SparseIntArray();
	/** a network game: no turbo, no macro (they would act for the player on the other phones' games too) */
	private boolean net;
	/** off: this engine has no turbo / macros / combos in this edition (HotkeyCaps.plusOn) */
	private boolean enabled = true;

	void setEnabled(boolean on) {
		enabled = on;
		if (!on) stopAll();
	}

	void setNet(boolean on) {
		net = on;
		if (on) stopAll();
	}

	boolean net() {
		return net;
	}

	/** One running turbo or macro: the keys it holds down now. */
	private final class Run {
		final Sink sink;
		final List<Integer> down = new ArrayList<>();
		Runnable step;

		Run(Sink sink) {
			this.sink = sink;
		}

		void press(int k, boolean d) {
			if (d) {
				if (!down.contains(k)) down.add(k);
			} else {
				down.remove((Integer) k);
			}
			sink.key(k, d);
			if (BuildConfig.DEBUG) Log.d("MBTEST", "padplus key " + k + (d ? " down" : " up"));
		}

		void stop() {
			if (step != null) h.removeCallbacks(step);
			step = null;
			for (int i = down.size() - 1; i >= 0; i--) {
				sink.key(down.get(i), false);
				if (BuildConfig.DEBUG) Log.d("MBTEST", "padplus key " + down.get(i) + " up");
			}
			down.clear();
		}
	}

	/**
	 * A game key went down / up: true if turbo has it (the caller sends nothing itself).
	 * {@code id} tells the run apart (the key, or the key + 1 000 000 for a gamepad).
	 */
	boolean turboKey(Config s, int id, int key, boolean down, Sink sink) {
		int[] t = turbo(s, key);
		if (t == null || net || !enabled) return false;
		Run r = runs.get(id);
		if (t[1] == MODE_TOGGLE) {
			if (!down) return true;
			if (r != null) {
				stop(id);
				log("turbo " + key + " off");
			} else {
				startTurbo(id, key, t[0], sink);
				log("turbo " + key + " on " + t[0] + "/s toggle");
			}
			return true;
		}
		if (down) {
			if (r == null) startTurbo(id, key, t[0], sink);
			log("turbo " + key + " held " + t[0] + "/s");
		} else {
			stop(id);
			log("turbo " + key + " let go");
		}
		return true;
	}

	private void startTurbo(int id, int key, int rate, Sink sink) {
		Run r = new Run(sink);
		runs.put(id, r);
		long half = Math.max(16, 500L / Math.max(1, rate));
		r.step = new Runnable() {
			boolean on;

			@Override
			public void run() {
				if (runs.get(id) != r) return;
				on = !on;
				r.press(key, on);
				h.postDelayed(this, half);
			}
		};
		r.step.run();
	}

	/** A macro button (screen or gamepad) went down / up. */
	boolean macroKey(Config s, int target, boolean down, Sink sink) {
		if (!isMacro(target)) return false;
		int n = target - MACRO_1;
		int[] m = macro(s, n);
		if (m == null || net || !enabled) return true;
		int id = target;
		if (m[0] == MACRO_TOGETHER) {
			if (down) {
				stop(id);
				Run r = new Run(sink);
				runs.put(id, r);
				for (int i = 2; i < m.length; i++) r.press(m[i], true);
				log("macro " + (n + 1) + " together " + (m.length - 2) + " keys");
			} else {
				stop(id);
			}
			return true;
		}
		if (!down) return true;
		stop(id);
		Run r = new Run(sink);
		runs.put(id, r);
		long delay = Math.max(16, m[1]);
		r.step = new Runnable() {
			int i = 2;
			boolean pressed;

			@Override
			public void run() {
				if (runs.get(id) != r) return;
				if (!pressed) {
					if (i >= m.length) {
						runs.remove(id);
						log("macro " + (n + 1) + " done");
						return;
					}
					r.press(m[i], true);
					pressed = true;
				} else {
					r.press(m[i], false);
					pressed = false;
					i++;
				}
				h.postDelayed(this, delay);
			}
		};
		log("macro " + (n + 1) + " sequence " + (m.length - 2) + " keys " + delay + " ms");
		r.step.run();
		return true;
	}

	private void stop(int id) {
		Run r = runs.get(id);
		if (r == null) return;
		runs.remove(id);
		r.stop();
	}

	/** Pause, menu, leaving, focus lost, gamepad gone: everything stops, every key it held is let go. */
	public void stopAll() {
		boolean any = runs.size() > 0;
		while (runs.size() > 0) {
			int id = runs.keyAt(0);
			stop(id);
		}
		heldTargets.clear();
		consumed.clear();
		if (any) log("stopped: all keys let go");
	}

	/** Turbo or macro running now (tests). */
	public int running() {
		return runs.size();
	}

	/**
	 * Hotkey combos (hotkey button held + a button): the action instead of the button. Returns the action,
	 * 0 = none (the press goes on as usual). The button's release is kept from the game too.
	 */
	int combo(Config s, int target, boolean down, int[] supported) {
		Integer t = target;
		if (!down) {
			heldTargets.remove(t);
			int a = consumed.get(target, 0);
			consumed.delete(target);
			return a;
		}
		int mod = enabled ? comboModifier(s) : 0;
		if (mod != 0 && target != mod && heldTargets.contains(mod)) {
			for (int a : COMBO_ACTIONS) {
				if (comboButton(s, a) == target && supports(supported, a)) {
					consumed.put(target, a);
					log("hotkey combo " + Integer.toHexString(a));
					return a;
				}
			}
		}
		if (!heldTargets.contains(t)) heldTargets.add(t);
		return 0;
	}

	static boolean supports(int[] supported, int a) {
		if (a == GamepadView.KEY_MENU || a == HK_TOGGLE_PAD || a == HK_SCREENSHOT) return true;
		if (supported == null) return false;
		for (int x : supported) if (x == a) return true;
		return false;
	}

	/** The configured macro / action on-screen buttons of a scheme. */
	static List<Integer> extras(Config s, int[] supported) {
		List<Integer> out = new ArrayList<>();
		if (s == null) return out;
		for (Map.Entry<String, float[]> e : s.map.entrySet()) {
			if (!e.getKey().startsWith("extra.")) continue;
			try {
				int t = Integer.parseInt(e.getKey().substring(6));
				if (isMacro(t) ? macro(s, t - MACRO_1) != null : supports(supported, t)) out.add(t);
			} catch (NumberFormatException ignored) {
			}
		}
		java.util.Collections.sort(out);
		return out;
	}

	private static void log(String s) {
		if (BuildConfig.DEBUG) Log.d("MBTEST", "padplus " + s);
	}
}

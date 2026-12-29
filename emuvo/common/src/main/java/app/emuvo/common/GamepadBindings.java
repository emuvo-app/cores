/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.util.SparseArray;
import android.view.InputDevice;
import android.view.KeyEvent;


import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;



/**
 * Physical gamepad buttons → game actions.
 * <p>
 * Three layers, the first that knows a button wins: the game's own assignments, the general
 * profile of the platform, the built-in default. The game and general layers are kept per gamepad
 * (by its Android input descriptor, see {@link #profileKey}), in files/retro/input/. A button can
 * also be explicitly unassigned ({@link #UNBOUND}). A gamepad that is connected again gets its
 * profile back by the same key (or by its model, vendor:product).
 * <p>
 * Console games: the action is the RetroPad key code given to LibretroDroid.
 * Java games: the action is the MIDP key code given to the MIDlet.
 */
public final class GamepadBindings {
	public static final int UNBOUND = Integer.MIN_VALUE;

	/** Buttons whose analog triggers are reported as axes are bound with these key codes. */
	public static final int TRIGGER_L = KeyEvent.KEYCODE_BUTTON_L2, TRIGGER_R = KeyEvent.KEYCODE_BUTTON_R2;

	public static final class Action {
		public final String label;
		public final int target;

		Action(String label, int target) {
			this.label = label;
			this.target = target;
		}
	}

	private GamepadBindings() {
	}

	// ---------------------------------------------------------------- actions of a platform

	public static List<Action> actions(Context c, Platform p, RetroSettings s) {
		if (p == Platform.JAVA) return javaActions(c);
		List<Action> list = new ArrayList<>();
		list.add(new Action(c.getString(R.string.mb_pad_dpad_up), KeyEvent.KEYCODE_DPAD_UP));
		list.add(new Action(c.getString(R.string.mb_pad_dpad_down), KeyEvent.KEYCODE_DPAD_DOWN));
		list.add(new Action(c.getString(R.string.mb_pad_dpad_left), KeyEvent.KEYCODE_DPAD_LEFT));
		list.add(new Action(c.getString(R.string.mb_pad_dpad_right), KeyEvent.KEYCODE_DPAD_RIGHT));
		GamepadView pad = new GamepadView(c);
		pad.setup(p, s != null ? s : new RetroSettings());
		for (android.util.Pair<String, Integer> b : pad.actionButtons()) {
			list.add(new Action(buttonLabel(c, b.first), b.second));
		}
		// the on-screen 2× and ⋮ buttons can have a gamepad button too (the owner)
		// … and the speed-up / slow-down (UI-45: the same speed and press mode as on the screen)
		list.add(new Action(c.getString(R.string.mb_speed_fast), GamepadView.KEY_FAST_FORWARD));
		list.add(new Action(c.getString(R.string.mb_speed_slow), GamepadView.KEY_SLOW_MOTION));
		list.add(new Action(c.getString(R.string.mb_menu), GamepadView.KEY_MENU));
		// FEATURE PACK 02: the engine's hotkey actions and the macro buttons, as one button each (combos:
		// Controls → hotkey combos)
		for (int a : HotkeyCaps.offered(p)) list.add(new Action(HotkeyCaps.label(c, a), a));
		PadPlus.Config macros = PadPlus.Config.forGame(s != null ? s.file : null, p);
		for (int n = 0; n < PadPlus.MACROS && HotkeyCaps.plusOn(HotkeyCaps.engineOf(p)); n++) {
			if (PadPlus.macro(macros, n) != null) list.add(new Action(HotkeyCaps.label(c, PadPlus.MACRO_1 + n), PadPlus.MACRO_1 + n));
		}
		return list;
	}

	static String buttonLabel(Context c, String label) {
		boolean word = label.length() > 2;
		for (int i = 0; i < label.length() && word; i++) {
			char ch = label.charAt(i);
			if (!Character.isLetter(ch) && ch != ' ') word = false;
		}
		if (word) {
			String l = label.toLowerCase(Locale.ROOT);
			StringBuilder sb = new StringBuilder();
			for (String part : l.split(" ")) {
				if (sb.length() > 0) sb.append(' ');
				if (!part.isEmpty()) sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
			}
			return sb.toString();
		}
		return c.getString(R.string.mb_pad_button, label);
	}

	private static List<Action> javaActions(Context c) {
		List<Action> list = new ArrayList<>();
		list.add(new Action(c.getString(R.string.mb_pad_dpad_up), J2meKeys.KEY_UP));
		list.add(new Action(c.getString(R.string.mb_pad_dpad_down), J2meKeys.KEY_DOWN));
		list.add(new Action(c.getString(R.string.mb_pad_dpad_left), J2meKeys.KEY_LEFT));
		list.add(new Action(c.getString(R.string.mb_pad_dpad_right), J2meKeys.KEY_RIGHT));
		list.add(new Action(c.getString(R.string.mb_pad_java_fire), J2meKeys.KEY_FIRE));
		for (int i = 0; i <= 9; i++) {
			list.add(new Action(c.getString(R.string.mb_pad_java_key, String.valueOf(i)), J2meKeys.KEY_NUM0 + i));
		}
		list.add(new Action(c.getString(R.string.mb_pad_java_key, "*"), J2meKeys.KEY_STAR));
		list.add(new Action(c.getString(R.string.mb_pad_java_key, "#"), J2meKeys.KEY_POUND));
		list.add(new Action(c.getString(R.string.mb_pad_java_soft_left), J2meKeys.KEY_SOFT_LEFT));
		list.add(new Action(c.getString(R.string.mb_pad_java_soft_right), J2meKeys.KEY_SOFT_RIGHT));
		// FEATURE-08: the game's speed (its own clock, MidletClock): a press turns it on, the next off
		list.add(new Action(c.getString(R.string.mb_speed_fast), GamepadView.KEY_FAST_FORWARD));
		list.add(new Action(c.getString(R.string.mb_speed_slow), GamepadView.KEY_SLOW_MOTION));
		return list;
	}

	// ---------------------------------------------------------------- built-in defaults

	private static final int[] PAD_KEYS = {
			KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
			KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
			KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
			KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR,
			KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT};

	/** Default for console games: as LibretroDroid does it (Android A/B and X/Y are RetroPad B/A and Y/X). */
	static int retroDefault(int physical) {
		switch (physical) {
			case KeyEvent.KEYCODE_BUTTON_A: return KeyEvent.KEYCODE_BUTTON_B;
			case KeyEvent.KEYCODE_BUTTON_B: return KeyEvent.KEYCODE_BUTTON_A;
			case KeyEvent.KEYCODE_BUTTON_X: return KeyEvent.KEYCODE_BUTTON_Y;
			case KeyEvent.KEYCODE_BUTTON_Y: return KeyEvent.KEYCODE_BUTTON_X;
			default:
				for (int k : PAD_KEYS) if (k == physical) return physical;
				return UNBOUND;
		}
	}

	/** Default for Java games: the same table as the MIDlet key mapper (KeyMapper). */
	static int javaDefault(int physical) {
		switch (physical) {
			case KeyEvent.KEYCODE_DPAD_UP: return J2meKeys.KEY_UP;
			case KeyEvent.KEYCODE_DPAD_DOWN: return J2meKeys.KEY_DOWN;
			case KeyEvent.KEYCODE_DPAD_LEFT: return J2meKeys.KEY_LEFT;
			case KeyEvent.KEYCODE_DPAD_RIGHT: return J2meKeys.KEY_RIGHT;
			case KeyEvent.KEYCODE_DPAD_CENTER: return J2meKeys.KEY_FIRE;
			case KeyEvent.KEYCODE_BUTTON_A: return J2meKeys.KEY_NUM5;
			case KeyEvent.KEYCODE_BUTTON_B: return J2meKeys.KEY_NUM7;
			case KeyEvent.KEYCODE_BUTTON_X: return J2meKeys.KEY_NUM9;
			case KeyEvent.KEYCODE_BUTTON_Y: return J2meKeys.KEY_NUM0;
			case KeyEvent.KEYCODE_BUTTON_L1: return J2meKeys.KEY_NUM1;
			case KeyEvent.KEYCODE_BUTTON_R1: return J2meKeys.KEY_NUM3;
			case KeyEvent.KEYCODE_BUTTON_L2: return J2meKeys.KEY_STAR;
			case KeyEvent.KEYCODE_BUTTON_R2: return J2meKeys.KEY_POUND;
			case KeyEvent.KEYCODE_BUTTON_START: return J2meKeys.KEY_SOFT_LEFT;
			case KeyEvent.KEYCODE_BUTTON_SELECT: return J2meKeys.KEY_SOFT_RIGHT;
			default: return UNBOUND;
		}
	}

	static int defaultTarget(Platform p, int physical) {
		return p == Platform.JAVA ? javaDefault(physical) : retroDefault(physical);
	}

	// ---------------------------------------------------------------- storage

	public static String generalScope(Platform p) {
		return "p_" + p.id;
	}

	public static String gameScope(String libraryKey) {
		return "g_" + libraryKey.replaceAll("[^A-Za-z0-9._-]", "_");
	}

	public static String deviceKey(InputDevice d) {
		if (d == null) return "none";
		String desc = d.getDescriptor();
		if (desc == null) desc = d.getName();
		return Integer.toHexString(desc.hashCode());
	}

	// ---------------------------------------------------------------- profiles of gamepads

	/** "045e:028e" (USB vendor:product), or null when the gamepad does not report them. */
	public static String vendorProduct(InputDevice d) {
		if (d == null || (d.getVendorId() == 0 && d.getProductId() == 0)) return null;
		return String.format(Locale.ROOT, "%04x:%04x", d.getVendorId(), d.getProductId());
	}

	private static File inputDir(Context c) {
		File dir = new File(c.getFilesDir(), "retro/input");
		//noinspection ResultOfMethodCallIgnored
		dir.mkdirs();
		return dir;
	}

	/** True if any assignment (general or of a game) is saved for this device key. */
	public static boolean hasProfile(Context c, String key) {
		String[] names = inputDir(c).list((d, n) -> n.endsWith("__" + key + ".json"));
		return names != null && names.length > 0;
	}

	public static boolean hasProfile(Context c, InputDevice d) {
		return hasProfile(c, profileKey(c, d));
	}

	/**
	 * Key under which the assignments of this gamepad are kept. Normally the Android input
	 * descriptor (stable across reconnects of the same gamepad); if nothing is saved under it but
	 * a profile of the same model (vendor:product) is, that profile is used, so a gamepad that
	 * comes back with a different descriptor (other USB port, re-paired) gets its buttons back.
	 */
	public static String profileKey(Context c, InputDevice d) {
		String key = deviceKey(d);
		if (d == null || hasProfile(c, key)) return key;
		String vp = vendorProduct(d);
		if (vp == null) return key;
		String alias = registry(c).getString("vp_" + vp, null);
		if (alias != null && !alias.equals(key) && hasProfile(c, alias)) return alias;
		return key;
	}

	private static android.content.SharedPreferences registry(Context c) {
		return c.getApplicationContext().getSharedPreferences("mb_gamepads", Context.MODE_PRIVATE);
	}

	/** Remembers a connected gamepad (name, model) so its saved profile can be listed and restored. */
	public static void remember(Context c, InputDevice d) {
		if (d == null) return;
		String key = profileKey(c, d);
		android.content.SharedPreferences.Editor e = registry(c).edit();
		String vp = vendorProduct(d);
		e.putString("dev_" + key, d.getName() + "\n" + (vp != null ? vp : ""));
		if (vp != null && hasProfile(c, key)) e.putString("vp_" + vp, key);
		e.apply();
	}

	/** A gamepad seen before. */
	public static final class KnownPad {
		public final String key, name, vendorProduct;

		KnownPad(String key, String name, String vendorProduct) {
			this.key = key;
			this.name = name;
			this.vendorProduct = vendorProduct;
		}
	}

	public static List<KnownPad> known(Context c) {
		List<KnownPad> list = new ArrayList<>();
		for (Map.Entry<String, ?> e : registry(c).getAll().entrySet()) {
			if (!e.getKey().startsWith("dev_") || !(e.getValue() instanceof String)) continue;
			String[] v = ((String) e.getValue()).split("\n", 2);
			list.add(new KnownPad(e.getKey().substring(4), v[0], v.length > 1 ? v[1] : ""));
		}
		return list;
	}

	/** Removes every saved assignment of a gamepad and forgets it. */
	public static void forget(Context c, String key) {
		File[] files = inputDir(c).listFiles((d, n) -> n.endsWith("__" + key + ".json"));
		if (files != null) {
			//noinspection ResultOfMethodCallIgnored
			for (File f : files) f.delete();
		}
		android.content.SharedPreferences.Editor e = registry(c).edit().remove("dev_" + key);
		for (Map.Entry<String, ?> en : registry(c).getAll().entrySet()) {
			if (en.getKey().startsWith("vp_") && key.equals(en.getValue())) e.remove(en.getKey());
		}
		e.apply();
	}

	/** A gamepad's charge when Android has answered (on the main thread). */
	public interface BatteryCallback {
		void onPercent(int percent);
	}

	/** the last answer of each gamepad (its descriptor) in this process, shown until the next one comes */
	private static final Map<String, Integer> BATTERY = new java.util.concurrent.ConcurrentHashMap<>();
	private static final java.util.concurrent.ExecutorService BATTERY_EXEC = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "pad battery");
		t.setDaemon(true);
		return t;
	});

	/**
	 * Battery charge 0..100 of a gamepad known already, else -1; the charge now comes to {@code cb} (not called when the
	 * gamepad reports none). Never waits: the system's answer is a call into another process, and on a player's console
	 * (Play Console, 0.2.1, 2026-12-28) it did not come for seconds — asked on the main thread, «Управление» froze (ANR).
	 */
	public static int battery(InputDevice d, BatteryCallback cb) {
		if (d == null || android.os.Build.VERSION.SDK_INT < 31) return -1;
		String key = String.valueOf(d.getDescriptor());
		BATTERY_EXEC.execute(() -> {
			int p = readBattery(d);
			if (p < 0) {
				BATTERY.remove(key);
				return;
			}
			BATTERY.put(key, p);
			new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> cb.onPercent(p));
		});
		Integer known = BATTERY.get(key);
		return known != null ? known : -1;
	}

	private static int readBattery(InputDevice d) {
		if (android.os.Build.VERSION.SDK_INT < 31) return -1;
		// (tools/ci/play-crashes.sh) a system that answers late
		if (BuildConfig.DEBUG && "1".equals(ProcessRules.sysProp("debug.emuvo.slowbattery"))) {
			android.os.SystemClock.sleep(8000);
			android.util.Log.d("MBTEST", "pad battery late answer on " + Thread.currentThread().getName());
			return 77;
		}
		try {
			android.hardware.BatteryState b = d.getBatteryState();
			if (b == null || !b.isPresent()) return -1;
			float cap = b.getCapacity();
			if (Float.isNaN(cap) || cap < 0) return -1;
			return Math.round(cap * 100);
		} catch (RuntimeException e) {
			return -1;
		}
	}

	private static File file(Context c, String scope, String device) {
		File dir = new File(c.getFilesDir(), "retro/input");
		//noinspection ResultOfMethodCallIgnored
		dir.mkdirs();
		return new File(dir, scope + "__" + device + ".json");
	}

	/** physical key code → action (or UNBOUND) of one layer. */
	public static Map<Integer, Integer> load(Context c, String scope, String device) {
		File f = file(c, scope, device);
		Map<Integer, Integer> m = new LinkedHashMap<>();
		if (!f.exists()) return m;
		try {
			org.json.JSONObject raw = Json.read(f);
			if (raw != null) {
				for (java.util.Iterator<String> it = raw.keys(); it.hasNext(); ) {
					String k = it.next();
					Integer v = Json.optInteger(raw, k);
					if (v == null) continue;
					try {
						m.put(Integer.parseInt(k), v);
					} catch (NumberFormatException ignored) {
					}
				}
			}
		} catch (Exception ignored) {
		}
		return m;
	}

	public static void save(Context c, String scope, String device, Map<Integer, Integer> m) {
		File f = file(c, scope, device);
		if (m.isEmpty()) {
			//noinspection ResultOfMethodCallIgnored
			f.delete();
			return;
		}
		try {
			org.json.JSONObject raw = new org.json.JSONObject();
			for (Map.Entry<Integer, Integer> e : m.entrySet()) {
				if (e.getValue() != null) raw.put(String.valueOf(e.getKey()), (int) e.getValue());
			}
			// (QA n2) Json.write is atomic itself (a synced temporary file renamed over the file)
			Json.write(f, raw);
		} catch (Exception e) {
			return;
		}
		// a "<file>.tmp" of the old two-step write, left by a crash
		//noinspection ResultOfMethodCallIgnored
		new File(f.getPath() + ".tmp").delete();
	}

	public static void clear(Context c, String scope, String device) {
		//noinspection ResultOfMethodCallIgnored
		file(c, scope, device).delete();
	}

	/** Removes a layer for every gamepad ("Restore standard controls"). */
	public static void clearAll(Context c, String scope) {
		File dir = new File(c.getFilesDir(), "retro/input");
		File[] files = dir.listFiles((d, n) -> n.startsWith(scope + "__"));
		if (files == null) return;
		//noinspection ResultOfMethodCallIgnored
		for (File f : files) f.delete();
	}

	/** True if pressing the button should be taken by the game screen (it does or explicitly does nothing). */
	public static boolean handles(Resolver r, InputDevice d, int physical) {
		return r.assigned(d, physical) != null || defaultTarget(r.platform, physical) != UNBOUND;
	}

	/**
	 * (CTRL2-002) The gamepad button that does {@code target} without any assignment, or UNBOUND when none does. For
	 * the engines that read the gamepad by their own mapping (PPSSPP, Flycast, Play!): theirs is the usual one, the same
	 * as {@link #retroDefault}.
	 */
	static int standardButton(int target) {
		for (int k : PAD_KEYS) if (retroDefault(k) == target) return k;
		return UNBOUND;
	}

	/**
	 * (CTRL3-001) The gamepad button such an engine must get for a key that turbo or a macro presses ({@link PadPlus}).
	 * For an assigned button ({@code assigned} not null) those keys are actions: ✕ of an assignment has to arrive as the
	 * button that is ✕ there. For a button without an assignment they are the gamepad's own keys: passed as they are.
	 */
	public static int enginePress(Integer assigned, int key) {
		if (assigned == null) return key;
		int k = standardButton(key);
		return k == UNBOUND ? key : k;
	}

	/**
	 * (CTRL2-002) A gamepad's key event for such an engine: a button the player gave another action to is sent as the
	 * button that does it there; null when it is set to do nothing. No assignment, or one the engine has no button for
	 * (2×, the ⋮ menu: done before): the event as it came.
	 */
	public static KeyEvent engineKey(Resolver r, KeyEvent e) {
		Integer t = r.assigned(e.getDevice(), e.getKeyCode());
		if (t == null) return e;
		if (t == UNBOUND) return null;
		int k = standardButton(t);
		if (k == UNBOUND || k == e.getKeyCode()) return e;
		return new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), k, e.getRepeatCount(), e.getMetaState(),
				e.getDeviceId(), 0, e.getFlags(), e.getSource());
	}

	// ---------------------------------------------------------------- lookup while playing

	/** Answers "what does this button do" for one game, caching each gamepad's layers. */
	public static final class Resolver {
		private final Context context;
		private final Platform platform;
		private final String gameScope;
		private final SparseArray<Map<Integer, Integer>[]> cache = new SparseArray<>();

		/** @param gameKey LibraryPrefs key of the game, or null for the general profile only */
		public Resolver(Context context, Platform platform, String gameKey) {
			this.context = context.getApplicationContext();
			this.platform = platform;
			this.gameScope = gameKey != null ? gameScope(gameKey) : null;
		}

		@SuppressWarnings("unchecked")
		private Map<Integer, Integer>[] layers(InputDevice d) {
			int id = d != null ? d.getId() : -1;
			Map<Integer, Integer>[] l = cache.get(id);
			if (l == null) {
				String dev = profileKey(context, d);
				l = new Map[]{gameScope != null ? load(context, gameScope, dev) : new LinkedHashMap<>(),
						load(context, generalScope(platform), dev)};
				cache.put(id, l);
			}
			return l;
		}

		/** Action from the user's assignments only (game, then general), or null if none. */
		public Integer assigned(InputDevice d, int physical) {
			Map<Integer, Integer>[] l = layers(d);
			Integer t = l[0].get(physical);
			if (t == null) t = l[1].get(physical);
			return t;
		}

		/** Action in effect, including the built-in default; UNBOUND if the button does nothing. */
		public int resolve(InputDevice d, int physical) {
			Integer t = assigned(d, physical);
			return t != null ? t : defaultTarget(platform, physical);
		}

		public void invalidate() {
			cache.clear();
		}
	}

	// ---------------------------------------------------------------- devices and names

	public static boolean isGamepad(InputDevice d) {
		if (d == null || d.isVirtual()) return false;
		int s = d.getSources();
		return (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
				|| (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
	}

	/** Key events that come from a gamepad (not the phone's own buttons or a keyboard). */
	public static boolean isGamepadEvent(KeyEvent e) {
		int s = e.getSource();
		if ((s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
				|| (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) return true;
		return (s & InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD && isGamepad(e.getDevice());
	}

	/**
	 * A TV's own remote that Android lists as a gamepad (the owner's Xiaomi box: «virtual-remote», «virtual-search»,
	 * «Xiaomi RC Consumer Control»): no player's controller. Owner 2026-12-16 22:33 «Геймпад ойындарда істемейді»: these
	 * took players 1 and 2 of a two-player console, so the real gamepad got no place. A remote still works as player 1's
	 * keys (it takes no place). A device with a stick, or the A / B buttons, stays a gamepad (Wii Remotes too).
	 */
	public static boolean isTvRemote(InputDevice d) {
		if (d == null) return false;
		String n = d.getName() == null ? "" : d.getName().toLowerCase(java.util.Locale.ROOT);
		if (n.contains("wii")) return false;
		if (n.startsWith("virtual-") || n.contains("consumer control") || n.contains("remote") || n.matches(".*\\brc\\b.*")) return true;
		// a gamepad's own extra devices: the DualShock / DualSense «… Touchpad» and «… Motion Sensors» (w199 on the owner's
		// TV: «Wireless Controller Touchpad» took player 1, the controller itself had no place)
		if (n.contains("touchpad") || n.contains("motion sensor")) return true;
		int s = d.getSources();
		if ((s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) return false;
		boolean[] k = d.hasKeys(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B);
		return !(k[0] || k[1]);
	}

	public static List<InputDevice> connected() {
		List<InputDevice> list = new ArrayList<>();
		for (int id : InputDevice.getDeviceIds()) {
			InputDevice d = InputDevice.getDevice(id);
			if (isGamepad(d) && !isTvRemote(d)) list.add(d);
		}
		return list;
	}

	/** Short name of a physical button, e.g. "A", "L1", "D-pad ↑". */
	public static String keyName(Context c, int code) {
		switch (code) {
			case KeyEvent.KEYCODE_DPAD_UP: return c.getString(R.string.mb_pad_key_dpad, "↑");
			case KeyEvent.KEYCODE_DPAD_DOWN: return c.getString(R.string.mb_pad_key_dpad, "↓");
			case KeyEvent.KEYCODE_DPAD_LEFT: return c.getString(R.string.mb_pad_key_dpad, "←");
			case KeyEvent.KEYCODE_DPAD_RIGHT: return c.getString(R.string.mb_pad_key_dpad, "→");
			case KeyEvent.KEYCODE_DPAD_CENTER: return c.getString(R.string.mb_pad_key_dpad, "●");
			case KeyEvent.KEYCODE_BUTTON_THUMBL: return "L3";
			case KeyEvent.KEYCODE_BUTTON_THUMBR: return "R3";
			case KeyEvent.KEYCODE_BUTTON_START: return "Start";
			case KeyEvent.KEYCODE_BUTTON_SELECT: return "Select";
			case KeyEvent.KEYCODE_BUTTON_MODE: return "Mode";
			case KeyEvent.KEYCODE_BACK: return "Back";
			default:
				String s = KeyEvent.keyCodeToString(code);
				if (s.startsWith("KEYCODE_")) s = s.substring(8);
				if (s.startsWith("BUTTON_")) s = s.substring(7);
				return s;
		}
	}

	/** The Java ME (MIDP) key codes a gamepad button can send to a Java game (Canvas.KEY_*). */
	public static final class J2meKeys {
		public static final int KEY_POUND = 35, KEY_STAR = 42, KEY_NUM0 = 48, KEY_NUM1 = 49, KEY_NUM3 = 51,
				KEY_NUM5 = 53, KEY_NUM7 = 55, KEY_NUM9 = 57, KEY_UP = -1, KEY_DOWN = -2, KEY_LEFT = -3,
				KEY_RIGHT = -4, KEY_FIRE = -5, KEY_SOFT_LEFT = -6, KEY_SOFT_RIGHT = -7;

		private J2meKeys() {
		}
	}
}

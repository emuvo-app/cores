/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;
import android.util.SparseIntArray;
import android.view.InputDevice;


/**
 * Game vibration (rumble) for every emulator: a game's motor strengths go to the vibration
 * motors of the player's gamepad (two motors: strong left, weak right) and / or the phone.
 * Two settings per system on the Gamepad screen, used only while a gamepad is connected:
 * "Phone vibration" (off by default) and "Gamepad vibration" (on). Without a gamepad the phone
 * always vibrates (turning the phone off for gamepad play must not take it away then).
 * Safe to call from any thread; it never throws.
 */
public final class PadRumble {
	/** The old single setting (before the two per system); read by the debug test launcher only. */
	public static final String PREF = "mb_game_rumble";
	private static final String TAG = "MbRumble";
	/** A vibration lasts this long unless the game changes or stops it first. */
	private static final long HOLD_MS = 5000;

	private static final SparseIntArray portDevices = new SparseIntArray();
	private static final SparseIntArray lastLevels = new SparseIntArray();
	private static volatile Boolean enabledCache;
	private static volatile boolean phoneCache = false, padCache = true;
	private static volatile Platform current;
	private static volatile boolean phoneOn;
	private static String lastLogged;

	private PadRumble() {
	}

	/** Games may vibrate: always (without a gamepad the phone vibrates whatever the settings say). */
	public static boolean enabled(Context c) {
		return true;
	}

	/** With a gamepad connected: the phone vibrates too (this system's games). */
	public static boolean phoneWithGamepad(Context c, Platform p) {
		Boolean own = GameScope.vibPhone(); // the running game's own (UI-48)
		return own != null ? own : PadOptions.phoneVibration(c, p);
	}

	/** With a gamepad connected: its motors vibrate (this system's games). */
	public static boolean gamepadVibration(Context c, Platform p) {
		Boolean own = GameScope.vibPad(); // the running game's own (UI-48)
		return own != null ? own : PadOptions.gamepadVibration(c, p);
	}

	/** Re-read the settings of this system (call when a game screen starts). */
	public static void refresh(Context c, Platform p) {
		current = p;
		refresh(c);
	}

	/** Re-read the settings (the system of the last refresh(c, p)). */
	public static void refresh(Context c) {
		enabledCache = true;
		Haptics.refresh(c);
		try {
			Platform p = current;
			phoneCache = p != null && phoneWithGamepad(c, p);
			padCache = p == null || gamepadVibration(c, p);
		} catch (Throwable t) {
			phoneCache = false;
			padCache = true;
		}
		synchronized (lastLevels) {
			lastLevels.clear();
		}
	}

	/** The gamepad that player [port] used last (its InputDevice id). */
	public static void notePort(int port, int deviceId) {
		synchronized (portDevices) {
			portDevices.put(port, deviceId);
		}
	}

	/** Motor strengths 0..1 for player [port]; 0 and 0 stops. */
	public static void rumble(Context c, int port, float weak, float strong) {
		try {
			if (c == null) return;
			Boolean on = enabledCache;
			if (on == null) {
				refresh(c);
				on = enabledCache;
			}
			if (on != null && !on) return;
			// FEATURE-44: the strength setting; vibration switched off = nothing (and nothing left shaking)
			float scale = Haptics.rumbleScale(c);
			weak = clamp(weak) * scale;
			strong = clamp(strong) * scale;
			int key = Math.round(weak * 255) << 8 | Math.round(strong * 255);
			synchronized (lastLevels) {
				if (lastLevels.get(port, -1) == key) return;
				lastLevels.put(port, key);
			}
			InputDevice pad = padFor(port);
			Vibrator phone = (Vibrator) c.getApplicationContext().getSystemService(Context.VIBRATOR_SERVICE);
			if (pad != null) {
				// a gamepad is connected: the two settings of this system decide
				if (padCache) vibratePad(pad, weak, strong);
				if (!phoneCache) {
					if (phoneOn && phone != null) phone.cancel(); // connected while the phone shook
					phoneOn = false;
					return;
				}
			}
			if (port != 0) return; // the phone shakes only for player 1
			if (phone == null || !phone.hasVibrator()) return;
			logOnce("phone" + (pad != null ? " (with gamepad " + pad.getName() + ")" : ""));
			// one motor: the strong one, the weak one a little softer
			float level = Math.max(strong, weak * 0.75f);
			apply(phone, level);
			phoneOn = level > 0.01f;
		} catch (Throwable t) {
			Log.w(TAG, "rumble", t);
		}
	}

	/** Stops every motor (game screen paused or closed). */
	public static void stopAll(Context c) {
		try {
			synchronized (lastLevels) {
				lastLevels.clear();
			}
			for (int id : InputDevice.getDeviceIds()) {
				InputDevice d = InputDevice.getDevice(id);
				if (d == null || !isGamepad(d)) continue;
				if (Build.VERSION.SDK_INT >= 31) d.getVibratorManager().cancel();
				else d.getVibrator().cancel();
			}
			if (c != null) {
				Vibrator phone = (Vibrator) c.getApplicationContext().getSystemService(Context.VIBRATOR_SERVICE);
				if (phone != null) phone.cancel();
			}
		} catch (Throwable t) {
			Log.w(TAG, "stop", t);
		}
	}

	/** Systems whose games can vibrate here (the PSP has no motor; DS games through the Rumble Pak). */
	public static boolean supported(Platform p) {
		switch (p) {
			case NDS:
			case PSX:
			case N64:
			case DREAMCAST:
			case GAMECUBE:
			case WII:
			case PS2:
				return true;
			default:
				return false;
		}
	}

	/** Whether this gamepad has a vibration motor. */
	public static boolean deviceHasMotor(InputDevice d) {
		return d != null && hasMotor(d);
	}

	/** Whether the gamepad of player [port] (or the first gamepad) has a vibration motor. */
	public static boolean padHasMotor(int port) {
		InputDevice d = padFor(port);
		return d != null && hasMotor(d);
	}

	private static boolean vibratePad(InputDevice d, float weak, float strong) {
		if (Build.VERSION.SDK_INT >= 31) {
			VibratorManager m = d.getVibratorManager();
			int[] ids = m.getVibratorIds();
			if (ids.length == 0) return false;
			logOnce("gamepad " + d.getName() + " motors " + ids.length);
			if (ids.length >= 2) {
				apply(m.getVibrator(ids[0]), strong);
				apply(m.getVibrator(ids[1]), weak);
				for (int i = 2; i < ids.length; i++) apply(m.getVibrator(ids[i]), Math.max(weak, strong));
			} else {
				apply(m.getVibrator(ids[0]), Math.max(weak, strong));
			}
			return true;
		}
		Vibrator v = d.getVibrator();
		if (v == null || !v.hasVibrator()) return false;
		logOnce("gamepad " + d.getName());
		apply(v, Math.max(weak, strong));
		return true;
	}

	private static void apply(Vibrator v, float level) {
		if (v == null) return;
		if (level <= 0.01f) {
			v.cancel();
			return;
		}
		if (Build.VERSION.SDK_INT >= 26) {
			int amp = Math.max(1, Math.min(255, Math.round(level * 255)));
			if (v.hasAmplitudeControl()) {
				v.vibrate(VibrationEffect.createOneShot(HOLD_MS, amp));
			} else if (level >= 0.9f) {
				v.vibrate(VibrationEffect.createOneShot(HOLD_MS, VibrationEffect.DEFAULT_AMPLITUDE));
			} else {
				// a motor without strength control: a weaker shake is shorter pulses in each 40 ms
				// (a light hit feels light, a crash strong; docs/review-fixes.md 3.9)
				long on = Math.max(6, Math.round(40 * level)), off = 40 - on;
				int n = (int) Math.max(1, HOLD_MS / 40);
				long[] t = new long[n * 2];
				for (int i = 0; i < n; i++) {
					t[2 * i] = i == 0 ? 0 : off;
					t[2 * i + 1] = on;
				}
				v.vibrate(VibrationEffect.createWaveform(t, -1));
			}
		} else {
			v.vibrate(HOLD_MS);
		}
	}

	/** Player [port]'s gamepad: the one it used last, else the port-th connected gamepad. */
	private static InputDevice padFor(int port) {
		int id;
		synchronized (portDevices) {
			id = portDevices.get(port, -1);
		}
		if (id != -1) {
			InputDevice d = InputDevice.getDevice(id);
			if (d != null) return d;
		}
		int n = 0;
		InputDevice first = null;
		for (int i : InputDevice.getDeviceIds()) {
			InputDevice d = InputDevice.getDevice(i);
			if (d == null || !isGamepad(d)) continue;
			if (first == null) first = d;
			if (n++ == port) return d;
		}
		return port == 0 ? first : null;
	}

	private static boolean hasMotor(InputDevice d) {
		try {
			if (Build.VERSION.SDK_INT >= 31) return d.getVibratorManager().getVibratorIds().length > 0;
			Vibrator v = d.getVibrator();
			return v != null && v.hasVibrator();
		} catch (Throwable t) {
			return false;
		}
	}

	private static boolean isGamepad(InputDevice d) {
		if (d.isVirtual()) return false;
		int s = d.getSources();
		return (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
				|| (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
	}

	private static float clamp(float f) {
		return f != f ? 0 : Math.max(0, Math.min(1, f));
	}

	private static void logOnce(String where) {
		if (where.equals(lastLogged)) return;
		lastLogged = where;
		Log.i(TAG, "game vibration -> " + where);
	}
}

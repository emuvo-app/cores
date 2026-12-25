/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.HapticFeedbackConstants;
import android.view.View;

/**
 * FEATURE-44: the vibration settings over everything that vibrates — one switch for all, the
 * on-screen buttons' own switch and strength, the strength of the games' rumble (phone and gamepad
 * motors, {@link PadRumble}). A strength is offered only when the phone's motor can change it
 * ({@link #canSetStrength}); otherwise the button vibration is the system's own short click.
 * Shared preferences "mb_haptics" (read again when a game screen starts: {@link #refresh}).
 * <p>
 * Owner's brief «Реорганизация настроек» (2026-12-11): the main switch is off by default; the buttons' and the
 * games' strengths are 0..100 % each, 0 % turning that vibration off ("buttonPercent"; until it is set, the
 * old "buttons" switch and "buttonLevel" give it, so a choice made before is kept; the games' is "rumble" as before).
 */
public final class Haptics {
	private static final String PREFS = "mb_haptics";
	/** the old button strengths light, medium, strong as percents (amplitudes 64, 128, 230 of 255) */
	private static final int[] LEVEL_PERCENT = {25, 50, 90};

	private static volatile boolean master = false;
	private static volatile int buttonPercent = LEVEL_PERCENT[1], rumblePercent = 100;
	private static volatile boolean loaded;
	private static volatile String lastRead;

	private Haptics() {
	}

	@SuppressWarnings("deprecation")
	private static SharedPreferences prefs(Context c) {
		// (SET-001) read again when another process changed it, as GraphicsSettings and Prefs do: Settings (main
		// process) writes, the game screens read in their own processes, and :retro stays between games — with a
		// plain private file a game started again kept the strengths of its first start (0 % still vibrated)
		return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
	}

	/** Re-reads the settings (a game process: when its screen starts; the host: after a change). */
	public static void refresh(Context c) {
		SharedPreferences p = prefs(c);
		master = p.getBoolean("master", false);
		if (p.contains("buttonPercent")) {
			buttonPercent = Math.max(0, Math.min(100, p.getInt("buttonPercent", LEVEL_PERCENT[1])));
		} else {
			// the choice made with the old switch and three strengths
			buttonPercent = !p.getBoolean("buttons", true) ? 0
					: LEVEL_PERCENT[Math.max(0, Math.min(2, p.getInt("buttonLevel", 1)))];
		}
		rumblePercent = Math.max(0, Math.min(100, p.getInt("rumble", 100)));
		// (SET-001) test builds: what this process reads, once per change (tools/ci/set-haptics-live.sh)
		if (BuildConfig.DEBUG) {
			String now = "master=" + master + " buttons=" + buttonPercent + " rumble=" + rumblePercent;
			if (!now.equals(lastRead)) {
				lastRead = now;
				android.util.Log.d("MBTEST", "haptics read " + MbApplication.processName() + " " + now);
			}
		}
		loaded = true;
	}

	private static void ensure(Context c) {
		if (!loaded && c != null) refresh(c);
	}

	public static boolean master(Context c) {
		ensure(c);
		return master;
	}

	/** Whether the on-screen buttons vibrate at all (their strength above 0 %). */
	public static boolean buttons(Context c) {
		ensure(c);
		return buttonPercent > 0;
	}

	/** The on-screen buttons' vibration strength, 0..100 % (0: off). */
	public static int buttonPercent(Context c) {
		ensure(c);
		return buttonPercent;
	}

	public static int rumblePercent(Context c) {
		ensure(c);
		return rumblePercent;
	}

	public static void set(Context c, String key, Object v) {
		SharedPreferences.Editor e = prefs(c).edit();
		if (v instanceof Boolean) e.putBoolean(key, (Boolean) v);
		else e.putInt(key, (Integer) v);
		e.apply();
		refresh(c);
		if (!master) PadRumble.stopAll(c); // switched off: nothing keeps shaking
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "haptics " + key + "=" + v + " master=" + master
				+ " buttons=" + buttonPercent + " rumble=" + rumblePercent);
	}

	/** Whether this phone's motor can vibrate at different strengths (Android 8+ amplitude control). */
	public static boolean canSetStrength(Context c) {
		if (Build.VERSION.SDK_INT < 26) return false;
		Vibrator v = (Vibrator) c.getApplicationContext().getSystemService(Context.VIBRATOR_SERVICE);
		return v != null && v.hasVibrator() && v.hasAmplitudeControl();
	}

	/** The game's rumble scaled by the setting (0 when vibration is off). */
	public static float rumbleScale(Context c) {
		ensure(c);
		return master ? rumblePercent / 100f : 0f;
	}

	/** Whether a game may vibrate at all (the main switch on and the games' strength above 0 %). */
	public static boolean games(Context c) {
		ensure(c);
		return master && rumblePercent > 0;
	}

	/** A strength 1..100 % as the motor's amplitude 1..255. */
	public static int amplitude(int percent) {
		return Math.max(1, Math.min(255, Math.round(percent * 2.55f)));
	}

	/**
	 * FP06 §2: with «Вибрация» off, no view of Emuvo gives the system's touch feedback either (long presses,
	 * keyboard keys, the emulators' own controls): every view of the window is set so. Switched on again,
	 * the views are given their feedback back.
	 */
	public static void quietTree(View root) {
		if (root == null) return;
		ensure(root.getContext());
		boolean off = !master;
		Object was = root.getTag(R.id.mb_haptic_quiet);
		if (!off && was == null) return;
		setTree(root, !off);
		root.setTag(R.id.mb_haptic_quiet, off ? Boolean.TRUE : null);
	}

	private static void setTree(View v, boolean on) {
		v.setHapticFeedbackEnabled(on);
		if (v instanceof android.view.ViewGroup) {
			android.view.ViewGroup g = (android.view.ViewGroup) v;
			for (int i = 0; i < g.getChildCount(); i++) setTree(g.getChildAt(i), on);
		}
	}

	/** An on-screen button was pressed. */
	public static void button(View v) {
		Context c = v.getContext();
		ensure(c);
		if (!master || buttonPercent <= 0) return;
		if (Build.VERSION.SDK_INT >= 26 && canSetStrength(c)) {
			Vibrator vib = (Vibrator) c.getApplicationContext().getSystemService(Context.VIBRATOR_SERVICE);
			try {
				vib.vibrate(VibrationEffect.createOneShot(14, amplitude(buttonPercent)));
				return;
			} catch (Throwable ignored) {
				// fall back to the system's click
			}
		}
		v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
	}
}

/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;

/**
 * Emuvo's screen orientation, in one place (owner's brief UI-36): three choices only —
 * Автоповорот, Горизонтально, Вертикально.
 * <ul>
 * <li>Автоповорот: 0°, 90° and 270°, never upside down (180°), whatever the phone's own
 * auto-rotate lock says — Emuvo follows the phone's sensor itself (see follow(): Android's SENSOR
 * turned a new screen to portrait for a moment when the phone lay flat);</li>
 * <li>Горизонтально: SENSOR_LANDSCAPE — both landscape sides, the picture turns with the phone;</li>
 * <li>Вертикально: PORTRAIT — the normal upright position only.</li>
 * </ul>
 * The general setting (Settings → General) is the app's own screens' orientation and every game's
 * default; a game's own choice (the pause menu's «Ориентация экрана», saved in its settings)
 * comes first; no choice of its own (or reset): the general one. The stored values stay those of
 * before (0 auto, 1 portrait, 2 landscape: RetroSettings.ORIENTATION_*, pref mb_orientation).
 */
public final class Orientation {
	public static final int AUTO = 0, PORTRAIT = 1, LANDSCAPE = 2;
	/** The order of the three lines in every list (the owner's brief): auto, landscape, portrait. */
	private static final int[] ORDER = {AUTO, LANDSCAPE, PORTRAIT};

	private Orientation() {
	}

	/**
	 * (owner 2026-12-25 03:38 «по умолчанию … горизонтально») a new installation is Горизонтально until the setting is
	 * chosen; one from before keeps its Автоповорот ({@link #keepForOld}).
	 */
	private static int byDefault() {
		// the tests' «set up already» installation is as before: they turn the emulator themselves
		if (BuildConfig.DEBUG && "1".equals(ProcessRules.sysProp("debug.emuvo.firststart_done"))) return AUTO;
		return LANDSCAPE;
	}

	/** once, in the main process: Emuvo was here before the new default — what it had without a choice stays */
	static void keepForOld(Context c) {
		final String done = "mb_orientation_default";
		try {
			android.content.SharedPreferences p = Prefs.of(c);
			if (p.contains(done)) return;
			android.content.pm.PackageInfo i = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
			android.content.SharedPreferences.Editor e = p.edit().putInt(done, 1);
			if (i.lastUpdateTime != i.firstInstallTime && !p.contains(SystemBars.PREF_ORIENTATION)) e.putInt(SystemBars.PREF_ORIENTATION, AUTO);
			e.commit();
		} catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) {
			android.util.Log.w("MBTEST", "orientation default", e);
		}
	}

	/** The general setting (Settings → General → Ориентация экрана). */
	public static int general(Context c) {
		if (TvMode.is(c)) return LANDSCAPE; // a television is always landscape (owner, 2026-12-15: Emuvo on TV)
		return valid(Prefs.of(c).getInt(SystemBars.PREF_ORIENTATION, byDefault()));
	}

	/** This game's orientation: its own choice, else the general one. */
	public static int game(Context c, RetroSettings s) {
		if (TvMode.is(c)) return LANDSCAPE;
		// (owner 2026-12-19 23:01) the game's picture on a TV / Miracast projector: the phone is its gamepad, always
		// landscape (never portrait)
		if (onTv(c)) return LANDSCAPE;
		return s != null && s.orientationOwn != null ? valid(s.orientationOwn) : general(c);
	}

	/** a TV or projector is connected and the game's picture goes there («Игра на весь экран телевизора») */
	public static boolean onTv(Context c) {
		try {
			return SecondScreen.find(c) != null && SecondScreen.FULL.equals(SecondScreen.mode(c));
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** Android's request for a value. */
	public static int request(int o) {
		switch (valid(o)) {
			case LANDSCAPE:
				return ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
			case PORTRAIT:
				return ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
			default:
				// not FULL_SENSOR: that one also turns the screen upside down
				return ActivityInfo.SCREEN_ORIENTATION_SENSOR;
		}
	}

	/**
	 * MANUAL-12 (owner, 2026-12-05: with Автоповорот the button editor of the landscape set turned
	 * to portrait when the phone was turned, and the other way round). The button editor holds its
	 * screen in the edited set's orientation: Автоповорот's own sensor listener (which asks a fixed
	 * orientation on every turn and so overrode the editor's request) and a game's orientation
	 * applied meanwhile (onResume) leave it as it is until {@link #release}.
	 */
	private static final java.util.WeakHashMap<Activity, Integer> HELD = new java.util.WeakHashMap<>();

	public static void hold(Activity a, int request) {
		HELD.put(a, request);
		if (a.getRequestedOrientation() != request) a.setRequestedOrientation(request);
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "orientation hold " + a.getClass().getSimpleName() + " " + request);
	}

	/** The editor closed: Автоповорот (if the screen follows the phone) works again. */
	public static void release(Activity a) {
		if (HELD.remove(a) != null && BuildConfig.DEBUG) android.util.Log.d("MBTEST", "orientation release " + a.getClass().getSimpleName());
	}

	public static boolean held(Activity a) {
		return HELD.containsKey(a);
	}

	/** Asks the window manager for the orientation (only a change is sent). */
	public static void apply(Activity a, int o) {
		if (HELD.containsKey(a)) {
			if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "orientation " + a.getClass().getSimpleName() + " " + name(o) + " kept for the editor");
			return;
		}
		if (valid(o) == AUTO) {
			follow(a);
		} else {
			stopFollowing(a);
			int want = request(o);
			if (a.getRequestedOrientation() != want) a.setRequestedOrientation(want);
		}
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "orientation " + a.getClass().getSimpleName() + " " + name(o));
	}

	// ------------------------------------------------------------------ Автоповорот
	//
	// Not Android's SENSOR: a screen opened with it while the phone lay flat came up in portrait
	// for a moment and then turned (owner's video, 2026-11-30: Settings from the landscape
	// library). Emuvo follows the phone itself: a new screen starts in the rotation the screen has
	// now, and turns only when the phone is really held another way — upright (0°) or on either
	// side (90°, 270°); upside down (180°) and a flat phone change nothing. Android's rotation lock
	// does not matter (the turn is asked as a fixed orientation).

	private static final java.util.WeakHashMap<Activity, android.view.OrientationEventListener> FOLLOWING =
			new java.util.WeakHashMap<>();
	private static boolean lifecycle;

	private static void follow(Activity a) {
		if (a.getRequestedOrientation() == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
				|| a.getRequestedOrientation() == ActivityInfo.SCREEN_ORIENTATION_SENSOR
				|| !FOLLOWING.containsKey(a)) {
			// the way the last screen stood (this process or another: a game opened from the library),
			// not the new screen's own rotation: with Android's rotation lock on, a new screen is
			// already portrait here and came up portrait for a moment before turning (owner's
			// videos, 2026-11-30: Settings and other screens opened from the landscape library)
			int now = remembered(a);
			boolean fromFile = now >= 0;
			if (now < 0) now = current(a);
			if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "orientation follow " + a.getClass().getSimpleName() + " requested "
					+ a.getRequestedOrientation() + " -> " + now + (fromFile ? " (the last screen's)" : " (as it stands)"));
			if (a.getRequestedOrientation() != now) a.setRequestedOrientation(now);
			remember(a, now);
		}
		if (FOLLOWING.containsKey(a)) {
			android.view.OrientationEventListener l = FOLLOWING.get(a);
			if (l != null) l.enable();
			return;
		}
		watchLifecycle(a);
		android.view.OrientationEventListener l = new android.view.OrientationEventListener(a) {
			@Override
			public void onOrientationChanged(int deg) {
				if (deg == ORIENTATION_UNKNOWN) return; // lying flat
				int want;
				// a turn counts once the phone is within 30° of the position (no flicker in between)
				if (deg >= 330 || deg <= 30) want = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
				else if (deg >= 60 && deg <= 120) want = ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
				else if (deg >= 240 && deg <= 300) want = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
				else return; // between positions, or upside down (150°…210°): as it is
				if (a.isFinishing() || HELD.containsKey(a) || a.getRequestedOrientation() == want) return;
				a.setRequestedOrientation(want);
				remember(a, want);
				if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "orientation turn " + a.getClass().getSimpleName() + " " + deg);
			}
		};
		FOLLOWING.put(a, l);
		if (l.canDetectOrientation()) l.enable();
	}

	/** The rotation Автоповорот last turned a screen to (shared by the app's processes: a small file). */
	private static int last = -1;

	private static java.io.File lastFile(Context c) {
		return new java.io.File(c.getFilesDir(), "mb_orientation_now");
	}

	private static void remember(Activity a, int o) {
		remember(a, o, false);
	}

	/** {@code touch}: written again even if the same (a screen leaving: the next one starts now) */
	private static void remember(Activity a, int o, boolean touch) {
		// (FEATURE PACK 02 §1: written every time. The skip "same as this process wrote last" left the file
		// holding another process's older value: the Wii screen (:dolphin) read landscape from it on each new
		// screen while the phone stood upright, turned, was re-created, read landscape again — a loop.)
		last = o;
		try (java.io.FileOutputStream out = new java.io.FileOutputStream(lastFile(a))) {
			out.write(String.valueOf(o).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
		} catch (java.io.IOException | RuntimeException ignored) {
		}
	}

	private static int remembered(Activity a) {
		// the file: the newest of all processes (a game turned in its own process); only when a
		// screen left a moment ago (the app opened again later: the phone may be held otherwise)
		java.io.File f = lastFile(a);
		if (Math.abs(System.currentTimeMillis() - f.lastModified()) > 30_000) return -1;
		try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
			byte[] b = new byte[8];
			int n = in.read(b);
			if (n > 0) {
				int o = Integer.parseInt(new String(b, 0, n, java.nio.charset.StandardCharsets.US_ASCII).trim());
				if (o == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT || o == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
						|| o == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE) {
					last = o;
					return o;
				}
			}
		} catch (java.io.IOException | RuntimeException ignored) {
		}
		return last;
	}

	private static void stopFollowing(Activity a) {
		android.view.OrientationEventListener l = FOLLOWING.remove(a);
		if (l != null) l.disable();
	}

	/** The fixed orientation of how the screen stands now (a new screen starts like the one before). */
	private static int current(Activity a) {
		int r;
		try {
			r = a.getWindowManager().getDefaultDisplay().getRotation();
		} catch (RuntimeException e) {
			r = android.view.Surface.ROTATION_0;
		}
		switch (r) {
			case android.view.Surface.ROTATION_90: return ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
			case android.view.Surface.ROTATION_270: return ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
			default: return ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
		}
	}

	/** The listener only while its screen is in front (no sensor work behind other screens). */
	private static void watchLifecycle(Activity a) {
		if (lifecycle) return;
		lifecycle = true;
		a.getApplication().registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
			@Override
			public void onActivityCreated(Activity x, android.os.Bundle b) {
			}

			@Override
			public void onActivityStarted(Activity x) {
			}

			@Override
			public void onActivityResumed(Activity x) {
				android.view.OrientationEventListener l = FOLLOWING.get(x);
				if (l != null && l.canDetectOrientation()) l.enable();
			}

			@Override
			public void onActivityPaused(Activity x) {
				android.view.OrientationEventListener l = FOLLOWING.get(x);
				if (l != null) {
					l.disable();
					// the way this screen stands now: the screen opened next starts so
					int o = x.getRequestedOrientation();
					if (o == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT || o == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
							|| o == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE) remember(x, o, true);
				}
			}

			@Override
			public void onActivityStopped(Activity x) {
			}

			@Override
			public void onActivitySaveInstanceState(Activity x, android.os.Bundle b) {
			}

			@Override
			public void onActivityDestroyed(Activity x) {
				stopFollowing(x);
			}
		});
	}

	/** Автоповорот from now on, starting as the screen stands (not as an earlier screen was left). */
	public static void applyAutoHere(Activity a) {
		if (HELD.containsKey(a)) return;
		if (!FOLLOWING.containsKey(a)) remember(a, current(a));
		apply(a, AUTO);
	}

	/** An app screen (library, settings, store…): the general setting. */
	public static void applyApp(Activity a) {
		apply(a, general(a));
	}

	/** A game screen: the game's own choice, else the general one. */
	public static void applyGame(Activity a, RetroSettings s) {
		apply(a, game(a, s));
	}

	/** True when the game's screen stands in portrait for this value (auto: as the screen is now). */
	public static boolean portrait(Context c, int o) {
		if (o == PORTRAIT) return true;
		if (o == LANDSCAPE) return false;
		android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
		return m.heightPixels > m.widthPixels;
	}

	/** The three lines' names, in the list's order. */
	public static String[] names(Context c) {
		return new String[]{c.getString(R.string.mb_orient_auto), c.getString(R.string.mb_orient_landscape),
				c.getString(R.string.mb_orient_portrait)};
	}

	/** The name of a value. */
	public static String name(Context c, int o) {
		return names(c)[index(o)];
	}

	private static String name(int o) {
		return o == LANDSCAPE ? "landscape" : o == PORTRAIT ? "portrait" : "auto";
	}

	/** A value's line in the list; a line's value. */
	public static int index(int o) {
		for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == valid(o)) return i;
		return 0;
	}

	public static int value(int index) {
		return ORDER[Math.max(0, Math.min(ORDER.length - 1, index))];
	}

	private static int valid(int o) {
		return o == PORTRAIT || o == LANDSCAPE ? o : AUTO;
	}

	public interface Saved {
		void save();
	}

	/**
	 * The pause menu's «Ориентация экрана» of every engine: the three lines, the game's own value
	 * checked (none checked while it follows the general one); the choice is the game's own,
	 * saved at once, and applied without restarting the game.
	 */
	public static void choose(Activity a, RetroSettings s, String subtitle, Saved save) {
		int checked = s.orientationOwn != null ? index(s.orientationOwn) : -1;
		PauseMenu.choice(a, a.getString(R.string.mb_orientation), subtitle, names(a), checked, which -> {
			s.orientationOwn = value(which);
			s.orientation = s.orientationOwn; // (the old field, for older builds reading the file)
			save.save();
			applyGame(a, s);
		}, null);
	}
}

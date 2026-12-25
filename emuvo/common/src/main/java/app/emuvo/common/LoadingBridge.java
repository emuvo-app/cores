/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * (owner 2026-12-21 17:34 «Енгіз», prototype loading-standard.html) the loading screen on the game screens that had
 * none of their own (PS3, PS Vita, Wii U, Xbox 360, Symbian / N-Gage, the PC engines' SDL screen): the library's
 * screen (LoadingScreen.markLaunch: the game, its press time) carried on over the engine's window as it comes, and
 * gone when the engine's window has had the focus for a moment (these engines tell no first picture to Emuvo) — at the
 * earliest {@link LoadingScreen#MIN_MS} from «Играть», as everywhere.
 */
public final class LoadingBridge {
	private LoadingBridge() {
	}

	/** the engines' screens without a loading screen of their own (by class name: their modules are not linked here) */
	private static final String[] SCREENS = {
			"app.emuvo.ps3.MbPs3Activity", "app.emuvo.vita.MbVitaActivity", "app.emuvo.wiiu.MbWiiuActivity",
			"org.adars.xeo.emulator.EmulatorActivity", "app.emuvo.symbian.MbSymbianActivity", "app.emuvo.pcsdl.MbSdlGameActivity",
			"org.love2d.android.GameActivity"};
	/** after the window has the focus: the engine shows its first picture (estimated, these engines tell nothing) */
	private static final long AFTER_FOCUS_MS = 1200;

	public static void install(Application app) {
		app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
			/** the screens already given their loading screen (each once: its first resume, Android 6+) */
			private final java.util.Set<Activity> done = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

			@Override
			public void onActivityResumed(Activity a) {
				if (!listed(a) || !done.add(a)) return;
				String[] mark = LoadingScreen.launchMark(a);
				if (mark == null) return;
				Platform p = null;
				try {
					if (mark[1] != null && !mark[1].trim().isEmpty()) p = Platform.valueOf(mark[1].trim());
				} catch (IllegalArgumentException ignored) {
				}
				String id = mark[3] == null || mark[3].trim().isEmpty() ? null : mark[3].trim();
				LoadingScreen s = LoadingScreen.show(a, p, mark[2], id);
				if (s == null) return;
				Handler h = new Handler(Looper.getMainLooper());
				boolean[] armed = {false};
				Runnable arm = () -> {
					if (armed[0]) return;
					armed[0] = true;
					s.step(2);
					h.postDelayed(s::hide, AFTER_FOCUS_MS);
				};
				if (a.hasWindowFocus()) arm.run();
				else a.getWindow().getDecorView().getViewTreeObserver().addOnWindowFocusChangeListener(has -> {
					if (has) arm.run();
				});
				// a screen that never gets the focus (an engine's own dialog first): gone with the safety limit
			}

			@Override public void onActivityCreated(Activity a, Bundle b) { if (b != null) done.add(a); }
			@Override public void onActivityStarted(Activity a) { }
			@Override public void onActivityPaused(Activity a) { }
			@Override public void onActivityStopped(Activity a) { }
			@Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
			@Override public void onActivityDestroyed(Activity a) { }
		});
	}

	private static boolean listed(Activity a) {
		String n = a.getClass().getName();
		for (String s : SCREENS) if (s.equals(n)) return true;
		return false;
	}
}

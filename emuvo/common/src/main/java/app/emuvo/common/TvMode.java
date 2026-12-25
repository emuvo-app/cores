/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;

/**
 * Owner, 2026-12-15 17:35 («Енгізебер»: Emuvo on Android TV, one app, its own look on the TV). True on a television
 * (Android TV / Google TV): the screens then take the TV look (larger rows, a visible focus, pickers as a side
 * panel), hide what needs a touch screen or a battery, and stay landscape. A phone or tablet is never affected.
 * debug builds: {@code adb shell setprop debug.emuvo.tv 1} shows the TV look on a phone emulator (tests only).
 */
public final class TvMode {
	private static Boolean tv;

	private TvMode() {
	}

	public static boolean is(Context c) {
		// (owner 2026-12-19 22:00, Miracast) the library shown on a projector by the phone (MainActivityCast) is a TV
		// screen of its own: its configuration says television, the phone's other screens stay as they are
		try {
			if (c != null && (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK)
					== Configuration.UI_MODE_TYPE_TELEVISION) return true;
			// and every Emuvo screen opened on that projector from it (Settings, the store…)
			Context b = c;
			while (!(b instanceof android.app.Activity) && b instanceof android.content.ContextWrapper)
				b = ((android.content.ContextWrapper) b).getBaseContext();
			if (b instanceof android.app.Activity) {
				android.view.Display d = ((android.app.Activity) b).getWindowManager().getDefaultDisplay();
				if (d != null && d.getDisplayId() != android.view.Display.DEFAULT_DISPLAY) return true;
			}
		} catch (RuntimeException ignored) {
		}
		Boolean v = tv;
		if (v != null) return v;
		boolean r = false;
		try {
			Context a = c.getApplicationContext() != null ? c.getApplicationContext() : c;
			UiModeManager ui = (UiModeManager) a.getSystemService(Context.UI_MODE_SERVICE);
			if (ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) r = true;
			PackageManager pm = a.getPackageManager();
			if (!r && pm != null && (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
					|| pm.hasSystemFeature("android.software.leanback_only"))) r = true;
			if (!r && BuildConfig.DEBUG && "1".equals(sysProp("debug.emuvo.tv"))) r = true;
		} catch (RuntimeException e) {
			r = false;
		}
		tv = r;
		return r;
	}

	/**
	 * (owner's TV 2026-12-16 «ойын ашылғанда экранные кнопка тұрғой», «телевизорға керек емес») on a television the
	 * on-screen buttons and keys are not shown: the remote and gamepads play (a TV's touch input, where one is listed,
	 * is not a screen the player touches).
	 */
	public static boolean noTouch(Context c) {
		return is(c);
	}

	private static String sysProp(String key) {
		try {
			Class<?> sp = Class.forName("android.os.SystemProperties");
			return (String) sp.getMethod("get", String.class).invoke(null, key);
		} catch (Exception e) {
			return null;
		}
	}
}

/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;

/** Whether a window can still be shown over the screen a context belongs to. */
public final class ScreenAlive {
	private ScreenAlive() {
	}

	/** false: its activity is closing or closed (a dialog there ends the app: BadTokenException). No activity: true. */
	public static boolean of(Context c) {
		while (c instanceof ContextWrapper) {
			if (c instanceof Activity) {
				Activity a = (Activity) c;
				boolean alive = !a.isFinishing() && !a.isDestroyed();
				if (!alive) android.util.Log.w("Emuvo", "a window for a closed screen is not shown: " + a.getClass().getSimpleName());
				return alive;
			}
			c = ((ContextWrapper) c).getBaseContext();
		}
		return true;
	}

	/**
	 * A window's size set later (after a layout, a turn): its dialog may be gone from the screen by then, and Android
	 * throws for a window it no longer has (Play Console 2026-12-28, the pause menu on a moto g(9) play).
	 */
	public static void size(android.view.Window w, int width, int height) {
		if (w == null) return;
		try {
			w.setLayout(width, height);
		} catch (IllegalArgumentException e) {
			android.util.Log.w("Emuvo", "a window that is gone keeps its size: " + e.getMessage());
		}
	}
}

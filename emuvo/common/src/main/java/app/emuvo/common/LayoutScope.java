/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.AlertDialog;
import android.content.Context;

import java.io.File;


/**
 * After the on-screen buttons were moved or resized: two choices, "only this game" or "all games
 * of the system" (see RetroSettings.saveLayoutForGame / saveLayoutForAll).
 */
public final class LayoutScope {
	private LayoutScope() {
	}

	/**
	 * After moving buttons: saved to the layout scheme in use (Controls → On-screen buttons decides
	 * which scheme every game and this game use); no question any more.
	 */
	public static void ask(Context c, Platform platform, RetroSettings settings, File gameFile, Runnable after) {
		if (gameFile != null) settings.save(gameFile);
		if (after != null) after.run();
	}
}

/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The app's default settings file, the one androidx.preference's PreferenceManager opens
 * (package name + "_preferences", private), without AndroidX for the game processes.
 */
public final class Prefs {
	private Prefs() {
	}

	@SuppressWarnings("deprecation")
	public static SharedPreferences of(Context c) {
		// read again when another process changed it (Settings in the main process, the game
		// screens in theirs, which stay between games)
		// (NIGHT 06 B3: through the application — the PS2 screen (MbPlayActivity) gives Play!'s own code a file of
		//  its own by overriding getSharedPreferences; asked through that Activity, Emuvo's settings were read from
		//  Play!'s file, so «Ориентация экрана» and the other general settings never reached the PS2 screen)
		Context app = c.getApplicationContext();
		if (app == null) app = c;
		return app.getSharedPreferences(c.getPackageName() + "_preferences", Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
	}
}

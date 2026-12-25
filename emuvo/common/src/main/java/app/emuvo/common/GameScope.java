/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

import androidx.annotation.Nullable;

/**
 * The running game's own values of the app's / console's settings (UI-48), for the parts that do
 * not know the game: the corner line (PerfOverlay) and the vibration (PadRumble). Set by the game
 * screen when it has read its settings; null fields follow the general settings.
 */
public final class GameScope {
	private GameScope() {
	}

	@Nullable private static volatile Boolean fps, battery, temp, vibPhone, vibPad;

	/** The game's settings (null: none of its own). */
	public static void use(Context c, @Nullable RetroSettings s) {
		set(c, s != null ? s.perfFps : null, s != null ? s.perfBattery : null, s != null ? s.perfTemp : null,
				s != null ? s.vibPhone : null, s != null ? s.vibPad : null);
	}

	/** The values themselves (a Java game's: its own settings file). */
	public static void set(Context c, @Nullable Boolean fps, @Nullable Boolean battery, @Nullable Boolean temp,
						   @Nullable Boolean vibPhone, @Nullable Boolean vibPad) {
		GameScope.fps = fps;
		GameScope.battery = battery;
		GameScope.temp = temp;
		GameScope.vibPhone = vibPhone;
		GameScope.vibPad = vibPad;
		PadRumble.refresh(c.getApplicationContext());
		PerfOverlay.wakeAll(); // №19: an overlay idle with every indicator off looks again
	}

	static boolean fps(Context c) {
		Boolean v = fps;
		return v != null ? v : PerfOverlay.fps(c);
	}

	static boolean battery(Context c) {
		Boolean v = battery;
		return v != null ? v : PerfOverlay.battery(c);
	}

	static boolean temperature(Context c) {
		Boolean v = temp;
		return v != null ? v : PerfOverlay.temperature(c);
	}

	@Nullable
	static Boolean vibPhone() {
		return vibPhone;
	}

	@Nullable
	static Boolean vibPad() {
		return vibPad;
	}
}

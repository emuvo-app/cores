/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import androidx.appcompat.app.AppCompatDelegate;

/**
 * The dark Emuvo look for the AppCompat game screens (a class of its own, so MbApplication
 * does not reference AppCompat in ":n64").
 */
final class GameNightMode {
	private GameNightMode() {
	}

	static void apply() {
		AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
		AppCompatDelegate.setCompatVectorFromResourcesEnabled(true);
	}
}

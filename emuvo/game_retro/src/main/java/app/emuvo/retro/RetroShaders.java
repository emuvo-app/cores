/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.retro;

import com.swordfish.libretrodroid.ShaderConfig;

import app.emuvo.common.GraphicsSettings;

/** The picture filter of Settings → Graphics as LibretroDroid's shader. */
final class RetroShaders {
	private RetroShaders() {
	}

	static ShaderConfig shader(int filter) {
		switch (filter) {
			case GraphicsSettings.FILTER_SMOOTH: return ShaderConfig.Default.INSTANCE;
			case GraphicsSettings.FILTER_CRT: return ShaderConfig.CRT.INSTANCE;
			case GraphicsSettings.FILTER_LCD: return ShaderConfig.LCD.INSTANCE;
			default: return ShaderConfig.Sharp.INSTANCE;
		}
	}
}

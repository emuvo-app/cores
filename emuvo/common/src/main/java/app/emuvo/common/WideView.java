/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

/**
 * «Широкий обзор» (UI-44): the emulator's own way of showing more of the game's world (a widescreen
 * hack or widescreen patches), never a stretched picture. Each console's real one, where it has
 * one; the switch is that emulator option itself (its value in the console's or the game's
 * options), so nothing new is stored. Only with the screen format «16:9» or «Весь экран».
 */
public final class WideView {
	private WideView() {
	}

	/** {option key, value «on», value «off»} of the console's emulators (one engine at a time is present). */
	private static String[][] options(Platform p) {
		if (p == null) return new String[0][];
		switch (p) {
			// ARMSX2: the games' widescreen patches (the picture is made 16:9 by the format)
			case PS2: return new String[][]{{"armsx2_widescreen_patches", "enabled", "disabled"}};
			// SwanStation's widescreen hack (PCSX ReARMed has none)
			case PSX: return new String[][]{{"swanstation_GPU_WidescreenHack", "true", "false"}};
			// Dolphin's widescreen hack (GameCube and Wii)
			case GAMECUBE: case WII: return new String[][]{{"GFX|Settings|wideScreenHack", "true", "false"}};
			// GLideN64's «16:9 adjusted»: the 3D drawn wider (its «16:9» only stretches)
			case N64: return new String[][]{{"mupen64plus-aspect", "16:9 adjusted", "4:3"}};
			// Flycast: geometry drawn outside the 4:3 frame
			case DREAMCAST: return new String[][]{{"rend.WideScreen", "true", "false"}};
			// ClownMDEmu: more of the plane drawn at the sides; 10 extra columns = 400×224 ≈ 16:9
			case MEGADRIVE: return new String[][]{{"clownmdemu_widescreen_tiles", "5", "0"}};
			default: return new String[0][];
		}
	}

	/** The console's wide-view option among these keys: {key, on, off}, or null (not supported). */
	public static String[] option(Platform p, java.util.Collection<String> keys) {
		for (String[] o : options(p)) if (keys.contains(o[0])) return o;
		return null;
	}

	/** The console has a wide view with one of its emulators (its options may not be known before the first game). */
	public static boolean maySupport(Platform p) {
		return options(p).length > 0;
	}

	/** Every key a console's wide view may use (to keep them out of the option lists). */
	public static boolean isKey(Platform p, String key) {
		for (String[] o : options(p)) if (o[0].equals(key)) return true;
		return false;
	}
}

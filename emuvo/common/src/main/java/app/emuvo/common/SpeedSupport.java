/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

/**
 * The speeds each emulator really runs at (owner's brief UI-45), for the speed-up and slow-down
 * buttons: percent of the console's speed. {@link #MAX} is an engine that only runs «as fast as it
 * can» (no chosen value). An empty list: the button is not there.
 */
public final class SpeedSupport {
	/** The engine's own fast-forward without a chosen speed (Flycast, Play!). */
	public static final int MAX = 0;
	/** FEATURE-08 (FEATURE PACK 02): ×1,5 … ×5; «»» (MAX) where the engine also runs unpaced. */
	public static final int[] FAST_ALL = {150, 200, 300, 400, 500}, SLOW_ALL = {75, 50, 25}, NONE = {};
	public static final int[] FAST_ALL_MAX = {150, 200, 300, 400, 500, MAX};
	public static final int FAST_DEFAULT = 200, SLOW_DEFAULT = 50;

	/** The ways the game screens run a game. */
	public static final String LIBRETRO = "libretro", PPSSPP = "ppsspp", ARMSX2 = "armsx2", PLAY = "play",
			MUPEN = "mupen", FLYCAST = "flycast", DOLPHIN = "dolphin";

	private SpeedSupport() {
	}

	/**
	 * Speed-up values: Emuvo's frontends (libretro through LibretroDroid + libmbgl, the N64 frame
	 * clock), PPSSPP's alternative speed, ARMSX2's turbo / slow-motion scalars, Dolphin's emulation
	 * speed, Flycast's VBlank pacing and Play!'s frame limiter take any (FEATURE-08).
	 */
	public static int[] fast(String engine) {
		switch (engine) {
			case LIBRETRO: case PPSSPP: case MUPEN: case ARMSX2: case DOLPHIN: return FAST_ALL;
			// FEATURE-08: Flycast's emulated time paced per VBlank, Play!'s frame limiter at the speed
			// (flycast-mb.patch, play-mb.patch), and their own unpaced run
			case FLYCAST: case PLAY: return FAST_ALL_MAX;
			default: return NONE;
		}
	}

	/** Slow-down values: where Emuvo, PPSSPP, ARMSX2 or Dolphin paces the frames at a chosen speed. */
	public static int[] slow(String engine) {
		switch (engine) {
			case LIBRETRO: case PPSSPP: case MUPEN: case ARMSX2: case DOLPHIN: case FLYCAST: case PLAY: return SLOW_ALL;
			default: return NONE;
		}
	}

	/** «2×», «1.5×» / «1,5×», «0.5×» / «0,5×» in the UI language; the engine's maximum «»». */
	public static String label(int percent) {
		return label(percent, java.util.Locale.getDefault());
	}

	/**
	 * REPAIR-07: the number as the language writes it — its decimal separator and its digits (English
	 * «0.5×», Russian / Kazakh «0,5×», Arabic «٠٫٥×» like the «%d» of its strings). It was always «0,5×».
	 */
	public static String label(int percent, java.util.Locale locale) {
		if (percent == MAX) return "»";
		java.text.NumberFormat f = java.text.NumberFormat.getNumberInstance(locale != null ? locale : java.util.Locale.ROOT);
		f.setGroupingUsed(false);
		f.setMinimumFractionDigits(0);
		f.setMaximumFractionDigits(2);
		return f.format(percent / 100.0) + "\u00D7";
	}

	static boolean has(int[] values, int v) {
		for (int x : values) if (x == v) return true;
		return false;
	}
}

/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

/**
 * FEATURE-40 Universal Hotkeys: which actions each engine really does (EngineCaps-style), and their names.
 * The pause menu (⋮), show / hide controls and the screenshot work on every game screen (GamepadView does
 * them); speed-up and slow-down where SpeedSupport lists speeds. Only these are offered in Controls and
 * done by a button — a button is never shown for an action the engine cannot do.
 */
public final class HotkeyCaps {
	private HotkeyCaps() {
	}

	/**
	 * Turbo, macros and hotkey actions on this engine in this edition: libretro everywhere (checked on CI);
	 * the other engines where editions.json features.input_plus_all_engines is on (Development for now).
	 */
	public static boolean plusOn(String engine) {
		// owner 2026-12-15: the whole pack in Development only (Production: none, nor its settings rows)
		return BuildConfig.INPUT_PLUS && (SpeedSupport.LIBRETRO.equals(engine) || BuildConfig.INPUT_PLUS_ALL);
	}

	/** The engine's own actions (besides menu, pad, screenshot and the speeds). */
	public static int[] of(String engine, Platform p) {
		if (engine == null || !plusOn(engine)) return new int[0];
		switch (engine) {
			case SpeedSupport.LIBRETRO:
				// libretro: quick save / load (slots) and Rewind (FEATURE-02: done only while it is on for the
				// game). (Swap screens for the DS: not offered — melonDS DS has no swap Emuvo can call yet.)
				return BuildConfig.REWIND ? new int[]{PadPlus.HK_QUICK_SAVE, PadPlus.HK_QUICK_LOAD, PadPlus.HK_REWIND}
						: new int[]{PadPlus.HK_QUICK_SAVE, PadPlus.HK_QUICK_LOAD};
			case SpeedSupport.MUPEN:
			case SpeedSupport.ARMSX2:
			case SpeedSupport.FLYCAST:
			case SpeedSupport.PPSSPP:
			case SpeedSupport.DOLPHIN:
			case SpeedSupport.PLAY:
				// (owner 2026-12-20) Rewind on every engine: these keep a state every few seconds (CoarseRewind)
				return CoarseRewind.enabled() ? new int[]{PadPlus.HK_QUICK_SAVE, PadPlus.HK_QUICK_LOAD, PadPlus.HK_REWIND}
						: new int[]{PadPlus.HK_QUICK_SAVE, PadPlus.HK_QUICK_LOAD};
			default:
				return new int[0];
		}
	}

	/** The engine of a console's games (as SpeedEngines, without the PS2 engine choice: both have the same actions). */
	public static String engineOf(Platform p) {
		switch (p) {
			case PSP: return SpeedSupport.PPSSPP;
			case PS2: return SpeedSupport.PLAY;
			case N64: return SpeedSupport.MUPEN;
			case DREAMCAST: return SpeedSupport.FLYCAST;
			case GAMECUBE: case WII: return SpeedSupport.DOLPHIN;
			case JAVA: return "";
			default: return SpeedSupport.LIBRETRO;
		}
	}

	public static String label(Context c, int a) {
		if (a == GamepadView.KEY_MENU) return c.getString(R.string.mb_menu);
		if (a == GamepadView.KEY_FAST_FORWARD) return c.getString(R.string.mb_speed_fast);
		if (a == GamepadView.KEY_SLOW_MOTION) return c.getString(R.string.mb_speed_slow);
		if (PadPlus.isMacro(a)) return c.getString(R.string.mb_fp2_macro_n, a - PadPlus.MACRO_1 + 1);
		switch (a) {
			case PadPlus.HK_QUICK_SAVE: return c.getString(R.string.mb_fp2_hk_quick_save);
			case PadPlus.HK_QUICK_LOAD: return c.getString(R.string.mb_fp2_hk_quick_load);
			case PadPlus.HK_SCREENSHOT: return c.getString(R.string.mb_fp2_hk_screenshot);
			case PadPlus.HK_SWAP_SCREENS: return c.getString(R.string.mb_fp2_hk_swap_screens);
			case PadPlus.HK_TOGGLE_PAD: return c.getString(R.string.mb_fp2_hk_toggle_pad);
			case PadPlus.HK_REWIND: return c.getString(R.string.mb_fp2_hk_rewind);
			default: return "?";
		}
	}

	/** The short text of an on-screen action button. */
	public static String shortLabel(Context c, int a) {
		switch (a) {
			case PadPlus.HK_QUICK_SAVE: return c.getString(R.string.mb_fp2_short_save);
			case PadPlus.HK_QUICK_LOAD: return c.getString(R.string.mb_fp2_short_load);
			case PadPlus.HK_SCREENSHOT: return "▣";
			case PadPlus.HK_SWAP_SCREENS: return "⇅";
			case PadPlus.HK_TOGGLE_PAD: return "◌";
			case PadPlus.HK_REWIND: return "◀◀";
			default: return "?";
		}
	}

	/** Every action offered for a console (Controls: gamepad buttons, combos, on-screen buttons). */
	public static int[] offered(Platform p) {
		if (!plusOn(engineOf(p))) return new int[0];
		int[] own = of(engineOf(p), p);
		int[] all = new int[own.length + 2];
		System.arraycopy(own, 0, all, 0, own.length);
		all[own.length] = PadPlus.HK_SCREENSHOT;
		all[own.length + 1] = PadPlus.HK_TOGGLE_PAD;
		return all;
	}
}

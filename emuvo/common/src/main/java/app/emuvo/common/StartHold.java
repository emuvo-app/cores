/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;


/**
 * Gamepad settings → "Hold Start for Select": for gamepads whose Select key is taken by the phone
 * (GameSir's G / Home keys open Recents or go home), a short press of the gamepad's Start is Start
 * and a hold of {@link #HOLD_MS} is Select (held until Start is let go). Works on the game's
 * targets (after the assignments): RetroPad START / SELECT. One instance per gamepad port.
 */
public final class StartHold {
	public static final String PREF = "mb_start_hold_select";
	static final long HOLD_MS = 500;
	/** how long the short Start stays pressed for the game (one or two frames are not enough for some) */
	private static final long TAP_MS = 100;

	public interface Out {
		void key(int target, boolean down);
	}

	private final Handler handler = new Handler(Looper.getMainLooper());
	private boolean startDown, selectSent;
	private Runnable timer;

	/** Systems that have a Select (or the Wii's −, Mega Drive's Mode); not N64, Dreamcast, GameCube, Java. */
	public static boolean hasSelect(Platform p) {
		switch (p) {
			case GBA: case SNES: case MEGADRIVE: case PSX: case NDS: case PSP: case PS2: case WII:
			case NES: case GB: case GBC:
			// package B (not Pokemon mini: its Select is the power button)
			case WSWAN: case WSWANC: case PCE: case PCECD: case SGX: case VB: case A2600: case A7800:
			case A5200: case A800: case LYNX: case ODYSSEY2: case UZEBOX: case PCFX: case SEGA32X: case PICO:
			// package C+D: Sega CD's Mode, Neo Geo's Select / coin, Jaguar's Pause
			case SEGACD: case NEOGEO: case NEOCD: case JAGUAR: case JAGUARCD: case ARCADE:
				return true;
			default:
				return false;
		}
	}

	public static boolean enabled(Context c) {
		return Prefs.of(c).getBoolean(PREF, true);
	}

	/**
	 * A target of the gamepad going down or up. Returns true when it was Start and is handled
	 * here (the caller sends nothing then).
	 */
	public boolean onTarget(Context c, int target, boolean down, Out out) {
		if (target != KeyEvent.KEYCODE_BUTTON_START || !enabled(c)) return false;
		if (down) {
			if (startDown) return true;
			startDown = true;
			selectSent = false;
			timer = () -> {
				if (!startDown) return;
				selectSent = true;
				out.key(KeyEvent.KEYCODE_BUTTON_SELECT, true);
			};
			handler.postDelayed(timer, HOLD_MS);
		} else {
			if (!startDown) return true;
			startDown = false;
			if (timer != null) handler.removeCallbacks(timer);
			if (selectSent) {
				out.key(KeyEvent.KEYCODE_BUTTON_SELECT, false);
			} else {
				out.key(KeyEvent.KEYCODE_BUTTON_START, true);
				handler.postDelayed(() -> out.key(KeyEvent.KEYCODE_BUTTON_START, false), TAP_MS);
			}
		}
		return true;
	}

	/** Passes a key event on to the engine's own gamepad handling. */
	public interface RawOut {
		void pass(KeyEvent e);
	}

	/**
	 * For engines that map the gamepad themselves (PPSSPP, Play!): the gamepad's own Start key is
	 * held back; a short press reaches the engine as Start, a hold as the gamepad's Select key
	 * (made-up events of the same gamepad). Returns true when the event was taken here.
	 */
	public boolean onRawKey(Context c, KeyEvent e, RawOut out) {
		if (e.getKeyCode() != KeyEvent.KEYCODE_BUTTON_START || !GamepadBindings.isGamepadEvent(e)) return false;
		if (e.getAction() != KeyEvent.ACTION_DOWN && e.getAction() != KeyEvent.ACTION_UP) return false;
		if (e.getRepeatCount() > 0) return enabled(c);
		return onTarget(c, KeyEvent.KEYCODE_BUTTON_START, e.getAction() == KeyEvent.ACTION_DOWN, (t, d) -> {
			long now = android.os.SystemClock.uptimeMillis();
			out.pass(new KeyEvent(now, now, d ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, t, 0, 0,
					e.getDeviceId(), 0, 0, e.getSource()));
		});
	}

	/** Lets go (pause menu, leaving): a held Select is released, a pending Start dropped. */
	public void reset(Out out) {
		if (timer != null) handler.removeCallbacks(timer);
		if (startDown && selectSent) out.key(KeyEvent.KEYCODE_BUTTON_SELECT, false);
		startDown = false;
		selectSent = false;
	}
}

/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.armsx2;

import android.view.KeyEvent;

/**
 * Emuvo's PS2 buttons → the libretro RetroPad the ARMSX2 core reads (pcsx2-libretro: B = ✕,
 * A = ○, Y = □, X = △, L/R = L1/R1, L2/R2, L3/R3, Start, Select, the d-pad; both analog sticks).
 * Emuvo's on-screen pad (GamepadView, PS2 layout) and its gamepad assignments (GamepadBindings)
 * give RetroPad buttons as Android key codes (BUTTON_B = RetroPad B, ...). Two instances (on-screen
 * pad, gamepads) are merged: a button is down while either holds it, a stick follows whichever
 * moved last.
 */
final class MbArmsx2Keys {
	// RETRO_DEVICE_ID_JOYPAD_*
	private static final int B = 0, Y = 1, SELECT = 2, START = 3, UP = 4, DOWN = 5, LEFT = 6, RIGHT = 7,
			A = 8, X = 9, L = 10, R = 11, L2 = 12, R2 = 13, L3 = 14, R3 = 15;
	private static final float FULL = 32767f;

	/** the sources of the game screen now running (on-screen pad, gamepads) */
	private static volatile MbArmsx2Keys[] active = new MbArmsx2Keys[0];

	/** buttons held by this source (bit = RetroPad id) */
	private volatile int mask;
	/** 0: the phone's own player (merged with the other sources); 1: the second phone with the screen */
	private final int port;

	MbArmsx2Keys() {
		this(0);
	}

	MbArmsx2Keys(int port) {
		this.port = port;
	}

	/** The game screen's input sources (a new screen of the process replaces the old one's). */
	static void use(MbArmsx2Keys... sources) {
		active = sources.clone();
	}

	/** The RetroPad id of a RetroPad button as an Android key code, or -1. */
	static int retroId(int code) {
		switch (code) {
			case KeyEvent.KEYCODE_BUTTON_B: return B;
			case KeyEvent.KEYCODE_BUTTON_A: return A;
			case KeyEvent.KEYCODE_BUTTON_Y: return Y;
			case KeyEvent.KEYCODE_BUTTON_X: return X;
			case KeyEvent.KEYCODE_DPAD_UP: return UP;
			case KeyEvent.KEYCODE_DPAD_DOWN: return DOWN;
			case KeyEvent.KEYCODE_DPAD_LEFT: return LEFT;
			case KeyEvent.KEYCODE_DPAD_RIGHT: return RIGHT;
			case KeyEvent.KEYCODE_BUTTON_L1: return L;
			case KeyEvent.KEYCODE_BUTTON_R1: return R;
			case KeyEvent.KEYCODE_BUTTON_L2: return L2;
			case KeyEvent.KEYCODE_BUTTON_R2: return R2;
			case KeyEvent.KEYCODE_BUTTON_THUMBL: return L3;
			case KeyEvent.KEYCODE_BUTTON_THUMBR: return R3;
			case KeyEvent.KEYCODE_BUTTON_START: return START;
			case KeyEvent.KEYCODE_BUTTON_SELECT: return SELECT;
			default: return -1;
		}
	}

	/** A RetroPad button (on-screen pad or an assigned gamepad button) down or up. */
	void button(int retroPadCode, boolean down) {
		int id = retroId(retroPadCode);
		if (id < 0) return;
		int m = down ? mask | (1 << id) : mask & ~(1 << id);
		if (m == mask) return;
		mask = m;
		if (port != 0) {
			if (Ps2Retro.loaded) Ps2Retro.nativeSetPortButtons(port, m);
			return;
		}
		sendButtons();
	}

	private static void sendButtons() {
		if (!Ps2Retro.loaded) return;
		int m = 0;
		for (MbArmsx2Keys k : active) m |= k.mask;
		Ps2Retro.nativeSetButtons(m);
	}

	/** A stick at (x, y) in [-1, 1], y positive = down. */
	void stick(boolean right, float x, float y) {
		if (!Ps2Retro.loaded) return;
		int base = right ? 2 : 0;
		int ax = Math.round(Math.max(-1f, Math.min(1f, x)) * FULL), ay = Math.round(Math.max(-1f, Math.min(1f, y)) * FULL);
		if (port != 0) {
			Ps2Retro.nativeSetPortAxis(port, base, ax);
			Ps2Retro.nativeSetPortAxis(port, base + 1, ay);
			return;
		}
		Ps2Retro.nativeSetAxis(base, ax);
		Ps2Retro.nativeSetAxis(base + 1, ay);
	}

	/** Lets go of every button of this source and centres both sticks. */
	void releaseAll() {
		if (mask != 0) {
			mask = 0;
			if (port != 0) {
				if (Ps2Retro.loaded) Ps2Retro.nativeSetPortButtons(port, 0);
			} else {
				sendButtons();
			}
		}
		stick(false, 0, 0);
		stick(true, 0, 0);
	}
}

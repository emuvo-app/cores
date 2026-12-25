/*
 * Copyright 2026 Emuvo authors
 * SPDX-License-Identifier: MIT
 */
package app.emuvo.n64;

import android.view.KeyEvent;

/**
 * Emuvo's N64 buttons → the libretro RetroPad the Mupen64Plus-Next core reads, the same
 * RetroPad buttons the libretro game screen gives that core (the on-screen N64 pad and the gamepad
 * assignments send RetroPad buttons as Android key codes; the C buttons come as the right stick).
 * Two instances (on-screen pad, gamepads) are merged: a button is down while either holds it, a
 * stick follows whichever moved last.
 */
final class MbN64Keys {
	// RETRO_DEVICE_ID_JOYPAD_*
	private static final int B = 0, Y = 1, SELECT = 2, START = 3, UP = 4, DOWN = 5, LEFT = 6, RIGHT = 7,
			A = 8, X = 9, L = 10, R = 11, L2 = 12, R2 = 13, L3 = 14, R3 = 15;
	private static final float FULL = 32767f;

	/** the sources of the game screen now running (on-screen pad, gamepads) */
	private static volatile MbN64Keys[] active = new MbN64Keys[0];

	/** buttons held by this source (bit = RetroPad id) */
	private volatile int mask;
	/** 0: the phone's own player (merged with the other sources); 1: the second phone with the screen */
	private final int port;

	MbN64Keys() {
		this(0);
	}

	MbN64Keys(int port) {
		this.port = port;
	}

	/** The game screen's input sources (a new screen of the process replaces the old one's). */
	static void use(MbN64Keys... sources) {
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
			if (N64Retro.loaded) N64Retro.nativeSetPortButtons(port, m);
			return;
		}
		sendButtons();
	}

	private static void sendButtons() {
		if (!N64Retro.loaded) return;
		int m = 0;
		for (MbN64Keys k : active) m |= k.mask;
		N64Retro.nativeSetButtons(m);
	}

	/** A stick at (x, y) in [-1, 1], y positive = down. */
	void stick(boolean right, float x, float y) {
		if (!N64Retro.loaded) return;
		int base = right ? 2 : 0;
		int ax = Math.round(Math.max(-1f, Math.min(1f, x)) * FULL), ay = Math.round(Math.max(-1f, Math.min(1f, y)) * FULL);
		if (port != 0) {
			N64Retro.nativeSetPortAxis(port, base, ax);
			N64Retro.nativeSetPortAxis(port, base + 1, ay);
			return;
		}
		N64Retro.nativeSetAxis(base, ax);
		N64Retro.nativeSetAxis(base + 1, ay);
	}

	/** Lets go of every button of this source and centres both sticks. */
	void releaseAll() {
		if (mask != 0) {
			mask = 0;
			if (port != 0) {
				if (N64Retro.loaded) N64Retro.nativeSetPortButtons(port, 0);
			} else {
				sendButtons();
			}
		}
		stick(false, 0, 0);
		stick(true, 0, 0);
	}
}

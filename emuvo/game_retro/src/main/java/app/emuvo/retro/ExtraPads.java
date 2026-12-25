/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.retro;

import android.view.KeyEvent;

/**
 * Players 5–8 of the libretro games (owner, 2026-12-13: «оригиналға жеткіз» — PS1 with two Multitaps 8, SNES with the
 * Super Multitap 5): LibretroDroid 0.14 keeps 4 ports, so the buttons and sticks of ports 4–7 are kept here as the core
 * reads them (RetroPad bits, sticks -32767..32767) and handed to libmbgl (GlShim.extraPad), which answers the core.
 */
final class ExtraPads {
	static final int FIRST = 4, LAST = 8;
	private static final int[] MASK = new int[LAST];
	private static final int[][] AXES = new int[LAST][4];

	private ExtraPads() {
	}

	/** The RetroPad id (RETRO_DEVICE_ID_JOYPAD_*) of a key code of GamepadView's layouts, or -1 (as LibretroDroid maps them). */
	static int retroId(int code) {
		switch (code) {
			case KeyEvent.KEYCODE_BUTTON_B: return 0;
			case KeyEvent.KEYCODE_BUTTON_Y: return 1;
			case KeyEvent.KEYCODE_BUTTON_SELECT: return 2;
			case KeyEvent.KEYCODE_BUTTON_START: return 3;
			case KeyEvent.KEYCODE_DPAD_UP: return 4;
			case KeyEvent.KEYCODE_DPAD_DOWN: return 5;
			case KeyEvent.KEYCODE_DPAD_LEFT: return 6;
			case KeyEvent.KEYCODE_DPAD_RIGHT: return 7;
			case KeyEvent.KEYCODE_BUTTON_A: return 8;
			case KeyEvent.KEYCODE_BUTTON_X: return 9;
			case KeyEvent.KEYCODE_BUTTON_L1: return 10;
			case KeyEvent.KEYCODE_BUTTON_R1: return 11;
			case KeyEvent.KEYCODE_BUTTON_L2: return 12;
			case KeyEvent.KEYCODE_BUTTON_R2: return 13;
			case KeyEvent.KEYCODE_BUTTON_THUMBL: return 14;
			case KeyEvent.KEYCODE_BUTTON_THUMBR: return 15;
			default: return -1;
		}
	}

	static synchronized void key(int port, int code, boolean down) {
		if (port < FIRST || port >= LAST) return;
		int id = retroId(code);
		if (id < 0) return;
		int m = down ? MASK[port] | (1 << id) : MASK[port] & ~(1 << id);
		if (m == MASK[port]) return;
		MASK[port] = m;
		send(port);
	}

	/** a stick at (x, y) in -1..1, y positive = down (as GLRetroView.sendMotionEvent takes it) */
	static synchronized void motion(int port, boolean right, float x, float y) {
		if (port < FIRST || port >= LAST) return;
		int base = right ? 2 : 0;
		AXES[port][base] = Math.round(Math.max(-1f, Math.min(1f, x)) * 32767f);
		AXES[port][base + 1] = Math.round(Math.max(-1f, Math.min(1f, y)) * 32767f);
		send(port);
	}

	/** every player 5–8 lets go (a new game, the screen closing) */
	static synchronized void releaseAll() {
		for (int p = FIRST; p < LAST; p++) {
			if (MASK[p] == 0 && AXES[p][0] == 0 && AXES[p][1] == 0 && AXES[p][2] == 0 && AXES[p][3] == 0) continue;
			MASK[p] = 0;
			java.util.Arrays.fill(AXES[p], 0);
			send(p);
		}
	}

	private static void send(int port) {
		int[] a = AXES[port];
		GlShim.extraPad(port, MASK[port], a[0], a[1], a[2], a[3]);
	}
}

/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package org.ppsspp.ppsspp;

import android.os.Build;
import android.view.KeyEvent;
import android.view.MotionEvent;

/**
 * Emuvo's on-screen PSP buttons → PPSSPP's input, through the same path a physical gamepad
 * takes (NativeApp.keyDown/keyUp/joystickAxis), so PPSSPP's own default key map turns them into
 * PSP buttons. The defaults PPSSPP 1.20.4 installs on Android (Core/KeyMap.cpp RestoreDefault,
 * Core/KeyMapDefaults.cpp) depend on the device name (Build.MANUFACTURER:Build.MODEL); this class
 * follows the same choice so every button lands on its PSP button on each of those devices.
 */
final class MbPspKeys {
	// PSP buttons
	static final int CROSS = 0, CIRCLE = 1, SQUARE = 2, TRIANGLE = 3, UP = 4, DOWN = 5, LEFT = 6, RIGHT = 7,
			START = 8, SELECT = 9, LTRIGGER = 10, RTRIGGER = 11, COUNT = 12;

	// PPSSPP's own key code for the Xperia Play's O button (NKCODE_BUTTON_CIRCLE)
	private static final int NKCODE_BUTTON_CIRCLE = 1004;

	/** Input of one PSP button: a key code, or an axis pushed in a direction (dir != 0). */
	private static final class In {
		final int code, dir;

		In(int code, int dir) {
			this.code = code;
			this.dir = dir;
		}
	}

	private static In key(int code) {
		return new In(code, 0);
	}

	private static In axis(int axis, int dir) {
		return new In(axis, dir);
	}

	private final int deviceId;
	private final In[] map = new In[COUNT];
	private final boolean invertY;
	private final boolean[] down = new boolean[COUNT];

	MbPspKeys() {
		String name = Build.MANUFACTURER + ":" + Build.MODEL; // what PPSSPP sees as SYSPROP_NAME
		int dev = NativeApp.DEVICE_ID_PAD_0;
		boolean inv = false;
		// defaultPadMapAndroid
		map[CROSS] = key(KeyEvent.KEYCODE_BUTTON_A);
		map[CIRCLE] = key(KeyEvent.KEYCODE_BUTTON_B);
		map[SQUARE] = key(KeyEvent.KEYCODE_BUTTON_X);
		map[TRIANGLE] = key(KeyEvent.KEYCODE_BUTTON_Y);
		map[UP] = key(KeyEvent.KEYCODE_DPAD_UP);
		map[DOWN] = key(KeyEvent.KEYCODE_DPAD_DOWN);
		map[LEFT] = key(KeyEvent.KEYCODE_DPAD_LEFT);
		map[RIGHT] = key(KeyEvent.KEYCODE_DPAD_RIGHT);
		map[START] = key(KeyEvent.KEYCODE_BUTTON_START);
		map[SELECT] = key(KeyEvent.KEYCODE_BUTTON_SELECT);
		map[LTRIGGER] = key(KeyEvent.KEYCODE_BUTTON_L1);
		map[RTRIGGER] = key(KeyEvent.KEYCODE_BUTTON_R1);
		if (name.equals("NVIDIA:SHIELD")) {
			// defaultShieldKeyMap: d-pad on the hat, Select on the left trigger
			hatDpad();
			map[SELECT] = axis(MotionEvent.AXIS_LTRIGGER, 1);
		} else if (name.equals("Sony Ericsson:R800a") || name.equals("Sony Ericsson:R800i")
				|| name.equals("Sony Ericsson:R800x") || name.equals("Sony Ericsson:R800at")
				|| name.equals("Sony Ericsson:SO-01D") || name.equals("Sony Ericsson:zeus")) {
			// defaultXperiaPlay, on DEVICE_ID_DEFAULT, stick Y the other way round
			dev = NativeApp.DEVICE_ID_DEFAULT;
			map[CROSS] = key(KeyEvent.KEYCODE_DPAD_CENTER); // NKCODE_BUTTON_CROSS = 23
			map[CIRCLE] = key(NKCODE_BUTTON_CIRCLE);
			inv = true;
		} else if (name.equals("MOQI:I7S")) {
			// defaultMOQI7SKeyMap: d-pad on the hat, Start/Select on the Z axis
			hatDpad();
			map[START] = axis(MotionEvent.AXIS_Z, 1);
			map[SELECT] = axis(MotionEvent.AXIS_Z, -1);
		} else if (name.startsWith("Retroid:")) {
			// defaultRetroidControllerMap: face buttons swapped
			map[CROSS] = key(KeyEvent.KEYCODE_BUTTON_B);
			map[CIRCLE] = key(KeyEvent.KEYCODE_BUTTON_A);
			map[SQUARE] = key(KeyEvent.KEYCODE_BUTTON_Y);
			map[TRIANGLE] = key(KeyEvent.KEYCODE_BUTTON_X);
		}
		deviceId = dev;
		invertY = inv;
	}

	private void hatDpad() {
		map[UP] = axis(MotionEvent.AXIS_HAT_Y, -1);
		map[DOWN] = axis(MotionEvent.AXIS_HAT_Y, 1);
		map[LEFT] = axis(MotionEvent.AXIS_HAT_X, -1);
		map[RIGHT] = axis(MotionEvent.AXIS_HAT_X, 1);
	}

	/**
	 * PSP button of a key code sent by Emuvo's GamepadView in its PSP layout (RetroPad codes:
	 * ✕ = B, ○ = A, □ = Y, △ = X), or -1.
	 */
	static int fromGamepadView(int keyCode) {
		switch (keyCode) {
			case KeyEvent.KEYCODE_BUTTON_B:
				return CROSS;
			case KeyEvent.KEYCODE_BUTTON_A:
				return CIRCLE;
			case KeyEvent.KEYCODE_BUTTON_Y:
				return SQUARE;
			case KeyEvent.KEYCODE_BUTTON_X:
				return TRIANGLE;
			case KeyEvent.KEYCODE_DPAD_UP:
				return UP;
			case KeyEvent.KEYCODE_DPAD_DOWN:
				return DOWN;
			case KeyEvent.KEYCODE_DPAD_LEFT:
				return LEFT;
			case KeyEvent.KEYCODE_DPAD_RIGHT:
				return RIGHT;
			case KeyEvent.KEYCODE_BUTTON_START:
				return START;
			case KeyEvent.KEYCODE_BUTTON_SELECT:
				return SELECT;
			case KeyEvent.KEYCODE_BUTTON_L1:
				return LTRIGGER;
			case KeyEvent.KEYCODE_BUTTON_R1:
				return RTRIGGER;
			default:
				return -1;
		}
	}

	void button(int psp, boolean pressed) {
		if (psp < 0 || psp >= COUNT || down[psp] == pressed) return;
		down[psp] = pressed;
		In in = map[psp];
		if (in.dir == 0) {
			if (pressed) NativeApp.keyDown(deviceId, in.code, false);
			else NativeApp.keyUp(deviceId, in.code);
			return;
		}
		// an axis can carry two buttons (hat left/right, Z for Start/Select): send their sum
		float v = 0;
		for (int i = 0; i < COUNT; i++) {
			if (down[i] && map[i].dir != 0 && map[i].code == in.code) v += map[i].dir;
		}
		v = Math.max(-1f, Math.min(1f, v));
		NativeApp.joystickAxis(deviceId, new int[]{in.code}, new float[]{v}, 1);
	}

	/** Analog stick in [-1, 1], y down = positive (Android's convention, as a physical stick). */
	void stick(float x, float y) {
		NativeApp.joystickAxis(deviceId, new int[]{MotionEvent.AXIS_X, MotionEvent.AXIS_Y},
				new float[]{x, invertY ? -y : y}, 2);
	}

	void releaseAll() {
		for (int i = 0; i < COUNT; i++) button(i, false);
		stick(0, 0);
	}
}

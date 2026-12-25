/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.util.SparseBooleanArray;
import android.view.InputDevice;
import android.view.KeyEvent;

/**
 * (owner's Xiaomi TV 2026-12-17: «△ таңдайды», a different button chose in Emuvo, a third elsewhere) a Sony DualShock /
 * DualSense whose key layout file is the OLD one while the kernel sends the NEW button codes (Linux gamepad spec:
 * ✕ = BTN_SOUTH 304, ○ = BTN_EAST 305, △ = BTN_NORTH 307, □ = BTN_WEST 308). The old file reads ✕ as X, ○ as A,
 * △ as Y and □ as L1. Such a pad is recognised by its own events (✕'s code 304 arriving as BUTTON_X) and its buttons
 * are given their right Android keys again: ✕ A, ○ B, △ Y, □ X, L1 R1 L2 R2, Share SELECT, Options START, PS MODE,
 * L3 R3. Every other pad, and a Sony pad whose file is right, is left as it is.
 */
public final class PadFix {
	private static final int SONY = 0x054C;
	/** device id → this pad needs the fix (decided from its first face button) */
	private static final SparseBooleanArray WRONG = new SparseBooleanArray();

	private PadFix() {
	}

	public static KeyEvent fix(KeyEvent e) {
		int code = code(e);
		if (code == e.getKeyCode()) return e;
		return new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), code, e.getRepeatCount(), e.getMetaState(),
				e.getDeviceId(), e.getScanCode(), e.getFlags(), e.getSource());
	}

	/** The key this event should have been. */
	public static int code(KeyEvent e) {
		if (e == null) return KeyEvent.KEYCODE_UNKNOWN;
		InputDevice d = e.getDevice();
		if (d == null || d.getVendorId() != SONY) return e.getKeyCode();
		// the new button codes come from kernels 4.10+ (hid-sony / hid-playstation); a device of Android 11+ has one.
		// On an older device the old codes and the old file belong together: nothing to fix there
		if (android.os.Build.VERSION.SDK_INT < 30) return e.getKeyCode();
		int id = e.getDeviceId(), sc = e.getScanCode();
		synchronized (WRONG) {
			if (WRONG.indexOfKey(id) < 0) {
				// ✕ (304) read as X: the old layout on a new kernel; ✕ read as A: a right layout
				if (sc == 304 && e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_X) WRONG.put(id, true);
				else if (sc == 304 && e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_A) WRONG.put(id, false);
				// ○ (305) read as A, or □ (308) read as L1: the same old layout
				else if ((sc == 305 && e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_A)
						|| (sc == 308 && e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L1)) WRONG.put(id, true);
				else return e.getKeyCode();
			}
			if (!WRONG.get(id)) return e.getKeyCode();
		}
		switch (sc) {
			case 304: return KeyEvent.KEYCODE_BUTTON_A;
			case 305: return KeyEvent.KEYCODE_BUTTON_B;
			case 307: return KeyEvent.KEYCODE_BUTTON_Y;
			case 308: return KeyEvent.KEYCODE_BUTTON_X;
			case 310: return KeyEvent.KEYCODE_BUTTON_L1;
			case 311: return KeyEvent.KEYCODE_BUTTON_R1;
			case 312: return KeyEvent.KEYCODE_BUTTON_L2;
			case 313: return KeyEvent.KEYCODE_BUTTON_R2;
			case 314: return KeyEvent.KEYCODE_BUTTON_SELECT;
			case 315: return KeyEvent.KEYCODE_BUTTON_START;
			case 316: return KeyEvent.KEYCODE_BUTTON_MODE;
			case 317: return KeyEvent.KEYCODE_BUTTON_THUMBL;
			case 318: return KeyEvent.KEYCODE_BUTTON_THUMBR;
			default: return e.getKeyCode();
		}
	}
}

/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

/**
 * (owner 2026-12-17) the platform AlertDialog.Builder whose dialogs take the gamepad as the rest of Emuvo (A chooses,
 * B closes, X / Y nothing: {@link GamepadKeys#wrap}). android.* only: used in the engine processes too.
 */
@SuppressWarnings("deprecation")
public class MbAlertP extends android.app.AlertDialog.Builder {
	public MbAlertP(Context c) {
		super(c);
	}

	public MbAlertP(Context c, int theme) {
		super(c, theme);
	}

	@Override
	public android.app.AlertDialog create() {
		android.app.AlertDialog d = super.create();
		GamepadKeys.wrap(d);
		return d;
	}

	/** The screen may be gone when a background check ends (Play Console, 0.2.0: BadTokenException): not shown then. */
	@Override
	public android.app.AlertDialog show() {
		if (!ScreenAlive.of(getContext())) return create();
		return super.show();
	}
}
